package com.example.file

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.StatFs
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import com.example.data.db.GovernanceDao
import com.example.security.SecurityGuards
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.ArrayDeque
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class FileReference(
    val referenceId: String,
    val uriOrPath: String,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val sourceType: String, // "WORKSPACE", "DEVICE_STORAGE", or "SAF_TREE"
    val canRead: Boolean,
    val canWrite: Boolean,
    val lastModified: Long,
    val isDirectory: Boolean
)

class FileAccessRepository(
    private val context: Context,
    private val governanceDao: GovernanceDao
) {
    val workspaceDir: File
        get() = File(context.filesDir, "agent_workspace").apply { mkdirs() }

    val backupsDir: File
        get() = File(context.filesDir, "agent_backups").apply { mkdirs() }

    val externalRootDir: File
        get() = runCatching { Environment.getExternalStorageDirectory() }
            .getOrElse { File("/storage/emulated/0") }

    val codingProjectsRootDir: File
        get() {
            val preferred = File(externalRootDir, "MyPersonalAgent/Projects")
            if (hasAllFilesAccess()) {
                val ready = runCatching { preferred.exists() || preferred.mkdirs() }.getOrDefault(false)
                if (ready) return preferred
            }
            return File(workspaceDir, "Projects").apply { mkdirs() }
        }

    fun hasAllFilesAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun isInsideDir(root: File, target: File): Boolean {
        return SecurityGuards.resolveSafeFileInRoot(root, target) != null
    }

    private fun isRestrictedExternalSubpath(file: File): Boolean {
        return runCatching {
            val extCanonical = externalRootDir.canonicalFile
            val targetCanonical = file.canonicalFile
            val extPrefix = extCanonical.path.let { if (it.endsWith(File.separator)) it else "$it${File.separator}" }
            if (!targetCanonical.path.startsWith(extPrefix)) return false
            val rel = targetCanonical.path.removePrefix(extPrefix).replace('\\', '/')
            rel == "Android/data" || rel.startsWith("Android/data/") ||
                rel == "Android/obb" || rel.startsWith("Android/obb/")
        }.getOrDefault(false)
    }

    /**
     * Resolves a workspace path, Coding Projects root path, or (when All Files Access is granted) a device storage path safely.
     */
    fun resolveReadableFile(uriOrPath: String): File? {
        val cleaned = uriOrPath.trim().replace('\\', '/')
        if (cleaned.isEmpty() || cleaned.startsWith("content://") || cleaned.contains('\u0000')) return null
        when {
            cleaned == "~" || cleaned == "@workspace" -> return workspaceDir
            cleaned.startsWith("~/") -> {
                return SecurityGuards.resolveSafeWorkspaceFile(workspaceDir, cleaned.removePrefix("~/"))
            }
            cleaned.startsWith("@workspace/") -> {
                return SecurityGuards.resolveSafeWorkspaceFile(workspaceDir, cleaned.removePrefix("@workspace/"))
            }
            cleaned == "@projects" -> return codingProjectsRootDir
            cleaned.startsWith("@projects/") -> {
                return SecurityGuards.resolveSafeWorkspaceFile(codingProjectsRootDir, cleaned.removePrefix("@projects/"))
            }
            cleaned == "@storage" -> return if (hasAllFilesAccess()) externalRootDir else null
            cleaned.startsWith("@storage/") -> {
                if (!hasAllFilesAccess()) return null
                return SecurityGuards.resolveSafeWorkspaceFile(externalRootDir, cleaned.removePrefix("@storage/"))
                    ?.takeIf { !isRestrictedExternalSubpath(it) }
            }
        }
        if (cleaned.startsWith("/")) {
            val candidate = File(cleaned)
            SecurityGuards.resolveSafeFileInRoot(workspaceDir, candidate)?.let { return it }
            SecurityGuards.resolveSafeFileInRoot(codingProjectsRootDir, candidate)?.let { return it }
            if (hasAllFilesAccess()) {
                SecurityGuards.resolveSafeFileInRoot(externalRootDir, candidate)?.let {
                    if (!isRestrictedExternalSubpath(it)) return it
                }
            }
            return null
        }
        val wsCandidate = SecurityGuards.resolveSafeWorkspaceFile(workspaceDir, cleaned)
        if (wsCandidate != null && wsCandidate.exists()) return wsCandidate
        if (hasAllFilesAccess()) {
            val extCandidate = SecurityGuards.resolveSafeWorkspaceFile(externalRootDir, cleaned)
            if (extCandidate != null && extCandidate.exists() && !isRestrictedExternalSubpath(extCandidate)) return extCandidate
        }
        return wsCandidate
    }

    /**
     * Resolves a safe writable destination File relative to app workspace (or custom baseDir),
     * inside Coding Projects root, or under /storage/emulated/0/... when All Files Access is granted.
     */
    fun resolveWritableFile(path: String, baseDir: File = workspaceDir): File? {
        val cleaned = path.trim().replace('\\', '/')
        if (cleaned.isEmpty() || cleaned.startsWith("content://") || cleaned.contains('\u0000')) return null

        val expanded = when {
            cleaned == "~" || cleaned == "@workspace" -> return workspaceDir
            cleaned.startsWith("~/") -> cleaned.removePrefix("~/")
            cleaned.startsWith("@workspace/") -> cleaned.removePrefix("@workspace/")
            cleaned == "@projects" -> return codingProjectsRootDir
            cleaned.startsWith("@projects/") -> "${codingProjectsRootDir.absolutePath}/${cleaned.removePrefix("@projects/")}"
            cleaned == "@storage" -> if (hasAllFilesAccess()) return externalRootDir else return null
            cleaned.startsWith("@storage/") -> "${externalRootDir.absolutePath}/${cleaned.removePrefix("@storage/")}"
            else -> cleaned
        }

        if (expanded.startsWith("/")) {
            val candidate = File(expanded)
            SecurityGuards.resolveSafeFileInRoot(workspaceDir, candidate)?.let { return it }
            SecurityGuards.resolveSafeFileInRoot(codingProjectsRootDir, candidate)?.let { return it }
            if (hasAllFilesAccess()) {
                SecurityGuards.resolveSafeFileInRoot(externalRootDir, candidate)?.let {
                    if (!isRestrictedExternalSubpath(it)) return it
                }
            }
            return null
        }

        val effectiveBase = SecurityGuards.resolveSafeFileInRoot(workspaceDir, baseDir)
            ?: SecurityGuards.resolveSafeFileInRoot(codingProjectsRootDir, baseDir)
            ?: (if (hasAllFilesAccess()) SecurityGuards.resolveSafeFileInRoot(externalRootDir, baseDir) else null)
            ?: workspaceDir

        val candidate = File(effectiveBase, expanded).canonicalFile
        SecurityGuards.resolveSafeFileInRoot(workspaceDir, candidate)?.let { return it }
        SecurityGuards.resolveSafeFileInRoot(codingProjectsRootDir, candidate)?.let { return it }
        if (hasAllFilesAccess()) {
            SecurityGuards.resolveSafeFileInRoot(externalRootDir, candidate)?.let {
                if (!isRestrictedExternalSubpath(it)) return it
            }
        }
        return null
    }

    fun resolvePathRelativeToBase(path: String, baseDir: File = workspaceDir): File? {
        val cleaned = path.trim().replace('\\', '/')
        if (cleaned.isEmpty() || cleaned == ".") return baseDir
        if (cleaned == "~" || cleaned == "@workspace") return workspaceDir
        if (cleaned == "@storage" || cleaned == "device") {
            return if (hasAllFilesAccess()) externalRootDir else null
        }
        val resolved = resolveWritableFile(cleaned, baseDir)
        if (resolved != null) return resolved
        return if (!cleaned.startsWith("/")) resolveReadableFile(cleaned) else null
    }

    fun toDisplayPath(file: File): String {
        val canonical = runCatching { file.canonicalFile }.getOrDefault(file)
        if (isInsideDir(workspaceDir, canonical)) {
            val rel = runCatching { canonical.relativeTo(workspaceDir.canonicalFile).path }.getOrDefault("")
            return if (rel.isEmpty()) "~" else "~/$rel"
        }
        return canonical.absolutePath
    }

    fun snapshotBackupIfNeeded(file: File): File? = createBackupSnapshot(file)

    private fun resolveWritableTarget(path: String, errorMsg: String): File {
        return resolveWritableFile(path, workspaceDir) ?: throw SecurityException(errorMsg)
    }

    fun getStorageOverview(): JSONObject {
        val internalStat = StatFs(context.filesDir.absolutePath)
        val totalBytes = internalStat.blockSizeLong * internalStat.blockCountLong
        val availBytes = internalStat.blockSizeLong * internalStat.availableBlocksLong
        val wsFiles = workspaceDir.walkTopDown().filter { it.isFile }.toList()
        val allFilesGranted = hasAllFilesAccess()
        return JSONObject().apply {
            put("all_files_access_granted", allFilesGranted)
            put("device_storage_root", externalRootDir.absolutePath)
            put("internal_total_bytes", totalBytes)
            put("internal_available_bytes", availBytes)
            if (externalRootDir.exists()) {
                runCatching {
                    val extStat = StatFs(externalRootDir.absolutePath)
                    put("device_storage_total_bytes", extStat.blockSizeLong * extStat.blockCountLong)
                    put("device_storage_available_bytes", extStat.blockSizeLong * extStat.availableBlocksLong)
                }
            }
            put("workspace_path", "app_private://agent_workspace")
            put("workspace_file_count", wsFiles.size)
            put("workspace_used_bytes", wsFiles.sumOf { it.length() })
            put("external_files_dir", context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS)?.absolutePath ?: "")
        }
    }

    suspend fun listDeviceRootFolders(): List<FileReference> = withContext(Dispatchers.IO) {
        if (!hasAllFilesAccess()) return@withContext emptyList()
        val root = externalRootDir
        if (!root.exists() || !root.isDirectory) return@withContext emptyList()
        runCatching {
            root.listFiles()
                ?.filter { it.isDirectory && !it.name.startsWith(".") }
                ?.sortedBy { it.name.lowercase() }
                ?.map { dir ->
                    FileReference(
                        referenceId = dir.absolutePath,
                        uriOrPath = dir.absolutePath,
                        displayName = dir.name,
                        mimeType = "inode/directory",
                        sizeBytes = 0L,
                        sourceType = "DEVICE_STORAGE",
                        canRead = dir.canRead(),
                        canWrite = dir.canWrite(),
                        lastModified = dir.lastModified(),
                        isDirectory = true
                    )
                }.orEmpty()
        }.getOrDefault(emptyList())
    }

    suspend fun searchFiles(
        nameQuery: String? = null,
        extension: String? = null,
        minSizeBytes: Long? = null,
        maxSizeBytes: Long? = null,
        maxResults: Int = 50,
        sortBy: String? = null
    ): Pair<List<FileReference>, List<String>> = withContext(Dispatchers.IO) {
        val candidates = mutableListOf<FileReference>()
        val scopesScanned = mutableListOf("app_private://agent_workspace")
        val maxCandidatePool = maxOf(maxResults * 6, 400)

        fun matches(name: String, size: Long, isDir: Boolean): Boolean {
            if (isDir) return false
            if (!nameQuery.isNullOrBlank() && !name.contains(nameQuery, ignoreCase = true)) return false
            if (!extension.isNullOrBlank()) {
                val ext = extension.trimStart('.').lowercase()
                if (!name.lowercase().endsWith(".$ext")) return false
            }
            if (minSizeBytes != null && size < minSizeBytes) return false
            if (maxSizeBytes != null && size > maxSizeBytes) return false
            return true
        }

        // 1. Scan private workspace
        workspaceDir.walkTopDown().forEach { f ->
            if (candidates.size >= maxCandidatePool) return@forEach
            if (matches(f.name, f.length(), f.isDirectory)) {
                val rel = f.relativeTo(workspaceDir).path
                candidates.add(
                    FileReference(
                        referenceId = rel,
                        uriOrPath = rel,
                        displayName = f.name,
                        mimeType = guessMime(f.name),
                        sizeBytes = f.length(),
                        sourceType = "WORKSPACE",
                        canRead = f.canRead(),
                        canWrite = f.canWrite(),
                        lastModified = f.lastModified(),
                        isDirectory = false
                    )
                )
            }
        }

        // 2. Scan full device storage if MANAGE_EXTERNAL_STORAGE / All Files Access is granted
        if (hasAllFilesAccess() && externalRootDir.exists() && externalRootDir.canRead()) {
            scopesScanned.add("device_storage://${externalRootDir.absolutePath}")
            val queue = ArrayDeque<Pair<File, Int>>()
            queue.add(externalRootDir to 0)
            var visitedCount = 0
            val maxVisited = 10_000
            while (queue.isNotEmpty() && visitedCount < maxVisited) {
                val (dir, depth) = queue.removeFirst()
                val children = runCatching { dir.listFiles() }.getOrNull() ?: continue
                for (child in children) {
                    visitedCount++
                    if (visitedCount >= maxVisited) break
                    if (child.isDirectory) {
                        if (depth < 8) {
                            val rel = runCatching { child.relativeTo(externalRootDir).path.replace('\\', '/') }.getOrDefault("")
                            val skipRestricted = rel == "Android/data" || rel == "Android/obb" || child.name == ".thumbnails"
                            if (!skipRestricted && child.canRead()) {
                                queue.add(child to (depth + 1))
                            }
                        }
                    } else if (matches(child.name, child.length(), false)) {
                        candidates.add(
                            FileReference(
                                referenceId = child.absolutePath,
                                uriOrPath = child.absolutePath,
                                displayName = child.name,
                                mimeType = guessMime(child.name),
                                sizeBytes = child.length(),
                                sourceType = "DEVICE_STORAGE",
                                canRead = child.canRead(),
                                canWrite = child.canWrite(),
                                lastModified = child.lastModified(),
                                isDirectory = false
                            )
                        )
                    }
                }
            }
        }

        // 3. Scan any legacy granted SAF trees
        val folders = governanceDao.getGrantedFoldersSnapshot().filter { it.canRead }
        for (folder in folders) {
            if (candidates.size >= maxCandidatePool) break
            scopesScanned.add("SAF:${folder.displayName} (${folder.uriString})")
            val treeUri = runCatching { Uri.parse(folder.uriString) }.getOrNull() ?: continue
            val rootDoc = DocumentFile.fromTreeUri(context, treeUri) ?: continue
            scanDocumentTree(rootDoc, candidates, maxCandidatePool) { doc ->
                val name = doc.name.orEmpty()
                matches(name, doc.length(), doc.isDirectory)
            }
        }

        val sorted = when (sortBy?.lowercase()) {
            "modified_desc" -> candidates.sortedByDescending { it.lastModified }
            "name" -> candidates.sortedBy { it.displayName.lowercase() }
            "size_desc" -> candidates.sortedByDescending { it.sizeBytes }
            else -> if (nameQuery.isNullOrBlank() && extension.isNullOrBlank()) {
                candidates.sortedByDescending { it.sizeBytes }
            } else {
                candidates
            }
        }

        sorted.take(maxResults) to scopesScanned
    }

    private fun scanDocumentTree(
        dir: DocumentFile,
        out: MutableList<FileReference>,
        maxResults: Int,
        predicate: (DocumentFile) -> Boolean
    ) {
        if (out.size >= maxResults) return
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return
        for (child in children) {
            if (out.size >= maxResults) break
            if (child.isDirectory) {
                scanDocumentTree(child, out, maxResults, predicate)
            } else if (predicate(child)) {
                out.add(
                    FileReference(
                        referenceId = child.uri.toString(),
                        uriOrPath = child.uri.toString(),
                        displayName = child.name ?: "unknown",
                        mimeType = child.type ?: guessMime(child.name.orEmpty()),
                        sizeBytes = child.length(),
                        sourceType = "SAF_TREE",
                        canRead = child.canRead(),
                        canWrite = child.canWrite(),
                        lastModified = child.lastModified(),
                        isDirectory = false
                    )
                )
            }
        }
    }

    suspend fun listDirectory(scopeUriOrRelative: String?): List<FileReference> = withContext(Dispatchers.IO) {
        if (scopeUriOrRelative.isNullOrBlank()) {
            val out = mutableListOf<FileReference>()
            if (hasAllFilesAccess() && externalRootDir.exists() && externalRootDir.isDirectory) {
                externalRootDir.listFiles()
                    ?.sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase() })
                    ?.forEach { f ->
                        out.add(
                            FileReference(
                                referenceId = f.absolutePath,
                                uriOrPath = f.absolutePath,
                                displayName = f.name,
                                mimeType = if (f.isDirectory) "inode/directory" else guessMime(f.name),
                                sizeBytes = if (f.isDirectory) 0L else f.length(),
                                sourceType = "DEVICE_STORAGE",
                                canRead = f.canRead(),
                                canWrite = f.canWrite(),
                                lastModified = f.lastModified(),
                                isDirectory = f.isDirectory
                            )
                        )
                    }
            }
            workspaceDir.listFiles()?.forEach { f ->
                val rel = f.relativeTo(workspaceDir).path
                out.add(
                    FileReference(
                        referenceId = rel,
                        uriOrPath = rel,
                        displayName = f.name,
                        mimeType = if (f.isDirectory) "inode/directory" else guessMime(f.name),
                        sizeBytes = if (f.isDirectory) 0L else f.length(),
                        sourceType = "WORKSPACE",
                        canRead = f.canRead(),
                        canWrite = f.canWrite(),
                        lastModified = f.lastModified(),
                        isDirectory = f.isDirectory
                    )
                )
            }
            return@withContext out
        } else if (!scopeUriOrRelative.startsWith("content://")) {
            val targetDir = when {
                scopeUriOrRelative == "/" || scopeUriOrRelative == "device" -> {
                    if (hasAllFilesAccess()) externalRootDir else workspaceDir
                }
                else -> resolveReadableFile(scopeUriOrRelative) ?: return@withContext emptyList()
            }
            if (!targetDir.exists() || !targetDir.isDirectory) return@withContext emptyList()
            val isWorkspace = isInsideDir(workspaceDir, targetDir)
            return@withContext targetDir.listFiles()
                ?.sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase() })
                ?.map { f ->
                    val pathRef = if (isWorkspace) f.relativeTo(workspaceDir).path else f.absolutePath
                    FileReference(
                        referenceId = pathRef,
                        uriOrPath = pathRef,
                        displayName = f.name,
                        mimeType = if (f.isDirectory) "inode/directory" else guessMime(f.name),
                        sizeBytes = if (f.isDirectory) 0L else f.length(),
                        sourceType = if (isWorkspace) "WORKSPACE" else "DEVICE_STORAGE",
                        canRead = f.canRead(),
                        canWrite = f.canWrite(),
                        lastModified = f.lastModified(),
                        isDirectory = f.isDirectory
                    )
                }.orEmpty()
        } else {
            val uri = Uri.parse(scopeUriOrRelative)
            val doc = DocumentFile.fromTreeUri(context, uri) ?: DocumentFile.fromSingleUri(context, uri)
                ?: return@withContext emptyList()
            return@withContext doc.listFiles().map { child ->
                FileReference(
                    referenceId = child.uri.toString(),
                    uriOrPath = child.uri.toString(),
                    displayName = child.name ?: "unknown",
                    mimeType = if (child.isDirectory) "inode/directory" else (child.type ?: "application/octet-stream"),
                    sizeBytes = child.length(),
                    sourceType = "SAF_TREE",
                    canRead = child.canRead(),
                    canWrite = child.canWrite(),
                    lastModified = child.lastModified(),
                    isDirectory = child.isDirectory
                )
            }
        }
    }

    suspend fun openInputStream(uriOrPath: String): InputStream? = withContext(Dispatchers.IO) {
        if (uriOrPath.startsWith("content://")) {
            runCatching { context.contentResolver.openInputStream(Uri.parse(uriOrPath)) }.getOrNull()
        } else {
            val f = resolveReadableFile(uriOrPath) ?: return@withContext null
            if (f.exists() && f.isFile) FileInputStream(f) else null
        }
    }

    suspend fun readTextContent(uriOrPath: String, maxChars: Int = 60_000): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val stream = openInputStream(uriOrPath)
                ?: throw IllegalStateException("File not found or unreadable: $uriOrPath")
            stream.bufferedReader(Charsets.UTF_8).use { reader ->
                val buf = CharArray(maxChars)
                val read = reader.read(buf)
                if (read <= 0) "" else String(buf, 0, read)
            }
        }
    }

    suspend fun inspectPdfInfo(uriOrPath: String): JSONObject = withContext(Dispatchers.IO) {
        val pfd: ParcelFileDescriptor? = if (uriOrPath.startsWith("content://")) {
            context.contentResolver.openFileDescriptor(Uri.parse(uriOrPath), "r")
        } else {
            val f = resolveReadableFile(uriOrPath)
            if (f != null && f.exists()) ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY) else null
        }
        pfd?.use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                JSONObject().apply {
                    put("page_count", renderer.pageCount)
                    put("uri_or_path", uriOrPath)
                    put("note", "PDF inspected with Android PdfRenderer; structural pages verified.")
                }
            }
        } ?: JSONObject().put("error", "Unable to open PDF descriptor")
    }

    suspend fun getFileInfo(uriOrPath: String): FileReference? = withContext(Dispatchers.IO) {
        if (uriOrPath.startsWith("content://")) {
            val uri = Uri.parse(uriOrPath)
            val doc = DocumentFile.fromSingleUri(context, uri) ?: return@withContext null
            if (!doc.exists()) return@withContext null
            FileReference(
                referenceId = uriOrPath,
                uriOrPath = uriOrPath,
                displayName = doc.name ?: "unknown",
                mimeType = doc.type ?: "application/octet-stream",
                sizeBytes = doc.length(),
                sourceType = "SAF_TREE",
                canRead = doc.canRead(),
                canWrite = doc.canWrite(),
                lastModified = doc.lastModified(),
                isDirectory = doc.isDirectory
            )
        } else {
            val f = resolveReadableFile(uriOrPath) ?: return@withContext null
            if (!f.exists()) return@withContext null
            val isWorkspace = isInsideDir(workspaceDir, f)
            val refPath = if (isWorkspace) f.relativeTo(workspaceDir).path else f.absolutePath
            FileReference(
                referenceId = refPath,
                uriOrPath = refPath,
                displayName = f.name,
                mimeType = if (f.isDirectory) "inode/directory" else guessMime(f.name),
                sizeBytes = if (f.isDirectory) 0L else f.length(),
                sourceType = if (isWorkspace) "WORKSPACE" else "DEVICE_STORAGE",
                canRead = f.canRead(),
                canWrite = f.canWrite(),
                lastModified = f.lastModified(),
                isDirectory = f.isDirectory
            )
        }
    }

    suspend fun computeSha256(uriOrPath: String): String? = withContext(Dispatchers.IO) {
        val stream = openInputStream(uriOrPath) ?: return@withContext null
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(8192)
        stream.use { input ->
            var bytesRead: Int
            while (input.read(buffer).also { bytesRead = it } != -1) {
                digest.update(buffer, 0, bytesRead)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }

    suspend fun writeWorkspaceFile(
        relativePath: String,
        content: String,
        append: Boolean = false
    ): Result<FileReference> = withContext(Dispatchers.IO) {
        runCatching {
            val target = resolveWritableTarget(
                relativePath,
                "Path access blocked or requires Full Storage Access: $relativePath"
            )
            target.parentFile?.mkdirs()
            if (target.exists() && !append) {
                createBackupSnapshot(target)
            }
            FileOutputStream(target, append).use { fos ->
                fos.write(content.toByteArray(Charsets.UTF_8))
            }
            val refKey = if (isInsideDir(workspaceDir, target)) target.relativeTo(workspaceDir).path else target.absolutePath
            getFileInfo(refKey)!!
        }
    }

    suspend fun createDirectory(relativeOrTreePath: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val target = resolveWritableTarget(
                relativeOrTreePath,
                "Invalid directory path or missing Full Storage Access"
            )
            if (!target.exists() && !target.mkdirs()) {
                throw IllegalStateException("Failed to create directory")
            }
            if (isInsideDir(workspaceDir, target)) target.relativeTo(workspaceDir).path else target.absolutePath
        }
    }

    suspend fun renameFile(uriOrPath: String, newName: String): Result<Pair<String, JSONObject>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanNew = SecurityGuards.sanitizeDownloadFilename(newName)
            if (uriOrPath.startsWith("content://")) {
                val doc = DocumentFile.fromSingleUri(context, Uri.parse(uriOrPath))
                    ?: throw IllegalStateException("Document not accessible")
                val oldName = doc.name.orEmpty()
                val ok = doc.renameTo(cleanNew)
                if (!ok) throw IllegalStateException("DocumentProvider refused rename")
                val undo = JSONObject().put("type", "rename").put("uri", doc.uri.toString()).put("old_name", oldName).put("new_name", cleanNew)
                doc.uri.toString() to undo
            } else {
                val src = resolveReadableFile(uriOrPath)
                    ?: throw SecurityException("Invalid or inaccessible path")
                if (!src.exists()) throw IllegalStateException("Source does not exist")
                val dst = File(src.parentFile, cleanNew)
                if (dst.exists()) throw IllegalStateException("Destination already exists: $cleanNew")
                val isWorkspace = isInsideDir(workspaceDir, src)
                val oldRef = if (isWorkspace) src.relativeTo(workspaceDir).path else src.absolutePath
                if (!src.renameTo(dst)) throw IllegalStateException("Rename failed")
                val newRef = if (isWorkspace) dst.relativeTo(workspaceDir).path else dst.absolutePath
                val undo = JSONObject().put("type", "rename").put("old_ref", oldRef).put("new_ref", newRef)
                newRef to undo
            }
        }
    }

    suspend fun copyFile(sourceUriOrPath: String, destRelativeWorkspacePath: String): Result<FileReference> = withContext(Dispatchers.IO) {
        runCatching {
            val dst = resolveWritableTarget(
                destRelativeWorkspacePath,
                "Destination path blocked or requires Full Storage Access"
            )
            dst.parentFile?.mkdirs()
            val input = openInputStream(sourceUriOrPath)
                ?: throw IllegalStateException("Cannot open source: $sourceUriOrPath")
            input.use { inStream ->
                FileOutputStream(dst).use { outStream ->
                    inStream.copyTo(outStream)
                }
            }
            val refKey = if (isInsideDir(workspaceDir, dst)) dst.relativeTo(workspaceDir).path else dst.absolutePath
            getFileInfo(refKey)!!
        }
    }

    suspend fun deleteFile(uriOrPath: String): Result<JSONObject> = withContext(Dispatchers.IO) {
        runCatching {
            if (uriOrPath.startsWith("content://")) {
                val doc = DocumentFile.fromSingleUri(context, Uri.parse(uriOrPath))
                    ?: throw IllegalStateException("SAF document not found")
                val name = doc.name.orEmpty()
                val size = doc.length()
                if (!doc.delete()) throw IllegalStateException("SAF provider refused delete")
                JSONObject().put("deleted_uri", uriOrPath).put("name", name).put("size_before", size).put("reversible", false)
            } else {
                val f = resolveReadableFile(uriOrPath)
                    ?: throw SecurityException("Invalid or inaccessible path")
                if (!f.exists()) throw IllegalStateException("File does not exist")
                val backup = createBackupSnapshot(f)
                val size = f.length()
                val ok = f.deleteRecursively()
                if (!ok) throw IllegalStateException("Delete failed")
                JSONObject()
                    .put("deleted_path", uriOrPath)
                    .put("size_before", size)
                    .put("backup_path", backup?.relativeTo(backupsDir)?.path ?: "")
                    .put("reversible", backup != null)
            }
        }
    }

    private fun createBackupSnapshot(file: File): File? {
        if (!file.isFile || file.length() > 15 * 1024 * 1024) return null
        return runCatching {
            val backupFile = File(backupsDir, "${UUID.randomUUID().toString().take(8)}_${file.name}")
            file.copyTo(backupFile, overwrite = true)
            backupFile
        }.getOrNull()
    }

    suspend fun restoreFromBackup(backupName: String, destRelativePath: String): Result<FileReference> = withContext(Dispatchers.IO) {
        runCatching {
            val bFile = SecurityGuards.resolveSafeWorkspaceFile(backupsDir, backupName)
                ?: throw SecurityException("Invalid backup reference")
            if (!bFile.exists()) throw IllegalStateException("Backup not found")
            val dst = SecurityGuards.resolveSafeWorkspaceFile(workspaceDir, destRelativePath)
                ?: throw SecurityException("Invalid destination")
            dst.parentFile?.mkdirs()
            bFile.copyTo(dst, overwrite = true)
            getFileInfo(dst.relativeTo(workspaceDir).path)!!
        }
    }

    suspend fun undoFileAction(undoMeta: JSONObject): Result<JSONObject> = withContext(Dispatchers.IO) {
        runCatching {
            val type = undoMeta.optString("type", "")
            when {
                type == "rename" && undoMeta.has("uri") -> {
                    val uri = undoMeta.optString("uri")
                    val oldName = undoMeta.optString("old_name")
                    val doc = DocumentFile.fromSingleUri(context, Uri.parse(uri))
                        ?: throw IllegalStateException("SAF document no longer accessible")
                    if (!doc.renameTo(oldName)) throw IllegalStateException("SAF provider refused revert rename")
                    JSONObject().put("reverted", true).put("action", "rename").put("restored_name", oldName)
                }
                type == "rename" -> {
                    val oldRef = undoMeta.optString("old_ref")
                    val newRef = undoMeta.optString("new_ref")
                    val currentFile = resolveReadableFile(newRef)
                        ?: throw IllegalStateException("Renamed file not found: $newRef")
                    val oldName = File(oldRef).name
                    val (revertedPath, _) = renameFile(
                        if (isInsideDir(workspaceDir, currentFile)) currentFile.relativeTo(workspaceDir).path else currentFile.absolutePath,
                        oldName
                    ).getOrThrow()
                    JSONObject().put("reverted", true).put("action", "rename").put("restored_path", revertedPath)
                }
                undoMeta.has("backup_path") && undoMeta.optString("backup_path").isNotBlank() -> {
                    val backupName = undoMeta.optString("backup_path")
                    val deletedPath = undoMeta.optString("deleted_path")
                    val bFile = SecurityGuards.resolveSafeWorkspaceFile(backupsDir, backupName)
                        ?: throw SecurityException("Invalid backup reference")
                    if (!bFile.exists()) throw IllegalStateException("Backup snapshot missing")
                    val target = resolveWritableTarget(deletedPath, "Cannot write back to original path: $deletedPath")
                    target.parentFile?.mkdirs()
                    bFile.copyTo(target, overwrite = true)
                    val restoredRef = if (isInsideDir(workspaceDir, target)) target.relativeTo(workspaceDir).path else target.absolutePath
                    JSONObject()
                        .put("reverted", true)
                        .put("action", "restore_deleted")
                        .put("restored_path", restoredRef)
                        .put("size_bytes", target.length())
                }
                else -> throw IllegalStateException("No reversible undo metadata found")
            }
        }
    }

    private fun nextUniqueZipEntryName(rawName: String, usedNames: MutableSet<String>): String {
        val safeBase = SecurityGuards.sanitizeDownloadFilename(rawName).ifBlank { "file" }
        if (usedNames.add(safeBase)) return safeBase
        val dotIdx = safeBase.lastIndexOf('.')
        val stem = if (dotIdx > 0) safeBase.substring(0, dotIdx) else safeBase
        val ext = if (dotIdx > 0) safeBase.substring(dotIdx) else ""
        var counter = 1
        while (true) {
            val candidate = "${stem}_$counter$ext"
            if (usedNames.add(candidate)) return candidate
            counter++
        }
    }

    suspend fun createZip(sourcePaths: List<String>, outputZipRelPath: String): Result<JSONObject> = withContext(Dispatchers.IO) {
        runCatching {
            val outZip = resolveWritableFile(outputZipRelPath, workspaceDir)
                ?: throw SecurityException("Path traversal blocked for ZIP output")
            outZip.parentFile?.mkdirs()
            var entryCount = 0
            val usedEntryNames = HashSet<String>()
            ZipOutputStream(BufferedOutputStream(FileOutputStream(outZip))).use { zos ->
                for (src in sourcePaths) {
                    val info = getFileInfo(src) ?: continue
                    if (info.isDirectory) continue
                    val entryName = nextUniqueZipEntryName(info.displayName, usedEntryNames)
                    val stream = openInputStream(src) ?: continue
                    zos.putNextEntry(ZipEntry(entryName))
                    stream.use { it.copyTo(zos) }
                    zos.closeEntry()
                    entryCount++
                }
            }
            val displayZipPath = if (isInsideDir(workspaceDir, outZip)) {
                outZip.relativeTo(workspaceDir).path
            } else {
                toDisplayPath(outZip)
            }
            JSONObject()
                .put("zip_path", displayZipPath)
                .put("zip_size_bytes", outZip.length())
                .put("entry_count", entryCount)
        }
    }

    suspend fun inspectZip(zipUriOrPath: String): Result<JSONObject> = withContext(Dispatchers.IO) {
        runCatching {
            val stream = openInputStream(zipUriOrPath) ?: throw IllegalStateException("ZIP unreadable")
            val entries = JSONArray()
            ZipInputStream(BufferedInputStream(stream)).use { zis ->
                var entry: ZipEntry?
                while (zis.nextEntry.also { entry = it } != null) {
                    val e = entry!!
                    entries.put(
                        JSONObject()
                            .put("name", e.name)
                            .put("size", e.size)
                            .put("is_directory", e.isDirectory)
                    )
                    zis.closeEntry()
                }
            }
            JSONObject().put("valid", true).put("entry_count", entries.length()).put("entries", entries)
        }
    }

    suspend fun extractZip(zipUriOrPath: String, destFolderRelPath: String): Result<JSONObject> = withContext(Dispatchers.IO) {
        runCatching {
            val destDir = resolveWritableFile(destFolderRelPath, workspaceDir)
                ?: throw SecurityException("Invalid extraction folder")
            destDir.mkdirs()
            val stream = openInputStream(zipUriOrPath) ?: throw IllegalStateException("ZIP unreadable")
            val extracted = mutableListOf<String>()
            ZipInputStream(BufferedInputStream(stream)).use { zis ->
                var entry: ZipEntry?
                while (zis.nextEntry.also { entry = it } != null) {
                    val e = entry!!
                    // Zip-Slip protection
                    val safeDest = SecurityGuards.resolveSafeWorkspaceFile(destDir, e.name)
                        ?: throw SecurityException("Blocked Zip-Slip entry: ${e.name}")
                    if (e.isDirectory) {
                        safeDest.mkdirs()
                    } else {
                        safeDest.parentFile?.mkdirs()
                        FileOutputStream(safeDest).use { out -> zis.copyTo(out) }
                        val relOut = if (isInsideDir(workspaceDir, safeDest)) {
                            safeDest.relativeTo(workspaceDir).path
                        } else {
                            toDisplayPath(safeDest)
                        }
                        extracted.add(relOut)
                    }
                    zis.closeEntry()
                }
            }
            JSONObject().put("extracted_count", extracted.size).put("files", JSONArray(extracted))
        }
    }

    private fun guessMime(name: String): String {
        return when (name.substringAfterLast('.', "").lowercase()) {
            "txt", "md", "log" -> "text/plain"
            "json" -> "application/json"
            "xml" -> "application/xml"
            "csv" -> "text/csv"
            "pdf" -> "application/pdf"
            "zip" -> "application/zip"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "wav" -> "audio/wav"
            "mp3" -> "audio/mpeg"
            "mp4" -> "video/mp4"
            else -> "application/octet-stream"
        }
    }
}
