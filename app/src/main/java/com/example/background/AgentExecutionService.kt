package com.example.background

import android.Manifest
import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.localization.AppLanguage
import com.example.localization.LocalizationRegistry
import com.example.planning.AgentActivityUiState
import com.example.planning.AgentStage
import com.example.ui.AgentAppContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class AgentExecutionService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var currentTaskTitle: String = "My Personal Agent"
    private var lastApprovalNotifiedId: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_EXECUTION) {
            AgentAppContainer.getInstance(applicationContext).stopGeneration()
            releaseWakeLock()
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }

        val incomingTitle = intent?.getStringExtra(EXTRA_TASK_TITLE)?.trim().orEmpty()
        if (incomingTitle.isNotEmpty()) {
            currentTaskTitle = incomingTitle.take(60)
        }

        val started = promoteToForeground(buildExecutionNotification(AgentActivityUiState(isActive = true)))
        if (!started) {
            stopSelf()
            return START_NOT_STICKY
        }

        acquireWakeLock()
        observeExecutionLoop()
        return START_NOT_STICKY
    }

    private fun observeExecutionLoop() {
        if (observerJob?.isActive == true) return
        val container = AgentAppContainer.getInstance(applicationContext)
        observerJob = serviceScope.launch {
            var lastNotifyAt = 0L
            var lastStage: AgentStage? = null
            var lastToolCount = -1
            var lastPendingId: String? = null
            var lastStatusNote: String? = null

            container.orchestrator.activity.collectLatest { activity ->
                val busy = container.isExecutionBusy.value
                if (!activity.isActive && !busy) {
                    delay(350L)
                    if (!container.orchestrator.activity.value.isActive && !container.isExecutionBusy.value) {
                        releaseWakeLock()
                        stopForegroundCompat()
                        stopSelf()
                        return@collectLatest
                    }
                }

                val pending = activity.pendingApproval
                if (pending != null && pending.callId != lastApprovalNotifiedId) {
                    lastApprovalNotifiedId = pending.callId
                    val settings = runCatching { container.settingsRepo.settingsFlow.first() }.getOrNull()
                    if (!container.isUiInForeground.value && settings?.notifyApprovalNeeded != false) {
                        val lang = AppLanguage.resolveEffective(settings?.language ?: AppLanguage.SYSTEM_DEFAULT)
                        val strings = LocalizationRegistry.getStrings(lang)
                        postAlertNotification(
                            context = applicationContext,
                            notificationId = APPROVAL_ALERT_NOTIFICATION_ID,
                            title = strings.backgroundApprovalNeededTitle,
                            body = "${pending.displayName} • ${pending.target.take(120)}"
                        )
                    }
                }

                val now = System.currentTimeMillis()
                val stageChanged = activity.stage != lastStage ||
                    activity.currentToolCards.size != lastToolCount ||
                    pending?.callId != lastPendingId ||
                    activity.statusNote != lastStatusNote
                if (stageChanged || now - lastNotifyAt >= 1_500L) {
                    lastStage = activity.stage
                    lastToolCount = activity.currentToolCards.size
                    lastPendingId = pending?.callId
                    lastStatusNote = activity.statusNote
                    lastNotifyAt = now
                    val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    if (canPostNotifications(this@AgentExecutionService)) {
                        mgr.notify(FOREGROUND_NOTIFICATION_ID, buildExecutionNotification(activity))
                    }
                }
            }
        }
    }

    private fun promoteToForeground(notification: Notification): Boolean {
        return try {
            val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            }
            ServiceCompat.startForeground(
                this,
                FOREGROUND_NOTIFICATION_ID,
                notification,
                fgsType
            )
            true
        } catch (e: Exception) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && e is ForegroundServiceStartNotAllowedException) {
                Log.w(TAG, "Foreground service start not allowed from current state", e)
            } else {
                Log.w(TAG, "Failed to start foreground notification", e)
            }
            false
        }
    }

    private fun buildExecutionNotification(activity: AgentActivityUiState): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            100,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, AgentExecutionService::class.java).apply {
            action = ACTION_STOP_EXECUTION
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            101,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val container = AgentAppContainer.getInstance(applicationContext)
        val strings = LocalizationRegistry.getStrings(AppLanguage.resolveEffective(container.latestLanguage()))
        val stageText = when (activity.stage) {
            AgentStage.IDLE -> strings.backgroundServiceRunning
            AgentStage.ANALYZING -> strings.stageAnalyzing
            AgentStage.DISCOVERING -> strings.stageDiscovering
            AgentStage.PLANNING -> strings.stagePlanning
            AgentStage.SELECTING_TOOL -> strings.stageSelectingTool
            AgentStage.EXECUTING_TOOL -> {
                val runningTool = activity.currentToolCards.lastOrNull { it.status == "RUNNING" }?.toolId
                if (runningTool != null) "${strings.stageExecutingTool}: $runningTool" else strings.stageExecutingTool
            }
            AgentStage.WAITING_APPROVAL -> {
                val pendingName = activity.pendingApproval?.displayName
                if (pendingName != null) "${strings.stageWaitingApproval}: $pendingName" else strings.stageWaitingApproval
            }
            AgentStage.RECEIVING_RESULT -> strings.stageReceivingResult
            AgentStage.VERIFYING -> strings.stageVerifying
            AgentStage.PREPARING_RESPONSE -> strings.stagePreparingResponse
            AgentStage.WAITING_RETRY_BACKOFF -> activity.statusNote?.takeIf { it.isNotBlank() } ?: strings.stageWaitingRetryBackoff
            AgentStage.WAITING_NETWORK -> activity.statusNote?.takeIf { it.isNotBlank() } ?: strings.stageWaitingNetwork
            AgentStage.WAITING_QUOTA -> activity.statusNote?.takeIf { it.isNotBlank() } ?: strings.stageWaitingQuota
        }

        val stepsCount = activity.currentToolCards.size
        val summaryLine = if (stepsCount > 0) "$stageText • ${strings.planSteps}: $stepsCount" else stageText

        return NotificationCompat.Builder(this, ACTIVE_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(currentTaskTitle)
            .setContentText(summaryLine)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$summaryLine\n${strings.backgroundServiceRunning}"))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(contentPendingIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, strings.stop, stopPendingIntent)
            .build()
    }

    private fun acquireWakeLock() {
        runCatching {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG).apply {
                    setReferenceCounted(false)
                }
            }
            if (wakeLock?.isHeld != true) {
                wakeLock?.acquire(30 * 60 * 1000L)
            }
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
    }

    private fun stopForegroundCompat() {
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "Foreground service dataSync timeout reached; pausing/stopping cleanly")
        AgentAppContainer.getInstance(applicationContext).stopGeneration()
        releaseWakeLock()
        stopForegroundCompat()
        stopSelf()
        super.onTimeout(startId, fgsType)
    }

    override fun onDestroy() {
        observerJob?.cancel()
        serviceScope.cancel()
        stopForegroundCompat()
        releaseWakeLock()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "AgentExecutionService"
        private const val WAKE_LOCK_TAG = "MyPersonalAgent::ExecutionWakeLock"
        const val ACTIVE_CHANNEL_ID = "agent_active_execution"
        const val ALERT_CHANNEL_ID = "agent_task_alerts"
        private const val FOREGROUND_NOTIFICATION_ID = 4101
        private const val APPROVAL_ALERT_NOTIFICATION_ID = 4102
        const val OUTCOME_ALERT_NOTIFICATION_ID = 4103

        const val ACTION_START_EXECUTION = "com.example.action.START_AGENT_EXECUTION"
        const val ACTION_STOP_EXECUTION = "com.example.action.STOP_AGENT_EXECUTION"
        const val EXTRA_TASK_TITLE = "extra_task_title"

        fun start(context: Context, taskTitle: String) {
            val appCtx = context.applicationContext
            ensureChannels(appCtx)
            val intent = Intent(appCtx, AgentExecutionService::class.java).apply {
                action = ACTION_START_EXECUTION
                putExtra(EXTRA_TASK_TITLE, taskTitle.take(60))
            }
            runCatching {
                ContextCompat.startForegroundService(appCtx, intent)
            }.onFailure { err ->
                Log.w(TAG, "Could not start foreground service", err)
            }
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext
            runCatching {
                appCtx.stopService(Intent(appCtx, AgentExecutionService::class.java))
            }
        }

        fun canPostNotifications(context: Context): Boolean {
            return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        }

        fun postAlertNotification(
            context: Context,
            notificationId: Int,
            title: String,
            body: String
        ) {
            val appCtx = context.applicationContext
            if (!canPostNotifications(appCtx)) return
            ensureChannels(appCtx)

            val openIntent = Intent(appCtx, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                appCtx,
                notificationId,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notification = NotificationCompat.Builder(appCtx, ALERT_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

            val mgr = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            mgr.notify(notificationId, notification)
        }

        fun ensureChannels(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (mgr.getNotificationChannel(ACTIVE_CHANNEL_ID) == null) {
                mgr.createNotificationChannel(
                    NotificationChannel(
                        ACTIVE_CHANNEL_ID,
                        "Active Agent Execution",
                        NotificationManager.IMPORTANCE_LOW
                    ).apply {
                        description = "Shows live progress while the agent runs tasks in the background."
                        setShowBadge(false)
                    }
                )
            }
            if (mgr.getNotificationChannel(ALERT_CHANNEL_ID) == null) {
                mgr.createNotificationChannel(
                    NotificationChannel(
                        ALERT_CHANNEL_ID,
                        "Agent Alerts & Approvals",
                        NotificationManager.IMPORTANCE_HIGH
                    ).apply {
                        description = "Alerts when background tasks finish, fail, or need user approval."
                    }
                )
            }
        }
    }
}
