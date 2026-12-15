package com.example.appagent.dependency

import com.example.appagent.logger.AppAgentLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.coroutines.cancellation.CancellationException

data class FetchResult<T>(
    val success: Boolean,
    val httpCode: Int = 0,
    val data: T? = null,
    val error: String? = null
) {
    val isNotFound: Boolean get() = httpCode == 404
}

class HttpFetcher {
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    fun getTextWithStatus(url: String): FetchResult<String> {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "AppAgent/1.0")
            .get()
            .build()
        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                if (resp.code == 404) {
                    FetchResult(success = false, httpCode = 404, error = "HTTP 404 for $url")
                } else {
                    throw HttpStatusException(resp.code, "HTTP ${resp.code} for $url")
                }
            } else {
                val body = resp.body?.string()
                FetchResult(success = body != null, httpCode = resp.code, data = body)
            }
        }
    }

    fun getText(url: String): String? = getTextWithStatus(url).data

    fun fetchBytes(url: String): ByteArray {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "AppAgent/1.0")
            .get()
            .build()
        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw HttpStatusException(resp.code, "HTTP ${resp.code} for $url")
            }
            resp.body?.bytes() ?: throw IOException("Empty body for $url")
        }
    }

    fun headExists(url: String): Boolean {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "AppAgent/1.0")
            .head()
            .build()
        return try {
            client.newCall(req).execute().use { it.isSuccessful }
        } catch (_: Exception) {
            false
        }
    }

    fun downloadToFile(url: String, targetFile: File): Long {
        targetFile.parentFile?.mkdirs()
        val partFile = File(targetFile.parentFile, "${targetFile.name}.part")
        val existingBytes = if (partFile.exists() && partFile.length() > 0L) partFile.length() else 0L

        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", "AppAgent/1.0")
            .get()
        if (existingBytes > 0L) {
            reqBuilder.header("Range", "bytes=$existingBytes-")
        }

        client.newCall(reqBuilder.build()).execute().use { resp ->
            if (resp.code == 416 && existingBytes > 0L) {
                // Server says range unsatisfiable -> restart cleanly
                partFile.delete()
                return downloadToFile(url, targetFile)
            }
            if (!resp.isSuccessful) {
                throw HttpStatusException(resp.code, "HTTP ${resp.code} downloading $url")
            }
            val isPartial = resp.code == 206 && existingBytes > 0L
            val body = resp.body ?: throw IOException("Empty response body for $url")
            var written = if (isPartial) existingBytes else 0L
            body.byteStream().use { input ->
                FileOutputStream(partFile, isPartial).use { output ->
                    val buf = ByteArray(16 * 1024)
                    var read: Int
                    while (input.read(buf).also { read = it } != -1) {
                        output.write(buf, 0, read)
                        written += read
                    }
                    output.flush()
                }
            }
            atomicMove(partFile, targetFile)
            return written
        }
    }
}

class HttpStatusException(val statusCode: Int, message: String) : IOException(message)

class HttpFetcherResilient(
    private val delegate: HttpFetcher = HttpFetcher(),
    private val maxAttempts: Int = 3
) {
    suspend fun getTextWithStatus(url: String): FetchResult<String> = withContext(Dispatchers.IO) {
        var lastError: Throwable? = null
        var backoffMs = 400L
        for (attempt in 1..maxAttempts) {
            try {
                return@withContext delegate.getTextWithStatus(url)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: HttpStatusException) {
                if (e.statusCode == 404 || e.statusCode == 400 || e.statusCode == 403 || e.statusCode == 401) {
                    return@withContext FetchResult(success = false, httpCode = e.statusCode, error = e.message)
                }
                lastError = e
            } catch (e: IOException) {
                lastError = e
            }
            if (attempt < maxAttempts) {
                delay(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(4000L)
            }
        }
        AppAgentLogger.w("HttpFetcher", "Failed text fetch after $maxAttempts attempts: $url (${lastError?.message})")
        FetchResult(success = false, httpCode = 0, error = lastError?.message ?: "Network error")
    }

    suspend fun getText(url: String): String? = getTextWithStatus(url).data

    suspend fun fetchBytesFromAny(urls: List<String>): Pair<String, ByteArray>? = withContext(Dispatchers.IO) {
        for (url in urls) {
            try {
                return@withContext url to delegate.fetchBytes(url)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // Try next mirror
            }
        }
        null
    }

    suspend fun downloadToFile(url: String, targetFile: File): Long = withContext(Dispatchers.IO) {
        var lastError: Throwable? = null
        var backoffMs = 500L
        for (attempt in 1..maxAttempts) {
            try {
                return@withContext delegate.downloadToFile(url, targetFile)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: HttpStatusException) {
                if (e.statusCode == 404 || e.statusCode == 400 || e.statusCode == 403 || e.statusCode == 401) {
                    throw e
                }
                lastError = e
            } catch (e: IOException) {
                lastError = e
            }
            if (attempt < maxAttempts) {
                delay(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(5000L)
            }
        }
        throw lastError ?: IOException("Failed to download $url")
    }
}

internal fun atomicMove(tmp: File, targetFile: File) {
    targetFile.parentFile?.mkdirs()
    if (targetFile.exists()) targetFile.delete()
    if (!tmp.renameTo(targetFile)) {
        tmp.copyTo(targetFile, overwrite = true)
        tmp.delete()
    }
}

internal fun atomicWriteText(targetFile: File, text: String) {
    targetFile.parentFile?.mkdirs()
    val tmp = File(targetFile.parentFile, "${targetFile.name}.tmp.${System.nanoTime()}")
    try {
        tmp.writeText(text, Charsets.UTF_8)
        atomicMove(tmp, targetFile)
    } finally {
        if (tmp.exists()) tmp.delete()
    }
}

class CacheLayout(val rootDir: File) {
    private val locks = ConcurrentHashMap<String, ReentrantLock>()

    val artifactsDir: File get() = File(rootDir, "artifacts").apply { mkdirs() }
    val pomsDir: File get() = File(rootDir, "poms").apply { mkdirs() }
    val modulesDir: File get() = File(rootDir, "modules").apply { mkdirs() }
    val metadataDir: File get() = File(rootDir, "metadata").apply { mkdirs() }
    val extractedAarsDir: File get() = File(rootDir, "extracted_aars").apply { mkdirs() }
    val graphsDir: File get() = File(rootDir, "graphs").apply { mkdirs() }
    val verificationFile: File get() = File(rootDir, "verification-metadata.json")

    fun lockFor(key: String): ReentrantLock = locks.computeIfAbsent(key) { ReentrantLock() }

    fun artifactFile(
        groupId: String,
        artifactId: String,
        version: String,
        type: ArtifactType,
        classifier: String? = null
    ): File {
        val ext = when (type) {
            ArtifactType.AAR -> "aar"
            ArtifactType.JAR, ArtifactType.UNKNOWN -> "jar"
            ArtifactType.POM -> "pom"
        }
        val clsPart = if (classifier.isNullOrBlank()) "" else "-$classifier"
        return File(artifactsDir, "${groupId.replace('.', '/')}/$artifactId/$version/$artifactId-$version$clsPart.$ext")
    }

    fun pomFile(groupId: String, artifactId: String, version: String): File =
        File(pomsDir, "${groupId.replace('.', '/')}/$artifactId/$version/$artifactId-$version.pom")

    fun moduleFile(groupId: String, artifactId: String, version: String): File =
        File(modulesDir, "${groupId.replace('.', '/')}/$artifactId/$version/$artifactId-$version.module")

    fun moduleMissingMarker(groupId: String, artifactId: String, version: String): File =
        File(modulesDir, "${groupId.replace('.', '/')}/$artifactId/$version/.no-module")

    fun mavenMetadataFile(groupId: String, artifactId: String): File =
        File(metadataDir, "${groupId.replace('.', '/')}/$artifactId/maven-metadata.xml")

    fun snapshotMetadataFile(groupId: String, artifactId: String, version: String): File =
        File(metadataDir, "${groupId.replace('.', '/')}/$artifactId/$version/maven-metadata.xml")

    fun extractedAarDir(groupId: String, artifactId: String, version: String): File =
        File(extractedAarsDir, "${groupId.replace('.', '_')}_${artifactId}_$version")
}

class DependencyCache(val layout: CacheLayout) {
    fun getCachedArtifact(
        groupId: String,
        artifactId: String,
        version: String,
        type: ArtifactType,
        classifier: String? = null
    ): File? {
        val f = layout.artifactFile(groupId, artifactId, version, type, classifier)
        return if (f.exists() && f.isFile && f.length() > 0) f else null
    }

    fun findArtifact(
        groupId: String,
        artifactId: String,
        version: String,
        preferredType: ArtifactType,
        classifier: String? = null
    ): Pair<File, ArtifactType>? {
        val candidates = listOf(preferredType, ArtifactType.AAR, ArtifactType.JAR).distinct()
        for (t in candidates) {
            val f = getCachedArtifact(groupId, artifactId, version, t, classifier)
            if (f != null) return f to t
        }
        return null
    }

    fun storeFromFile(
        source: File,
        groupId: String,
        artifactId: String,
        version: String,
        type: ArtifactType,
        classifier: String? = null
    ): File {
        val target = layout.artifactFile(groupId, artifactId, version, type, classifier)
        val lock = layout.lockFor("art:$groupId:$artifactId:$version:${classifier.orEmpty()}:$type")
        lock.lock()
        try {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "${target.name}.tmp.${System.nanoTime()}")
            source.copyTo(tmp, overwrite = true)
            atomicMove(tmp, target)
            return target
        } finally {
            lock.unlock()
        }
    }

    fun getCachedPom(groupId: String, artifactId: String, version: String): String? {
        val f = layout.pomFile(groupId, artifactId, version)
        return if (f.exists() && f.length() > 0) runCatching { f.readText(Charsets.UTF_8) }.getOrNull() else null
    }

    fun putCachedPom(groupId: String, artifactId: String, version: String, content: String) {
        val f = layout.pomFile(groupId, artifactId, version)
        val lock = layout.lockFor("pom:$groupId:$artifactId:$version")
        lock.lock()
        try {
            atomicWriteText(f, content)
        } finally {
            lock.unlock()
        }
    }

    fun getCachedModule(groupId: String, artifactId: String, version: String): String? {
        val f = layout.moduleFile(groupId, artifactId, version)
        return if (f.exists() && f.length() > 0) runCatching { f.readText(Charsets.UTF_8) }.getOrNull() else null
    }

    fun putCachedModule(groupId: String, artifactId: String, version: String, content: String) {
        val f = layout.moduleFile(groupId, artifactId, version)
        val lock = layout.lockFor("mod:$groupId:$artifactId:$version")
        lock.lock()
        try {
            atomicWriteText(f, content)
            layout.moduleMissingMarker(groupId, artifactId, version).delete()
        } finally {
            lock.unlock()
        }
    }

    fun isModuleMarkedMissing(groupId: String, artifactId: String, version: String, ttlMs: Long = 7L * 24 * 3600_000L): Boolean {
        val marker = layout.moduleMissingMarker(groupId, artifactId, version)
        if (!marker.exists()) return false
        return System.currentTimeMillis() - marker.lastModified() < ttlMs
    }

    fun markModuleMissing(groupId: String, artifactId: String, version: String) {
        runCatching {
            val marker = layout.moduleMissingMarker(groupId, artifactId, version)
            atomicWriteText(marker, "404")
        }
    }

    fun evictArtifact(
        groupId: String,
        artifactId: String,
        version: String,
        type: ArtifactType,
        classifier: String? = null
    ) {
        val target = layout.artifactFile(groupId, artifactId, version, type, classifier)
        if (target.exists()) target.delete()
        val part = File(target.parentFile, "${target.name}.part")
        if (part.exists()) part.delete()
    }

    fun clearAll() {
        layout.rootDir.deleteRecursively()
        layout.rootDir.mkdirs()
    }
}

class RepositoryManager(
    initialRepos: List<Repository> = DEFAULT_REPOSITORIES
) {
    private val repos = mutableListOf<Repository>()
    @Volatile
    private var cachedActive: List<Repository>? = null

    init {
        initialRepos.forEach { repo ->
            val norm = repo.copy(baseUrl = repo.normalizedBaseUrl())
            if (repos.none { it.id.equals(norm.id, ignoreCase = true) || it.normalizedBaseUrl() == norm.normalizedBaseUrl() }) {
                repos.add(norm)
            }
        }
        repos.sortBy { it.priority }
    }

    @Synchronized
    fun all(): List<Repository> = repos.sortedBy { it.priority }.toList()

    @Synchronized
    fun active(): List<Repository> {
        cachedActive?.let { return it }
        return repos.filter { it.enabled }.sortedBy { it.priority }.also { cachedActive = it }
    }

    fun getRepositories(): List<Repository> = active()

    @Synchronized
    fun get(id: String): Repository? =
        repos.firstOrNull { it.id.equals(id.trim(), ignoreCase = true) }

    @Synchronized
    fun add(repo: Repository): Boolean {
        val url = repo.normalizedBaseUrl()
        if (!url.startsWith("http://") && !url.startsWith("https://")) return false
        val id = repo.id.trim().ifBlank { return false }
        if (repos.any { it.id.equals(id, ignoreCase = true) || it.normalizedBaseUrl().equals(url, ignoreCase = true) }) {
            return false
        }
        repos.add(repo.copy(id = id, baseUrl = url))
        invalidateAndSort()
        return true
    }

    @Synchronized
    fun addRepository(repo: Repository) {
        add(repo)
    }

    @Synchronized
    fun addCustom(name: String, url: String, priority: Int = 50): Repository? {
        val cleanUrl = url.trim().trimEnd('/')
        if (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://")) return null
        val slug = name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifEmpty { "custom" }
        var id = "custom_$slug"
        var n = 2
        while (repos.any { it.id.equals(id, ignoreCase = true) }) {
            id = "custom_${slug}_$n"
            n++
        }
        val repo = Repository(
            id = id,
            name = name.trim().ifEmpty { cleanUrl },
            baseUrl = cleanUrl,
            type = Repository.inferType(id, cleanUrl),
            priority = priority,
            enabled = true
        )
        return if (add(repo)) repo else null
    }

    @Synchronized
    fun update(
        id: String,
        name: String? = null,
        url: String? = null,
        priority: Int? = null,
        enabled: Boolean? = null
    ): Repository? {
        val idx = repos.indexOfFirst { it.id.equals(id.trim(), ignoreCase = true) }
        if (idx < 0) return null
        val current = repos[idx]
        val newUrl = url?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() } ?: current.baseUrl
        if (!newUrl.startsWith("http://") && !newUrl.startsWith("https://")) return null
        val updated = current.copy(
            name = name?.trim()?.takeIf { it.isNotEmpty() } ?: current.name,
            baseUrl = newUrl,
            type = if (url != null) Repository.inferType(current.id, newUrl) else current.type,
            priority = priority ?: current.priority,
            enabled = enabled ?: current.enabled
        )
        repos[idx] = updated
        invalidateAndSort()
        return updated
    }

    @Synchronized
    fun remove(id: String): Boolean {
        val removed = repos.removeAll { it.id.equals(id.trim(), ignoreCase = true) }
        if (removed) invalidateAndSort()
        return removed
    }

    @Synchronized
    fun setEnabled(id: String, enabled: Boolean): Boolean {
        return update(id = id, enabled = enabled) != null
    }

    @Synchronized
    fun updatePriority(id: String, newPriority: Int): Boolean {
        return update(id = id, priority = newPriority) != null
    }

    @Synchronized
    fun moveUp(id: String): Boolean {
        val sorted = repos.sortedBy { it.priority }
        val idx = sorted.indexOfFirst { it.id.equals(id.trim(), ignoreCase = true) }
        if (idx <= 0) return false
        val target = sorted[idx]
        val prev = sorted[idx - 1]
        val targetIdx = repos.indexOfFirst { it.id == target.id }
        val prevIdx = repos.indexOfFirst { it.id == prev.id }
        val targetPrio = if (target.priority == prev.priority) target.priority else prev.priority
        val prevPrio = if (target.priority == prev.priority) prev.priority + 1 else target.priority
        repos[targetIdx] = target.copy(priority = targetPrio)
        repos[prevIdx] = prev.copy(priority = prevPrio)
        invalidateAndSort()
        return true
    }

    @Synchronized
    fun moveDown(id: String): Boolean {
        val sorted = repos.sortedBy { it.priority }
        val idx = sorted.indexOfFirst { it.id.equals(id.trim(), ignoreCase = true) }
        if (idx < 0 || idx >= sorted.lastIndex) return false
        val target = sorted[idx]
        val next = sorted[idx + 1]
        val targetIdx = repos.indexOfFirst { it.id == target.id }
        val nextIdx = repos.indexOfFirst { it.id == next.id }
        val targetPrio = if (target.priority == next.priority) next.priority + 1 else next.priority
        val nextPrio = if (target.priority == next.priority) target.priority else target.priority
        repos[targetIdx] = target.copy(priority = targetPrio)
        repos[nextIdx] = next.copy(priority = nextPrio)
        invalidateAndSort()
        return true
    }

    @Synchronized
    fun resetToDefaults() {
        repos.clear()
        repos.addAll(DEFAULT_REPOSITORIES)
        invalidateAndSort()
    }

    @Synchronized
    fun signature(): List<String> = repos
        .sortedBy { it.priority }
        .map { "${it.id}|${it.normalizedBaseUrl()}|${it.priority}|${it.enabled}" }

    @Synchronized
    fun toJsonArray(): JSONArray = JSONArray().apply {
        all().forEach { put(it.toJson()) }
    }

    private fun invalidateAndSort() {
        repos.sortBy { it.priority }
        cachedActive = null
    }

    companion object {
        val DEFAULT_REPOSITORIES = Repository.DEFAULTS

        fun fromRepositories(repositories: List<Repository>): RepositoryManager =
            RepositoryManager(repositories)

        fun fromIds(ids: List<String>): RepositoryManager {
            val chosen = mutableListOf<Repository>()
            ids.forEachIndexed { idx, raw ->
                Repository.fromLegacyString(raw, idx)?.let { chosen.add(it) }
            }
            return RepositoryManager(chosen)
        }

        fun fromJsonArray(arr: JSONArray): RepositoryManager {
            val list = mutableListOf<Repository>()
            for (i in 0 until arr.length()) {
                val elem = arr.opt(i)
                when (elem) {
                    is JSONObject -> Repository.fromJson(elem, i)?.let { list.add(it) }
                    is String -> Repository.fromLegacyString(elem, i)?.let { list.add(it) }
                }
            }
            return RepositoryManager(list)
        }
    }
}

class ModuleCacheManager(
    val layout: CacheLayout,
    val cache: DependencyCache,
    val fetcher: HttpFetcherResilient,
    val repositoryManager: RepositoryManager
) {
    suspend fun fetchPom(groupId: String, artifactId: String, version: String): Pair<String, String>? {
        val cached = cache.getCachedPom(groupId, artifactId, version)
        if (cached != null) {
            val hint = findRepoHint(groupId)
            if (hint != null) return cached to hint
        }
        for (repo in orderedReposForGroup(groupId)) {
            val url = repo.pomUrl(groupId, artifactId, version)
            val res = fetcher.getTextWithStatus(url)
            val content = res.data
            if (content != null && content.contains("<project")) {
                cache.putCachedPom(groupId, artifactId, version, content)
                return content to repo.normalizedBaseUrl()
            }
        }
        return if (cached != null) cached to "" else null
    }

    suspend fun fetchGradleModule(groupId: String, artifactId: String, version: String): Pair<String, String>? {
        val cached = cache.getCachedModule(groupId, artifactId, version)
        if (cached != null) {
            return cached to (findRepoHint(groupId) ?: "")
        }
        if (cache.isModuleMarkedMissing(groupId, artifactId, version)) {
            return null
        }
        var sawAnyNetworkSuccessOr404 = false
        var allNotFound = true
        for (repo in orderedReposForGroup(groupId)) {
            val url = repo.moduleUrl(groupId, artifactId, version)
            val res = fetcher.getTextWithStatus(url)
            val content = res.data
            if (content != null && content.trimStart().startsWith("{")) {
                cache.putCachedModule(groupId, artifactId, version, content)
                return content to repo.normalizedBaseUrl()
            }
            if (res.isNotFound) {
                sawAnyNetworkSuccessOr404 = true
            } else {
                allNotFound = false
            }
        }
        if (sawAnyNetworkSuccessOr404 && allNotFound) {
            cache.markModuleMissing(groupId, artifactId, version)
        }
        return null
    }

    suspend fun fetchMavenMetadata(groupId: String, artifactId: String): String? {
        val f = layout.mavenMetadataFile(groupId, artifactId)
        if (f.exists() && System.currentTimeMillis() - f.lastModified() < 6 * 3600_000L) {
            return runCatching { f.readText(Charsets.UTF_8) }.getOrNull()
        }
        for (repo in orderedReposForGroup(groupId)) {
            val url = repo.metadataUrl(groupId, artifactId)
            val content = fetcher.getText(url)
            if (content != null && content.contains("<metadata")) {
                atomicWriteText(f, content)
                return content
            }
        }
        return if (f.exists()) runCatching { f.readText(Charsets.UTF_8) }.getOrNull() else null
    }

    suspend fun fetchSnapshotMetadata(groupId: String, artifactId: String, version: String, preferredRepoUrl: String? = null): Pair<String, String>? {
        val f = layout.snapshotMetadataFile(groupId, artifactId, version)
        if (f.exists() && System.currentTimeMillis() - f.lastModified() < 2 * 3600_000L) {
            val cached = runCatching { f.readText(Charsets.UTF_8) }.getOrNull()
            if (cached != null) return cached to (preferredRepoUrl ?: findRepoHint(groupId) ?: "")
        }
        val active = orderedReposForGroup(groupId)
        val repos = if (preferredRepoUrl.isNullOrBlank()) {
            active
        } else {
            val normPref = preferredRepoUrl.trimEnd('/')
            active.sortedBy { if (it.normalizedBaseUrl() == normPref) -1 else it.priority }
        }
        for (repo in repos) {
            val url = repo.snapshotMetadataUrl(groupId, artifactId, version)
            val content = fetcher.getText(url)
            if (content != null && content.contains("<metadata")) {
                atomicWriteText(f, content)
                return content to repo.normalizedBaseUrl()
            }
        }
        return null
    }

    private fun orderedReposForGroup(groupId: String): List<Repository> {
        val active = repositoryManager.active()
        return when {
            groupId.startsWith("com.github.") -> active.sortedBy { if (it.type == RepositoryType.JITPACK) -1 else it.priority }
            groupId.startsWith("androidx.") || groupId.startsWith("com.google.android") ->
                active.sortedBy { if (it.type == RepositoryType.GOOGLE_MAVEN) -1 else it.priority }
            else -> active
        }
    }

    private fun findRepoHint(groupId: String): String? =
        orderedReposForGroup(groupId).firstOrNull()?.normalizedBaseUrl()
}

class VerificationMetadata(
    private val file: File,
    private val strictVerification: Boolean = false
) {
    private val lock = Any()
    private val verifiedHashes = mutableMapOf<String, String>()

    init {
        load()
    }

    private fun load() {
        if (!file.exists()) return
        runCatching {
            val obj = JSONObject(file.readText(Charsets.UTF_8))
            val map = obj.optJSONObject("artifacts") ?: return
            map.keys().forEach { key ->
                verifiedHashes[key] = map.optString(key)
            }
        }
    }

    fun verifyOrRecord(coordinate: String, artifactFile: File): Boolean {
        val actual = sha256(artifactFile)
        synchronized(lock) {
            val expected = verifiedHashes[coordinate]
            if (expected != null && expected.isNotEmpty()) {
                val match = expected.equals(actual, ignoreCase = true)
                if (!match && !strictVerification) {
                    AppAgentLogger.w("VerificationMetadata", "Checksum changed for $coordinate (lenient mode: updating)")
                    verifiedHashes[coordinate] = actual
                    saveLocked()
                    return true
                }
                return match
            }
            verifiedHashes[coordinate] = actual
            saveLocked()
            return true
        }
    }

    fun getSha256(artifactFile: File): String = sha256(artifactFile)

    private fun saveLocked() {
        runCatching {
            val root = JSONObject()
            val artifactsObj = JSONObject()
            verifiedHashes.forEach { (k, v) -> artifactsObj.put(k, v) }
            root.put("artifacts", artifactsObj)
            atomicWriteText(file, root.toString(2))
        }
    }

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(16 * 1024)
            var read: Int
            while (input.read(buf).also { read = it } != -1) {
                md.update(buf, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}

data class GraphCacheKey(
    val requests: List<String>,
    val minSdk: Int,
    val repos: List<String>,
    val conflictStrategy: String = ConflictStrategy.HIGHEST_WINS.name,
    val extraSalt: String = "v3-repo-aware"
) {
    fun toHash(): String {
        val raw = "${requests.sorted().joinToString("|")}::$minSdk::${repos.joinToString(",")}::$conflictStrategy::$extraSalt"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}

data class SerializableGraph(
    val artifacts: List<ResolvedArtifact>,
    val conflicts: List<VersionConflict>,
    val warnings: List<String>,
    val cachedAtMs: Long
)

class GraphCacheStore(private val graphsDir: File) {
    init {
        if (!graphsDir.exists()) graphsDir.mkdirs()
    }

    fun clearAll() {
        graphsDir.listFiles()?.forEach { it.deleteRecursively() }
        if (!graphsDir.exists()) graphsDir.mkdirs()
    }

    fun get(key: GraphCacheKey, ttlMs: Long = 24 * 3600_000L): SerializableGraph? {
        val file = File(graphsDir, "${key.toHash()}.json")
        if (!file.exists()) return null
        if (System.currentTimeMillis() - file.lastModified() > ttlMs) return null
        return runCatching {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val artifacts = mutableListOf<ResolvedArtifact>()
            val arr = root.optJSONArray("artifacts") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val deps = mutableListOf<DependencyRequest>()
                val depsArr = o.optJSONArray("transitiveDeps") ?: JSONArray()
                for (dIdx in 0 until depsArr.length()) {
                    val dObj = depsArr.getJSONObject(dIdx)
                    deps.add(
                        DependencyRequest(
                            groupId = dObj.getString("groupId"),
                            artifactId = dObj.getString("artifactId"),
                            versionConstraint = dObj.optString("versionConstraint"),
                            scope = Scope.valueOf(dObj.optString("scope", "COMPILE")),
                            classifier = dObj.optString("classifier").takeIf { it.isNotEmpty() },
                            requestedBy = dObj.optString("requestedBy", "cache")
                        )
                    )
                }
                artifacts.add(
                    ResolvedArtifact(
                        groupId = o.getString("groupId"),
                        artifactId = o.getString("artifactId"),
                        version = o.getString("version"),
                        type = ArtifactType.valueOf(o.getString("type")),
                        scope = Scope.valueOf(o.getString("scope")),
                        repositoryUrl = o.optString("repositoryUrl"),
                        sha256 = o.optString("sha256").takeIf { it.isNotEmpty() },
                        transitiveDeps = deps,
                        isProvidedOnly = o.optBoolean("isProvidedOnly", false),
                        classifier = o.optString("classifier").takeIf { it.isNotEmpty() }
                    )
                )
            }
            val conflicts = mutableListOf<VersionConflict>()
            val cArr = root.optJSONArray("conflicts") ?: JSONArray()
            for (i in 0 until cArr.length()) {
                val o = cArr.getJSONObject(i)
                val reqs = mutableListOf<String>()
                val rArr = o.optJSONArray("requestedVersions") ?: JSONArray()
                for (j in 0 until rArr.length()) reqs.add(rArr.getString(j))
                conflicts.add(
                    VersionConflict(
                        groupId = o.getString("groupId"),
                        artifactId = o.getString("artifactId"),
                        requestedVersions = reqs,
                        selectedVersion = o.getString("selectedVersion"),
                        strategy = o.getString("strategy")
                    )
                )
            }
            val warnings = mutableListOf<String>()
            val wArr = root.optJSONArray("warnings") ?: JSONArray()
            for (i in 0 until wArr.length()) warnings.add(wArr.getString(i))
            SerializableGraph(artifacts, conflicts, warnings, root.optLong("cachedAtMs", 0L))
        }.getOrNull()
    }

    fun put(key: GraphCacheKey, graph: ResolutionGraph) {
        runCatching {
            val file = File(graphsDir, "${key.toHash()}.json")
            val root = JSONObject()
            root.put("cachedAtMs", System.currentTimeMillis())
            val arr = JSONArray()
            graph.resolvedArtifacts.forEach { a ->
                val depsArr = JSONArray()
                a.transitiveDeps.forEach { d ->
                    depsArr.put(
                        JSONObject()
                            .put("groupId", d.groupId)
                            .put("artifactId", d.artifactId)
                            .put("versionConstraint", d.versionConstraint)
                            .put("scope", d.scope.name)
                            .put("classifier", d.classifier ?: "")
                            .put("requestedBy", d.requestedBy)
                    )
                }
                arr.put(
                    JSONObject()
                        .put("groupId", a.groupId)
                        .put("artifactId", a.artifactId)
                        .put("version", a.version)
                        .put("type", a.type.name)
                        .put("scope", a.scope.name)
                        .put("repositoryUrl", a.repositoryUrl)
                        .put("sha256", a.sha256 ?: "")
                        .put("isProvidedOnly", a.isProvidedOnly)
                        .put("classifier", a.classifier ?: "")
                        .put("transitiveDeps", depsArr)
                )
            }
            root.put("artifacts", arr)
            val cArr = JSONArray()
            graph.conflicts.forEach { c ->
                cArr.put(
                    JSONObject()
                        .put("groupId", c.groupId)
                        .put("artifactId", c.artifactId)
                        .put("requestedVersions", JSONArray(c.requestedVersions))
                        .put("selectedVersion", c.selectedVersion)
                        .put("strategy", c.strategy)
                )
            }
            root.put("conflicts", cArr)
            root.put("warnings", JSONArray(graph.warnings))
            atomicWriteText(file, root.toString())
        }
    }
}
