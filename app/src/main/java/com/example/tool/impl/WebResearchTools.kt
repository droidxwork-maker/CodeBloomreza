package com.example.tool.impl

import com.example.ai.models.CapabilityRegistry
import com.example.ai.models.CitationItem
import com.example.ai.models.ProviderType
import com.example.ai.models.UnifiedAiRequest
import com.example.ai.models.UnifiedMessage
import com.example.ai.models.UnifiedStreamEvent
import com.example.ai.providers.ProviderRepository
import com.example.localization.AppLanguage
import com.example.research.ResearchStatus
import com.example.research.WebViewResearchEngine
import com.example.security.SecurityGuards
import com.example.settings.SettingsPreferencesRepository
import com.example.tool.engine.AgentTool
import com.example.tool.engine.RiskLevel
import com.example.tool.engine.ToolCategory
import com.example.tool.engine.ToolExecutionContext
import com.example.tool.engine.ToolExecutionOutput
import com.example.tool.engine.ToolExecutionType
import com.example.tool.engine.ToolManifest
import com.example.tool.engine.VerificationStrategy
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

data class GroundedSearchResult(
    val query: String,
    val answer: String,
    val citations: List<CitationItem>,
    val modelUsed: String,
    val providerType: String
)

interface GroundedSearchExecutor {
    suspend fun search(
        query: String,
        connectionId: String,
        modelId: String,
        taskId: String,
        conversationId: String,
        languageLabel: String
    ): Result<GroundedSearchResult>
}

class ProviderGroundedSearchExecutor(
    private val providerRepository: ProviderRepository
) : GroundedSearchExecutor {
    override suspend fun search(
        query: String,
        connectionId: String,
        modelId: String,
        taskId: String,
        conversationId: String,
        languageLabel: String
    ): Result<GroundedSearchResult> {
        val requestedConn = providerRepository.getConnectionOrDefault(connectionId.ifBlank { null })
        val requestedType = requestedConn?.providerType?.let { runCatching { ProviderType.valueOf(it) }.getOrNull() }
        val activeConn = if (requestedConn != null && requestedType == ProviderType.GEMINI_KEY) {
            requestedConn
        } else {
            providerRepository.getConnectionOrDefault(ProviderRepository.DEFAULT_GEMINI_CONNECTION_ID)
                ?.takeIf { it.providerType == ProviderType.GEMINI_KEY.name }
                ?: return Result.failure(IllegalStateException("Configure a Google Gemini API key in Settings to use Google Search Grounding."))
        }

        val activeType = ProviderType.GEMINI_KEY
        val effectiveModel = CapabilityRegistry.normalizeModelId(
            activeType,
            modelId.ifBlank { activeConn.defaultModelId }
        )

        val request = UnifiedAiRequest(
            connectionId = activeConn.id,
            providerType = activeType,
            modelId = effectiveModel,
            systemInstruction = "You are a real-time Google Search research module. " +
                "Run Google Search for the user's query and return an accurate, concise, up-to-date factual answer in $languageLabel, " +
                "including key figures, dates, and URLs/sources returned by Search.",
            messages = listOf(UnifiedMessage(role = "user", content = query)),
            // CRITICAL: Keep tools empty here so Tool.googleSearch() never collides with FunctionDeclarations (HTTP 400).
            tools = emptyList(),
            maxOutputTokens = 2048,
            temperature = 0.2f,
            enableGoogleSearchGrounding = true
        )

        val answerBuf = StringBuilder()
        val citations = mutableListOf<CitationItem>()
        val seenUrls = mutableSetOf<String>()
        var failureMessage: String? = null

        providerRepository.streamRequest(
            connection = activeConn,
            request = request,
            taskId = taskId,
            conversationId = conversationId
        ).collect { event ->
            when (event) {
                is UnifiedStreamEvent.TextDelta -> answerBuf.append(event.delta)
                is UnifiedStreamEvent.GroundingCitations -> {
                    event.citations.forEach { c ->
                        if (seenUrls.add(c.url)) citations.add(c)
                    }
                }
                is UnifiedStreamEvent.Failed -> failureMessage = event.message
                is UnifiedStreamEvent.UsageReported,
                is UnifiedStreamEvent.ReasoningDelta,
                is UnifiedStreamEvent.ToolCallRequested,
                is UnifiedStreamEvent.Completed -> Unit
            }
        }

        if (failureMessage != null && answerBuf.isBlank()) {
            return Result.failure(IllegalStateException(failureMessage))
        }

        val answerText = answerBuf.toString().trim()
        if (answerText.isBlank() && citations.isEmpty()) {
            return Result.failure(IllegalStateException("Google Search Grounding returned an empty result."))
        }

        return Result.success(
            GroundedSearchResult(
                query = query,
                answer = answerText,
                citations = citations,
                modelUsed = effectiveModel,
                providerType = activeType.name
            )
        )
    }
}

private fun webSchema(props: Map<String, Pair<String, String>>, required: List<String> = emptyList()): JSONObject {
    val p = JSONObject()
    props.forEach { (k, v) -> p.put(k, JSONObject().put("type", v.first).put("description", v.second)) }
    return JSONObject().put("type", "object").put("properties", p).put("required", JSONArray(required))
}

fun buildWebResearchTools(
    webEngine: WebViewResearchEngine,
    settingsRepo: SettingsPreferencesRepository,
    groundedSearchExecutor: GroundedSearchExecutor? = null
): List<AgentTool> = listOf(
    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "google_web_search",
            displayName = "Google Web Search (Live Grounding)",
            description = "Queries live Google Search Grounding for real-time web answers, news, prices, weather, and verified source URLs alongside local device tools.",
            category = ToolCategory.WEB_RESEARCH,
            executionType = ToolExecutionType.AI_MODEL,
            inputSchema = webSchema(
                mapOf("query" to ("string" to "Specific search query for real-time Google Search")),
                required = listOf("query")
            ),
            riskLevel = RiskLevel.READ_ONLY,
            networkRequirement = true,
            offlineCapable = false,
            timeoutMs = 60_000L,
            verificationStrategy = VerificationStrategy.HTTP_RESPONSE_OBSERVED,
            knownLimitations = "Requires active internet connection and a Gemini provider."
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val settings = settingsRepo.settingsFlow.first()
            if (!settings.googleSearchGroundingEnabled && context.taskId != "manual_studio") {
                return ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = false,
                    structuredJson = JSONObject(),
                    summaryForUser = "Google Search Grounding is disabled in Settings",
                    summaryForModel = "Google Search Grounding is disabled in user settings; use web_search instead.",
                    errorMessage = "Disabled in settings"
                )
            }
            val executor = groundedSearchExecutor
                ?: return ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = false,
                    structuredJson = JSONObject(),
                    summaryForUser = "Google Search Grounding executor unavailable",
                    summaryForModel = "Grounded search backend is not wired; try web_search instead.",
                    errorMessage = "Executor unavailable"
                )

            val query = args.optString("query").trim()
            val langLabel = AppLanguage.resolveEffective(settings.language).nativeLabel
            val res = executor.search(
                query = query,
                connectionId = context.connectionId,
                modelId = context.modelId,
                taskId = context.taskId,
                conversationId = context.conversationId,
                languageLabel = langLabel
            )

            return res.fold(
                onSuccess = { data ->
                    val citationsArr = JSONArray(
                        data.citations.map { c ->
                            JSONObject()
                                .put("title", c.title)
                                .put("url", c.url)
                                .put("domain", c.domain)
                                .put("snippet", c.snippet)
                        }
                    )
                    val json = JSONObject()
                        .put("query", data.query)
                        .put("answer", data.answer)
                        .put("model", data.modelUsed)
                        .put("provider", data.providerType)
                        .put("citation_count", data.citations.size)
                        .put("citations", citationsArr)
                    val evidence = JSONObject()
                        .put("grounded", true)
                        .put("model", data.modelUsed)
                        .put("citation_count", data.citations.size)
                        .put("domains", JSONArray(data.citations.map { it.domain }.distinct()))
                    ToolExecutionOutput(
                        callId = context.executionId,
                        executionId = context.executionId,
                        success = true,
                        structuredJson = json,
                        summaryForUser = "Google Search (${data.modelUsed}): ${data.citations.size} source(s)",
                        summaryForModel = SecurityGuards.wrapUntrustedContent("google_web_search:$query", json.toString()),
                        targetPathOrScope = "google://search",
                        evidenceJson = evidence
                    )
                },
                onFailure = { e ->
                    ToolExecutionOutput(
                        callId = context.executionId,
                        executionId = context.executionId,
                        success = false,
                        structuredJson = JSONObject(),
                        summaryForUser = "Google Search failed: ${e.localizedMessage}",
                        summaryForModel = "Google Search Grounding failed (${e.localizedMessage}). You may fall back to web_search (WebView) if needed.",
                        targetPathOrScope = "google://search",
                        errorMessage = e.localizedMessage ?: "Google Search failed"
                    )
                }
            )
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "web_search",
            displayName = "Web Search (WebView)",
            description = "Searches public web search engines (DuckDuckGo, Bing, Google) inside an isolated Android WebView without any Search API key.",
            category = ToolCategory.WEB_RESEARCH,
            executionType = ToolExecutionType.WEBVIEW_DOM,
            inputSchema = webSchema(
                mapOf(
                    "query" to ("string" to "Search query"),
                    "engine" to ("string" to "Optional engine override: duckduckgo, bing, google"),
                    "max_results" to ("integer" to "Maximum results (default 5)")
                ),
                required = listOf("query")
            ),
            riskLevel = RiskLevel.READ_ONLY,
            networkRequirement = true,
            offlineCapable = false,
            timeoutMs = 30_000L,
            verificationStrategy = VerificationStrategy.WEB_DOM_OBSERVED,
            knownLimitations = "Subject to public search engine CAPTCHA or DOM layout changes."
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val settings = settingsRepo.settingsFlow.first()
            if (!settings.webResearchEnabled) {
                return ToolExecutionOutput(context.executionId, context.executionId, false, JSONObject(), "Web Research disabled in Settings", "Web Research is disabled by user settings.", errorMessage = "Disabled in settings")
            }
            val query = args.optString("query")
            val engine = args.optString("engine", settings.preferredSearchEngine).ifBlank { settings.preferredSearchEngine }
            val maxRes = args.optInt("max_results", settings.maxSearchResults).coerceIn(1, 10)
            val (status, results) = webEngine.searchWeb(query, engine, "en", maxRes)
            val arr = JSONArray()
            results.forEach { r ->
                arr.put(
                    JSONObject()
                        .put("rank", r.rank)
                        .put("title", r.title)
                        .put("url", r.destinationUrl)
                        .put("domain", r.sourceDomain)
                        .put("snippet", r.snippet)
                        .put("engine", r.engineId)
                )
            }
            val json = JSONObject()
                .put("status", status.name)
                .put("result_count", results.size)
                .put("results", arr)
            val ok = results.isNotEmpty() || status == ResearchStatus.SUCCESS
            return ToolExecutionOutput(
                callId = context.executionId,
                executionId = context.executionId,
                success = ok,
                structuredJson = json,
                summaryForUser = "WebView search ($engine): ${results.size} result(s) [${status.name}]",
                summaryForModel = SecurityGuards.wrapUntrustedContent("web_search:$query", json.toString()),
                targetPathOrScope = "webview://$engine",
                evidenceJson = JSONObject().put("status", status.name).put("count", results.size)
            )
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "extract_page_content",
            displayName = "Open & Extract Webpage (WebView)",
            description = "Opens a validated HTTPS webpage in isolated WebView (with optional JS rendering, selector waiting, and scrolling) and extracts visible text, headings, tables, and links.",
            category = ToolCategory.WEB_RESEARCH,
            executionType = ToolExecutionType.WEBVIEW_DOM,
            inputSchema = webSchema(
                mapOf(
                    "url" to ("string" to "HTTPS URL to open in WebView"),
                    "render_js" to ("boolean" to "Set true for JavaScript-heavy/SPA pages"),
                    "wait_for_selector" to ("string" to "Optional CSS selector to wait for before extraction"),
                    "scroll_steps" to ("integer" to "Number of downward scroll steps (0-5) to load lazy content")
                ),
                required = listOf("url")
            ),
            riskLevel = RiskLevel.READ_ONLY,
            networkRequirement = true,
            offlineCapable = false,
            timeoutMs = 28_000L,
            verificationStrategy = VerificationStrategy.WEB_DOM_OBSERVED
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val url = args.optString("url")
            val renderJs = args.optBoolean("render_js", false)
            val waitSelector = args.optString("wait_for_selector", "").takeIf { it.isNotBlank() }
            val scrollSteps = args.optInt("scroll_steps", 0).coerceIn(0, 5)
            val page = webEngine.extractPageDynamic(
                url = url,
                renderJs = renderJs,
                waitForSelector = waitSelector,
                scrollSteps = scrollSteps,
                timeoutMs = 22_000L
            )
            val json = JSONObject()
                .put("status", page.status.name)
                .put("original_url", page.originalUrl)
                .put("final_url", page.finalUrl)
                .put("title", page.title)
                .put("domain", page.domain)
                .put("rendered_via_js", page.renderedViaJs)
                .put("headings", JSONArray(page.headings))
                .put("tables", JSONArray(page.tablesJson))
                .put("links", JSONArray(page.linksJson))
                .put("main_text", page.mainText)
                .put("content_hash", page.contentHash)
                .put("retrieved_at", page.retrievedAt)
            val ok = page.status == ResearchStatus.SUCCESS && page.mainText.isNotBlank()
            return ToolExecutionOutput(
                callId = context.executionId,
                executionId = context.executionId,
                success = ok,
                structuredJson = json,
                summaryForUser = if (ok) "Extracted ${page.mainText.length} chars from ${page.domain}${if (page.renderedViaJs) " (JS)" else ""}" else "Page status: ${page.status.name}",
                summaryForModel = SecurityGuards.wrapUntrustedContent("webpage:${page.finalUrl}", json.toString()),
                targetPathOrScope = page.finalUrl,
                evidenceJson = JSONObject().put("final_url", page.finalUrl).put("hash", page.contentHash).put("status", page.status.name).put("rendered_via_js", page.renderedViaJs),
                errorMessage = if (ok) null else "Extraction status: ${page.status.name}"
            )
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "web_automate",
            displayName = "Dynamic WebView Browser Automation",
            description = "Loads a public HTTPS URL in Android WebView and executes sequential DOM automation actions (wait, wait_for_selector, scroll, click, type, extract) for JS-heavy web apps and pagination.",
            category = ToolCategory.WEB_RESEARCH,
            executionType = ToolExecutionType.WEBVIEW_DOM,
            inputSchema = JSONObject()
                .put("type", "object")
                .put(
                    "properties",
                    JSONObject()
                        .put("url", JSONObject().put("type", "string").put("description", "HTTPS URL to open"))
                        .put("timeout_ms", JSONObject().put("type", "integer").put("description", "Overall timeout in ms (5000..45000)"))
                        .put(
                            "actions",
                            JSONObject()
                                .put("type", "array")
                                .put("description", "Sequential browser actions to run after page load")
                                .put(
                                    "items",
                                    JSONObject()
                                        .put("type", "object")
                                        .put(
                                            "properties",
                                            JSONObject()
                                                .put(
                                                    "type",
                                                    JSONObject()
                                                        .put("type", "string")
                                                        .put("enum", JSONArray(listOf("wait", "wait_for_selector", "scroll", "click", "type", "extract")))
                                                        .put("description", "Action type")
                                                )
                                                .put("selector", JSONObject().put("type", "string").put("description", "CSS selector for wait_for_selector, click, type, or scroll"))
                                                .put("text", JSONObject().put("type", "string").put("description", "Text to input for 'type' action"))
                                                .put("text_contains", JSONObject().put("type", "string").put("description", "Visible button/link text fallback for 'click'"))
                                                .put(
                                                    "direction",
                                                    JSONObject()
                                                        .put("type", "string")
                                                        .put("enum", JSONArray(listOf("down", "up", "top", "bottom")))
                                                        .put("description", "Scroll direction")
                                                )
                                                .put("pixels", JSONObject().put("type", "integer").put("description", "Scroll distance in pixels"))
                                                .put("ms", JSONObject().put("type", "integer").put("description", "Wait duration in ms"))
                                                .put("timeout_ms", JSONObject().put("type", "integer").put("description", "Selector wait timeout in ms"))
                                                .put("submit", JSONObject().put("type", "boolean").put("description", "Submit form after typing"))
                                        )
                                        .put("required", JSONArray(listOf("type")))
                                )
                        )
                )
                .put("required", JSONArray(listOf("url", "actions"))),
            riskLevel = RiskLevel.READ_ONLY,
            networkRequirement = true,
            offlineCapable = false,
            timeoutMs = 45_000L,
            verificationStrategy = VerificationStrategy.WEB_DOM_OBSERVED
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val url = args.optString("url")
            val timeoutMs = args.optLong("timeout_ms", 25_000L).coerceIn(5_000L, 45_000L)
            val arr = args.optJSONArray("actions") ?: JSONArray()
            val actions = (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val type = o.optString("type").trim()
                if (type.isBlank()) return@mapNotNull null
                com.example.research.WebAutomationAction(
                    type = type,
                    selector = o.optString("selector", ""),
                    text = o.optString("text", ""),
                    textContains = o.optString("text_contains", ""),
                    direction = o.optString("direction", "down"),
                    pixels = o.optInt("pixels", 700),
                    ms = o.optLong("ms", 1000L),
                    timeoutMs = o.optLong("timeout_ms", 5000L),
                    submit = o.optBoolean("submit", false)
                )
            }
            if (actions.isEmpty()) {
                return ToolExecutionOutput(context.executionId, context.executionId, false, JSONObject(), "No valid WebView actions supplied", "Actions array is empty", errorMessage = "Empty actions")
            }
            val page = webEngine.automatePage(url, actions, timeoutMs)
            val json = JSONObject()
                .put("status", page.status.name)
                .put("original_url", page.originalUrl)
                .put("final_url", page.finalUrl)
                .put("title", page.title)
                .put("domain", page.domain)
                .put("action_logs", JSONArray(page.actionLogs))
                .put("headings", JSONArray(page.headings))
                .put("tables", JSONArray(page.tablesJson))
                .put("links", JSONArray(page.linksJson))
                .put("main_text", page.mainText)
                .put("content_hash", page.contentHash)
            val ok = page.status == ResearchStatus.SUCCESS
            return ToolExecutionOutput(
                callId = context.executionId,
                executionId = context.executionId,
                success = ok,
                structuredJson = json,
                summaryForUser = "WebView automation (${page.actionLogs.size} action(s)): ${page.status.name} on ${page.domain}",
                summaryForModel = SecurityGuards.wrapUntrustedContent("web_automate:${page.finalUrl}", json.toString()),
                targetPathOrScope = page.finalUrl,
                evidenceJson = JSONObject().put("final_url", page.finalUrl).put("actions", page.actionLogs.size).put("status", page.status.name).put("hash", page.contentHash),
                errorMessage = if (ok) null else "WebView automation status: ${page.status.name}"
            )
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "search_within_page",
            displayName = "Search Within Webpage",
            description = "Loads a webpage via WebView and finds paragraphs matching a keyword.",
            category = ToolCategory.WEB_RESEARCH,
            executionType = ToolExecutionType.WEBVIEW_DOM,
            inputSchema = webSchema(
                mapOf(
                    "url" to ("string" to "HTTPS URL"),
                    "keyword" to ("string" to "Keyword to locate in page text")
                ),
                required = listOf("url", "keyword")
            ),
            riskLevel = RiskLevel.READ_ONLY,
            networkRequirement = true,
            offlineCapable = false
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val url = args.optString("url")
            val kw = args.optString("keyword")
            val page = webEngine.extractPage(url)
            val snippets = page.mainText.split("\n").filter { it.contains(kw, ignoreCase = true) }.take(12)
            val json = JSONObject()
                .put("final_url", page.finalUrl)
                .put("status", page.status.name)
                .put("matches", JSONArray(snippets))
            return ToolExecutionOutput(
                callId = context.executionId,
                executionId = context.executionId,
                success = page.status == ResearchStatus.SUCCESS,
                structuredJson = json,
                summaryForUser = "Found ${snippets.size} matching snippet(s) on ${page.domain}",
                summaryForModel = SecurityGuards.wrapUntrustedContent("page_search:${page.finalUrl}", json.toString()),
                targetPathOrScope = page.finalUrl
            )
        }
    }
)
