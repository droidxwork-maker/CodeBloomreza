package com.example.tool.engine

import android.content.Context
import com.example.data.db.TaskStepEntity
import org.json.JSONObject

enum class ToolCategory {
    CODING_PROJECT,
    FILE_SYSTEM,
    ARCHIVE,
    WEB_RESEARCH,
    DOCUMENT,
    TEXT,
    IMAGE,
    AUDIO,
    VIDEO,
    DEVICE,
    CLIPBOARD,
    CALCULATION,
    MEMORY,
    TASK,
    TIME_SCHEDULE,
    SHARE_EXPORT,
    NETWORK,
    DISCOVERY,
    SCREEN_AGENT,
    APP_AGENT
}

enum class RiskLevel {
    READ_ONLY,
    LOW_RISK,
    MEDIUM_RISK,
    HIGH_RISK,
    DESTRUCTIVE
}

enum class ToolLifecycleStatus {
    PLANNED,
    NOT_IMPLEMENTED,
    IN_DEVELOPMENT,
    INTERNAL_TESTING,
    BETA,
    ACTIVE,
    DEGRADED,
    DISABLED,
    DEPRECATED,
    REMOVED
}

enum class ToolExecutionType {
    LOCAL_NATIVE,
    LOCAL_LIBRARY,
    WEBVIEW_DOM,
    AI_MODEL,
    HYBRID
}

enum class VerificationStrategy {
    NONE_READ_ONLY,
    FILE_EXISTS_AND_SIZE,
    FILE_HASH_MATCH,
    FILE_ABSENT,
    ARCHIVE_INTEGRITY,
    STATE_PERSISTED,
    HTTP_RESPONSE_OBSERVED,
    WEB_DOM_OBSERVED
}

data class ToolManifest(
    val toolId: String,
    val displayName: String,
    val description: String,
    val category: ToolCategory,
    val implementationVersion: String = "1.0.0",
    val schemaVersion: String = "1.0",
    val lifecycleStatus: ToolLifecycleStatus = ToolLifecycleStatus.ACTIVE,
    val executionType: ToolExecutionType = ToolExecutionType.LOCAL_NATIVE,
    val inputSchema: JSONObject,
    val requiredAndroidPermissions: List<String> = emptyList(),
    val requiresSafFolder: Boolean = false,
    val riskLevel: RiskLevel = RiskLevel.READ_ONLY,
    val networkRequirement: Boolean = false,
    val offlineCapable: Boolean = true,
    val timeoutMs: Long = 20_000L,
    val maxRetries: Int = 1,
    val isIdempotent: Boolean = true,
    val concurrencySafe: Boolean = true,
    val verificationStrategy: VerificationStrategy = VerificationStrategy.NONE_READ_ONLY,
    val knownLimitations: String = ""
)

data class ToolExecutionContext(
    val appContext: Context,
    val taskId: String,
    val stepId: String,
    val conversationId: String,
    val executionId: String,
    val connectionId: String = "",
    val modelId: String = "",
    val isAppAgentSession: Boolean = false
)

data class ToolExecutionOutput(
    val callId: String,
    val executionId: String,
    val success: Boolean,
    val structuredJson: JSONObject,
    val summaryForUser: String,
    val summaryForModel: String,
    val targetPathOrScope: String = "",
    val evidenceJson: JSONObject = JSONObject(),
    val undoMetadataJson: JSONObject? = null,
    val errorMessage: String? = null,
    val durationMs: Long = 0L
)

interface AgentTool {
    val manifest: ToolManifest
    suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput
}

data class ApprovalRequestUi(
    val callId: String,
    val taskId: String,
    val toolId: String,
    val displayName: String,
    val target: String,
    val pathScope: String,
    val changeType: String,
    val riskLevel: RiskLevel,
    val consequence: String,
    val argumentsPreview: String
)
