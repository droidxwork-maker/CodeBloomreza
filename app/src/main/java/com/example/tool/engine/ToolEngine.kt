package com.example.tool.engine

import android.content.Context
import com.example.data.db.AuditLogEntity
import com.example.data.db.GovernanceDao
import com.example.permission.PermissionEvaluation
import com.example.permission.PermissionManager
import com.example.security.SecurityGuards
import com.example.settings.AgentSettingsState
import com.example.tool.impl.APP_AGENT_ALLOWED_TOOL_IDS
import com.example.tool.impl.APP_AGENT_ONLY_TOOL_IDS
import com.example.tool.impl.APP_AGENT_WEB_TOOL_IDS
import com.example.tool.impl.classifyTerminalCommandRisk
import com.example.tool.registry.ToolRegistry
import com.example.verification.VerificationEngine
import com.example.verification.VerificationOutcome
import com.example.verification.VerificationStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.util.UUID

data class ExecutedToolRecord(
    val output: ToolExecutionOutput,
    val verification: VerificationOutcome
)

class ToolEngine(
    private val appContext: Context,
    private val registry: ToolRegistry,
    private val permissionManager: PermissionManager,
    private val verificationEngine: VerificationEngine,
    private val governanceDao: GovernanceDao
) {
    suspend fun executeToolCall(
        callId: String,
        toolId: String,
        argumentsJson: String,
        taskId: String,
        stepId: String,
        conversationId: String,
        settings: AgentSettingsState,
        connectionId: String = "",
        modelId: String = "",
        isAppAgentMode: Boolean = false,
        onApprovalRequired: suspend (ApprovalRequestUi) -> Boolean
    ): ExecutedToolRecord {
        val executionId = "exec_${UUID.randomUUID().toString().take(8)}"
        val startMs = System.currentTimeMillis()

        if (isAppAgentMode) {
            val isAllowed = toolId in APP_AGENT_ALLOWED_TOOL_IDS &&
                (settings.appAgentTerminalEnabled || toolId != "terminal_exec") &&
                (settings.appAgentWebSearchEnabled || toolId !in APP_AGENT_WEB_TOOL_IDS)
            if (!isAllowed) {
                val reason = "Tool '$toolId' is blocked in isolated App Agent mode."
                val errOut = ToolExecutionOutput(callId, executionId, false, JSONObject(), reason, reason, errorMessage = "App Agent isolation violation")
                logAudit(taskId, executionId, toolId, "", RiskLevel.READ_ONLY.name, "REJECTED_APP_AGENT_ISOLATION", false, "FAILED", reason)
                return ExecutedToolRecord(errOut, VerificationOutcome(VerificationStatus.FAILED, reason, JSONObject()))
            }
        } else if (toolId in APP_AGENT_ONLY_TOOL_IDS) {
            val reason = "Tool '$toolId' is restricted to the App Agent workspace."
            val errOut = ToolExecutionOutput(callId, executionId, false, JSONObject(), reason, reason, errorMessage = "App Agent-only tool")
            logAudit(taskId, executionId, toolId, "", RiskLevel.READ_ONLY.name, "REJECTED_OUTSIDE_APP_AGENT", false, "FAILED", reason)
            return ExecutedToolRecord(errOut, VerificationOutcome(VerificationStatus.FAILED, reason, JSONObject()))
        }

        val tool = registry.getTool(toolId)
        if (tool == null) {
            val errOut = ToolExecutionOutput(
                callId = callId,
                executionId = executionId,
                success = false,
                structuredJson = JSONObject(),
                summaryForUser = "Unknown tool rejected: $toolId",
                summaryForModel = "Tool '$toolId' does not exist in active ToolRegistry.",
                errorMessage = "Unknown toolId"
            )
            logAudit(taskId, executionId, toolId, "", RiskLevel.READ_ONLY.name, "REJECTED_UNKNOWN", false, "FAILED", "Unknown toolId")
            return ExecutedToolRecord(errOut, VerificationOutcome(VerificationStatus.FAILED, "Unknown tool", JSONObject()))
        }

        val manifest = tool.manifest
        if (manifest.lifecycleStatus != ToolLifecycleStatus.ACTIVE && manifest.lifecycleStatus != ToolLifecycleStatus.BETA) {
            val errOut = ToolExecutionOutput(callId, executionId, false, JSONObject(), "Tool not active", "Tool '$toolId' is ${manifest.lifecycleStatus}.", errorMessage = "Inactive tool")
            logAudit(taskId, executionId, toolId, "", manifest.riskLevel.name, "REJECTED_INACTIVE", false, "FAILED", "Inactive tool")
            return ExecutedToolRecord(errOut, VerificationOutcome(VerificationStatus.FAILED, "Inactive tool", JSONObject()))
        }

        val parsedArgs = runCatching { JSONObject(argumentsJson.ifBlank { "{}" }) }.getOrNull()
        if (parsedArgs == null) {
            val errOut = ToolExecutionOutput(callId, executionId, false, JSONObject(), "Invalid JSON arguments", "Arguments must be valid JSON.", errorMessage = "Invalid JSON")
            logAudit(taskId, executionId, toolId, "", manifest.riskLevel.name, "REJECTED_SCHEMA", false, "FAILED", "Invalid JSON")
            return ExecutedToolRecord(errOut, VerificationOutcome(VerificationStatus.FAILED, "Invalid JSON", JSONObject()))
        }

        normalizeToolArguments(toolId, parsedArgs)

        // Schema required-field validation (supports nested objects, arrays, numbers, booleans, and strings)
        val requiredArr = manifest.inputSchema.optJSONArray("required")
        if (requiredArr != null) {
            val missing = (0 until requiredArr.length()).map { requiredArr.optString(it) }
                .filter { key ->
                    if (!parsedArgs.has(key) || parsedArgs.isNull(key)) return@filter true
                    when (val value = parsedArgs.opt(key)) {
                        is String -> value.isBlank()
                        is org.json.JSONArray -> value.length() == 0
                        is JSONObject -> false
                        else -> false
                    }
                }
            if (missing.isNotEmpty()) {
                val expectedKeys = manifest.inputSchema.optJSONObject("properties")
                    ?.keys()
                    ?.asSequence()
                    ?.toList()
                    .orEmpty()
                val expectedHint = if (expectedKeys.isNotEmpty()) {
                    " Expected parameter(s): ${expectedKeys.joinToString()}."
                } else ""
                val errOut = ToolExecutionOutput(
                    callId, executionId, false, JSONObject(),
                    "Missing required argument(s): ${missing.joinToString()}",
                    "Schema validation failed. Missing required fields: ${missing.joinToString()}.$expectedHint",
                    errorMessage = "Schema validation failed"
                )
                return ExecutedToolRecord(errOut, VerificationOutcome(VerificationStatus.FAILED, "Schema validation failed", JSONObject()))
            }
        }

        val targetHint = listOfNotNull(
            parsedArgs.optString("project_name").takeIf { it.isNotBlank() },
            parsedArgs.optString("uri_or_path").takeIf { it.isNotBlank() }
                ?: parsedArgs.optString("relative_path").takeIf { it.isNotBlank() }
                ?: parsedArgs.optString("relative_dir").takeIf { it.isNotBlank() }
                ?: parsedArgs.optString("dest_relative_path").takeIf { it.isNotBlank() }
        ).joinToString("/").ifBlank {
            parsedArgs.optString("url")
                .ifBlank { parsedArgs.optString("command").take(120) }
                .ifBlank { parsedArgs.optString("query") }
                .ifBlank { parsedArgs.optString("package_name") }
                .ifBlank { parsedArgs.optString("title") }
                .ifBlank { parsedArgs.optString("prompt").take(120) }
        }

        val effectiveManifest = when (toolId) {
            "terminal_exec" -> manifest.copy(riskLevel = classifyTerminalCommandRisk(parsedArgs.optString("command")))
            "web_automate" -> {
                val actions = parsedArgs.optJSONArray("actions")
                var hasInteractiveMutation = false
                if (actions != null) {
                    for (i in 0 until actions.length()) {
                        val actionType = actions.optJSONObject(i)?.optString("type").orEmpty().lowercase()
                        if (actionType == "click" || actionType == "type") {
                            hasInteractiveMutation = true
                            break
                        }
                    }
                }
                manifest.copy(riskLevel = if (hasInteractiveMutation) RiskLevel.MEDIUM_RISK else RiskLevel.READ_ONLY)
            }
            "http_api_request" -> {
                val method = parsedArgs.optString("method", "GET").uppercase()
                val risk = if (method == "GET" || method == "HEAD") RiskLevel.LOW_RISK else RiskLevel.MEDIUM_RISK
                manifest.copy(riskLevel = risk)
            }
            "launch_app_or_intent" -> {
                val actionType = parsedArgs.optString("action_type", "").trim().lowercase()
                val risk = if (actionType in setOf("launch_package", "open_deep_link", "open_settings")) {
                    RiskLevel.LOW_RISK
                } else {
                    RiskLevel.MEDIUM_RISK
                }
                manifest.copy(riskLevel = risk)
            }
            else -> manifest
        }

        val permEval = permissionManager.evaluateToolExecution(effectiveManifest, settings, targetHint)
        var userApproved = false
        when (permEval) {
            is PermissionEvaluation.Blocked -> {
                val out = ToolExecutionOutput(callId, executionId, false, JSONObject(), permEval.reason, permEval.reason, errorMessage = permEval.reason)
                logAudit(taskId, executionId, toolId, targetHint, effectiveManifest.riskLevel.name, "BLOCKED", false, "FAILED", permEval.reason)
                return ExecutedToolRecord(out, VerificationOutcome(VerificationStatus.FAILED, permEval.reason, JSONObject()))
            }
            is PermissionEvaluation.MissingAndroidPermission -> {
                val out = ToolExecutionOutput(callId, executionId, false, JSONObject(), permEval.guidance, permEval.guidance, targetPathOrScope = targetHint, errorMessage = "Missing Android permission")
                logAudit(taskId, executionId, toolId, targetHint, effectiveManifest.riskLevel.name, "MISSING_ANDROID_PERMISSION", false, "FAILED", permEval.guidance)
                return ExecutedToolRecord(out, VerificationOutcome(VerificationStatus.FAILED, permEval.guidance, JSONObject()))
            }
            is PermissionEvaluation.NeedsUserApproval -> {
                val approvalReq = ApprovalRequestUi(
                    callId = callId,
                    taskId = taskId,
                    toolId = toolId,
                    displayName = effectiveManifest.displayName,
                    target = targetHint.ifBlank { effectiveManifest.category.name },
                    pathScope = parsedArgs.optString("working_dir").ifBlank { targetHint.ifBlank { "App Workspace / Local" } },
                    changeType = effectiveManifest.displayName,
                    riskLevel = effectiveManifest.riskLevel,
                    consequence = permEval.reason,
                    argumentsPreview = SecurityGuards.redactSecrets(parsedArgs.toString(2).take(300))
                )
                userApproved = onApprovalRequired(approvalReq)
                if (!userApproved) {
                    val out = ToolExecutionOutput(callId, executionId, false, JSONObject(), "Cancelled by user", "User denied permission to run $toolId.", targetPathOrScope = targetHint, errorMessage = "User denied")
                    logAudit(taskId, executionId, toolId, targetHint, effectiveManifest.riskLevel.name, "DENIED_BY_USER", false, "CANCELLED", "User declined confirmation")
                    return ExecutedToolRecord(out, VerificationOutcome(VerificationStatus.NOT_VERIFIED, "Denied by user", JSONObject()))
                }
            }
            PermissionEvaluation.Allowed -> {
                userApproved = true
            }
        }

        val ctx = ToolExecutionContext(
            appContext = appContext,
            taskId = taskId,
            stepId = stepId,
            conversationId = conversationId,
            executionId = executionId,
            connectionId = connectionId,
            modelId = modelId,
            isAppAgentSession = isAppAgentMode
        )

        val effectiveTimeoutMs = when {
            isAppAgentMode -> {
                maxOf(manifest.timeoutMs, settings.appAgentToolTimeoutMs).coerceIn(30_000L, 600_000L)
            }
            toolId == "record_audio_note" -> {
                val recSec = parsedArgs.optInt("duration_seconds", 10).coerceIn(1, 120)
                maxOf(manifest.timeoutMs, recSec * 1000L + 15_000L).coerceAtMost(150_000L)
            }
            manifest.executionType == ToolExecutionType.AI_MODEL -> {
                maxOf(manifest.timeoutMs, settings.toolTimeoutMs).coerceIn(15_000L, 70_000L)
            }
            else -> {
                minOf(manifest.timeoutMs, settings.toolTimeoutMs.coerceAtLeast(10_000L))
            }
        }

        val maxAttempts = if (manifest.isIdempotent && manifest.maxRetries > 0) {
            val configuredRetries = if (isAppAgentMode) settings.appAgentMaxRetries else settings.maxRetriesPerStep
            configuredRetries.coerceIn(0, 10) + 1
        } else {
            1
        }
        var lastOutput: ToolExecutionOutput? = null
        var attempt = 0
        while (attempt < maxAttempts) {
            attempt++
            try {
                val rawOut = withTimeout(effectiveTimeoutMs) {
                    tool.execute(parsedArgs, ctx)
                }
                lastOutput = rawOut.copy(
                    callId = callId,
                    durationMs = System.currentTimeMillis() - startMs
                )
                if (lastOutput.success) break
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastOutput = ToolExecutionOutput(
                    callId = callId,
                    executionId = executionId,
                    success = false,
                    structuredJson = JSONObject(),
                    summaryForUser = "Tool timed out or failed: ${e.localizedMessage}",
                    summaryForModel = "Execution exception: ${e.localizedMessage}",
                    targetPathOrScope = targetHint,
                    errorMessage = e.localizedMessage,
                    durationMs = System.currentTimeMillis() - startMs
                )
            }
            if (attempt < maxAttempts) {
                delay(minOf(1_500L, 250L * attempt))
            }
        }

        val finalOut = lastOutput!!
        val verification = verificationEngine.verify(effectiveManifest, finalOut)
        logAudit(
            taskId = taskId,
            executionId = executionId,
            toolId = toolId,
            scope = finalOut.targetPathOrScope.ifBlank { targetHint },
            risk = effectiveManifest.riskLevel.name,
            decision = if (permEval is PermissionEvaluation.NeedsUserApproval) "APPROVED_BY_USER" else "POLICY_ALLOWED",
            approved = userApproved,
            status = verification.status.name,
            evidence = verification.summary
        )
        return ExecutedToolRecord(finalOut, verification)
    }

    private suspend fun logAudit(
        taskId: String,
        executionId: String,
        toolId: String,
        scope: String,
        risk: String,
        decision: String,
        approved: Boolean,
        status: String,
        evidence: String
    ) {
        governanceDao.insertAuditLog(
            AuditLogEntity(
                id = UUID.randomUUID().toString(),
                actor = "agent",
                taskId = taskId,
                executionId = executionId,
                toolId = toolId,
                targetScope = SecurityGuards.redactSecrets(scope.take(200)),
                riskLevel = risk,
                permissionDecision = decision,
                userApproved = approved,
                resultStatus = status,
                evidenceSummary = SecurityGuards.redactSecrets(evidence.take(300))
            )
        )
    }

    private fun normalizeToolArguments(toolId: String, parsedArgs: JSONObject) {
        fun copyFirstStringAlias(targetKey: String, aliases: List<String>) {
            val current = parsedArgs.optString(targetKey, "").trim()
            if (current.isNotEmpty() && current != "null") return
            for (alias in aliases) {
                val candidate = parsedArgs.opt(alias)
                if (candidate is String) {
                    val trimmed = candidate.trim()
                    if (trimmed.isNotEmpty() && trimmed != "null") {
                        parsedArgs.put(targetKey, trimmed)
                        return
                    }
                }
            }
        }

        when (toolId) {
            "project_create_or_open" -> {
                copyFirstStringAlias("project_name", listOf("name", "project", "project_dir", "folder_name"))
            }
            "project_write_file",
            "project_read_file",
            "project_patch_file",
            "project_delete_file" -> {
                copyFirstStringAlias("relative_path", listOf("path", "file_path", "filepath", "file"))
            }
            "project_create_dir" -> {
                val hasBatch = (parsedArgs.optJSONArray("relative_dirs")?.length() ?: 0) > 0
                if (!hasBatch) {
                    copyFirstStringAlias("relative_dir", listOf("relative_path", "dir", "path", "folder", "directory", "folder_path", "dir_path"))
                }
            }
            "screen_click", "screen_long_press" -> {
                if (!parsedArgs.has("node_id")) {
                    for (alias in listOf("id", "target_id", "element_id")) {
                        val v = parsedArgs.optInt(alias, -1)
                        if (v > 0) {
                            parsedArgs.put("node_id", v)
                            break
                        }
                    }
                }
                copyFirstStringAlias("query", listOf("text", "label", "target", "description"))
            }
            "screen_type" -> {
                copyFirstStringAlias("text", listOf("value", "input", "content", "message"))
                if (!parsedArgs.has("node_id")) {
                    for (alias in listOf("id", "target_id", "element_id")) {
                        val v = parsedArgs.optInt(alias, -1)
                        if (v > 0) {
                            parsedArgs.put("node_id", v)
                            break
                        }
                    }
                }
                copyFirstStringAlias("query", listOf("field", "hint", "label", "target"))
            }
            "screen_scroll" -> {
                copyFirstStringAlias("direction", listOf("dir", "scroll_direction"))
            }
            "screen_scroll_to" -> {
                copyFirstStringAlias("query", listOf("text", "label", "target", "description"))
                copyFirstStringAlias("direction", listOf("dir", "scroll_direction"))
            }
            "screen_wait_for" -> {
                copyFirstStringAlias("query", listOf("text", "label", "target", "element"))
                copyFirstStringAlias("package_name", listOf("package", "app_package"))
            }
            "screen_act_batch" -> {
                if (!parsedArgs.has("actions") && parsedArgs.has("steps")) {
                    parsedArgs.optJSONArray("steps")?.let { parsedArgs.put("actions", it) }
                }
            }
            "screen_global_action" -> {
                copyFirstStringAlias("action", listOf("name", "type", "global_action"))
            }
        }
    }
}
