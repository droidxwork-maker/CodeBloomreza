package com.example.ai.providers

import com.example.ai.models.ConnectionStatus
import com.example.ai.models.ProviderType
import com.example.ai.models.UnifiedAiRequest
import com.example.ai.models.UnifiedStreamEvent
import com.example.data.db.ProviderConnectionEntity
import kotlinx.coroutines.flow.Flow

data class ConnectionTestResult(
    val status: ConnectionStatus,
    val message: String,
    val discoveredModels: List<String> = emptyList()
)

interface AiProviderAdapter {
    val supportedTypes: Set<ProviderType>

    fun streamChat(
        connection: ProviderConnectionEntity,
        decryptedApiKey: String?,
        request: UnifiedAiRequest
    ): Flow<UnifiedStreamEvent>

    suspend fun testConnection(
        connection: ProviderConnectionEntity,
        decryptedApiKey: String?
    ): ConnectionTestResult

    suspend fun fetchModels(
        connection: ProviderConnectionEntity,
        decryptedApiKey: String?
    ): List<String>
}
