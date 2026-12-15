package com.example.appagent.dependency

enum class ArtifactType {
    AAR, JAR, POM, UNKNOWN;

    companion object {
        fun fromPackaging(packaging: String?): ArtifactType = when (packaging?.trim()?.lowercase()) {
            "aar" -> AAR
            "pom" -> POM
            "jar", "bundle", "maven-plugin" -> JAR
            null, "" -> JAR
            else -> UNKNOWN
        }

        fun fromExtension(ext: String?): ArtifactType = when (ext?.trim()?.lowercase()) {
            "aar" -> AAR
            "jar" -> JAR
            "pom" -> POM
            else -> UNKNOWN
        }
    }
}

enum class Scope {
    COMPILE, RUNTIME, PROVIDED, TEST;

    companion object {
        fun fromString(raw: String?): Scope = when (raw?.trim()?.lowercase()) {
            "runtime" -> RUNTIME
            "provided", "compileonly", "compile-only" -> PROVIDED
            "test", "testimplementation", "test-implementation" -> TEST
            else -> COMPILE
        }
    }
}

enum class RepositoryType {
    GOOGLE_MAVEN, MAVEN_CENTRAL, JITPACK, CUSTOM
}

enum class ConflictStrategy {
    HIGHEST_WINS,
    NEAREST_FIRST
}

data class Repository(
    val id: String,
    val name: String,
    val baseUrl: String,
    val type: RepositoryType = RepositoryType.CUSTOM,
    val priority: Int = 100,
    val enabled: Boolean = true
) {
    fun normalizedBaseUrl(): String = baseUrl.trim().trimEnd('/')

    fun artifactBaseUrl(groupId: String, artifactId: String, version: String): String {
        val groupPath = groupId.replace('.', '/')
        val trimmedBase = normalizedBaseUrl()
        return "$trimmedBase/$groupPath/$artifactId/$version"
    }

    fun pomUrl(groupId: String, artifactId: String, version: String): String =
        "${artifactBaseUrl(groupId, artifactId, version)}/$artifactId-$version.pom"

    fun moduleUrl(groupId: String, artifactId: String, version: String): String =
        "${artifactBaseUrl(groupId, artifactId, version)}/$artifactId-$version.module"

    fun metadataUrl(groupId: String, artifactId: String): String {
        val groupPath = groupId.replace('.', '/')
        val trimmedBase = normalizedBaseUrl()
        return "$trimmedBase/$groupPath/$artifactId/maven-metadata.xml"
    }

    fun snapshotMetadataUrl(groupId: String, artifactId: String, version: String): String =
        "${artifactBaseUrl(groupId, artifactId, version)}/maven-metadata.xml"

    fun binaryUrl(
        groupId: String,
        artifactId: String,
        version: String,
        type: ArtifactType,
        classifier: String? = null
    ): String {
        val ext = when (type) {
            ArtifactType.AAR -> "aar"
            ArtifactType.JAR, ArtifactType.UNKNOWN -> "jar"
            ArtifactType.POM -> "pom"
        }
        val clsPart = if (classifier.isNullOrBlank()) "" else "-$classifier"
        return "${artifactBaseUrl(groupId, artifactId, version)}/$artifactId-$version$clsPart.$ext"
    }

    fun sha1Url(url: String): String = "$url.sha1"

    fun toJson(): org.json.JSONObject = org.json.JSONObject()
        .put("id", id)
        .put("name", name)
        .put("baseUrl", normalizedBaseUrl())
        .put("type", type.name)
        .put("priority", priority)
        .put("enabled", enabled)

    companion object {
        val GOOGLE_MAVEN = Repository(
            id = "google",
            name = "Google Maven",
            baseUrl = "https://dl.google.com/dl/android/maven2",
            type = RepositoryType.GOOGLE_MAVEN,
            priority = 10,
            enabled = true
        )
        val MAVEN_CENTRAL = Repository(
            id = "central",
            name = "Maven Central",
            baseUrl = "https://repo1.maven.org/maven2",
            type = RepositoryType.MAVEN_CENTRAL,
            priority = 20,
            enabled = true
        )
        val JITPACK = Repository(
            id = "jitpack",
            name = "JitPack",
            baseUrl = "https://jitpack.io",
            type = RepositoryType.JITPACK,
            priority = 50,
            enabled = true
        )
        val DEFAULTS = listOf(GOOGLE_MAVEN, MAVEN_CENTRAL, JITPACK)

        fun fromJson(obj: org.json.JSONObject, fallbackIndex: Int = 0): Repository? {
            val url = obj.optString("baseUrl").ifBlank { obj.optString("url") }.trim().trimEnd('/')
            if (!url.startsWith("http://") && !url.startsWith("https://")) return null
            val id = obj.optString("id").trim().ifBlank { "repo_$fallbackIndex" }
            val name = obj.optString("name").trim().ifBlank { id }
            val typeStr = obj.optString("type", RepositoryType.CUSTOM.name)
            val type = runCatching { RepositoryType.valueOf(typeStr) }.getOrDefault(inferType(id, url))
            val priority = obj.optInt("priority", 10 + fallbackIndex * 10)
            val enabled = obj.optBoolean("enabled", true)
            return Repository(id, name, url, type, priority, enabled)
        }

        fun fromLegacyString(raw: String, index: Int): Repository? {
            val clean = raw.trim()
            return when (clean.lowercase()) {
                "google", "google-maven", "google_maven" -> GOOGLE_MAVEN.copy(priority = 10 + index * 10)
                "central", "maven-central", "maven_central", "mavencentral" -> MAVEN_CENTRAL.copy(priority = 10 + index * 10)
                "jitpack" -> JITPACK.copy(priority = 10 + index * 10)
                else -> if (clean.startsWith("http://") || clean.startsWith("https://")) {
                    Repository(
                        id = "custom_${clean.hashCode().toUInt().toString(16)}",
                        name = "Custom ($clean)",
                        baseUrl = clean.trimEnd('/'),
                        type = inferType("", clean),
                        priority = 30 + index * 10,
                        enabled = true
                    )
                } else null
            }
        }

        fun inferType(id: String, url: String): RepositoryType {
            val lUrl = url.lowercase()
            val lId = id.lowercase()
            return when {
                lId == "google" || lId == "google-maven" || "dl.google.com" in lUrl -> RepositoryType.GOOGLE_MAVEN
                lId == "central" || lId == "maven-central" || "repo1.maven.org" in lUrl || "maven.org" in lUrl -> RepositoryType.MAVEN_CENTRAL
                lId == "jitpack" || "jitpack.io" in lUrl -> RepositoryType.JITPACK
                else -> RepositoryType.CUSTOM
            }
        }
    }
}

data class Exclusion(
    val groupId: String,
    val artifactId: String
) {
    fun matches(g: String, a: String): Boolean =
        (groupId == "*" || groupId == g) && (artifactId == "*" || artifactId == a)
}

data class DependencyRequest(
    val groupId: String,
    val artifactId: String,
    val versionConstraint: String,
    val scope: Scope = Scope.COMPILE,
    val exclusions: List<Exclusion> = emptyList(),
    val isTransitive: Boolean = true,
    val requestedBy: String = "root",
    val classifier: String? = null,
    val type: String? = null,
    val strictly: String? = null,
    val prefer: String? = null,
    val reject: List<String> = emptyList()
) {
    val groupArtifactKey: String get() = "$groupId:$artifactId"
    val classifierKey: String
        get() = if (classifier.isNullOrBlank()) groupArtifactKey else "$groupArtifactKey:$classifier"
    val coordinate: String
        get() = if (classifier.isNullOrBlank()) {
            "$groupId:$artifactId:$versionConstraint"
        } else {
            "$groupId:$artifactId:$versionConstraint:$classifier"
        }
}

data class VersionConflict(
    val groupId: String,
    val artifactId: String,
    val requestedVersions: List<String>,
    val selectedVersion: String,
    val strategy: String
)

data class ResolvedArtifact(
    val groupId: String,
    val artifactId: String,
    val version: String,
    val type: ArtifactType,
    val scope: Scope,
    val repositoryUrl: String,
    val localPath: String? = null,
    val sha256: String? = null,
    val transitiveDeps: List<DependencyRequest> = emptyList(),
    val isProvidedOnly: Boolean = false,
    val classifier: String? = null
) {
    val coordinate: String
        get() = if (classifier.isNullOrBlank()) {
            "$groupId:$artifactId:$version"
        } else {
            "$groupId:$artifactId:$version:$classifier"
        }
    val groupArtifactKey: String get() = "$groupId:$artifactId"
    val classifierKey: String
        get() = if (classifier.isNullOrBlank()) groupArtifactKey else "$groupArtifactKey:$classifier"
}

data class ResolutionGraph(
    val rootRequests: List<DependencyRequest>,
    val resolvedArtifacts: List<ResolvedArtifact>,
    val conflicts: List<VersionConflict>,
    val warnings: List<String> = emptyList()
)

data class ResolutionResult(
    val success: Boolean,
    val graph: ResolutionGraph,
    val downloadedCount: Int = 0,
    val cachedCount: Int = 0,
    val failedCoordinates: List<String> = emptyList(),
    val errorMessage: String? = null
)

class MavenVersion(val raw: String) : Comparable<MavenVersion> {
    private val normalized = raw.trim()
    private val parts: List<Part> = parseParts(normalized)

    sealed class Part : Comparable<Part> {
        data class Numeric(val value: Long) : Part() {
            override fun compareTo(other: Part): Int = when (other) {
                is Numeric -> value.compareTo(other.value)
                is Qualifier -> {
                    val r = qualifierRank(other.label.lowercase())
                    // Final/GA/Release/empty rank as >= Numeric 0 edge; pre-release qualifiers < numeric
                    if (r < 7) 1 else -1
                }
            }
        }

        data class Qualifier(val label: String) : Part() {
            private val rank: Int = qualifierRank(label.lowercase())

            override fun compareTo(other: Part): Int = when (other) {
                is Numeric -> -other.compareTo(this)
                is Qualifier -> {
                    val r = rank.compareTo(other.rank)
                    if (r != 0) r else label.lowercase().compareTo(other.label.lowercase())
                }
            }
        }
    }

    override fun compareTo(other: MavenVersion): Int {
        val max = maxOf(parts.size, other.parts.size)
        for (i in 0 until max) {
            val a = parts.getOrNull(i)
            val b = other.parts.getOrNull(i)
            if (a == null && b == null) return 0
            if (a == null) {
                return if (b is Part.Qualifier && qualifierRank(b.label.lowercase()) < 7) 1 else -1
            }
            if (b == null) {
                return if (a is Part.Qualifier && qualifierRank(a.label.lowercase()) < 7) -1 else 1
            }
            val cmp = a.compareTo(b)
            if (cmp != 0) return cmp
        }
        return 0
    }

    override fun equals(other: Any?): Boolean =
        other is MavenVersion && compareTo(other) == 0

    override fun hashCode(): Int = parts.fold(0) { acc, part ->
        val elemHash = when (part) {
            is Part.Numeric -> part.value.hashCode()
            is Part.Qualifier -> qualifierRank(part.label.lowercase()) * 31
        }
        acc * 31 + elemHash
    }

    override fun toString(): String = normalized

    companion object {
        private fun qualifierRank(q: String): Int = when {
            q.startsWith("dev") -> 1
            q.startsWith("alpha") || q == "a" -> 2
            q.startsWith("beta") || q == "b" -> 3
            q.startsWith("milestone") || q == "m" -> 4
            q.startsWith("rc") || q.startsWith("cr") -> 5
            q.contains("snapshot") -> 6
            q.isEmpty() || q == "ga" || q == "final" || q == "release" -> 7
            q.startsWith("sp") -> 8
            else -> 9
        }

        private fun parseParts(v: String): List<Part> {
            // Strip SemVer build metadata (+build.123) while keeping version ranges/dots
            val noBuild = v.substringBefore('+')
            if (noBuild.isEmpty()) return emptyList()
            val result = mutableListOf<Part>()
            val token = StringBuilder()
            var inDigits: Boolean? = null

            fun flush() {
                if (token.isEmpty()) return
                val str = token.toString()
                token.clear()
                val num = str.toLongOrNull()
                if (num != null) {
                    result.add(Part.Numeric(num))
                } else {
                    val lower = str.lowercase()
                    if (lower != "final" && lower != "ga" && lower != "release") {
                        result.add(Part.Qualifier(lower))
                    }
                }
            }

            for (ch in noBuild) {
                when {
                    ch == '.' || ch == '-' || ch == '_' -> {
                        flush()
                        inDigits = null
                    }
                    ch.isDigit() -> {
                        if (inDigits == false) flush()
                        inDigits = true
                        token.append(ch)
                    }
                    else -> {
                        if (inDigits == true) flush()
                        inDigits = false
                        token.append(ch)
                    }
                }
            }
            flush()
            return result
        }
    }
}

object VersionRangeResolver {
    fun isRange(constraint: String): Boolean {
        val c = constraint.trim()
        return c.startsWith("[") ||
            c.startsWith("(") ||
            c.endsWith("+") ||
            c == "LATEST" ||
            c == "RELEASE" ||
            c == "latest.release" ||
            c == "latest.integration"
    }

    fun matches(version: String, constraint: String): Boolean {
        val c = constraint.trim()
        if (c.isEmpty() || c == "+" || c == "LATEST" || c == "RELEASE" ||
            c == "latest.release" || c == "latest.integration"
        ) return true

        if (c.endsWith("+")) {
            val prefix = c.dropLast(1).trimEnd('.')
            return version == prefix || version.startsWith("$prefix.")
        }

        if ((c.startsWith("[") || c.startsWith("(")) && (c.endsWith("]") || c.endsWith(")"))) {
            // Supports comma-separated intervals as well as union ranges like "[1.0,2.0)"
            val inclusiveMin = c.startsWith("[")
            val inclusiveMax = c.endsWith("]")
            val inner = c.substring(1, c.length - 1)
            val bounds = inner.split(",").map { it.trim() }
            if (bounds.size == 1) {
                return MavenVersion(version).compareTo(MavenVersion(bounds[0])) == 0
            }
            val minBound = bounds[0]
            val maxBound = bounds[1]
            val mv = MavenVersion(version)
            if (minBound.isNotEmpty()) {
                val cmpMin = mv.compareTo(MavenVersion(minBound))
                if (if (inclusiveMin) cmpMin < 0 else cmpMin <= 0) return false
            }
            if (maxBound.isNotEmpty()) {
                val cmpMax = mv.compareTo(MavenVersion(maxBound))
                if (if (inclusiveMax) cmpMax > 0 else cmpMax >= 0) return false
            }
            return true
        }

        return MavenVersion(version).compareTo(MavenVersion(c)) == 0
    }

    fun selectBest(candidates: List<String>, constraint: String): String? {
        val c = constraint.trim()
        val matching = candidates.filter { matches(it, c) }
        return matching.maxWithOrNull { a, b -> MavenVersion(a).compareTo(MavenVersion(b)) }
    }
}

data class RichVersionConstraint(
    val strictly: String? = null,
    val require: String? = null,
    val prefer: String? = null,
    val rejects: List<String> = emptyList()
) {
    fun effectiveConstraint(): String = strictly ?: require ?: prefer ?: "+"

    fun isRejected(version: String): Boolean =
        rejects.any { VersionRangeResolver.matches(version, it) }

    fun selectVersion(
        available: List<String>,
        latest: String? = null,
        release: String? = null
    ): String? {
        val pool = available.filter { !isRejected(it) }
        if (pool.isEmpty()) {
            // Check explicit concrete strictly/require/prefer if metadata pool was empty
            val direct = strictly ?: require ?: prefer
            if (direct != null && !VersionRangeResolver.isRange(direct) && !isRejected(direct)) return direct
            return null
        }

        strictly?.let { s ->
            val match = VersionRangeResolver.selectBest(pool, s)
            if (match != null) return match
        }
        prefer?.let { p ->
            val match = VersionRangeResolver.selectBest(pool, p)
            if (match != null) return match
        }
        val effective = require ?: "+"
        if (effective == "RELEASE" && !release.isNullOrBlank() && !isRejected(release)) return release
        if (effective == "LATEST" && !latest.isNullOrBlank() && !isRejected(latest)) return latest

        return VersionRangeResolver.selectBest(pool, effective)
            ?: release?.takeIf { !isRejected(it) }
            ?: latest?.takeIf { !isRejected(it) }
    }
}
