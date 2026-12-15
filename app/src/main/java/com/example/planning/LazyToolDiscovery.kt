package com.example.planning

import com.example.ai.models.UnifiedToolSchema
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.json.JSONArray
import org.json.JSONObject

const val LOAD_TOOLS_TOOL_ID = "load_tools"

data class ToolCatalogEntry(
    val toolId: String,
    val displayName: String,
    val category: String,
    val riskLevel: String,
    val shortSummary: String,
    val fullDescription: String,
    val parametersSchemaJson: String,
    val requiredPermissions: List<String> = emptyList(),
    val knownLimitations: String = ""
)

data class LoadToolsResolution(
    val payloadJson: String,
    val newlyUnlockedIds: List<String>,
    val allUnlockedRequestedIds: List<String>,
    val rejectedIds: List<String>
)

object LazyToolDiscovery {

    private val jsonParser = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    /**
     * Crisp, unambiguous half-line descriptions for every registered tool so the model can
     * immediately identify the right tool(s) from the index while saving ~75%+ tool schema tokens.
     */
    val SHORT_SUMMARIES: Map<String, String> = mapOf(
        // Coding Project Studio
        "project_list_or_search" to "List/search coding projects in Projects directory",
        "project_create_or_open" to "Create or open a coding project (unlocks 12 studio tools)",
        "project_tree" to "Show full file/folder tree of active coding project",
        "project_list_dir" to "List files in a folder of active coding project",
        "project_find_file" to "Find files by name/glob inside active coding project",
        "project_read_file" to "Read coding project file with line numbers/range",
        "project_write_file" to "Create/overwrite file inside active coding project",
        "project_patch_file" to "Apply surgical text/line edits to coding project file",
        "project_copy_file" to "Copy file inside active coding project",
        "project_move_file" to "Move or rename file inside active coding project",
        "project_delete_file" to "Delete a file inside active coding project",
        "project_create_dir" to "Create directory inside active coding project",
        "project_delete_dir" to "Delete folder inside active coding project",
        "project_grep" to "Search text/regex across active coding project files",

        // App Agent (Android Java/XML Builder)
        "app_project_create_or_open" to "Create/open Android Java+XML project from template & set workspace",
        "app_update_config" to "Update packageName, appName, SDKs, Java 8-17, Debug/Release, ViewBinding",
        "app_add_dependency" to "Add Maven/AAR/JAR dependency to Android app project",
        "app_remove_dependency" to "Remove Maven dependency from Android app project",
        "app_list_dependencies" to "List Maven dependencies configured in Android app project",
        "app_manage_repositories" to "List, add, edit, reorder, enable/disable, or remove Maven repos",
        "app_browse_local_icons" to "Search & browse 130+ local vector icons for Android drawables",
        "app_add_local_icon" to "Add selected local vector icon(s) into project res/drawable/",
        "app_build_apk" to "Compile Java+XML+AARs and package/align/sign/verify APK",
        "app_read_build_log" to "Read paginated or error-filtered .ide/last-build.log",
        "app_install_apk" to "Install built APK onto device via PackageInstaller/FileProvider",

        // Companion Actions
        "share_content" to "Open Android Share Sheet for text or 1+ workspace/device files",
        "compose_communication_intent" to "Pre-fill dialer, SMS, or Email composer for user to send",
        "schedule_reminder_notification" to "Schedule notification reminder at ISO time/HH:mm or delay",
        "record_audio_note" to "Record real .m4a microphone audio clip to file",

        // Device & App Integration
        "list_installed_apps" to "List installed launchable apps by name/package filter",
        "launch_app_or_intent" to "Launch app, deep link (market://...), Settings, or URL/intent",
        "set_device_alarm_or_timer" to "Set Android Clock alarm (hour/min) or countdown timer",
        "search_contacts" to "Search device contacts by name or phone number",
        "list_calendar_events" to "List upcoming or range-bounded device calendar events",
        "create_calendar_event" to "Create a new event in device Calendar",
        "update_calendar_event" to "Update existing device calendar event by event_id",
        "delete_calendar_event" to "Delete device calendar event by event_id",
        "get_system_audio_power_state" to "Read volumes, ringer mode, RAM, and battery/thermal state",

        // Device Diagnostics, Clipboard, Calc & Utils
        "get_device_info" to "Get Android version, device model, locale, and app version",
        "get_battery_status" to "Read battery %, charging status, and temperature",
        "get_network_status" to "Check internet connectivity and Wi-Fi/cellular transport",
        "get_permission_status" to "Check Android permissions and All Files Access status",
        "read_clipboard" to "Read plain text currently in system clipboard",
        "write_clipboard" to "Copy text to system clipboard",
        "expression_evaluator" to "Evaluate math expressions (+,-,*,/,^,sin,cos,sqrt,log)",
        "statistics_calculator" to "Compute count, sum, mean, median, min, max, std dev",
        "json_validator" to "Validate and pretty-print JSON text",
        "regex_match" to "Find regex matches in input text",
        "hash_generator" to "Compute SHA-256 or MD5 hash of text",
        "inspect_http_response" to "Safe HTTPS GET/HEAD header & body inspection on URL",
        "download_file" to "Download public HTTPS file (<=15MB) to workspace/storage",

        // File System & Archives
        "search_files" to "Search files across phone storage/workspace by name/ext/size",
        "list_files" to "List files/subdirectories on phone storage or workspace",
        "get_file_info" to "Read metadata (size, MIME, modified) for file path/URI",
        "get_file_hash" to "Compute SHA-256 checksum of an accessible file",
        "find_duplicate_files" to "Find duplicate files by size and SHA-256 hash",
        "get_storage_usage" to "Check device free internal storage and workspace usage",
        "read_text_file" to "Read text/JSON/CSV/code file from phone storage or workspace",
        "read_pdf_file" to "Inspect PDF page count and structure via PdfRenderer",
        "search_inside_file" to "Search matching lines inside a text file",
        "write_file" to "Create/overwrite text file in workspace (with backup)",
        "create_directory" to "Create folder inside app workspace",
        "rename_file" to "Rename file on device storage/workspace/URI (undoable)",
        "copy_file" to "Copy file across phone storage/workspace with SHA-256 check",
        "delete_file" to "Delete file on device storage or workspace (with backup)",
        "create_zip" to "Compress accessible files into a ZIP archive in workspace",
        "inspect_archive" to "List entries and verify ZIP archive readability",
        "extract_zip" to "Extract ZIP archive into workspace folder (Zip-Slip safe)",
        "restore_from_backup" to "Restore a workspace file from local backup filename",
        "undo_file_action" to "Revert previous rename or delete using step ID/undo JSON",

        // Document, Media, Memory, Time, Export & Discovery
        "convert_csv_to_json" to "Convert CSV text with headers into JSON array",
        "convert_json_to_csv" to "Convert JSON array of objects into CSV text",
        "extract_keywords" to "Extract top frequent keywords from text",
        "get_image_metadata" to "Read image dimensions, MIME type, and EXIF metadata",
        "resize_image" to "Resize/compress image into app workspace",
        "text_to_speech" to "Convert text to playable WAV speech audio via Android TTS",
        "get_video_metadata" to "Read video duration, resolution, and bitrate",
        "save_memory" to "Save fact/preference to Global (all chats) or chat memory",
        "search_memory" to "Search Global Long-Term and current chat Short-Term memory",
        "get_current_time" to "Get current device date, time, timezone, and epoch ms",
        "schedule_local_task" to "Schedule delayed notification or background AI summary task",
        "export_conversation" to "Export current chat history to Markdown in workspace",
        "list_available_tools" to "List active tools registered in ToolRegistry",

        // Network APIs & Image Services
        "http_api_request" to "Execute HTTPS GET/POST/PUT/PATCH/DELETE API/webhook call",
        "generate_image" to "Generate PNG image using active image service/Pollinations.ai",
        "list_image_services" to "List user-configured image services, active service & models",
        "select_image_service" to "Switch active image service/model (incl. pollinations_free)",

        // Terminal & Web Research
        "terminal_exec" to "Run sandboxed POSIX shell (curl,wget,grep,sed,awk,jq,tar,ls,cat)",
        "google_web_search" to "Live Google Search Grounding for news, prices, weather, facts",
        "web_search" to "Search DuckDuckGo/Bing/Google in WebView without API key",
        "extract_page_content" to "Open HTTPS URL in WebView (optional JS) & extract text/tables",
        "web_automate" to "Run WebView DOM steps (wait, scroll, click, type, extract)",
        "search_within_page" to "Open HTTPS URL and find paragraphs matching a keyword",

        // Screen Agent (Accessibility UI Tree & AI Cursor)
        "screen_inspect" to "Read visible app UI elements, labels, coordinates & node_ids",
        "screen_click" to "Click node_id/query/(x,y) with AI cursor & return updated UI",
        "screen_type" to "Type text into field (clear/submit) & return updated UI",
        "screen_scroll" to "Scroll screen down/up/left/right & return updated UI",
        "screen_global_action" to "Perform back/home/recents/notifications & return updated UI",
        "screen_act_batch" to "Run 1..8 chained screen actions in one fast turn",
        "screen_scroll_to" to "Scroll automatically until query element appears on screen",
        "screen_wait_for" to "Wait for element, package, or UI load & return updated UI",
        "screen_long_press" to "Long-press node_id/query/(x,y) & return updated UI",
        "screen_swipe" to "Swipe between (x1,y1) and (x2,y2) & return updated UI"
    )

    fun shortSummaryFor(toolId: String, fullDescription: String): String {
        SHORT_SUMMARIES[toolId]?.let { return it }
        val normalized = fullDescription.replace(Regex("\\s+"), " ").trim()
        val firstSentence = normalized.substringBefore(". ").trim().trimEnd('.')
        return (if (firstSentence.isNotBlank()) firstSentence else normalized).take(72)
    }

    fun buildLoadToolsSchema(): UnifiedToolSchema {
        val params = JSONObject().apply {
            put("type", "object")
            put(
                "properties",
                JSONObject().put(
                    "tool_names",
                    JSONObject()
                        .put("type", "array")
                        .put("items", JSONObject().put("type", "string"))
                        .put(
                            "description",
                            "Exact tool ID(s) from the Tool Index whose full guide and parameters you want to load and unlock."
                        )
                )
            )
            put("required", JSONArray(listOf("tool_names")))
        }
        return UnifiedToolSchema(
            toolId = LOAD_TOOLS_TOOL_ID,
            description = "Loads the full instructions and parameter schemas for one or more tools from the Tool Index and unlocks them for immediate calling.",
            parametersJsonSchema = params
        )
    }

    fun buildHalfLineCatalog(entries: List<ToolCatalogEntry>): String {
        if (entries.isEmpty()) return ""
        return entries.joinToString("\n") { entry ->
            "- ${entry.toolId}: ${entry.shortSummary}"
        }
    }

    fun parseRequestedToolNames(argumentsJson: String): List<String> {
        val raw = argumentsJson.trim()
        if (raw.isEmpty()) return emptyList()

        val extracted = mutableListOf<String>()
        fun cleanToolToken(token: String): String {
            var s = token.trim().trim('[', ']', '`', '"', '\'').trim()
            s = s.replace(Regex("^(?:[-*•]+|\\d+[.)])\\s*"), "")
            s = s.trim('[', ']', '`', '"', '\'').trim()
            if (s.contains(':')) {
                val beforeColon = s.substringBefore(':').trim('[', ']', '`', '"', '\'').trim()
                if (beforeColon.isNotEmpty()) {
                    s = beforeColon
                }
            }
            val parenIdx = s.indexOf('(')
            if (parenIdx > 0) {
                s = s.substring(0, parenIdx).trim()
            }
            return s.trim('[', ']', '`', '"', '\'').trim()
        }

        fun addToken(token: String) {
            val cleaned = cleanToolToken(token)
            if (cleaned.isNotEmpty() && extracted.none { it.equals(cleaned, ignoreCase = true) }) {
                extracted.add(cleaned)
            }
        }

        val preferredKeys = listOf(
            "tool_names", "tools", "tool_name", "names",
            "tool_ids", "tool_id", "name", "id", "tool"
        )

        fun collectElement(el: JsonElement?) {
            when (el) {
                is JsonArray -> el.forEach(::collectElement)
                is JsonObject -> {
                    var matched = false
                    for (k in preferredKeys) {
                        if (el.containsKey(k)) {
                            matched = true
                            collectElement(el[k])
                        }
                    }
                    if (!matched && el.size == 1) {
                        collectElement(el.values.first())
                    }
                }
                is JsonPrimitive -> {
                    val text = el.contentOrNull?.trim().orEmpty()
                    if (text.isEmpty()) return
                    if (text.startsWith("[") || text.startsWith("{")) {
                        val nested = runCatching { jsonParser.parseToJsonElement(text) }.getOrNull()
                        if (nested is JsonArray || nested is JsonObject) {
                            collectElement(nested)
                            return
                        }
                    }
                    text.split(',', '\n', ';').forEach(::addToken)
                }
                else -> Unit
            }
        }

        val parsedRoot = runCatching { jsonParser.parseToJsonElement(raw) }.getOrNull()
        if (parsedRoot is JsonObject || parsedRoot is JsonArray) {
            collectElement(parsedRoot)
        } else if (parsedRoot is JsonPrimitive) {
            collectElement(parsedRoot)
        } else {
            raw.split(',', '\n', ';').forEach(::addToken)
        }
        return extracted
    }

    fun resolveLoadTools(
        argumentsJson: String,
        eligibleEntries: List<ToolCatalogEntry>,
        codingStudioLockedEntries: List<ToolCatalogEntry> = emptyList(),
        alreadyUnlockedIds: Set<String> = emptySet()
    ): LoadToolsResolution {
        val requested = parseRequestedToolNames(argumentsJson)
        val eligibleById = eligibleEntries.associateBy { it.toolId }
        val eligibleByLower = eligibleEntries.associateBy { it.toolId.lowercase() }
        val studioLockedByLower = codingStudioLockedEntries.associateBy { it.toolId.lowercase() }

        val newlyUnlocked = mutableListOf<String>()
        val allUnlockedRequested = mutableListOf<String>()
        val emittedToolIds = mutableSetOf<String>()
        val rejected = mutableListOf<String>()

        val guidesArray = buildJsonArray {
            requested.forEach { reqName ->
                if (reqName.equals(LOAD_TOOLS_TOOL_ID, ignoreCase = true)) {
                    rejected.add(reqName)
                    return@forEach
                }
                val entry = eligibleById[reqName] ?: eligibleByLower[reqName.lowercase()]
                if (entry != null) {
                    if (!emittedToolIds.add(entry.toolId)) {
                        return@forEach
                    }
                    allUnlockedRequested.add(entry.toolId)
                    if (entry.toolId !in alreadyUnlockedIds && entry.toolId !in newlyUnlocked) {
                        newlyUnlocked.add(entry.toolId)
                    }
                    val parsedParams = runCatching {
                        jsonParser.parseToJsonElement(entry.parametersSchemaJson)
                    }.getOrNull() ?: JsonObject(emptyMap())

                    add(
                        buildJsonObject {
                            put("tool_id", entry.toolId)
                            put("display_name", entry.displayName)
                            put("category", entry.category)
                            put("risk_level", entry.riskLevel)
                            put("full_description", entry.fullDescription)
                            put("parameters_schema", parsedParams)
                            if (entry.requiredPermissions.isNotEmpty()) {
                                put("required_permissions", buildJsonArray {
                                    entry.requiredPermissions.forEach { add(JsonPrimitive(it)) }
                                })
                            }
                            if (entry.knownLimitations.isNotBlank()) {
                                put("known_limitations", entry.knownLimitations)
                            }
                        }
                    )
                } else {
                    rejected.add(reqName)
                }
            }
        }

        val studioLockedHints = buildJsonArray {
            rejected.forEach { badName ->
                val lockedEntry = studioLockedByLower[badName.lowercase()]
                if (lockedEntry != null) {
                    add(
                        buildJsonObject {
                            put("tool_id", lockedEntry.toolId)
                            put(
                                "reason",
                                "Coding Project Studio is not open yet. First call `project_create_or_open` or `project_list_or_search` to open a project; once open, load and use '${lockedEntry.toolId}'."
                            )
                        }
                    )
                }
            }
        }

        val notFoundSuggestions = buildJsonArray {
            rejected.forEach { badName ->
                if (studioLockedByLower.containsKey(badName.lowercase())) return@forEach
                if (badName.equals(LOAD_TOOLS_TOOL_ID, ignoreCase = true)) {
                    add(
                        buildJsonObject {
                            put("requested_name", badName)
                            put("reason", "load_tools is the loader itself and is already active; pass target tool IDs from the Available Tools Index.")
                            put("suggestions", buildJsonArray {})
                        }
                    )
                    return@forEach
                }
                val suggestions = suggestClosestTools(badName, eligibleEntries)
                add(
                    buildJsonObject {
                        put("requested_name", badName)
                        put("suggestions", buildJsonArray {
                            suggestions.forEach { add(JsonPrimitive(it)) }
                        })
                    }
                )
            }
        }

        val status = when {
            requested.isEmpty() -> "ERROR_EMPTY_REQUEST"
            allUnlockedRequested.isEmpty() -> "NONE_UNLOCKED"
            rejected.isNotEmpty() -> "PARTIAL_SUCCESS"
            else -> "SUCCESS"
        }

        val payload = buildJsonObject {
            put("status", status)
            put("unlocked_count", allUnlockedRequested.size)
            put("unlocked_tools", guidesArray)
            if (studioLockedHints.isNotEmpty()) {
                put("locked_coding_studio_tools", studioLockedHints)
            }
            if (notFoundSuggestions.isNotEmpty()) {
                put("not_found_or_disabled_tools", notFoundSuggestions)
            }
            put(
                "instruction",
                when {
                    requested.isEmpty() ->
                        "Provide at least one exact tool_id in tool_names from the Tool Index."
                    allUnlockedRequested.isEmpty() ->
                        "None of the requested tools could be unlocked right now. Check locked_coding_studio_tools or not_found_or_disabled_tools suggestions."
                    else ->
                        "The requested tool(s) are now unlocked with full parameter schemas above. Call them directly in your next step."
                }
            )
        }.toString()

        return LoadToolsResolution(
            payloadJson = payload,
            newlyUnlockedIds = newlyUnlocked,
            allUnlockedRequestedIds = allUnlockedRequested,
            rejectedIds = rejected
        )
    }

    private fun suggestClosestTools(query: String, eligibleEntries: List<ToolCatalogEntry>): List<String> {
        val qLower = query.lowercase()
        val qTokens = qLower.split('_', '-', ' ').filter { it.length >= 2 }.toSet()
        return eligibleEntries
            .map { entry ->
                val idLower = entry.toolId.lowercase()
                val idTokens = idLower.split('_').toSet()
                val overlap = qTokens.intersect(idTokens).size
                val substringBonus = if (idLower.contains(qLower) || qLower.contains(idLower)) 3 else 0
                val summaryBonus = qTokens.count { tok -> entry.shortSummary.lowercase().contains(tok) }
                entry.toolId to (overlap * 2 + substringBonus + summaryBonus)
            }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .take(4)
            .map { it.first }
    }

    fun selectTurnSchemas(
        loadToolsSchema: UnifiedToolSchema,
        allEligibleSchemas: List<UnifiedToolSchema>,
        unlockedToolIds: Set<String>
    ): List<UnifiedToolSchema> {
        if (allEligibleSchemas.isEmpty()) return emptyList()
        val unlockedSchemas = allEligibleSchemas.filter { it.toolId in unlockedToolIds }
        return listOf(loadToolsSchema) + unlockedSchemas
    }
}
