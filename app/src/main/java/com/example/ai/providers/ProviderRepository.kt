package com.example.ai.providers

import com.example.ai.models.CapabilityRegistry
import com.example.ai.models.ConnectionStatus
import com.example.ai.models.CustomApiProtocol
import com.example.ai.models.ProviderType
import com.example.ai.models.UnifiedAiRequest
import com.example.ai.models.UnifiedStreamEvent
import com.example.data.db.GovernanceDao
import com.example.data.db.ProviderConnectionEntity
import com.example.data.db.ProviderDao
import com.example.data.db.UsageLedgerEntity
import com.example.security.KeystoreSecretVault
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onEach
import org.json.JSONArray
import java.util.UUID

open class ProviderRepository(
    private val providerDao: ProviderDao,
    private val governanceDao: GovernanceDao,
    private val vault: KeystoreSecretVault
) {
    private val geminiAdapter = GeminiRestKeyAdapter()
    private val openAiAdapter = OpenAiCompatibleAdapter()
    private val anthropicAdapter = AnthropicAdapter()
    private val adapters: List<AiProviderAdapter> = listOf(
        geminiAdapter,
        openAiAdapter,
        anthropicAdapter
    )

    val connectionsFlow: Flow<List<ProviderConnectionEntity>> = providerDao.observeConnections()

    suspend fun ensureSeeded() {
        val existing = providerDao.getAllSnapshot()
        if (existing.isEmpty()) {
            val defaultGemini = ProviderConnectionEntity(
                id = DEFAULT_GEMINI_CONNECTION_ID,
                providerType = ProviderType.GEMINI_KEY.name,
                displayName = ProviderType.GEMINI_KEY.displayName,
                encryptedApiKey = "",
                maskedApiKey = "API Key Required",
                baseUrl = ProviderType.GEMINI_KEY.defaultBaseUrl,
                defaultModelId = "gemini-2.5-flash",
                planningModelId = "gemini-2.5-pro",
                documentModelId = "gemini-2.5-flash",
                textModelId = "gemini-2.5-flash-lite",
                fallbackModelId = "gemini-2.5-flash-lite",
                isDefault = true,
                connectionStatus = ConnectionStatus.NOT_CONFIGURED.name,
                availableModelsJson = JSONArray(ProviderType.GEMINI_KEY.defaultModels).toString()
            )
            providerDao.upsert(defaultGemini)
        } else {
            // Migrate any legacy GEMINI_BUILTIN rows and heal deprecated Gemini model IDs
            existing.forEach { conn ->
                val isLegacyBuiltin = conn.providerType == "GEMINI_BUILTIN" || conn.id == "gemini_builtin_default"
                val pType = if (isLegacyBuiltin) {
                    ProviderType.GEMINI_KEY
                } else {
                    runCatching { ProviderType.valueOf(conn.providerType) }.getOrNull() ?: return@forEach
                }
                if (pType == ProviderType.GEMINI_KEY) {
                    val healedDefault = CapabilityRegistry.normalizeModelId(pType, conn.defaultModelId)
                    val healedFallback = if (conn.fallbackModelId.isBlank()) {
                        ""
                    } else {
                        CapabilityRegistry.normalizeModelId(pType, conn.fallbackModelId)
                    }
                    val decryptedExisting = if (conn.encryptedApiKey.isNotBlank()) {
                        vault.decrypt(conn.encryptedApiKey)
                    } else {
                        null
                    }
                    val hasKey = !decryptedExisting.isNullOrBlank()
                    val nextEncryptedKey = if (hasKey) conn.encryptedApiKey else ""
                    val expectedModelsJson = JSONArray(pType.defaultModels).toString()
                    val needsModelsReset = isLegacyBuiltin ||
                        conn.availableModelsJson.contains("gemini-4-hydrogen") ||
                        conn.availableModelsJson.contains("gemini-3.5-flash-lite") ||
                        conn.availableModelsJson.contains("gemeni")
                    val nextBaseUrl = if (isLegacyBuiltin || conn.baseUrl.startsWith("firebase://")) {
                        ProviderType.GEMINI_KEY.defaultBaseUrl
                    } else {
                        conn.baseUrl
                    }
                    val nextDisplayName = if (isLegacyBuiltin || conn.displayName.contains("Built-in", ignoreCase = true)) {
                        ProviderType.GEMINI_KEY.displayName
                    } else {
                        conn.displayName
                    }
                    val nextMaskedKey = if (!hasKey) {
                        "API Key Required"
                    } else {
                        conn.maskedApiKey
                    }
                    val nextStatus = if (!hasKey) {
                        ConnectionStatus.NOT_CONFIGURED.name
                    } else {
                        conn.connectionStatus
                    }

                    if (isLegacyBuiltin ||
                        nextEncryptedKey != conn.encryptedApiKey ||
                        healedDefault != conn.defaultModelId ||
                        healedFallback != conn.fallbackModelId ||
                        needsModelsReset ||
                        nextBaseUrl != conn.baseUrl ||
                        nextDisplayName != conn.displayName ||
                        nextMaskedKey != conn.maskedApiKey ||
                        nextStatus != conn.connectionStatus
                    ) {
                        providerDao.upsert(
                            conn.copy(
                                providerType = ProviderType.GEMINI_KEY.name,
                                displayName = nextDisplayName,
                                encryptedApiKey = nextEncryptedKey,
                                maskedApiKey = nextMaskedKey,
                                baseUrl = nextBaseUrl,
                                defaultModelId = healedDefault,
                                fallbackModelId = healedFallback,
                                connectionStatus = nextStatus,
                                availableModelsJson = if (needsModelsReset) expectedModelsJson else conn.availableModelsJson
                            )
                        )
                    }
                }
            }
        }
    }

    suspend fun saveConnection(
        id: String?,
        providerType: ProviderType,
        displayName: String,
        rawApiKey: String?,
        baseUrl: String,
        customEndpointPath: String,
        defaultModelId: String,
        setAsDefault: Boolean,
        fallbackModelId: String? = null
    ): ProviderConnectionEntity {
        val existing = id?.let { providerDao.getById(it) }
        val finalId = existing?.id ?: "conn_${UUID.randomUUID().toString().take(8)}"
        val typeChanged = existing != null && existing.providerType != providerType.name

        val encryptedKey: String
        val maskedKey: String
        if (!rawApiKey.isNullOrBlank()) {
            encryptedKey = vault.encrypt(rawApiKey.trim())
            maskedKey = vault.maskKey(rawApiKey.trim())
        } else if (existing != null && !typeChanged) {
            encryptedKey = existing.encryptedApiKey
            maskedKey = existing.maskedApiKey.takeIf {
                it.isNotBlank() && !it.contains("Zero-Key", ignoreCase = true)
            } ?: when {
                encryptedKey.isNotBlank() -> ""
                providerType.requiresApiKey -> "API Key Required"
                else -> "No Key (Optional)"
            }
        } else {
            encryptedKey = ""
            maskedKey = if (providerType.requiresApiKey) "API Key Required" else "No Key (Optional)"
        }

        val normalizedBaseUrl = baseUrl.trim().ifBlank { providerType.defaultBaseUrl }
        val status = when {
            encryptedKey.isNotBlank() -> ConnectionStatus.CONFIGURED.name
            !providerType.requiresApiKey && normalizedBaseUrl.isNotBlank() -> ConnectionStatus.CONFIGURED.name
            else -> ConnectionStatus.NOT_CONFIGURED.name
        }

        val normalizedModel = CapabilityRegistry.normalizeModelId(
            providerType,
            defaultModelId.ifBlank { providerType.defaultModels.first() }
        )
        val resolvedFallback = fallbackModelId?.trim()?.let { raw ->
            if (raw.isEmpty()) "" else CapabilityRegistry.normalizeModelId(providerType, raw)
        } ?: if (typeChanged) "" else existing?.fallbackModelId.orEmpty()

        val normalizedEndpointPath = if (providerType == ProviderType.CUSTOM) {
            customEndpointPath.trim().ifBlank { CustomApiProtocol.OPENAI.defaultEndpointPath }
        } else {
            CustomApiProtocol.stripPrefix(customEndpointPath).ifBlank { "chat/completions" }
        }

        val modelsList = if (existing == null || typeChanged) {
            if (providerType == ProviderType.CUSTOM || providerType == ProviderType.OPENAI_COMPATIBLE) {
                listOf(normalizedModel)
            } else {
                (listOf(normalizedModel) + providerType.defaultModels).distinct()
            }
        } else {
            val existingModels = runCatching {
                val arr = JSONArray(existing.availableModelsJson)
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
            }.getOrDefault(emptyList())
            val hasStaleGemini = existingModels.any {
                it.contains("gemini-4-hydrogen") || it.contains("gemeni")
            }
            if (existingModels.isEmpty() || hasStaleGemini) {
                if (providerType == ProviderType.CUSTOM || providerType == ProviderType.OPENAI_COMPATIBLE) {
                    listOf(normalizedModel)
                } else {
                    (listOf(normalizedModel) + providerType.defaultModels).distinct()
                }
            } else {
                (listOf(normalizedModel) + existingModels).distinct()
            }
        }

        val entity = ProviderConnectionEntity(
            id = finalId,
            providerType = providerType.name,
            displayName = displayName.trim().ifBlank { providerType.displayName },
            encryptedApiKey = encryptedKey,
            maskedApiKey = maskedKey,
            baseUrl = normalizedBaseUrl,
            customEndpointPath = normalizedEndpointPath,
            defaultModelId = normalizedModel,
            planningModelId = if (typeChanged) "" else existing?.planningModelId.orEmpty(),
            documentModelId = if (typeChanged) "" else existing?.documentModelId.orEmpty(),
            textModelId = if (typeChanged) "" else existing?.textModelId.orEmpty(),
            fallbackModelId = resolvedFallback,
            isDefault = existing?.isDefault ?: setAsDefault,
            connectionStatus = status,
            lastVerifiedAt = if (typeChanged) null else existing?.lastVerifiedAt,
            isFlaggedInvalid = if (typeChanged) false else existing?.isFlaggedInvalid ?: false,
            availableModelsJson = JSONArray(modelsList).toString()
        )
        providerDao.upsert(entity)
        if (setAsDefault) {
            providerDao.setDefaultConnection(finalId)
        }
        return entity
    }

    suspend fun setDefault(connectionId: String) {
        providerDao.setDefaultConnection(connectionId)
    }

    suspend fun deleteConnection(connectionId: String) {
        providerDao.deleteById(connectionId)
        val remaining = providerDao.getAllSnapshot()
        if (remaining.isNotEmpty() && remaining.none { it.isDefault }) {
            providerDao.setDefaultConnection(remaining.first().id)
        }
    }

    suspend fun getConnectionOrDefault(connectionId: String?): ProviderConnectionEntity? {
        ensureSeeded()
        return (connectionId?.let { providerDao.getById(it) }) ?: providerDao.getDefault()
            ?: providerDao.getAllSnapshot().firstOrNull()
    }

    fun hasValidCredentials(connection: ProviderConnectionEntity?): Boolean {
        if (connection == null) return false
        val pType = runCatching { ProviderType.valueOf(connection.providerType) }.getOrNull() ?: return false
        if (connection.baseUrl.isBlank()) return false
        if (!pType.requiresApiKey) return true
        return !vault.decrypt(connection.encryptedApiKey).isNullOrBlank()
    }

    fun adapterFor(type: ProviderType): AiProviderAdapter {
        return adapters.first { type in it.supportedTypes }
    }

    fun adapterFor(connection: ProviderConnectionEntity): AiProviderAdapter {
        val type = runCatching { ProviderType.valueOf(connection.providerType) }.getOrDefault(ProviderType.GEMINI_KEY)
        if (type == ProviderType.CUSTOM) {
            return when (CustomApiProtocol.fromEndpointPath(connection.customEndpointPath)) {
                CustomApiProtocol.GEMINI -> geminiAdapter
                CustomApiProtocol.ANTHROPIC -> anthropicAdapter
                CustomApiProtocol.OPENAI -> openAiAdapter
            }
        }
        return adapterFor(type)
    }

    suspend fun testConnection(connectionId: String): ConnectionTestResult {
        val conn = providerDao.getById(connectionId)
            ?: return ConnectionTestResult(ConnectionStatus.CONFIGURATION_ERROR, "Connection not found")
        val rawKey = vault.decrypt(conn.encryptedApiKey)
        val result = adapterFor(conn).testConnection(conn, rawKey)
        val modelsJson = if (result.discoveredModels.isNotEmpty()) {
            JSONArray(result.discoveredModels).toString()
        } else {
            conn.availableModelsJson
        }
        providerDao.upsert(
            conn.copy(
                connectionStatus = result.status.name,
                lastVerifiedAt = if (result.status == ConnectionStatus.CONNECTION_OK) System.currentTimeMillis() else conn.lastVerifiedAt,
                isFlaggedInvalid = result.status == ConnectionStatus.AUTHENTICATION_FAILED,
                availableModelsJson = modelsJson
            )
        )
        return result
    }

    suspend fun refreshModels(connectionId: String): List<String> {
        val conn = providerDao.getById(connectionId) ?: return emptyList()
        val rawKey = vault.decrypt(conn.encryptedApiKey)
        val models = adapterFor(conn).fetchModels(conn, rawKey)
        if (models.isNotEmpty()) {
            providerDao.upsert(conn.copy(availableModelsJson = JSONArray(models).toString()))
        }
        return models
    }

    suspend fun generateGeminiImage(prompt: String): Result<Pair<ByteArray, String>> {
        ensureSeeded()
        val all = providerDao.getAllSnapshot()
        val geminiConn = all.firstOrNull {
            it.providerType == ProviderType.GEMINI_KEY.name && it.isDefault && it.encryptedApiKey.isNotBlank()
        } ?: all.firstOrNull {
            it.providerType == ProviderType.GEMINI_KEY.name && it.encryptedApiKey.isNotBlank()
        } ?: return Result.failure(
            IllegalStateException("Missing Gemini API Key. Enter your Google Gemini API key in Settings to generate images.")
        )
        val rawKey = vault.decrypt(geminiConn.encryptedApiKey)
        return geminiAdapter.generateImageBytes(geminiConn, rawKey, prompt)
    }

    open suspend fun streamRequest(
        connection: ProviderConnectionEntity,
        request: UnifiedAiRequest,
        taskId: String? = null,
        conversationId: String? = null
    ): Flow<UnifiedStreamEvent> {
        val type = runCatching { ProviderType.valueOf(connection.providerType) }.getOrDefault(ProviderType.GEMINI_KEY)
        val rawKey = vault.decrypt(connection.encryptedApiKey)
        return adapterFor(connection).streamChat(connection, rawKey, request).onEach { event ->
            if (event is UnifiedStreamEvent.UsageReported) {
                governanceDao.insertUsage(
                    UsageLedgerEntity(
                        id = UUID.randomUUID().toString(),
                        providerId = type.name,
                        modelId = request.modelId,
                        taskId = taskId,
                        conversationId = conversationId,
                        requestId = UUID.randomUUID().toString().take(12),
                        inputTokens = event.inputTokens,
                        outputTokens = event.outputTokens,
                        cachedTokens = event.cachedTokens,
                        totalTokens = event.totalTokens,
                        usageConfidence = if (event.isEstimated) "ESTIMATED" else "REPORTED"
                    )
                )
            }
        }
    }

    companion object {
        const val DEFAULT_GEMINI_CONNECTION_ID = "gemini_key_default"
    }
}
