package com.example.planning

import com.example.ai.models.CitationItem
import com.example.ai.models.UnifiedMessage
import com.example.ai.models.UnifiedToolCall
import org.json.JSONArray
import org.json.JSONObject

data class TaskCheckpointState(
    val version: Int = 3,
    val completedTurns: Int = 0,
    val stepCounter: Int = 0,
    val executedCallSignatures: List<String> = emptyList(),
    val checkpointMessages: List<UnifiedMessage> = emptyList(),
    val toolCards: List<ToolCardUi> = emptyList(),
    val citations: List<CitationItem> = emptyList(),
    val totalInputTokens: Int = 0,
    val totalOutputTokens: Int = 0,
    val anyEstimated: Boolean = true,
    val activeProjectName: String? = null,
    val lastFailureCategory: String? = null,
    val lastFailureMessage: String? = null,
    val lastRetryAfterSeconds: Long? = null,
    val pausedAtMs: Long? = null,
    val partialAssistantText: String? = null,
    val recoveryCount: Int = 0,
    val lastModelId: String? = null,
    val lastProviderId: String? = null,
    val unlockedToolIds: List<String> = emptyList()
)

object TaskCheckpointCodec {

    fun encode(state: TaskCheckpointState): String {
        val root = JSONObject()
            .put("version", state.version)
            .put("completed_turns", state.completedTurns)
            .put("step_counter", state.stepCounter)
            .put("total_input_tokens", state.totalInputTokens)
            .put("total_output_tokens", state.totalOutputTokens)
            .put("any_estimated", state.anyEstimated)
            .put("executed_call_signatures", JSONArray(state.executedCallSignatures))
            .put("unlocked_tool_ids", JSONArray(state.unlockedToolIds))
            .put("recovery_count", state.recoveryCount)
        state.activeProjectName?.takeIf { it.isNotBlank() }?.let {
            root.put("active_project_name", it)
        }
        state.lastFailureCategory?.takeIf { it.isNotBlank() }?.let {
            root.put("checkpoint_failure_category", it)
        }
        state.lastFailureMessage?.takeIf { it.isNotBlank() }?.let {
            root.put("checkpoint_failure_msg", it)
        }
        state.lastRetryAfterSeconds?.takeIf { it > 0L }?.let {
            root.put("checkpoint_retry_after", it)
        }
        state.pausedAtMs?.takeIf { it > 0L }?.let {
            root.put("paused_at_ms", it)
        }
        state.partialAssistantText?.takeIf { it.isNotBlank() }?.let {
            root.put("partial_assistant_text", it)
        }
        state.lastModelId?.takeIf { it.isNotBlank() }?.let {
            root.put("last_model_id", it)
        }
        state.lastProviderId?.takeIf { it.isNotBlank() }?.let {
            root.put("last_provider_id", it)
        }

        val msgsArr = JSONArray()
        state.checkpointMessages.forEach { msg ->
            val msgObj = JSONObject()
                .put("role", msg.role)
                .put("content", msg.content)
            msg.toolCallId?.let { msgObj.put("tool_call_id", it) }
            msg.providerCallId?.let { msgObj.put("provider_call_id", it) }
            msg.toolName?.let { msgObj.put("tool_name", it) }
            if (msg.toolCalls.isNotEmpty()) {
                val tcArr = JSONArray()
                msg.toolCalls.forEach { tc ->
                    val tcObj = JSONObject()
                        .put("call_id", tc.callId)
                        .put("tool_id", tc.toolId)
                        .put("arguments_json", tc.argumentsJson)
                        .put("is_thought", tc.isThought)
                    tc.providerCallId?.let { tcObj.put("provider_call_id", it) }
                    tc.thoughtSignature?.let { tcObj.put("thought_signature", it) }
                    tcArr.put(tcObj)
                }
                msgObj.put("tool_calls", tcArr)
            }
            msgsArr.put(msgObj)
        }
        root.put("checkpoint_messages", msgsArr)

        val cardsArr = JSONArray()
        state.toolCards.forEach { card ->
            cardsArr.put(
                JSONObject()
                    .put("callId", card.callId)
                    .put("toolId", card.toolId)
                    .put("category", card.category)
                    .put("description", card.description)
                    .put("status", card.status)
                    .put("durationMs", card.durationMs)
                    .put("summary", card.summary)
                    .put("verificationStatus", card.verificationStatus)
                    .put("argumentsPreview", card.argumentsPreview)
                    .put("outputPreview", card.outputPreview)
                    .put("evidenceSummary", card.evidenceSummary)
            )
        }
        root.put("tool_cards", cardsArr)

        val citesArr = JSONArray()
        state.citations.forEach { c ->
            citesArr.put(
                JSONObject()
                    .put("title", c.title)
                    .put("url", c.url)
                    .put("domain", c.domain)
                    .put("snippet", c.snippet)
            )
        }
        root.put("citations", citesArr)
        return root.toString()
    }

    fun decode(json: String?): TaskCheckpointState? {
        if (json.isNullOrBlank()) return null
        return runCatching {
            val root = JSONObject(json)
            val sigsArr = root.optJSONArray("executed_call_signatures") ?: JSONArray()
            val sigs = (0 until sigsArr.length()).mapNotNull { sigsArr.optString(it).takeIf { s -> s.isNotEmpty() } }
            val unlockedArr = root.optJSONArray("unlocked_tool_ids") ?: JSONArray()
            val unlockedIds = (0 until unlockedArr.length()).mapNotNull { unlockedArr.optString(it).takeIf { s -> s.isNotEmpty() } }

            val msgsArr = root.optJSONArray("checkpoint_messages") ?: JSONArray()
            val msgs = (0 until msgsArr.length()).mapNotNull { i ->
                val obj = msgsArr.optJSONObject(i) ?: return@mapNotNull null
                val tcArr = obj.optJSONArray("tool_calls") ?: JSONArray()
                val toolCalls = (0 until tcArr.length()).mapNotNull { j ->
                    val tcObj = tcArr.optJSONObject(j) ?: return@mapNotNull null
                    UnifiedToolCall(
                        callId = tcObj.optString("call_id", ""),
                        toolId = tcObj.optString("tool_id", ""),
                        argumentsJson = tcObj.optString("arguments_json", "{}"),
                        providerCallId = tcObj.optString("provider_call_id", "").takeIf { it.isNotEmpty() },
                        isThought = tcObj.optBoolean("is_thought", false),
                        thoughtSignature = tcObj.optString("thought_signature", "").takeIf { it.isNotEmpty() }
                    )
                }
                UnifiedMessage(
                    role = obj.optString("role", "user"),
                    content = obj.optString("content", ""),
                    toolCallId = obj.optString("tool_call_id", "").takeIf { it.isNotEmpty() },
                    providerCallId = obj.optString("provider_call_id", "").takeIf { it.isNotEmpty() },
                    toolName = obj.optString("tool_name", "").takeIf { it.isNotEmpty() },
                    toolCalls = toolCalls
                )
            }

            val cardsArr = root.optJSONArray("tool_cards") ?: JSONArray()
            val cards = (0 until cardsArr.length()).mapNotNull { i ->
                val obj = cardsArr.optJSONObject(i) ?: return@mapNotNull null
                ToolCardUi(
                    callId = obj.optString("callId", ""),
                    toolId = obj.optString("toolId", ""),
                    category = obj.optString("category", "TOOL"),
                    description = obj.optString("description", ""),
                    status = obj.optString("status", "COMPLETED"),
                    durationMs = obj.optLong("durationMs", 0L),
                    summary = obj.optString("summary", ""),
                    verificationStatus = obj.optString("verificationStatus", "NOT_VERIFIED"),
                    argumentsPreview = obj.optString("argumentsPreview", ""),
                    outputPreview = obj.optString("outputPreview", ""),
                    evidenceSummary = obj.optString("evidenceSummary", "")
                )
            }

            val citesArr = root.optJSONArray("citations") ?: JSONArray()
            val cites = (0 until citesArr.length()).mapNotNull { i ->
                val obj = citesArr.optJSONObject(i) ?: return@mapNotNull null
                val url = obj.optString("url", "")
                if (url.isBlank()) return@mapNotNull null
                CitationItem(
                    title = obj.optString("title", url),
                    url = url,
                    domain = obj.optString("domain", ""),
                    snippet = obj.optString("snippet", "")
                )
            }

            val retryAfter = if (root.has("checkpoint_retry_after") && !root.isNull("checkpoint_retry_after")) {
                root.optLong("checkpoint_retry_after").takeIf { it > 0L }
            } else null
            val pausedAt = if (root.has("paused_at_ms") && !root.isNull("paused_at_ms")) {
                root.optLong("paused_at_ms").takeIf { it > 0L }
            } else null

            TaskCheckpointState(
                version = root.optInt("version", 1),
                completedTurns = root.optInt("completed_turns", 0),
                stepCounter = root.optInt("step_counter", 0),
                executedCallSignatures = sigs,
                checkpointMessages = msgs,
                toolCards = cards,
                citations = cites,
                totalInputTokens = root.optInt("total_input_tokens", 0),
                totalOutputTokens = root.optInt("total_output_tokens", 0),
                anyEstimated = root.optBoolean("any_estimated", true),
                activeProjectName = root.optString("active_project_name", "").takeIf { it.isNotEmpty() },
                lastFailureCategory = root.optString("checkpoint_failure_category", "").takeIf { it.isNotEmpty() },
                lastFailureMessage = root.optString("checkpoint_failure_msg", "").takeIf { it.isNotEmpty() },
                lastRetryAfterSeconds = retryAfter,
                pausedAtMs = pausedAt,
                partialAssistantText = root.optString("partial_assistant_text", "").takeIf { it.isNotEmpty() },
                recoveryCount = root.optInt("recovery_count", 0),
                lastModelId = root.optString("last_model_id", "").takeIf { it.isNotEmpty() },
                lastProviderId = root.optString("last_provider_id", "").takeIf { it.isNotEmpty() },
                unlockedToolIds = unlockedIds
            )
        }.getOrNull()
    }
}
