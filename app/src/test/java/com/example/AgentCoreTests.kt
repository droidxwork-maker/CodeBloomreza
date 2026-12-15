package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.ai.models.CapabilityRegistry
import com.example.ai.models.ProviderType
import com.example.ai.models.TokenPolicyEngine
import com.example.ai.models.TokenValidationResult
import com.example.ai.providers.AudioGenerationService
import com.example.data.db.AgentDatabase
import com.example.file.FileAccessRepository
import com.example.localization.AppLanguage
import com.example.localization.LocalizationRegistry
import com.example.permission.PermissionManager
import com.example.research.WebViewResearchEngine
import com.example.security.SecurityGuards
import com.example.settings.AgentSettingsState
import com.example.settings.ApprovalMode
import com.example.settings.SettingsPreferencesRepository
import com.example.tool.engine.ToolEngine
import com.example.tool.impl.MathExpressionParser
import com.example.tool.registry.ToolRegistry
import com.example.verification.VerificationEngine
import com.example.verification.VerificationStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AgentCoreTests {

    private lateinit var context: Context
    private lateinit var db: AgentDatabase
    private lateinit var fileRepo: FileAccessRepository
    private lateinit var permissionManager: PermissionManager
    private lateinit var verificationEngine: VerificationEngine
    private lateinit var toolRegistry: ToolRegistry
    private lateinit var toolEngine: ToolEngine

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AgentDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        fileRepo = FileAccessRepository(context, db.governanceDao())
        fileRepo.workspaceDir.deleteRecursively()
        fileRepo.workspaceDir.mkdirs()

        permissionManager = PermissionManager(context, db.governanceDao())
        verificationEngine = VerificationEngine(fileRepo)
        val settingsRepo = SettingsPreferencesRepository(context)
        val webEngine = WebViewResearchEngine(context, db.governanceDao())
        val audioService = AudioGenerationService(context)
        toolRegistry = ToolRegistry(
            appContext = context,
            fileRepo = fileRepo,
            webEngine = webEngine,
            permissionManager = permissionManager,
            settingsRepo = settingsRepo,
            memoryDao = db.memoryDao(),
            conversationDao = db.conversationDao(),
            governanceDao = db.governanceDao(),
            audioService = audioService
        )
        toolEngine = ToolEngine(context, toolRegistry, permissionManager, verificationEngine, db.governanceDao())
    }

    @After
    fun teardown() {
        db.close()
        fileRepo.workspaceDir.deleteRecursively()
    }

    @Test
    fun `token policy rejects out of range limits and validates bounds`() {
        val caps = CapabilityRegistry.resolve(ProviderType.GEMINI_KEY, "gemini-2.5-flash")
        val tooLow = TokenPolicyEngine.validateLimits(100, 500, caps)
        assertTrue(tooLow is TokenValidationResult.Invalid)

        val tooHigh = TokenPolicyEngine.validateLimits(caps.contextWindow + 1000, 500, caps)
        assertTrue(tooHigh is TokenValidationResult.Invalid)

        val ok = TokenPolicyEngine.validateLimits(16_000, 4_096, caps)
        assertTrue(ok is TokenValidationResult.Valid)
        assertTrue(TokenPolicyEngine.estimateTokens("سلام دنیا") > 0)
    }

    @Test
    fun `security guards block ssrf path traversal and redact secrets`() {
        assertTrue(SecurityGuards.validateWebUrl("http://127.0.0.1/admin") is SecurityGuards.UrlValidationResult.Invalid)
        assertTrue(SecurityGuards.validateWebUrl("http://169.254.169.254/latest") is SecurityGuards.UrlValidationResult.Invalid)
        assertTrue(SecurityGuards.validateWebUrl("file:///etc/passwd") is SecurityGuards.UrlValidationResult.Invalid)
        assertTrue(SecurityGuards.validateWebUrl("https://example.com/docs") is SecurityGuards.UrlValidationResult.Valid)

        val ws = File(context.filesDir, "test_ws").apply { mkdirs() }
        assertEquals(null, SecurityGuards.resolveSafeWorkspaceFile(ws, "../escape.txt"))
        assertNotNull(SecurityGuards.resolveSafeWorkspaceFile(ws, "notes/todo.txt"))

        val redacted = SecurityGuards.redactSecrets("token=sk-1234567890abcdef1234567890 and AIzaSyD12345678901234567890")
        assertFalse(redacted.contains("sk-1234567890abcdef1234567890"))
        assertFalse(redacted.contains("AIzaSyD12345678901234567890"))
        ws.deleteRecursively()
    }

    @Test
    fun `localization resolves all 8 languages and rtl direction and attribution`() {
        assertTrue(AppLanguage.PERSIAN.isRtl)
        assertTrue(AppLanguage.ARABIC.isRtl)
        assertFalse(AppLanguage.ENGLISH.isRtl)
        assertFalse(AppLanguage.CHINESE_SIMPLIFIED.isRtl)

        val faStrings = LocalizationRegistry.getStrings(AppLanguage.PERSIAN)
        assertTrue(faStrings.developerAttribution.contains("رضا زنده‌دل"))
        assertEquals("My Personal Agent", faStrings.appName)

        val esStrings = LocalizationRegistry.getStrings(AppLanguage.SPANISH)
        assertTrue(esStrings.developerAttribution.contains("Reza Zendedel"))
    }

    @Test
    fun `math expression parser evaluates precedence correctly`() {
        assertEquals(14.0, MathExpressionParser.evaluate("2 + 3 * 4"), 0.0001)
        assertEquals(20.0, MathExpressionParser.evaluate("(2 + 3) * 4"), 0.0001)
        assertEquals(5.0, MathExpressionParser.evaluate("sqrt(25)"), 0.0001)
    }

    @Test
    fun `tool engine creates verifies copies zips and deletes with audit log`() = runBlocking {
        val trustedSettings = AgentSettingsState(approvalMode = ApprovalMode.TRUSTED_OPERATIONS)
        val askEveryTimeSettings = AgentSettingsState(approvalMode = ApprovalMode.ASK_EVERY_TIME)

        // 1. Unknown tool rejection
        val unknownRec = toolEngine.executeToolCall("c0", "nonexistent_tool", "{}", "t1", "s1", "conv1", trustedSettings) { true }
        assertFalse(unknownRec.output.success)
        assertEquals(VerificationStatus.FAILED, unknownRec.verification.status)

        // 2. Create file & verify on disk
        val createRec = toolEngine.executeToolCall(
            "c1", "write_file",
            """{"relative_path":"docs/hello.txt","content":"Hello Agent World"}""",
            "t1", "s2", "conv1", trustedSettings
        ) { true }
        assertTrue(createRec.output.errorMessage ?: "", createRec.output.success)
        assertEquals(VerificationStatus.VERIFIED, createRec.verification.status)

        // 3. Copy file & verify SHA-256 match
        val copyRec = toolEngine.executeToolCall(
            "c2", "copy_file",
            """{"source_uri_or_path":"docs/hello.txt","dest_relative_path":"docs/hello_copy.txt"}""",
            "t1", "s3", "conv1", trustedSettings
        ) { true }
        assertTrue(copyRec.output.errorMessage ?: "", copyRec.output.success)
        assertEquals(VerificationStatus.VERIFIED, copyRec.verification.status)

        // 4. Create ZIP & inspect & extract
        val zipRec = toolEngine.executeToolCall(
            "c3", "create_zip",
            """{"source_paths_csv":"docs/hello.txt,docs/hello_copy.txt","output_zip_path":"archives/bundle.zip"}""",
            "t1", "s4", "conv1", trustedSettings
        ) { true }
        assertTrue(zipRec.output.errorMessage ?: "", zipRec.output.success)
        assertEquals(VerificationStatus.VERIFIED, zipRec.verification.status)

        val inspectRec = toolEngine.executeToolCall(
            "c4", "inspect_archive",
            """{"zip_uri_or_path":"archives/bundle.zip"}""",
            "t1", "s5", "conv1", trustedSettings
        ) { true }
        assertTrue(inspectRec.output.errorMessage ?: "", inspectRec.output.success)
        assertEquals(2, inspectRec.output.structuredJson.getInt("entry_count"))

        val extractRec = toolEngine.executeToolCall(
            "c4b", "extract_zip",
            """{"zip_uri_or_path":"archives/bundle.zip","dest_folder":"extracted"}""",
            "t1", "s5b", "conv1", trustedSettings
        ) { true }
        assertTrue(extractRec.output.errorMessage ?: "", extractRec.output.success)
        assertEquals(VerificationStatus.VERIFIED, extractRec.verification.status)

        // 5. Zip-Slip protection test
        val maliciousZip = File(fileRepo.workspaceDir, "evil.zip")
        java.util.zip.ZipOutputStream(maliciousZip.outputStream()).use { zos ->
            zos.putNextEntry(java.util.zip.ZipEntry("../escaped.txt"))
            zos.write("pwn".toByteArray())
            zos.closeEntry()
        }
        val zipSlipRes = fileRepo.extractZip("evil.zip", "extracted_evil")
        assertTrue(zipSlipRes.isFailure)

        // 6. Delete file denied by user approval gate under ASK_EVERY_TIME / DESTRUCTIVE
        val deniedRec = toolEngine.executeToolCall(
            "c5", "delete_file",
            """{"uri_or_path":"docs/hello_copy.txt"}""",
            "t1", "s6", "conv1", askEveryTimeSettings
        ) { false }
        assertFalse(deniedRec.output.success)
        assertNotNull(fileRepo.getFileInfo("docs/hello_copy.txt"))

        // 7. Approved delete verifies absence
        val deletedRec = toolEngine.executeToolCall(
            "c6", "delete_file",
            """{"uri_or_path":"docs/hello_copy.txt"}""",
            "t1", "s7", "conv1", trustedSettings
        ) { true }
        assertTrue(deletedRec.output.errorMessage ?: "", deletedRec.output.success)
        assertEquals(VerificationStatus.VERIFIED, deletedRec.verification.status)

        val logs = db.governanceDao().observeAuditLogs().first()
        assertTrue(logs.size >= 6)
    }

    @Test
    fun `capability registry normalizes misspelled or deprecated gemini model ids and heals room rows`() = runBlocking {
        assertEquals(
            "gemini-2.5-flash-lite",
            CapabilityRegistry.normalizeModelId(ProviderType.GEMINI_KEY, "gemeni-2.5-flash-lite")
        )
        assertEquals(
            "gemini-2.5-flash",
            CapabilityRegistry.normalizeModelId(ProviderType.GEMINI_KEY, "gemini-4-hydrogen")
        )
        assertEquals(
            "gemini-2.5-flash",
            CapabilityRegistry.normalizeModelId(ProviderType.GEMINI_KEY, "gemini-2.5-flash")
        )

        db.providerDao().upsert(
            com.example.data.db.ProviderConnectionEntity(
                id = "gemini_builtin_default",
                providerType = "GEMINI_BUILTIN",
                displayName = "Google Gemini (Built-in)",
                encryptedApiKey = "",
                maskedApiKey = "App Check (Zero-Key)",
                baseUrl = "firebase://ai-logic",
                defaultModelId = "gemeni-2.5-flash-lite",
                isDefault = true,
                availableModelsJson = """["gemini-4-hydrogen","gemeni-2.5-flash-lite"]"""
            )
        )
        val repo = com.example.ai.providers.ProviderRepository(
            providerDao = db.providerDao(),
            governanceDao = db.governanceDao(),
            vault = com.example.security.KeystoreSecretVault()
        )
        repo.ensureSeeded()
        val healed = db.providerDao().getById("gemini_builtin_default")
        assertNotNull(healed)
        assertEquals(ProviderType.GEMINI_KEY.name, healed!!.providerType)
        assertEquals(ProviderType.GEMINI_KEY.defaultBaseUrl, healed.baseUrl)
        assertEquals("API Key Required", healed.maskedApiKey)
        assertEquals("gemini-2.5-flash-lite", healed.defaultModelId)
        assertTrue(healed.availableModelsJson.contains("gemini-2.5-flash"))
    }

    @Test
    fun `gemini rest adapter maps tool responses to user role, merges parallel calls, and preserves thought signatures`() {
        val adapter = com.example.ai.providers.GeminiRestKeyAdapter()
        val request = com.example.ai.models.UnifiedAiRequest(
            connectionId = "gemini_key_default",
            providerType = ProviderType.GEMINI_KEY,
            modelId = "gemini-2.5-flash-lite",
            systemInstruction = "Be helpful",
            messages = listOf(
                com.example.ai.models.UnifiedMessage(role = "user", content = "Check folders"),
                com.example.ai.models.UnifiedMessage(
                    role = "assistant",
                    content = "",
                    toolCalls = listOf(
                        com.example.ai.models.UnifiedToolCall(
                            callId = "c1",
                            toolId = "list_granted_folders",
                            argumentsJson = "{}",
                            providerCallId = "call_abc_1",
                            isThought = false,
                            thoughtSignature = "sig_xyz"
                        ),
                        com.example.ai.models.UnifiedToolCall(
                            callId = "c2",
                            toolId = "search_files",
                            argumentsJson = """{"query":"*"}""",
                            providerCallId = "call_abc_2"
                        )
                    )
                ),
                com.example.ai.models.UnifiedMessage(
                    role = "tool",
                    content = """{"folders":[]}""",
                    toolCallId = "c1",
                    providerCallId = "call_abc_1",
                    toolName = "list_granted_folders"
                ),
                com.example.ai.models.UnifiedMessage(
                    role = "tool",
                    content = """{"files":[]}""",
                    toolCallId = "c2",
                    providerCallId = "call_abc_2",
                    toolName = "search_files"
                )
            )
        )
        val payload = adapter.buildChatPayload(request)
        val contents = payload.getJSONArray("contents")
        assertEquals(3, contents.length())
        assertEquals("user", contents.getJSONObject(0).getString("role"))
        assertEquals("model", contents.getJSONObject(1).getString("role"))
        assertEquals("user", contents.getJSONObject(2).getString("role"))
        val modelParts = contents.getJSONObject(1).getJSONArray("parts")
        assertEquals(2, modelParts.length())
        assertEquals("sig_xyz", modelParts.getJSONObject(0).getString("thoughtSignature"))
        assertEquals("list_granted_folders", modelParts.getJSONObject(0).getJSONObject("functionCall").getString("name"))
        val userToolParts = contents.getJSONObject(2).getJSONArray("parts")
        assertEquals(2, userToolParts.length())
        assertEquals("list_granted_folders", userToolParts.getJSONObject(0).getJSONObject("functionResponse").getString("name"))
        assertEquals("search_files", userToolParts.getJSONObject(1).getJSONObject("functionResponse").getString("name"))
    }

    @Test
    fun `full storage capability and canonical root guard work properly`() {
        val statuses = permissionManager.getCapabilityStatuses()
        assertTrue(statuses.any { it.id == "full_storage" })
        assertFalse(statuses.any { it.id == "saf_storage" })
        assertNotNull(permissionManager.buildAllFilesAccessIntent().action)

        val root = File(context.filesDir, "storage_root").apply { mkdirs() }
        val validFile = File(root, "Download/report.pdf")
        assertNotNull(SecurityGuards.resolveSafeFileInRoot(root, validFile))
        val escapedFile = File(root, "../outside/secret.txt")
        assertEquals(null, SecurityGuards.resolveSafeFileInRoot(root, escapedFile))
        root.deleteRecursively()
    }

    @Test
    fun `web research engine parses search html and page html safely`() {
        val engine = WebViewResearchEngine(context, db.governanceDao())
        val searchHtml = """
            <html><body>
              <div class="result">
                <a class="result__a" href="https://duckduckgo.com/l/?uddg=https%3A%2F%2Fblender.org%2F">Blender Open Source 3D</a>
              </div>
              <div class="result">
                <a class="result__a" href="http://127.0.0.1/local">Blocked Localhost</a>
              </div>
              <div class="result">
                <a class="result__a" href="https://godotengine.org/">Godot Engine Official Site</a>
              </div>
            </body></html>
        """.trimIndent()

        val (status, results) = engine.parseSearchHtml(searchHtml, "duckduckgo", 5)
        assertEquals(com.example.research.ResearchStatus.SUCCESS, status)
        assertEquals(2, results.size)
        assertEquals("https://blender.org/", results[0].destinationUrl)
        assertEquals("https://godotengine.org/", results[1].destinationUrl)

        val pageHtml = """
            <html>
              <head><title>Blender Overview</title><script>var secret = 1;</script></head>
              <body>
                <h1>What is Blender</h1>
                <p>Blender is a free and open-source 3D computer graphics software tool set used for creating animated films and models.</p>
              </body>
            </html>
        """.trimIndent()
        val page = engine.parsePageHtml(pageHtml, "https://blender.org/", "https://blender.org/")
        assertEquals(com.example.research.ResearchStatus.SUCCESS, page.status)
        assertEquals("Blender Overview", page.title)
        assertTrue(page.headings.contains("What is Blender"))
        assertFalse(page.mainText.contains("var secret"))
    }

    @Test
    fun `memory dao isolates per-chat short-term memory while sharing global long-term memory across chats`() = runBlocking {
        val trustedSettings = AgentSettingsState(approvalMode = ApprovalMode.TRUSTED_OPERATIONS)

        // Chat A saves global LONG_TERM preference + chat-scoped SHORT_TERM memory
        val longTermRec = toolEngine.executeToolCall(
            "m1", "save_memory",
            """{"key":"user_language","value":"Prefers Persian answers","tags":"pref"}""",
            "t_mem", "s1", "conv_a", trustedSettings
        ) { true }
        assertTrue(longTermRec.output.success)

        val chatARec = toolEngine.executeToolCall(
            "m2", "save_memory",
            """{"key":"draft_note","value":"Only for chat A","scope":"chat"}""",
            "t_mem", "s2", "conv_a", trustedSettings
        ) { true }
        assertTrue(chatARec.output.success)

        val chatBRec = toolEngine.executeToolCall(
            "m3", "save_memory",
            """{"key":"draft_note","value":"Only for chat B","scope":"chat"}""",
            "t_mem", "s3", "conv_b", trustedSettings
        ) { true }
        assertTrue(chatBRec.output.success)

        // Chat B sees global LONG_TERM and its own SHORT_TERM, never Chat A's SHORT_TERM
        val searchFromB = db.memoryDao().searchScoped("", "conv_b")
        assertTrue(searchFromB.any { it.memoryKey == "user_language" && it.tier == "LONG_TERM" && it.conversationId == null })
        assertTrue(searchFromB.any { it.memoryValue == "Only for chat B" && it.conversationId == "conv_b" })
        assertFalse(searchFromB.any { it.memoryValue == "Only for chat A" })

        val recentB = db.memoryDao().getRecentForConversation("conv_b", 15)
        assertEquals(1, recentB.size)
        assertEquals("Only for chat B", recentB.first().memoryValue)

        // Deleting Chat A deletes Chat A's SHORT_TERM but preserves global LONG_TERM
        db.memoryDao().deleteForConversation("conv_a")
        val remainingGlobal = db.memoryDao().getRecentByTier("LONG_TERM", 20)
        assertEquals(1, remainingGlobal.size)
        assertEquals("Prefers Persian answers", remainingGlobal.first().memoryValue)
        assertTrue(db.memoryDao().getRecentForConversation("conv_a", 15).isEmpty())
    }

    @Test
    fun `agent error mapper classifies errors redacts secrets and preserves json roundtrip`() {
        val faStrings = LocalizationRegistry.getStrings(AppLanguage.PERSIAN)

        val netErr = com.example.ai.models.AgentErrorMapper.classifyThrowable(
            throwable = java.net.UnknownHostException("Unable to resolve host generativelanguage.googleapis.com"),
            strings = faStrings,
            isRtl = true
        )
        assertEquals(com.example.ai.models.AgentErrorCategory.NETWORK_OFFLINE, netErr.category)
        assertTrue(netErr.canRetry)
        assertFalse(netErr.openSettingsHint)

        val authErr = com.example.ai.models.AgentErrorMapper.classifyThrowable(
            throwable = IllegalStateException("HTTP 401 unauthorized for key sk-1234567890abcdef1234567890"),
            strings = faStrings,
            isRtl = true
        )
        assertEquals(com.example.ai.models.AgentErrorCategory.AUTH_FAILED, authErr.category)
        assertTrue(authErr.openSettingsHint)
        assertFalse(authErr.technicalDetails.contains("sk-1234567890abcdef1234567890"))

        val roundTrip = com.example.ai.models.FriendlyAgentError.fromJsonOrNull(authErr.toJsonString())
        assertNotNull(roundTrip)
        assertEquals(authErr.category, roundTrip!!.category)
        assertEquals(authErr.title, roundTrip.title)
        assertEquals(authErr.message, roundTrip.message)
    }

    @Test
    fun `upserting conversation and task preserves foreign key child messages and task steps`() = runBlocking {
        val conv = com.example.data.db.ConversationEntity(
            id = "conv_persist_test",
            title = "Initial Chat",
            providerConnectionId = "gemini_key_default",
            modelId = "gemini-2.5-flash-lite"
        )
        db.conversationDao().upsert(conv)

        db.conversationDao().upsertMessage(
            com.example.data.db.MessageEntity(
                id = "msg_1",
                conversationId = conv.id,
                role = "user",
                content = "First question"
            )
        )
        db.conversationDao().upsertMessage(
            com.example.data.db.MessageEntity(
                id = "msg_2",
                conversationId = conv.id,
                role = "assistant",
                content = "First answer"
            )
        )

        // Updating conversation timestamp/title/model must NOT trigger ON DELETE CASCADE on messages
        db.conversationDao().upsert(
            conv.copy(
                title = "Renamed Chat",
                modelId = "gemini-2.5-flash",
                updatedAt = System.currentTimeMillis() + 5000L
            )
        )
        db.conversationDao().upsertMessage(
            com.example.data.db.MessageEntity(
                id = "msg_3",
                conversationId = conv.id,
                role = "user",
                content = "Second question"
            )
        )

        val storedMessages = db.conversationDao().getMessagesSnapshot(conv.id)
        assertEquals(3, storedMessages.size)
        assertEquals(listOf("msg_1", "msg_2", "msg_3"), storedMessages.map { it.id })

        // Updating parent TaskEntity must NOT trigger ON DELETE CASCADE on task_steps
        val task = com.example.data.db.TaskEntity(
            id = "task_persist_test",
            conversationId = conv.id,
            title = "Multi-step task",
            currentState = "ANALYZING"
        )
        db.taskDao().upsertTask(task)
        db.taskDao().upsertStep(
            com.example.data.db.TaskStepEntity(
                id = "step_1",
                taskId = task.id,
                stepOrder = 1,
                toolId = "search_files",
                description = "Search files",
                argumentsJson = "{}",
                status = "COMPLETED"
            )
        )
        db.taskDao().upsertTask(task.copy(currentState = "COMPLETED", completedSteps = 1, totalSteps = 1))

        val storedSteps = db.taskDao().getStepsSnapshot(task.id)
        assertEquals(1, storedSteps.size)
        assertEquals("step_1", storedSteps.first().id)
    }

    @Test
    fun `nested schema conversion supports web_automate and http_api_request declarations`() {
        val adapter = com.example.ai.providers.GeminiRestKeyAdapter()
        val webAutoTool = toolRegistry.getTool("web_automate")
        assertNotNull(webAutoTool)
        val webSchema = adapter.sanitizeToolParameters(webAutoTool!!.manifest.inputSchema)
        assertTrue(webSchema.has("properties"))

        val httpTool = toolRegistry.getTool("http_api_request")
        assertNotNull(httpTool)
        val httpSchema = adapter.sanitizeToolParameters(httpTool!!.manifest.inputSchema)
        assertTrue(httpSchema.has("properties"))

        assertNotNull(toolRegistry.getTool("generate_image"))
        assertNotNull(toolRegistry.getTool("list_installed_apps"))
        assertNotNull(toolRegistry.getTool("launch_app_or_intent"))
        assertNotNull(toolRegistry.getTool("search_contacts"))
        assertNotNull(toolRegistry.getTool("create_calendar_event"))
    }

    @Test
    fun `checkpoint codec round-trips tool calls signatures cards and citations`() {
        val original = com.example.planning.TaskCheckpointState(
            completedTurns = 3,
            stepCounter = 2,
            executedCallSignatures = listOf("""search_files:{"query":"pdf"}"""),
            checkpointMessages = listOf(
                com.example.ai.models.UnifiedMessage(
                    role = "assistant",
                    content = "Checking files...",
                    toolCalls = listOf(
                        com.example.ai.models.UnifiedToolCall(
                            callId = "c1",
                            toolId = "search_files",
                            argumentsJson = """{"query":"pdf"}""",
                            providerCallId = "prov_1",
                            isThought = false,
                            thoughtSignature = "sig_abc"
                        )
                    )
                ),
                com.example.ai.models.UnifiedMessage(
                    role = "tool",
                    content = """{"count":1}""",
                    toolCallId = "c1",
                    providerCallId = "prov_1",
                    toolName = "search_files"
                )
            ),
            toolCards = listOf(
                com.example.planning.ToolCardUi(
                    callId = "c1",
                    toolId = "search_files",
                    category = "FILE_SYSTEM",
                    description = "Search Files",
                    status = "COMPLETED",
                    durationMs = 42L,
                    summary = "Found 1 file",
                    verificationStatus = "NONE_READ_ONLY",
                    argumentsPreview = "{}",
                    outputPreview = "{}",
                    evidenceSummary = "ok"
                )
            ),
            citations = listOf(
                com.example.ai.models.CitationItem(
                    title = "Kotlin Docs",
                    url = "https://kotlinlang.org",
                    domain = "kotlinlang.org",
                    snippet = "Official docs"
                )
            ),
            totalInputTokens = 210,
            totalOutputTokens = 95,
            anyEstimated = false,
            activeProjectName = "weather-cli"
        )

        val encoded = com.example.planning.TaskCheckpointCodec.encode(original)
        val decoded = com.example.planning.TaskCheckpointCodec.decode(encoded)
        assertNotNull(decoded)
        assertEquals(3, decoded!!.completedTurns)
        assertEquals(2, decoded.stepCounter)
        assertEquals("weather-cli", decoded.activeProjectName)
        assertEquals(original.executedCallSignatures, decoded.executedCallSignatures)
        assertEquals(2, decoded.checkpointMessages.size)
        assertEquals("sig_abc", decoded.checkpointMessages[0].toolCalls[0].thoughtSignature)
        assertEquals("prov_1", decoded.checkpointMessages[1].providerCallId)
        assertEquals(1, decoded.toolCards.size)
        assertEquals(1, decoded.citations.size)
        assertEquals(210, decoded.totalInputTokens)
        assertFalse(decoded.anyEstimated)
    }

    @Test
    fun `coding project studio supports dynamic gating, full isolated CRUD, grep, patch, and external copy`() = runBlocking {
        val trustedSettings = AgentSettingsState(approvalMode = ApprovalMode.TRUSTED_OPERATIONS)

        // 1. Before entering a project: entry tools are exposed, scoped tools are gated, external tools remain available
        val lockedSchemas = toolRegistry.toUnifiedSchemas(emptySet(), includeCodingStudioTools = false).map { it.toolId }
        assertTrue("project_list_or_search" in lockedSchemas)
        assertTrue("project_create_or_open" in lockedSchemas)
        assertFalse("project_write_file" in lockedSchemas)
        assertFalse("project_grep" in lockedSchemas)
        assertTrue("copy_file" in lockedSchemas)

        // After entering a project: all 12 scoped tools + external tools are exposed
        val unlockedSchemas = toolRegistry.toUnifiedSchemas(emptySet(), includeCodingStudioTools = true).map { it.toolId }
        assertTrue("project_write_file" in unlockedSchemas)
        assertTrue("project_patch_file" in unlockedSchemas)
        assertTrue("project_grep" in unlockedSchemas)
        assertTrue("copy_file" in unlockedSchemas)

        // Verify Gemini REST adapter sanitizes nested patches schema cleanly
        val adapter = com.example.ai.providers.GeminiRestKeyAdapter()
        val patchSchema = adapter.sanitizeToolParameters(toolRegistry.getTool("project_patch_file")!!.manifest.inputSchema)
        assertTrue(patchSchema.has("properties"))

        val convId = "conv_studio_test"

        // 2. Create/open project sets active session project
        val openRec = toolEngine.executeToolCall(
            "cp1", "project_create_or_open",
            """{"project_name":"demo-py-app"}""",
            "t_cp", "s1", convId, trustedSettings
        ) { true }
        assertTrue(openRec.output.errorMessage ?: "", openRec.output.success)
        assertEquals("demo-py-app", toolRegistry.codingProjectRepo.getActiveProject(convId))
        val projectAbsPath = openRec.output.structuredJson.getString("project_path")

        // 3. Create dir, write files, list dir, find file, tree
        val dirRec = toolEngine.executeToolCall(
            "cp2", "project_create_dir",
            """{"relative_dir":"src/utils"}""",
            "t_cp", "s2", convId, trustedSettings
        ) { true }
        assertTrue(dirRec.output.success)

        val writeRec = toolEngine.executeToolCall(
            "cp3", "project_write_file",
            """{"relative_path":"src/main.py","content":"def greet(name):\n    return f'Hello, {name}'\n\nprint(greet('World'))\n"}""",
            "t_cp", "s3", convId, trustedSettings
        ) { true }
        assertTrue(writeRec.output.errorMessage ?: "", writeRec.output.success)
        assertEquals(VerificationStatus.VERIFIED, writeRec.verification.status)

        // 4. Patch file via find_text and inspect with read_file + grep
        val patchRec = toolEngine.executeToolCall(
            "cp4", "project_patch_file",
            """{"relative_path":"src/main.py","patches":[{"find_text":"Hello, {name}","replace_text":"Hi, {name}!"}]}""",
            "t_cp", "s4", convId, trustedSettings
        ) { true }
        assertTrue(patchRec.output.errorMessage ?: "", patchRec.output.success)
        assertEquals(VerificationStatus.VERIFIED, patchRec.verification.status)

        val grepRec = toolEngine.executeToolCall(
            "cp5", "project_grep",
            """{"query":"Hi, \\{name\\}!","is_regex":true}""",
            "t_cp", "s5", convId, trustedSettings
        ) { true }
        assertTrue(grepRec.output.success)
        assertEquals(1, grepRec.output.structuredJson.getInt("match_count"))

        val findRec = toolEngine.executeToolCall(
            "cp6", "project_find_file",
            """{"pattern":"*.py"}""",
            "t_cp", "s6", convId, trustedSettings
        ) { true }
        assertEquals(1, findRec.output.structuredJson.getInt("count"))

        // 5. Copy & Move & Delete file & Delete dir inside project
        val copyProjRec = toolEngine.executeToolCall(
            "cp7", "project_copy_file",
            """{"source_relative_path":"src/main.py","dest_relative_path":"src/utils/helper.py"}""",
            "t_cp", "s7", convId, trustedSettings
        ) { true }
        assertTrue(copyProjRec.output.errorMessage ?: "", copyProjRec.output.success)
        assertEquals(VerificationStatus.VERIFIED, copyProjRec.verification.status)

        val moveProjRec = toolEngine.executeToolCall(
            "cp8", "project_move_file",
            """{"source_relative_path":"src/utils/helper.py","dest_relative_path":"src/utils/helper_renamed.py"}""",
            "t_cp", "s8", convId, trustedSettings
        ) { true }
        assertTrue(moveProjRec.output.success)

        // 6. External copy_file brings an external workspace file into the coding project directory
        fileRepo.writeWorkspaceFile("external_assets/logo.txt", "SVG_DATA")
        val extCopyRec = toolEngine.executeToolCall(
            "cp_ext", "copy_file",
            """{"source_uri_or_path":"external_assets/logo.txt","dest_relative_path":"$projectAbsPath/assets/logo.txt"}""",
            "t_cp", "s9", convId, trustedSettings
        ) { true }
        assertTrue(extCopyRec.output.errorMessage ?: "", extCopyRec.output.success)

        // Verify tree & project search see the built project
        val treeRec = toolEngine.executeToolCall("cp9", "project_tree", """{}""", "t_cp", "s10", convId, trustedSettings) { true }
        assertTrue(treeRec.output.structuredJson.getString("tree").contains("logo.txt"))

        val searchProjRec = toolEngine.executeToolCall("cp10", "project_list_or_search", """{"query":"demo-py"}""", "t_cp", "s11", convId, trustedSettings) { true }
        assertEquals(1, searchProjRec.output.structuredJson.getInt("count"))

        // Path traversal is strictly blocked
        val escapeRec = toolEngine.executeToolCall(
            "cp_esc", "project_read_file",
            """{"relative_path":"../../outside.txt"}""",
            "t_cp", "s12", convId, trustedSettings
        ) { true }
        assertFalse(escapeRec.output.success)

        // Delete file & recursive delete dir
        val delFileRec = toolEngine.executeToolCall(
            "cp11", "project_delete_file",
            """{"relative_path":"src/utils/helper_renamed.py"}""",
            "t_cp", "s13", convId, trustedSettings
        ) { true }
        assertEquals(VerificationStatus.VERIFIED, delFileRec.verification.status)

        val delDirRec = toolEngine.executeToolCall(
            "cp12", "project_delete_dir",
            """{"relative_dir":"src/utils","recursive":true}""",
            "t_cp", "s14", convId, trustedSettings
        ) { true }
        assertEquals(VerificationStatus.VERIFIED, delDirRec.verification.status)
    }

    @Test
    fun `mandatory permissions gate requires every capability and exposes missing runtime permissions`() {
        val statuses = permissionManager.getCapabilityStatuses()
        assertTrue(statuses.all { it.isEssential })
        // In ungranted test environment, storage + contacts + calendar + notifications + microphone are not granted
        assertFalse(permissionManager.areAllPermissionsGranted())
        val missing = permissionManager.getMissingRuntimePermissions()
        assertTrue(missing.contains(android.Manifest.permission.READ_CONTACTS))
        assertTrue(missing.contains(android.Manifest.permission.READ_CALENDAR))
        assertTrue(missing.contains(android.Manifest.permission.WRITE_CALENDAR))
        assertTrue(missing.contains(android.Manifest.permission.RECORD_AUDIO))
        assertNotNull(permissionManager.buildAppDetailsSettingsIntent().action)
    }

    @Test
    fun `agent app container is singleton across ui lifecycles and tracks foreground state`() {
        val first = com.example.ui.AgentAppContainer.getInstance(context)
        val second = com.example.ui.AgentAppContainer.getInstance(context)
        assertTrue(first === second)
        first.setUiInForeground(false)
        assertFalse(second.isUiInForeground.value)
        first.setUiInForeground(true)
        assertTrue(second.isUiInForeground.value)
    }

    @Test
    fun `checkpoint v3 roundtrip preserves failure metadata and decodes legacy v2 json`() {
        val v3 = com.example.planning.TaskCheckpointState(
            version = 3,
            completedTurns = 4,
            stepCounter = 7,
            activeProjectName = "billing-api",
            lastFailureCategory = "RATE_LIMITED",
            lastFailureMessage = "HTTP 429 quota exceeded",
            lastRetryAfterSeconds = 30L,
            pausedAtMs = 1_700_000_000_000L,
            partialAssistantText = "Created app.py, now adding tests...",
            recoveryCount = 2,
            lastModelId = "gemini-2.5-flash",
            lastProviderId = "gemini_key_default"
        )
        val encoded = com.example.planning.TaskCheckpointCodec.encode(v3)
        val decoded = com.example.planning.TaskCheckpointCodec.decode(encoded)
        assertNotNull(decoded)
        assertEquals(3, decoded!!.version)
        assertEquals("RATE_LIMITED", decoded.lastFailureCategory)
        assertEquals("HTTP 429 quota exceeded", decoded.lastFailureMessage)
        assertEquals(30L, decoded.lastRetryAfterSeconds)
        assertEquals(1_700_000_000_000L, decoded.pausedAtMs)
        assertEquals("Created app.py, now adding tests...", decoded.partialAssistantText)
        assertEquals(2, decoded.recoveryCount)
        assertEquals("gemini-2.5-flash", decoded.lastModelId)
        assertEquals("gemini_key_default", decoded.lastProviderId)

        // Legacy v2 payload without recovery fields must still decode cleanly
        val legacyV2Json = """{"version":2,"completed_turns":2,"step_counter":3,"executed_call_signatures":[],"checkpoint_messages":[]}"""
        val decodedV2 = com.example.planning.TaskCheckpointCodec.decode(legacyV2Json)
        assertNotNull(decodedV2)
        assertEquals(2, decodedV2!!.version)
        assertEquals(3, decodedV2.stepCounter)
        assertEquals(0, decodedV2.recoveryCount)
        assertEquals(null, decodedV2.lastFailureCategory)
    }

    @Test
    fun `error mapper extracts retry seconds, classifies 429 404 stream resets and roundtrips v2 fields`() {
        val enStrings = LocalizationRegistry.getStrings(AppLanguage.ENGLISH)

        assertEquals(42L, com.example.ai.models.AgentErrorMapper.extractRetryAfterSeconds("Retry-After: 42"))
        assertEquals(15L, com.example.ai.models.AgentErrorMapper.extractRetryAfterSeconds("Please retry in 15 seconds"))

        assertEquals(
            com.example.ai.models.AgentErrorCategory.RATE_LIMITED,
            com.example.ai.models.AgentErrorMapper.classifyStatusAndMessage(
                com.example.ai.models.ConnectionStatus.RATE_LIMITED,
                "Quota exceeded"
            )
        )
        assertEquals(
            com.example.ai.models.AgentErrorCategory.MODEL_UNAVAILABLE,
            com.example.ai.models.AgentErrorMapper.classifyStatusAndMessage(
                com.example.ai.models.ConnectionStatus.MODEL_UNAVAILABLE,
                "404 not found"
            )
        )
        assertEquals(
            com.example.ai.models.AgentErrorCategory.NETWORK_OFFLINE,
            com.example.ai.models.AgentErrorMapper.classifyStatusAndMessage(
                com.example.ai.models.ConnectionStatus.PROVIDER_UNAVAILABLE,
                "unexpected end of stream during SSE read"
            )
        )

        val failureEx = com.example.ai.models.AgentFailureException(
            message = "HTTP 429 rate limit exceeded. Retry-After: 25",
            category = com.example.ai.models.AgentErrorCategory.RATE_LIMITED,
            isRetryable = true,
            retryAfterSeconds = 25L,
            taskId = "task_cp_99",
            stepCount = 5
        )
        val mapped = com.example.ai.models.AgentErrorMapper.classifyThrowable(
            throwable = failureEx,
            strings = enStrings,
            isRtl = false
        )
        assertEquals(com.example.ai.models.AgentErrorCategory.RATE_LIMITED, mapped.category)
        assertEquals(25L, mapped.retryAfterSeconds)
        assertTrue(mapped.supportsProviderSwitch)
        assertFalse(mapped.autoResumeWhenOnline)
        assertEquals("task_cp_99", mapped.checkpointTaskId)
        assertEquals(5, mapped.checkpointStepCount)
        assertTrue(mapped.message.contains("step 5"))

        val rt = com.example.ai.models.FriendlyAgentError.fromJsonOrNull(mapped.toJsonString())
        assertNotNull(rt)
        assertEquals(25L, rt!!.retryAfterSeconds)
        assertTrue(rt.supportsProviderSwitch)
        assertEquals("task_cp_99", rt.checkpointTaskId)
        assertEquals(5, rt.checkpointStepCount)
    }

    @Test
    fun `settings recovery preferences, fallbackModelId persistence, network monitor, and recoverable task dao work`() = runBlocking {
        val settingsRepo = SettingsPreferencesRepository(context)
        val initial = settingsRepo.settingsFlow.first()
        assertTrue(initial.autoResumeOnNetwork)
        assertTrue(initial.autoFailoverModel)

        settingsRepo.setRecoveryPreferences(autoResumeOnNetwork = false, autoFailoverModel = false)
        val updated = settingsRepo.settingsFlow.first()
        assertFalse(updated.autoResumeOnNetwork)
        assertFalse(updated.autoFailoverModel)

        val provRepo = com.example.ai.providers.ProviderRepository(
            providerDao = db.providerDao(),
            governanceDao = db.governanceDao(),
            vault = com.example.security.KeystoreSecretVault()
        )
        val savedConn = provRepo.saveConnection(
            id = null,
            providerType = ProviderType.OPENAI,
            displayName = "My OpenAI",
            rawApiKey = null,
            baseUrl = "",
            customEndpointPath = "",
            defaultModelId = "gpt-5.2",
            setAsDefault = true,
            fallbackModelId = "gpt-5.2-mini"
        )
        assertEquals("gpt-5.2-mini", savedConn.fallbackModelId)

        val conv = com.example.data.db.ConversationEntity(
            id = "conv_rec_dao",
            title = "Recovery DAO Test",
            providerConnectionId = savedConn.id,
            modelId = "gpt-5.2"
        )
        db.conversationDao().upsert(conv)

        db.taskDao().upsertTask(
            com.example.data.db.TaskEntity(
                id = "t_net",
                conversationId = conv.id,
                title = "Build project",
                currentState = "WAITING_FOR_NETWORK",
                checkpointJson = """{"version":3,"step_counter":2}""",
                updatedAt = 2000L
            )
        )
        db.taskDao().upsertTask(
            com.example.data.db.TaskEntity(
                id = "t_quota",
                conversationId = conv.id,
                title = "Write tests",
                currentState = "WAITING_FOR_QUOTA",
                checkpointJson = """{"version":3,"step_counter":4}""",
                updatedAt = 3000L
            )
        )

        val incomplete = db.taskDao().getIncompleteTasks()
        assertTrue(incomplete.any { it.id == "t_net" })
        assertTrue(incomplete.any { it.id == "t_quota" })

        val latest = db.taskDao().getLatestRecoverableTaskForConversation(conv.id)
        assertNotNull(latest)
        assertEquals("t_quota", latest!!.id)

        val monitor = com.example.background.NetworkConnectivityMonitor(context)
        monitor.refreshState()
        monitor.unregister()
    }

    @Test
    fun `orchestrator pauses offline with checkpoint, reconciles coding disk state, and fails over on 429`() = runBlocking {
        val convId = "conv_orch_recovery"
        val conn = com.example.data.db.ProviderConnectionEntity(
            id = "conn_fake_orch",
            providerType = ProviderType.GEMINI_KEY.name,
            displayName = "Fake Gemini",
            encryptedApiKey = "enc_fake_key",
            maskedApiKey = "AIza...fake",
            baseUrl = ProviderType.GEMINI_KEY.defaultBaseUrl,
            defaultModelId = "gemini-2.5-flash",
            fallbackModelId = "gemini-2.5-flash-lite",
            isDefault = true
        )
        db.providerDao().upsert(conn)
        db.conversationDao().upsert(
            com.example.data.db.ConversationEntity(
                id = convId,
                title = "Coding Recovery",
                providerConnectionId = conn.id,
                modelId = "gemini-2.5-flash"
            )
        )
        db.conversationDao().upsertMessage(
            com.example.data.db.MessageEntity(
                id = "u_msg_1",
                conversationId = convId,
                role = "user",
                content = "Create a calculator script"
            )
        )

        // Create an active coding project & file on disk to verify disk reconciliation on resume
        val trustedSettings = AgentSettingsState(approvalMode = ApprovalMode.TRUSTED_OPERATIONS)
        toolEngine.executeToolCall(
            "cp_rec_1", "project_create_or_open",
            """{"project_name":"calc-cli"}""",
            "t_rec_setup", "s1", convId, trustedSettings
        ) { true }
        toolEngine.executeToolCall(
            "cp_rec_2", "project_write_file",
            """{"relative_path":"main.py","content":"print(1 + 1)\n"}""",
            "t_rec_setup", "s2", convId, trustedSettings
        ) { true }

        val capturedRequests = mutableListOf<com.example.ai.models.UnifiedAiRequest>()
        var simulatedScenario = "FAIL_429_WITH_PARTIAL"
        val fakeRepo = object : com.example.ai.providers.ProviderRepository(
            providerDao = db.providerDao(),
            governanceDao = db.governanceDao(),
            vault = com.example.security.KeystoreSecretVault()
        ) {
            override suspend fun streamRequest(
                connection: com.example.data.db.ProviderConnectionEntity,
                request: com.example.ai.models.UnifiedAiRequest,
                taskId: String?,
                conversationId: String?
            ): kotlinx.coroutines.flow.Flow<com.example.ai.models.UnifiedStreamEvent> = kotlinx.coroutines.flow.flow {
                capturedRequests.add(request)
                when (simulatedScenario) {
                    "FAIL_429_WITH_PARTIAL" -> {
                        emit(com.example.ai.models.UnifiedStreamEvent.TextDelta("Drafting helper..."))
                        emit(
                            com.example.ai.models.UnifiedStreamEvent.Failed(
                                message = "HTTP 429 quota exceeded. Retry-After: 60",
                                status = com.example.ai.models.ConnectionStatus.RATE_LIMITED,
                                isRetryable = true,
                                retryAfterSeconds = 60L
                            )
                        )
                    }
                    "FAIL_PRIMARY_SUCCEED_FALLBACK" -> {
                        if (request.modelId == "gemini-2.5-flash") {
                            emit(
                                com.example.ai.models.UnifiedStreamEvent.Failed(
                                    message = "HTTP 429 rate limited",
                                    status = com.example.ai.models.ConnectionStatus.RATE_LIMITED,
                                    isRetryable = true,
                                    retryAfterSeconds = 60L
                                )
                            )
                        } else {
                            emit(com.example.ai.models.UnifiedStreamEvent.TextDelta("Resumed with fallback model and verified main.py"))
                            emit(com.example.ai.models.UnifiedStreamEvent.Completed("stop"))
                        }
                    }
                }
            }
        }

        // 1. Offline pause preserves WAITING_FOR_NETWORK and active coding project in v3 checkpoint
        var isOnlineFlag = false
        val orchestrator = com.example.planning.TaskOrchestrator(
            providerRepository = fakeRepo,
            conversationDao = db.conversationDao(),
            taskDao = db.taskDao(),
            memoryDao = db.memoryDao(),
            toolRegistry = toolRegistry,
            toolEngine = toolEngine,
            permissionManager = permissionManager,
            networkCheckProvider = { isOnlineFlag }
        )

        val offlineResult = orchestrator.runAgentTurn(
            conversationId = convId,
            userText = "Create a calculator script",
            attachedImages = emptyList(),
            connection = conn,
            modelId = "gemini-2.5-flash",
            settings = AgentSettingsState(maxRetriesPerStep = 0, autoFailoverModel = false),
            enableGoogleSearchGrounding = false
        )
        assertTrue(offlineResult.isFailure)
        val offlineTask = db.taskDao().getLatestRecoverableTaskForConversation(convId)
        assertNotNull(offlineTask)
        assertEquals("WAITING_FOR_NETWORK", offlineTask!!.currentState)
        val cpOffline = com.example.planning.TaskCheckpointCodec.decode(offlineTask.checkpointJson)
        assertEquals("calc-cli", cpOffline?.activeProjectName)
        assertEquals("NETWORK_OFFLINE", cpOffline?.lastFailureCategory)

        // 2. Back online with autoFailoverModel=false -> captures partialAssistantText on HTTP 429 & enters WAITING_FOR_QUOTA
        isOnlineFlag = true
        val quotaResult = orchestrator.resumeTaskFromCheckpoint(
            task = offlineTask,
            connection = conn,
            modelId = "gemini-2.5-flash",
            settings = AgentSettingsState(maxRetriesPerStep = 0, autoFailoverModel = false),
            enableGoogleSearchGrounding = false
        )
        assertTrue(quotaResult.isFailure)
        // Verify resume briefing contained live disk reconciliation with main.py
        val firstResumedPromptText = capturedRequests.last().messages.joinToString("\n") { it.content }
        assertTrue(firstResumedPromptText.contains("TASK RECOVERY BRIEFING"))
        assertTrue(firstResumedPromptText.contains("LIVE DISK RECONCILIATION"))
        assertTrue(firstResumedPromptText.contains("main.py"))

        val quotaTask = db.taskDao().getTaskById(offlineTask.id)!!
        assertEquals("WAITING_FOR_QUOTA", quotaTask.currentState)
        val cpQuota = com.example.planning.TaskCheckpointCodec.decode(quotaTask.checkpointJson)!!
        assertEquals("RATE_LIMITED", cpQuota.lastFailureCategory)
        assertEquals("Drafting helper...", cpQuota.partialAssistantText)

        // 3. Resume with autoFailoverModel=true -> primary 429 auto-switches to connection.fallbackModelId and completes cleanly
        simulatedScenario = "FAIL_PRIMARY_SUCCEED_FALLBACK"
        val failoverResult = orchestrator.resumeTaskFromCheckpoint(
            task = quotaTask,
            connection = conn,
            modelId = "gemini-2.5-flash",
            settings = AgentSettingsState(maxRetriesPerStep = 0, autoFailoverModel = true),
            enableGoogleSearchGrounding = false
        )
        assertTrue(failoverResult.isSuccess)
        val completedMsg = failoverResult.getOrThrow()
        assertEquals("gemini-2.5-flash-lite", completedMsg.modelId)
        assertTrue(completedMsg.content.contains("fallback model"))

        // Second resume briefing should also include the captured partial draft
        val secondResumedPromptText = capturedRequests.last().messages.joinToString("\n") { it.content }
        assertTrue(secondResumedPromptText.contains("Drafting helper..."))

        val finalTask = db.taskDao().getTaskById(offlineTask.id)!!
        assertEquals("COMPLETED", finalTask.currentState)
        assertEquals(null, finalTask.checkpointJson)
    }

    @Test
    fun `companion tools are publicly callable, convert schemas cleanly, and handle sharing, intents, reminders, calendar, and mic permissions`() = runBlocking {
        val trustedSettings = AgentSettingsState(approvalMode = ApprovalMode.TRUSTED_OPERATIONS)

        // 1. All 6 new general companion tools are callable even when Coding Studio is locked, and convert to Gemini schemas cleanly
        val generalSchemas = toolRegistry.toUnifiedSchemas(emptySet(), includeCodingStudioTools = false).map { it.toolId }
        val expectedIds = listOf(
            "share_content",
            "compose_communication_intent",
            "update_calendar_event",
            "delete_calendar_event",
            "schedule_reminder_notification",
            "record_audio_note"
        )
        val adapter = com.example.ai.providers.GeminiRestKeyAdapter()
        expectedIds.forEach { tid ->
            assertTrue("Missing general tool $tid", tid in generalSchemas)
            val manifest = toolRegistry.getTool(tid)!!.manifest
            assertTrue("Schema conversion failed for $tid", adapter.sanitizeToolParameters(manifest.inputSchema).has("properties"))
        }

        // 2. Helper functions: MIME & reminder trigger parsing
        assertTrue(com.example.tool.impl.resolveShareMimeType(File("voice.m4a")).startsWith("audio/"))
        assertEquals("application/pdf", com.example.tool.impl.resolveShareMimeType(File("report.pdf")))
        assertTrue(com.example.tool.impl.resolveShareMimeType(File("notes.md")).startsWith("text/"))

        val fixedNow = 1_765_600_000_000L
        assertEquals(0L, com.example.tool.impl.parseReminderTriggerMs(0L, null, null, null, fixedNow))
        assertEquals(900_000L, com.example.tool.impl.parseReminderTriggerMs(null, 15L, null, null, fixedNow))
        val parsedIsoDelay = com.example.tool.impl.parseReminderTriggerMs(
            delaySeconds = null,
            delayMinutes = null,
            triggerAtEpochMs = null,
            triggerAtIso = "23:59",
            nowMs = fixedNow
        )
        assertTrue(parsedIsoDelay in 1L..86_400_000L)

        // 3. share_content dispatches ACTION_SEND / ACTION_SEND_MULTIPLE with FileProvider URIs
        val app = context as android.app.Application
        val shadowApp = org.robolectric.Shadows.shadowOf(app)

        val emptyShare = toolEngine.executeToolCall(
            "sc0", "share_content", "{}", "t_comp", "s0", "conv_comp", trustedSettings
        ) { true }
        assertFalse(emptyShare.output.success)

        fileRepo.writeWorkspaceFile("docs/summary.txt", "Quarterly summary")
        fileRepo.writeWorkspaceFile("docs/notes.md", "# Notes")
        val multiShare = toolEngine.executeToolCall(
            "sc1", "share_content",
            """{"text":"Please review","title":"Share Docs","file_paths":["docs/summary.txt","docs/notes.md"]}""",
            "t_comp", "s1", "conv_comp", trustedSettings
        ) { true }
        assertTrue(multiShare.output.errorMessage ?: "", multiShare.output.success)
        assertEquals(VerificationStatus.VERIFIED, multiShare.verification.status)
        assertEquals(2, multiShare.output.structuredJson.getInt("file_count"))

        val launchedShareIntent = shadowApp.nextStartedActivity
        assertNotNull(launchedShareIntent)
        assertEquals(android.content.Intent.ACTION_CHOOSER, launchedShareIntent.action)
        @Suppress("DEPRECATION")
        val innerShare = launchedShareIntent.getParcelableExtra<android.content.Intent>(android.content.Intent.EXTRA_INTENT)
        assertNotNull(innerShare)
        assertEquals(android.content.Intent.ACTION_SEND_MULTIPLE, innerShare!!.action)

        // 4. compose_communication_intent opens dial, sms, and email intents with exact extras
        val dialRec = toolEngine.executeToolCall(
            "cc1", "compose_communication_intent",
            """{"mode":"dial","recipient":"+989121234567"}""",
            "t_comp", "s2", "conv_comp", trustedSettings
        ) { true }
        assertTrue(dialRec.output.errorMessage ?: "", dialRec.output.success)
        val dialIntent = shadowApp.nextStartedActivity
        assertEquals(android.content.Intent.ACTION_DIAL, dialIntent.action)
        assertTrue(dialIntent.dataString!!.startsWith("tel:"))

        val smsRec = toolEngine.executeToolCall(
            "cc2", "compose_communication_intent",
            """{"mode":"sms","recipient":"+989121234567","body":"Salam!"}""",
            "t_comp", "s3", "conv_comp", trustedSettings
        ) { true }
        assertTrue(smsRec.output.errorMessage ?: "", smsRec.output.success)
        val smsIntent = shadowApp.nextStartedActivity
        assertEquals(android.content.Intent.ACTION_SENDTO, smsIntent.action)
        assertEquals("Salam!", smsIntent.getStringExtra("sms_body"))

        val emailRec = toolEngine.executeToolCall(
            "cc3", "compose_communication_intent",
            """{"mode":"email","recipient":"team@example.com","subject":"Status","body":"Attached report","attachment_path":"docs/summary.txt"}""",
            "t_comp", "s4", "conv_comp", trustedSettings
        ) { true }
        assertTrue(emailRec.output.errorMessage ?: "", emailRec.output.success)
        val emailIntent = shadowApp.nextStartedActivity
        assertEquals(android.content.Intent.ACTION_CHOOSER, emailIntent.action)

        // 5. schedule_reminder_notification handles immediate & WorkManager delayed reminders
        shadowApp.grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        if (!androidx.work.WorkManager.isInitialized()) {
            androidx.work.WorkManager.initialize(context, androidx.work.Configuration.Builder().build())
        }

        val immRem = toolEngine.executeToolCall(
            "sr1", "schedule_reminder_notification",
            """{"title":"Take break","message":"Drink water now","delay_seconds":0}""",
            "t_comp", "s5", "conv_comp", trustedSettings
        ) { true }
        assertTrue(immRem.output.errorMessage ?: "", immRem.output.success)
        assertEquals("immediate", immRem.output.structuredJson.getString("mode"))

        val delayedRem = toolEngine.executeToolCall(
            "sr2", "schedule_reminder_notification",
            """{"title":"Call Ali","message":"Discuss project roadmap","delay_minutes":10}""",
            "t_comp", "s6", "conv_comp", trustedSettings
        ) { true }
        assertTrue(delayedRem.output.errorMessage ?: "", delayedRem.output.success)
        assertEquals("scheduled", delayedRem.output.structuredJson.getString("mode"))
        val scheduledList = db.governanceDao().observeScheduledTasks().first()
        assertTrue(scheduledList.any { it.title == "Call Ali" && it.status == "SCHEDULED" })

        // 6. record_audio_note & calendar update/delete enforce Android runtime permissions and validate inputs
        val micDenied = toolEngine.executeToolCall(
            "ra0", "record_audio_note",
            """{"duration_seconds":3}""",
            "t_comp", "s7", "conv_comp", trustedSettings
        ) { true }
        assertFalse(micDenied.output.success)

        shadowApp.grantPermissions(
            android.Manifest.permission.READ_CALENDAR,
            android.Manifest.permission.WRITE_CALENDAR
        )
        val badCalUpdate = toolEngine.executeToolCall(
            "cal_u0", "update_calendar_event",
            """{"event_id":0,"title":"Renamed"}""",
            "t_comp", "s8", "conv_comp", trustedSettings
        ) { true }
        assertFalse(badCalUpdate.output.success)

        val missingCalDel = toolEngine.executeToolCall(
            "cal_d0", "delete_calendar_event",
            """{"event_id":999999}""",
            "t_comp", "s9", "conv_comp", trustedSettings
        ) { true }
        assertFalse(missingCalDel.output.success)
    }

    @Test
    fun `startup cache persists onboarding and theme synchronously and message selection strings are localized`() = runBlocking {
        val repo1 = SettingsPreferencesRepository(context)
        assertEquals(null, repo1.readFastStartupSnapshot())

        repo1.setOnboardingCompleted(true)
        repo1.setThemeMode(com.example.ui.theme.ThemeMode.LIGHT)
        repo1.setLanguage(com.example.localization.AppLanguage.PERSIAN)

        val repo2 = SettingsPreferencesRepository(context)
        val snapshot = repo2.readFastStartupSnapshot()
        assertNotNull(snapshot)
        assertTrue(snapshot!!.onboardingCompleted)
        assertEquals(com.example.ui.theme.ThemeMode.LIGHT, snapshot.themeMode)
        assertEquals(com.example.localization.AppLanguage.PERSIAN, snapshot.language)

        com.example.localization.AppLanguage.entries.forEach { lang ->
            val strings = com.example.localization.LocalizationRegistry.getStrings(lang)
            assertTrue(strings.selectText.isNotBlank())
            assertTrue(strings.copy.isNotBlank())
            assertTrue(strings.share.isNotBlank())
            assertTrue(strings.selectTextHint.isNotBlank())
        }
    }

    @Test
    fun `orchestrator releases pending tail signatures on resume, extends turn budget for discovery, preserves history schemas, and unlocks studio in same turn`() = runBlocking {
        val convId = "conv_orch_fixes"
        val conn = com.example.data.db.ProviderConnectionEntity(
            id = "conn_fixes",
            providerType = ProviderType.ANTHROPIC.name,
            displayName = "Claude Test",
            encryptedApiKey = "enc_fake_key",
            maskedApiKey = "sk-ant-...fake",
            baseUrl = ProviderType.ANTHROPIC.defaultBaseUrl,
            defaultModelId = "claude-sonnet-4-5",
            isDefault = true
        )
        db.providerDao().upsert(conn)
        db.conversationDao().upsert(
            com.example.data.db.ConversationEntity(
                id = convId,
                title = "Fixes Test",
                providerConnectionId = conn.id,
                modelId = "claude-sonnet-4-5"
            )
        )
        db.conversationDao().upsertMessage(
            com.example.data.db.MessageEntity(
                id = "u_fix_1",
                conversationId = convId,
                role = "user",
                content = "Test orchestrator fixes"
            )
        )

        // 1. Bug 1: Pending tail with unexecuted write_file must release signature on resume so model can re-call it cleanly
        val writeArgs = """{"relative_path":"notes/resumed.txt","content":"hello resume"}"""
        val pendingTaskId = "task_pending_tail"
        val pendingCp = com.example.planning.TaskCheckpointState(
            version = 3,
            completedTurns = 1,
            stepCounter = 0,
            executedCallSignatures = listOf("write_file:$writeArgs"),
            unlockedToolIds = listOf("write_file"),
            checkpointMessages = listOf(
                com.example.ai.models.UnifiedMessage(
                    role = "assistant",
                    content = "Writing file",
                    toolCalls = listOf(
                        com.example.ai.models.UnifiedToolCall("c_pend_1", "write_file", writeArgs)
                    )
                )
            )
        )
        db.taskDao().upsertTask(
            com.example.data.db.TaskEntity(
                id = pendingTaskId,
                conversationId = convId,
                title = "Resume write_file",
                currentState = "WAITING_FOR_USER",
                originalPrompt = "Write notes/resumed.txt",
                checkpointJson = com.example.planning.TaskCheckpointCodec.encode(pendingCp)
            )
        )

        val capturedReqs = mutableListOf<com.example.ai.models.UnifiedAiRequest>()
        var mode = "RESUME_RETRY_SAME_CALL"
        var turnIdx = 0
        val fakeRepo = object : com.example.ai.providers.ProviderRepository(
            providerDao = db.providerDao(),
            governanceDao = db.governanceDao(),
            vault = com.example.security.KeystoreSecretVault()
        ) {
            override suspend fun streamRequest(
                connection: com.example.data.db.ProviderConnectionEntity,
                request: com.example.ai.models.UnifiedAiRequest,
                taskId: String?,
                conversationId: String?
            ): kotlinx.coroutines.flow.Flow<com.example.ai.models.UnifiedStreamEvent> = kotlinx.coroutines.flow.flow {
                capturedReqs.add(request)
                turnIdx++
                when (mode) {
                    "RESUME_RETRY_SAME_CALL" -> {
                        if (turnIdx == 1) {
                            emit(
                                com.example.ai.models.UnifiedStreamEvent.ToolCallRequested(
                                    com.example.ai.models.UnifiedToolCall("c_res_1", "write_file", writeArgs)
                                )
                            )
                        } else {
                            emit(com.example.ai.models.UnifiedStreamEvent.TextDelta("Written after resume!"))
                        }
                        emit(com.example.ai.models.UnifiedStreamEvent.Completed("stop"))
                    }
                    "SCATTERED_DISCOVERY" -> {
                        // With maxStepsPerTask = 5, initial dynamicEndTurn is 16.
                        // Perform 3 discovery-only turns before each of the 5 real steps (15 discovery + 5 real = 20 tool turns + 1 final = 21 turns).
                        val discoveryTools = listOf(
                            "expression_evaluator", "hash_generator", "json_validator",
                            "regex_match", "statistics_calculator", "get_current_time"
                        )
                        val groupPos = (turnIdx - 1) % 4
                        val stepIndex = (turnIdx - 1) / 4
                        if (stepIndex < 5) {
                            if (groupPos < 3) {
                                val toolToLoad = discoveryTools[(stepIndex * 3 + groupPos) % discoveryTools.size]
                                emit(
                                    com.example.ai.models.UnifiedStreamEvent.ToolCallRequested(
                                        com.example.ai.models.UnifiedToolCall(
                                            "c_disc_$turnIdx",
                                            com.example.planning.LOAD_TOOLS_TOOL_ID,
                                            """{"tool_names":["$toolToLoad"]}"""
                                        )
                                    )
                                )
                            } else {
                                emit(
                                    com.example.ai.models.UnifiedStreamEvent.ToolCallRequested(
                                        com.example.ai.models.UnifiedToolCall(
                                            "c_eval_$turnIdx",
                                            "expression_evaluator",
                                            """{"expression":"${stepIndex + 1} + 1"}"""
                                        )
                                    )
                                )
                            }
                        } else {
                            emit(com.example.ai.models.UnifiedStreamEvent.TextDelta("All 5 steps finished!"))
                        }
                        emit(com.example.ai.models.UnifiedStreamEvent.Completed("stop"))
                    }
                    "DISABLED_HISTORY_COMPAT" -> {
                        if (turnIdx == 1) {
                            // Try calling google_web_search when grounding is off; must be blocked cleanly
                            emit(
                                com.example.ai.models.UnifiedStreamEvent.ToolCallRequested(
                                    com.example.ai.models.UnifiedToolCall("c_gws_blocked", "google_web_search", """{"query":"test"}""")
                                )
                            )
                        } else {
                            emit(com.example.ai.models.UnifiedStreamEvent.TextDelta("Completed with disabled history compatibility."))
                        }
                        emit(com.example.ai.models.UnifiedStreamEvent.Completed("stop"))
                    }
                    "COMBO_OPEN_AND_LOAD" -> {
                        if (turnIdx == 1) {
                            emit(
                                com.example.ai.models.UnifiedStreamEvent.ToolCallRequested(
                                    com.example.ai.models.UnifiedToolCall("c_open", "project_create_or_open", """{"project_name":"combo-studio-app"}""")
                                )
                            )
                            emit(
                                com.example.ai.models.UnifiedStreamEvent.ToolCallRequested(
                                    com.example.ai.models.UnifiedToolCall("c_load_studio", com.example.planning.LOAD_TOOLS_TOOL_ID, """{"tool_names":["project_write_file"]}""")
                                )
                            )
                        } else if (turnIdx == 2) {
                            emit(
                                com.example.ai.models.UnifiedStreamEvent.ToolCallRequested(
                                    com.example.ai.models.UnifiedToolCall("c_pwrite", "project_write_file", """{"relative_path":"app.py","content":"print('ok')\n"}""")
                                )
                            )
                        } else {
                            emit(com.example.ai.models.UnifiedStreamEvent.TextDelta("Studio file created on turn 2!"))
                        }
                        emit(com.example.ai.models.UnifiedStreamEvent.Completed("stop"))
                    }
                }
            }
        }

        val orchestrator = com.example.planning.TaskOrchestrator(
            providerRepository = fakeRepo,
            conversationDao = db.conversationDao(),
            taskDao = db.taskDao(),
            memoryDao = db.memoryDao(),
            toolRegistry = toolRegistry,
            toolEngine = toolEngine,
            permissionManager = permissionManager
        )

        val trusted = AgentSettingsState(approvalMode = ApprovalMode.TRUSTED_OPERATIONS)
        val resumeRes = orchestrator.resumeTaskFromCheckpoint(
            task = db.taskDao().getTaskById(pendingTaskId)!!,
            connection = conn,
            modelId = "claude-sonnet-4-5",
            settings = trusted,
            enableGoogleSearchGrounding = false
        )
        assertTrue(resumeRes.isSuccess)
        assertEquals("Written after resume!", resumeRes.getOrThrow().content)
        val resumedFile = File(fileRepo.workspaceDir, "notes/resumed.txt")
        assertTrue(resumedFile.exists())
        assertEquals("hello resume", resumedFile.readText())
        // Minor bug B check: system prompt uses text_to_speech, never generate_tts_audio
        assertTrue(capturedReqs.first().systemInstruction.contains("`text_to_speech`"))
        assertFalse(capturedReqs.first().systemInstruction.contains("generate_tts_audio"))

        // 2. Bug 3: Scattered load_tools turns do not prematurely exhaust dynamicEndTurn
        mode = "SCATTERED_DISCOVERY"
        turnIdx = 0
        capturedReqs.clear()
        val longBudgetRes = orchestrator.runAgentTurn(
            conversationId = convId,
            userText = "Run 5 eval steps with scattered discovery",
            attachedImages = emptyList(),
            connection = conn,
            modelId = "claude-sonnet-4-5",
            settings = trusted.copy(maxStepsPerTask = 5),
            enableGoogleSearchGrounding = false
        )
        assertTrue(longBudgetRes.isSuccess)
        assertEquals("All 5 steps finished!", longBudgetRes.getOrThrow().content)
        assertEquals(21, turnIdx)
        val longTask = db.taskDao().observeTasks().first().first { it.conversationId == convId && it.title.startsWith("Run 5 eval") }
        assertEquals(5, longTask.completedSteps)

        // 3. Bug 4: Disabled tools & grounding-off google_web_search referenced in checkpoint history stay in request.tools
        mode = "DISABLED_HISTORY_COMPAT"
        turnIdx = 0
        capturedReqs.clear()
        val compatTaskId = "task_compat_hist"
        val compatCp = com.example.planning.TaskCheckpointState(
            version = 3,
            completedTurns = 2,
            stepCounter = 2,
            executedCallSignatures = listOf("""search_files:{"query":"a"}""", """google_web_search:{"query":"b"}"""),
            checkpointMessages = listOf(
                com.example.ai.models.UnifiedMessage(
                    role = "assistant",
                    content = "",
                    toolCalls = listOf(
                        com.example.ai.models.UnifiedToolCall("hc1", "search_files", """{"query":"a"}"""),
                        com.example.ai.models.UnifiedToolCall("hc2", "google_web_search", """{"query":"b"}""")
                    )
                ),
                com.example.ai.models.UnifiedMessage(role = "tool", content = """{"ok":true}""", toolCallId = "hc1", toolName = "search_files"),
                com.example.ai.models.UnifiedMessage(role = "tool", content = """{"ok":true}""", toolCallId = "hc2", toolName = "google_web_search")
            )
        )
        db.taskDao().upsertTask(
            com.example.data.db.TaskEntity(
                id = compatTaskId,
                conversationId = convId,
                title = "Compat resume",
                currentState = "WAITING_FOR_USER",
                originalPrompt = "Continue task",
                checkpointJson = com.example.planning.TaskCheckpointCodec.encode(compatCp)
            )
        )
        val compatRes = orchestrator.resumeTaskFromCheckpoint(
            task = db.taskDao().getTaskById(compatTaskId)!!,
            connection = conn,
            modelId = "claude-sonnet-4-5",
            settings = trusted.copy(disabledToolIds = setOf("search_files")),
            enableGoogleSearchGrounding = false
        )
        assertTrue(compatRes.isSuccess)
        val firstCompatReq = capturedReqs.first()
        val declaredIds = firstCompatReq.tools.map { it.toolId }.toSet()
        assertTrue("search_files must remain in request.tools for history compatibility", "search_files" in declaredIds)
        assertTrue("google_web_search must remain in request.tools for history compatibility", "google_web_search" in declaredIds)
        assertFalse(firstCompatReq.systemInstruction.contains("- search_files:"))
        assertFalse(firstCompatReq.systemInstruction.contains("- google_web_search:"))
        val blockedGwsSteps = db.taskDao().getStepsSnapshot(compatTaskId).filter { it.toolId == "google_web_search" }
        assertTrue(blockedGwsSteps.any { it.status == "FAILED" })

        // 4. Minor bug A: Simultaneous project_create_or_open + load_tools(["project_write_file"]) unlocks project_write_file for turn 2
        mode = "COMBO_OPEN_AND_LOAD"
        turnIdx = 0
        capturedReqs.clear()
        val comboRes = orchestrator.runAgentTurn(
            conversationId = convId,
            userText = "Create combo-studio-app",
            attachedImages = emptyList(),
            connection = conn,
            modelId = "claude-sonnet-4-5",
            settings = trusted,
            enableGoogleSearchGrounding = false
        )
        assertTrue(comboRes.isSuccess)
        assertEquals("Studio file created on turn 2!", comboRes.getOrThrow().content)
        val turn2Declared = capturedReqs[1].tools.map { it.toolId }.toSet()
        assertTrue("project_write_file must be unlocked by turn 2", "project_write_file" in turn2Declared)
    }
}

