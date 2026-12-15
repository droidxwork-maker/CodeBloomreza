package com.example

import androidx.compose.ui.unit.dp
import com.example.ai.models.CapabilityRegistry
import com.example.ai.models.CapabilitySupport
import com.example.ai.models.CustomApiProtocol
import com.example.ai.models.ProviderType
import com.example.ai.models.UnifiedToolCall
import com.example.ai.models.UnifiedToolSchema
import com.example.ai.providers.ImageServiceProtocolHelpers
import com.example.ai.providers.ImageServiceType
import com.example.localization.ArabicStrings
import com.example.localization.ChineseStrings
import com.example.localization.EnglishStrings
import com.example.localization.FrenchStrings
import com.example.localization.HindiStrings
import com.example.localization.PersianStrings
import com.example.localization.PortugueseStrings
import com.example.localization.SpanishStrings
import com.example.planning.LOAD_TOOLS_TOOL_ID
import com.example.planning.LazyToolDiscovery
import com.example.planning.StageTaskLimitHelper
import com.example.planning.ToolCatalogEntry
import com.example.planning.resolveOrchestratorToolRouting
import com.example.research.HtmlResearchParser
import com.example.research.ResearchStatus
import com.example.security.SecurityGuards
import com.example.settings.AgentSettingsState
import com.example.settings.SettingsPreferencesRepository
import com.example.tool.engine.RiskLevel
import com.example.tool.impl.ChainOp
import com.example.tool.impl.TextStreamProcessors
import com.example.tool.impl.classifyTerminalCommandRisk
import com.example.tool.impl.evaluateJqQuery
import com.example.tool.impl.expandCommandSubstitutions
import com.example.tool.impl.matchesGlob
import com.example.tool.impl.parseShellChains
import com.example.tool.impl.splitRawCommandChains
import com.example.ui.components.MdBlock
import com.example.ui.components.TableAlignment
import com.example.ui.components.computeIndicatorTarget
import com.example.ui.components.computeRtlScrollTarget
import com.example.ui.components.computeTableColumnWidths
import com.example.ui.components.formatLanguageDisplayName
import com.example.ui.components.parseMarkdownBlocks
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import org.junit.Test

/**
 * Local JVM unit tests for app settings, RTL tab geometry, Markdown layout, Grounding routing, and Terminal sandbox.
 */
class ExampleUnitTest {
    @Test
    fun terminalParser_handlesQuotesChainsPipesRedirectsAndEnv() {
        val chains = parseShellChains(
            raw = """curl -s -H "Accept: application/json" https://api.github.com/zen | grep -i "keep" > ${'$'}STORAGE/Download/zen.txt && sha256sum ${'$'}STORAGE/Download/zen.txt""",
            env = mapOf("STORAGE" to "/storage/emulated/0")
        )
        assertEquals(2, chains.size)
        assertEquals(ChainOp.NONE, chains[0].chainOp)
        assertEquals(2, chains[0].stages.size)
        assertEquals(listOf("curl", "-s", "-H", "Accept: application/json", "https://api.github.com/zen"), chains[0].stages[0].args)
        assertEquals(listOf("grep", "-i", "keep"), chains[0].stages[1].args)
        assertEquals("/storage/emulated/0/Download/zen.txt", chains[0].redirect?.path)
        assertFalse(chains[0].redirect?.append ?: true)

        assertEquals(ChainOp.AND, chains[1].chainOp)
        assertEquals(listOf("sha256sum", "/storage/emulated/0/Download/zen.txt"), chains[1].stages[0].args)
    }

    @Test
    fun terminalRiskClassifier_differentiatesReadNetworkWriteAndDestructive() {
        assertEquals(RiskLevel.READ_ONLY, classifyTerminalCommandRisk("pwd && ls -la ~/downloads | grep json"))
        assertEquals(RiskLevel.LOW_RISK, classifyTerminalCommandRisk("ping -c 3 1.1.1.1 && curl -I https://api.github.com"))
        assertEquals(RiskLevel.MEDIUM_RISK, classifyTerminalCommandRisk("curl -L -o /storage/emulated/0/Download/data.json https://example.com/data.json"))
        assertEquals(RiskLevel.MEDIUM_RISK, classifyTerminalCommandRisk("echo hello >> notes.txt"))
        assertEquals(RiskLevel.DESTRUCTIVE, classifyTerminalCommandRisk("mkdir -p tmp && rm -r tmp"))
    }

    @Test
    fun terminalJqAndSecurity_extractsNestedJsonAndBlocksExecutableArtifacts() {
        val sampleJson = """{"status":"ok","items":[{"name":"first"},{"name":"second","count":42}]}"""
        assertEquals("second", evaluateJqQuery(sampleJson, ".items[1].name").getOrThrow())
        assertEquals("42", evaluateJqQuery(sampleJson, ".items[1].count").getOrThrow())
        assertEquals("2", evaluateJqQuery(sampleJson, ".items.length").getOrThrow())

        assertTrue(SecurityGuards.isDisallowedExecutableArtifact("plugin.dex"))
        assertTrue(SecurityGuards.isDisallowedExecutableArtifact("libnative.so"))
        assertTrue(SecurityGuards.isDisallowedExecutableArtifact("module.jar"))
        assertFalse(SecurityGuards.isDisallowedExecutableArtifact("/storage/emulated/0/Download/report.pdf"))
        assertFalse(SecurityGuards.isDisallowedExecutableArtifact("dataset.json"))
    }
    @Test
    fun addition_isCorrect() {
        assertEquals(4, 2 + 2)
    }

    @Test
    fun googleSearchGrounding_isEnabledByDefault() {
        val defaultSettings = com.example.settings.AgentSettingsState()
        assertTrue(defaultSettings.googleSearchGroundingEnabled)
    }

    @Test
    fun groundingRouting_keepsDeviceToolsAndGoogleSearchTogetherWhenSupported() {
        val schemas = listOf(
            UnifiedToolSchema("google_web_search", "Live search", JSONObject()),
            UnifiedToolSchema("search_files", "Search files", JSONObject()),
            UnifiedToolSchema("get_battery_status", "Battery info", JSONObject())
        )

        // With Grounding ON on Gemini: uses google_web_search + all device tools, with native flag false (no 400 collision)
        val groundingOn = resolveOrchestratorToolRouting(
            allSchemas = schemas,
            supportsToolCalling = CapabilitySupport.SUPPORTED,
            supportsGoogleSearchGrounding = true,
            googleSearchRequested = true
        )
        assertFalse(groundingOn.useNativeGoogleSearch)
        assertEquals(
            listOf("google_web_search", "search_files", "get_battery_status"),
            groundingOn.callableSchemas.map { it.toolId }
        )

        // With Grounding OFF: strips google_web_search while retaining all local device tools
        val groundingOff = resolveOrchestratorToolRouting(
            allSchemas = schemas,
            supportsToolCalling = CapabilitySupport.SUPPORTED,
            supportsGoogleSearchGrounding = true,
            googleSearchRequested = false
        )
        assertFalse(groundingOff.useNativeGoogleSearch)
        assertEquals(
            listOf("search_files", "get_battery_status"),
            groundingOff.callableSchemas.map { it.toolId }
        )

        // On non-Gemini providers without Grounding: strips google_web_search and keeps device tools
        val nonGemini = resolveOrchestratorToolRouting(
            allSchemas = schemas,
            supportsToolCalling = CapabilitySupport.SUPPORTED,
            supportsGoogleSearchGrounding = false,
            googleSearchRequested = true
        )
        assertFalse(nonGemini.useNativeGoogleSearch)
        assertEquals(
            listOf("search_files", "get_battery_status"),
            nonGemini.callableSchemas.map { it.toolId }
        )

        // When all function tools are disabled and Grounding is ON: falls back cleanly to native Google Search
        val toolsDisabledFallback = resolveOrchestratorToolRouting(
            allSchemas = emptyList(),
            supportsToolCalling = CapabilitySupport.SUPPORTED,
            supportsGoogleSearchGrounding = true,
            googleSearchRequested = true
        )
        assertTrue(toolsDisabledFallback.callableSchemas.isEmpty())
        assertTrue(toolsDisabledFallback.useNativeGoogleSearch)
    }

    @Test
    fun capabilityRegistry_routesGeminiAndOpenAiWithLocalToolsCorrectly() {
        val geminiCaps = CapabilityRegistry.resolve(ProviderType.GEMINI_KEY, "gemini-2.5-flash")
        val openAiCaps = CapabilityRegistry.resolve(ProviderType.OPENAI, "gpt-4o")
        val schemas = listOf(
            UnifiedToolSchema("google_web_search", "Live search", JSONObject()),
            UnifiedToolSchema("list_files", "List files", JSONObject())
        )

        val geminiRouting = resolveOrchestratorToolRouting(
            allSchemas = schemas,
            supportsToolCalling = geminiCaps.supportsToolCalling,
            supportsGoogleSearchGrounding = geminiCaps.supportsGoogleSearchGrounding,
            googleSearchRequested = true
        )
        assertTrue(geminiCaps.supportsGoogleSearchGrounding)
        assertFalse(geminiRouting.useNativeGoogleSearch)
        assertEquals(listOf("google_web_search", "list_files"), geminiRouting.callableSchemas.map { it.toolId })

        val openAiRouting = resolveOrchestratorToolRouting(
            allSchemas = schemas,
            supportsToolCalling = openAiCaps.supportsToolCalling,
            supportsGoogleSearchGrounding = openAiCaps.supportsGoogleSearchGrounding,
            googleSearchRequested = true
        )
        assertFalse(openAiCaps.supportsGoogleSearchGrounding)
        assertFalse(openAiRouting.useNativeGoogleSearch)
        assertEquals(listOf("list_files"), openAiRouting.callableSchemas.map { it.toolId })
    }

    @Test
    fun rtlTabIndicator_movesLeftWhenAdvancingFromTab0ToTab1() {
        // In RTL with total width 1000px and 2 tabs: Tab 0 sits on right [500..1000], Tab 1 sits on left [0..500]
        val tab0Indicator = computeIndicatorTarget(
            selectedTabIndex = 0,
            tabRect = 500f to 500f,
            labelWidthPx = 180f,
            minPillWidthPx = 28f,
            extraLabelPadPx = 14f,
            edgeMarginPx = 16f
        )!!
        val tab1Indicator = computeIndicatorTarget(
            selectedTabIndex = 1,
            tabRect = 0f to 500f,
            labelWidthPx = 200f,
            minPillWidthPx = 28f,
            extraLabelPadPx = 14f,
            edgeMarginPx = 16f
        )!!

        // Tab 0 center is at 750px, Tab 1 center is at 250px -> physical X strictly decreases (moves left)
        assertTrue(tab1Indicator.pillLeftPx < tab0Indicator.pillLeftPx)
        val tab0Center = tab0Indicator.pillLeftPx + tab0Indicator.pillWidthPx / 2f
        val tab1Center = tab1Indicator.pillLeftPx + tab1Indicator.pillWidthPx / 2f
        assertEquals(750f, tab0Center, 0.5f)
        assertEquals(250f, tab1Center, 0.5f)
    }

    @Test
    fun rtlScrollableTabCentering_scrollsLeftAsIndexIncreases() {
        // Viewport = 400px, total scrollable content = 1000px (maxScroll = 600px)
        // RTL Tab 0 on far right [750..1000] -> scroll ~ 0; Tab 3 on far left [0..250] -> scroll ~ 600
        val scrollToTab0 = computeRtlScrollTarget(
            tabLeftPx = 750f,
            tabWidthPx = 250f,
            viewportWidthPx = 400f,
            contentWidthPx = 1000f,
            maxScrollPx = 600,
            isRtl = true
        )
        val scrollToTab3 = computeRtlScrollTarget(
            tabLeftPx = 0f,
            tabWidthPx = 250f,
            viewportWidthPx = 400f,
            contentWidthPx = 1000f,
            maxScrollPx = 600,
            isRtl = true
        )
        assertEquals(0, scrollToTab0)
        assertEquals(600, scrollToTab3)
    }

    @Test
    fun markdownParser_parsesCodeLanguageTablesAlignmentsAndBlockquotes() {
        val sample = """
            # Title

            > First line
            > Second line

            ```kt
            fun greet() = "hi"
            ```

            | Engine | License | Stars | Notes | Extra |
            | :--- | :---: | ---: | :--- | :--- |
            | **Godot** | MIT | 90k | Open \| Engine | Ready |
            | Blender | GPL | 13k | Modeling | Active |

            - [x] Verified task
        """.trimIndent()

        val blocks = parseMarkdownBlocks(sample)
        val quote = blocks.filterIsInstance<MdBlock.BlockQuote>().single()
        assertEquals("First line\nSecond line", quote.text)

        val code = blocks.filterIsInstance<MdBlock.CodeBlock>().single()
        assertEquals("KOTLIN", formatLanguageDisplayName(code.language))
        assertEquals("fun greet() = \"hi\"", code.code)
        assertTrue(code.isClosed)

        val table = blocks.filterIsInstance<MdBlock.TableBlock>().single()
        assertEquals(listOf("Engine", "License", "Stars", "Notes", "Extra"), table.headers)
        assertEquals(
            listOf(
                TableAlignment.START,
                TableAlignment.CENTER,
                TableAlignment.END,
                TableAlignment.START,
                TableAlignment.START
            ),
            table.alignments
        )
        assertEquals("Open | Engine", table.rows[0][3])

        val wideWidths = computeTableColumnWidths(table.headers, table.rows, availableWidth = 300.dp)
        val totalWideWidth = wideWidths.fold(0.dp) { acc, w -> acc + w }
        // 5 columns exceed 300.dp viewport so horizontal scrolling engages
        assertTrue(totalWideWidth > 300.dp)

        val task = blocks.filterIsInstance<MdBlock.TaskItem>().single()
        assertTrue(task.checked)
        assertEquals("Verified task", task.text)
    }

    @Test
    fun htmlResearchParser_unwrapsUrlsDecodesEntitiesAndExtractsTablesWithoutWebView() {
        val ddgHref = "https://duckduckgo.com/l/?uddg=https%3A%2F%2Fkotlinlang.org%2Fdocs%2Fhome.html&amp;rut=123"
        assertEquals("https://kotlinlang.org/docs/home.html", HtmlResearchParser.unwrapSearchRedirectUrl(ddgHref))

        // Base64 URL-safe of "https://example.org/guide" is aHR0cHM6Ly9leGFtcGxlLm9yZy9ndWlkZQ
        val bingHref = "https://www.bing.com/ck/a?!&&p=123&u=a1aHR0cHM6Ly9leGFtcGxlLm9yZy9ndWlkZQ&ntb=1"
        assertEquals("https://example.org/guide", HtmlResearchParser.unwrapSearchRedirectUrl(bingHref))

        val html = """
            <html>
              <head><title>Android &amp; Kotlin &#8212; Docs</title><script>var secretToken="bad";</script></head>
              <body>
                <main>
                  <h1>Overview</h1>
                  <p>Kotlin is a concise multiplatform language &mdash; widely used on Android.</p>
                  <table>
                    <tr><th>Library</th><th>Purpose</th></tr>
                    <tr><td>OkHttp</td><td>HTTPS networking</td></tr>
                  </table>
                </main>
              </body>
            </html>
        """.trimIndent()

        val page = HtmlResearchParser.parsePageHtml(html, "https://kotlinlang.org", "https://kotlinlang.org/docs")
        assertEquals(ResearchStatus.SUCCESS, page.status)
        assertEquals("Android & Kotlin — Docs", page.title)
        assertEquals(listOf("Overview"), page.headings)
        assertTrue(page.mainText.contains("Kotlin is a concise multiplatform language"))
        assertFalse(page.mainText.contains("secretToken"))
        assertTrue(page.tablesJson.contains("OkHttp"))
        assertTrue(page.tablesJson.contains("HTTPS networking"))
    }

    @Test
    fun terminalAdvancedShell_substitutionsGlobsAndRiskClassification() {
        val rawChains = splitRawCommandChains("export TAG=\$(echo v2 && echo ok) && echo '\$(not_expanded)' ; ls *.txt")
        assertEquals(3, rawChains.size)
        assertEquals(ChainOp.NONE, rawChains[0].first)
        assertEquals(ChainOp.AND, rawChains[1].first)
        assertEquals(ChainOp.ALWAYS, rawChains[2].first)

        val expanded = expandCommandSubstitutions("file-\$(date +%F) literal '\$(keep_me)'") { cmd ->
            if (cmd == "date +%F") "2026-12-12\n" else "unexpected"
        }
        assertEquals("file-2026-12-12 literal '\$(keep_me)'", expanded)

        assertTrue(matchesGlob("report-2026.json", "report-*.json"))
        assertTrue(matchesGlob("a1.txt", "a?.txt"))
        assertFalse(matchesGlob("a12.txt", "a?.txt"))

        assertEquals(RiskLevel.LOW_RISK, classifyTerminalCommandRisk("sslcheck github.com && nc 1.1.1.1 443"))
        assertEquals(RiskLevel.MEDIUM_RISK, classifyTerminalCommandRisk("curl -F file=@~/doc.txt https://example.com/upload"))
        assertEquals(RiskLevel.MEDIUM_RISK, classifyTerminalCommandRisk("curl -C - -o ~/big.zip https://example.com/big.zip"))
        assertEquals(RiskLevel.MEDIUM_RISK, classifyTerminalCommandRisk("tar -czf backup.tar.gz *.txt"))
        assertEquals(RiskLevel.DESTRUCTIVE, classifyTerminalCommandRisk("echo \$(rm old.txt)"))
    }

    @Test
    fun terminalTextStreamProcessors_runSedAwkCutSortUniqTrDiff() {
        assertEquals("hello kotlin world\nhello kotlin", TextStreamProcessors.runSed("hello java world\nhello java", "s/java/kotlin/g").getOrThrow())
        assertEquals("b:1\nd:3", TextStreamProcessors.runAwk("1,b\n3,d", "{print $2 \":\" $1}", ",").getOrThrow())
        assertEquals("a,c\n1,3", TextStreamProcessors.runCut("a,b,c\n1,2,3", ",", "1,3", null).getOrThrow())
        assertEquals("10\n5\n2", TextStreamProcessors.runSort("5\n10\n2\n5", numeric = true, reverse = true, unique = true, ignoreCase = false, keyCol = null))
        assertEquals("    2 apple\n    1 banana", TextStreamProcessors.runUniq("apple\napple\nbanana", count = true, onlyDuplicates = false, onlyUnique = false, ignoreCase = false))
        assertEquals("HELLO", TextStreamProcessors.runTr("hello", "a-z", "A-Z", deleteMode = false, squeezeMode = false))
        val (diffCode, diffText) = TextStreamProcessors.runDiff("one\ntwo", "one\nthree", "a.txt", "b.txt", ignoreCase = false)
        assertEquals(1, diffCode)
        assertTrue(diffText.contains("- [2] two") && diffText.contains("+ [2] three"))
    }

    @Test
    fun terminalTarGzip_roundTripPreservesEntriesAndBytes() {
        val sampleBytes = "Kotlin USTAR archive payload 🚀".toByteArray(Charsets.UTF_8)
        val entries = listOf(
            TextStreamProcessors.TarEntryData(name = "docs/", isDirectory = true, bytes = ByteArray(0)),
            TextStreamProcessors.TarEntryData(name = "docs/readme.txt", isDirectory = false, bytes = sampleBytes)
        )
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { gz ->
            TextStreamProcessors.writeTarArchive(entries, gz)
        }
        val decoded = GZIPInputStream(ByteArrayInputStream(baos.toByteArray())).use { gz ->
            TextStreamProcessors.readTarArchive(gz)
        }
        assertEquals(2, decoded.size)
        assertTrue(decoded[0].isDirectory)
        assertEquals("docs/", decoded[0].name)
        assertEquals("docs/readme.txt", decoded[1].name)
        assertFalse(decoded[1].isDirectory)
        assertArrayEquals(sampleBytes, decoded[1].bytes)
    }

    @Test
    fun customProviderProtocol_encodesParsesAndResolvesCapabilities() {
        assertFalse(ProviderType.CUSTOM.requiresApiKey)
        assertEquals("", ProviderType.CUSTOM.defaultBaseUrl)

        val encodedGemini = CustomApiProtocol.encode(CustomApiProtocol.GEMINI, "v1/models/{model}:streamGenerateContent")
        assertEquals("gemini:v1/models/{model}:streamGenerateContent", encodedGemini)
        assertEquals(CustomApiProtocol.GEMINI, CustomApiProtocol.fromEndpointPath(encodedGemini))
        assertEquals("v1/models/{model}:streamGenerateContent", CustomApiProtocol.stripPrefix(encodedGemini))

        val encodedAnthropic = CustomApiProtocol.encode(CustomApiProtocol.ANTHROPIC, "")
        assertEquals("anthropic:messages", encodedAnthropic)
        assertEquals(CustomApiProtocol.ANTHROPIC, CustomApiProtocol.fromEndpointPath(encodedAnthropic))
        assertEquals("messages", CustomApiProtocol.stripPrefix(encodedAnthropic))

        val encodedOpenAi = CustomApiProtocol.encode(CustomApiProtocol.OPENAI, "chat/completions")
        assertEquals("chat/completions", encodedOpenAi)
        assertEquals(CustomApiProtocol.OPENAI, CustomApiProtocol.fromEndpointPath(encodedOpenAi))
        assertEquals("chat/completions", CustomApiProtocol.stripPrefix(encodedOpenAi))

        val customCaps = CapabilityRegistry.resolve(ProviderType.CUSTOM, "my-local-model")
        assertEquals(CapabilitySupport.UNKNOWN, customCaps.supportsToolCalling)
    }

    @Test
    fun localizationPacks_initializeCleanlyAndExposeFlatProperties() {
        val packs = listOf(
            EnglishStrings,
            PersianStrings,
            ArabicStrings,
            ChineseStrings,
            HindiStrings,
            SpanishStrings,
            FrenchStrings,
            PortugueseStrings
        )
        packs.forEach { strings ->
            assertTrue(strings.appName.isNotBlank())
            assertTrue(strings.navChat.isNotBlank())
            assertTrue(strings.approve.isNotBlank())
            assertTrue(strings.settingsTitle.isNotBlank())
            assertTrue(strings.getStarted.isNotBlank())
            assertTrue(strings.retryAction.isNotBlank())
            assertTrue(strings.editProviderConnection.isNotBlank())
            assertTrue(strings.customProtocolLabel.isNotBlank())
            assertTrue(strings.endpointPathLabel.isNotBlank())
            assertTrue(strings.selectText.isNotBlank())
            assertTrue(strings.copy.isNotBlank())
            assertTrue(strings.share.isNotBlank())
            assertTrue(strings.selectTextHint.isNotBlank())
            assertTrue(strings.chatProvidersSectionTitle.isNotBlank())
            assertTrue(strings.imageServicesSectionTitle.isNotBlank())
            assertTrue(strings.imageServicesOnlyNote.isNotBlank())
            assertTrue(strings.addImageService.isNotBlank())
            assertTrue(strings.imageFallbackActiveTitle.isNotBlank())
            assertTrue(strings.toolsExecutedSummaryFormat.isNotBlank())
            assertTrue(strings.toolsSingleExecutedLabel.isNotBlank())
            assertTrue(strings.maxStepsPerTaskDesc.isNotBlank())
            assertTrue(strings.maxRetriesDesc.isNotBlank())
            assertTrue(strings.taskLimitReachedNote.contains("{limit}"))
        }
    }

    @Test
    fun imageServiceProtocolHelpers_buildsPollinationsUrlAndParsesPayloads() {
        val url = ImageServiceProtocolHelpers.buildPollinationsUrl(
            prompt = "cyberpunk persian garden",
            model = "flux-realism",
            width = 4096, // clamps to 2048
            height = 128, // clamps to 256
            seed = 77
        )
        assertTrue(url.startsWith("https://image.pollinations.ai/prompt/cyberpunk%20persian%20garden?"))
        assertTrue(url.contains("width=2048"))
        assertTrue(url.contains("height=256"))
        assertTrue(url.contains("model=flux-realism"))
        assertTrue(url.contains("nologo=true"))
        assertTrue(url.contains("seed=77"))

        val models = ImageServiceProtocolHelpers.parsePollinationsModelsJson("""["flux","turbo","flux","gptimage"]""")
        assertEquals(listOf("flux", "turbo", "gptimage"), models)

        val rawBytes = byteArrayOf(1, 2, 3, 4, 5)
        val b64 = Base64.getEncoder().encodeToString(rawBytes)

        val geminiJson = """{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"image/png","data":"$b64"}}]}}]}"""
        assertArrayEquals(rawBytes, ImageServiceProtocolHelpers.extractGeminiImageBytes(geminiJson))

        val openAiB64Json = """{"data":[{"b64_json":"$b64"}]}"""
        val (oaBytes, oaUrl) = ImageServiceProtocolHelpers.extractOpenAiImagePayload(openAiB64Json)
        assertArrayEquals(rawBytes, oaBytes)
        assertEquals(null, oaUrl)

        val openAiUrlJson = """{"data":[{"url":"https://cdn.example.com/out.png"}]}"""
        val (oaBytes2, oaUrl2) = ImageServiceProtocolHelpers.extractOpenAiImagePayload(openAiUrlJson)
        assertEquals(null, oaBytes2)
        assertEquals("https://cdn.example.com/out.png", oaUrl2)

        val openRouterJson = """{"choices":[{"message":{"images":[{"image_url":{"url":"data:image/png;base64,$b64"}}]}}]}"""
        val (orBytes, orUrl) = ImageServiceProtocolHelpers.extractOpenRouterImagePayload(openRouterJson)
        assertArrayEquals(rawBytes, orBytes)
        assertEquals(null, orUrl)

        assertTrue(ImageServiceType.GEMINI_IMAGE.requiresApiKey)
        assertTrue(ImageServiceType.OPENAI_IMAGES.requiresApiKey)
        assertTrue(ImageServiceType.OPENROUTER_IMAGE.requiresApiKey)
        assertFalse(ImageServiceType.CUSTOM_IMAGE_API.requiresApiKey)
    }

    @Test
    fun stageTaskLimitHelper_treatsLimitAsCeilingAndNotifiesAiOnOverflow() {
        assertEquals(5, SettingsPreferencesRepository.MIN_STEPS_PER_TASK)
        assertEquals(32, SettingsPreferencesRepository.MAX_STEPS_PER_TASK)
        assertEquals(3, SettingsPreferencesRepository.MIN_RETRIES_PER_STEP)
        assertEquals(10, SettingsPreferencesRepository.MAX_RETRIES_PER_STEP)
        val defaults = AgentSettingsState()
        assertEquals(12, defaults.maxStepsPerTask)
        assertEquals(3, defaults.maxRetriesPerStep)

        fun call(idx: Int) = UnifiedToolCall("c$idx", "search_files", """{"query":"q$idx"}""")

        // Limit = 8, AI only needs 1 task -> executes 1, no limit triggered
        val singlePlan = StageTaskLimitHelper.planBatch(
            requestedCalls = listOf(call(1)),
            executedInStage = 0,
            maxTasksPerStage = 8
        )
        assertEquals(1, singlePlan.allowedCalls.size)
        assertTrue(singlePlan.blockedCalls.isEmpty())
        assertFalse(singlePlan.limitReached)

        // Limit = 8, 5 already executed, AI requests 5 more -> allows 3 (reaching 8), blocks 2
        val splitPlan = StageTaskLimitHelper.planBatch(
            requestedCalls = (6..10).map(::call),
            executedInStage = 5,
            maxTasksPerStage = 8
        )
        assertEquals(listOf("c6", "c7", "c8"), splitPlan.allowedCalls.map { it.callId })
        assertEquals(listOf("c9", "c10"), splitPlan.blockedCalls.map { it.callId })
        assertTrue(splitPlan.limitReached)

        // Limit = 8, 8 already executed, AI tries 1 more -> blocks it cleanly and explains it's not an app error
        val exhaustedPlan = StageTaskLimitHelper.planBatch(
            requestedCalls = listOf(call(9)),
            executedInStage = 8,
            maxTasksPerStage = 8
        )
        assertTrue(exhaustedPlan.allowedCalls.isEmpty())
        assertEquals(listOf("c9"), exhaustedPlan.blockedCalls.map { it.callId })
        assertTrue(exhaustedPlan.limitReached)

        val payload = StageTaskLimitHelper.buildTaskLimitReachedPayload(
            toolId = "search_files",
            maxTasksPerStage = 8,
            executedInStage = 8,
            blockedCount = 1
        )
        assertTrue(payload.contains("TASK_LIMIT_REACHED"))
        assertTrue(payload.contains("\"is_app_malfunction\":false"))
        assertTrue(payload.contains("\"configured_max_tasks_per_stage\":8"))
        assertTrue(payload.contains("NOT an app crash"))
    }

    @Test
    fun lazyToolDiscovery_unlocksMultipleToolsGuardsStudioAndSlashesOverhead() {
        // 1. All 103 built-in tools have crisp half-line summaries much shorter than full manifests
        assertEquals(103, LazyToolDiscovery.SHORT_SUMMARIES.size)
        assertTrue(LazyToolDiscovery.SHORT_SUMMARIES.containsKey("app_manage_repositories"))
        assertTrue(LazyToolDiscovery.SHORT_SUMMARIES.containsKey("app_browse_local_icons"))
        assertTrue(LazyToolDiscovery.SHORT_SUMMARIES.containsKey("app_add_local_icon"))
        LazyToolDiscovery.SHORT_SUMMARIES.forEach { (toolId, summary) ->
            assertTrue("Blank summary for $toolId", summary.isNotBlank())
            assertTrue("Summary too long for $toolId (${summary.length})", summary.length <= 76)
        }

        val entries = LazyToolDiscovery.SHORT_SUMMARIES.entries.map { (id, summary) ->
            ToolCatalogEntry(
                toolId = id,
                displayName = id,
                category = "TEST",
                riskLevel = "READ_ONLY",
                shortSummary = summary,
                fullDescription = "Complete detailed instructions and safety guidance for $id tool execution.",
                parametersSchemaJson = """{"type":"object","properties":{"query":{"type":"string"}},"required":["query"]}""",
                knownLimitations = if (id == "terminal_exec") "No native compilers." else ""
            )
        }
        val studioLocked = entries.filter { it.toolId.startsWith("project_") && it.toolId != "project_create_or_open" && it.toolId != "project_list_or_search" }
        val generalEntries = entries.filterNot { it in studioLocked }

        val catalogText = LazyToolDiscovery.buildHalfLineCatalog(generalEntries)
        assertTrue(catalogText.contains("- search_files:"))
        assertTrue(catalogText.contains("- generate_image:"))
        assertFalse(catalogText.contains("- project_write_file:"))

        // 2. Parse array, comma-separated string, and fallback argument keys gracefully
        assertEquals(
            listOf("search_files", "read_text_file"),
            LazyToolDiscovery.parseRequestedToolNames("""{"tool_names":["search_files","`read_text_file`","search_files"]}""")
        )
        assertEquals(
            listOf("get_battery_status", "get_device_info"),
            LazyToolDiscovery.parseRequestedToolNames("""{"tool_name":"get_battery_status, get_device_info"}""")
        )

        // 3. Multi-tool load_tools unlocks valid tools, warns cleanly on locked studio tool, and suggests typos
        val resolution = LazyToolDiscovery.resolveLoadTools(
            argumentsJson = """{"tool_names":["search_files","terminal_exec","project_write_file","serch_fils"]}""",
            eligibleEntries = generalEntries,
            codingStudioLockedEntries = studioLocked,
            alreadyUnlockedIds = emptySet()
        )
        assertEquals(listOf("search_files", "terminal_exec"), resolution.newlyUnlockedIds)
        assertEquals(listOf("search_files", "terminal_exec"), resolution.allUnlockedRequestedIds)
        assertEquals(listOf("project_write_file", "serch_fils"), resolution.rejectedIds)
        assertTrue(resolution.payloadJson.contains("PARTIAL_SUCCESS"))
        assertTrue(resolution.payloadJson.contains("No native compilers."))
        assertTrue(resolution.payloadJson.contains("project_create_or_open"))
        assertTrue(resolution.payloadJson.contains("not_found_or_disabled_tools"))
        assertTrue(resolution.payloadJson.contains("search_files"))

        // 4. Turn schema filtering only exposes load_tools initially, then load_tools + unlocked tools
        val loadSchema = UnifiedToolSchema(LOAD_TOOLS_TOOL_ID, "Load tools", JSONObject())
        val fullSchemas = generalEntries.map { UnifiedToolSchema(it.toolId, it.fullDescription, JSONObject()) }
        val turn1Schemas = LazyToolDiscovery.selectTurnSchemas(loadSchema, fullSchemas, emptySet())
        assertEquals(listOf(LOAD_TOOLS_TOOL_ID), turn1Schemas.map { it.toolId })

        val turn2Schemas = LazyToolDiscovery.selectTurnSchemas(loadSchema, fullSchemas, resolution.allUnlockedRequestedIds.toSet())
        assertEquals(listOf(LOAD_TOOLS_TOOL_ID, "search_files", "terminal_exec"), turn2Schemas.map { it.toolId })

        // 5. Self-referencing load_tools must return NONE_UNLOCKED (never SUCCESS) with clear guidance
        val selfRes = LazyToolDiscovery.resolveLoadTools(
            argumentsJson = """{"tool_names":["load_tools"]}""",
            eligibleEntries = generalEntries,
            codingStudioLockedEntries = studioLocked
        )
        assertTrue(selfRes.allUnlockedRequestedIds.isEmpty())
        assertEquals(listOf(LOAD_TOOLS_TOOL_ID), selfRes.rejectedIds)
        assertTrue(selfRes.payloadJson.contains("\"status\":\"NONE_UNLOCKED\""))
        assertTrue(selfRes.payloadJson.contains("already active"))

        // 6. Double-encoded JSON array strings, prompt-style bullets/colons/parens, object arrays, and top-level arrays
        assertEquals(
            listOf("search_files", "read_text_file"),
            LazyToolDiscovery.parseRequestedToolNames("""{"tool_names":"[\"search_files\", \"read_text_file\"]"}""")
        )
        assertEquals(
            listOf("search_files", "read_text_file", "get_file_info"),
            LazyToolDiscovery.parseRequestedToolNames(
                """{"tool_names":["- search_files: Search files across phone","1. read_text_file()","* `get_file_info`"]}"""
            )
        )
        assertEquals(
            listOf("search_files", "read_text_file", "get_file_info"),
            LazyToolDiscovery.parseRequestedToolNames(
                """{"tool_names":[{"tool_id":"search_files"},{"name":"read_text_file"},{"tool":"get_file_info"}]}"""
            )
        )
        assertEquals(
            listOf("search_files", "read_text_file"),
            LazyToolDiscovery.parseRequestedToolNames("""["search_files","read_text_file"]""")
        )

        // 7. Case-variant duplicates must only unlock and print guide once
        val dupCaseRes = LazyToolDiscovery.resolveLoadTools(
            argumentsJson = """{"tool_names":["search_files","SEARCH_FILES","Search_Files"]}""",
            eligibleEntries = generalEntries,
            codingStudioLockedEntries = studioLocked
        )
        assertEquals(listOf("search_files"), dupCaseRes.allUnlockedRequestedIds)
        assertTrue(dupCaseRes.payloadJson.contains("\"unlocked_count\":1"))
        val occurrences = Regex("\"tool_id\":\"search_files\"").findAll(dupCaseRes.payloadJson).count()
        assertEquals(1, occurrences)
    }
}
