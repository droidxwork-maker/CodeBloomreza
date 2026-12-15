package com.example.tool.impl

import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.net.Uri
import com.example.ai.providers.ImageGenerationRepository
import com.example.ai.providers.ImageServiceProtocolHelpers
import com.example.ai.providers.ProviderRepository
import com.example.file.FileAccessRepository
import com.example.security.SecurityGuards
import com.example.tool.engine.AgentTool
import com.example.tool.engine.RiskLevel
import com.example.tool.engine.ToolCategory
import com.example.tool.engine.ToolExecutionContext
import com.example.tool.engine.ToolExecutionOutput
import com.example.tool.engine.ToolExecutionType
import com.example.tool.engine.ToolManifest
import com.example.tool.engine.VerificationStrategy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.FileOutputStream
import java.net.InetAddress
import java.net.URL
import java.util.UUID
import java.util.concurrent.TimeUnit

private fun netAiSchema(
    props: Map<String, JSONObject>,
    required: List<String> = emptyList()
): JSONObject {
    val p = JSONObject()
    props.forEach { (k, v) -> p.put(k, v) }
    return JSONObject()
        .put("type", "object")
        .put("properties", p)
        .put("required", JSONArray(required))
}

fun buildNetworkAndAiTools(
    fileRepo: FileAccessRepository,
    providerRepository: ProviderRepository? = null,
    imageGenRepository: ImageGenerationRepository? = null
): List<AgentTool> = listOf(

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "http_api_request",
            displayName = "HTTP / REST API Client",
            description = "Executes a verified HTTPS REST or webhook request with optional nested headers, query_params, and JSON/text body.",
            category = ToolCategory.NETWORK,
            executionType = ToolExecutionType.LOCAL_LIBRARY,
            inputSchema = netAiSchema(
                props = mapOf(
                    "url" to JSONObject().put("type", "string").put("description", "Public HTTPS endpoint URL"),
                    "method" to JSONObject()
                        .put("type", "string")
                        .put("enum", JSONArray(listOf("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD")))
                        .put("description", "HTTP method (default GET)"),
                    "headers" to JSONObject()
                        .put("type", "object")
                        .put(
                            "properties",
                            JSONObject()
                                .put("Accept", JSONObject().put("type", "string").put("description", "Accept header"))
                                .put("Content-Type", JSONObject().put("type", "string").put("description", "Content-Type header"))
                                .put("Authorization", JSONObject().put("type", "string").put("description", "Optional Authorization header"))
                                .put("User-Agent", JSONObject().put("type", "string").put("description", "Optional User-Agent header"))
                        )
                        .put("description", "Optional HTTP headers map"),
                    "query_params" to JSONObject()
                        .put("type", "object")
                        .put(
                            "properties",
                            JSONObject()
                                .put("q", JSONObject().put("type", "string").put("description", "Query parameter"))
                                .put("limit", JSONObject().put("type", "string").put("description", "Limit parameter"))
                        )
                        .put("description", "Optional query parameters key-value object appended to URL"),
                    "body" to JSONObject().put("type", "string").put("description", "Optional raw JSON or text payload for POST/PUT/PATCH/DELETE"),
                    "content_type" to JSONObject().put("type", "string").put("description", "Request MIME type (default application/json; charset=utf-8)"),
                    "timeout_ms" to JSONObject().put("type", "integer").put("description", "Timeout in milliseconds (default 15000, max 30000)")
                ),
                required = listOf("url")
            ),
            riskLevel = RiskLevel.MEDIUM_RISK,
            networkRequirement = true,
            offlineCapable = false,
            verificationStrategy = VerificationStrategy.HTTP_RESPONSE_OBSERVED
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput = withContext(Dispatchers.IO) {
            val rawUrl = args.optString("url", "").trim()
            val method = args.optString("method", "GET").uppercase().ifBlank { "GET" }
            val timeoutMs = args.optLong("timeout_ms", 15_000L).coerceIn(2_000L, 30_000L)

            val baseBuilder = Uri.parse(rawUrl).buildUpon()
            val queryObj = args.optJSONObject("query_params")
            if (queryObj != null) {
                val keys = queryObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = queryObj.opt(k)?.toString() ?: ""
                    if (k.isNotBlank()) baseBuilder.appendQueryParameter(k, v)
                }
            }
            var currentUrl = baseBuilder.build().toString()

            val publicOnlyDns = object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    val check = SecurityGuards.validatePublicResolvedIps(hostname)
                    if (check is SecurityGuards.UrlValidationResult.Invalid) {
                        throw SecurityException(check.reason)
                    }
                    return Dns.SYSTEM.lookup(hostname)
                }
            }

            val client = OkHttpClient.Builder()
                .dns(publicOnlyDns)
                .followRedirects(false)
                .followSslRedirects(false)
                .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .writeTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .build()

            val headerMap = linkedMapOf<String, String>()
            val hdrObj = args.optJSONObject("headers")
            if (hdrObj != null) {
                val hKeys = hdrObj.keys()
                while (hKeys.hasNext()) {
                    val k = hKeys.next()
                    val v = hdrObj.opt(k)?.toString() ?: ""
                    if (k.isNotBlank() && v.isNotBlank()) headerMap[k] = v
                }
            }
            val contentType = headerMap["Content-Type"]
                ?: args.optString("content_type", "application/json; charset=utf-8")
                    .ifBlank { "application/json; charset=utf-8" }
            val rawBody = args.optString("body", "")

            runCatching {
                var hops = 0
                while (true) {
                    val validation = SecurityGuards.validateWebUrl(currentUrl)
                    if (validation is SecurityGuards.UrlValidationResult.Invalid) {
                        throw SecurityException(validation.reason)
                    }
                    val host = URL(currentUrl).host
                    val dnsCheck = SecurityGuards.validatePublicResolvedIps(host)
                    if (dnsCheck is SecurityGuards.UrlValidationResult.Invalid) {
                        throw SecurityException(dnsCheck.reason)
                    }

                    val reqBuilder = Request.Builder().url(currentUrl)
                    headerMap.forEach { (k, v) -> reqBuilder.header(k, v) }
                    if (!headerMap.containsKey("User-Agent")) {
                        reqBuilder.header("User-Agent", "MyPersonalAgent/1.0 Android")
                    }

                    val reqBody = when (method) {
                        "GET", "HEAD" -> null
                        else -> rawBody.toRequestBody(contentType.toMediaTypeOrNull())
                    }
                    reqBuilder.method(method, reqBody)

                    client.newCall(reqBuilder.build()).execute().use { resp ->
                        if (resp.isRedirect && hops < 4) {
                            val loc = resp.header("Location")?.trim()
                            if (!loc.isNullOrBlank()) {
                                currentUrl = URL(URL(currentUrl), loc).toString()
                                hops++
                                return@use
                            }
                        }

                        val statusCode = resp.code
                        val bodyBytes = resp.body?.bytes() ?: ByteArray(0)
                        val bodyText = bodyBytes.take(64_000).toByteArray().toString(Charsets.UTF_8)
                        val respHeaders = JSONObject()
                        resp.headers.names().take(20).forEach { name ->
                            respHeaders.put(name, resp.header(name).orEmpty())
                        }
                        val ok = statusCode in 200..399
                        val json = JSONObject()
                            .put("status_code", statusCode)
                            .put("final_url", currentUrl)
                            .put("method", method)
                            .put("headers", respHeaders)
                            .put("body_length", bodyBytes.size)
                            .put("body", SecurityGuards.redactSecrets(bodyText.take(12_000)))

                        return@withContext ToolExecutionOutput(
                            callId = context.executionId,
                            executionId = context.executionId,
                            success = ok,
                            structuredJson = json,
                            summaryForUser = "$method ${URL(currentUrl).host} -> HTTP $statusCode (${bodyBytes.size} B)",
                            summaryForModel = SecurityGuards.wrapUntrustedContent("http:$currentUrl", json.toString()),
                            targetPathOrScope = currentUrl,
                            evidenceJson = JSONObject().put("status_code", statusCode).put("url", currentUrl),
                            errorMessage = if (ok) null else "HTTP $statusCode"
                        )
                    }
                }
                @Suppress("UNREACHABLE_CODE")
                error("Unreachable")
            }.getOrElse { e ->
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = false,
                    structuredJson = JSONObject().put("error", e.message ?: "Request failed"),
                    summaryForUser = "HTTP request failed: ${e.message}",
                    summaryForModel = SecurityGuards.redactSecrets(e.message ?: "HTTP request failed"),
                    targetPathOrScope = currentUrl,
                    errorMessage = SecurityGuards.redactSecrets(e.message ?: "HTTP request failed")
                )
            }
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "generate_image",
            displayName = "Generate AI Image",
            description = "Generates an image from a descriptive prompt using the active configured Image Service (or free keyless Pollinations.ai automatically when no image service is configured) and saves a PNG in workspace.",
            category = ToolCategory.IMAGE,
            executionType = ToolExecutionType.AI_MODEL,
            inputSchema = netAiSchema(
                props = mapOf(
                    "prompt" to JSONObject().put("type", "string").put("description", "Detailed visual description of the image to generate"),
                    "output_relative_path" to JSONObject().put("type", "string").put("description", "Optional workspace relative path (default images/gen_<id>.png)"),
                    "service_id" to JSONObject().put("type", "string").put("description", "Optional dedicated image service ID or name, or 'pollinations_free'"),
                    "model_id" to JSONObject().put("type", "string").put("description", "Optional model ID override for the chosen image service (e.g. 'flux', 'gpt-image-1', 'gemini-2.5-flash-image')"),
                    "width" to JSONObject().put("type", "integer").put("description", "Optional image width in pixels (default 1024)"),
                    "height" to JSONObject().put("type", "integer").put("description", "Optional image height in pixels (default 1024)")
                ),
                required = listOf("prompt")
            ),
            riskLevel = RiskLevel.LOW_RISK,
            networkRequirement = true,
            offlineCapable = false,
            verificationStrategy = VerificationStrategy.FILE_EXISTS_AND_SIZE
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput = withContext(Dispatchers.IO) {
            val prompt = args.optString("prompt", "").trim()
            if (prompt.isEmpty()) {
                return@withContext ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = false,
                    structuredJson = JSONObject(),
                    summaryForUser = "Image prompt cannot be empty.",
                    summaryForModel = "Empty image prompt",
                    errorMessage = "Empty prompt"
                )
            }

            val defaultRel = "images/gen_${UUID.randomUUID().toString().take(8)}.png"
            val requestedRel = args.optString("output_relative_path", "").trim().ifBlank { defaultRel }
            val outFile = fileRepo.resolveWritableFile(requestedRel)
                ?: return@withContext ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = false,
                    structuredJson = JSONObject(),
                    summaryForUser = "Invalid output path.",
                    summaryForModel = "Path traversal blocked",
                    errorMessage = "Invalid output path"
                )

            val serviceIdArg = args.optString("service_id", "").trim().takeIf { it.isNotBlank() }
            val modelIdArg = args.optString("model_id", "").trim().takeIf { it.isNotBlank() }
            val widthArg = if (args.has("width")) args.optInt("width", 1024) else null
            val heightArg = if (args.has("height")) args.optInt("height", 1024) else null

            try {
                val payload = withTimeout(70_000L) {
                    if (imageGenRepository != null) {
                        imageGenRepository.generateImage(
                            prompt = prompt,
                            serviceId = serviceIdArg,
                            modelId = modelIdArg,
                            width = widthArg,
                            height = heightArg
                        ).getOrThrow()
                    } else {
                        val repo = providerRepository
                            ?: throw IllegalStateException("Image generation repository is unavailable.")
                        val (bytes, usedModel) = repo.generateGeminiImage(prompt).getOrThrow()
                        com.example.ai.providers.GeneratedImagePayload(
                            bytes = bytes,
                            serviceId = "gemini_legacy",
                            serviceName = "Gemini",
                            modelId = usedModel,
                            isFreeFallback = false
                        )
                    }
                }
                val bitmap = BitmapFactory.decodeByteArray(payload.bytes, 0, payload.bytes.size)
                    ?: throw IllegalStateException("Returned payload was not a valid image.")

                outFile.parentFile?.mkdirs()
                FileOutputStream(outFile).use { fos ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
                }
                val relPath = outFile.relativeTo(fileRepo.workspaceDir).path
                val json = JSONObject()
                    .put("output_path", relPath)
                    .put("width", bitmap.width)
                    .put("height", bitmap.height)
                    .put("size_bytes", outFile.length())
                    .put("service_id", payload.serviceId)
                    .put("service_name", payload.serviceName)
                    .put("model", payload.modelId)
                    .put("is_free_fallback", payload.isFreeFallback)

                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = true,
                    structuredJson = json,
                    summaryForUser = "Generated ${bitmap.width}x${bitmap.height} image (${payload.serviceName} / ${payload.modelId}) at ~/$relPath",
                    summaryForModel = json.toString(),
                    targetPathOrScope = relPath,
                    evidenceJson = json
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = false,
                    structuredJson = JSONObject().put("error", e.localizedMessage ?: "Image generation failed"),
                    summaryForUser = "Image generation failed: ${e.localizedMessage}",
                    summaryForModel = e.localizedMessage ?: "Image generation failed",
                    targetPathOrScope = requestedRel,
                    errorMessage = e.localizedMessage
                )
            }
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "list_image_services",
            displayName = "List Image Generation Services",
            description = "Inspects all dedicated image generation services configured by the user (keys stay masked), active service/model, available models, and the free keyless Pollinations.ai fallback.",
            category = ToolCategory.IMAGE,
            executionType = ToolExecutionType.LOCAL_LIBRARY,
            inputSchema = netAiSchema(
                props = mapOf(
                    "refresh" to JSONObject().put("type", "boolean").put("description", "Set true to fetch latest model lists from endpoints before returning (default false)")
                )
            ),
            riskLevel = RiskLevel.READ_ONLY,
            networkRequirement = false,
            offlineCapable = true,
            verificationStrategy = VerificationStrategy.NONE_READ_ONLY
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput = withContext(Dispatchers.IO) {
            val repo = imageGenRepository
                ?: return@withContext ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = false,
                    structuredJson = JSONObject().put("error", "Image service repository unavailable"),
                    summaryForUser = "Image service repository unavailable.",
                    summaryForModel = "Image service repository unavailable",
                    errorMessage = "Image service repository unavailable"
                )
            val shouldRefresh = args.optBoolean("refresh", false)
            val snapshot = repo.listServicesStatus(refreshRemoteModels = shouldRefresh)

            val servicesArr = JSONArray()
            snapshot.services.forEach { svc ->
                val models = ImageServiceProtocolHelpers.parseModelsArrayJson(svc.availableModelsJson)
                servicesArr.put(
                    JSONObject()
                        .put("service_id", svc.id)
                        .put("display_name", svc.displayName)
                        .put("service_type", svc.serviceType)
                        .put("default_model", svc.defaultModelId)
                        .put("is_default", svc.isDefault)
                        .put("has_credentials", repo.hasValidCredentials(svc))
                        .put("status", svc.connectionStatus)
                        .put("models", JSONArray(models))
                )
            }

            val root = JSONObject()
                .put("active_service_id", snapshot.activeServiceId)
                .put("active_service_name", snapshot.activeServiceName)
                .put("active_model", snapshot.activeModelId)
                .put("using_free_pollinations_fallback", snapshot.isUsingPollinationsFallback)
                .put(
                    "pollinations_fallback",
                    JSONObject()
                        .put("service_id", ImageServiceProtocolHelpers.POLLINATIONS_SERVICE_ID)
                        .put("display_name", ImageServiceProtocolHelpers.POLLINATIONS_DISPLAY_NAME)
                        .put("requires_api_key", false)
                        .put("models", JSONArray(snapshot.pollinationsModels))
                )
                .put("configured_services", servicesArr)

            ToolExecutionOutput(
                callId = context.executionId,
                executionId = context.executionId,
                success = true,
                structuredJson = root,
                summaryForUser = "Active image service: ${snapshot.activeServiceName} (${snapshot.activeModelId}) • ${snapshot.services.size} custom service(s)",
                summaryForModel = root.toString(),
                targetPathOrScope = snapshot.activeServiceId
            )
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "select_image_service",
            displayName = "Select Image Service / Model",
            description = "Switches the active dedicated image generation service and/or model (including 'pollinations_free' for keyless generation) and optionally refreshes its model list.",
            category = ToolCategory.IMAGE,
            executionType = ToolExecutionType.LOCAL_LIBRARY,
            inputSchema = netAiSchema(
                props = mapOf(
                    "service_id" to JSONObject().put("type", "string").put("description", "Service ID or display name from list_image_services, or 'pollinations_free'"),
                    "model_id" to JSONObject().put("type", "string").put("description", "Optional model ID to set as active default for that image service"),
                    "refresh_models" to JSONObject().put("type", "boolean").put("description", "Set true to refresh remote models for the selected service (default false)")
                ),
                required = listOf("service_id")
            ),
            riskLevel = RiskLevel.LOW_RISK,
            networkRequirement = false,
            offlineCapable = true,
            verificationStrategy = VerificationStrategy.STATE_PERSISTED
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput = withContext(Dispatchers.IO) {
            val repo = imageGenRepository
                ?: return@withContext ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = false,
                    structuredJson = JSONObject().put("error", "Image service repository unavailable"),
                    summaryForUser = "Image service repository unavailable.",
                    summaryForModel = "Image service repository unavailable",
                    errorMessage = "Image service repository unavailable"
                )
            val serviceArg = args.optString("service_id", "").trim()
            if (serviceArg.isEmpty()) {
                return@withContext ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = false,
                    structuredJson = JSONObject().put("error", "service_id is required"),
                    summaryForUser = "service_id is required.",
                    summaryForModel = "service_id is required",
                    errorMessage = "service_id is required"
                )
            }
            val modelArg = args.optString("model_id", "").trim().takeIf { it.isNotBlank() }
            val refresh = args.optBoolean("refresh_models", false)

            val res = repo.selectServiceAndModel(
                serviceIdOrName = serviceArg,
                modelId = modelArg,
                refreshModelsFirst = refresh
            )
            res.fold(
                onSuccess = { snap ->
                    val json = JSONObject()
                        .put("active_service_id", snap.activeServiceId)
                        .put("active_service_name", snap.activeServiceName)
                        .put("active_model", snap.activeModelId)
                        .put("using_free_pollinations_fallback", snap.isUsingPollinationsFallback)
                    ToolExecutionOutput(
                        callId = context.executionId,
                        executionId = context.executionId,
                        success = true,
                        structuredJson = json,
                        summaryForUser = "Switched image generator to ${snap.activeServiceName} (${snap.activeModelId})",
                        summaryForModel = json.toString(),
                        targetPathOrScope = snap.activeServiceId,
                        evidenceJson = json
                    )
                },
                onFailure = { err ->
                    ToolExecutionOutput(
                        callId = context.executionId,
                        executionId = context.executionId,
                        success = false,
                        structuredJson = JSONObject().put("error", err.message ?: "Selection failed"),
                        summaryForUser = "Could not switch image service: ${err.message}",
                        summaryForModel = err.message ?: "Selection failed",
                        targetPathOrScope = serviceArg,
                        errorMessage = err.message
                    )
                }
            )
        }
    }
)
