package com.example.appagent.toolchain

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.os.Build
import android.system.Os
import android.system.OsConstants
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.android.apksig.ApkVerifier as AndroidApkVerifier
import com.example.appagent.logger.AppAgentLogger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import net.dongliu.apk.parser.ApkFile
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

object ApkPackager {
    private const val STREAM_BUF_SIZE = 64 * 1024

    fun packageApk(
        linkedResourceApk: File,
        dexFiles: List<File>,
        jniLibsDir: File?,
        extraJavaResources: List<File>,
        outputApk: File,
        useLegacyPackaging: Boolean = false
    ) {
        outputApk.parentFile?.mkdirs()
        if (outputApk.exists()) outputApk.delete()

        val tempStreamCache = File(outputApk.parentFile, ".pkg_tmp_${System.nanoTime()}").apply { mkdirs() }
        val writtenNames = HashSet<String>()
        try {
            ZipOutputStream(FileOutputStream(outputApk)).use { zos ->
                // 1. Copy linked resources & AndroidManifest.xml from AAPT2 output APK via streaming
                ZipInputStream(FileInputStream(linkedResourceApk)).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        val name = entry.name
                        if (!entry.isDirectory && writtenNames.add(name)) {
                            val storeUncompressed = name == "resources.arsc" ||
                                name.endsWith(".dex") ||
                                (!useLegacyPackaging && name.endsWith(".so"))
                            if (storeUncompressed) {
                                // Buffer to temp file if stream length/CRC not already known
                                val tmpEntry = File(tempStreamCache, "entry_${writtenNames.size}.bin")
                                copyStreamToFile(zis, tmpEntry)
                                writeStoredFile(zos, name, tmpEntry)
                                tmpEntry.delete()
                            } else {
                                writeDeflatedStream(zos, name, zis)
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }

                // 2. Add compiled classes*.dex (STORED for faster ART startup, zero-copy CRC pass)
                dexFiles.sortedBy { it.name }.forEach { dex ->
                    if (writtenNames.add(dex.name)) {
                        writeStoredFile(zos, dex.name, dex)
                    }
                }

                // 3. Add native libraries lib/<abi>/*.so (STORED unless useLegacyPackaging=true)
                if (jniLibsDir != null && jniLibsDir.exists() && jniLibsDir.isDirectory) {
                    jniLibsDir.walkTopDown().filter { it.isFile && it.extension.equals("so", true) }.forEach { soFile ->
                        val rel = soFile.relativeTo(jniLibsDir).path.replace('\\', '/')
                        val entryName = "lib/$rel"
                        if (writtenNames.add(entryName)) {
                            if (useLegacyPackaging) {
                                FileInputStream(soFile).use { fis -> writeDeflatedStream(zos, entryName, fis) }
                            } else {
                                writeStoredFile(zos, entryName, soFile)
                            }
                        }
                    }
                }

                // 4. Add non-class resources from dependency JARs via streaming
                extraJavaResources.filter { it.exists() && it.length() > 0 }.forEach { jar ->
                    runCatching {
                        ZipInputStream(FileInputStream(jar)).use { zis ->
                            var entry = zis.nextEntry
                            while (entry != null) {
                                val n = entry.name
                                if (!entry.isDirectory &&
                                    !n.endsWith(".class") &&
                                    !n.startsWith("META-INF/MANIFEST.MF") &&
                                    !n.endsWith(".SF") &&
                                    !n.endsWith(".DSA") &&
                                    !n.endsWith(".RSA") &&
                                    !n.startsWith("res/") &&
                                    n != "AndroidManifest.xml" &&
                                    n != "resources.arsc" &&
                                    writtenNames.add(n)
                                ) {
                                    writeDeflatedStream(zos, n, zis)
                                }
                                zis.closeEntry()
                                entry = zis.nextEntry
                            }
                        }
                    }
                }
            }
        } finally {
            tempStreamCache.deleteRecursively()
        }
    }

    private fun copyStreamToFile(input: java.io.InputStream, dest: File) {
        val buf = ByteArray(STREAM_BUF_SIZE)
        FileOutputStream(dest).use { fos ->
            var read: Int
            while (input.read(buf).also { read = it } != -1) {
                fos.write(buf, 0, read)
            }
        }
    }

    private fun writeStoredFile(zos: ZipOutputStream, name: String, file: File) {
        val crc = CRC32()
        val buf = ByteArray(STREAM_BUF_SIZE)
        FileInputStream(file).use { fis ->
            var read: Int
            while (fis.read(buf).also { read = it } != -1) {
                crc.update(buf, 0, read)
            }
        }
        val entry = ZipEntry(name).apply {
            method = ZipEntry.STORED
            size = file.length()
            compressedSize = file.length()
            this.crc = crc.value
        }
        zos.putNextEntry(entry)
        FileInputStream(file).use { fis ->
            var read: Int
            while (fis.read(buf).also { read = it } != -1) {
                zos.write(buf, 0, read)
            }
        }
        zos.closeEntry()
    }

    private fun writeDeflatedStream(zos: ZipOutputStream, name: String, input: java.io.InputStream) {
        val entry = ZipEntry(name).apply {
            method = ZipEntry.DEFLATED
        }
        zos.putNextEntry(entry)
        val buf = ByteArray(STREAM_BUF_SIZE)
        var read: Int
        while (input.read(buf).also { read = it } != -1) {
            zos.write(buf, 0, read)
        }
        zos.closeEntry()
    }
}

class ZipalignWrapper(private val zipalignBin: File) {
    fun align(inputApk: File, outputApk: File): ProcessResult {
        if (!inputApk.exists()) {
            return ProcessResult(-1, "", "Input APK does not exist: ${inputApk.absolutePath}", 0L)
        }
        outputApk.parentFile?.mkdirs()
        if (outputApk.exists()) outputApk.delete()

        val alignment = detectPageAlignment()
        val cmd = listOf(
            zipalignBin.absolutePath,
            "-f",
            "-p",
            alignment.toString(),
            inputApk.absolutePath,
            outputApk.absolutePath
        )
        val apkSizeMb = (inputApk.length() / 1024L / 1024L).toInt()
        val timeout = ProcessRunner.computeTimeout(itemCount = apkSizeMb.coerceAtLeast(10), baseSec = 30L, perItemSec = 2.0)
        return ProcessRunner.run(cmd, timeoutSeconds = timeout)
    }

    fun verify(apk: File): ProcessResult {
        if (!apk.exists()) {
            return ProcessResult(-1, "", "APK does not exist: ${apk.absolutePath}", 0L)
        }
        val alignment = detectPageAlignment()
        val cmd = listOf(
            zipalignBin.absolutePath,
            "-c",
            "-p",
            alignment.toString(),
            apk.absolutePath
        )
        val sizeMb = (apk.length() / 1024L / 1024L).toInt()
        val timeout = ProcessRunner.computeTimeout(itemCount = sizeMb.coerceAtLeast(10), baseSec = 15L, perItemSec = 1.0)
        return ProcessRunner.run(cmd, timeoutSeconds = timeout)
    }

    internal fun detectPageAlignment(): Int {
        return try {
            val page = Os.sysconf(OsConstants._SC_PAGESIZE)
            when {
                page <= 4096L -> 4096
                page <= 16384L -> 16384
                page <= 65536L -> 65536
                else -> page.toInt()
            }
        } catch (_: Throwable) {
            4096
        }
    }
}

data class ApkInfoSummary(
    val packageName: String,
    val versionCode: Long,
    val versionName: String,
    val minSdk: Int,
    val targetSdk: Int,
    val label: String,
    val permissions: List<String>
)

object ApkAnalyzer {
    fun inspect(apkFile: File): ApkInfoSummary? = runCatching {
        ApkFile(apkFile).use { apk ->
            val meta = apk.apkMeta
            ApkInfoSummary(
                packageName = meta.packageName.orEmpty(),
                versionCode = meta.versionCode ?: 1L,
                versionName = meta.versionName.orEmpty(),
                minSdk = meta.minSdkVersion?.toIntOrNull() ?: 24,
                targetSdk = meta.targetSdkVersion?.toIntOrNull() ?: 34,
                label = meta.label.orEmpty(),
                permissions = meta.usesPermissions.orEmpty()
            )
        }
    }.getOrNull()
}

data class ApkVerificationResult(
    val verified: Boolean,
    val v1Verified: Boolean,
    val v2Verified: Boolean,
    val v3Verified: Boolean,
    val errors: List<String>,
    val warnings: List<String>,
    val summary: ApkInfoSummary?
)

object ApkVerifier {
    fun verify(apkFile: File): ApkVerificationResult {
        val result = AndroidApkVerifier.Builder(apkFile).build().verify()
        val summary = ApkAnalyzer.inspect(apkFile)
        return ApkVerificationResult(
            verified = result.isVerified,
            v1Verified = result.isVerifiedUsingV1Scheme,
            v2Verified = result.isVerifiedUsingV2Scheme,
            v3Verified = result.isVerifiedUsingV3Scheme,
            errors = result.errors.map { it.toString() },
            warnings = result.warnings.map { it.toString() },
            summary = summary
        )
    }
}

data class DiagnosticAction(
    val label: String,
    val description: String
)

data class InstallDiagnostic(
    val timestampMs: Long = System.currentTimeMillis(),
    val packageName: String,
    val statusCode: Int,
    val statusMessage: String,
    val suggestedActions: List<DiagnosticAction>
)

object DiagnosticHistory {
    private val items = mutableListOf<InstallDiagnostic>()

    @Synchronized
    fun record(item: InstallDiagnostic) {
        items.add(item)
        if (items.size > 50) items.removeAt(0)
    }

    @Synchronized
    fun all(): List<InstallDiagnostic> = items.toList()
}

object DiagnosticExporter {
    fun formatSummary(diag: InstallDiagnostic): String = buildString {
        appendLine("Install Diagnostic for ${diag.packageName}")
        appendLine("Status Code: ${diag.statusCode}")
        appendLine("Message: ${diag.statusMessage}")
        if (diag.suggestedActions.isNotEmpty()) {
            appendLine("Suggested Actions:")
            diag.suggestedActions.forEach { appendLine("- ${it.label}: ${it.description}") }
        }
    }
}

sealed class InstallOutcome {
    data class Installed(val packageName: String) : InstallOutcome()
    data class LaunchedSystemInstaller(val stagedApkPath: String, val note: String) : InstallOutcome()
    data class NeedsUserConfirmation(val intent: Intent, val message: String) : InstallOutcome()
    data class Failed(val message: String, val diagnostic: InstallDiagnostic? = null) : InstallOutcome()
}

class ApkInstallerV2(private val context: Context) {
    fun stageApkForInstall(sourceApk: File): File {
        val safeName = sourceApk.nameWithoutExtension.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".apk"
        val stageDir = File(context.cacheDir, "app_agent_apks").apply { mkdirs() }
        val staged = File(stageDir, safeName)
        sourceApk.copyTo(staged, overwrite = true)
        return staged
    }

    fun buildInstallIntent(sourceApk: File): Intent {
        val staged = stageApkForInstall(sourceApk)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", staged)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    suspend fun installApk(sourceApk: File, expectedPackageName: String): InstallOutcome {
        if (!sourceApk.exists() || sourceApk.length() == 0L) {
            return InstallOutcome.Failed("APK file does not exist: ${sourceApk.absolutePath}")
        }
        val staged = stageApkForInstall(sourceApk)

        // Try PackageInstaller session flow first (handles user-confirmation prompt cleanly)
        val action = "${context.packageName}.INSTALL_RESULT"
        val deferred = CompletableDeferred<InstallOutcome>()

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent == null) return
                when (intent.action) {
                    Intent.ACTION_PACKAGE_REMOVED -> {
                        val isReplacing = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
                        if (isReplacing) return
                    }
                    action -> {
                        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
                        val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                        when (status) {
                            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                                @Suppress("DEPRECATION")
                                val confirmIntent = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                                if (confirmIntent != null) {
                                    confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    runCatching { context.startActivity(confirmIntent) }
                                    deferred.complete(
                                        InstallOutcome.LaunchedSystemInstaller(
                                            staged.absolutePath,
                                            "System package installer confirmation opened."
                                        )
                                    )
                                } else {
                                    deferred.complete(InstallOutcome.Failed("Missing confirmation intent from PackageInstaller"))
                                }
                            }
                            PackageInstaller.STATUS_SUCCESS -> {
                                deferred.complete(InstallOutcome.Installed(expectedPackageName))
                            }
                            else -> {
                                val diag = InstallDiagnostic(
                                    packageName = expectedPackageName,
                                    statusCode = status,
                                    statusMessage = msg.ifBlank { "Install failed with status $status" },
                                    suggestedActions = listOf(
                                        DiagnosticAction(
                                            "Enable Install Unknown Apps",
                                            "Grant 'Install unknown apps' permission for ${context.packageName} in Android Settings."
                                        ),
                                        DiagnosticAction(
                                            "Uninstall Conflicting Signature",
                                            "If an app with package $expectedPackageName signed with a different key exists, uninstall it first."
                                        )
                                    )
                                )
                                DiagnosticHistory.record(diag)
                                deferred.complete(InstallOutcome.Failed(diag.statusMessage, diag))
                            }
                        }
                    }
                }
            }
        }

        val filter = IntentFilter(action).apply {
            addAction(Intent.ACTION_PACKAGE_REMOVED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)

        try {
            val pi = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(expectedPackageName)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
            }
            val sessionId = pi.createSession(params)
            val session = pi.openSession(sessionId)
            session.openWrite("base.apk", 0, staged.length()).use { out ->
                FileInputStream(staged).use { input -> input.copyTo(out) }
                session.fsync(out)
            }
            val callbackIntent = Intent(action).apply { setPackage(context.packageName) }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val pendingIntent = PendingIntent.getBroadcast(context, sessionId, callbackIntent, flags)
            session.commit(pendingIntent.intentSender)
            session.close()

            val outcome = withTimeoutOrNull(45_000L) { deferred.await() }
            if (outcome != null) return outcome

            // Fallback to FileProvider ACTION_VIEW if callback timed out
            val fallbackIntent = buildInstallIntent(staged)
            context.startActivity(fallbackIntent)
            return InstallOutcome.LaunchedSystemInstaller(
                staged.absolutePath,
                "Opened system installer for ${staged.name}"
            )
        } catch (t: Throwable) {
            AppAgentLogger.w("ApkInstallerV2", "PackageInstaller session failed (${t.message}); falling back to Intent")
            return runCatching {
                val fallbackIntent = buildInstallIntent(staged)
                context.startActivity(fallbackIntent)
                InstallOutcome.LaunchedSystemInstaller(
                    staged.absolutePath,
                    "Opened system installer for ${staged.name}"
                )
            }.getOrElse { err ->
                InstallOutcome.Failed("Install launch failed: ${err.message}")
            }
        } finally {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }
}
