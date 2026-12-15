package com.example.tool.impl

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import com.example.BuildConfig
import com.example.file.FileAccessRepository
import com.example.permission.PermissionManager
import com.example.security.SecurityGuards
import com.example.tool.engine.AgentTool
import com.example.tool.engine.RiskLevel
import com.example.tool.engine.ToolCategory
import com.example.tool.engine.ToolExecutionContext
import com.example.tool.engine.ToolExecutionOutput
import com.example.tool.engine.ToolManifest
import com.example.tool.engine.VerificationStrategy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.*

private fun devSchema(props: Map<String, Pair<String, String>>, required: List<String> = emptyList()): JSONObject {
    val p = JSONObject()
    props.forEach { (k, v) -> p.put(k, JSONObject().put("type", v.first).put("description", v.second)) }
    return JSONObject().put("type", "object").put("properties", p).put("required", JSONArray(required))
}

fun buildDeviceNetworkCalcTools(
    appContext: Context,
    permissionManager: PermissionManager,
    fileRepo: FileAccessRepository
): List<AgentTool> {
    val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()

    return listOf(
        object : AgentTool {
            override val manifest = ToolManifest(
                toolId = "get_device_info",
                displayName = "Device & System Info",
                description = "Retrieves Android OS version, API level, device model, locale, and app version.",
                category = ToolCategory.DEVICE,
                inputSchema = devSchema(emptyMap()),
                riskLevel = RiskLevel.READ_ONLY
            )

            override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
                val dm = appContext.resources.displayMetrics
                val json = JSONObject().apply {
                    put("manufacturer", Build.MANUFACTURER)
                    put("model", Build.MODEL)
                    put("android_release", Build.VERSION.RELEASE)
                    put("sdk_int", Build.VERSION.SDK_INT)
                    put("locale", Locale.getDefault().toLanguageTag())
                    put("screen_width_px", dm.widthPixels)
                    put("screen_height_px", dm.heightPixels)
                    put("density_dpi", dm.densityDpi)
                    put("app_package", BuildConfig.APPLICATION_ID)
                    put("app_version", BuildConfig.VERSION_NAME)
                }
                return ToolExecutionOutput(context.executionId, context.executionId, true, json, "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})", json.toString())
            }
        },

        object : AgentTool {
            override val manifest = ToolManifest(
                toolId = "get_battery_status",
                displayName = "Battery Status",
                description = "Reads current battery percentage, charging status, and temperature.",
                category = ToolCategory.DEVICE,
                inputSchema = devSchema(emptyMap()),
                riskLevel = RiskLevel.READ_ONLY
            )

            override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
                val intent = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
                val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
                val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
                val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
                val tempC = (intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0
                val json = JSONObject().put("percent", pct).put("is_charging", isCharging).put("temperature_c", tempC)
                return ToolExecutionOutput(context.executionId, context.executionId, true, json, "Battery: $pct% (${if (isCharging) "Charging" else "Discharging"}, ${tempC}°C)", json.toString())
            }
        },

        object : AgentTool {
            override val manifest = ToolManifest(
                toolId = "get_network_status",
                displayName = "Network Status",
                description = "Checks internet connectivity and active transport (Wi-Fi / Cellular).",
                category = ToolCategory.NETWORK,
                inputSchema = devSchema(emptyMap()),
                riskLevel = RiskLevel.READ_ONLY
            )

            override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
                val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                val net = cm.activeNetwork
                val caps = cm.getNetworkCapabilities(net)
                val connected = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
                val transport = when {
                    caps == null -> "NONE"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WIFI"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "CELLULAR"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ETHERNET"
                    else -> "OTHER"
                }
                val json = JSONObject().put("connected", connected).put("transport", transport)
                return ToolExecutionOutput(context.executionId, context.executionId, true, json, "Network: $transport (connected=$connected)", json.toString())
            }
        },

        object : AgentTool {
            override val manifest = ToolManifest(
                toolId = "get_permission_status",
                displayName = "Permission Readiness",
                description = "Checks Android 11-16 runtime permissions and Full Mobile Storage (All Files Access) status.",
                category = ToolCategory.DEVICE,
                inputSchema = devSchema(emptyMap()),
                riskLevel = RiskLevel.READ_ONLY
            )

            override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
                val statuses = permissionManager.getCapabilityStatuses()
                val arr = JSONArray()
                statuses.forEach { s ->
                    arr.put(JSONObject().put("id", s.id).put("title", s.title).put("granted", s.isGranted).put("api_note", s.apiNote))
                }
                val json = JSONObject().put("sdk_int", Build.VERSION.SDK_INT).put("capabilities", arr)
                return ToolExecutionOutput(context.executionId, context.executionId, true, json, "Checked ${statuses.size} capability permission(s).", json.toString())
            }
        },

        object : AgentTool {
            override val manifest = ToolManifest(
                toolId = "read_clipboard",
                displayName = "Read Clipboard",
                description = "Reads plain text from the system clipboard when app is in foreground.",
                category = ToolCategory.CLIPBOARD,
                inputSchema = devSchema(emptyMap()),
                riskLevel = RiskLevel.LOW_RISK
            )

            override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
                val text = withContext(Dispatchers.Main) {
                    val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.primaryClip?.getItemAt(0)?.coerceToText(appContext)?.toString().orEmpty()
                }
                val json = JSONObject().put("length", text.length).put("text", text)
                return ToolExecutionOutput(context.executionId, context.executionId, true, json, "Clipboard text (${text.length} chars)", SecurityGuards.wrapUntrustedContent("clipboard", text))
            }
        },

        object : AgentTool {
            override val manifest = ToolManifest(
                toolId = "write_clipboard",
                displayName = "Write Clipboard",
                description = "Copies text to the system clipboard.",
                category = ToolCategory.CLIPBOARD,
                inputSchema = devSchema(mapOf("text" to ("string" to "Text to copy")), required = listOf("text")),
                riskLevel = RiskLevel.LOW_RISK
            )

            override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
                val text = args.optString("text")
                withContext(Dispatchers.Main) {
                    val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Agent Output", text))
                }
                val json = JSONObject().put("copied_length", text.length)
                return ToolExecutionOutput(context.executionId, context.executionId, true, json, "Copied ${text.length} chars to clipboard.", json.toString())
            }
        },

        object : AgentTool {
            override val manifest = ToolManifest(
                toolId = "expression_evaluator",
                displayName = "Scientific Expression Calculator",
                description = "Evaluates mathematical expressions (+, -, *, /, ^, sin, cos, tan, sqrt, log, ln, abs, pi, e).",
                category = ToolCategory.CALCULATION,
                inputSchema = devSchema(mapOf("expression" to ("string" to "Math expression, e.g. (1000 * (1 + 0.05)^10) - 1000")), required = listOf("expression")),
                riskLevel = RiskLevel.READ_ONLY
            )

            override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
                val expr = args.optString("expression")
                return runCatching {
                    val value = MathExpressionParser.evaluate(expr)
                    val json = JSONObject().put("expression", expr).put("result", value)
                    ToolExecutionOutput(context.executionId, context.executionId, true, json, "$expr = $value", json.toString())
                }.getOrElse { e ->
                    ToolExecutionOutput(context.executionId, context.executionId, false, JSONObject(), "Invalid math expression", e.message ?: "", errorMessage = e.message)
                }
            }
        },

        object : AgentTool {
            override val manifest = ToolManifest(
                toolId = "statistics_calculator",
                displayName = "Statistics Calculator",
                description = "Computes count, sum, mean, median, min, max, and standard deviation for a list of numbers.",
                category = ToolCategory.CALCULATION,
                inputSchema = devSchema(mapOf("numbers_csv" to ("string" to "Comma-separated numbers")), required = listOf("numbers_csv")),
                riskLevel = RiskLevel.READ_ONLY
            )

            override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
                val nums = args.optString("numbers_csv").split(",").mapNotNull { it.trim().toDoubleOrNull() }
                if (nums.isEmpty()) {
                    return ToolExecutionOutput(context.executionId, context.executionId, false, JSONObject(), "No valid numbers", "No valid numbers", errorMessage = "Empty input")
                }
                val sorted = nums.sorted()
                val mean = nums.average()
                val median = if (sorted.size % 2 == 0) (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) / 2.0 else sorted[sorted.size / 2]
                val variance = nums.map { (it - mean).pow(2) }.average()
                val stdDev = sqrt(variance)
                val json = JSONObject()
                    .put("count", nums.size)
                    .put("sum", nums.sum())
                    .put("mean", mean)
                    .put("median", median)
                    .put("min", sorted.first())
                    .put("max", sorted.last())
                    .put("std_dev", stdDev)
                return ToolExecutionOutput(context.executionId, context.executionId, true, json, "Mean=$mean, Median=$median, StdDev=$stdDev", json.toString())
            }
        },

        object : AgentTool {
            override val manifest = ToolManifest(
                toolId = "json_validator",
                displayName = "JSON Validator & Formatter",
                description = "Validates JSON syntax and returns pretty-printed JSON or error details.",
                category = ToolCategory.CALCULATION,
                inputSchema = devSchema(mapOf("json_text" to ("string" to "JSON string to validate")), required = listOf("json_text")),
                riskLevel = RiskLevel.READ_ONLY
            )

            override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
                val raw = args.optString("json_text").trim()
                return runCatching {
                    val formatted = if (raw.startsWith("[")) JSONArray(raw).toString(2) else JSONObject(raw).toString(2)
                    val json = JSONObject().put("valid", true).put("formatted", formatted)
                    ToolExecutionOutput(context.executionId, context.executionId, true, json, "Valid JSON (${formatted.length} chars)", json.toString())
                }.getOrElse { e ->
                    val json = JSONObject().put("valid", false).put("error", e.message ?: "Invalid JSON")
                    ToolExecutionOutput(context.executionId, context.executionId, false, json, "Invalid JSON: ${e.message}", json.toString(), errorMessage = e.message)
                }
            }
        },

        object : AgentTool {
            override val manifest = ToolManifest(
                toolId = "regex_match",
                displayName = "Regex Matcher",
                description = "Finds regex matches in input text.",
                category = ToolCategory.CALCULATION,
                inputSchema = devSchema(
                    mapOf("pattern" to ("string" to "Regex pattern"), "text" to ("string" to "Text to inspect")),
                    required = listOf("pattern", "text")
                ),
                riskLevel = RiskLevel.READ_ONLY
            )

            override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
                return runCatching {
                    val regex = Regex(args.optString("pattern"))
                    val matches = regex.findAll(args.optString("text")).map { it.value }.take(50).toList()
                    val json = JSONObject().put("count", matches.size).put("matches", JSONArray(matches))
                    ToolExecutionOutput(context.executionId, context.executionId, true, json, "Matched ${matches.size} item(s).", json.toString())
                }.getOrElse { e ->
                    ToolExecutionOutput(context.executionId, context.executionId, false, JSONObject(), "Regex error", e.message ?: "", errorMessage = e.message)
                }
            }
        },

        object : AgentTool {
            override val manifest = ToolManifest(
                toolId = "hash_generator",
                displayName = "Hash Generator",
                description = "Computes SHA-256 or MD5 hash of input text.",
                category = ToolCategory.CALCULATION,
                inputSchema = devSchema(
                    mapOf("text" to ("string" to "Input text"), "algorithm" to ("string" to "SHA-256 or MD5")),
                    required = listOf("text")
                ),
                riskLevel = RiskLevel.READ_ONLY
            )

            override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput {
                val algo = args.optString("algorithm", "SHA-256").uppercase().let { if (it == "MD5") "MD5" else "SHA-256" }
                val bytes = MessageDigest.getInstance(algo).digest(args.optString("text").toByteArray(Charsets.UTF_8))
                val hex = bytes.joinToString("") { "%02x".format(it) }
                val json = JSONObject().put("algorithm", algo).put("hash", hex)
                return ToolExecutionOutput(context.executionId, context.executionId, true, json, "$algo: ${hex.take(18)}...", json.toString())
            }
        },

        object : AgentTool {
            override val manifest = ToolManifest(
                toolId = "inspect_http_response",
                displayName = "Inspect HTTPS Endpoint",
                description = "Performs a safe HTTPS GET/HEAD check on a validated public URL (SSRF-protected).",
                category = ToolCategory.NETWORK,
                inputSchema = devSchema(mapOf("url" to ("string" to "HTTPS URL")), required = listOf("url")),
                riskLevel = RiskLevel.LOW_RISK,
                networkRequirement = true,
                offlineCapable = false,
                verificationStrategy = VerificationStrategy.HTTP_RESPONSE_OBSERVED
            )

            override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput = withContext(Dispatchers.IO) {
                val url = args.optString("url")
                val valid = SecurityGuards.validateWebUrl(url)
                if (valid is SecurityGuards.UrlValidationResult.Invalid) {
                    return@withContext ToolExecutionOutput(context.executionId, context.executionId, false, JSONObject(), "Blocked unsafe URL", valid.reason, errorMessage = valid.reason)
                }
                val start = System.currentTimeMillis()
                runCatching {
                    val req = Request.Builder().url((valid as SecurityGuards.UrlValidationResult.Valid).normalizedUrl).get().build()
                    httpClient.newCall(req).execute().use { r ->
                        val ms = System.currentTimeMillis() - start
                        val json = JSONObject()
                            .put("status_code", r.code)
                            .put("message", r.message)
                            .put("content_type", r.header("Content-Type") ?: "")
                            .put("latency_ms", ms)
                        ToolExecutionOutput(context.executionId, context.executionId, r.isSuccessful, json, "HTTP ${r.code} in ${ms}ms", json.toString(), targetPathOrScope = url, evidenceJson = json)
                    }
                }.getOrElse { e ->
                    ToolExecutionOutput(context.executionId, context.executionId, false, JSONObject(), "HTTP probe failed", e.message ?: "", errorMessage = e.message)
                }
            }
        },

        object : AgentTool {
            override val manifest = ToolManifest(
                toolId = "download_file",
                displayName = "Download File Safely",
                description = "Downloads a public HTTPS file into app workspace or an accessible device storage path (with SSRF validation and 15MB cap).",
                category = ToolCategory.NETWORK,
                inputSchema = devSchema(
                    mapOf(
                        "url" to ("string" to "HTTPS URL"),
                        "filename" to ("string" to "Optional safe filename"),
                        "dest_path" to ("string" to "Optional destination path (e.g. /storage/emulated/0/Download/file.json or downloads/file.json)")
                    ),
                    required = listOf("url")
                ),
                riskLevel = RiskLevel.MEDIUM_RISK,
                networkRequirement = true,
                offlineCapable = false,
                verificationStrategy = VerificationStrategy.FILE_EXISTS_AND_SIZE
            )

            override suspend fun execute(args: JSONObject, context: ToolExecutionContext): ToolExecutionOutput = withContext(Dispatchers.IO) {
                val url = args.optString("url")
                val valid = SecurityGuards.validateWebUrl(url)
                if (valid is SecurityGuards.UrlValidationResult.Invalid) {
                    return@withContext ToolExecutionOutput(context.executionId, context.executionId, false, JSONObject(), "Blocked unsafe URL", valid.reason, errorMessage = valid.reason)
                }
                val normalized = (valid as SecurityGuards.UrlValidationResult.Valid).normalizedUrl
                val host = runCatching { java.net.URI(normalized).host.orEmpty() }.getOrDefault("")
                val dnsCheck = SecurityGuards.validatePublicResolvedIps(host)
                if (dnsCheck is SecurityGuards.UrlValidationResult.Invalid) {
                    return@withContext ToolExecutionOutput(context.executionId, context.executionId, false, JSONObject(), "Blocked unsafe host", dnsCheck.reason, errorMessage = dnsCheck.reason)
                }

                val explicitDest = args.optString("dest_path").trim()
                val rawName = args.optString("filename").ifBlank { url.substringAfterLast('/').substringBefore('?') }
                val safeRelName = "downloads/${SecurityGuards.sanitizeDownloadFilename(rawName)}"
                val dst = if (explicitDest.isNotEmpty()) {
                    fileRepo.resolveWritableFile(explicitDest)
                } else {
                    SecurityGuards.resolveSafeWorkspaceFile(fileRepo.workspaceDir, safeRelName)
                } ?: return@withContext ToolExecutionOutput(context.executionId, context.executionId, false, JSONObject(), "Invalid or blocked destination path", "Path blocked or Full Storage Access required", errorMessage = "Invalid path")

                if (SecurityGuards.isDisallowedExecutableArtifact(dst.name)) {
                    return@withContext ToolExecutionOutput(context.executionId, context.executionId, false, JSONObject(), "Blocked executable extension", "Executable artifact extension blocked", errorMessage = "Blocked extension")
                }

                dst.parentFile?.mkdirs()
                val dispPath = fileRepo.toDisplayPath(dst)

                val maxBytes = 15L * 1024 * 1024
                runCatching {
                    val req = Request.Builder().url(normalized).get().build()
                    httpClient.newCall(req).execute().use { r ->
                        if (!r.isSuccessful) throw IllegalStateException("HTTP ${r.code}")
                        val body = r.body ?: throw IllegalStateException("Empty body")
                        var total = 0L
                        body.byteStream().use { input ->
                            FileOutputStream(dst).use { out ->
                                val buf = ByteArray(8192)
                                var read: Int
                                while (input.read(buf).also { read = it } != -1) {
                                    total += read
                                    if (total > maxBytes) throw IllegalStateException("Download exceeded 15MB cap")
                                    out.write(buf, 0, read)
                                }
                            }
                        }
                        val json = JSONObject().put("path", dispPath).put("size_bytes", total).put("mime", r.header("Content-Type") ?: "")
                        ToolExecutionOutput(context.executionId, context.executionId, true, json, "Downloaded $dispPath ($total bytes)", json.toString(), targetPathOrScope = dispPath, evidenceJson = json)
                    }
                }.getOrElse { e ->
                    dst.delete()
                    ToolExecutionOutput(context.executionId, context.executionId, false, JSONObject(), "Download failed", e.message ?: "", errorMessage = e.message)
                }
            }
        }
    )
}

object MathExpressionParser {
    fun evaluate(input: String): Double = ParserState(input).parse()

    private class ParserState(private val input: String) {
        private var pos = -1
        private var ch = 0

        fun parse(): Double {
            nextChar()
            val result = parseExpression()
            if (pos < input.length) throw IllegalArgumentException("Unexpected trailing text")
            return result
        }

        private fun nextChar() {
            pos++
            ch = if (pos < input.length) input[pos].code else -1
        }

        private fun eat(charToEat: Int): Boolean {
            while (ch == ' '.code) nextChar()
            if (ch == charToEat) {
                nextChar()
                return true
            }
            return false
        }

        private fun parseExpression(): Double {
            var x = parseTerm()
            while (true) {
                x = when {
                    eat('+'.code) -> x + parseTerm()
                    eat('-'.code) -> x - parseTerm()
                    else -> return x
                }
            }
        }

        private fun parseTerm(): Double {
            var x = parseFactor()
            while (true) {
                x = when {
                    eat('*'.code) -> x * parseFactor()
                    eat('/'.code) -> x / parseFactor()
                    else -> return x
                }
            }
        }

        private fun parseFactor(): Double {
            if (eat('+'.code)) return parseFactor()
            if (eat('-'.code)) return -parseFactor()
            var x: Double
            val startPos = pos
            if (eat('('.code)) {
                x = parseExpression()
                if (!eat(')'.code)) throw IllegalArgumentException("Missing ')'")
            } else if ((ch in '0'.code..'9'.code) || ch == '.'.code) {
                while ((ch in '0'.code..'9'.code) || ch == '.'.code) nextChar()
                x = input.substring(startPos, pos).toDouble()
            } else if (ch in 'a'.code..'z'.code || ch in 'A'.code..'Z'.code) {
                while (ch in 'a'.code..'z'.code || ch in 'A'.code..'Z'.code) nextChar()
                val func = input.substring(startPos, pos).lowercase()
                x = when (func) {
                    "pi" -> PI
                    "e" -> E
                    else -> {
                        val arg = parseFactor()
                        when (func) {
                            "sqrt" -> sqrt(arg)
                            "sin" -> sin(Math.toRadians(arg))
                            "cos" -> cos(Math.toRadians(arg))
                            "tan" -> tan(Math.toRadians(arg))
                            "abs" -> abs(arg)
                            "ln" -> ln(arg)
                            "log" -> log10(arg)
                            else -> throw IllegalArgumentException("Unknown function: $func")
                        }
                    }
                }
            } else {
                throw IllegalArgumentException("Unexpected character: ${ch.toChar()}")
            }
            if (eat('^'.code)) x = x.pow(parseFactor())
            return x
        }
    }
}
