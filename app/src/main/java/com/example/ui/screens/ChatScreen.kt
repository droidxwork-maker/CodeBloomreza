package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AddComment
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ai.models.AgentErrorMapper
import com.example.ai.models.CapabilityRegistry
import com.example.ai.models.CitationItem
import com.example.ai.models.FriendlyAgentError
import com.example.ai.models.ProviderType
import com.example.data.db.ConversationEntity
import com.example.data.db.MessageEntity
import com.example.data.db.ProviderConnectionEntity
import com.example.data.db.TaskEntity
import com.example.localization.BidiUtils
import com.example.localization.LocalAppStrings
import com.example.planning.AgentActivityUiState
import com.example.planning.TaskCheckpointCodec
import com.example.planning.ToolCardUi
import com.example.security.SecurityGuards
import com.example.ui.AttachedImageItem
import com.example.ui.components.AddEditProviderDialog
import com.example.ui.components.AgentActivityCard
import com.example.ui.components.AgentErrorCard
import com.example.ui.components.CompletedToolsSummarySection
import com.example.ui.components.MarkdownRenderer
import com.example.ui.components.ProviderModelPickerSheet
import com.example.ui.components.rememberFullStorageAccessLauncher
import com.example.ui.theme.LocalAgentColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ChatScreen(
    conversations: List<ConversationEntity>,
    currentConversation: ConversationEntity?,
    messages: List<MessageEntity>,
    connections: List<ProviderConnectionEntity>,
    activity: AgentActivityUiState,
    incompleteRecoveryTasks: List<TaskEntity>,
    attachedImages: List<AttachedImageItem>,
    attachedFileHints: List<String>,
    showArchivedChats: Boolean,
    chatSearchQuery: String,
    animationsEnabled: Boolean,
    exportedChatText: String?,
    onSelectConversation: (String) -> Unit,
    onCreateNewConversation: () -> Unit,
    onRenameConversation: (String, String) -> Unit,
    onArchiveConversation: (String, Boolean) -> Unit,
    onDeleteConversation: (String) -> Unit,
    onExportConversation: (String) -> Unit,
    onClearExportedChat: () -> Unit,
    onSetShowArchivedChats: (Boolean) -> Unit,
    onSetChatSearchQuery: (String) -> Unit,
    onSelectProviderModel: (String, String) -> Unit,
    onAttachImageUri: (Uri) -> Unit,
    onRemoveAttachedImage: (String) -> Unit,
    onAttachFileUri: (Uri) -> Unit,
    onRemoveAttachedFileHint: (String) -> Unit,
    hasFullStorageAccess: Boolean,
    onBuildAllFilesAccessIntent: () -> Intent,
    onRefreshCapabilities: () -> Unit,
    onSendMessage: (String) -> Unit,
    onStopGeneration: () -> Unit,
    onRetryFailedMessage: (String) -> Unit,
    onNavigateToSettings: () -> Unit,
    onNavigateToAgentScreen: () -> Unit = {},
    appAgentConversationIds: Set<String> = emptySet(),
    onNavigateToAppAgentScreen: () -> Unit = {},
    onResumeRecoveryTask: (TaskEntity) -> Unit,
    onDismissRecoveryBanner: () -> Unit,
    networkOnline: Boolean = true,
    autoResumeOnNetwork: Boolean = true,
    onNotifyMissingApiKey: (String?) -> Unit = {},
    onSwitchModelAndResume: (connectionId: String, modelId: String, errorMessageId: String?) -> Unit = { _, _, _ -> },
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
    ) -> Unit = { _, _, _, _, _, _, _, _, _ -> },
    onShowSnackbar: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    var inputText by remember { mutableStateOf("") }
    var showHistorySheet by remember { mutableStateOf(false) }
    var showProviderPicker by remember { mutableStateOf(false) }
    var showApiKeyDialog by remember { mutableStateOf(false) }
    var pendingErrorSwitchMessageId by remember { mutableStateOf<String?>(null) }
    var resumeRecoveryAfterPicker by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<ConversationEntity?>(null) }
    var textSelectionTarget by remember { mutableStateOf<String?>(null) }
    var lockedAccessibilityChatTarget by remember { mutableStateOf<ConversationEntity?>(null) }

    val accessibilityConvIds = remember(conversations) {
        conversations.filter { it.isAccessibilitySession }.map { it.id }.toSet()
    }
    val standardRecoveryTasks = remember(incompleteRecoveryTasks, accessibilityConvIds) {
        incompleteRecoveryTasks.filterNot { it.conversationId in accessibilityConvIds }
    }

    val activeConnection = connections.firstOrNull { it.id == currentConversation?.providerConnectionId }
        ?: connections.firstOrNull { it.isDefault }
        ?: connections.firstOrNull()
    val activeProviderType = activeConnection?.providerType?.let { runCatching { ProviderType.valueOf(it) }.getOrNull() }
        ?: ProviderType.GEMINI_KEY
    val activeModelId = CapabilityRegistry.normalizeModelId(
        activeProviderType,
        currentConversation?.modelId?.ifBlank { activeConnection?.defaultModelId.orEmpty() }
            ?: activeConnection?.defaultModelId ?: "gemini-2.5-flash"
    )
    val missingApiKey = connections.isNotEmpty() && (
        activeConnection == null ||
            activeConnection.baseUrl.isBlank() ||
            (activeProviderType.requiresApiKey && activeConnection.encryptedApiKey.isBlank())
        )
    val isCurrentChatActive = activity.isActive && (
        activity.activeConversationId == null ||
            activity.activeConversationId == currentConversation?.id
        )
    val isOtherChatActive = activity.isActive &&
        activity.activeConversationId != null &&
        activity.activeConversationId != currentConversation?.id

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) onAttachImageUri(uri)
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onAttachFileUri(uri)
    }

    val launchFullStorageAccess = rememberFullStorageAccessLauncher(
        buildIntent = onBuildAllFilesAccessIntent,
        onPermissionResult = onRefreshCapabilities
    )

    val listState = rememberLazyListState()
    var composerHeightPx by remember { mutableIntStateOf(0) }
    val nearBottomThresholdPx = with(density) { 96.dp.roundToPx() }
    val isNearBottom by remember {
        derivedStateOf {
            val layout = listState.layoutInfo
            val total = layout.totalItemsCount
            if (total == 0) return@derivedStateOf true
            if (!listState.canScrollForward) return@derivedStateOf true
            val lastVisible = layout.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf true
            if (lastVisible.index < total - 1) return@derivedStateOf false
            val contentBottom = lastVisible.offset + lastVisible.size
            val viewportBottom = layout.viewportEndOffset - layout.afterContentPadding
            contentBottom <= viewportBottom + nearBottomThresholdPx
        }
    }

    var autoFollowBottom by remember(currentConversation?.id) { mutableStateOf(true) }
    var scrolledConversationId by remember { mutableStateOf<String?>(null) }
    var lastUserScrolledMsgId by remember { mutableStateOf<String?>(null) }
    val lastMessageId = messages.lastOrNull()?.id

    // Pause auto-follow immediately when the user scrolls away from the bottom
    LaunchedEffect(listState.isScrollInProgress, isNearBottom) {
        if (listState.isScrollInProgress) {
            autoFollowBottom = isNearBottom
        } else if (isNearBottom) {
            autoFollowBottom = true
        }
    }

    // Scroll cleanly on conversation load/switch, new user send, or active streaming when auto-follow is enabled
    LaunchedEffect(
        messages.size,
        lastMessageId,
        currentConversation?.id,
        isCurrentChatActive,
        activity.streamingText.length,
        activity.currentToolCards.size,
        composerHeightPx
    ) {
        val convId = currentConversation?.id
        if (messages.isEmpty() && !isCurrentChatActive) {
            if (convId != null) {
                scrolledConversationId = convId
            }
            return@LaunchedEffect
        }

        val anchorIndex = messages.size + (if (isCurrentChatActive) 1 else 0)
        val messagesMatchCurrentConv = convId == null || messages.isEmpty() || messages.first().conversationId == convId

        if (convId != null && messagesMatchCurrentConv && scrolledConversationId != convId) {
            autoFollowBottom = true
            lastUserScrolledMsgId = lastMessageId
            scrolledConversationId = convId
            runCatching { listState.scrollToItem(anchorIndex) }
        } else if (messages.lastOrNull()?.role == "user" && lastUserScrolledMsgId != lastMessageId) {
            lastUserScrolledMsgId = lastMessageId
            autoFollowBottom = true
            runCatching {
                if (animationsEnabled) listState.animateScrollToItem(anchorIndex)
                else listState.scrollToItem(anchorIndex)
            }
        } else if (autoFollowBottom && !listState.isScrollInProgress) {
            runCatching { listState.scrollToItem(anchorIndex) }
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isCompactPhone = maxWidth < 360.dp
        val isLargeTablet = maxWidth >= 840.dp

        Row(modifier = Modifier.fillMaxSize()) {
            // Canonical persistent history pane on large tablets
            if (isLargeTablet) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .width(284.dp)
                        .fillMaxHeight()
                ) {
                    ConversationHistoryContent(
                        conversations = conversations,
                        currentConversationId = currentConversation?.id,
                        showArchivedChats = showArchivedChats,
                        chatSearchQuery = chatSearchQuery,
                        onSelectConversation = onSelectConversation,
                        onLockedAccessibilityClick = { lockedAccessibilityChatTarget = it },
                        onCreateNewConversation = onCreateNewConversation,
                        onRenameConversation = { renameTarget = it },
                        onExportConversation = onExportConversation,
                        onArchiveConversation = onArchiveConversation,
                        onDeleteConversation = onDeleteConversation,
                        onSetShowArchivedChats = onSetShowArchivedChats,
                        onSetChatSearchQuery = onSetChatSearchQuery,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(14.dp)
                    )
                }
                VerticalDivider(color = agentColors.cardBorder.copy(alpha = 0.4f))
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) {
                // Clean Minimal Top Header Bar
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = if (isCompactPhone) 4.dp else 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!isLargeTablet) {
                            IconButton(
                                onClick = { showHistorySheet = true },
                                modifier = Modifier.testTag("open_chat_history_button")
                            ) {
                                Icon(Icons.Default.History, contentDescription = strings.chatHistory)
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { showProviderPicker = true }
                                .testTag("chat_provider_selector")
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = currentConversation?.title ?: strings.appName,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${activeConnection?.displayName ?: strings.providerLabel} • $activeModelId",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        if (!networkOnline) {
                            Spacer(Modifier.width(6.dp))
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = agentColors.warning.copy(alpha = 0.16f),
                                modifier = Modifier.testTag("chat_offline_badge")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.WifiOff,
                                        contentDescription = strings.offlineStatusBadge,
                                        tint = agentColors.warning,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = strings.offlineStatusBadge,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = agentColors.warning
                                    )
                                }
                            }
                        }

                        IconButton(
                            onClick = onCreateNewConversation,
                            modifier = Modifier.testTag("new_chat_button")
                        ) {
                            Icon(Icons.Default.AddComment, contentDescription = strings.newChat)
                        }
                    }
                }
                HorizontalDivider(color = agentColors.cardBorder.copy(alpha = 0.35f))

                if (missingApiKey && activeConnection != null) {
                    Surface(
                        color = agentColors.warning.copy(alpha = 0.14f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("api_key_required_banner")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${activeConnection.displayName}: ${strings.providerNotConfigured}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = { showApiKeyDialog = true },
                                modifier = Modifier.testTag("enter_api_key_button")
                            ) {
                                Text(strings.edit)
                            }
                            TextButton(onClick = onNavigateToSettings) {
                                Text(strings.navSettings)
                            }
                        }
                    }
                }

                if (isOtherChatActive) {
                    Surface(
                        color = agentColors.info.copy(alpha = 0.14f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("other_chat_active_banner")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = strings.activeTaskInAnotherChat,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = {
                                    val activeId = activity.activeConversationId
                                    when (activeId) {
                                        in appAgentConversationIds -> onNavigateToAppAgentScreen()
                                        in accessibilityConvIds -> onNavigateToAgentScreen()
                                        else -> onSelectConversation(activeId)
                                    }
                                },
                                modifier = Modifier.testTag("open_active_chat_button")
                            ) {
                                Text(strings.openActiveChat)
                            }
                            TextButton(
                                onClick = onStopGeneration,
                                modifier = Modifier.testTag("stop_other_chat_button")
                            ) {
                                Text(strings.stop, color = agentColors.destructive)
                            }
                        }
                    }
                }

                // Recovery banner if incomplete tasks detected from previous session
                if (standardRecoveryTasks.isNotEmpty()) {
                    val firstTask = standardRecoveryTasks.first()
                    val decodedCp = remember(firstTask.checkpointJson) {
                        TaskCheckpointCodec.decode(firstTask.checkpointJson)
                    }
                    val bannerTint = when (firstTask.currentState) {
                        "WAITING_FOR_NETWORK" -> agentColors.info
                        "WAITING_FOR_QUOTA" -> agentColors.destructive
                        else -> agentColors.warning
                    }
                    val bannerHeadline = when (firstTask.currentState) {
                        "WAITING_FOR_NETWORK" -> if (autoResumeOnNetwork) strings.autoResumeWaitingBanner else strings.incompleteTasksBanner
                        "WAITING_FOR_QUOTA" -> strings.waitingForQuotaBanner
                        else -> strings.incompleteTasksBanner
                    }
                    val projectNote = decodedCp?.activeProjectName?.takeIf { it.isNotBlank() }?.let { " • [$it]" }.orEmpty()
                    Surface(
                        color = bannerTint.copy(alpha = 0.14f),
                        modifier = Modifier.fillMaxWidth().testTag("chat_recovery_banner")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(bannerHeadline, style = MaterialTheme.typography.labelLarge, color = bannerTint)
                                Text(
                                    text = if (!firstTask.checkpointJson.isNullOrBlank()) {
                                        "${firstTask.title}$projectNote (${strings.checkpointSavedPrefix}: ${firstTask.completedSteps})"
                                    } else {
                                        "${firstTask.title}$projectNote"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (firstTask.currentState == "WAITING_FOR_QUOTA") {
                                TextButton(onClick = {
                                    pendingErrorSwitchMessageId = null
                                    resumeRecoveryAfterPicker = true
                                    showProviderPicker = true
                                }) {
                                    Text(strings.switchModelOrKeyAction)
                                }
                            }
                            TextButton(onClick = {
                                if (missingApiKey && firstTask.conversationId == currentConversation?.id) {
                                    showApiKeyDialog = true
                                    onNotifyMissingApiKey(activeConnection?.displayName)
                                } else {
                                    onResumeRecoveryTask(firstTask)
                                }
                            }) {
                                Text(strings.resumeTask)
                            }
                            IconButton(onClick = onDismissRecoveryBanner) {
                                Icon(Icons.Default.Close, contentDescription = strings.close)
                            }
                        }
                    }
                }

                // Overlay layout so the floating prompt composer hovers over a smooth fade scrim
                val composerHeightDp = with(density) { composerHeightPx.toDp() }
                val bottomScrollPadding = if (composerHeightDp > 0.dp) composerHeightDp + 24.dp else 132.dp

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    if (messages.isEmpty() && !isCurrentChatActive) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(
                                    start = if (isCompactPhone) 14.dp else 24.dp,
                                    end = if (isCompactPhone) 14.dp else 24.dp,
                                    top = 24.dp,
                                    bottom = bottomScrollPadding
                                ),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Spacer(Modifier.height(12.dp))
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                                modifier = Modifier.size(64.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.AutoAwesome,
                                        contentDescription = strings.appName,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(32.dp)
                                    )
                                }
                            }
                            Text(
                                text = strings.welcomeTitle,
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = strings.welcomeSubtitle,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.widthIn(max = 520.dp)
                            )
                            Spacer(Modifier.height(4.dp))
                            Column(
                                modifier = Modifier.widthIn(max = 580.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                listOf(
                                    strings.quickPromptFiles,
                                    strings.quickPromptWeb,
                                    strings.quickPromptAudio,
                                    strings.quickPromptDevice
                                ).forEachIndexed { idx, promptText ->
                                    Card(
                                        onClick = {
                                            if (missingApiKey) {
                                                showApiKeyDialog = true
                                                onNotifyMissingApiKey(activeConnection?.displayName)
                                            } else {
                                                onSendMessage(promptText)
                                            }
                                        },
                                        shape = RoundedCornerShape(16.dp),
                                        colors = CardDefaults.cardColors(
                                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
                                        ),
                                        border = BorderStroke(1.dp, agentColors.cardBorder.copy(alpha = 0.6f)),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("quick_prompt_$idx")
                                    ) {
                                        Text(
                                            text = promptText,
                                            style = MaterialTheme.typography.bodyMedium,
                                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = if (isCompactPhone) 10.dp else 16.dp,
                                end = if (isCompactPhone) 10.dp else 16.dp,
                                top = 14.dp,
                                bottom = bottomScrollPadding
                            ),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            items(messages, key = { it.id }) { msg ->
                                Box(
                                    modifier = Modifier.fillMaxWidth(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    ChatMessageItem(
                                        message = msg,
                                        fallbackModelId = activeModelId,
                                        isAutoResumeEnabled = autoResumeOnNetwork,
                                        animationsEnabled = animationsEnabled,
                                        onRetryFailedMessage = {
                                            if (missingApiKey) {
                                                showApiKeyDialog = true
                                                onNotifyMissingApiKey(activeConnection?.displayName)
                                            } else {
                                                onRetryFailedMessage(msg.id)
                                            }
                                        },
                                        onSwitchProviderModel = {
                                            pendingErrorSwitchMessageId = msg.id
                                            resumeRecoveryAfterPicker = true
                                            showProviderPicker = true
                                        },
                                        onOpenSettings = onNavigateToSettings,
                                        onCopyUserMessage = { text ->
                                            clipboard.setText(AnnotatedString(text))
                                            onShowSnackbar(strings.copied)
                                        },
                                        onShareUserMessage = { text ->
                                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_TEXT, text)
                                            }
                                            runCatching {
                                                context.startActivity(Intent.createChooser(shareIntent, strings.share))
                                            }
                                        },
                                        onSelectUserMessageText = { text ->
                                            textSelectionTarget = text
                                        },
                                        modifier = Modifier.widthIn(max = 760.dp)
                                    )
                                }
                            }
                            if (isCurrentChatActive) {
                                item(key = "live_activity") {
                                    Box(
                                        modifier = Modifier.fillMaxWidth(),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .widthIn(max = 760.dp),
                                            verticalArrangement = Arrangement.spacedBy(12.dp)
                                        ) {
                                            AgentActivityCard(activity = activity, animationsEnabled = animationsEnabled)
                                            // Live AI stream rendered directly on canvas (borderless)
                                            if (activity.streamingText.isNotBlank()) {
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 4.dp),
                                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    AssistantHeaderRow(
                                                        modelLabel = activeModelId,
                                                        copyText = activity.streamingText
                                                    )
                                                    MarkdownRenderer(
                                                        markdown = activity.streamingText,
                                                        textColor = MaterialTheme.colorScheme.onBackground,
                                                        modifier = Modifier.fillMaxWidth()
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            item(key = "chat_bottom_anchor") {
                                Spacer(modifier = Modifier.height(1.dp))
                            }
                        }
                    }

                    // Jump-to-latest pill when scrolled up
                    androidx.compose.animation.AnimatedVisibility(
                        visible = !isNearBottom && (messages.isNotEmpty() || isCurrentChatActive),
                        enter = fadeIn(tween(180)) + scaleIn(tween(180)),
                        exit = fadeOut(tween(150)) + scaleOut(tween(150)),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = composerHeightDp + 18.dp)
                    ) {
                        Surface(
                            onClick = {
                                autoFollowBottom = true
                                val anchorIndex = messages.size + (if (isCurrentChatActive) 1 else 0)
                                scope.launch {
                                    runCatching { listState.animateScrollToItem(anchorIndex) }
                                }
                            },
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surface,
                            shadowElevation = 4.dp,
                            border = BorderStroke(1.dp, agentColors.cardBorder),
                            modifier = Modifier.testTag("jump_to_bottom_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.KeyboardArrowDown,
                                    contentDescription = strings.jumpToBottom,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = strings.jumpToBottom,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }

                    // Floating Prompt Composer hovering above soft fade scrim
                    val backgroundBase = MaterialTheme.colorScheme.background
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        backgroundBase.copy(alpha = 0.84f),
                                        backgroundBase
                                    )
                                )
                            )
                            .onSizeChanged { composerHeightPx = it.height }
                            .padding(
                                start = if (isCompactPhone) 8.dp else 12.dp,
                                end = if (isCompactPhone) 8.dp else 12.dp,
                                top = 16.dp,
                                bottom = 10.dp
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        FloatingPromptComposer(
                            inputText = inputText,
                            onInputChange = { inputText = it },
                            placeholder = strings.inputPlaceholder,
                            attachedImages = attachedImages,
                            attachedFileHints = attachedFileHints,
                            hasFullStorageAccess = hasFullStorageAccess,
                            isGenerating = isCurrentChatActive,
                            isCompactPhone = isCompactPhone,
                            onRemoveAttachedImage = onRemoveAttachedImage,
                            onRemoveAttachedFileHint = onRemoveAttachedFileHint,
                            onLaunchStorageAccess = launchFullStorageAccess,
                            onPickImage = {
                                photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            },
                            onPickFile = { filePicker.launch(arrayOf("*/*")) },
                            onSend = {
                                if (missingApiKey) {
                                    showApiKeyDialog = true
                                    onNotifyMissingApiKey(activeConnection?.displayName)
                                } else {
                                    val toSend = inputText
                                    inputText = ""
                                    onSendMessage(toSend)
                                }
                            },
                            onStop = onStopGeneration,
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 760.dp)
                        )
                    }
                }
            }
        }
    }

    if (showProviderPicker) {
        ProviderModelPickerSheet(
            connections = connections,
            selectedConnectionId = activeConnection?.id.orEmpty(),
            selectedModelId = activeModelId,
            onSelect = { connId, mId ->
                val errId = pendingErrorSwitchMessageId
                val shouldResume = resumeRecoveryAfterPicker || errId != null
                pendingErrorSwitchMessageId = null
                resumeRecoveryAfterPicker = false
                if (shouldResume) {
                    onSwitchModelAndResume(connId, mId, errId)
                } else {
                    onSelectProviderModel(connId, mId)
                }
            },
            onDismiss = {
                showProviderPicker = false
                pendingErrorSwitchMessageId = null
                resumeRecoveryAfterPicker = false
            }
        )
    }

    if (showApiKeyDialog) {
        AddEditProviderDialog(
            initialConnection = activeConnection,
            onSave = onSaveProvider,
            onDismiss = { showApiKeyDialog = false }
        )
    }

    if (showHistorySheet) {
        ModalBottomSheet(onDismissRequest = { showHistorySheet = false }) {
            ConversationHistoryContent(
                conversations = conversations,
                currentConversationId = currentConversation?.id,
                showArchivedChats = showArchivedChats,
                chatSearchQuery = chatSearchQuery,
                onSelectConversation = { id ->
                    onSelectConversation(id)
                    showHistorySheet = false
                },
                onLockedAccessibilityClick = { conv ->
                    lockedAccessibilityChatTarget = conv
                },
                onCreateNewConversation = {
                    onCreateNewConversation()
                    showHistorySheet = false
                },
                onRenameConversation = { renameTarget = it },
                onExportConversation = onExportConversation,
                onArchiveConversation = onArchiveConversation,
                onDeleteConversation = onDeleteConversation,
                onSetShowArchivedChats = onSetShowArchivedChats,
                onSetChatSearchQuery = onSetChatSearchQuery,
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }
    }

    lockedAccessibilityChatTarget?.let {
        AlertDialog(
            onDismissRequest = { lockedAccessibilityChatTarget = null },
            icon = {
                Icon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = strings.agentChatLockedTitle,
                    tint = MaterialTheme.colorScheme.primary
                )
            },
            title = { Text(strings.agentChatLockedTitle) },
            text = { Text(strings.agentChatLockedMessage) },
            confirmButton = {
                Button(
                    onClick = {
                        lockedAccessibilityChatTarget = null
                        showHistorySheet = false
                        onNavigateToAgentScreen()
                    },
                    modifier = Modifier.testTag("locked_chat_go_to_agent_button")
                ) {
                    Text(strings.agentGoToAgentScreen)
                }
            },
            dismissButton = {
                TextButton(onClick = { lockedAccessibilityChatTarget = null }) {
                    Text(strings.close)
                }
            },
            modifier = Modifier.testTag("accessibility_chat_locked_dialog")
        )
    }

    renameTarget?.let { conv ->
        var titleInput by remember(conv.id) { mutableStateOf(conv.title) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text(strings.renameChat) },
            text = {
                OutlinedTextField(
                    value = titleInput,
                    onValueChange = { titleInput = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    onRenameConversation(conv.id, titleInput)
                    renameTarget = null
                }) {
                    Text(strings.save)
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text(strings.cancel) }
            }
        )
    }

    exportedChatText?.let { exported ->
        AlertDialog(
            onDismissRequest = onClearExportedChat,
            title = { Text(strings.exportChat) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()).height(260.dp)) {
                    Text(exported, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                Button(onClick = {
                    clipboard.setText(AnnotatedString(exported))
                    onClearExportedChat()
                }) {
                    Text(strings.copy)
                }
            },
            dismissButton = {
                OutlinedButton(onClick = {
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, exported)
                    }
                    runCatching { context.startActivity(Intent.createChooser(shareIntent, strings.exportChat)) }
                    onClearExportedChat()
                }) {
                    Text(strings.exportChat)
                }
            }
        )
    }

    textSelectionTarget?.let { selectedText ->
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { textSelectionTarget = null },
            sheetState = sheetState,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            containerColor = MaterialTheme.colorScheme.surface,
            modifier = Modifier.testTag("select_text_sheet")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.TextFields,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = strings.selectText,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = strings.selectTextHint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(selectedText))
                            onShowSnackbar(strings.copied)
                            textSelectionTarget = null
                        },
                        modifier = Modifier.testTag("select_text_copy_all_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = strings.copy
                        )
                    }
                    IconButton(
                        onClick = { textSelectionTarget = null },
                        modifier = Modifier.testTag("select_text_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = strings.close
                        )
                    }
                }

                HorizontalDivider(color = agentColors.cardBorder.copy(alpha = 0.45f))

                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    border = BorderStroke(1.dp, agentColors.cardBorder.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 100.dp, max = 420.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp)
                    ) {
                        SelectionContainer {
                            Text(
                                text = selectedText,
                                style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 26.sp),
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("select_text_content")
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FloatingPromptComposer(
    inputText: String,
    onInputChange: (String) -> Unit,
    placeholder: String,
    attachedImages: List<AttachedImageItem>,
    attachedFileHints: List<String>,
    hasFullStorageAccess: Boolean,
    isGenerating: Boolean,
    isCompactPhone: Boolean,
    onRemoveAttachedImage: (String) -> Unit,
    onRemoveAttachedFileHint: (String) -> Unit,
    onLaunchStorageAccess: () -> Unit,
    onPickImage: () -> Unit,
    onPickFile: () -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current
    val canSend = inputText.isNotBlank() || attachedImages.isNotEmpty() || attachedFileHints.isNotEmpty()
    val sendContainerColor by animateColorAsState(
        targetValue = when {
            isGenerating -> agentColors.destructive
            canSend -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.surfaceVariant
        },
        animationSpec = tween(200),
        label = "send_bg"
    )

    Surface(
        shape = RoundedCornerShape(26.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 4.dp,
        shadowElevation = 10.dp,
        border = BorderStroke(1.dp, agentColors.cardBorder.copy(alpha = 0.75f)),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = if (isCompactPhone) 10.dp else 14.dp,
                    end = if (isCompactPhone) 10.dp else 14.dp,
                    top = 6.dp,
                    bottom = 6.dp
                )
        ) {
            AnimatedVisibility(
                visible = attachedImages.isNotEmpty() || attachedFileHints.isNotEmpty(),
                enter = fadeIn() + slideInVertically(),
                exit = fadeOut() + slideOutVertically()
            ) {
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    attachedImages.forEach { img ->
                        InputChip(
                            selected = true,
                            onClick = { onRemoveAttachedImage(img.id) },
                            label = { Text(img.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            trailingIcon = {
                                Icon(Icons.Default.Close, contentDescription = strings.delete, modifier = Modifier.size(14.dp))
                            }
                        )
                    }
                    attachedFileHints.forEach { hint ->
                        InputChip(
                            selected = true,
                            onClick = { onRemoveAttachedFileHint(hint) },
                            label = {
                                Text(
                                    hint.substringAfter('[').substringBefore(']'),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            trailingIcon = {
                                Icon(Icons.Default.Close, contentDescription = strings.delete, modifier = Modifier.size(14.dp))
                            }
                        )
                    }
                }
            }

            // Borderless prompt text field inside the floating card
            TextField(
                value = inputText,
                onValueChange = onInputChange,
                placeholder = {
                    Text(
                        text = placeholder,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                    )
                },
                minLines = 1,
                maxLines = 5,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    disabledContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("chat_message_input")
            )

            // Bottom corner action strip inside the floating composer:
            // Storage + Image + File directly beside Send/Stop at bottom-end corner
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End
            ) {
                IconButton(
                    onClick = onLaunchStorageAccess,
                    modifier = Modifier.testTag("attach_folder_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.FolderOpen,
                        contentDescription = strings.attachFolder,
                        tint = if (hasFullStorageAccess) agentColors.verified else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                IconButton(
                    onClick = onPickImage,
                    modifier = Modifier.testTag("attach_image_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Image,
                        contentDescription = strings.attachImage,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                IconButton(
                    onClick = onPickFile,
                    modifier = Modifier.testTag("attach_file_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.AttachFile,
                        contentDescription = strings.attachFile,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(Modifier.width(4.dp))

                if (isGenerating) {
                    FilledIconButton(
                        onClick = onStop,
                        shape = CircleShape,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = sendContainerColor,
                            contentColor = Color.White
                        ),
                        modifier = Modifier.testTag("stop_generation_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Stop,
                            contentDescription = strings.stop,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                } else {
                    FilledIconButton(
                        onClick = onSend,
                        enabled = canSend,
                        shape = CircleShape,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = sendContainerColor,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                        ),
                        modifier = Modifier.testTag("send_message_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = strings.send,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ConversationHistoryContent(
    conversations: List<ConversationEntity>,
    currentConversationId: String?,
    showArchivedChats: Boolean,
    chatSearchQuery: String,
    onSelectConversation: (String) -> Unit,
    onLockedAccessibilityClick: (ConversationEntity) -> Unit,
    onCreateNewConversation: () -> Unit,
    onRenameConversation: (ConversationEntity) -> Unit,
    onExportConversation: (String) -> Unit,
    onArchiveConversation: (String, Boolean) -> Unit,
    onDeleteConversation: (String) -> Unit,
    onSetShowArchivedChats: (Boolean) -> Unit,
    onSetChatSearchQuery: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(strings.chatHistory, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            Button(onClick = onCreateNewConversation) {
                Text(strings.newChat, maxLines = 1)
            }
        }
        OutlinedTextField(
            value = chatSearchQuery,
            onValueChange = onSetChatSearchQuery,
            label = { Text(strings.searchChats) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.clickable { onSetShowArchivedChats(!showArchivedChats) }
        ) {
            Checkbox(checked = showArchivedChats, onCheckedChange = onSetShowArchivedChats)
            Text(strings.showArchived, style = MaterialTheme.typography.bodyMedium)
        }

        if (conversations.isEmpty()) {
            Text(strings.noChatsYet, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .heightIn(min = 120.dp, max = 380.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                conversations.forEach { conv ->
                    val isAccessibility = conv.isAccessibilitySession
                    val isSelected = !isAccessibility && conv.id == currentConversationId
                    Card(
                        onClick = {
                            if (isAccessibility) onLockedAccessibilityClick(conv)
                            else onSelectConversation(conv.id)
                        },
                        colors = CardDefaults.cardColors(
                            containerColor = when {
                                isSelected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
                                isAccessibility -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
                                else -> MaterialTheme.colorScheme.surfaceVariant
                            }
                        ),
                        border = if (isAccessibility) {
                            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f))
                        } else null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag(if (isAccessibility) "accessibility_history_item_${conv.id}" else "history_item_${conv.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (isAccessibility) {
                                        Icon(
                                            imageVector = Icons.Default.TouchApp,
                                            contentDescription = strings.agentAccessibilityChatBadge,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    Text(
                                        text = conv.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (isAccessibility) {
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Lock,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(11.dp)
                                                )
                                                Text(
                                                    text = strings.agentAccessibilityChatBadge,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        text = conv.modelId,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            IconButton(onClick = { onRenameConversation(conv) }) {
                                Icon(Icons.Default.DriveFileRenameOutline, contentDescription = strings.renameChat, modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = { onExportConversation(conv.id) }) {
                                Icon(Icons.Default.Share, contentDescription = strings.exportChat, modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = { onArchiveConversation(conv.id, !conv.isArchived) }) {
                                Icon(
                                    if (conv.isArchived) Icons.Default.Unarchive else Icons.Default.Archive,
                                    contentDescription = if (conv.isArchived) strings.unarchiveChat else strings.archiveChat,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(onClick = { onDeleteConversation(conv.id) }) {
                                Icon(Icons.Default.Delete, contentDescription = strings.deleteChat, tint = agentColors.destructive, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun AssistantHeaderRow(
    modelLabel: String,
    copyText: String
) {
    val strings = LocalAppStrings.current
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
            modifier = Modifier.size(24.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
        Text(
            text = modelLabel,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Surface(
            onClick = {
                clipboard.setText(AnnotatedString(copyText))
                copied = true
            },
            shape = RoundedCornerShape(8.dp),
            color = Color.Transparent
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = if (copied) Icons.Default.Check else Icons.Default.ContentCopy,
                    contentDescription = strings.copy,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp)
                )
                if (copied) {
                    Text(
                        text = strings.copied,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun ChatMessageItem(
    message: MessageEntity,
    fallbackModelId: String,
    isAutoResumeEnabled: Boolean,
    animationsEnabled: Boolean = true,
    onRetryFailedMessage: () -> Unit,
    onSwitchProviderModel: () -> Unit,
    onOpenSettings: () -> Unit,
    onCopyUserMessage: (String) -> Unit,
    onShareUserMessage: (String) -> Unit,
    onSelectUserMessageText: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val toolCards = remember(message.toolCallsJson) { parseToolCards(message.toolCallsJson) }
    val citations = remember(message.citationsJson) { parseCitations(message.citationsJson) }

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
                isAutoResumeEnabled = isAutoResumeEnabled,
                modifier = modifier.fillMaxWidth()
            )
        }

        message.role == "user" -> {
            val haptic = LocalHapticFeedback.current
            var showUserMenu by remember(message.id) { mutableStateOf(false) }
            val bubbleShape = RoundedCornerShape(
                topStart = 20.dp,
                topEnd = 20.dp,
                bottomStart = 20.dp,
                bottomEnd = 6.dp
            )

            Box(
                modifier = modifier.fillMaxWidth(),
                contentAlignment = Alignment.CenterEnd
            ) {
                Box {
                    Surface(
                        shape = bubbleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        tonalElevation = 1.dp,
                        modifier = Modifier
                            .widthIn(max = 560.dp)
                            .clip(bubbleShape)
                            .combinedClickable(
                                onClick = {},
                                onLongClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    showUserMenu = true
                                }
                            )
                            .testTag("user_message_bubble_${message.id}")
                    ) {
                        Text(
                            text = message.content,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                        )
                    }

                    DropdownMenu(
                        expanded = showUserMenu,
                        onDismissRequest = { showUserMenu = false },
                        shape = RoundedCornerShape(16.dp),
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 6.dp,
                        shadowElevation = 8.dp,
                        modifier = Modifier.testTag("user_message_menu")
                    ) {
                        DropdownMenuItem(
                            text = { Text(strings.selectText) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.TextFields,
                                    contentDescription = strings.selectText,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            },
                            onClick = {
                                showUserMenu = false
                                onSelectUserMessageText(message.content)
                            },
                            modifier = Modifier.testTag("message_action_select_text")
                        )
                        DropdownMenuItem(
                            text = { Text(strings.copy) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.ContentCopy,
                                    contentDescription = strings.copy,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            },
                            onClick = {
                                showUserMenu = false
                                onCopyUserMessage(message.content)
                            },
                            modifier = Modifier.testTag("message_action_copy")
                        )
                        DropdownMenuItem(
                            text = { Text(strings.share) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Share,
                                    contentDescription = strings.share,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            },
                            onClick = {
                                showUserMenu = false
                                onShareUserMessage(message.content)
                            },
                            modifier = Modifier.testTag("message_action_share")
                        )
                    }
                }
            }
        }

        else -> {
            // Borderless modern AI response directly on canvas (no message frame)
            Column(
                modifier = modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AssistantHeaderRow(
                    modelLabel = message.modelId?.takeIf { it.isNotBlank() } ?: fallbackModelId,
                    copyText = message.content
                )

                if (toolCards.isNotEmpty()) {
                    CompletedToolsSummarySection(
                        toolCards = toolCards,
                        animationsEnabled = animationsEnabled
                    )
                }

                MarkdownRenderer(
                    markdown = message.content,
                    textColor = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.fillMaxWidth()
                )

                if (citations.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        citations.forEach { cit ->
                            AssistChip(
                                onClick = {
                                    val check = SecurityGuards.validateWebUrl(cit.url)
                                    if (check is SecurityGuards.UrlValidationResult.Valid) {
                                        runCatching {
                                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(check.normalizedUrl)))
                                        }
                                    }
                                },
                                label = {
                                    Text(
                                        text = cit.domain.ifBlank { cit.title.take(24) },
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                },
                                leadingIcon = {
                                    Icon(Icons.Default.Language, contentDescription = null, modifier = Modifier.size(14.dp))
                                }
                            )
                        }
                    }
                }

                if (message.tokenInput > 0 || message.tokenOutput > 0) {
                    val badge = if (message.isEstimatedTokens) strings.estimatedBadge else strings.realUsageBadge
                    val tokSummary = BidiUtils.isolateLtrToken("${message.tokenInput}+${message.tokenOutput} tok", isRtl)
                    Text(
                        text = "$tokSummary • $badge",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                    )
                }
            }
        }
    }
}

private fun parseToolCards(json: String?): List<ToolCardUi> {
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

private fun parseCitations(json: String?): List<CitationItem> {
    if (json.isNullOrBlank()) return emptyList()
    val arr = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
    return (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        CitationItem(
            title = o.optString("title"),
            url = o.optString("url"),
            domain = o.optString("domain"),
            snippet = o.optString("snippet")
        )
    }
}
