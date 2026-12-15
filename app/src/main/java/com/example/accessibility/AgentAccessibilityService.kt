package com.example.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.settings.AgentSettingsState
import com.example.ui.AgentAppContainer
import com.example.ui.theme.MyPersonalAgentTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume

class AgentAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var windowManager: WindowManager? = null
    private var cursorHostView: ComposeView? = null
    private var cursorLifecycle: OverlayComposeLifecycleOwner? = null

    private var miniChatHostView: ComposeView? = null
    private var miniChatLifecycle: OverlayComposeLifecycleOwner? = null
    private var miniChatLayoutParams: WindowManager.LayoutParams? = null
    private var currentMiniChatMode: AgentOverlayMode = AgentOverlayMode.INACTIVE
    private var expandedWindowPos: Pair<Int, Int>? = null
    private var minimizedWindowPos: Pair<Int, Int>? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        AgentAccessibilityController.attachService(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // UI Tree inspection is triggered on-demand by screen_inspect / screen actions.
    }

    override fun onInterrupt() {
        mainHandler.post { detachAllOverlays() }
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        detachAllOverlays()
        AgentAccessibilityController.detachService(this)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        detachAllOverlays()
        AgentAccessibilityController.detachService(this)
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val mode = currentMiniChatMode
        if (miniChatHostView != null && (mode == AgentOverlayMode.ACTIVE_EXPANDED || mode == AgentOverlayMode.ACTIVE_MINIMIZED)) {
            mainHandler.post {
                val existing = miniChatHostView ?: return@post
                val wm = windowManager ?: return@post
                val updated = buildMiniChatLayoutParams(mode, existing)
                miniChatLayoutParams = updated
                runCatching { wm.updateViewLayout(existing, updated) }
            }
        }
    }

    fun syncOverlayState(mode: AgentOverlayMode) {
        mainHandler.post {
            when (mode) {
                AgentOverlayMode.INACTIVE,
                AgentOverlayMode.PREPARING -> detachAllOverlays()
                AgentOverlayMode.ACTIVE_EXPANDED,
                AgentOverlayMode.ACTIVE_MINIMIZED -> {
                    ensureCursorOverlayAttached()
                    ensureMiniChatOverlayAttached(mode)
                }
            }
        }
    }

    private fun screenMetrics(): Pair<Int, Int> {
        val wm = windowManager ?: (getSystemService(Context.WINDOW_SERVICE) as WindowManager)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            bounds.width().coerceAtLeast(320) to bounds.height().coerceAtLeast(480)
        } else {
            @Suppress("DEPRECATION")
            val dm = DisplayMetrics().also { wm.defaultDisplay.getRealMetrics(it) }
            dm.widthPixels.coerceAtLeast(320) to dm.heightPixels.coerceAtLeast(480)
        }
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }

    fun showCursorStatusAtCurrentOrCenter(status: AgentCursorStatus, label: String = "") {
        val applyStatus = {
            val mode = AgentAccessibilityController.overlayMode.value
            if (mode == AgentOverlayMode.ACTIVE_EXPANDED || mode == AgentOverlayMode.ACTIVE_MINIMIZED) {
                val current = AgentAccessibilityController.cursorState.value
                if (current.visible) {
                    AgentAccessibilityController.updateCursor(
                        visible = true,
                        status = status,
                        actionLabel = label,
                        isPressed = false
                    )
                } else {
                    val (screenW, screenH) = screenMetrics()
                    val spawnX = screenW / 2f
                    val spawnY = if (mode == AgentOverlayMode.ACTIVE_EXPANDED) {
                        screenH * 0.25f
                    } else {
                        screenH * 0.44f
                    }
                    AgentAccessibilityController.updateCursor(
                        visible = true,
                        xPx = spawnX,
                        yPx = spawnY,
                        status = status,
                        actionLabel = label,
                        isPressed = false
                    )
                }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            applyStatus()
        } else {
            mainHandler.post(applyStatus)
        }
    }

    @SuppressLint("RtlHardcoded")
    private fun ensureCursorOverlayAttached() {
        if (cursorHostView != null) return
        val wm = windowManager ?: return
        val lifecycleOwner = OverlayComposeLifecycleOwner().also { it.onAttach() }
        val container = AgentAppContainer.getInstance(applicationContext)

        val view = ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setViewTreeLifecycleOwner(lifecycleOwner)
            setViewTreeViewModelStoreOwner(lifecycleOwner)
            setViewTreeSavedStateRegistryOwner(lifecycleOwner)
            setContent {
                val settings by container.settingsRepo.settingsFlow.collectAsState(initial = AgentSettingsState())
                val cursor by AgentAccessibilityController.cursorState.collectAsState()
                MyPersonalAgentTheme(
                    themeMode = settings.themeMode,
                    language = settings.language,
                    fontScale = settings.fontScale,
                    animationsEnabled = settings.animationsEnabled
                ) {
                    AiAgentCursorOverlay(cursorState = cursor)
                }
            }
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            x = 0
            y = 0
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        runCatching {
            wm.addView(view, params)
            cursorHostView = view
            cursorLifecycle = lifecycleOwner
        }.onFailure {
            lifecycleOwner.onDetach()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun ensureMiniChatOverlayAttached(mode: AgentOverlayMode) {
        val wm = windowManager ?: return
        val existing = miniChatHostView
        val params = buildMiniChatLayoutParams(mode, existing)
        if (existing != null) {
            if (currentMiniChatMode != mode) {
                currentMiniChatMode = mode
                miniChatLayoutParams = params
                runCatching { wm.updateViewLayout(existing, params) }
                if (mode == AgentOverlayMode.ACTIVE_MINIMIZED && minimizedWindowPos == null) {
                    existing.post {
                        if (minimizedWindowPos == null && currentMiniChatMode == AgentOverlayMode.ACTIVE_MINIMIZED) {
                            val (screenW, _) = screenMetrics()
                            val viewW = existing.width
                            if (viewW > 0) {
                                val centeredX = ((screenW - viewW) / 2).coerceAtLeast(dpToPx(4))
                                moveMiniChatWindow(centeredX, dpToPx(36))
                            }
                        }
                    }
                }
            }
            return
        }

        val lifecycleOwner = OverlayComposeLifecycleOwner().also { it.onAttach() }
        val container = AgentAppContainer.getInstance(applicationContext)

        val view = ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setViewTreeLifecycleOwner(lifecycleOwner)
            setViewTreeViewModelStoreOwner(lifecycleOwner)
            setViewTreeSavedStateRegistryOwner(lifecycleOwner)
            setOnTouchListener { _, event ->
                if (event.action == MotionEvent.ACTION_OUTSIDE &&
                    AgentAccessibilityController.overlayMode.value == AgentOverlayMode.ACTIVE_EXPANDED
                ) {
                    AgentAccessibilityController.minimizeOverlayForExecution()
                }
                false
            }
            setContent {
                val settings by container.settingsRepo.settingsFlow.collectAsState(initial = AgentSettingsState())
                val overlayMode by AgentAccessibilityController.overlayMode.collectAsState()
                MyPersonalAgentTheme(
                    themeMode = settings.themeMode,
                    language = settings.language,
                    fontScale = settings.fontScale,
                    animationsEnabled = settings.animationsEnabled
                ) {
                    FloatingMiniChatOverlay(
                        appContext = applicationContext,
                        overlayMode = overlayMode,
                        onMinimize = { AgentAccessibilityController.minimizeOverlayForExecution() },
                        onExpand = { AgentAccessibilityController.expandOverlay() },
                        onStopAgentMode = {
                            container.stopGeneration()
                            AgentAccessibilityController.stopOverlayAndReturnToApp(applicationContext)
                        }
                    )
                }
            }
        }

        runCatching {
            wm.addView(view, params)
            miniChatHostView = view
            miniChatLifecycle = lifecycleOwner
            miniChatLayoutParams = params
            currentMiniChatMode = mode
        }.onFailure {
            lifecycleOwner.onDetach()
        }
    }

    @SuppressLint("RtlHardcoded")
    private fun buildMiniChatLayoutParams(
        mode: AgentOverlayMode,
        existingView: ComposeView? = null
    ): WindowManager.LayoutParams {
        val (screenW, screenH) = screenMetrics()
        return if (mode == AgentOverlayMode.ACTIVE_MINIMIZED) {
            val estW = existingView?.width?.takeIf { it > 0 } ?: dpToPx(280).coerceAtMost(screenW - dpToPx(16))
            val estH = existingView?.height?.takeIf { it > 0 } ?: dpToPx(56)
            val defaultX = ((screenW - estW) / 2).coerceAtLeast(dpToPx(4))
            val defaultY = dpToPx(36)
            val (rawX, rawY) = minimizedWindowPos ?: (defaultX to defaultY)
            val clampedX = rawX.coerceIn(dpToPx(4), (screenW - estW - dpToPx(4)).coerceAtLeast(dpToPx(4)))
            val clampedY = rawY.coerceIn(dpToPx(16), (screenH - estH - dpToPx(16)).coerceAtLeast(dpToPx(16)))
            WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.LEFT
                x = clampedX
                y = clampedY
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        } else {
            val targetW = minOf(screenW - dpToPx(16), dpToPx(560))
            val targetH = (screenH * 0.56f).toInt().coerceIn(dpToPx(330), dpToPx(540))
            val defaultX = ((screenW - targetW) / 2).coerceAtLeast(dpToPx(4))
            val defaultY = (screenH - targetH - dpToPx(18)).coerceAtLeast(dpToPx(20))
            val (rawX, rawY) = expandedWindowPos ?: (defaultX to defaultY)
            val clampedX = rawX.coerceIn(dpToPx(4), (screenW - targetW - dpToPx(4)).coerceAtLeast(dpToPx(4)))
            val clampedY = rawY.coerceIn(dpToPx(16), (screenH - targetH - dpToPx(8)).coerceAtLeast(dpToPx(16)))
            WindowManager.LayoutParams(
                targetW,
                targetH,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.LEFT
                x = clampedX
                y = clampedY
                softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    fun getCurrentMiniChatPosition(): Pair<Int, Int> {
        val params = miniChatLayoutParams ?: return (0 to 0)
        return params.x to params.y
    }

    fun moveMiniChatWindow(targetX: Int, targetY: Int) {
        val view = miniChatHostView ?: return
        val params = miniChatLayoutParams ?: return
        val wm = windowManager ?: return
        val (screenW, screenH) = screenMetrics()
        val mode = currentMiniChatMode
        val viewW = when {
            params.width > 0 -> params.width
            view.width > 0 -> view.width
            else -> dpToPx(240)
        }
        val viewH = when {
            params.height > 0 -> params.height
            view.height > 0 -> view.height
            else -> dpToPx(56)
        }
        val minX = dpToPx(4)
        val maxX = (screenW - viewW - dpToPx(4)).coerceAtLeast(minX)
        val minY = dpToPx(16)
        val bottomPad = if (mode == AgentOverlayMode.ACTIVE_MINIMIZED) dpToPx(16) else dpToPx(8)
        val maxY = (screenH - viewH - bottomPad).coerceAtLeast(minY)

        val clampedX = targetX.coerceIn(minX, maxX)
        val clampedY = targetY.coerceIn(minY, maxY)

        if (mode == AgentOverlayMode.ACTIVE_EXPANDED) {
            expandedWindowPos = clampedX to clampedY
        } else if (mode == AgentOverlayMode.ACTIVE_MINIMIZED) {
            minimizedWindowPos = clampedX to clampedY
        }

        if (params.x != clampedX || params.y != clampedY) {
            params.x = clampedX
            params.y = clampedY
            runCatching { wm.updateViewLayout(view, params) }
        }
    }

    private fun detachAllOverlays() {
        val wm = windowManager
        cursorHostView?.let { v ->
            runCatching { wm?.removeViewImmediate(v) }
        }
        cursorLifecycle?.onDetach()
        cursorHostView = null
        cursorLifecycle = null

        miniChatHostView?.let { v ->
            runCatching { wm?.removeViewImmediate(v) }
        }
        miniChatLifecycle?.onDetach()
        miniChatHostView = null
        miniChatLifecycle = null
        miniChatLayoutParams = null
        currentMiniChatMode = AgentOverlayMode.INACTIVE
        expandedWindowPos = null
        minimizedWindowPos = null
    }

    private fun findTargetWindowRoot(): Pair<AccessibilityWindowInfo?, AccessibilityNodeInfo?> {
        val allWindows = runCatching { windows }.getOrDefault(emptyList())
        val nonSelfWindows = allWindows.filter { w ->
            val wPkg = w.root?.packageName?.toString()
            wPkg != null &&
                wPkg != packageName &&
                w.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY &&
                w.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD
        }
        val activeWindow = nonSelfWindows.firstOrNull {
            it.isActive && (
                it.type == AccessibilityWindowInfo.TYPE_APPLICATION ||
                    it.type == AccessibilityWindowInfo.TYPE_SYSTEM
                )
        }
        if (activeWindow != null) {
            return activeWindow to activeWindow.root
        }
        val appWindows = nonSelfWindows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        val bestApp = appWindows.firstOrNull { it.isFocused } ?: appWindows.lastOrNull()
        if (bestApp != null) {
            return bestApp to bestApp.root
        }
        val fallbackRoot = runCatching { rootInActiveWindow }.getOrNull()
        if (fallbackRoot != null && fallbackRoot.packageName?.toString() != packageName) {
            return null to fallbackRoot
        }
        return null to null
    }

    private fun extractClickableChildLabel(node: AccessibilityNodeInfo): String {
        val parts = mutableListOf<String>()
        fun scan(cur: AccessibilityNodeInfo?, depth: Int) {
            if (cur == null || depth > 3 || parts.size >= 3) return
            if (cur.isVisibleToUser && !cur.isPassword) {
                val t = cur.text?.toString()?.trim().orEmpty()
                val d = cur.contentDescription?.toString()?.trim().orEmpty()
                val chosen = t.ifBlank { d }
                if (chosen.isNotBlank() && chosen !in parts) {
                    parts.add(chosen.take(45))
                }
            }
            for (i in 0 until cur.childCount) {
                if (parts.size >= 3) break
                scan(cur.getChild(i), depth + 1)
            }
        }
        for (i in 0 until node.childCount) {
            scan(node.getChild(i), 1)
        }
        return parts.joinToString(" • ").take(100)
    }

    private data class RawNodeCandidate(
        val packageName: String,
        val classNameShort: String,
        val viewId: String,
        val text: String,
        val contentDesc: String,
        val hintText: String,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
        val centerX: Int,
        val centerY: Int,
        val isClickable: Boolean,
        val isEditable: Boolean,
        val isScrollable: Boolean,
        val isChecked: Boolean,
        val isFocused: Boolean,
        val isPassword: Boolean,
        val priorityScore: Int
    )

    suspend fun inspectCurrentUiTree(maxNodes: Int = 90): ScreenSnapshotResult = withContext(Dispatchers.Main.immediate) {
        showCursorStatusAtCurrentOrCenter(AgentCursorStatus.INSPECTING)
        val (screenW, screenH) = screenMetrics()
        val (win, root) = findTargetWindowRoot()
        if (root == null) {
            return@withContext ScreenSnapshotResult(
                success = false,
                activePackage = packageName,
                windowTitle = "",
                screenWidth = screenW,
                screenHeight = screenH,
                nodes = emptyList(),
                error = "No external app window is active. Switch to a target app or call launch_app_or_intent / screen_global_action('home') first."
            )
        }

        val candidates = mutableListOf<RawNodeCandidate>()
        val bounds = Rect()
        val rawCap = 360

        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 28 || candidates.size >= rawCap) return
            if (node.isVisibleToUser) {
                node.getBoundsInScreen(bounds)
                val validBounds = bounds.width() > 2 && bounds.height() > 2 &&
                    bounds.right > 0 && bounds.bottom > 0 &&
                    bounds.left < screenW && bounds.top < screenH
                val isPwd = node.isPassword
                var rawText = if (isPwd) "••••" else node.text?.toString()?.trim().orEmpty()
                val rawDesc = if (isPwd) "" else node.contentDescription?.toString()?.trim().orEmpty()
                val rawHint = if (isPwd) "" else node.hintText?.toString()?.trim().orEmpty()
                val viewId = node.viewIdResourceName?.trim().orEmpty()
                val clsShort = node.className?.toString()?.substringAfterLast('.').orEmpty()

                if (!isPwd && rawText.isEmpty() && rawDesc.isEmpty() && node.isClickable && node.childCount > 0) {
                    rawText = extractClickableChildLabel(node)
                }

                val meaningful = validBounds && (
                    node.isClickable ||
                        node.isEditable ||
                        node.isScrollable ||
                        node.isCheckable ||
                        rawText.isNotEmpty() ||
                        rawDesc.isNotEmpty() ||
                        rawHint.isNotEmpty()
                    )

                if (meaningful) {
                    val clippedLeft = bounds.left.coerceIn(0, screenW)
                    val clippedTop = bounds.top.coerceIn(0, screenH)
                    val clippedRight = bounds.right.coerceIn(0, screenW)
                    val clippedBottom = bounds.bottom.coerceIn(0, screenH)
                    if (clippedRight > clippedLeft && clippedBottom > clippedTop) {
                        var score = 0
                        if (node.isEditable) score += 120
                        if (node.isFocused) score += 60
                        if (node.isClickable) score += 90
                        if (node.isScrollable) score += 50
                        if (node.isCheckable) score += 45
                        if (rawText.isNotEmpty() || rawDesc.isNotEmpty() || rawHint.isNotEmpty()) score += 30
                        if (clippedTop > (screenH * 0.05f) && clippedBottom < (screenH * 0.96f)) score += 15
                        candidates.add(
                            RawNodeCandidate(
                                packageName = node.packageName?.toString().orEmpty(),
                                classNameShort = clsShort,
                                viewId = viewId,
                                text = rawText.take(120),
                                contentDesc = rawDesc.take(120),
                                hintText = rawHint.take(80),
                                left = clippedLeft,
                                top = clippedTop,
                                right = clippedRight,
                                bottom = clippedBottom,
                                centerX = (clippedLeft + clippedRight) / 2,
                                centerY = (clippedTop + clippedBottom) / 2,
                                isClickable = node.isClickable,
                                isEditable = node.isEditable,
                                isScrollable = node.isScrollable,
                                isChecked = node.isChecked,
                                isFocused = node.isFocused,
                                isPassword = isPwd,
                                priorityScore = score
                            )
                        )
                    }
                }
            }
            val count = node.childCount
            for (i in 0 until count) {
                if (candidates.size >= rawCap) break
                walk(node.getChild(i), depth + 1)
            }
        }

        walk(root, 0)
        val clampedMax = maxNodes.coerceIn(10, 120)
        val selected = if (candidates.size > clampedMax) {
            candidates
                .sortedByDescending { it.priorityScore }
                .take(clampedMax)
                .sortedWith(compareBy<RawNodeCandidate> { it.top / 24 }.thenBy { it.left })
        } else {
            candidates
        }

        val collected = selected.mapIndexed { idx, c ->
            InspectedNodeSnapshot(
                nodeId = idx + 1,
                packageName = c.packageName,
                classNameShort = c.classNameShort,
                viewId = c.viewId,
                text = c.text,
                contentDesc = c.contentDesc,
                hintText = c.hintText,
                left = c.left,
                top = c.top,
                right = c.right,
                bottom = c.bottom,
                centerX = c.centerX,
                centerY = c.centerY,
                isClickable = c.isClickable,
                isEditable = c.isEditable,
                isScrollable = c.isScrollable,
                isChecked = c.isChecked,
                isFocused = c.isFocused,
                isPassword = c.isPassword
            )
        }
        ScreenSnapshotResult(
            success = true,
            activePackage = root.packageName?.toString().orEmpty(),
            windowTitle = win?.title?.toString().orEmpty(),
            screenWidth = screenW,
            screenHeight = screenH,
            nodes = collected
        )
    }

    private suspend fun captureUpdatedSnapshot(settleMs: Long = 260L): ScreenSnapshotResult? {
        if (settleMs > 0L) delay(settleMs)
        val snap = inspectCurrentUiTree()
        if (snap.success) {
            AgentAccessibilityController.storeSnapshot(snap)
            showCursorStatusAtCurrentOrCenter(AgentCursorStatus.THINKING)
            return snap
        }
        showCursorStatusAtCurrentOrCenter(AgentCursorStatus.THINKING)
        return null
    }

    private fun findFirstEditableNode(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (root == null) return null
        var fallback: AccessibilityNodeInfo? = null
        fun walk(node: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
            if (node == null || depth > 28) return null
            if (node.isVisibleToUser && node.isEditable) {
                if (node.isFocused) return node
                if (fallback == null) fallback = node
            }
            for (i in 0 until node.childCount) {
                val found = walk(node.getChild(i), depth + 1)
                if (found != null) return found
            }
            return null
        }
        return walk(root, 0) ?: fallback
    }

    private fun findLiveNodeMatching(snapshot: InspectedNodeSnapshot): AccessibilityNodeInfo? {
        val (_, root) = findTargetWindowRoot()
        if (root == null) return null
        val rect = Rect()
        var best: AccessibilityNodeInfo? = null
        var bestScore = Int.MIN_VALUE

        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 28) return
            if (node.isVisibleToUser) {
                node.getBoundsInScreen(rect)
                val dx = kotlin.math.abs(rect.centerX() - snapshot.centerX)
                val dy = kotlin.math.abs(rect.centerY() - snapshot.centerY)
                if (dx <= 40 && dy <= 40) {
                    var score = 100 - dx - dy
                    val vId = node.viewIdResourceName.orEmpty()
                    if (snapshot.viewId.isNotBlank() && vId == snapshot.viewId) score += 80
                    if (!snapshot.isPassword && snapshot.text.isNotBlank() && node.text?.toString()?.trim() == snapshot.text) score += 60
                    if (snapshot.isEditable && node.isEditable) score += 40
                    if (snapshot.isClickable && node.isClickable) score += 30
                    if (score > bestScore) {
                        bestScore = score
                        best = node
                    }
                }
            }
            for (i in 0 until node.childCount) {
                walk(node.getChild(i), depth + 1)
            }
        }
        walk(root, 0)
        return best
    }

    private suspend fun moveCursorSmoothly(
        x: Float,
        y: Float,
        status: AgentCursorStatus,
        label: String,
        holdMs: Long = 140L
    ) {
        val (screenW, screenH) = screenMetrics()
        val clampedX = x.coerceIn(8f, (screenW - 8).toFloat())
        val clampedY = y.coerceIn(8f, (screenH - 8).toFloat())
        AgentAccessibilityController.updateCursor(
            visible = true,
            xPx = clampedX,
            yPx = clampedY,
            status = status,
            actionLabel = label,
            isPressed = false
        )
        if (holdMs > 0L) delay(holdMs)
    }

    private suspend fun dispatchTapGesture(x: Float, y: Float, durationMs: Long = 50L): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return withTimeoutOrNull(2_500L) {
            suspendCancellableCoroutine { cont ->
                val accepted = dispatchGesture(
                    gesture,
                    object : GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(true)
                        }

                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(false)
                        }
                    },
                    mainHandler
                )
                if (!accepted && cont.isActive) {
                    cont.resume(false)
                }
            }
        } ?: false
    }

    private suspend fun dispatchSwipeGesture(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 320L): Boolean {
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return withTimeoutOrNull(3_500L) {
            suspendCancellableCoroutine { cont ->
                val accepted = dispatchGesture(
                    gesture,
                    object : GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(true)
                        }

                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(false)
                        }
                    },
                    mainHandler
                )
                if (!accepted && cont.isActive) {
                    cont.resume(false)
                }
            }
        } ?: false
    }

    private suspend fun resolveTargetNodeAndPoint(
        nodeId: Int? = null,
        query: String? = null,
        x: Int? = null,
        y: Int? = null
    ): Triple<InspectedNodeSnapshot?, Pair<Int, Int>?, String> {
        val (screenW, screenH) = screenMetrics()
        var targetSnap: InspectedNodeSnapshot? = nodeId?.let { AgentAccessibilityController.findSnapshotNode(it) }
        if (targetSnap == null && !query.isNullOrBlank()) {
            targetSnap = AgentAccessibilityController.findSnapshotNodeByQuery(query)
            if (targetSnap == null) {
                val fresh = inspectCurrentUiTree()
                if (fresh.success) {
                    AgentAccessibilityController.storeSnapshot(fresh)
                    targetSnap = AgentAccessibilityController.findSnapshotNodeByQuery(query)
                }
            }
        }
        return when {
            targetSnap != null -> {
                val hint = targetSnap.text.ifBlank { targetSnap.contentDesc }.ifBlank { "Click" }.take(18)
                Triple(targetSnap, targetSnap.centerX to targetSnap.centerY, hint)
            }
            x != null && y != null -> {
                Triple(null, x.coerceIn(4, screenW - 4) to y.coerceIn(4, screenH - 4), "Click")
            }
            else -> Triple(null, null, "")
        }
    }

    suspend fun performCursorClick(
        nodeId: Int? = null,
        query: String? = null,
        x: Int? = null,
        y: Int? = null,
        includeSnapshot: Boolean = true,
        settleMs: Long = 260L
    ): ScreenActionResult = withContext(Dispatchers.Main.immediate) {
        val (targetSnap, coords, labelHint) = resolveTargetNodeAndPoint(nodeId, query, x, y)
        if (coords == null) {
            val snap = if (includeSnapshot) captureUpdatedSnapshot(0L) else null
            return@withContext ScreenActionResult(
                success = false,
                message = "Target element not found. Inspect screen first and pass a valid node_id, query, or (x, y).",
                snapshot = snap
            )
        }
        val (targetX, targetY) = coords

        moveCursorSmoothly(targetX.toFloat(), targetY.toFloat(), AgentCursorStatus.CLICK, labelHint, holdMs = 140L)
        AgentAccessibilityController.updateCursor(
            visible = true,
            xPx = targetX.toFloat(),
            yPx = targetY.toFloat(),
            status = AgentCursorStatus.CLICK,
            actionLabel = labelHint,
            triggerClickPulse = true,
            isPressed = true
        )
        delay(55L)

        var clicked = dispatchTapGesture(targetX.toFloat(), targetY.toFloat())
        if (!clicked && targetSnap != null) {
            val live = findLiveNodeMatching(targetSnap)
            var current = live
            var hops = 0
            while (current != null && hops < 4) {
                if (current.isClickable && current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    clicked = true
                    break
                }
                current = current.parent
                hops++
            }
        }

        delay(75L)
        AgentAccessibilityController.updateCursor(
            visible = true,
            xPx = targetX.toFloat(),
            yPx = targetY.toFloat(),
            status = AgentCursorStatus.CLICK,
            actionLabel = labelHint,
            isPressed = false
        )

        val updatedSnap = if (includeSnapshot) captureUpdatedSnapshot(settleMs) else null
        val pkg = updatedSnap?.activePackage ?: findTargetWindowRoot().second?.packageName?.toString().orEmpty()
        ScreenActionResult(
            success = clicked,
            message = if (clicked) {
                "Clicked '$labelHint' at ($targetX, $targetY)."
            } else {
                "Tap gesture at ($targetX, $targetY) was cancelled or blocked."
            },
            targetX = targetX,
            targetY = targetY,
            activePackage = pkg,
            snapshot = updatedSnap
        )
    }

    suspend fun performCursorLongPress(
        nodeId: Int? = null,
        query: String? = null,
        x: Int? = null,
        y: Int? = null,
        durationMs: Long = 650L,
        includeSnapshot: Boolean = true,
        settleMs: Long = 280L
    ): ScreenActionResult = withContext(Dispatchers.Main.immediate) {
        val (targetSnap, coords, rawHint) = resolveTargetNodeAndPoint(nodeId, query, x, y)
        if (coords == null) {
            val snap = if (includeSnapshot) captureUpdatedSnapshot(0L) else null
            return@withContext ScreenActionResult(
                success = false,
                message = "Target element not found for long press.",
                snapshot = snap
            )
        }
        val (targetX, targetY) = coords
        val labelHint = if (rawHint == "Click") "Hold" else rawHint

        moveCursorSmoothly(targetX.toFloat(), targetY.toFloat(), AgentCursorStatus.HOLD, labelHint, holdMs = 140L)
        AgentAccessibilityController.updateCursor(
            visible = true,
            xPx = targetX.toFloat(),
            yPx = targetY.toFloat(),
            status = AgentCursorStatus.HOLD,
            actionLabel = labelHint,
            triggerClickPulse = true,
            isPressed = true
        )

        val pressDuration = durationMs.coerceIn(450L, 1_800L)
        var ok = dispatchTapGesture(targetX.toFloat(), targetY.toFloat(), durationMs = pressDuration)
        if (!ok && targetSnap != null) {
            val live = findLiveNodeMatching(targetSnap)
            ok = live?.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK) == true
        }

        delay(80L)
        AgentAccessibilityController.updateCursor(
            visible = true,
            xPx = targetX.toFloat(),
            yPx = targetY.toFloat(),
            status = AgentCursorStatus.HOLD,
            actionLabel = labelHint,
            isPressed = false
        )

        val updatedSnap = if (includeSnapshot) captureUpdatedSnapshot(settleMs) else null
        val pkg = updatedSnap?.activePackage ?: findTargetWindowRoot().second?.packageName?.toString().orEmpty()
        ScreenActionResult(
            success = ok,
            message = if (ok) {
                "Long-pressed '$labelHint' (${pressDuration}ms) at ($targetX, $targetY)."
            } else {
                "Long-press at ($targetX, $targetY) failed."
            },
            targetX = targetX,
            targetY = targetY,
            activePackage = pkg,
            snapshot = updatedSnap
        )
    }

    suspend fun performCursorType(
        text: String,
        nodeId: Int? = null,
        query: String? = null,
        submit: Boolean = false,
        clearFirst: Boolean = true,
        includeSnapshot: Boolean = true,
        settleMs: Long = 240L
    ): ScreenActionResult = withContext(Dispatchers.Main.immediate) {
        var targetSnap: InspectedNodeSnapshot? = nodeId?.let { AgentAccessibilityController.findSnapshotNode(it) }
        if (targetSnap == null && !query.isNullOrBlank()) {
            targetSnap = AgentAccessibilityController.findSnapshotNodeByQuery(query)
        }
        if (targetSnap == null) {
            val fresh = inspectCurrentUiTree()
            if (fresh.success) {
                AgentAccessibilityController.storeSnapshot(fresh)
                targetSnap = if (nodeId != null) {
                    fresh.nodes.firstOrNull { it.nodeId == nodeId }
                } else if (!query.isNullOrBlank()) {
                    AgentAccessibilityController.findSnapshotNodeByQuery(query)
                } else {
                    fresh.nodes.firstOrNull { it.isEditable && it.isFocused }
                        ?: fresh.nodes.firstOrNull { it.isEditable }
                }
            }
        }

        val liveNode = targetSnap?.let { findLiveNodeMatching(it) }
            ?: findTargetWindowRoot().second?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)

        if (targetSnap != null) {
            moveCursorSmoothly(
                targetSnap.centerX.toFloat(),
                targetSnap.centerY.toFloat(),
                AgentCursorStatus.TYPE,
                "Type",
                holdMs = 130L
            )
            AgentAccessibilityController.updateCursor(
                visible = true,
                xPx = targetSnap.centerX.toFloat(),
                yPx = targetSnap.centerY.toFloat(),
                status = AgentCursorStatus.TYPE,
                actionLabel = "Type",
                triggerClickPulse = true,
                isPressed = true
            )
            dispatchTapGesture(targetSnap.centerX.toFloat(), targetSnap.centerY.toFloat())
            delay(110L)
        } else {
            showCursorStatusAtCurrentOrCenter(AgentCursorStatus.TYPE)
        }

        val rootAfterTap = findTargetWindowRoot().second
        val candidateByTarget = targetSnap?.let { findLiveNodeMatching(it) }?.takeIf { it.isEditable }
        val focusedInput = rootAfterTap?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }
        val refreshedNode = candidateByTarget
            ?: focusedInput
            ?: liveNode?.takeIf { it.isEditable }
            ?: findFirstEditableNode(rootAfterTap)

        if (refreshedNode == null) {
            AgentAccessibilityController.updateCursor(
                visible = true,
                status = AgentCursorStatus.THINKING,
                isPressed = false,
                actionLabel = ""
            )
            val snap = if (includeSnapshot) captureUpdatedSnapshot(0L) else null
            return@withContext ScreenActionResult(
                success = false,
                message = "No editable text field found. Call screen_inspect and specify an editable node_id or query.",
                snapshot = snap
            )
        }

        if (refreshedNode.isPassword) {
            AgentAccessibilityController.updateCursor(
                visible = true,
                status = AgentCursorStatus.THINKING,
                isPressed = false,
                actionLabel = ""
            )
            return@withContext ScreenActionResult(
                success = false,
                message = "Blocked: cannot automate typing into password fields for security."
            )
        }

        val finalText = if (!clearFirst) {
            val isHint = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && refreshedNode.isShowingHintText
            val existing = if (isHint) "" else refreshedNode.text?.toString().orEmpty()
            existing + text
        } else {
            text
        }

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, finalText)
        }
        val setOk = refreshedNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        var submitted = false
        if (setOk && submit) {
            delay(90L)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                submitted = refreshedNode.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            }
        }

        delay(80L)
        AgentAccessibilityController.updateCursor(
            visible = true,
            status = AgentCursorStatus.TYPE,
            isPressed = false,
            actionLabel = ""
        )

        val updatedSnap = if (includeSnapshot) captureUpdatedSnapshot(settleMs) else null
        val pkg = updatedSnap?.activePackage ?: findTargetWindowRoot().second?.packageName?.toString().orEmpty()
        ScreenActionResult(
            success = setOk,
            message = if (setOk) {
                if (submit) "Typed text (${text.length} chars) and submit=$submitted."
                else "Typed text (${text.length} chars)."
            } else {
                "Failed to set text on target field."
            },
            targetX = targetSnap?.centerX ?: 0,
            targetY = targetSnap?.centerY ?: 0,
            activePackage = pkg,
            snapshot = updatedSnap
        )
    }

    suspend fun performCursorScroll(
        direction: String,
        distanceFraction: Float = 0.55f,
        includeSnapshot: Boolean = true,
        settleMs: Long = 280L
    ): ScreenActionResult = withContext(Dispatchers.Main.immediate) {
        val (screenW, screenH) = screenMetrics()
        val frac = distanceFraction.coerceIn(0.2f, 0.85f)
        val cx = screenW / 2f
        val cy = screenH / 2f
        val dx = screenW * frac * 0.45f
        val dy = screenH * frac * 0.45f

        val (x1, y1, x2, y2) = when (direction.trim().lowercase()) {
            "down" -> listOf(cx, cy + dy, cx, cy - dy)
            "up" -> listOf(cx, cy - dy, cx, cy + dy)
            "left" -> listOf(cx + dx, cy, cx - dx, cy)
            "right" -> listOf(cx - dx, cy, cx + dx, cy)
            else -> listOf(cx, cy + dy, cx, cy - dy)
        }

        moveCursorSmoothly(x1, y1, AgentCursorStatus.SCROLL, "Scroll", holdMs = 100L)
        AgentAccessibilityController.updateCursor(
            visible = true,
            xPx = x2,
            yPx = y2,
            status = AgentCursorStatus.SCROLL,
            actionLabel = "Scroll",
            isPressed = true
        )
        val ok = dispatchSwipeGesture(x1, y1, x2, y2, durationMs = 310L)
        delay(80L)
        AgentAccessibilityController.updateCursor(
            visible = true,
            xPx = x2,
            yPx = y2,
            status = AgentCursorStatus.SCROLL,
            actionLabel = "",
            isPressed = false
        )

        val updatedSnap = if (includeSnapshot) captureUpdatedSnapshot(settleMs) else null
        val pkg = updatedSnap?.activePackage ?: findTargetWindowRoot().second?.packageName?.toString().orEmpty()
        ScreenActionResult(
            success = ok,
            message = if (ok) "Scrolled $direction." else "Scroll gesture cancelled.",
            targetX = x2.toInt(),
            targetY = y2.toInt(),
            activePackage = pkg,
            snapshot = updatedSnap
        )
    }

    suspend fun performCursorSwipe(
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int,
        durationMs: Long = 340L,
        includeSnapshot: Boolean = true,
        settleMs: Long = 260L
    ): ScreenActionResult = withContext(Dispatchers.Main.immediate) {
        val (screenW, screenH) = screenMetrics()
        val sx1 = x1.coerceIn(4, screenW - 4).toFloat()
        val sy1 = y1.coerceIn(4, screenH - 4).toFloat()
        val sx2 = x2.coerceIn(4, screenW - 4).toFloat()
        val sy2 = y2.coerceIn(4, screenH - 4).toFloat()
        val clampedDuration = durationMs.coerceIn(120L, 1_500L)

        moveCursorSmoothly(sx1, sy1, AgentCursorStatus.SWIPE, "Swipe", holdMs = 110L)
        AgentAccessibilityController.updateCursor(
            visible = true,
            xPx = sx2,
            yPx = sy2,
            status = AgentCursorStatus.SWIPE,
            actionLabel = "Swipe",
            isPressed = true
        )
        val ok = dispatchSwipeGesture(sx1, sy1, sx2, sy2, durationMs = clampedDuration)
        delay(80L)
        AgentAccessibilityController.updateCursor(
            visible = true,
            xPx = sx2,
            yPx = sy2,
            status = AgentCursorStatus.SWIPE,
            actionLabel = "",
            isPressed = false
        )

        val updatedSnap = if (includeSnapshot) captureUpdatedSnapshot(settleMs) else null
        val pkg = updatedSnap?.activePackage ?: findTargetWindowRoot().second?.packageName?.toString().orEmpty()
        ScreenActionResult(
            success = ok,
            message = if (ok) {
                "Swiped from (${sx1.toInt()}, ${sy1.toInt()}) to (${sx2.toInt()}, ${sy2.toInt()})."
            } else {
                "Swipe gesture cancelled."
            },
            targetX = sx2.toInt(),
            targetY = sy2.toInt(),
            activePackage = pkg,
            snapshot = updatedSnap
        )
    }

    suspend fun performScrollUntilFound(
        query: String,
        direction: String = "down",
        maxScrolls: Int = 6
    ): ScreenActionResult = withContext(Dispatchers.Main.immediate) {
        val q = query.trim()
        if (q.isEmpty()) {
            return@withContext ScreenActionResult(
                success = false,
                message = "Query text is required for screen_scroll_to."
            )
        }
        val attempts = maxScrolls.coerceIn(1, 10)
        var latestSnap = inspectCurrentUiTree().also { if (it.success) AgentAccessibilityController.storeSnapshot(it) }
        var matched = AgentAccessibilityController.findSnapshotNodeByQuery(q)
        var scrollsUsed = 0

        while (matched == null && scrollsUsed < attempts) {
            coroutineContext.ensureActive()
            if (AgentAccessibilityController.overlayMode.value == AgentOverlayMode.INACTIVE) {
                break
            }
            val scrollRes = performCursorScroll(
                direction = direction,
                distanceFraction = 0.62f,
                includeSnapshot = false,
                settleMs = 0L
            )
            if (!scrollRes.success) break
            scrollsUsed++
            delay(360L)
            latestSnap = inspectCurrentUiTree().also { if (it.success) AgentAccessibilityController.storeSnapshot(it) }
            matched = AgentAccessibilityController.findSnapshotNodeByQuery(q)
        }

        if (matched != null) {
            moveCursorSmoothly(
                matched.centerX.toFloat(),
                matched.centerY.toFloat(),
                AgentCursorStatus.THINKING,
                q.take(18),
                holdMs = 130L
            )
            return@withContext ScreenActionResult(
                success = true,
                message = "Found '${matched.text.ifBlank { matched.contentDesc }.ifBlank { q }}' (node_id=${matched.nodeId}) after $scrollsUsed scroll(s).",
                targetX = matched.centerX,
                targetY = matched.centerY,
                activePackage = latestSnap.activePackage,
                snapshot = if (latestSnap.success) latestSnap else null
            )
        }

        showCursorStatusAtCurrentOrCenter(AgentCursorStatus.THINKING)
        ScreenActionResult(
            success = false,
            message = "Element matching '$q' not found after $scrollsUsed scroll(s) ($direction).",
            activePackage = latestSnap.activePackage,
            snapshot = if (latestSnap.success) latestSnap else null
        )
    }

    suspend fun performWaitForElement(
        query: String? = null,
        packageName: String? = null,
        timeoutMs: Long = 5_000L
    ): ScreenActionResult = withContext(Dispatchers.Main.immediate) {
        val q = query?.trim().orEmpty()
        val targetPkg = packageName?.trim().orEmpty()
        val maxWait = timeoutMs.coerceIn(500L, 12_000L)
        val initialSnap = inspectCurrentUiTree().also { if (it.success) AgentAccessibilityController.storeSnapshot(it) }
        val initialSig = if (q.isEmpty() && targetPkg.isEmpty()) initialSnap.toCompactPromptText() else ""
        val deadline = System.currentTimeMillis() + maxWait
        var latestSnap = initialSnap

        while (true) {
            coroutineContext.ensureActive()
            if (AgentAccessibilityController.overlayMode.value == AgentOverlayMode.INACTIVE) {
                return@withContext ScreenActionResult(
                    success = false,
                    message = "Agent Screen overlay stopped while waiting.",
                    activePackage = latestSnap.activePackage,
                    snapshot = if (latestSnap.success) latestSnap else null
                )
            }
            val matchedNode = if (q.isNotEmpty() && latestSnap.success) {
                AgentAccessibilityController.findSnapshotNodeByQuery(q)
            } else null
            val pkgMatched = targetPkg.isNotEmpty() &&
                latestSnap.activePackage.contains(targetPkg, ignoreCase = true)
            val changed = q.isEmpty() && targetPkg.isEmpty() &&
                latestSnap.success && latestSnap.toCompactPromptText() != initialSig

            if (matchedNode != null || pkgMatched || changed) {
                val desc = when {
                    matchedNode != null -> "Found element '${matchedNode.text.ifBlank { matchedNode.contentDesc }.ifBlank { q }}' (node_id=${matchedNode.nodeId})."
                    pkgMatched -> "Active package matched '$targetPkg' (${latestSnap.activePackage})."
                    else -> "Screen content updated (${latestSnap.activePackage})."
                }
                showCursorStatusAtCurrentOrCenter(AgentCursorStatus.THINKING)
                return@withContext ScreenActionResult(
                    success = true,
                    message = desc,
                    targetX = matchedNode?.centerX ?: 0,
                    targetY = matchedNode?.centerY ?: 0,
                    activePackage = latestSnap.activePackage,
                    snapshot = if (latestSnap.success) latestSnap else null
                )
            }

            val remaining = deadline - System.currentTimeMillis()
            if (remaining <= 0L) break
            delay(minOf(400L, remaining))
            latestSnap = inspectCurrentUiTree().also { if (it.success) AgentAccessibilityController.storeSnapshot(it) }
        }

        showCursorStatusAtCurrentOrCenter(AgentCursorStatus.THINKING)
        ScreenActionResult(
            success = false,
            message = "Timed out after ${maxWait}ms waiting for ${q.ifBlank { targetPkg.ifBlank { "screen update" } }}.",
            activePackage = latestSnap.activePackage,
            snapshot = if (latestSnap.success) latestSnap else null
        )
    }

    suspend fun performBatchActions(steps: List<BatchScreenStep>): ScreenActionResult = withContext(Dispatchers.Main.immediate) {
        if (steps.isEmpty()) {
            return@withContext ScreenActionResult(
                success = false,
                message = "No steps provided to screen_act_batch."
            )
        }
        val cappedSteps = steps.take(8)
        val trace = mutableListOf<String>()
        var lastX = 0
        var lastY = 0
        var lastPkg = ""

        for ((index, step) in cappedSteps.withIndex()) {
            coroutineContext.ensureActive()
            if (AgentAccessibilityController.overlayMode.value == AgentOverlayMode.INACTIVE) {
                trace.add("Step ${index + 1}: aborted (overlay stopped)")
                val snap = captureUpdatedSnapshot(0L)
                return@withContext ScreenActionResult(
                    success = false,
                    message = trace.joinToString(" | "),
                    targetX = lastX,
                    targetY = lastY,
                    activePackage = snap?.activePackage ?: lastPkg,
                    snapshot = snap
                )
            }

            val act = step.action.trim().lowercase()
            val isLast = index == cappedSteps.lastIndex
            val res = when (act) {
                "click", "tap" -> performCursorClick(
                    nodeId = step.nodeId,
                    query = step.query,
                    x = step.x,
                    y = step.y,
                    includeSnapshot = false
                )
                "long_press", "longpress" -> performCursorLongPress(
                    nodeId = step.nodeId,
                    query = step.query,
                    x = step.x,
                    y = step.y,
                    durationMs = step.durationMs.takeIf { it >= 450L } ?: 650L,
                    includeSnapshot = false
                )
                "type", "input" -> performCursorType(
                    text = step.text.orEmpty(),
                    nodeId = step.nodeId,
                    query = step.query,
                    submit = step.submit,
                    clearFirst = step.clearFirst,
                    includeSnapshot = false
                )
                "scroll" -> performCursorScroll(
                    direction = step.direction,
                    includeSnapshot = false
                )
                "swipe" -> {
                    val sx1 = step.x
                    val sy1 = step.y
                    val sx2 = step.x2
                    val sy2 = step.y2
                    if (sx1 == null || sy1 == null || sx2 == null || sy2 == null) {
                        ScreenActionResult(success = false, message = "Swipe step requires x, y, x2, y2.")
                    } else {
                        performCursorSwipe(sx1, sy1, sx2, sy2, step.durationMs, includeSnapshot = false)
                    }
                }
                "global_action", "global" -> performNamedGlobalAction(
                    actionName = step.query ?: step.text ?: step.direction,
                    includeSnapshot = false
                )
                "wait" -> {
                    val ms = step.waitMs.coerceIn(100L, 4_000L)
                    delay(ms)
                    ScreenActionResult(success = true, message = "Waited ${ms}ms.")
                }
                else -> ScreenActionResult(success = false, message = "Unsupported batch action '$act'.")
            }

            lastX = res.targetX
            lastY = res.targetY
            if (res.activePackage.isNotBlank()) lastPkg = res.activePackage
            trace.add("${index + 1}. $act: ${res.message}")

            if (!res.success) {
                val failSnap = captureUpdatedSnapshot(180L)
                return@withContext ScreenActionResult(
                    success = false,
                    message = "Batch stopped at step ${index + 1}/$act: ${trace.joinToString(" | ")}",
                    targetX = lastX,
                    targetY = lastY,
                    activePackage = failSnap?.activePackage ?: lastPkg,
                    snapshot = failSnap
                )
            }

            if (!isLast && act != "wait") {
                val settle = step.waitMs.coerceIn(120L, 2_500L)
                delay(settle)
                val midSnap = inspectCurrentUiTree()
                if (midSnap.success) {
                    AgentAccessibilityController.storeSnapshot(midSnap)
                    lastPkg = midSnap.activePackage
                }
            }
        }

        val finalSnap = captureUpdatedSnapshot(260L)
        ScreenActionResult(
            success = true,
            message = "Completed ${cappedSteps.size} batch step(s): ${trace.joinToString(" | ")}",
            targetX = lastX,
            targetY = lastY,
            activePackage = finalSnap?.activePackage ?: lastPkg,
            snapshot = finalSnap
        )
    }

    suspend fun performNamedGlobalAction(
        actionName: String,
        includeSnapshot: Boolean = true,
        settleMs: Long = 280L
    ): ScreenActionResult = withContext(Dispatchers.Main.immediate) {
        val actionId = when (actionName.trim().lowercase()) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents", "recent" -> GLOBAL_ACTION_RECENTS
            "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings" -> GLOBAL_ACTION_QUICK_SETTINGS
            else -> return@withContext ScreenActionResult(
                success = false,
                message = "Unsupported global action '$actionName'. Use back, home, recents, notifications, or quick_settings."
            )
        }
        val ok = performGlobalAction(actionId)
        val updatedSnap = if (includeSnapshot) captureUpdatedSnapshot(settleMs) else null
        ScreenActionResult(
            success = ok,
            message = if (ok) "Performed global action '$actionName'." else "Global action '$actionName' failed.",
            activePackage = updatedSnap?.activePackage.orEmpty(),
            snapshot = updatedSnap
        )
    }
}
