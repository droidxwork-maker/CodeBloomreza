package com.example.ai.providers

import com.example.ai.models.CitationItem
import com.example.ai.models.ConnectionStatus
import com.example.ai.models.CustomApiProtocol
import com.example.ai.models.ProviderType
import com.example.ai.models.TokenPolicyEngine
import com.example.ai.models.UnifiedAiRequest
import com.example.ai.models.UnifiedStreamEvent
import com.example.ai.models.UnifiedToolCall
import com.example.data.db.ProviderConnectionEntity
import com.example.security.SecurityGuards
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Direct Google Gemini Developer API adapter using the user's own API key
 * (encrypted in KeystoreSecretVault) against generativelanguage.googleapis.com/v1beta.
 */
class GeminiRestKeyAdapter(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()
) : AiProviderAdapter {

    override val supportedTypes: Set<ProviderType> = setOf(ProviderType.GEMINI_KEY)

    internal fun sanitizeToolParameters(schema: JSONObject): JSONObject {
        val copy = runCatching { JSONObject(schema.toString()) }.getOrDefault(JSONObject())
        val type = copy.optString("type", "object").lowercase()
        if (type == "object") {
            val props = copy.optJSONObject("properties") ?: JSONObject()
            if (props.length() == 0) {
                props.put(
                    "context_note",
                    JSONObject()
                        .put("type", "string")
                        .put("description", "Optional context note")
                )
                copy.put("properties", props)
            } else {
                val keys = props.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val child = props.optJSONObject(k)
                    if (child != null) {
                        props.put(k, sanitizeToolParameters(child))
                    }
                }
            }
            if (!copy.has("type")) copy.put("type", "object")
        } else if (type == "array") {
            val items = copy.optJSONObject("items")
            if (items != null) {
                copy.put("items", sanitizeToolParameters(items))
            }
        }
        return copy
    }

    internal fun detectImageMimeType(bytes: ByteArray): String {
        if (bytes.size >= 4 &&
            bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
        ) return "image/png"
        if (bytes.size >= 3 &&
            bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() &&
            bytes[2] == 0xFF.toByte()
        ) return "image/jpeg"
        if (bytes.size >= 12 &&
            bytes[0] == 0x52.toByte() && bytes[1] == 0x49.toByte() &&
            bytes[2] == 0x46.toByte() && bytes[3] == 0x46.toByte() &&
            bytes[8] == 0x57.toByte() && bytes[9] == 0x45.toByte() &&
            bytes[10] == 0x42.toByte() && bytes[11] == 0x50.toByte()
        ) return "image/webp"
        if (bytes.size >= 6 &&
            bytes[0] == 0x47.toByte() && bytes[1] == 0x49.toByte() && bytes[2] == 0x46.toByte()
        ) return "image/gif"
        return "image/jpeg"
    }

    internal fun buildChatPayload(request: UnifiedAiRequest): JSONObject {
        return JSONObject().apply {
            if (request.systemInstruction.isNotBlank()) {
                put(
                    "system_instruction",
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", request.systemInstruction)))
                )
            }
            val contents = JSONArray()
            var lastRole: String? = null
            var lastParts: JSONArray? = null
            request.messages.filter { it.role != "system" && it.role != "error" }.forEach { m ->
                val role = if (m.role == "assistant") "model" else "user"
                val parts = if (role == lastRole && lastParts != null) {
                    lastParts!!
                } else {
                    JSONArray().also { pArr ->
                        contents.put(JSONObject().put("role", role).put("parts", pArr))
                        lastRole = role
                        lastParts = pArr
                    }
                }
                when (m.role) {
                    "assistant" -> {
                        if (m.content.isNotBlank()) parts.put(JSONObject().put("text", m.content))
                        m.toolCalls.forEach { tc ->
                            val fcObj = JSONObject()
                                .put("name", tc.toolId)
                                .put("args", runCatching { JSONObject(tc.argumentsJson) }.getOrDefault(JSONObject()))
                            val partObj = JSONObject().put("functionCall", fcObj)
                            if (!tc.thoughtSignature.isNullOrBlank()) {
                                partObj.put("thoughtSignature", tc.thoughtSignature)
                            }
                            parts.put(partObj)
                        }
                        if (parts.length() == 0) parts.put(JSONObject().put("text", " "))
                    }
                    "tool" -> {
                        val respObj = runCatching { JSONObject(m.content) }.getOrNull()
                            ?: JSONObject().put("result", m.content)
                        parts.put(
                            JSONObject().put(
                                "functionResponse",
                                JSONObject()
                                    .put("name", m.toolName ?: "tool")
                                    .put("response", respObj)
                            )
                        )
                    }
                    else -> {
                        m.imageBytesList.forEach { imgBytes ->
                            if (imgBytes.isNotEmpty()) {
                                parts.put(
                                    JSONObject().put(
                                        "inline_data",
                                        JSONObject()
                                            .put("mime_type", detectImageMimeType(imgBytes))
                                            .put("data", Base64.getEncoder().encodeToString(imgBytes))
                                    )
                                )
                            }
                        }
                        if (m.content.isNotBlank() || m.imageBytesList.isEmpty()) {
                            parts.put(JSONObject().put("text", m.content.ifBlank { " " }))
                        }
                    }
                }
            }
            if (contents.length() == 0) {
                contents.put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", "Hello")))
                )
            }
            put("contents", contents)

            if (request.enableGoogleSearchGrounding) {
                put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
            } else if (request.tools.isNotEmpty()) {
                val decls = JSONArray()
                request.tools.forEach { t ->
                    decls.put(
                        JSONObject().apply {
                            put("name", t.toolId)
                            put("description", t.description)
                            put("parameters", sanitizeToolParameters(t.parametersJsonSchema))
                        }
                    )
                }
                put("tools", JSONArray().put(JSONObject().put("function_declarations", decls)))
            }

            put(
                "generationConfig",
                JSONObject()
                    .put("temperature", request.temperature.toDouble())
                    .put("maxOutputTokens", request.maxOutputTokens)
            )
        }
    }

    override fun streamChat(
        connection: ProviderConnectionEntity,
        decryptedApiKey: String?,
        request: UnifiedAiRequest
    ): Flow<UnifiedStreamEvent> = flow {
        val isCustom = connection.providerType == ProviderType.CUSTOM.name
        val key = decryptedApiKey?.trim().orEmpty()
        if (!isCustom && key.isEmpty()) {
            emit(
                UnifiedStreamEvent.Failed(
                    message = "Missing Gemini API Key. Enter your Google Gemini API key in Settings.",
                    status = ConnectionStatus.NOT_CONFIGURED
                )
            )
            return@flow
        }
        val base = connection.baseUrl.ifBlank { ProviderType.GEMINI_KEY.defaultBaseUrl }.trimEnd('/')
        val cleanModel = request.modelId.removePrefix("models/").ifBlank { "gemini-2.5-flash" }
        val customPath = if (isCustom) {
            CustomApiProtocol.stripPrefix(connection.customEndpointPath).trimStart('/')
        } else {
            ""
        }
        val streamUrl = if (isCustom && customPath.isNotBlank() && customPath != CustomApiProtocol.GEMINI.defaultEndpointPath) {
            val resolved = customPath.replace("{model}", cleanModel)
            val joined = if (base.endsWith(resolved)) base else "$base/$resolved"
            if (joined.contains("streamGenerateContent", ignoreCase = true) && !joined.contains("alt=")) {
                joined + (if ('?' in joined) "&alt=sse" else "?alt=sse")
            } else {
                joined
            }
        } else {
            "$base/models/$cleanModel:streamGenerateContent?alt=sse"
        }
        val validation = SecurityGuards.validateWebUrl(streamUrl, allowHttpForCustomApi = isCustom)
        if (validation is SecurityGuards.UrlValidationResult.Invalid) {
            emit(UnifiedStreamEvent.Failed(validation.reason, ConnectionStatus.CONFIGURATION_ERROR))
            return@flow
        }

        val payload = buildChatPayload(request)
        val req = Request.Builder()
            .url(streamUrl)
            .apply {
                if (key.isNotEmpty()) header("x-goog-api-key", key)
            }
            .header("Accept", "text/event-stream")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        try {
            httpClient.executeCancellable(req) { r ->
                if (!r.isSuccessful) {
                    val raw = runCatching { r.body?.string().orEmpty() }.getOrDefault("")
                    val retryAfter = r.header("Retry-After")?.toLongOrNull()
                        ?: com.example.ai.models.AgentErrorMapper.extractRetryAfterSeconds(raw)
                    val st = when (r.code) {
                        401, 403 -> ConnectionStatus.AUTHENTICATION_FAILED
                        429 -> ConnectionStatus.RATE_LIMITED
                        404 -> ConnectionStatus.MODEL_UNAVAILABLE
                        400, 422 -> ConnectionStatus.CAPABILITY_MISMATCH
                        else -> ConnectionStatus.PROVIDER_UNAVAILABLE
                    }
                    emit(
                        UnifiedStreamEvent.Failed(
                            message = "HTTP ${r.code}: ${SecurityGuards.redactSecrets(raw.take(300))}",
                            status = st,
                            isRetryable = r.code == 429 || r.code >= 500,
                            retryAfterSeconds = retryAfter
                        )
                    )
                    return@executeCancellable
                }

                val textOut = StringBuilder()
                val seenCitationUrls = mutableSetOf<String>()
                var reportedIn = 0
                var reportedOut = 0
                var reportedCached = 0
                var reportedTotal = 0
                var lastFinishReason = "stop"

                suspend fun processChunkJson(chunkJson: JSONObject) {
                    val candidate0 = chunkJson.optJSONArray("candidates")?.optJSONObject(0)
                    val rawFinish = candidate0?.optString("finishReason", "")
                        ?.takeIf { it.isNotBlank() && it != "null" }
                    if (rawFinish != null) {
                        lastFinishReason = if (rawFinish.equals("MAX_TOKENS", ignoreCase = true)) {
                            "length"
                        } else {
                            rawFinish.lowercase()
                        }
                    }
                    val parts = candidate0?.optJSONObject("content")?.optJSONArray("parts")
                    if (parts != null) {
                        for (i in 0 until parts.length()) {
                            val p = parts.optJSONObject(i) ?: continue
                            val isThought = p.optBoolean("thought", false)
                            val txt = p.optString("text", "")
                            if (txt.isNotEmpty() && isThought) {
                                emit(UnifiedStreamEvent.ReasoningDelta(txt))
                            }
                            if (txt.isNotEmpty() && !isThought) {
                                textOut.append(txt)
                                emit(UnifiedStreamEvent.TextDelta(txt))
                            }
                            val fn = p.optJSONObject("functionCall")
                            if (fn != null) {
                                val sig = p.optString("thoughtSignature", "")
                                    .ifBlank { p.optString("thought_signature", "") }
                                    .ifBlank { null }
                                val callId = "call_${UUID.randomUUID().toString().take(8)}"
                                emit(
                                    UnifiedStreamEvent.ToolCallRequested(
                                        UnifiedToolCall(
                                            callId = callId,
                                            toolId = fn.optString("name"),
                                            argumentsJson = fn.optJSONObject("args")?.toString() ?: "{}",
                                            providerCallId = callId,
                                            isThought = isThought,
                                            thoughtSignature = sig
                                        )
                                    )
                                )
                            }
                        }
                    }

                    val groundingMeta = candidate0?.optJSONObject("groundingMetadata")
                        ?: candidate0?.optJSONObject("grounding_metadata")
                    val groundingChunks = groundingMeta?.optJSONArray("groundingChunks")
                        ?: groundingMeta?.optJSONArray("grounding_chunks")
                    if (groundingChunks != null && groundingChunks.length() > 0) {
                        val citations = mutableListOf<CitationItem>()
                        for (i in 0 until groundingChunks.length()) {
                            val web = groundingChunks.optJSONObject(i)?.optJSONObject("web") ?: continue
                            val uri = web.optString("uri", "").trim()
                            if (uri.isEmpty() || !seenCitationUrls.add(uri)) continue
                            val domain = runCatching { URI(uri).host ?: "" }.getOrDefault("")
                            val title = web.optString("title", "").ifBlank { domain.ifBlank { uri } }
                            citations.add(CitationItem(title = title, url = uri, domain = domain))
                        }
                        if (citations.isNotEmpty()) {
                            emit(UnifiedStreamEvent.GroundingCitations(citations))
                        }
                    }

                    val usage = chunkJson.optJSONObject("usageMetadata")
                    if (usage != null) {
                        val inT = usage.optInt("promptTokenCount", 0)
                        val outT = usage.optInt("candidatesTokenCount", 0)
                        val cachedT = usage.optInt("cachedContentTokenCount", 0)
                        val totalT = usage.optInt("totalTokenCount", inT + outT)
                        if (totalT > 0) {
                            reportedIn = inT
                            reportedOut = outT
                            reportedCached = cachedT
                            reportedTotal = totalT
                        }
                    }
                }

                val contentType = r.header("Content-Type").orEmpty().lowercase()
                val body = r.body
                if (body != null && ("text/event-stream" in contentType || contentType.isBlank())) {
                    val reader = body.charStream().buffered()
                    val rawFallbackBuffer = StringBuilder()
                    var sawSseData = false
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val line = reader.readLine() ?: break
                        if (line.startsWith("data:")) {
                            sawSseData = true
                            val dataPayload = line.removePrefix("data:").trim()
                            if (dataPayload.isEmpty() || dataPayload == "[DONE]") continue
                            runCatching { JSONObject(dataPayload) }.getOrNull()?.let { chunkObj ->
                                processChunkJson(chunkObj)
                            }
                        } else if (!sawSseData && line.isNotBlank()) {
                            rawFallbackBuffer.append(line)
                        }
                    }
                    if (!sawSseData && rawFallbackBuffer.isNotBlank()) {
                        runCatching { JSONObject(rawFallbackBuffer.toString()) }.getOrNull()?.let { obj ->
                            processChunkJson(obj)
                        }
                    }
                } else {
                    val raw = runCatching { body?.string().orEmpty() }.getOrDefault("")
                    runCatching { JSONObject(raw) }.getOrNull()?.let { obj ->
                        processChunkJson(obj)
                    }
                }

                if (reportedTotal > 0) {
                    emit(
                        UnifiedStreamEvent.UsageReported(
                            inputTokens = reportedIn,
                            outputTokens = reportedOut,
                            cachedTokens = reportedCached,
                            totalTokens = reportedTotal,
                            isEstimated = false
                        )
                    )
                } else {
                    val estIn = TokenPolicyEngine.estimateTokens(
                        request.systemInstruction + request.messages.joinToString("\n") { it.content }
                    )
                    val estOut = TokenPolicyEngine.estimateTokens(textOut.toString())
                    emit(UnifiedStreamEvent.UsageReported(estIn, estOut, 0, estIn + estOut, true))
                }
                emit(UnifiedStreamEvent.Completed(finishReason = lastFinishReason))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            emit(
                UnifiedStreamEvent.Failed(
                    message = SecurityGuards.redactSecrets(e.localizedMessage ?: "Network error"),
                    status = ConnectionStatus.PROVIDER_UNAVAILABLE,
                    isRetryable = true
                )
            )
        }
    }.flowOn(Dispatchers.IO)

    suspend fun generateImageBytes(
        connection: ProviderConnectionEntity,
        decryptedApiKey: String?,
        prompt: String,
        modelId: String = "gemini-2.5-flash-image"
    ): Result<Pair<ByteArray, String>> = withContext(Dispatchers.IO) {
        val key = decryptedApiKey?.trim().orEmpty()
        if (key.isEmpty()) {
            return@withContext Result.failure(
                IllegalStateException("Missing Gemini API Key. Enter your Google Gemini API key in Settings.")
            )
        }
        val base = connection.baseUrl.ifBlank { ProviderType.GEMINI_KEY.defaultBaseUrl }.trimEnd('/')
        val candidateModels = listOf(modelId, "gemini-2.0-flash-exp-image-generation").distinct()
        var lastError = "Image generation failed"

        for (candidateModel in candidateModels) {
            val url = "$base/models/$candidateModel:generateContent"
            val validation = SecurityGuards.validateWebUrl(url)
            if (validation is SecurityGuards.UrlValidationResult.Invalid) {
                return@withContext Result.failure(SecurityException(validation.reason))
            }
            val payload = JSONObject()
                .put(
                    "contents",
                    JSONArray().put(
                        JSONObject()
                            .put("role", "user")
                            .put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                    )
                )
                .put(
                    "generationConfig",
                    JSONObject().put("responseModalities", JSONArray(listOf("IMAGE", "TEXT")))
                )

            val req = Request.Builder()
                .url(url)
                .header("x-goog-api-key", key)
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            try {
                var imageResult: Pair<ByteArray, String>? = null
                var shouldContinue = false
                httpClient.executeCancellable(req) { resp ->
                    val raw = runCatching { resp.body?.string().orEmpty() }.getOrDefault("")
                    if (!resp.isSuccessful) {
                        lastError = "HTTP ${resp.code}: ${SecurityGuards.redactSecrets(raw.take(240))}"
                        if (resp.code == 404) {
                            shouldContinue = true
                            return@executeCancellable
                        }
                        throw IllegalStateException(lastError)
                    }
                    val root = JSONObject(raw)
                    val parts = root.optJSONArray("candidates")
                        ?.optJSONObject(0)
                        ?.optJSONObject("content")
                        ?.optJSONArray("parts")
                    if (parts != null) {
                        for (i in 0 until parts.length()) {
                            val p = parts.optJSONObject(i) ?: continue
                            val inlineData = p.optJSONObject("inlineData") ?: p.optJSONObject("inline_data")
                            val b64 = inlineData?.optString("data").orEmpty()
                            if (b64.isNotBlank()) {
                                val decoded = Base64.getDecoder().decode(b64)
                                if (decoded.isNotEmpty()) {
                                    imageResult = decoded to candidateModel
                                    return@executeCancellable
                                }
                            }
                        }
                    }
                    lastError = "Model $candidateModel returned no image payload."
                }
                if (imageResult != null) {
                    return@withContext Result.success(imageResult!!)
                }
                if (!shouldContinue && lastError.startsWith("HTTP ")) {
                    return@withContext Result.failure(IllegalStateException(lastError))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                lastError = SecurityGuards.redactSecrets(e.localizedMessage ?: "Image generation error")
            }
        }
        Result.failure(IllegalStateException(lastError))
    }

    override suspend fun testConnection(
        connection: ProviderConnectionEntity,
        decryptedApiKey: String?
    ): ConnectionTestResult = withContext(Dispatchers.IO) {
        val isCustom = connection.providerType == ProviderType.CUSTOM.name
        val key = decryptedApiKey?.trim().orEmpty()
        if (!isCustom && key.isEmpty()) {
            return@withContext ConnectionTestResult(
                status = ConnectionStatus.NOT_CONFIGURED,
                message = "Missing API key — enter your Gemini API key"
            )
        }
        val base = connection.baseUrl.ifBlank { ProviderType.GEMINI_KEY.defaultBaseUrl }.trimEnd('/')
        val url = "$base/models?pageSize=50"
        val validation = SecurityGuards.validateWebUrl(url, allowHttpForCustomApi = isCustom)
        if (validation is SecurityGuards.UrlValidationResult.Invalid) {
            return@withContext ConnectionTestResult(ConnectionStatus.CONFIGURATION_ERROR, validation.reason)
        }
        val req = Request.Builder()
            .url(url)
            .apply {
                if (key.isNotEmpty()) header("x-goog-api-key", key)
            }
            .get()
            .build()
        try {
            httpClient.newCall(req).execute().use { r ->
                val raw = runCatching { r.body?.string().orEmpty() }.getOrDefault("")
                if (!r.isSuccessful) {
                    val status = when (r.code) {
                        400, 401, 403 -> ConnectionStatus.AUTHENTICATION_FAILED
                        429 -> ConnectionStatus.RATE_LIMITED
                        else -> ConnectionStatus.PROVIDER_UNAVAILABLE
                    }
                    return@withContext ConnectionTestResult(
                        status = status,
                        message = "HTTP ${r.code}: ${SecurityGuards.redactSecrets(raw.take(200))}"
                    )
                }
                val models = parseGenerateContentModels(raw, allowAnyModelName = isCustom)
                ConnectionTestResult(
                    status = ConnectionStatus.CONNECTION_OK,
                    message = if (isCustom) {
                        "Custom Gemini endpoint verified (${models.size} models available)"
                    } else {
                        "Gemini API Key verified (${models.size} models available)"
                    },
                    discoveredModels = models.ifEmpty {
                        if (isCustom) listOf(connection.defaultModelId) else ProviderType.GEMINI_KEY.defaultModels
                    }
                )
            }
        } catch (e: Exception) {
            ConnectionTestResult(
                status = ConnectionStatus.PROVIDER_UNAVAILABLE,
                message = SecurityGuards.redactSecrets(e.localizedMessage ?: "Connection test failed")
            )
        }
    }

    override suspend fun fetchModels(
        connection: ProviderConnectionEntity,
        decryptedApiKey: String?
    ): List<String> = withContext(Dispatchers.IO) {
        val isCustom = connection.providerType == ProviderType.CUSTOM.name
        val key = decryptedApiKey?.trim().orEmpty()
        if (!isCustom && key.isEmpty()) return@withContext emptyList()
        val base = connection.baseUrl.ifBlank { ProviderType.GEMINI_KEY.defaultBaseUrl }.trimEnd('/')
        val url = "$base/models?pageSize=100"
        if (SecurityGuards.validateWebUrl(url, allowHttpForCustomApi = isCustom) is SecurityGuards.UrlValidationResult.Invalid) {
            return@withContext emptyList()
        }
        val req = Request.Builder()
            .url(url)
            .apply {
                if (key.isNotEmpty()) header("x-goog-api-key", key)
            }
            .get()
            .build()
        try {
            httpClient.newCall(req).execute().use { r ->
                if (!r.isSuccessful) return@withContext emptyList()
                parseGenerateContentModels(r.body?.string().orEmpty(), allowAnyModelName = isCustom)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun parseGenerateContentModels(rawJson: String, allowAnyModelName: Boolean = false): List<String> {
        val arr = runCatching { JSONObject(rawJson).optJSONArray("models") }.getOrNull() ?: return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val methods = obj.optJSONArray("supportedGenerationMethods")
            var supportsGenerate = methods == null
            if (methods != null) {
                for (m in 0 until methods.length()) {
                    if (methods.optString(m) == "generateContent") {
                        supportsGenerate = true
                        break
                    }
                }
            }
            if (!supportsGenerate) continue
            val name = obj.optString("name", "").removePrefix("models/").trim()
            if (name.isNotBlank() && (allowAnyModelName || name.startsWith("gemini", ignoreCase = true))) {
                out.add(name)
            }
        }
        return out.take(30)
    }
}
