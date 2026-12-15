package com.example.ui

import android.content.Context
import com.example.accessibility.AgentAccessibilityController
import com.example.appagent.AppAgentProjectManager
import com.example.ai.models.AgentErrorCategory
import com.example.ai.models.AgentErrorMapper
import com.example.ai.models.AgentFailureException
import com.example.ai.models.CapabilityRegistry
import com.example.ai.models.FriendlyAgentError
import com.example.ai.models.ProviderType
import com.example.ai.providers.AudioGenerationService
import com.example.ai.providers.ImageGenerationRepository
import com.example.ai.providers.ProviderRepository
import com.example.background.AgentExecutionService
import com.example.background.NetworkConnectivityMonitor
import com.example.data.db.AgentDatabase
import com.example.data.db.ConversationEntity
import com.example.data.db.MessageEntity
import com.example.data.db.ProviderConnectionEntity
import com.example.data.db.TaskEntity
import com.example.file.FileAccessRepository
import com.example.localization.AppLanguage
import com.example.localization.LocalizationRegistry
import com.example.permission.PermissionManager
import com.example.planning.TaskOrchestrator
import com.example.research.WebViewResearchEngine
import com.example.security.KeystoreSecretVault
import com.example.settings.AgentSettingsState
import com.example.settings.SettingsPreferencesRepository
import com.example.tool.engine.ToolEngine
import com.example.tool.impl.ProviderGroundedSearchExecutor
import com.example.tool.registry.ToolRegistry
import com.example.verification.VerificationEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

class AgentAppContainer(context: Context) {
    private val appContext = context.applicationContext
    val applicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val database: AgentDatabase = AgentDatabase.getInstance(appContext)
    val vault: KeystoreSecretVault = KeystoreSecretVault()
    val settingsRepo: SettingsPreferencesRepository = SettingsPreferencesRepository(appContext)
    val providerRepository: ProviderRepository = ProviderRepository(
        providerDao = database.providerDao(),
        governanceDao = database.governanceDao(),
        vault = vault
    )
    val imageGenRepository: ImageGenerationRepository = ImageGenerationRepository(
        imageServiceDao = database.imageServiceDao(),
        vault = vault,
        settingsRepo = settingsRepo
    )
    val audioService: AudioGenerationService = AudioGenerationService(appContext)
    val permissionManager: PermissionManager = PermissionManager(appContext, database.governanceDao())
    val fileRepo: FileAccessRepository = FileAccessRepository(appContext, database.governanceDao())
    val webResearchEngine: WebViewResearchEngine = WebViewResearchEngine(
        context = appContext,
        governanceDao = database.governanceDao(),
        allowOffscreenWebView = true
    )
    val toolRegistry: ToolRegistry = ToolRegistry(
        appContext = appContext,
        fileRepo = fileRepo,
        webEngine = webResearchEngine,
        permissionManager = permissionManager,
        settingsRepo = settingsRepo,
        memoryDao = database.memoryDao(),
        conversationDao = database.conversationDao(),
        governanceDao = database.governanceDao(),
        audioService = audioService,
        groundedSearchExecutor = ProviderGroundedSearchExecutor(providerRepository),
        taskDao = database.taskDao(),
        providerRepository = providerRepository,
        imageGenRepository = imageGenRepository
    )
    val verificationEngine: VerificationEngine = VerificationEngine(fileRepo)
    val toolEngine: ToolEngine = ToolEngine(
        appContext = appContext,
        registry = toolRegistry,
        permissionManager = permissionManager,
        verificationEngine = verificationEngine,
        governanceDao = database.governanceDao()
    )
    val networkMonitor: NetworkConnectivityMonitor = NetworkConnectivityMonitor(appContext)
    val orchestrator: TaskOrchestrator = TaskOrchestrator(
        providerRepository = providerRepository,
        conversationDao = database.conversationDao(),
        taskDao = database.taskDao(),
        memoryDao = database.memoryDao(),
        toolRegistry = toolRegistry,
        toolEngine = toolEngine,
        permissionManager = permissionManager,
        networkCheckProvider = { networkMonitor.isCurrentlyConnected() }
    )

    private val _isUiInForeground = MutableStateFlow(true)
    val isUiInForeground: StateFlow<Boolean> = _isUiInForeground.asStateFlow()

    private val _isExecutionBusy = MutableStateFlow(false)
    val isExecutionBusy: StateFlow<Boolean> = _isExecutionBusy.asStateFlow()

    private val _incompleteRecoveryTasks = MutableStateFlow<List<TaskEntity>>(emptyList())
    val incompleteRecoveryTasks: StateFlow<List<TaskEntity>> = _incompleteRecoveryTasks.asStateFlow()

    val appAgentProjectManager: AppAgentProjectManager
        get() = toolRegistry.appAgentProjectManager

    private val _currentAccessibilityConversationId = MutableStateFlow<String?>(null)
    val currentAccessibilityConversationId: StateFlow<String?> = _currentAccessibilityConversationId.asStateFlow()

    private val _currentAppAgentConversationId = MutableStateFlow<String?>(null)
    val currentAppAgentConversationId: StateFlow<String?> = _currentAppAgentConversationId.asStateFlow()

    @Volatile
    private var cachedLanguage: AppLanguage = AppLanguage.SYSTEM_DEFAULT

    @Volatile
    private var activeGenerationJob: Job? = null

    private val activeGenerationSeq = AtomicLong(0L)

    init {
        applicationScope.launch {
            settingsRepo.settingsFlow.collect { s ->
                cachedLanguage = s.language
            }
        }
        applicationScope.launch {
            var wasOffline = !networkMonitor.isOnline.value
            networkMonitor.isOnline.collect { online ->
                if (!online) {
                    wasOffline = true
                    return@collect
                }
                val reconnectedFromOffline = wasOffline
                wasOffline = false
                delay(1_500L)
                if (networkMonitor.isCurrentlyConnected()) {
                    tryAutoResumeWaitingNetworkTask(forceOnReconnect = reconnectedFromOffline)
                }
            }
        }
    }

    private suspend fun tryAutoResumeWaitingNetworkTask(forceOnReconnect: Boolean) {
        if (_isExecutionBusy.value || orchestrator.activity.value.isActive) return
        val latestSettings = runCatching { settingsRepo.settingsFlow.first() }.getOrNull() ?: return
        if (!latestSettings.autoResumeOnNetwork) return
        if (!permissionManager.areAllPermissionsGranted()) return

        val waitingTask = database.taskDao().getIncompleteTasks()
            .firstOrNull { it.currentState == "WAITING_FOR_NETWORK" } ?: return

        val ageMs = System.currentTimeMillis() - waitingTask.updatedAt
        if (!forceOnReconnect && ageMs < 10_000L) {
            return
        }

        val conv = database.conversationDao().getById(waitingTask.conversationId)
        val conn = providerRepository.getConnectionOrDefault(conv?.providerConnectionId)
        if (!providerRepository.hasValidCredentials(conn)) {
            return
        }

        // Remove trailing network error bubble from that conversation so chat resumes cleanly
        val convMsgs = database.conversationDao().getMessagesSnapshot(waitingTask.conversationId)
        val trailingError = convMsgs.lastOrNull()
        if (trailingError != null && trailingError.role == "error") {
            database.conversationDao().deleteMessageById(trailingError.id)
        }

        val effectiveLang = AppLanguage.resolveEffective(latestSettings.language)
        val strings = LocalizationRegistry.getStrings(effectiveLang)
        if (!_isUiInForeground.value && latestSettings.notifyTaskComplete) {
            AgentExecutionService.postAlertNotification(
                context = appContext,
                notificationId = AgentExecutionService.OUTCOME_ALERT_NOTIFICATION_ID,
                title = strings.backgroundAutoResumedTitle,
                body = waitingTask.title
            )
        }

        resumeTaskFromCheckpoint(
            task = waitingTask,
            settingsSnapshot = latestSettings,
            onSnackbar = {}
        )
    }

    fun latestLanguage(): AppLanguage = cachedLanguage

    fun setUiInForeground(inForeground: Boolean) {
        _isUiInForeground.value = inForeground
    }

    suspend fun refreshIncompleteTasks() {
        _incompleteRecoveryTasks.value = database.taskDao().getIncompleteTasks()
    }

    fun setCurrentAccessibilityConversationId(id: String?) {
        _currentAccessibilityConversationId.value = id
    }

    fun setCurrentAppAgentConversationId(id: String?) {
        _currentAppAgentConversationId.value = id
    }

    suspend fun createAppAgentConversation(initialTitle: String = "New App"): ConversationEntity {
        val defaultConn = providerRepository.getConnectionOrDefault(null)
        val pType = defaultConn?.providerType?.let { runCatching { ProviderType.valueOf(it) }.getOrNull() }
            ?: ProviderType.GEMINI_KEY
        val normalizedModel = CapabilityRegistry.normalizeModelId(
            pType,
            defaultConn?.defaultModelId ?: "gemini-2.5-flash"
        )
        val id = "conv_${UUID.randomUUID().toString().take(8)}"
        val conv = ConversationEntity(
            id = id,
            title = initialTitle,
            providerConnectionId = defaultConn?.id ?: ProviderRepository.DEFAULT_GEMINI_CONNECTION_ID,
            modelId = normalizedModel,
            sessionType = ConversationEntity.SESSION_TYPE_APP_AGENT
        )
        database.conversationDao().upsert(conv)
        appAgentProjectManager.syncDefaultProjectToSession(id)
        _currentAppAgentConversationId.value = id
        return conv
    }

    suspend fun createAccessibilityConversation(initialTitle: String = "Agent Screen Chat"): ConversationEntity {
        val defaultConn = providerRepository.getConnectionOrDefault(null)
        val pType = defaultConn?.providerType?.let { runCatching { ProviderType.valueOf(it) }.getOrNull() }
            ?: ProviderType.GEMINI_KEY
        val normalizedModel = CapabilityRegistry.normalizeModelId(
            pType,
            defaultConn?.defaultModelId ?: "gemini-2.5-flash"
        )
        val id = "conv_${UUID.randomUUID().toString().take(8)}"
        val conv = ConversationEntity(
            id = id,
            title = initialTitle,
            providerConnectionId = defaultConn?.id ?: ProviderRepository.DEFAULT_GEMINI_CONNECTION_ID,
            modelId = normalizedModel,
            sessionType = ConversationEntity.SESSION_TYPE_ACCESSIBILITY
        )
        database.conversationDao().upsert(conv)
        _currentAccessibilityConversationId.value = id
        return conv
    }

    suspend fun setConversationProviderAndModel(convId: String, connectionId: String, modelId: String) {
        val conv = database.conversationDao().getById(convId) ?: return
        val conn = providerRepository.getConnectionOrDefault(connectionId)
        val pType = conn?.providerType?.let { runCatching { ProviderType.valueOf(it) }.getOrNull() }
            ?: ProviderType.GEMINI_KEY
        val normalizedModel = CapabilityRegistry.normalizeModelId(pType, modelId)
        database.conversationDao().upsert(
            conv.copy(
                providerConnectionId = connectionId,
                modelId = normalizedModel,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    fun stopAccessibilityOverlayMode() {
        stopGeneration()
        AgentAccessibilityController.stopOverlayAndReturnToApp(appContext)
    }

    private fun launchManagedExecution(block: suspend () -> Unit) {
        val previousJob = activeGenerationJob
        orchestrator.forceStop()
        val mySeq = activeGenerationSeq.incrementAndGet()
        _isExecutionBusy.value = true
        val job = applicationScope.launch(start = CoroutineStart.LAZY) {
            try {
                if (previousJob?.isActive == true) {
                    withTimeoutOrNull(1_500L) {
                        previousJob.cancelAndJoin()
                    } ?: previousJob.cancel()
                }
                if (mySeq == activeGenerationSeq.get()) {
                    block()
                }
            } finally {
                if (mySeq == activeGenerationSeq.get()) {
                    activeGenerationJob = null
                    _isExecutionBusy.value = false
                    if (!orchestrator.activity.value.isActive) {
                        AgentExecutionService.stop(appContext)
                    }
                }
            }
        }
        activeGenerationJob = job
        job.start()
    }

    private fun missingCredentialsMessage(
        conn: ProviderConnectionEntity?,
        settings: AgentSettingsState
    ): String {
        val effectiveLang = AppLanguage.resolveEffective(settings.language)
        val strings = LocalizationRegistry.getStrings(effectiveLang)
        val prefix = conn?.displayName?.takeIf { it.isNotBlank() } ?: strings.providerLabel
        return "$prefix: ${strings.apiKeyRequiredToSend}"
    }

    fun submitUserMessage(
        initialConvId: String?,
        trimmedInput: String,
        attachedImages: List<ByteArray>,
        fileHints: List<String>,
        settingsSnapshot: AgentSettingsState,
        sessionType: String = ConversationEntity.SESSION_TYPE_STANDARD,
        onConversationReady: (String) -> Unit,
        onSnackbar: (String) -> Unit
    ) {
        val taskLabel = trimmedInput.take(56).ifBlank { "Agent Task" }
        launchManagedExecution {
            val latestSettings = runCatching { settingsRepo.settingsFlow.first() }.getOrDefault(settingsSnapshot)
            val defaultConn = providerRepository.getConnectionOrDefault(null)
            val existingConv = initialConvId?.let { database.conversationDao().getById(it) }
            val precheckConn = if (existingConv != null) {
                providerRepository.getConnectionOrDefault(existingConv.providerConnectionId)
            } else {
                defaultConn
            }
            if (precheckConn == null || !providerRepository.hasValidCredentials(precheckConn)) {
                onSnackbar(missingCredentialsMessage(precheckConn, latestSettings))
                return@launchManagedExecution
            }

            AgentExecutionService.start(appContext, taskLabel)

            var convId = initialConvId
            if (convId == null) {
                convId = "conv_${UUID.randomUUID().toString().take(8)}"
                val title = trimmedInput.take(42).ifBlank { "New Chat" }
                database.conversationDao().upsert(
                    ConversationEntity(
                        id = convId,
                        title = title,
                        providerConnectionId = defaultConn?.id ?: ProviderRepository.DEFAULT_GEMINI_CONNECTION_ID,
                        modelId = defaultConn?.defaultModelId ?: "gemini-2.5-flash",
                        sessionType = sessionType
                    )
                )
                onConversationReady(convId)
            }

            val conv = database.conversationDao().getById(convId)
            val conn = providerRepository.getConnectionOrDefault(conv?.providerConnectionId)
            if (conv == null || conn == null || !providerRepository.hasValidCredentials(conn)) {
                onSnackbar(missingCredentialsMessage(conn, latestSettings))
                return@launchManagedExecution
            }
            val pType = runCatching { ProviderType.valueOf(conn.providerType) }.getOrDefault(ProviderType.GEMINI_KEY)
            val modelId = CapabilityRegistry.normalizeModelId(pType, conv.modelId.ifBlank { conn.defaultModelId })
            val healedConv = if (modelId != conv.modelId) conv.copy(modelId = modelId) else conv

            val fullUserText = buildString {
                if (trimmedInput.isNotEmpty()) append(trimmedInput)
                if (fileHints.isNotEmpty()) {
                    if (isNotEmpty()) append("\n\n")
                    append("Attached references: ")
                    append(fileHints.joinToString(", "))
                }
                if (attachedImages.isNotEmpty() && isEmpty()) {
                    append("Analyze the attached image(s).")
                }
            }

            val existingMsgs = database.conversationDao().getMessagesSnapshot(convId)
            if (existingMsgs.isEmpty() && (healedConv.title == "New Chat" || healedConv.title.isBlank())) {
                database.conversationDao().upsert(
                    healedConv.copy(
                        title = trimmedInput.take(44).ifBlank { "Attachment Chat" },
                        updatedAt = System.currentTimeMillis()
                    )
                )
            } else {
                database.conversationDao().upsert(healedConv.copy(updatedAt = System.currentTimeMillis()))
            }

            database.conversationDao().upsertMessage(
                MessageEntity(
                    id = UUID.randomUUID().toString(),
                    conversationId = convId,
                    role = "user",
                    content = fullUserText
                )
            )

            if (conv.isAppAgentSession) {
                appAgentProjectManager.syncDefaultProjectToSession(convId)
            }

            executeTurnAndHandleErrors(
                convId = convId,
                userText = fullUserText,
                attachedImages = attachedImages,
                conn = conn,
                modelId = modelId,
                settings = latestSettings,
                isAccessibilityAgentMode = conv.isAccessibilitySession,
                isAppAgentMode = conv.isAppAgentSession
            )
        }
    }

    fun retryFailedMessage(
        convId: String,
        errorMessageId: String,
        settingsSnapshot: AgentSettingsState,
        onSnackbar: (String) -> Unit = {}
    ) {
        launchManagedExecution {
            val latestSettings = runCatching { settingsRepo.settingsFlow.first() }.getOrDefault(settingsSnapshot)
            val conv = database.conversationDao().getById(convId) ?: return@launchManagedExecution
            val conn = providerRepository.getConnectionOrDefault(conv.providerConnectionId)
            if (conn == null || !providerRepository.hasValidCredentials(conn)) {
                onSnackbar(missingCredentialsMessage(conn, latestSettings))
                return@launchManagedExecution
            }

            AgentExecutionService.start(appContext, "Resuming Agent Task")

            val msgs = database.conversationDao().getMessagesSnapshot(convId)
            val errIndex = msgs.indexOfFirst { it.id == errorMessageId }
            val errorMsg = msgs.getOrNull(errIndex)
            val parsedFriendly = FriendlyAgentError.fromJsonOrNull(errorMsg?.thinkingSummary)

            val checkpointTask = (parsedFriendly?.checkpointTaskId?.let { database.taskDao().getTaskById(it) })
                ?: database.taskDao().getLatestRecoverableTaskForConversation(convId)

            if (errIndex >= 0) {
                database.conversationDao().deleteMessageById(errorMessageId)
            }

            val pType = runCatching { ProviderType.valueOf(conn.providerType) }.getOrDefault(ProviderType.GEMINI_KEY)
            val modelId = CapabilityRegistry.normalizeModelId(pType, conv.modelId.ifBlank { conn.defaultModelId })

            val isAppAgentMode = conv.isAppAgentSession
            if (checkpointTask != null && (!checkpointTask.checkpointJson.isNullOrBlank() || checkpointTask.completedSteps > 0)) {
                _incompleteRecoveryTasks.value = _incompleteRecoveryTasks.value.filterNot { it.id == checkpointTask.id }
                val result = runCatching {
                    orchestrator.resumeTaskFromCheckpoint(
                        task = checkpointTask,
                        connection = conn,
                        modelId = modelId,
                        settings = latestSettings,
                        enableGoogleSearchGrounding = if (isAppAgentMode) false else latestSettings.googleSearchGroundingEnabled,
                        isAppAgentMode = isAppAgentMode
                    )
                }.getOrElse { Result.failure(it) }

                handleResultAndBackgroundNotification(
                    result = result,
                    convId = convId,
                    conn = conn,
                    modelId = modelId,
                    settings = latestSettings
                )
            } else {
                val lastUserMsg = if (errIndex >= 0) {
                    msgs.take(errIndex).lastOrNull { it.role == "user" }
                } else {
                    msgs.lastOrNull { it.role == "user" }
                } ?: return@launchManagedExecution

                executeTurnAndHandleErrors(
                    convId = convId,
                    userText = lastUserMsg.content,
                    attachedImages = emptyList(),
                    conn = conn,
                    modelId = modelId,
                    settings = latestSettings,
                    isAccessibilityAgentMode = conv.isAccessibilitySession,
                    isAppAgentMode = isAppAgentMode
                )
            }
        }
    }

    fun resumeWithProviderAndModel(
        convId: String,
        connectionId: String,
        modelId: String,
        errorMessageId: String? = null,
        settingsSnapshot: AgentSettingsState,
        onSnackbar: (String) -> Unit
    ) {
        launchManagedExecution {
            val latestSettings = runCatching { settingsRepo.settingsFlow.first() }.getOrDefault(settingsSnapshot)
            val conv = database.conversationDao().getById(convId)
            val conn = providerRepository.getConnectionOrDefault(connectionId)
            if (conv == null || conn == null || !providerRepository.hasValidCredentials(conn)) {
                onSnackbar(missingCredentialsMessage(conn, latestSettings))
                return@launchManagedExecution
            }
            val pType = runCatching { ProviderType.valueOf(conn.providerType) }.getOrDefault(ProviderType.GEMINI_KEY)
            val normalizedModel = CapabilityRegistry.normalizeModelId(pType, modelId.ifBlank { conn.defaultModelId })

            AgentExecutionService.start(appContext, "Resuming with $normalizedModel")

            database.conversationDao().upsert(
                conv.copy(
                    providerConnectionId = conn.id,
                    modelId = normalizedModel,
                    updatedAt = System.currentTimeMillis()
                )
            )

            val msgs = database.conversationDao().getMessagesSnapshot(convId)
            val errIndex = if (errorMessageId != null) msgs.indexOfFirst { it.id == errorMessageId } else -1
            val errorMsg = msgs.getOrNull(errIndex)
            val parsedFriendly = FriendlyAgentError.fromJsonOrNull(errorMsg?.thinkingSummary)
            val checkpointTask = (parsedFriendly?.checkpointTaskId?.let { database.taskDao().getTaskById(it) })
                ?: database.taskDao().getLatestRecoverableTaskForConversation(convId)

            if (errorMessageId != null && errIndex >= 0) {
                database.conversationDao().deleteMessageById(errorMessageId)
            } else if (msgs.lastOrNull()?.role == "error") {
                database.conversationDao().deleteMessageById(msgs.last().id)
            }

            val isAppAgentMode = conv.isAppAgentSession
            if (checkpointTask != null && (!checkpointTask.checkpointJson.isNullOrBlank() || checkpointTask.completedSteps > 0)) {
                _incompleteRecoveryTasks.value = _incompleteRecoveryTasks.value.filterNot { it.id == checkpointTask.id }
                val result = runCatching {
                    orchestrator.resumeTaskFromCheckpoint(
                        task = checkpointTask,
                        connection = conn,
                        modelId = normalizedModel,
                        settings = latestSettings,
                        enableGoogleSearchGrounding = if (isAppAgentMode) false else latestSettings.googleSearchGroundingEnabled,
                        isAppAgentMode = isAppAgentMode
                    )
                }.getOrElse { Result.failure(it) }

                handleResultAndBackgroundNotification(
                    result = result,
                    convId = convId,
                    conn = conn,
                    modelId = normalizedModel,
                    settings = latestSettings
                )
            } else {
                val lastUserMsg = if (errIndex >= 0) {
                    msgs.take(errIndex).lastOrNull { it.role == "user" }
                } else {
                    msgs.lastOrNull { it.role == "user" }
                } ?: return@launchManagedExecution

                executeTurnAndHandleErrors(
                    convId = convId,
                    userText = lastUserMsg.content,
                    attachedImages = emptyList(),
                    conn = conn,
                    modelId = normalizedModel,
                    settings = latestSettings,
                    isAccessibilityAgentMode = conv.isAccessibilitySession,
                    isAppAgentMode = isAppAgentMode
                )
            }
        }
    }

    fun resumeTaskFromCheckpoint(
        task: TaskEntity,
        settingsSnapshot: AgentSettingsState,
        onSnackbar: (String) -> Unit
    ) {
        launchManagedExecution {
            val latestSettings = runCatching { settingsRepo.settingsFlow.first() }.getOrDefault(settingsSnapshot)
            val conv = database.conversationDao().getById(task.conversationId)
            val conn = providerRepository.getConnectionOrDefault(conv?.providerConnectionId)
            if (conn == null || !providerRepository.hasValidCredentials(conn)) {
                onSnackbar(missingCredentialsMessage(conn, latestSettings))
                return@launchManagedExecution
            }
            AgentExecutionService.start(appContext, task.title)
            _incompleteRecoveryTasks.value = _incompleteRecoveryTasks.value.filterNot { it.id == task.id }

            val pType = runCatching { ProviderType.valueOf(conn.providerType) }.getOrDefault(ProviderType.GEMINI_KEY)
            val modelId = CapabilityRegistry.normalizeModelId(
                pType,
                conv?.modelId?.ifBlank { conn.defaultModelId } ?: conn.defaultModelId
            )

            val isAppAgentMode = conv?.isAppAgentSession == true
            val result = runCatching {
                orchestrator.resumeTaskFromCheckpoint(
                    task = task,
                    connection = conn,
                    modelId = modelId,
                    settings = latestSettings,
                    enableGoogleSearchGrounding = if (isAppAgentMode) false else latestSettings.googleSearchGroundingEnabled,
                    isAppAgentMode = isAppAgentMode
                )
            }.getOrElse { Result.failure(it) }

            handleResultAndBackgroundNotification(
                result = result,
                convId = task.conversationId,
                conn = conn,
                modelId = modelId,
                settings = latestSettings
            )
        }
    }

    private suspend fun executeTurnAndHandleErrors(
        convId: String,
        userText: String,
        attachedImages: List<ByteArray>,
        conn: ProviderConnectionEntity,
        modelId: String,
        settings: AgentSettingsState,
        isAccessibilityAgentMode: Boolean = false,
        isAppAgentMode: Boolean = false
    ) {
        val result = runCatching {
            orchestrator.runAgentTurn(
                conversationId = convId,
                userText = userText,
                attachedImages = attachedImages,
                connection = conn,
                modelId = modelId,
                settings = settings,
                enableGoogleSearchGrounding = if (isAppAgentMode) false else settings.googleSearchGroundingEnabled,
                isAccessibilityAgentMode = isAccessibilityAgentMode,
                isAppAgentMode = isAppAgentMode
            )
        }.getOrElse { Result.failure(it) }

        handleResultAndBackgroundNotification(
            result = result,
            convId = convId,
            conn = conn,
            modelId = modelId,
            settings = settings
        )
    }

    private suspend fun handleResultAndBackgroundNotification(
        result: Result<MessageEntity>,
        convId: String,
        conn: ProviderConnectionEntity,
        modelId: String,
        settings: AgentSettingsState
    ) {
        val effectiveLang = AppLanguage.resolveEffective(settings.language)
        val strings = LocalizationRegistry.getStrings(effectiveLang)

        result.onSuccess { assistantMsg ->
            if (!_isUiInForeground.value && settings.notifyTaskComplete) {
                AgentExecutionService.postAlertNotification(
                    context = appContext,
                    notificationId = AgentExecutionService.OUTCOME_ALERT_NOTIFICATION_ID,
                    title = strings.backgroundTaskCompletedTitle,
                    body = assistantMsg.content.take(240)
                )
            }
        }

        result.onFailure { err ->
            if (err !is CancellationException) {
                val failureEx = err as? AgentFailureException
                val fallbackTask = if (failureEx?.taskId == null) {
                    database.taskDao().getLatestRecoverableTaskForConversation(convId)
                } else null
                val cpTaskId = failureEx?.taskId ?: fallbackTask?.id
                val cpSteps = if (failureEx != null) failureEx.stepCount else (fallbackTask?.completedSteps ?: 0)

                val friendly = AgentErrorMapper.classifyThrowable(
                    throwable = err,
                    rawMessage = err.localizedMessage,
                    strings = strings,
                    isRtl = effectiveLang.isRtl,
                    checkpointTaskId = cpTaskId,
                    checkpointStepCount = cpSteps
                )
                database.conversationDao().upsertMessage(
                    MessageEntity(
                        id = UUID.randomUUID().toString(),
                        conversationId = convId,
                        role = "error",
                        content = friendly.message,
                        thinkingSummary = friendly.toJsonString(),
                        providerId = conn.providerType,
                        modelId = modelId
                    )
                )
                _incompleteRecoveryTasks.value = database.taskDao().getIncompleteTasks()
                if (!_isUiInForeground.value && settings.notifyTaskFailed) {
                    val alertTitle = when (friendly.category) {
                        AgentErrorCategory.NETWORK_OFFLINE,
                        AgentErrorCategory.TIMEOUT -> if (settings.autoResumeOnNetwork) {
                            strings.backgroundWaitingNetworkTitle
                        } else {
                            strings.backgroundTaskFailedTitle
                        }
                        AgentErrorCategory.RATE_LIMITED,
                        AgentErrorCategory.AUTH_FAILED,
                        AgentErrorCategory.MODEL_UNAVAILABLE -> strings.backgroundWaitingQuotaTitle
                        else -> strings.backgroundTaskFailedTitle
                    }
                    AgentExecutionService.postAlertNotification(
                        context = appContext,
                        notificationId = AgentExecutionService.OUTCOME_ALERT_NOTIFICATION_ID,
                        title = alertTitle,
                        body = friendly.message.take(240)
                    )
                }
            }
        }
    }

    fun stopGeneration(preserveUserPause: Boolean = false) {
        activeGenerationSeq.incrementAndGet()
        val stoppedTaskId = orchestrator.forceStop(preservePause = preserveUserPause)
        activeGenerationJob?.cancel()
        activeGenerationJob = null
        _isExecutionBusy.value = false
        AgentExecutionService.stop(appContext)
        if (!stoppedTaskId.isNullOrBlank()) {
            val stoppableStates = buildSet {
                add("CREATED")
                add("ANALYZING")
                add("DISCOVERING")
                add("PLANNING")
                add("EXECUTING")
                add("VERIFYING")
                add("RETRYING")
                add("WAITING_FOR_PERMISSION")
                add("WAITING_FOR_APPROVAL")
                add("WAITING_FOR_NETWORK")
                add("WAITING_FOR_QUOTA")
                add("PREPARING_RESPONSE")
                if (!preserveUserPause) {
                    add("WAITING_FOR_USER")
                }
            }
            applicationScope.launch(NonCancellable) {
                runCatching {
                    val task = database.taskDao().getTaskById(stoppedTaskId)
                    if (task != null && task.currentState in stoppableStates) {
                        database.taskDao().upsertTask(
                            task.copy(
                                currentState = "CANCELLED",
                                currentStageLabel = "Stopped by user",
                                isCancelled = true,
                                updatedAt = System.currentTimeMillis()
                            )
                        )
                    }
                    refreshIncompleteTasks()
                }
            }
        }
    }

    fun pauseTask(taskId: String) {
        applicationScope.launch {
            val task = database.taskDao().getTaskById(taskId) ?: return@launch
            database.taskDao().upsertTask(
                task.copy(
                    currentState = "WAITING_FOR_USER",
                    currentStageLabel = "Paused by user",
                    isCancelled = false,
                    updatedAt = System.currentTimeMillis()
                )
            )
            if (orchestrator.activity.value.activeTaskId == taskId) {
                stopGeneration(preserveUserPause = true)
            }
            _incompleteRecoveryTasks.value = database.taskDao().getIncompleteTasks()
        }
    }

    fun cancelTask(taskId: String) {
        applicationScope.launch {
            val task = database.taskDao().getTaskById(taskId) ?: return@launch
            database.taskDao().upsertTask(
                task.copy(currentState = "CANCELLED", isCancelled = true, updatedAt = System.currentTimeMillis())
            )
            _incompleteRecoveryTasks.value = _incompleteRecoveryTasks.value.filterNot { it.id == taskId }
            if (orchestrator.activity.value.activeTaskId == taskId) {
                stopGeneration()
            }
        }
    }

    fun dismissRecoveryBanner() {
        applicationScope.launch {
            _incompleteRecoveryTasks.value.forEach { t ->
                database.taskDao().upsertTask(
                    t.copy(currentState = "PARTIALLY_COMPLETED", updatedAt = System.currentTimeMillis())
                )
            }
            _incompleteRecoveryTasks.value = emptyList()
        }
    }

    companion object {
        @Volatile
        private var instance: AgentAppContainer? = null

        fun getInstance(context: Context): AgentAppContainer {
            return instance ?: synchronized(this) {
                instance ?: AgentAppContainer(context.applicationContext).also { instance = it }
            }
        }
    }
}
