package com.example.tool.impl

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.webkit.MimeTypeMap
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.work.Data
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.example.MainActivity
import com.example.data.db.GovernanceDao
import com.example.data.db.ScheduledTaskEntity
import com.example.file.FileAccessRepository
import com.example.security.SecurityGuards
import com.example.tool.engine.AgentTool
import com.example.tool.engine.RiskLevel
import com.example.tool.engine.ToolCategory
import com.example.tool.engine.ToolExecutionContext
import com.example.tool.engine.ToolExecutionOutput
import com.example.tool.engine.ToolManifest
import com.example.tool.engine.VerificationStrategy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

const val REMINDER_CHANNEL_ID = "agent_scheduled_reminders"

internal fun resolveShareMimeType(file: File?, fallback: String? = null): String {
    if (!fallback.isNullOrBlank() && fallback != "application/octet-stream") return fallback
    val ext = file?.extension?.lowercase(Locale.US).orEmpty()
    if (ext.isNotEmpty()) {
        val fromMap = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
        if (!fromMap.isNullOrBlank()) return fromMap
    }
    return when (ext) {
        "md", "txt", "log", "json", "csv", "kt", "py", "js", "ts", "html", "xml", "yaml", "yml" -> "text/plain"
        "m4a", "aac", "mp3", "wav", "ogg" -> "audio/*"
        "mp4", "mkv", "webm" -> "video/*"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "pdf" -> "application/pdf"
        "zip" -> "application/zip"
        else -> "*/*"
    }
}

internal fun parseReminderTriggerMs(
    delaySeconds: Long?,
    delayMinutes: Long?,
    triggerAtEpochMs: Long?,
    triggerAtIso: String?,
    nowMs: Long = System.currentTimeMillis()
): Long {
    if (triggerAtEpochMs != null && triggerAtEpochMs > 0L) {
        return (triggerAtEpochMs - nowMs).coerceAtLeast(0L)
    }
    if (!triggerAtIso.isNullOrBlank()) {
        val raw = triggerAtIso.trim()
        val parsed = tryParseIsoOrLocalDateTime(raw, nowMs)
        if (parsed != null) {
            return (parsed - nowMs).coerceAtLeast(0L)
        }
    }
    if (delaySeconds != null && delaySeconds >= 0L) {
        return (delaySeconds * 1000L).coerceIn(0L, 30L * 86_400_000L)
    }
    if (delayMinutes != null && delayMinutes >= 0L) {
        return (delayMinutes * 60_000L).coerceIn(0L, 30L * 86_400_000L)
    }
    throw IllegalArgumentException("Specify delay_seconds, delay_minutes, trigger_at_iso, or trigger_at_epoch_ms.")
}

private fun tryParseIsoOrLocalDateTime(raw: String, nowMs: Long): Long? {
    val patterns = listOf(
        "yyyy-MM-dd'T'HH:mm:ssXXX",
        "yyyy-MM-dd'T'HH:mm:ss'Z'",
        "yyyy-MM-dd'T'HH:mm:ss",
        "yyyy-MM-dd'T'HH:mm",
        "yyyy-MM-dd HH:mm:ss",
        "yyyy-MM-dd HH:mm"
    )
    for (p in patterns) {
        val sdf = SimpleDateFormat(p, Locale.US).apply {
            isLenient = false
            if (p.endsWith("'Z'")) {
                timeZone = java.util.TimeZone.getTimeZone("UTC")
            }
        }
        val d = runCatching { sdf.parse(raw) }.getOrNull()
        if (d != null) return d.time
    }
    // Support HH:mm or HH:mm:ss for today (or tomorrow if time already passed)
    val timeOnly = Regex("""^(\d{1,2}):(\d{2})(?::(\d{2}))?$""").matchEntire(raw)
    if (timeOnly != null) {
        val h = timeOnly.groupValues[1].toIntOrNull() ?: return null
        val m = timeOnly.groupValues[2].toIntOrNull() ?: return null
        val s = timeOnly.groupValues[3].toIntOrNull() ?: 0
        if (h !in 0..23 || m !in 0..59 || s !in 0..59) return null
        val cal = Calendar.getInstance().apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, h)
            set(Calendar.MINUTE, m)
            set(Calendar.SECOND, s)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= nowMs) {
                add(Calendar.DAY_OF_MONTH, 1)
            }
        }
        return cal.timeInMillis
    }
    return null
}

internal fun postReminderNotificationNow(
    context: Context,
    title: String,
    body: String,
    urgent: Boolean = true
): Boolean {
    val canNotify = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    if (!canNotify) return false

    val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val existing = mgr.getNotificationChannel(REMINDER_CHANNEL_ID)
        if (existing == null) {
            mgr.createNotificationChannel(
                NotificationChannel(
                    REMINDER_CHANNEL_ID,
                    "Personal Reminders & Alerts",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Timed reminders and alerts scheduled by the user"
                    enableVibration(true)
                }
            )
        }
    }
    val launchIntent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
    }
    val pi = PendingIntent.getActivity(
        context,
        (System.currentTimeMillis() and 0x7FFF).toInt(),
        launchIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
    val notif = NotificationCompat.Builder(context, REMINDER_CHANNEL_ID)
        .setSmallIcon(android.R.drawable.ic_popup_reminder)
        .setContentTitle(title.ifBlank { "Reminder" })
        .setContentText(body)
        .setStyle(NotificationCompat.BigTextStyle().bigText(body))
        .setPriority(if (urgent) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
        .setCategory(NotificationCompat.CATEGORY_REMINDER)
        .setContentIntent(pi)
        .setAutoCancel(true)
        .build()
    mgr.notify((System.currentTimeMillis() % Int.MAX_VALUE).toInt(), notif)
    return true
}

private fun compSchema(
    props: Map<String, JSONObject>,
    required: List<String> = emptyList()
): JSONObject {
    val p = JSONObject()
    props.forEach { (k, v) -> p.put(k, v) }
    return JSONObject()
        .put("type", "object")
        .put("properties", p)
        .put("required", JSONArray(required))
}

private fun cProp(type: String, desc: String): JSONObject =
    JSONObject().put("type", type).put("description", desc)

private fun cArrayProp(desc: String): JSONObject =
    JSONObject()
        .put("type", "array")
        .put("items", JSONObject().put("type", "string"))
        .put("description", desc)

private fun cEnumProp(values: List<String>, desc: String): JSONObject =
    JSONObject()
        .put("type", "string")
        .put("enum", JSONArray(values))
        .put("description", desc)

private suspend fun toShareableFileUri(
    appContext: Context,
    fileRepo: FileAccessRepository,
    uriOrPath: String
): Pair<Uri, String> {
    if (uriOrPath.startsWith("content://")) {
        val uri = Uri.parse(uriOrPath)
        val mime = appContext.contentResolver.getType(uri) ?: "*/*"
        return uri to mime
    }
    val srcFile = fileRepo.resolveReadableFile(uriOrPath)
        ?: throw IllegalStateException("File is not accessible: $uriOrPath")
    if (!srcFile.exists() || !srcFile.isFile) {
        throw IllegalStateException("File does not exist or is a directory: $uriOrPath")
    }
    val providerFile = if (
        srcFile.canonicalPath.startsWith(appContext.filesDir.canonicalPath) ||
        srcFile.canonicalPath.startsWith(appContext.cacheDir.canonicalPath)
    ) {
        srcFile
    } else {
        val cacheShared = File(appContext.cacheDir, "shared_intents").apply { mkdirs() }
        val safeName = SecurityGuards.sanitizeDownloadFilename(srcFile.name)
        File(cacheShared, safeName).also { srcFile.copyTo(it, overwrite = true) }
    }
    val uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", providerFile)
    val mime = resolveShareMimeType(srcFile, fileRepo.getFileInfo(uriOrPath)?.mimeType)
    return uri to mime
}

fun buildCompanionActionTools(
    appContext: Context,
    fileRepo: FileAccessRepository,
    governanceDao: GovernanceDao
): List<AgentTool> = listOf(

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "share_content",
            displayName = "Share Content or Files",
            description = "Opens the native Android Share Sheet (or targets a specific messaging/email app) to share text, a single file, or multiple files via FileProvider.",
            category = ToolCategory.SHARE_EXPORT,
            inputSchema = compSchema(
                props = mapOf(
                    "text" to cProp("string", "Plain text or caption to share"),
                    "subject" to cProp("string", "Optional share/email subject"),
                    "title" to cProp("string", "Optional Share Sheet chooser title"),
                    "file_path" to cProp("string", "Optional single workspace/storage file path or content:// URI to attach"),
                    "file_paths" to cArrayProp("Optional list of multiple file paths or URIs to share together"),
                    "target_package" to cProp("string", "Optional Android package name (e.g. org.telegram.messenger, com.whatsapp) to send directly instead of generic chooser")
                )
            ),
            riskLevel = RiskLevel.MEDIUM_RISK,
            isIdempotent = false,
            verificationStrategy = VerificationStrategy.STATE_PERSISTED
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val text = args.optString("text", "").trim()
            val subject = args.optString("subject", "").trim()
            val title = args.optString("title", "").trim().ifBlank { subject.ifBlank { "Share" } }
            val singlePath = args.optString("file_path", "").trim()
            val targetPackage = args.optString("target_package", "").trim()

            val fileInputs = mutableListOf<String>()
            if (singlePath.isNotEmpty()) fileInputs.add(singlePath)
            val arr = args.optJSONArray("file_paths")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val item = arr.optString(i, "").trim()
                    if (item.isNotEmpty() && item !in fileInputs) fileInputs.add(item)
                }
            }

            if (text.isEmpty() && fileInputs.isEmpty()) {
                return ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = false,
                    structuredJson = JSONObject(),
                    summaryForUser = "Provide text, file_path, or file_paths to share.",
                    summaryForModel = "Share failed: text and file_path(s) are all empty.",
                    errorMessage = "Missing share payload"
                )
            }

            return runCatching {
                val resolvedPairs = withContext(Dispatchers.IO) {
                    fileInputs.map { toShareableFileUri(appContext, fileRepo, it) }
                }

                val baseIntent: Intent = when (resolvedPairs.size) {
                    0 -> Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, text)
                        if (subject.isNotEmpty()) putExtra(Intent.EXTRA_SUBJECT, subject)
                    }
                    1 -> {
                        val (uri, mime) = resolvedPairs.first()
                        Intent(Intent.ACTION_SEND).apply {
                            type = mime
                            putExtra(Intent.EXTRA_STREAM, uri)
                            clipData = ClipData.newRawUri(title, uri)
                            if (text.isNotEmpty()) putExtra(Intent.EXTRA_TEXT, text)
                            if (subject.isNotEmpty()) putExtra(Intent.EXTRA_SUBJECT, subject)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                    }
                    else -> {
                        val uris = ArrayList<Uri>(resolvedPairs.map { it.first })
                        val mimes = resolvedPairs.map { it.second }.distinct()
                        val combinedMime = when {
                            mimes.size == 1 -> mimes.first()
                            mimes.all { it.startsWith("image/") } -> "image/*"
                            mimes.all { it.startsWith("audio/") } -> "audio/*"
                            mimes.all { it.startsWith("video/") } -> "video/*"
                            else -> "*/*"
                        }
                        val clip = ClipData.newRawUri(title, uris.first()).apply {
                            uris.drop(1).forEach { addItem(ClipData.Item(it)) }
                        }
                        Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                            type = combinedMime
                            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                            clipData = clip
                            if (text.isNotEmpty()) putExtra(Intent.EXTRA_TEXT, text)
                            if (subject.isNotEmpty()) putExtra(Intent.EXTRA_SUBJECT, subject)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                    }
                }

                val launchIntent: Intent = if (targetPackage.isNotEmpty()) {
                    baseIntent.setPackage(targetPackage)
                    baseIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    baseIntent
                } else {
                    Intent.createChooser(baseIntent, title).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                }

                withContext(Dispatchers.Main.immediate) {
                    appContext.startActivity(launchIntent)
                }

                val modeLabel = when (resolvedPairs.size) {
                    0 -> "text"
                    1 -> "single_file"
                    else -> "multiple_files"
                }
                val evidence = JSONObject()
                    .put("mode", modeLabel)
                    .put("file_count", resolvedPairs.size)
                    .put("has_text", text.isNotEmpty())
                    .put("mime_type", baseIntent.type ?: "*/*")
                    .put("target_package", targetPackage.ifBlank { "system_chooser" })
                    .put("dispatched", true)

                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = true,
                    structuredJson = evidence,
                    summaryForUser = if (resolvedPairs.isEmpty()) {
                        "Opened Android Share Sheet with text."
                    } else {
                        "Opened Android Share Sheet with ${resolvedPairs.size} file(s)."
                    },
                    summaryForModel = evidence.toString(),
                    targetPathOrScope = fileInputs.firstOrNull().orEmpty(),
                    evidenceJson = evidence
                )
            }.getOrElse { e ->
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = false,
                    structuredJson = JSONObject().put("error", e.message ?: "Share failed"),
                    summaryForUser = "Share failed: ${e.message}",
                    summaryForModel = e.message ?: "Share intent failed",
                    errorMessage = e.message
                )
            }
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "compose_communication_intent",
            displayName = "Compose Call, SMS, or Email",
            description = "Opens the phone dialer, SMS composer, or Email composer pre-filled with recipient, subject, body, and optional attachment so the user can review and send.",
            category = ToolCategory.DEVICE,
            inputSchema = compSchema(
                props = mapOf(
                    "mode" to cEnumProp(listOf("dial", "sms", "email"), "Communication action: dial, sms, or email"),
                    "recipient" to cProp("string", "Phone number (for dial/sms) or email address (for email)"),
                    "subject" to cProp("string", "Optional email subject"),
                    "body" to cProp("string", "Optional message body for sms or email"),
                    "cc" to cProp("string", "Optional comma-separated CC email addresses"),
                    "bcc" to cProp("string", "Optional comma-separated BCC email addresses"),
                    "attachment_path" to cProp("string", "Optional file path/URI to attach to email or MMS")
                ),
                required = listOf("mode")
            ),
            riskLevel = RiskLevel.MEDIUM_RISK,
            isIdempotent = false,
            verificationStrategy = VerificationStrategy.STATE_PERSISTED
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val mode = args.optString("mode", "").trim().lowercase(Locale.US)
            val recipient = args.optString("recipient", "").trim()
            val subject = args.optString("subject", "").trim()
            val body = args.optString("body", "").trim()
            val ccRaw = args.optString("cc", "").trim()
            val bccRaw = args.optString("bcc", "").trim()
            val attachmentPath = args.optString("attachment_path", "").trim()

            if (mode !in setOf("dial", "sms", "email")) {
                return ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = false,
                    structuredJson = JSONObject(),
                    summaryForUser = "Invalid mode '$mode'. Expected dial, sms, or email.",
                    summaryForModel = "Invalid mode '$mode'.",
                    errorMessage = "Invalid mode"
                )
            }
            if (mode == "dial" && recipient.isEmpty()) {
                return ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = false,
                    structuredJson = JSONObject(),
                    summaryForUser = "Phone number (recipient) is required for dial mode.",
                    summaryForModel = "Phone number is required for dial mode.",
                    errorMessage = "Missing recipient"
                )
            }

            return runCatching {
                val attachmentPair = if (attachmentPath.isNotEmpty() && (mode == "email" || mode == "sms")) {
                    withContext(Dispatchers.IO) { toShareableFileUri(appContext, fileRepo, attachmentPath) }
                } else null

                val intent: Intent = when (mode) {
                    "dial" -> Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(recipient)}"))
                    "sms" -> {
                        if (attachmentPair != null) {
                            Intent(Intent.ACTION_SEND).apply {
                                type = attachmentPair.second
                                if (recipient.isNotEmpty()) putExtra("address", recipient)
                                if (body.isNotEmpty()) putExtra("sms_body", body)
                                putExtra(Intent.EXTRA_STREAM, attachmentPair.first)
                                clipData = ClipData.newRawUri("attachment", attachmentPair.first)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                        } else {
                            Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(recipient)}")).apply {
                                if (body.isNotEmpty()) putExtra("sms_body", body)
                            }
                        }
                    }
                    "email" -> {
                        val toList = recipient.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toTypedArray()
                        val ccList = ccRaw.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toTypedArray()
                        val bccList = bccRaw.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toTypedArray()

                        if (attachmentPair != null) {
                            Intent(Intent.ACTION_SEND).apply {
                                type = attachmentPair.second
                                if (toList.isNotEmpty()) putExtra(Intent.EXTRA_EMAIL, toList)
                                if (ccList.isNotEmpty()) putExtra(Intent.EXTRA_CC, ccList)
                                if (bccList.isNotEmpty()) putExtra(Intent.EXTRA_BCC, bccList)
                                if (subject.isNotEmpty()) putExtra(Intent.EXTRA_SUBJECT, subject)
                                if (body.isNotEmpty()) putExtra(Intent.EXTRA_TEXT, body)
                                putExtra(Intent.EXTRA_STREAM, attachmentPair.first)
                                clipData = ClipData.newRawUri("attachment", attachmentPair.first)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                        } else {
                            Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${Uri.encode(recipient)}")).apply {
                                if (toList.isNotEmpty()) putExtra(Intent.EXTRA_EMAIL, toList)
                                if (ccList.isNotEmpty()) putExtra(Intent.EXTRA_CC, ccList)
                                if (bccList.isNotEmpty()) putExtra(Intent.EXTRA_BCC, bccList)
                                if (subject.isNotEmpty()) putExtra(Intent.EXTRA_SUBJECT, subject)
                                if (body.isNotEmpty()) putExtra(Intent.EXTRA_TEXT, body)
                            }
                        }
                    }
                    else -> throw IllegalArgumentException("Unsupported mode: $mode")
                }

                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val finalIntent = if (attachmentPair != null && mode == "email") {
                    Intent.createChooser(intent, subject.ifBlank { "Send Email" }).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                } else {
                    intent
                }

                withContext(Dispatchers.Main.immediate) {
                    appContext.startActivity(finalIntent)
                }

                val evidence = JSONObject()
                    .put("mode", mode)
                    .put("recipient", recipient)
                    .put("has_attachment", attachmentPair != null)
                    .put("dispatched", true)

                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = true,
                    structuredJson = evidence,
                    summaryForUser = "Opened $mode composer${if (recipient.isNotEmpty()) " for $recipient" else ""}.",
                    summaryForModel = evidence.toString(),
                    targetPathOrScope = recipient,
                    evidenceJson = evidence
                )
            }.getOrElse { e ->
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = false,
                    structuredJson = JSONObject().put("error", e.message ?: "Composer failed"),
                    summaryForUser = "Could not open $mode composer: ${e.message}",
                    summaryForModel = e.message ?: "No compatible app available",
                    errorMessage = e.message
                )
            }
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "schedule_reminder_notification",
            displayName = "Schedule Reminder Notification",
            description = "Schedules a reliable local reminder notification at a specific future time (ISO date/time or HH:mm), epoch timestamp, or delay in seconds/minutes (delay_seconds=0 fires immediately).",
            category = ToolCategory.TIME_SCHEDULE,
            inputSchema = compSchema(
                props = mapOf(
                    "title" to cProp("string", "Reminder notification title"),
                    "message" to cProp("string", "Reminder body text shown in the notification"),
                    "delay_seconds" to cProp("integer", "Delay in seconds from now (0 posts immediately)"),
                    "delay_minutes" to cProp("integer", "Alternative delay in minutes from now"),
                    "trigger_at_iso" to cProp("string", "Target date/time in local device time (e.g. '2026-12-13 18:30', '2026-12-13T18:30:00', or '18:30')"),
                    "trigger_at_epoch_ms" to cProp("integer", "Target UTC epoch timestamp in milliseconds"),
                    "urgent" to cProp("boolean", "High-importance heads-up reminder alert (default true)")
                ),
                required = listOf("title")
            ),
            requiredAndroidPermissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                listOf(Manifest.permission.POST_NOTIFICATIONS)
            } else emptyList(),
            riskLevel = RiskLevel.LOW_RISK,
            isIdempotent = false,
            verificationStrategy = VerificationStrategy.STATE_PERSISTED
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val title = args.optString("title", "").trim()
            val message = args.optString("message", "").trim().ifBlank { title }
            val urgent = args.optBoolean("urgent", true)
            if (title.isEmpty()) {
                return ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = false,
                    structuredJson = JSONObject(),
                    summaryForUser = "Reminder title is required.",
                    summaryForModel = "Reminder title is required.",
                    errorMessage = "Missing title"
                )
            }

            return runCatching {
                val nowMs = System.currentTimeMillis()
                val delaySec = if (args.has("delay_seconds") && !args.isNull("delay_seconds")) args.optLong("delay_seconds") else null
                val delayMin = if (args.has("delay_minutes") && !args.isNull("delay_minutes")) args.optLong("delay_minutes") else null
                val epochMs = if (args.has("trigger_at_epoch_ms") && !args.isNull("trigger_at_epoch_ms")) args.optLong("trigger_at_epoch_ms") else null
                val iso = args.optString("trigger_at_iso", "").takeIf { it.isNotBlank() }

                val delayMs = parseReminderTriggerMs(
                    delaySeconds = delaySec,
                    delayMinutes = delayMin,
                    triggerAtEpochMs = epochMs,
                    triggerAtIso = iso,
                    nowMs = nowMs
                )
                val triggerAtMs = nowMs + delayMs
                val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                val reminderId = UUID.randomUUID().toString()

                if (delayMs <= 2_000L) {
                    val posted = postReminderNotificationNow(appContext, title, message, urgent)
                    governanceDao.upsertScheduledTask(
                        ScheduledTaskEntity(
                            id = reminderId,
                            workRequestId = "immediate",
                            title = title,
                            payload = message,
                            triggerAtMs = triggerAtMs,
                            status = if (posted) "COMPLETED" else "FAILED"
                        )
                    )
                    if (!posted) {
                        throw SecurityException("POST_NOTIFICATIONS permission is required to display reminders.")
                    }
                    val evidence = JSONObject()
                        .put("reminder_id", reminderId)
                        .put("mode", "immediate")
                        .put("title", title)
                        .put("message", message)
                        .put("trigger_at_ms", triggerAtMs)
                        .put("trigger_formatted", fmt.format(Date(triggerAtMs)))
                    ToolExecutionOutput(
                        callId = context.executionId,
                        executionId = context.executionId,
                        success = true,
                        structuredJson = evidence,
                        summaryForUser = "Sent reminder notification '$title'.",
                        summaryForModel = evidence.toString(),
                        evidenceJson = evidence
                    )
                } else {
                    val req = OneTimeWorkRequestBuilder<ScheduledReminderWorker>()
                        .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                        .addTag("agent_reminder_$reminderId")
                        .setInputData(
                            Data.Builder()
                                .putString("title", title)
                                .putString("message", message)
                                .putString("payload", context.taskId)
                                .putString("scheduled_id", reminderId)
                                .putBoolean("urgent", urgent)
                                .build()
                        )
                        .build()
                    WorkManager.getInstance(appContext).enqueue(req)
                    governanceDao.upsertScheduledTask(
                        ScheduledTaskEntity(
                            id = reminderId,
                            workRequestId = req.id.toString(),
                            title = title,
                            payload = message,
                            triggerAtMs = triggerAtMs,
                            status = "SCHEDULED"
                        )
                    )
                    val evidence = JSONObject()
                        .put("reminder_id", reminderId)
                        .put("work_id", req.id.toString())
                        .put("mode", "scheduled")
                        .put("title", title)
                        .put("message", message)
                        .put("delay_seconds", delayMs / 1000L)
                        .put("trigger_at_ms", triggerAtMs)
                        .put("trigger_formatted", fmt.format(Date(triggerAtMs)))
                    ToolExecutionOutput(
                        callId = context.executionId,
                        executionId = context.executionId,
                        success = true,
                        structuredJson = evidence,
                        summaryForUser = "Scheduled reminder '$title' for ${fmt.format(Date(triggerAtMs))}.",
                        summaryForModel = evidence.toString(),
                        evidenceJson = evidence
                    )
                }
            }.getOrElse { e ->
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = false,
                    structuredJson = JSONObject().put("error", e.message ?: "Reminder failed"),
                    summaryForUser = "Reminder failed: ${e.message}",
                    summaryForModel = e.message ?: "Reminder scheduling failed",
                    errorMessage = e.message
                )
            }
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "record_audio_note",
            displayName = "Record Microphone Audio Note",
            description = "Records real audio from the device microphone (.m4a AAC) for the requested duration in seconds and saves it to workspace or storage.",
            category = ToolCategory.AUDIO,
            inputSchema = compSchema(
                props = mapOf(
                    "duration_seconds" to cProp("integer", "Recording duration in seconds (1..120, default 10)"),
                    "output_path" to cProp("string", "Optional destination path (e.g. 'recordings/meeting.m4a' or '/storage/emulated/0/Recordings/note.m4a')")
                )
            ),
            requiredAndroidPermissions = listOf(Manifest.permission.RECORD_AUDIO),
            riskLevel = RiskLevel.MEDIUM_RISK,
            timeoutMs = 135_000L,
            maxRetries = 0,
            isIdempotent = false,
            concurrencySafe = false,
            verificationStrategy = VerificationStrategy.FILE_EXISTS_AND_SIZE
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val granted = ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) {
                return ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = false,
                    structuredJson = JSONObject(),
                    summaryForUser = "Microphone permission (RECORD_AUDIO) is required.",
                    summaryForModel = "RECORD_AUDIO permission not granted.",
                    errorMessage = "Missing Android permission"
                )
            }

            val durationSec = args.optInt("duration_seconds", 10).coerceIn(1, 120)
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val requestedPath = args.optString("output_path", "").trim()
                .ifBlank { "recordings/voice_note_$stamp.m4a" }
                .let { if (it.endsWith(".m4a", ignoreCase = true) || it.endsWith(".mp4", ignoreCase = true)) it else "$it.m4a" }

            val outFile = fileRepo.resolveWritableFile(requestedPath)
                ?: return ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = false,
                    structuredJson = JSONObject(),
                    summaryForUser = "Invalid or inaccessible output path: $requestedPath",
                    summaryForModel = "Cannot write to $requestedPath",
                    errorMessage = "Invalid output path"
                )

            return withContext(Dispatchers.IO) {
                var recorder: MediaRecorder? = null
                var recordingStarted = false
                val startRecMs = System.currentTimeMillis()
                try {
                    outFile.parentFile?.mkdirs()
                    @Suppress("DEPRECATION")
                    recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        MediaRecorder(appContext)
                    } else {
                        MediaRecorder()
                    }
                    recorder.apply {
                        setAudioSource(MediaRecorder.AudioSource.MIC)
                        setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                        setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                        setAudioSamplingRate(44_100)
                        setAudioEncodingBitRate(128_000)
                        setOutputFile(outFile.absolutePath)
                        prepare()
                        start()
                    }
                    recordingStarted = true

                    val totalMs = durationSec * 1000L
                    while (System.currentTimeMillis() - startRecMs < totalMs) {
                        val remaining = totalMs - (System.currentTimeMillis() - startRecMs)
                        delay(minOf(200L, remaining.coerceAtLeast(1L)))
                    }

                    runCatching { recorder.stop() }
                    recordingStarted = false
                    runCatching { recorder.release() }
                    recorder = null

                    if (!outFile.exists() || outFile.length() <= 0L) {
                        throw IllegalStateException("Audio recording produced an empty file.")
                    }

                    val actualDurationSec = ((System.currentTimeMillis() - startRecMs) / 1000.0)
                    val info = fileRepo.getFileInfo(outFile.canonicalPath)
                    val storedPath = info?.uriOrPath ?: outFile.canonicalPath
                    val json = JSONObject()
                        .put("file_path", storedPath)
                        .put("absolute_path", outFile.canonicalPath)
                        .put("size_bytes", outFile.length())
                        .put("duration_seconds", String.format(Locale.US, "%.1f", actualDurationSec).toDouble())
                        .put("format", "audio/mp4 (AAC .m4a)")

                    ToolExecutionOutput(
                        callId = context.executionId,
                        executionId = context.executionId,
                        success = true,
                        structuredJson = json,
                        summaryForUser = "Recorded ${durationSec}s audio note to ${outFile.name} (${outFile.length()} bytes).",
                        summaryForModel = json.toString(),
                        targetPathOrScope = storedPath,
                        evidenceJson = json
                    )
                } catch (c: CancellationException) {
                    if (recordingStarted && recorder != null) {
                        runCatching { recorder.stop() }
                    }
                    runCatching { recorder?.release() }
                    throw c
                } catch (e: Exception) {
                    if (recordingStarted && recorder != null) {
                        runCatching { recorder.stop() }
                    }
                    runCatching { recorder?.release() }
                    if (outFile.exists() && outFile.length() == 0L) {
                        runCatching { outFile.delete() }
                    }
                    ToolExecutionOutput(
                        callId = context.executionId,
                        executionId = context.executionId,
                        success = false,
                        structuredJson = JSONObject().put("error", e.message ?: "Recording failed"),
                        summaryForUser = "Audio recording failed: ${e.message}",
                        summaryForModel = e.message ?: "Microphone capture failed",
                        targetPathOrScope = requestedPath,
                        errorMessage = e.message
                    )
                }
            }
        }
    }
)
