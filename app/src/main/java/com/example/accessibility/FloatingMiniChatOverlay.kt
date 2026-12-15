package com.example.accessibility

import android.content.Context
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AddComment
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.ai.models.AgentErrorMapper
import com.example.ai.models.CapabilityRegistry
import com.example.ai.models.FriendlyAgentError
import com.example.ai.models.ProviderType
import com.example.data.db.ConversationEntity
import com.example.data.db.MessageEntity
import com.example.localization.LocalAppStrings
import com.example.planning.ToolCardUi
import com.example.settings.AgentSettingsState
import com.example.tool.engine.ApprovalRequestUi
import com.example.tool.engine.RiskLevel
import com.example.ui.AgentAppContainer
import com.example.ui.components.AgentActivityCard
import com.example.ui.components.AgentErrorCard
import com.example.ui.components.CompletedToolsSummarySection
import com.example.ui.components.MarkdownRenderer
import com.example.ui.parseAvailableModels
import com.example.ui.theme.LocalAgentColors
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import org.json.JSONArray
import kotlin.math.hypot
import kotlin.math.roundToInt

@Composable
fun FloatingMiniChatOverlay(
    appContext: Context,
    overlayMode: AgentOverlayMode,
    onMinimize: () -> Unit,
    onExpand: () -> Unit,
    onStopAgentMode: () -> Unit
) {
    val container = remember(appContext) { AgentAppContainer.getInstance(appContext) }
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current
    val scope = rememberCoroutineScope()

    val settings by container.settingsRepo.settingsFlow.collectAsState(initial = AgentSettingsState())
    val allConversations by remember(container) {
        container.database.conversationDao().observeConversations(false)
    }.collectAsState(initial = emptyList())
    val accessibilityConversations = remember(allConversations) {
        allConversations.filter { it.isAccessibilitySession }
    }
    val selectedAccId by container.currentAccessibilityConversationId.collectAsState()
    val activeConversation = remember(accessibilityConversations, selectedAccId) {
        accessibilityConversations.firstOrNull { it.id == selectedAccId }
            ?: accessibilityConversations.firstOrNull()
    }
    val activeConvId = activeConversation?.id
    val messagesFlow = remember(activeConvId, container) {
        if (activeConvId == null) flowOf(emptyList())
        else container.database.conversationDao().observeMessages(activeConvId)
    }
    val messages by messagesFlow.collectAsState(initial = emptyList())
    val connections by container.providerRepository.connectionsFlow.collectAsState(initial = emptyList())
    val activity by container.orchestrator.activity.collectAsState()

    val activeConnection = remember(connections, activeConversation?.providerConnectionId) {
        connections.firstOrNull { it.id == activeConversation?.providerConnectionId }
            ?: connections.firstOrNull { it.isDefault }
            ?: connections.firstOrNull()
    }
    val activeProviderType = remember(activeConnection?.providerType) {
        activeConnection?.providerType?.let { runCatching { ProviderType.valueOf(it) }.getOrNull() }
            ?: ProviderType.GEMINI_KEY
    }
    val activeModelId = remember(activeProviderType, activeConversation?.modelId, activeConnection?.defaultModelId) {
        CapabilityRegistry.normalizeModelId(
            activeProviderType,
            activeConversation?.modelId?.ifBlank { activeConnection?.defaultModelId.orEmpty() }
                ?: activeConnection?.defaultModelId ?: "gemini-2.5-flash"
        )
    }
    val missingApiKey = connections.isNotEmpty() && (
        activeConnection == null ||
            activeConnection.baseUrl.isBlank() ||
            (activeProviderType.requiresApiKey && activeConnection.encryptedApiKey.isBlank())
        )

    if (overlayMode == AgentOverlayMode.ACTIVE_MINIMIZED) {
        MinimizedAgentPill(
            isWorking = activity.isActive,
            statusNote = activity.statusNote,
            pendingApproval = activity.pendingApproval,
            animationsEnabled = settings.animationsEnabled,
            onExpand = onExpand,
            onStopAgentMode = onStopAgentMode,
            onResolveApproval = { approved -> container.orchestrator.resolvePendingApproval(approved) }
        )
        return
    }

    var inputText by remember { mutableStateOf("") }
    var showHistoryPanel by remember { mutableStateOf(false) }
    var showProviderPanel by remember { mutableStateOf(false) }
    var pendingResumeErrorId by remember { mutableStateOf<String?>(null) }
    var inlineBanner by remember { mutableStateOf<String?>(null) }

    val listState = rememberLazyListState()
    val isCurrentChatActive = activity.isActive && (
        activity.activeConversationId == null || activity.activeConversationId == activeConvId
        )

    LaunchedEffect(activeConvId, messages.size, isCurrentChatActive, activity.streamingText.length) {
        val target = messages.size + if (isCurrentChatActive) 1 else 0
        if (target > 0) {
            runCatching { listState.scrollToItem(target - 1) }
        }
    }

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 6.dp,
        shadowElevation = 14.dp,
        border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.42f)),
        modifier = Modifier
            .fillMaxSize()
            .testTag("floating_mini_chat_dock")
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Dock Header
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // Dedicated Top Drag Handle Strip
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(22.dp)
                            .then(rememberOverlayWindowDragModifier())
                            .testTag("mini_chat_drag_handle"),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .width(44.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.42f))
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 10.dp, end = 10.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                            modifier = Modifier
                                .size(30.dp)
                                .then(rememberOverlayWindowDragModifier())
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.TouchApp,
                                    contentDescription = strings.agentMiniChatTitle,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .then(
                                    rememberOverlayWindowDragModifier(
                                        onTap = {
                                            pendingResumeErrorId = null
                                            showProviderPanel = !showProviderPanel
                                            showHistoryPanel = false
                                        }
                                    )
                                )
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = activeConversation?.title ?: strings.agentMiniChatTitle,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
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

                    IconButton(
                        onClick = {
                            showHistoryPanel = !showHistoryPanel
                            showProviderPanel = false
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.History,
                            contentDescription = strings.chatHistory,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    IconButton(
                        onClick = {
                            showHistoryPanel = false
                            showProviderPanel = false
                            scope.launch {
                                container.createAccessibilityConversation(strings.agentMiniChatNewChat)
                            }
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.AddComment,
                            contentDescription = strings.agentMiniChatNewChat,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    IconButton(
                        onClick = onMinimize,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = strings.agentMiniChatMinimize,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    Surface(
                        onClick = onStopAgentMode,
                        shape = RoundedCornerShape(999.dp),
                        color = agentColors.destructive,
                        contentColor = Color.White,
                        modifier = Modifier.testTag("mini_chat_stop_mode_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Stop,
                                contentDescription = strings.agentMiniChatStopMode,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = strings.agentMiniChatStopMode,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                    }
                    }
                }
            }

            HorizontalDivider(color = agentColors.cardBorder.copy(alpha = 0.45f))

            if (missingApiKey) {
                Surface(
                    color = agentColors.warning.copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${activeConnection?.displayName ?: strings.providerLabel}: ${strings.apiKeyRequiredToSend}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = {
                            showProviderPanel = true
                            showHistoryPanel = false
                        }) {
                            Text(strings.selectProviderModel, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }

            inlineBanner?.let { note ->
                Surface(
                    color = agentColors.info.copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = note,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { inlineBanner = null }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.Close, contentDescription = strings.close, modifier = Modifier.size(14.dp))
                        }
                    }
                }
            }

            // Main Dock Content Area
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                when {
                    showHistoryPanel -> {
                        InlineAccessibilityHistoryPanel(
                            conversations = accessibilityConversations,
                            currentConversationId = activeConvId,
                            onSelect = { convId ->
                                container.setCurrentAccessibilityConversationId(convId)
                                showHistoryPanel = false
                            },
                            onNewChat = {
                                scope.launch {
                                    container.createAccessibilityConversation(strings.agentMiniChatNewChat)
                                }
                                showHistoryPanel = false
                            },
                            onDelete = { convId ->
                                scope.launch {
                                    container.database.conversationDao().deleteById(convId)
                                    container.database.memoryDao().deleteForConversation(convId)
                                    if (activeConvId == convId) {
                                        container.setCurrentAccessibilityConversationId(null)
                                    }
                                }
                            },
                            onClose = { showHistoryPanel = false }
                        )
                    }

                    showProviderPanel -> {
                        InlineProviderPickerPanel(
                            connections = connections,
                            selectedConnectionId = activeConnection?.id.orEmpty(),
                            selectedModelId = activeModelId,
                            onSelect = { connId, modelId ->
                                val errId = pendingResumeErrorId
                                pendingResumeErrorId = null
                                showProviderPanel = false
                                val targetConvId = activeConvId
                                if (errId != null && targetConvId != null) {
                                    container.resumeWithProviderAndModel(
                                        convId = targetConvId,
                                        connectionId = connId,
                                        modelId = modelId,
                                        errorMessageId = errId,
                                        settingsSnapshot = settings,
                                        onSnackbar = { inlineBanner = it }
                                    )
                                } else if (targetConvId != null) {
                                    scope.launch {
                                        container.setConversationProviderAndModel(targetConvId, connId, modelId)
                                    }
                                } else {
                                    scope.launch {
                                        val created = container.createAccessibilityConversation(strings.agentMiniChatNewChat)
                                        container.setConversationProviderAndModel(created.id, connId, modelId)
                                    }
                                }
                            },
                            onClose = {
                                pendingResumeErrorId = null
                                showProviderPanel = false
                            }
                        )
                    }

                    messages.isEmpty() && !isCurrentChatActive -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                                modifier = Modifier.size(44.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.TouchApp,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = strings.agentMiniChatEmptyTitle,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = strings.agentMiniChatEmptyDesc,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    else -> {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(messages, key = { it.id }) { msg ->
                                MiniChatMessageRow(
                                    message = msg,
                                    fallbackModelId = activeModelId,
                                    isAutoResumeEnabled = settings.autoResumeOnNetwork,
                                    animationsEnabled = settings.animationsEnabled,
                                    onRetry = {
                                        val cid = activeConvId ?: return@MiniChatMessageRow
                                        container.retryFailedMessage(
                                            convId = cid,
                                            errorMessageId = msg.id,
                                            settingsSnapshot = settings,
                                            onSnackbar = { inlineBanner = it }
                                        )
                                    },
                                    onSwitchProviderModel = {
                                        pendingResumeErrorId = msg.id
                                        showProviderPanel = true
                                    }
                                )
                            }

                            if (isCurrentChatActive) {
                                item(key = "mini_live_activity") {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        AgentActivityCard(
                                            activity = activity,
                                            animationsEnabled = settings.animationsEnabled
                                        )
                                        if (activity.streamingText.isNotBlank()) {
                                            MarkdownRenderer(
                                                markdown = activity.streamingText,
                                                textColor = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Inline Approval Card inside Overlay (avoids WindowManager BadTokenException from Dialogs)
            activity.pendingApproval?.let { req ->
                InlineOverlayApprovalBanner(
                    request = req,
                    onApprove = { container.orchestrator.resolvePendingApproval(true) },
                    onDecline = { container.orchestrator.resolvePendingApproval(false) }
                )
            }

            HorizontalDivider(color = agentColors.cardBorder.copy(alpha = 0.4f))

            // Compact Bottom Composer
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = {
                        Text(
                            text = strings.agentMiniChatPlaceholder,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    minLines = 1,
                    maxLines = 3,
                    textStyle = MaterialTheme.typography.bodyMedium,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent
                    ),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("mini_chat_input")
                )

                if (isCurrentChatActive) {
                    FilledIconButton(
                        onClick = { container.stopGeneration() },
                        shape = CircleShape,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = agentColors.destructive,
                            contentColor = Color.White
                        ),
                        modifier = Modifier
                            .size(44.dp)
                            .testTag("mini_chat_stop_task_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Stop,
                            contentDescription = strings.stop,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                } else {
                    val canSend = inputText.isNotBlank()
                    FilledIconButton(
                        onClick = {
                            val trimmed = inputText.trim()
                            if (trimmed.isEmpty()) return@FilledIconButton
                            if (missingApiKey) {
                                showProviderPanel = true
                                inlineBanner = "${activeConnection?.displayName ?: strings.providerLabel}: ${strings.apiKeyRequiredToSend}"
                                return@FilledIconButton
                            }
                            inputText = ""
                            inlineBanner = null
                            showHistoryPanel = false
                            showProviderPanel = false
                            container.submitUserMessage(
                                initialConvId = activeConvId,
                                trimmedInput = trimmed,
                                attachedImages = emptyList(),
                                fileHints = emptyList(),
                                settingsSnapshot = settings,
                                sessionType = ConversationEntity.SESSION_TYPE_ACCESSIBILITY,
                                onConversationReady = { createdId ->
                                    container.setCurrentAccessibilityConversationId(createdId)
                                },
                                onSnackbar = { msg -> inlineBanner = msg }
                            )
                        },
                        enabled = canSend,
                        shape = CircleShape,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier
                            .size(44.dp)
                            .testTag("mini_chat_send_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = strings.send,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MinimizedAgentPill(
    isWorking: Boolean,
    statusNote: String?,
    pendingApproval: ApprovalRequestUi?,
    animationsEnabled: Boolean,
    onExpand: () -> Unit,
    onStopAgentMode: () -> Unit,
    onResolveApproval: (Boolean) -> Unit
) {
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current
    val pulseAlpha = if (animationsEnabled && isWorking) {
        val transition = rememberInfiniteTransition(label = "pill_pulse")
        val a by transition.animateFloat(
            initialValue = 0.45f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(tween(750, easing = LinearEasing), RepeatMode.Reverse),
            label = "pill_alpha"
        )
        a
    } else 1f

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(horizontal = 12.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
            tonalElevation = 6.dp,
            shadowElevation = 10.dp,
            border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
            modifier = Modifier.testTag("agent_minimized_pill")
        ) {
            Row(
                modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .then(rememberOverlayWindowDragModifier(onTap = onExpand))
                        .padding(horizontal = 4.dp, vertical = 4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.DragIndicator,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                        modifier = Modifier.size(16.dp)
                    )
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .alpha(pulseAlpha)
                            .clip(CircleShape)
                            .background(if (isWorking) agentColors.verified else MaterialTheme.colorScheme.primary)
                    )
                    Text(
                        text = statusNote?.takeIf { it.isNotBlank() }
                            ?: if (isWorking) strings.agentRunningPillWorking else strings.agentRunningPillTapExpand,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 200.dp)
                    )
                    Icon(
                        imageVector = Icons.Default.OpenInFull,
                        contentDescription = strings.agentMiniChatTitle,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(15.dp)
                    )
                }

                Surface(
                    onClick = onStopAgentMode,
                    shape = RoundedCornerShape(999.dp),
                    color = agentColors.destructive,
                    contentColor = Color.White,
                    modifier = Modifier.testTag("minimized_pill_stop_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(Icons.Default.Stop, contentDescription = strings.agentMiniChatStopMode, modifier = Modifier.size(14.dp))
                        Text(
                            text = strings.stop,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        if (pendingApproval != null) {
            InlineOverlayApprovalBanner(
                request = pendingApproval,
                onApprove = { onResolveApproval(true) },
                onDecline = { onResolveApproval(false) },
                modifier = Modifier.widthIn(max = 360.dp)
            )
        }
    }
}

@Composable
private fun InlineOverlayApprovalBanner(
    request: ApprovalRequestUi,
    onApprove: () -> Unit,
    onDecline: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current
    val isDestructive = request.riskLevel == RiskLevel.DESTRUCTIVE || request.riskLevel == RiskLevel.HIGH_RISK
    val tint = if (isDestructive) agentColors.destructive else agentColors.warning

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 4.dp,
        shadowElevation = 6.dp,
        border = BorderStroke(1.2.dp, tint.copy(alpha = 0.55f)),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .testTag("overlay_inline_approval_banner")
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Default.Security, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
                Text(
                    text = "${strings.approvalTitle}: ${request.displayName}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = tint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = request.target.ifBlank { request.consequence },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(
                    onClick = onDecline,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Text(strings.cancel, style = MaterialTheme.typography.labelSmall)
                }
                Button(
                    onClick = onApprove,
                    colors = if (isDestructive) {
                        ButtonDefaults.buttonColors(containerColor = agentColors.destructive)
                    } else ButtonDefaults.buttonColors(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Text(strings.approve, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun InlineAccessibilityHistoryPanel(
    conversations: List<ConversationEntity>,
    currentConversationId: String?,
    onSelect: (String) -> Unit,
    onNewChat: () -> Unit,
    onDelete: (String) -> Unit,
    onClose: () -> Unit
) {
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = strings.chatHistory,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onNewChat) {
                Text(strings.agentMiniChatNewChat, style = MaterialTheme.typography.labelMedium)
            }
            IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.Close, contentDescription = strings.close, modifier = Modifier.size(16.dp))
            }
        }

        if (conversations.isEmpty()) {
            Text(
                text = strings.noChatsYet,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                conversations.forEach { conv ->
                    val selected = conv.id == currentConversationId
                    Card(
                        onClick = { onSelect(conv.id) },
                        colors = CardDefaults.cardColors(
                            containerColor = if (selected) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            }
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.TouchApp,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(conv.title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(conv.modelId, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                            }
                            IconButton(onClick = { onDelete(conv.id) }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Default.Delete, contentDescription = strings.deleteChat, tint = agentColors.destructive, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InlineProviderPickerPanel(
    connections: List<com.example.data.db.ProviderConnectionEntity>,
    selectedConnectionId: String,
    selectedModelId: String,
    onSelect: (connectionId: String, modelId: String) -> Unit,
    onClose: () -> Unit
) {
    val strings = LocalAppStrings.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = strings.selectProviderModel,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.Close, contentDescription = strings.close, modifier = Modifier.size(16.dp))
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            connections.forEach { conn ->
                val models = parseAvailableModels(conn.availableModelsJson).ifEmpty {
                    listOf(conn.defaultModelId)
                }
                val isSelectedConn = conn.id == selectedConnectionId
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (isSelectedConn) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        }
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(conn.displayName, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            models.forEach { mId ->
                                FilterChip(
                                    selected = isSelectedConn && selectedModelId == mId,
                                    onClick = { onSelect(conn.id, mId) },
                                    label = { Text(mId, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniChatMessageRow(
    message: MessageEntity,
    fallbackModelId: String,
    isAutoResumeEnabled: Boolean,
    animationsEnabled: Boolean,
    onRetry: () -> Unit,
    onSwitchProviderModel: () -> Unit
) {
    val strings = LocalAppStrings.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val toolCards = remember(message.toolCallsJson) { parseMiniToolCards(message.toolCallsJson) }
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
                onRetry = onRetry,
                onOpenSettings = null,
                onSwitchProviderModel = onSwitchProviderModel,
                isAutoResumeEnabled = isAutoResumeEnabled,
                modifier = Modifier.fillMaxWidth()
            )
        }

        message.role == "user" -> {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                Surface(
                    shape = RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.widthIn(max = 360.dp)
                ) {
                    Text(
                        text = message.content,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }
        }

        else -> {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = message.modelId?.takeIf { it.isNotBlank() } ?: fallbackModelId,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (toolCards.isNotEmpty()) {
                    CompletedToolsSummarySection(
                        toolCards = toolCards,
                        animationsEnabled = animationsEnabled
                    )
                }
                MarkdownRenderer(
                    markdown = message.content,
                    textColor = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

private fun parseMiniToolCards(json: String?): List<ToolCardUi> {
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

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun rememberOverlayWindowDragModifier(
    onTap: (() -> Unit)? = null
): Modifier {
    val context = LocalContext.current
    val touchSlop = remember(context) {
        ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    }
    val currentOnTap by rememberUpdatedState(onTap)
    var downRawX by remember { mutableFloatStateOf(0f) }
    var downRawY by remember { mutableFloatStateOf(0f) }
    var startWinX by remember { mutableIntStateOf(0) }
    var startWinY by remember { mutableIntStateOf(0) }
    var isDragging by remember { mutableStateOf(false) }

    return Modifier.pointerInteropFilter { event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                val (wx, wy) = AgentAccessibilityController.getMiniChatWindowPosition()
                startWinX = wx
                startWinY = wy
                isDragging = false
                true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (!isDragging && hypot(dx, dy) > touchSlop) {
                    isDragging = true
                }
                if (isDragging) {
                    AgentAccessibilityController.moveMiniChatWindow(
                        (startWinX + dx).roundToInt(),
                        (startWinY + dy).roundToInt()
                    )
                }
                true
            }
            MotionEvent.ACTION_UP -> {
                if (!isDragging) {
                    currentOnTap?.invoke()
                }
                isDragging = false
                true
            }
            MotionEvent.ACTION_CANCEL -> {
                isDragging = false
                true
            }
            else -> false
        }
    }
}
