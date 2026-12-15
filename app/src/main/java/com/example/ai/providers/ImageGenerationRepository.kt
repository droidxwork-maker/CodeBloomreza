package com.example.ai.providers

import com.example.ai.models.ConnectionStatus
import com.example.data.db.ImageServiceDao
import com.example.data.db.ImageServiceEntity
import com.example.security.KeystoreSecretVault
import com.example.security.SecurityGuards
import com.example.settings.SettingsPreferencesRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit

enum class ImageServiceType(
    val displayName: String,
    val defaultBaseUrl: String,
    val defaultEndpointPath: String,
    val requiresApiKey: Boolean,
    val defaultModels: List<String>
) {
    GEMINI_IMAGE(
        displayName = "Google Gemini (Image)",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
        defaultEndpointPath = "models/{model}:generateContent",
        requiresApiKey = true,
        defaultModels = listOf(
            "gemini-2.5-flash-image",
            "gemini-2.0-flash-exp-image-generation",
            "imagen-3.0-generate-002"
        )
    ),
    OPENAI_IMAGES(
        displayName = "OpenAI Images (DALL-E / GPT-Image)",
        defaultBaseUrl = "https://api.openai.com/v1",
        defaultEndpointPath = "images/generations",
        requiresApiKey = true,
        defaultModels = listOf("gpt-image-1", "dall-e-3", "dall-e-2")
    ),
    OPENROUTER_IMAGE(
        displayName = "OpenRouter Image",
        defaultBaseUrl = "https://openrouter.ai/api/v1",
        defaultEndpointPath = "chat/completions",
        requiresApiKey = true,
        defaultModels = listOf(
            "google/gemini-2.5-flash-image-preview",
            "openai/gpt-5-image-mini"
        )
    ),
    CUSTOM_IMAGE_API(
        displayName = "Custom Image API",
        defaultBaseUrl = "",
        defaultEndpointPath = "images/generations",
        requiresApiKey = false,
        defaultModels = listOf("flux", "sdxl")
    )
}

data class GeneratedImagePayload(
    val bytes: ByteArray,
    val serviceId: String,
    val serviceName: String,
    val modelId: String,
    val isFreeFallback: Boolean
)

data class ImageServicesSnapshot(
    val activeServiceId: String,
    val activeServiceName: String,
    val activeModelId: String,
    val isUsingPollinationsFallback: Boolean,
    val pollinationsModels: List<String>,
    val services: List<ImageServiceEntity>
)

object ImageServiceProtocolHelpers {
    const val POLLINATIONS_SERVICE_ID = "pollinations_free"
    const val POLLINATIONS_DISPLAY_NAME = "Pollinations.ai (Free • No Key)"
    val POLLINATIONS_DEFAULT_MODELS = listOf("flux", "turbo", "gptimage", "flux-realism", "flux-anime", "flux-3d")

    fun buildPollinationsUrl(
        prompt: String,
        model: String? = null,
        width: Int? = null,
        height: Int? = null,
        seed: Int? = null
    ): String {
        val cleanPrompt = prompt.trim().take(1200)
        val encodedPrompt = URLEncoder.encode(cleanPrompt, "UTF-8").replace("+", "%20")
        val resolvedModel = model?.trim()?.takeIf { it.isNotBlank() } ?: "flux"
        val w = (width ?: 1024).coerceIn(256, 2048)
        val h = (height ?: 1024).coerceIn(256, 2048)
        val encodedModel = URLEncoder.encode(resolvedModel, "UTF-8")
        return buildString {
            append("https://image.pollinations.ai/prompt/")
            append(encodedPrompt)
            append("?width=").append(w)
            append("&height=").append(h)
            append("&model=").append(encodedModel)
            append("&nologo=true")
            if (seed != null) {
                append("&seed=").append(seed)
            }
        }
    }

    private val relaxedJson = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parsePollinationsModelsJson(rawJson: String): List<String> {
        val trimmed = rawJson.trim()
        if (trimmed.isBlank()) return emptyList()
        val arr = runCatching { relaxedJson.parseToJsonElement(trimmed).jsonArray }.getOrNull() ?: return emptyList()
        return arr.mapNotNull { el ->
            (el as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
        }.distinct()
    }

    fun decodeBase64Image(raw: String): ByteArray? {
        val clean = raw.trim().substringAfter("base64,", raw.trim())
        if (clean.isBlank()) return null
        return runCatching { Base64.getDecoder().decode(clean) }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    fun extractGeminiImageBytes(rawJson: String): ByteArray? {
        val root = runCatching { relaxedJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return null
        // Imagen predict format
        val predictions = root["predictions"] as? JsonArray
        if (!predictions.isNullOrEmpty()) {
            val pred = predictions.firstOrNull() as? JsonObject
            val b64 = (pred?.get("bytesBase64Encoded") as? JsonPrimitive)?.contentOrNull.orEmpty()
            if (b64.isNotBlank()) {
                decodeBase64Image(b64)?.let { return it }
            }
        }
        // Gemini generateContent inlineData format
        val candidates = root["candidates"] as? JsonArray
        val firstCand = candidates?.firstOrNull() as? JsonObject
        val contentObj = firstCand?.get("content") as? JsonObject
        val parts = contentObj?.get("parts") as? JsonArray
        if (parts != null) {
            for (partEl in parts) {
                val p = partEl as? JsonObject ?: continue
                val inlineData = (p["inlineData"] ?: p["inline_data"]) as? JsonObject
                val b64 = (inlineData?.get("data") as? JsonPrimitive)?.contentOrNull.orEmpty()
                if (b64.isNotBlank()) {
                    decodeBase64Image(b64)?.let { return it }
                }
            }
        }
        return null
    }

    fun extractOpenAiImagePayload(rawJson: String): Pair<ByteArray?, String?> {
        val root = runCatching { relaxedJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return null to null
        val dataArr = root["data"] as? JsonArray
        if (!dataArr.isNullOrEmpty()) {
            val first = dataArr.firstOrNull() as? JsonObject
            val b64 = (first?.get("b64_json") as? JsonPrimitive)?.contentOrNull.orEmpty()
            if (b64.isNotBlank()) {
                decodeBase64Image(b64)?.let { return it to null }
            }
            val url = (first?.get("url") as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
            if (url.isNotBlank()) {
                return null to url
            }
        }
        val directB64 = ((root["b64_json"] as? JsonPrimitive)?.contentOrNull
            ?: (root["image"] as? JsonPrimitive)?.contentOrNull).orEmpty()
        if (directB64.isNotBlank()) {
            decodeBase64Image(directB64)?.let { return it to null }
        }
        val imagesArr = root["images"] as? JsonArray
        if (!imagesArr.isNullOrEmpty()) {
            val item = imagesArr.firstOrNull()
            when (item) {
                is JsonPrimitive -> {
                    val s = item.contentOrNull.orEmpty()
                    if (s.startsWith("http", ignoreCase = true)) return null to s
                    decodeBase64Image(s)?.let { return it to null }
                }
                is JsonObject -> {
                    val b64 = ((item["b64_json"] as? JsonPrimitive)?.contentOrNull
                        ?: (item["base64"] as? JsonPrimitive)?.contentOrNull).orEmpty()
                    if (b64.isNotBlank()) decodeBase64Image(b64)?.let { return it to null }
                    val u = (item["url"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    if (u.isNotBlank()) return null to u
                }
                else -> Unit
            }
        }
        return null to null
    }

    fun extractOpenRouterImagePayload(rawJson: String): Pair<ByteArray?, String?> {
        val root = runCatching { relaxedJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return null to null
        val choices = root["choices"] as? JsonArray
        val message = (choices?.firstOrNull() as? JsonObject)?.get("message") as? JsonObject
            ?: return extractOpenAiImagePayload(rawJson)

        val imagesArr = message["images"] as? JsonArray
        if (!imagesArr.isNullOrEmpty()) {
            val first = imagesArr.firstOrNull() as? JsonObject
            val urlStr = ((first?.get("image_url") as? JsonObject)?.get("url") as? JsonPrimitive)?.contentOrNull
                ?: (first?.get("url") as? JsonPrimitive)?.contentOrNull
                ?: ""
            if (urlStr.startsWith("data:image", ignoreCase = true)) {
                decodeBase64Image(urlStr)?.let { return it to null }
            } else if (urlStr.startsWith("http", ignoreCase = true)) {
                return null to urlStr
            }
        }
        val content = message["content"]
        if (content is JsonArray) {
            for (partEl in content) {
                val part = partEl as? JsonObject ?: continue
                val imgUrl = ((part["image_url"] as? JsonObject)?.get("url") as? JsonPrimitive)?.contentOrNull.orEmpty()
                if (imgUrl.startsWith("data:image", ignoreCase = true)) {
                    decodeBase64Image(imgUrl)?.let { return it to null }
                } else if (imgUrl.startsWith("http", ignoreCase = true)) {
                    return null to imgUrl
                }
            }
        } else if (content is JsonPrimitive) {
            val str = content.contentOrNull.orEmpty()
            val dataMatch = Regex("""data:image/[a-zA-Z0-9+.-]+;base64,[A-Za-z0-9+/=]+""").find(str)
            if (dataMatch != null) {
                decodeBase64Image(dataMatch.value)?.let { return it to null }
            }
            val urlMatch = Regex("""https?://[^\s)"']+""").find(str)
            if (urlMatch != null) {
                return null to urlMatch.value
            }
        }
        return null to null
    }

    fun parseModelsArrayJson(json: String): List<String> {
        val arr = runCatching { relaxedJson.parseToJsonElement(json).jsonArray }.getOrNull() ?: return emptyList()
        return arr.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf { s -> s.isNotBlank() } }.distinct()
    }
}

open class ImageGenerationRepository(
    private val imageServiceDao: ImageServiceDao,
    private val vault: KeystoreSecretVault,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(65, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build(),
    private val settingsRepo: SettingsPreferencesRepository? = null
) {
    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val imageServicesFlow: Flow<List<ImageServiceEntity>> = imageServiceDao.observeImageServices()

    private val _pollinationsActiveModel = MutableStateFlow("flux")
    val pollinationsActiveModel: StateFlow<String> = _pollinationsActiveModel.asStateFlow()

    private val _pollinationsModels = MutableStateFlow(ImageServiceProtocolHelpers.POLLINATIONS_DEFAULT_MODELS)
    val pollinationsModels: StateFlow<List<String>> = _pollinationsModels.asStateFlow()

    private val _preferPollinationsFallback = MutableStateFlow(false)
    val preferPollinationsFallback: StateFlow<Boolean> = _preferPollinationsFallback.asStateFlow()

    init {
        settingsRepo?.let { repo ->
            repoScope.launch {
                repo.pollinationsActiveModelFlow.collect { model ->
                    _pollinationsActiveModel.value = model
                }
            }
            repoScope.launch {
                repo.preferPollinationsFallbackFlow.collect { prefer ->
                    _preferPollinationsFallback.value = prefer
                }
            }
        }
    }

    private suspend fun isPollinationsPreferred(): Boolean {
        return settingsRepo?.preferPollinationsFallbackFlow?.first() ?: _preferPollinationsFallback.value
    }

    private suspend fun currentPollinationsModel(): String {
        return settingsRepo?.pollinationsActiveModelFlow?.first() ?: _pollinationsActiveModel.value
    }

    suspend fun saveImageService(
        id: String?,
        serviceType: ImageServiceType,
        displayName: String,
        rawApiKey: String?,
        baseUrl: String,
        customEndpointPath: String,
        defaultModelId: String,
        setAsDefault: Boolean
    ): ImageServiceEntity {
        val existing = id?.let { imageServiceDao.getById(it) }
        val existingAll = imageServiceDao.getAllSnapshot()
        val finalId = existing?.id ?: "imgsvc_${UUID.randomUUID().toString().take(8)}"
        val typeChanged = existing != null && existing.serviceType != serviceType.name

        val encryptedKey: String
        val maskedKey: String
        if (!rawApiKey.isNullOrBlank()) {
            encryptedKey = vault.encrypt(rawApiKey.trim())
            maskedKey = vault.maskKey(rawApiKey.trim())
        } else if (existing != null && !typeChanged) {
            encryptedKey = existing.encryptedApiKey
            maskedKey = existing.maskedApiKey.ifBlank {
                if (serviceType.requiresApiKey) "API Key Required" else "No Key (Optional)"
            }
        } else {
            encryptedKey = ""
            maskedKey = if (serviceType.requiresApiKey) "API Key Required" else "No Key (Optional)"
        }

        val normalizedBaseUrl = baseUrl.trim().ifBlank { serviceType.defaultBaseUrl }
        val status = when {
            encryptedKey.isNotBlank() -> ConnectionStatus.CONFIGURED.name
            !serviceType.requiresApiKey && normalizedBaseUrl.isNotBlank() -> ConnectionStatus.CONFIGURED.name
            else -> ConnectionStatus.NOT_CONFIGURED.name
        }

        val normalizedModel = defaultModelId.trim().ifBlank { serviceType.defaultModels.first() }
        val normalizedEndpoint = customEndpointPath.trim().ifBlank { serviceType.defaultEndpointPath }

        val existingModels = if (existing != null && !typeChanged) {
            ImageServiceProtocolHelpers.parseModelsArrayJson(existing.availableModelsJson)
        } else {
            emptyList()
        }
        val modelsList = if (serviceType == ImageServiceType.CUSTOM_IMAGE_API) {
            (listOf(normalizedModel) + existingModels).distinct()
        } else {
            (listOf(normalizedModel) + existingModels + serviceType.defaultModels).distinct()
        }

        val shouldBeDefault = setAsDefault || existing?.isDefault == true || existingAll.isEmpty()
        val entity = ImageServiceEntity(
            id = finalId,
            serviceType = serviceType.name,
            displayName = displayName.trim().ifBlank { serviceType.displayName },
            encryptedApiKey = encryptedKey,
            maskedApiKey = maskedKey,
            baseUrl = normalizedBaseUrl,
            customEndpointPath = normalizedEndpoint,
            defaultModelId = normalizedModel,
            isDefault = shouldBeDefault,
            connectionStatus = status,
            lastVerifiedAt = if (typeChanged) null else existing?.lastVerifiedAt,
            availableModelsJson = JSONArray(modelsList).toString(),
            createdAt = existing?.createdAt ?: System.currentTimeMillis()
        )
        imageServiceDao.upsert(entity)
        if (shouldBeDefault) {
            imageServiceDao.setDefaultImageService(finalId)
            _preferPollinationsFallback.value = false
            settingsRepo?.setPreferPollinationsFallback(false)
        }
        return entity
    }

    suspend fun setDefault(serviceId: String) {
        if (serviceId == ImageServiceProtocolHelpers.POLLINATIONS_SERVICE_ID) {
            _preferPollinationsFallback.value = true
            settingsRepo?.setPreferPollinationsFallback(true)
            imageServiceDao.setDefaultImageService("")
            return
        }
        val target = imageServiceDao.getById(serviceId) ?: return
        imageServiceDao.setDefaultImageService(target.id)
        _preferPollinationsFallback.value = false
        settingsRepo?.setPreferPollinationsFallback(false)
    }

    suspend fun deleteImageService(serviceId: String) {
        val preferPollinations = isPollinationsPreferred()
        imageServiceDao.deleteById(serviceId)
        val remaining = imageServiceDao.getAllSnapshot()
        if (!preferPollinations && remaining.isNotEmpty() && remaining.none { it.isDefault }) {
            imageServiceDao.setDefaultImageService(remaining.first().id)
        }
    }

    fun hasValidCredentials(service: ImageServiceEntity?): Boolean {
        if (service == null) return false
        val type = runCatching { ImageServiceType.valueOf(service.serviceType) }.getOrNull() ?: return false
        if (service.baseUrl.isBlank()) return false
        if (!type.requiresApiKey) return true
        return !vault.decrypt(service.encryptedApiKey).isNullOrBlank()
    }

    suspend fun refreshPollinationsModels(): List<String> = withContext(Dispatchers.IO) {
        val url = "https://image.pollinations.ai/models"
        val check = SecurityGuards.validateWebUrl(url)
        if (check is SecurityGuards.UrlValidationResult.Invalid) {
            return@withContext _pollinationsModels.value
        }
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "MyPersonalAgent/1.0 Android")
            .get()
            .build()
        val parsed = runCatching {
            httpClient.executeCancellable(req) { resp ->
                if (!resp.isSuccessful) return@executeCancellable emptyList()
                ImageServiceProtocolHelpers.parsePollinationsModelsJson(resp.body?.string().orEmpty())
            }
        }.getOrDefault(emptyList())
        val merged = (parsed + ImageServiceProtocolHelpers.POLLINATIONS_DEFAULT_MODELS).distinct()
        _pollinationsModels.value = merged
        merged
    }

    suspend fun testImageService(serviceId: String): ConnectionTestResult = withContext(Dispatchers.IO) {
        val svc = imageServiceDao.getById(serviceId)
            ?: return@withContext ConnectionTestResult(ConnectionStatus.CONFIGURATION_ERROR, "Image service not found")
        val type = runCatching { ImageServiceType.valueOf(svc.serviceType) }
            .getOrDefault(ImageServiceType.CUSTOM_IMAGE_API)
        val rawKey = vault.decrypt(svc.encryptedApiKey)?.trim().orEmpty()
        if (type.requiresApiKey && rawKey.isEmpty()) {
            return@withContext ConnectionTestResult(
                status = ConnectionStatus.NOT_CONFIGURED,
                message = "Missing API key"
            )
        }
        val allowHttp = type == ImageServiceType.CUSTOM_IMAGE_API
        val baseValidation = SecurityGuards.validateWebUrl(svc.baseUrl, allowHttpForCustomApi = allowHttp)
        if (baseValidation is SecurityGuards.UrlValidationResult.Invalid) {
            return@withContext ConnectionTestResult(ConnectionStatus.CONFIGURATION_ERROR, baseValidation.reason)
        }

        val models = fetchModelsForService(svc, type, rawKey)
        val result = if (models.isNotEmpty()) {
            ConnectionTestResult(
                status = ConnectionStatus.CONNECTION_OK,
                message = "Connected (${models.size} model(s) loaded)",
                discoveredModels = models
            )
        } else {
            probeAuthEndpoint(svc, type, rawKey)
        }

        val nextModelsJson = if (result.discoveredModels.isNotEmpty()) {
            val merged = (listOf(svc.defaultModelId) + result.discoveredModels).distinct()
            JSONArray(merged).toString()
        } else {
            svc.availableModelsJson
        }

        imageServiceDao.upsert(
            svc.copy(
                connectionStatus = result.status.name,
                lastVerifiedAt = if (result.status == ConnectionStatus.CONNECTION_OK) System.currentTimeMillis() else svc.lastVerifiedAt,
                availableModelsJson = nextModelsJson
            )
        )
        result
    }

    suspend fun refreshModels(serviceId: String): List<String> = withContext(Dispatchers.IO) {
        if (serviceId == ImageServiceProtocolHelpers.POLLINATIONS_SERVICE_ID) {
            return@withContext refreshPollinationsModels()
        }
        val svc = imageServiceDao.getById(serviceId) ?: return@withContext emptyList()
        val type = runCatching { ImageServiceType.valueOf(svc.serviceType) }
            .getOrDefault(ImageServiceType.CUSTOM_IMAGE_API)
        val rawKey = vault.decrypt(svc.encryptedApiKey)?.trim().orEmpty()
        val fetched = fetchModelsForService(svc, type, rawKey)
        if (fetched.isNotEmpty()) {
            val merged = (listOf(svc.defaultModelId) + fetched).distinct()
            imageServiceDao.upsert(svc.copy(availableModelsJson = JSONArray(merged).toString()))
            return@withContext merged
        }
        ImageServiceProtocolHelpers.parseModelsArrayJson(svc.availableModelsJson)
            .ifEmpty { type.defaultModels }
    }

    private suspend fun probeAuthEndpoint(
        svc: ImageServiceEntity,
        type: ImageServiceType,
        rawKey: String
    ): ConnectionTestResult {
        val base = svc.baseUrl.trimEnd('/')
        val allowHttp = type == ImageServiceType.CUSTOM_IMAGE_API
        val probeUrl = when (type) {
            ImageServiceType.GEMINI_IMAGE -> "$base/models?pageSize=20"
            else -> "$base/models"
        }
        if (SecurityGuards.validateWebUrl(probeUrl, allowHttpForCustomApi = allowHttp) is SecurityGuards.UrlValidationResult.Invalid) {
            return ConnectionTestResult(ConnectionStatus.CONFIGURATION_ERROR, "Invalid endpoint URL")
        }
        val req = Request.Builder()
            .url(probeUrl)
            .get()
            .apply {
                if (rawKey.isNotEmpty()) {
                    if (type == ImageServiceType.GEMINI_IMAGE) header("x-goog-api-key", rawKey)
                    else header("Authorization", "Bearer $rawKey")
                }
            }
            .build()
        return try {
            httpClient.executeCancellable(req) { r ->
                when {
                    r.isSuccessful -> ConnectionTestResult(ConnectionStatus.CONNECTION_OK, "Endpoint reachable and authenticated")
                    r.code == 400 || r.code == 401 || r.code == 403 ->
                        ConnectionTestResult(ConnectionStatus.AUTHENTICATION_FAILED, "Authentication failed (HTTP ${r.code})")
                    r.code == 429 ->
                        ConnectionTestResult(ConnectionStatus.RATE_LIMITED, "Rate limited (HTTP 429)")
                    type == ImageServiceType.CUSTOM_IMAGE_API && (r.code == 404 || r.code == 405) ->
                        ConnectionTestResult(ConnectionStatus.CONFIGURED, "Custom endpoint reachable (/models not exposed)")
                    else ->
                        ConnectionTestResult(ConnectionStatus.PROVIDER_UNAVAILABLE, "HTTP ${r.code}")
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            ConnectionTestResult(
                status = ConnectionStatus.PROVIDER_UNAVAILABLE,
                message = SecurityGuards.redactSecrets(e.localizedMessage ?: "Connection failed")
            )
        }
    }

    private suspend fun fetchModelsForService(
        svc: ImageServiceEntity,
        type: ImageServiceType,
        rawKey: String
    ): List<String> {
        val allowHttp = type == ImageServiceType.CUSTOM_IMAGE_API
        val base = svc.baseUrl.trimEnd('/')
        val url = when (type) {
            ImageServiceType.GEMINI_IMAGE -> "$base/models?pageSize=100"
            else -> "$base/models"
        }
        if (SecurityGuards.validateWebUrl(url, allowHttpForCustomApi = allowHttp) is SecurityGuards.UrlValidationResult.Invalid) {
            return emptyList()
        }
        if (type.requiresApiKey && rawKey.isEmpty()) return emptyList()

        val req = Request.Builder()
            .url(url)
            .get()
            .apply {
                if (rawKey.isNotEmpty()) {
                    if (type == ImageServiceType.GEMINI_IMAGE) header("x-goog-api-key", rawKey)
                    else header("Authorization", "Bearer $rawKey")
                }
                if (type == ImageServiceType.OPENROUTER_IMAGE) {
                    header("HTTP-Referer", "https://rezacompany.agent")
                    header("X-Title", "My Personal Agent")
                }
            }
            .build()

        return runCatching {
            httpClient.executeCancellable(req) { resp ->
                if (!resp.isSuccessful) return@executeCancellable emptyList()
                val raw = resp.body?.string().orEmpty()
                when (type) {
                    ImageServiceType.GEMINI_IMAGE -> {
                        val arr = JSONObject(raw).optJSONArray("models") ?: return@executeCancellable emptyList()
                        val list = mutableListOf<String>()
                        for (i in 0 until arr.length()) {
                            val obj = arr.optJSONObject(i) ?: continue
                            val name = obj.optString("name", "").removePrefix("models/").trim()
                            if (name.contains("image", ignoreCase = true) || name.contains("imagen", ignoreCase = true)) {
                                list.add(name)
                            }
                        }
                        (list + type.defaultModels).distinct().take(30)
                    }
                    ImageServiceType.OPENROUTER_IMAGE -> {
                        val arr = JSONObject(raw).optJSONArray("data") ?: return@executeCancellable emptyList()
                        val list = mutableListOf<String>()
                        for (i in 0 until arr.length()) {
                            val obj = arr.optJSONObject(i) ?: continue
                            val id = obj.optString("id", "").trim()
                            val modalities = obj.optJSONObject("architecture")?.optJSONArray("output_modalities")?.toString().orEmpty()
                            if (modalities.contains("image", ignoreCase = true) ||
                                id.contains("image", ignoreCase = true) ||
                                id.contains("flux", ignoreCase = true) ||
                                id.contains("dall-e", ignoreCase = true)
                            ) {
                                if (id.isNotBlank()) list.add(id)
                            }
                        }
                        list.distinct().take(40)
                    }
                    ImageServiceType.OPENAI_IMAGES -> {
                        val arr = JSONObject(raw).optJSONArray("data") ?: return@executeCancellable emptyList()
                        val list = mutableListOf<String>()
                        for (i in 0 until arr.length()) {
                            val id = arr.optJSONObject(i)?.optString("id", "").orEmpty().trim()
                            if (id.contains("image", ignoreCase = true) ||
                                id.contains("dall-e", ignoreCase = true) ||
                                id.contains("flux", ignoreCase = true) ||
                                id.contains("imagen", ignoreCase = true) ||
                                id.contains("sd", ignoreCase = true)
                            ) {
                                list.add(id)
                            }
                        }
                        list.distinct().take(40)
                    }
                    ImageServiceType.CUSTOM_IMAGE_API -> {
                        val root = JSONObject(raw)
                        val arr = root.optJSONArray("data") ?: root.optJSONArray("models")
                        if (arr != null) {
                            val list = mutableListOf<String>()
                            for (i in 0 until arr.length()) {
                                val item = arr.opt(i)
                                when (item) {
                                    is String -> if (item.isNotBlank()) list.add(item)
                                    is JSONObject -> {
                                        val id = item.optString("id").ifBlank { item.optString("name") }.trim()
                                        if (id.isNotBlank()) list.add(id)
                                    }
                                }
                            }
                            list.distinct().take(40)
                        } else {
                            emptyList()
                        }
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    suspend fun listServicesStatus(refreshRemoteModels: Boolean = false): ImageServicesSnapshot {
        if (refreshRemoteModels) {
            refreshPollinationsModels()
        }
        val all = imageServiceDao.getAllSnapshot()
        if (refreshRemoteModels) {
            all.forEach { svc ->
                runCatching { refreshModels(svc.id) }
            }
        }
        val latest = imageServiceDao.getAllSnapshot()
        val usable = latest.filter { hasValidCredentials(it) }
        val preferPollinations = isPollinationsPreferred()
        val activePollinationsModel = currentPollinationsModel()
        val activeCustom = if (preferPollinations) {
            null
        } else {
            usable.firstOrNull { it.isDefault } ?: usable.firstOrNull()
        }

        return if (activeCustom == null) {
            ImageServicesSnapshot(
                activeServiceId = ImageServiceProtocolHelpers.POLLINATIONS_SERVICE_ID,
                activeServiceName = ImageServiceProtocolHelpers.POLLINATIONS_DISPLAY_NAME,
                activeModelId = activePollinationsModel,
                isUsingPollinationsFallback = true,
                pollinationsModels = _pollinationsModels.value,
                services = latest
            )
        } else {
            ImageServicesSnapshot(
                activeServiceId = activeCustom.id,
                activeServiceName = activeCustom.displayName,
                activeModelId = activeCustom.defaultModelId,
                isUsingPollinationsFallback = false,
                pollinationsModels = _pollinationsModels.value,
                services = latest
            )
        }
    }

    suspend fun selectServiceAndModel(
        serviceIdOrName: String,
        modelId: String? = null,
        refreshModelsFirst: Boolean = false
    ): Result<ImageServicesSnapshot> {
        val targetArg = serviceIdOrName.trim()
        if (targetArg.equals(ImageServiceProtocolHelpers.POLLINATIONS_SERVICE_ID, ignoreCase = true) ||
            targetArg.contains("pollinations", ignoreCase = true)
        ) {
            _preferPollinationsFallback.value = true
            settingsRepo?.setPreferPollinationsFallback(true)
            imageServiceDao.setDefaultImageService("")
            if (refreshModelsFirst) refreshPollinationsModels()
            if (!modelId.isNullOrBlank()) {
                val cleanModel = modelId.trim()
                _pollinationsActiveModel.value = cleanModel
                settingsRepo?.setPollinationsActiveModel(cleanModel)
            }
            return Result.success(listServicesStatus(refreshRemoteModels = false))
        }

        val all = imageServiceDao.getAllSnapshot()
        val matched = all.firstOrNull { it.id == targetArg }
            ?: all.firstOrNull { it.displayName.equals(targetArg, ignoreCase = true) }
            ?: all.firstOrNull { it.displayName.contains(targetArg, ignoreCase = true) }
            ?: return Result.failure(IllegalArgumentException("Image service '$serviceIdOrName' not found."))

        _preferPollinationsFallback.value = false
        settingsRepo?.setPreferPollinationsFallback(false)
        imageServiceDao.setDefaultImageService(matched.id)
        if (refreshModelsFirst) {
            refreshModels(matched.id)
        }
        val cleanModel = modelId?.trim()?.takeIf { it.isNotBlank() }
        if (cleanModel != null) {
            val latestSvc = imageServiceDao.getById(matched.id) ?: matched
            val updatedModels = (listOf(cleanModel) + ImageServiceProtocolHelpers.parseModelsArrayJson(latestSvc.availableModelsJson)).distinct()
            imageServiceDao.upsert(
                latestSvc.copy(
                    defaultModelId = cleanModel,
                    availableModelsJson = JSONArray(updatedModels).toString()
                )
            )
        }
        return Result.success(listServicesStatus(refreshRemoteModels = false))
    }

    suspend fun generateImage(
        prompt: String,
        serviceId: String? = null,
        modelId: String? = null,
        width: Int? = null,
        height: Int? = null
    ): Result<GeneratedImagePayload> = withContext(Dispatchers.IO) {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Image prompt cannot be empty."))
        }

        val all = imageServiceDao.getAllSnapshot()
        val requestedId = serviceId?.trim()?.takeIf { it.isNotBlank() }

        val preferPollinations = isPollinationsPreferred()
        val activePollinationsModel = currentPollinationsModel()

        val targetService: ImageServiceEntity? = when {
            requestedId == null -> {
                if (preferPollinations) {
                    null
                } else {
                    val usable = all.filter { hasValidCredentials(it) }
                    usable.firstOrNull { it.isDefault } ?: usable.firstOrNull()
                }
            }
            requestedId.equals(ImageServiceProtocolHelpers.POLLINATIONS_SERVICE_ID, ignoreCase = true) ||
                requestedId.contains("pollinations", ignoreCase = true) -> null
            else -> {
                all.firstOrNull { it.id == requestedId }
                    ?: all.firstOrNull { it.displayName.equals(requestedId, ignoreCase = true) }
                    ?: all.firstOrNull { it.displayName.contains(requestedId, ignoreCase = true) }
                    ?: return@withContext Result.failure(
                        IllegalArgumentException("Requested image service '$requestedId' was not found.")
                    )
            }
        }

        if (targetService == null) {
            val resolvedModel = modelId?.trim()?.takeIf { it.isNotBlank() } ?: activePollinationsModel
            return@withContext generateWithPollinations(cleanPrompt, resolvedModel, width, height)
        }

        val type = runCatching { ImageServiceType.valueOf(targetService.serviceType) }
            .getOrDefault(ImageServiceType.CUSTOM_IMAGE_API)
        val rawKey = vault.decrypt(targetService.encryptedApiKey)?.trim().orEmpty()
        if (type.requiresApiKey && rawKey.isEmpty()) {
            return@withContext Result.failure(
                IllegalStateException("Image service '${targetService.displayName}' is missing an API key.")
            )
        }

        val resolvedModel = modelId?.trim()?.takeIf { it.isNotBlank() } ?: targetService.defaultModelId
        val resultBytes = when (type) {
            ImageServiceType.GEMINI_IMAGE -> generateWithGemini(targetService, rawKey, cleanPrompt, resolvedModel)
            ImageServiceType.OPENAI_IMAGES -> generateWithOpenAi(targetService, rawKey, cleanPrompt, resolvedModel, width, height)
            ImageServiceType.OPENROUTER_IMAGE -> generateWithOpenRouter(targetService, rawKey, cleanPrompt, resolvedModel)
            ImageServiceType.CUSTOM_IMAGE_API -> generateWithCustomApi(targetService, rawKey, cleanPrompt, resolvedModel, width, height)
        }

        resultBytes.map { (bytes, actualModel) ->
            GeneratedImagePayload(
                bytes = bytes,
                serviceId = targetService.id,
                serviceName = targetService.displayName,
                modelId = actualModel,
                isFreeFallback = false
            )
        }
    }

    private suspend fun generateWithPollinations(
        prompt: String,
        model: String,
        width: Int?,
        height: Int?
    ): Result<GeneratedImagePayload> {
        val url = ImageServiceProtocolHelpers.buildPollinationsUrl(
            prompt = prompt,
            model = model,
            width = width,
            height = height
        )
        val check = SecurityGuards.validateWebUrl(url)
        if (check is SecurityGuards.UrlValidationResult.Invalid) {
            return Result.failure(SecurityException(check.reason))
        }
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "MyPersonalAgent/1.0 Android")
            .header("Accept", "image/*")
            .get()
            .build()

        return try {
            httpClient.executeCancellable(req) { resp ->
                if (!resp.isSuccessful) {
                    val err = runCatching { resp.body?.string().orEmpty().take(200) }.getOrDefault("")
                    return@executeCancellable Result.failure(
                        IllegalStateException("Pollinations.ai HTTP ${resp.code}: ${SecurityGuards.redactSecrets(err)}")
                    )
                }
                val bytes = resp.body?.bytes() ?: ByteArray(0)
                if (bytes.isEmpty()) {
                    return@executeCancellable Result.failure(
                        IllegalStateException("Pollinations.ai returned empty image bytes.")
                    )
                }
                Result.success(
                    GeneratedImagePayload(
                        bytes = bytes,
                        serviceId = ImageServiceProtocolHelpers.POLLINATIONS_SERVICE_ID,
                        serviceName = ImageServiceProtocolHelpers.POLLINATIONS_DISPLAY_NAME,
                        modelId = model,
                        isFreeFallback = true
                    )
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            Result.failure(
                IllegalStateException(
                    SecurityGuards.redactSecrets(e.localizedMessage ?: "Pollinations.ai request failed")
                )
            )
        }
    }

    private suspend fun generateWithGemini(
        svc: ImageServiceEntity,
        rawKey: String,
        prompt: String,
        modelId: String
    ): Result<Pair<ByteArray, String>> {
        val base = svc.baseUrl.ifBlank { ImageServiceType.GEMINI_IMAGE.defaultBaseUrl }.trimEnd('/')
        val candidates = listOf(modelId, "gemini-2.5-flash-image", "gemini-2.0-flash-exp-image-generation").distinct()
        var lastErr = "Gemini image generation failed"

        for (candidate in candidates) {
            val isImagen = candidate.startsWith("imagen", ignoreCase = true)
            val url = if (isImagen) {
                "$base/models/$candidate:predict"
            } else {
                "$base/models/$candidate:generateContent"
            }
            val check = SecurityGuards.validateWebUrl(url)
            if (check is SecurityGuards.UrlValidationResult.Invalid) {
                return Result.failure(SecurityException(check.reason))
            }

            val payload = if (isImagen) {
                JSONObject()
                    .put("instances", JSONArray().put(JSONObject().put("prompt", prompt)))
                    .put("parameters", JSONObject().put("sampleCount", 1))
            } else {
                JSONObject()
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
            }

            val req = Request.Builder()
                .url(url)
                .header("x-goog-api-key", rawKey)
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            try {
                var outBytes: ByteArray? = null
                var shouldRetryNextModel = false
                httpClient.executeCancellable(req) { resp ->
                    val raw = runCatching { resp.body?.string().orEmpty() }.getOrDefault("")
                    if (!resp.isSuccessful) {
                        lastErr = "HTTP ${resp.code}: ${SecurityGuards.redactSecrets(raw.take(240))}"
                        if (resp.code == 404) {
                            shouldRetryNextModel = true
                            return@executeCancellable
                        }
                        throw IllegalStateException(lastErr)
                    }
                    outBytes = ImageServiceProtocolHelpers.extractGeminiImageBytes(raw)
                    if (outBytes == null) {
                        lastErr = "Model $candidate returned no image payload."
                    }
                }
                if (outBytes != null) return Result.success(outBytes!! to candidate)
                if (!shouldRetryNextModel) return Result.failure(IllegalStateException(lastErr))
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                lastErr = SecurityGuards.redactSecrets(e.localizedMessage ?: "Gemini image error")
                if (!lastErr.startsWith("HTTP 404")) {
                    return Result.failure(IllegalStateException(lastErr))
                }
            }
        }
        return Result.failure(IllegalStateException(lastErr))
    }

    private suspend fun generateWithOpenAi(
        svc: ImageServiceEntity,
        rawKey: String,
        prompt: String,
        modelId: String,
        width: Int?,
        height: Int?
    ): Result<Pair<ByteArray, String>> {
        val base = svc.baseUrl.ifBlank { ImageServiceType.OPENAI_IMAGES.defaultBaseUrl }.trimEnd('/')
        val path = svc.customEndpointPath.trimStart('/').ifBlank { "images/generations" }
        val url = if (base.endsWith(path)) base else "$base/$path"
        val check = SecurityGuards.validateWebUrl(url)
        if (check is SecurityGuards.UrlValidationResult.Invalid) {
            return Result.failure(SecurityException(check.reason))
        }

        val w = (width ?: 1024).coerceIn(256, 1792)
        val h = (height ?: 1024).coerceIn(256, 1792)
        val payload = JSONObject()
            .put("model", modelId)
            .put("prompt", prompt)
            .put("n", 1)
            .put("size", "${w}x${h}")
        if (!modelId.startsWith("gpt-image", ignoreCase = true)) {
            payload.put("response_format", "b64_json")
        }

        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $rawKey")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        return try {
            var directBytes: ByteArray? = null
            var downloadUrl: String? = null
            httpClient.executeCancellable(req) { resp ->
                val raw = runCatching { resp.body?.string().orEmpty() }.getOrDefault("")
                if (!resp.isSuccessful) {
                    throw IllegalStateException("HTTP ${resp.code}: ${SecurityGuards.redactSecrets(raw.take(240))}")
                }
                val (b, u) = ImageServiceProtocolHelpers.extractOpenAiImagePayload(raw)
                directBytes = b
                downloadUrl = u
            }
            val finalBytes = directBytes ?: downloadUrl?.let { downloadBytesSafely(it, allowHttp = false).getOrThrow() }
                ?: return Result.failure(IllegalStateException("OpenAI Images returned no image data."))
            Result.success(finalBytes to modelId)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            Result.failure(IllegalStateException(SecurityGuards.redactSecrets(e.localizedMessage ?: "OpenAI image error")))
        }
    }

    private suspend fun generateWithOpenRouter(
        svc: ImageServiceEntity,
        rawKey: String,
        prompt: String,
        modelId: String
    ): Result<Pair<ByteArray, String>> {
        val base = svc.baseUrl.ifBlank { ImageServiceType.OPENROUTER_IMAGE.defaultBaseUrl }.trimEnd('/')
        val path = svc.customEndpointPath.trimStart('/').ifBlank { "chat/completions" }
        val url = if (base.endsWith(path)) base else "$base/$path"
        val check = SecurityGuards.validateWebUrl(url)
        if (check is SecurityGuards.UrlValidationResult.Invalid) {
            return Result.failure(SecurityException(check.reason))
        }

        val payload = JSONObject()
            .put("model", modelId)
            .put("modalities", JSONArray(listOf("image", "text")))
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))

        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $rawKey")
            .header("HTTP-Referer", "https://rezacompany.agent")
            .header("X-Title", "My Personal Agent")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        return try {
            var directBytes: ByteArray? = null
            var downloadUrl: String? = null
            httpClient.executeCancellable(req) { resp ->
                val raw = runCatching { resp.body?.string().orEmpty() }.getOrDefault("")
                if (!resp.isSuccessful) {
                    throw IllegalStateException("HTTP ${resp.code}: ${SecurityGuards.redactSecrets(raw.take(240))}")
                }
                val (b, u) = ImageServiceProtocolHelpers.extractOpenRouterImagePayload(raw)
                directBytes = b
                downloadUrl = u
            }
            val finalBytes = directBytes ?: downloadUrl?.let { downloadBytesSafely(it, allowHttp = false).getOrThrow() }
                ?: return Result.failure(IllegalStateException("OpenRouter returned no image payload."))
            Result.success(finalBytes to modelId)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            Result.failure(IllegalStateException(SecurityGuards.redactSecrets(e.localizedMessage ?: "OpenRouter image error")))
        }
    }

    private suspend fun generateWithCustomApi(
        svc: ImageServiceEntity,
        rawKey: String,
        prompt: String,
        modelId: String,
        width: Int?,
        height: Int?
    ): Result<Pair<ByteArray, String>> {
        val base = svc.baseUrl.trimEnd('/')
        val path = svc.customEndpointPath.trimStart('/')
        val url = when {
            path.isBlank() -> base
            base.endsWith(path) -> base
            else -> "$base/$path"
        }
        val check = SecurityGuards.validateWebUrl(url, allowHttpForCustomApi = true)
        if (check is SecurityGuards.UrlValidationResult.Invalid) {
            return Result.failure(SecurityException(check.reason))
        }

        val w = (width ?: 1024).coerceIn(256, 2048)
        val h = (height ?: 1024).coerceIn(256, 2048)
        val payload = JSONObject()
            .put("model", modelId)
            .put("prompt", prompt)
            .put("n", 1)
            .put("size", "${w}x${h}")
            .put("width", w)
            .put("height", h)

        val req = Request.Builder()
            .url(url)
            .apply {
                if (rawKey.isNotEmpty()) header("Authorization", "Bearer $rawKey")
            }
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        return try {
            var directBytes: ByteArray? = null
            var downloadUrl: String? = null
            httpClient.executeCancellable(req) { resp ->
                val contentType = resp.header("Content-Type").orEmpty()
                if (!resp.isSuccessful) {
                    val err = runCatching { resp.body?.string().orEmpty().take(240) }.getOrDefault("")
                    throw IllegalStateException("HTTP ${resp.code}: ${SecurityGuards.redactSecrets(err)}")
                }
                if (contentType.startsWith("image/", ignoreCase = true)) {
                    directBytes = resp.body?.bytes()?.takeIf { it.isNotEmpty() }
                } else {
                    val raw = runCatching { resp.body?.string().orEmpty() }.getOrDefault("")
                    val (b, u) = ImageServiceProtocolHelpers.extractOpenAiImagePayload(raw)
                    if (b != null || u != null) {
                        directBytes = b
                        downloadUrl = u
                    } else {
                        val geminiBytes = ImageServiceProtocolHelpers.extractGeminiImageBytes(raw)
                        if (geminiBytes != null) {
                            directBytes = geminiBytes
                        } else {
                            val (orB, orU) = ImageServiceProtocolHelpers.extractOpenRouterImagePayload(raw)
                            directBytes = orB
                            downloadUrl = orU
                        }
                    }
                }
            }
            val finalBytes = directBytes ?: downloadUrl?.let { downloadBytesSafely(it, allowHttp = true).getOrThrow() }
                ?: return Result.failure(IllegalStateException("Custom image endpoint returned no image payload."))
            Result.success(finalBytes to modelId)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            Result.failure(IllegalStateException(SecurityGuards.redactSecrets(e.localizedMessage ?: "Custom image API error")))
        }
    }

    private suspend fun downloadBytesSafely(url: String, allowHttp: Boolean): Result<ByteArray> {
        val check = SecurityGuards.validateWebUrl(url, allowHttpForCustomApi = allowHttp)
        if (check is SecurityGuards.UrlValidationResult.Invalid) {
            return Result.failure(SecurityException(check.reason))
        }
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "MyPersonalAgent/1.0 Android")
            .get()
            .build()
        return httpClient.executeCancellable(req) { resp ->
            if (!resp.isSuccessful) {
                Result.failure(IllegalStateException("Image download HTTP ${resp.code}"))
            } else {
                val bytes = resp.body?.bytes() ?: ByteArray(0)
                if (bytes.isEmpty()) Result.failure(IllegalStateException("Downloaded image is empty."))
                else Result.success(bytes)
            }
        }
    }
}
