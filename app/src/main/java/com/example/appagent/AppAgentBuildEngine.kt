package com.example.appagent

import android.content.Context
import com.example.appagent.dependency.AarExtractor
import com.example.appagent.dependency.ArtifactDownloader
import com.example.appagent.dependency.ArtifactType
import com.example.appagent.dependency.AssetsMerger
import com.example.appagent.dependency.CacheLayout
import com.example.appagent.dependency.CachedGraphResolver
import com.example.appagent.dependency.DependencyCache
import com.example.appagent.dependency.DependencyRequest
import com.example.appagent.dependency.Exclusion
import com.example.appagent.dependency.ExtractedAar
import com.example.appagent.dependency.GraphCacheStore
import com.example.appagent.dependency.GraphResolver
import com.example.appagent.dependency.HttpFetcherResilient
import com.example.appagent.dependency.LibraryRGeneratorV3
import com.example.appagent.dependency.ManifestMergerV2
import com.example.appagent.dependency.ModuleCacheManager
import com.example.appagent.dependency.NativeLibsPacker
import com.example.appagent.dependency.PomParser
import com.example.appagent.dependency.ProguardRulesIntegrator
import com.example.appagent.dependency.RepositoryManager
import com.example.appagent.dependency.ResourceQualifierMerger
import com.example.appagent.dependency.Scope
import com.example.appagent.dependency.VerificationMetadata
import com.example.appagent.dependency.ViewBindingGenerator
import com.example.appagent.logger.AppAgentLogger
import com.example.appagent.model.AppProjectConfig
import com.example.appagent.model.BuildError
import com.example.appagent.model.BuildPhase
import com.example.appagent.model.BuildResult
import com.example.appagent.model.BuildStep
import com.example.appagent.model.BuildVariant
import com.example.appagent.model.LogEntry
import com.example.appagent.model.LogLevel
import com.example.appagent.model.ProblemItem
import com.example.appagent.model.ProblemSeverity
import com.example.appagent.model.StepStatus
import com.example.appagent.toolchain.Aapt2ErrorParser
import com.example.appagent.toolchain.Aapt2Wrapper
import com.example.appagent.toolchain.ApkPackager
import com.example.appagent.toolchain.ApkSigner
import com.example.appagent.toolchain.ApkVerifier
import com.example.appagent.toolchain.D8CompilerV2
import com.example.appagent.toolchain.DynamicRuleGenerator
import com.example.appagent.toolchain.EcjCompiler
import com.example.appagent.toolchain.ReleaseKeystoreManager
import com.example.appagent.toolchain.ToolchainManager
import com.example.appagent.toolchain.ZipalignWrapper
import com.example.appagent.dependency.DependencyLock
import com.example.appagent.model.BuildErrorCategory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class BuildForegroundState(
    val isBuilding: Boolean = false,
    val projectName: String = "",
    val currentPhase: BuildPhase = BuildPhase.PREFLIGHT,
    val progressFraction: Float = 0f,
    val steps: List<BuildStep> = emptyList(),
    val logs: List<LogEntry> = emptyList(),
    val problems: List<ProblemItem> = emptyList(),
    val lastResult: BuildResult? = null
)

interface BuildProgressListener {
    fun onPhaseStarted(phase: BuildPhase, detail: String)
    fun onPhaseCompleted(phase: BuildPhase, durationMs: Long, detail: String)
    fun onLog(entry: LogEntry)
    fun onProblem(problem: ProblemItem)
}

class BuildEnvironment(
    val context: Context,
    val projectDir: File,
    val config: AppProjectConfig
) {
    val srcDir: File get() = File(projectDir, "app/src/main/java")
    val resDir: File get() = File(projectDir, "app/src/main/res")
    val assetsDir: File get() = File(projectDir, "app/src/main/assets")
    val jniLibsDir: File get() = File(projectDir, "app/src/main/jniLibs")
    val libsDir: File get() = File(projectDir, "app/libs")
    val proguardFile: File get() = File(projectDir, "app/proguard-rules.pro")
    val manifestFile: File get() = File(projectDir, "app/src/main/AndroidManifest.xml")
    val buildDir: File get() = File(projectDir, "app/build").apply { mkdirs() }
    val outputsDir: File get() = File(buildDir, "outputs/apk/${config.variant.dirName}").apply { mkdirs() }

    companion object {
        fun create(context: Context, projectDir: File, config: AppProjectConfig): BuildEnvironment {
            return BuildEnvironment(context, projectDir, config)
        }
    }
}

object ErrorCategoryDetector {
    fun categorize(problem: ProblemItem): BuildErrorCategory {
        val c = problem.category.uppercase()
        val m = "${problem.title} ${problem.message}".lowercase()
        return when {
            "java" in c || "ecj" in c -> BuildErrorCategory.JAVA
            "aapt" in c || "res" in c -> BuildErrorCategory.RESOURCE
            "manifest" in c -> BuildErrorCategory.MANIFEST
            "depend" in c || "maven" in c -> BuildErrorCategory.DEPENDENCY
            "r8" in c || "proguard" in c || "proguard" in m || "keep rule" in m -> BuildErrorCategory.PROGUARD
            "dex" in c || "d8" in c -> BuildErrorCategory.DEX
            "align" in c -> BuildErrorCategory.ALIGN
            "sign" in c || "verify" in c -> BuildErrorCategory.SIGNING
            "packag" in c -> BuildErrorCategory.PACKAGING
            "sdk" in m || "android.jar" in m -> BuildErrorCategory.SDK
            "timeout" in m || "unknownhost" in m || "http " in m -> BuildErrorCategory.NETWORK
            else -> BuildErrorCategory.UNKNOWN
        }
    }

    fun detectSuggestion(problem: ProblemItem): String? {
        val m = problem.message.lowercase()
        return when {
            m.contains("cannot find symbol") || m.contains("cannot be resolved") ->
                "Check missing import, dependency artifact, or R/ViewBinding symbol name."
            m.contains("exported") && m.contains("intent-filter") ->
                "Add android:exported=\"true\" or \"false\" to every activity/service/receiver with an <intent-filter>."
            m.contains("duplicate") && m.contains("resource") ->
                "Remove duplicate resource definitions or rename conflicting XML keys."
            m.contains("type") && m.contains("defined multiple times") ->
                "Two dependencies define the same class. Exclude the transitive duplicate or check library versions."
            m.contains("uses-sdk") || m.contains("minsdk") ->
                "Raise project minSdk or check dependency compatibility."
            m.contains("theme.material3") || m.contains("attr/colorprimary") ->
                "Add com.google.android.material:material and androidx.appcompat:appcompat dependencies to resolve Material 3 theme attributes."
            m.contains("android.jar") ->
                "Ensure platform android.jar exists under app assets/sdk/android-<sdk>/android.jar."
            m.contains("outofmemoryerror") || m.contains("java heap space") ->
                "Reduce simultaneous resource/JAR size or enable release shrinking."
            m.contains("proguard") || m.contains("missing class") && m.contains("r8") ->
                "Review app/proguard-rules.pro or add -dontwarn for unused optional classes."
            m.contains("unknownhost") || m.contains("connectexception") || m.contains("http 404") ->
                "Check internet connection and verify configured Maven repositories contain this artifact."
            else -> null
        }
    }
}

object ErrorConsoleV3 {
    data class ErrorStats(
        val total: Int,
        val errorCount: Int,
        val warningCount: Int,
        val byCategory: Map<BuildErrorCategory, Int>
    )

    private val ECJ_HEADER = Regex("""^\s*\d+\.\s+(ERROR|WARNING)\s+in\s+(.+?)\s+\(at line\s+(\d+)\)""")
    private val JAVAC_STYLE = Regex("""^(.+?\.(?:java|xml)):(\d+):(?:(\d+):)?\s*(error|warning):\s*(.+)$""", RegexOption.IGNORE_CASE)
    private val D8_DUP = Regex("""Type\s+([^\s]+)\s+is defined multiple times.*""", RegexOption.IGNORE_CASE)
    private val MANIFEST_ERR = Regex("""^(?:Manifest merger failed|.*AndroidManifest\.xml[^:]*:).*$""", RegexOption.IGNORE_CASE)
    private val MAVEN_ERR = Regex("""^.*(?:Failed to download|Could not resolve|Could not find|Dependency Resolution).*$""", RegexOption.IGNORE_CASE)
    private val PROGUARD_ERR = Regex("""^.*(?:Proguard|R8).*?(?:Error|Unknown option|Expecting).*$""", RegexOption.IGNORE_CASE)

    fun parseAll(rawOutput: String): List<ProblemItem> {
        if (rawOutput.isBlank()) return emptyList()
        val parsed = mutableListOf<ProblemItem>()
        val lines = rawOutput.lines()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                i++
                continue
            }

            val ecj = ECJ_HEADER.find(line)
            if (ecj != null) {
                val sev = if (ecj.groupValues[1].equals("WARNING", true)) ProblemSeverity.WARNING else ProblemSeverity.ERROR
                val file = ecj.groupValues[2].trim()
                val ln = ecj.groupValues[3].toIntOrNull()
                val msgBuilder = StringBuilder()
                var j = i + 1
                while (j < lines.size && !ECJ_HEADER.containsMatchIn(lines[j]) && !lines[j].trim().startsWith("---")) {
                    val sub = lines[j].trim()
                    if (JAVAC_STYLE.matches(sub) ||
                        D8_DUP.containsMatchIn(sub) ||
                        MANIFEST_ERR.containsMatchIn(sub) ||
                        PROGUARD_ERR.containsMatchIn(sub) ||
                        MAVEN_ERR.containsMatchIn(sub)
                    ) {
                        break
                    }
                    if (sub.isNotEmpty() && !sub.all { it == '^' || it == '~' }) {
                        if (msgBuilder.isNotEmpty()) msgBuilder.append(" | ")
                        msgBuilder.append(sub)
                    }
                    j++
                }
                parsed.add(
                    ProblemItem(
                        severity = sev,
                        category = BuildErrorCategory.JAVA.name,
                        title = if (sev == ProblemSeverity.ERROR) "Java Compilation Error" else "Java Warning",
                        message = msgBuilder.toString().ifBlank { trimmed },
                        filePath = file,
                        line = ln
                    )
                )
                i = j
                continue
            }

            val jc = JAVAC_STYLE.matchEntire(trimmed)
            if (jc != null) {
                val file = jc.groupValues[1]
                val ln = jc.groupValues[2].toIntOrNull()
                val col = jc.groupValues[3].toIntOrNull()
                val sev = if (jc.groupValues[4].equals("warning", true)) ProblemSeverity.WARNING else ProblemSeverity.ERROR
                val msg = jc.groupValues[5]
                val isXml = file.endsWith(".xml", true)
                parsed.add(
                    ProblemItem(
                        severity = sev,
                        category = if (isXml) BuildErrorCategory.RESOURCE.name else BuildErrorCategory.JAVA.name,
                        title = if (isXml) "Resource Error" else "Compilation Error",
                        message = msg,
                        filePath = file,
                        line = ln,
                        column = col
                    )
                )
                i++
                continue
            }

            when {
                D8_DUP.containsMatchIn(trimmed) -> parsed.add(
                    ProblemItem(ProblemSeverity.ERROR, BuildErrorCategory.DEX.name, "Duplicate Class", trimmed)
                )
                MANIFEST_ERR.containsMatchIn(trimmed) -> parsed.add(
                    ProblemItem(ProblemSeverity.ERROR, BuildErrorCategory.MANIFEST.name, "Manifest Merger Error", trimmed)
                )
                PROGUARD_ERR.containsMatchIn(trimmed) -> parsed.add(
                    ProblemItem(ProblemSeverity.ERROR, BuildErrorCategory.PROGUARD.name, "R8 / ProGuard Rule Error", trimmed)
                )
                MAVEN_ERR.containsMatchIn(trimmed) -> parsed.add(
                    ProblemItem(ProblemSeverity.ERROR, BuildErrorCategory.DEPENDENCY.name, "Dependency Error", trimmed)
                )
                trimmed.contains("OutOfMemoryError", true) -> parsed.add(
                    ProblemItem(ProblemSeverity.ERROR, BuildErrorCategory.PACKAGING.name, "Out of Memory", trimmed)
                )
                trimmed.contains("error:", ignoreCase = true) -> parsed.add(
                    ProblemItem(ProblemSeverity.ERROR, BuildErrorCategory.UNKNOWN.name, "Build Error", trimmed)
                )
            }
            i++
        }
        return enrichProblems(parsed).distinctBy { "${it.severity}:${it.category}:${it.filePath}:${it.line}:${it.message}" }
    }

    fun stats(problems: List<ProblemItem>): ErrorStats {
        val map = LinkedHashMap<BuildErrorCategory, Int>()
        var errCount = 0
        var warnCount = 0
        problems.forEach { p ->
            if (p.severity == ProblemSeverity.ERROR) errCount++ else if (p.severity == ProblemSeverity.WARNING) warnCount++
            val cat = ErrorCategoryDetector.categorize(p)
            map[cat] = (map[cat] ?: 0) + 1
        }
        return ErrorStats(problems.size, errCount, warnCount, map)
    }

    fun enrichProblems(problems: List<ProblemItem>): List<ProblemItem> = problems.map { p ->
        if (p.suggestion != null) p else p.copy(suggestion = ErrorCategoryDetector.detectSuggestion(p))
    }

    fun formatLog(entries: List<LogEntry>): String {
        val sdf = SimpleDateFormat("HH:mm:ss", Locale.US)
        return entries.joinToString("\n") { entry ->
            "${sdf.format(Date(entry.timestampMs))} [${entry.level.name.first()}/${entry.phase.name}] ${entry.message}"
        }
    }

    fun paginateLog(
        fullText: String,
        offsetLines: Int = 0,
        limitLines: Int = 200,
        onlyErrors: Boolean = false
    ): Triple<String, Int, Int> {
        val allLines = fullText.lines().let { lines ->
            if (!onlyErrors) lines
            else lines.filter { l ->
                l.contains("[E/") || l.contains("ERROR", ignoreCase = true) ||
                    l.contains("error:", ignoreCase = true) || l.contains("Exception")
            }
        }
        val total = allLines.size
        val start = offsetLines.coerceIn(0, total)
        val end = (start + limitLines).coerceIn(start, total)
        return Triple(allLines.subList(start, end).joinToString("\n"), total, end)
    }
}

class BuildPipelineV2(
    private val context: Context,
    private val env: BuildEnvironment,
    private val listener: BuildProgressListener
) {
    private val toolchainManager = ToolchainManager(context)
    private val keystoreManager = ReleaseKeystoreManager(context)
    private val logs = mutableListOf<LogEntry>()
    private val problems = mutableListOf<ProblemItem>()

    private fun log(level: LogLevel, phase: BuildPhase, message: String) {
        val entry = LogEntry(timestampMs = System.currentTimeMillis(), level = level, phase = phase, message = message)
        logs.add(entry)
        listener.onLog(entry)
        when (level) {
            LogLevel.DEBUG -> AppAgentLogger.d("BuildPipeline", "[${phase.name}] $message")
            LogLevel.INFO -> AppAgentLogger.i("BuildPipeline", "[${phase.name}] $message")
            LogLevel.WARN -> AppAgentLogger.w("BuildPipeline", "[${phase.name}] $message")
            LogLevel.ERROR -> AppAgentLogger.e("BuildPipeline", "[${phase.name}] $message")
        }
    }

    private fun reportProblem(problem: ProblemItem) {
        val enriched = if (problem.suggestion != null) problem else problem.copy(suggestion = ErrorCategoryDetector.detectSuggestion(problem))
        problems.add(enriched)
        listener.onProblem(enriched)
    }

    suspend fun execute(): BuildResult {
        val startTime = System.currentTimeMillis()
        val steps = mutableListOf<BuildStep>()

        suspend fun runPhase(phase: BuildPhase, block: suspend () -> Boolean): Boolean {
            currentCoroutineContext().ensureActive()
            val pStart = System.currentTimeMillis()
            listener.onPhaseStarted(phase, "Starting ${phase.title}")
            log(LogLevel.INFO, phase, "Phase started: ${phase.title}")
            val success = try {
                block()
            } catch (ce: CancellationException) {
                log(LogLevel.WARN, phase, "Phase cancelled: ${phase.title}")
                throw ce
            } catch (t: Throwable) {
                val errDetail = "${t.javaClass.simpleName}: ${t.message ?: t.toString()}"
                log(LogLevel.ERROR, phase, "Exception in phase ${phase.title}: $errDetail")
                reportProblem(
                    ProblemItem(
                        severity = ProblemSeverity.ERROR,
                        category = phase.name,
                        title = "${phase.title} Exception",
                        message = errDetail
                    )
                )
                false
            }
            val duration = System.currentTimeMillis() - pStart
            if (success) {
                listener.onPhaseCompleted(phase, duration, "Completed successfully")
                log(LogLevel.INFO, phase, "Phase completed in ${duration}ms")
                steps.add(BuildStep(phase, StepStatus.COMPLETED, "OK", duration))
            } else {
                log(LogLevel.ERROR, phase, "Phase failed in ${duration}ms")
                steps.add(BuildStep(phase, StepStatus.FAILED, "Failed", duration))
            }
            return success
        }

        // 1. Preflight Check (verify manifest, source tree, and bundled toolchain binaries/SDK)
        var aapt2Bin: File? = null
        var zipAlignBin: File? = null
        var androidJar: File? = null
        var lambdaStubsJar: File? = null
        var desugarJar: File? = null
        var desugarJson: File? = null

        val preflightOk = runPhase(BuildPhase.PREFLIGHT) {
            log(LogLevel.INFO, BuildPhase.PREFLIGHT, "Checking project structure, manifest, and Android toolchain...")
            if (!env.manifestFile.exists()) {
                reportProblem(
                    ProblemItem(
                        severity = ProblemSeverity.ERROR,
                        category = "MANIFEST",
                        title = "Missing AndroidManifest.xml",
                        message = "AndroidManifest.xml not found at ${env.manifestFile.absolutePath}"
                    )
                )
                return@runPhase false
            }
            if (!env.srcDir.exists()) {
                reportProblem(
                    ProblemItem(
                        severity = ProblemSeverity.ERROR,
                        category = "SOURCE",
                        title = "Missing Java source directory",
                        message = "Source directory not found at ${env.srcDir.absolutePath}"
                    )
                )
                return@runPhase false
            }
            aapt2Bin = toolchainManager.getAapt2Executable()
            zipAlignBin = toolchainManager.getZipalignExecutable()
            androidJar = toolchainManager.getAndroidJar(env.config.compileSdk)
            lambdaStubsJar = toolchainManager.getCoreLambdaStubsJar()
            desugarJar = toolchainManager.getDesugarJdkLibsJar()
            desugarJson = toolchainManager.getDesugarConfigJson()
            log(
                LogLevel.INFO,
                BuildPhase.PREFLIGHT,
                "Toolchain ready (compileSdk=${env.config.compileSdk}, android.jar=${androidJar!!.name}, aapt2=${aapt2Bin!!.name})"
            )
            true
        }
        if (!preflightOk) return buildFailedResult(BuildPhase.PREFLIGHT, "Preflight check failed", steps, startTime)

        // 2. Dependency Resolution & AAR Extraction
        val allExtractedAars = mutableListOf<ExtractedAar>()
        val packagedAars = mutableListOf<ExtractedAar>()
        val compileClasspathJars = mutableListOf<File>()
        val programJars = mutableListOf<File>()
        val providedJars = mutableListOf<File>()

        val depsOk = runPhase(BuildPhase.DEPENDENCIES) {
            val localJars = if (env.libsDir.exists() && env.libsDir.isDirectory) {
                env.libsDir.listFiles { f -> f.isFile && f.extension.equals("jar", true) }?.toList().orEmpty()
            } else emptyList()
            localJars.forEach { jar ->
                compileClasspathJars.add(jar)
                programJars.add(jar)
            }

            if (env.config.dependencies.isEmpty()) {
                log(LogLevel.INFO, BuildPhase.DEPENDENCIES, "No Maven dependencies configured (local JARs=${localJars.size}).")
                return@runPhase true
            }

            log(
                LogLevel.INFO,
                BuildPhase.DEPENDENCIES,
                "Resolving ${env.config.dependencies.size} Maven dependency(ies) for minSdk=${env.config.minSdk}..."
            )
            val cacheLayout = CacheLayout(File(context.filesDir, "app_agent_maven_cache"))
            val depCache = DependencyCache(cacheLayout)
            val repoManager = RepositoryManager.fromRepositories(env.config.repositories)
            val activeRepos = repoManager.active()
            if (activeRepos.isEmpty()) {
                reportProblem(
                    ProblemItem(
                        severity = ProblemSeverity.ERROR,
                        category = BuildErrorCategory.DEPENDENCY.name,
                        title = "No Active Maven Repositories",
                        message = "All Maven repositories are disabled or removed.",
                        suggestion = "Add or enable at least one repository (e.g. Google Maven or Maven Central)."
                    )
                )
                return@runPhase false
            }
            log(
                LogLevel.INFO,
                BuildPhase.DEPENDENCIES,
                "Active repositories (${activeRepos.size}): ${activeRepos.joinToString { "${it.name} [${it.baseUrl}]" }}"
            )
            val fetcher = HttpFetcherResilient()
            val moduleCache = ModuleCacheManager(cacheLayout, depCache, fetcher, repoManager)
            val pomParser = PomParser(moduleCache)
            val graphResolver = GraphResolver(moduleCache, pomParser, env.config.minSdk)
            val cachedResolver = CachedGraphResolver(
                graphResolver,
                GraphCacheStore(cacheLayout.graphsDir),
                repoManager,
                env.config.minSdk
            )
            val verification = VerificationMetadata(cacheLayout.verificationFile)
            val downloader = ArtifactDownloader(depCache, fetcher, repoManager, verification, moduleCache)

            val requests = env.config.dependencies.map { spec ->
                val ex = spec.excludes.mapNotNull { raw ->
                    val parts = raw.split(':')
                    if (parts.size == 2) Exclusion(parts[0], parts[1]) else null
                }
                DependencyRequest(
                    groupId = spec.groupId.trim(),
                    artifactId = spec.artifactId.trim(),
                    versionConstraint = spec.version.trim(),
                    scope = Scope.fromString(spec.scope),
                    exclusions = ex
                )
            }

            val graph = cachedResolver.resolve(requests)
            graph.warnings.forEach { w -> log(LogLevel.WARN, BuildPhase.DEPENDENCIES, w) }
            if (graph.conflicts.isNotEmpty()) {
                log(
                    LogLevel.INFO,
                    BuildPhase.DEPENDENCIES,
                    "Resolved ${graph.conflicts.size} version conflict(s) via ${graphResolver.strategy.name}."
                )
            }

            if (graph.resolvedArtifacts.isEmpty() && requests.isNotEmpty()) {
                reportProblem(
                    ProblemItem(
                        severity = ProblemSeverity.ERROR,
                        category = BuildErrorCategory.DEPENDENCY.name,
                        title = "Dependency Resolution Empty",
                        message = "Could not resolve configured dependencies. Check coordinates, enabled repositories, and network connectivity.",
                        suggestion = "Verify internet access and Maven coordinates/repositories in project settings."
                    )
                )
                return@runPhase false
            }

            val dlResult = downloader.downloadAll(graph) { statusMsg ->
                log(LogLevel.INFO, BuildPhase.DEPENDENCIES, statusMsg)
            }
            if (!dlResult.success) {
                dlResult.failedCoordinates.forEach { coord ->
                    log(LogLevel.ERROR, BuildPhase.DEPENDENCIES, "Failed to download artifact: $coord")
                }
                reportProblem(
                    ProblemItem(
                        severity = ProblemSeverity.ERROR,
                        category = BuildErrorCategory.DEPENDENCY.name,
                        title = "Dependency Download Failed",
                        message = dlResult.errorMessage ?: "Artifact download failed.",
                        suggestion = "Check network connectivity and repository configuration."
                    )
                )
                return@runPhase false
            }

            when (val lockCheck = DependencyLock.verify(env.projectDir, dlResult.graph)) {
                is DependencyLock.VerifyResult.Mismatch -> {
                    log(
                        LogLevel.WARN,
                        BuildPhase.DEPENDENCIES,
                        "Dependency lock updated (${lockCheck.differences.size} change(s)): ${lockCheck.differences.take(3).joinToString("; ")}"
                    )
                }
                else -> Unit
            }
            DependencyLock.write(env.projectDir, dlResult.graph)

            log(
                LogLevel.INFO,
                BuildPhase.DEPENDENCIES,
                "Resolved ${dlResult.graph.resolvedArtifacts.size} artifact(s) (${dlResult.cachedCount} cached, ${dlResult.downloadedCount} downloaded)."
            )

            dlResult.graph.resolvedArtifacts.forEach { art ->
                val localFile = art.localPath?.let { File(it) } ?: return@forEach
                when (art.type) {
                    ArtifactType.AAR -> {
                        val outDir = cacheLayout.extractedAarDir(art.groupId, art.artifactId, art.version)
                        val extracted = AarExtractor.extract(localFile, outDir, art.coordinate)
                        allExtractedAars.add(extracted)
                        if (!art.isProvidedOnly) {
                            packagedAars.add(extracted)
                        }
                        extracted.classesJars.forEach { jar ->
                            compileClasspathJars.add(jar)
                            if (art.isProvidedOnly) providedJars.add(jar) else programJars.add(jar)
                        }
                    }
                    ArtifactType.JAR, ArtifactType.UNKNOWN -> {
                        compileClasspathJars.add(localFile)
                        if (art.isProvidedOnly) providedJars.add(localFile) else programJars.add(localFile)
                    }
                    ArtifactType.POM -> Unit
                }
            }

            // Deterministic library order: deeper transitives/libraries before leaf so resource merging prioritizes app
            log(
                LogLevel.INFO,
                BuildPhase.DEPENDENCIES,
                "Prepared ${packagedAars.size} AAR(s), ${programJars.size} program JAR(s), ${providedJars.size} provided JAR(s)."
            )
            true
        }
        if (!depsOk) return buildFailedResult(BuildPhase.DEPENDENCIES, "Dependency resolution failed", steps, startTime)

        // 3. Merge Assets
        val mergedAssetsDir = File(env.buildDir, "intermediates/merged_assets")
        val assetsOk = runPhase(BuildPhase.ASSETS) {
            val assetDirs = buildList {
                packagedAars.mapNotNull { it.assetsDir }.forEach { add(it) }
                if (env.assetsDir.exists() && env.assetsDir.isDirectory) add(env.assetsDir)
            }
            if (assetDirs.isEmpty()) {
                mergedAssetsDir.deleteRecursively()
                mergedAssetsDir.mkdirs()
                log(LogLevel.INFO, BuildPhase.ASSETS, "No assets directories to merge.")
            } else {
                AssetsMerger.merge(assetDirs, mergedAssetsDir)
                log(LogLevel.INFO, BuildPhase.ASSETS, "Merged ${assetDirs.size} assets directory(ies).")
            }
            true
        }
        if (!assetsOk) return buildFailedResult(BuildPhase.ASSETS, "Asset merging failed", steps, startTime)

        // 4. Merge Manifests
        val mergedManifestFile = File(env.buildDir, "intermediates/merged_manifest/AndroidManifest.xml")
        val manifestOk = runPhase(BuildPhase.MANIFEST) {
            val libManifests = packagedAars.mapNotNull { it.manifestFile }
            ManifestMergerV2.merge(
                appManifest = env.manifestFile,
                libraryManifests = libManifests,
                outputManifest = mergedManifestFile,
                packageName = env.config.packageName,
                minSdk = env.config.minSdk,
                targetSdk = env.config.targetSdk,
                versionCode = env.config.versionCode,
                versionName = env.config.versionName
            )
            log(
                LogLevel.INFO,
                BuildPhase.MANIFEST,
                "Merged ${libManifests.size} library manifest(s) into ${mergedManifestFile.name}."
            )
            true
        }
        if (!manifestOk) return buildFailedResult(BuildPhase.MANIFEST, "Manifest merge failed", steps, startTime)

        // 5. Merge & Compile/Link Resources (+ Library R.java + ViewBinding)
        var compiledApk: File? = null
        val mergedResDir = File(env.buildDir, "intermediates/merged_res")
        val rJavaDir = File(env.buildDir, "generated/source/r")
        val libRJavaDir = File(env.buildDir, "generated/source/lib_r")
        val viewBindingDir = File(env.buildDir, "generated/source/viewbinding")
        val rTxt = File(env.buildDir, "generated/symbols/R.txt")
        val aaptProguardOut = File(env.buildDir, "intermediates/aapt_rules.txt")

        val resourcesOk = runPhase(BuildPhase.RESOURCES) {
            log(LogLevel.INFO, BuildPhase.RESOURCES, "Merging resources and compiling with AAPT2...")
            val aapt = Aapt2Wrapper(aapt2Bin!!)

            // Reverse packaged AAR list so root-declared libraries override transitives, and app overrides all
            val orderedAars = packagedAars.asReversed()
            val resDirsInOrder = buildList {
                orderedAars.mapNotNull { it.resDir }.forEach { add(it) }
                if (env.resDir.exists() && env.resDir.isDirectory) add(env.resDir)
            }

            if (resDirsInOrder.isEmpty()) {
                mergedResDir.deleteRecursively()
                mergedResDir.mkdirs()
            } else {
                ResourceQualifierMerger.merge(resDirsInOrder, mergedResDir)
            }

            val mergedFlata = File(env.buildDir, "intermediates/merged_res.flata")
            if (mergedResDir.listFiles()?.isNotEmpty() == true) {
                val compileRes = aapt.compileDir(mergedResDir, mergedFlata)
                if (!compileRes.isSuccess) {
                    compileRes.combinedOutput.lineSequence().forEach { log(LogLevel.ERROR, BuildPhase.RESOURCES, it) }
                    Aapt2ErrorParser.parse(compileRes.combinedOutput).forEach { reportProblem(it) }
                    return@runPhase false
                }
            }

            // Determine any library packages lacking R.txt that need AAPT2 --extra-packages directly
            val rTxtPackages = allExtractedAars
                .filter { it.rTxtFile != null && it.packageName.isNotBlank() }
                .map { it.packageName }
                .toSet()
            val extraPackages = allExtractedAars
                .filter {
                    it.resDir != null &&
                        it.packageName.isNotBlank() &&
                        it.packageName != env.config.packageName &&
                        it.packageName !in rTxtPackages
                }
                .map { it.packageName }
                .distinct()

            rJavaDir.deleteRecursively()
            rJavaDir.mkdirs()
            libRJavaDir.deleteRecursively()
            libRJavaDir.mkdirs()
            viewBindingDir.deleteRecursively()

            compiledApk = File(env.buildDir, "app-unsigned.apk")
            val linkRes = aapt.linkApp(
                manifestFile = mergedManifestFile,
                androidJar = androidJar!!,
                appFlata = mergedFlata,
                libraryFlatas = emptyList(),
                extraPackages = extraPackages,
                assetsDir = if (mergedAssetsDir.exists() && mergedAssetsDir.listFiles()?.isNotEmpty() == true) mergedAssetsDir else null,
                outputApk = compiledApk!!,
                javaOutDir = rJavaDir,
                rTxtOut = rTxt,
                proguardRulesOut = aaptProguardOut,
                minSdk = env.config.minSdk,
                targetSdk = env.config.targetSdk,
                versionCode = env.config.versionCode,
                versionName = env.config.versionName
            )
            if (!linkRes.isSuccess) {
                linkRes.combinedOutput.lineSequence().forEach { log(LogLevel.ERROR, BuildPhase.RESOURCES, it) }
                Aapt2ErrorParser.parse(linkRes.combinedOutput).forEach { reportProblem(it) }
                return@runPhase false
            }

            val libRCount = LibraryRGeneratorV3.generateForLibraries(
                appRJavaDir = rJavaDir,
                appPackageName = env.config.packageName,
                libraries = allExtractedAars,
                outputSrcDir = libRJavaDir
            )
            if (libRCount > 0) {
                log(LogLevel.INFO, BuildPhase.RESOURCES, "Generated $libRCount non-final library R.java class(es).")
            }

            if (env.config.viewBindingEnabled) {
                val vbCount = ViewBindingGenerator.generate(
                    resDirsInPriority = resDirsInOrder,
                    packageName = env.config.packageName,
                    outputSrcDir = viewBindingDir
                )
                log(LogLevel.INFO, BuildPhase.RESOURCES, "Generated $vbCount ViewBinding class(es).")
            }
            true
        }
        if (!resourcesOk || compiledApk == null) return buildFailedResult(BuildPhase.RESOURCES, "Resource compilation/linking failed", steps, startTime)

        // 6. Compile Java
        val classesDir = File(env.buildDir, "intermediates/classes").apply { mkdirs() }
        val compileJavaOk = runPhase(BuildPhase.COMPILE_JAVA) {
            log(LogLevel.INFO, BuildPhase.COMPILE_JAVA, "Compiling Java source files (${env.config.javaVersion.displayName}) with ECJ...")
            val ecj = EcjCompiler()

            val sourceDirs = buildList {
                add(env.srcDir)
                if (rJavaDir.exists()) add(rJavaDir)
                if (libRJavaDir.exists()) add(libRJavaDir)
                if (env.config.viewBindingEnabled && viewBindingDir.exists()) add(viewBindingDir)
            }
            val res = ecj.compile(
                sourceDirs = sourceDirs,
                outputClassesDir = classesDir,
                androidJar = androidJar!!,
                classpathJars = compileClasspathJars,
                coreLambdaStubsJar = lambdaStubsJar!!,
                desugarJar = desugarJar!!,
                javaVersion = env.config.javaVersion,
                workDir = env.buildDir
            )
            if (!res.success) {
                res.outputText.lineSequence().forEach { log(LogLevel.ERROR, BuildPhase.COMPILE_JAVA, it) }
                res.problems.forEach { reportProblem(it) }
                return@runPhase false
            }
            log(LogLevel.INFO, BuildPhase.COMPILE_JAVA, "Compiled ${res.compiledClassCount} class file(s).")
            true
        }
        if (!compileJavaOk) return buildFailedResult(BuildPhase.COMPILE_JAVA, "Java compilation failed", steps, startTime)

        // 7. Dex & R8 Optimization
        val dexOutputDir = File(env.buildDir, "intermediates/dex").apply { mkdirs() }
        val mergedProguardFile = File(env.buildDir, "intermediates/merged-proguard-rules.pro")
        val dexOk = runPhase(BuildPhase.DEX_R8) {
            val useR8 = env.config.variant == BuildVariant.RELEASE && env.config.minifyEnabled
            log(LogLevel.INFO, BuildPhase.DEX_R8, if (useR8) "Shrinking & dexing with R8..." else "Dexing classes with D8...")

            ProguardRulesIntegrator.mergeRules(
                aarProguardFiles = packagedAars.flatMap { it.proguardFiles },
                projectProguardFile = env.proguardFile.takeIf { it.exists() },
                generatedKeepRules = DynamicRuleGenerator.generateBaselineRules(env.config.packageName),
                outputRulesFile = mergedProguardFile,
                jarFiles = programJars
            )

            val d8 = D8CompilerV2()
            val d8Res = d8.compileDex(
                classesDir = classesDir,
                programJars = programJars,
                classpathJars = providedJars,
                androidJar = androidJar!!,
                desugarJar = desugarJar!!,
                desugarJsonFile = desugarJson!!,
                outputDexDir = dexOutputDir,
                minSdk = env.config.minSdk,
                isRelease = useR8,
                proguardFiles = listOfNotNull(mergedProguardFile, aaptProguardOut.takeIf { it.exists() }),
                packageName = env.config.packageName,
                workDir = env.buildDir
            )
            if (!d8Res.success) {
                log(LogLevel.ERROR, BuildPhase.DEX_R8, d8Res.diagnosticsText)
                d8Res.problems.forEach { reportProblem(it) }
                return@runPhase false
            }
            log(LogLevel.INFO, BuildPhase.DEX_R8, "Produced ${d8Res.dexFiles.size} dex file(s).")
            true
        }
        if (!dexOk) return buildFailedResult(BuildPhase.DEX_R8, "D8/R8 dexing failed", steps, startTime)

        // 8. Package APK
        val packagedApk = File(env.buildDir, "app-packaged.apk")
        val mergedJniDir = File(env.buildDir, "intermediates/jniLibs")
        val packageOk = runPhase(BuildPhase.PACKAGE) {
            log(LogLevel.INFO, BuildPhase.PACKAGE, "Packaging DEX, native libs, and resources into APK...")
            val dexFiles = dexOutputDir.listFiles { f -> f.isFile && f.extension == "dex" }?.toList().orEmpty()
            val nativeMap = NativeLibsPacker.collectNativeLibs(
                projectJniLibsDir = env.jniLibsDir.takeIf { it.exists() },
                aarJniDirs = packagedAars.mapNotNull { it.jniDir },
                outputJniDir = mergedJniDir
            )
            if (nativeMap.isNotEmpty()) {
                log(LogLevel.INFO, BuildPhase.PACKAGE, "Included native ABIs: ${nativeMap.keys.joinToString()}")
            }

            ApkPackager.packageApk(
                linkedResourceApk = compiledApk!!,
                dexFiles = dexFiles,
                jniLibsDir = mergedJniDir.takeIf { nativeMap.isNotEmpty() },
                extraJavaResources = programJars,
                outputApk = packagedApk,
                useLegacyPackaging = env.config.useLegacyPackaging
            )
            packagedApk.exists() && packagedApk.length() > 0
        }
        if (!packageOk) return buildFailedResult(BuildPhase.PACKAGE, "APK packaging failed", steps, startTime)

        // 9. Zipalign
        val alignedApk = File(env.buildDir, "app-aligned.apk")
        val alignOk = runPhase(BuildPhase.ALIGN) {
            val zipalign = ZipalignWrapper(zipAlignBin!!)
            log(LogLevel.INFO, BuildPhase.ALIGN, "Running zipalign (alignment=${zipalign.detectPageAlignment()}B)...")
            val alignRes = zipalign.align(packagedApk, alignedApk)
            if (!alignRes.isSuccess) {
                log(LogLevel.ERROR, BuildPhase.ALIGN, alignRes.combinedOutput)
                return@runPhase false
            }
            val verifyAlign = zipalign.verify(alignedApk)
            if (!verifyAlign.isSuccess) {
                log(LogLevel.WARN, BuildPhase.ALIGN, "Zipalign verify check returned ${verifyAlign.exitCode}: ${verifyAlign.combinedOutput}")
            }
            true
        }
        if (!alignOk) return buildFailedResult(BuildPhase.ALIGN, "Zipalign failed", steps, startTime)

        // 10. Sign APK
        val finalApk = File(env.outputsDir, "${env.config.name}-${env.config.variant.dirName}.apk")
        val signOk = runPhase(BuildPhase.SIGN) {
            log(LogLevel.INFO, BuildPhase.SIGN, "Signing APK...")
            val keystoreInfo = keystoreManager.resolveKeystoreInfo(env.config.variant == BuildVariant.RELEASE)
            runCatching {
                ApkSigner.signApk(
                    inputApk = alignedApk,
                    outputApk = finalApk,
                    keystoreInfo = keystoreInfo,
                    minSdk = env.config.minSdk
                )
                true
            }.getOrElse { t ->
                log(LogLevel.ERROR, BuildPhase.SIGN, t.message ?: t.toString())
                reportProblem(
                    ProblemItem(
                        severity = ProblemSeverity.ERROR,
                        category = "SIGNING",
                        title = "APK Signing Error",
                        message = t.message ?: t.toString()
                    )
                )
                false
            }
        }
        if (!signOk) return buildFailedResult(BuildPhase.SIGN, "APK signing failed", steps, startTime)

        // 11. Verify APK
        val verifyOk = runPhase(BuildPhase.VERIFY) {
            log(LogLevel.INFO, BuildPhase.VERIFY, "Verifying signed APK...")
            val verifyRes = ApkVerifier.verify(finalApk)
            verifyRes.warnings.forEach { w -> log(LogLevel.WARN, BuildPhase.VERIFY, w) }
            if (!verifyRes.verified) {
                verifyRes.errors.forEach { err ->
                    log(LogLevel.ERROR, BuildPhase.VERIFY, err)
                    reportProblem(
                        ProblemItem(
                            severity = ProblemSeverity.ERROR,
                            category = "VERIFY",
                            title = "APK Signature Verification Failed",
                            message = err
                        )
                    )
                }
                return@runPhase false
            }
            true
        }
        if (!verifyOk) return buildFailedResult(BuildPhase.VERIFY, "APK verification failed", steps, startTime)

        val totalDuration = System.currentTimeMillis() - startTime
        log(LogLevel.INFO, BuildPhase.COMPLETED, "Build completed successfully in ${totalDuration}ms. Output APK: ${finalApk.absolutePath}")
        steps.add(BuildStep(BuildPhase.COMPLETED, StepStatus.COMPLETED, "Success", 0L))

        return BuildResult(
            success = true,
            variant = env.config.variant,
            apkFile = finalApk,
            apkSizeBytes = if (finalApk.exists()) finalApk.length() else 0L,
            packageName = env.config.packageName,
            versionCode = env.config.versionCode,
            versionName = env.config.versionName,
            minSdk = env.config.minSdk,
            targetSdk = env.config.targetSdk,
            durationMs = totalDuration,
            steps = steps,
            problems = problems,
            fullLogText = ErrorConsoleV3.formatLog(logs),
            diagnosticsSummary = "Built successfully in ${totalDuration}ms (${finalApk.name}, ${finalApk.length() / 1024} KB)"
        )
    }

    private fun buildFailedResult(failedPhase: BuildPhase, errorMsg: String, steps: MutableList<BuildStep>, startTime: Long): BuildResult {
        steps.add(BuildStep(BuildPhase.FAILED, StepStatus.FAILED, errorMsg, 0L))
        val totalDuration = System.currentTimeMillis() - startTime
        return BuildResult(
            success = false,
            variant = env.config.variant,
            durationMs = totalDuration,
            steps = steps,
            problems = problems,
            error = BuildError(phase = failedPhase, message = errorMsg, problems = problems),
            fullLogText = ErrorConsoleV3.formatLog(logs),
            diagnosticsSummary = "Build failed at phase ${failedPhase.title}: $errorMsg"
        )
    }
}
