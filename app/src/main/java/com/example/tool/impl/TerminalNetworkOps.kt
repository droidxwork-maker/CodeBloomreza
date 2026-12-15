package com.example.tool.impl

import com.example.file.FileAccessRepository
import com.example.security.SecurityGuards
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.FileOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

internal data class StepOutcome(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val httpStatus: Int? = null
)

internal class TerminalNetworkOps(
    private val fileRepo: FileAccessRepository,
    private val httpClient: OkHttpClient
) {
    companion object {
        const val MAX_DOWNLOAD_BYTES = 25L * 1024 * 1024
        const val MAX_REDIRECTS = 5
    }

    fun handleDns(args: List<String>): StepOutcome {
        val rawTarget = args.firstOrNull { !it.startsWith("-") }
            ?: return StepOutcome(1, "", "dns: usage: dns <hostname_or_url>")
        val host = extractHost(rawTarget)
        return when (val check = SecurityGuards.validatePublicResolvedIps(host)) {
            is SecurityGuards.UrlValidationResult.Invalid -> StepOutcome(1, "", "dns: ${check.reason}")
            is SecurityGuards.UrlValidationResult.Valid -> {
                val addrs = InetAddress.getAllByName(host)
                val lines = addrs.map { "${it.hostName} -> ${it.hostAddress}" }
                StepOutcome(0, lines.joinToString("\n"), "")
            }
        }
    }

    fun handlePing(args: List<String>): StepOutcome {
        var count = 3
        var target: String? = null
        var i = 0
        while (i < args.size) {
            if (args[i] == "-c" && i + 1 < args.size) {
                count = args[i + 1].toIntOrNull()?.coerceIn(1, 5) ?: 3
                i++
            } else if (!args[i].startsWith("-")) {
                target = args[i]
            }
            i++
        }
        val raw = target ?: return StepOutcome(1, "", "ping: usage: ping [-c 3] <host>")
        val host = extractHost(raw)
        val dnsCheck = SecurityGuards.validatePublicResolvedIps(host)
        if (dnsCheck is SecurityGuards.UrlValidationResult.Invalid) {
            return StepOutcome(1, "", "ping: ${dnsCheck.reason}")
        }
        val ip = (dnsCheck as SecurityGuards.UrlValidationResult.Valid).normalizedUrl
        val port = if (raw.startsWith("http://", ignoreCase = true)) 80 else 443
        val sb = StringBuilder("TCP PING $host ($ip) port $port:\n")
        val rtts = mutableListOf<Long>()
        repeat(count) { seq ->
            val t0 = System.nanoTime()
            val ok = runCatching {
                Socket().use { sock ->
                    sock.connect(InetSocketAddress(ip, port), 4_000)
                }
            }.isSuccess
            val rttMs = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
            if (ok) {
                rtts.add(rttMs)
                sb.appendLine("seq=${seq + 1} connected to $ip:$port time=${rttMs}ms")
            } else {
                sb.appendLine("seq=${seq + 1} timeout/refused ($ip:$port)")
            }
        }
        val lossPct = ((count - rtts.size) * 100) / count
        val stats = if (rtts.isNotEmpty()) {
            "rtt min/avg/max = ${rtts.min()}/${rtts.average().toInt()}/${rtts.max()} ms"
        } else "100% failed"
        sb.append("$count probes, ${rtts.size} succeeded, $lossPct% loss | $stats")
        return StepOutcome(if (rtts.isNotEmpty()) 0 else 1, sb.toString(), "")
    }

    fun handlePortCheck(args: List<String>): StepOutcome {
        var timeoutSec = 5
        val positional = mutableListOf<String>()
        var i = 0
        while (i < args.size) {
            when {
                (args[i] == "-w" || args[i] == "-t") && i + 1 < args.size -> {
                    timeoutSec = args[++i].toIntOrNull()?.coerceIn(1, 20) ?: 5
                }
                !args[i].startsWith("-") -> positional.add(args[i])
            }
            i++
        }
        val rawHost = positional.getOrNull(0)
            ?: return StepOutcome(1, "", "nc: usage: nc [-w sec] <host> <port>")
        val port = positional.getOrNull(1)?.toIntOrNull()
            ?: return StepOutcome(1, "", "nc: missing numeric port (usage: nc <host> <port>)")
        if (port !in 1..65535) {
            return StepOutcome(1, "", "nc: invalid port $port (expected 1..65535)")
        }

        val host = extractHost(rawHost)
        val dnsCheck = SecurityGuards.validatePublicResolvedIps(host)
        if (dnsCheck is SecurityGuards.UrlValidationResult.Invalid) {
            return StepOutcome(1, "", "nc: SSRF blocked: ${dnsCheck.reason}")
        }
        val ip = (dnsCheck as SecurityGuards.UrlValidationResult.Valid).normalizedUrl
        val t0 = System.nanoTime()
        return runCatching {
            Socket().use { sock ->
                sock.connect(InetSocketAddress(ip, port), timeoutSec * 1000)
            }
            val ms = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
            StepOutcome(0, "Connection to $host ($ip) $port port [tcp/*] succeeded! (${ms}ms)", "")
        }.getOrElse { e ->
            StepOutcome(1, "", "nc: connect to $host ($ip) port $port failed: ${e.message}")
        }
    }

    fun handleSslCheck(args: List<String>): StepOutcome {
        val raw = args.firstOrNull { !it.startsWith("-") }
            ?: return StepOutcome(1, "", "sslcheck: usage: sslcheck <host[:port]>")
        val cleaned = raw.removePrefix("https://").removePrefix("http://").substringBefore("/")
        val host = cleaned.substringBefore(':').trim()
        val port = cleaned.substringAfter(':', "443").toIntOrNull()?.takeIf { it in 1..65535 } ?: 443
        if (host.isEmpty()) return StepOutcome(1, "", "sslcheck: invalid host")

        val dnsCheck = SecurityGuards.validatePublicResolvedIps(host)
        if (dnsCheck is SecurityGuards.UrlValidationResult.Invalid) {
            return StepOutcome(1, "", "sslcheck: ${dnsCheck.reason}")
        }
        val ip = (dnsCheck as SecurityGuards.UrlValidationResult.Valid).normalizedUrl

        return runCatching {
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val socket = (factory.createSocket() as SSLSocket)
            socket.use { s ->
                val params = SSLParameters()
                params.endpointIdentificationAlgorithm = "HTTPS"
                s.sslParameters = params
                s.soTimeout = 8_000
                s.connect(InetSocketAddress(ip, port), 6_000)
                s.startHandshake()
                val session = s.session
                val certs = session.peerCertificates.filterIsInstance<X509Certificate>()
                val leaf = certs.firstOrNull() ?: error("No X.509 certificate presented")
                val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US)
                val now = System.currentTimeMillis()
                val daysRemaining = ((leaf.notAfter.time - now) / (1000L * 60 * 60 * 24))
                val sha256 = MessageDigest.getInstance("SHA-256").digest(leaf.encoded)
                    .joinToString(":") { "%02X".format(it) }
                val sans = runCatching {
                    leaf.subjectAlternativeNames?.mapNotNull { entry ->
                        if (entry.size >= 2) entry[1]?.toString() else null
                    }.orEmpty()
                }.getOrDefault(emptyList())

                val out = buildString {
                    appendLine("TLS Certificate Report: $host:$port ($ip)")
                    appendLine("Protocol: ${session.protocol} | Cipher: ${session.cipherSuite}")
                    appendLine("Subject:  ${leaf.subjectX500Principal.name}")
                    appendLine("Issuer:   ${leaf.issuerX500Principal.name}")
                    appendLine("Valid:    ${dateFmt.format(leaf.notBefore)} -> ${dateFmt.format(leaf.notAfter)} ($daysRemaining days remaining)")
                    if (sans.isNotEmpty()) {
                        appendLine("SANs:     ${sans.take(10).joinToString(", ")}${if (sans.size > 10) " (+${sans.size - 10} more)" else ""}")
                    }
                    appendLine("Chain:    ${certs.size} certificate(s)")
                    append("SHA-256:  $sha256")
                }
                StepOutcome(0, out, "")
            }
        }.getOrElse { e ->
            StepOutcome(1, "", "sslcheck: TLS handshake failed for $host:$port: ${e.message}")
        }
    }

    fun handleCurl(args: List<String>, cwd: File, writtenFiles: MutableSet<String>): StepOutcome {
        var method = "GET"
        val headers = linkedMapOf<String, String>()
        var dataBody: String? = null
        val formFields = mutableListOf<String>()
        var outputPath: String? = null
        var saveRemoteName = false
        var includeHeaders = false
        var headOnly = false
        var followRedirects = false
        var resumeDownload = false
        var resumeOffset: Long? = null
        var maxTimeSec: Long? = null
        var url: String? = null

        var i = 0
        while (i < args.size) {
            val a = args[i]
            when {
                a == "-X" || a == "--request" -> if (i + 1 < args.size) {
                    method = args[++i].uppercase()
                }
                a == "-H" || a == "--header" -> if (i + 1 < args.size) {
                    val h = args[++i]
                    val colon = h.indexOf(':')
                    if (colon > 0) {
                        headers[h.substring(0, colon).trim()] = h.substring(colon + 1).trim()
                    }
                }
                a == "-d" || a == "--data" || a == "--data-raw" || a == "--data-binary" -> if (i + 1 < args.size) {
                    val rawD = args[++i]
                    if (rawD.startsWith("@") && rawD.length > 1) {
                        val fileArg = rawD.drop(1)
                        val f = fileRepo.resolvePathRelativeToBase(fileArg, cwd)
                            ?: return StepOutcome(1, "", "curl: cannot read @$fileArg (access denied)")
                        if (!f.exists() || !f.isFile) {
                            return StepOutcome(26, "", "curl: failed to open '@$fileArg': No such file")
                        }
                        if (f.length() > MAX_DOWNLOAD_BYTES) {
                            return StepOutcome(1, "", "curl: body file '$fileArg' exceeds 25MB limit")
                        }
                        dataBody = f.readText(Charsets.UTF_8)
                    } else {
                        dataBody = rawD
                    }
                    if (method == "GET") method = "POST"
                }
                a == "-F" || a == "--form" -> if (i + 1 < args.size) {
                    formFields.add(args[++i])
                    if (method == "GET") method = "POST"
                }
                a == "-o" || a == "--output" -> if (i + 1 < args.size) {
                    outputPath = args[++i]
                }
                a.startsWith("-o") && a.length > 2 -> outputPath = a.drop(2)
                a == "-O" || a == "--remote-name" -> saveRemoteName = true
                a == "-C" || a == "--continue-at" -> {
                    resumeDownload = true
                    if (i + 1 < args.size) {
                        val next = args[i + 1]
                        if (next == "-") {
                            i++
                        } else if (next.toLongOrNull() != null) {
                            resumeOffset = next.toLong().coerceAtLeast(0L)
                            i++
                        }
                    }
                }
                a == "-C-" -> resumeDownload = true
                a == "-m" || a == "--max-time" -> if (i + 1 < args.size) {
                    maxTimeSec = args[++i].toLongOrNull()?.coerceIn(2L, 90L)
                }
                a == "-i" || a == "--include" -> includeHeaders = true
                a == "-I" || a == "--head" -> {
                    headOnly = true
                    method = "HEAD"
                    includeHeaders = true
                }
                a == "-L" || a == "--location" -> followRedirects = true
                a == "-s" || a == "--silent" || a == "-S" || a == "--show-error" -> Unit
                !a.startsWith("-") && url == null -> url = a
                a.startsWith("http://", ignoreCase = true) || a.startsWith("https://", ignoreCase = true) -> url = a
            }
            i++
        }

        val targetUrl = url ?: return StepOutcome(2, "", "curl: no URL specified")
        return executeHttpTransfer(
            rawUrl = targetUrl,
            method = if (headOnly) "HEAD" else method,
            headers = headers,
            body = dataBody,
            formFields = formFields,
            outputPath = outputPath,
            saveRemoteName = saveRemoteName,
            includeHeaders = includeHeaders,
            followRedirects = followRedirects,
            resumeDownload = resumeDownload,
            explicitResumeOffset = resumeOffset,
            maxTimeSec = maxTimeSec,
            cwd = cwd,
            writtenFiles = writtenFiles
        )
    }

    fun handleWget(args: List<String>, cwd: File, writtenFiles: MutableSet<String>): StepOutcome {
        var outputPath: String? = null
        var toStdout = false
        var resume = false
        var urlListPath: String? = null
        val urls = mutableListOf<String>()

        var i = 0
        while (i < args.size) {
            val a = args[i]
            when {
                a == "-O" && i + 1 < args.size -> {
                    val dst = args[++i]
                    if (dst == "-") toStdout = true else outputPath = dst
                }
                a == "-c" || a == "--continue" -> resume = true
                a == "-i" || a == "--input-file" -> if (i + 1 < args.size) {
                    urlListPath = args[++i]
                }
                a == "-q" || a == "--quiet" || a == "-nc" -> Unit
                !a.startsWith("-") -> urls.add(a)
            }
            i++
        }

        if (urlListPath != null) {
            val listFile = fileRepo.resolvePathRelativeToBase(urlListPath, cwd)
                ?: return StepOutcome(1, "", "wget: '$urlListPath': Access denied")
            if (!listFile.exists() || !listFile.isFile) {
                return StepOutcome(1, "", "wget: '$urlListPath': No such file")
            }
            val parsedUrls = listFile.readLines(Charsets.UTF_8)
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .take(12)
            urls.addAll(parsedUrls)
        }

        if (urls.isEmpty()) return StepOutcome(2, "", "wget: missing URL")
        if (urls.size == 1) {
            return executeHttpTransfer(
                rawUrl = urls.first(),
                method = "GET",
                headers = emptyMap(),
                body = null,
                formFields = emptyList(),
                outputPath = outputPath,
                saveRemoteName = outputPath == null && !toStdout,
                includeHeaders = false,
                followRedirects = true,
                resumeDownload = resume,
                explicitResumeOffset = null,
                maxTimeSec = null,
                cwd = cwd,
                writtenFiles = writtenFiles
            )
        }

        val summaries = mutableListOf<String>()
        val errors = mutableListOf<String>()
        for (singleUrl in urls) {
            val res = executeHttpTransfer(
                rawUrl = singleUrl,
                method = "GET",
                headers = emptyMap(),
                body = null,
                formFields = emptyList(),
                outputPath = null,
                saveRemoteName = true,
                includeHeaders = false,
                followRedirects = true,
                resumeDownload = resume,
                explicitResumeOffset = null,
                maxTimeSec = null,
                cwd = cwd,
                writtenFiles = writtenFiles
            )
            if (res.exitCode == 0) {
                summaries.add(res.stdout)
            } else {
                errors.add("$singleUrl -> ${res.stderr}")
            }
        }
        val outText = buildString {
            appendLine("Batch wget finished (${summaries.size}/${urls.size} succeeded):")
            summaries.forEach { appendLine("  + $it") }
        }.trimEnd()
        return StepOutcome(
            exitCode = if (errors.isEmpty()) 0 else 1,
            stdout = outText,
            stderr = errors.joinToString("\n")
        )
    }

    private fun executeHttpTransfer(
        rawUrl: String,
        method: String,
        headers: Map<String, String>,
        body: String?,
        formFields: List<String>,
        outputPath: String?,
        saveRemoteName: Boolean,
        includeHeaders: Boolean,
        followRedirects: Boolean,
        resumeDownload: Boolean,
        explicitResumeOffset: Long?,
        maxTimeSec: Long?,
        cwd: File,
        writtenFiles: MutableSet<String>
    ): StepOutcome {
        var currentUrl = rawUrl.trim()
        var currentMethod = method
        var hops = 0
        val effectiveClient = if (maxTimeSec != null) {
            httpClient.newBuilder().callTimeout(maxTimeSec, TimeUnit.SECONDS).build()
        } else httpClient

        while (true) {
            val urlValidation = SecurityGuards.validateWebUrl(currentUrl)
            if (urlValidation is SecurityGuards.UrlValidationResult.Invalid) {
                return StepOutcome(1, "", "Security blocked URL: ${urlValidation.reason}")
            }
            val normalized = (urlValidation as SecurityGuards.UrlValidationResult.Valid).normalizedUrl
            val host = extractHost(normalized)
            val dnsCheck = SecurityGuards.validatePublicResolvedIps(host)
            if (dnsCheck is SecurityGuards.UrlValidationResult.Invalid) {
                return StepOutcome(1, "", "SSRF protection blocked host: ${dnsCheck.reason}")
            }

            val reqBuilder = Request.Builder().url(normalized)
                .header("User-Agent", "MyPersonalAgent-Terminal/2.0")
            headers.forEach { (k, v) -> reqBuilder.header(k, v) }

            val effectiveOutputPath = when {
                outputPath != null && outputPath != "-" -> outputPath
                saveRemoteName -> {
                    val candidate = normalized.substringBefore('?').substringAfterLast('/')
                        .ifBlank { "download_${System.currentTimeMillis()}.bin" }
                    SecurityGuards.sanitizeDownloadFilename(candidate)
                }
                else -> null
            }

            var resolvedDstFile: File? = null
            var resumeFromByte = 0L
            if (effectiveOutputPath != null) {
                resolvedDstFile = fileRepo.resolveWritableFile(effectiveOutputPath, cwd)
                    ?: return StepOutcome(
                        exitCode = 1,
                        stdout = "",
                        stderr = "Cannot write to '$effectiveOutputPath' (path traversal blocked or Full Mobile Storage permission required)."
                    )
                if (SecurityGuards.isDisallowedExecutableArtifact(resolvedDstFile.name)) {
                    return StepOutcome(
                        exitCode = 1,
                        stdout = "",
                        stderr = "Blocked download of executable binary extension (.${resolvedDstFile.extension}) per system security policy."
                    )
                }
                if (resumeDownload) {
                    val offset = explicitResumeOffset ?: if (resolvedDstFile.exists()) resolvedDstFile.length() else 0L
                    if (offset > 0L) {
                        resumeFromByte = offset
                        reqBuilder.header("Range", "bytes=$offset-")
                    }
                }
            }

            val reqBody = when {
                formFields.isNotEmpty() && currentMethod in setOf("POST", "PUT", "PATCH") -> {
                    val mb = MultipartBody.Builder().setType(MultipartBody.FORM)
                    for (entry in formFields) {
                        val eq = entry.indexOf('=')
                        if (eq <= 0) {
                            return StepOutcome(1, "", "curl: invalid -F field '$entry' (expected key=value or key=@file)")
                        }
                        val k = entry.substring(0, eq).trim()
                        val v = entry.substring(eq + 1).trim()
                        if (v.startsWith("@") && v.length > 1) {
                            val srcPath = v.drop(1)
                            val f = fileRepo.resolvePathRelativeToBase(srcPath, cwd)
                                ?: return StepOutcome(1, "", "curl: access denied to upload file '$srcPath'")
                            if (!f.exists() || !f.isFile) {
                                return StepOutcome(26, "", "curl: upload file not found '$srcPath'")
                            }
                            if (f.length() > MAX_DOWNLOAD_BYTES) {
                                return StepOutcome(1, "", "curl: upload file '$srcPath' exceeds 25MB cap")
                            }
                            mb.addFormDataPart(k, f.name, f.asRequestBody("application/octet-stream".toMediaTypeOrNull()))
                        } else {
                            mb.addFormDataPart(k, v)
                        }
                    }
                    mb.build()
                }
                currentMethod in setOf("POST", "PUT", "PATCH") -> {
                    val contentType = headers.entries.firstOrNull { it.key.equals("Content-Type", true) }?.value
                        ?: "application/json; charset=utf-8"
                    (body ?: "").toRequestBody(contentType.toMediaTypeOrNull())
                }
                else -> null
            }

            reqBuilder.method(currentMethod, reqBody)

            val response = try {
                effectiveClient.newCall(reqBuilder.build()).execute()
            } catch (e: Exception) {
                return StepOutcome(1, "", "Network error: ${e.message ?: "request failed"}")
            }

            response.use { r ->
                if (followRedirects && r.code in setOf(301, 302, 303, 307, 308) && hops < MAX_REDIRECTS) {
                    val loc = r.header("Location")?.trim().orEmpty()
                    if (loc.isNotEmpty()) {
                        currentUrl = runCatching { URI(normalized).resolve(loc).toString() }.getOrDefault(loc)
                        if (r.code == 303) currentMethod = "GET"
                        hops++
                        return@use
                    }
                }

                val headerBlock = if (includeHeaders) {
                    buildString {
                        appendLine("HTTP ${r.code} ${r.message}")
                        r.headers.forEach { (k, v) -> appendLine("$k: $v") }
                    }.trimEnd()
                } else ""

                if (resolvedDstFile != null) {
                    if (r.code == 416 && resumeFromByte > 0L) {
                        val disp = fileRepo.toDisplayPath(resolvedDstFile)
                        writtenFiles.add(disp)
                        return StepOutcome(0, "Already fully downloaded ($resumeFromByte bytes) -> $disp", "", 416)
                    }
                    if (!r.isSuccessful) {
                        return StepOutcome(
                            exitCode = 22,
                            stdout = "",
                            stderr = "HTTP ${r.code} ${r.message} from $normalized",
                            httpStatus = r.code
                        )
                    }
                    val respBody = r.body ?: return StepOutcome(1, "", "Empty HTTP response body", r.code)
                    val appendingResume = resumeFromByte > 0L && r.code == 206
                    resolvedDstFile.parentFile?.mkdirs()
                    if (resolvedDstFile.exists() && !appendingResume) {
                        fileRepo.snapshotBackupIfNeeded(resolvedDstFile)
                    }

                    var chunkBytes = 0L
                    runCatching {
                        respBody.byteStream().use { input ->
                            FileOutputStream(resolvedDstFile, appendingResume).use { out ->
                                val buf = ByteArray(8192)
                                var n: Int
                                while (input.read(buf).also { n = it } != -1) {
                                    chunkBytes += n
                                    val projectedSize = (if (appendingResume) resumeFromByte else 0L) + chunkBytes
                                    if (projectedSize > MAX_DOWNLOAD_BYTES) {
                                        throw IllegalStateException("Download exceeded 25MB limit")
                                    }
                                    out.write(buf, 0, n)
                                }
                            }
                        }
                    }.onFailure { e ->
                        if (!appendingResume) resolvedDstFile.delete()
                        return StepOutcome(1, "", "Download error: ${e.message}", r.code)
                    }

                    val displayPath = fileRepo.toDisplayPath(resolvedDstFile)
                    writtenFiles.add(displayPath)
                    val finalLength = resolvedDstFile.length()
                    val sha = computeSha256File(resolvedDstFile)
                    val resumeNote = if (appendingResume) " (resumed +$chunkBytes bytes)" else ""
                    val summary = buildString {
                        if (headerBlock.isNotEmpty()) appendLine(headerBlock)
                        append("Saved $finalLength bytes$resumeNote -> $displayPath | SHA-256: ${sha.take(16)}...")
                    }
                    return StepOutcome(0, summary, "", r.code)
                }

                val bodyText = if (currentMethod == "HEAD") {
                    ""
                } else {
                    val bytes = r.body?.byteStream()?.use { input ->
                        val maxRead = 160 * 1024
                        val buf = ByteArray(maxRead)
                        var offset = 0
                        while (offset < maxRead) {
                            val n = input.read(buf, offset, maxRead - offset)
                            if (n == -1) break
                            offset += n
                        }
                        buf.copyOf(offset)
                    } ?: ByteArray(0)
                    String(bytes, Charsets.UTF_8)
                }

                val combined = buildString {
                    if (headerBlock.isNotEmpty()) append(headerBlock)
                    if (headerBlock.isNotEmpty() && bodyText.isNotEmpty()) append("\n\n")
                    append(bodyText)
                }
                return StepOutcome(
                    exitCode = if (r.isSuccessful) 0 else 22,
                    stdout = combined,
                    stderr = if (!r.isSuccessful) "HTTP ${r.code} ${r.message}" else "",
                    httpStatus = r.code
                )
            }
        }
    }

    private fun extractHost(raw: String): String {
        val trimmed = raw.trim()
        val withScheme = if (trimmed.contains("://")) trimmed else "https://$trimmed"
        return runCatching { URI(withScheme).host.orEmpty() }
            .getOrDefault("")
            .ifBlank { trimmed.substringBefore('/').substringBefore(':') }
    }

    private fun computeSha256File(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(8192)
        file.inputStream().use { input ->
            var n: Int
            while (input.read(buf).also { n = it } != -1) {
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
