package com.example.ai.models

import com.example.localization.AppStrings
import com.example.security.SecurityGuards
import org.json.JSONObject
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

enum class AgentErrorCategory {
    NETWORK_OFFLINE,
    TIMEOUT,
    AUTH_FAILED,
    RATE_LIMITED,
    MODEL_UNAVAILABLE,
    PROTOCOL_OR_ROLE,
    PERMISSION_DENIED,
    SERVER_ERROR,
    TOOL_ERROR,
    VALIDATION,
    UNKNOWN
}

class AgentFailureException(
    message: String,
    val category: AgentErrorCategory,
    val isRetryable: Boolean = false,
    val retryAfterSeconds: Long? = null,
    val partialText: String? = null,
    val taskId: String? = null,
    val stepCount: Int = 0,
    val providerStatus: ConnectionStatus = ConnectionStatus.PROVIDER_UNAVAILABLE,
    cause: Throwable? = null
) : RuntimeException(message, cause)

data class FriendlyAgentError(
    val category: AgentErrorCategory,
    val title: String,
    val message: String,
    val suggestion: String,
    val canRetry: Boolean,
    val openSettingsHint: Boolean,
    val technicalDetails: String,
    val retryAfterSeconds: Long? = null,
    val supportsProviderSwitch: Boolean = false,
    val autoResumeWhenOnline: Boolean = false,
    val checkpointTaskId: String? = null,
    val checkpointStepCount: Int = 0
) {
    fun toJsonString(): String = JSONObject()
        .put("category", category.name)
        .put("title", title)
        .put("message", message)
        .put("suggestion", suggestion)
        .put("canRetry", canRetry)
        .put("openSettingsHint", openSettingsHint)
        .put("technicalDetails", technicalDetails)
        .apply {
            if (retryAfterSeconds != null) put("retryAfterSeconds", retryAfterSeconds)
            put("supportsProviderSwitch", supportsProviderSwitch)
            put("autoResumeWhenOnline", autoResumeWhenOnline)
            if (!checkpointTaskId.isNullOrBlank()) put("checkpointTaskId", checkpointTaskId)
            if (checkpointStepCount > 0) put("checkpointStepCount", checkpointStepCount)
        }
        .toString()

    companion object {
        fun fromJsonOrNull(json: String?): FriendlyAgentError? {
            if (json.isNullOrBlank()) return null
            val obj = runCatching { JSONObject(json) }.getOrNull() ?: return null
            if (!obj.has("category") || !obj.has("title")) return null
            val cat = runCatching { AgentErrorCategory.valueOf(obj.optString("category")) }
                .getOrDefault(AgentErrorCategory.UNKNOWN)
            val retryAfter = if (obj.has("retryAfterSeconds") && !obj.isNull("retryAfterSeconds")) {
                obj.optLong("retryAfterSeconds").takeIf { it > 0L }
            } else null
            return FriendlyAgentError(
                category = cat,
                title = obj.optString("title"),
                message = obj.optString("message"),
                suggestion = obj.optString("suggestion"),
                canRetry = obj.optBoolean("canRetry", true),
                openSettingsHint = obj.optBoolean("openSettingsHint", false),
                technicalDetails = obj.optString("technicalDetails"),
                retryAfterSeconds = retryAfter,
                supportsProviderSwitch = obj.optBoolean(
                    "supportsProviderSwitch",
                    cat in setOf(
                        AgentErrorCategory.AUTH_FAILED,
                        AgentErrorCategory.RATE_LIMITED,
                        AgentErrorCategory.MODEL_UNAVAILABLE,
                        AgentErrorCategory.SERVER_ERROR
                    )
                ),
                autoResumeWhenOnline = obj.optBoolean(
                    "autoResumeWhenOnline",
                    cat == AgentErrorCategory.NETWORK_OFFLINE || cat == AgentErrorCategory.TIMEOUT
                ),
                checkpointTaskId = obj.optString("checkpointTaskId", "").takeIf { it.isNotBlank() },
                checkpointStepCount = obj.optInt("checkpointStepCount", 0)
            )
        }
    }
}

object AgentErrorMapper {

    private val RETRY_SECONDS_REGEX = Regex(
        """(?:retry[-_\s]*(?:after|in)?\s*[:=]?\s*(\d{1,4})\s*s?(?:ec(?:ond)?s?)?|(\d{1,4})\s*seconds?)""",
        RegexOption.IGNORE_CASE
    )

    fun extractRetryAfterSeconds(rawText: String): Long? {
        val m = RETRY_SECONDS_REGEX.find(rawText) ?: return null
        val numStr = m.groupValues.drop(1).firstOrNull { it.isNotBlank() } ?: return null
        return numStr.toLongOrNull()?.takeIf { it in 1L..3600L }
    }

    fun classifyStatusAndMessage(status: ConnectionStatus, rawMessage: String): AgentErrorCategory {
        val lower = rawMessage.lowercase()
        return when (status) {
            ConnectionStatus.AUTHENTICATION_FAILED,
            ConnectionStatus.NOT_CONFIGURED -> AgentErrorCategory.AUTH_FAILED
            ConnectionStatus.RATE_LIMITED -> AgentErrorCategory.RATE_LIMITED
            ConnectionStatus.MODEL_UNAVAILABLE -> AgentErrorCategory.MODEL_UNAVAILABLE
            ConnectionStatus.CAPABILITY_MISMATCH,
            ConnectionStatus.CONFIGURATION_ERROR -> AgentErrorCategory.PROTOCOL_OR_ROLE
            else -> classifyRawCategory(null, lower)
        }
    }

    private fun classifyRawCategory(throwable: Throwable?, lower: String): AgentErrorCategory {
        return when {
            throwable is UnknownHostException ||
                throwable is ConnectException ||
                throwable is SocketException ||
                throwable is SSLException ||
                "unable to resolve host" in lower ||
                "failed to connect" in lower ||
                "network is unreachable" in lower ||
                "network error" in lower ||
                "no internet" in lower ||
                "no address associated" in lower ||
                "connection reset" in lower ||
                "connection abort" in lower ||
                "broken pipe" in lower ||
                "stream was reset" in lower ||
                "unexpected end of stream" in lower ||
                "eof" in lower && "stream" in lower -> AgentErrorCategory.NETWORK_OFFLINE

            throwable is SocketTimeoutException ||
                throwable is InterruptedIOException ||
                "timed out" in lower ||
                "timeout" in lower ||
                "deadline" in lower -> AgentErrorCategory.TIMEOUT

            "missing api key" in lower ||
                "no api key" in lower ||
                ("api key" in lower && ("invalid" in lower || "missing" in lower || "expired" in lower)) ||
                "401" in lower ||
                "403" in lower ||
                "unauthorized" in lower ||
                "app check" in lower ||
                "authentication failed" in lower -> AgentErrorCategory.AUTH_FAILED

            "429" in lower ||
                "rate limit" in lower ||
                "rate_limit" in lower ||
                "too many requests" in lower ||
                "quota" in lower ||
                "insufficient_quota" in lower ||
                "credit balance" in lower ||
                "billing" in lower ||
                "resource exhausted" in lower -> AgentErrorCategory.RATE_LIMITED

            "not found" in lower ||
                "not supported for generatecontent" in lower ||
                "404" in lower ||
                ("model" in lower && ("unavailable" in lower || "deprecated" in lower)) -> AgentErrorCategory.MODEL_UNAVAILABLE

            ("role" in lower && "not supported" in lower) ||
                "400" in lower ||
                "422" in lower ||
                "invalid_argument" in lower ||
                "invalid request" in lower -> AgentErrorCategory.PROTOCOL_OR_ROLE

            "permission" in lower ||
                "manage_external_storage" in lower ||
                "all files access" in lower ||
                "eacces" in lower -> AgentErrorCategory.PERMISSION_DENIED

            "500" in lower ||
                "502" in lower ||
                "503" in lower ||
                "504" in lower ||
                "overloaded" in lower ||
                "high demand" in lower ||
                "unavailable" in lower -> AgentErrorCategory.SERVER_ERROR

            "tool" in lower -> AgentErrorCategory.TOOL_ERROR
            else -> AgentErrorCategory.UNKNOWN
        }
    }

    fun classifyThrowable(
        throwable: Throwable?,
        rawMessage: String? = throwable?.localizedMessage,
        strings: AppStrings,
        isRtl: Boolean,
        checkpointTaskId: String? = (throwable as? AgentFailureException)?.taskId,
        checkpointStepCount: Int = (throwable as? AgentFailureException)?.stepCount ?: 0
    ): FriendlyAgentError {
        val rawText = SecurityGuards.redactSecrets(
            listOfNotNull(rawMessage, throwable?.message, throwable?.cause?.message)
                .firstOrNull { it.isNotBlank() }
                ?: "Unknown error"
        ).take(800)
        val lower = rawText.lowercase()

        val failureEx = throwable as? AgentFailureException
        val category = failureEx?.category ?: classifyRawCategory(throwable, lower)
        val retryAfterSec = failureEx?.retryAfterSeconds ?: extractRetryAfterSeconds(rawText)

        val title = when (category) {
            AgentErrorCategory.NETWORK_OFFLINE -> strings.errorTitleNetwork
            AgentErrorCategory.TIMEOUT -> strings.errorTitleTimeout
            AgentErrorCategory.AUTH_FAILED -> strings.errorTitleAuth
            AgentErrorCategory.RATE_LIMITED -> strings.errorTitleQuota
            AgentErrorCategory.MODEL_UNAVAILABLE -> strings.errorTitleModel
            AgentErrorCategory.PROTOCOL_OR_ROLE -> strings.errorTitleProtocol
            AgentErrorCategory.PERMISSION_DENIED -> strings.errorTitlePermission
            AgentErrorCategory.SERVER_ERROR -> strings.errorTitleServer
            AgentErrorCategory.TOOL_ERROR,
            AgentErrorCategory.VALIDATION,
            AgentErrorCategory.UNKNOWN -> strings.errorTitleGeneric
        }

        val (message, suggestion) = buildLocalizedMessages(
            category = category,
            rawText = rawText,
            isRtl = isRtl,
            retryAfterSeconds = retryAfterSec,
            checkpointStepCount = checkpointStepCount
        )

        return FriendlyAgentError(
            category = category,
            title = title,
            message = message,
            suggestion = suggestion,
            canRetry = category in setOf(
                AgentErrorCategory.NETWORK_OFFLINE,
                AgentErrorCategory.TIMEOUT,
                AgentErrorCategory.RATE_LIMITED,
                AgentErrorCategory.SERVER_ERROR,
                AgentErrorCategory.UNKNOWN,
                AgentErrorCategory.MODEL_UNAVAILABLE,
                AgentErrorCategory.AUTH_FAILED
            ),
            openSettingsHint = category in setOf(
                AgentErrorCategory.AUTH_FAILED,
                AgentErrorCategory.RATE_LIMITED,
                AgentErrorCategory.MODEL_UNAVAILABLE,
                AgentErrorCategory.PERMISSION_DENIED,
                AgentErrorCategory.VALIDATION
            ),
            technicalDetails = rawText,
            retryAfterSeconds = retryAfterSec,
            supportsProviderSwitch = category in setOf(
                AgentErrorCategory.AUTH_FAILED,
                AgentErrorCategory.RATE_LIMITED,
                AgentErrorCategory.MODEL_UNAVAILABLE,
                AgentErrorCategory.SERVER_ERROR
            ),
            autoResumeWhenOnline = category == AgentErrorCategory.NETWORK_OFFLINE || category == AgentErrorCategory.TIMEOUT,
            checkpointTaskId = checkpointTaskId,
            checkpointStepCount = checkpointStepCount
        )
    }

    private fun buildLocalizedMessages(
        category: AgentErrorCategory,
        rawText: String,
        isRtl: Boolean,
        retryAfterSeconds: Long?,
        checkpointStepCount: Int
    ): Pair<String, String> {
        val stepNoteFa = if (checkpointStepCount > 0) " پیشرفت شما تا مرحله $checkpointStepCount ذخیره شده است." else ""
        val stepNoteEn = if (checkpointStepCount > 0) " Progress up to step $checkpointStepCount is saved." else ""
        val cooldownFa = retryAfterSeconds?.let { " زمان انتظار پیشنهادی سرور: ${it} ثانیه." } ?: ""
        val cooldownEn = retryAfterSeconds?.let { " Server suggested waiting ${it}s." } ?: ""
        val lower = rawText.lowercase()
        val isTokenExhaustion = "max_tokens" in lower || "maxoutputtokens" in lower || "output token" in lower || "finish_reason=length" in lower

        return if (isRtl) {
            when (category) {
                AgentErrorCategory.NETWORK_OFFLINE ->
                    "ارتباط اینترنت قطع شد یا سرور در دسترس نبود.$stepNoteFa" to
                        "به محض وصل شدن مجدد اینترنت، کار می‌تواند از همین مرحله ادامه پیدا کند."
                AgentErrorCategory.TIMEOUT ->
                    "پاسخ‌دهی سرور بیش از حد طول کشید و درخواست منقضی شد.$stepNoteFa" to
                        "می‌توانید از همین مرحله ادامه دهید یا از یک مدل سریع‌تر استفاده کنید."
                AgentErrorCategory.AUTH_FAILED ->
                    "کلید API یا احراز هویت توسط سرویس‌دهنده پذیرفته نشد.$stepNoteFa" to
                        "کلید یا ارائه‌دهنده/مدل را تغییر دهید و بدون از دست رفتن مراحل، ادامه دهید."
                AgentErrorCategory.RATE_LIMITED ->
                    "سهمیه یا سقف مجاز درخواست‌ها (Quota / 429) پر شده است.$cooldownFa$stepNoteFa" to
                        "مدل یا کلید دیگری انتخاب کنید یا پس از پر شدن سهمیه، ادامه از همین مرحله را بزنید."
                AgentErrorCategory.MODEL_UNAVAILABLE ->
                    "مدل انتخاب‌شده در حال حاضر در دسترس نیست یا پشتیبانی نمی‌شود.$stepNoteFa" to
                        "یک مدل فعال دیگر انتخاب کنید و کار را از همین مرحله ادامه دهید."
                AgentErrorCategory.PROTOCOL_OR_ROLE ->
                    "ساختار پیام ارسالی با استاندارد این مدل هم‌خوانی نداشت." to
                        "مدل را بررسی کنید یا دوباره تلاش کنید تا زمینه همگام‌سازی شود."
                AgentErrorCategory.PERMISSION_DENIED ->
                    "دسترسی لازم برای انجام این عملیات صادر نشده است." to
                        "در تنظیمات یا نوار پایین کادر، مجوز دسترسی مورد نیاز را فعال کنید."
                AgentErrorCategory.SERVER_ERROR ->
                    "سرویس هوش مصنوعی با خطای موقت سمت سرور مواجه شده است.$stepNoteFa" to
                        "چند ثانیه بعد دوباره تلاش کنید یا به مدل پشتیبان سوئیچ کنید."
                AgentErrorCategory.TOOL_ERROR ->
                    "اجرای یکی از ابزارهای درخواستی با خطا مواجه شد." to
                        "ورودی‌ها و مجوزهای ابزار را بررسی کرده و دوباره تلاش کنید."
                AgentErrorCategory.VALIDATION ->
                    if (isTokenExhaustion) {
                        "سقف توکن خروجی مدل پیش از نوشتن پاسخ نهایی (معمولاً به دلیل تفکر طولانی یا کدنویسی سنگین) پر شد.$stepNoteFa" to
                            "به تنظیمات > توکن و Context بروید، «حداکثر توکن خروجی» را به ۱۶۳۸۴ یا ۳۲۷۶۸ افزایش دهید و ذخیره کنید، سپس کار را ادامه دهید."
                    } else {
                        rawText.take(260) to "در تنظیمات مقدار توکن خروجی یا مراحل مجاز را بررسی و افزایش دهید."
                    }
                AgentErrorCategory.UNKNOWN ->
                    rawText.take(220) to "در صورت تکرار خطا، جزئیات فنی را بررسی یا مدل را تغییر دهید."
            }
        } else {
            when (category) {
                AgentErrorCategory.NETWORK_OFFLINE ->
                    "Internet connection dropped or server unreachable.$stepNoteEn" to
                        "Once your connection returns, the task can resume cleanly from this exact step."
                AgentErrorCategory.TIMEOUT ->
                    "The request timed out before completion.$stepNoteEn" to
                        "Resume from checkpoint or switch to a faster model."
                AgentErrorCategory.AUTH_FAILED ->
                    "Authentication failed or the API key was rejected.$stepNoteEn" to
                        "Update your API key or switch provider/model and resume from this checkpoint."
                AgentErrorCategory.RATE_LIMITED ->
                    "Provider rate limit or quota exceeded (HTTP 429).$cooldownEn$stepNoteEn" to
                        "Switch model/key right now or tap Resume once quota refreshes."
                AgentErrorCategory.MODEL_UNAVAILABLE ->
                    "The selected model is unavailable or unsupported.$stepNoteEn" to
                        "Pick an active model and resume right from this checkpoint."
                AgentErrorCategory.PROTOCOL_OR_ROLE ->
                    "The request structure was rejected by the model endpoint." to
                        "Retry or switch models to synchronize the conversation payload."
                AgentErrorCategory.PERMISSION_DENIED ->
                    "Required device permission is missing for this action." to
                        "Grant the needed permission from Settings."
                AgentErrorCategory.SERVER_ERROR ->
                    "The AI service returned a temporary server error.$stepNoteEn" to
                        "Retry shortly or switch to a fallback model."
                AgentErrorCategory.TOOL_ERROR ->
                    "A requested tool encountered an execution error." to
                        "Review tool permissions/arguments and try again."
                AgentErrorCategory.VALIDATION ->
                    if (isTokenExhaustion) {
                        "The model ran out of Max Output Tokens before producing a visible response (common with reasoning models or large coding tasks).$stepNoteEn" to
                            "Open Settings > Token & Context, raise Max Output Tokens to 16384–32768 and save, then resume."
                    } else {
                        rawText.take(260) to "Check token or step settings and try again."
                    }
                AgentErrorCategory.UNKNOWN ->
                    rawText.take(220) to "Inspect technical details or try switching models."
            }
        }
    }
}
