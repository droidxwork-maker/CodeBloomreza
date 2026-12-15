package com.example.file

import com.example.security.SecurityGuards
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class CodingProjectSummary(
    val name: String,
    val absolutePath: String,
    val fileCount: Int,
    val dirCount: Int,
    val totalBytes: Long,
    val lastModifiedMs: Long,
    val detectedStacks: List<String>
)

data class ProjectEntryInfo(
    val name: String,
    val relativePath: String,
    val absolutePath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModifiedMs: Long
)

data class ProjectFileReadResult(
    val projectName: String,
    val relativePath: String,
    val absolutePath: String,
    val totalLines: Int,
    val startLine: Int,
    val endLine: Int,
    val truncated: Boolean,
    val sizeBytes: Long,
    val numberedContent: String,
    val rawContentSlice: String
)

data class ProjectPatchSpec(
    val findText: String? = null,
    val replaceText: String? = null,
    val replaceAll: Boolean = false,
    val startLine: Int? = null,
    val endLine: Int? = null,
    val newText: String? = null
)

data class ProjectPatchResult(
    val projectName: String,
    val relativePath: String,
    val absolutePath: String,
    val appliedCount: Int,
    val sizeBytes: Long,
    val lineCount: Int,
    val backupPath: String?
)

data class ProjectGrepMatch(
    val relativePath: String,
    val lineNumber: Int,
    val lineSnippet: String
)

data class ProjectCopyMoveResult(
    val projectName: String,
    val sourceRel: String,
    val sourceAbs: String,
    val destRel: String,
    val destAbs: String,
    val sizeBytes: Long,
    val sourceSha256: String
)

data class ProjectExportResult(
    val projectName: String,
    val zipAbsolutePath: String,
    val zipSizeBytes: Long,
    val entryCount: Int
)

class CodingProjectRepository(
    private val fileRepo: FileAccessRepository
) {
    private val activeProjectsBySession = ConcurrentHashMap<String, String>()

    val projectsRootDir: File
        get() = fileRepo.codingProjectsRootDir.apply {
            if (!exists()) runCatching { mkdirs() }
        }

    fun getProjectsRootPath(): String = runCatching { projectsRootDir.canonicalPath }.getOrDefault(projectsRootDir.absolutePath)

    fun ensureProjectsRoot(): File = projectsRootDir

    fun getActiveProject(sessionKey: String): String? = activeProjectsBySession[sessionKey.ifBlank { DEFAULT_SESSION }]

    fun setActiveProject(sessionKey: String, projectName: String?) {
        val key = sessionKey.ifBlank { DEFAULT_SESSION }
        if (projectName.isNullOrBlank()) {
            activeProjectsBySession.remove(key)
        } else {
            activeProjectsBySession[key] = projectName
        }
    }

    fun resolveActiveOrNamedProject(explicitProjectName: String?, sessionKey: String): String {
        val raw = explicitProjectName?.trim().takeUnless { it.isNullOrEmpty() }
            ?: getActiveProject(sessionKey)
            ?: throw IllegalStateException(
                "No active coding project in this session. Call `project_create_or_open` first to enter a project inside ${getProjectsRootPath()}."
            )
        return sanitizeProjectName(raw)
    }

    suspend fun listAndSearchProjects(query: String? = null): List<CodingProjectSummary> = withContext(Dispatchers.IO) {
        val root = ensureProjectsRoot()
        if (!root.exists() || !root.isDirectory) return@withContext emptyList()
        val trimmedQuery = query?.trim().orEmpty()
        val dirs = root.listFiles()
            ?.filter { it.isDirectory && !it.name.startsWith(".") }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()

        val filtered = if (trimmedQuery.isBlank()) {
            dirs
        } else {
            dirs.filter { d ->
                d.name.contains(trimmedQuery, ignoreCase = true) ||
                    detectProjectStacks(d).any { it.contains(trimmedQuery, ignoreCase = true) }
            }
        }
        filtered.map { summarizeProject(it) }
    }

    suspend fun createOrOpenProject(
        projectName: String,
        createIfMissing: Boolean = true,
        sessionKey: String = DEFAULT_SESSION
    ): Pair<CodingProjectSummary, Boolean> = withContext(Dispatchers.IO) {
        val cleanName = sanitizeProjectName(projectName)
        val root = ensureProjectsRoot()
        val targetDir = SecurityGuards.resolveSafeWorkspaceFile(root, cleanName)
            ?: throw SecurityException("Invalid project name: $projectName")
        val existed = targetDir.exists() && targetDir.isDirectory
        if (!existed) {
            if (targetDir.exists() && !targetDir.isDirectory) {
                throw IllegalStateException("A file with name '$cleanName' already exists in Projects root.")
            }
            if (!createIfMissing) {
                throw IllegalStateException("Project '$cleanName' does not exist in ${root.absolutePath}.")
            }
            if (!targetDir.mkdirs() && !targetDir.exists()) {
                throw IllegalStateException("Unable to create project directory at ${targetDir.absolutePath}")
            }
        }
        setActiveProject(sessionKey, cleanName)
        summarizeProject(targetDir) to !existed
    }

    suspend fun getProjectTree(
        projectName: String,
        maxDepth: Int = 5,
        maxEntries: Int = 300
    ): Pair<String, Int> = withContext(Dispatchers.IO) {
        val projectDir = resolveExistingProjectDir(projectName)
        val lines = mutableListOf("${projectDir.name}/ (${projectDir.canonicalPath})")
        var count = 0

        fun walk(dir: File, prefix: String, depth: Int) {
            if (depth > maxDepth || count >= maxEntries) return
            val children = dir.listFiles()
                ?.filter { !isIgnoredHeavyDir(it) }
                ?.sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase() })
                .orEmpty()

            children.forEachIndexed { idx, child ->
                if (count >= maxEntries) return
                val isLast = idx == children.lastIndex
                val connector = if (isLast) "└── " else "├── "
                val sizeLabel = if (child.isDirectory) "/" else " (${formatBytes(child.length())})"
                lines.add("$prefix$connector${child.name}$sizeLabel")
                count++
                if (child.isDirectory) {
                    val nextPrefix = prefix + if (isLast) "    " else "│   "
                    walk(child, nextPrefix, depth + 1)
                }
            }
        }

        walk(projectDir, "", 1)
        if (count >= maxEntries) {
            lines.add("... [Tree truncated at $maxEntries entries]")
        }
        lines.joinToString("\n") to count
    }

    suspend fun listProjectDir(
        projectName: String,
        relativeDir: String = ""
    ): List<ProjectEntryInfo> = withContext(Dispatchers.IO) {
        val projectDir = resolveExistingProjectDir(projectName)
        val targetDir = resolveInsideProject(projectDir, relativeDir, allowProjectRoot = true)
        if (!targetDir.exists() || !targetDir.isDirectory) {
            throw IllegalStateException("Directory not found in project '$projectName': ${relativeDir.ifBlank { "." }}")
        }
        targetDir.listFiles()
            ?.sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase() })
            ?.map { f ->
                val rel = f.canonicalFile.relativeTo(projectDir.canonicalFile).path.replace('\\', '/')
                ProjectEntryInfo(
                    name = f.name,
                    relativePath = rel,
                    absolutePath = f.canonicalPath,
                    isDirectory = f.isDirectory,
                    sizeBytes = if (f.isDirectory) 0L else f.length(),
                    lastModifiedMs = f.lastModified()
                )
            }.orEmpty()
    }

    suspend fun findFileInProject(
        projectName: String,
        pattern: String,
        maxResults: Int = 50
    ): List<ProjectEntryInfo> = withContext(Dispatchers.IO) {
        val projectDir = resolveExistingProjectDir(projectName)
        val cleanPattern = pattern.trim()
        if (cleanPattern.isEmpty()) throw IllegalArgumentException("Search pattern cannot be empty.")
        val matcher = buildGlobOrSubstringRegex(cleanPattern)
        val results = mutableListOf<ProjectEntryInfo>()

        val canonicalRoot = projectDir.canonicalFile
        projectDir.walkTopDown()
            .onEnter { dir -> dir == projectDir || !isIgnoredHeavyDir(dir) }
            .forEach { f ->
                if (f == projectDir || results.size >= maxResults) return@forEach
                val rel = f.canonicalFile.relativeTo(canonicalRoot).path.replace('\\', '/')
                if (matcher.containsMatchIn(f.name) || matcher.containsMatchIn(rel)) {
                    results.add(
                        ProjectEntryInfo(
                            name = f.name,
                            relativePath = rel,
                            absolutePath = f.canonicalPath,
                            isDirectory = f.isDirectory,
                            sizeBytes = if (f.isDirectory) 0L else f.length(),
                            lastModifiedMs = f.lastModified()
                        )
                    )
                }
            }
        results
    }

    suspend fun readProjectFile(
        projectName: String,
        relativePath: String,
        startLine: Int? = null,
        endLine: Int? = null
    ): ProjectFileReadResult = withContext(Dispatchers.IO) {
        val projectDir = resolveExistingProjectDir(projectName)
        val file = resolveInsideProject(projectDir, relativePath, allowProjectRoot = false)
        if (!file.exists() || !file.isFile) {
            throw IllegalStateException("File not found in project '$projectName': $relativePath")
        }
        if (file.length() > MAX_READ_BYTES) {
            throw IllegalStateException("File too large to read as source text (${file.length()} bytes; max $MAX_READ_BYTES bytes).")
        }
        if (looksBinaryFile(file)) {
            throw IllegalStateException("Binary file cannot be read as UTF-8 source text: $relativePath (${file.length()} bytes).")
        }

        val lines = file.readLines(Charsets.UTF_8)
        val totalLines = lines.size
        val effStart = (startLine ?: 1).coerceIn(1, maxOf(1, totalLines))
        val defaultEnd = if (startLine == null && endLine == null) minOf(totalLines, effStart + 399) else totalLines
        val effEnd = (endLine ?: defaultEnd).coerceIn(effStart, maxOf(effStart, totalLines))

        val sliceLines = if (totalLines == 0) {
            emptyList()
        } else {
            lines.subList(effStart - 1, effEnd)
        }
        val numbered = buildString {
            sliceLines.forEachIndexed { idx, line ->
                val lineNum = effStart + idx
                append(lineNum.toString().padStart(4, ' '))
                append(" | ")
                appendLine(line)
            }
        }.let { txt ->
            if (txt.length > MAX_READ_CHARS) txt.take(MAX_READ_CHARS) + "\n... [CLIPPED_AT_${MAX_READ_CHARS}_CHARS]" else txt
        }
        val canonicalRel = file.canonicalFile.relativeTo(projectDir.canonicalFile).path.replace('\\', '/')
        ProjectFileReadResult(
            projectName = projectDir.name,
            relativePath = canonicalRel,
            absolutePath = file.canonicalPath,
            totalLines = totalLines,
            startLine = if (totalLines == 0) 0 else effStart,
            endLine = if (totalLines == 0) 0 else effEnd,
            truncated = (effEnd < totalLines) || (numbered.contains("CLIPPED_AT_")),
            sizeBytes = file.length(),
            numberedContent = numbered,
            rawContentSlice = sliceLines.joinToString("\n")
        )
    }

    suspend fun writeProjectFile(
        projectName: String,
        relativePath: String,
        content: String,
        overwrite: Boolean = true
    ): ProjectEntryInfo = withContext(Dispatchers.IO) {
        val projectDir = resolveExistingProjectDir(projectName)
        if (SecurityGuards.isDisallowedExecutableArtifact(relativePath)) {
            throw SecurityException("Blocked disallowed executable binary artifact: $relativePath")
        }
        val target = resolveInsideProject(projectDir, relativePath, allowProjectRoot = false)
        if (target.exists()) {
            if (target.isDirectory) {
                throw IllegalStateException("Cannot overwrite a directory as a file: $relativePath")
            }
            if (!overwrite) {
                throw IllegalStateException("File already exists and overwrite=false: $relativePath")
            }
            fileRepo.snapshotBackupIfNeeded(target)
        }
        target.parentFile?.let { parent ->
            if (!parent.exists() && !parent.mkdirs() && !parent.exists()) {
                throw IllegalStateException("Failed to create parent directories for $relativePath")
            }
        }
        target.writeText(content, Charsets.UTF_8)
        val rel = target.canonicalFile.relativeTo(projectDir.canonicalFile).path.replace('\\', '/')
        ProjectEntryInfo(
            name = target.name,
            relativePath = rel,
            absolutePath = target.canonicalPath,
            isDirectory = false,
            sizeBytes = target.length(),
            lastModifiedMs = target.lastModified()
        )
    }

    suspend fun patchProjectFile(
        projectName: String,
        relativePath: String,
        patches: List<ProjectPatchSpec>
    ): ProjectPatchResult = withContext(Dispatchers.IO) {
        if (patches.isEmpty()) throw IllegalArgumentException("At least one patch operation is required.")
        val projectDir = resolveExistingProjectDir(projectName)
        val target = resolveInsideProject(projectDir, relativePath, allowProjectRoot = false)
        if (!target.exists() || !target.isFile) {
            throw IllegalStateException("Target file for patching not found: $relativePath")
        }
        if (looksBinaryFile(target)) {
            throw IllegalStateException("Cannot text-patch binary file: $relativePath")
        }

        val originalRaw = target.readText(Charsets.UTF_8)
        val lineEnding = if (originalRaw.contains("\r\n")) "\r\n" else "\n"
        var working = originalRaw.replace("\r\n", "\n")

        patches.forEachIndexed { idx, patch ->
            val findStr = patch.findText
            val startLine = patch.startLine
            val endLine = patch.endLine

            if (!findStr.isNullOrEmpty()) {
                val normalizedFind = findStr.replace("\r\n", "\n")
                val normalizedReplace = (patch.replaceText ?: patch.newText ?: "").replace("\r\n", "\n")
                val firstIdx = working.indexOf(normalizedFind)
                if (firstIdx < 0) {
                    throw IllegalStateException("Patch #${idx + 1} find_text not found in $relativePath")
                }
                if (patch.replaceAll) {
                    working = working.replace(normalizedFind, normalizedReplace)
                } else {
                    val secondIdx = working.indexOf(normalizedFind, firstIdx + 1)
                    if (secondIdx >= 0) {
                        throw IllegalStateException(
                            "Patch #${idx + 1} find_text matched multiple locations in $relativePath. Provide more surrounding context lines or set replace_all=true."
                        )
                    }
                    working = working.substring(0, firstIdx) + normalizedReplace + working.substring(firstIdx + normalizedFind.length)
                }
            } else if (startLine != null) {
                val lines = working.split("\n").toMutableList()
                val effEnd = endLine ?: startLine
                if (startLine < 1 || effEnd < startLine || effEnd > lines.size) {
                    throw IllegalArgumentException(
                        "Patch #${idx + 1} invalid line range [$startLine..$effEnd] for file with ${lines.size} line(s)."
                    )
                }
                val replacementLines = (patch.newText ?: patch.replaceText ?: "").replace("\r\n", "\n").split("\n")
                val updated = mutableListOf<String>()
                updated.addAll(lines.subList(0, startLine - 1))
                updated.addAll(replacementLines)
                if (effEnd < lines.size) {
                    updated.addAll(lines.subList(effEnd, lines.size))
                }
                working = updated.joinToString("\n")
            } else {
                throw IllegalArgumentException("Patch #${idx + 1} must provide either find_text + replace_text OR start_line + new_text.")
            }
        }

        val backup = fileRepo.snapshotBackupIfNeeded(target)
        val outputText = if (lineEnding == "\r\n") working.replace("\n", "\r\n") else working
        target.writeText(outputText, Charsets.UTF_8)

        val rel = target.canonicalFile.relativeTo(projectDir.canonicalFile).path.replace('\\', '/')
        ProjectPatchResult(
            projectName = projectDir.name,
            relativePath = rel,
            absolutePath = target.canonicalPath,
            appliedCount = patches.size,
            sizeBytes = target.length(),
            lineCount = working.split("\n").size,
            backupPath = backup?.name
        )
    }

    suspend fun copyProjectFile(
        projectName: String,
        sourceRel: String,
        destRel: String,
        overwrite: Boolean = true
    ): ProjectCopyMoveResult = withContext(Dispatchers.IO) {
        val projectDir = resolveExistingProjectDir(projectName)
        if (SecurityGuards.isDisallowedExecutableArtifact(destRel)) {
            throw SecurityException("Blocked disallowed executable artifact: $destRel")
        }
        val src = resolveInsideProject(projectDir, sourceRel, allowProjectRoot = false)
        if (!src.exists() || !src.isFile) {
            throw IllegalStateException("Source file not found in project: $sourceRel")
        }
        val dst = resolveInsideProject(projectDir, destRel, allowProjectRoot = false)
        if (dst.canonicalPath == src.canonicalPath) {
            throw IllegalArgumentException("Source and destination paths are identical.")
        }
        if (dst.exists()) {
            if (dst.isDirectory) throw IllegalStateException("Destination is a directory: $destRel")
            if (!overwrite) throw IllegalStateException("Destination already exists and overwrite=false: $destRel")
            fileRepo.snapshotBackupIfNeeded(dst)
        }
        dst.parentFile?.mkdirs()
        val srcHash = computeSha256(src)
        src.copyTo(dst, overwrite = true)

        val canonicalRoot = projectDir.canonicalFile
        ProjectCopyMoveResult(
            projectName = projectDir.name,
            sourceRel = src.canonicalFile.relativeTo(canonicalRoot).path.replace('\\', '/'),
            sourceAbs = src.canonicalPath,
            destRel = dst.canonicalFile.relativeTo(canonicalRoot).path.replace('\\', '/'),
            destAbs = dst.canonicalPath,
            sizeBytes = dst.length(),
            sourceSha256 = srcHash
        )
    }

    suspend fun moveProjectFile(
        projectName: String,
        sourceRel: String,
        destRel: String,
        overwrite: Boolean = false
    ): ProjectCopyMoveResult = withContext(Dispatchers.IO) {
        val projectDir = resolveExistingProjectDir(projectName)
        if (SecurityGuards.isDisallowedExecutableArtifact(destRel)) {
            throw SecurityException("Blocked disallowed executable artifact: $destRel")
        }
        val src = resolveInsideProject(projectDir, sourceRel, allowProjectRoot = false)
        if (!src.exists() || !src.isFile) {
            throw IllegalStateException("Source file not found in project: $sourceRel")
        }
        val dst = resolveInsideProject(projectDir, destRel, allowProjectRoot = false)
        if (dst.canonicalPath == src.canonicalPath) {
            throw IllegalArgumentException("Source and destination paths are identical.")
        }
        if (dst.exists()) {
            if (dst.isDirectory) throw IllegalStateException("Destination is a directory: $destRel")
            if (!overwrite) throw IllegalStateException("Destination already exists and overwrite=false: $destRel")
            fileRepo.snapshotBackupIfNeeded(dst)
            dst.delete()
        }
        dst.parentFile?.mkdirs()
        val srcHash = computeSha256(src)
        val moved = src.renameTo(dst)
        if (!moved) {
            src.copyTo(dst, overwrite = true)
            if (!src.delete()) {
                throw IllegalStateException("Copied file but failed to delete original during move.")
            }
        }
        val canonicalRoot = projectDir.canonicalFile
        ProjectCopyMoveResult(
            projectName = projectDir.name,
            sourceRel = sourceRel.trim().replace('\\', '/'),
            sourceAbs = src.canonicalPath,
            destRel = dst.canonicalFile.relativeTo(canonicalRoot).path.replace('\\', '/'),
            destAbs = dst.canonicalPath,
            sizeBytes = dst.length(),
            sourceSha256 = srcHash
        )
    }

    suspend fun deleteProjectFile(
        projectName: String,
        relativePath: String
    ): Pair<String, Long> = withContext(Dispatchers.IO) {
        val projectDir = resolveExistingProjectDir(projectName)
        val target = resolveInsideProject(projectDir, relativePath, allowProjectRoot = false)
        if (!target.exists()) throw IllegalStateException("File not found in project: $relativePath")
        if (target.isDirectory) {
            throw IllegalStateException("Target is a directory; use `project_delete_dir` instead.")
        }
        fileRepo.snapshotBackupIfNeeded(target)
        val sizeBefore = target.length()
        val abs = target.canonicalPath
        if (!target.delete()) {
            throw IllegalStateException("Failed to delete file: $relativePath")
        }
        abs to sizeBefore
    }

    suspend fun createProjectDir(
        projectName: String,
        relativeDir: String
    ): ProjectEntryInfo = withContext(Dispatchers.IO) {
        val projectDir = resolveExistingProjectDir(projectName)
        val target = resolveInsideProject(projectDir, relativeDir, allowProjectRoot = false)
        if (target.exists() && !target.isDirectory) {
            throw IllegalStateException("A file already exists at path: $relativeDir")
        }
        if (!target.exists() && !target.mkdirs() && !target.exists()) {
            throw IllegalStateException("Failed to create directory: $relativeDir")
        }
        val rel = target.canonicalFile.relativeTo(projectDir.canonicalFile).path.replace('\\', '/')
        ProjectEntryInfo(
            name = target.name,
            relativePath = rel,
            absolutePath = target.canonicalPath,
            isDirectory = true,
            sizeBytes = 0L,
            lastModifiedMs = target.lastModified()
        )
    }

    suspend fun deleteProjectDir(
        projectName: String,
        relativeDir: String,
        recursive: Boolean = false
    ): Pair<String, Int> = withContext(Dispatchers.IO) {
        val projectDir = resolveExistingProjectDir(projectName)
        val target = resolveInsideProject(projectDir, relativeDir, allowProjectRoot = false)
        if (!target.exists()) throw IllegalStateException("Directory not found in project: $relativeDir")
        if (!target.isDirectory) throw IllegalStateException("Path is a file, not a directory; use `project_delete_file`.")

        val children = target.listFiles().orEmpty()
        if (children.isNotEmpty() && !recursive) {
            throw IllegalStateException("Directory is not empty (${children.size} item(s)). Set recursive=true to delete it and its contents.")
        }
        var deletedCount = 0
        target.walkBottomUp().forEach { f ->
            if (f.isFile) {
                fileRepo.snapshotBackupIfNeeded(f)
                deletedCount++
            }
        }
        val abs = target.canonicalPath
        if (!target.deleteRecursively()) {
            throw IllegalStateException("Failed to delete directory: $relativeDir")
        }
        abs to deletedCount
    }

    suspend fun grepInProject(
        projectName: String,
        query: String,
        isRegex: Boolean = false,
        caseSensitive: Boolean = false,
        fileGlob: String? = null,
        maxMatches: Int = 80
    ): List<ProjectGrepMatch> = withContext(Dispatchers.IO) {
        val projectDir = resolveExistingProjectDir(projectName)
        val cleanQuery = query
        if (cleanQuery.isBlank()) throw IllegalArgumentException("Grep query cannot be blank.")

        val regex = if (isRegex) {
            val opts = if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
            runCatching { Regex(cleanQuery, opts) }.getOrElse {
                throw IllegalArgumentException("Invalid regular expression: ${it.message}")
            }
        } else {
            val opts = if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
            Regex(Regex.escape(cleanQuery), opts)
        }
        val globRegex = fileGlob?.trim()?.takeIf { it.isNotEmpty() }?.let { buildGlobOrSubstringRegex(it) }
        val matches = mutableListOf<ProjectGrepMatch>()
        val canonicalRoot = projectDir.canonicalFile

        projectDir.walkTopDown()
            .onEnter { dir -> dir == projectDir || !isIgnoredHeavyDir(dir) }
            .forEach { file ->
                if (matches.size >= maxMatches) return@forEach
                if (!file.isFile || file.length() > MAX_GREP_FILE_BYTES || looksBinaryFile(file)) return@forEach
                val rel = file.canonicalFile.relativeTo(canonicalRoot).path.replace('\\', '/')
                if (globRegex != null && !globRegex.containsMatchIn(file.name) && !globRegex.containsMatchIn(rel)) {
                    return@forEach
                }
                runCatching {
                    file.bufferedReader(Charsets.UTF_8).use { reader ->
                        var lineNum = 0
                        while (matches.size < maxMatches) {
                            val line = reader.readLine() ?: break
                            lineNum++
                            if (regex.containsMatchIn(line)) {
                                matches.add(
                                    ProjectGrepMatch(
                                        relativePath = rel,
                                        lineNumber = lineNum,
                                        lineSnippet = line.trim().take(240)
                                    )
                                )
                            }
                        }
                    }
                }
            }
        matches
    }

    suspend fun exportProjectZip(projectName: String): Result<ProjectExportResult> = withContext(Dispatchers.IO) {
        runCatching {
            val projectDir = resolveExistingProjectDir(projectName)
            val exportsDir = File(fileRepo.workspaceDir, "exports").apply { mkdirs() }
            val safeZipName = "${sanitizeProjectName(projectDir.name)}.zip"
            val outZip = File(exportsDir, safeZipName)
            var count = 0
            val canonicalRoot = projectDir.canonicalFile

            ZipOutputStream(BufferedOutputStream(FileOutputStream(outZip))).use { zos ->
                projectDir.walkTopDown()
                    .onEnter { dir -> dir == projectDir || !isIgnoredHeavyDir(dir) }
                    .forEach { f ->
                        if (f == projectDir) return@forEach
                        val rel = f.canonicalFile.relativeTo(canonicalRoot).path.replace('\\', '/')
                        if (f.isDirectory) {
                            zos.putNextEntry(ZipEntry("${projectDir.name}/$rel/"))
                            zos.closeEntry()
                        } else {
                            zos.putNextEntry(ZipEntry("${projectDir.name}/$rel"))
                            FileInputStream(f).use { it.copyTo(zos) }
                            zos.closeEntry()
                            count++
                        }
                    }
            }
            ProjectExportResult(
                projectName = projectDir.name,
                zipAbsolutePath = outZip.canonicalPath,
                zipSizeBytes = outZip.length(),
                entryCount = count
            )
        }
    }

    fun sanitizeProjectName(raw: String): String {
        val normalized = raw.trim()
            .replace('\\', '_')
            .replace('/', '_')
            .replace(Regex("""\s+"""), "-")
            .replace(Regex("""[^A-Za-z0-9._-]"""), "_")
            .trim('.', '-', '_')
        if (normalized.isEmpty() || normalized == "." || normalized == ".." || normalized.contains("..")) {
            throw IllegalArgumentException("Invalid project name: '$raw'. Use letters, digits, dashes, or underscores.")
        }
        return normalized.take(80)
    }

    private fun resolveExistingProjectDir(projectName: String): File {
        val cleanName = sanitizeProjectName(projectName)
        val root = ensureProjectsRoot()
        val projectDir = SecurityGuards.resolveSafeWorkspaceFile(root, cleanName)
            ?: throw SecurityException("Invalid project name: $projectName")
        if (!projectDir.exists() || !projectDir.isDirectory) {
            throw IllegalStateException("Project '$cleanName' not found in ${root.absolutePath}. Call `project_create_or_open` first.")
        }
        return projectDir
    }

    private fun resolveInsideProject(projectDir: File, rawRelativePath: String, allowProjectRoot: Boolean): File {
        val cleaned = rawRelativePath.trim().replace('\\', '/').trimStart('/')
        if (cleaned.isEmpty() || cleaned == ".") {
            if (allowProjectRoot) return projectDir.canonicalFile
            throw IllegalArgumentException("Relative path cannot be empty.")
        }
        if (cleaned.contains('\u0000')) {
            throw SecurityException("Null byte detected in path.")
        }
        val resolved = SecurityGuards.resolveSafeWorkspaceFile(projectDir, cleaned)
            ?: throw SecurityException("Path escapes project boundary: $rawRelativePath")
        if (!allowProjectRoot && resolved.canonicalPath == projectDir.canonicalPath) {
            throw IllegalArgumentException("Operation requires a child path inside the project, not the project root itself.")
        }
        return resolved
    }

    private fun summarizeProject(dir: File): CodingProjectSummary {
        var files = 0
        var dirs = 0
        var totalBytes = 0L
        var latest = dir.lastModified()
        dir.walkTopDown()
            .onEnter { sub -> sub == dir || !isIgnoredHeavyDir(sub) }
            .forEach { f ->
                if (f != dir) {
                    if (f.isDirectory) dirs++ else {
                        files++
                        totalBytes += f.length()
                    }
                    if (f.lastModified() > latest) latest = f.lastModified()
                }
            }
        return CodingProjectSummary(
            name = dir.name,
            absolutePath = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath),
            fileCount = files,
            dirCount = dirs,
            totalBytes = totalBytes,
            lastModifiedMs = latest,
            detectedStacks = detectProjectStacks(dir)
        )
    }

    private fun detectProjectStacks(dir: File): List<String> {
        val names = dir.listFiles()?.map { it.name.lowercase() }?.toSet().orEmpty()
        val stacks = mutableListOf<String>()
        if (File(dir, "app/src/main/AndroidManifest.xml").exists() || File(dir, ".ide/project.json").exists()) {
            stacks.add("Android (Java)")
        }
        if ("build.gradle.kts" in names || "build.gradle" in names || "settings.gradle.kts" in names) stacks.add("Kotlin/Gradle")
        if ("package.json" in names) stacks.add("Node.js")
        if ("pyproject.toml" in names || "requirements.txt" in names || "main.py" in names) stacks.add("Python")
        if ("index.html" in names) stacks.add("Web")
        if ("pubspec.yaml" in names) stacks.add("Flutter/Dart")
        if ("cargo.toml" in names) stacks.add("Rust")
        if ("go.mod" in names) stacks.add("Go")
        if ("pom.xml" in names) stacks.add("Java/Maven")
        if ("cmakelists.txt" in names || "makefile" in names) stacks.add("C/C++")
        if (stacks.isEmpty()) {
            val exts = dir.walkTopDown().maxDepth(3).filter { it.isFile }
                .map { it.extension.lowercase() }.filter { it.isNotBlank() }.toSet()
            if ("kt" in exts || "kts" in exts) stacks.add("Kotlin")
            if ("py" in exts) stacks.add("Python")
            if ("ts" in exts || "tsx" in exts) stacks.add("TypeScript")
            if ("js" in exts || "jsx" in exts) stacks.add("JavaScript")
            if ("html" in exts || "css" in exts) stacks.add("Web")
            if ("java" in exts) stacks.add("Java")
        }
        return stacks.ifEmpty { listOf("General") }
    }

    private fun isIgnoredHeavyDir(dir: File): Boolean {
        if (!dir.isDirectory) return false
        return dir.name in setOf(".git", "node_modules", ".gradle", "__pycache__", ".venv", "venv", ".idea", "build", "dist", "target")
    }

    private fun looksBinaryFile(file: File): Boolean {
        val ext = file.extension.lowercase()
        if (ext in KNOWN_BINARY_EXTENSIONS) return true
        return runCatching {
            FileInputStream(file).use { fis ->
                val buf = ByteArray(1024)
                val read = fis.read(buf)
                if (read <= 0) return@use false
                for (i in 0 until read) {
                    if (buf[i].toInt() == 0) return@use true
                }
                false
            }
        }.getOrDefault(false)
    }

    private fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(8192)
        FileInputStream(file).use { fis ->
            var read: Int
            while (fis.read(buf).also { read = it } != -1) {
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun buildGlobOrSubstringRegex(pattern: String): Regex {
        val hasWildcard = pattern.contains('*') || pattern.contains('?')
        return if (hasWildcard) {
            val regexStr = buildString {
                append("^")
                pattern.forEach { ch ->
                    when (ch) {
                        '*' -> append(".*")
                        '?' -> append(".")
                        '.', '+', '(', ')', '[', ']', '{', '}', '^', '$', '|', '\\' -> append("\\").append(ch)
                        else -> append(ch)
                    }
                }
                append("$")
            }
            Regex(regexStr, RegexOption.IGNORE_CASE)
        } else {
            Regex(Regex.escape(pattern), RegexOption.IGNORE_CASE)
        }
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes < 1024 -> "${bytes}B"
        bytes < 1024 * 1024 -> "${bytes / 1024}KB"
        else -> String.format("%.1fMB", bytes / (1024.0 * 1024.0))
    }

    companion object {
        const val DEFAULT_SESSION = "default_session"
        private const val MAX_READ_BYTES = 2 * 1024 * 1024L
        private const val MAX_READ_CHARS = 32_000
        private const val MAX_GREP_FILE_BYTES = 1024 * 1024L
        private val KNOWN_BINARY_EXTENSIONS = setOf(
            "png", "jpg", "jpeg", "webp", "gif", "bmp", "ico",
            "pdf", "zip", "tar", "gz", "7z", "rar",
            "mp3", "wav", "ogg", "m4a", "mp4", "mkv", "mov",
            "apk", "aab", "exe", "dll", "class", "pyc", "ttf", "otf", "woff", "woff2"
        )
    }
}
