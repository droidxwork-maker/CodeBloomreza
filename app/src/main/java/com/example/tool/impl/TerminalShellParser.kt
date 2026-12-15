package com.example.tool.impl

import com.example.tool.engine.RiskLevel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal enum class ChainOp {
    NONE,
    AND,
    OR,
    ALWAYS
}

internal data class RedirectSpec(
    val path: String,
    val append: Boolean
)

internal data class PipelineStage(
    val args: List<String>
)

internal data class CommandChainItem(
    val chainOp: ChainOp,
    val stages: List<PipelineStage>,
    val redirect: RedirectSpec?
)

internal sealed class ShellToken {
    data class Word(val text: String, val wasQuoted: Boolean) : ShellToken()
    data class Op(val symbol: String) : ShellToken()
}

internal fun tokenizeShell(raw: String): List<ShellToken> {
    val tokens = mutableListOf<ShellToken>()
    val buf = StringBuilder()
    var inSingle = false
    var inDouble = false
    var hasWord = false
    var wordQuoted = false
    var i = 0

    fun flushWord() {
        if (hasWord) {
            tokens.add(ShellToken.Word(buf.toString(), wordQuoted))
            buf.clear()
            hasWord = false
            wordQuoted = false
        }
    }

    while (i < raw.length) {
        val c = raw[i]
        when {
            inSingle -> {
                if (c == '\'') {
                    inSingle = false
                } else {
                    buf.append(c)
                }
            }
            inDouble -> {
                when (c) {
                    '"' -> inDouble = false
                    '\\' -> {
                        if (i + 1 < raw.length) {
                            val next = raw[i + 1]
                            if (next == '"' || next == '\\' || next == '$') {
                                buf.append(next)
                                i++
                            } else {
                                buf.append(c)
                            }
                        } else {
                            buf.append(c)
                        }
                    }
                    else -> buf.append(c)
                }
            }
            else -> {
                when {
                    c.isWhitespace() -> flushWord()
                    c == '\'' -> {
                        inSingle = true
                        hasWord = true
                        wordQuoted = true
                    }
                    c == '"' -> {
                        inDouble = true
                        hasWord = true
                        wordQuoted = true
                    }
                    c == '\\' -> {
                        hasWord = true
                        if (i + 1 < raw.length) {
                            buf.append(raw[i + 1])
                            i++
                        }
                    }
                    c == '&' && i + 1 < raw.length && raw[i + 1] == '&' -> {
                        flushWord()
                        tokens.add(ShellToken.Op("&&"))
                        i++
                    }
                    c == '|' && i + 1 < raw.length && raw[i + 1] == '|' -> {
                        flushWord()
                        tokens.add(ShellToken.Op("||"))
                        i++
                    }
                    c == '>' && i + 1 < raw.length && raw[i + 1] == '>' -> {
                        flushWord()
                        tokens.add(ShellToken.Op(">>"))
                        i++
                    }
                    c == '|' || c == ';' || c == '>' -> {
                        flushWord()
                        tokens.add(ShellToken.Op(c.toString()))
                    }
                    else -> {
                        hasWord = true
                        buf.append(c)
                    }
                }
            }
        }
        i++
    }
    flushWord()
    return tokens
}

internal fun expandEnvVars(arg: String, env: Map<String, String>): String {
    if (!arg.contains('$')) return arg
    val regex = Regex("""\$\{([A-Za-z_][A-Za-z0-9_]*)\}|\$([A-Za-z_][A-Za-z0-9_]*)""")
    return regex.replace(arg) { match ->
        val name = match.groupValues[1].ifEmpty { match.groupValues[2] }
        env[name] ?: ""
    }
}

internal fun parseShellChains(raw: String, env: Map<String, String> = emptyMap()): List<CommandChainItem> {
    val tokens = tokenizeShell(raw)
    if (tokens.isEmpty()) return emptyList()

    val chains = mutableListOf<CommandChainItem>()
    var pendingOp = ChainOp.NONE
    var currentStages = mutableListOf<MutableList<String>>()
    currentStages.add(mutableListOf())
    var redirect: RedirectSpec? = null

    var i = 0
    while (i < tokens.size) {
        when (val tok = tokens[i]) {
            is ShellToken.Word -> {
                currentStages.last().add(expandEnvVars(tok.text, env))
            }
            is ShellToken.Op -> {
                when (tok.symbol) {
                    "|" -> {
                        if (currentStages.last().isNotEmpty()) {
                            currentStages.add(mutableListOf())
                        }
                    }
                    ">", ">>" -> {
                        val nextTok = tokens.getOrNull(i + 1) as? ShellToken.Word
                        if (nextTok != null) {
                            redirect = RedirectSpec(
                                path = expandEnvVars(nextTok.text, env),
                                append = tok.symbol == ">>"
                            )
                            i++
                        }
                    }
                    "&&", "||", ";" -> {
                        val builtStages = currentStages.filter { it.isNotEmpty() }.map { PipelineStage(it) }
                        if (builtStages.isNotEmpty()) {
                            chains.add(CommandChainItem(pendingOp, builtStages, redirect))
                        }
                        pendingOp = when (tok.symbol) {
                            "&&" -> ChainOp.AND
                            "||" -> ChainOp.OR
                            else -> ChainOp.ALWAYS
                        }
                        currentStages = mutableListOf(mutableListOf())
                        redirect = null
                    }
                }
            }
        }
        i++
    }

    val lastStages = currentStages.filter { it.isNotEmpty() }.map { PipelineStage(it) }
    if (lastStages.isNotEmpty()) {
        chains.add(CommandChainItem(pendingOp, lastStages, redirect))
    }
    return chains
}

internal val TERMINAL_BUILTIN_COMMANDS = listOf(
    "curl", "wget", "ping", "dns", "nc", "portcheck", "sslcheck", "tls",
    "ls", "cd", "pwd", "mkdir", "touch", "cp", "mv", "rm", "find", "stat",
    "cat", "head", "tail", "wc", "tree", "du", "df", "diff",
    "grep", "jq", "sed", "awk", "cut", "sort", "uniq", "tr", "base64",
    "zip", "unzip", "tar", "gzip", "gunzip", "sha256sum", "md5sum",
    "export", "unset", "env", "echo", "date", "uname", "history", "clear", "help"
).sorted()

internal fun splitRawCommandChains(raw: String): List<Pair<ChainOp, String>> {
    val result = mutableListOf<Pair<ChainOp, String>>()
    val buf = StringBuilder()
    var inSingle = false
    var inDouble = false
    var parenDepth = 0
    var pendingOp = ChainOp.NONE
    var i = 0

    fun flushChain() {
        val text = buf.toString().trim()
        if (text.isNotEmpty()) {
            result.add(pendingOp to text)
        }
        buf.clear()
    }

    while (i < raw.length) {
        val c = raw[i]
        when {
            inSingle -> {
                buf.append(c)
                if (c == '\'') inSingle = false
            }
            inDouble -> {
                if (c == '\\' && i + 1 < raw.length) {
                    buf.append(c).append(raw[i + 1])
                    i++
                } else {
                    buf.append(c)
                    if (c == '"') inDouble = false
                }
            }
            parenDepth > 0 -> {
                if (c == '\'') {
                    inSingle = true
                } else if (c == '"') {
                    inDouble = true
                } else if (c == '(') {
                    parenDepth++
                } else if (c == ')') {
                    parenDepth--
                }
                buf.append(c)
            }
            else -> {
                when {
                    c == '\\' && i + 1 < raw.length -> {
                        buf.append(c).append(raw[i + 1])
                        i++
                    }
                    c == '\'' -> {
                        inSingle = true
                        buf.append(c)
                    }
                    c == '"' -> {
                        inDouble = true
                        buf.append(c)
                    }
                    c == '$' && i + 1 < raw.length && raw[i + 1] == '(' -> {
                        parenDepth = 1
                        buf.append("$(")
                        i++
                    }
                    c == '&' && i + 1 < raw.length && raw[i + 1] == '&' -> {
                        flushChain()
                        pendingOp = ChainOp.AND
                        i++
                    }
                    c == '|' && i + 1 < raw.length && raw[i + 1] == '|' -> {
                        flushChain()
                        pendingOp = ChainOp.OR
                        i++
                    }
                    c == ';' -> {
                        flushChain()
                        pendingOp = ChainOp.ALWAYS
                    }
                    else -> buf.append(c)
                }
            }
        }
        i++
    }
    flushChain()
    return result
}

internal fun extractCommandSubstitutions(raw: String): List<String> {
    val found = mutableListOf<String>()
    var inSingle = false
    var inDouble = false
    var i = 0
    while (i < raw.length) {
        val c = raw[i]
        when {
            inSingle -> if (c == '\'') inSingle = false
            inDouble -> {
                if (c == '\\' && i + 1 < raw.length) {
                    i += 2
                    continue
                }
                if (c == '"') {
                    inDouble = false
                } else if (c == '$' && i + 1 < raw.length && raw[i + 1] == '(') {
                    val endIdx = findMatchingParen(raw, i + 2)
                    if (endIdx > i + 1) {
                        found.add(raw.substring(i + 2, endIdx))
                        i = endIdx + 1
                        continue
                    }
                }
            }
            else -> {
                if (c == '\\' && i + 1 < raw.length) {
                    i += 2
                    continue
                }
                if (c == '\'') {
                    inSingle = true
                } else if (c == '"') {
                    inDouble = true
                } else if (c == '$' && i + 1 < raw.length && raw[i + 1] == '(') {
                    val endIdx = findMatchingParen(raw, i + 2)
                    if (endIdx > i + 1) {
                        found.add(raw.substring(i + 2, endIdx))
                        i = endIdx + 1
                        continue
                    }
                }
            }
        }
        i++
    }
    return found
}

internal fun expandCommandSubstitutions(
    raw: String,
    depth: Int = 0,
    evaluator: (String) -> String
): String {
    if (depth >= 3 || !raw.contains("$(")) return raw
    val out = StringBuilder()
    var inSingle = false
    var inDouble = false
    var i = 0
    while (i < raw.length) {
        val c = raw[i]
        when {
            inSingle -> {
                out.append(c)
                if (c == '\'') inSingle = false
            }
            c == '\\' && i + 1 < raw.length -> {
                out.append(c).append(raw[i + 1])
                i += 2
                continue
            }
            c == '\'' && !inDouble -> {
                inSingle = true
                out.append(c)
            }
            c == '"' -> {
                inDouble = !inDouble
                out.append(c)
            }
            c == '$' && i + 1 < raw.length && raw[i + 1] == '(' -> {
                val endIdx = findMatchingParen(raw, i + 2)
                if (endIdx > i + 1) {
                    val innerCmd = raw.substring(i + 2, endIdx)
                    val evaluated = evaluator(innerCmd).trimEnd('\r', '\n')
                    out.append(evaluated)
                    i = endIdx + 1
                    continue
                } else {
                    out.append(c)
                }
            }
            else -> out.append(c)
        }
        i++
    }
    return out.toString()
}

private fun findMatchingParen(raw: String, startAfterOpen: Int): Int {
    var depth = 1
    var inSingle = false
    var inDouble = false
    var i = startAfterOpen
    while (i < raw.length) {
        val c = raw[i]
        when {
            inSingle -> if (c == '\'') inSingle = false
            inDouble -> {
                if (c == '\\' && i + 1 < raw.length) {
                    i += 2
                    continue
                }
                if (c == '"') inDouble = false
            }
            else -> {
                if (c == '\\' && i + 1 < raw.length) {
                    i += 2
                    continue
                }
                when (c) {
                    '\'' -> inSingle = true
                    '"' -> inDouble = true
                    '(' -> depth++
                    ')' -> {
                        depth--
                        if (depth == 0) return i
                    }
                }
            }
        }
        i++
    }
    return -1
}

internal fun hasGlobWildcard(arg: String): Boolean {
    if (arg.startsWith("http://", ignoreCase = true) || arg.startsWith("https://", ignoreCase = true)) return false
    return ('*' in arg || '?' in arg)
}

internal fun matchesGlob(name: String, pattern: String, ignoreCase: Boolean = false): Boolean {
    val sb = StringBuilder("^")
    for (ch in pattern) {
        when (ch) {
            '*' -> sb.append(".*")
            '?' -> sb.append(".")
            else -> sb.append(Regex.escape(ch.toString()))
        }
    }
    sb.append("$")
    val regex = if (ignoreCase) Regex(sb.toString(), RegexOption.IGNORE_CASE) else Regex(sb.toString())
    return regex.matches(name)
}

/**
 * Classifies the risk level of a terminal command sequence so read-only inspections stay smooth
 * while downloads, file mutations, and deletions enforce appropriate user approval rules.
 */
fun classifyTerminalCommandRisk(command: String): RiskLevel {
    var highest = RiskLevel.READ_ONLY
    fun raiseTo(level: RiskLevel) {
        if (level.ordinal > highest.ordinal) highest = level
    }

    for (sub in extractCommandSubstitutions(command)) {
        raiseTo(classifyTerminalCommandRisk(sub))
    }

    val chains = parseShellChains(command)
    if (chains.isEmpty()) return highest

    for (item in chains) {
        if (item.redirect != null) {
            raiseTo(RiskLevel.MEDIUM_RISK)
        }
        for (stage in item.stages) {
            val cmd = stage.args.firstOrNull()?.lowercase().orEmpty()
            val args = stage.args.drop(1)
            when (cmd) {
                "rm", "unlink", "rmdir" -> raiseTo(RiskLevel.DESTRUCTIVE)
                "mv", "cp", "mkdir", "touch", "zip", "unzip", "tar", "gzip", "gunzip", "wget" -> raiseTo(RiskLevel.MEDIUM_RISK)
                "curl", "http" -> {
                    val hasWriteOrMutation = args.anyIndexed { idx, a ->
                        a == "-o" || a == "--output" || a == "-O" ||
                            a == "-C" || a == "-F" || a == "--form" ||
                            a == "-d" || a == "--data" || a == "--data-raw" ||
                            (a.startsWith("-o") && a.length > 2) ||
                            ((a == "-X" || a == "--request") && args.getOrNull(idx + 1)?.uppercase() in setOf("POST", "PUT", "PATCH", "DELETE"))
                    }
                    raiseTo(if (hasWriteOrMutation) RiskLevel.MEDIUM_RISK else RiskLevel.LOW_RISK)
                }
                "ping", "dns", "nslookup", "resolve", "nc", "portcheck", "sslcheck", "tls" -> raiseTo(RiskLevel.LOW_RISK)
                else -> Unit
            }
        }
    }
    return highest
}

private inline fun <T> List<T>.anyIndexed(predicate: (Int, T) -> Boolean): Boolean {
    for (idx in indices) {
        if (predicate(idx, this[idx])) return true
    }
    return false
}

private val jqPrettyJson = Json { prettyPrint = true }

internal fun evaluateJqQuery(jsonRaw: String, query: String): Result<String> = runCatching {
    val root: JsonElement = Json.parseToJsonElement(jsonRaw.trim())
    val q = query.trim().ifEmpty { "." }

    fun formatElement(el: JsonElement?): String = when (el) {
        null, JsonNull -> "null"
        is JsonPrimitive -> el.contentOrNull ?: "null"
        is JsonObject, is JsonArray -> jqPrettyJson.encodeToString(JsonElement.serializer(), el)
    }

    if (q == ".") {
        return@runCatching formatElement(root)
    }
    if (q == "keys") {
        val keysArr = when (root) {
            is JsonObject -> JsonArray(root.keys.map { JsonPrimitive(it) })
            is JsonArray -> JsonArray((0 until root.size).map { JsonPrimitive(it) })
            else -> JsonArray(emptyList())
        }
        return@runCatching formatElement(keysArr)
    }
    if (q == "length") {
        return@runCatching when (root) {
            is JsonObject -> root.size.toString()
            is JsonArray -> root.size.toString()
            is JsonPrimitive -> (root.contentOrNull?.length ?: 0).toString()
            JsonNull -> "0"
        }
    }

    var current: JsonElement? = root
    val pathPart = q.removePrefix(".")
    val segments = Regex("""([^.\[\]]+)|\[(\d+)\]""").findAll(pathPart).toList()
    for (seg in segments) {
        val key = seg.groupValues[1]
        val indexStr = seg.groupValues[2]
        current = when {
            indexStr.isNotEmpty() -> {
                val idx = indexStr.toInt()
                (current as? JsonArray)?.getOrNull(idx)
            }
            key == "length" && current is JsonArray -> JsonPrimitive(current.size)
            key == "length" && current is JsonObject -> JsonPrimitive(current.size)
            key == "keys" && current is JsonObject -> JsonArray(current.keys.map { JsonPrimitive(it) })
            key.isNotEmpty() -> (current as? JsonObject)?.get(key)
            else -> current
        }
        if (current == null || current == JsonNull) {
            return@runCatching "null"
        }
    }

    formatElement(current)
}
