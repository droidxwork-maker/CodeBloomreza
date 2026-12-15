package com.example.tool.impl

import android.Manifest
import android.app.ActivityManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.Settings
import androidx.core.content.FileProvider
import com.example.accessibility.AgentAccessibilityController
import com.example.accessibility.AgentOverlayMode
import com.example.file.FileAccessRepository
import com.example.security.SecurityGuards
import com.example.tool.engine.AgentTool
import com.example.tool.engine.RiskLevel
import com.example.tool.engine.ToolCategory
import com.example.tool.engine.ToolExecutionContext
import com.example.tool.engine.ToolExecutionOutput
import com.example.tool.engine.ToolManifest
import com.example.tool.engine.VerificationStrategy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

private fun devIntSchema(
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

private fun sProp(type: String, desc: String): JSONObject =
    JSONObject().put("type", type).put("description", desc)

private fun enumProp(values: List<String>, desc: String): JSONObject =
    JSONObject()
        .put("type", "string")
        .put("enum", JSONArray(values))
        .put("description", desc)

fun buildDeviceAppIntegrationTools(
    appContext: Context,
    fileRepo: FileAccessRepository
): List<AgentTool> = listOf(

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "list_installed_apps",
            displayName = "List Installed Launcher Apps",
            description = "Lists launchable apps on the device matching an optional name or package filter.",
            category = ToolCategory.DEVICE,
            inputSchema = devIntSchema(
                mapOf(
                    "query" to sProp("string", "Optional filter by app name or package ID"),
                    "max_results" to sProp("integer", "Maximum apps to return (default 40, max 100)")
                )
            ),
            riskLevel = RiskLevel.READ_ONLY,
            verificationStrategy = VerificationStrategy.NONE_READ_ONLY
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput = withContext(Dispatchers.IO) {
            val query = args.optString("query", "").trim().lowercase()
            val maxResults = args.optInt("max_results", 40).coerceIn(1, 100)
            val pm = appContext.packageManager
            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolved = pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
            val arr = JSONArray()
            val seen = mutableSetOf<String>()
            resolved.forEach { info ->
                if (arr.length() >= maxResults) return@forEach
                val pkg = info.activityInfo?.packageName ?: return@forEach
                if (!seen.add(pkg)) return@forEach
                val label = runCatching { info.loadLabel(pm).toString() }.getOrDefault(pkg)
                if (query.isEmpty() || label.lowercase().contains(query) || pkg.lowercase().contains(query)) {
                    arr.put(
                        JSONObject()
                            .put("app_name", label)
                            .put("package_name", pkg)
                    )
                }
            }
            val json = JSONObject().put("count", arr.length()).put("apps", arr)
            ToolExecutionOutput(
                callId = context.executionId,
                executionId = context.executionId,
                success = true,
                structuredJson = json,
                summaryForUser = "Found ${arr.length()} launchable app(s).",
                summaryForModel = json.toString()
            )
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "launch_app_or_intent",
            displayName = "Launch App / Deep Link / Settings / Intent",
            description = "Launches an installed app by package name, opens an app deep link (e.g. market://search?q=...), opens an Android Settings screen, opens a URL/map/dialer/email/SMS intent, or shares a file. In Agent Screen mode it automatically returns the updated screen UI tree.",
            category = ToolCategory.DEVICE,
            inputSchema = devIntSchema(
                props = mapOf(
                    "action_type" to enumProp(
                        listOf("launch_package", "open_deep_link", "open_settings", "open_url", "dial_phone", "compose_email", "compose_sms", "open_map", "share_file"),
                        "Android intent action to perform"
                    ),
                    "package_name" to sProp("string", "Target package name for launch_package (e.g. com.android.vending)"),
                    "target" to sProp("string", "Deep link URI (market://search?q=..., market://details?id=...), settings section (wifi, bluetooth, apps, display, sound, battery, location, notifications, settings), https:// URL, phone, email, map query, or file path"),
                    "subject" to sProp("string", "Optional email subject or share title"),
                    "body" to sProp("string", "Optional email/SMS/share message body")
                ),
                required = listOf("action_type")
            ),
            riskLevel = RiskLevel.MEDIUM_RISK,
            isIdempotent = false,
            concurrencySafe = false,
            verificationStrategy = VerificationStrategy.STATE_PERSISTED
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput = withContext(Dispatchers.Main.immediate) {
            val actionType = args.optString("action_type", "").trim()
            val pkg = args.optString("package_name", "").trim()
            val target = args.optString("target", "").trim()
            val subject = args.optString("subject", "").trim()
            val body = args.optString("body", "").trim()

            runCatching {
                val intent: Intent = when (actionType) {
                    "launch_package" -> {
                        if (pkg.isEmpty()) throw IllegalArgumentException("package_name is required")
                        appContext.packageManager.getLaunchIntentForPackage(pkg)
                            ?: throw IllegalStateException("App not installed or not launchable: $pkg")
                    }
                    "open_deep_link" -> {
                        if (target.isEmpty()) throw IllegalArgumentException("target deep link URI is required")
                        val parsed = Uri.parse(target)
                        val scheme = parsed.scheme?.lowercase().orEmpty()
                        val allowedDeepSchemes = setOf(
                            "market", "tg", "whatsapp", "instagram", "youtube",
                            "vnd.youtube", "spotify", "twitter", "x", "mailto", "tel", "geo"
                        )
                        if (scheme == "https") {
                            when (val v = SecurityGuards.validateWebUrl(target)) {
                                is SecurityGuards.UrlValidationResult.Invalid -> throw SecurityException(v.reason)
                                is SecurityGuards.UrlValidationResult.Valid -> Intent(Intent.ACTION_VIEW, Uri.parse(v.normalizedUrl))
                            }
                        } else if (scheme in allowedDeepSchemes) {
                            Intent(Intent.ACTION_VIEW, parsed)
                        } else {
                            throw SecurityException("Unsupported or blocked deep link scheme: '$scheme'")
                        }
                    }
                    "open_settings" -> {
                        val settingsAction = when (target.lowercase()) {
                            "wifi", "wi-fi" -> Settings.ACTION_WIFI_SETTINGS
                            "bluetooth", "bt" -> Settings.ACTION_BLUETOOTH_SETTINGS
                            "location", "gps" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
                            "display", "screen", "brightness" -> Settings.ACTION_DISPLAY_SETTINGS
                            "sound", "audio", "volume" -> Settings.ACTION_SOUND_SETTINGS
                            "battery", "power" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
                            "apps", "applications" -> Settings.ACTION_APPLICATION_SETTINGS
                            "notifications", "notif" -> Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS
                            "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
                            "date", "time" -> Settings.ACTION_DATE_SETTINGS
                            "security", "privacy" -> Settings.ACTION_SECURITY_SETTINGS
                            "network", "internet", "mobile_data" -> Settings.ACTION_WIRELESS_SETTINGS
                            else -> Settings.ACTION_SETTINGS
                        }
                        Intent(settingsAction)
                    }
                    "open_url" -> {
                        when (val v = SecurityGuards.validateWebUrl(target)) {
                            is SecurityGuards.UrlValidationResult.Invalid -> throw SecurityException(v.reason)
                            is SecurityGuards.UrlValidationResult.Valid ->
                                Intent(Intent.ACTION_VIEW, Uri.parse(v.normalizedUrl))
                        }
                    }
                    "dial_phone" -> {
                        if (target.isEmpty()) throw IllegalArgumentException("target phone number is required")
                        Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(target)}"))
                    }
                    "compose_email" -> {
                        Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${Uri.encode(target)}")).apply {
                            if (subject.isNotEmpty()) putExtra(Intent.EXTRA_SUBJECT, subject)
                            if (body.isNotEmpty()) putExtra(Intent.EXTRA_TEXT, body)
                        }
                    }
                    "compose_sms" -> {
                        Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(target)}")).apply {
                            if (body.isNotEmpty()) putExtra("sms_body", body)
                        }
                    }
                    "open_map" -> {
                        if (target.isEmpty()) throw IllegalArgumentException("target location or coordinates required")
                        Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(target)}"))
                    }
                    "share_file" -> {
                        if (target.isEmpty()) throw IllegalArgumentException("target file path or URI is required")
                        val shareUri: Uri = if (target.startsWith("content://")) {
                            Uri.parse(target)
                        } else {
                            val srcFile = fileRepo.resolveReadableFile(target)
                                ?: throw IllegalStateException("File not accessible: $target")
                            if (!srcFile.exists()) throw IllegalStateException("File does not exist: $target")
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
                            FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", providerFile)
                        }
                        val mime = fileRepo.getFileInfo(target)?.mimeType ?: "*/*"
                        val sendIntent = Intent(Intent.ACTION_SEND).apply {
                            type = mime
                            putExtra(Intent.EXTRA_STREAM, shareUri)
                            if (subject.isNotEmpty()) putExtra(Intent.EXTRA_SUBJECT, subject)
                            if (body.isNotEmpty()) putExtra(Intent.EXTRA_TEXT, body)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        Intent.createChooser(sendIntent, subject.ifBlank { "Share file" })
                    }
                    else -> throw IllegalArgumentException("Unsupported action_type: $actionType")
                }

                val overlayMode = AgentAccessibilityController.overlayMode.value
                val overlayActive = overlayMode == AgentOverlayMode.ACTIVE_EXPANDED ||
                    overlayMode == AgentOverlayMode.ACTIVE_MINIMIZED
                if (overlayMode == AgentOverlayMode.ACTIVE_EXPANDED) {
                    AgentAccessibilityController.minimizeOverlayForExecution()
                    delay(120L)
                }

                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                appContext.startActivity(intent)

                val evidence = JSONObject()
                    .put("action_type", actionType)
                    .put("target", target.ifBlank { pkg })
                    .put("launched", true)

                if (overlayActive && AgentAccessibilityController.isServiceConnected.value) {
                    delay(550L)
                    val snap = AgentAccessibilityController.inspectActiveScreen()
                    if (snap.success) {
                        evidence.put("active_package", snap.activePackage)
                        evidence.put("window_title", snap.windowTitle)
                        evidence.put("node_count", snap.nodes.size)
                        evidence.put("ui_tree", snap.toCompactPromptText())
                    }
                }

                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = true,
                    structuredJson = evidence,
                    summaryForUser = "Launched $actionType (${target.ifBlank { pkg }})",
                    summaryForModel = evidence.toString(),
                    targetPathOrScope = target.ifBlank { pkg },
                    evidenceJson = evidence
                )
            }.getOrElse { e ->
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = false,
                    structuredJson = JSONObject().put("error", e.message ?: "Launch failed"),
                    summaryForUser = "Failed to launch $actionType: ${e.message}",
                    summaryForModel = e.message ?: "Launch failed",
                    targetPathOrScope = target.ifBlank { pkg },
                    errorMessage = e.message
                )
            }
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "set_device_alarm_or_timer",
            displayName = "Set Device Alarm or Timer",
            description = "Creates a real Android clock alarm (hour & minute) or countdown timer (seconds).",
            category = ToolCategory.TIME_SCHEDULE,
            inputSchema = devIntSchema(
                props = mapOf(
                    "mode" to enumProp(listOf("alarm", "timer"), "Create an alarm or countdown timer"),
                    "hour" to sProp("integer", "Alarm hour (0..23) for mode=alarm"),
                    "minute" to sProp("integer", "Alarm minute (0..59) for mode=alarm"),
                    "seconds" to sProp("integer", "Countdown duration in seconds (1..86400) for mode=timer"),
                    "label" to sProp("string", "Alarm or timer label"),
                    "skip_ui" to sProp("boolean", "Attempt silent creation if supported by Clock app (default true)")
                ),
                required = listOf("mode")
            ),
            riskLevel = RiskLevel.MEDIUM_RISK,
            isIdempotent = false,
            verificationStrategy = VerificationStrategy.STATE_PERSISTED
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput = withContext(Dispatchers.Main.immediate) {
            val mode = args.optString("mode", "alarm").lowercase()
            val label = args.optString("label", "Personal Agent").ifBlank { "Personal Agent" }
            val skipUi = args.optBoolean("skip_ui", true)
            runCatching {
                val intent = if (mode == "timer") {
                    val secs = args.optInt("seconds", 60).coerceIn(1, 86_400)
                    Intent(AlarmClock.ACTION_SET_TIMER).apply {
                        putExtra(AlarmClock.EXTRA_LENGTH, secs)
                        putExtra(AlarmClock.EXTRA_MESSAGE, label)
                        putExtra(AlarmClock.EXTRA_SKIP_UI, skipUi)
                    }
                } else {
                    val hour = args.optInt("hour", -1)
                    val minute = args.optInt("minute", -1)
                    if (hour !in 0..23 || minute !in 0..59) {
                        throw IllegalArgumentException("Valid hour (0..23) and minute (0..59) are required for alarm")
                    }
                    Intent(AlarmClock.ACTION_SET_ALARM).apply {
                        putExtra(AlarmClock.EXTRA_HOUR, hour)
                        putExtra(AlarmClock.EXTRA_MINUTES, minute)
                        putExtra(AlarmClock.EXTRA_MESSAGE, label)
                        putExtra(AlarmClock.EXTRA_SKIP_UI, skipUi)
                    }
                }
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                appContext.startActivity(intent)
                val evidence = JSONObject()
                    .put("mode", mode)
                    .put("label", label)
                    .put("dispatched", true)
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = true,
                    structuredJson = evidence,
                    summaryForUser = "Dispatched $mode '$label' to system Clock.",
                    summaryForModel = evidence.toString(),
                    evidenceJson = evidence
                )
            }.getOrElse { e ->
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = false,
                    structuredJson = JSONObject(),
                    summaryForUser = "Clock action failed: ${e.message}",
                    summaryForModel = e.message ?: "Clock intent unavailable",
                    errorMessage = e.message
                )
            }
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "search_contacts",
            displayName = "Search Device Contacts",
            description = "Searches contacts by name or phone number using Android ContactsContract.",
            category = ToolCategory.DEVICE,
            inputSchema = devIntSchema(
                props = mapOf(
                    "query" to sProp("string", "Name or phone substring (empty returns recent/alphabetical contacts)"),
                    "max_results" to sProp("integer", "Maximum contacts to return (default 20, max 50)")
                )
            ),
            requiredAndroidPermissions = listOf(Manifest.permission.READ_CONTACTS),
            riskLevel = RiskLevel.READ_ONLY,
            verificationStrategy = VerificationStrategy.NONE_READ_ONLY
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput = withContext(Dispatchers.IO) {
            val query = args.optString("query", "").trim()
            val maxResults = args.optInt("max_results", 20).coerceIn(1, 50)
            val projection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            )
            val selection = if (query.isNotEmpty()) {
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ? OR ${ContactsContract.CommonDataKinds.Phone.NUMBER} LIKE ?"
            } else null
            val selArgs = if (query.isNotEmpty()) arrayOf("%$query%", "%$query%") else null

            val contacts = JSONArray()
            val seen = mutableSetOf<String>()
            runCatching {
                appContext.contentResolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    projection,
                    selection,
                    selArgs,
                    "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
                )?.use { cursor ->
                    val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                    val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                    while (cursor.moveToNext() && contacts.length() < maxResults) {
                        val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else ""
                        val phone = if (numIdx >= 0) cursor.getString(numIdx).orEmpty() else ""
                        val key = "$name|$phone"
                        if (seen.add(key)) {
                            contacts.put(JSONObject().put("name", name).put("phone", phone))
                        }
                    }
                }
                val json = JSONObject().put("count", contacts.length()).put("contacts", contacts)
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = true,
                    structuredJson = json,
                    summaryForUser = "Found ${contacts.length()} contact(s).",
                    summaryForModel = SecurityGuards.wrapUntrustedContent("contacts", json.toString())
                )
            }.getOrElse { e ->
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = false,
                    structuredJson = JSONObject(),
                    summaryForUser = "Contacts query failed: ${e.message}",
                    summaryForModel = e.message ?: "Contacts query failed",
                    errorMessage = e.message
                )
            }
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "list_calendar_events",
            displayName = "List Calendar Events",
            description = "Reads upcoming or range-bounded events from the device Calendar.",
            category = ToolCategory.TIME_SCHEDULE,
            inputSchema = devIntSchema(
                props = mapOf(
                    "days_ahead" to sProp("integer", "Number of days ahead from now to query (default 7, max 90)"),
                    "max_results" to sProp("integer", "Maximum events to return (default 25, max 100)")
                )
            ),
            requiredAndroidPermissions = listOf(Manifest.permission.READ_CALENDAR),
            riskLevel = RiskLevel.READ_ONLY,
            verificationStrategy = VerificationStrategy.NONE_READ_ONLY
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput = withContext(Dispatchers.IO) {
            val daysAhead = args.optInt("days_ahead", 7).coerceIn(1, 90)
            val maxResults = args.optInt("max_results", 25).coerceIn(1, 100)
            val startMs = System.currentTimeMillis()
            val endMs = startMs + daysAhead * 86_400_000L
            val isoFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)

            runCatching {
                val uriBuilder = CalendarContract.Instances.CONTENT_URI.buildUpon()
                android.content.ContentUris.appendId(uriBuilder, startMs)
                android.content.ContentUris.appendId(uriBuilder, endMs)
                val projection = arrayOf(
                    CalendarContract.Instances.EVENT_ID,
                    CalendarContract.Instances.TITLE,
                    CalendarContract.Instances.BEGIN,
                    CalendarContract.Instances.END,
                    CalendarContract.Instances.EVENT_LOCATION
                )
                val arr = JSONArray()
                appContext.contentResolver.query(
                    uriBuilder.build(),
                    projection,
                    null,
                    null,
                    "${CalendarContract.Instances.BEGIN} ASC"
                )?.use { cursor ->
                    val idIdx = cursor.getColumnIndex(CalendarContract.Instances.EVENT_ID)
                    val titleIdx = cursor.getColumnIndex(CalendarContract.Instances.TITLE)
                    val beginIdx = cursor.getColumnIndex(CalendarContract.Instances.BEGIN)
                    val endIdx = cursor.getColumnIndex(CalendarContract.Instances.END)
                    val locIdx = cursor.getColumnIndex(CalendarContract.Instances.EVENT_LOCATION)
                    while (cursor.moveToNext() && arr.length() < maxResults) {
                        val begin = if (beginIdx >= 0) cursor.getLong(beginIdx) else 0L
                        val end = if (endIdx >= 0) cursor.getLong(endIdx) else 0L
                        arr.put(
                            JSONObject()
                                .put("event_id", if (idIdx >= 0) cursor.getLong(idIdx) else 0L)
                                .put("title", if (titleIdx >= 0) cursor.getString(titleIdx).orEmpty() else "")
                                .put("begin_ms", begin)
                                .put("begin_formatted", isoFmt.format(Date(begin)))
                                .put("end_ms", end)
                                .put("location", if (locIdx >= 0) cursor.getString(locIdx).orEmpty() else "")
                        )
                    }
                }
                val json = JSONObject().put("count", arr.length()).put("events", arr)
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = true,
                    structuredJson = json,
                    summaryForUser = "Found ${arr.length()} calendar event(s) in next $daysAhead day(s).",
                    summaryForModel = SecurityGuards.wrapUntrustedContent("calendar", json.toString())
                )
            }.getOrElse { e ->
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = false,
                    structuredJson = JSONObject(),
                    summaryForUser = "Calendar read failed: ${e.message}",
                    summaryForModel = e.message ?: "Calendar read failed",
                    errorMessage = e.message
                )
            }
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "create_calendar_event",
            displayName = "Create Calendar Event",
            description = "Inserts a new event into the user's primary writable device calendar.",
            category = ToolCategory.TIME_SCHEDULE,
            inputSchema = devIntSchema(
                props = mapOf(
                    "title" to sProp("string", "Event title"),
                    "start_epoch_ms" to sProp("integer", "Event start timestamp in epoch milliseconds"),
                    "duration_minutes" to sProp("integer", "Duration in minutes (default 60)"),
                    "description" to sProp("string", "Optional event notes"),
                    "location" to sProp("string", "Optional event location")
                ),
                required = listOf("title", "start_epoch_ms")
            ),
            requiredAndroidPermissions = listOf(
                Manifest.permission.READ_CALENDAR,
                Manifest.permission.WRITE_CALENDAR
            ),
            riskLevel = RiskLevel.MEDIUM_RISK,
            isIdempotent = false,
            verificationStrategy = VerificationStrategy.STATE_PERSISTED
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput = withContext(Dispatchers.IO) {
            val title = args.optString("title", "").trim()
            val startMs = args.optLong("start_epoch_ms", 0L)
            val durationMin = args.optInt("duration_minutes", 60).coerceIn(5, 10_080)
            val desc = args.optString("description", "")
            val location = args.optString("location", "")
            if (title.isEmpty() || startMs <= 0L) {
                return@withContext ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = false,
                    structuredJson = JSONObject(),
                    summaryForUser = "Title and valid start_epoch_ms are required.",
                    summaryForModel = "Invalid calendar event parameters",
                    errorMessage = "Invalid parameters"
                )
            }

            runCatching {
                var calendarId: Long? = null
                appContext.contentResolver.query(
                    CalendarContract.Calendars.CONTENT_URI,
                    arrayOf(
                        CalendarContract.Calendars._ID,
                        CalendarContract.Calendars.IS_PRIMARY,
                        CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL
                    ),
                    "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ?",
                    arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString()),
                    "${CalendarContract.Calendars.IS_PRIMARY} DESC"
                )?.use { cur ->
                    if (cur.moveToFirst()) {
                        calendarId = cur.getLong(0)
                    }
                }
                val resolvedCalId = calendarId
                    ?: throw IllegalStateException("No writable local or synced calendar found on device.")

                val values = ContentValues().apply {
                    put(CalendarContract.Events.DTSTART, startMs)
                    put(CalendarContract.Events.DTEND, startMs + durationMin * 60_000L)
                    put(CalendarContract.Events.TITLE, title)
                    if (desc.isNotBlank()) put(CalendarContract.Events.DESCRIPTION, desc)
                    if (location.isNotBlank()) put(CalendarContract.Events.EVENT_LOCATION, location)
                    put(CalendarContract.Events.CALENDAR_ID, resolvedCalId)
                    put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
                }
                val insertedUri = appContext.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
                    ?: throw IllegalStateException("CalendarProvider returned null URI")
                val eventId = insertedUri.lastPathSegment?.toLongOrNull() ?: -1L
                val evidence = JSONObject()
                    .put("event_id", eventId)
                    .put("calendar_id", resolvedCalId)
                    .put("uri", insertedUri.toString())
                    .put("title", title)
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = true,
                    structuredJson = evidence,
                    summaryForUser = "Created calendar event '$title' (ID: $eventId).",
                    summaryForModel = evidence.toString(),
                    evidenceJson = evidence
                )
            }.getOrElse { e ->
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = false,
                    structuredJson = JSONObject(),
                    summaryForUser = "Failed to create event: ${e.message}",
                    summaryForModel = e.message ?: "Calendar insert failed",
                    errorMessage = e.message
                )
            }
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "update_calendar_event",
            displayName = "Update Calendar Event",
            description = "Updates an existing calendar event by event_id (title, start/end time, duration, location, or description) and verifies persistence.",
            category = ToolCategory.TIME_SCHEDULE,
            inputSchema = devIntSchema(
                props = mapOf(
                    "event_id" to sProp("integer", "Numeric Calendar event ID obtained from list_calendar_events or create_calendar_event"),
                    "title" to sProp("string", "Updated event title (optional)"),
                    "start_epoch_ms" to sProp("integer", "Updated start timestamp in epoch ms (optional)"),
                    "duration_minutes" to sProp("integer", "Updated duration in minutes (optional)"),
                    "description" to sProp("string", "Updated description/notes (optional)"),
                    "location" to sProp("string", "Updated location (optional)")
                ),
                required = listOf("event_id")
            ),
            requiredAndroidPermissions = listOf(
                Manifest.permission.READ_CALENDAR,
                Manifest.permission.WRITE_CALENDAR
            ),
            riskLevel = RiskLevel.MEDIUM_RISK,
            isIdempotent = true,
            verificationStrategy = VerificationStrategy.STATE_PERSISTED
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput = withContext(Dispatchers.IO) {
            val eventId = args.optLong("event_id", -1L)
            if (eventId <= 0L) {
                return@withContext ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = false,
                    structuredJson = JSONObject(),
                    summaryForUser = "A valid positive event_id is required.",
                    summaryForModel = "Invalid event_id",
                    errorMessage = "Invalid event_id"
                )
            }

            runCatching {
                val eventUri = android.content.ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId)
                var currentStart = 0L
                var currentEnd = 0L
                var currentTitle = ""
                var found = false

                appContext.contentResolver.query(
                    eventUri,
                    arrayOf(
                        CalendarContract.Events.TITLE,
                        CalendarContract.Events.DTSTART,
                        CalendarContract.Events.DTEND
                    ),
                    null,
                    null,
                    null
                )?.use { cur ->
                    if (cur.moveToFirst()) {
                        found = true
                        currentTitle = cur.getString(0).orEmpty()
                        currentStart = cur.getLong(1)
                        currentEnd = cur.getLong(2)
                    }
                }
                if (!found) {
                    throw IllegalStateException("Calendar event ID $eventId not found.")
                }

                val values = ContentValues()
                if (args.has("title") && !args.isNull("title")) {
                    val t = args.optString("title", "").trim()
                    if (t.isNotEmpty()) values.put(CalendarContract.Events.TITLE, t)
                }
                if (args.has("description") && !args.isNull("description")) {
                    values.put(CalendarContract.Events.DESCRIPTION, args.optString("description", ""))
                }
                if (args.has("location") && !args.isNull("location")) {
                    values.put(CalendarContract.Events.EVENT_LOCATION, args.optString("location", ""))
                }
                val newStart = if (args.has("start_epoch_ms") && !args.isNull("start_epoch_ms")) {
                    args.optLong("start_epoch_ms", currentStart).takeIf { it > 0L } ?: currentStart
                } else currentStart
                val oldDuration = (currentEnd - currentStart).takeIf { it > 0L } ?: 3_600_000L
                val newDurationMs = if (args.has("duration_minutes") && !args.isNull("duration_minutes")) {
                    args.optInt("duration_minutes", 60).coerceIn(5, 10_080) * 60_000L
                } else oldDuration

                if (args.has("start_epoch_ms") || args.has("duration_minutes")) {
                    values.put(CalendarContract.Events.DTSTART, newStart)
                    values.put(CalendarContract.Events.DTEND, newStart + newDurationMs)
                }

                if (values.size() == 0) {
                    throw IllegalArgumentException("Provide at least one field to update (title, start_epoch_ms, duration_minutes, description, or location).")
                }

                val updatedRows = appContext.contentResolver.update(eventUri, values, null, null)
                if (updatedRows <= 0) {
                    throw IllegalStateException("CalendarProvider updated 0 rows for event ID $eventId.")
                }

                var verifiedTitle = currentTitle
                appContext.contentResolver.query(
                    eventUri,
                    arrayOf(CalendarContract.Events.TITLE),
                    null,
                    null,
                    null
                )?.use { cur ->
                    if (cur.moveToFirst()) verifiedTitle = cur.getString(0).orEmpty()
                }

                val evidence = JSONObject()
                    .put("event_id", eventId)
                    .put("updated_rows", updatedRows)
                    .put("title", verifiedTitle)
                    .put("uri", eventUri.toString())
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = true,
                    structuredJson = evidence,
                    summaryForUser = "Updated calendar event '$verifiedTitle' (ID: $eventId).",
                    summaryForModel = evidence.toString(),
                    evidenceJson = evidence
                )
            }.getOrElse { e ->
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = false,
                    structuredJson = JSONObject(),
                    summaryForUser = "Failed to update event $eventId: ${e.message}",
                    summaryForModel = e.message ?: "Calendar update failed",
                    errorMessage = e.message
                )
            }
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "delete_calendar_event",
            displayName = "Delete Calendar Event",
            description = "Permanently deletes a device calendar event by event_id and verifies it was removed.",
            category = ToolCategory.TIME_SCHEDULE,
            inputSchema = devIntSchema(
                props = mapOf(
                    "event_id" to sProp("integer", "Numeric Calendar event ID to delete")
                ),
                required = listOf("event_id")
            ),
            requiredAndroidPermissions = listOf(
                Manifest.permission.READ_CALENDAR,
                Manifest.permission.WRITE_CALENDAR
            ),
            riskLevel = RiskLevel.DESTRUCTIVE,
            isIdempotent = false,
            verificationStrategy = VerificationStrategy.STATE_PERSISTED
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput = withContext(Dispatchers.IO) {
            val eventId = args.optLong("event_id", -1L)
            if (eventId <= 0L) {
                return@withContext ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = false,
                    structuredJson = JSONObject(),
                    summaryForUser = "A valid positive event_id is required.",
                    summaryForModel = "Invalid event_id",
                    errorMessage = "Invalid event_id"
                )
            }

            runCatching {
                val eventUri = android.content.ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId)
                var prevTitle = ""
                var existsBefore = false
                appContext.contentResolver.query(
                    eventUri,
                    arrayOf(CalendarContract.Events.TITLE),
                    null,
                    null,
                    null
                )?.use { cur ->
                    if (cur.moveToFirst()) {
                        existsBefore = true
                        prevTitle = cur.getString(0).orEmpty()
                    }
                }
                if (!existsBefore) {
                    throw IllegalStateException("Calendar event ID $eventId does not exist.")
                }

                val deletedRows = appContext.contentResolver.delete(eventUri, null, null)
                if (deletedRows <= 0) {
                    throw IllegalStateException("CalendarProvider deleted 0 rows for event ID $eventId.")
                }

                var stillExists = false
                appContext.contentResolver.query(
                    eventUri,
                    arrayOf(CalendarContract.Events._ID),
                    "${CalendarContract.Events.DELETED} = 0",
                    null,
                    null
                )?.use { cur ->
                    stillExists = cur.moveToFirst()
                }
                if (stillExists) {
                    throw IllegalStateException("Calendar event ID $eventId still visible after delete.")
                }

                val evidence = JSONObject()
                    .put("event_id", eventId)
                    .put("deleted_rows", deletedRows)
                    .put("deleted_title", prevTitle)
                    .put("verified_removed", true)
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = true,
                    structuredJson = evidence,
                    summaryForUser = "Deleted calendar event '${prevTitle.ifBlank { "#$eventId" }}'.",
                    summaryForModel = evidence.toString(),
                    evidenceJson = evidence
                )
            }.getOrElse { e ->
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = false,
                    structuredJson = JSONObject(),
                    summaryForUser = "Failed to delete event $eventId: ${e.message}",
                    summaryForModel = e.message ?: "Calendar delete failed",
                    errorMessage = e.message
                )
            }
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "get_system_audio_power_state",
            displayName = "Audio, Memory & Power State",
            description = "Reads live Android audio stream volumes, ringer mode, RAM usage, and power-saver/thermal status.",
            category = ToolCategory.DEVICE,
            inputSchema = devIntSchema(emptyMap()),
            riskLevel = RiskLevel.READ_ONLY,
            verificationStrategy = VerificationStrategy.NONE_READ_ONLY
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val audio = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val power = appContext.getSystemService(Context.POWER_SERVICE) as PowerManager
            val activityMgr = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val memInfo = ActivityManager.MemoryInfo().also { activityMgr.getMemoryInfo(it) }

            val ringerName = when (audio.ringerMode) {
                AudioManager.RINGER_MODE_SILENT -> "SILENT"
                AudioManager.RINGER_MODE_VIBRATE -> "VIBRATE"
                else -> "NORMAL"
            }

            val json = JSONObject()
                .put("ringer_mode", ringerName)
                .put("music_volume", audio.getStreamVolume(AudioManager.STREAM_MUSIC))
                .put("music_max", audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
                .put("ring_volume", audio.getStreamVolume(AudioManager.STREAM_RING))
                .put("ring_max", audio.getStreamMaxVolume(AudioManager.STREAM_RING))
                .put("alarm_volume", audio.getStreamVolume(AudioManager.STREAM_ALARM))
                .put("alarm_max", audio.getStreamMaxVolume(AudioManager.STREAM_ALARM))
                .put("is_power_save_mode", power.isPowerSaveMode)
                .put("is_interactive", power.isInteractive)
                .put("thermal_status", if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) power.currentThermalStatus else -1)
                .put("ram_available_mb", memInfo.availMem / (1024 * 1024))
                .put("ram_total_mb", memInfo.totalMem / (1024 * 1024))
                .put("low_memory", memInfo.lowMemory)

            return ToolExecutionOutput(
                callId = context.executionId,
                executionId = context.executionId,
                success = true,
                structuredJson = json,
                summaryForUser = "Ringer: $ringerName • Media ${audio.getStreamVolume(AudioManager.STREAM_MUSIC)}/${audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)} • Free RAM ${memInfo.availMem / (1024 * 1024)} MB",
                summaryForModel = json.toString()
            )
        }
    }
)
