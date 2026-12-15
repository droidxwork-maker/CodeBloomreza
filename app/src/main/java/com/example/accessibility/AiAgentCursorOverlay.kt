package com.example.accessibility

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.localization.LocalAppStrings
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.roundToInt

@Composable
fun AiAgentCursorOverlay(
    cursorState: AgentCursorUiState,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val density = LocalDensity.current

    // Force LTR layout direction at the overlay root so Box TopStart always maps to physical (0, 0) top-left,
    // matching screen pixel coordinates even when the app language is RTL (Persian / Arabic).
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(
            modifier = modifier.fillMaxSize(),
            contentAlignment = Alignment.TopStart
        ) {
            val maxW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            val maxH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
            val centerX = maxW / 2f
            val centerY = maxH * 0.44f

            val animX = remember { Animatable(centerX) }
            val animY = remember { Animatable(centerY) }
            val rippleProgress = remember { Animatable(0f) }
            var rippleActive by remember { mutableFloatStateOf(0f) }
            var wasVisible by remember { mutableStateOf(false) }
            val trailOffsets = remember { mutableStateListOf<Offset>() }

            var pillWidthPx by remember { mutableIntStateOf(0) }
            var pillHeightPx by remember { mutableIntStateOf(0) }

            LaunchedEffect(cursorState.xPx, cursorState.yPx, cursorState.visible, centerX, centerY, maxW, maxH) {
                if (!cursorState.visible) {
                    wasVisible = false
                    trailOffsets.clear()
                    animX.snapTo(centerX)
                    animY.snapTo(centerY)
                    return@LaunchedEffect
                }

                val safeTargetX = cursorState.xPx.coerceIn(4f, (maxW - 4f).coerceAtLeast(4f))
                val safeTargetY = cursorState.yPx.coerceIn(4f, (maxH - 4f).coerceAtLeast(4f))

                if (!wasVisible) {
                    animX.snapTo(centerX)
                    animY.snapTo(centerY)
                    wasVisible = true
                    if (hypot(safeTargetX - centerX, safeTargetY - centerY) > 4f) {
                        val tx = launch {
                            animX.animateTo(
                                targetValue = safeTargetX,
                                animationSpec = tween(durationMillis = 165, easing = FastOutSlowInEasing)
                            )
                        }
                        val ty = launch {
                            animY.animateTo(
                                targetValue = safeTargetY,
                                animationSpec = tween(durationMillis = 165, easing = FastOutSlowInEasing)
                            )
                        }
                        tx.join()
                        ty.join()
                    } else {
                        animX.snapTo(safeTargetX)
                        animY.snapTo(safeTargetY)
                    }
                } else {
                    val tx = launch {
                        animX.animateTo(
                            targetValue = safeTargetX,
                            animationSpec = tween(durationMillis = 140, easing = FastOutSlowInEasing)
                        )
                    }
                    val ty = launch {
                        animY.animateTo(
                            targetValue = safeTargetY,
                            animationSpec = tween(durationMillis = 140, easing = FastOutSlowInEasing)
                        )
                    }
                    tx.join()
                    ty.join()
                }
            }

            LaunchedEffect(cursorState.visible) {
                if (!cursorState.visible) {
                    trailOffsets.clear()
                    return@LaunchedEffect
                }
                snapshotFlow { Offset(animX.value, animY.value) }
                    .collect { pos ->
                        val last = trailOffsets.lastOrNull()
                        if (last == null || hypot(pos.x - last.x, pos.y - last.y) >= 18f) {
                            trailOffsets.add(pos)
                            if (trailOffsets.size > 4) {
                                trailOffsets.removeAt(0)
                            }
                        }
                    }
            }

            LaunchedEffect(trailOffsets.size, cursorState.visible) {
                if (!cursorState.visible) return@LaunchedEffect
                if (trailOffsets.isNotEmpty()) {
                    delay(110L)
                    if (trailOffsets.isNotEmpty()) {
                        trailOffsets.removeAt(0)
                    }
                }
            }

            LaunchedEffect(cursorState.clickPulseId) {
                if (cursorState.clickPulseId > 0L) {
                    rippleActive = 1f
                    rippleProgress.snapTo(0f)
                    rippleProgress.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing)
                    )
                    delay(50L)
                    rippleActive = 0f
                }
            }

            val pressScale by animateFloatAsState(
                targetValue = if (cursorState.isPressed) 0.86f else 1f,
                animationSpec = tween(durationMillis = 80),
                label = "cursor_press_scale"
            )

            val isThinkingOrInspecting = cursorState.status == AgentCursorStatus.THINKING ||
                cursorState.status == AgentCursorStatus.INSPECTING

            val infiniteTransition = rememberInfiniteTransition(label = "cursor_living_motion")
            val ambientHoverDp by infiniteTransition.animateFloat(
                initialValue = -2.2f,
                targetValue = 2.2f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 900, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "cursor_ambient_hover"
            )
            val dotPulse by infiniteTransition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 650, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "cursor_dot_pulse"
            )

            val hoverOffsetPx = if (isThinkingOrInspecting && !cursorState.isPressed) {
                with(density) { ambientHoverDp.dp.toPx() }
            } else {
                0f
            }

            val pointerColor = MaterialTheme.colorScheme.primary
            val badgeContainer = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.94f)
            val badgeContent = MaterialTheme.colorScheme.inverseOnSurface

            val rippleHalfPx = with(density) { 22.dp.toPx() }
            val arrowSizePx = with(density) { 26.dp.toPx() }
            val edgeMarginPx = with(density) { 8.dp.toPx() }
            val pillGapPx = with(density) { 24.dp.toPx() }
            val pillLeftGapPx = with(density) { 6.dp.toPx() }
            val pillVerticalOffsetPx = with(density) { 12.dp.toPx() }

            val statusLabel = when (cursorState.status) {
                AgentCursorStatus.THINKING -> strings.agentCursorThinking
                AgentCursorStatus.INSPECTING -> strings.agentCursorInspecting
                AgentCursorStatus.CLICK -> {
                    val extra = cursorState.actionLabel.takeIf {
                        it.isNotBlank() && !it.equals("Click", ignoreCase = true)
                    }
                    if (extra != null) "${strings.agentCursorClick}: $extra" else strings.agentCursorClick
                }
                AgentCursorStatus.TYPE -> strings.agentCursorType
                AgentCursorStatus.SCROLL -> strings.agentCursorScroll
                AgentCursorStatus.HOLD -> {
                    val extra = cursorState.actionLabel.takeIf {
                        it.isNotBlank() &&
                            !it.equals("Hold", ignoreCase = true) &&
                            !it.equals("Click", ignoreCase = true)
                    }
                    if (extra != null) "${strings.agentCursorHold}: $extra" else strings.agentCursorHold
                }
                AgentCursorStatus.SWIPE -> strings.agentCursorSwipe
                AgentCursorStatus.IDLE -> cursorState.actionLabel
            }
            val badgeText = if (statusLabel.isNotBlank()) "AI Agent • $statusLabel" else "AI Agent"

            AnimatedVisibility(
                visible = cursorState.visible,
                enter = fadeIn(tween(150)) + scaleIn(initialScale = 0.72f, animationSpec = tween(165)),
                exit = fadeOut(tween(180)) + scaleOut(targetScale = 0.72f, animationSpec = tween(180))
            ) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopStart
                ) {
                    val tipX = animX.value.coerceIn(2f, (maxW - 2f).coerceAtLeast(2f))
                    val tipY = (animY.value + hoverOffsetPx).coerceIn(2f, (maxH - 2f).coerceAtLeast(2f))

                    // Subtle fading motion wake while the cursor glides across the screen
                    val trailingDots = if (trailOffsets.size > 1) trailOffsets.dropLast(1) else emptyList()
                    if (trailingDots.isNotEmpty()) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val total = trailingDots.size.coerceAtLeast(1)
                            trailingDots.forEachIndexed { idx, pt ->
                                val frac = (idx + 1).toFloat() / total.toFloat()
                                drawCircle(
                                    color = pointerColor.copy(alpha = 0.24f * frac),
                                    radius = (2.2f + 2.0f * frac).dp.toPx(),
                                    center = pt
                                )
                            }
                        }
                    }

                    // Click ripple ring centered strictly at the pointer tip (tipX, tipY)
                    if (rippleActive > 0f) {
                        val rp = rippleProgress.value
                        Canvas(
                            modifier = Modifier
                                .size(44.dp)
                                .absoluteOffset {
                                    IntOffset(
                                        x = (tipX - rippleHalfPx).roundToInt(),
                                        y = (tipY - rippleHalfPx).roundToInt()
                                    )
                                }
                        ) {
                            val radius = 6.dp.toPx() + (16.dp.toPx() * rp)
                            drawCircle(
                                color = pointerColor.copy(alpha = (1f - rp) * 0.65f),
                                radius = radius,
                                center = Offset(rippleHalfPx, rippleHalfPx),
                                style = Stroke(width = 2.5.dp.toPx())
                            )
                        }
                    }

                    // Crisp mouse arrow whose tip sits strictly at (tipX, tipY);
                    // if clicking right against the right edge, flip horizontally inward while keeping the tip at (tipX, tipY).
                    val flipArrowLeft = tipX > (maxW - arrowSizePx - edgeMarginPx)
                    Canvas(
                        modifier = Modifier
                            .size(26.dp)
                            .absoluteOffset {
                                IntOffset(
                                    x = tipX.roundToInt(),
                                    y = tipY.roundToInt()
                                )
                            }
                            .graphicsLayer {
                                transformOrigin = TransformOrigin(0f, 0f)
                                scaleX = if (flipArrowLeft) -pressScale else pressScale
                                scaleY = pressScale
                            }
                    ) {
                        val arrowPath = Path().apply {
                            moveTo(2f, 2f)
                            lineTo(2f, size.height * 0.84f)
                            lineTo(size.width * 0.34f, size.height * 0.64f)
                            lineTo(size.width * 0.56f, size.height * 0.95f)
                            lineTo(size.width * 0.74f, size.height * 0.85f)
                            lineTo(size.width * 0.52f, size.height * 0.54f)
                            lineTo(size.width * 0.86f, size.height * 0.50f)
                            close()
                        }
                        drawPath(
                            path = arrowPath,
                            color = Color.White,
                            style = Stroke(
                                width = 3.5.dp.toPx(),
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round
                            )
                        )
                        drawPath(
                            path = arrowPath,
                            color = pointerColor
                        )
                    }

                    // "AI Agent • ..." status pill positioned dynamically inside screen bounds:
                    // sits to the right by default, and flips cleanly to the left when near the right side of the screen.
                    val measuredW = pillWidthPx.toFloat().coerceAtLeast(with(density) { 110.dp.toPx() })
                    val measuredH = pillHeightPx.toFloat().coerceAtLeast(with(density) { 26.dp.toPx() })
                    val fitsOnRight = !flipArrowLeft && (tipX + pillGapPx + measuredW <= maxW - edgeMarginPx)
                    val rawPillX = if (fitsOnRight) {
                        tipX + pillGapPx
                    } else {
                        val anchorLeftX = if (flipArrowLeft) tipX - arrowSizePx else tipX
                        anchorLeftX - measuredW - pillLeftGapPx
                    }
                    val maxPillX = (maxW - measuredW - edgeMarginPx).coerceAtLeast(edgeMarginPx)
                    val clampedPillX = rawPillX.coerceIn(edgeMarginPx, maxPillX)

                    val rawPillY = if (tipY + pillVerticalOffsetPx + measuredH <= maxH - edgeMarginPx) {
                        tipY + pillVerticalOffsetPx
                    } else {
                        tipY - measuredH - pillLeftGapPx
                    }
                    val maxPillY = (maxH - measuredH - edgeMarginPx).coerceAtLeast(edgeMarginPx)
                    val clampedPillY = rawPillY.coerceIn(edgeMarginPx, maxPillY)

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = badgeContainer,
                        shadowElevation = 6.dp,
                        border = BorderStroke(1.dp, pointerColor.copy(alpha = 0.65f)),
                        modifier = Modifier
                            .onSizeChanged {
                                pillWidthPx = it.width
                                pillHeightPx = it.height
                            }
                            .absoluteOffset {
                                IntOffset(
                                    x = clampedPillX.roundToInt(),
                                    y = clampedPillY.roundToInt()
                                )
                            }
                            .widthIn(max = 220.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            val dotAlpha = if (isThinkingOrInspecting) 0.48f + 0.52f * dotPulse else 1f
                            val dotScale = if (isThinkingOrInspecting) 0.88f + 0.38f * dotPulse else 1f
                            Surface(
                                shape = CircleShape,
                                color = pointerColor.copy(alpha = dotAlpha),
                                modifier = Modifier
                                    .size(6.dp)
                                    .graphicsLayer {
                                        scaleX = dotScale
                                        scaleY = dotScale
                                    }
                            ) {}
                            AnimatedContent(
                                targetState = badgeText,
                                transitionSpec = {
                                    fadeIn(tween(110)) togetherWith fadeOut(tween(90))
                                },
                                label = "cursor_badge_text"
                            ) { animatedLabel ->
                                Text(
                                    text = animatedLabel,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = badgeContent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
