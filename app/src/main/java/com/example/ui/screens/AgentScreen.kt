package com.example.ui.screens

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.accessibility.AgentOverlayMode
import com.example.localization.LocalAppStrings
import com.example.ui.theme.LocalAgentColors
import kotlinx.coroutines.delay

@Composable
fun AgentScreen(
    isAccessibilityEnabled: Boolean,
    isAccessibilityConnected: Boolean,
    overlayMode: AgentOverlayMode,
    accessibilityChatsCount: Int,
    animationsEnabled: Boolean,
    onBuildAccessibilitySettingsIntent: () -> Intent,
    onBuildAppSettingsIntent: () -> Intent,
    onRefreshCapabilities: () -> Unit,
    onStartPreparing: () -> Boolean,
    onFinishPreparing: () -> Unit,
    onCancelPreparing: () -> Unit,
    onStopOverlay: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current
    val context = LocalContext.current

    var showPermissionGuide by remember { mutableStateOf(false) }

    val settingsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        onRefreshCapabilities()
    }

    val isReady = isAccessibilityEnabled && isAccessibilityConnected
    val isPreparing = overlayMode == AgentOverlayMode.PREPARING
    val isOverlayRunning = overlayMode == AgentOverlayMode.ACTIVE_EXPANDED ||
        overlayMode == AgentOverlayMode.ACTIVE_MINIMIZED

    if (isPreparing) {
        BackHandler {
            onCancelPreparing()
        }
    }

    LaunchedEffect(overlayMode, isAccessibilityConnected) {
        if (overlayMode == AgentOverlayMode.PREPARING) {
            delay(1150L)
            if (isAccessibilityConnected) {
                onFinishPreparing()
            } else {
                onCancelPreparing()
                showPermissionGuide = true
            }
        }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "agent_circle_anim")
    val sweepRotation by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1050, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "prep_rotation"
    )
    val idlePulse by infiniteTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.045f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "idle_pulse"
    )

    val buttonScale by animateFloatAsState(
        targetValue = when {
            isPreparing -> 0.96f
            isOverlayRunning -> 1.0f
            else -> if (animationsEnabled && isReady) idlePulse else 1.0f
        },
        animationSpec = tween(220),
        label = "circle_scale"
    )

    val circleColor by animateColorAsState(
        targetValue = when {
            isOverlayRunning -> agentColors.destructive
            isPreparing -> MaterialTheme.colorScheme.secondary
            isReady -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.surfaceVariant
        },
        animationSpec = tween(260),
        label = "circle_color"
    )

    val circleContentColor by animateColorAsState(
        targetValue = when {
            isOverlayRunning -> Color.White
            isPreparing -> MaterialTheme.colorScheme.onSecondary
            isReady -> MaterialTheme.colorScheme.onPrimary
            else -> MaterialTheme.colorScheme.onSurface
        },
        animationSpec = tween(260),
        label = "circle_content_color"
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 620.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // Header + Status Badge
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = strings.agentScreenTitle,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = strings.agentScreenSubtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )

                val badgeTint = when {
                    isOverlayRunning -> agentColors.verified
                    isReady -> agentColors.verified
                    else -> agentColors.warning
                }
                val badgeLabel = when {
                    isOverlayRunning -> strings.agentOverlayRunningBadge
                    isReady -> strings.agentPermissionStatusReady
                    else -> strings.agentPermissionStatusMissing
                }

                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = badgeTint.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, badgeTint.copy(alpha = 0.35f)),
                    modifier = Modifier.testTag("agent_permission_status_badge")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = if (isReady || isOverlayRunning) Icons.Default.CheckCircle else Icons.Default.AccessibilityNew,
                            contentDescription = null,
                            tint = badgeTint,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = badgeLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = badgeTint
                        )
                    }
                }
            }

            Spacer(Modifier.height(4.dp))

            // Centerpiece Circular Start / Preparing / Stop Button
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(228.dp)
                    .padding(8.dp)
            ) {
                val trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.28f)
                val sweepBrush = Brush.sweepGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.primary,
                        MaterialTheme.colorScheme.secondary,
                        agentColors.info,
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                        MaterialTheme.colorScheme.primary
                    )
                )

                Canvas(modifier = Modifier.fillMaxSize()) {
                    val strokePx = 6.dp.toPx()
                    val inset = strokePx / 2f + 2.dp.toPx()
                    val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
                    val topLeft = Offset(inset, inset)

                    drawArc(
                        color = trackColor,
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = 2.5.dp.toPx())
                    )

                    if (isPreparing) {
                        drawArc(
                            brush = sweepBrush,
                            startAngle = if (animationsEnabled) sweepRotation else 0f,
                            sweepAngle = 250f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = strokePx, cap = StrokeCap.Round)
                        )
                    } else if (isOverlayRunning) {
                        drawArc(
                            color = agentColors.destructive.copy(alpha = 0.85f),
                            startAngle = if (animationsEnabled) sweepRotation else 0f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round)
                        )
                    }
                }

                Surface(
                    onClick = {
                        when {
                            isOverlayRunning -> onStopOverlay()
                            isPreparing -> onCancelPreparing()
                            !isReady -> showPermissionGuide = true
                            else -> {
                                val started = onStartPreparing()
                                if (!started) {
                                    showPermissionGuide = true
                                }
                            }
                        }
                    },
                    shape = CircleShape,
                    color = circleColor,
                    contentColor = circleContentColor,
                    tonalElevation = 6.dp,
                    shadowElevation = 10.dp,
                    border = BorderStroke(
                        width = 1.5.dp,
                        color = when {
                            isReady && !isPreparing && !isOverlayRunning ->
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                            else -> Color.White.copy(alpha = 0.16f)
                        }
                    ),
                    modifier = Modifier
                        .size(176.dp)
                        .scale(buttonScale)
                        .testTag("agent_start_circle_button")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = when {
                                isOverlayRunning -> Icons.Default.Stop
                                isPreparing -> Icons.Default.TouchApp
                                else -> Icons.Default.PlayArrow
                            },
                            contentDescription = when {
                                isOverlayRunning -> strings.agentActiveStopLabel
                                isPreparing -> strings.agentPreparingLabel
                                else -> strings.agentStartButton
                            },
                            modifier = Modifier.size(46.dp)
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = when {
                                isOverlayRunning -> strings.agentActiveStopLabel
                                isPreparing -> strings.agentPreparingLabel
                                else -> strings.agentStartButton
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }

            // Quick Accessibility Chat count + Settings shortcut row
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                    border = BorderStroke(1.dp, agentColors.cardBorder.copy(alpha = 0.6f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.TouchApp,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = strings.agentActiveChatsCountFormat.replace("{count}", accessibilityChatsCount.toString()),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                OutlinedButton(
                    onClick = {
                        runCatching { settingsLauncher.launch(onBuildAccessibilitySettingsIntent()) }
                    },
                    modifier = Modifier.testTag("agent_open_accessibility_settings_chip")
                ) {
                    Icon(
                        imageVector = Icons.Default.Settings,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(strings.agentOpenAccessibilitySettings)
                }
            }

            // Explanatory Description Cards below Start Circle
            AgentInfoCard(
                icon = Icons.Default.Info,
                iconTint = MaterialTheme.colorScheme.primary,
                title = strings.agentHowItWorksTitle,
                body = strings.agentHowItWorksDesc,
                borderColor = agentColors.cardBorder
            )

            AgentInfoCard(
                icon = Icons.Default.Security,
                iconTint = agentColors.verified,
                title = strings.agentPrivacyNoteTitle,
                body = strings.agentPrivacyNoteDesc,
                borderColor = agentColors.cardBorder
            )

            Spacer(Modifier.height(16.dp))
        }
    }

    if (showPermissionGuide) {
        AlertDialog(
            onDismissRequest = { showPermissionGuide = false },
            icon = {
                Icon(
                    imageVector = Icons.Default.AccessibilityNew,
                    contentDescription = strings.agentGuideTitle,
                    tint = MaterialTheme.colorScheme.primary
                )
            },
            title = {
                Text(
                    text = strings.agentGuideTitle,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = strings.agentGuideBody,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = strings.agentPrivacyNoteDesc,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showPermissionGuide = false
                        runCatching { settingsLauncher.launch(onBuildAccessibilitySettingsIntent()) }
                            .onFailure {
                                runCatching { context.startActivity(onBuildAccessibilitySettingsIntent()) }
                            }
                    },
                    modifier = Modifier.testTag("guide_open_accessibility_settings_button")
                ) {
                    Text(strings.agentOpenAccessibilitySettings)
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(
                        onClick = {
                            runCatching { settingsLauncher.launch(onBuildAppSettingsIntent()) }
                                .onFailure {
                                    runCatching { context.startActivity(onBuildAppSettingsIntent()) }
                                }
                        },
                        modifier = Modifier.testTag("guide_open_app_info_button")
                    ) {
                        Text(strings.agentOpenAppInfo)
                    }
                    TextButton(onClick = { showPermissionGuide = false }) {
                        Text(strings.close)
                    }
                }
            },
            modifier = Modifier.testTag("accessibility_guide_dialog")
        )
    }
}

@Composable
private fun AgentInfoCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconTint: Color,
    title: String,
    body: String,
    borderColor: Color
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
        ),
        border = BorderStroke(1.dp, borderColor.copy(alpha = 0.65f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.Top
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = iconTint.copy(alpha = 0.14f),
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
