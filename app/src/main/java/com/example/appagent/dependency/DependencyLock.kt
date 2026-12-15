package com.example.appagent.dependency

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Project-local lockfile (.ide/dependencies.lock) for reproducible resolution and drift detection.
 */
object DependencyLock {
    private const val LOCK_FORMAT_VERSION = 1

    data class LockedArtifact(
        val groupId: String,
        val artifactId: String,
        val version: String,
        val type: String,
        val scope: String,
        val sha256: String?,
        val repositoryUrl: String
    ) {
        val coordinate: String get() = "$groupId:$artifactId:$version"
    }

    sealed class VerifyResult {
        data object Valid : VerifyResult()
        data class NoLockFile(val lockFile: File) : VerifyResult()
        data class Mismatch(val differences: List<String>) : VerifyResult()
    }

    fun lockFileFor(projectDir: File): File = File(projectDir, ".ide/dependencies.lock")

    fun write(projectDir: File, graph: ResolutionGraph): File {
        val file = lockFileFor(projectDir)
        file.parentFile?.mkdirs()
        val root = JSONObject()
        root.put("formatVersion", LOCK_FORMAT_VERSION)
        root.put("generatedAtMs", System.currentTimeMillis())

        val rootsArr = JSONArray()
        graph.rootRequests.sortedBy { it.coordinate }.forEach { r ->
            rootsArr.put(r.coordinate)
        }
        root.put("roots", rootsArr)

        val entriesArr = JSONArray()
        graph.resolvedArtifacts
            .sortedWith(compareBy({ it.groupId }, { it.artifactId }, { it.version }))
            .forEach { a ->
                entriesArr.put(
                    JSONObject()
                        .put("groupId", a.groupId)
                        .put("artifactId", a.artifactId)
                        .put("version", a.version)
                        .put("type", a.type.name)
                        .put("scope", a.scope.name)
                        .put("sha256", a.sha256 ?: "")
                        .put("repositoryUrl", a.repositoryUrl)
                )
            }
        root.put("artifacts", entriesArr)
        atomicWriteText(file, root.toString(2))
        return file
    }

    fun read(projectDir: File): List<LockedArtifact>? {
        val file = lockFileFor(projectDir)
        if (!file.exists() || file.length() == 0L) return null
        return runCatching {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val arr = root.optJSONArray("artifacts") ?: return@runCatching emptyList()
            val out = mutableListOf<LockedArtifact>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(
                    LockedArtifact(
                        groupId = o.getString("groupId"),
                        artifactId = o.getString("artifactId"),
                        version = o.getString("version"),
                        type = o.optString("type", ArtifactType.JAR.name),
                        scope = o.optString("scope", Scope.COMPILE.name),
                        sha256 = o.optString("sha256").takeIf { it.isNotBlank() },
                        repositoryUrl = o.optString("repositoryUrl")
                    )
                )
            }
            out
        }.getOrNull()
    }

    fun verify(projectDir: File, graph: ResolutionGraph): VerifyResult {
        val file = lockFileFor(projectDir)
        val locked = read(projectDir) ?: return VerifyResult.NoLockFile(file)
        val diffs = mutableListOf<String>()

        val lockedByKey = locked.associateBy { "${it.groupId}:${it.artifactId}" }
        val resolvedByKey = graph.resolvedArtifacts.associateBy { it.groupArtifactKey }

        lockedByKey.forEach { (key, exp) ->
            val act = resolvedByKey[key]
            when {
                act == null -> diffs.add("Removed from graph: ${exp.coordinate}")
                act.version != exp.version -> diffs.add("Version changed for $key: locked=${exp.version}, current=${act.version}")
                !exp.sha256.isNullOrBlank() && !act.sha256.isNullOrBlank() &&
                    !exp.sha256.equals(act.sha256, ignoreCase = true) -> {
                    diffs.add("Checksum mismatch for ${act.coordinate}: locked=${exp.sha256.take(12)}, current=${act.sha256.take(12)}")
                }
            }
        }
        resolvedByKey.forEach { (key, act) ->
            if (!lockedByKey.containsKey(key)) {
                diffs.add("Added to graph: ${act.coordinate}")
            }
        }

        return if (diffs.isEmpty()) VerifyResult.Valid else VerifyResult.Mismatch(diffs)
    }
}
