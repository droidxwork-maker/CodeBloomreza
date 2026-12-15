package com.example.tool.impl

import com.example.appagent.AppAgentProjectManager
import com.example.appagent.model.BuildVariant
import com.example.appagent.model.JavaVersion
import com.example.appagent.toolchain.InstallOutcome
import com.example.tool.engine.AgentTool
import com.example.tool.engine.RiskLevel
import com.example.tool.engine.ToolCategory
import com.example.tool.engine.ToolExecutionContext
import com.example.tool.engine.ToolExecutionOutput
import com.example.tool.engine.ToolExecutionType
import com.example.tool.engine.ToolManifest
import com.example.tool.engine.VerificationStrategy
import org.json.JSONArray
import org.json.JSONObject

val APP_AGENT_ONLY_TOOL_IDS = setOf(
    "app_project_create_or_open",
    "app_update_config",
    "app_add_dependency",
    "app_remove_dependency",
    "app_list_dependencies",
    "app_manage_repositories",
    "app_browse_local_icons",
    "app_add_local_icon",
    "app_build_apk",
    "app_read_build_log",
    "app_install_apk"
)

val APP_AGENT_WEB_TOOL_IDS = setOf(
    "web_search",
    "extract_page_content",
    "search_within_page"
)

val APP_AGENT_ALLOWED_TOOL_IDS: Set<String> =
    APP_AGENT_ONLY_TOOL_IDS +
        CODING_STUDIO_ENTRY_TOOL_IDS +
        CODING_STUDIO_SCOPED_TOOL_IDS +
        setOf("terminal_exec") +
        APP_AGENT_WEB_TOOL_IDS

private fun appSchema(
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

private fun appStr(desc: String) = JSONObject().put("type", "string").put("description", desc)
private fun appInt(desc: String) = JSONObject().put("type", "integer").put("description", desc)
private fun appBool(desc: String) = JSONObject().put("type", "boolean").put("description", desc)

private fun appFail(context: ToolExecutionContext, userMsg: String, err: String): ToolExecutionOutput =
    ToolExecutionOutput(
        callId = context.executionId,
        executionId = context.executionId,
        success = false,
        structuredJson = JSONObject().put("error", err),
        summaryForUser = userMsg,
        summaryForModel = err,
        errorMessage = err
    )

fun buildAppAgentTools(projectManager: AppAgentProjectManager): List<AgentTool> = listOf(

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "app_project_create_or_open",
            displayName = "Create / Open Android App Project",
            description = "Creates a new Java + XML Android application project from the java_empty template (or opens an existing one), sets packageName/appName/minSdk/targetSdk/javaVersion/variant, and sets it as the active App Agent & terminal workspace.",
            category = ToolCategory.APP_AGENT,
            executionType = ToolExecutionType.LOCAL_NATIVE,
            inputSchema = appSchema(
                mapOf(
                    "project_name" to appStr("Folder/project name (e.g., 'EpsilonCalc')."),
                    "package_name" to appStr("Optional Java package / applicationId (e.g., 'com.example.epsiloncalc')."),
                    "app_name" to appStr("Optional display name in strings.xml (e.g., 'Epsilon Calculator')."),
                    "min_sdk" to appInt("Optional minSdk (21..36, default 24)."),
                    "target_sdk" to appInt("Optional targetSdk (24..36, default 34)."),
                    "java_version" to appStr("Optional Java version: JAVA_8, JAVA_11, or JAVA_17 (default JAVA_17)."),
                    "variant" to appStr("Optional build variant: DEBUG or RELEASE (default DEBUG).")
                ),
                required = listOf("project_name")
            ),
            riskLevel = RiskLevel.LOW_RISK,
            verificationStrategy = VerificationStrategy.STATE_PERSISTED
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            val name = args.optString("project_name").trim()
            if (name.isEmpty()) return appFail(context, "Project name required", "project_name cannot be empty")
            return runCatching {
                val effTarget = args.optInt("target_sdk", 34).coerceIn(24, 36)
                val effMin = args.optInt("min_sdk", 24).coerceIn(21, effTarget)
                val (summary, isNew) = projectManager.createOrOpenProject(
                    projectName = name,
                    packageName = args.optString("package_name").takeIf { it.isNotBlank() },
                    appName = args.optString("app_name").takeIf { it.isNotBlank() },
                    defaultMinSdk = effMin,
                    defaultTargetSdk = effTarget,
                    defaultJavaVersion = JavaVersion.fromString(args.optString("java_version", "JAVA_17")),
                    defaultVariant = BuildVariant.fromString(args.optString("variant", "DEBUG")),
                    sessionKey = context.conversationId.ifBlank { AppAgentProjectManager.DEFAULT_SESSION }
                )
                val cfg = summary.config
                val out = JSONObject()
                    .put("created_new", isNew)
                    .put("project_name", summary.projectName)
                    .put("root_path", summary.rootDir.absolutePath)
                    .put("package_name", cfg.packageName)
                    .put("app_name", cfg.appName)
                    .put("min_sdk", cfg.minSdk)
                    .put("target_sdk", cfg.targetSdk)
                    .put("java_version", cfg.javaVersion.name)
                    .put("variant", cfg.variant.name)
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = true,
                    structuredJson = out,
                    summaryForUser = "${if (isNew) "Created" else "Opened"} Android app '${summary.projectName}' (${cfg.packageName})",
                    summaryForModel = out.toString(),
                    targetPathOrScope = summary.rootDir.absolutePath
                )
            }.getOrElse { e -> appFail(context, "Failed to open project: ${e.message}", e.message ?: "Error") }
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "app_update_config",
            displayName = "Update App Config",
            description = "Updates Android app project settings (packageName, appName, minSdk, targetSdk, javaVersion, variant DEBUG/RELEASE, versionCode, versionName, viewBindingEnabled, useLegacyPackaging, minifyEnabled).",
            category = ToolCategory.APP_AGENT,
            executionType = ToolExecutionType.LOCAL_NATIVE,
            inputSchema = appSchema(
                mapOf(
                    "project_name" to appStr("Optional project name (defaults to active project)."),
                    "package_name" to appStr("New packageName (renames Java package and manifest)."),
                    "app_name" to appStr("New app_name in strings.xml."),
                    "min_sdk" to appInt("Minimum SDK (21..36)."),
                    "target_sdk" to appInt("Target SDK (24..36)."),
                    "java_version" to appStr("JAVA_8, JAVA_11, or JAVA_17."),
                    "variant" to appStr("DEBUG or RELEASE."),
                    "version_code" to appInt("Integer versionCode."),
                    "version_name" to appStr("Version name string (e.g. '1.0.1')."),
                    "view_binding_enabled" to appBool("Enable ViewBinding generation."),
                    "use_legacy_packaging" to appBool("Compress native .so libraries inside APK."),
                    "minify_enabled" to appBool("Enable R8 shrinking/optimization in RELEASE builds.")
                )
            ),
            riskLevel = RiskLevel.LOW_RISK,
            verificationStrategy = VerificationStrategy.STATE_PERSISTED
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            return runCatching {
                val updated = projectManager.updateConfig(
                    sessionKey = context.conversationId.ifBlank { AppAgentProjectManager.DEFAULT_SESSION },
                    explicitProjectName = args.optString("project_name").takeIf { it.isNotBlank() },
                    packageName = args.optString("package_name").takeIf { it.isNotBlank() },
                    appName = args.optString("app_name").takeIf { it.isNotBlank() },
                    minSdk = if (args.has("min_sdk")) args.optInt("min_sdk") else null,
                    targetSdk = if (args.has("target_sdk")) args.optInt("target_sdk") else null,
                    javaVersion = args.optString("java_version").takeIf { it.isNotBlank() }?.let { JavaVersion.fromString(it) },
                    variant = args.optString("variant").takeIf { it.isNotBlank() }?.let { BuildVariant.fromString(it) },
                    versionCode = if (args.has("version_code")) args.optInt("version_code") else null,
                    versionName = args.optString("version_name").takeIf { it.isNotBlank() },
                    viewBindingEnabled = if (args.has("view_binding_enabled")) args.optBoolean("view_binding_enabled") else null,
                    useLegacyPackaging = if (args.has("use_legacy_packaging")) args.optBoolean("use_legacy_packaging") else null,
                    minifyEnabled = if (args.has("minify_enabled")) args.optBoolean("minify_enabled") else null
                )
                val cfg = updated.config
                val json = JSONObject()
                    .put("project_name", cfg.name)
                    .put("package_name", cfg.packageName)
                    .put("app_name", cfg.appName)
                    .put("min_sdk", cfg.minSdk)
                    .put("target_sdk", cfg.targetSdk)
                    .put("java_version", cfg.javaVersion.name)
                    .put("variant", cfg.variant.name)
                    .put("version_code", cfg.versionCode)
                    .put("version_name", cfg.versionName)
                    .put("view_binding_enabled", cfg.viewBindingEnabled)
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = true,
                    structuredJson = json,
                    summaryForUser = "Updated config for '${cfg.name}'",
                    summaryForModel = json.toString(),
                    targetPathOrScope = updated.rootDir.absolutePath
                )
            }.getOrElse { e -> appFail(context, "Config update failed: ${e.message}", e.message ?: "Error") }
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "app_add_dependency",
            displayName = "Add Maven Dependency",
            description = "Adds or updates a Maven/AAR/JAR dependency (Google Maven, Maven Central, JitPack) in the active Android app project (e.g., com.google.android.material:material:1.12.0 or androidx.appcompat:appcompat:1.7.0).",
            category = ToolCategory.APP_AGENT,
            executionType = ToolExecutionType.LOCAL_NATIVE,
            inputSchema = appSchema(
                mapOf(
                    "project_name" to appStr("Optional project name."),
                    "group_id" to appStr("Maven groupId (e.g., 'androidx.appcompat')."),
                    "artifact_id" to appStr("Maven artifactId (e.g., 'appcompat')."),
                    "version" to appStr("Maven version or range (e.g., '1.7.0')."),
                    "scope" to appStr("Optional scope: compile (default), runtime, or provided.")
                ),
                required = listOf("group_id", "artifact_id", "version")
            ),
            riskLevel = RiskLevel.LOW_RISK,
            verificationStrategy = VerificationStrategy.STATE_PERSISTED
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            return runCatching {
                val g = args.optString("group_id").trim()
                val a = args.optString("artifact_id").trim()
                val v = args.optString("version").trim()
                val scope = args.optString("scope", "compile").trim()
                val summary = projectManager.addDependency(
                    sessionKey = context.conversationId.ifBlank { AppAgentProjectManager.DEFAULT_SESSION },
                    explicitProjectName = args.optString("project_name").takeIf { it.isNotBlank() },
                    groupId = g,
                    artifactId = a,
                    version = v,
                    scope = scope
                )
                val out = JSONObject()
                    .put("added", "$g:$a:$v")
                    .put("total_dependencies", summary.config.dependencies.size)
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = true,
                    structuredJson = out,
                    summaryForUser = "Added dependency $g:$a:$v",
                    summaryForModel = out.toString()
                )
            }.getOrElse { e -> appFail(context, "Add dependency failed: ${e.message}", e.message ?: "Error") }
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "app_remove_dependency",
            displayName = "Remove Maven Dependency",
            description = "Removes a Maven dependency by group_id and artifact_id from the active Android app project.",
            category = ToolCategory.APP_AGENT,
            executionType = ToolExecutionType.LOCAL_NATIVE,
            inputSchema = appSchema(
                mapOf(
                    "project_name" to appStr("Optional project name."),
                    "group_id" to appStr("Maven groupId."),
                    "artifact_id" to appStr("Maven artifactId.")
                ),
                required = listOf("group_id", "artifact_id")
            ),
            riskLevel = RiskLevel.LOW_RISK,
            verificationStrategy = VerificationStrategy.STATE_PERSISTED
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            return runCatching {
                val g = args.optString("group_id").trim()
                val a = args.optString("artifact_id").trim()
                val summary = projectManager.removeDependency(
                    sessionKey = context.conversationId.ifBlank { AppAgentProjectManager.DEFAULT_SESSION },
                    explicitProjectName = args.optString("project_name").takeIf { it.isNotBlank() },
                    groupId = g,
                    artifactId = a
                )
                val out = JSONObject()
                    .put("removed", "$g:$a")
                    .put("total_dependencies", summary.config.dependencies.size)
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = true,
                    structuredJson = out,
                    summaryForUser = "Removed dependency $g:$a",
                    summaryForModel = out.toString()
                )
            }.getOrElse { e -> appFail(context, "Remove dependency failed: ${e.message}", e.message ?: "Error") }
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "app_list_dependencies",
            displayName = "List App Dependencies",
            description = "Lists all Maven/AAR/JAR dependencies configured in the active Android app project.",
            category = ToolCategory.APP_AGENT,
            executionType = ToolExecutionType.LOCAL_NATIVE,
            inputSchema = appSchema(mapOf("project_name" to appStr("Optional project name."))),
            riskLevel = RiskLevel.READ_ONLY,
            verificationStrategy = VerificationStrategy.NONE_READ_ONLY
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            return runCatching {
                val deps = projectManager.listDependencies(
                    sessionKey = context.conversationId.ifBlank { AppAgentProjectManager.DEFAULT_SESSION },
                    explicitProjectName = args.optString("project_name").takeIf { it.isNotBlank() }
                )
                val arr = JSONArray()
                deps.forEach { d ->
                    arr.put(
                        JSONObject()
                            .put("group_id", d.groupId)
                            .put("artifact_id", d.artifactId)
                            .put("version", d.version)
                            .put("scope", d.scope)
                    )
                }
                val out = JSONObject().put("count", deps.size).put("dependencies", arr)
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = true,
                    structuredJson = out,
                    summaryForUser = "${deps.size} dependencies configured",
                    summaryForModel = out.toString()
                )
            }.getOrElse { e -> appFail(context, "List dependencies failed: ${e.message}", e.message ?: "Error") }
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "app_build_apk",
            displayName = "Build Android APK",
            description = "Runs the full on-device Android build pipeline (Dependency Resolver, ManifestMergerV2, StyleThemeMerger, ResourceQualifierMerger, AAPT2 compile & link, LibraryRGeneratorV3, ViewBinding, ECJ Java 8-17, D8/R8 + Desugar, ApkPackager, zipalign, V1/V2/V3 ApkSigner, ApkVerifier) and saves .ide/last-build.log.",
            category = ToolCategory.APP_AGENT,
            executionType = ToolExecutionType.LOCAL_NATIVE,
            inputSchema = appSchema(
                mapOf(
                    "project_name" to appStr("Optional project name."),
                    "variant" to appStr("Optional override: DEBUG or RELEASE.")
                )
            ),
            riskLevel = RiskLevel.LOW_RISK,
            networkRequirement = true,
            timeoutMs = 180_000L,
            maxRetries = 1,
            isIdempotent = false,
            verificationStrategy = VerificationStrategy.FILE_EXISTS_AND_SIZE
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            return runCatching {
                val variant = args.optString("variant").takeIf { it.isNotBlank() }?.let { BuildVariant.fromString(it) }
                val res = projectManager.buildApk(
                    sessionKey = context.conversationId.ifBlank { AppAgentProjectManager.DEFAULT_SESSION },
                    explicitProjectName = args.optString("project_name").takeIf { it.isNotBlank() },
                    variantOverride = variant
                )
                val probsArr = JSONArray()
                res.problems.take(25).forEach { p ->
                    probsArr.put(
                        JSONObject()
                            .put("severity", p.severity.name)
                            .put("category", p.category)
                            .put("message", p.message)
                            .put("file", p.filePath ?: "")
                            .put("line", p.line ?: -1)
                            .put("suggestion", p.suggestion ?: "")
                    )
                }
                val json = JSONObject()
                    .put("success", res.success)
                    .put("variant", res.variant.name)
                    .put("apk_path", res.apkFile?.absolutePath ?: "")
                    .put("apk_size_bytes", res.apkSizeBytes)
                    .put("duration_ms", res.durationMs)
                    .put("failed_phase", res.error?.phase?.name ?: "")
                    .put("error_message", res.error?.message ?: "")
                    .put("problems", probsArr)
                    .put("diagnostics_summary", res.diagnosticsSummary)
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = res.success,
                    structuredJson = json,
                    summaryForUser = if (res.success) {
                        "APK built (${res.variant.displayName}, ${res.apkSizeBytes / 1024} KB in ${res.durationMs}ms)"
                    } else {
                        "Build failed at ${res.error?.phase?.title ?: "unknown"}: ${res.error?.message ?: ""}"
                    },
                    summaryForModel = json.toString(),
                    targetPathOrScope = res.apkFile?.absolutePath ?: "",
                    errorMessage = if (res.success) null else res.error?.message
                )
            }.getOrElse { e -> appFail(context, "APK build error: ${e.message}", e.message ?: "Error") }
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "app_read_build_log",
            displayName = "Read Build Log",
            description = "Reads the persisted .ide/last-build.log with pagination and optional errors-only filter for diagnosing build errors.",
            category = ToolCategory.APP_AGENT,
            executionType = ToolExecutionType.LOCAL_NATIVE,
            inputSchema = appSchema(
                mapOf(
                    "project_name" to appStr("Optional project name."),
                    "offset_lines" to appInt("0-based starting line index (default 0)."),
                    "limit_lines" to appInt("Maximum lines to return (default 150)."),
                    "only_errors" to appBool("If true, returns only error/exception lines.")
                )
            ),
            riskLevel = RiskLevel.READ_ONLY,
            verificationStrategy = VerificationStrategy.NONE_READ_ONLY
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            return runCatching {
                val offset = args.optInt("offset_lines", 0).coerceAtLeast(0)
                val limit = args.optInt("limit_lines", 150).coerceIn(1, 500)
                val onlyErrors = args.optBoolean("only_errors", false)
                val (slice, total, nextOffset) = projectManager.readBuildLog(
                    sessionKey = context.conversationId.ifBlank { AppAgentProjectManager.DEFAULT_SESSION },
                    explicitProjectName = args.optString("project_name").takeIf { it.isNotBlank() },
                    offsetLines = offset,
                    limitLines = limit,
                    onlyErrors = onlyErrors
                )
                val json = JSONObject()
                    .put("total_lines", total)
                    .put("offset", offset)
                    .put("next_offset", nextOffset)
                    .put("only_errors", onlyErrors)
                    .put("log", slice)
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = true,
                    structuredJson = json,
                    summaryForUser = "Read build log lines $offset..$nextOffset of $total",
                    summaryForModel = json.toString()
                )
            }.getOrElse { e -> appFail(context, "Failed to read build log: ${e.message}", e.message ?: "Error") }
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "app_install_apk",
            displayName = "Install Built APK",
            description = "Stages the built APK and triggers Android PackageInstaller / FileProvider installation flow on the device.",
            category = ToolCategory.APP_AGENT,
            executionType = ToolExecutionType.LOCAL_NATIVE,
            inputSchema = appSchema(
                mapOf(
                    "project_name" to appStr("Optional project name."),
                    "apk_path" to appStr("Optional explicit APK file path.")
                )
            ),
            riskLevel = RiskLevel.MEDIUM_RISK,
            isIdempotent = false,
            verificationStrategy = VerificationStrategy.STATE_PERSISTED
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            return runCatching {
                val outcome = projectManager.installApk(
                    sessionKey = context.conversationId.ifBlank { AppAgentProjectManager.DEFAULT_SESSION },
                    explicitProjectName = args.optString("project_name").takeIf { it.isNotBlank() },
                    apkPathOverride = args.optString("apk_path").takeIf { it.isNotBlank() }
                )
                val (ok, msg, pkg) = when (outcome) {
                    is InstallOutcome.Installed -> Triple(true, "Installed ${outcome.packageName}", outcome.packageName)
                    is InstallOutcome.LaunchedSystemInstaller -> Triple(true, outcome.note, "")
                    is InstallOutcome.NeedsUserConfirmation -> Triple(true, outcome.message, "")
                    is InstallOutcome.Failed -> Triple(false, outcome.message, "")
                }
                val json = JSONObject().put("installed", ok).put("message", msg).put("package_name", pkg)
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = ok,
                    structuredJson = json,
                    summaryForUser = msg,
                    summaryForModel = json.toString(),
                    errorMessage = if (ok) null else msg
                )
            }.getOrElse { e -> appFail(context, "APK install error: ${e.message}", e.message ?: "Error") }
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "app_manage_repositories",
            displayName = "Manage Maven Repositories",
            description = "Lists, adds, updates, enables/disables, reorders, removes (including default Google/Central/JitPack), or resets the Maven repositories used to resolve and download dependencies for the active Android app project.",
            category = ToolCategory.APP_AGENT,
            executionType = ToolExecutionType.LOCAL_NATIVE,
            inputSchema = appSchema(
                mapOf(
                    "action" to appStr("One of: list, add, update, remove, enable, disable, move_up, move_down, reset_defaults."),
                    "project_name" to appStr("Optional project name (defaults to active project)."),
                    "repo_id" to appStr("Repository ID (e.g., 'google', 'central', 'jitpack', or custom id). Required for update/remove/enable/disable/move_up/move_down unless url matches."),
                    "name" to appStr("Human-readable repository name (for add/update)."),
                    "url" to appStr("Maven base URL starting with http:// or https:// (for add/update, e.g., 'https://maven.aliyun.com/repository/google')."),
                    "priority" to appInt("Sort priority integer (smaller runs earlier, e.g., 5, 10, 20, 50)."),
                    "enabled" to appBool("Whether the repository is active (for add/update).")
                ),
                required = listOf("action")
            ),
            riskLevel = RiskLevel.LOW_RISK,
            verificationStrategy = VerificationStrategy.STATE_PERSISTED
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            return runCatching {
                val action = args.optString("action", "list").trim().ifBlank { "list" }
                val res = projectManager.manageRepositories(
                    sessionKey = context.conversationId.ifBlank { AppAgentProjectManager.DEFAULT_SESSION },
                    explicitProjectName = args.optString("project_name").takeIf { it.isNotBlank() },
                    action = action,
                    repoId = args.optString("repo_id").takeIf { it.isNotBlank() },
                    name = args.optString("name").takeIf { it.isNotBlank() },
                    url = args.optString("url").takeIf { it.isNotBlank() },
                    priority = if (args.has("priority")) args.optInt("priority") else null,
                    enabled = if (args.has("enabled")) args.optBoolean("enabled") else null
                )
                val repos = res.summary.config.repositories.sortedBy { it.priority }
                val reposArr = JSONArray().apply {
                    repos.forEach { r ->
                        put(
                            JSONObject()
                                .put("id", r.id)
                                .put("name", r.name)
                                .put("url", r.normalizedBaseUrl())
                                .put("type", r.type.name)
                                .put("priority", r.priority)
                                .put("enabled", r.enabled)
                        )
                    }
                }
                val out = JSONObject()
                    .put("project_name", res.summary.projectName)
                    .put("action", action)
                    .put("changed", res.changed)
                    .put("message", res.message)
                    .put("total_count", repos.size)
                    .put("active_count", repos.count { it.enabled })
                    .put("repositories", reposArr)
                res.affectedRepo?.let { out.put("affected_repo", it.toJson()) }
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = true,
                    structuredJson = out,
                    summaryForUser = res.message,
                    summaryForModel = out.toString()
                )
            }.getOrElse { e -> appFail(context, "Repository action failed: ${e.message}", e.message ?: "Error") }
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "app_browse_local_icons",
            displayName = "Browse Local Drawable Icons",
            description = "Loads and searches the built-in local Android Vector Drawable repository (130+ ready-to-use vector icons across navigation, action, communication, media, commerce, charts, device, status, etc.) and returns exact drawable_name, @drawable/... and R.drawable.... references.",
            category = ToolCategory.APP_AGENT,
            executionType = ToolExecutionType.LOCAL_NATIVE,
            inputSchema = appSchema(
                mapOf(
                    "query" to appStr("Optional search keyword(s), e.g., 'settings', 'cart', 'arrow', 'battery', 'music'."),
                    "category" to appStr("Optional category filter (e.g., navigation, action, communication, social, media, files, commerce, charts, device, status, travel, coding, fitness, weather, education)."),
                    "offset" to appInt("0-based pagination offset (default 0)."),
                    "limit" to appInt("Maximum icons to return per call (1..150, default 40).")
                )
            ),
            riskLevel = RiskLevel.READ_ONLY,
            verificationStrategy = VerificationStrategy.NONE_READ_ONLY
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            return runCatching {
                val query = args.optString("query", "").trim()
                val category = args.optString("category", "").trim().takeIf { it.isNotEmpty() }
                val offset = args.optInt("offset", 0).coerceAtLeast(0)
                val limit = args.optInt("limit", 40).coerceIn(1, 150)

                val page = projectManager.browseLocalIcons(
                    query = query,
                    category = category,
                    offset = offset,
                    limit = limit
                )
                val catsObj = JSONObject()
                page.categories.forEach { (k, v) -> catsObj.put(k, v) }
                val iconsArr = JSONArray().apply {
                    page.icons.forEach { icon ->
                        put(
                            JSONObject()
                                .put("id", icon.id)
                                .put("drawable_name", icon.drawableName)
                                .put("title", icon.title)
                                .put("category", icon.category)
                                .put("tags", JSONArray(icon.tags))
                                .put("xml_reference", "@drawable/${icon.drawableName}")
                                .put("java_reference", "R.drawable.${icon.drawableName}")
                        )
                    }
                }
                val out = JSONObject()
                    .put("total_catalog_count", page.totalCatalogCount)
                    .put("total_matched_count", page.totalMatchedCount)
                    .put("offset", page.offset)
                    .put("limit", page.limit)
                    .put("has_more", page.hasMore)
                    .put("categories", catsObj)
                    .put("icons", iconsArr)
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = true,
                    structuredJson = out,
                    summaryForUser = "Found ${page.totalMatchedCount} local icon(s) (showing ${page.icons.size})",
                    summaryForModel = out.toString()
                )
            }.getOrElse { e -> appFail(context, "Browse local icons failed: ${e.message}", e.message ?: "Error") }
        }
    },

    object : AgentTool {
        override val manifest = ToolManifest(
            toolId = "app_add_local_icon",
            displayName = "Add Local Drawable Icon to Project",
            description = "Copies one or more selected vector icons from the built-in local icon repository into the active project's app/src/main/res/drawable/ folder (with optional custom drawable target_name and #RRGGBB/#AARRGGBB tint_color), and returns the exact drawable_name, @drawable/<name>, and R.drawable.<name> so you can reference it directly in XML and Java.",
            category = ToolCategory.APP_AGENT,
            executionType = ToolExecutionType.LOCAL_NATIVE,
            inputSchema = appSchema(
                mapOf(
                    "project_name" to appStr("Optional project name (defaults to active project)."),
                    "icon_id" to appStr("Single icon id or drawable name from app_browse_local_icons (e.g., 'ic_settings' or 'settings')."),
                    "target_name" to appStr("Optional custom drawable resource filename without .xml (e.g., 'ic_nav_home')."),
                    "tint_color" to appStr("Optional hex fill color applied to vector paths (e.g., '#FFFFFF', '#FF6200EE')."),
                    "overwrite" to appBool("Whether to overwrite an existing drawable file (default true)."),
                    "icons" to JSONObject()
                        .put("type", "array")
                        .put(
                            "description",
                            "Optional batch list of icons to add at once. Items can be strings (icon_id) or objects {icon_id, target_name, tint_color}."
                        )
                        .put("items", JSONObject().put("type", "string"))
                )
            ),
            riskLevel = RiskLevel.LOW_RISK,
            verificationStrategy = VerificationStrategy.FILE_EXISTS_AND_SIZE
        )

        override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
            return runCatching {
                val defaultTint = args.optString("tint_color").takeIf { it.isNotBlank() }
                val singleTargetName = args.optString("target_name").takeIf { it.isNotBlank() }
                val overwrite = args.optBoolean("overwrite", true)

                val requests = mutableListOf<Triple<String, String?, String?>>()
                val singleId = args.optString("icon_id").trim()
                    .ifEmpty { args.optString("icon_name").trim() }
                if (singleId.isNotEmpty()) {
                    requests.add(Triple(singleId, singleTargetName, defaultTint))
                }

                val iconsArr = args.optJSONArray("icons")
                if (iconsArr != null) {
                    for (i in 0 until iconsArr.length()) {
                        when (val item = iconsArr.opt(i)) {
                            is String -> {
                                val clean = item.trim()
                                if (clean.isNotEmpty()) requests.add(Triple(clean, null, defaultTint))
                            }
                            is JSONObject -> {
                                val id = item.optString("icon_id").ifBlank { item.optString("id") }
                                    .ifBlank { item.optString("icon_name") }.trim()
                                val target = item.optString("target_name").takeIf { it.isNotBlank() }
                                val tint = item.optString("tint_color").takeIf { it.isNotBlank() } ?: defaultTint
                                if (id.isNotEmpty()) requests.add(Triple(id, target, tint))
                            }
                        }
                    }
                } else if (args.has("icons") && requests.isEmpty()) {
                    args.optString("icons").split(',', ';', '\n')
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .forEach { requests.add(Triple(it, null, defaultTint)) }
                }

                val (summary, addedList) = projectManager.addLocalIconsToProject(
                    sessionKey = context.conversationId.ifBlank { AppAgentProjectManager.DEFAULT_SESSION },
                    explicitProjectName = args.optString("project_name").takeIf { it.isNotBlank() },
                    iconRequests = requests,
                    overwrite = overwrite
                )

                val addedArr = JSONArray().apply {
                    addedList.forEach { item ->
                        put(
                            JSONObject()
                                .put("icon_id", item.iconId)
                                .put("title", item.title)
                                .put("category", item.category)
                                .put("drawable_name", item.drawableName)
                                .put("relative_path", item.relativePath)
                                .put("xml_reference", item.xmlReference)
                                .put("java_reference", item.javaReference)
                                .put("size_bytes", item.sizeBytes)
                                .put("overwritten", item.overwritten)
                                .put("tint_color", item.tintColor ?: "")
                        )
                    }
                }
                val out = JSONObject()
                    .put("project_name", summary.projectName)
                    .put("added_count", addedList.size)
                    .put("added_icons", addedArr)
                val namesPreview = addedList.joinToString(", ") { it.xmlReference }
                ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = true,
                    structuredJson = out,
                    summaryForUser = "Added ${addedList.size} drawable icon(s): $namesPreview",
                    summaryForModel = out.toString(),
                    targetPathOrScope = addedList.firstOrNull()?.absolutePath ?: summary.rootDir.absolutePath
                )
            }.getOrElse { e -> appFail(context, "Add local icon failed: ${e.message}", e.message ?: "Error") }
        }
    }
)
