package com.example.appagent

import android.content.Context
import android.content.Intent

import com.example.appagent.dependency.GraphCacheStore
import com.example.appagent.dependency.PackageRenamer
import com.example.appagent.dependency.Repository
import com.example.appagent.dependency.RepositoryManager
import com.example.appagent.dependency.StringsXmlEditor
import com.example.appagent.dependency.XmlDomHelper
import com.example.appagent.icons.AddedIconResult
import com.example.appagent.icons.LocalIconBrowsePage
import com.example.appagent.icons.LocalIconRepository
import com.example.file.CodingProjectRepository
import com.example.appagent.logger.AppAgentLogger
import com.example.appagent.model.AppProjectConfig
import com.example.appagent.model.AppProjectSummary
import com.example.appagent.model.BuildError
import com.example.appagent.model.BuildPhase
import com.example.appagent.model.BuildResult
import com.example.appagent.model.BuildStep
import com.example.appagent.model.BuildVariant
import com.example.appagent.model.DependencySpec
import com.example.appagent.model.JavaVersion
import com.example.appagent.model.LogEntry
import com.example.appagent.model.ProblemItem
import com.example.appagent.model.ProjectTemplate
import com.example.appagent.model.StepStatus
import com.example.appagent.toolchain.ApkInstallerV2
import com.example.appagent.toolchain.InstallOutcome
import com.example.appagent.toolchain.TemplateManager
import com.example.tool.impl.AgentTerminalEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class RepoManageResult(
    val summary: AppProjectSummary,
    val message: String,
    val changed: Boolean,
    val affectedRepo: Repository? = null
)

class AppAgentProjectManager(
    private val appContext: Context,
    private val codingProjectRepo: CodingProjectRepository,
    private val terminalEngine: AgentTerminalEngine
) {
    private val mutex = Mutex()
    private val templateManager = TemplateManager(appContext)
    private val apkInstaller = ApkInstallerV2(appContext)
    private val iconRepository = LocalIconRepository(appContext.assets)

    private val activeProjectsBySession = mutableMapOf<String, String>()
    private var currentBuildJob: Job? = null

    private val _activeProjectSummary = MutableStateFlow<AppProjectSummary?>(null)
    val activeProjectSummary: StateFlow<AppProjectSummary?> = _activeProjectSummary.asStateFlow()

    private val _buildState = MutableStateFlow(BuildForegroundState())
    val buildState: StateFlow<BuildForegroundState> = _buildState.asStateFlow()

    suspend fun listAppProjects(): List<AppProjectSummary> = withContext(Dispatchers.IO) {
        val root = codingProjectRepo.ensureProjectsRoot()
        root.listFiles()
            ?.filter { it.isDirectory && File(it, ".ide/project.json").exists() }
            ?.sortedByDescending { it.lastModified() }
            ?.mapNotNull { dir -> runCatching { loadSummary(dir) }.getOrNull() }
            .orEmpty()
    }

    suspend fun createOrOpenProject(
        projectName: String,
        packageName: String? = null,
        appName: String? = null,
        defaultMinSdk: Int = 24,
        defaultTargetSdk: Int = 34,
        defaultJavaVersion: JavaVersion = JavaVersion.JAVA_17,
        defaultVariant: BuildVariant = BuildVariant.DEBUG,
        sessionKey: String = DEFAULT_SESSION
    ): Pair<AppProjectSummary, Boolean> = mutex.withLock {
        withContext(Dispatchers.IO) {
            val cleanName = codingProjectRepo.sanitizeProjectName(projectName)
            val (_, isNew) = codingProjectRepo.createOrOpenProject(cleanName, createIfMissing = true, sessionKey = sessionKey)
            val projectDir = File(codingProjectRepo.ensureProjectsRoot(), cleanName)
            val ideDir = File(projectDir, ".ide").apply { mkdirs() }
            val cfgFile = File(ideDir, "project.json")

            val effectiveAppName = appName?.trim()?.takeIf { it.isNotEmpty() } ?: cleanName
            val effectivePkg = sanitizePackageName(packageName, cleanName)

            if (!cfgFile.exists()) {
                // Copy java_empty template if project has no AndroidManifest yet
                val manifest = File(projectDir, "app/src/main/AndroidManifest.xml")
                if (!manifest.exists()) {
                    val copied = runCatching {
                        templateManager.copyTemplate(
                            ProjectTemplate.JAVA_EMPTY.assetFolder,
                            projectDir,
                            mapOf(
                                "PKG_NAME" to effectivePkg,
                                "PACKAGE_NAME" to effectivePkg,
                                "APP_NAME" to effectiveAppName,
                                "MIN_SDK" to defaultMinSdk.toString(),
                                "TARGET_SDK" to defaultTargetSdk.toString()
                            )
                        )
                        true
                    }.getOrDefault(false)

                    if (!copied || !manifest.exists()) {
                        scaffoldFallbackAndroidProject(projectDir, effectivePkg, effectiveAppName, defaultMinSdk, defaultTargetSdk)
                    } else {
                        normalizeTemplatePackageAndStrings(projectDir, effectivePkg, effectiveAppName)
                    }
                }
                val config = AppProjectConfig(
                    name = cleanName,
                    packageName = effectivePkg,
                    appName = effectiveAppName,
                    minSdk = defaultMinSdk,
                    targetSdk = defaultTargetSdk,
                    compileSdk = defaultTargetSdk.coerceIn(33, 36),
                    javaVersion = defaultJavaVersion,
                    variant = defaultVariant
                )
                saveConfigFile(cfgFile, config)
            } else {
                // Ensure coding repo and terminal follow active project
                codingProjectRepo.setActiveProject(sessionKey, cleanName)
            }

            syncSessionWorkspace(sessionKey, cleanName, projectDir)
            val summary = loadSummary(projectDir)
            _activeProjectSummary.value = summary
            summary to isNew
        }
    }

    fun getActiveProjectName(sessionKey: String = DEFAULT_SESSION): String? {
        return activeProjectsBySession[sessionKey.ifBlank { DEFAULT_SESSION }]
            ?: codingProjectRepo.getActiveProject(sessionKey)
            ?: _activeProjectSummary.value?.projectName
    }

    suspend fun getActiveConfig(sessionKey: String = DEFAULT_SESSION, explicitProjectName: String? = null): AppProjectSummary {
        val name = explicitProjectName?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { codingProjectRepo.sanitizeProjectName(it) }
            ?: getActiveProjectName(sessionKey)
            ?: throw IllegalStateException("No active App Agent project. Call `app_project_create_or_open` first.")
        val projectDir = File(codingProjectRepo.ensureProjectsRoot(), name)
        if (!projectDir.exists() || !File(projectDir, ".ide/project.json").exists()) {
            throw IllegalStateException("App Agent project '$name' not found. Call `app_project_create_or_open` first.")
        }
        return loadSummary(projectDir).also { _activeProjectSummary.value = it }
    }

    suspend fun syncDefaultProjectToSession(sessionKey: String) = mutex.withLock {
        val cleanSession = sessionKey.trim()
        if (cleanSession.isEmpty() || cleanSession == DEFAULT_SESSION) return@withLock
        if (!activeProjectsBySession[cleanSession].isNullOrBlank()) return@withLock
        val candidate = activeProjectsBySession[DEFAULT_SESSION]
            ?: codingProjectRepo.getActiveProject(DEFAULT_SESSION)
            ?: _activeProjectSummary.value?.projectName
            ?: return@withLock
        withContext(Dispatchers.IO) {
            val projectDir = File(codingProjectRepo.ensureProjectsRoot(), candidate)
            if (projectDir.exists() && File(projectDir, ".ide/project.json").exists()) {
                syncSessionWorkspace(cleanSession, candidate, projectDir)
                _activeProjectSummary.value = loadSummary(projectDir)
            }
        }
    }

    suspend fun updateConfig(
        sessionKey: String = DEFAULT_SESSION,
        explicitProjectName: String? = null,
        packageName: String? = null,
        appName: String? = null,
        minSdk: Int? = null,
        targetSdk: Int? = null,
        javaVersion: JavaVersion? = null,
        variant: BuildVariant? = null,
        versionCode: Int? = null,
        versionName: String? = null,
        viewBindingEnabled: Boolean? = null,
        useLegacyPackaging: Boolean? = null,
        minifyEnabled: Boolean? = null
    ): AppProjectSummary = mutex.withLock {
        withContext(Dispatchers.IO) {
            val summary = getActiveConfig(sessionKey, explicitProjectName)
            codingProjectRepo.setActiveProject(sessionKey, summary.projectName)
            val oldCfg = summary.config
            val newPkg = packageName?.trim()?.takeIf { it.isNotEmpty() } ?: oldCfg.packageName
            val newAppName = appName?.trim()?.takeIf { it.isNotEmpty() } ?: oldCfg.appName

            if (newPkg != oldCfg.packageName) {
                PackageRenamer.renamePackageInDirectory(
                    File(summary.rootDir, "app/src/main/java"),
                    oldCfg.packageName,
                    newPkg
                )
                updateManifestPackage(File(summary.rootDir, "app/src/main/AndroidManifest.xml"), newPkg)
            }
            if (newAppName != oldCfg.appName) {
                StringsXmlEditor.updateAppName(File(summary.rootDir, "app/src/main/res/values/strings.xml"), newAppName)
            }

            val effTarget = (targetSdk ?: oldCfg.targetSdk).coerceIn(24, 36)
            val effMin = (minSdk ?: oldCfg.minSdk).coerceIn(21, effTarget)
            val updated = oldCfg.copy(
                packageName = newPkg,
                appName = newAppName,
                minSdk = effMin,
                targetSdk = effTarget,
                compileSdk = effTarget.coerceIn(33, 36),
                javaVersion = javaVersion ?: oldCfg.javaVersion,
                variant = variant ?: oldCfg.variant,
                versionCode = (versionCode ?: oldCfg.versionCode).coerceAtLeast(1),
                versionName = versionName?.takeIf { it.isNotBlank() } ?: oldCfg.versionName,
                viewBindingEnabled = viewBindingEnabled ?: oldCfg.viewBindingEnabled,
                useLegacyPackaging = useLegacyPackaging ?: oldCfg.useLegacyPackaging,
                minifyEnabled = minifyEnabled ?: oldCfg.minifyEnabled,
                updatedAtMs = System.currentTimeMillis()
            )
            saveConfigFile(File(summary.rootDir, ".ide/project.json"), updated)
            loadSummary(summary.rootDir).also { _activeProjectSummary.value = it }
        }
    }

    suspend fun addDependency(
        sessionKey: String = DEFAULT_SESSION,
        explicitProjectName: String? = null,
        groupId: String,
        artifactId: String,
        version: String,
        scope: String = "compile"
    ): AppProjectSummary = mutex.withLock {
        withContext(Dispatchers.IO) {
            val summary = getActiveConfig(sessionKey, explicitProjectName)
            codingProjectRepo.setActiveProject(sessionKey, summary.projectName)
            val cleanG = groupId.trim()
            val cleanA = artifactId.trim()
            val cleanV = version.trim()
            val cleanScope = scope.trim().lowercase().ifBlank { "compile" }
            val filtered = summary.config.dependencies.filterNot {
                it.groupId == cleanG && it.artifactId == cleanA
            }
            val updated = summary.config.copy(
                dependencies = filtered + DependencySpec(cleanG, cleanA, cleanV, cleanScope),
                updatedAtMs = System.currentTimeMillis()
            )
            saveConfigFile(File(summary.rootDir, ".ide/project.json"), updated)
            loadSummary(summary.rootDir).also { _activeProjectSummary.value = it }
        }
    }

    suspend fun removeDependency(
        sessionKey: String = DEFAULT_SESSION,
        explicitProjectName: String? = null,
        groupId: String,
        artifactId: String
    ): AppProjectSummary = mutex.withLock {
        withContext(Dispatchers.IO) {
            val summary = getActiveConfig(sessionKey, explicitProjectName)
            codingProjectRepo.setActiveProject(sessionKey, summary.projectName)
            val updated = summary.config.copy(
                dependencies = summary.config.dependencies.filterNot {
                    it.groupId == groupId.trim() && it.artifactId == artifactId.trim()
                },
                updatedAtMs = System.currentTimeMillis()
            )
            saveConfigFile(File(summary.rootDir, ".ide/project.json"), updated)
            loadSummary(summary.rootDir).also { _activeProjectSummary.value = it }
        }
    }

    suspend fun listDependencies(
        sessionKey: String = DEFAULT_SESSION,
        explicitProjectName: String? = null
    ): List<DependencySpec> = getActiveConfig(sessionKey, explicitProjectName).config.dependencies

    suspend fun listRepositories(
        sessionKey: String = DEFAULT_SESSION,
        explicitProjectName: String? = null
    ): List<Repository> = getActiveConfig(sessionKey, explicitProjectName).config.repositories

    suspend fun manageRepositories(
        sessionKey: String = DEFAULT_SESSION,
        explicitProjectName: String? = null,
        action: String,
        repoId: String? = null,
        name: String? = null,
        url: String? = null,
        priority: Int? = null,
        enabled: Boolean? = null
    ): RepoManageResult = mutex.withLock {
        withContext(Dispatchers.IO) {
            val summary = getActiveConfig(sessionKey, explicitProjectName)
            codingProjectRepo.setActiveProject(sessionKey, summary.projectName)
            val mgr = RepositoryManager.fromRepositories(summary.config.repositories)
            val normalizedAction = action.trim().lowercase()

            fun resolveTargetId(): String {
                val explicitId = repoId?.trim().orEmpty()
                if (explicitId.isNotEmpty()) return explicitId
                val cleanUrl = url?.trim()?.trimEnd('/').orEmpty()
                if (cleanUrl.isNotEmpty()) {
                    mgr.all().firstOrNull { it.normalizedBaseUrl().equals(cleanUrl, ignoreCase = true) }?.let {
                        return it.id
                    }
                }
                throw IllegalArgumentException("repo_id is required for action '$normalizedAction'.")
            }

            var changed = false
            var affected: Repository? = null
            val message: String

            when (normalizedAction) {
                "list" -> {
                    message = "Listed ${mgr.all().size} repository(s) (${mgr.active().size} active)."
                }
                "add" -> {
                    val cleanUrl = url?.trim()?.trimEnd('/')
                        ?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                        ?: throw IllegalArgumentException("A valid http:// or https:// repository url is required.")
                    val explicitId = repoId?.trim().orEmpty()
                    val created = if (explicitId.isNotEmpty()) {
                        val candidate = Repository(
                            id = explicitId,
                            name = name?.trim()?.takeIf { it.isNotEmpty() } ?: explicitId,
                            baseUrl = cleanUrl,
                            type = Repository.inferType(explicitId, cleanUrl),
                            priority = priority ?: 50,
                            enabled = enabled ?: true
                        )
                        if (!mgr.add(candidate)) {
                            throw IllegalArgumentException("Repository with id '$explicitId' or url '$cleanUrl' already exists.")
                        }
                        candidate
                    } else {
                        val added = mgr.addCustom(
                            name = name?.trim()?.takeIf { it.isNotEmpty() } ?: cleanUrl,
                            url = cleanUrl,
                            priority = priority ?: 50
                        ) ?: throw IllegalArgumentException("Repository '$cleanUrl' could not be added (duplicate URL or invalid scheme).")
                        if (enabled == false) {
                            mgr.setEnabled(added.id, false)
                            mgr.get(added.id) ?: added
                        } else {
                            added
                        }
                    }
                    affected = created
                    changed = true
                    message = "Added repository '${created.name}' (${created.id}: ${created.normalizedBaseUrl()})."
                }
                "update" -> {
                    val id = resolveTargetId()
                    val cleanUrl = url?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() }
                    if (cleanUrl != null && !cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://")) {
                        throw IllegalArgumentException("Repository url must start with http:// or https://.")
                    }
                    val updatedRepo = mgr.update(
                        id = id,
                        name = name,
                        url = cleanUrl,
                        priority = priority,
                        enabled = enabled
                    ) ?: throw IllegalArgumentException("Repository '$id' not found or invalid URL.")
                    affected = updatedRepo
                    changed = true
                    message = "Updated repository '${updatedRepo.name}' (${updatedRepo.id})."
                }
                "remove", "delete" -> {
                    val id = resolveTargetId()
                    val existing = mgr.get(id)
                    if (!mgr.remove(id)) {
                        throw IllegalArgumentException("Repository '$id' not found.")
                    }
                    affected = existing
                    changed = true
                    message = "Removed repository '${existing?.name ?: id}' ($id)."
                }
                "enable" -> {
                    val id = resolveTargetId()
                    if (!mgr.setEnabled(id, true)) {
                        throw IllegalArgumentException("Repository '$id' not found.")
                    }
                    affected = mgr.get(id)
                    changed = true
                    message = "Enabled repository '$id'."
                }
                "disable" -> {
                    val id = resolveTargetId()
                    if (!mgr.setEnabled(id, false)) {
                        throw IllegalArgumentException("Repository '$id' not found.")
                    }
                    affected = mgr.get(id)
                    changed = true
                    message = "Disabled repository '$id'."
                }
                "move_up" -> {
                    val id = resolveTargetId()
                    if (mgr.get(id) == null) throw IllegalArgumentException("Repository '$id' not found.")
                    changed = mgr.moveUp(id)
                    affected = mgr.get(id)
                    message = if (changed) "Moved repository '$id' higher in priority." else "Repository '$id' is already highest priority."
                }
                "move_down" -> {
                    val id = resolveTargetId()
                    if (mgr.get(id) == null) throw IllegalArgumentException("Repository '$id' not found.")
                    changed = mgr.moveDown(id)
                    affected = mgr.get(id)
                    message = if (changed) "Moved repository '$id' lower in priority." else "Repository '$id' is already lowest priority."
                }
                "reset_defaults" -> {
                    mgr.resetToDefaults()
                    changed = true
                    message = "Reset repositories to defaults (Google Maven, Maven Central, JitPack)."
                }
                else -> throw IllegalArgumentException(
                    "Unknown repository action '$action'. Use: list, add, update, remove, enable, disable, move_up, move_down, reset_defaults."
                )
            }

            val latestSummary = if (changed) {
                val updatedCfg = summary.config.copy(
                    repositories = mgr.all(),
                    updatedAtMs = System.currentTimeMillis()
                )
                saveConfigFile(File(summary.rootDir, ".ide/project.json"), updatedCfg)
                GraphCacheStore(File(summary.rootDir, ".ide/graph_cache")).clearAll()
                loadSummary(summary.rootDir).also { _activeProjectSummary.value = it }
            } else {
                summary
            }

            RepoManageResult(
                summary = latestSummary,
                message = message,
                changed = changed,
                affectedRepo = affected
            )
        }
    }

    suspend fun browseLocalIcons(
        query: String = "",
        category: String? = null,
        offset: Int = 0,
        limit: Int = 40
    ): LocalIconBrowsePage = withContext(Dispatchers.IO) {
        iconRepository.browse(query = query, category = category, offset = offset, limit = limit)
    }

    suspend fun addLocalIconsToProject(
        sessionKey: String = DEFAULT_SESSION,
        explicitProjectName: String? = null,
        iconRequests: List<Triple<String, String?, String?>>,
        overwrite: Boolean = true
    ): Pair<AppProjectSummary, List<AddedIconResult>> = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (iconRequests.isEmpty()) {
                throw IllegalArgumentException("At least one icon id/name is required.")
            }
            val summary = getActiveConfig(sessionKey, explicitProjectName)
            codingProjectRepo.setActiveProject(sessionKey, summary.projectName)
            val added = iconRepository.addIconsToProject(
                projectDir = summary.rootDir,
                iconRequests = iconRequests,
                overwrite = overwrite
            )
            summary to added
        }
    }

    suspend fun buildApk(
        sessionKey: String = DEFAULT_SESSION,
        explicitProjectName: String? = null,
        variantOverride: BuildVariant? = null
    ): BuildResult {
        val summary = getActiveConfig(sessionKey, explicitProjectName)
        codingProjectRepo.setActiveProject(sessionKey, summary.projectName)
        val effConfig = if (variantOverride != null) summary.config.copy(variant = variantOverride) else summary.config

        val env = BuildEnvironment.create(appContext, summary.rootDir, effConfig)
        val initialSteps = BuildPhase.entries
            .filter { it != BuildPhase.COMPLETED && it != BuildPhase.FAILED && it != BuildPhase.CANCELLED }
            .map { BuildStep(it, StepStatus.PENDING) }
        val stepMap = initialSteps.associateBy { it.phase }.toMutableMap()
        val liveLogs = mutableListOf<LogEntry>()
        val liveProblems = mutableListOf<ProblemItem>()

        _buildState.value = BuildForegroundState(
            isBuilding = true,
            projectName = summary.projectName,
            currentPhase = BuildPhase.PREFLIGHT,
            progressFraction = 0.05f,
            steps = initialSteps
        )

        val listener = object : BuildProgressListener {
            override fun onPhaseStarted(phase: BuildPhase, detail: String) {
                stepMap[phase] = BuildStep(phase, StepStatus.RUNNING, detail)
                val completedCount = stepMap.values.count { it.status == StepStatus.COMPLETED }
                val frac = ((completedCount + 0.3f) / stepMap.size.toFloat()).coerceIn(0.05f, 0.96f)
                _buildState.value = _buildState.value.copy(
                    currentPhase = phase,
                    progressFraction = frac,
                    steps = stepMap.values.toList()
                )
            }

            override fun onPhaseCompleted(phase: BuildPhase, durationMs: Long, detail: String) {
                stepMap[phase] = BuildStep(phase, StepStatus.COMPLETED, detail, durationMs)
                val completedCount = stepMap.values.count { it.status == StepStatus.COMPLETED }
                val frac = (completedCount.toFloat() / stepMap.size.toFloat()).coerceIn(0.1f, 0.99f)
                _buildState.value = _buildState.value.copy(
                    progressFraction = frac,
                    steps = stepMap.values.toList()
                )
            }

            override fun onLog(entry: LogEntry) {
                synchronized(liveLogs) {
                    liveLogs.add(entry)
                    if (liveLogs.size > 400) liveLogs.removeAt(0)
                    _buildState.value = _buildState.value.copy(logs = liveLogs.toList())
                }
            }

            override fun onProblem(problem: ProblemItem) {
                synchronized(liveProblems) {
                    liveProblems.add(problem)
                    _buildState.value = _buildState.value.copy(problems = liveProblems.toList())
                }
            }
        }

        val pipeline = BuildPipelineV2(appContext, env, listener)
        val result: BuildResult = withContext(Dispatchers.IO) {
            currentBuildJob = kotlin.coroutines.coroutineContext[Job]
            try {
                pipeline.execute()
            } catch (ce: CancellationException) {
                BuildResult(
                    success = false,
                    variant = effConfig.variant,
                    packageName = effConfig.packageName,
                    steps = stepMap.values.toList(),
                    problems = liveProblems.toList(),
                    fullLogText = ErrorConsoleV3.formatLog(liveLogs) + "\n[BUILD CANCELLED]",
                    error = BuildError(
                        BuildPhase.CANCELLED,
                        "Build cancelled by user."
                    )
                )
            } finally {
                currentBuildJob = null
            }
        }

        val logFile = File(summary.rootDir, ".ide/last-build.log")
        logFile.parentFile?.mkdirs()
        logFile.writeText(result.fullLogText, Charsets.UTF_8)

        val metaFile = File(summary.rootDir, ".ide/last-build.json")
        metaFile.writeText(
            JSONObject()
                .put("success", result.success)
                .put("variant", result.variant.name)
                .put("apkPath", result.apkFile?.absolutePath ?: "")
                .put("apkSizeBytes", result.apkSizeBytes)
                .put("timestampMs", System.currentTimeMillis())
                .toString(),
            Charsets.UTF_8
        )

        val terminalPhase = when {
            result.success -> BuildPhase.COMPLETED
            result.error?.phase == BuildPhase.CANCELLED -> BuildPhase.CANCELLED
            else -> BuildPhase.FAILED
        }
        _buildState.value = _buildState.value.copy(
            isBuilding = false,
            currentPhase = terminalPhase,
            progressFraction = if (result.success) 1f else _buildState.value.progressFraction,
            steps = result.steps,
            problems = result.problems,
            lastResult = result
        )
        _activeProjectSummary.value = loadSummary(summary.rootDir)
        return result
    }

    fun cancelBuild() {
        currentBuildJob?.cancel()
    }

    suspend fun readBuildLog(
        sessionKey: String = DEFAULT_SESSION,
        explicitProjectName: String? = null,
        offsetLines: Int = 0,
        limitLines: Int = 200,
        onlyErrors: Boolean = false
    ): Triple<String, Int, Int> = withContext(Dispatchers.IO) {
        val summary = getActiveConfig(sessionKey, explicitProjectName)
        val logFile = File(summary.rootDir, ".ide/last-build.log")
        if (!logFile.exists()) return@withContext Triple("(No build log recorded yet.)", 0, 0)
        val raw = logFile.readText(Charsets.UTF_8)
        ErrorConsoleV3.paginateLog(raw, offsetLines, limitLines, onlyErrors)
    }

    suspend fun installApk(
        sessionKey: String = DEFAULT_SESSION,
        explicitProjectName: String? = null,
        apkPathOverride: String? = null
    ): InstallOutcome = withContext(Dispatchers.IO) {
        val summary = getActiveConfig(sessionKey, explicitProjectName)
        val apkFile = when {
            !apkPathOverride.isNullOrBlank() -> File(apkPathOverride)
            !summary.lastBuildApkPath.isNullOrBlank() -> File(summary.lastBuildApkPath)
            else -> {
                val apkDir = File(summary.rootDir, "app/build/outputs/apk/${summary.config.variant.dirName}")
                val cfgApk = File(apkDir, "${summary.config.name}-${summary.config.variant.dirName}.apk")
                val folderApk = File(apkDir, "${summary.projectName}-${summary.config.variant.dirName}.apk")
                if (cfgApk.exists() || !folderApk.exists()) cfgApk else folderApk
            }
        }
        apkInstaller.installApk(apkFile, summary.config.packageName)
    }

    fun launchInstalledApp(packageName: String): Boolean {
        val intent = appContext.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            appContext.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private suspend fun syncSessionWorkspace(sessionKey: String, cleanName: String, projectDir: File) {
        val key = sessionKey.ifBlank { DEFAULT_SESSION }
        activeProjectsBySession[key] = cleanName
        codingProjectRepo.setActiveProject(key, cleanName)
        runCatching {
            terminalEngine.executeCommand("cd \"${projectDir.absolutePath}\"", sessionKey = key)
        }
    }

    private fun loadSummary(projectDir: File): AppProjectSummary {
        val cfg = loadConfigFile(File(projectDir, ".ide/project.json"), projectDir.name)
        val metaFile = File(projectDir, ".ide/last-build.json")
        var apkPath: String? = null
        var apkSize: Long? = null
        var success: Boolean? = null
        var ts: Long? = null
        if (metaFile.exists()) {
            runCatching {
                val obj = JSONObject(metaFile.readText(Charsets.UTF_8))
                apkPath = obj.optString("apkPath").takeIf { it.isNotBlank() && File(it).exists() }
                apkSize = obj.optLong("apkSizeBytes").takeIf { it > 0 }
                success = obj.optBoolean("success")
                ts = obj.optLong("timestampMs").takeIf { it > 0 }
            }
        }
        return AppProjectSummary(
            projectName = projectDir.name,
            rootDir = projectDir,
            config = cfg,
            lastBuildApkPath = apkPath,
            lastBuildApkSizeBytes = apkSize,
            lastBuildSuccess = success,
            lastBuildTimestampMs = ts
        )
    }

    private fun loadConfigFile(file: File, fallbackName: String): AppProjectConfig {
        if (!file.exists()) {
            return AppProjectConfig(
                name = fallbackName,
                packageName = sanitizePackageName(null, fallbackName),
                appName = fallbackName
            )
        }
        val obj = JSONObject(file.readText(Charsets.UTF_8))
        val deps = mutableListOf<DependencySpec>()
        val depsArr = obj.optJSONArray("dependencies") ?: JSONArray()
        for (i in 0 until depsArr.length()) {
            val d = depsArr.getJSONObject(i)
            deps.add(
                DependencySpec(
                    groupId = d.getString("groupId"),
                    artifactId = d.getString("artifactId"),
                    version = d.getString("version"),
                    scope = d.optString("scope", "compile")
                )
            )
        }
        val repos: List<Repository> = if (obj.has("repositories")) {
            val repoArr = obj.optJSONArray("repositories")
            if (repoArr == null) {
                Repository.DEFAULTS
            } else {
                val parsed = mutableListOf<Repository>()
                for (i in 0 until repoArr.length()) {
                    val elem = repoArr.opt(i)
                    when (elem) {
                        is JSONObject -> Repository.fromJson(elem, i)?.let { parsed.add(it) }
                        is String -> Repository.fromLegacyString(elem, i)?.let { parsed.add(it) }
                    }
                }
                parsed
            }
        } else {
            Repository.DEFAULTS
        }
        val targetSdkVal = obj.optInt("targetSdk", 34).coerceIn(24, 36)
        return AppProjectConfig(
            name = obj.optString("name", fallbackName),
            packageName = obj.optString("packageName", sanitizePackageName(null, fallbackName)),
            appName = obj.optString("appName", fallbackName),
            minSdk = obj.optInt("minSdk", 24).coerceIn(21, targetSdkVal),
            targetSdk = targetSdkVal,
            compileSdk = obj.optInt("compileSdk", targetSdkVal.coerceIn(33, 36)).coerceIn(33, 36),
            javaVersion = JavaVersion.fromString(obj.optString("javaVersion", "JAVA_17")),
            variant = BuildVariant.fromString(obj.optString("variant", "DEBUG")),
            versionCode = obj.optInt("versionCode", 1),
            versionName = obj.optString("versionName", "1.0.0"),
            viewBindingEnabled = obj.optBoolean("viewBindingEnabled", false),
            useLegacyPackaging = obj.optBoolean("useLegacyPackaging", false),
            minifyEnabled = obj.optBoolean("minifyEnabled", false),
            dependencies = deps,
            repositories = repos,
            createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis()),
            updatedAtMs = obj.optLong("updatedAtMs", System.currentTimeMillis())
        )
    }

    private fun saveConfigFile(file: File, cfg: AppProjectConfig) {
        file.parentFile?.mkdirs()
        val reposArr = JSONArray().apply {
            cfg.repositories.forEach { put(it.toJson()) }
        }
        val root = JSONObject()
            .put("name", cfg.name)
            .put("packageName", cfg.packageName)
            .put("appName", cfg.appName)
            .put("minSdk", cfg.minSdk)
            .put("targetSdk", cfg.targetSdk)
            .put("compileSdk", cfg.compileSdk)
            .put("javaVersion", cfg.javaVersion.name)
            .put("variant", cfg.variant.name)
            .put("versionCode", cfg.versionCode)
            .put("versionName", cfg.versionName)
            .put("viewBindingEnabled", cfg.viewBindingEnabled)
            .put("useLegacyPackaging", cfg.useLegacyPackaging)
            .put("minifyEnabled", cfg.minifyEnabled)
            .put("repositories", reposArr)
            .put("createdAtMs", cfg.createdAtMs)
            .put("updatedAtMs", cfg.updatedAtMs)
        val depsArr = JSONArray()
        cfg.dependencies.forEach { d ->
            depsArr.put(
                JSONObject()
                    .put("groupId", d.groupId)
                    .put("artifactId", d.artifactId)
                    .put("version", d.version)
                    .put("scope", d.scope)
            )
        }
        root.put("dependencies", depsArr)
        file.writeText(root.toString(2), Charsets.UTF_8)
    }

    private fun normalizeTemplatePackageAndStrings(projectDir: File, targetPkg: String, appName: String) {
        val manifestFile = File(projectDir, "app/src/main/AndroidManifest.xml")
        val javaRoot = File(projectDir, "app/src/main/java").apply { mkdirs() }
        val pkgDir = File(javaRoot, targetPkg.replace('.', '/')).apply { mkdirs() }
        javaRoot.listFiles { f -> f.isFile && f.extension.equals("java", true) }?.forEach { rootJava ->
            val dest = File(pkgDir, rootJava.name)
            if (!dest.exists()) {
                rootJava.copyTo(dest, overwrite = true)
            }
            rootJava.delete()
        }
        val oldPkg = if (manifestFile.exists()) {
            runCatching { XmlDomHelper.parse(manifestFile).documentElement.getAttribute("package") }.getOrDefault("")
        } else ""
        if (oldPkg.isNotBlank() && oldPkg != targetPkg) {
            PackageRenamer.renamePackageInDirectory(javaRoot, oldPkg, targetPkg)
            updateManifestPackage(manifestFile, targetPkg)
        }
        StringsXmlEditor.updateAppName(File(projectDir, "app/src/main/res/values/strings.xml"), appName)
    }

    private fun updateManifestPackage(manifestFile: File, pkg: String) {
        if (!manifestFile.exists()) return
        val doc = XmlDomHelper.parse(manifestFile)
        doc.documentElement.setAttribute("package", pkg)
        XmlDomHelper.write(doc, manifestFile)
    }

    private fun scaffoldFallbackAndroidProject(
        projectDir: File,
        packageName: String,
        appName: String,
        minSdk: Int,
        targetSdk: Int
    ) {
        val javaDir = File(projectDir, "app/src/main/java/${packageName.replace('.', '/')}").apply { mkdirs() }
        val resValues = File(projectDir, "app/src/main/res/values").apply { mkdirs() }
        val resLayout = File(projectDir, "app/src/main/res/layout").apply { mkdirs() }

        File(projectDir, "app/src/main/AndroidManifest.xml").writeText(
            """<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="$packageName">
    <uses-sdk android:minSdkVersion="$minSdk" android:targetSdkVersion="$targetSdk" />
    <application
        android:allowBackup="true"
        android:label="@string/app_name"
        android:theme="@android:style/Theme.DeviceDefault.Light.NoActionBar">
        <activity
            android:name=".MainActivity"
            android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
    </application>
</manifest>
""",
            Charsets.UTF_8
        )

        StringsXmlEditor.updateAppName(File(resValues, "strings.xml"), appName)

        File(resLayout, "activity_main.xml").writeText(
            """<?xml version="1.0" encoding="utf-8"?>
<LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
    android:layout_width="match_parent"
    android:layout_height="match_parent"
    android:gravity="center"
    android:orientation="vertical"
    android:padding="24dp">

    <TextView
        android:id="@+id/titleText"
        android:layout_width="wrap_content"
        android:layout_height="wrap_content"
        android:text="@string/app_name"
        android:textSize="22sp"
        android:textStyle="bold" />
</LinearLayout>
""",
            Charsets.UTF_8
        )

        File(javaDir, "MainActivity.java").writeText(
            """package $packageName;

import android.app.Activity;
import android.os.Bundle;

public class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
    }
}
""",
            Charsets.UTF_8
        )
    }

    private fun sanitizePackageName(explicit: String?, projectName: String): String {
        val candidate = explicit?.trim().orEmpty()
        val pkgRegex = Regex("""^[a-zA-Z_][a-zA-Z0-9_]*(\.[a-zA-Z_][a-zA-Z0-9_]*)+$""")
        if (pkgRegex.matches(candidate)) return candidate
        val cleanSuffix = projectName.lowercase()
            .replace(Regex("[^a-z0-9]"), "")
            .let { if (it.isEmpty() || it[0].isDigit()) "app$it" else it }
            .take(24)
        return "com.appagent.$cleanSuffix"
    }

    companion object {
        const val DEFAULT_SESSION = "app_agent_default"
    }
}
