package com.example.appagent.cache

import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

object ContentHasher {
    fun sha256String(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = digest.digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun sha256File(file: File): String {
        if (!file.exists() || !file.isFile) return ""
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(16 * 1024)
        FileInputStream(file).use { fis ->
            var read: Int
            while (fis.read(buf).also { read = it } != -1) {
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun sha256Directory(dir: File): String {
        if (!dir.exists() || !dir.isDirectory) return ""
        val digest = MessageDigest.getInstance("SHA-256")
        dir.walkTopDown()
            .filter { it.isFile }
            .sortedBy { it.relativeTo(dir).path }
            .forEach { file ->
                val rel = file.relativeTo(dir).path.replace('\\', '/')
                digest.update(rel.toByteArray(Charsets.UTF_8))
                digest.update(file.length().toString().toByteArray(Charsets.UTF_8))
                digest.update(file.lastModified().toString().toByteArray(Charsets.UTF_8))
            }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

enum class CacheSource { HIT, MISS, DISABLED }

class BuildCacheStore(private val cacheRoot: File) {
    init {
        if (!cacheRoot.exists()) cacheRoot.mkdirs()
    }

    fun get(taskKey: String, fingerprint: String): File? {
        val marker = File(cacheRoot, "${ContentHasher.sha256String(taskKey)}.fp")
        if (!marker.exists()) return null
        val stored = runCatching { marker.readText(Charsets.UTF_8) }.getOrNull() ?: return null
        if (stored != fingerprint) return null
        val payload = File(cacheRoot, "${ContentHasher.sha256String(taskKey)}.dat")
        return if (payload.exists()) payload else null
    }

    fun put(taskKey: String, fingerprint: String, payloadProvider: (File) -> Unit) {
        val hash = ContentHasher.sha256String(taskKey)
        val payload = File(cacheRoot, "$hash.dat")
        val marker = File(cacheRoot, "$hash.fp")
        payloadProvider(payload)
        marker.writeText(fingerprint, Charsets.UTF_8)
    }

    fun invalidate(taskKey: String) {
        val hash = ContentHasher.sha256String(taskKey)
        File(cacheRoot, "$hash.fp").delete()
        File(cacheRoot, "$hash.dat").delete()
    }

    fun clearAll() {
        cacheRoot.deleteRecursively()
        cacheRoot.mkdirs()
    }
}

data class CachedTask(
    val name: String,
    val inputFingerprint: String,
    val source: CacheSource
)
