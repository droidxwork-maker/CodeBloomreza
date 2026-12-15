package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.ui.theme.LocalAgentColors
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Immutable
data class AgentTabItem(
    val label: String,
    val testTag: String? = null
)

@Immutable
internal data class IndicatorGeometry(
    val pillLeftPx: Float,
    val pillWidthPx: Float,
    val tabLeftPx: Float,
    val tabWidthPx: Float
)

/**
 * Fixed equal-width TabRow with guaranteed physical-coordinate indicator alignment
 * in both LTR and RTL (Persian / Arabic) layouts.
 */
@Composable
fun AgentTabRow(
    selectedTabIndex: Int,
    tabs: List<AgentTabItem>,
    onSelectTab: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val agentColors = LocalAgentColors.current
    val density = LocalDensity.current

    var containerCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val rawTabCoords = remember(tabs.size) { mutableMapOf<Int, LayoutCoordinates>() }
    val tabRects = remember(tabs.size) { mutableStateMapOf<Int, Pair<Float, Float>>() }
    val labelWidths = remember(tabs.size) { mutableStateMapOf<Int, Float>() }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier.fillMaxWidth()
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .onGloballyPositioned { coords ->
                        containerCoords = coords
                        if (coords.isAttached) {
                            rawTabCoords.forEach { (idx, child) ->
                                if (child.isAttached) {
                                    val left = coords.localPositionOf(child, Offset.Zero).x
                                    tabRects[idx] = left to child.size.width.toFloat()
                                }
                            }
                        }
                    }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    tabs.forEachIndexed { idx, item ->
                        AgentTabButton(
                            label = item.label,
                            selected = selectedTabIndex == idx,
                            onClick = { onSelectTab(idx) },
                            horizontalPadding = 12.dp,
                            onTabPositioned = { coords ->
                                rawTabCoords[idx] = coords
                                val parent = containerCoords
                                if (parent != null && parent.isAttached && coords.isAttached) {
                                    val left = parent.localPositionOf(coords, Offset.Zero).x
                                    tabRects[idx] = left to coords.size.width.toFloat()
                                }
                            },
                            onLabelWidthMeasured = { widthPx ->
                                labelWidths[idx] = widthPx
                            },
                            modifier = Modifier
                                .weight(1f)
                                .let { if (item.testTag != null) it.testTag(item.testTag) else it }
                        )
                    }
                }

                val target = computeIndicatorTarget(
                    selectedTabIndex = selectedTabIndex,
                    tabRect = tabRects[selectedTabIndex],
                    labelWidthPx = labelWidths[selectedTabIndex],
                    minPillWidthPx = with(density) { 28.dp.toPx() },
                    extraLabelPadPx = with(density) { 14.dp.toPx() },
                    edgeMarginPx = with(density) { 16.dp.toPx() }
                )

                RtlSafeIndicatorOverlay(
                    target = target,
                    modifier = Modifier.matchParentSize()
                )
            }

            HorizontalDivider(
                modifier = Modifier.align(Alignment.BottomCenter),
                color = agentColors.cardBorder.copy(alpha = 0.55f)
            )
        }
    }
}

/**
 * Horizontally scrollable TabRow with guaranteed physical-coordinate indicator alignment
 * and RTL-aware auto-centering scroll when switching tabs.
 */
@Composable
fun AgentScrollableTabRow(
    selectedTabIndex: Int,
    tabs: List<AgentTabItem>,
    onSelectTab: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val agentColors = LocalAgentColors.current
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val scrollState = rememberScrollState()

    var containerCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var contentWidthPx by remember { mutableFloatStateOf(0f) }
    var viewportWidthPx by remember { mutableFloatStateOf(0f) }
    val rawTabCoords = remember(tabs.size) { mutableMapOf<Int, LayoutCoordinates>() }
    val tabRects = remember(tabs.size) { mutableStateMapOf<Int, Pair<Float, Float>>() }
    val labelWidths = remember(tabs.size) { mutableStateMapOf<Int, Float>() }

    val target = computeIndicatorTarget(
        selectedTabIndex = selectedTabIndex,
        tabRect = tabRects[selectedTabIndex],
        labelWidthPx = labelWidths[selectedTabIndex],
        minPillWidthPx = with(density) { 28.dp.toPx() },
        extraLabelPadPx = with(density) { 12.dp.toPx() },
        edgeMarginPx = with(density) { 16.dp.toPx() }
    )

    LaunchedEffect(selectedTabIndex, target?.tabLeftPx, target?.tabWidthPx, viewportWidthPx, contentWidthPx, layoutDirection) {
        val currentTarget = target ?: return@LaunchedEffect
        if (scrollState.maxValue <= 0 || viewportWidthPx <= 0f || contentWidthPx <= 0f) return@LaunchedEffect
        val scrollTarget = computeRtlScrollTarget(
            tabLeftPx = currentTarget.tabLeftPx,
            tabWidthPx = currentTarget.tabWidthPx,
            viewportWidthPx = viewportWidthPx,
            contentWidthPx = contentWidthPx,
            maxScrollPx = scrollState.maxValue,
            isRtl = layoutDirection == LayoutDirection.Rtl
        )
        scrollState.animateScrollTo(scrollTarget)
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier.fillMaxWidth()
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .onGloballyPositioned { coords ->
                    viewportWidthPx = coords.size.width.toFloat()
                }
        ) {
            val minTabRowWidth = maxWidth
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(scrollState)
            ) {
                Box(
                    modifier = Modifier
                        .widthIn(min = minTabRowWidth)
                        .onGloballyPositioned { coords ->
                            containerCoords = coords
                            contentWidthPx = coords.size.width.toFloat()
                            if (coords.isAttached) {
                                rawTabCoords.forEach { (idx, child) ->
                                    if (child.isAttached) {
                                        val left = coords.localPositionOf(child, Offset.Zero).x
                                        tabRects[idx] = left to child.size.width.toFloat()
                                    }
                                }
                            }
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        tabs.forEachIndexed { idx, item ->
                            AgentTabButton(
                                label = item.label,
                                selected = selectedTabIndex == idx,
                                onClick = { onSelectTab(idx) },
                                horizontalPadding = 16.dp,
                                onTabPositioned = { coords ->
                                    rawTabCoords[idx] = coords
                                    val parent = containerCoords
                                    if (parent != null && parent.isAttached && coords.isAttached) {
                                        val left = parent.localPositionOf(coords, Offset.Zero).x
                                        tabRects[idx] = left to coords.size.width.toFloat()
                                    }
                                },
                                onLabelWidthMeasured = { widthPx ->
                                    labelWidths[idx] = widthPx
                                },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 84.dp)
                                    .let { if (item.testTag != null) it.testTag(item.testTag) else it }
                            )
                        }
                    }

                    RtlSafeIndicatorOverlay(
                        target = target,
                        modifier = Modifier.matchParentSize()
                    )
                }
            }

            HorizontalDivider(
                modifier = Modifier.align(Alignment.BottomCenter),
                color = agentColors.cardBorder.copy(alpha = 0.55f)
            )
        }
    }
}

@Composable
private fun AgentTabButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    horizontalPadding: Dp,
    onTabPositioned: (LayoutCoordinates) -> Unit,
    onLabelWidthMeasured: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val textColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(durationMillis = 180),
        label = "tab_text_color"
    )
    val interactionSource = remember { MutableInteractionSource() }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true),
                role = Role.Tab,
                onClick = onClick
            )
            .onGloballyPositioned(onTabPositioned)
            .padding(horizontal = horizontalPadding, vertical = 12.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.onGloballyPositioned { coords ->
                onLabelWidthMeasured(coords.size.width.toFloat())
            }
        )
    }
}

internal fun computeIndicatorTarget(
    selectedTabIndex: Int,
    tabRect: Pair<Float, Float>?,
    labelWidthPx: Float?,
    minPillWidthPx: Float,
    extraLabelPadPx: Float,
    edgeMarginPx: Float
): IndicatorGeometry? {
    if (selectedTabIndex < 0 || tabRect == null) return null
    val (tabLeftPx, tabWidthPx) = tabRect
    if (tabWidthPx <= 0f) return null
    val rawPillWidth = (labelWidthPx ?: (tabWidthPx * 0.55f)) + extraLabelPadPx
    val maxPillWidth = (tabWidthPx - edgeMarginPx).coerceAtLeast(minPillWidthPx)
    val pillWidthPx = rawPillWidth.coerceIn(minPillWidthPx, maxPillWidth)
    val pillLeftPx = tabLeftPx + (tabWidthPx - pillWidthPx) / 2f
    return IndicatorGeometry(
        pillLeftPx = pillLeftPx,
        pillWidthPx = pillWidthPx,
        tabLeftPx = tabLeftPx,
        tabWidthPx = tabWidthPx
    )
}

internal fun computeRtlScrollTarget(
    tabLeftPx: Float,
    tabWidthPx: Float,
    viewportWidthPx: Float,
    contentWidthPx: Float,
    maxScrollPx: Int,
    isRtl: Boolean
): Int {
    if (maxScrollPx <= 0 || viewportWidthPx <= 0f || contentWidthPx <= 0f) return 0
    val tabCenter = tabLeftPx + tabWidthPx / 2f
    val raw = if (isRtl) {
        contentWidthPx - viewportWidthPx / 2f - tabCenter
    } else {
        tabCenter - viewportWidthPx / 2f
    }
    return raw.roundToInt().coerceIn(0, maxScrollPx)
}

@Composable
private fun RtlSafeIndicatorOverlay(
    target: IndicatorGeometry?,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val outerLayoutDirection = LocalLayoutDirection.current
    val animLeft = remember { Animatable(0f) }
    val animWidth = remember { Animatable(0f) }
    var initialized by remember(outerLayoutDirection) { mutableStateOf(false) }

    LaunchedEffect(target, outerLayoutDirection) {
        val t = target ?: return@LaunchedEffect
        if (!initialized) {
            animLeft.snapTo(t.pillLeftPx)
            animWidth.snapTo(t.pillWidthPx)
            initialized = true
        } else {
            launch {
                animLeft.animateTo(
                    targetValue = t.pillLeftPx,
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
                )
            }
            launch {
                animWidth.animateTo(
                    targetValue = t.pillWidthPx,
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
                )
            }
        }
    }

    // Always force LTR inside the indicator overlay so physical X coordinates
    // from localPositionOf(Offset.Zero) always track identically in LTR and RTL.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(modifier = modifier) {
            if (initialized && animWidth.value > 0f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .offset { IntOffset(animLeft.value.roundToInt(), 0) }
                        .width(with(density) { animWidth.value.toDp() })
                        .height(3.dp)
                        .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                        .background(MaterialTheme.colorScheme.primary)
                )
            }
        }
    }
}
