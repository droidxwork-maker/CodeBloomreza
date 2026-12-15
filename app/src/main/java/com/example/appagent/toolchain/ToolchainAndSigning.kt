package com.example.appagent.toolchain

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.android.apksig.ApkSigner as AndroidApkSigner
import com.example.appagent.logger.AppAgentLogger
import org.bouncycastle.asn1.ASN1InputStream
import org.bouncycastle.asn1.ASN1OutputStream
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Security
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object AbiManager {
    fun primaryAbi(): String = Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a"

    fun hasExecutable(context: Context, baseName: String): Boolean =
        runCatching { resolveExecutable(context, baseName).exists() }.getOrDefault(false)

    fun resolveExecutable(context: Context, baseName: String): File {
        val nativeDir = File(context.applicationInfo.nativeLibraryDir)
        val candidates = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add("lib${baseName}_v12.so")
            }
            add("lib$baseName.so")
            add(baseName)
        }
        for (name in candidates) {
            val f = File(nativeDir, name)
            if (f.exists() && f.length() > 0) {
                if (!f.canExecute()) runCatching { f.setExecutable(true, true) }
                return f
            }
        }
        // Fallback check inside extracted toolchain bin directory
        val binDir = File(context.filesDir, "app_agent_toolchain/bin")
        for (name in candidates) {
            val f = File(binDir, name)
            if (f.exists() && f.length() > 0) {
                runCatching { f.setExecutable(true, true) }
                return f
            }
        }
        throw IllegalStateException(
            "Native tool binary not found for '$baseName' in ${nativeDir.absolutePath} (ABI=${primaryAbi()})."
        )
    }
}

class AndroidJarExtractor(private val context: Context) {
    fun ensureAndroidJar(compileSdk: Int): File {
        val root = File(context.filesDir, "app_agent_toolchain/sdk").apply { mkdirs() }
        val preferred = listOf(compileSdk, 36, 35, 34, 33).distinct()
        for (sdk in preferred) {
            val target = File(root, "android-$sdk/android.jar")
            if (isValidAndroidJar(target)) return target

            val assetCandidates = listOf(
                "sdk/android-$sdk/android.jar",
                "sdk/platforms/android-$sdk/android.jar"
            )
            for (assetPath in assetCandidates) {
                val copied = runCatching {
                    context.assets.open(assetPath).use { input ->
                        target.parentFile?.mkdirs()
                        val tmp = File(target.parentFile, "android.jar.tmp.${System.nanoTime()}")
                        FileOutputStream(tmp).use { output -> input.copyTo(output) }
                        if (target.exists()) target.delete()
                        if (!tmp.renameTo(target)) {
                            tmp.copyTo(target, overwrite = true)
                            tmp.delete()
                        }
                    }
                    true
                }.getOrDefault(false)
                if (copied && isValidAndroidJar(target)) {
                    AppAgentLogger.i("Toolchain", "Extracted $assetPath to ${target.absolutePath}")
                    return target
                }
            }
        }
        throw IllegalStateException(
            "Missing android.jar asset for SDK $compileSdk. Place android.jar under assets/sdk/android-$compileSdk/android.jar (or android-34)."
        )
    }

    private fun isValidAndroidJar(file: File): Boolean {
        if (!file.exists() || file.length() < 100_000L) return false
        return runCatching {
            ZipFile(file).use { it.getEntry("android/app/Activity.class") != null || it.entries().hasMoreElements() }
        }.getOrDefault(false)
    }
}

class ToolchainManager(private val context: Context) {
    private val toolchainRoot: File
        get() = File(context.filesDir, "app_agent_toolchain").apply { mkdirs() }

    private val jarExtractor = AndroidJarExtractor(context)
    private val keystoreExtractor = KeystoreExtractor(context)

    fun getAapt2Executable(): File = AbiManager.resolveExecutable(context, "aapt2")
    fun getZipalignExecutable(): File = AbiManager.resolveExecutable(context, "zipalign")
    fun getAndroidJar(compileSdk: Int): File = jarExtractor.ensureAndroidJar(compileSdk)

    fun getCoreLambdaStubsJar(): File =
        extractAssetIfNeeded("toolchain/core-lambda-stubs.jar", File(toolchainRoot, "core-lambda-stubs.jar"))

    fun getDesugarJdkLibsJar(): File =
        extractAssetIfNeeded("desugar/desugar_jdk_libs_nio.jar", File(toolchainRoot, "desugar/desugar_jdk_libs_nio.jar"))

    fun getDesugarConfigJson(): File =
        extractAssetIfNeeded("desugar/desugar_jdk_libs_nio.json", File(toolchainRoot, "desugar/desugar_jdk_libs_nio.json"))

    fun getDebugKeystore(): File = keystoreExtractor.ensureDebugKeystore()
    fun getReleaseKeystore(): File = keystoreExtractor.ensureReleaseKeystore()

    private fun extractAssetIfNeeded(assetPath: String, destFile: File): File {
        val assetBytes = runCatching {
            context.assets.open(assetPath).use { it.readBytes() }
        }.getOrNull()
        if (assetBytes == null || assetBytes.isEmpty()) {
            if (destFile.exists() && destFile.length() > 0L) return destFile
            throw IllegalStateException("Required asset missing: assets/$assetPath")
        }
        if (destFile.exists() && destFile.length() == assetBytes.size.toLong()) {
            return destFile
        }
        destFile.parentFile?.mkdirs()
        val tmp = File(destFile.parentFile, "${destFile.name}.tmp.${System.nanoTime()}")
        FileOutputStream(tmp).use { output -> output.write(assetBytes) }
        if (destFile.exists()) destFile.delete()
        if (!tmp.renameTo(destFile)) {
            tmp.copyTo(destFile, overwrite = true)
            tmp.delete()
        }
        if (!destFile.exists() || destFile.length() == 0L) {
            throw IllegalStateException("Failed to extract asset: assets/$assetPath")
        }
        return destFile
    }
}

class TemplateManager(private val context: Context) {
    fun copyTemplate(
        assetTemplateRoot: String,
        targetProjectDir: File,
        variables: Map<String, String>
    ) {
        targetProjectDir.mkdirs()
        copyAssetTree(assetTemplateRoot, targetProjectDir, variables)
    }

    private fun copyAssetTree(assetDir: String, destDir: File, variables: Map<String, String>) {
        val children = context.assets.list(assetDir).orEmpty()
        if (children.isEmpty()) return
        destDir.mkdirs()
        for (child in children) {
            val childAssetPath = "$assetDir/$child"
            val nested = context.assets.list(childAssetPath).orEmpty()
            val destChild = File(destDir, child)
            if (nested.isNotEmpty()) {
                copyAssetTree(childAssetPath, destChild, variables)
            } else {
                context.assets.open(childAssetPath).use { input ->
                    val ext = destChild.extension.lowercase()
                    if (ext in TEXT_EXTENSIONS) {
                        var content = input.readBytes().toString(Charsets.UTF_8)
                        variables.forEach { (k, v) ->
                            content = content.replace("\${$k}", v).replace("{{$k}}", v)
                        }
                        destChild.writeText(content, Charsets.UTF_8)
                    } else {
                        FileOutputStream(destChild).use { output -> input.copyTo(output) }
                    }
                }
            }
        }
    }

    companion object {
        private val TEXT_EXTENSIONS = setOf("java", "xml", "txt", "pro", "json", "gradle", "properties", "md")
    }
}

data class ProcessResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val durationMs: Long
) {
    val isSuccess: Boolean get() = exitCode == 0
    val combinedOutput: String
        get() = buildString {
            if (stdout.isNotBlank()) appendLine(stdout.trimEnd())
            if (stderr.isNotBlank()) appendLine(stderr.trimEnd())
        }.trim()
}

object ProcessRunner {
    fun run(
        command: List<String>,
        workingDir: File? = null,
        timeoutSeconds: Long = 120L,
        envExtras: Map<String, String> = emptyMap()
    ): ProcessResult {
        val start = System.currentTimeMillis()
        val pb = ProcessBuilder(command).apply {
            if (workingDir != null) directory(workingDir)
            if (envExtras.isNotEmpty()) environment().putAll(envExtras)
        }
        val process = pb.start()
        val stdoutBuf = StringBuilder()
        val stderrBuf = StringBuilder()

        val outThread = Thread {
            process.inputStream.bufferedReader().use { reader ->
                reader.lineSequence().forEach { stdoutBuf.appendLine(it) }
            }
        }
        val errThread = Thread {
            process.errorStream.bufferedReader().use { reader ->
                reader.lineSequence().forEach { stderrBuf.appendLine(it) }
            }
        }
        outThread.start()
        errThread.start()

        val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            outThread.join(1000)
            errThread.join(1000)
            return ProcessResult(
                exitCode = -1,
                stdout = stdoutBuf.toString(),
                stderr = "${stderrBuf}\nProcess timed out after ${timeoutSeconds}s",
                durationMs = System.currentTimeMillis() - start
            )
        }
        outThread.join(2000)
        errThread.join(2000)
        return ProcessResult(
            exitCode = process.exitValue(),
            stdout = stdoutBuf.toString(),
            stderr = stderrBuf.toString(),
            durationMs = System.currentTimeMillis() - start
        )
    }

    fun computeTimeout(itemCount: Int, baseSec: Long = 30L, perItemSec: Double = 1.0, maxSec: Long = 300L): Long {
        val computed = baseSec + (itemCount.coerceAtLeast(0) * perItemSec).toLong()
        return computed.coerceIn(baseSec, maxSec)
    }
}

data class KeystoreInfo(
    val keystoreFile: File,
    val storePassword: String,
    val keyAlias: String,
    val keyPassword: String
)

class KeystoreExtractor(private val context: Context) {
    private val keystoreDir: File
        get() = File(context.filesDir, "app_agent_toolchain/keystore").apply { mkdirs() }

    fun ensureDebugKeystore(): File {
        val dst = File(keystoreDir, "debug.keystore")
        if (dst.exists() && dst.length() > 100L) return dst
        val extracted = runCatching {
            context.assets.open("keystore/debug.keystore").use { input ->
                FileOutputStream(dst).use { out -> input.copyTo(out) }
            }
            true
        }.getOrDefault(false)
        if (extracted && dst.exists() && dst.length() > 100L) return dst
        DebugKeystoreGenerator.generate(dst)
        return dst
    }

    fun ensureReleaseKeystore(): File {
        val dst = File(keystoreDir, "release.keystore")
        if (dst.exists() && dst.length() > 100L) return dst
        val extracted = runCatching {
            context.assets.open("keystore/release.keystore").use { input ->
                FileOutputStream(dst).use { out -> input.copyTo(out) }
            }
            true
        }.getOrDefault(false)
        if (extracted && dst.exists() && dst.length() > 100L) return dst
        DebugKeystoreGenerator.generate(dst, alias = "release", storePass = "android", keyPass = "android")
        return dst
    }
}

object DebugKeystoreGenerator {
    fun generate(
        targetFile: File,
        alias: String = "androiddebugkey",
        storePass: String = "android",
        keyPass: String = "android"
    ) {
        ensureBouncyCastle()
        targetFile.parentFile?.mkdirs()
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(2048)
        val kp = kpg.generateKeyPair()

        val now = System.currentTimeMillis()
        val notBefore = java.util.Date(now - 24L * 3600L * 1000L)
        val notAfter = java.util.Date(now + 3650L * 24L * 3600L * 1000L)
        val subject = org.bouncycastle.asn1.x500.X500Name("CN=Android Debug,O=Android,C=US")
        val serial = java.math.BigInteger.valueOf(now)
        val certBuilder = org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder(
            subject, serial, notBefore, notAfter, subject, kp.public
        )
        val signer = org.bouncycastle.operator.jcajce.JcaContentSignerBuilder("SHA256withRSA")
            .setProvider(BouncyCastleProvider.PROVIDER_NAME)
            .build(kp.private)
        val holder = certBuilder.build(signer)
        val cert = org.bouncycastle.cert.jcajce.JcaX509CertificateConverter()
            .setProvider(BouncyCastleProvider.PROVIDER_NAME)
            .getCertificate(holder)

        val ks = KeyStore.getInstance("PKCS12", BouncyCastleProvider.PROVIDER_NAME)
        ks.load(null, null)
        ks.setKeyEntry(alias, kp.private, keyPass.toCharArray(), arrayOf(cert))
        FileOutputStream(targetFile).use { fos ->
            ks.store(fos, storePass.toCharArray())
        }
    }

    fun ensureBouncyCastle() {
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
            Security.insertProviderAt(BouncyCastleProvider(), 1)
        }
    }
}

class ReleaseKeystoreProperties(private val context: Context) {
    private val prefsFile: File
        get() = File(context.filesDir, "app_agent_toolchain/keystore/release_keystore.enc")

    fun save(alias: String, storePass: String, keyPass: String) {
        val json = JSONObject()
            .put("alias", alias)
            .put("storePass", storePass)
            .put("keyPass", keyPass)
            .toString()
        val encrypted = encrypt(json.toByteArray(Charsets.UTF_8))
        prefsFile.parentFile?.mkdirs()
        prefsFile.writeText(encrypted, Charsets.UTF_8)
    }

    fun loadOrDefault(): Triple<String, String, String> {
        if (!prefsFile.exists()) return Triple("release", "android", "android")
        return runCatching {
            val raw = decrypt(prefsFile.readText(Charsets.UTF_8)).toString(Charsets.UTF_8)
            val obj = JSONObject(raw)
            Triple(
                obj.optString("alias", "release"),
                obj.optString("storePass", "android"),
                obj.optString("keyPass", "android")
            )
        }.getOrDefault(Triple("release", "android", "android"))
    }

    private fun getOrCreateAesKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val alias = "app_agent_release_keystore_aes"
        val existing = ks.getKey(alias, null) as? SecretKey
        if (existing != null) return existing
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        kg.init(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return kg.generateKey()
    }

    private fun encrypt(plain: ByteArray): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateAesKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(plain)
        return Base64.encodeToString(iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): ByteArray {
        val parts = encoded.split(":", limit = 2)
        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
        val ct = Base64.decode(parts[1], Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateAesKey(), GCMParameterSpec(128, iv))
        return cipher.doFinal(ct)
    }
}

class ReleaseKeystoreManager(private val context: Context) {
    private val extractor = KeystoreExtractor(context)
    private val props = ReleaseKeystoreProperties(context)

    fun resolveKeystoreInfo(isRelease: Boolean): KeystoreInfo {
        if (!isRelease) {
            return KeystoreInfo(
                keystoreFile = extractor.ensureDebugKeystore(),
                storePassword = "android",
                keyAlias = "androiddebugkey",
                keyPassword = "android"
            )
        }
        val file = extractor.ensureReleaseKeystore()
        val (alias, storePass, keyPass) = props.loadOrDefault()
        return KeystoreInfo(file, storePass, alias, keyPass)
    }
}

object ApkSigner {
    fun signApk(
        inputApk: File,
        outputApk: File,
        keystoreInfo: KeystoreInfo,
        minSdk: Int
    ) {
        DebugKeystoreGenerator.ensureBouncyCastle()
        val ksBytes = normalizeDerIfBer(keystoreInfo.keystoreFile.readBytes())
        val keyStore = loadKeystoreWithFallback(ksBytes, keystoreInfo.storePassword)

        val alias = if (keyStore.containsAlias(keystoreInfo.keyAlias)) {
            keystoreInfo.keyAlias
        } else {
            keyStore.aliases().toList().firstOrNull { keyStore.isKeyEntry(it) }
                ?: throw IllegalStateException("No key entry found in keystore ${keystoreInfo.keystoreFile.name}")
        }

        val privateKey = keyStore.getKey(alias, keystoreInfo.keyPassword.toCharArray()) as? PrivateKey
            ?: throw IllegalStateException("Failed to load private key for alias '$alias'")
        val certs = keyStore.getCertificateChain(alias)
            ?.mapNotNull { it as? X509Certificate }
            ?.takeIf { it.isNotEmpty() }
            ?: throw IllegalStateException("No X509 certificate chain found for alias '$alias'")

        val signerConfig = AndroidApkSigner.SignerConfig.Builder(alias, privateKey, certs).build()
        outputApk.parentFile?.mkdirs()
        if (outputApk.exists()) outputApk.delete()

        AndroidApkSigner.Builder(listOf(signerConfig))
            .setInputApk(inputApk)
            .setOutputApk(outputApk)
            .setMinSdkVersion(minSdk)
            .setV1SigningEnabled(true)
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(true)
            .build()
            .sign()
    }

    private fun loadKeystoreWithFallback(bytes: ByteArray, password: String): KeyStore {
        val types = listOf("PKCS12", "JKS", "BKS")
        val providers = listOf<String?>(null, BouncyCastleProvider.PROVIDER_NAME)
        var lastError: Throwable? = null
        for (type in types) {
            for (prov in providers) {
                try {
                    val ks = if (prov == null) KeyStore.getInstance(type) else KeyStore.getInstance(type, prov)
                    ByteArrayInputStream(bytes).use { ks.load(it, password.toCharArray()) }
                    return ks
                } catch (t: Throwable) {
                    lastError = t
                }
            }
        }
        throw IllegalStateException("Unable to load keystore: ${lastError?.message}", lastError)
    }

    private fun normalizeDerIfBer(raw: ByteArray): ByteArray {
        if (raw.size >= 2 && raw[0] == 0x30.toByte() && raw[1] == 0x80.toByte()) {
            return runCatching {
                ASN1InputStream(ByteArrayInputStream(raw)).use { asnIn ->
                    val obj = asnIn.readObject()
                    val bos = ByteArrayOutputStream()
                    val derOut = ASN1OutputStream.create(bos, "DER")
                    derOut.writeObject(obj)
                    derOut.close()
                    bos.toByteArray()
                }
            }.getOrDefault(raw)
        }
        return raw
    }
}
