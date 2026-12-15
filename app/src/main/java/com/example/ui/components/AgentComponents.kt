package com.example.ui.components

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.KeyOff
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.ai.models.AgentErrorCategory
import com.example.ai.models.CapabilityRegistry
import com.example.ai.models.CustomApiProtocol
import com.example.ai.models.FriendlyAgentError
import com.example.ai.models.ProviderType
import com.example.data.db.ProviderConnectionEntity
import com.example.localization.BidiUtils
import com.example.localization.LocalAppStrings
import com.example.planning.AgentActivityUiState
import com.example.planning.AgentStage
import com.example.planning.ToolCardUi
import com.example.security.SecurityGuards
import com.example.tool.engine.ApprovalRequestUi
import com.example.tool.engine.RiskLevel
import com.example.ui.parseAvailableModels
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalAgentColors
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AgentErrorCard(
    error: FriendlyAgentError,
    onRetry: (() -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
    onSwitchProviderModel: (() -> Unit)? = null,
    isAutoResumeEnabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current
    var showDetails by remember { mutableStateOf(false) }

    val accentColor = when (error.category) {
        AgentErrorCategory.RATE_LIMITED,
        AgentErrorCategory.TIMEOUT,
        AgentErrorCategory.PERMISSION_DENIED -> agentColors.warning
        else -> agentColors.destructive
    }
    val icon = when (error.category) {
        AgentErrorCategory.NETWORK_OFFLINE -> Icons.Default.WifiOff
        AgentErrorCategory.TIMEOUT -> Icons.Default.HourglassEmpty
        AgentErrorCategory.AUTH_FAILED -> Icons.Default.KeyOff
        AgentErrorCategory.SERVER_ERROR -> Icons.Default.CloudOff
        AgentErrorCategory.PERMISSION_DENIED -> Icons.Default.Lock
        else -> Icons.Default.ErrorOutline
    }
    val hasCheckpoint = error.checkpointStepCount > 0 || !error.checkpointTaskId.isNullOrBlank()

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = accentColor.copy(alpha = 0.09f),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("agent_error_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = accentColor.copy(alpha = 0.16f)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = error.title,
                        tint = accentColor,
                        modifier = Modifier.padding(8.dp).size(20.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = error.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = accentColor
                    )
                    Text(
                        text = error.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            if (error.suggestion.isNotBlank()) {
                Text(
                    text = error.suggestion,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (hasCheckpoint || (error.autoResumeWhenOnline && isAutoResumeEnabled)) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.38f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = buildString {
                            if (error.checkpointStepCount > 0) {
                                append("${strings.checkpointSavedPrefix}: ${error.checkpointStepCount}")
                            }
                            if (error.autoResumeWhenOnline && isAutoResumeEnabled) {
                                if (isNotEmpty()) append(" • ")
                                append(strings.autoResumeWaitingBanner)
                            }
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (onRetry != null && error.canRetry) {
                    FilledTonalButton(
                        onClick = onRetry,
                        modifier = Modifier.testTag("error_retry_button")
                    ) {
                        Icon(
                            imageVector = if (hasCheckpoint) Icons.Default.PlayArrow else Icons.Default.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(if (hasCheckpoint) strings.resumeFromCheckpointAction else strings.retryAction)
                    }
                }
                if (onSwitchProviderModel != null && error.supportsProviderSwitch) {
                    OutlinedButton(
                        onClick = onSwitchProviderModel,
                        modifier = Modifier.testTag("error_switch_model_button")
                    ) {
                        Icon(Icons.Default.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(strings.switchModelOrKeyAction)
                    }
                }
                if (onOpenSettings != null && error.openSettingsHint) {
                    OutlinedButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.testTag("error_settings_button")
                    ) {
                        Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(strings.openSettingsAction)
                    }
                }
                if (error.technicalDetails.isNotBlank()) {
                    TextButton(onClick = { showDetails = !showDetails }) {
                        Text(strings.technicalDetailsLabel)
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            imageVector = if (showDetails) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            AnimatedVisibility(visible = showDetails && error.technicalDetails.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = agentColors.codeBackground,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = error.technicalDetails,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun AgentActivityCard(
    activity: AgentActivityUiState,
    animationsEnabled: Boolean,
    modifier: Modifier = Modifier
) {
    if (!activity.isActive) return
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current
    var expanded by remember { mutableStateOf(false) }
    var elapsedSec by remember(activity.startedAtMs) { mutableLongStateOf(0L) }

    LaunchedEffect(activity.startedAtMs, activity.isActive) {
        while (activity.isActive && activity.startedAtMs > 0L) {
            elapsedSec = ((System.currentTimeMillis() - activity.startedAtMs) / 1000L).coerceAtLeast(0L)
            delay(500L)
        }
    }

    val stageLabel = when (activity.stage) {
        AgentStage.IDLE -> ""
        AgentStage.ANALYZING -> strings.stageAnalyzing
        AgentStage.DISCOVERING -> strings.stageDiscovering
        AgentStage.PLANNING -> strings.stagePlanning
        AgentStage.SELECTING_TOOL -> strings.stageSelectingTool
        AgentStage.EXECUTING_TOOL -> strings.stageExecutingTool
        AgentStage.WAITING_APPROVAL -> strings.stageWaitingApproval
        AgentStage.RECEIVING_RESULT -> strings.stageReceivingResult
        AgentStage.VERIFYING -> strings.stageVerifying
        AgentStage.PREPARING_RESPONSE -> strings.stagePreparingResponse
        AgentStage.WAITING_RETRY_BACKOFF -> activity.statusNote?.takeIf { it.isNotBlank() } ?: strings.stageWaitingRetryBackoff
        AgentStage.WAITING_NETWORK -> activity.statusNote?.takeIf { it.isNotBlank() } ?: strings.stageWaitingNetwork
        AgentStage.WAITING_QUOTA -> activity.statusNote?.takeIf { it.isNotBlank() } ?: strings.stageWaitingQuota
    }

    val pulseAlpha = if (animationsEnabled) {
        val transition = rememberInfiniteTransition(label = "stage_pulse")
        val a by transition.animateFloat(
            initialValue = 0.65f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse),
            label = "alpha"
        )
        a
    } else 1f

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("agent_activity_card"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clickable { expanded = !expanded }
            ) {
                Icon(
                    imageVector = Icons.Default.Psychology,
                    contentDescription = strings.agentActivityTitle,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp).alpha(pulseAlpha)
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stageLabel,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    val note = activity.statusNote?.takeIf { it.isNotBlank() && it != stageLabel }
                    Text(
                        text = if (note != null) "${strings.elapsedLabel}: ${elapsedSec}s • $note" else "${strings.elapsedLabel}: ${elapsedSec}s",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) strings.hideDetails else strings.showDetails
                )
            }
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(3.dp),
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = strings.backgroundServiceRunning,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
            AnimatedVisibility(visible = expanded && activity.currentToolCards.isNotEmpty()) {
                Column(
                    modifier = Modifier.padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    activity.currentToolCards.forEach { card ->
                        ToolCallCard(card = card)
                    }
                }
            }
            if (activity.pendingApproval != null) {
                Spacer(Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = agentColors.warning.copy(alpha = 0.16f)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Lock, contentDescription = null, tint = agentColors.warning, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "${strings.stageWaitingApproval}: ${activity.pendingApproval.displayName}",
                            style = MaterialTheme.typography.labelMedium,
                            color = agentColors.warning
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun CompletedToolsSummarySection(
    toolCards: List<ToolCardUi>,
    animationsEnabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    if (toolCards.isEmpty()) return
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var expanded by remember(toolCards.firstOrNull()?.callId, toolCards.size) { mutableStateOf(false) }

    val failedCount = remember(toolCards) {
        toolCards.count { it.status == "FAILED" || it.status == "CANCELLED" }
    }
    val allCompleted = remember(toolCards, failedCount) {
        failedCount == 0 && toolCards.all { it.status == "COMPLETED" }
    }
    val totalMs = remember(toolCards) {
        toolCards.sumOf { it.durationMs.coerceAtLeast(0L) }
    }
    val durationToken = remember(totalMs, isRtl) {
        val raw = if (totalMs >= 1000L) {
            String.format(Locale.US, "%.1fs", totalMs / 1000.0)
        } else {
            "${totalMs}ms"
        }
        BidiUtils.isolateLtrToken(raw, isRtl)
    }
    val countLabel = if (toolCards.size == 1) {
        strings.toolsSingleExecutedLabel
    } else {
        strings.toolsExecutedSummaryFormat.replace("{count}", toolCards.size.toString())
    }
    val toolNamesPreview = remember(toolCards) {
        toolCards.joinToString(" • ") { it.description.ifBlank { it.toolId } }
    }
    val statusTint = when {
        failedCount > 0 -> agentColors.destructive
        allCompleted -> agentColors.verified
        else -> agentColors.info
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Surface(
            onClick = { expanded = !expanded },
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.52f),
            border = BorderStroke(1.dp, statusTint.copy(alpha = 0.30f)),
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("completed_tools_summary_bar")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(statusTint.copy(alpha = 0.14f))
                ) {
                    Icon(
                        imageVector = when {
                            failedCount > 0 -> Icons.Default.Error
                            allCompleted -> Icons.Default.CheckCircle
                            else -> Icons.Default.Build
                        },
                        contentDescription = countLabel,
                        tint = statusTint,
                        modifier = Modifier.size(16.dp)
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "$countLabel • $durationToken",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (failedCount > 0) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = agentColors.destructive.copy(alpha = 0.14f)
                            ) {
                                Text(
                                    text = strings.toolsFailedCountSuffix.replace("{count}", failedCount.toString()),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = agentColors.destructive,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = toolNamesPreview,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) strings.hideDetails else strings.showDetails,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        AnimatedVisibility(
            visible = expanded,
            enter = if (animationsEnabled) fadeIn(tween(180)) + expandVertically(tween(200)) else fadeIn(tween(0)),
            exit = if (animationsEnabled) fadeOut(tween(140)) + shrinkVertically(tween(180)) else fadeOut(tween(0))
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                toolCards.forEach { card ->
                    ToolCallCard(card = card)
                }
            }
        }
    }
}

@Composable
fun ToolCallCard(
    card: ToolCardUi,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current
    var expanded by remember { mutableStateOf(false) }

    val statusColor = when (card.status) {
        "COMPLETED" -> agentColors.verified
        "FAILED", "CANCELLED" -> agentColors.destructive
        "WAITING_FOR_APPROVAL" -> agentColors.warning
        else -> agentColors.info
    }
    val statusLabel = when (card.status) {
        "PENDING" -> strings.toolStatusPending
        "RUNNING" -> strings.toolStatusRunning
        "WAITING_FOR_APPROVAL" -> strings.toolStatusWaitingApproval
        "VERIFYING" -> strings.toolStatusVerifying
        "COMPLETED" -> strings.toolStatusCompleted
        "FAILED" -> strings.toolStatusFailed
        "CANCELLED" -> strings.toolStatusCancelled
        else -> card.status
    }
    val verifyLabel = when (card.verificationStatus) {
        "VERIFIED" -> strings.verificationVerified
        "VERIFIED_WITH_WARNINGS" -> strings.verificationWarnings
        "FAILED" -> strings.verificationFailed
        else -> strings.verificationNotVerified
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .clickable { expanded = !expanded }
            .testTag("tool_call_card_${card.toolId}")
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = when {
                        card.toolId == "terminal_exec" && card.status !in setOf("FAILED", "CANCELLED") -> Icons.Default.Terminal
                        card.status == "COMPLETED" -> Icons.Default.CheckCircle
                        card.status == "FAILED" || card.status == "CANCELLED" -> Icons.Default.Error
                        else -> Icons.Default.Build
                    },
                    contentDescription = statusLabel,
                    tint = statusColor,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = card.description,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "$statusLabel • ${card.durationMs}ms • $verifyLabel",
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColor
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = strings.viewDetails,
                    modifier = Modifier.size(18.dp)
                )
            }
            if (card.summary.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = card.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (expanded) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            AnimatedVisibility(visible = expanded) {
                if (card.toolId == "terminal_exec") {
                    val clipboard = LocalClipboardManager.current
                    val parsedArgs = remember(card.argumentsPreview) {
                        runCatching { JSONObject(card.argumentsPreview) }.getOrNull()
                    }
                    val parsedOut = remember(card.outputPreview) {
                        runCatching { JSONObject(card.outputPreview) }.getOrNull()
                    }
                    val cmdText = parsedOut?.optString("command")?.ifBlank { null }
                        ?: parsedArgs?.optString("command")?.ifBlank { null }
                        ?: card.argumentsPreview
                    val cwdText = parsedOut?.optString("cwd")?.ifBlank { null } ?: "~"
                    val stdoutText = parsedOut?.optString("stdout") ?: card.outputPreview
                    val stderrText = parsedOut?.optString("stderr").orEmpty()

                    Column(modifier = Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        HorizontalDivider()
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = agentColors.codeBackground,
                                border = BorderStroke(1.dp, agentColors.cardBorder),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = "agent-sh : $cwdText",
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Icon(
                                            imageVector = Icons.Default.ContentCopy,
                                            contentDescription = strings.copy,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier
                                                .size(16.dp)
                                                .clickable {
                                                    clipboard.setText(AnnotatedString("$ $cmdText\n$stdoutText"))
                                                }
                                        )
                                    }
                                    Column(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                                        Text(
                                            text = "$ $cmdText",
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                fontFamily = JetBrainsMonoFontFamily,
                                                fontWeight = FontWeight.Bold
                                            ),
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        if (stdoutText.isNotBlank()) {
                                            Text(
                                                text = stdoutText,
                                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        if (stderrText.isNotBlank()) {
                                            Text(
                                                text = stderrText,
                                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                                color = agentColors.destructive
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (card.evidenceSummary.isNotBlank()) {
                            Text(
                                text = "${strings.evidenceLabel}: ${card.evidenceSummary}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    Column(modifier = Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        HorizontalDivider()
                        Text("${strings.inputsLabel}:", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        Text(
                            text = card.argumentsPreview.ifBlank { "{}" },
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily)
                        )
                        if (card.evidenceSummary.isNotBlank()) {
                            Text("${strings.evidenceLabel}:", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            Text(card.evidenceSummary, style = MaterialTheme.typography.bodySmall)
                        }
                        if (card.outputPreview.isNotBlank()) {
                            Text("${strings.outputsLabel}:", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            Text(
                                text = card.outputPreview,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ApprovalConfirmationDialog(
    request: ApprovalRequestUi,
    onApprove: () -> Unit,
    onDecline: () -> Unit
) {
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current
    var showArgs by remember { mutableStateOf(false) }
    val isDestructive = request.riskLevel == RiskLevel.DESTRUCTIVE || request.riskLevel == RiskLevel.HIGH_RISK

    AlertDialog(
        onDismissRequest = onDecline,
        icon = {
            Icon(
                imageVector = if (isDestructive) Icons.Default.Warning else Icons.Default.Security,
                contentDescription = strings.approvalTitle,
                tint = if (isDestructive) agentColors.destructive else agentColors.warning
            )
        },
        title = { Text(strings.approvalTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (isDestructive) {
                    Surface(
                        color = agentColors.destructive.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = strings.approvalDestructiveWarning,
                            style = MaterialTheme.typography.labelMedium,
                            color = agentColors.destructive,
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                }
                ApprovalFieldRow(strings.approvalOperation, request.displayName)
                ApprovalFieldRow(strings.approvalTarget, request.target)
                ApprovalFieldRow(strings.approvalPath, request.pathScope)
                ApprovalFieldRow(strings.approvalChangeType, request.changeType)
                ApprovalFieldRow(strings.approvalRiskLevel, request.riskLevel.name)
                ApprovalFieldRow(strings.approvalConsequence, request.consequence)

                TextButton(onClick = { showArgs = !showArgs }) {
                    Text(if (showArgs) strings.hideDetails else strings.viewDetails)
                }
                if (showArgs) {
                    Text(
                        text = request.argumentsPreview,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily)
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onApprove,
                colors = if (isDestructive) {
                    ButtonDefaults.buttonColors(containerColor = agentColors.destructive)
                } else {
                    ButtonDefaults.buttonColors()
                },
                modifier = Modifier.testTag("approve_action_button")
            ) {
                Text(strings.approve)
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDecline,
                modifier = Modifier.testTag("decline_action_button")
            ) {
                Text(strings.cancel)
            }
        }
    )
}

@Composable
private fun ApprovalFieldRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "$label: ",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ProviderModelPickerSheet(
    connections: List<ProviderConnectionEntity>,
    selectedConnectionId: String,
    selectedModelId: String,
    onSelect: (connectionId: String, modelId: String) -> Unit,
    onDismiss: () -> Unit
) {
    val strings = LocalAppStrings.current
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(strings.selectProviderModel, style = MaterialTheme.typography.titleMedium)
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
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = conn.displayName,
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = conn.maskedApiKey,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            models.forEach { mId ->
                                FilterChip(
                                    selected = isSelectedConn && selectedModelId == mId,
                                    onClick = {
                                        onSelect(conn.id, mId)
                                        onDismiss()
                                    },
                                    label = { Text(mId) }
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddEditProviderDialog(
    initialConnection: ProviderConnectionEntity? = null,
    onSave: (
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
    onDismiss: () -> Unit
) {
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current
    val initialType = remember(initialConnection?.id) {
        initialConnection?.providerType?.let { runCatching { ProviderType.valueOf(it) }.getOrNull() }
    }
    var selectedType by remember(initialConnection?.id) {
        mutableStateOf(initialType ?: ProviderType.GEMINI_KEY)
    }
    var customProtocol by remember(initialConnection?.id) {
        mutableStateOf(CustomApiProtocol.fromEndpointPath(initialConnection?.customEndpointPath))
    }
    var displayName by remember(initialConnection?.id) {
        mutableStateOf(initialConnection?.displayName ?: selectedType.displayName)
    }
    var hasCustomDisplayName by remember(initialConnection?.id) {
        mutableStateOf(
            initialConnection != null &&
                initialType != null &&
                initialConnection.displayName != initialType.displayName
        )
    }
    var rawApiKey by remember(initialConnection?.id) { mutableStateOf("") }
    var baseUrl by remember(initialConnection?.id) {
        mutableStateOf(initialConnection?.baseUrl ?: selectedType.defaultBaseUrl)
    }
    var endpointPath by remember(initialConnection?.id) {
        mutableStateOf(
            CustomApiProtocol.stripPrefix(initialConnection?.customEndpointPath)
                .ifBlank {
                    if (selectedType == ProviderType.CUSTOM) customProtocol.defaultEndpointPath else "chat/completions"
                }
        )
    }
    var defaultModel by remember(initialConnection?.id) {
        mutableStateOf(
            if (initialConnection != null) {
                CapabilityRegistry.normalizeModelId(selectedType, initialConnection.defaultModelId)
            } else if (selectedType == ProviderType.CUSTOM) {
                ""
            } else {
                selectedType.defaultModels.first()
            }
        )
    }
    var fallbackModel by remember(initialConnection?.id) {
        mutableStateOf(initialConnection?.fallbackModelId.orEmpty())
    }
    var setAsDefault by remember(initialConnection?.id) {
        mutableStateOf(initialConnection?.isDefault ?: false)
    }
    var validationError by remember(initialConnection?.id) { mutableStateOf<String?>(null) }

    val ltrTextStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (initialConnection != null) strings.editProviderConnection else strings.addProviderConnection
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ProviderType.entries.forEach { pt ->
                        FilterChip(
                            selected = selectedType == pt,
                            onClick = {
                                if (pt != selectedType) {
                                    val prevType = selectedType
                                    selectedType = pt
                                    validationError = null
                                    if (!hasCustomDisplayName ||
                                        displayName.isBlank() ||
                                        displayName == prevType.displayName ||
                                        displayName == initialConnection?.displayName
                                    ) {
                                        displayName = if (pt == initialType && initialConnection != null) {
                                            initialConnection.displayName
                                        } else {
                                            pt.displayName
                                        }
                                    }
                                    baseUrl = if (pt == initialType && initialConnection != null) {
                                        initialConnection.baseUrl
                                    } else {
                                        pt.defaultBaseUrl
                                    }
                                    if (pt == ProviderType.CUSTOM) {
                                        customProtocol = if (pt == initialType && initialConnection != null) {
                                            CustomApiProtocol.fromEndpointPath(initialConnection.customEndpointPath)
                                        } else {
                                            CustomApiProtocol.OPENAI
                                        }
                                        endpointPath = if (pt == initialType && initialConnection != null) {
                                            CustomApiProtocol.stripPrefix(initialConnection.customEndpointPath)
                                                .ifBlank { customProtocol.defaultEndpointPath }
                                        } else {
                                            customProtocol.defaultEndpointPath
                                        }
                                    } else if (pt == ProviderType.OPENAI_COMPATIBLE || pt == ProviderType.OPENROUTER) {
                                        endpointPath = if (pt == initialType && initialConnection != null) {
                                            CustomApiProtocol.stripPrefix(initialConnection.customEndpointPath)
                                                .ifBlank { "chat/completions" }
                                        } else {
                                            "chat/completions"
                                        }
                                    }
                                    defaultModel = if (pt == initialType && initialConnection != null) {
                                        CapabilityRegistry.normalizeModelId(pt, initialConnection.defaultModelId)
                                    } else if (pt == ProviderType.CUSTOM) {
                                        ""
                                    } else {
                                        pt.defaultModels.first()
                                    }
                                    fallbackModel = if (pt == initialType && initialConnection != null) {
                                        initialConnection.fallbackModelId
                                    } else if (pt == ProviderType.CUSTOM) {
                                        ""
                                    } else {
                                        pt.defaultModels.getOrNull(1).orEmpty()
                                    }
                                }
                            },
                            label = { Text(pt.displayName, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("provider_type_chip_${pt.name.lowercase()}")
                        )
                    }
                }

                if (selectedType == ProviderType.CUSTOM) {
                    Text(
                        text = strings.customProtocolLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        CustomApiProtocol.entries.forEach { proto ->
                            FilterChip(
                                selected = customProtocol == proto,
                                onClick = {
                                    val prevProto = customProtocol
                                    customProtocol = proto
                                    if (endpointPath.isBlank() || endpointPath == prevProto.defaultEndpointPath) {
                                        endpointPath = proto.defaultEndpointPath
                                    }
                                },
                                label = { Text(proto.displayName, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.testTag("custom_protocol_${proto.name.lowercase()}")
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = displayName,
                    onValueChange = {
                        displayName = it
                        hasCustomDisplayName = it.isNotBlank() &&
                            it != selectedType.displayName &&
                            it != initialConnection?.displayName
                    },
                    label = { Text(strings.connectionName) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("provider_display_name_input")
                )

                val apiKeyHint = if (selectedType == initialType) {
                    initialConnection?.maskedApiKey?.takeIf { it.isNotBlank() }
                        ?: if (selectedType.requiresApiKey) strings.providerNotConfigured else strings.optionalBadge
                } else {
                    if (selectedType.requiresApiKey) strings.providerNotConfigured else strings.optionalBadge
                }
                val apiKeyLabelText = if (selectedType.requiresApiKey) {
                    "${strings.apiKeyLabel} ($apiKeyHint)"
                } else {
                    "${strings.apiKeyOptionalLabel} ($apiKeyHint)"
                }
                OutlinedTextField(
                    value = rawApiKey,
                    onValueChange = { rawApiKey = it },
                    label = { Text(apiKeyLabelText) },
                    supportingText = if (selectedType == ProviderType.GEMINI_KEY) {
                        { Text(strings.geminiApiKeyHint) }
                    } else null,
                    textStyle = ltrTextStyle,
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("provider_api_key_input")
                )

                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = {
                        baseUrl = it
                        validationError = null
                    },
                    label = { Text(strings.baseUrlLabel) },
                    placeholder = if (selectedType == ProviderType.CUSTOM) {
                        { Text("https://api.example.com/v1") }
                    } else null,
                    textStyle = ltrTextStyle,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("provider_base_url_input")
                )

                if (selectedType == ProviderType.CUSTOM ||
                    selectedType == ProviderType.OPENAI_COMPATIBLE ||
                    selectedType == ProviderType.OPENROUTER
                ) {
                    OutlinedTextField(
                        value = endpointPath,
                        onValueChange = { endpointPath = it },
                        label = { Text(strings.endpointPathLabel) },
                        textStyle = ltrTextStyle,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("provider_endpoint_path_input")
                    )
                }

                if (selectedType != ProviderType.CUSTOM &&
                    selectedType != ProviderType.OPENAI_COMPATIBLE &&
                    selectedType.defaultModels.isNotEmpty()
                ) {
                    Text(
                        text = strings.defaultModelLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        selectedType.defaultModels.forEach { presetModel ->
                            FilterChip(
                                selected = defaultModel == presetModel,
                                onClick = {
                                    defaultModel = presetModel
                                    validationError = null
                                },
                                label = { Text(presetModel, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = defaultModel,
                    onValueChange = {
                        defaultModel = it
                        validationError = null
                    },
                    label = { Text(strings.defaultModelLabel) },
                    placeholder = if (selectedType == ProviderType.CUSTOM) {
                        { Text("e.g. gpt-4o-mini, deepseek-chat, gemini-2.5-flash") }
                    } else null,
                    textStyle = ltrTextStyle,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("provider_default_model_input")
                )

                OutlinedTextField(
                    value = fallbackModel,
                    onValueChange = { fallbackModel = it },
                    label = { Text(strings.fallbackModelLabel) },
                    textStyle = ltrTextStyle,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("provider_fallback_model_input")
                )

                validationError?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = agentColors.destructive,
                        modifier = Modifier.testTag("provider_validation_error")
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable { setAsDefault = !setAsDefault }
                ) {
                    Checkbox(checked = setAsDefault, onCheckedChange = { setAsDefault = it })
                    Text(strings.setDefaultProvider, style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmedUrl = baseUrl.trim().ifBlank { selectedType.defaultBaseUrl }
                    val allowHttp = selectedType == ProviderType.CUSTOM || selectedType == ProviderType.OPENAI_COMPATIBLE
                    if (trimmedUrl.isBlank() ||
                        SecurityGuards.validateWebUrl(trimmedUrl, allowHttpForCustomApi = allowHttp) is SecurityGuards.UrlValidationResult.Invalid
                    ) {
                        validationError = strings.customBaseUrlRequiredError
                        return@Button
                    }
                    val trimmedModel = defaultModel.trim()
                    if (selectedType == ProviderType.CUSTOM && trimmedModel.isBlank()) {
                        validationError = strings.modelIdRequiredError
                        return@Button
                    }
                    val finalEndpointPath = if (selectedType == ProviderType.CUSTOM) {
                        CustomApiProtocol.encode(customProtocol, endpointPath)
                    } else {
                        CustomApiProtocol.stripPrefix(endpointPath).ifBlank { "chat/completions" }
                    }
                    onSave(
                        initialConnection?.id,
                        selectedType,
                        displayName.trim().ifBlank { selectedType.displayName },
                        rawApiKey.ifBlank { null },
                        trimmedUrl,
                        finalEndpointPath,
                        trimmedModel.ifBlank { selectedType.defaultModels.first() },
                        setAsDefault,
                        fallbackModel.trim()
                    )
                    onDismiss()
                },
                modifier = Modifier.testTag("save_provider_button")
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
fun rememberFullStorageAccessLauncher(
    buildIntent: () -> Intent,
    onPermissionResult: () -> Unit
): () -> Unit {
    val context = LocalContext.current
    val settingsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        onPermissionResult()
    }
    val legacyPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        onPermissionResult()
    }
    return {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                settingsLauncher.launch(buildIntent())
            }.onFailure {
                runCatching {
                    settingsLauncher.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                }.onFailure {
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }
            }
        } else {
            legacyPermLauncher.launch(
                arrayOf(
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                )
            )
        }
    }
}
