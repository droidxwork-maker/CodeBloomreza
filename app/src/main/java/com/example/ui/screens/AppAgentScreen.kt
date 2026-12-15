package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.ai.models.AgentErrorMapper
import com.example.ai.models.FriendlyAgentError
import com.example.ai.models.ProviderType
import com.example.appagent.BuildForegroundState
import com.example.appagent.dependency.Repository
import com.example.appagent.icons.LocalIconBrowsePage
import com.example.appagent.icons.LocalIconEntry
import com.example.appagent.icons.LocalIconRepository
import com.example.appagent.model.AppProjectSummary
import com.example.appagent.model.BuildPhase
import com.example.appagent.model.BuildVariant
import com.example.appagent.model.JavaVersion
import com.example.appagent.model.LogLevel
import com.example.appagent.model.ProblemSeverity
import com.example.appagent.model.StepStatus
import com.example.data.db.ConversationEntity
import com.example.data.db.MessageEntity
import com.example.data.db.ProviderConnectionEntity
import com.example.data.db.TaskEntity
import com.example.localization.BidiUtils
import com.example.localization.LocalAppStrings
import com.example.planning.AgentActivityUiState
import com.example.planning.ToolCardUi
import com.example.settings.AgentSettingsState
import com.example.ui.components.AddEditProviderDialog
import com.example.ui.components.AgentActivityCard
import com.example.ui.components.AgentErrorCard
import com.example.ui.components.CompletedToolsSummarySection
import com.example.ui.components.MarkdownRenderer
import com.example.ui.components.ProviderModelPickerSheet
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalAgentColors
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AppAgentScreen(
    settings: AgentSettingsState,
    conversations: List<ConversationEntity>,
    currentConversation: ConversationEntity?,
    messages: List<MessageEntity>,
    connections: List<ProviderConnectionEntity>,
    activity: AgentActivityUiState,
    recoveryTasks: List<TaskEntity>,
    activeProject: AppProjectSummary?,
    appProjects: List<AppProjectSummary>,
    buildState: BuildForegroundState,
    onSelectConversation: (String) -> Unit,
    onCreateNewConversation: () -> Unit,
    onDeleteConversation: (String) -> Unit,
    onSelectProviderModel: (String, String) -> Unit,
    onSendMessage: (String) -> Unit,
    onStopGeneration: () -> Unit,
    onRetryFailedMessage: (String) -> Unit,
    onResumeRecoveryTask: (TaskEntity) -> Unit,
    onDismissRecoveryBanner: () -> Unit,
    onSwitchModelAndResume: (connectionId: String, modelId: String, errorMessageId: String?) -> Unit,
    onSaveProvider: (
        id: String?,
        type: ProviderType,
        displayName: String,
        rawKey: String?,
        baseUrl: String,
        endpointPath: String,
        defaultModelId: String,
        setAsDefault: Boolean,
        fallbackModelId: String
    ) -> Unit,
    onRefreshProjects: () -> Unit,
    onOpenOrCreateProject: (projectName: String, packageName: String?, appName: String?) -> Unit,
    onUpdateProjectConfig: (
        minSdk: Int?,
        targetSdk: Int?,
        javaVersion: JavaVersion?,
        variant: BuildVariant?,
        appName: String?,
        packageName: String?,
        viewBindingEnabled: Boolean?
    ) -> Unit,
    onTriggerBuild: (BuildVariant?) -> Unit,
    onCancelBuild: () -> Unit,
    onInstallApk: () -> Unit,
    onOpenInstalledApp: (String) -> Unit,
    onAcknowledgeTokenNotice: () -> Unit,
    onNavigateToAppAgentSettings: () -> Unit,
    onShowSnackbar: (String) -> Unit,
    localIconCatalog: LocalIconBrowsePage? = null,
    onBrowseLocalIcons: (query: String, category: String?) -> Unit = { _, _ -> },
    onAddLocalIcon: (iconId: String, targetName: String?, tintColor: String?) -> Unit = { _, _, _ -> },
    onManageRepository: (
        action: String,
        repoId: String?,
        name: String?,
        url: String?,
        priority: Int?,
        enabled: Boolean?
    ) -> Unit = { _, _, _, _, _, _ -> },
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current
    val clipboard = LocalClipboardManager.current

    var inputText by remember { mutableStateOf("") }
    var showSessionsSheet by remember { mutableStateOf(false) }
    var showProviderPicker by remember { mutableStateOf(false) }
    var showApiKeyDialog by remember { mutableStateOf(false) }
    var showCreateProjectDialog by remember { mutableStateOf(false) }
    var showProjectConfigDialog by remember { mutableStateOf(false) }
    var showRepositoriesDialog by remember { mutableStateOf(false) }
    var showIconCatalogDialog by remember { mutableStateOf(false) }
    var consoleExpanded by remember { mutableStateOf(false) }
    var selectedConsoleTab by remember { mutableIntStateOf(0) }
    var pendingErrorSwitchMessageId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        onRefreshProjects()
    }

    LaunchedEffect(buildState.isBuilding) {
        if (buildState.isBuilding) {
            consoleExpanded = true
        }
    }

    val activeConnection = remember(connections, currentConversation) {
        connections.firstOrNull { it.id == currentConversation?.providerConnectionId }
            ?: connections.firstOrNull { it.isDefault }
            ?: connections.firstOrNull()
    }
    val activeModelId = currentConversation?.modelId
        ?: activeConnection?.defaultModelId
        ?: "gemini-2.5-flash"
    val missingApiKey = activeConnection == null ||
        (activeConnection.providerType in listOf("GEMINI_KEY", "OPENAI", "ANTHROPIC", "MISTRAL", "GROQ", "OPENROUTER") &&
            activeConnection.maskedApiKey.isBlank())

    val isCurrentSessionActive = activity.isActive &&
        currentConversation != null &&
        activity.activeConversationId == currentConversation.id

    val listState = rememberLazyListState()
    LaunchedEffect(messages.size, activity.streamingText) {
        val total = messages.size + if (isCurrentSessionActive) 1 else 0
        if (total > 0) {
            runCatching { listState.animateScrollToItem(total - 1) }
        }
    }

    if (!settings.appAgentTokenNoticeAcknowledged) {
        AlertDialog(
            onDismissRequest = onAcknowledgeTokenNotice,
            icon = {
                Icon(Icons.Default.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            },
            title = { Text(strings.appBuilderTokenNoticeTitle) },
            text = { Text(strings.appBuilderTokenNoticeBody) },
            confirmButton = {
                Button(
                    onClick = onAcknowledgeTokenNotice,
                    modifier = Modifier.testTag("app_agent_token_notice_ok")
                ) {
                    Text(strings.appBuilderTokenNoticeAcknowledge)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        onAcknowledgeTokenNotice()
                        onNavigateToAppAgentSettings()
                    }
                ) {
                    Text(strings.navSettings)
                }
            },
            modifier = Modifier.testTag("app_agent_token_notice_dialog")
        )
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        val isCompact = maxWidth < 380.dp

        Column(modifier = Modifier.fillMaxSize()) {
            // Top Header Strip
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = { showSessionsSheet = true },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("app_agent_sessions_button")
                    ) {
                        Icon(Icons.Default.History, contentDescription = strings.appBuilderHistory)
                    }

                    Surface(
                        onClick = { showProviderPicker = true },
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
                        border = BorderStroke(1.dp, agentColors.cardBorder),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 42.dp)
                            .testTag("app_agent_model_pill")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Android,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = currentConversation?.title ?: strings.appBuilderTitle,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${activeConnection?.displayName ?: strings.providerLabel} • $activeModelId",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                imageVector = Icons.Default.KeyboardArrowDown,
                                contentDescription = strings.selectProviderModel,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    IconButton(
                        onClick = onCreateNewConversation,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("app_agent_new_session_button")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = strings.appBuilderNewChat)
                    }

                    IconButton(
                        onClick = onNavigateToAppAgentSettings,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("app_agent_settings_button")
                    ) {
                        Icon(Icons.Default.Settings, contentDescription = strings.settingsAppAgentTitle)
                    }
                }
            }

            // Missing API Key banner
            if (missingApiKey && activeConnection != null) {
                Surface(
                    color = agentColors.warning.copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${activeConnection.displayName}: ${strings.providerNotConfigured}",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { showApiKeyDialog = true }) {
                            Text(strings.edit)
                        }
                    }
                }
            }

            // Incomplete recovery task banner for App Agent sessions
            if (recoveryTasks.isNotEmpty()) {
                val firstTask = recoveryTasks.first()
                Surface(
                    color = agentColors.warning.copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = strings.incompleteTasksBanner,
                                style = MaterialTheme.typography.labelMedium,
                                color = agentColors.warning,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = firstTask.title,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        TextButton(onClick = { onResumeRecoveryTask(firstTask) }) {
                            Text(strings.resumeTask)
                        }
                        IconButton(onClick = onDismissRecoveryBanner) {
                            Icon(Icons.Default.Close, contentDescription = strings.close, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }

            // Active Android Project Header + Build Actions
            ActiveAppProjectCard(
                activeProject = activeProject,
                buildState = buildState,
                isCompact = isCompact,
                onOpenProjectPicker = { showCreateProjectDialog = true },
                onOpenConfig = { showProjectConfigDialog = true },
                onOpenRepositories = { showRepositoriesDialog = true },
                onOpenIconCatalog = {
                    onBrowseLocalIcons("", null)
                    showIconCatalogDialog = true
                },
                onBuild = { onTriggerBuild(null) },
                onCancelBuild = onCancelBuild,
                onInstallApk = onInstallApk,
                onOpenApp = {
                    val pkg = activeProject?.config?.packageName ?: buildState.lastResult?.packageName
                    if (!pkg.isNullOrBlank()) onOpenInstalledApp(pkg)
                },
                onToggleConsole = { consoleExpanded = !consoleExpanded },
                consoleExpanded = consoleExpanded
            )

            // Expandable 4-Tab Live Build Console
            AnimatedVisibility(
                visible = consoleExpanded,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                LiveBuildConsolePanel(
                    activeProject = activeProject,
                    buildState = buildState,
                    selectedTab = selectedConsoleTab,
                    onSelectTab = { selectedConsoleTab = it },
                    onCopyLogs = {
                        val txt = buildState.logs.joinToString("\n") { "[${it.level.name}/${it.phase.name}] ${it.message}" }
                        clipboard.setText(AnnotatedString(txt))
                        onShowSnackbar(strings.copied)
                    },
                    onInstallApk = onInstallApk,
                    onOpenApp = {
                        val pkg = activeProject?.config?.packageName ?: buildState.lastResult?.packageName
                        if (!pkg.isNullOrBlank()) onOpenInstalledApp(pkg)
                    }
                )
            }

            // Main Conversation / Prompt Stream
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                if (messages.isEmpty() && !isCurrentSessionActive) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(68.dp)
                                .clip(RoundedCornerShape(20.dp))
                                .background(
                                    Brush.linearGradient(
                                        listOf(
                                            MaterialTheme.colorScheme.primaryContainer,
                                            MaterialTheme.colorScheme.secondaryContainer
                                        )
                                    )
                                )
                        ) {
                            Icon(
                                imageVector = Icons.Default.Android,
                                contentDescription = strings.appBuilderTitle,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(36.dp)
                            )
                        }
                        Text(
                            text = strings.appBuilderEmptyTitle,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = strings.appBuilderEmptyDesc,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.widthIn(max = 560.dp)
                        )

                        Column(
                            modifier = Modifier.widthIn(max = 580.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(
                                strings.appBuilderQuickPrompt1,
                                strings.appBuilderQuickPrompt2,
                                strings.appBuilderQuickPrompt3
                            ).forEachIndexed { idx, prompt ->
                                Surface(
                                    onClick = { onSendMessage(prompt) },
                                    shape = RoundedCornerShape(16.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                                    border = BorderStroke(1.dp, agentColors.cardBorder),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 52.dp)
                                        .testTag("app_agent_quick_prompt_$idx")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PlayArrow,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = prompt,
                                            style = MaterialTheme.typography.bodyMedium,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        items(messages, key = { it.id }) { msg ->
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.Center
                            ) {
                                AppAgentMessageCard(
                                    message = msg,
                                    fallbackModelId = activeModelId,
                                    animationsEnabled = settings.animationsEnabled,
                                    onRetryFailedMessage = {
                                        if (missingApiKey) {
                                            showApiKeyDialog = true
                                        } else {
                                            onRetryFailedMessage(msg.id)
                                        }
                                    },
                                    onSwitchProviderModel = {
                                        pendingErrorSwitchMessageId = msg.id
                                        showProviderPicker = true
                                    },
                                    onOpenSettings = onNavigateToAppAgentSettings,
                                    modifier = Modifier.widthIn(max = 780.dp)
                                )
                            }
                        }

                        if (isCurrentSessionActive) {
                            item(key = "app_agent_live_activity") {
                                Box(
                                    modifier = Modifier.fillMaxWidth(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .widthIn(max = 780.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        AgentActivityCard(
                                            activity = activity,
                                            animationsEnabled = settings.animationsEnabled
                                        )
                                        if (activity.streamingText.isNotBlank()) {
                                            MarkdownRenderer(
                                                markdown = activity.streamingText,
                                                textColor = MaterialTheme.colorScheme.onBackground,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 4.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Bottom Composer
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 4.dp,
                shadowElevation = 6.dp,
                shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TextField(
                        value = inputText,
                        onValueChange = { inputText = it },
                        placeholder = {
                            Text(
                                text = strings.appBuilderPlaceholder,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        minLines = 1,
                        maxLines = 5,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent
                        ),
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("app_agent_prompt_input")
                    )

                    if (isCurrentSessionActive) {
                        FilledIconButton(
                            onClick = onStopGeneration,
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = agentColors.destructive,
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("app_agent_stop_button")
                        ) {
                            Icon(Icons.Default.Stop, contentDescription = strings.stop)
                        }
                    } else {
                        FilledIconButton(
                            onClick = {
                                val msg = inputText.trim()
                                if (msg.isNotEmpty()) {
                                    inputText = ""
                                    onSendMessage(msg)
                                }
                            },
                            enabled = inputText.isNotBlank(),
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("app_agent_send_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = strings.send)
                        }
                    }
                }
            }
        }
    }

    if (showSessionsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSessionsSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = strings.appBuilderHistory,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            onCreateNewConversation()
                            showSessionsSheet = false
                        }
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(strings.appBuilderNewChat)
                    }
                }

                if (conversations.isEmpty()) {
                    Text(
                        text = strings.noChatsYet,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp)
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        conversations.forEach { conv ->
                            val isSelected = conv.id == currentConversation?.id
                            Surface(
                                onClick = {
                                    onSelectConversation(conv.id)
                                    showSessionsSheet = false
                                },
                                shape = RoundedCornerShape(14.dp),
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = conv.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = conv.modelId,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(onClick = { onDeleteConversation(conv.id) }) {
                                        Icon(
                                            Icons.Default.Delete,
                                            contentDescription = strings.delete,
                                            tint = agentColors.destructive,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (showProviderPicker) {
        ProviderModelPickerSheet(
            connections = connections,
            selectedConnectionId = activeConnection?.id.orEmpty(),
            selectedModelId = activeModelId,
            onSelect = { connId, modelId ->
                val errId = pendingErrorSwitchMessageId
                pendingErrorSwitchMessageId = null
                if (errId != null) {
                    onSwitchModelAndResume(connId, modelId, errId)
                } else {
                    onSelectProviderModel(connId, modelId)
                }
            },
            onDismiss = {
                pendingErrorSwitchMessageId = null
                showProviderPicker = false
            }
        )
    }

    if (showApiKeyDialog && activeConnection != null) {
        AddEditProviderDialog(
            initialConnection = activeConnection,
            onSave = onSaveProvider,
            onDismiss = { showApiKeyDialog = false }
        )
    }

    if (showCreateProjectDialog) {
        CreateOrSelectProjectDialog(
            appProjects = appProjects,
            activeProject = activeProject,
            onSelectExisting = { proj ->
                onOpenOrCreateProject(proj.projectName, proj.config.packageName, proj.config.appName)
                showCreateProjectDialog = false
            },
            onCreateNew = { folderName, pkg, appDisplay ->
                onOpenOrCreateProject(folderName, pkg, appDisplay)
                showCreateProjectDialog = false
            },
            onDismiss = { showCreateProjectDialog = false }
        )
    }

    if (showProjectConfigDialog && activeProject != null) {
        ProjectConfigDialog(
            project = activeProject,
            onSave = { minSdk, targetSdk, javaVer, variant, appName, pkg, vb ->
                onUpdateProjectConfig(minSdk, targetSdk, javaVer, variant, appName, pkg, vb)
                showProjectConfigDialog = false
            },
            onDismiss = { showProjectConfigDialog = false }
        )
    }

    if (showRepositoriesDialog && activeProject != null) {
        RepositoriesManagerDialog(
            repositories = activeProject.config.repositories,
            onManageRepository = onManageRepository,
            onDismiss = { showRepositoriesDialog = false }
        )
    }

    if (showIconCatalogDialog && activeProject != null) {
        LocalIconCatalogDialog(
            browsePage = localIconCatalog,
            onSearch = onBrowseLocalIcons,
            onAddIcon = { iconId, targetName, tint ->
                onAddLocalIcon(iconId, targetName, tint)
            },
            onCopyText = { txt ->
                clipboard.setText(AnnotatedString(txt))
                onShowSnackbar(strings.copied)
            },
            onDismiss = { showIconCatalogDialog = false }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActiveAppProjectCard(
    activeProject: AppProjectSummary?,
    buildState: BuildForegroundState,
    isCompact: Boolean,
    onOpenProjectPicker: () -> Unit,
    onOpenConfig: () -> Unit,
    onOpenRepositories: () -> Unit,
    onOpenIconCatalog: () -> Unit,
    onBuild: () -> Unit,
    onCancelBuild: () -> Unit,
    onInstallApk: () -> Unit,
    onOpenApp: () -> Unit,
    onToggleConsole: () -> Unit,
    consoleExpanded: Boolean
) {
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current

    val hasApk = (buildState.lastResult?.success == true && buildState.lastResult.apkFile?.exists() == true) ||
        (!activeProject?.lastBuildApkPath.isNullOrBlank())

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, agentColors.cardBorder),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .testTag("app_agent_project_card")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(
                    onClick = onOpenProjectPicker,
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Icon(
                        imageVector = Icons.Default.CreateNewFolder,
                        contentDescription = strings.appBuilderSwitchProject,
                        tint = MaterialTheme.colorScheme.primary
                    )
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onOpenProjectPicker() }
                ) {
                    Text(
                        text = activeProject?.config?.appName ?: strings.appBuilderNoProject,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val subtitle = if (activeProject != null) {
                        val c = activeProject.config
                        "${c.packageName} • ${c.javaVersion.displayName} • ${c.variant.displayName} • SDK ${c.minSdk}-${c.targetSdk}"
                    } else {
                        strings.appBuilderCreateProject
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (activeProject != null) {
                    IconButton(
                        onClick = onOpenConfig,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("app_agent_project_config_button")
                    ) {
                        Icon(Icons.Default.Tune, contentDescription = strings.appBuilderProjectConfig)
                    }
                }
            }

            if (buildState.isBuilding) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(
                            text = "${strings.appBuilderBuilding} (${buildState.currentPhase.title})",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${(buildState.progressFraction * 100).toInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    LinearProgressIndicator(
                        progress = { buildState.progressFraction.coerceIn(0.05f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                }
            } else if (buildState.currentPhase == BuildPhase.CANCELLED) {
                Text(
                    text = strings.appBuilderBuildCancelled,
                    style = MaterialTheme.typography.labelMedium,
                    color = agentColors.warning
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (activeProject == null) {
                    FilledTonalButton(
                        onClick = onOpenProjectPicker,
                        modifier = Modifier.testTag("app_agent_create_project_button")
                    ) {
                        Icon(Icons.Default.CreateNewFolder, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(strings.appBuilderCreateProject)
                    }
                } else if (buildState.isBuilding) {
                    OutlinedButton(
                        onClick = onCancelBuild,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = agentColors.destructive),
                        modifier = Modifier.testTag("app_agent_cancel_build_button")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(strings.appBuilderCancelBuild)
                    }
                } else {
                    Button(
                        onClick = onBuild,
                        modifier = Modifier.testTag("app_agent_build_apk_button")
                    ) {
                        Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(strings.appBuilderBuildAction)
                    }

                    if (hasApk) {
                        FilledTonalButton(
                            onClick = onInstallApk,
                            modifier = Modifier.testTag("app_agent_install_apk_button")
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(strings.appBuilderInstallApk)
                        }
                        if (!isCompact) {
                            OutlinedButton(
                                onClick = onOpenApp,
                                modifier = Modifier.testTag("app_agent_open_app_button")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(strings.appBuilderOpenApp)
                            }
                        }
                    }
                }

                AssistChip(
                    onClick = onToggleConsole,
                    label = {
                        val problemCount = buildState.problems.count { it.severity == ProblemSeverity.ERROR }
                        val labelText = if (problemCount > 0) {
                            "${strings.appBuilderConsoleTitle} ($problemCount)"
                        } else {
                            strings.appBuilderConsoleTitle
                        }
                        Text(labelText, maxLines = 1)
                    },
                    leadingIcon = {
                        Icon(Icons.Default.Terminal, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    trailingIcon = {
                        Icon(
                            imageVector = if (consoleExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    modifier = Modifier.testTag("app_agent_console_toggle")
                )

                if (activeProject != null) {
                    val repos = activeProject.config.repositories
                    val activeReposCount = repos.count { it.enabled }
                    AssistChip(
                        onClick = onOpenRepositories,
                        label = {
                            Text(
                                text = "${strings.appBuilderRepositories} ($activeReposCount/${repos.size})",
                                maxLines = 1
                            )
                        },
                        leadingIcon = {
                            Icon(Icons.Default.Storage, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        modifier = Modifier.testTag("app_agent_repos_button")
                    )

                    AssistChip(
                        onClick = onOpenIconCatalog,
                        label = {
                            Text(strings.appBuilderIconCatalog, maxLines = 1)
                        },
                        leadingIcon = {
                            Icon(Icons.Default.GridView, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        modifier = Modifier.testTag("app_agent_icons_button")
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LiveBuildConsolePanel(
    activeProject: AppProjectSummary?,
    buildState: BuildForegroundState,
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    onCopyLogs: () -> Unit,
    onInstallApk: () -> Unit,
    onOpenApp: () -> Unit
) {
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current
    val timeFormatter = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }

    val tabs = listOf(
        strings.appBuilderTabLogs,
        strings.appBuilderTabSteps,
        strings.appBuilderTabProblems,
        strings.appBuilderTabApk
    )

    Surface(
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, agentColors.cardBorder),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .testTag("app_agent_build_console")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PrimaryTabRow(
                    selectedTabIndex = selectedTab.coerceIn(0, tabs.lastIndex),
                    modifier = Modifier.weight(1f)
                ) {
                    tabs.forEachIndexed { idx, label ->
                        Tab(
                            selected = selectedTab == idx,
                            onClick = { onSelectTab(idx) },
                            text = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        )
                    }
                }
                if (selectedTab == 0 && buildState.logs.isNotEmpty()) {
                    IconButton(onClick = onCopyLogs) {
                        Icon(Icons.Default.ContentCopy, contentDescription = strings.copy, modifier = Modifier.size(18.dp))
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp, max = 230.dp)
                    .padding(10.dp)
            ) {
                when (selectedTab) {
                    0 -> {
                        if (buildState.logs.isEmpty()) {
                            Text(
                                text = strings.appBuilderNoLogs,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState())
                                    .horizontalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                buildState.logs.takeLast(180).forEach { entry ->
                                    val levelColor = when (entry.level) {
                                        LogLevel.ERROR -> agentColors.destructive
                                        LogLevel.WARN -> agentColors.warning
                                        LogLevel.DEBUG -> MaterialTheme.colorScheme.onSurfaceVariant
                                        LogLevel.INFO -> MaterialTheme.colorScheme.onSurface
                                    }
                                    Text(
                                        text = "${timeFormatter.format(Date(entry.timestampMs))} [${entry.level.name.first()}/${entry.phase.name}] ${entry.message}",
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                        color = levelColor
                                    )
                                }
                            }
                        }
                    }

                    1 -> {
                        val steps = buildState.steps
                        if (steps.isEmpty()) {
                            Text(
                                text = strings.appBuilderNoLogs,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                steps.forEach { step ->
                                    val tint = when (step.status) {
                                        StepStatus.COMPLETED -> agentColors.verified
                                        StepStatus.FAILED -> agentColors.destructive
                                        StepStatus.RUNNING -> MaterialTheme.colorScheme.primary
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        when (step.status) {
                                            StepStatus.RUNNING -> CircularProgressIndicator(
                                                modifier = Modifier.size(14.dp),
                                                strokeWidth = 2.dp
                                            )
                                            StepStatus.COMPLETED -> Icon(
                                                Icons.Default.CheckCircle,
                                                contentDescription = null,
                                                tint = tint,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            StepStatus.FAILED -> Icon(
                                                Icons.Default.Error,
                                                contentDescription = null,
                                                tint = tint,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            else -> Box(
                                                modifier = Modifier
                                                    .size(10.dp)
                                                    .clip(CircleShape)
                                                    .background(tint.copy(alpha = 0.4f))
                                            )
                                        }
                                        Text(
                                            text = step.phase.title,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (step.durationMs > 0L) {
                                            Text(
                                                text = "${step.durationMs}ms",
                                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    2 -> {
                        if (buildState.problems.isEmpty()) {
                            Text(
                                text = strings.appBuilderNoProblems,
                                style = MaterialTheme.typography.bodySmall,
                                color = agentColors.verified
                            )
                        } else {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                buildState.problems.forEach { p ->
                                    val tint = when (p.severity) {
                                        ProblemSeverity.ERROR -> agentColors.destructive
                                        ProblemSeverity.WARNING -> agentColors.warning
                                        ProblemSeverity.INFO -> agentColors.info
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = tint.copy(alpha = 0.1f),
                                        border = BorderStroke(1.dp, tint.copy(alpha = 0.35f)),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Icon(
                                                    imageVector = if (p.severity == ProblemSeverity.ERROR) Icons.Default.Error else Icons.Default.Warning,
                                                    contentDescription = null,
                                                    tint = tint,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                                Text(
                                                    text = p.title,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    color = tint
                                                )
                                            }
                                            if (!p.filePath.isNullOrBlank()) {
                                                val loc = if (p.line != null) "${p.filePath}:${p.line}" else p.filePath
                                                Text(
                                                    text = loc,
                                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            Text(
                                                text = p.message,
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                            if (!p.suggestion.isNullOrBlank()) {
                                                Text(
                                                    text = p.suggestion,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        val lastRes = buildState.lastResult
                        val apkPath = lastRes?.apkFile?.absolutePath ?: activeProject?.lastBuildApkPath
                        val apkSize = lastRes?.apkSizeBytes ?: activeProject?.lastBuildApkSizeBytes ?: 0L
                        if (apkPath.isNullOrBlank()) {
                            Text(
                                text = strings.appBuilderNoApkYet,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = apkPath,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "${strings.appBuilderApkSizeLabel}: ${apkSize / 1024} KB",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                val diagSummary = lastRes?.diagnosticsSummary
                                if (!diagSummary.isNullOrBlank()) {
                                    Text(
                                        text = "${strings.appBuilderVerifyStatusLabel}: $diagSummary",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = agentColors.verified
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = onInstallApk) {
                                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(strings.appBuilderInstallApk)
                                    }
                                    OutlinedButton(onClick = onOpenApp) {
                                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(strings.appBuilderOpenApp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppAgentMessageCard(
    message: MessageEntity,
    fallbackModelId: String,
    animationsEnabled: Boolean,
    onRetryFailedMessage: () -> Unit,
    onSwitchProviderModel: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val toolCards = remember(message.toolCallsJson) { parseAppAgentToolCards(message.toolCallsJson) }

    val isError = message.role == "error" ||
        (message.role == "assistant" && message.content.startsWith("**Error:**"))

    when {
        isError -> {
            val friendly = remember(message.id, message.thinkingSummary, message.content, strings) {
                FriendlyAgentError.fromJsonOrNull(message.thinkingSummary)
                    ?: AgentErrorMapper.classifyThrowable(
                        throwable = null,
                        rawMessage = message.content.removePrefix("**Error:**").trim(),
                        strings = strings,
                        isRtl = isRtl
                    )
            }
            AgentErrorCard(
                error = friendly,
                onRetry = onRetryFailedMessage,
                onOpenSettings = onOpenSettings,
                onSwitchProviderModel = onSwitchProviderModel,
                isAutoResumeEnabled = true,
                modifier = modifier.fillMaxWidth()
            )
        }

        message.role == "user" -> {
            Row(
                modifier = modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.widthIn(max = 560.dp)
                ) {
                    Text(
                        text = message.content,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    )
                }
            }
        }

        else -> {
            Column(
                modifier = modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (toolCards.isNotEmpty()) {
                    CompletedToolsSummarySection(
                        toolCards = toolCards,
                        animationsEnabled = animationsEnabled
                    )
                }
                if (message.content.isNotBlank()) {
                    Text(
                        text = message.modelId?.takeIf { it.isNotBlank() } ?: fallbackModelId,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                    MarkdownRenderer(
                        markdown = message.content,
                        textColor = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (message.tokenInput > 0 || message.tokenOutput > 0) {
                    val tokSummary = BidiUtils.isolateLtrToken("${message.tokenInput}+${message.tokenOutput} tok", isRtl)
                    Text(
                        text = tokSummary,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                    )
                }
            }
        }
    }
}

@Composable
private fun CreateOrSelectProjectDialog(
    appProjects: List<AppProjectSummary>,
    activeProject: AppProjectSummary?,
    onSelectExisting: (AppProjectSummary) -> Unit,
    onCreateNew: (folderName: String, packageName: String, appDisplayName: String) -> Unit,
    onDismiss: () -> Unit
) {
    val strings = LocalAppStrings.current
    var folderName by remember { mutableStateOf("my_android_app") }
    var appDisplayName by remember { mutableStateOf("My Android App") }
    var packageName by remember { mutableStateOf("com.appagent.myapp") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(strings.appBuilderCreateProject) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (appProjects.isNotEmpty()) {
                    Text(
                        text = strings.appBuilderSwitchProject,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    appProjects.forEach { proj ->
                        val isCurrent = proj.projectName == activeProject?.projectName
                        Surface(
                            onClick = { onSelectExisting(proj) },
                            shape = RoundedCornerShape(12.dp),
                            color = if (isCurrent) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(proj.config.appName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = "${proj.projectName} • ${proj.config.packageName}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    HorizontalDivider()
                }

                OutlinedTextField(
                    value = folderName,
                    onValueChange = { folderName = it },
                    label = { Text(strings.appBuilderProjectName) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = appDisplayName,
                    onValueChange = { appDisplayName = it },
                    label = { Text(strings.appBuilderAppName) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = packageName,
                    onValueChange = { packageName = it },
                    label = { Text(strings.appBuilderPackageName) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (folderName.isNotBlank()) {
                        onCreateNew(folderName.trim(), packageName.trim(), appDisplayName.trim())
                    }
                }
            ) {
                Text(strings.save)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.cancel)
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProjectConfigDialog(
    project: AppProjectSummary,
    onSave: (
        minSdk: Int?,
        targetSdk: Int?,
        javaVersion: JavaVersion?,
        variant: BuildVariant?,
        appName: String?,
        packageName: String?,
        viewBindingEnabled: Boolean?
    ) -> Unit,
    onDismiss: () -> Unit
) {
    val strings = LocalAppStrings.current
    val cfg = project.config

    var appName by remember(cfg) { mutableStateOf(cfg.appName) }
    var packageName by remember(cfg) { mutableStateOf(cfg.packageName) }
    var minSdkText by remember(cfg) { mutableStateOf(cfg.minSdk.toString()) }
    var targetSdkText by remember(cfg) { mutableStateOf(cfg.targetSdk.toString()) }
    var javaVersion by remember(cfg) { mutableStateOf(cfg.javaVersion) }
    var variant by remember(cfg) { mutableStateOf(cfg.variant) }
    var viewBinding by remember(cfg) { mutableStateOf(cfg.viewBindingEnabled) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(strings.appBuilderProjectConfig) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = appName,
                    onValueChange = { appName = it },
                    label = { Text(strings.appBuilderAppName) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = packageName,
                    onValueChange = { packageName = it },
                    label = { Text(strings.appBuilderPackageName) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = minSdkText,
                        onValueChange = { minSdkText = it.filter { ch -> ch.isDigit() } },
                        label = { Text(strings.appBuilderMinSdk) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = targetSdkText,
                        onValueChange = { targetSdkText = it.filter { ch -> ch.isDigit() } },
                        label = { Text(strings.appBuilderTargetSdk) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                Text(strings.appBuilderJavaVersion, style = MaterialTheme.typography.labelMedium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    JavaVersion.entries.forEach { jv ->
                        FilterChip(
                            selected = javaVersion == jv,
                            onClick = { javaVersion = jv },
                            label = { Text(jv.displayName) }
                        )
                    }
                }

                Text(strings.appBuilderBuildVariant, style = MaterialTheme.typography.labelMedium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    BuildVariant.entries.forEach { bv ->
                        FilterChip(
                            selected = variant == bv,
                            onClick = { variant = bv },
                            label = { Text(bv.displayName) }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = strings.appBuilderViewBinding,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = viewBinding,
                        onCheckedChange = { viewBinding = it }
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val minVal = minSdkText.toIntOrNull()?.coerceIn(21, 36)
                    val targetVal = targetSdkText.toIntOrNull()?.coerceIn((minVal ?: 24).coerceAtLeast(24), 36)
                    onSave(
                        minVal,
                        targetVal,
                        javaVersion,
                        variant,
                        appName.trim().takeIf { it.isNotEmpty() },
                        packageName.trim().takeIf { it.isNotEmpty() },
                        viewBinding
                    )
                }
            ) {
                Text(strings.save)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.cancel)
            }
        }
    )
}

@Composable
private fun RepositoriesManagerDialog(
    repositories: List<Repository>,
    onManageRepository: (
        action: String,
        repoId: String?,
        name: String?,
        url: String?,
        priority: Int?,
        enabled: Boolean?
    ) -> Unit,
    onDismiss: () -> Unit
) {
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current
    val sortedRepos = remember(repositories) { repositories.sortedBy { it.priority } }

    var editingRepo by remember { mutableStateOf<Repository?>(null) }
    var showAddEditDialog by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = strings.appBuilderManageRepos,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (sortedRepos.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = agentColors.warning.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, agentColors.warning.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = strings.appBuilderNoReposConfigured,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(sortedRepos, key = { it.id }) { repo ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (repo.enabled) {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)
                                },
                                border = BorderStroke(1.dp, agentColors.cardBorder),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("repo_item_${repo.id}")
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = repo.name,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "#${repo.priority} • ${repo.id}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                        Switch(
                                            checked = repo.enabled,
                                            onCheckedChange = { checked ->
                                                onManageRepository(
                                                    if (checked) "enable" else "disable",
                                                    repo.id,
                                                    null,
                                                    null,
                                                    null,
                                                    checked
                                                )
                                            },
                                            modifier = Modifier.testTag("repo_toggle_${repo.id}")
                                        )
                                    }
                                    Text(
                                        text = repo.normalizedBaseUrl(),
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.End,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        IconButton(
                                            onClick = { onManageRepository("move_up", repo.id, null, null, null, null) },
                                            modifier = Modifier.minimumInteractiveComponentSize()
                                        ) {
                                            Icon(
                                                Icons.Default.ArrowUpward,
                                                contentDescription = strings.appBuilderMoveUp,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                        IconButton(
                                            onClick = { onManageRepository("move_down", repo.id, null, null, null, null) },
                                            modifier = Modifier.minimumInteractiveComponentSize()
                                        ) {
                                            Icon(
                                                Icons.Default.ArrowDownward,
                                                contentDescription = strings.appBuilderMoveDown,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                editingRepo = repo
                                                showAddEditDialog = true
                                            },
                                            modifier = Modifier.minimumInteractiveComponentSize()
                                        ) {
                                            Icon(
                                                Icons.Default.Edit,
                                                contentDescription = strings.edit,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                        IconButton(
                                            onClick = { onManageRepository("remove", repo.id, null, null, null, null) },
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .testTag("repo_delete_${repo.id}")
                                        ) {
                                            Icon(
                                                Icons.Default.Delete,
                                                contentDescription = strings.delete,
                                                tint = agentColors.destructive,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = {
                            editingRepo = null
                            showAddEditDialog = true
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("add_repository_button")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(strings.appBuilderAddRepo, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        onClick = { onManageRepository("reset_defaults", null, null, null, null, null) },
                        modifier = Modifier.testTag("reset_repositories_button")
                    ) {
                        Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(strings.appBuilderResetDefaultRepos, maxLines = 1)
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text(strings.close)
            }
        }
    )

    if (showAddEditDialog) {
        val current = editingRepo
        var nameText by remember(current) { mutableStateOf(current?.name.orEmpty()) }
        var urlText by remember(current) { mutableStateOf(current?.normalizedBaseUrl() ?: "https://") }
        var priorityText by remember(current) { mutableStateOf((current?.priority ?: 40).toString()) }
        val isUrlValid = urlText.trim().let { it.startsWith("https://") || it.startsWith("http://") } &&
            urlText.trim().length > 10

        AlertDialog(
            onDismissRequest = { showAddEditDialog = false },
            title = {
                Text(if (current == null) strings.appBuilderAddRepo else strings.appBuilderEditRepo)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = nameText,
                        onValueChange = { nameText = it },
                        label = { Text(strings.appBuilderRepoName) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = urlText,
                        onValueChange = { urlText = it },
                        label = { Text(strings.appBuilderRepoUrl) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("repo_url_input")
                    )
                    OutlinedTextField(
                        value = priorityText,
                        onValueChange = { priorityText = it.filter { ch -> ch.isDigit() } },
                        label = { Text(strings.appBuilderRepoPriority) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = isUrlValid,
                    onClick = {
                        val prio = priorityText.toIntOrNull()?.coerceIn(1, 9999) ?: 40
                        if (current == null) {
                            onManageRepository(
                                "add",
                                null,
                                nameText.trim().ifBlank { urlText.trim() },
                                urlText.trim(),
                                prio,
                                true
                            )
                        } else {
                            onManageRepository(
                                "update",
                                current.id,
                                nameText.trim().ifBlank { current.name },
                                urlText.trim(),
                                prio,
                                current.enabled
                            )
                        }
                        showAddEditDialog = false
                    }
                ) {
                    Text(strings.save)
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddEditDialog = false }) {
                    Text(strings.cancel)
                }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LocalIconCatalogDialog(
    browsePage: LocalIconBrowsePage?,
    onSearch: (query: String, category: String?) -> Unit,
    onAddIcon: (iconId: String, targetName: String?, tintColor: String?) -> Unit,
    onCopyText: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current

    var query by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf<String?>(null) }
    var selectedIcon by remember { mutableStateOf<LocalIconEntry?>(null) }
    var customNameText by remember { mutableStateOf("") }
    var tintHexText by remember { mutableStateOf("") }

    val icons = browsePage?.icons.orEmpty()
    val categories = browsePage?.categories.orEmpty()
    val effectiveTint = remember(tintHexText) {
        LocalIconRepository.normalizeHexColorOrNull(tintHexText)?.let { hex ->
            runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrNull()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.appBuilderBrowseIcons,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                if (browsePage != null) {
                    Text(
                        text = "${browsePage.totalMatchedCount}/${browsePage.totalCatalogCount}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { newQ ->
                        query = newQ
                        onSearch(newQ, selectedCategory)
                    },
                    placeholder = { Text(strings.appBuilderSearchIcons) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("icon_catalog_search_input")
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = selectedCategory == null,
                        onClick = {
                            selectedCategory = null
                            onSearch(query, null)
                        },
                        label = { Text(strings.appBuilderAllCategories) }
                    )
                    categories.forEach { (cat, count) ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = {
                                val next = if (selectedCategory == cat) null else cat
                                selectedCategory = next
                                onSearch(query, next)
                            },
                            label = { Text("$cat ($count)") }
                        )
                    }
                }

                if (icons.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = strings.appBuilderNoProblems.takeIf { browsePage != null } ?: "...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    val rows = remember(icons) { icons.chunked(3) }
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 160.dp, max = 250.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(rows) { rowIcons ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                rowIcons.forEach { icon ->
                                    val isSelected = selectedIcon?.id == icon.id
                                    Surface(
                                        onClick = {
                                            selectedIcon = icon
                                            customNameText = icon.drawableName
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (isSelected) {
                                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                                        } else {
                                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                                        },
                                        border = BorderStroke(
                                            width = if (isSelected) 1.5.dp else 1.dp,
                                            color = if (isSelected) MaterialTheme.colorScheme.primary else agentColors.cardBorder
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 76.dp)
                                            .testTag("local_icon_card_${icon.id}")
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(6.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            LocalVectorIconPreview(
                                                entry = icon,
                                                tint = if (isSelected && effectiveTint != null) {
                                                    effectiveTint
                                                } else {
                                                    MaterialTheme.colorScheme.onSurface
                                                },
                                                modifier = Modifier.size(26.dp)
                                            )
                                            Text(
                                                text = icon.drawableName,
                                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                textAlign = TextAlign.Center
                                            )
                                        }
                                    }
                                }
                                repeat(3 - rowIcons.size) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }

                selectedIcon?.let { sel ->
                    val effectiveName = customNameText.trim().ifBlank { sel.drawableName }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        border = BorderStroke(1.dp, agentColors.cardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${sel.title} (${sel.category})",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "@drawable/$effectiveName  •  R.drawable.$effectiveName",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    onClick = { onCopyText("@drawable/$effectiveName") },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(
                                        Icons.Default.ContentCopy,
                                        contentDescription = strings.copy,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            OutlinedTextField(
                                value = customNameText,
                                onValueChange = { customNameText = it },
                                label = { Text(strings.appBuilderCustomIconName) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = tintHexText,
                                onValueChange = { tintHexText = it },
                                label = { Text(strings.appBuilderIconTintHex) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = selectedIcon != null,
                onClick = {
                    selectedIcon?.let { sel ->
                        onAddIcon(
                            sel.id,
                            customNameText.trim().takeIf { it.isNotEmpty() },
                            tintHexText.trim().takeIf { it.isNotEmpty() }
                        )
                    }
                },
                modifier = Modifier.testTag("icon_catalog_add_button")
            ) {
                Text(strings.appBuilderAddIcon)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.close)
            }
        }
    )
}

@Composable
private fun LocalVectorIconPreview(
    entry: LocalIconEntry,
    tint: Color,
    modifier: Modifier = Modifier
) {
    val path = remember(entry.id, entry.pathData) {
        runCatching { PathParser().parsePathString(entry.pathData).toPath() }.getOrNull()
    }
    Canvas(modifier = modifier) {
        if (path != null) {
            val scaleX = size.width / entry.viewportWidth.toFloat().coerceAtLeast(1f)
            val scaleY = size.height / entry.viewportHeight.toFloat().coerceAtLeast(1f)
            withTransform({
                scale(scaleX = scaleX, scaleY = scaleY, pivot = androidx.compose.ui.geometry.Offset.Zero)
            }) {
                drawPath(path = path, color = tint)
            }
        }
    }
}

private fun parseAppAgentToolCards(json: String?): List<ToolCardUi> {
    if (json.isNullOrBlank()) return emptyList()
    val arr = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
    return (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        ToolCardUi(
            callId = o.optString("callId"),
            toolId = o.optString("toolId"),
            category = o.optString("category"),
            description = o.optString("description"),
            status = o.optString("status"),
            durationMs = o.optLong("durationMs"),
            summary = o.optString("summary"),
            verificationStatus = o.optString("verificationStatus"),
            argumentsPreview = o.optString("argumentsPreview"),
            outputPreview = o.optString("outputPreview"),
            evidenceSummary = o.optString("evidenceSummary")
        )
    }
}
