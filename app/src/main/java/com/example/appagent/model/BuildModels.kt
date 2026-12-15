package com.example.appagent.model

import com.example.appagent.dependency.Repository
import java.io.File

enum class BuildVariant(val dirName: String, val displayName: String) {
    DEBUG("debug", "Debug"),
    RELEASE("release", "Release");

    companion object {
        fun fromString(raw: String?): BuildVariant =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: DEBUG
    }
}

enum class JavaVersion(val versionString: String, val displayName: String, val major: Int) {
    JAVA_8("8", "Java 8", 8),
    JAVA_11("11", "Java 11", 11),
    JAVA_17("17", "Java 17", 17);

    companion object {
        fun fromString(raw: String?): JavaVersion {
            val norm = raw?.trim()?.uppercase()?.removePrefix("JAVA_")
            return when (norm) {
                "8", "1.8" -> JAVA_8
                "11" -> JAVA_11
                "17" -> JAVA_17
                else -> JAVA_17
            }
        }
    }
}

enum class SdkVersion(val apiLevel: Int, val label: String) {
    API_21(21, "Android 5.0 (API 21)"),
    API_24(24, "Android 7.0 (API 24)"),
    API_26(26, "Android 8.0 (API 26)"),
    API_28(28, "Android 9 (API 28)"),
    API_30(30, "Android 11 (API 30)"),
    API_33(33, "Android 13 (API 33)"),
    API_34(34, "Android 14 (API 34)"),
    API_35(35, "Android 15 (API 35)"),
    API_36(36, "Android 16 (API 36)")
}

enum class ProjectTemplate(val id: String, val assetFolder: String, val displayName: String) {
    JAVA_EMPTY("java_empty", "templates/java_empty", "Java Empty Activity")
}

data class DependencySpec(
    val groupId: String,
    val artifactId: String,
    val version: String,
    val scope: String = "compile",
    val excludes: List<String> = emptyList()
) {
    val coordinate: String get() = "$groupId:$artifactId:$version"
}

data class AppProjectConfig(
    val name: String,
    val packageName: String,
    val appName: String,
    val minSdk: Int = 24,
    val targetSdk: Int = 34,
    val compileSdk: Int = 34,
    val javaVersion: JavaVersion = JavaVersion.JAVA_17,
    val variant: BuildVariant = BuildVariant.DEBUG,
    val versionCode: Int = 1,
    val versionName: String = "1.0.0",
    val viewBindingEnabled: Boolean = false,
    val useLegacyPackaging: Boolean = false,
    val minifyEnabled: Boolean = false,
    val dependencies: List<DependencySpec> = emptyList(),
    val repositories: List<Repository> = Repository.DEFAULTS,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
)

data class AppProjectSummary(
    val projectName: String,
    val rootDir: File,
    val config: AppProjectConfig,
    val lastBuildApkPath: String? = null,
    val lastBuildApkSizeBytes: Long? = null,
    val lastBuildSuccess: Boolean? = null,
    val lastBuildTimestampMs: Long? = null
)

enum class LogLevel { DEBUG, INFO, WARN, ERROR }

data class LogEntry(
    val timestampMs: Long = System.currentTimeMillis(),
    val level: LogLevel,
    val phase: BuildPhase,
    val message: String
)

enum class ProblemSeverity { ERROR, WARNING, INFO }

enum class BuildErrorCategory(val label: String) {
    JAVA("Java Compilation"),
    RESOURCE("Resource (AAPT2)"),
    MANIFEST("Manifest"),
    DEPENDENCY("Dependencies"),
    DEX("Dex / D8"),
    PROGUARD("ProGuard / R8"),
    PACKAGING("APK Packaging"),
    ALIGN("Zipalign"),
    SIGNING("APK Signing"),
    SDK("Android SDK"),
    NETWORK("Network"),
    UNKNOWN("Build Error")
}

data class ProblemItem(
    val severity: ProblemSeverity,
    val category: String,
    val title: String,
    val message: String,
    val filePath: String? = null,
    val line: Int? = null,
    val column: Int? = null,
    val suggestion: String? = null
)

enum class BuildPhase(val title: String) {
    PREFLIGHT("Preflight Check"),
    DEPENDENCIES("Resolve Dependencies"),
    ASSETS("Merge Assets"),
    MANIFEST("Merge Manifests"),
    RESOURCES("Compile & Link Resources"),
    COMPILE_JAVA("Compile Java"),
    DEX_R8("Dex & R8 Optimization"),
    PACKAGE("Package APK"),
    ALIGN("Zipalign"),
    SIGN("Sign APK"),
    VERIFY("Verify APK"),
    COMPLETED("Build Succeeded"),
    FAILED("Build Failed"),
    CANCELLED("Build Cancelled")
}

enum class StepStatus { PENDING, RUNNING, COMPLETED, FAILED, SKIPPED }

data class BuildStep(
    val phase: BuildPhase,
    val status: StepStatus = StepStatus.PENDING,
    val detail: String = "",
    val durationMs: Long = 0L
)

data class BuildError(
    val phase: BuildPhase,
    val message: String,
    val detail: String? = null,
    val problems: List<ProblemItem> = emptyList()
)

data class BuildResult(
    val success: Boolean,
    val variant: BuildVariant,
    val apkFile: File? = null,
    val apkSizeBytes: Long = 0L,
    val packageName: String = "",
    val versionCode: Int = 1,
    val versionName: String = "1.0.0",
    val minSdk: Int = 24,
    val targetSdk: Int = 34,
    val durationMs: Long = 0L,
    val steps: List<BuildStep> = emptyList(),
    val problems: List<ProblemItem> = emptyList(),
    val error: BuildError? = null,
    val fullLogText: String = "",
    val diagnosticsSummary: String = ""
)
