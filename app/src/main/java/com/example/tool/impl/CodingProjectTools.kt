package com.example.tool.impl

import com.example.file.CodingProjectRepository
import com.example.file.ProjectPatchSpec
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

val CODING_STUDIO_ENTRY_TOOL_IDS = setOf(
    "project_list_or_search",
    "project_create_or_open"
)

val CODING_STUDIO_SCOPED_TOOL_IDS = setOf(
    "project_tree",
    "project_list_dir",
    "project_find_file",
    "project_read_file",
    "project_write_file",
    "project_patch_file",
    "project_copy_file",
    "project_move_file",
    "project_delete_file",
    "project_create_dir",
    "project_delete_dir",
    "project_grep"
)

private fun codingSchema(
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

private fun strProp(desc: String) = JSONObject().put("type", "string").put("description", desc)
private fun arrStrProp(desc: String) = JSONObject()
    .put("type", "array")
    .put("items", JSONObject().put("type", "string"))
    .put("description", desc)
private fun intProp(desc: String) = JSONObject().put("type", "integer").put("description", desc)
private fun boolProp(desc: String) = JSONObject().put("type", "boolean").put("description", desc)

private fun failOutput(
    context: ToolExecutionContext,
    userMsg: String,
    modelMsg: String,
    target: String = ""
): ToolExecutionOutput {
    return ToolExecutionOutput(
        callId = context.executionId,
        executionId = context.executionId,
        success = false,
        structuredJson = JSONObject().put("error", modelMsg),
        summaryForUser = userMsg,
        summaryForModel = modelMsg,
        targetPathOrScope = target,
        errorMessage = modelMsg
    )
}

fun buildCodingProjectTools(projectRepo: CodingProjectRepository): List<AgentTool> = listOf(

    // 1. List / Search existing projects (Always visible Entry Tool)
    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "project_list_or_search",
            displayName = "List / Search Coding Projects",
            description = "Lists or searches existing coding projects inside the dedicated internal-storage Projects directory (/storage/emulated/0/MyPersonalAgent/Projects). Shows each project's name, absolute path, file count, size, and detected tech stacks.",
            category = ToolCategory.CODING_PROJECT,
            inputSchema = codingSchema(
                mapOf(
                    "query" to strProp("Optional search filter matching project name or detected stack (e.g. 'python', 'kotlin', 'todo'). Leave empty to list all projects.")
                )
            ),
            riskLevel = RiskLevel.READ_ONLY,
            verificationStrategy = VerificationStrategy.NONE_READ_ONLY
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val query = args.optString("query", "").takeIf { it.isNotBlank() }
            val rootPath = projectRepo.getProjectsRootPath()
            val projects = projectRepo.listAndSearchProjects(query)
            val arr = JSONArray()
            projects.forEach { p ->
                arr.put(
                    JSONObject()
                        .put("name", p.name)
                        .put("path", p.absolutePath)
                        .put("file_count", p.fileCount)
                        .put("dir_count", p.dirCount)
                        .put("total_bytes", p.totalBytes)
                        .put("stacks", JSONArray(p.detectedStacks))
                        .put("last_modified_ms", p.lastModifiedMs)
                )
            }
            val result = JSONObject()
                .put("projects_root", rootPath)
                .put("active_project", projectRepo.getActiveProject(context.conversationId) ?: "")
                .put("count", projects.size)
                .put("projects", arr)
            return ToolExecutionOutput(
                callId = context.executionId,
                executionId = context.executionId,
                success = true,
                structuredJson = result,
                summaryForUser = "Found ${projects.size} coding project(s) in $rootPath",
                summaryForModel = result.toString(),
                targetPathOrScope = rootPath
            )
        }
    },

    // 2. Create or Open a project & Enter Coding Studio (Always visible Entry Tool)
    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "project_create_or_open",
            displayName = "Create / Open Coding Project",
            description = "Enters the Coding Project Studio by creating or opening a project folder inside /storage/emulated/0/MyPersonalAgent/Projects/<project_name>. Calling this unlocks ALL dedicated project-scoped tools (project_tree, project_list_dir, project_find_file, project_read_file, project_write_file, project_patch_file, project_copy_file, project_move_file, project_delete_file, project_create_dir, project_delete_dir, project_grep). External tools remain fully usable anytime.",
            category = ToolCategory.CODING_PROJECT,
            inputSchema = codingSchema(
                mapOf(
                    "project_name" to strProp("Project folder name (e.g. 'weather-cli' or 'notes_web_app')"),
                    "create_if_missing" to boolProp("Whether to create the project directory if it doesn't exist yet (default true)")
                ),
                required = listOf("project_name")
            ),
            riskLevel = RiskLevel.LOW_RISK,
            isIdempotent = true,
            verificationStrategy = VerificationStrategy.FILE_EXISTS_AND_SIZE
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val rawName = args.optString("project_name", "")
            val createIfMissing = if (args.has("create_if_missing")) args.optBoolean("create_if_missing", true) else true
            return runCatching {
                val (summary, createdNow) = projectRepo.createOrOpenProject(
                    projectName = rawName,
                    createIfMissing = createIfMissing,
                    sessionKey = context.conversationId
                )
                val topEntries = projectRepo.listProjectDir(summary.name, "")
                val itemsArr = JSONArray()
                topEntries.forEach { e ->
                    itemsArr.put(
                        JSONObject()
                            .put("name", e.name)
                            .put("relative_path", e.relativePath)
                            .put("is_directory", e.isDirectory)
                            .put("size_bytes", e.sizeBytes)
                    )
                }
                val result = JSONObject()
                    .put("studio_unlocked", true)
                    .put("created_new", createdNow)
                    .put("project_name", summary.name)
                    .put("project_path", summary.absolutePath)
                    .put("projects_root", projectRepo.getProjectsRootPath())
                    .put("file_count", summary.fileCount)
                    .put("stacks", JSONArray(summary.detectedStacks))
                    .put("root_entries", itemsArr)
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = true,
                    structuredJson = result,
                    summaryForUser = if (createdNow) {
                        "Created coding project '${summary.name}' at ${summary.absolutePath}"
                    } else {
                        "Opened coding project '${summary.name}' at ${summary.absolutePath}"
                    },
                    summaryForModel = result.toString(),
                    targetPathOrScope = summary.absolutePath,
                    evidenceJson = JSONObject().put("project_path", summary.absolutePath)
                )
            }.getOrElse { err ->
                failOutput(context, "Failed to open project: ${err.message}", err.message ?: "Failed", rawName)
            }
        }
    },

    // 3. Project Tree
    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "project_tree",
            displayName = "Project Tree",
            description = "Displays the full recursive directory and file tree structure of the active coding project (or specified project_name).",
            category = ToolCategory.CODING_PROJECT,
            inputSchema = codingSchema(
                mapOf(
                    "project_name" to strProp("Optional project name; defaults to the active project in this session"),
                    "max_depth" to intProp("Maximum folder depth to traverse (default 5)"),
                    "max_entries" to intProp("Maximum total entries to include (default 300)")
                )
            ),
            riskLevel = RiskLevel.READ_ONLY,
            verificationStrategy = VerificationStrategy.NONE_READ_ONLY
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            return runCatching {
                val project = projectRepo.resolveActiveOrNamedProject(args.optString("project_name").takeIf { it.isNotBlank() }, context.conversationId)
                val maxDepth = args.optInt("max_depth", 5).coerceIn(1, 12)
                val maxEntries = args.optInt("max_entries", 300).coerceIn(10, 1000)
                val (treeText, count) = projectRepo.getProjectTree(project, maxDepth, maxEntries)
                val result = JSONObject()
                    .put("project_name", project)
                    .put("entry_count", count)
                    .put("tree", treeText)
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = true,
                    structuredJson = result,
                    summaryForUser = "Inspected tree of '$project' ($count entries).",
                    summaryForModel = result.toString(),
                    targetPathOrScope = project
                )
            }.getOrElse { err ->
                failOutput(context, "Failed to read project tree: ${err.message}", err.message ?: "Error")
            }
        }
    },

    // 4. List Project Directory
    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "project_list_dir",
            displayName = "List Project Folder",
            description = "Lists files and subdirectories inside a folder of the active coding project.",
            category = ToolCategory.CODING_PROJECT,
            inputSchema = codingSchema(
                mapOf(
                    "project_name" to strProp("Optional project name; defaults to active session project"),
                    "relative_dir" to strProp("Relative folder path inside project (empty or '.' for project root)")
                )
            ),
            riskLevel = RiskLevel.READ_ONLY,
            verificationStrategy = VerificationStrategy.NONE_READ_ONLY
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            return runCatching {
                val project = projectRepo.resolveActiveOrNamedProject(args.optString("project_name").takeIf { it.isNotBlank() }, context.conversationId)
                val relDir = args.optString("relative_dir", "")
                val entries = projectRepo.listProjectDir(project, relDir)
                val arr = JSONArray()
                entries.forEach { e ->
                    arr.put(
                        JSONObject()
                            .put("name", e.name)
                            .put("relative_path", e.relativePath)
                            .put("absolute_path", e.absolutePath)
                            .put("is_directory", e.isDirectory)
                            .put("size_bytes", e.sizeBytes)
                    )
                }
                val result = JSONObject()
                    .put("project_name", project)
                    .put("relative_dir", relDir.ifBlank { "." })
                    .put("count", entries.size)
                    .put("entries", arr)
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = true,
                    structuredJson = result,
                    summaryForUser = "Listed ${entries.size} item(s) in $project/${relDir.ifBlank { "." }}",
                    summaryForModel = result.toString(),
                    targetPathOrScope = "$project/${relDir.ifBlank { "." }}"
                )
            }.getOrElse { err ->
                failOutput(context, "Failed to list project directory: ${err.message}", err.message ?: "Error")
            }
        }
    },

    // 5. Find File in Project
    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "project_find_file",
            displayName = "Find File in Project",
            description = "Finds files or folders inside the coding project matching a filename substring or glob pattern (e.g. '*.kt', '*ViewModel*', 'package.json').",
            category = ToolCategory.CODING_PROJECT,
            inputSchema = codingSchema(
                mapOf(
                    "project_name" to strProp("Optional project name; defaults to active session project"),
                    "pattern" to strProp("Filename substring or glob pattern (e.g. '*.py', '*Service*', 'config')"),
                    "max_results" to intProp("Maximum results to return (default 50)")
                ),
                required = listOf("pattern")
            ),
            riskLevel = RiskLevel.READ_ONLY,
            verificationStrategy = VerificationStrategy.NONE_READ_ONLY
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            return runCatching {
                val project = projectRepo.resolveActiveOrNamedProject(args.optString("project_name").takeIf { it.isNotBlank() }, context.conversationId)
                val pattern = args.optString("pattern", "")
                val maxRes = args.optInt("max_results", 50).coerceIn(1, 200)
                val matches = projectRepo.findFileInProject(project, pattern, maxRes)
                val arr = JSONArray()
                matches.forEach { m ->
                    arr.put(
                        JSONObject()
                            .put("name", m.name)
                            .put("relative_path", m.relativePath)
                            .put("absolute_path", m.absolutePath)
                            .put("is_directory", m.isDirectory)
                            .put("size_bytes", m.sizeBytes)
                    )
                }
                val result = JSONObject()
                    .put("project_name", project)
                    .put("pattern", pattern)
                    .put("count", matches.size)
                    .put("matches", arr)
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = true,
                    structuredJson = result,
                    summaryForUser = "Found ${matches.size} match(es) for '$pattern' in '$project'.",
                    summaryForModel = result.toString(),
                    targetPathOrScope = project
                )
            }.getOrElse { err ->
                failOutput(context, "Find file failed: ${err.message}", err.message ?: "Error")
            }
        }
    },

    // 6. Read File in Project
    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "project_read_file",
            displayName = "Read Project File",
            description = "Reads the content of a specific file inside the coding project with 1-based line numbers and optional line range.",
            category = ToolCategory.CODING_PROJECT,
            inputSchema = codingSchema(
                mapOf(
                    "project_name" to strProp("Optional project name; defaults to active session project"),
                    "relative_path" to strProp("Relative file path inside project (e.g. 'src/main.py')"),
                    "start_line" to intProp("Optional 1-based start line"),
                    "end_line" to intProp("Optional 1-based end line")
                ),
                required = listOf("relative_path")
            ),
            riskLevel = RiskLevel.READ_ONLY,
            verificationStrategy = VerificationStrategy.NONE_READ_ONLY
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val relPath = args.optString("relative_path", "")
            return runCatching {
                val project = projectRepo.resolveActiveOrNamedProject(args.optString("project_name").takeIf { it.isNotBlank() }, context.conversationId)
                val startLine = if (args.has("start_line") && !args.isNull("start_line")) args.optInt("start_line") else null
                val endLine = if (args.has("end_line") && !args.isNull("end_line")) args.optInt("end_line") else null
                val readRes = projectRepo.readProjectFile(project, relPath, startLine, endLine)
                val wrapped = SecurityGuards.wrapUntrustedContent("${readRes.projectName}/${readRes.relativePath}", readRes.numberedContent, 32_000)
                val result = JSONObject()
                    .put("project_name", readRes.projectName)
                    .put("relative_path", readRes.relativePath)
                    .put("absolute_path", readRes.absolutePath)
                    .put("total_lines", readRes.totalLines)
                    .put("start_line", readRes.startLine)
                    .put("end_line", readRes.endLine)
                    .put("truncated", readRes.truncated)
                    .put("size_bytes", readRes.sizeBytes)
                    .put("content", wrapped)
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = true,
                    structuredJson = result,
                    summaryForUser = "Read ${readRes.relativePath} (lines ${readRes.startLine}-${readRes.endLine} of ${readRes.totalLines}).",
                    summaryForModel = result.toString(),
                    targetPathOrScope = readRes.absolutePath
                )
            }.getOrElse { err ->
                failOutput(context, "Failed to read file '$relPath': ${err.message}", err.message ?: "Error", relPath)
            }
        }
    },

    // 7. Write / Create File in Project
    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "project_write_file",
            displayName = "Write Project File",
            description = "Creates or overwrites a complete source, config, or documentation file inside the coding project. Automatically creates parent directories and backs up overwritten files.",
            category = ToolCategory.CODING_PROJECT,
            inputSchema = codingSchema(
                mapOf(
                    "project_name" to strProp("Optional project name; defaults to active session project"),
                    "relative_path" to strProp("Relative file path inside the project (e.g. 'src/app.ts')"),
                    "content" to strProp("Complete UTF-8 file contents (never leave TODOs or placeholders)"),
                    "overwrite" to boolProp("Whether to overwrite if file exists (default true)")
                ),
                required = listOf("relative_path", "content")
            ),
            riskLevel = RiskLevel.LOW_RISK,
            isIdempotent = true,
            verificationStrategy = VerificationStrategy.FILE_EXISTS_AND_SIZE
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val relPath = args.optString("relative_path", "")
            val content = args.optString("content", "")
            val overwrite = if (args.has("overwrite")) args.optBoolean("overwrite", true) else true
            return runCatching {
                val project = projectRepo.resolveActiveOrNamedProject(args.optString("project_name").takeIf { it.isNotBlank() }, context.conversationId)
                val info = projectRepo.writeProjectFile(project, relPath, content, overwrite)
                val result = JSONObject()
                    .put("project_name", project)
                    .put("relative_path", info.relativePath)
                    .put("absolute_path", info.absolutePath)
                    .put("size_bytes", info.sizeBytes)
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = true,
                    structuredJson = result,
                    summaryForUser = "Wrote ${info.relativePath} (${info.sizeBytes} bytes) in '$project'.",
                    summaryForModel = result.toString(),
                    targetPathOrScope = info.absolutePath,
                    evidenceJson = JSONObject().put("written_bytes", info.sizeBytes).put("path", info.absolutePath)
                )
            }.getOrElse { err ->
                failOutput(context, "Failed to write '$relPath': ${err.message}", err.message ?: "Error", relPath)
            }
        }
    },

    // 8. Patch / Edit File in Project
    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "project_patch_file",
            displayName = "Patch Project File",
            description = "Applies one or more surgical edits to an existing project file without rewriting the whole file. Supports exact text replacement (`find_text` + `replace_text`) OR 1-based line replacement (`start_line`, `end_line`, `new_text`).",
            category = ToolCategory.CODING_PROJECT,
            inputSchema = codingSchema(
                mapOf(
                    "project_name" to strProp("Optional project name; defaults to active session project"),
                    "relative_path" to strProp("Relative file path inside project"),
                    "patches" to JSONObject()
                        .put("type", "array")
                        .put("description", "Ordered list of patches to apply atomically")
                        .put(
                            "items",
                            JSONObject()
                                .put("type", "object")
                                .put(
                                    "properties",
                                    JSONObject()
                                        .put("find_text", strProp("Exact snippet to locate in the file"))
                                        .put("replace_text", strProp("Replacement snippet"))
                                        .put("replace_all", boolProp("Replace every occurrence of find_text (default false requires unique match)"))
                                        .put("start_line", intProp("1-based start line for line-range replacement"))
                                        .put("end_line", intProp("1-based end line inclusive (defaults to start_line)"))
                                        .put("new_text", strProp("New text replacing [start_line..end_line]"))
                                )
                        )
                ),
                required = listOf("relative_path", "patches")
            ),
            riskLevel = RiskLevel.LOW_RISK,
            isIdempotent = false,
            verificationStrategy = VerificationStrategy.FILE_EXISTS_AND_SIZE
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val relPath = args.optString("relative_path", "")
            val patchesArr = args.optJSONArray("patches") ?: JSONArray()
            return runCatching {
                val project = projectRepo.resolveActiveOrNamedProject(args.optString("project_name").takeIf { it.isNotBlank() }, context.conversationId)
                val specs = (0 until patchesArr.length()).mapNotNull { idx ->
                    val obj = patchesArr.optJSONObject(idx) ?: return@mapNotNull null
                    ProjectPatchSpec(
                        findText = if (obj.has("find_text") && !obj.isNull("find_text")) obj.optString("find_text") else null,
                        replaceText = if (obj.has("replace_text") && !obj.isNull("replace_text")) obj.optString("replace_text") else null,
                        replaceAll = obj.optBoolean("replace_all", false),
                        startLine = if (obj.has("start_line") && !obj.isNull("start_line")) obj.optInt("start_line") else null,
                        endLine = if (obj.has("end_line") && !obj.isNull("end_line")) obj.optInt("end_line") else null,
                        newText = if (obj.has("new_text") && !obj.isNull("new_text")) obj.optString("new_text") else null
                    )
                }
                val res = projectRepo.patchProjectFile(project, relPath, specs)
                val result = JSONObject()
                    .put("project_name", res.projectName)
                    .put("relative_path", res.relativePath)
                    .put("absolute_path", res.absolutePath)
                    .put("applied_patches", res.appliedCount)
                    .put("size_bytes", res.sizeBytes)
                    .put("line_count", res.lineCount)
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = true,
                    structuredJson = result,
                    summaryForUser = "Applied ${res.appliedCount} patch(es) to ${res.relativePath}.",
                    summaryForModel = result.toString(),
                    targetPathOrScope = res.absolutePath,
                    evidenceJson = JSONObject().put("patched_size", res.sizeBytes).put("path", res.absolutePath)
                )
            }.getOrElse { err ->
                failOutput(context, "Failed to patch '$relPath': ${err.message}", err.message ?: "Error", relPath)
            }
        }
    },

    // 9. Copy File Inside Project
    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "project_copy_file",
            displayName = "Copy Project File",
            description = "Copies a file from one relative path to another within the coding project. (To bring an external phone file into the project, use the external `copy_file` tool instead.)",
            category = ToolCategory.CODING_PROJECT,
            inputSchema = codingSchema(
                mapOf(
                    "project_name" to strProp("Optional project name; defaults to active session project"),
                    "source_relative_path" to strProp("Existing relative source file inside project"),
                    "dest_relative_path" to strProp("Destination relative file inside project"),
                    "overwrite" to boolProp("Whether to overwrite destination if it exists (default true)")
                ),
                required = listOf("source_relative_path", "dest_relative_path")
            ),
            riskLevel = RiskLevel.LOW_RISK,
            isIdempotent = true,
            verificationStrategy = VerificationStrategy.FILE_HASH_MATCH
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val srcRel = args.optString("source_relative_path", "")
            val dstRel = args.optString("dest_relative_path", "")
            val overwrite = if (args.has("overwrite")) args.optBoolean("overwrite", true) else true
            return runCatching {
                val project = projectRepo.resolveActiveOrNamedProject(args.optString("project_name").takeIf { it.isNotBlank() }, context.conversationId)
                val res = projectRepo.copyProjectFile(project, srcRel, dstRel, overwrite)
                val result = JSONObject()
                    .put("project_name", res.projectName)
                    .put("source_relative_path", res.sourceRel)
                    .put("dest_relative_path", res.destRel)
                    .put("dest_absolute_path", res.destAbs)
                    .put("size_bytes", res.sizeBytes)
                    .put("sha256", res.sourceSha256)
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = true,
                    structuredJson = result,
                    summaryForUser = "Copied ${res.sourceRel} -> ${res.destRel} inside '$project'.",
                    summaryForModel = result.toString(),
                    targetPathOrScope = res.destAbs,
                    evidenceJson = JSONObject()
                        .put("source_sha256", res.sourceSha256)
                        .put("dest", res.destAbs)
                )
            }.getOrElse { err ->
                failOutput(context, "Copy failed: ${err.message}", err.message ?: "Error", dstRel)
            }
        }
    },

    // 10. Move / Rename File Inside Project
    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "project_move_file",
            displayName = "Move / Rename Project File",
            description = "Moves or renames a file within the coding project directory.",
            category = ToolCategory.CODING_PROJECT,
            inputSchema = codingSchema(
                mapOf(
                    "project_name" to strProp("Optional project name; defaults to active session project"),
                    "source_relative_path" to strProp("Current relative file path inside project"),
                    "dest_relative_path" to strProp("New relative file path inside project"),
                    "overwrite" to boolProp("Whether to overwrite destination if it already exists (default false)")
                ),
                required = listOf("source_relative_path", "dest_relative_path")
            ),
            riskLevel = RiskLevel.LOW_RISK,
            isIdempotent = false,
            verificationStrategy = VerificationStrategy.FILE_EXISTS_AND_SIZE
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val srcRel = args.optString("source_relative_path", "")
            val dstRel = args.optString("dest_relative_path", "")
            val overwrite = args.optBoolean("overwrite", false)
            return runCatching {
                val project = projectRepo.resolveActiveOrNamedProject(args.optString("project_name").takeIf { it.isNotBlank() }, context.conversationId)
                val res = projectRepo.moveProjectFile(project, srcRel, dstRel, overwrite)
                val result = JSONObject()
                    .put("project_name", res.projectName)
                    .put("source_relative_path", res.sourceRel)
                    .put("dest_relative_path", res.destRel)
                    .put("dest_absolute_path", res.destAbs)
                    .put("size_bytes", res.sizeBytes)
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = true,
                    structuredJson = result,
                    summaryForUser = "Moved ${res.sourceRel} -> ${res.destRel} inside '$project'.",
                    summaryForModel = result.toString(),
                    targetPathOrScope = res.destAbs,
                    evidenceJson = JSONObject().put("dest", res.destAbs).put("size_bytes", res.sizeBytes)
                )
            }.getOrElse { err ->
                failOutput(context, "Move failed: ${err.message}", err.message ?: "Error", srcRel)
            }
        }
    },

    // 11. Delete File Inside Project
    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "project_delete_file",
            displayName = "Delete Project File",
            description = "Deletes a single file inside the coding project (creates a backup snapshot before deletion).",
            category = ToolCategory.CODING_PROJECT,
            inputSchema = codingSchema(
                mapOf(
                    "project_name" to strProp("Optional project name; defaults to active session project"),
                    "relative_path" to strProp("Relative file path inside project to delete")
                ),
                required = listOf("relative_path")
            ),
            riskLevel = RiskLevel.DESTRUCTIVE,
            isIdempotent = false,
            verificationStrategy = VerificationStrategy.FILE_ABSENT
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val relPath = args.optString("relative_path", "")
            return runCatching {
                val project = projectRepo.resolveActiveOrNamedProject(args.optString("project_name").takeIf { it.isNotBlank() }, context.conversationId)
                val (deletedAbs, sizeBefore) = projectRepo.deleteProjectFile(project, relPath)
                val result = JSONObject()
                    .put("project_name", project)
                    .put("deleted_relative_path", relPath)
                    .put("deleted_absolute_path", deletedAbs)
                    .put("size_before", sizeBefore)
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = true,
                    structuredJson = result,
                    summaryForUser = "Deleted file '$relPath' from project '$project'.",
                    summaryForModel = result.toString(),
                    targetPathOrScope = deletedAbs,
                    evidenceJson = JSONObject().put("deleted", true)
                )
            }.getOrElse { err ->
                failOutput(context, "Delete file failed: ${err.message}", err.message ?: "Error", relPath)
            }
        }
    },

    // 12. Create Folder(s) Inside Project
    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "project_create_dir",
            displayName = "Create Project Folder",
            description = "Creates one or multiple directories (including nested parent folders) inside the coding project. Prefer passing `relative_dirs` as an array to create all folders in a single call.",
            category = ToolCategory.CODING_PROJECT,
            inputSchema = codingSchema(
                mapOf(
                    "project_name" to strProp("Optional project name; defaults to active session project"),
                    "relative_dir" to strProp("Single relative directory path to create inside project (e.g. 'src/components')"),
                    "relative_dirs" to arrStrProp("Optional list of multiple relative directory paths to create in one batch (e.g. ['src/data', 'src/ui', 'res/layout'])")
                ),
                required = emptyList()
            ),
            riskLevel = RiskLevel.LOW_RISK,
            isIdempotent = true,
            verificationStrategy = VerificationStrategy.FILE_EXISTS_AND_SIZE
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val dirs = linkedSetOf<String>()
            listOf("relative_dir", "relative_path", "dir", "path", "folder", "directory", "folder_path", "dir_path").forEach { key ->
                val rawVal = args.opt(key)
                when (rawVal) {
                    is String -> rawVal.trim().takeIf { it.isNotEmpty() }?.let { dirs.add(it) }
                    is JSONArray -> {
                        for (i in 0 until rawVal.length()) {
                            rawVal.optString(i, "").trim().takeIf { it.isNotEmpty() }?.let { dirs.add(it) }
                        }
                    }
                }
            }
            listOf("relative_dirs", "dirs", "paths", "folders", "directories", "relative_paths").forEach { key ->
                val arr = args.optJSONArray(key)
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        arr.optString(i, "").trim().takeIf { it.isNotEmpty() }?.let { dirs.add(it) }
                    }
                }
            }

            if (dirs.isEmpty()) {
                return ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = false,
                    structuredJson = JSONObject().put("error", "Missing required argument(s): relative_dir or relative_dirs"),
                    summaryForUser = "Missing required argument(s): relative_dir or relative_dirs",
                    summaryForModel = "Schema validation failed. Missing required argument 'relative_dir' (string) or 'relative_dirs' (array of strings). Example: {\"relative_dirs\": [\"src/ui\", \"res/layout\"]}.",
                    errorMessage = "Schema validation failed"
                )
            }

            return runCatching {
                val project = projectRepo.resolveActiveOrNamedProject(args.optString("project_name").takeIf { it.isNotBlank() }, context.conversationId)
                val createdInfos = dirs.map { relDir -> projectRepo.createProjectDir(project, relDir) }
                val createdArray = JSONArray()
                createdInfos.forEach { info -> createdArray.put(info.relativePath) }
                val primaryInfo = createdInfos.last()
                val result = JSONObject()
                    .put("project_name", project)
                    .put("relative_dir", primaryInfo.relativePath)
                    .put("created_dirs", createdArray)
                    .put("count", createdInfos.size)
                    .put("absolute_path", primaryInfo.absolutePath)
                val summary = if (createdInfos.size == 1) {
                    "Created directory '${primaryInfo.relativePath}' in '$project'."
                } else {
                    "Created ${createdInfos.size} directories in '$project': ${createdInfos.joinToString(", ") { it.relativePath }}."
                }
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = true,
                    structuredJson = result,
                    summaryForUser = summary,
                    summaryForModel = result.toString(),
                    targetPathOrScope = primaryInfo.absolutePath,
                    evidenceJson = JSONObject()
                        .put("created_dir", primaryInfo.absolutePath)
                        .put("created_count", createdInfos.size)
                )
            }.getOrElse { err ->
                failOutput(context, "Create folder failed: ${err.message}", err.message ?: "Error", dirs.firstOrNull().orEmpty())
            }
        }
    },

    // 13. Delete Folder Inside Project
    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "project_delete_dir",
            displayName = "Delete Project Folder",
            description = "Deletes a subfolder inside the coding project. Set `recursive=true` to delete non-empty folders.",
            category = ToolCategory.CODING_PROJECT,
            inputSchema = codingSchema(
                mapOf(
                    "project_name" to strProp("Optional project name; defaults to active session project"),
                    "relative_dir" to strProp("Relative folder path inside project to delete"),
                    "recursive" to boolProp("If true, recursively deletes non-empty folder contents (default false)")
                ),
                required = listOf("relative_dir")
            ),
            riskLevel = RiskLevel.DESTRUCTIVE,
            isIdempotent = false,
            verificationStrategy = VerificationStrategy.FILE_ABSENT
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val relDir = args.optString("relative_dir", "")
            val recursive = args.optBoolean("recursive", false)
            return runCatching {
                val project = projectRepo.resolveActiveOrNamedProject(args.optString("project_name").takeIf { it.isNotBlank() }, context.conversationId)
                val (deletedAbs, deletedFilesCount) = projectRepo.deleteProjectDir(project, relDir, recursive)
                val result = JSONObject()
                    .put("project_name", project)
                    .put("deleted_relative_dir", relDir)
                    .put("deleted_absolute_path", deletedAbs)
                    .put("deleted_files_count", deletedFilesCount)
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = true,
                    structuredJson = result,
                    summaryForUser = "Deleted directory '$relDir' from '$project' ($deletedFilesCount file(s)).",
                    summaryForModel = result.toString(),
                    targetPathOrScope = deletedAbs,
                    evidenceJson = JSONObject().put("deleted", true)
                )
            }.getOrElse { err ->
                failOutput(context, "Delete directory failed: ${err.message}", err.message ?: "Error", relDir)
            }
        }
    },

    // 14. Grep Search Across Project Files
    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "project_grep",
            displayName = "Search Inside Project Files",
            description = "Searches for text or a regular expression across all source/config files inside the coding project and returns matching file paths, line numbers, and snippets.",
            category = ToolCategory.CODING_PROJECT,
            inputSchema = codingSchema(
                mapOf(
                    "project_name" to strProp("Optional project name; defaults to active session project"),
                    "query" to strProp("Text or regex pattern to search for across project files"),
                    "is_regex" to boolProp("Treat query as a regular expression (default false)"),
                    "case_sensitive" to boolProp("Case-sensitive match (default false)"),
                    "file_glob" to strProp("Optional file filter glob (e.g. '*.kt', '*.py')"),
                    "max_matches" to intProp("Maximum total matching lines to return (default 80)")
                ),
                required = listOf("query")
            ),
            riskLevel = RiskLevel.READ_ONLY,
            verificationStrategy = VerificationStrategy.NONE_READ_ONLY
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val query = args.optString("query", "")
            return runCatching {
                val project = projectRepo.resolveActiveOrNamedProject(args.optString("project_name").takeIf { it.isNotBlank() }, context.conversationId)
                val isRegex = args.optBoolean("is_regex", false)
                val caseSensitive = args.optBoolean("case_sensitive", false)
                val fileGlob = args.optString("file_glob", "").takeIf { it.isNotBlank() }
                val maxMatches = args.optInt("max_matches", 80).coerceIn(1, 250)
                val matches = projectRepo.grepInProject(project, query, isRegex, caseSensitive, fileGlob, maxMatches)
                val arr = JSONArray()
                matches.forEach { m ->
                    arr.put(
                        JSONObject()
                            .put("relative_path", m.relativePath)
                            .put("line", m.lineNumber)
                            .put("snippet", SecurityGuards.wrapUntrustedContent(m.relativePath, m.lineSnippet, 300))
                    )
                }
                val result = JSONObject()
                    .put("project_name", project)
                    .put("query", query)
                    .put("match_count", matches.size)
                    .put("matches", arr)
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = true,
                    structuredJson = result,
                    summaryForUser = "Found ${matches.size} match(es) for '$query' across '$project'.",
                    summaryForModel = result.toString(),
                    targetPathOrScope = project
                )
            }.getOrElse { err ->
                failOutput(context, "Project search failed: ${err.message}", err.message ?: "Error", query)
            }
        }
    }
)
