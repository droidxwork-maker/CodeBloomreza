package com.example.tool.impl

import android.content.Context
import android.os.Build
import android.os.StatFs
import com.example.file.FileAccessRepository
import com.example.security.SecurityGuards
import com.example.tool.engine.AgentTool
import com.example.tool.engine.RiskLevel
import com.example.tool.engine.ToolCategory
import com.example.tool.engine.ToolExecutionContext
import com.example.tool.engine.ToolExecutionOutput
import com.example.tool.engine.ToolExecutionType
import com.example.tool.engine.ToolManifest
import com.example.tool.engine.VerificationStrategy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class TerminalSessionState(
    val cwd: File,
    val envVars: Map<String, String> = emptyMap(),
    val history: List<String> = emptyList()
)

data class TerminalExecResult(
    val command: String,
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val cwd: String,
    val writtenFiles: List<String>,
    val httpStatus: Int? = null,
    val durationMs: Long = 0L
)

class AgentTerminalEngine(
    private val fileRepo: FileAccessRepository,
    private val appContext: Context,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()
) {
    private val sessions = ConcurrentHashMap<String, TerminalSessionState>()

    private val networkOps = TerminalNetworkOps(fileRepo = fileRepo, httpClient = httpClient)
    private val textArchiveOps = TerminalTextAndArchiveOps(
        fileRepo = fileRepo,
        resolveGlobInputs = { args, cwd -> resolveGlobInputs(args, cwd) }
    )

    companion object {
        private const val MAX_STDOUT_CHARS = 32_000
        private const val MAX_SUBSHELL_DEPTH = 3
        private const val MAX_SUBSHELL_OUTPUT_CHARS = 8_000
    }

    private fun getOrCreateSession(sessionKey: String): TerminalSessionState {
        val state = sessions.getOrPut(sessionKey) {
            TerminalSessionState(cwd = fileRepo.workspaceDir)
        }
        return if (state.cwd.exists() && state.cwd.isDirectory) {
            state
        } else {
            state.copy(cwd = fileRepo.workspaceDir).also { sessions[sessionKey] = it }
        }
    }

    fun getCwdFile(sessionKey: String): File = getOrCreateSession(sessionKey).cwd

    fun getCwdDisplay(sessionKey: String): String = fileRepo.toDisplayPath(getCwdFile(sessionKey))

    fun getHistorySnapshot(sessionKey: String): List<String> = getOrCreateSession(sessionKey).history

    fun resetSession(sessionKey: String) {
        sessions[sessionKey] = TerminalSessionState(cwd = fileRepo.workspaceDir)
    }

    /**
     * Suggests matching built-in commands or relative/storage file paths for the active terminal token.
     */
    fun suggestCompletions(sessionKey: String, rawInput: String): List<String> {
        if (rawInput.isBlank()) return emptyList()
        val trailingToken = rawInput.substringAfterLast(' ')
        if (trailingToken.isEmpty() || trailingToken.startsWith("-")) return emptyList()

        val tokensBefore = rawInput.trimStart().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val isCommandPosition = tokensBefore.size == 1 && !rawInput.endsWith(" ")
        val lastOpToken = tokensBefore.dropLast(if (rawInput.endsWith(" ")) 0 else 1).lastOrNull()
        val afterChainOp = lastOpToken in setOf("&&", "||", ";", "|")

        if (isCommandPosition || afterChainOp) {
            return TERMINAL_BUILTIN_COMMANDS
                .filter { it.startsWith(trailingToken, ignoreCase = true) && it != trailingToken }
                .take(8)
        }

        val cwd = getCwdFile(sessionKey)
        val slashIdx = trailingToken.lastIndexOf('/')
        val dirPrefix = if (slashIdx >= 0) trailingToken.substring(0, slashIdx + 1) else ""
        val namePrefix = if (slashIdx >= 0) trailingToken.substring(slashIdx + 1) else trailingToken
        val baseDir = if (dirPrefix.isEmpty()) {
            cwd
        } else {
            fileRepo.resolvePathRelativeToBase(dirPrefix, cwd) ?: return emptyList()
        }
        if (!baseDir.exists() || !baseDir.isDirectory) return emptyList()
        return baseDir.listFiles()
            ?.filter { it.name.startsWith(namePrefix, ignoreCase = true) }
            ?.sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase() })
            ?.take(8)
            ?.map { f ->
                val suffix = if (f.isDirectory) "/" else ""
                "$dirPrefix${f.name}$suffix"
            }
            .orEmpty()
    }

    suspend fun executeCommand(
        command: String,
        sessionKey: String = "default",
        overrideCwd: String? = null
    ): TerminalExecResult = withContext(Dispatchers.IO) {
        val startMs = System.currentTimeMillis()
        val cleanCmd = command.trim()
        if (cleanCmd.isEmpty()) {
            return@withContext TerminalExecResult(
                command = "",
                exitCode = 0,
                stdout = "",
                stderr = "",
                cwd = getCwdDisplay(sessionKey),
                writtenFiles = emptyList(),
                durationMs = 0L
            )
        }

        if (!overrideCwd.isNullOrBlank()) {
            val base = getCwdFile(sessionKey)
            val resolved = fileRepo.resolvePathRelativeToBase(overrideCwd, base)
            if (resolved != null && resolved.exists() && resolved.isDirectory) {
                val cur = getOrCreateSession(sessionKey)
                sessions[sessionKey] = cur.copy(cwd = resolved)
            }
        }

        val sessionBefore = getOrCreateSession(sessionKey)
        if (!cleanCmd.startsWith("history")) {
            sessions[sessionKey] = sessionBefore.copy(
                history = (sessionBefore.history + cleanCmd).takeLast(100)
            )
        }

        val writtenFiles = linkedSetOf<String>()
        val stdoutAcc = StringBuilder()
        val stderrAcc = StringBuilder()
        val (lastExit, lastHttpStatus) = executeCommandLine(
            rawCommand = cleanCmd,
            sessionKey = sessionKey,
            writtenFiles = writtenFiles,
            stdoutAcc = stdoutAcc,
            stderrAcc = stderrAcc,
            depth = 0
        )

        val finalStdout = stdoutAcc.toString().let {
            if (it.length > MAX_STDOUT_CHARS) it.take(MAX_STDOUT_CHARS) + "\n...[TRUNCATED]" else it
        }
        val finalStderr = stderrAcc.toString().take(8_000)

        TerminalExecResult(
            command = cleanCmd,
            exitCode = lastExit,
            stdout = finalStdout,
            stderr = finalStderr,
            cwd = getCwdDisplay(sessionKey),
            writtenFiles = writtenFiles.toList(),
            httpStatus = lastHttpStatus,
            durationMs = System.currentTimeMillis() - startMs
        )
    }

    private fun executeCommandLine(
        rawCommand: String,
        sessionKey: String,
        writtenFiles: MutableSet<String>,
        stdoutAcc: StringBuilder,
        stderrAcc: StringBuilder,
        depth: Int
    ): Pair<Int, Int?> {
        val rawChains = splitRawCommandChains(rawCommand)
        if (rawChains.isEmpty()) return 0 to null

        var lastExit = 0
        var lastHttpStatus: Int? = null

        for ((chainOp, rawChainText) in rawChains) {
            val shouldRun = when (chainOp) {
                ChainOp.NONE, ChainOp.ALWAYS -> true
                ChainOp.AND -> lastExit == 0
                ChainOp.OR -> lastExit != 0
            }
            if (!shouldRun) continue

            val expandedCmd = if (depth < MAX_SUBSHELL_DEPTH && rawChainText.contains("$(")) {
                expandCommandSubstitutions(rawChainText, depth) { innerCmd ->
                    val subOut = StringBuilder()
                    val subErr = StringBuilder()
                    executeCommandLine(
                        rawCommand = innerCmd,
                        sessionKey = sessionKey,
                        writtenFiles = writtenFiles,
                        stdoutAcc = subOut,
                        stderrAcc = subErr,
                        depth = depth + 1
                    )
                    if (subErr.isNotEmpty()) {
                        if (stderrAcc.isNotEmpty()) stderrAcc.append('\n')
                        stderrAcc.append(subErr)
                    }
                    subOut.toString().take(MAX_SUBSHELL_OUTPUT_CHARS)
                }
            } else {
                rawChainText
            }

            val currentSession = getOrCreateSession(sessionKey)
            val env = buildEnv(currentSession)
            val parsedItems = parseShellChains(expandedCmd, env)

            for (item in parsedItems) {
                val itemShouldRun = when (item.chainOp) {
                    ChainOp.NONE, ChainOp.ALWAYS -> true
                    ChainOp.AND -> lastExit == 0
                    ChainOp.OR -> lastExit != 0
                }
                if (!itemShouldRun) continue

                var pipeInput = ""
                var stageOutcome = StepOutcome(0, "", "")
                for (stage in item.stages) {
                    val activeCwd = getCwdFile(sessionKey)
                    stageOutcome = executeSingleStage(
                        args = stage.args,
                        stdin = pipeInput,
                        cwd = activeCwd,
                        sessionKey = sessionKey,
                        writtenFiles = writtenFiles
                    )
                    if (stageOutcome.httpStatus != null) {
                        lastHttpStatus = stageOutcome.httpStatus
                    }
                    if (stageOutcome.stderr.isNotEmpty()) {
                        if (stderrAcc.isNotEmpty()) stderrAcc.append('\n')
                        stderrAcc.append(stageOutcome.stderr)
                    }
                    pipeInput = stageOutcome.stdout
                }

                lastExit = stageOutcome.exitCode
                if (item.redirect != null) {
                    val activeCwd = getCwdFile(sessionKey)
                    val targetFile = fileRepo.resolveWritableFile(item.redirect.path, activeCwd)
                    if (targetFile == null) {
                        lastExit = 1
                        val msg = "redirect: Permission denied or invalid path '${item.redirect.path}'"
                        if (stderrAcc.isNotEmpty()) stderrAcc.append('\n')
                        stderrAcc.append(msg)
                    } else if (SecurityGuards.isDisallowedExecutableArtifact(targetFile.name)) {
                        lastExit = 1
                        val msg = "redirect: Blocked executable artifact extension (${targetFile.extension})"
                        if (stderrAcc.isNotEmpty()) stderrAcc.append('\n')
                        stderrAcc.append(msg)
                    } else {
                        runCatching {
                            targetFile.parentFile?.mkdirs()
                            if (targetFile.exists() && !item.redirect.append) {
                                fileRepo.snapshotBackupIfNeeded(targetFile)
                            }
                            FileOutputStream(targetFile, item.redirect.append).use { fos ->
                                fos.write(pipeInput.toByteArray(Charsets.UTF_8))
                            }
                            writtenFiles.add(fileRepo.toDisplayPath(targetFile))
                        }.onFailure { e ->
                            lastExit = 1
                            if (stderrAcc.isNotEmpty()) stderrAcc.append('\n')
                            stderrAcc.append("redirect: ${e.message}")
                        }
                    }
                } else if (pipeInput.isNotEmpty()) {
                    if (stdoutAcc.isNotEmpty()) stdoutAcc.append('\n')
                    stdoutAcc.append(pipeInput)
                }
            }
        }
        return lastExit to lastHttpStatus
    }

    private fun buildEnv(session: TerminalSessionState): Map<String, String> = buildMap {
        putAll(session.envVars)
        put("PWD", fileRepo.toDisplayPath(session.cwd))
        put("HOME", "~")
        put("WORKSPACE", "~")
        put("STORAGE", fileRepo.externalRootDir.absolutePath)
        put("SHELL", "agent-sh")
    }

    private fun executeSingleStage(
        args: List<String>,
        stdin: String,
        cwd: File,
        sessionKey: String,
        writtenFiles: MutableSet<String>
    ): StepOutcome {
        if (args.isEmpty()) return StepOutcome(0, "", "")
        val cmd = args[0].lowercase()
        val rest = args.drop(1)

        return when (cmd) {
            "help" -> StepOutcome(0, HELP_TEXT, "")
            "clear" -> StepOutcome(0, "[CONSOLE_CLEAR]", "")
            "pwd" -> StepOutcome(0, fileRepo.toDisplayPath(cwd), "")
            "env" -> {
                val env = buildEnv(getOrCreateSession(sessionKey))
                StepOutcome(0, env.entries.joinToString("\n") { "${it.key}=${it.value}" }, "")
            }
            "export" -> handleExport(rest, sessionKey)
            "unset" -> handleUnset(rest, sessionKey)
            "history" -> handleHistory(rest, sessionKey)
            "date" -> StepOutcome(0, SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US).format(Date()), "")
            "uname" -> {
                val all = "-a" in rest
                val info = if (all) {
                    "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) ${Build.MANUFACTURER} ${Build.MODEL} ${Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64"}"
                } else {
                    "Android"
                }
                StepOutcome(0, info, "")
            }
            "echo" -> StepOutcome(0, rest.joinToString(" "), "")
            "cd" -> handleCd(rest, cwd, sessionKey)
            "ls", "dir" -> handleLs(rest, cwd)
            "mkdir" -> handleMkdir(rest, cwd, writtenFiles)
            "touch" -> handleTouch(rest, cwd, writtenFiles)
            "cat" -> handleCat(rest, stdin, cwd)
            "head" -> handleHeadTail(rest, stdin, cwd, isHead = true)
            "tail" -> handleHeadTail(rest, stdin, cwd, isHead = false)
            "wc" -> handleWc(rest, stdin, cwd)
            "cp" -> handleCopyOrMove(rest, cwd, writtenFiles, move = false)
            "mv" -> handleCopyOrMove(rest, cwd, writtenFiles, move = true)
            "rm", "rmdir", "unlink" -> handleRm(rest, cwd)
            "find" -> handleFind(rest, cwd)
            "stat" -> handleStat(rest, cwd)
            "tree" -> handleTree(rest, cwd)
            "du" -> handleDu(rest, cwd)
            "df" -> handleDf()
            // Text & Archive Ops
            "sha256sum", "md5sum" -> textArchiveOps.handleChecksum(cmd, rest, stdin, cwd)
            "grep" -> textArchiveOps.handleGrep(rest, stdin, cwd)
            "jq" -> textArchiveOps.handleJq(rest, stdin, cwd)
            "sed" -> textArchiveOps.handleSed(rest, stdin, cwd)
            "awk" -> textArchiveOps.handleAwk(rest, stdin, cwd)
            "cut" -> textArchiveOps.handleCut(rest, stdin, cwd)
            "sort" -> textArchiveOps.handleSort(rest, stdin, cwd)
            "uniq" -> textArchiveOps.handleUniq(rest, stdin, cwd)
            "tr" -> textArchiveOps.handleTr(rest, stdin)
            "diff" -> textArchiveOps.handleDiff(rest, cwd)
            "base64" -> textArchiveOps.handleBase64(rest, stdin, cwd)
            "zip" -> textArchiveOps.handleZip(rest, cwd, writtenFiles)
            "unzip" -> textArchiveOps.handleUnzip(rest, cwd, writtenFiles)
            "tar" -> textArchiveOps.handleTar(rest, cwd, writtenFiles)
            "gzip", "gunzip" -> textArchiveOps.handleGzip(cmd, rest, stdin, cwd, writtenFiles)
            // Network Ops
            "dns", "nslookup", "resolve" -> networkOps.handleDns(rest)
            "ping" -> networkOps.handlePing(rest)
            "nc", "portcheck" -> networkOps.handlePortCheck(rest)
            "sslcheck", "tls" -> networkOps.handleSslCheck(rest)
            "curl", "http" -> networkOps.handleCurl(rest, cwd, writtenFiles)
            "wget" -> networkOps.handleWget(rest, cwd, writtenFiles)
            else -> StepOutcome(
                exitCode = 127,
                stdout = "",
                stderr = "agent-sh: $cmd: command not found. Run 'help' to list built-in commands."
            )
        }
    }

    private fun handleExport(args: List<String>, sessionKey: String): StepOutcome {
        val cur = getOrCreateSession(sessionKey)
        if (args.isEmpty()) {
            val lines = buildEnv(cur).entries.joinToString("\n") { "export ${it.key}=\"${it.value}\"" }
            return StepOutcome(0, lines, "")
        }
        val updated = LinkedHashMap(cur.envVars)
        val setNames = mutableListOf<String>()
        for (a in args) {
            val eq = a.indexOf('=')
            if (eq > 0) {
                val k = a.substring(0, eq).trim()
                val v = a.substring(eq + 1)
                if (Regex("""^[A-Za-z_][A-Za-z0-9_]*$""").matches(k)) {
                    updated[k] = v
                    setNames.add("$k=$v")
                } else {
                    return StepOutcome(1, "", "export: '$k': not a valid identifier")
                }
            }
        }
        sessions[sessionKey] = cur.copy(envVars = updated)
        return StepOutcome(0, setNames.joinToString("\n"), "")
    }

    private fun handleUnset(args: List<String>, sessionKey: String): StepOutcome {
        val cur = getOrCreateSession(sessionKey)
        val updated = LinkedHashMap(cur.envVars)
        args.forEach { updated.remove(it.trim()) }
        sessions[sessionKey] = cur.copy(envVars = updated)
        return StepOutcome(0, "", "")
    }

    private fun handleHistory(args: List<String>, sessionKey: String): StepOutcome {
        val cur = getOrCreateSession(sessionKey)
        if ("-c" in args) {
            sessions[sessionKey] = cur.copy(history = emptyList())
            return StepOutcome(0, "Session history cleared", "")
        }
        if (cur.history.isEmpty()) return StepOutcome(0, "(history is empty)", "")
        val out = cur.history.mapIndexed { idx, line -> "${(idx + 1).toString().padStart(4)}  $line" }.joinToString("\n")
        return StepOutcome(0, out, "")
    }

    private fun resolveGlobInputs(args: List<String>, cwd: File): List<File> {
        val expanded = mutableListOf<File>()
        for (arg in args) {
            if (hasGlobWildcard(arg)) {
                val slashIdx = arg.lastIndexOf('/')
                val dirPart = if (slashIdx >= 0) arg.substring(0, slashIdx) else "."
                val patPart = if (slashIdx >= 0) arg.substring(slashIdx + 1) else arg
                val dir = fileRepo.resolvePathRelativeToBase(dirPart.ifEmpty { "/" }, cwd) ?: continue
                if (!dir.exists() || !dir.isDirectory) continue
                dir.listFiles()
                    ?.filter { matchesGlob(it.name, patPart) }
                    ?.sortedBy { it.name.lowercase() }
                    ?.let { expanded.addAll(it) }
            } else {
                fileRepo.resolvePathRelativeToBase(arg, cwd)?.let { expanded.add(it) }
            }
        }
        return expanded
    }

    private fun handleCd(args: List<String>, cwd: File, sessionKey: String): StepOutcome {
        val targetArg = args.firstOrNull() ?: "~"
        val resolved = fileRepo.resolvePathRelativeToBase(targetArg, cwd)
            ?: return StepOutcome(1, "", "cd: $targetArg: Access denied or All Files Access not granted")
        if (!resolved.exists()) return StepOutcome(1, "", "cd: $targetArg: No such directory")
        if (!resolved.isDirectory) return StepOutcome(1, "", "cd: $targetArg: Not a directory")
        val cur = getOrCreateSession(sessionKey)
        sessions[sessionKey] = cur.copy(cwd = resolved.canonicalFile)
        return StepOutcome(0, fileRepo.toDisplayPath(resolved), "")
    }

    private fun handleLs(args: List<String>, cwd: File): StepOutcome {
        var longFmt = false
        var showHidden = false
        val paths = mutableListOf<String>()
        for (a in args) {
            if (a.startsWith("-") && a.length > 1) {
                if ('l' in a) longFmt = true
                if ('a' in a) showHidden = true
            } else {
                paths.add(a)
            }
        }
        val targetArg = paths.firstOrNull()
        if (targetArg != null && hasGlobWildcard(targetArg)) {
            val matches = resolveGlobInputs(paths, cwd)
            if (matches.isEmpty()) return StepOutcome(2, "", "ls: no matches for '$targetArg'")
            return StepOutcome(0, matches.joinToString("\n") { formatLsEntry(it, longFmt) }, "")
        }

        val targetPath = targetArg ?: "."
        val target = fileRepo.resolvePathRelativeToBase(targetPath, cwd)
            ?: return StepOutcome(1, "", "ls: cannot access '$targetPath': Access denied or missing storage permission")
        if (!target.exists()) return StepOutcome(2, "", "ls: cannot access '$targetPath': No such file or directory")
        if (target.isFile) return StepOutcome(0, formatLsEntry(target, longFmt), "")

        val entries = target.listFiles()
            ?.filter { showHidden || !it.name.startsWith(".") }
            ?.sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase() })
            .orEmpty()
        if (entries.isEmpty()) return StepOutcome(0, "(empty directory)", "")
        return StepOutcome(0, entries.joinToString("\n") { formatLsEntry(it, longFmt) }, "")
    }

    private fun formatLsEntry(file: File, longFmt: Boolean): String {
        val suffix = if (file.isDirectory) "/" else ""
        if (!longFmt) return "${file.name}$suffix"
        val typeChar = if (file.isDirectory) "d" else "-"
        val r = if (file.canRead()) "r" else "-"
        val w = if (file.canWrite()) "w" else "-"
        val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(file.lastModified()))
        val sizeStr = if (file.isDirectory) "<DIR>" else formatBytes(file.length())
        return "$typeChar$r$w ${sizeStr.padStart(10)} $dateStr ${file.name}$suffix"
    }

    private fun handleMkdir(args: List<String>, cwd: File, writtenFiles: MutableSet<String>): StepOutcome {
        val paths = args.filterNot { it.startsWith("-") }
        if (paths.isEmpty()) return StepOutcome(1, "", "mkdir: missing operand")
        val created = mutableListOf<String>()
        for (p in paths) {
            val dst = fileRepo.resolveWritableFile(p, cwd)
                ?: return StepOutcome(1, "", "mkdir: cannot create '$p': Path blocked or All Files Access required")
            if (!dst.exists() && !dst.mkdirs()) return StepOutcome(1, "", "mkdir: failed to create '$p'")
            val disp = fileRepo.toDisplayPath(dst)
            writtenFiles.add(disp)
            created.add(disp)
        }
        return StepOutcome(0, "Created: ${created.joinToString()}", "")
    }

    private fun handleTouch(args: List<String>, cwd: File, writtenFiles: MutableSet<String>): StepOutcome {
        val paths = args.filterNot { it.startsWith("-") }
        if (paths.isEmpty()) return StepOutcome(1, "", "touch: missing file operand")
        for (p in paths) {
            val dst = fileRepo.resolveWritableFile(p, cwd)
                ?: return StepOutcome(1, "", "touch: cannot touch '$p': Path blocked or All Files Access required")
            if (SecurityGuards.isDisallowedExecutableArtifact(dst.name)) {
                return StepOutcome(1, "", "touch: blocked disallowed executable extension (${dst.extension})")
            }
            dst.parentFile?.mkdirs()
            if (!dst.exists()) dst.createNewFile() else dst.setLastModified(System.currentTimeMillis())
            writtenFiles.add(fileRepo.toDisplayPath(dst))
        }
        return StepOutcome(0, "Touched ${paths.size} file(s)", "")
    }

    private fun handleCat(args: List<String>, stdin: String, cwd: File): StepOutcome {
        val numbered = "-n" in args
        val rawPaths = args.filterNot { it.startsWith("-") }
        val raw = if (rawPaths.isEmpty()) {
            stdin
        } else {
            val files = resolveGlobInputs(rawPaths, cwd)
            if (files.isEmpty()) return StepOutcome(1, "", "cat: ${rawPaths.first()}: No such file or access denied")
            val sb = StringBuilder()
            for (f in files) {
                if (!f.exists() || !f.isFile) return StepOutcome(1, "", "cat: ${f.name}: No such file")
                if (sb.isNotEmpty()) sb.append('\n')
                sb.append(f.bufferedReader(Charsets.UTF_8).use {
                    val buf = CharArray(MAX_STDOUT_CHARS)
                    val n = it.read(buf)
                    if (n <= 0) "" else String(buf, 0, n)
                })
            }
            sb.toString()
        }
        val out = if (numbered) {
            raw.lines().mapIndexed { idx, line -> "${(idx + 1).toString().padStart(4)}  $line" }.joinToString("\n")
        } else raw
        return StepOutcome(0, out, "")
    }

    private fun handleHeadTail(args: List<String>, stdin: String, cwd: File, isHead: Boolean): StepOutcome {
        var count = 10
        val paths = mutableListOf<String>()
        var i = 0
        while (i < args.size) {
            val a = args[i]
            when {
                a == "-n" && i + 1 < args.size -> {
                    count = args[++i].toIntOrNull()?.coerceIn(1, 500) ?: 10
                }
                a.startsWith("-n") -> count = a.removePrefix("-n").toIntOrNull()?.coerceIn(1, 500) ?: 10
                a.startsWith("-") && a.drop(1).toIntOrNull() != null -> count = a.drop(1).toInt().coerceIn(1, 500)
                else -> paths.add(a)
            }
            i++
        }
        val text = if (paths.isEmpty()) {
            stdin
        } else {
            val f = fileRepo.resolvePathRelativeToBase(paths.first(), cwd)
                ?: return StepOutcome(1, "", "Access denied: ${paths.first()}")
            if (!f.exists() || !f.isFile) return StepOutcome(1, "", "No such file: ${paths.first()}")
            f.readText(Charsets.UTF_8)
        }
        val lines = text.lines()
        val selected = if (isHead) lines.take(count) else lines.takeLast(count)
        return StepOutcome(0, selected.joinToString("\n"), "")
    }

    private fun handleWc(args: List<String>, stdin: String, cwd: File): StepOutcome {
        val rawPaths = args.filterNot { it.startsWith("-") }
        val text = if (rawPaths.isEmpty()) {
            stdin
        } else {
            val files = resolveGlobInputs(rawPaths, cwd)
            if (files.isEmpty()) return StepOutcome(1, "", "wc: ${rawPaths.first()}: No such file")
            files.filter { it.exists() && it.isFile }.joinToString("\n") { it.readText(Charsets.UTF_8) }
        }
        val lines = if (text.isEmpty()) 0 else text.lines().size
        val words = text.trim().split(Regex("\\s+")).count { it.isNotEmpty() }
        val bytes = text.toByteArray(Charsets.UTF_8).size
        return StepOutcome(0, "$lines lines, $words words, $bytes bytes", "")
    }

    private fun handleCopyOrMove(args: List<String>, cwd: File, writtenFiles: MutableSet<String>, move: Boolean): StepOutcome {
        val cleanArgs = args.filterNot { it.startsWith("-") }
        if (cleanArgs.size < 2) return StepOutcome(1, "", "${if (move) "mv" else "cp"}: missing source or destination")
        val destRaw = cleanArgs.last()
        val srcRawList = cleanArgs.dropLast(1)
        val sources = resolveGlobInputs(srcRawList, cwd)
        if (sources.isEmpty()) return StepOutcome(1, "", "Source not found: ${srcRawList.first()}")

        val dstBase = fileRepo.resolveWritableFile(destRaw, cwd)
            ?: return StepOutcome(1, "", "Destination blocked or requires Full Storage Access: $destRaw")
        if (sources.size > 1 && (!dstBase.exists() || !dstBase.isDirectory)) {
            return StepOutcome(1, "", "${if (move) "mv" else "cp"}: target '$destRaw' is not a directory for multiple sources")
        }

        val results = mutableListOf<String>()
        for (src in sources) {
            if (!src.exists()) return StepOutcome(1, "", "Source not found: ${src.name}")
            val dst = if (dstBase.exists() && dstBase.isDirectory) File(dstBase, src.name) else dstBase
            if (SecurityGuards.isDisallowedExecutableArtifact(dst.name)) {
                return StepOutcome(1, "", "Blocked disallowed executable extension (${dst.extension})")
            }
            runCatching {
                dst.parentFile?.mkdirs()
                if (dst.exists()) fileRepo.snapshotBackupIfNeeded(dst)
                if (move) {
                    if (!src.renameTo(dst)) {
                        src.copyRecursively(dst, overwrite = true)
                        src.deleteRecursively()
                    }
                } else {
                    src.copyRecursively(dst, overwrite = true)
                }
                val disp = fileRepo.toDisplayPath(dst)
                writtenFiles.add(disp)
                results.add("$disp (${if (dst.isFile) "${dst.length()} bytes" else "dir"})")
            }.onFailure { e ->
                return StepOutcome(1, "", "${if (move) "mv" else "cp"} failed: ${e.message}")
            }
        }
        return StepOutcome(0, "${if (move) "Moved" else "Copied"} -> ${results.joinToString()}", "")
    }

    private fun handleRm(args: List<String>, cwd: File): StepOutcome {
        val recursive = args.any { it == "-r" || it == "-rf" || it == "-R" }
        val rawPaths = args.filterNot { it.startsWith("-") }
        if (rawPaths.isEmpty()) return StepOutcome(1, "", "rm: missing operand")
        val targets = resolveGlobInputs(rawPaths, cwd)
        if (targets.isEmpty()) return StepOutcome(1, "", "rm: cannot remove '${rawPaths.first()}': No such file or directory")

        val deleted = mutableListOf<String>()
        for (raw in targets) {
            val target = fileRepo.resolveWritableFile(raw.absolutePath, cwd)
                ?: return StepOutcome(1, "", "rm: cannot remove '${raw.name}': Access denied")
            val c = target.canonicalFile
            if (c == fileRepo.workspaceDir.canonicalFile || c == fileRepo.externalRootDir.canonicalFile) {
                return StepOutcome(1, "", "rm: refusing to remove storage root directory")
            }
            if (!c.exists()) return StepOutcome(1, "", "rm: cannot remove '${c.name}': No such file or directory")
            if (c.isDirectory && !recursive) {
                return StepOutcome(1, "", "rm: cannot remove '${c.name}': Is a directory (pass -r)")
            }
            if (c.isFile) fileRepo.snapshotBackupIfNeeded(c)
            if (!c.deleteRecursively()) return StepOutcome(1, "", "rm: failed to delete '${c.name}'")
            deleted.add(fileRepo.toDisplayPath(c))
        }
        return StepOutcome(0, "Deleted: ${deleted.joinToString()}", "")
    }

    private fun handleFind(args: List<String>, cwd: File): StepOutcome {
        var rootArg = "."
        var namePattern: String? = null
        var i = 0
        while (i < args.size) {
            when (args[i]) {
                "-name", "-iname" -> if (i + 1 < args.size) namePattern = args[++i]
                else -> if (!args[i].startsWith("-")) rootArg = args[i]
            }
            i++
        }
        val rootDir = fileRepo.resolvePathRelativeToBase(rootArg, cwd)
            ?: return StepOutcome(1, "", "find: '$rootArg': Access denied")
        if (!rootDir.exists()) return StepOutcome(1, "", "find: '$rootArg': No such file or directory")
        val results = mutableListOf<String>()
        rootDir.walkTopDown().maxDepth(6).forEach { f ->
            if (results.size >= 150) return@forEach
            val disp = fileRepo.toDisplayPath(f)
            if (namePattern == null || matchesGlob(f.name, namePattern, ignoreCase = true)) {
                results.add(if (f.isDirectory) "$disp/" else disp)
            }
        }
        return StepOutcome(0, if (results.isEmpty()) "(no matches)" else results.joinToString("\n"), "")
    }

    private fun handleStat(args: List<String>, cwd: File): StepOutcome {
        val p = args.firstOrNull() ?: return StepOutcome(1, "", "stat: missing operand")
        val f = fileRepo.resolvePathRelativeToBase(p, cwd)
            ?: return StepOutcome(1, "", "stat: cannot stat '$p': Access denied")
        if (!f.exists()) return StepOutcome(1, "", "stat: cannot stat '$p': No such file or directory")
        val sha = if (f.isFile && f.length() <= TerminalNetworkOps.MAX_DOWNLOAD_BYTES) computeSha256File(f) else "n/a"
        val out = buildString {
            appendLine("  File: ${fileRepo.toDisplayPath(f)}")
            appendLine("  Type: ${if (f.isDirectory) "directory" else "regular file"}")
            appendLine("  Size: ${f.length()} bytes (${formatBytes(f.length())})")
            appendLine("Access: read=${f.canRead()}, write=${f.canWrite()}")
            appendLine("Modify: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(f.lastModified()))}")
            if (f.isFile) appendLine("SHA256: $sha")
        }.trimEnd()
        return StepOutcome(0, out, "")
    }

    private fun handleTree(args: List<String>, cwd: File): StepOutcome {
        var maxDepth = 3
        var rootArg = "."
        var i = 0
        while (i < args.size) {
            val a = args[i]
            when {
                a == "-L" && i + 1 < args.size -> maxDepth = args[++i].toIntOrNull()?.coerceIn(1, 5) ?: 3
                !a.startsWith("-") -> rootArg = a
            }
            i++
        }
        val rootDir = fileRepo.resolvePathRelativeToBase(rootArg, cwd)
            ?: return StepOutcome(1, "", "tree: '$rootArg': Access denied")
        if (!rootDir.exists()) return StepOutcome(1, "", "tree: '$rootArg': No such directory")
        val sb = StringBuilder(fileRepo.toDisplayPath(rootDir)).append('\n')
        var dirs = 0
        var files = 0
        var printed = 0
        fun walk(dir: File, prefix: String, depth: Int) {
            if (depth > maxDepth || printed >= 250) return
            val children = dir.listFiles()
                ?.sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase() })
                .orEmpty()
            children.forEachIndexed { idx, child ->
                if (printed >= 250) return
                val isLast = idx == children.lastIndex
                val branch = if (isLast) "└── " else "├── "
                val nextPrefix = prefix + if (isLast) "    " else "│   "
                val suffix = if (child.isDirectory) "/" else " (${formatBytes(child.length())})"
                sb.appendLine("$prefix$branch${child.name}$suffix")
                printed++
                if (child.isDirectory) {
                    dirs++
                    walk(child, nextPrefix, depth + 1)
                } else {
                    files++
                }
            }
        }
        if (rootDir.isDirectory) walk(rootDir, "", 1)
        sb.append("$dirs directories, $files files")
        return StepOutcome(0, sb.toString(), "")
    }

    private fun handleDu(args: List<String>, cwd: File): StepOutcome {
        var summaryOnly = false
        var maxDepth = 1
        val paths = mutableListOf<String>()
        var i = 0
        while (i < args.size) {
            val a = args[i]
            when {
                a == "-d" && i + 1 < args.size -> maxDepth = args[++i].toIntOrNull()?.coerceIn(0, 4) ?: 1
                a == "-s" -> summaryOnly = true
                a.startsWith("-") && 's' in a -> summaryOnly = true
                !a.startsWith("-") -> paths.add(a)
            }
            i++
        }
        val targets = if (paths.isEmpty()) listOf(cwd) else resolveGlobInputs(paths, cwd)
        if (targets.isEmpty()) return StepOutcome(1, "", "du: cannot access '${paths.firstOrNull()}'")

        fun dirSize(file: File): Long {
            if (file.isFile) return file.length()
            return file.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }

        val lines = mutableListOf<String>()
        for (target in targets) {
            if (!target.exists()) return StepOutcome(1, "", "du: '${target.name}': No such file or directory")
            if (summaryOnly || maxDepth == 0 || target.isFile) {
                lines.add("${formatBytes(dirSize(target)).padEnd(10)} ${fileRepo.toDisplayPath(target)}")
            } else {
                target.listFiles()
                    ?.sortedByDescending { dirSize(it) }
                    ?.take(40)
                    ?.forEach { child ->
                        lines.add("${formatBytes(dirSize(child)).padEnd(10)} ${fileRepo.toDisplayPath(child)}")
                    }
                lines.add("${formatBytes(dirSize(target)).padEnd(10)} ${fileRepo.toDisplayPath(target)} (total)")
            }
        }
        return StepOutcome(0, lines.joinToString("\n"), "")
    }

    private fun handleDf(): StepOutcome {
        val wsStat = StatFs(fileRepo.workspaceDir.absolutePath)
        val wsTotal = wsStat.blockSizeLong * wsStat.blockCountLong
        val wsAvail = wsStat.blockSizeLong * wsStat.availableBlocksLong
        val sb = StringBuilder()
        sb.appendLine("Filesystem          Size        Avail       Mounted on")
        sb.appendLine("app_workspace       ${formatBytes(wsTotal).padEnd(10)}  ${formatBytes(wsAvail).padEnd(10)}  ~")
        if (fileRepo.externalRootDir.exists()) {
            runCatching {
                val extStat = StatFs(fileRepo.externalRootDir.absolutePath)
                val extTotal = extStat.blockSizeLong * extStat.blockCountLong
                val extAvail = extStat.blockSizeLong * extStat.availableBlocksLong
                val mounted = if (fileRepo.hasAllFilesAccess()) fileRepo.externalRootDir.absolutePath else "(locked - enable Full Storage)"
                sb.appendLine("device_storage      ${formatBytes(extTotal).padEnd(10)}  ${formatBytes(extAvail).padEnd(10)}  $mounted")
            }
        }
        return StepOutcome(0, sb.toString().trimEnd(), "")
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

    private fun formatBytes(bytes: Long): String = when {
        bytes < 1024L -> "${bytes}B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1fKB", bytes / 1024.0)
        bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1fMB", bytes / (1024.0 * 1024.0))
        else -> String.format(Locale.US, "%.2fGB", bytes / (1024.0 * 1024.0 * 1024.0))
    }

    private val HELP_TEXT = """
        Agent Sandbox Terminal (agent-sh) — Supported Commands:
          Network & TLS (SSRF-guarded, public IPs only, up to 25MB):
            curl [-X METHOD] [-H "K: V"] [-d body|@file] [-F key=@file] [-C -] [-i|-I|-L|-s] [-o path|-O] <url>
            wget [-O path|-] [-c] [-i urls.txt] <url>
            ping [-c 1..5] <host>    dns <host>    nc <host> <port>    sslcheck <host[:port]>
          Files, Storage & Archives (~ workspace & /storage/emulated/0/... when granted, globs * ? supported):
            pwd   cd <dir>   ls [-l|-a] [path|glob]   find [path] [-name glob]   stat <path>   tree [-L depth]   du [-h|-s]
            mkdir <dir>   touch <file>   cp <src...> <dst>   mv <src...> <dst>   rm [-r] <path|glob>
            cat [-n] [path|glob]   head [-n N]   tail [-n N]   wc   diff [-i] <f1> <f2>
            zip <out.zip> <src...>   unzip <in.zip> [-d dir]   tar [-czf|-xzf|-tzf] <out.tgz> [src...|-C dir]   gzip/gunzip [-k|-c]
          Text, Data & Shell Session:
            grep [-i|-n|-v] <pat> [file]   jq <query> [file]   sed [-n] 's/a/b/g' [file]   awk [-F sep] '{print $1}' [file]
            cut -d delim -f list   sort [-n|-r|-u|-f|-k N]   uniq [-c|-d|-u]   tr [-d|-s] <s1> [s2]
            sha256sum   md5sum   base64 [-d]   df   uname -a   export [K=V]   unset <K>   history [-c]
          Operators: pipes '|', chains '&&' '||' ';', redirects '>' '>>', subshells '${'$'}(cmd)', vars ${'$'}PWD ${'$'}STORAGE
    """.trimIndent()
}

fun buildTerminalTools(
    terminalEngine: AgentTerminalEngine,
    fileRepo: FileAccessRepository
): List<AgentTool> {
    val schema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put(
                    "command",
                    JSONObject()
                        .put("type", "string")
                        .put(
                            "description",
                            "POSIX-style command to execute in the sandbox terminal. Supports curl (-X, -H, -d, -F file=@path, -C -, -i, -I, -L, -o, -O), wget (-c, -i urls.txt, -O), nc, sslcheck, ping, dns, ls, cd, pwd, tree, du, df, find, stat, cp, mv, rm, mkdir, touch, cat, head, tail, wc, diff, grep, jq, sed, awk, cut, sort, uniq, tr, base64, zip/unzip, tar (-czf/-xzf/-tzf), gzip/gunzip, sha256sum, export/unset, history, wildcards (* ?), pipes '|', chains '&&'/'||'/, redirects '>'/'>>', and command substitution \$(...)."
                        )
                )
                .put(
                    "working_dir",
                    JSONObject()
                        .put("type", "string")
                        .put("description", "Optional working directory override (e.g. ~, ~/downloads, or /storage/emulated/0/Download)")
                )
        )
        .put("required", JSONArray(listOf("command")))

    return listOf(
        object : AgentTool {
            override val manifest = ToolManifest(
                toolId = "terminal_exec",
                displayName = "Sandbox Terminal",
                description = "Runs sandboxed POSIX-style network, text-pipeline, archive, and file commands (curl -F/-C, wget -i, nc, sslcheck, tar/gzip, zip/unzip, sed, awk, cut, sort, uniq, tr, diff, grep, jq, tree, du, export, \$(...)) with wildcards, pipes '|', '&&', SSRF guard, and direct saving to workspace (~) or /storage/emulated/0/.",
                category = ToolCategory.NETWORK,
                executionType = ToolExecutionType.HYBRID,
                inputSchema = schema,
                riskLevel = RiskLevel.MEDIUM_RISK,
                networkRequirement = true,
                offlineCapable = true,
                timeoutMs = 45_000L,
                isIdempotent = false,
                verificationStrategy = VerificationStrategy.HTTP_RESPONSE_OBSERVED,
                knownLimitations = "Writing to /storage/emulated/0/... requires Full Mobile Storage Access; private/local network IPs and executable binaries (.dex/.jar/.so) are security-blocked."
            )

            override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
                val command = args.optString("command").trim()
                if (command.isEmpty()) {
                    return ToolExecutionOutput(
                        callId = context.executionId,
                        executionId = context.executionId,
                        success = false,
                        structuredJson = JSONObject(),
                        summaryForUser = "Empty terminal command",
                        summaryForModel = "Command must not be empty.",
                        errorMessage = "Empty command"
                    )
                }
                val cwdOverride = args.optString("working_dir").takeIf { it.isNotBlank() }
                val res = terminalEngine.executeCommand(
                    command = command,
                    sessionKey = context.conversationId.ifBlank { "default" },
                    overrideCwd = cwdOverride
                )

                val verifiedFiles = JSONArray()
                var diskVerifyFailed = false
                for (path in res.writtenFiles) {
                    val fsLookup = if (path == "~") "." else path.removePrefix("~/")
                    val info = fileRepo.getFileInfo(fsLookup) ?: fileRepo.getFileInfo(path)
                    if (info != null) {
                        verifiedFiles.put(
                            JSONObject()
                                .put("path", path)
                                .put("exists", true)
                                .put("is_directory", info.isDirectory)
                                .put("size_bytes", info.sizeBytes)
                        )
                    } else {
                        diskVerifyFailed = true
                        verifiedFiles.put(JSONObject().put("path", path).put("exists", false))
                    }
                }

                val json = JSONObject()
                    .put("command", res.command)
                    .put("exit_code", res.exitCode)
                    .put("cwd", res.cwd)
                    .put("stdout", res.stdout)
                    .put("stderr", res.stderr)
                    .put("written_files", JSONArray(res.writtenFiles))
                    .put("verified_files", verifiedFiles)
                    .put("duration_ms", res.durationMs)
                if (res.httpStatus != null) {
                    json.put("http_status", res.httpStatus)
                }

                val evidence = JSONObject()
                    .put("exit_code", res.exitCode)
                    .put("cwd", res.cwd)
                    .put("written_file_count", res.writtenFiles.size)
                    .put("verified_files", verifiedFiles)
                if (res.httpStatus != null) {
                    evidence.put("http_status", res.httpStatus)
                }

                val succeeded = res.exitCode == 0 && !diskVerifyFailed
                val userSummary = if (succeeded) {
                    val filesPart = if (res.writtenFiles.isNotEmpty()) " • Saved: ${res.writtenFiles.joinToString()}" else ""
                    "$ ${res.command.take(48)} -> exit 0$filesPart"
                } else {
                    "$ ${res.command.take(48)} -> exit ${res.exitCode}: ${res.stderr.lineSequence().firstOrNull().orEmpty().take(90)}"
                }

                val modelPayload = JSONObject()
                    .put("command", res.command)
                    .put("exit_code", res.exitCode)
                    .put("cwd", res.cwd)
                    .put("written_files", JSONArray(res.writtenFiles))
                    .put("stdout", res.stdout)
                    .put("stderr", res.stderr)
                    .toString()

                return ToolExecutionOutput(
                    callId = context.executionId,
                    executionId = context.executionId,
                    success = succeeded,
                    structuredJson = json,
                    summaryForUser = userSummary,
                    summaryForModel = SecurityGuards.wrapUntrustedContent("terminal_exec:${res.command.take(60)}", modelPayload),
                    targetPathOrScope = res.writtenFiles.firstOrNull() ?: res.cwd,
                    evidenceJson = evidence,
                    errorMessage = if (!succeeded) res.stderr.ifBlank { "Exit code ${res.exitCode}" } else null
                )
            }
        }
    )
}
