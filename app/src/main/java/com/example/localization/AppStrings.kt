package com.example.localization

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.text.BidiFormatter
import androidx.core.text.TextDirectionHeuristicsCompat

data class AppCoreStrings(
    val appName: String,
    val developerAttribution: String,
    val navChat: String,
    val navTasks: String,
    val navTools: String,
    val navMemory: String,
    val navSettings: String,
    val newChat: String,
    val chatHistory: String,
    val searchChats: String,
    val renameChat: String,
    val deleteChat: String,
    val archiveChat: String,
    val unarchiveChat: String,
    val showArchived: String,
    val exportChat: String,
    val inputPlaceholder: String,
    val send: String,
    val stop: String,
    val attachFile: String,
    val attachFolder: String,
    val attachImage: String,
    val welcomeTitle: String,
    val welcomeSubtitle: String,
    val quickPromptFiles: String,
    val quickPromptWeb: String,
    val quickPromptAudio: String,
    val quickPromptDevice: String,
    val providerLabel: String,
    val modelLabel: String,
    val selectProviderModel: String,
    val noChatsYet: String,
    val activeProviderReady: String,
    val providerNotConfigured: String,
    val agentActivityTitle: String,
    val stageAnalyzing: String,
    val stageDiscovering: String,
    val stagePlanning: String,
    val stageSelectingTool: String,
    val stageExecutingTool: String,
    val stageWaitingApproval: String,
    val stageReceivingResult: String,
    val stageVerifying: String,
    val stagePreparingResponse: String,
    val elapsedLabel: String,
    val showDetails: String,
    val hideDetails: String,
    val toolStatusPending: String,
    val toolStatusRunning: String,
    val toolStatusWaitingApproval: String,
    val toolStatusCompleted: String,
    val toolStatusFailed: String,
    val toolStatusVerifying: String,
    val toolStatusCancelled: String,
    val verificationVerified: String,
    val verificationWarnings: String,
    val verificationNotVerified: String,
    val verificationFailed: String
)

data class AppToolApprovalStrings(
    val approvalTitle: String,
    val approvalOperation: String,
    val approvalTarget: String,
    val approvalPath: String,
    val approvalChangeType: String,
    val approvalRiskLevel: String,
    val approvalConsequence: String,
    val approvalDestructiveWarning: String,
    val approve: String,
    val cancel: String,
    val viewDetails: String,
    val inputsLabel: String,
    val outputsLabel: String,
    val evidenceLabel: String,
    val tasksTitle: String,
    val activeTasks: String,
    val completedTasks: String,
    val noTasksYet: String,
    val pauseTask: String,
    val resumeTask: String,
    val cancelTask: String,
    val retryTask: String,
    val planSteps: String,
    val auditLogTitle: String,
    val incompleteTasksBanner: String,
    val toolsTitle: String,
    val searchTools: String,
    val allCategories: String,
    val grantedFolders: String,
    val grantFolderAccess: String,
    val noFoldersGranted: String,
    val fullStorageEnabledStatus: String,
    val manageStorageAccess: String,
    val runToolTest: String,
    val webSessionViewer: String,
    val audioMusicStudio: String,
    val ttsPromptHint: String,
    val generateSpeech: String,
    val musicPromptHint: String,
    val generateMusic: String,
    val playAudio: String,
    val stopAudio: String,
    val memoryTitle: String,
    val shortTermMemory: String,
    val longTermMemory: String,
    val operationalMemory: String,
    val searchMemory: String,
    val addMemory: String,
    val memoryKeyHint: String,
    val memoryValueHint: String,
    val clearMemory: String,
    val noMemoryItems: String
)

data class AppSettingsStrings(
    val settingsTitle: String,
    val settingsGeneral: String,
    val settingsAiProviders: String,
    val settingsTokenContext: String,
    val settingsAgentBehavior: String,
    val settingsPermissionsSecurity: String,
    val settingsMemory: String,
    val settingsTools: String,
    val settingsWebResearch: String,
    val settingsNotifications: String,
    val settingsAbout: String,
    val appLanguage: String,
    val systemDefault: String,
    val themeMode: String,
    val themeSystem: String,
    val themeLight: String,
    val themeDark: String,
    val fontSize: String,
    val fontSmall: String,
    val fontMedium: String,
    val fontLarge: String,
    val enableAnimations: String,
    val addProviderConnection: String,
    val connectionName: String,
    val apiKeyLabel: String,
    val baseUrlLabel: String,
    val defaultModelLabel: String,
    val testConnection: String,
    val refreshModels: String,
    val setDefaultProvider: String,
    val deleteConnection: String,
    val save: String,
    val edit: String,
    val delete: String,
    val close: String,
    val copy: String,
    val copied: String,
    val maxInputTokens: String,
    val maxOutputTokens: String,
    val contextWindowLabel: String,
    val minAllowedPrefix: String,
    val tokenLimitError: String,
    val autoSummarize: String,
    val usageLedgerTitle: String,
    val estimatedBadge: String,
    val realUsageBadge: String,
    val inputTokensLabel: String,
    val outputTokensLabel: String,
    val totalTokensLabel: String,
    val approvalModeLabel: String,
    val approvalAskEveryTime: String,
    val approvalTrustedOps: String,
    val approvalCustomPolicy: String,
    val maxStepsPerTask: String,
    val maxRetriesLabel: String,
    val parallelExecutionLabel: String,
    val memoryEnabledLabel: String,
    val webResearchEnabled: String,
    val searchEngineLabel: String,
    val maxSearchResults: String,
    val clearResearchCache: String
)

data class AppOnboardingAboutStrings(
    val onboardingTitle: String,
    val onboardingSubtitle: String,
    val capabilityReadiness: String,
    val essentialPermissions: String,
    val optionalPermissions: String,
    val getStarted: String,
    val grantPermission: String,
    val permissionGranted: String,
    val permissionNotGranted: String,
    val versionLabel: String,
    val buildLabel: String,
    val packageIdLabel: String,
    val openSourceTitle: String,
    val architectureNote: String,
    val mandatoryPermissionsTitle: String = "Required Permissions",
    val allPermissionsRequiredBanner: String = "All permissions are required before using the agent. Grant every capability below to unlock access.",
    val allPermissionsRequiredWarning: String = "Please grant every required permission before continuing.",
    val grantAllPermissions: String = "Grant All Runtime Permissions",
    val openAppSettings: String = "Open App Settings",
    val permissionsProgressLabel: String = "Permissions granted"
)

data class AppRuntimeStatusStrings(
    val retryAction: String = "Retry",
    val openSettingsAction: String = "Settings",
    val technicalDetailsLabel: String = "Technical details",
    val errorTitleNetwork: String = "Connection Issue",
    val errorTitleTimeout: String = "Request Timed Out",
    val errorTitleAuth: String = "Authentication Failed",
    val errorTitleQuota: String = "Rate Limit Reached",
    val errorTitleModel: String = "Model Unavailable",
    val errorTitleProtocol: String = "Invalid Request Format",
    val errorTitlePermission: String = "Permission Required",
    val errorTitleServer: String = "Service Temporarily Unavailable",
    val errorTitleGeneric: String = "Something Went Wrong",
    val jumpToBottom: String = "Latest",
    val memoryCurrentChatFilter: String = "This Chat",
    val memoryAllChatsFilter: String = "All Chats",
    val memoryGlobalLongTermNote: String = "Global Long-Term Memory is remembered by the AI across all conversations.",
    val memoryPerChatShortTermNote: String = "Short-Term Memory stays isolated to each individual chat.",
    val webSearchGrounding: String = "Search",
    val googleSearchGroundingTitle: String = "Live Web Search (Google Grounding)",
    val googleSearchGroundingDesc: String = "Enabled by default on supported Gemini models for real-time web answers and citations alongside all local device and file tools.",
    val terminalConsoleTitle: String = "Terminal",
    val terminalPlaceholder: String = "Command (e.g. curl -L -o ~/file.json https://... or ls -la)",
    val runCommand: String = "Run",
    val resetSession: String = "Reset",
    val saveTerminalLog: String = "Save Log",
    val terminalLogSaved: String = "Terminal log saved",
    val previousCommand: String = "Previous command",
    val nextCommand: String = "Next command",
    val terminalSuggestions: String = "Suggestions",
    val checkpointSavedPrefix: String = "Checkpoint at step",
    val backgroundServiceRunning: String = "Running in background — safe to switch apps",
    val backgroundTaskCompletedTitle: String = "Agent task completed",
    val backgroundTaskFailedTitle: String = "Agent task stopped with an error",
    val backgroundApprovalNeededTitle: String = "Agent needs your approval",
    val codingProjectsTitle: String = "Projects",
    val codingProjectsRootLabel: String = "Projects storage folder",
    val noCodingProjectsYet: String = "No coding projects yet. Ask the agent to build any app, script, or web project and it will be created here.",
    val exportProjectZip: String = "Export ZIP",
    val projectFilesCountSuffix: String = "files",
    val projectTreePreviewTitle: String = "Project Structure",
    val selectText: String = "Select Text",
    val share: String = "Share",
    val selectTextHint: String = "Long-press on any words to select and copy the exact part you want."
)

data class AppResilienceProviderStrings(
    val stageWaitingRetryBackoff: String = "Retrying after temporary issue",
    val stageWaitingNetwork: String = "Waiting for internet connection",
    val stageWaitingQuota: String = "Paused due to quota or API key limit",
    val resumeFromCheckpointAction: String = "Resume Checkpoint",
    val switchModelOrKeyAction: String = "Switch Model / Key",
    val autoResumeWaitingBanner: String = "Waiting for internet — will auto-resume from saved checkpoint",
    val waitingForQuotaBanner: String = "Paused on quota or key limit — switch model/key or resume",
    val offlineStatusBadge: String = "Offline",
    val fallbackModelLabel: String = "Fallback Model (Auto-failover)",
    val autoResumeNetworkSetting: String = "Auto-resume paused tasks when internet returns",
    val autoFailoverModelSetting: String = "Auto-failover to fallback model on quota or 5xx",
    val backgroundWaitingNetworkTitle: String = "Paused offline — will auto-resume when connected",
    val backgroundWaitingQuotaTitle: String = "Paused on quota / key limit",
    val backgroundAutoResumedTitle: String = "Internet restored — task resumed automatically",
    val apiKeyRequiredToSend: String = "Please enter your API key first.",
    val activeTaskInAnotherChat: String = "Task running in another chat",
    val openActiveChat: String = "Open",
    val editProviderConnection: String = "Edit Provider Connection",
    val customProtocolLabel: String = "API Protocol Format",
    val endpointPathLabel: String = "Endpoint Path",
    val apiKeyOptionalLabel: String = "API Key (Optional, Encrypted in Keystore)",
    val optionalBadge: String = "Optional",
    val customBaseUrlRequiredError: String = "Please enter a valid Base URL (https:// or http://).",
    val modelIdRequiredError: String = "Please enter a default model ID.",
    val geminiApiKeyHint: String = "Enter your Google AI Studio Gemini API key",
    val settingsSearchHint: String = "Search settings...",
    val settingsGroupCore: String = "AI & Intelligence",
    val settingsGroupSystem: String = "Capabilities & Access",
    val settingsGroupPersonalization: String = "Personalization & App",
    val settingsAppearanceTitle: String = "Appearance & Language",
    val settingsNotificationsTaskComplete: String = "Task Completed",
    val settingsNotificationsTaskFailed: String = "Task Failed",
    val settingsNotificationsApproval: String = "Approval Needed",
    val settingsFontPreviewSample: String = "Preview: Your autonomous agent is ready to plan and run tools.",
    val settingsActiveEngineLabel: String = "Active AI Engine",
    val settingsManageProvidersAction: String = "Manage",
    val settingsTapToSelect: String = "Tap to choose",
    val approvalAskEveryTimeDesc: String = "Prompt confirmation before file writes or network actions",
    val approvalTrustedOpsDesc: String = "Auto-approve read-only checks; ask before modifications",
    val approvalCustomPolicyDesc: String = "Follow custom per-tool trust configuration",
    val chatProvidersSectionTitle: String = "Chat & Agent LLM Providers",
    val imageServicesSectionTitle: String = "Image Generation Services & Keys",
    val imageServicesOnlyNote: String = "Keys and endpoints added here are exclusively for the Image Generation tool and never appear in chat model selectors.",
    val addImageService: String = "Add Image Service",
    val editImageService: String = "Edit Image Service",
    val imageFallbackActiveTitle: String = "Pollinations.ai (Free • No Key)",
    val imageFallbackActiveDesc: String = "Automatically active when no custom image key is set. Keyless and ready to use.",
    val imageServiceTypeLabel: String = "Image Service Type",
    val toolsExecutedSummaryFormat: String = "{count} tools executed",
    val toolsSingleExecutedLabel: String = "1 tool executed",
    val toolsFailedCountSuffix: String = "{count} failed",
    val maxStepsPerTaskDesc: String = "Ceiling per stage (5–32). AI may finish in fewer steps and is notified if exceeded.",
    val maxRetriesDesc: String = "Automatic retry attempts on temporary errors or failures (3–10).",
    val taskLimitReachedNote: String = "Stage task limit ({limit}) reached — ask to continue or adjust in Settings.",
    val customTrustedToolsTitle: String = "Custom Policy Trusted Tools",
    val customTrustedToolsDesc: String = "Read-only tools are always auto-allowed. Destructive tools always require approval. Toggle trust below for Low, Medium, or High risk tools.",
    val trustedBadge: String = "Trusted",
    val askEveryTimeBadge: String = "Ask",
    val tokenHeavyWorkloadAdvisoryTitle: String = "Heavy Tasks & Coding Projects",
    val tokenHeavyWorkloadAdvisoryDesc: String = "For coding projects, multi-step tools, or thinking/reasoning models, increase Max Output Tokens (e.g., 16,384–32,768) and Max Input Tokens. Low limits can cut off thinking or code mid-generation.",
    val agentBehaviorHeavyAdvisoryTitle: String = "Recommended for Coding & Heavy Workloads",
    val agentBehaviorHeavyAdvisoryDesc: String = "If you use the agent for coding projects or large multi-step tasks, increase Max Steps Per Task (e.g., 20–32) and also raise Max Output Tokens in Token & Context settings.",
    val quickTokenPresetsLabel: String = "Quick output token presets",
    val stageThinkingPrefix: String = "Thinking"
)

data class AppAgentScreenStrings(
    val navAgent: String = "Agent",
    val agentScreenTitle: String = "Agent Screen",
    val agentScreenSubtitle: String = "Control apps on screen with the AI Agent cursor and floating mini-chat",
    val agentStartButton: String = "Start",
    val agentPreparingLabel: String = "Preparing...",
    val agentActiveStopLabel: String = "Stop",
    val agentPermissionStatusReady: String = "Accessibility Service Ready",
    val agentPermissionStatusMissing: String = "Accessibility Permission Not Enabled (Optional)",
    val agentOverlayRunningBadge: String = "Floating Mini-Chat Active",
    val agentHowItWorksTitle: String = "How Agent Screen Works",
    val agentHowItWorksDesc: String = "Reads on-screen UI elements (UI Tree), moves the animated AI Agent cursor to tap, type, or scroll, and gives the floating mini-chat full access to all standard tools. Minimizes automatically while acting on screen.",
    val agentPrivacyNoteTitle: String = "Optional Access & Privacy",
    val agentPrivacyNoteDesc: String = "Accessibility is completely optional and never blocks normal chats. Password fields are always masked and excluded. Tap Stop anytime to end overlay mode and return to the app.",
    val agentGuideTitle: String = "Enable Screen Control Permission",
    val agentGuideBody: String = "To let AI Agent read screen UI elements and tap/scroll for you, enable \"My Personal Agent • Screen Control\" in Android Accessibility Settings.\n\nAndroid 13–16 tip (if installed via APK): if the toggle is greyed out, first tap \"App Info\" below, open the top-right 3-dot menu, tap \"Allow restricted settings\", then return to Accessibility Settings.",
    val agentOpenAccessibilitySettings: String = "Go to Settings",
    val agentOpenAppInfo: String = "App Info (Unlock)",
    val agentMiniChatTitle: String = "AI Agent",
    val agentMiniChatNewChat: String = "New Chat",
    val agentMiniChatStopMode: String = "Stop",
    val agentMiniChatMinimize: String = "Minimize",
    val agentMiniChatEmptyTitle: String = "AI Agent Ready on Screen",
    val agentMiniChatEmptyDesc: String = "Switch to any app or ask AI Agent right here to navigate, tap, type, scroll, or run any tool.",
    val agentMiniChatPlaceholder: String = "Tell AI Agent what to do...",
    val agentRunningPillWorking: String = "AI Agent active...",
    val agentRunningPillTapExpand: String = "AI Agent Ready • Open",
    val agentAccessibilityChatBadge: String = "Accessibility",
    val agentChatLockedTitle: String = "Accessibility Agent Chat",
    val agentChatLockedMessage: String = "Accessibility chats cannot be opened inside standard Chat. Activate Agent Screen to open and continue them in the floating mini-chat.",
    val agentGoToAgentScreen: String = "Open Agent Screen",
    val agentActiveChatsCountFormat: String = "{count} Accessibility chats",
    val agentCursorThinking: String = "Thinking...",
    val agentCursorInspecting: String = "Reading screen...",
    val agentCursorClick: String = "Click",
    val agentCursorType: String = "Typing...",
    val agentCursorScroll: String = "Scrolling...",
    val agentCursorHold: String = "Hold",
    val agentCursorSwipe: String = "Swiping..."
)

data class AppBuilderStrings(
    val navAppAgent: String = "App Studio",
    val appBuilderTitle: String = "App Agent Studio",
    val appBuilderSubtitle: String = "Autonomous Java & XML Android App Builder",
    val appBuilderNewChat: String = "New App Session",
    val appBuilderHistory: String = "App Sessions",
    val appBuilderEmptyTitle: String = "Build Real Android Apps On-Device",
    val appBuilderEmptyDesc: String = "Describe the Android app you want in Java & XML. App Agent plans the architecture, writes source files, resolves Maven dependencies, and compiles a real installable APK using its own isolated toolchain.",
    val appBuilderPlaceholder: String = "Describe the Android app to build or update...",
    val appBuilderQuickPrompt1: String = "Build a sleek scientific & standard calculator app called Epsilon with history",
    val appBuilderQuickPrompt2: String = "Create a Material notes & checklist app with search and local JSON persistence",
    val appBuilderQuickPrompt3: String = "Build a Pomodoro focus timer & habit tracker with custom themes and statistics",
    val appBuilderTokenNoticeTitle: String = "Isolated Studio Token Notice",
    val appBuilderTokenNoticeBody: String = "App Agent uses its own separate limits (default 32,768 input/output tokens and up to 150 steps) to generate full multi-file Java/XML Android projects cleanly. Normal Chat limits are unaffected. You can customize App Agent limits anytime in Settings → App Agent Studio.",
    val appBuilderTokenNoticeAcknowledge: String = "Got it, Start Building",
    val appBuilderNoProject: String = "No Active Project",
    val appBuilderCreateProject: String = "Create / Open Project",
    val appBuilderSwitchProject: String = "Projects",
    val appBuilderProjectConfig: String = "Project Config",
    val appBuilderProjectName: String = "Project Folder Name",
    val appBuilderPackageName: String = "Package Name",
    val appBuilderAppName: String = "App Display Name",
    val appBuilderJavaVersion: String = "Java Target",
    val appBuilderBuildVariant: String = "Build Variant",
    val appBuilderMinSdk: String = "Min SDK",
    val appBuilderTargetSdk: String = "Target SDK",
    val appBuilderDebug: String = "Debug",
    val appBuilderRelease: String = "Release",
    val appBuilderViewBinding: String = "ViewBinding",
    val appBuilderBuildAction: String = "Build APK",
    val appBuilderCancelBuild: String = "Cancel Build",
    val appBuilderInstallApk: String = "Install APK",
    val appBuilderOpenApp: String = "Open App",
    val appBuilderConsoleTitle: String = "Build Console",
    val appBuilderTabLogs: String = "Logs",
    val appBuilderTabSteps: String = "Steps",
    val appBuilderTabProblems: String = "Problems",
    val appBuilderTabApk: String = "APK",
    val appBuilderNoLogs: String = "No build output yet. Ask App Agent to build or tap Build APK.",
    val appBuilderNoProblems: String = "No compiler errors or warnings.",
    val appBuilderNoApkYet: String = "No compiled APK yet for this project.",
    val appBuilderBuilding: String = "Building APK...",
    val appBuilderBuildSucceeded: String = "APK build succeeded",
    val appBuilderBuildFailed: String = "APK build failed",
    val appBuilderInstallFirstHint: String = "App is not installed yet. Tap Install APK first.",
    val appBuilderApkSizeLabel: String = "APK Size",
    val appBuilderVerifyStatusLabel: String = "Last Verification",
    val appBuilderBuildNowPrompt: String = "Run real APK build for the active project now",
    val settingsAppAgentTitle: String = "App Agent Studio",
    val settingsAppAgentSubtitle: String = "Isolated Java/XML build engine, limits & SDK defaults",
    val appBuilderExecutionLimitsTitle: String = "Execution & Auto-Fix Limits",
    val appBuilderMaxStepsLabel: String = "Max Agent Steps per Task",
    val appBuilderMaxRetriesLabel: String = "Max Model Retries",
    val appBuilderMaxFixAttemptsLabel: String = "Max Build Auto-Fix Attempts",
    val appBuilderTimeoutSecLabel: String = "Build / Tool Timeout (seconds)",
    val appBuilderTokenLimitsTitle: String = "Dedicated App Agent Token Limits",
    val appBuilderDefaultBuildConfigTitle: String = "Default Android Build Config",
    val appBuilderTogglesTitle: String = "Studio Automation & Tools",
    val appBuilderAutoBuildAfterEdit: String = "Auto-build APK after project edits",
    val appBuilderAutoInstallAfterBuild: String = "Auto-prompt install on clean build",
    val appBuilderAllowTerminal: String = "Allow Terminal tool in App Agent",
    val appBuilderAllowWebSearch: String = "Allow Web Search for docs & dependencies",
    val appBuilderResetTokenNotice: String = "Show Token Notice on next visit",
    val appBuilderBuildCancelled: String = "Build cancelled",
    val appBuilderRepositories: String = "Repositories",
    val appBuilderManageRepos: String = "Maven Repositories",
    val appBuilderAddRepo: String = "Add Repository",
    val appBuilderEditRepo: String = "Edit Repository",
    val appBuilderRepoName: String = "Repository Name",
    val appBuilderRepoUrl: String = "Repository URL (https://...)",
    val appBuilderRepoPriority: String = "Priority (smaller = first)",
    val appBuilderResetDefaultRepos: String = "Reset Defaults",
    val appBuilderNoReposConfigured: String = "No repositories configured. Add a custom repository or reset defaults.",
    val appBuilderMoveUp: String = "Move Up",
    val appBuilderMoveDown: String = "Move Down",
    val appBuilderIconCatalog: String = "Icons",
    val appBuilderBrowseIcons: String = "Local Icon Repository",
    val appBuilderSearchIcons: String = "Search icons...",
    val appBuilderAllCategories: String = "All",
    val appBuilderAddIcon: String = "Add to Drawables",
    val appBuilderCustomIconName: String = "Custom Drawable Name (optional)",
    val appBuilderIconTintHex: String = "Tint Hex Color (optional, e.g. #212121)",
    val appBuilderIconAddedFormat: String = "Added {xml} ({java})"
)

/**
 * Grouped string container keeping constructor and copy() parameter counts safely under
 * the 255-register Dalvik/ART bytecode limit while preserving flat property accessors.
 */
data class AppStrings(
    val core: AppCoreStrings,
    val toolsApproval: AppToolApprovalStrings,
    val settings: AppSettingsStrings,
    val onboardingAbout: AppOnboardingAboutStrings,
    val runtime: AppRuntimeStatusStrings = AppRuntimeStatusStrings(),
    val resilienceProvider: AppResilienceProviderStrings = AppResilienceProviderStrings(),
    val agentScreen: AppAgentScreenStrings = AppAgentScreenStrings(),
    val appBuilder: AppBuilderStrings = AppBuilderStrings()
) {
    val appName: String get() = core.appName
    val developerAttribution: String get() = core.developerAttribution
    val navChat: String get() = core.navChat
    val navTasks: String get() = core.navTasks
    val navTools: String get() = core.navTools
    val navMemory: String get() = core.navMemory
    val navSettings: String get() = core.navSettings
    val newChat: String get() = core.newChat
    val chatHistory: String get() = core.chatHistory
    val searchChats: String get() = core.searchChats
    val renameChat: String get() = core.renameChat
    val deleteChat: String get() = core.deleteChat
    val archiveChat: String get() = core.archiveChat
    val unarchiveChat: String get() = core.unarchiveChat
    val showArchived: String get() = core.showArchived
    val exportChat: String get() = core.exportChat
    val inputPlaceholder: String get() = core.inputPlaceholder
    val send: String get() = core.send
    val stop: String get() = core.stop
    val attachFile: String get() = core.attachFile
    val attachFolder: String get() = core.attachFolder
    val attachImage: String get() = core.attachImage
    val welcomeTitle: String get() = core.welcomeTitle
    val welcomeSubtitle: String get() = core.welcomeSubtitle
    val quickPromptFiles: String get() = core.quickPromptFiles
    val quickPromptWeb: String get() = core.quickPromptWeb
    val quickPromptAudio: String get() = core.quickPromptAudio
    val quickPromptDevice: String get() = core.quickPromptDevice
    val providerLabel: String get() = core.providerLabel
    val modelLabel: String get() = core.modelLabel
    val selectProviderModel: String get() = core.selectProviderModel
    val noChatsYet: String get() = core.noChatsYet
    val activeProviderReady: String get() = core.activeProviderReady
    val providerNotConfigured: String get() = core.providerNotConfigured
    val agentActivityTitle: String get() = core.agentActivityTitle
    val stageAnalyzing: String get() = core.stageAnalyzing
    val stageDiscovering: String get() = core.stageDiscovering
    val stagePlanning: String get() = core.stagePlanning
    val stageSelectingTool: String get() = core.stageSelectingTool
    val stageExecutingTool: String get() = core.stageExecutingTool
    val stageWaitingApproval: String get() = core.stageWaitingApproval
    val stageReceivingResult: String get() = core.stageReceivingResult
    val stageVerifying: String get() = core.stageVerifying
    val stagePreparingResponse: String get() = core.stagePreparingResponse
    val elapsedLabel: String get() = core.elapsedLabel
    val showDetails: String get() = core.showDetails
    val hideDetails: String get() = core.hideDetails
    val toolStatusPending: String get() = core.toolStatusPending
    val toolStatusRunning: String get() = core.toolStatusRunning
    val toolStatusWaitingApproval: String get() = core.toolStatusWaitingApproval
    val toolStatusCompleted: String get() = core.toolStatusCompleted
    val toolStatusFailed: String get() = core.toolStatusFailed
    val toolStatusVerifying: String get() = core.toolStatusVerifying
    val toolStatusCancelled: String get() = core.toolStatusCancelled
    val verificationVerified: String get() = core.verificationVerified
    val verificationWarnings: String get() = core.verificationWarnings
    val verificationNotVerified: String get() = core.verificationNotVerified
    val verificationFailed: String get() = core.verificationFailed

    val approvalTitle: String get() = toolsApproval.approvalTitle
    val approvalOperation: String get() = toolsApproval.approvalOperation
    val approvalTarget: String get() = toolsApproval.approvalTarget
    val approvalPath: String get() = toolsApproval.approvalPath
    val approvalChangeType: String get() = toolsApproval.approvalChangeType
    val approvalRiskLevel: String get() = toolsApproval.approvalRiskLevel
    val approvalConsequence: String get() = toolsApproval.approvalConsequence
    val approvalDestructiveWarning: String get() = toolsApproval.approvalDestructiveWarning
    val approve: String get() = toolsApproval.approve
    val cancel: String get() = toolsApproval.cancel
    val viewDetails: String get() = toolsApproval.viewDetails
    val inputsLabel: String get() = toolsApproval.inputsLabel
    val outputsLabel: String get() = toolsApproval.outputsLabel
    val evidenceLabel: String get() = toolsApproval.evidenceLabel
    val tasksTitle: String get() = toolsApproval.tasksTitle
    val activeTasks: String get() = toolsApproval.activeTasks
    val completedTasks: String get() = toolsApproval.completedTasks
    val noTasksYet: String get() = toolsApproval.noTasksYet
    val pauseTask: String get() = toolsApproval.pauseTask
    val resumeTask: String get() = toolsApproval.resumeTask
    val cancelTask: String get() = toolsApproval.cancelTask
    val retryTask: String get() = toolsApproval.retryTask
    val planSteps: String get() = toolsApproval.planSteps
    val auditLogTitle: String get() = toolsApproval.auditLogTitle
    val incompleteTasksBanner: String get() = toolsApproval.incompleteTasksBanner
    val toolsTitle: String get() = toolsApproval.toolsTitle
    val searchTools: String get() = toolsApproval.searchTools
    val allCategories: String get() = toolsApproval.allCategories
    val grantedFolders: String get() = toolsApproval.grantedFolders
    val grantFolderAccess: String get() = toolsApproval.grantFolderAccess
    val noFoldersGranted: String get() = toolsApproval.noFoldersGranted
    val fullStorageEnabledStatus: String get() = toolsApproval.fullStorageEnabledStatus
    val manageStorageAccess: String get() = toolsApproval.manageStorageAccess
    val runToolTest: String get() = toolsApproval.runToolTest
    val webSessionViewer: String get() = toolsApproval.webSessionViewer
    val audioMusicStudio: String get() = toolsApproval.audioMusicStudio
    val ttsPromptHint: String get() = toolsApproval.ttsPromptHint
    val generateSpeech: String get() = toolsApproval.generateSpeech
    val musicPromptHint: String get() = toolsApproval.musicPromptHint
    val generateMusic: String get() = toolsApproval.generateMusic
    val playAudio: String get() = toolsApproval.playAudio
    val stopAudio: String get() = toolsApproval.stopAudio
    val memoryTitle: String get() = toolsApproval.memoryTitle
    val shortTermMemory: String get() = toolsApproval.shortTermMemory
    val longTermMemory: String get() = toolsApproval.longTermMemory
    val operationalMemory: String get() = toolsApproval.operationalMemory
    val searchMemory: String get() = toolsApproval.searchMemory
    val addMemory: String get() = toolsApproval.addMemory
    val memoryKeyHint: String get() = toolsApproval.memoryKeyHint
    val memoryValueHint: String get() = toolsApproval.memoryValueHint
    val clearMemory: String get() = toolsApproval.clearMemory
    val noMemoryItems: String get() = toolsApproval.noMemoryItems

    val settingsTitle: String get() = settings.settingsTitle
    val settingsGeneral: String get() = settings.settingsGeneral
    val settingsAiProviders: String get() = settings.settingsAiProviders
    val settingsTokenContext: String get() = settings.settingsTokenContext
    val settingsAgentBehavior: String get() = settings.settingsAgentBehavior
    val settingsPermissionsSecurity: String get() = settings.settingsPermissionsSecurity
    val settingsMemory: String get() = settings.settingsMemory
    val settingsTools: String get() = settings.settingsTools
    val settingsWebResearch: String get() = settings.settingsWebResearch
    val settingsNotifications: String get() = settings.settingsNotifications
    val settingsAbout: String get() = settings.settingsAbout
    val appLanguage: String get() = settings.appLanguage
    val systemDefault: String get() = settings.systemDefault
    val themeMode: String get() = settings.themeMode
    val themeSystem: String get() = settings.themeSystem
    val themeLight: String get() = settings.themeLight
    val themeDark: String get() = settings.themeDark
    val fontSize: String get() = settings.fontSize
    val fontSmall: String get() = settings.fontSmall
    val fontMedium: String get() = settings.fontMedium
    val fontLarge: String get() = settings.fontLarge
    val enableAnimations: String get() = settings.enableAnimations
    val addProviderConnection: String get() = settings.addProviderConnection
    val connectionName: String get() = settings.connectionName
    val apiKeyLabel: String get() = settings.apiKeyLabel
    val baseUrlLabel: String get() = settings.baseUrlLabel
    val defaultModelLabel: String get() = settings.defaultModelLabel
    val testConnection: String get() = settings.testConnection
    val refreshModels: String get() = settings.refreshModels
    val setDefaultProvider: String get() = settings.setDefaultProvider
    val deleteConnection: String get() = settings.deleteConnection
    val save: String get() = settings.save
    val edit: String get() = settings.edit
    val delete: String get() = settings.delete
    val close: String get() = settings.close
    val copy: String get() = settings.copy
    val copied: String get() = settings.copied
    val maxInputTokens: String get() = settings.maxInputTokens
    val maxOutputTokens: String get() = settings.maxOutputTokens
    val contextWindowLabel: String get() = settings.contextWindowLabel
    val minAllowedPrefix: String get() = settings.minAllowedPrefix
    val tokenLimitError: String get() = settings.tokenLimitError
    val autoSummarize: String get() = settings.autoSummarize
    val usageLedgerTitle: String get() = settings.usageLedgerTitle
    val estimatedBadge: String get() = settings.estimatedBadge
    val realUsageBadge: String get() = settings.realUsageBadge
    val inputTokensLabel: String get() = settings.inputTokensLabel
    val outputTokensLabel: String get() = settings.outputTokensLabel
    val totalTokensLabel: String get() = settings.totalTokensLabel
    val approvalModeLabel: String get() = settings.approvalModeLabel
    val approvalAskEveryTime: String get() = settings.approvalAskEveryTime
    val approvalTrustedOps: String get() = settings.approvalTrustedOps
    val approvalCustomPolicy: String get() = settings.approvalCustomPolicy
    val maxStepsPerTask: String get() = settings.maxStepsPerTask
    val maxRetriesLabel: String get() = settings.maxRetriesLabel
    val parallelExecutionLabel: String get() = settings.parallelExecutionLabel
    val memoryEnabledLabel: String get() = settings.memoryEnabledLabel
    val webResearchEnabled: String get() = settings.webResearchEnabled
    val searchEngineLabel: String get() = settings.searchEngineLabel
    val maxSearchResults: String get() = settings.maxSearchResults
    val clearResearchCache: String get() = settings.clearResearchCache

    val onboardingTitle: String get() = onboardingAbout.onboardingTitle
    val onboardingSubtitle: String get() = onboardingAbout.onboardingSubtitle
    val capabilityReadiness: String get() = onboardingAbout.capabilityReadiness
    val essentialPermissions: String get() = onboardingAbout.essentialPermissions
    val optionalPermissions: String get() = onboardingAbout.optionalPermissions
    val getStarted: String get() = onboardingAbout.getStarted
    val grantPermission: String get() = onboardingAbout.grantPermission
    val permissionGranted: String get() = onboardingAbout.permissionGranted
    val permissionNotGranted: String get() = onboardingAbout.permissionNotGranted
    val versionLabel: String get() = onboardingAbout.versionLabel
    val buildLabel: String get() = onboardingAbout.buildLabel
    val packageIdLabel: String get() = onboardingAbout.packageIdLabel
    val openSourceTitle: String get() = onboardingAbout.openSourceTitle
    val architectureNote: String get() = onboardingAbout.architectureNote
    val mandatoryPermissionsTitle: String get() = onboardingAbout.mandatoryPermissionsTitle
    val allPermissionsRequiredBanner: String get() = onboardingAbout.allPermissionsRequiredBanner
    val allPermissionsRequiredWarning: String get() = onboardingAbout.allPermissionsRequiredWarning
    val grantAllPermissions: String get() = onboardingAbout.grantAllPermissions
    val openAppSettings: String get() = onboardingAbout.openAppSettings
    val permissionsProgressLabel: String get() = onboardingAbout.permissionsProgressLabel

    val retryAction: String get() = runtime.retryAction
    val openSettingsAction: String get() = runtime.openSettingsAction
    val technicalDetailsLabel: String get() = runtime.technicalDetailsLabel
    val errorTitleNetwork: String get() = runtime.errorTitleNetwork
    val errorTitleTimeout: String get() = runtime.errorTitleTimeout
    val errorTitleAuth: String get() = runtime.errorTitleAuth
    val errorTitleQuota: String get() = runtime.errorTitleQuota
    val errorTitleModel: String get() = runtime.errorTitleModel
    val errorTitleProtocol: String get() = runtime.errorTitleProtocol
    val errorTitlePermission: String get() = runtime.errorTitlePermission
    val errorTitleServer: String get() = runtime.errorTitleServer
    val errorTitleGeneric: String get() = runtime.errorTitleGeneric
    val jumpToBottom: String get() = runtime.jumpToBottom
    val memoryCurrentChatFilter: String get() = runtime.memoryCurrentChatFilter
    val memoryAllChatsFilter: String get() = runtime.memoryAllChatsFilter
    val memoryGlobalLongTermNote: String get() = runtime.memoryGlobalLongTermNote
    val memoryPerChatShortTermNote: String get() = runtime.memoryPerChatShortTermNote
    val webSearchGrounding: String get() = runtime.webSearchGrounding
    val googleSearchGroundingTitle: String get() = runtime.googleSearchGroundingTitle
    val googleSearchGroundingDesc: String get() = runtime.googleSearchGroundingDesc
    val terminalConsoleTitle: String get() = runtime.terminalConsoleTitle
    val terminalPlaceholder: String get() = runtime.terminalPlaceholder
    val runCommand: String get() = runtime.runCommand
    val resetSession: String get() = runtime.resetSession
    val saveTerminalLog: String get() = runtime.saveTerminalLog
    val terminalLogSaved: String get() = runtime.terminalLogSaved
    val previousCommand: String get() = runtime.previousCommand
    val nextCommand: String get() = runtime.nextCommand
    val terminalSuggestions: String get() = runtime.terminalSuggestions
    val checkpointSavedPrefix: String get() = runtime.checkpointSavedPrefix
    val backgroundServiceRunning: String get() = runtime.backgroundServiceRunning
    val backgroundTaskCompletedTitle: String get() = runtime.backgroundTaskCompletedTitle
    val backgroundTaskFailedTitle: String get() = runtime.backgroundTaskFailedTitle
    val backgroundApprovalNeededTitle: String get() = runtime.backgroundApprovalNeededTitle
    val codingProjectsTitle: String get() = runtime.codingProjectsTitle
    val codingProjectsRootLabel: String get() = runtime.codingProjectsRootLabel
    val noCodingProjectsYet: String get() = runtime.noCodingProjectsYet
    val exportProjectZip: String get() = runtime.exportProjectZip
    val projectFilesCountSuffix: String get() = runtime.projectFilesCountSuffix
    val projectTreePreviewTitle: String get() = runtime.projectTreePreviewTitle
    val selectText: String get() = runtime.selectText
    val share: String get() = runtime.share
    val selectTextHint: String get() = runtime.selectTextHint

    val stageWaitingRetryBackoff: String get() = resilienceProvider.stageWaitingRetryBackoff
    val stageWaitingNetwork: String get() = resilienceProvider.stageWaitingNetwork
    val stageWaitingQuota: String get() = resilienceProvider.stageWaitingQuota
    val resumeFromCheckpointAction: String get() = resilienceProvider.resumeFromCheckpointAction
    val switchModelOrKeyAction: String get() = resilienceProvider.switchModelOrKeyAction
    val autoResumeWaitingBanner: String get() = resilienceProvider.autoResumeWaitingBanner
    val waitingForQuotaBanner: String get() = resilienceProvider.waitingForQuotaBanner
    val offlineStatusBadge: String get() = resilienceProvider.offlineStatusBadge
    val fallbackModelLabel: String get() = resilienceProvider.fallbackModelLabel
    val autoResumeNetworkSetting: String get() = resilienceProvider.autoResumeNetworkSetting
    val autoFailoverModelSetting: String get() = resilienceProvider.autoFailoverModelSetting
    val backgroundWaitingNetworkTitle: String get() = resilienceProvider.backgroundWaitingNetworkTitle
    val backgroundWaitingQuotaTitle: String get() = resilienceProvider.backgroundWaitingQuotaTitle
    val backgroundAutoResumedTitle: String get() = resilienceProvider.backgroundAutoResumedTitle
    val apiKeyRequiredToSend: String get() = resilienceProvider.apiKeyRequiredToSend
    val activeTaskInAnotherChat: String get() = resilienceProvider.activeTaskInAnotherChat
    val openActiveChat: String get() = resilienceProvider.openActiveChat
    val editProviderConnection: String get() = resilienceProvider.editProviderConnection
    val customProtocolLabel: String get() = resilienceProvider.customProtocolLabel
    val endpointPathLabel: String get() = resilienceProvider.endpointPathLabel
    val apiKeyOptionalLabel: String get() = resilienceProvider.apiKeyOptionalLabel
    val optionalBadge: String get() = resilienceProvider.optionalBadge
    val customBaseUrlRequiredError: String get() = resilienceProvider.customBaseUrlRequiredError
    val modelIdRequiredError: String get() = resilienceProvider.modelIdRequiredError
    val geminiApiKeyHint: String get() = resilienceProvider.geminiApiKeyHint
    val settingsSearchHint: String get() = resilienceProvider.settingsSearchHint
    val settingsGroupCore: String get() = resilienceProvider.settingsGroupCore
    val settingsGroupSystem: String get() = resilienceProvider.settingsGroupSystem
    val settingsGroupPersonalization: String get() = resilienceProvider.settingsGroupPersonalization
    val settingsAppearanceTitle: String get() = resilienceProvider.settingsAppearanceTitle
    val settingsNotificationsTaskComplete: String get() = resilienceProvider.settingsNotificationsTaskComplete
    val settingsNotificationsTaskFailed: String get() = resilienceProvider.settingsNotificationsTaskFailed
    val settingsNotificationsApproval: String get() = resilienceProvider.settingsNotificationsApproval
    val settingsFontPreviewSample: String get() = resilienceProvider.settingsFontPreviewSample
    val settingsActiveEngineLabel: String get() = resilienceProvider.settingsActiveEngineLabel
    val settingsManageProvidersAction: String get() = resilienceProvider.settingsManageProvidersAction
    val settingsTapToSelect: String get() = resilienceProvider.settingsTapToSelect
    val approvalAskEveryTimeDesc: String get() = resilienceProvider.approvalAskEveryTimeDesc
    val approvalTrustedOpsDesc: String get() = resilienceProvider.approvalTrustedOpsDesc
    val approvalCustomPolicyDesc: String get() = resilienceProvider.approvalCustomPolicyDesc
    val chatProvidersSectionTitle: String get() = resilienceProvider.chatProvidersSectionTitle
    val imageServicesSectionTitle: String get() = resilienceProvider.imageServicesSectionTitle
    val imageServicesOnlyNote: String get() = resilienceProvider.imageServicesOnlyNote
    val addImageService: String get() = resilienceProvider.addImageService
    val editImageService: String get() = resilienceProvider.editImageService
    val imageFallbackActiveTitle: String get() = resilienceProvider.imageFallbackActiveTitle
    val imageFallbackActiveDesc: String get() = resilienceProvider.imageFallbackActiveDesc
    val imageServiceTypeLabel: String get() = resilienceProvider.imageServiceTypeLabel
    val toolsExecutedSummaryFormat: String get() = resilienceProvider.toolsExecutedSummaryFormat
    val toolsSingleExecutedLabel: String get() = resilienceProvider.toolsSingleExecutedLabel
    val toolsFailedCountSuffix: String get() = resilienceProvider.toolsFailedCountSuffix
    val maxStepsPerTaskDesc: String get() = resilienceProvider.maxStepsPerTaskDesc
    val maxRetriesDesc: String get() = resilienceProvider.maxRetriesDesc
    val taskLimitReachedNote: String get() = resilienceProvider.taskLimitReachedNote
    val customTrustedToolsTitle: String get() = resilienceProvider.customTrustedToolsTitle
    val customTrustedToolsDesc: String get() = resilienceProvider.customTrustedToolsDesc
    val trustedBadge: String get() = resilienceProvider.trustedBadge
    val askEveryTimeBadge: String get() = resilienceProvider.askEveryTimeBadge
    val tokenHeavyWorkloadAdvisoryTitle: String get() = resilienceProvider.tokenHeavyWorkloadAdvisoryTitle
    val tokenHeavyWorkloadAdvisoryDesc: String get() = resilienceProvider.tokenHeavyWorkloadAdvisoryDesc
    val agentBehaviorHeavyAdvisoryTitle: String get() = resilienceProvider.agentBehaviorHeavyAdvisoryTitle
    val agentBehaviorHeavyAdvisoryDesc: String get() = resilienceProvider.agentBehaviorHeavyAdvisoryDesc
    val quickTokenPresetsLabel: String get() = resilienceProvider.quickTokenPresetsLabel
    val stageThinkingPrefix: String get() = resilienceProvider.stageThinkingPrefix
    val navAgent: String get() = agentScreen.navAgent
    val agentScreenTitle: String get() = agentScreen.agentScreenTitle
    val agentScreenSubtitle: String get() = agentScreen.agentScreenSubtitle
    val agentStartButton: String get() = agentScreen.agentStartButton
    val agentPreparingLabel: String get() = agentScreen.agentPreparingLabel
    val agentActiveStopLabel: String get() = agentScreen.agentActiveStopLabel
    val agentPermissionStatusReady: String get() = agentScreen.agentPermissionStatusReady
    val agentPermissionStatusMissing: String get() = agentScreen.agentPermissionStatusMissing
    val agentOverlayRunningBadge: String get() = agentScreen.agentOverlayRunningBadge
    val agentHowItWorksTitle: String get() = agentScreen.agentHowItWorksTitle
    val agentHowItWorksDesc: String get() = agentScreen.agentHowItWorksDesc
    val agentPrivacyNoteTitle: String get() = agentScreen.agentPrivacyNoteTitle
    val agentPrivacyNoteDesc: String get() = agentScreen.agentPrivacyNoteDesc
    val agentGuideTitle: String get() = agentScreen.agentGuideTitle
    val agentGuideBody: String get() = agentScreen.agentGuideBody
    val agentOpenAccessibilitySettings: String get() = agentScreen.agentOpenAccessibilitySettings
    val agentOpenAppInfo: String get() = agentScreen.agentOpenAppInfo
    val agentMiniChatTitle: String get() = agentScreen.agentMiniChatTitle
    val agentMiniChatNewChat: String get() = agentScreen.agentMiniChatNewChat
    val agentMiniChatStopMode: String get() = agentScreen.agentMiniChatStopMode
    val agentMiniChatMinimize: String get() = agentScreen.agentMiniChatMinimize
    val agentMiniChatEmptyTitle: String get() = agentScreen.agentMiniChatEmptyTitle
    val agentMiniChatEmptyDesc: String get() = agentScreen.agentMiniChatEmptyDesc
    val agentMiniChatPlaceholder: String get() = agentScreen.agentMiniChatPlaceholder
    val agentRunningPillWorking: String get() = agentScreen.agentRunningPillWorking
    val agentRunningPillTapExpand: String get() = agentScreen.agentRunningPillTapExpand
    val agentAccessibilityChatBadge: String get() = agentScreen.agentAccessibilityChatBadge
    val agentChatLockedTitle: String get() = agentScreen.agentChatLockedTitle
    val agentChatLockedMessage: String get() = agentScreen.agentChatLockedMessage
    val agentGoToAgentScreen: String get() = agentScreen.agentGoToAgentScreen
    val agentActiveChatsCountFormat: String get() = agentScreen.agentActiveChatsCountFormat
    val agentCursorThinking: String get() = agentScreen.agentCursorThinking
    val agentCursorInspecting: String get() = agentScreen.agentCursorInspecting
    val agentCursorClick: String get() = agentScreen.agentCursorClick
    val agentCursorType: String get() = agentScreen.agentCursorType
    val agentCursorScroll: String get() = agentScreen.agentCursorScroll
    val agentCursorHold: String get() = agentScreen.agentCursorHold
    val agentCursorSwipe: String get() = agentScreen.agentCursorSwipe

    val navAppAgent: String get() = appBuilder.navAppAgent
    val appBuilderTitle: String get() = appBuilder.appBuilderTitle
    val appBuilderSubtitle: String get() = appBuilder.appBuilderSubtitle
    val appBuilderNewChat: String get() = appBuilder.appBuilderNewChat
    val appBuilderHistory: String get() = appBuilder.appBuilderHistory
    val appBuilderEmptyTitle: String get() = appBuilder.appBuilderEmptyTitle
    val appBuilderEmptyDesc: String get() = appBuilder.appBuilderEmptyDesc
    val appBuilderPlaceholder: String get() = appBuilder.appBuilderPlaceholder
    val appBuilderQuickPrompt1: String get() = appBuilder.appBuilderQuickPrompt1
    val appBuilderQuickPrompt2: String get() = appBuilder.appBuilderQuickPrompt2
    val appBuilderQuickPrompt3: String get() = appBuilder.appBuilderQuickPrompt3
    val appBuilderTokenNoticeTitle: String get() = appBuilder.appBuilderTokenNoticeTitle
    val appBuilderTokenNoticeBody: String get() = appBuilder.appBuilderTokenNoticeBody
    val appBuilderTokenNoticeAcknowledge: String get() = appBuilder.appBuilderTokenNoticeAcknowledge
    val appBuilderNoProject: String get() = appBuilder.appBuilderNoProject
    val appBuilderCreateProject: String get() = appBuilder.appBuilderCreateProject
    val appBuilderSwitchProject: String get() = appBuilder.appBuilderSwitchProject
    val appBuilderProjectConfig: String get() = appBuilder.appBuilderProjectConfig
    val appBuilderProjectName: String get() = appBuilder.appBuilderProjectName
    val appBuilderPackageName: String get() = appBuilder.appBuilderPackageName
    val appBuilderAppName: String get() = appBuilder.appBuilderAppName
    val appBuilderJavaVersion: String get() = appBuilder.appBuilderJavaVersion
    val appBuilderBuildVariant: String get() = appBuilder.appBuilderBuildVariant
    val appBuilderMinSdk: String get() = appBuilder.appBuilderMinSdk
    val appBuilderTargetSdk: String get() = appBuilder.appBuilderTargetSdk
    val appBuilderDebug: String get() = appBuilder.appBuilderDebug
    val appBuilderRelease: String get() = appBuilder.appBuilderRelease
    val appBuilderViewBinding: String get() = appBuilder.appBuilderViewBinding
    val appBuilderBuildAction: String get() = appBuilder.appBuilderBuildAction
    val appBuilderCancelBuild: String get() = appBuilder.appBuilderCancelBuild
    val appBuilderInstallApk: String get() = appBuilder.appBuilderInstallApk
    val appBuilderOpenApp: String get() = appBuilder.appBuilderOpenApp
    val appBuilderConsoleTitle: String get() = appBuilder.appBuilderConsoleTitle
    val appBuilderTabLogs: String get() = appBuilder.appBuilderTabLogs
    val appBuilderTabSteps: String get() = appBuilder.appBuilderTabSteps
    val appBuilderTabProblems: String get() = appBuilder.appBuilderTabProblems
    val appBuilderTabApk: String get() = appBuilder.appBuilderTabApk
    val appBuilderNoLogs: String get() = appBuilder.appBuilderNoLogs
    val appBuilderNoProblems: String get() = appBuilder.appBuilderNoProblems
    val appBuilderNoApkYet: String get() = appBuilder.appBuilderNoApkYet
    val appBuilderBuilding: String get() = appBuilder.appBuilderBuilding
    val appBuilderBuildSucceeded: String get() = appBuilder.appBuilderBuildSucceeded
    val appBuilderBuildFailed: String get() = appBuilder.appBuilderBuildFailed
    val appBuilderInstallFirstHint: String get() = appBuilder.appBuilderInstallFirstHint
    val appBuilderApkSizeLabel: String get() = appBuilder.appBuilderApkSizeLabel
    val appBuilderVerifyStatusLabel: String get() = appBuilder.appBuilderVerifyStatusLabel
    val appBuilderBuildNowPrompt: String get() = appBuilder.appBuilderBuildNowPrompt
    val settingsAppAgentTitle: String get() = appBuilder.settingsAppAgentTitle
    val settingsAppAgentSubtitle: String get() = appBuilder.settingsAppAgentSubtitle
    val appBuilderExecutionLimitsTitle: String get() = appBuilder.appBuilderExecutionLimitsTitle
    val appBuilderMaxStepsLabel: String get() = appBuilder.appBuilderMaxStepsLabel
    val appBuilderMaxRetriesLabel: String get() = appBuilder.appBuilderMaxRetriesLabel
    val appBuilderMaxFixAttemptsLabel: String get() = appBuilder.appBuilderMaxFixAttemptsLabel
    val appBuilderTimeoutSecLabel: String get() = appBuilder.appBuilderTimeoutSecLabel
    val appBuilderTokenLimitsTitle: String get() = appBuilder.appBuilderTokenLimitsTitle
    val appBuilderDefaultBuildConfigTitle: String get() = appBuilder.appBuilderDefaultBuildConfigTitle
    val appBuilderTogglesTitle: String get() = appBuilder.appBuilderTogglesTitle
    val appBuilderAutoBuildAfterEdit: String get() = appBuilder.appBuilderAutoBuildAfterEdit
    val appBuilderAutoInstallAfterBuild: String get() = appBuilder.appBuilderAutoInstallAfterBuild
    val appBuilderAllowTerminal: String get() = appBuilder.appBuilderAllowTerminal
    val appBuilderAllowWebSearch: String get() = appBuilder.appBuilderAllowWebSearch
    val appBuilderResetTokenNotice: String get() = appBuilder.appBuilderResetTokenNotice
    val appBuilderBuildCancelled: String get() = appBuilder.appBuilderBuildCancelled
    val appBuilderRepositories: String get() = appBuilder.appBuilderRepositories
    val appBuilderManageRepos: String get() = appBuilder.appBuilderManageRepos
    val appBuilderAddRepo: String get() = appBuilder.appBuilderAddRepo
    val appBuilderEditRepo: String get() = appBuilder.appBuilderEditRepo
    val appBuilderRepoName: String get() = appBuilder.appBuilderRepoName
    val appBuilderRepoUrl: String get() = appBuilder.appBuilderRepoUrl
    val appBuilderRepoPriority: String get() = appBuilder.appBuilderRepoPriority
    val appBuilderResetDefaultRepos: String get() = appBuilder.appBuilderResetDefaultRepos
    val appBuilderNoReposConfigured: String get() = appBuilder.appBuilderNoReposConfigured
    val appBuilderMoveUp: String get() = appBuilder.appBuilderMoveUp
    val appBuilderMoveDown: String get() = appBuilder.appBuilderMoveDown
    val appBuilderIconCatalog: String get() = appBuilder.appBuilderIconCatalog
    val appBuilderBrowseIcons: String get() = appBuilder.appBuilderBrowseIcons
    val appBuilderSearchIcons: String get() = appBuilder.appBuilderSearchIcons
    val appBuilderAllCategories: String get() = appBuilder.appBuilderAllCategories
    val appBuilderAddIcon: String get() = appBuilder.appBuilderAddIcon
    val appBuilderCustomIconName: String get() = appBuilder.appBuilderCustomIconName
    val appBuilderIconTintHex: String get() = appBuilder.appBuilderIconTintHex
    val appBuilderIconAddedFormat: String get() = appBuilder.appBuilderIconAddedFormat
}

val LocalAppStrings = staticCompositionLocalOf<AppStrings> {
    error("AppStrings not provided")
}

object LocalizationRegistry {
    fun getStrings(language: AppLanguage): AppStrings {
        return when (AppLanguage.resolveEffective(language)) {
            AppLanguage.ENGLISH -> EnglishStrings
            AppLanguage.PERSIAN -> PersianStrings
            AppLanguage.ARABIC -> ArabicStrings
            AppLanguage.CHINESE_SIMPLIFIED -> ChineseStrings
            AppLanguage.HINDI -> HindiStrings
            AppLanguage.SPANISH -> SpanishStrings
            AppLanguage.FRENCH -> FrenchStrings
            AppLanguage.PORTUGUESE -> PortugueseStrings
            AppLanguage.SYSTEM_DEFAULT -> EnglishStrings
        }
    }
}

object BidiUtils {
    private val ltrFormatter = BidiFormatter.getInstance(false)
    private val rtlFormatter = BidiFormatter.getInstance(true)

    fun isolateLtrToken(text: String, isRtlContext: Boolean): String {
        val formatter = if (isRtlContext) rtlFormatter else ltrFormatter
        return formatter.unicodeWrap(text, TextDirectionHeuristicsCompat.LTR)
    }

    fun formatMixed(text: String, isRtlContext: Boolean): String {
        val formatter = if (isRtlContext) rtlFormatter else ltrFormatter
        return formatter.unicodeWrap(text)
    }
}
