package com.example.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import com.example.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference

enum class AgentOverlayMode {
    INACTIVE,
    PREPARING,
    ACTIVE_EXPANDED,
    ACTIVE_MINIMIZED
}

enum class AgentCursorStatus {
    IDLE,
    THINKING,
    INSPECTING,
    CLICK,
    TYPE,
    SCROLL,
    HOLD,
    SWIPE
}

data class AgentCursorUiState(
    val visible: Boolean = false,
    val xPx: Float = 0f,
    val yPx: Float = 0f,
    val status: AgentCursorStatus = AgentCursorStatus.IDLE,
    val actionLabel: String = "",
    val clickPulseId: Long = 0L,
    val isPressed: Boolean = false
)

data class InspectedNodeSnapshot(
    val nodeId: Int,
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
    val isPassword: Boolean
)

data class ScreenSnapshotResult(
    val success: Boolean,
    val activePackage: String,
    val windowTitle: String,
    val screenWidth: Int,
    val screenHeight: Int,
    val nodes: List<InspectedNodeSnapshot>,
    val error: String? = null
) {
    fun toCompactPromptText(): String {
        if (!success) {
            return "ERROR: ${error ?: "Unable to inspect screen"}"
        }
        val header = buildString {
            append("App: ").append(activePackage.ifBlank { "unknown" })
            if (windowTitle.isNotBlank()) append(" | Title: ").append(windowTitle.take(60))
            append(" | ").append(screenWidth).append("x").append(screenHeight)
            append(" | ").append(nodes.size).append(" nodes")
        }
        if (nodes.isEmpty()) return "$header\n(no interactive or labeled nodes)"
        val lines = nodes.joinToString("\n") { n ->
            buildString {
                append('[').append(n.nodeId).append("] ")
                append(n.classNameShort.ifBlank { "View" })
                if (n.text.isNotBlank()) {
                    append(" \"").append(n.text.replace('\n', ' ')).append('"')
                }
                if (n.contentDesc.isNotBlank() && n.contentDesc != n.text) {
                    append(" desc=\"").append(n.contentDesc.replace('\n', ' ')).append('"')
                }
                if (n.hintText.isNotBlank() && n.hintText != n.text) {
                    append(" hint=\"").append(n.hintText.replace('\n', ' ')).append('"')
                }
                val shortVid = n.viewId.substringAfterLast('/')
                if (shortVid.isNotBlank() && n.text.isBlank() && n.contentDesc.isBlank()) {
                    append(" id=").append(shortVid)
                }
                append(" @(").append(n.centerX).append(',').append(n.centerY).append(')')
                val flags = mutableListOf<String>()
                if (n.isClickable) flags.add("click")
                if (n.isEditable) flags.add("edit")
                if (n.isScrollable) flags.add("scroll")
                if (n.isChecked) flags.add("checked")
                if (n.isFocused) flags.add("focus")
                if (n.isPassword) flags.add("pwd")
                if (flags.isNotEmpty()) {
                    append(" [").append(flags.joinToString(",")).append(']')
                }
            }
        }
        return "$header\n$lines"
    }
}

data class ScreenActionResult(
    val success: Boolean,
    val message: String,
    val targetX: Int = 0,
    val targetY: Int = 0,
    val activePackage: String = "",
    val snapshot: ScreenSnapshotResult? = null
)

data class BatchScreenStep(
    val action: String,
    val nodeId: Int? = null,
    val query: String? = null,
    val text: String? = null,
    val submit: Boolean = false,
    val clearFirst: Boolean = true,
    val direction: String = "down",
    val x: Int? = null,
    val y: Int? = null,
    val x2: Int? = null,
    val y2: Int? = null,
    val durationMs: Long = 340L,
    val waitMs: Long = 260L
)

class OverlayComposeLifecycleOwner : LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)
    override val viewModelStore: ViewModelStore = ViewModelStore()

    override val lifecycle: Lifecycle
        get() = lifecycleRegistry

    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateController.savedStateRegistry

    fun onAttach() {
        savedStateController.performRestore(Bundle())
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    fun onDetach() {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        viewModelStore.clear()
    }
}

object AgentAccessibilityController {
    private val _isServiceConnected = MutableStateFlow(false)
    val isServiceConnected: StateFlow<Boolean> = _isServiceConnected.asStateFlow()

    private val _overlayMode = MutableStateFlow(AgentOverlayMode.INACTIVE)
    val overlayMode: StateFlow<AgentOverlayMode> = _overlayMode.asStateFlow()

    private val _cursorState = MutableStateFlow(AgentCursorUiState())
    val cursorState: StateFlow<AgentCursorUiState> = _cursorState.asStateFlow()

    @Volatile
    private var serviceRef: WeakReference<AgentAccessibilityService>? = null

    @Volatile
    private var lastInspectedSnapshot: ScreenSnapshotResult? = null

    fun attachService(service: AgentAccessibilityService) {
        serviceRef = WeakReference(service)
        _isServiceConnected.value = true
    }

    fun detachService(service: AgentAccessibilityService) {
        if (serviceRef?.get() === service) {
            serviceRef = null
            _isServiceConnected.value = false
            _overlayMode.value = AgentOverlayMode.INACTIVE
            _cursorState.value = AgentCursorUiState()
            lastInspectedSnapshot = null
        }
    }

    fun getService(): AgentAccessibilityService? = serviceRef?.get()

    fun isAccessibilityEnabled(context: Context): Boolean {
        if (serviceRef?.get() != null && _isServiceConnected.value) return true
        val expectedComponent = ComponentName(context.packageName, AgentAccessibilityService::class.java.name)
        val enabledViaManager = runCatching {
            val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
            val enabledList = am?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            enabledList?.any { info ->
                val svcInfo = info.resolveInfo?.serviceInfo
                svcInfo != null &&
                    svcInfo.packageName == expectedComponent.packageName &&
                    svcInfo.name == expectedComponent.className
            } == true
        }.getOrDefault(false)
        if (enabledViaManager) return true

        val enabledSetting = runCatching {
            Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ).orEmpty()
        }.getOrDefault("")
        val shortName = "${expectedComponent.packageName}/.${AgentAccessibilityService::class.java.simpleName}"
        return enabledSetting.split(':').any { entry ->
            entry.equals(expectedComponent.flattenToString(), ignoreCase = true) ||
                entry.equals(shortName, ignoreCase = true)
        }
    }

    fun buildAccessibilitySettingsIntent(): Intent {
        return Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun buildAppDetailsSettingsIntent(context: Context): Intent {
        return Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun setOverlayMode(mode: AgentOverlayMode) {
        _overlayMode.value = mode
        if (mode == AgentOverlayMode.INACTIVE) {
            _cursorState.value = AgentCursorUiState()
        }
        serviceRef?.get()?.syncOverlayState(mode)
    }

    fun beginPreparing(context: Context): Boolean {
        if (!isAccessibilityEnabled(context) || serviceRef?.get() == null) {
            return false
        }
        _overlayMode.value = AgentOverlayMode.PREPARING
        return true
    }

    fun activateOverlayAndGoHome() {
        val svc = serviceRef?.get() ?: run {
            _overlayMode.value = AgentOverlayMode.INACTIVE
            return
        }
        _overlayMode.value = AgentOverlayMode.ACTIVE_EXPANDED
        svc.syncOverlayState(AgentOverlayMode.ACTIVE_EXPANDED)
        svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
    }

    fun minimizeOverlayForExecution() {
        if (_overlayMode.value == AgentOverlayMode.ACTIVE_EXPANDED) {
            _overlayMode.value = AgentOverlayMode.ACTIVE_MINIMIZED
            serviceRef?.get()?.syncOverlayState(AgentOverlayMode.ACTIVE_MINIMIZED)
        }
    }

    fun expandOverlay() {
        if (_overlayMode.value == AgentOverlayMode.ACTIVE_MINIMIZED) {
            _overlayMode.value = AgentOverlayMode.ACTIVE_EXPANDED
            serviceRef?.get()?.syncOverlayState(AgentOverlayMode.ACTIVE_EXPANDED)
        }
    }

    fun stopOverlayAndReturnToApp(context: Context) {
        _cursorState.value = AgentCursorUiState()
        _overlayMode.value = AgentOverlayMode.INACTIVE
        serviceRef?.get()?.syncOverlayState(AgentOverlayMode.INACTIVE)
        val intent = Intent(context.applicationContext, MainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            )
        }
        runCatching { context.applicationContext.startActivity(intent) }
    }

    fun getMiniChatWindowPosition(): Pair<Int, Int> {
        return serviceRef?.get()?.getCurrentMiniChatPosition() ?: (0 to 0)
    }

    fun moveMiniChatWindow(xPx: Int, yPx: Int) {
        serviceRef?.get()?.moveMiniChatWindow(xPx, yPx)
    }

    fun updateCursor(
        visible: Boolean,
        xPx: Float = _cursorState.value.xPx,
        yPx: Float = _cursorState.value.yPx,
        status: AgentCursorStatus = _cursorState.value.status,
        actionLabel: String = _cursorState.value.actionLabel,
        triggerClickPulse: Boolean = false,
        isPressed: Boolean = false
    ) {
        val prev = _cursorState.value
        _cursorState.value = prev.copy(
            visible = visible,
            xPx = xPx,
            yPx = yPx,
            status = status,
            actionLabel = actionLabel,
            clickPulseId = if (triggerClickPulse) prev.clickPulseId + 1L else prev.clickPulseId,
            isPressed = isPressed
        )
    }

    fun showCursorStatus(
        status: AgentCursorStatus,
        label: String = ""
    ) {
        val svc = serviceRef?.get()
        if (svc != null) {
            svc.showCursorStatusAtCurrentOrCenter(status, label)
        } else if (_cursorState.value.visible) {
            updateCursor(visible = true, status = status, actionLabel = label, isPressed = false)
        }
    }

    fun hideCursor() {
        _cursorState.value = AgentCursorUiState()
    }

    fun storeSnapshot(snapshot: ScreenSnapshotResult) {
        lastInspectedSnapshot = snapshot
    }

    fun getLastSnapshot(): ScreenSnapshotResult? = lastInspectedSnapshot

    fun findSnapshotNode(nodeId: Int): InspectedNodeSnapshot? {
        return lastInspectedSnapshot?.nodes?.firstOrNull { it.nodeId == nodeId }
    }

    fun findSnapshotNodeByQuery(query: String): InspectedNodeSnapshot? {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return null
        val nodes = lastInspectedSnapshot?.nodes ?: return null
        return nodes.firstOrNull {
            it.text.lowercase() == q ||
                it.contentDesc.lowercase() == q ||
                it.viewId.substringAfterLast('/').lowercase() == q
        } ?: nodes.firstOrNull {
            it.text.lowercase().contains(q) ||
                it.contentDesc.lowercase().contains(q) ||
                it.hintText.lowercase().contains(q) ||
                it.viewId.lowercase().contains(q)
        }
    }

    suspend fun inspectActiveScreen(maxNodes: Int = 85): ScreenSnapshotResult {
        val svc = serviceRef?.get() ?: return ScreenSnapshotResult(
            success = false,
            activePackage = "",
            windowTitle = "",
            screenWidth = 0,
            screenHeight = 0,
            nodes = emptyList(),
            error = "Accessibility service is not connected. Ask the user to enable Agent Screen in Accessibility settings."
        )
        return svc.inspectCurrentUiTree(maxNodes).also {
            if (it.success) storeSnapshot(it)
        }
    }

    suspend fun clickNodeOrPoint(
        nodeId: Int? = null,
        query: String? = null,
        x: Int? = null,
        y: Int? = null
    ): ScreenActionResult {
        val svc = serviceRef?.get() ?: return ScreenActionResult(
            success = false,
            message = "Accessibility service is not active."
        )
        return svc.performCursorClick(nodeId = nodeId, query = query, x = x, y = y)
    }

    suspend fun typeIntoNode(
        text: String,
        nodeId: Int? = null,
        query: String? = null,
        submit: Boolean = false,
        clearFirst: Boolean = true
    ): ScreenActionResult {
        val svc = serviceRef?.get() ?: return ScreenActionResult(
            success = false,
            message = "Accessibility service is not active."
        )
        return svc.performCursorType(
            text = text,
            nodeId = nodeId,
            query = query,
            submit = submit,
            clearFirst = clearFirst
        )
    }

    suspend fun longPressNodeOrPoint(
        nodeId: Int? = null,
        query: String? = null,
        x: Int? = null,
        y: Int? = null,
        durationMs: Long = 650L
    ): ScreenActionResult {
        val svc = serviceRef?.get() ?: return ScreenActionResult(
            success = false,
            message = "Accessibility service is not active."
        )
        return svc.performCursorLongPress(
            nodeId = nodeId,
            query = query,
            x = x,
            y = y,
            durationMs = durationMs
        )
    }

    suspend fun scrollScreen(direction: String, distanceFraction: Float = 0.55f): ScreenActionResult {
        val svc = serviceRef?.get() ?: return ScreenActionResult(
            success = false,
            message = "Accessibility service is not active."
        )
        return svc.performCursorScroll(direction = direction, distanceFraction = distanceFraction)
    }

    suspend fun swipeScreen(
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int,
        durationMs: Long = 340L
    ): ScreenActionResult {
        val svc = serviceRef?.get() ?: return ScreenActionResult(
            success = false,
            message = "Accessibility service is not active."
        )
        return svc.performCursorSwipe(x1 = x1, y1 = y1, x2 = x2, y2 = y2, durationMs = durationMs)
    }

    suspend fun scrollUntilFound(
        query: String,
        direction: String = "down",
        maxScrolls: Int = 6
    ): ScreenActionResult {
        val svc = serviceRef?.get() ?: return ScreenActionResult(
            success = false,
            message = "Accessibility service is not active."
        )
        return svc.performScrollUntilFound(query = query, direction = direction, maxScrolls = maxScrolls)
    }

    suspend fun waitForScreenElement(
        query: String? = null,
        packageName: String? = null,
        timeoutMs: Long = 5000L
    ): ScreenActionResult {
        val svc = serviceRef?.get() ?: return ScreenActionResult(
            success = false,
            message = "Accessibility service is not active."
        )
        return svc.performWaitForElement(query = query, packageName = packageName, timeoutMs = timeoutMs)
    }

    suspend fun executeBatchScreenActions(steps: List<BatchScreenStep>): ScreenActionResult {
        val svc = serviceRef?.get() ?: return ScreenActionResult(
            success = false,
            message = "Accessibility service is not active."
        )
        return svc.performBatchActions(steps)
    }

    suspend fun runGlobalAction(actionName: String): ScreenActionResult {
        val svc = serviceRef?.get() ?: return ScreenActionResult(
            success = false,
            message = "Accessibility service is not active."
        )
        return svc.performNamedGlobalAction(actionName)
    }
}
