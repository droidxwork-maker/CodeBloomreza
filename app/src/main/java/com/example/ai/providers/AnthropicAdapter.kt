package com.example.ai.providers

import com.example.ai.models.CapabilityRegistry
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
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit

class AnthropicAdapter(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()
) : AiProviderAdapter {

    override val supportedTypes: Set<ProviderType> = setOf(ProviderType.ANTHROPIC)

    private fun resolveMessagesUrl(connection: ProviderConnectionEntity): String {
        val base = connection.baseUrl.trimEnd('/')
        val path = CustomApiProtocol.stripPrefix(connection.customEndpointPath)
            .trimStart('/')
            .ifBlank { "messages" }
        return if (base.endsWith(path)) base else "$base/$path"
    }

    private fun detectImageMimeType(bytes: ByteArray): String {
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

    override fun streamChat(
        connection: ProviderConnectionEntity,
        decryptedApiKey: String?,
        request: UnifiedAiRequest
    ): Flow<UnifiedStreamEvent> = flow {
        val isCustom = connection.providerType == ProviderType.CUSTOM.name
        val key = decryptedApiKey?.trim().orEmpty()
        if (!isCustom && key.isEmpty()) {
            emit(UnifiedStreamEvent.Failed("Missing Anthropic API Key", ConnectionStatus.NOT_CONFIGURED))
            return@flow
        }
        val url = resolveMessagesUrl(connection)
        val validation = SecurityGuards.validateWebUrl(url, allowHttpForCustomApi = isCustom)
        if (validation is SecurityGuards.UrlValidationResult.Invalid) {
            emit(UnifiedStreamEvent.Failed(validation.reason, ConnectionStatus.CONFIGURATION_ERROR))
            return@flow
        }

        val capabilities = CapabilityRegistry.resolve(
            if (isCustom) ProviderType.CUSTOM else ProviderType.ANTHROPIC,
            request.modelId
        )
        val payload = JSONObject().apply {
            put("model", request.modelId)
            put("max_tokens", request.maxOutputTokens.coerceAtMost(capabilities.maxOutputTokens))
            put("stream", true)
            if (request.systemInstruction.isNotBlank()) {
                put("system", request.systemInstruction)
            }
            val msgs = JSONArray()
            var lastAnthropicRole: String? = null
            var lastContentArr: JSONArray? = null
            request.messages.filter { it.role != "system" && it.role != "error" }.forEach { msg ->
                val targetRole = if (msg.role == "assistant") "assistant" else "user"
                val contentArr = if (targetRole == lastAnthropicRole && lastContentArr != null) {
                    lastContentArr!!
                } else {
                    JSONArray().also { arr ->
                        msgs.put(JSONObject().put("role", targetRole).put("content", arr))
                        lastAnthropicRole = targetRole
                        lastContentArr = arr
                    }
                }
                when (msg.role) {
                    "assistant" -> {
                        if (msg.content.isNotBlank()) {
                            contentArr.put(JSONObject().put("type", "text").put("text", msg.content))
                        }
                        msg.toolCalls.forEach { tc ->
                            contentArr.put(JSONObject().apply {
                                put("type", "tool_use")
                                put("id", tc.callId)
                                put("name", tc.toolId)
                                put("input", runCatching { JSONObject(tc.argumentsJson) }.getOrElse { JSONObject() })
                            })
                        }
                        if (contentArr.length() == 0) {
                            contentArr.put(JSONObject().put("type", "text").put("text", " "))
                        }
                    }
                    "tool" -> {
                        contentArr.put(JSONObject().apply {
                            put("type", "tool_result")
                            put("tool_use_id", msg.toolCallId ?: "tool_0")
                            put("content", msg.content)
                        })
                    }
                    else -> {
                        val validImages = msg.imageBytesList.filter { it.isNotEmpty() }
                        validImages.forEach { imgBytes ->
                            val mime = detectImageMimeType(imgBytes)
                            val b64 = Base64.getEncoder().encodeToString(imgBytes)
                            contentArr.put(
                                JSONObject().apply {
                                    put("type", "image")
                                    put(
                                        "source",
                                        JSONObject()
                                            .put("type", "base64")
                                            .put("media_type", mime)
                                            .put("data", b64)
                                    )
                                }
                            )
                        }
                        if (msg.content.isNotBlank() || validImages.isEmpty()) {
                            contentArr.put(JSONObject().put("type", "text").put("text", msg.content.ifBlank { " " }))
                        }
                    }
                }
            }
            if (msgs.length() == 0) {
                msgs.put(
                    JSONObject().put("role", "user").put(
                        "content",
                        JSONArray().put(JSONObject().put("type", "text").put("text", "Hello"))
                    )
                )
            }
            put("messages", msgs)
            if (request.tools.isNotEmpty()) {
                val toolsArr = JSONArray()
                request.tools.forEach { t ->
                    toolsArr.put(JSONObject().apply {
                        put("name", t.toolId)
                        put("description", t.description)
                        put("input_schema", t.parametersJsonSchema)
                    })
                }
                put("tools", toolsArr)
            }
        }

        val req = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .apply {
                if (key.isNotEmpty()) header("x-api-key", key)
            }
            .header("anthropic-version", "2023-06-01")
            .header("Content-Type", "application/json")
            .build()

        try {
            httpClient.executeCancellable(req) { r ->
                if (!r.isSuccessful) {
                    val err = runCatching { r.body?.string().orEmpty().take(400) }.getOrDefault("")
                    val retryAfter = r.header("Retry-After")?.toLongOrNull()
                        ?: com.example.ai.models.AgentErrorMapper.extractRetryAfterSeconds(err)
                    val status = when (r.code) {
                        401, 403 -> ConnectionStatus.AUTHENTICATION_FAILED
                        429 -> ConnectionStatus.RATE_LIMITED
                        404 -> ConnectionStatus.MODEL_UNAVAILABLE
                        400, 422 -> ConnectionStatus.CAPABILITY_MISMATCH
                        else -> ConnectionStatus.PROVIDER_UNAVAILABLE
                    }
                    emit(
                        UnifiedStreamEvent.Failed(
                            message = "HTTP ${r.code}: ${SecurityGuards.redactSecrets(err)}",
                            status = status,
                            isRetryable = r.code == 429 || r.code >= 500,
                            retryAfterSeconds = retryAfter
                        )
                    )
                    return@executeCancellable
                }
                val stream = r.body?.byteStream() ?: run {
                    emit(UnifiedStreamEvent.Failed("Empty response stream", ConnectionStatus.PROVIDER_UNAVAILABLE, isRetryable = true))
                    return@executeCancellable
                }
                val textAcc = StringBuilder()
                var inTokens = 0
                var outTokens = 0
                var activeToolId: String? = null
                var activeCallId: String? = null
                val activeToolArgs = StringBuilder()
                var lastFinishReason = "stop"

                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        currentCoroutineContext().ensureActive()
                        val trimmed = line?.trim().orEmpty()
                        if (!trimmed.startsWith("data:")) continue
                        val data = trimmed.removePrefix("data:").trim()
                        val json = runCatching { JSONObject(data) }.getOrNull() ?: continue
                        when (json.optString("type")) {
                            "message_start" -> {
                                inTokens = json.optJSONObject("message")?.optJSONObject("usage")?.optInt("input_tokens", 0) ?: 0
                            }
                            "content_block_start" -> {
                                val block = json.optJSONObject("content_block")
                                if (block?.optString("type") == "tool_use") {
                                    activeCallId = block.optString("id", "call_${UUID.randomUUID().toString().take(8)}")
                                    activeToolId = block.optString("name", "")
                                    activeToolArgs.clear()
                                }
                            }
                            "content_block_delta" -> {
                                val delta = json.optJSONObject("delta")
                                when (delta?.optString("type")) {
                                    "thinking_delta" -> {
                                        val thinking = delta.optString("thinking", "")
                                        if (thinking.isNotEmpty()) {
                                            emit(UnifiedStreamEvent.ReasoningDelta(thinking))
                                        }
                                    }
                                    "text_delta" -> {
                                        val txt = delta.optString("text", "")
                                        if (txt.isNotEmpty()) {
                                            textAcc.append(txt)
                                            emit(UnifiedStreamEvent.TextDelta(txt))
                                        }
                                    }
                                    "input_json_delta" -> {
                                        activeToolArgs.append(delta.optString("partial_json", ""))
                                    }
                                }
                            }
                            "content_block_stop" -> {
                                if (!activeToolId.isNullOrBlank()) {
                                    emit(
                                        UnifiedStreamEvent.ToolCallRequested(
                                            UnifiedToolCall(
                                                callId = activeCallId ?: "call_0",
                                                toolId = activeToolId!!,
                                                argumentsJson = activeToolArgs.toString().ifBlank { "{}" }
                                            )
                                        )
                                    )
                                }
                                activeToolId = null
                                activeCallId = null
                                activeToolArgs.clear()
                            }
                            "message_delta" -> {
                                val stopReason = json.optJSONObject("delta")?.optString("stop_reason", "")
                                    ?.takeIf { it.isNotBlank() && it != "null" }
                                if (stopReason != null) {
                                    lastFinishReason = if (stopReason.equals("max_tokens", ignoreCase = true)) {
                                        "length"
                                    } else {
                                        stopReason
                                    }
                                }
                                outTokens = json.optJSONObject("usage")?.optInt("output_tokens", outTokens) ?: outTokens
                            }
                        }
                    }
                }

                if (inTokens > 0 || outTokens > 0) {
                    emit(
                        UnifiedStreamEvent.UsageReported(
                            inputTokens = inTokens,
                            outputTokens = outTokens,
                            totalTokens = inTokens + outTokens,
                            isEstimated = false
                        )
                    )
                } else {
                    val estIn = TokenPolicyEngine.estimateTokens(request.messages.joinToString { it.content })
                    val estOut = TokenPolicyEngine.estimateTokens(textAcc.toString())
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
                    message = SecurityGuards.redactSecrets(e.localizedMessage ?: "Anthropic network error"),
                    status = ConnectionStatus.PROVIDER_UNAVAILABLE,
                    isRetryable = true
                )
            )
        }
    }.flowOn(Dispatchers.IO)

    override suspend fun testConnection(
        connection: ProviderConnectionEntity,
        decryptedApiKey: String?
    ): ConnectionTestResult = withContext(Dispatchers.IO) {
        val isCustom = connection.providerType == ProviderType.CUSTOM.name
        val key = decryptedApiKey?.trim().orEmpty()
        if (!isCustom && key.isEmpty()) return@withContext ConnectionTestResult(ConnectionStatus.NOT_CONFIGURED, "Missing API key")
        val url = resolveMessagesUrl(connection)
        val validation = SecurityGuards.validateWebUrl(url, allowHttpForCustomApi = isCustom)
        if (validation is SecurityGuards.UrlValidationResult.Invalid) {
            return@withContext ConnectionTestResult(ConnectionStatus.CONFIGURATION_ERROR, validation.reason)
        }
        val body = JSONObject().apply {
            put("model", connection.defaultModelId)
            put("max_tokens", 8)
            put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "Hi")))
        }
        val req = Request.Builder()
            .url(url)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .apply {
                if (key.isNotEmpty()) header("x-api-key", key)
            }
            .header("anthropic-version", "2023-06-01")
            .build()
        try {
            httpClient.newCall(req).execute().use { resp ->
                when {
                    resp.isSuccessful -> ConnectionTestResult(
                        ConnectionStatus.CONNECTION_OK,
                        if (isCustom) "Custom Anthropic endpoint verified" else "Authenticated with Anthropic Claude",
                        if (isCustom) listOf(connection.defaultModelId) else ProviderType.ANTHROPIC.defaultModels
                    )
                    resp.code == 401 || resp.code == 403 -> ConnectionTestResult(
                        ConnectionStatus.AUTHENTICATION_FAILED,
                        "Invalid Anthropic API key (HTTP ${resp.code})"
                    )
                    resp.code == 429 -> ConnectionTestResult(ConnectionStatus.RATE_LIMITED, "Rate limited")
                    else -> ConnectionTestResult(ConnectionStatus.PROVIDER_UNAVAILABLE, "HTTP ${resp.code}")
                }
            }
        } catch (e: Exception) {
            ConnectionTestResult(
                ConnectionStatus.PROVIDER_UNAVAILABLE,
                SecurityGuards.redactSecrets(e.localizedMessage ?: "Network error")
            )
        }
    }

    override suspend fun fetchModels(
        connection: ProviderConnectionEntity,
        decryptedApiKey: String?
    ): List<String> = ProviderType.ANTHROPIC.defaultModels
}
