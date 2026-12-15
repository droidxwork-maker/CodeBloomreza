package com.example.tool.impl

import com.example.data.db.TaskDao
import com.example.file.FileAccessRepository
import com.example.security.SecurityGuards
import com.example.tool.engine.AgentTool
import com.example.tool.engine.RiskLevel
import com.example.tool.engine.ToolCategory
import com.example.tool.engine.ToolExecutionContext
import com.example.tool.engine.ToolExecutionOutput
import com.example.tool.engine.ToolManifest
import com.example.tool.engine.VerificationStrategy
import org.json.JSONArray
import org.json.JSONObject

private fun schemaObj(
    props: Map<String, Pair<String, String>>,
    required: List<String> = emptyList()
): JSONObject {
    val p = JSONObject()
    props.forEach { (k, pair) ->
        p.put(k, JSONObject().put("type", pair.first).put("description", pair.second))
    }
    return JSONObject()
        .put("type", "object")
        .put("properties", p)
        .put("required", JSONArray(required))
}

fun buildFileAndArchiveTools(
    fileRepo: FileAccessRepository,
    taskDao: TaskDao? = null
): List<AgentTool> = listOf(
    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "search_files",
            displayName = "Search Files",
            description = "Searches files across the full device storage (when All Files Access is granted) and app workspace by name, extension, size, or sort order.",
            category = ToolCategory.FILE_SYSTEM,
            inputSchema = schemaObj(
                mapOf(
                    "name_query" to ("string" to "Substring to match in filename"),
                    "extension" to ("string" to "File extension filter e.g. txt, pdf, json"),
                    "min_size_bytes" to ("integer" to "Minimum file size in bytes"),
                    "max_results" to ("integer" to "Maximum results (default 30)"),
                    "sort_by" to ("string" to "Sort order: size_desc, modified_desc, or name")
                )
            ),
            riskLevel = RiskLevel.READ_ONLY,
            verificationStrategy = VerificationStrategy.NONE_READ_ONLY,
            knownLimitations = "Requires Full Mobile Storage Access (MANAGE_EXTERNAL_STORAGE) to scan shared device storage outside app workspace."
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val nameQuery = args.optString("name_query", "").takeIf { it.isNotBlank() }
            val ext = args.optString("extension", "").takeIf { it.isNotBlank() }
            val minSize = if (args.has("min_size_bytes")) args.optLong("min_size_bytes") else null
            val maxRes = args.optInt("max_results", 30).coerceIn(1, 100)
            val sortBy = args.optString("sort_by", "").takeIf { it.isNotBlank() }
            val (files, scopes) = fileRepo.searchFiles(nameQuery, ext, minSize, null, maxRes, sortBy)
            val arr = JSONArray()
            files.forEach { f ->
                arr.put(
                    JSONObject()
                        .put("uri_or_path", f.uriOrPath)
                        .put("name", f.displayName)
                        .put("size_bytes", f.sizeBytes)
                        .put("mime", f.mimeType)
                        .put("source_type", f.sourceType)
                        .put("can_write", f.canWrite)
                )
            }
            val resultJson = JSONObject()
                .put("all_files_access_granted", fileRepo.hasAllFilesAccess())
                .put("count", files.size)
                .put("scopes_scanned", JSONArray(scopes))
                .put("files", arr)
            return ToolExecutionOutput(
                callId = context.executionId,
                executionId = context.executionId,
                success = true,
                structuredJson = resultJson,
                summaryForUser = "Found ${files.size} file(s) across ${scopes.size} accessible scope(s).",
                summaryForModel = resultJson.toString(),
                targetPathOrScope = scopes.joinToString(", ")
            )
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "list_files",
            displayName = "List Directory",
            description = "Lists files and subdirectories across device storage (when All Files Access is granted) or app workspace.",
            category = ToolCategory.FILE_SYSTEM,
            inputSchema = schemaObj(
                mapOf("scope_path" to ("string" to "Device folder path (e.g. /storage/emulated/0/Download), relative workspace path, or empty for root overview"))
            ),
            riskLevel = RiskLevel.READ_ONLY
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val scope = args.optString("scope_path", "").takeIf { it.isNotBlank() }
            val items = fileRepo.listDirectory(scope)
            val arr = JSONArray()
            items.forEach {
                arr.put(
                    JSONObject()
                        .put("uri_or_path", it.uriOrPath)
                        .put("name", it.displayName)
                        .put("is_directory", it.isDirectory)
                        .put("size_bytes", it.sizeBytes)
                )
            }
            val json = JSONObject().put("count", items.size).put("items", arr)
            return ToolExecutionOutput(
                callId = context.executionId,
                executionId = context.executionId,
                success = true,
                structuredJson = json,
                summaryForUser = "Listed ${items.size} item(s).",
                summaryForModel = json.toString(),
                targetPathOrScope = scope ?: "workspace_root"
            )
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "get_file_info",
            displayName = "Get File Info",
            description = "Reads file metadata (name, size, MIME type, permissions, last modified) for a device storage path, workspace path, or URI.",
            category = ToolCategory.FILE_SYSTEM,
            inputSchema = schemaObj(
                mapOf("uri_or_path" to ("string" to "Device storage path, workspace relative path, or content:// URI")),
                required = listOf("uri_or_path")
            ),
            riskLevel = RiskLevel.READ_ONLY
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val path = args.optString("uri_or_path")
            val info = fileRepo.getFileInfo(path)
                ?: return ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = false,
                    structuredJson = JSONObject().put("exists", false),
                    summaryForUser = "File not found: $path",
                    summaryForModel = "File not found or inaccessible: $path",
                    targetPathOrScope = path,
                    errorMessage = "File not found"
                )
            val json = JSONObject()
                .put("exists", true)
                .put("uri_or_path", info.uriOrPath)
                .put("name", info.displayName)
                .put("size_bytes", info.sizeBytes)
                .put("mime_type", info.mimeType)
                .put("source_type", info.sourceType)
                .put("can_read", info.canRead)
                .put("can_write", info.canWrite)
                .put("last_modified", info.lastModified)
            return ToolExecutionOutput(
                callId = context.executionId,
                executionId = context.executionId,
                success = true,
                structuredJson = json,
                summaryForUser = "${info.displayName} (${info.sizeBytes} bytes)",
                summaryForModel = json.toString(),
                targetPathOrScope = path
            )
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "get_file_hash",
            displayName = "File SHA-256 Hash",
            description = "Computes cryptographic SHA-256 checksum for a file.",
            category = ToolCategory.FILE_SYSTEM,
            inputSchema = schemaObj(
                mapOf("uri_or_path" to ("string" to "Device storage path, workspace path, or content:// URI")),
                required = listOf("uri_or_path")
            ),
            riskLevel = RiskLevel.READ_ONLY
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val path = args.optString("uri_or_path")
            val hash = fileRepo.computeSha256(path)
                ?: return ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = false,
                    structuredJson = JSONObject(),
                    summaryForUser = "Unable to hash $path",
                    summaryForModel = "File unreadable for hashing",
                    errorMessage = "Unreadable file"
                )
            val json = JSONObject().put("uri_or_path", path).put("sha256", hash)
            return ToolExecutionOutput(
                callId = context.executionId,
                executionId = context.executionId,
                success = true,
                structuredJson = json,
                summaryForUser = "SHA-256: ${hash.take(16)}...",
                summaryForModel = json.toString(),
                targetPathOrScope = path
            )
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "find_duplicate_files",
            displayName = "Find Duplicate Files",
            description = "Finds duplicate files by size and SHA-256 hash inside accessible scopes.",
            category = ToolCategory.FILE_SYSTEM,
            inputSchema = schemaObj(emptyMap()),
            riskLevel = RiskLevel.READ_ONLY
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val (files, _) = fileRepo.searchFiles(maxResults = 100)
            val bySize = files.groupBy { it.sizeBytes }.filter { it.value.size > 1 }
            val duplicates = JSONArray()
            bySize.values.forEach { group ->
                val byHash = group.mapNotNull { ref ->
                    fileRepo.computeSha256(ref.uriOrPath)?.let { h -> h to ref }
                }.groupBy({ it.first }, { it.second }).filter { it.value.size > 1 }
                byHash.forEach { (hash, refs) ->
                    duplicates.put(
                        JSONObject()
                            .put("sha256", hash)
                            .put("files", JSONArray(refs.map { it.uriOrPath }))
                    )
                }
            }
            val json = JSONObject().put("duplicate_groups", duplicates.length()).put("groups", duplicates)
            return ToolExecutionOutput(
                callId = context.executionId,
                executionId = context.executionId,
                success = true,
                structuredJson = json,
                summaryForUser = "Found ${duplicates.length()} duplicate group(s).",
                summaryForModel = json.toString()
            )
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "get_storage_usage",
            displayName = "Storage Usage",
            description = "Returns device internal available storage and workspace disk usage.",
            category = ToolCategory.FILE_SYSTEM,
            inputSchema = schemaObj(emptyMap()),
            riskLevel = RiskLevel.READ_ONLY
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val json = fileRepo.getStorageOverview()
            val availMb = json.optLong("internal_available_bytes") / (1024 * 1024)
            return ToolExecutionOutput(
                callId = context.executionId,
                executionId = context.executionId,
                success = true,
                structuredJson = json,
                summaryForUser = "Available internal storage: $availMb MB",
                summaryForModel = json.toString()
            )
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "read_text_file",
            displayName = "Read Text / Code / JSON File",
            description = "Reads UTF-8 text, Markdown, JSON, CSV, XML, or source code from device storage or workspace.",
            category = ToolCategory.FILE_SYSTEM,
            inputSchema = schemaObj(
                mapOf(
                    "uri_or_path" to ("string" to "Device storage path, workspace path, or content:// URI"),
                    "max_chars" to ("integer" to "Maximum characters to read (default 20000)")
                ),
                required = listOf("uri_or_path")
            ),
            riskLevel = RiskLevel.READ_ONLY
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val path = args.optString("uri_or_path")
            val maxChars = args.optInt("max_chars", 20_000).coerceIn(100, 60_000)
            val res = fileRepo.readTextContent(path, maxChars)
            return res.fold(
                onSuccess = { content ->
                    val safeWrapped = SecurityGuards.wrapUntrustedContent("file:$path", content)
                    val json = JSONObject().put("uri_or_path", path).put("length", content.length).put("content", content)
                    ToolExecutionOutput(
                        callId = context.executionId,
                        executionId = context.executionId,
                        success = true,
                        structuredJson = json,
                        summaryForUser = "Read ${content.length} chars from $path",
                        summaryForModel = safeWrapped,
                        targetPathOrScope = path
                    )
                },
                onFailure = { e ->
                    ToolExecutionOutput(
                        callId = context.executionId,
                        executionId = context.executionId,
                        success = false,
                        structuredJson = JSONObject(),
                        summaryForUser = "Failed to read $path",
                        summaryForModel = e.message ?: "Read failed",
                        targetPathOrScope = path,
                        errorMessage = e.message
                    )
                }
            )
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "read_pdf_file",
            displayName = "Inspect PDF Document",
            description = "Inspects PDF page count and structure using Android PdfRenderer.",
            category = ToolCategory.DOCUMENT,
            inputSchema = schemaObj(
                mapOf("uri_or_path" to ("string" to "Device storage path, workspace path, or content:// URI")),
                required = listOf("uri_or_path")
            ),
            riskLevel = RiskLevel.READ_ONLY
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val path = args.optString("uri_or_path")
            val json = fileRepo.inspectPdfInfo(path)
            val ok = !json.has("error")
            return ToolExecutionOutput(
                callId = context.executionId,
                executionId = context.executionId,
                success = ok,
                structuredJson = json,
                summaryForUser = if (ok) "PDF has ${json.optInt("page_count")} page(s)." else json.optString("error"),
                summaryForModel = json.toString(),
                targetPathOrScope = path,
                errorMessage = if (ok) null else json.optString("error")
            )
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "search_inside_file",
            displayName = "Search Inside File",
            description = "Searches for lines matching a query string inside a text file.",
            category = ToolCategory.FILE_SYSTEM,
            inputSchema = schemaObj(
                mapOf(
                    "uri_or_path" to ("string" to "File path or URI"),
                    "query" to ("string" to "Search query")
                ),
                required = listOf("uri_or_path", "query")
            ),
            riskLevel = RiskLevel.READ_ONLY
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val path = args.optString("uri_or_path")
            val query = args.optString("query")
            val content = fileRepo.readTextContent(path).getOrElse { e ->
                return ToolExecutionOutput(context.executionId, context.executionId, false, JSONObject(), "Read error", e.message ?: "", errorMessage = e.message)
            }
            val matches = JSONArray()
            content.lines().forEachIndexed { idx, line ->
                if (line.contains(query, ignoreCase = true) && matches.length() < 30) {
                    matches.put(JSONObject().put("line", idx + 1).put("text", line.take(240)))
                }
            }
            val json = JSONObject().put("match_count", matches.length()).put("matches", matches)
            return ToolExecutionOutput(
                callId = context.executionId,
                executionId = context.executionId,
                success = true,
                structuredJson = json,
                summaryForUser = "Found ${matches.length()} matching line(s).",
                summaryForModel = SecurityGuards.wrapUntrustedContent("search:$path", json.toString()),
                targetPathOrScope = path
            )
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "write_file",
            displayName = "Create / Write File",
            description = "Creates or overwrites a text file in the app workspace (with automatic backup before overwrite).",
            category = ToolCategory.FILE_SYSTEM,
            inputSchema = schemaObj(
                mapOf(
                    "relative_path" to ("string" to "Relative path in app workspace, e.g. notes/plan.txt"),
                    "content" to ("string" to "UTF-8 content to write"),
                    "append" to ("boolean" to "Set true to append instead of overwrite")
                ),
                required = listOf("relative_path", "content")
            ),
            riskLevel = RiskLevel.MEDIUM_RISK,
            isIdempotent = false,
            verificationStrategy = VerificationStrategy.FILE_EXISTS_AND_SIZE
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val rel = args.optString("relative_path")
            val content = args.optString("content")
            val append = args.optBoolean("append", false)
            return fileRepo.writeWorkspaceFile(rel, content, append).fold(
                onSuccess = { ref ->
                    val json = JSONObject()
                        .put("path", ref.uriOrPath)
                        .put("size_bytes", ref.sizeBytes)
                    ToolExecutionOutput(
                        callId = context.executionId,
                        executionId = context.executionId,
                        success = true,
                        structuredJson = json,
                        summaryForUser = "Wrote ${ref.sizeBytes} bytes to ${ref.uriOrPath}",
                        summaryForModel = json.toString(),
                        targetPathOrScope = ref.uriOrPath,
                        evidenceJson = json
                    )
                },
                onFailure = { e ->
                    ToolExecutionOutput(context.executionId, context.executionId, false, JSONObject(), "Write failed", e.message ?: "", targetPathOrScope = rel, errorMessage = e.message)
                }
            )
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "create_directory",
            displayName = "Create Directory",
            description = "Creates a folder inside the app workspace.",
            category = ToolCategory.FILE_SYSTEM,
            inputSchema = schemaObj(
                mapOf("relative_path" to ("string" to "Folder path inside workspace")),
                required = listOf("relative_path")
            ),
            riskLevel = RiskLevel.LOW_RISK,
            verificationStrategy = VerificationStrategy.FILE_EXISTS_AND_SIZE
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val rel = args.optString("relative_path")
            return fileRepo.createDirectory(rel).fold(
                onSuccess = { created ->
                    val json = JSONObject().put("directory", created)
                    ToolExecutionOutput(context.executionId, context.executionId, true, json, "Created directory $created", json.toString(), targetPathOrScope = created, evidenceJson = json)
                },
                onFailure = { e ->
                    ToolExecutionOutput(context.executionId, context.executionId, false, JSONObject(), "Directory creation failed", e.message ?: "", errorMessage = e.message)
                }
            )
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "rename_file",
            displayName = "Rename File",
            description = "Renames a file in device storage (when All Files Access is granted), workspace, or content URI and records undo metadata.",
            category = ToolCategory.FILE_SYSTEM,
            inputSchema = schemaObj(
                mapOf(
                    "uri_or_path" to ("string" to "Existing device storage path, workspace path, or content:// URI"),
                    "new_name" to ("string" to "New filename")
                ),
                required = listOf("uri_or_path", "new_name")
            ),
            riskLevel = RiskLevel.MEDIUM_RISK,
            isIdempotent = false,
            verificationStrategy = VerificationStrategy.FILE_EXISTS_AND_SIZE
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val src = args.optString("uri_or_path")
            val newName = args.optString("new_name")
            return fileRepo.renameFile(src, newName).fold(
                onSuccess = { (newPath, undo) ->
                    val json = JSONObject().put("old_path", src).put("new_path", newPath)
                    ToolExecutionOutput(context.executionId, context.executionId, true, json, "Renamed to $newName", json.toString(), targetPathOrScope = newPath, evidenceJson = json, undoMetadataJson = undo)
                },
                onFailure = { e ->
                    ToolExecutionOutput(context.executionId, context.executionId, false, JSONObject(), "Rename failed", e.message ?: "", targetPathOrScope = src, errorMessage = e.message)
                }
            )
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "copy_file",
            displayName = "Copy File",
            description = "Copies a file from device storage or workspace to a destination path and computes SHA-256 verification.",
            category = ToolCategory.FILE_SYSTEM,
            inputSchema = schemaObj(
                mapOf(
                    "source_uri_or_path" to ("string" to "Source device storage path, workspace path, or content:// URI"),
                    "dest_relative_path" to ("string" to "Destination path in device storage or workspace")
                ),
                required = listOf("source_uri_or_path", "dest_relative_path")
            ),
            riskLevel = RiskLevel.LOW_RISK,
            verificationStrategy = VerificationStrategy.FILE_HASH_MATCH
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val src = args.optString("source_uri_or_path")
            val dst = args.optString("dest_relative_path")
            val srcHash = fileRepo.computeSha256(src)
            return fileRepo.copyFile(src, dst).fold(
                onSuccess = { ref ->
                    val dstHash = fileRepo.computeSha256(ref.uriOrPath)
                    val ev = JSONObject()
                        .put("source", src)
                        .put("dest", ref.uriOrPath)
                        .put("dest_size", ref.sizeBytes)
                        .put("source_sha256", srcHash ?: "")
                        .put("dest_sha256", dstHash ?: "")
                    ToolExecutionOutput(context.executionId, context.executionId, true, ev, "Copied to ${ref.uriOrPath} (${ref.sizeBytes} B)", ev.toString(), targetPathOrScope = ref.uriOrPath, evidenceJson = ev)
                },
                onFailure = { e ->
                    ToolExecutionOutput(context.executionId, context.executionId, false, JSONObject(), "Copy failed", e.message ?: "", errorMessage = e.message)
                }
            )
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "delete_file",
            displayName = "Delete File",
            description = "Deletes a file in device storage (when All Files Access is granted) or workspace (with local backup snapshot).",
            category = ToolCategory.FILE_SYSTEM,
            inputSchema = schemaObj(
                mapOf("uri_or_path" to ("string" to "Target device storage path, workspace path, or content:// URI")),
                required = listOf("uri_or_path")
            ),
            riskLevel = RiskLevel.DESTRUCTIVE,
            isIdempotent = false,
            verificationStrategy = VerificationStrategy.FILE_ABSENT
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val target = args.optString("uri_or_path")
            return fileRepo.deleteFile(target).fold(
                onSuccess = { ev ->
                    ToolExecutionOutput(
                        callId = context.executionId,
                        executionId = context.executionId,
                        success = true,
                        structuredJson = ev,
                        summaryForUser = "Deleted $target",
                        summaryForModel = ev.toString(),
                        targetPathOrScope = target,
                        evidenceJson = ev,
                        undoMetadataJson = ev
                    )
                },
                onFailure = { e ->
                    ToolExecutionOutput(context.executionId, context.executionId, false, JSONObject(), "Delete failed", e.message ?: "", targetPathOrScope = target, errorMessage = e.message)
                }
            )
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "create_zip",
            displayName = "Create ZIP Archive",
            description = "Compresses one or more accessible files into a ZIP archive in workspace.",
            category = ToolCategory.ARCHIVE,
            inputSchema = schemaObj(
                mapOf(
                    "source_paths_csv" to ("string" to "Comma-separated list of file paths/URIs"),
                    "output_zip_path" to ("string" to "Destination ZIP relative path, e.g. archives/docs.zip")
                ),
                required = listOf("source_paths_csv", "output_zip_path")
            ),
            riskLevel = RiskLevel.MEDIUM_RISK,
            verificationStrategy = VerificationStrategy.ARCHIVE_INTEGRITY
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val sources = args.optString("source_paths_csv").split(",").map { it.trim() }.filter { it.isNotEmpty() }
            val outZip = args.optString("output_zip_path")
            return fileRepo.createZip(sources, outZip).fold(
                onSuccess = { ev ->
                    ToolExecutionOutput(context.executionId, context.executionId, true, ev, "Created ZIP $outZip (${ev.optInt("entry_count")} files)", ev.toString(), targetPathOrScope = outZip, evidenceJson = ev)
                },
                onFailure = { e ->
                    ToolExecutionOutput(context.executionId, context.executionId, false, JSONObject(), "ZIP creation failed", e.message ?: "", errorMessage = e.message)
                }
            )
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "inspect_archive",
            displayName = "Inspect ZIP Archive",
            description = "Lists contents and verifies readability of a ZIP archive.",
            category = ToolCategory.ARCHIVE,
            inputSchema = schemaObj(
                mapOf("zip_uri_or_path" to ("string" to "ZIP device path, workspace path, or URI")),
                required = listOf("zip_uri_or_path")
            ),
            riskLevel = RiskLevel.READ_ONLY
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val p = args.optString("zip_uri_or_path")
            return fileRepo.inspectZip(p).fold(
                onSuccess = { json ->
                    ToolExecutionOutput(context.executionId, context.executionId, true, json, "ZIP contains ${json.optInt("entry_count")} entries", json.toString(), targetPathOrScope = p)
                },
                onFailure = { e ->
                    ToolExecutionOutput(context.executionId, context.executionId, false, JSONObject(), "Archive inspect failed", e.message ?: "", errorMessage = e.message)
                }
            )
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "extract_zip",
            displayName = "Extract ZIP Archive",
            description = "Extracts a ZIP archive into a workspace folder with Zip-Slip protection.",
            category = ToolCategory.ARCHIVE,
            inputSchema = schemaObj(
                mapOf(
                    "zip_uri_or_path" to ("string" to "ZIP device path, workspace path, or URI"),
                    "dest_folder" to ("string" to "Destination folder inside workspace")
                ),
                required = listOf("zip_uri_or_path", "dest_folder")
            ),
            riskLevel = RiskLevel.MEDIUM_RISK,
            verificationStrategy = VerificationStrategy.FILE_EXISTS_AND_SIZE
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val p = args.optString("zip_uri_or_path")
            val dst = args.optString("dest_folder")
            return fileRepo.extractZip(p, dst).fold(
                onSuccess = { json ->
                    ToolExecutionOutput(context.executionId, context.executionId, true, json, "Extracted ${json.optInt("extracted_count")} file(s) to $dst", json.toString(), targetPathOrScope = dst, evidenceJson = json)
                },
                onFailure = { e ->
                    ToolExecutionOutput(context.executionId, context.executionId, false, JSONObject(), "ZIP extraction failed", e.message ?: "", errorMessage = e.message)
                }
            )
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "restore_from_backup",
            displayName = "Restore From Backup",
            description = "Restores a previously backed-up workspace file by backup filename.",
            category = ToolCategory.FILE_SYSTEM,
            inputSchema = schemaObj(
                mapOf(
                    "backup_name" to ("string" to "Backup reference from undo metadata"),
                    "dest_relative_path" to ("string" to "Destination path in workspace")
                ),
                required = listOf("backup_name", "dest_relative_path")
            ),
            riskLevel = RiskLevel.MEDIUM_RISK,
            verificationStrategy = VerificationStrategy.FILE_EXISTS_AND_SIZE
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val backup = args.optString("backup_name")
            val dst = args.optString("dest_relative_path")
            return fileRepo.restoreFromBackup(backup, dst).fold(
                onSuccess = { ref ->
                    val json = JSONObject().put("restored_path", ref.uriOrPath).put("size_bytes", ref.sizeBytes)
                    ToolExecutionOutput(context.executionId, context.executionId, true, json, "Restored ${ref.uriOrPath}", json.toString(), targetPathOrScope = ref.uriOrPath, evidenceJson = json)
                },
                onFailure = { e ->
                    ToolExecutionOutput(context.executionId, context.executionId, false, JSONObject(), "Restore failed", e.message ?: "", errorMessage = e.message)
                }
            )
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "undo_file_action",
            displayName = "Undo File Action",
            description = "Reverts a previous rename or delete file action using a task_step_id or undo metadata JSON.",
            category = ToolCategory.FILE_SYSTEM,
            inputSchema = schemaObj(
                mapOf(
                    "task_step_id" to ("string" to "Optional TaskStep ID whose file action should be undone"),
                    "undo_json" to ("string" to "Optional JSON string from prior tool undo metadata")
                )
            ),
            riskLevel = RiskLevel.MEDIUM_RISK,
            verificationStrategy = VerificationStrategy.STATE_PERSISTED
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val stepId = args.optString("task_step_id", "").trim()
            val rawUndo = args.optString("undo_json", "").trim()
            val undoObj = when {
                rawUndo.isNotEmpty() -> runCatching { JSONObject(rawUndo) }.getOrNull()
                stepId.isNotEmpty() && taskDao != null -> {
                    val step = taskDao.getStepById(stepId)
                    step?.undoMetadataJson?.let { runCatching { JSONObject(it) }.getOrNull() }
                }
                else -> null
            }
            if (undoObj == null) {
                return ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = false,
                    structuredJson = JSONObject(),
                    summaryForUser = "No valid undo metadata found for undo_file_action.",
                    summaryForModel = "Missing or invalid undo metadata / task_step_id",
                    errorMessage = "Missing undo metadata"
                )
            }
            return fileRepo.undoFileAction(undoObj).fold(
                onSuccess = { json ->
                    ToolExecutionOutput(
                        callId = context.executionId,
                        executionId = context.executionId,
                        success = true,
                        structuredJson = json,
                        summaryForUser = "Reverted file action (${json.optString("action")}).",
                        summaryForModel = json.toString(),
                        evidenceJson = json
                    )
                },
                onFailure = { e ->
                    ToolExecutionOutput(
                        callId = context.executionId,
                        executionId = context.executionId,
                        success = false,
                        structuredJson = JSONObject(),
                        summaryForUser = "Undo failed: ${e.message}",
                        summaryForModel = e.message ?: "Undo failed",
                        errorMessage = e.message
                    )
                }
            )
        }
    }
)
