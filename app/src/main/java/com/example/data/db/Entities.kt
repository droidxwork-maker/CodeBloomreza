package com.example.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey val id: String,
    val title: String,
    val providerConnectionId: String,
    val modelId: String,
    val isArchived: Boolean = false,
    val summary: String? = null,
    val sessionType: String = SESSION_TYPE_STANDARD,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    val isAccessibilitySession: Boolean
        get() = sessionType == SESSION_TYPE_ACCESSIBILITY

    val isAppAgentSession: Boolean
        get() = sessionType == SESSION_TYPE_APP_AGENT

    companion object {
        const val SESSION_TYPE_STANDARD = "STANDARD"
        const val SESSION_TYPE_ACCESSIBILITY = "ACCESSIBILITY"
        const val SESSION_TYPE_APP_AGENT = "APP_AGENT"
    }
}

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("conversationId"), Index("createdAt")]
)
data class MessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val role: String, // "user", "assistant", "system", "tool"
    val content: String,
    val thinkingSummary: String? = null,
    val toolCallsJson: String? = null,
    val citationsJson: String? = null,
    val providerId: String? = null,
    val modelId: String? = null,
    val tokenInput: Int = 0,
    val tokenOutput: Int = 0,
    val isEstimatedTokens: Boolean = true,
    val isIncomplete: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "provider_connections")
data class ProviderConnectionEntity(
    @PrimaryKey val id: String,
    val providerType: String, // GEMINI_KEY, OPENAI, ANTHROPIC, MISTRAL, GROQ, OPENROUTER, OPENAI_COMPATIBLE
    val displayName: String,
    val encryptedApiKey: String, // Keystore AES-GCM ciphertext
    val maskedApiKey: String,
    val baseUrl: String,
    val customEndpointPath: String = "chat/completions",
    val defaultModelId: String,
    val planningModelId: String = "",
    val documentModelId: String = "",
    val textModelId: String = "",
    val fallbackModelId: String = "",
    val isDefault: Boolean = false,
    val connectionStatus: String = "NOT_CONFIGURED",
    val lastVerifiedAt: Long? = null,
    val isFlaggedInvalid: Boolean = false,
    val availableModelsJson: String = "[]",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "image_services")
data class ImageServiceEntity(
    @PrimaryKey val id: String,
    val serviceType: String, // GEMINI_IMAGE, OPENAI_IMAGES, OPENROUTER_IMAGE, CUSTOM_IMAGE_API
    val displayName: String,
    val encryptedApiKey: String,
    val maskedApiKey: String,
    val baseUrl: String,
    val customEndpointPath: String = "images/generations",
    val defaultModelId: String,
    val isDefault: Boolean = false,
    val connectionStatus: String = "NOT_CONFIGURED",
    val lastVerifiedAt: Long? = null,
    val availableModelsJson: String = "[]",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "tasks",
    indices = [Index("conversationId"), Index("currentState")]
)
data class TaskEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val title: String,
    val currentState: String, // CREATED, ANALYZING, DISCOVERING, PLANNING, WAITING_FOR_PERMISSION, EXECUTING, VERIFYING, RETRYING, COMPLETED, PARTIALLY_COMPLETED, FAILED, CANCELLED, WAITING_FOR_USER
    val planVersion: Int = 1,
    val currentStageLabel: String = "",
    val errorMessage: String? = null,
    val totalSteps: Int = 0,
    val completedSteps: Int = 0,
    val isCancelled: Boolean = false,
    val originalPrompt: String = "",
    val checkpointJson: String? = null,
    val lastCheckpointAt: Long = 0L,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "task_steps",
    foreignKeys = [
        ForeignKey(
            entity = TaskEntity::class,
            parentColumns = ["id"],
            childColumns = ["taskId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("taskId")]
)
data class TaskStepEntity(
    @PrimaryKey val id: String,
    val taskId: String,
    val stepOrder: Int,
    val toolId: String,
    val description: String,
    val dependsOnJson: String = "[]",
    val argumentsJson: String = "{}",
    val status: String = "PENDING", // PENDING, RUNNING, WAITING_FOR_APPROVAL, VERIFYING, COMPLETED, FAILED, CANCELLED
    val executionId: String? = null,
    val outputSummary: String? = null,
    val verificationStatus: String = "NOT_VERIFIED", // VERIFIED, VERIFIED_WITH_WARNINGS, NOT_VERIFIED, FAILED
    val verificationEvidenceJson: String? = null,
    val undoMetadataJson: String? = null,
    val retryCount: Int = 0,
    val errorMessage: String? = null,
    val callId: String = "",
    val providerCallId: String? = null,
    val modelOutputPayload: String? = null,
    val startedAt: Long? = null,
    val finishedAt: Long? = null
)

@Entity(
    tableName = "memories",
    indices = [Index("tier"), Index("conversationId")]
)
data class MemoryEntity(
    @PrimaryKey val id: String,
    val tier: String, // SHORT_TERM, LONG_TERM, OPERATIONAL
    val conversationId: String? = null,
    val taskId: String? = null,
    val memoryKey: String,
    val memoryValue: String,
    val tags: String = "",
    val confidence: Float = 1.0f,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "audit_logs",
    indices = [Index("timestamp"), Index("taskId")]
)
data class AuditLogEntity(
    @PrimaryKey val id: String,
    val actor: String, // "agent" or "user"
    val taskId: String? = null,
    val executionId: String,
    val toolId: String,
    val targetScope: String,
    val riskLevel: String,
    val permissionDecision: String,
    val userApproved: Boolean,
    val resultStatus: String,
    val evidenceSummary: String,
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "usage_ledger",
    indices = [Index("timestamp"), Index("providerId")]
)
data class UsageLedgerEntity(
    @PrimaryKey val id: String,
    val providerId: String,
    val modelId: String,
    val taskId: String? = null,
    val conversationId: String? = null,
    val requestId: String,
    val inputTokens: Int,
    val outputTokens: Int,
    val cachedTokens: Int = 0,
    val totalTokens: Int,
    val estimatedCostUsd: Double? = null,
    val reportedCostUsd: Double? = null,
    val usageConfidence: String, // REPORTED or ESTIMATED
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "granted_folders")
data class GrantedFolderEntity(
    @PrimaryKey val id: String,
    val uriString: String,
    val displayName: String,
    val canRead: Boolean = true,
    val canWrite: Boolean = true,
    val grantedAt: Long = System.currentTimeMillis(),
    val lastVerifiedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "research_cache")
data class ResearchCacheEntity(
    @PrimaryKey val cacheKey: String,
    val engineId: String,
    val query: String,
    val resultsJson: String,
    val createdAt: Long = System.currentTimeMillis(),
    val expiresAt: Long
)

@Entity(tableName = "scheduled_tasks")
data class ScheduledTaskEntity(
    @PrimaryKey val id: String,
    val workRequestId: String,
    val title: String,
    val payload: String,
    val triggerAtMs: Long,
    val status: String, // SCHEDULED, COMPLETED, CANCELLED
    val createdAt: Long = System.currentTimeMillis()
)
