package com.example.tool.impl

import com.example.accessibility.AgentAccessibilityController
import com.example.accessibility.AgentOverlayMode
import com.example.accessibility.BatchScreenStep
import com.example.accessibility.ScreenActionResult
import com.example.tool.engine.AgentTool
import com.example.tool.engine.RiskLevel
import com.example.tool.engine.ToolCategory
import com.example.tool.engine.ToolExecutionContext
import com.example.tool.engine.ToolExecutionOutput
import com.example.tool.engine.ToolManifest
import com.example.tool.engine.VerificationStrategy
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

val ACCESSIBILITY_SCOPED_TOOL_IDS: Set<String> = setOf(
    "screen_inspect",
    "screen_click",
    "screen_type",
    "screen_scroll",
    "screen_global_action",
    "screen_act_batch",
    "screen_scroll_to",
    "screen_wait_for",
    "screen_long_press",
    "screen_swipe"
)

private fun screenSchema(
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

private fun strProp(desc: String): JSONObject = JSONObject().put("type", "string").put("description", desc)
private fun intProp(desc: String): JSONObject = JSONObject().put("type", "integer").put("description", desc)
private fun boolProp(desc: String): JSONObject = JSONObject().put("type", "boolean").put("description", desc)

private suspend fun ensureOverlayMinimizedForScreenAction() {
    if (AgentAccessibilityController.overlayMode.value == AgentOverlayMode.ACTIVE_EXPANDED) {
        AgentAccessibilityController.minimizeOverlayForExecution()
        delay(120L)
    }
}

private fun buildScreenActionOutput(
    context: ToolExecutionContext,
    res: ScreenActionResult
): ToolExecutionOutput {
    val json = JSONObject()
        .put("success", res.success)
        .put("message", res.message)
        .put("active_package", res.activePackage)
    if (res.targetX > 0 || res.targetY > 0) {
        json.put("x", res.targetX)
        json.put("y", res.targetY)
    }
    val snap = res.snapshot
    if (snap != null && snap.success) {
        json.put("window_title", snap.windowTitle)
        json.put("node_count", snap.nodes.size)
        json.put("ui_tree", snap.toCompactPromptText())
    }
    return ToolExecutionOutput(
        callId = context.executionId,
        executionId = context.executionId,
        success = res.success,
        structuredJson = json,
        summaryForUser = res.message,
        summaryForModel = json.toString(),
        errorMessage = if (res.success) null else res.message
    )
}

fun buildScreenAgentTools(): List<AgentTool> = listOf(

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "screen_inspect",
            displayName = "Inspect Screen UI Tree",
            description = "Reads the active app's visible UI elements (buttons, inputs, text labels, coordinates, and node_ids) via Android Accessibility UI Tree in compact format. Password fields are masked automatically.",
            category = ToolCategory.SCREEN_AGENT,
            inputSchema = screenSchema(
                mapOf(
                    "max_nodes" to intProp("Maximum UI nodes to return (default 90, max 120)")
                )
            ),
            riskLevel = RiskLevel.READ_ONLY,
            concurrencySafe = false,
            verificationStrategy = VerificationStrategy.NONE_READ_ONLY
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val maxNodes = args.optInt("max_nodes", 90).coerceIn(10, 120)
            ensureOverlayMinimizedForScreenAction()
            val snap = AgentAccessibilityController.inspectActiveScreen(maxNodes)
            val json = JSONObject()
                .put("success", snap.success)
                .put("active_package", snap.activePackage)
                .put("window_title", snap.windowTitle)
                .put("screen_size", "${snap.screenWidth}x${snap.screenHeight}")
                .put("node_count", snap.nodes.size)
                .put("ui_tree", snap.toCompactPromptText())
            if (!snap.error.isNullOrBlank()) {
                json.put("error", snap.error)
            }
            return ToolExecutionOutput(
                callId = context.executionId,
                executionId = context.executionId,
                success = snap.success,
                structuredJson = json,
                summaryForUser = if (snap.success) {
                    "Inspected ${snap.nodes.size} UI nodes in ${snap.activePackage.ifBlank { "screen" }}."
                } else {
                    snap.error ?: "Unable to inspect screen."
                },
                summaryForModel = json.toString(),
                errorMessage = if (snap.success) null else (snap.error ?: "Screen inspect failed")
            )
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "screen_click",
            displayName = "Move AI Cursor & Click",
            description = "Moves the visible AI Agent mouse pointer to a UI element (by node_id, text/desc query, or x/y coordinates), clicks it, and automatically returns the updated screen UI tree.",
            category = ToolCategory.SCREEN_AGENT,
            inputSchema = screenSchema(
                mapOf(
                    "node_id" to intProp("Exact node_id from latest ui_tree (preferred)"),
                    "query" to strProp("Optional button text, content description, or view_id substring if node_id is omitted"),
                    "x" to intProp("Optional screen X coordinate in pixels"),
                    "y" to intProp("Optional screen Y coordinate in pixels")
                )
            ),
            riskLevel = RiskLevel.LOW_RISK,
            isIdempotent = false,
            concurrencySafe = false,
            maxRetries = 0,
            verificationStrategy = VerificationStrategy.STATE_PERSISTED
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            ensureOverlayMinimizedForScreenAction()
            val nodeId = if (args.has("node_id") && !args.isNull("node_id")) args.optInt("node_id", -1).takeIf { it > 0 } else null
            val query = args.optString("query", "").trim().takeIf { it.isNotBlank() }
            val x = if (args.has("x") && !args.isNull("x")) args.optInt("x", -1).takeIf { it >= 0 } else null
            val y = if (args.has("y") && !args.isNull("y")) args.optInt("y", -1).takeIf { it >= 0 } else null

            val res = AgentAccessibilityController.clickNodeOrPoint(
                nodeId = nodeId,
                query = query,
                x = x,
                y = y
            )
            return buildScreenActionOutput(context, res)
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "screen_type",
            displayName = "Type Text Into Input",
            description = "Moves the AI Agent cursor to an editable input field (by node_id, query, or focused field), enters text (optionally clearing first or submitting with IME Enter), and returns the updated screen UI tree.",
            category = ToolCategory.SCREEN_AGENT,
            inputSchema = screenSchema(
                props = mapOf(
                    "text" to strProp("Text to enter into the input field"),
                    "node_id" to intProp("Optional node_id of the editable field from latest ui_tree"),
                    "query" to strProp("Optional hint/label/view_id of the input field"),
                    "submit" to boolProp("Set true to trigger IME Enter/Search/Send after typing (default false)"),
                    "clear_first" to boolProp("Replace existing field text (default true; false appends)")
                ),
                required = listOf("text")
            ),
            riskLevel = RiskLevel.LOW_RISK,
            isIdempotent = false,
            concurrencySafe = false,
            maxRetries = 0,
            verificationStrategy = VerificationStrategy.STATE_PERSISTED
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            ensureOverlayMinimizedForScreenAction()
            val text = args.optString("text", "")
            val nodeId = if (args.has("node_id") && !args.isNull("node_id")) args.optInt("node_id", -1).takeIf { it > 0 } else null
            val query = args.optString("query", "").trim().takeIf { it.isNotBlank() }
            val submit = args.optBoolean("submit", false)
            val clearFirst = args.optBoolean("clear_first", true)

            val res = AgentAccessibilityController.typeIntoNode(
                text = text,
                nodeId = nodeId,
                query = query,
                submit = submit,
                clearFirst = clearFirst
            )
            return buildScreenActionOutput(context, res)
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "screen_scroll",
            displayName = "Scroll Screen",
            description = "Moves the AI Agent cursor, scrolls the active screen ('down', 'up', 'left', or 'right'), and automatically returns the updated screen UI tree.",
            category = ToolCategory.SCREEN_AGENT,
            inputSchema = screenSchema(
                mapOf(
                    "direction" to JSONObject()
                        .put("type", "string")
                        .put("enum", JSONArray(listOf("down", "up", "left", "right")))
                        .put("description", "Scroll direction (default 'down' reveals content lower on the page)")
                )
            ),
            riskLevel = RiskLevel.LOW_RISK,
            isIdempotent = false,
            concurrencySafe = false,
            maxRetries = 0,
            verificationStrategy = VerificationStrategy.STATE_PERSISTED
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            ensureOverlayMinimizedForScreenAction()
            val dir = args.optString("direction", "down").ifBlank { "down" }
            val res = AgentAccessibilityController.scrollScreen(direction = dir)
            return buildScreenActionOutput(context, res)
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "screen_global_action",
            displayName = "System Navigation Action",
            description = "Performs Android global navigation actions ('back', 'home', 'recents', 'notifications', 'quick_settings') and automatically returns the updated screen UI tree.",
            category = ToolCategory.SCREEN_AGENT,
            inputSchema = screenSchema(
                props = mapOf(
                    "action" to JSONObject()
                        .put("type", "string")
                        .put("enum", JSONArray(listOf("back", "home", "recents", "notifications", "quick_settings")))
                        .put("description", "System action to execute")
                ),
                required = listOf("action")
            ),
            riskLevel = RiskLevel.LOW_RISK,
            isIdempotent = false,
            concurrencySafe = false,
            maxRetries = 0,
            verificationStrategy = VerificationStrategy.STATE_PERSISTED
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            ensureOverlayMinimizedForScreenAction()
            val action = args.optString("action", "back").ifBlank { "back" }
            val res = AgentAccessibilityController.runGlobalAction(action)
            return buildScreenActionOutput(context, res)
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "screen_act_batch",
            displayName = "Run Multi-Step Screen Actions",
            description = "Executes a sequence of up to 8 UI steps (click, type, long_press, scroll, swipe, wait, global_action) in a single fast turn and returns the updated screen UI tree. Ideal for flows like clicking a search field, typing a query, and submitting.",
            category = ToolCategory.SCREEN_AGENT,
            inputSchema = screenSchema(
                props = mapOf(
                    "actions" to JSONObject()
                        .put("type", "array")
                        .put(
                            "description",
                            "Ordered list of 1..8 screen actions. Prefer 'query' for elements across transitions (or omit node_id/query on 'type' right after clicking a search bar)."
                        )
                        .put(
                            "items",
                            JSONObject()
                                .put("type", "object")
                                .put(
                                    "properties",
                                    JSONObject()
                                        .put(
                                            "action",
                                            JSONObject()
                                                .put("type", "string")
                                                .put("enum", JSONArray(listOf("click", "type", "long_press", "scroll", "swipe", "wait", "global_action")))
                                        )
                                        .put("node_id", intProp("Optional node_id from current ui_tree"))
                                        .put("query", strProp("Optional text/desc/view_id match (or global action name)"))
                                        .put("text", strProp("Text to type for action='type'"))
                                        .put("submit", boolProp("Submit IME enter after typing (default false)"))
                                        .put("clear_first", boolProp("Replace existing field text (default true)"))
                                        .put("direction", strProp("Scroll direction: down, up, left, right"))
                                        .put("x", intProp("Start/tap X pixel coordinate"))
                                        .put("y", intProp("Start/tap Y pixel coordinate"))
                                        .put("x2", intProp("End X coordinate for swipe"))
                                        .put("y2", intProp("End Y coordinate for swipe"))
                                        .put("duration_ms", intProp("Gesture duration in ms (for long_press/swipe)"))
                                        .put("wait_ms", intProp("Wait/settle delay in ms (100..4000)"))
                                )
                                .put("required", JSONArray(listOf("action")))
                        )
                ),
                required = listOf("actions")
            ),
            riskLevel = RiskLevel.LOW_RISK,
            isIdempotent = false,
            concurrencySafe = false,
            maxRetries = 0,
            verificationStrategy = VerificationStrategy.STATE_PERSISTED
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            ensureOverlayMinimizedForScreenAction()
            val arr = args.optJSONArray("actions") ?: JSONArray()
            val steps = mutableListOf<BatchScreenStep>()
            for (i in 0 until minOf(arr.length(), 8)) {
                val obj = arr.optJSONObject(i) ?: continue
                val act = obj.optString("action", "").trim()
                if (act.isEmpty()) continue
                steps.add(
                    BatchScreenStep(
                        action = act,
                        nodeId = if (obj.has("node_id") && !obj.isNull("node_id")) obj.optInt("node_id", -1).takeIf { it > 0 } else null,
                        query = obj.optString("query", "").trim().takeIf { it.isNotBlank() },
                        text = if (obj.has("text") && !obj.isNull("text")) obj.optString("text", "") else null,
                        submit = obj.optBoolean("submit", false),
                        clearFirst = obj.optBoolean("clear_first", true),
                        direction = obj.optString("direction", "down").ifBlank { "down" },
                        x = if (obj.has("x") && !obj.isNull("x")) obj.optInt("x", -1).takeIf { it >= 0 } else null,
                        y = if (obj.has("y") && !obj.isNull("y")) obj.optInt("y", -1).takeIf { it >= 0 } else null,
                        x2 = if (obj.has("x2") && !obj.isNull("x2")) obj.optInt("x2", -1).takeIf { it >= 0 } else null,
                        y2 = if (obj.has("y2") && !obj.isNull("y2")) obj.optInt("y2", -1).takeIf { it >= 0 } else null,
                        durationMs = obj.optLong("duration_ms", 340L),
                        waitMs = obj.optLong("wait_ms", 260L)
                    )
                )
            }
            val res = AgentAccessibilityController.executeBatchScreenActions(steps)
            return buildScreenActionOutput(context, res)
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "screen_scroll_to",
            displayName = "Scroll Until Element Found",
            description = "Scrolls locally up to max_scrolls times until a UI element matching 'query' appears on screen, highlights it with the cursor, and returns the updated screen UI tree.",
            category = ToolCategory.SCREEN_AGENT,
            inputSchema = screenSchema(
                props = mapOf(
                    "query" to strProp("Text, content description, or view_id substring to scroll until visible"),
                    "direction" to JSONObject()
                        .put("type", "string")
                        .put("enum", JSONArray(listOf("down", "up", "left", "right")))
                        .put("description", "Scroll direction (default 'down')"),
                    "max_scrolls" to intProp("Maximum scroll attempts (default 6, max 10)")
                ),
                required = listOf("query")
            ),
            riskLevel = RiskLevel.LOW_RISK,
            isIdempotent = false,
            concurrencySafe = false,
            maxRetries = 0,
            verificationStrategy = VerificationStrategy.STATE_PERSISTED
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            ensureOverlayMinimizedForScreenAction()
            val query = args.optString("query", "").trim()
            val dir = args.optString("direction", "down").ifBlank { "down" }
            val maxScrolls = args.optInt("max_scrolls", 6).coerceIn(1, 10)
            val res = AgentAccessibilityController.scrollUntilFound(
                query = query,
                direction = dir,
                maxScrolls = maxScrolls
            )
            return buildScreenActionOutput(context, res)
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "screen_wait_for",
            displayName = "Wait For Screen Element or Change",
            description = "Waits locally up to timeout_ms for a specific text/element ('query'), foreground app ('package_name'), or any UI update to finish loading, then returns the updated screen UI tree.",
            category = ToolCategory.SCREEN_AGENT,
            inputSchema = screenSchema(
                props = mapOf(
                    "query" to strProp("Optional element text/label/view_id to wait for"),
                    "package_name" to strProp("Optional app package substring to wait for"),
                    "timeout_ms" to intProp("Wait timeout in milliseconds (default 5000, max 12000)")
                )
            ),
            riskLevel = RiskLevel.READ_ONLY,
            isIdempotent = true,
            concurrencySafe = false,
            maxRetries = 0,
            verificationStrategy = VerificationStrategy.NONE_READ_ONLY
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            ensureOverlayMinimizedForScreenAction()
            val query = args.optString("query", "").trim().takeIf { it.isNotBlank() }
            val pkg = args.optString("package_name", "").trim().takeIf { it.isNotBlank() }
            val timeoutMs = args.optLong("timeout_ms", 5_000L).coerceIn(500L, 12_000L)
            val res = AgentAccessibilityController.waitForScreenElement(
                query = query,
                packageName = pkg,
                timeoutMs = timeoutMs
            )
            return buildScreenActionOutput(context, res)
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "screen_long_press",
            displayName = "Long Press Screen Element",
            description = "Moves the AI Agent cursor to a UI element (node_id, query, or x/y), performs a long press (context menus, drag triggers, app icons), and returns the updated screen UI tree.",
            category = ToolCategory.SCREEN_AGENT,
            inputSchema = screenSchema(
                mapOf(
                    "node_id" to intProp("Exact node_id from latest ui_tree"),
                    "query" to strProp("Optional button/item text or description"),
                    "x" to intProp("Optional screen X coordinate in pixels"),
                    "y" to intProp("Optional screen Y coordinate in pixels"),
                    "duration_ms" to intProp("Hold duration in ms (default 650, max 1800)")
                )
            ),
            riskLevel = RiskLevel.LOW_RISK,
            isIdempotent = false,
            concurrencySafe = false,
            maxRetries = 0,
            verificationStrategy = VerificationStrategy.STATE_PERSISTED
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            ensureOverlayMinimizedForScreenAction()
            val nodeId = if (args.has("node_id") && !args.isNull("node_id")) args.optInt("node_id", -1).takeIf { it > 0 } else null
            val query = args.optString("query", "").trim().takeIf { it.isNotBlank() }
            val x = if (args.has("x") && !args.isNull("x")) args.optInt("x", -1).takeIf { it >= 0 } else null
            val y = if (args.has("y") && !args.isNull("y")) args.optInt("y", -1).takeIf { it >= 0 } else null
            val durationMs = args.optLong("duration_ms", 650L).coerceIn(450L, 1_800L)
            val res = AgentAccessibilityController.longPressNodeOrPoint(
                nodeId = nodeId,
                query = query,
                x = x,
                y = y,
                durationMs = durationMs
            )
            return buildScreenActionOutput(context, res)
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "screen_swipe",
            displayName = "Swipe Between Coordinates",
            description = "Moves the AI Agent cursor and performs a custom swipe gesture from (x1, y1) to (x2, y2) in screen pixels (useful for sliders, carousels, dismissing cards, pull-to-refresh) and returns the updated screen UI tree.",
            category = ToolCategory.SCREEN_AGENT,
            inputSchema = screenSchema(
                props = mapOf(
                    "x1" to intProp("Start X coordinate in pixels"),
                    "y1" to intProp("Start Y coordinate in pixels"),
                    "x2" to intProp("End X coordinate in pixels"),
                    "y2" to intProp("End Y coordinate in pixels"),
                    "duration_ms" to intProp("Swipe duration in ms (default 340, range 120..1500)")
                ),
                required = listOf("x1", "y1", "x2", "y2")
            ),
            riskLevel = RiskLevel.LOW_RISK,
            isIdempotent = false,
            concurrencySafe = false,
            maxRetries = 0,
            verificationStrategy = VerificationStrategy.STATE_PERSISTED
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            ensureOverlayMinimizedForScreenAction()
            val x1 = args.optInt("x1", -1)
            val y1 = args.optInt("y1", -1)
            val x2 = args.optInt("x2", -1)
            val y2 = args.optInt("y2", -1)
            if (x1 < 0 || y1 < 0 || x2 < 0 || y2 < 0) {
                return buildScreenActionOutput(
                    context,
                    com.example.accessibility.ScreenActionResult(
                        success = false,
                        message = "Valid non-negative x1, y1, x2, y2 coordinates are required."
                    )
                )
            }
            val durationMs = args.optLong("duration_ms", 340L).coerceIn(120L, 1_500L)
            val res = AgentAccessibilityController.swipeScreen(x1, y1, x2, y2, durationMs)
            return buildScreenActionOutput(context, res)
        }
    }
)
