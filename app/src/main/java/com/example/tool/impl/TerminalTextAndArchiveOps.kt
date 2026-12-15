package com.example.tool.impl

import com.example.file.FileAccessRepository
import com.example.security.SecurityGuards
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Pure Kotlin stream/file text processors and USTAR tar/gzip helpers
 * shared across terminal tools and JVM unit tests.
 */
internal object TextStreamProcessors {

    fun runSed(input: String, expr: String, quietPrintMode: Boolean = false): Result<String> = runCatching {
        val trimmed = expr.trim()
        // s/pat/repl/[flags] (any delimiter char allowed after 's', e.g. s|a|b|g)
        if (trimmed.startsWith("s") && trimmed.length >= 4) {
            val delim = trimmed[1]
            val parts = splitEscapedDelim(trimmed.substring(2), delim)
            require(parts.size >= 2) { "Invalid sed substitution: $expr" }
            val pattern = parts[0]
            val replacement = parts[1].replace("&", "$0")
            val flags = parts.getOrElse(2) { "" }
            val global = 'g' in flags
            val ignoreCase = 'i' in flags
            val regex = if (ignoreCase) Regex(pattern, RegexOption.IGNORE_CASE) else Regex(pattern)
            val lines = input.lines()
            val outLines = lines.mapNotNull { line ->
                val matched = regex.containsMatchIn(line)
                val updated = if (matched) {
                    if (global) regex.replace(line, replacement) else regex.replaceFirst(line, replacement)
                } else line
                if (quietPrintMode) {
                    if (matched && 'p' in flags) updated else null
                } else {
                    updated
                }
            }
            return@runCatching outLines.joinToString("\n")
        }

        // /pattern/d
        if (trimmed.startsWith("/") && trimmed.endsWith("/d") && trimmed.length >= 4) {
            val pat = trimmed.substring(1, trimmed.length - 2)
            val regex = Regex(pat)
            return@runCatching input.lines().filterNot { regex.containsMatchIn(it) }.joinToString("\n")
        }

        // Line range e.g. 1,5p or 3p
        val rangeMatch = Regex("""^(\d+)(?:,(\d+))?([pd])$""").matchEntire(trimmed)
        if (rangeMatch != null) {
            val start = rangeMatch.groupValues[1].toInt().coerceAtLeast(1)
            val end = rangeMatch.groupValues[2].toIntOrNull()?.coerceAtLeast(start) ?: start
            val op = rangeMatch.groupValues[3]
            val lines = input.lines()
            val selected = lines.mapIndexedNotNull { idx, line ->
                val ln = idx + 1
                val inRange = ln in start..end
                when {
                    op == "p" && inRange -> line
                    op == "d" && !inRange -> line
                    op == "p" && !quietPrintMode -> line
                    else -> null
                }
            }
            return@runCatching selected.joinToString("\n")
        }

        error("Unsupported sed expression '$expr'. Supported: s/pat/repl/[gi], /pat/d, N,Mp, N,Md")
    }

    private fun splitEscapedDelim(body: String, delim: Char): List<String> {
        val parts = mutableListOf<String>()
        val cur = StringBuilder()
        var i = 0
        while (i < body.length) {
            val c = body[i]
            if (c == '\\' && i + 1 < body.length && body[i + 1] == delim) {
                cur.append(delim)
                i += 2
                continue
            }
            if (c == delim && parts.size < 2) {
                parts.add(cur.toString())
                cur.clear()
            } else {
                cur.append(c)
            }
            i++
        }
        parts.add(cur.toString())
        return parts
    }

    fun runAwk(input: String, program: String, fieldSep: String?): Result<String> = runCatching {
        val rawProg = program.trim()
        val condRegex = Regex("""^(?:(NR==\d+|/[^/]+/)\s*)?\{(.*)\}$""", setOf(RegexOption.DOT_MATCHES_ALL))
        val match = condRegex.matchEntire(rawProg)
            ?: error("Unsupported awk program '$program'. Expected optional pattern + '{print ...}'")
        val cond = match.groupValues[1].trim()
        val body = match.groupValues[2].trim()
        val printArgs = if (body.startsWith("print", ignoreCase = true)) {
            splitAwkPrintItems(body.drop(5).trim()).ifEmpty { listOf("$0") }
        } else {
            error("Supported awk action is '{print ...}'")
        }

        val sepRegex = if (fieldSep != null) Regex(Regex.escape(fieldSep)) else Regex("""\s+""")
        val lines = input.lines()
        val out = mutableListOf<String>()
        for ((idx, rawLine) in lines.withIndex()) {
            if (rawLine.isEmpty() && idx == lines.lastIndex) continue
            val nr = idx + 1
            val condOk = when {
                cond.isEmpty() -> true
                cond.startsWith("NR==") -> nr == cond.removePrefix("NR==").toIntOrNull()
                cond.startsWith("/") && cond.endsWith("/") -> Regex(cond.substring(1, cond.length - 1)).containsMatchIn(rawLine)
                else -> true
            }
            if (!condOk) continue

            val fields = if (fieldSep == null) {
                rawLine.trim().split(sepRegex).filter { it.isNotEmpty() }
            } else {
                rawLine.split(sepRegex)
            }
            val nf = fields.size
            val renderedCols = printArgs.map { exprItem ->
                evaluateAwkExprItem(exprItem, rawLine, fields, nr, nf)
            }
            out.add(renderedCols.joinToString(" "))
        }
        out.joinToString("\n")
    }

    private fun splitAwkPrintItems(raw: String): List<String> {
        if (raw.isEmpty()) return emptyList()
        val items = mutableListOf<String>()
        val cur = StringBuilder()
        var inDouble = false
        var inSingle = false
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            when {
                c == '\\' && inDouble && i + 1 < raw.length -> {
                    cur.append(c).append(raw[i + 1])
                    i += 2
                    continue
                }
                c == '"' && !inSingle -> {
                    inDouble = !inDouble
                    cur.append(c)
                }
                c == '\'' && !inDouble -> {
                    inSingle = !inSingle
                    cur.append(c)
                }
                c == ',' && !inDouble && !inSingle -> {
                    val trimmed = cur.toString().trim()
                    if (trimmed.isNotEmpty()) items.add(trimmed)
                    cur.clear()
                }
                else -> cur.append(c)
            }
            i++
        }
        val last = cur.toString().trim()
        if (last.isNotEmpty()) items.add(last)
        return items
    }

    private fun evaluateAwkExprItem(
        expr: String,
        rawLine: String,
        fields: List<String>,
        nr: Int,
        nf: Int
    ): String {
        val tokens = mutableListOf<String>()
        var i = 0
        while (i < expr.length) {
            val c = expr[i]
            if (c.isWhitespace()) {
                i++
                continue
            }
            if (c == '"' || c == '\'') {
                val quote = c
                val sb = StringBuilder()
                sb.append(quote)
                i++
                while (i < expr.length) {
                    val qc = expr[i]
                    if (qc == '\\' && i + 1 < expr.length) {
                        sb.append(qc).append(expr[i + 1])
                        i += 2
                    } else if (qc == quote) {
                        sb.append(qc)
                        i++
                        break
                    } else {
                        sb.append(qc)
                        i++
                    }
                }
                tokens.add(sb.toString())
            } else {
                val sb = StringBuilder()
                while (i < expr.length && !expr[i].isWhitespace() && expr[i] != '"' && expr[i] != '\'') {
                    sb.append(expr[i])
                    i++
                }
                tokens.add(sb.toString())
            }
        }
        return tokens.joinToString("") { tok ->
            when {
                tok == "$0" -> rawLine
                tok == "NR" -> nr.toString()
                tok == "NF" -> nf.toString()
                tok == "\$NF" -> fields.lastOrNull().orEmpty()
                tok.startsWith("$") -> {
                    val fIdx = tok.drop(1).toIntOrNull()
                    if (fIdx == null || fIdx <= 0) rawLine else fields.getOrElse(fIdx - 1) { "" }
                }
                (tok.startsWith("\"") && tok.endsWith("\"") && tok.length >= 2) ||
                    (tok.startsWith("'") && tok.endsWith("'") && tok.length >= 2) -> {
                    tok.substring(1, tok.length - 1)
                        .replace("\\t", "\t")
                        .replace("\\n", "\n")
                }
                else -> tok
            }
        }
    }

    fun runCut(input: String, delimiter: String, fieldsSpec: String?, charsSpec: String?): Result<String> = runCatching {
        val lines = input.lines()
        if (charsSpec != null) {
            val indices = parseOneBasedRanges(charsSpec, 10_000)
            return@runCatching lines.joinToString("\n") { line ->
                buildString {
                    for (i in indices) {
                        if (i - 1 in line.indices) append(line[i - 1])
                    }
                }
            }
        }
        require(fieldsSpec != null) { "cut: must specify -f <fields> or -c <chars>" }
        val indices = parseOneBasedRanges(fieldsSpec, 500)
        lines.joinToString("\n") { line ->
            val cols = line.split(delimiter)
            indices.mapNotNull { idx -> cols.getOrNull(idx - 1) }.joinToString(delimiter)
        }
    }

    private fun parseOneBasedRanges(spec: String, maxCol: Int): List<Int> {
        val set = linkedSetOf<Int>()
        for (part in spec.split(',')) {
            val trimmed = part.trim()
            if (trimmed.contains('-')) {
                val a = trimmed.substringBefore('-').toIntOrNull() ?: 1
                val b = trimmed.substringAfter('-').toIntOrNull() ?: maxCol
                for (n in a.coerceAtLeast(1)..b.coerceAtMost(maxCol)) set.add(n)
            } else {
                trimmed.toIntOrNull()?.takeIf { it in 1..maxCol }?.let { set.add(it) }
            }
        }
        return set.toList()
    }

    fun runSort(input: String, numeric: Boolean, reverse: Boolean, unique: Boolean, ignoreCase: Boolean, keyCol: Int?): String {
        val lines = input.lines().let { if (it.size > 1 && it.last().isEmpty()) it.dropLast(1) else it }
        fun extractKey(line: String): String {
            if (keyCol == null || keyCol <= 0) return line
            val cols = line.trim().split(Regex("""\s+"""))
            return cols.getOrElse(keyCol - 1) { "" }
        }

        val comparator = Comparator<String> { a, b ->
            val ka = extractKey(a)
            val kb = extractKey(b)
            val cmp = if (numeric) {
                val da = ka.toDoubleOrNull() ?: Double.NEGATIVE_INFINITY
                val db = kb.toDoubleOrNull() ?: Double.NEGATIVE_INFINITY
                da.compareTo(db)
            } else if (ignoreCase) {
                ka.compareTo(kb, ignoreCase = true)
            } else {
                ka.compareTo(kb)
            }
            if (reverse) -cmp else cmp
        }
        val sorted = lines.sortedWith(comparator)
        val finalLines = if (unique) sorted.distinctBy { if (ignoreCase) it.lowercase() else it } else sorted
        return finalLines.joinToString("\n")
    }

    fun runUniq(input: String, count: Boolean, onlyDuplicates: Boolean, onlyUnique: Boolean, ignoreCase: Boolean): String {
        val lines = input.lines().let { if (it.size > 1 && it.last().isEmpty()) it.dropLast(1) else it }
        if (lines.isEmpty()) return ""
        val groups = mutableListOf<Pair<String, Int>>()
        for (line in lines) {
            val prev = groups.lastOrNull()
            val matches = prev != null && if (ignoreCase) prev.first.equals(line, ignoreCase = true) else prev.first == line
            if (matches) {
                groups[groups.lastIndex] = prev.first to (prev.second + 1)
            } else {
                groups.add(line to 1)
            }
        }
        return groups.mapNotNull { (line, cnt) ->
            when {
                onlyDuplicates && cnt <= 1 -> null
                onlyUnique && cnt != 1 -> null
                count -> "${cnt.toString().padStart(5)} $line"
                else -> line
            }
        }.joinToString("\n")
    }

    fun runTr(input: String, fromSpec: String, toSpec: String?, deleteMode: Boolean, squeezeMode: Boolean): String {
        val fromChars = expandCharClassSet(fromSpec)
        if (deleteMode) {
            val set = fromChars.toHashSet()
            return buildString {
                for (c in input) {
                    if (c !in set) append(c)
                }
            }
        }
        val toChars = expandCharClassSet(toSpec.orEmpty())
        val map = HashMap<Char, Char>()
        if (toChars.isNotEmpty()) {
            fromChars.forEachIndexed { idx, ch ->
                map[ch] = toChars[minOf(idx, toChars.lastIndex)]
            }
        }
        val squeezeSet = if (squeezeMode) (if (toChars.isNotEmpty()) toChars else fromChars).toHashSet() else emptySet()
        val sb = StringBuilder(input.length)
        var lastChar: Char? = null
        for (ch in input) {
            val mapped = map[ch] ?: ch
            if (squeezeMode && mapped == lastChar && mapped in squeezeSet) {
                continue
            }
            sb.append(mapped)
            lastChar = mapped
        }
        return sb.toString()
    }

    private fun expandCharClassSet(spec: String): List<Char> {
        var resolved = spec
            .replace("[:lower:]", "a-z")
            .replace("[:upper:]", "A-Z")
            .replace("[:digit:]", "0-9")
            .replace("[:space:]", " \t\n")
            .replace("\\n", "\n")
            .replace("\\t", "\t")
        val out = mutableListOf<Char>()
        var i = 0
        while (i < resolved.length) {
            if (i + 2 < resolved.length && resolved[i + 1] == '-') {
                val start = resolved[i]
                val end = resolved[i + 2]
                if (start <= end) {
                    for (c in start..end) out.add(c)
                }
                i += 3
            } else {
                out.add(resolved[i])
                i++
            }
        }
        return out
    }

    fun runDiff(textA: String, textB: String, labelA: String, labelB: String, ignoreCase: Boolean): Pair<Int, String> {
        val a = textA.lines()
        val b = textB.lines()
        val n = a.size
        val m = b.size
        // LCS DP bounded cleanly to prevent excessive memory on huge files
        if (n * m > 400_000) {
            val lineOut = StringBuilder()
            lineOut.appendLine("--- $labelA")
            lineOut.appendLine("+++ $labelB")
            var diffs = 0
            for (idx in 0 until maxOf(n, m)) {
                val la = a.getOrNull(idx)
                val lb = b.getOrNull(idx)
                val eq = la != null && lb != null && (if (ignoreCase) la.equals(lb, true) else la == lb)
                if (!eq) {
                    diffs++
                    if (la != null) lineOut.appendLine("- [${idx + 1}] $la")
                    if (lb != null) lineOut.appendLine("+ [${idx + 1}] $lb")
                }
            }
            return (if (diffs == 0) 0 else 1) to (if (diffs == 0) "(files are identical)" else lineOut.toString().trimEnd())
        }

        val dp = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) {
            for (j in m - 1 downTo 0) {
                val eq = if (ignoreCase) a[i].equals(b[j], true) else a[i] == b[j]
                dp[i][j] = if (eq) dp[i + 1][j + 1] + 1 else maxOf(dp[i + 1][j], dp[i][j + 1])
            }
        }
        val sb = StringBuilder()
        sb.appendLine("--- $labelA")
        sb.appendLine("+++ $labelB")
        var i = 0
        var j = 0
        var hasDiff = false
        while (i < n || j < m) {
            val eq = i < n && j < m && (if (ignoreCase) a[i].equals(b[j], true) else a[i] == b[j])
            if (eq) {
                i++
                j++
            } else if (j < m && (i == n || dp[i][j + 1] >= dp[i + 1][j])) {
                hasDiff = true
                sb.appendLine("+ [${j + 1}] ${b[j]}")
                j++
            } else {
                hasDiff = true
                sb.appendLine("- [${i + 1}] ${a[i]}")
                i++
            }
        }
        return if (!hasDiff) 0 to "(files are identical)" else 1 to sb.toString().trimEnd()
    }

    // Minimal pure-Kotlin POSIX USTAR TAR reader & writer (512-byte header blocks)
    data class TarEntryData(val name: String, val isDirectory: Boolean, val bytes: ByteArray)

    fun writeTarArchive(entries: List<TarEntryData>, outputStream: OutputStream) {
        val zeroBlock = ByteArray(512)
        for (e in entries) {
            val normalizedName = e.name.trimStart('/').replace('\\', '/').take(99)
            val header = ByteArray(512)
            writeAscii(header, 0, 100, normalizedName)
            writeOctal(header, 100, 8, if (e.isDirectory) 0x1ED else 0x1A4) // 0755 / 0644
            writeOctal(header, 108, 8, 0)
            writeOctal(header, 116, 8, 0)
            val data = if (e.isDirectory) ByteArray(0) else e.bytes
            writeOctal(header, 124, 12, data.size.toLong())
            writeOctal(header, 136, 12, System.currentTimeMillis() / 1000L)
            for (k in 148 until 156) header[k] = ' '.code.toByte()
            header[156] = if (e.isDirectory) '5'.code.toByte() else '0'.code.toByte()
            writeAscii(header, 257, 6, "ustar")
            header[263] = '0'.code.toByte()
            header[264] = '0'.code.toByte()
            var sum = 0
            for (b in header) sum += (b.toInt() and 0xFF)
            writeOctalChecksum(header, 148, 8, sum.toLong())

            outputStream.write(header)
            if (data.isNotEmpty()) {
                outputStream.write(data)
                val pad = (512 - (data.size % 512)) % 512
                if (pad > 0) outputStream.write(zeroBlock, 0, pad)
            }
        }
        outputStream.write(zeroBlock)
        outputStream.write(zeroBlock)
        outputStream.flush()
    }

    fun readTarArchive(inputStream: InputStream): List<TarEntryData> {
        val entries = mutableListOf<TarEntryData>()
        val header = ByteArray(512)
        while (true) {
            val read = readFully(inputStream, header)
            if (read < 512 || header.all { it.toInt() == 0 }) break
            val name = readAscii(header, 0, 100)
            if (name.isEmpty()) break
            val typeFlag = header[156].toInt().toChar()
            val size = parseOctal(header, 124, 12).coerceAtLeast(0L)
            val isDir = typeFlag == '5' || name.endsWith("/")
            val data = if (size > 0 && !isDir) {
                require(size <= 25L * 1024 * 1024) { "TAR entry '$name' exceeds 25MB limit" }
                val buf = ByteArray(size.toInt())
                val actual = readFully(inputStream, buf)
                if (actual < buf.size) buf.copyOf(actual) else buf
            } else ByteArray(0)
            val rem = (512L - (size % 512L)) % 512L
            if (rem > 0L) skipFully(inputStream, rem)
            entries.add(TarEntryData(name = name, isDirectory = isDir, bytes = data))
        }
        return entries
    }

    private fun readFully(input: InputStream, buf: ByteArray): Int {
        var off = 0
        while (off < buf.size) {
            val n = input.read(buf, off, buf.size - off)
            if (n == -1) break
            off += n
        }
        return off
    }

    private fun skipFully(input: InputStream, bytesToSkip: Long) {
        var remaining = bytesToSkip
        val discard = ByteArray(512)
        while (remaining > 0) {
            val n = input.read(discard, 0, minOf(remaining.toInt(), discard.size))
            if (n == -1) break
            remaining -= n
        }
    }

    private fun writeAscii(buf: ByteArray, offset: Int, len: Int, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val count = minOf(len, bytes.size)
        System.arraycopy(bytes, 0, buf, offset, count)
    }

    private fun writeOctal(buf: ByteArray, offset: Int, len: Int, value: Long) {
        val oct = value.toString(8).padStart(len - 1, '0').takeLast(len - 1)
        writeAscii(buf, offset, len - 1, oct)
        buf[offset + len - 1] = 0
    }

    private fun writeOctalChecksum(buf: ByteArray, offset: Int, len: Int, value: Long) {
        val oct = value.toString(8).padStart(len - 2, '0').takeLast(len - 2)
        writeAscii(buf, offset, len - 2, oct)
        buf[offset + len - 2] = 0
        buf[offset + len - 1] = ' '.code.toByte()
    }

    private fun readAscii(buf: ByteArray, offset: Int, len: Int): String {
        var end = offset
        while (end < offset + len && buf[end].toInt() != 0) end++
        return String(buf, offset, end - offset, Charsets.UTF_8)
    }

    private fun parseOctal(buf: ByteArray, offset: Int, len: Int): Long {
        val raw = readAscii(buf, offset, len).trim().trim('\u0000', ' ')
        return raw.toLongOrNull(8) ?: 0L
    }
}

internal class TerminalTextAndArchiveOps(
    private val fileRepo: FileAccessRepository,
    private val resolveGlobInputs: (List<String>, File) -> List<File>
) {
    fun handleChecksum(cmd: String, args: List<String>, stdin: String, cwd: File): StepOutcome {
        val algo = if (cmd == "md5sum") "MD5" else "SHA-256"
        val rawPaths = args.filterNot { it.startsWith("-") }
        if (rawPaths.isEmpty()) {
            val digest = MessageDigest.getInstance(algo).digest(stdin.toByteArray(Charsets.UTF_8))
            return StepOutcome(0, "${digest.toHex()}  -", "")
        }
        val files = resolveGlobInputs(rawPaths, cwd)
        if (files.isEmpty()) {
            val p = rawPaths.first()
            return StepOutcome(1, "", "$cmd: $p: No such file")
        }
        val out = StringBuilder()
        for (f in files) {
            if (!f.exists() || !f.isFile) {
                val fName = f.name
                return StepOutcome(1, "", "$cmd: $fName: No such file")
            }
            val digest = MessageDigest.getInstance(algo)
            val buf = ByteArray(8192)
            FileInputStream(f).use { input ->
                var n: Int
                while (input.read(buf).also { n = it } != -1) {
                    digest.update(buf, 0, n)
                }
            }
            out.appendLine("${digest.digest().toHex()}  ${fileRepo.toDisplayPath(f)}")
        }
        return StepOutcome(0, out.toString().trimEnd(), "")
    }

    fun handleGrep(args: List<String>, stdin: String, cwd: File): StepOutcome {
        var ignoreCase = false
        var lineNumbers = false
        var invert = false
        val positional = mutableListOf<String>()
        for (a in args) {
            if (a.startsWith("-") && a.length > 1) {
                if ('i' in a) ignoreCase = true
                if ('n' in a) lineNumbers = true
                if ('v' in a) invert = true
            } else {
                positional.add(a)
            }
        }
        val pattern = positional.firstOrNull() ?: return StepOutcome(2, "", "grep: missing pattern")
        val regex = runCatching {
            if (ignoreCase) Regex(pattern, RegexOption.IGNORE_CASE) else Regex(pattern)
        }.getOrElse { e ->
            return StepOutcome(2, "", "grep: invalid regex: ${e.message}")
        }
        val content = if (positional.size > 1) {
            val files = resolveGlobInputs(positional.drop(1), cwd)
            if (files.isEmpty()) return StepOutcome(2, "", "grep: ${positional[1]}: No such file")
            files.filter { it.exists() && it.isFile }.joinToString("\n") { it.readText(Charsets.UTF_8) }
        } else stdin

        val matched = content.lines().mapIndexedNotNull { idx, line ->
            val hit = regex.containsMatchIn(line)
            val keep = if (invert) !hit else hit
            if (keep) {
                if (lineNumbers) "${idx + 1}:$line" else line
            } else null
        }
        return if (matched.isEmpty()) StepOutcome(1, "", "") else StepOutcome(0, matched.joinToString("\n"), "")
    }

    fun handleJq(args: List<String>, stdin: String, cwd: File): StepOutcome {
        val clean = args.filterNot { it == "-r" || it == "--raw-output" || it == "-c" }
        val query = clean.firstOrNull() ?: "."
        val filePath = clean.getOrNull(1)
        val rawJson = if (filePath != null) {
            val f = fileRepo.resolvePathRelativeToBase(filePath, cwd)
                ?: return StepOutcome(1, "", "jq: $filePath: Access denied")
            if (!f.exists() || !f.isFile) return StepOutcome(1, "", "jq: $filePath: No such file")
            f.readText(Charsets.UTF_8)
        } else {
            stdin
        }
        return evaluateJqQuery(rawJson, query).fold(
            onSuccess = { StepOutcome(0, it, "") },
            onFailure = { StepOutcome(2, "", "jq: ${it.message}") }
        )
    }

    fun handleSed(args: List<String>, stdin: String, cwd: File): StepOutcome {
        var quiet = false
        val positional = mutableListOf<String>()
        for (a in args) {
            when (a) {
                "-n", "--quiet" -> quiet = true
                "-E", "-r", "-e" -> {}
                else -> positional.add(a)
            }
        }
        val expr = positional.firstOrNull() ?: return StepOutcome(1, "", "sed: missing expression")
        val (text, err) = readFileOrStdin(positional.drop(1), stdin, cwd, "sed")
        if (err != null) return err
        return TextStreamProcessors.runSed(text.orEmpty(), expr, quiet).fold(
            onSuccess = { StepOutcome(0, it, "") },
            onFailure = { StepOutcome(1, "", "sed: ${it.message}") }
        )
    }

    fun handleAwk(args: List<String>, stdin: String, cwd: File): StepOutcome {
        var sep: String? = null
        val positional = mutableListOf<String>()
        var i = 0
        while (i < args.size) {
            val a = args[i]
            when {
                a == "-F" && i + 1 < args.size -> sep = args[++i]
                a.startsWith("-F") && a.length > 2 -> sep = a.drop(2)
                else -> positional.add(a)
            }
            i++
        }
        val prog = positional.firstOrNull() ?: return StepOutcome(1, "", "awk: missing program")
        val (text, err) = readFileOrStdin(positional.drop(1), stdin, cwd, "awk")
        if (err != null) return err
        return TextStreamProcessors.runAwk(text.orEmpty(), prog, sep).fold(
            onSuccess = { StepOutcome(0, it, "") },
            onFailure = { StepOutcome(1, "", "awk: ${it.message}") }
        )
    }

    fun handleCut(args: List<String>, stdin: String, cwd: File): StepOutcome {
        var delim = "\t"
        var fields: String? = null
        var chars: String? = null
        val positional = mutableListOf<String>()
        var i = 0
        while (i < args.size) {
            val a = args[i]
            when {
                a == "-d" && i + 1 < args.size -> delim = args[++i]
                a.startsWith("-d") && a.length > 2 -> delim = a.drop(2)
                a == "-f" && i + 1 < args.size -> fields = args[++i]
                a.startsWith("-f") && a.length > 2 -> fields = a.drop(2)
                a == "-c" && i + 1 < args.size -> chars = args[++i]
                a.startsWith("-c") && a.length > 2 -> chars = a.drop(2)
                !a.startsWith("-") -> positional.add(a)
            }
            i++
        }
        val (text, err) = readFileOrStdin(positional, stdin, cwd, "cut")
        if (err != null) return err
        return TextStreamProcessors.runCut(text.orEmpty(), delim, fields, chars).fold(
            onSuccess = { StepOutcome(0, it, "") },
            onFailure = { StepOutcome(1, "", it.message ?: "cut failed") }
        )
    }

    fun handleSort(args: List<String>, stdin: String, cwd: File): StepOutcome {
        var numeric = false
        var reverse = false
        var unique = false
        var ignoreCase = false
        var keyCol: Int? = null
        val positional = mutableListOf<String>()
        var i = 0
        while (i < args.size) {
            val a = args[i]
            if (a == "-k" && i + 1 < args.size) {
                keyCol = args[++i].substringBefore(',').toIntOrNull()
            } else if (a.startsWith("-") && a.length > 1) {
                if ('n' in a) numeric = true
                if ('r' in a) reverse = true
                if ('u' in a) unique = true
                if ('f' in a) ignoreCase = true
            } else {
                positional.add(a)
            }
            i++
        }
        val (text, err) = readFileOrStdin(positional, stdin, cwd, "sort")
        if (err != null) return err
        return StepOutcome(0, TextStreamProcessors.runSort(text.orEmpty(), numeric, reverse, unique, ignoreCase, keyCol), "")
    }

    fun handleUniq(args: List<String>, stdin: String, cwd: File): StepOutcome {
        var count = false
        var dup = false
        var uniq = false
        var ignoreCase = false
        val positional = mutableListOf<String>()
        for (a in args) {
            if (a.startsWith("-") && a.length > 1) {
                if ('c' in a) count = true
                if ('d' in a) dup = true
                if ('u' in a) uniq = true
                if ('i' in a) ignoreCase = true
            } else positional.add(a)
        }
        val (text, err) = readFileOrStdin(positional, stdin, cwd, "uniq")
        if (err != null) return err
        return StepOutcome(0, TextStreamProcessors.runUniq(text.orEmpty(), count, dup, uniq, ignoreCase), "")
    }

    fun handleTr(args: List<String>, stdin: String): StepOutcome {
        var delete = false
        var squeeze = false
        val positional = mutableListOf<String>()
        for (a in args) {
            if (a.startsWith("-") && a.length > 1) {
                if ('d' in a) delete = true
                if ('s' in a) squeeze = true
            } else positional.add(a)
        }
        val from = positional.getOrNull(0) ?: return StepOutcome(1, "", "tr: usage: tr [-d|-s] <set1> [set2]")
        val to = positional.getOrNull(1)
        return StepOutcome(0, TextStreamProcessors.runTr(stdin, from, to, delete, squeeze), "")
    }

    fun handleDiff(args: List<String>, cwd: File): StepOutcome {
        var ignoreCase = false
        val paths = mutableListOf<String>()
        for (a in args) {
            if (a.startsWith("-")) {
                if ('i' in a) ignoreCase = true
            } else paths.add(a)
        }
        if (paths.size < 2) return StepOutcome(2, "", "diff: usage: diff [-i] <file1> <file2>")
        val f1 = fileRepo.resolvePathRelativeToBase(paths[0], cwd)
            ?: return StepOutcome(2, "", "diff: ${paths[0]}: Access denied")
        val f2 = fileRepo.resolvePathRelativeToBase(paths[1], cwd)
            ?: return StepOutcome(2, "", "diff: ${paths[1]}: Access denied")
        if (!f1.exists() || !f1.isFile) return StepOutcome(2, "", "diff: ${paths[0]}: No such file")
        if (!f2.exists() || !f2.isFile) return StepOutcome(2, "", "diff: ${paths[1]}: No such file")
        val (code, out) = TextStreamProcessors.runDiff(
            textA = f1.readText(Charsets.UTF_8),
            textB = f2.readText(Charsets.UTF_8),
            labelA = fileRepo.toDisplayPath(f1),
            labelB = fileRepo.toDisplayPath(f2),
            ignoreCase = ignoreCase
        )
        return StepOutcome(code, out, "")
    }

    fun handleBase64(args: List<String>, stdin: String, cwd: File): StepOutcome {
        val decode = "-d" in args || "--decode" in args
        val positional = args.filterNot { it.startsWith("-") }
        val inputBytes = if (positional.isNotEmpty()) {
            val maybeFile = fileRepo.resolvePathRelativeToBase(positional.first(), cwd)
            if (maybeFile != null && maybeFile.exists() && maybeFile.isFile) {
                maybeFile.readBytes()
            } else {
                positional.joinToString(" ").toByteArray(Charsets.UTF_8)
            }
        } else {
            stdin.toByteArray(Charsets.UTF_8)
        }
        return runCatching {
            if (decode) {
                val decoded = Base64.getDecoder().decode(String(inputBytes, Charsets.UTF_8).trim())
                StepOutcome(0, String(decoded, Charsets.UTF_8), "")
            } else {
                StepOutcome(0, Base64.getEncoder().encodeToString(inputBytes), "")
            }
        }.getOrElse { e ->
            StepOutcome(1, "", "base64: ${e.message}")
        }
    }

    fun handleZip(args: List<String>, cwd: File, writtenFiles: MutableSet<String>): StepOutcome {
        val clean = args.filterNot { it.startsWith("-") }
        if (clean.size < 2) return StepOutcome(1, "", "zip: usage: zip <archive.zip> <file_or_dir...>")
        val dstZip = fileRepo.resolveWritableFile(clean[0], cwd)
            ?: return StepOutcome(1, "", "zip: invalid output path '${clean[0]}'")
        val inputs = resolveGlobInputs(clean.drop(1), cwd)
        if (inputs.isEmpty()) return StepOutcome(1, "", "zip: no matching source files")
        return runCatching {
            dstZip.parentFile?.mkdirs()
            var count = 0
            val usedEntryNames = HashSet<String>()
            fun uniqueEntryName(candidate: String): String {
                if (usedEntryNames.add(candidate)) return candidate
                val slashIdx = candidate.lastIndexOf('/')
                val dirPrefix = if (slashIdx >= 0) candidate.substring(0, slashIdx + 1) else ""
                val filePart = if (slashIdx >= 0) candidate.substring(slashIdx + 1) else candidate
                val dotIdx = filePart.lastIndexOf('.')
                val stem = if (dotIdx > 0) filePart.substring(0, dotIdx) else filePart
                val ext = if (dotIdx > 0) filePart.substring(dotIdx) else ""
                var counter = 1
                while (true) {
                    val alt = "${dirPrefix}${stem}_$counter$ext"
                    if (usedEntryNames.add(alt)) return alt
                    counter++
                }
            }
            ZipOutputStream(BufferedOutputStream(FileOutputStream(dstZip))).use { zos ->
                for (src in inputs) {
                    if (!src.exists()) continue
                    if (src.isFile) {
                        val safeName = SecurityGuards.sanitizeDownloadFilename(src.name).ifBlank { "file" }
                        zos.putNextEntry(ZipEntry(uniqueEntryName(safeName)))
                        FileInputStream(src).use { it.copyTo(zos) }
                        zos.closeEntry()
                        count++
                    } else if (src.isDirectory) {
                        val baseParent = src.parentFile ?: src
                        src.walkTopDown().filter { it.isFile }.forEach { f ->
                            val rel = f.relativeTo(baseParent).path.replace('\\', '/')
                            zos.putNextEntry(ZipEntry(uniqueEntryName(rel)))
                            FileInputStream(f).use { it.copyTo(zos) }
                            zos.closeEntry()
                            count++
                        }
                    }
                }
            }
            val disp = fileRepo.toDisplayPath(dstZip)
            writtenFiles.add(disp)
            StepOutcome(0, "Created $disp ($count entries, ${dstZip.length()} bytes)", "")
        }.getOrElse { e ->
            StepOutcome(1, "", "zip: ${e.message}")
        }
    }

    fun handleUnzip(args: List<String>, cwd: File, writtenFiles: MutableSet<String>): StepOutcome {
        var destArg = "."
        val positional = mutableListOf<String>()
        var i = 0
        while (i < args.size) {
            if (args[i] == "-d" && i + 1 < args.size) {
                destArg = args[++i]
            } else if (!args[i].startsWith("-")) {
                positional.add(args[i])
            }
            i++
        }
        val zipArg = positional.firstOrNull() ?: return StepOutcome(1, "", "unzip: usage: unzip <archive.zip> [-d <dir>]")
        val zipFile = fileRepo.resolvePathRelativeToBase(zipArg, cwd)
            ?: return StepOutcome(1, "", "unzip: cannot access '$zipArg'")
        if (!zipFile.exists() || !zipFile.isFile) return StepOutcome(1, "", "unzip: '$zipArg' not found")
        val destDir = fileRepo.resolveWritableFile(destArg, cwd)
            ?: return StepOutcome(1, "", "unzip: cannot write to '$destArg'")
        destDir.mkdirs()

        return runCatching {
            val extracted = mutableListOf<String>()
            ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
                var entry: ZipEntry?
                while (zis.nextEntry.also { entry = it } != null) {
                    val e = entry!!
                    val safeDest = SecurityGuards.resolveSafeWorkspaceFile(destDir, e.name)
                        ?: throw SecurityException("Blocked Zip-Slip entry: ${e.name}")
                    if (SecurityGuards.isDisallowedExecutableArtifact(safeDest.name)) {
                        throw SecurityException("Blocked disallowed executable entry: ${e.name}")
                    }
                    if (e.isDirectory) {
                        safeDest.mkdirs()
                    } else {
                        safeDest.parentFile?.mkdirs()
                        FileOutputStream(safeDest).use { out -> zis.copyTo(out) }
                        val disp = fileRepo.toDisplayPath(safeDest)
                        extracted.add(disp)
                        writtenFiles.add(disp)
                    }
                    zis.closeEntry()
                }
            }
            StepOutcome(0, "Extracted ${extracted.size} file(s) into ${fileRepo.toDisplayPath(destDir)}", "")
        }.getOrElse { e ->
            StepOutcome(1, "", "unzip: ${e.message}")
        }
    }

    fun handleTar(args: List<String>, cwd: File, writtenFiles: MutableSet<String>): StepOutcome {
        var modeCreate = false
        var modeExtract = false
        var modeList = false
        var gzip = false
        var archivePath: String? = null
        var destDirArg = "."
        val positional = mutableListOf<String>()

        var i = 0
        while (i < args.size) {
            val a = args[i]
            when {
                a == "-C" && i + 1 < args.size -> destDirArg = args[++i]
                a == "-f" && i + 1 < args.size -> archivePath = args[++i]
                a.startsWith("-") && !a.startsWith("--") -> {
                    val flags = a.drop(1)
                    if ('c' in flags) modeCreate = true
                    if ('x' in flags) modeExtract = true
                    if ('t' in flags) modeList = true
                    if ('z' in flags) gzip = true
                    if ('f' in flags && i + 1 < args.size) {
                        archivePath = args[++i]
                    }
                }
                else -> positional.add(a)
            }
            i++
        }

        val targetArchive = archivePath
            ?: return StepOutcome(1, "", "tar: usage: tar [-czf|-xzf|-tzf] <archive.tar.gz> [files... | -C dir]")
        val autoGzip = gzip || targetArchive.endsWith(".gz", true) || targetArchive.endsWith(".tgz", true)

        return when {
            modeCreate -> {
                if (positional.isEmpty()) return StepOutcome(1, "", "tar: missing source files for -c")
                val outFile = fileRepo.resolveWritableFile(targetArchive, cwd)
                    ?: return StepOutcome(1, "", "tar: cannot write '$targetArchive'")
                val inputs = resolveGlobInputs(positional, cwd)
                if (inputs.isEmpty()) return StepOutcome(1, "", "tar: no matching files to archive")

                runCatching {
                    val tarEntries = mutableListOf<TextStreamProcessors.TarEntryData>()
                    for (src in inputs) {
                        if (!src.exists()) continue
                        if (src.isFile) {
                            tarEntries.add(TextStreamProcessors.TarEntryData(src.name, false, src.readBytes()))
                        } else if (src.isDirectory) {
                            val base = src.parentFile ?: src
                            src.walkTopDown().forEach { f ->
                                val rel = f.relativeTo(base).path.replace('\\', '/')
                                if (f.isDirectory) {
                                    tarEntries.add(TextStreamProcessors.TarEntryData("$rel/", true, ByteArray(0)))
                                } else {
                                    tarEntries.add(TextStreamProcessors.TarEntryData(rel, false, f.readBytes()))
                                }
                            }
                        }
                    }
                    outFile.parentFile?.mkdirs()
                    if (outFile.exists()) fileRepo.snapshotBackupIfNeeded(outFile)
                    FileOutputStream(outFile).use { fos ->
                        if (autoGzip) {
                            GZIPOutputStream(BufferedOutputStream(fos)).use { gzos ->
                                TextStreamProcessors.writeTarArchive(tarEntries, gzos)
                            }
                        } else {
                            BufferedOutputStream(fos).use { bos ->
                                TextStreamProcessors.writeTarArchive(tarEntries, bos)
                            }
                        }
                    }
                    val disp = fileRepo.toDisplayPath(outFile)
                    writtenFiles.add(disp)
                    StepOutcome(0, "Archived ${tarEntries.size} entries -> $disp (${outFile.length()} bytes)", "")
                }.getOrElse { e ->
                    StepOutcome(1, "", "tar: ${e.message}")
                }
            }
            modeList || modeExtract -> {
                val srcFile = fileRepo.resolvePathRelativeToBase(targetArchive, cwd)
                    ?: return StepOutcome(1, "", "tar: cannot access '$targetArchive'")
                if (!srcFile.exists() || !srcFile.isFile) {
                    return StepOutcome(1, "", "tar: '$targetArchive': No such archive")
                }
                runCatching {
                    val entries = FileInputStream(srcFile).use { fis ->
                        if (autoGzip) {
                            GZIPInputStream(BufferedInputStream(fis)).use { TextStreamProcessors.readTarArchive(it) }
                        } else {
                            BufferedInputStream(fis).use { TextStreamProcessors.readTarArchive(it) }
                        }
                    }
                    if (modeList) {
                        val listing = entries.joinToString("\n") { e ->
                            if (e.isDirectory) "${e.name} <DIR>" else "${e.name} (${e.bytes.size} bytes)"
                        }.ifBlank { "(empty archive)" }
                        StepOutcome(0, listing, "")
                    } else {
                        val destDir = fileRepo.resolveWritableFile(destDirArg, cwd)
                            ?: return StepOutcome(1, "", "tar: cannot write to '$destDirArg'")
                        destDir.mkdirs()
                        var count = 0
                        for (e in entries) {
                            val safeDest = SecurityGuards.resolveSafeWorkspaceFile(destDir, e.name)
                                ?: throw SecurityException("Blocked unsafe tar entry: ${e.name}")
                            if (SecurityGuards.isDisallowedExecutableArtifact(safeDest.name)) {
                                throw SecurityException("Blocked disallowed executable entry: ${e.name}")
                            }
                            if (e.isDirectory) {
                                safeDest.mkdirs()
                            } else {
                                safeDest.parentFile?.mkdirs()
                                if (safeDest.exists()) fileRepo.snapshotBackupIfNeeded(safeDest)
                                FileOutputStream(safeDest).use { it.write(e.bytes) }
                                writtenFiles.add(fileRepo.toDisplayPath(safeDest))
                                count++
                            }
                        }
                        StepOutcome(0, "Extracted $count file(s) from $targetArchive into ${fileRepo.toDisplayPath(destDir)}", "")
                    }
                }.getOrElse { e ->
                    StepOutcome(1, "", "tar: ${e.message}")
                }
            }
            else -> StepOutcome(1, "", "tar: specify one of -c (create), -x (extract), or -t (list)")
        }
    }

    fun handleGzip(cmd: String, args: List<String>, stdin: String, cwd: File, writtenFiles: MutableSet<String>): StepOutcome {
        val decompress = cmd == "gunzip" || "-d" in args
        val keepOriginal = "-k" in args
        val toStdout = "-c" in args
        val paths = args.filterNot { it.startsWith("-") }
        if (paths.isEmpty()) {
            return runCatching {
                if (decompress) {
                    val decoded = GZIPInputStream(ByteArrayInputStream(stdin.toByteArray(Charsets.ISO_8859_1))).use {
                        it.readBytes()
                    }
                    StepOutcome(0, String(decoded, Charsets.UTF_8), "")
                } else {
                    val baos = ByteArrayOutputStream()
                    GZIPOutputStream(baos).use { it.write(stdin.toByteArray(Charsets.UTF_8)) }
                    StepOutcome(0, "gzipped ${baos.size()} bytes", "")
                }
            }.getOrElse { StepOutcome(1, "", "$cmd: ${it.message}") }
        }

        val src = fileRepo.resolvePathRelativeToBase(paths.first(), cwd)
            ?: return StepOutcome(1, "", "$cmd: '${paths.first()}': Access denied")
        if (!src.exists() || !src.isFile) return StepOutcome(1, "", "$cmd: '${paths.first()}': No such file")

        return runCatching {
            if (decompress) {
                val outName = if (src.name.endsWith(".gz", true)) src.name.dropLast(3) else "${src.name}.out"
                if (SecurityGuards.isDisallowedExecutableArtifact(outName)) {
                    throw SecurityException("Blocked disallowed executable output extension")
                }
                val buf = GZIPInputStream(BufferedInputStream(FileInputStream(src))).use { gz ->
                    val bytes = ByteArray(25 * 1024 * 1024)
                    var total = 0
                    val baos = ByteArrayOutputStream()
                    val chunk = ByteArray(8192)
                    var n: Int
                    while (gz.read(chunk).also { n = it } != -1) {
                        total += n
                        if (total > bytes.size) throw IllegalStateException("Decompressed output exceeds 25MB limit")
                        baos.write(chunk, 0, n)
                    }
                    baos.toByteArray()
                }
                if (toStdout) {
                    StepOutcome(0, String(buf, Charsets.UTF_8), "")
                } else {
                    val dst = fileRepo.resolveWritableFile(File(src.parentFile, outName).absolutePath, cwd)
                        ?: error("Cannot write decompressed file")
                    if (dst.exists()) fileRepo.snapshotBackupIfNeeded(dst)
                    FileOutputStream(dst).use { it.write(buf) }
                    if (!keepOriginal) src.delete()
                    val disp = fileRepo.toDisplayPath(dst)
                    writtenFiles.add(disp)
                    StepOutcome(0, "Decompressed -> $disp (${dst.length()} bytes)", "")
                }
            } else {
                val dstPath = "${src.absolutePath}.gz"
                val dst = fileRepo.resolveWritableFile(dstPath, cwd) ?: error("Cannot write compressed file")
                if (dst.exists()) fileRepo.snapshotBackupIfNeeded(dst)
                FileInputStream(src).use { input ->
                    GZIPOutputStream(BufferedOutputStream(FileOutputStream(dst))).use { gz ->
                        input.copyTo(gz)
                    }
                }
                if (!keepOriginal) src.delete()
                val disp = fileRepo.toDisplayPath(dst)
                writtenFiles.add(disp)
                StepOutcome(0, "Compressed -> $disp (${dst.length()} bytes)", "")
            }
        }.getOrElse { e ->
            StepOutcome(1, "", "$cmd: ${e.message}")
        }
    }

    private fun readFileOrStdin(paths: List<String>, stdin: String, cwd: File, tool: String): Pair<String?, StepOutcome?> {
        if (paths.isEmpty()) return stdin to null
        val files = resolveGlobInputs(paths, cwd)
        if (files.isEmpty()) return null to StepOutcome(1, "", "$tool: ${paths.first()}: No such file")
        val sb = StringBuilder()
        for (f in files) {
            if (!f.exists() || !f.isFile) return null to StepOutcome(1, "", "$tool: ${f.name}: No such file")
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append(f.readText(Charsets.UTF_8))
        }
        return sb.toString() to null
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
