package com.example.tool.impl

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.work.Data
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.example.ai.providers.AudioGenerationResult
import com.example.ai.providers.AudioGenerationService
import com.example.data.db.ConversationDao
import com.example.data.db.GovernanceDao
import com.example.data.db.MemoryDao
import com.example.data.db.MemoryEntity
import com.example.data.db.ScheduledTaskEntity
import com.example.file.FileAccessRepository
import com.example.security.SecurityGuards
import com.example.tool.engine.AgentTool
import com.example.tool.engine.RiskLevel
import com.example.tool.engine.ToolCategory
import com.example.tool.engine.ToolExecutionContext
import com.example.tool.engine.ToolExecutionOutput
import com.example.tool.engine.ToolExecutionType
import com.example.tool.engine.ToolManifest
import com.example.tool.engine.VerificationStrategy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import com.example.ai.models.ProviderType
import com.example.ai.models.UnifiedAiRequest
import com.example.ai.models.UnifiedMessage
import com.example.ai.models.UnifiedStreamEvent
import com.example.data.db.AgentDatabase
import com.example.ui.AgentAppContainer
import kotlinx.coroutines.withTimeout

class ScheduledReminderWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val title = inputData.getString("title") ?: "Scheduled Task"
        val taskId = inputData.getString("payload") ?: ""
        val scheduledId = inputData.getString("scheduled_id") ?: ""
        val prompt = inputData.getString("prompt")?.trim().orEmpty()
        val customMessage = inputData.getString("message")?.trim().orEmpty()
        val urgent = inputData.getBoolean("urgent", false)

        val db = AgentDatabase.getInstance(applicationContext)
        var outcomeText = customMessage.ifBlank { "Scheduled reminder triggered." }

        if (prompt.isNotEmpty()) {
            val aiSummary = runCatching {
                val container = AgentAppContainer.getInstance(applicationContext)
                val conn = container.providerRepository.getConnectionOrDefault(null)
                if (conn == null || !container.providerRepository.hasValidCredentials(conn)) {
                    ""
                } else {
                    val pType = runCatching { ProviderType.valueOf(conn.providerType) }
                        .getOrDefault(ProviderType.GEMINI_KEY)
                    val buf = StringBuilder()
                    withTimeout(25_000L) {
                        container.providerRepository.streamRequest(
                            connection = conn,
                            request = UnifiedAiRequest(
                                connectionId = conn.id,
                                providerType = pType,
                                modelId = conn.defaultModelId,
                                systemInstruction = "You are executing a scheduled background reminder titled '$title'. Respond concisely.",
                                messages = listOf(UnifiedMessage(role = "user", content = prompt)),
                                maxOutputTokens = 512,
                                temperature = 0.2f
                            )
                        ).collect { ev ->
                            if (ev is UnifiedStreamEvent.TextDelta) buf.append(ev.delta)
                        }
                    }
                    buf.toString().trim()
                }
            }.getOrDefault("")
            if (aiSummary.isNotEmpty()) {
                outcomeText = aiSummary.take(400)
                runCatching {
                    db.memoryDao().upsert(
                        MemoryEntity(
                            id = UUID.randomUUID().toString(),
                            tier = "OPERATIONAL",
                            taskId = taskId.ifBlank { null },
                            memoryKey = "Scheduled: $title",
                            memoryValue = outcomeText,
                            tags = "scheduled,background"
                        )
                    )
                }
            }
        }

        if (scheduledId.isNotEmpty()) {
            runCatching { db.governanceDao().updateScheduledTaskStatus(scheduledId, "COMPLETED") }
        }

        if (urgent || customMessage.isNotEmpty()) {
            postReminderNotificationNow(applicationContext, title, outcomeText, urgent = urgent)
        } else {
            postScheduledNotification(title, outcomeText)
        }
        android.util.Log.i("ScheduledReminderWorker", "Executed scheduled task: $title ($taskId)")
        return Result.success(
            Data.Builder()
                .putString("outcome", outcomeText)
                .build()
        )
    }

    private fun postScheduledNotification(title: String, body: String) {
        val canNotify = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        if (!canNotify) return

        val mgr = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = "agent_scheduled_tasks"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && mgr.getNotificationChannel(channelId) == null) {
            mgr.createNotificationChannel(
                NotificationChannel(
                    channelId,
                    "Scheduled Agent Tasks",
                    NotificationManager.IMPORTANCE_DEFAULT
                )
            )
        }
        val notif = NotificationCompat.Builder(applicationContext, channelId)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .build()
        mgr.notify((System.currentTimeMillis() % Int.MAX_VALUE).toInt(), notif)
    }
}

private fun mSchema(props: Map<String, Pair<String, String>>, required: List<String> = emptyList()): JSONObject {
    val p = JSONObject()
    props.forEach { (k, v) -> p.put(k, JSONObject().put("type", v.first).put("description", v.second)) }
    return JSONObject().put("type", "object").put("properties", p).put("required", JSONArray(required))
}

fun buildMediaDocMemoryScheduleTools(
    appContext: Context,
    fileRepo: FileAccessRepository,
    memoryDao: MemoryDao,
    conversationDao: ConversationDao,
    governanceDao: GovernanceDao,
    audioService: AudioGenerationService,
    toolCatalogProvider: () -> List<ToolManifest>
): List<AgentTool> = listOf(
    // --- Document & Text ---
    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "convert_csv_to_json",
            displayName = "CSV to JSON Converter",
            description = "Converts CSV text into structured JSON array.",
            category = ToolCategory.DOCUMENT,
            inputSchema = mSchema(mapOf("csv_text" to ("string" to "CSV content with header row")), required = listOf("csv_text")),
            riskLevel = RiskLevel.READ_ONLY
        )
        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val lines = args.optString("csv_text").lines().filter { it.isNotBlank() }
            if (lines.size < 2) return ToolExecutionOutput(context.executionId, context.executionId, false, JSONObject(), "CSV needs header and data rows", "Insufficient CSV rows", errorMessage = "Invalid CSV")
            val headers = lines.first().split(",").map { it.trim() }
            val arr = JSONArray()
            lines.drop(1).forEach { row ->
                val cols = row.split(",")
                val obj = JSONObject()
                headers.forEachIndexed { i, h -> obj.put(h, cols.getOrNull(i)?.trim().orEmpty()) }
                arr.put(obj)
            }
            val json = JSONObject().put("rows", arr.length()).put("data", arr)
            return ToolExecutionOutput(context.executionId, context.executionId, true, json, "Converted ${arr.length()} CSV row(s) to JSON.", json.toString())
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "convert_json_to_csv",
            displayName = "JSON to CSV Converter",
            description = "Converts a JSON array of objects into CSV text.",
            category = ToolCategory.DOCUMENT,
            inputSchema = mSchema(mapOf("json_array" to ("string" to "JSON array string")), required = listOf("json_array")),
            riskLevel = RiskLevel.READ_ONLY
        )
        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            return runCatching {
                val arr = JSONArray(args.optString("json_array"))
                if (arr.length() == 0) return ToolExecutionOutput(context.executionId, context.executionId, true, JSONObject().put("csv", ""), "Empty array", "")
                val first = arr.getJSONObject(0)
                val keys = first.keys().asSequence().toList()
                val sb = StringBuilder(keys.joinToString(",")).append("\n")
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    sb.append(keys.joinToString(",") { k -> o.optString(k, "").replace(",", " ") }).append("\n")
                }
                val json = JSONObject().put("csv", sb.toString())
                ToolExecutionOutput(context.executionId, context.executionId, true, json, "Converted ${arr.length()} object(s) to CSV.", json.toString())
            }.getOrElse { e ->
                ToolExecutionOutput(context.executionId, context.executionId, false, JSONObject(), "JSON to CSV error", e.message ?: "", errorMessage = e.message)
            }
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "extract_keywords",
            displayName = "Extract Keywords",
            description = "Extracts top frequent non-trivial keywords from text.",
            category = ToolCategory.TEXT,
            inputSchema = mSchema(mapOf("text" to ("string" to "Source text")), required = listOf("text")),
            riskLevel = RiskLevel.READ_ONLY
        )
        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val stop = setOf("the", "and", "for", "that", "with", "this", "from", "are", "was", "have", "has", "not", "but", "you", "your", "از", "به", "در", "که", "این", "را", "با", "برای")
            val words = args.optString("text").lowercase().split(Regex("""[\s,.!?;:()\[\]{}"']+"""))
                .filter { it.length >= 3 && it !in stop }
            val top = words.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(15)
            val arr = JSONArray(top.map { JSONObject().put("keyword", it.key).put("count", it.value) })
            val json = JSONObject().put("keywords", arr)
            return ToolExecutionOutput(context.executionId, context.executionId, true, json, "Extracted ${arr.length()} keyword(s).", json.toString())
        }
    },

    // --- Image Tools ---
    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "get_image_metadata",
            displayName = "Inspect Image Metadata",
            description = "Reads image dimensions, MIME type, and EXIF metadata.",
            category = ToolCategory.IMAGE,
            inputSchema = mSchema(mapOf("uri_or_path" to ("string" to "Device storage path, workspace path, or content:// URI")), required = listOf("uri_or_path")),
            riskLevel = RiskLevel.READ_ONLY
        )
        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput = withContext(Dispatchers.IO) {
            val path = args.optString("uri_or_path")
            val stream = fileRepo.openInputStream(path)
                ?: return@withContext ToolExecutionOutput(context.executionId, context.executionId, false, JSONObject(), "Image unreadable", "Not found", errorMessage = "Not found")
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            stream.use { BitmapFactory.decodeStream(it, null, opts) }
            val exif = runCatching {
                fileRepo.openInputStream(path)?.use { ExifInterface(it) }
            }.getOrNull()
            val json = JSONObject()
                .put("width", opts.outWidth)
                .put("height", opts.outHeight)
                .put("mime", opts.outMimeType ?: "")
                .put("camera_model", exif?.getAttribute(ExifInterface.TAG_MODEL) ?: "")
                .put("datetime", exif?.getAttribute(ExifInterface.TAG_DATETIME) ?: "")
            ToolExecutionOutput(context.executionId, context.executionId, opts.outWidth > 0, json, "${opts.outWidth}x${opts.outHeight} (${opts.outMimeType})", json.toString(), targetPathOrScope = path)
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "resize_image",
            displayName = "Resize / Compress Image",
            description = "Resizes and compresses an accessible image into app workspace.",
            category = ToolCategory.IMAGE,
            inputSchema = mSchema(
                mapOf(
                    "source_uri_or_path" to ("string" to "Source image path/URI"),
                    "max_width" to ("integer" to "Target max width px"),
                    "output_relative_path" to ("string" to "Destination path in workspace e.g. images/resized.jpg"),
                    "quality" to ("integer" to "JPEG quality 10..100")
                ),
                required = listOf("source_uri_or_path", "max_width", "output_relative_path")
            ),
            riskLevel = RiskLevel.MEDIUM_RISK,
            verificationStrategy = VerificationStrategy.FILE_EXISTS_AND_SIZE
        )
        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput = withContext(Dispatchers.IO) {
            val src = args.optString("source_uri_or_path")
            val maxW = args.optInt("max_width", 1024).coerceIn(32, 4096)
            val outRel = args.optString("output_relative_path")
            val quality = args.optInt("quality", 85).coerceIn(10, 100)
            val dst = fileRepo.resolveWritableFile(outRel)
                ?: return@withContext ToolExecutionOutput(context.executionId, context.executionId, false, JSONObject(), "Blocked path", "Invalid output path", errorMessage = "Path traversal blocked")
            val bmp = fileRepo.openInputStream(src)?.use { BitmapFactory.decodeStream(it) }
                ?: return@withContext ToolExecutionOutput(context.executionId, context.executionId, false, JSONObject(), "Decode failed", "Unable to decode image", errorMessage = "Decode failed")
            val ratio = maxW.toFloat() / bmp.width.coerceAtLeast(1)
            val newH = (bmp.height * ratio).toInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(bmp, maxW, newH, true)
            dst.parentFile?.mkdirs()
            FileOutputStream(dst).use { scaled.compress(Bitmap.CompressFormat.JPEG, quality, it) }
            val json = JSONObject().put("output_path", fileRepo.toDisplayPath(dst)).put("width", scaled.width).put("height", scaled.height).put("size_bytes", dst.length())
            ToolExecutionOutput(context.executionId, context.executionId, true, json, "Resized to ${scaled.width}x${scaled.height} (${dst.length()} B)", json.toString(), targetPathOrScope = fileRepo.toDisplayPath(dst), evidenceJson = json)
        }
    },

    // --- Audio ---
    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "text_to_speech",
            displayName = "Text to Speech",
            description = "Converts text into playable WAV speech audio using on-device Android TextToSpeech.",
            category = ToolCategory.AUDIO,
            executionType = ToolExecutionType.LOCAL_NATIVE,
            inputSchema = mSchema(
                mapOf("text" to ("string" to "Text to narrate")),
                required = listOf("text")
            ),
            riskLevel = RiskLevel.LOW_RISK,
            verificationStrategy = VerificationStrategy.FILE_EXISTS_AND_SIZE
        )
        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            return when (val res = audioService.generateSpeechToFile(args.optString("text"), args.optBoolean("fast_lite", false))) {
                is AudioGenerationResult.Success -> {
                    val json = JSONObject().put("audio_path", res.filePath).put("model", res.modelUsed).put("note", res.note)
                    ToolExecutionOutput(context.executionId, context.executionId, true, json, "Generated speech audio (${res.modelUsed})", json.toString(), targetPathOrScope = res.filePath, evidenceJson = json)
                }
                is AudioGenerationResult.UnavailableOrError -> {
                    ToolExecutionOutput(context.executionId, context.executionId, false, JSONObject(), res.message, res.message, errorMessage = res.message)
                }
            }
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "get_video_metadata",
            displayName = "Inspect Video Metadata",
            description = "Reads duration, resolution, and bitrate from an accessible video file.",
            category = ToolCategory.VIDEO,
            inputSchema = mSchema(mapOf("uri_or_path" to ("string" to "Device storage path, workspace path, or content:// URI")), required = listOf("uri_or_path")),
            riskLevel = RiskLevel.READ_ONLY
        )
        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput = withContext(Dispatchers.IO) {
            val path = args.optString("uri_or_path")
            val retriever = MediaMetadataRetriever()
            runCatching {
                if (path.startsWith("content://")) {
                    retriever.setDataSource(appContext, Uri.parse(path))
                } else {
                    val f = fileRepo.resolveReadableFile(path) ?: throw SecurityException("Invalid or inaccessible path")
                    retriever.setDataSource(f.absolutePath)
                }
                val dur = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH) ?: "0"
                val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT) ?: "0"
                val json = JSONObject().put("duration_ms", dur).put("width", w).put("height", h)
                ToolExecutionOutput(context.executionId, context.executionId, true, json, "Video: ${w}x${h}, ${dur}ms", json.toString(), targetPathOrScope = path)
            }.getOrElse { e ->
                ToolExecutionOutput(context.executionId, context.executionId, false, JSONObject(), "Video inspect failed", e.message ?: "", errorMessage = e.message)
            }.also { runCatching { retriever.release() } }
        }
    },

    // --- Memory Tools ---
    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "save_memory",
            displayName = "Save Long-Term or Chat Memory",
            description = "Stores a verified user preference, fact, or project note. By default saves to Global Long-Term Memory (remembered across ALL chats); pass scope='chat' to keep it strictly in the current chat.",
            category = ToolCategory.MEMORY,
            inputSchema = mSchema(
                mapOf(
                    "key" to ("string" to "Short topic key"),
                    "value" to ("string" to "Fact or preference"),
                    "tags" to ("string" to "Optional comma-separated tags"),
                    "scope" to ("string" to "Memory scope: 'long_term' (default, shared across all chats) or 'chat' (isolated to current conversation)")
                ),
                required = listOf("key", "value")
            ),
            riskLevel = RiskLevel.LOW_RISK,
            verificationStrategy = VerificationStrategy.STATE_PERSISTED
        )
        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val key = args.optString("key").trim()
            val value = args.optString("value").trim()
            if (key.isEmpty() || value.isEmpty()) {
                return ToolExecutionOutput(context.executionId, context.executionId, false, JSONObject(), "Key and value are required", "Empty key or value", errorMessage = "Empty key or value")
            }
            val scope = args.optString("scope", "long_term").trim().lowercase()
            val isPerChat = scope == "chat" || scope == "short_term"
            val tier = if (isPerChat) "SHORT_TERM" else "LONG_TERM"
            val convId = if (isPerChat) context.conversationId else null
            val existing = if (!isPerChat) memoryDao.getByTierAndKey(tier, key) else null
            val id = existing?.id ?: UUID.randomUUID().toString()
            val entry = MemoryEntity(
                id = id,
                tier = tier,
                conversationId = convId,
                taskId = context.taskId,
                memoryKey = key,
                memoryValue = value,
                tags = args.optString("tags").trim(),
                createdAt = existing?.createdAt ?: System.currentTimeMillis(),
                updatedAt = System.currentTimeMillis()
            )
            memoryDao.upsert(entry)
            val json = JSONObject()
                .put("memory_id", id)
                .put("tier", tier)
                .put("scope", if (isPerChat) "chat_only" else "global_all_chats")
                .put("key", entry.memoryKey)
            return ToolExecutionOutput(context.executionId, context.executionId, true, json, "Saved memory (${entry.tier}): ${entry.memoryKey}", json.toString(), evidenceJson = json)
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "search_memory",
            displayName = "Search Memory",
            description = "Searches across Global Long-Term Memory (all chats) and the current chat's Short-Term/Operational Memory.",
            category = ToolCategory.MEMORY,
            inputSchema = mSchema(mapOf("query" to ("string" to "Search query")), required = listOf("query")),
            riskLevel = RiskLevel.READ_ONLY
        )
        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val hits = memoryDao.searchScoped(args.optString("query"), context.conversationId).take(20)
            val arr = JSONArray(hits.map {
                JSONObject()
                    .put("id", it.id)
                    .put("tier", it.tier)
                    .put("scope", if (it.tier == "LONG_TERM") "global" else "chat")
                    .put("key", it.memoryKey)
                    .put("value", it.memoryValue)
            })
            val json = JSONObject().put("count", hits.size).put("memories", arr)
            return ToolExecutionOutput(context.executionId, context.executionId, true, json, "Found ${hits.size} memory record(s).", json.toString())
        }
    },

    // --- Time & WorkManager Scheduling ---
    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "get_current_time",
            displayName = "Current Date & Time",
            description = "Returns the current device date, time, timezone, and epoch milliseconds.",
            category = ToolCategory.TIME_SCHEDULE,
            inputSchema = mSchema(emptyMap()),
            riskLevel = RiskLevel.READ_ONLY
        )
        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val now = Date()
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US)
            val json = JSONObject().put("formatted", fmt.format(now)).put("epoch_ms", now.time)
            return ToolExecutionOutput(context.executionId, context.executionId, true, json, fmt.format(now), json.toString())
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "schedule_local_task",
            displayName = "Schedule Background Task",
            description = "Schedules a delayed local notification reminder or autonomous AI summary task via Android WorkManager.",
            category = ToolCategory.TIME_SCHEDULE,
            inputSchema = mSchema(
                mapOf(
                    "title" to ("string" to "Task title"),
                    "delay_minutes" to ("integer" to "Delay in minutes"),
                    "prompt" to ("string" to "Optional prompt for background Gemini summary saved to memory when triggered")
                ),
                required = listOf("title", "delay_minutes")
            ),
            riskLevel = RiskLevel.LOW_RISK,
            verificationStrategy = VerificationStrategy.STATE_PERSISTED
        )
        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val title = args.optString("title")
            val delayMin = args.optLong("delay_minutes", 5).coerceIn(1, 10_080)
            val prompt = args.optString("prompt", "").trim()
            val id = UUID.randomUUID().toString()
            val req = OneTimeWorkRequestBuilder<ScheduledReminderWorker>()
                .setInitialDelay(delayMin, TimeUnit.MINUTES)
                .setInputData(
                    Data.Builder()
                        .putString("title", title)
                        .putString("payload", context.taskId)
                        .putString("scheduled_id", id)
                        .putString("prompt", prompt)
                        .build()
                )
                .build()
            WorkManager.getInstance(appContext).enqueue(req)
            governanceDao.upsertScheduledTask(
                ScheduledTaskEntity(
                    id = id,
                    workRequestId = req.id.toString(),
                    title = title,
                    payload = prompt.ifBlank { context.taskId },
                    triggerAtMs = System.currentTimeMillis() + delayMin * 60_000L,
                    status = "SCHEDULED"
                )
            )
            val json = JSONObject().put("scheduled_id", id).put("work_id", req.id.toString()).put("delay_minutes", delayMin)
            return ToolExecutionOutput(context.executionId, context.executionId, true, json, "Scheduled '$title' in $delayMin min.", json.toString(), evidenceJson = json)
        }
    },

    // --- Export & Tool Discovery ---
    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "export_conversation",
            displayName = "Export Conversation",
            description = "Exports the current conversation history to a Markdown file in app workspace.",
            category = ToolCategory.SHARE_EXPORT,
            inputSchema = mSchema(emptyMap()),
            riskLevel = RiskLevel.LOW_RISK,
            verificationStrategy = VerificationStrategy.FILE_EXISTS_AND_SIZE
        )
        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val msgs = conversationDao.getMessagesSnapshot(context.conversationId)
            val sb = StringBuilder("# Conversation Export (${context.conversationId})\n\n")
            msgs.forEach { m -> sb.append("## ${m.role.uppercase()}\n${m.content}\n\n") }
            val filename = "exports/chat_${context.conversationId.take(8)}.md"
            return fileRepo.writeWorkspaceFile(filename, sb.toString(), false).fold(
                onSuccess = { ref ->
                    val json = JSONObject().put("export_path", ref.uriOrPath).put("message_count", msgs.size)
                    ToolExecutionOutput(context.executionId, context.executionId, true, json, "Exported ${msgs.size} messages to $filename", json.toString(), targetPathOrScope = filename, evidenceJson = json)
                },
                onFailure = { e ->
                    ToolExecutionOutput(context.executionId, context.executionId, false, JSONObject(), "Export failed", e.message ?: "", errorMessage = e.message)
                }
            )
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "list_available_tools",
            displayName = "List Active Tools",
            description = "Lists currently active tools in the Tool Registry.",
            category = ToolCategory.DISCOVERY,
            inputSchema = mSchema(emptyMap()),
            riskLevel = RiskLevel.READ_ONLY
        )
        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val list = toolCatalogProvider()
            val arr = JSONArray(list.map { JSONObject().put("id", it.toolId).put("category", it.category.name).put("risk", it.riskLevel.name).put("status", it.lifecycleStatus.name) })
            val json = JSONObject().put("count", list.size).put("tools", arr)
            return ToolExecutionOutput(context.executionId, context.executionId, true, json, "${list.size} active tool(s) registered.", json.toString())
        }
    }
)
