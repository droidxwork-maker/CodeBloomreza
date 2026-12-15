package com.example.ai.providers

import com.example.ai.models.CapabilityRegistry
import com.example.ai.models.CapabilitySupport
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

/**
 * Real SSE Streaming & Tool-Calling Adapter for OpenAI, Mistral AI, Groq, OpenRouter,
 * and Custom OpenAI-compatible endpoints.
 */
class OpenAiCompatibleAdapter(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()
) : AiProviderAdapter {

    override val supportedTypes: Set<ProviderType> = setOf(
        ProviderType.OPENAI,
        ProviderType.MISTRAL,
        ProviderType.GROQ,
        ProviderType.OPENROUTER,
        ProviderType.OPENAI_COMPATIBLE,
        ProviderType.CUSTOM
    )

    private fun isCustomEndpointType(type: ProviderType): Boolean =
        type == ProviderType.OPENAI_COMPATIBLE || type == ProviderType.CUSTOM

    private fun resolveChatUrl(connection: ProviderConnectionEntity): String {
        val base = connection.baseUrl.trimEnd('/')
        val path = CustomApiProtocol.stripPrefix(connection.customEndpointPath)
            .trimStart('/')
            .ifBlank { "chat/completions" }
        return if (base.endsWith(path)) base else "$base/$path"
    }

    private fun resolveModelsUrl(connection: ProviderConnectionEntity): String {
        val base = connection.baseUrl.trimEnd('/')
        return "$base/models"
    }

    private fun resolveType(connection: ProviderConnectionEntity): ProviderType =
        runCatching { ProviderType.valueOf(connection.providerType) }.getOrDefault(ProviderType.OPENAI_COMPATIBLE)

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
        val providerType = resolveType(connection)
        val key = decryptedApiKey?.trim().orEmpty()
        if (!isCustomEndpointType(providerType) && key.isEmpty()) {
            emit(
                UnifiedStreamEvent.Failed(
                    message = "Missing API Key for ${connection.displayName}",
                    status = ConnectionStatus.NOT_CONFIGURED
                )
            )
            return@flow
        }

        val url = resolveChatUrl(connection)
        val urlValidation = SecurityGuards.validateWebUrl(
            url,
            allowHttpForCustomApi = isCustomEndpointType(providerType)
        )
        if (urlValidation is SecurityGuards.UrlValidationResult.Invalid) {
            emit(
                UnifiedStreamEvent.Failed(
                    message = "Unsafe endpoint URL: ${urlValidation.reason}",
                    status = ConnectionStatus.CONFIGURATION_ERROR
                )
            )
            return@flow
        }

        val capabilities = CapabilityRegistry.resolve(providerType, request.modelId)
        val bodyJson = JSONObject().apply {
            put("model", request.modelId)
            put("stream", true)
            if (providerType == ProviderType.OPENAI || providerType == ProviderType.OPENROUTER) {
                put("stream_options", JSONObject().put("include_usage", true))
            }
            if ("temperature" !in capabilities.unsupportedParameters) {
                put("temperature", request.temperature.toDouble())
            }
            put("max_tokens", request.maxOutputTokens.coerceAtMost(capabilities.maxOutputTokens))

            val messagesArray = JSONArray()
            if (request.systemInstruction.isNotBlank()) {
                messagesArray.put(JSONObject().apply {
                    put("role", "system")
                    put("content", request.systemInstruction)
                })
            }
            request.messages.filter { it.role != "system" && it.role != "error" }.forEach { msg ->
                when (msg.role) {
                    "assistant" -> {
                        val obj = JSONObject().put("role", "assistant")
                        if (msg.content.isNotBlank()) obj.put("content", msg.content)
                        if (msg.toolCalls.isNotEmpty()) {
                            val callsArr = JSONArray()
                            msg.toolCalls.forEach { tc ->
                                callsArr.put(JSONObject().apply {
                                    put("id", tc.callId)
                                    put("type", "function")
                                    put("function", JSONObject().apply {
                                        put("name", tc.toolId)
                                        put("arguments", tc.argumentsJson)
                                    })
                                })
                            }
                            obj.put("tool_calls", callsArr)
                        }
                        messagesArray.put(obj)
                    }
                    "tool" -> {
                        messagesArray.put(JSONObject().apply {
                            put("role", "tool")
                            put("tool_call_id", msg.toolCallId ?: "call_0")
                            if (!msg.toolName.isNullOrBlank()) put("name", msg.toolName)
                            put("content", msg.content)
                        })
                    }
                    else -> {
                        val validImages = msg.imageBytesList.filter { it.isNotEmpty() }
                        if (validImages.isNotEmpty()) {
                            val partsArr = JSONArray()
                            if (msg.content.isNotBlank()) {
                                partsArr.put(
                                    JSONObject()
                                        .put("type", "text")
                                        .put("text", msg.content)
                                )
                            } else {
                                partsArr.put(
                                    JSONObject()
                                        .put("type", "text")
                                        .put("text", "Analyze the attached image(s).")
                                )
                            }
                            validImages.forEach { imgBytes ->
                                val mime = detectImageMimeType(imgBytes)
                                val b64 = Base64.getEncoder().encodeToString(imgBytes)
                                partsArr.put(
                                    JSONObject().apply {
                                        put("type", "image_url")
                                        put("image_url", JSONObject().put("url", "data:$mime;base64,$b64"))
                                    }
                                )
                            }
                            messagesArray.put(JSONObject().apply {
                                put("role", "user")
                                put("content", partsArr)
                            })
                        } else {
                            messagesArray.put(JSONObject().apply {
                                put("role", "user")
                                put("content", msg.content)
                            })
                        }
                    }
                }
            }
            put("messages", messagesArray)

            if (request.tools.isNotEmpty() && capabilities.supportsToolCalling != CapabilitySupport.UNSUPPORTED) {
                val toolsArr = JSONArray()
                request.tools.forEach { tool ->
                    toolsArr.put(JSONObject().apply {
                        put("type", "function")
                        put("function", JSONObject().apply {
                            put("name", tool.toolId)
                            put("description", tool.description)
                            put("parameters", tool.parametersJsonSchema)
                        })
                    })
                }
                put("tools", toolsArr)
            }
        }

        val httpRequestBuilder = Request.Builder()
            .url(url)
            .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("Accept", "text/event-stream")
            .header("Content-Type", "application/json")

        if (key.isNotEmpty()) {
            httpRequestBuilder.header("Authorization", "Bearer $key")
        }
        if (providerType == ProviderType.OPENROUTER) {
            httpRequestBuilder.header("HTTP-Referer", "https://rezacompany.agent")
            httpRequestBuilder.header("X-Title", "My Personal Agent")
        }

        try {
            httpClient.executeCancellable(httpRequestBuilder.build()) { resp ->
                if (!resp.isSuccessful) {
                    val errBody = runCatching { resp.body?.string().orEmpty().take(400) }.getOrDefault("")
                    val retryAfter = resp.header("Retry-After")?.toLongOrNull()
                    val status = when (resp.code) {
                        401, 403 -> ConnectionStatus.AUTHENTICATION_FAILED
                        429 -> ConnectionStatus.RATE_LIMITED
                        404 -> ConnectionStatus.MODEL_UNAVAILABLE
                        400, 422 -> ConnectionStatus.CAPABILITY_MISMATCH
                        else -> ConnectionStatus.PROVIDER_UNAVAILABLE
                    }
                    emit(
                        UnifiedStreamEvent.Failed(
                            message = "HTTP ${resp.code}: ${SecurityGuards.redactSecrets(errBody.ifBlank { resp.message })}",
                            status = status,
                            isRetryable = resp.code == 429 || resp.code >= 500,
                            retryAfterSeconds = retryAfter
                        )
                    )
                    return@executeCancellable
                }

                val bodyStream = resp.body?.byteStream() ?: run {
                    emit(UnifiedStreamEvent.Failed("Empty response stream", ConnectionStatus.PROVIDER_UNAVAILABLE))
                    return@executeCancellable
                }

                val accumulatedText = StringBuilder()
                val accumulatedReasoning = StringBuilder()
                val pendingToolCalls = linkedMapOf<Int, Triple<String, String, StringBuilder>>()
                var reportedUsage = false
                var lastFinishReason = "stop"

                BufferedReader(InputStreamReader(bodyStream, Charsets.UTF_8)).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        currentCoroutineContext().ensureActive()
                        val trimmed = line?.trim().orEmpty()
                        if (!trimmed.startsWith("data:")) continue
                        val data = trimmed.removePrefix("data:").trim()
                        if (data == "[DONE]") break
                        if (data.isEmpty()) continue

                        val json = runCatching { JSONObject(data) }.getOrNull() ?: continue
                        val usage = json.optJSONObject("usage")
                        if (usage != null) {
                            val inTok = usage.optInt("prompt_tokens", 0)
                            val outTok = usage.optInt("completion_tokens", 0)
                            val totTok = usage.optInt("total_tokens", inTok + outTok)
                            if (totTok > 0) {
                                reportedUsage = true
                                emit(
                                    UnifiedStreamEvent.UsageReported(
                                        inputTokens = inTok,
                                        outputTokens = outTok,
                                        totalTokens = totTok,
                                        isEstimated = false
                                    )
                                )
                            }
                        }

                        val choices = json.optJSONArray("choices") ?: continue
                        if (choices.length() == 0) continue
                        val choice = choices.optJSONObject(0) ?: continue
                        choice.optString("finish_reason", "")
                            .takeIf { it.isNotBlank() && it != "null" }
                            ?.let { lastFinishReason = it }
                        val delta = choice.optJSONObject("delta") ?: choice.optJSONObject("message") ?: continue

                        val reasoningDelta = delta.optString("reasoning_content", "")
                            .takeIf { it.isNotEmpty() && it != "null" }
                            ?: delta.optString("reasoning", "")
                                .takeIf { it.isNotEmpty() && it != "null" }
                            ?: delta.optString("thinking", "")
                                .takeIf { it.isNotEmpty() && it != "null" }
                            ?: ""
                        if (reasoningDelta.isNotEmpty()) {
                            accumulatedReasoning.append(reasoningDelta)
                            emit(UnifiedStreamEvent.ReasoningDelta(reasoningDelta))
                        }

                        val contentDelta = delta.optString("content", "")
                        if (contentDelta.isNotEmpty() && contentDelta != "null") {
                            accumulatedText.append(contentDelta)
                            emit(UnifiedStreamEvent.TextDelta(contentDelta))
                        }

                        val toolCallsDelta = delta.optJSONArray("tool_calls")
                        if (toolCallsDelta != null) {
                            for (i in 0 until toolCallsDelta.length()) {
                                val tcObj = toolCallsDelta.optJSONObject(i) ?: continue
                                val idx = tcObj.optInt("index", i)
                                val existing = pendingToolCalls[idx]
                                val rawId = tcObj.optString("id", "").takeIf { it.isNotBlank() && it != "null" }
                                val callId = rawId ?: existing?.first ?: "call_${UUID.randomUUID().toString().take(8)}"
                                val fn = tcObj.optJSONObject("function")
                                val rawFnName = fn?.optString("name", "")?.takeIf { it.isNotBlank() && it != "null" }
                                val fnName = rawFnName ?: existing?.second.orEmpty()
                                val argsDelta = fn?.optString("arguments", "")
                                    ?.takeIf { it.isNotEmpty() && it != "null" }
                                    .orEmpty()
                                val argsBuf = existing?.third ?: StringBuilder()
                                argsBuf.append(argsDelta)
                                pendingToolCalls[idx] = Triple(callId, fnName, argsBuf)
                            }
                        }
                    }
                }

                val wasTruncatedByLength = lastFinishReason.equals("length", ignoreCase = true)
                pendingToolCalls.values.forEach { (callId, name, argsBuf) ->
                    if (name.isNotBlank()) {
                        val rawArgs = argsBuf.toString().ifBlank { "{}" }
                        val isValidJson = runCatching { JSONObject(rawArgs) }.isSuccess
                        if (!wasTruncatedByLength || isValidJson) {
                            emit(
                                UnifiedStreamEvent.ToolCallRequested(
                                    UnifiedToolCall(
                                        callId = callId,
                                        toolId = name,
                                        argumentsJson = rawArgs
                                    )
                                )
                            )
                        }
                    }
                }

                if (!reportedUsage) {
                    val estIn = TokenPolicyEngine.estimateTokens(
                        request.systemInstruction + request.messages.joinToString("\n") { it.content }
                    )
                    val estOut = TokenPolicyEngine.estimateTokens(
                        accumulatedText.toString() + accumulatedReasoning.toString()
                    )
                    emit(
                        UnifiedStreamEvent.UsageReported(
                            inputTokens = estIn,
                            outputTokens = estOut,
                            totalTokens = estIn + estOut,
                            isEstimated = true
                        )
                    )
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

    override suspend fun testConnection(
        connection: ProviderConnectionEntity,
        decryptedApiKey: String?
    ): ConnectionTestResult = withContext(Dispatchers.IO) {
        val providerType = resolveType(connection)
        val key = decryptedApiKey?.trim().orEmpty()
        if (!isCustomEndpointType(providerType) && key.isEmpty()) {
            return@withContext ConnectionTestResult(
                status = ConnectionStatus.NOT_CONFIGURED,
                message = "No API key stored"
            )
        }
        val models = fetchModels(connection, decryptedApiKey)
        if (models.isNotEmpty()) {
            ConnectionTestResult(
                status = ConnectionStatus.CONNECTION_OK,
                message = "Authenticated (${models.size} models available)",
                discoveredModels = models
            )
        } else {
            // Probe chat endpoint with minimal payload to verify auth if /models is disabled on custom endpoint
            val url = resolveChatUrl(connection)
            val validation = SecurityGuards.validateWebUrl(
                url,
                allowHttpForCustomApi = isCustomEndpointType(providerType)
            )
            if (validation is SecurityGuards.UrlValidationResult.Invalid) {
                return@withContext ConnectionTestResult(
                    status = ConnectionStatus.CONFIGURATION_ERROR,
                    message = validation.reason
                )
            }
            val payload = JSONObject().apply {
                put("model", connection.defaultModelId)
                put("max_tokens", 8)
                put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "Hi")))
            }
            val req = Request.Builder()
                .url(url)
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .apply {
                    if (key.isNotEmpty()) header("Authorization", "Bearer $key")
                }
                .build()
            try {
                httpClient.newCall(req).execute().use { resp ->
                    when {
                        resp.isSuccessful -> ConnectionTestResult(
                            status = ConnectionStatus.CONNECTION_OK,
                            message = "Connection verified via model probe"
                        )
                        resp.code == 401 || resp.code == 403 -> ConnectionTestResult(
                            status = ConnectionStatus.AUTHENTICATION_FAILED,
                            message = "Authentication failed (HTTP ${resp.code})"
                        )
                        resp.code == 429 -> ConnectionTestResult(
                            status = ConnectionStatus.RATE_LIMITED,
                            message = "Rate limited (HTTP 429)"
                        )
                        else -> ConnectionTestResult(
                            status = ConnectionStatus.PROVIDER_UNAVAILABLE,
                            message = "Endpoint returned HTTP ${resp.code}"
                        )
                    }
                }
            } catch (e: Exception) {
                ConnectionTestResult(
                    status = ConnectionStatus.PROVIDER_UNAVAILABLE,
                    message = SecurityGuards.redactSecrets(e.localizedMessage ?: "Network error")
                )
            }
        }
    }

    override suspend fun fetchModels(
        connection: ProviderConnectionEntity,
        decryptedApiKey: String?
    ): List<String> = withContext(Dispatchers.IO) {
        val providerType = resolveType(connection)
        val url = resolveModelsUrl(connection)
        val validation = SecurityGuards.validateWebUrl(
            url,
            allowHttpForCustomApi = isCustomEndpointType(providerType)
        )
        if (validation is SecurityGuards.UrlValidationResult.Invalid) {
            return@withContext emptyList()
        }
        val key = decryptedApiKey?.trim().orEmpty()
        val req = Request.Builder()
            .url(url)
            .get()
            .apply {
                if (key.isNotEmpty()) header("Authorization", "Bearer $key")
                if (providerType == ProviderType.OPENROUTER) {
                    header("HTTP-Referer", "https://rezacompany.agent")
                    header("X-Title", "My Personal Agent")
                }
            }
            .build()
        try {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext emptyList()
                val body = resp.body?.string().orEmpty()
                val dataArr = JSONObject(body).optJSONArray("data") ?: return@withContext emptyList()
                val list = mutableListOf<String>()
                for (i in 0 until dataArr.length()) {
                    val id = dataArr.optJSONObject(i)?.optString("id").orEmpty()
                    if (id.isNotBlank()) list.add(id)
                }
                list.take(80)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
