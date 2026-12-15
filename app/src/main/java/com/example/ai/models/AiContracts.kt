package com.example.ai.models

import org.json.JSONObject

enum class ProviderType(
    val displayName: String,
    val defaultBaseUrl: String,
    val requiresApiKey: Boolean,
    val defaultModels: List<String>
) {
    GEMINI_KEY(
        displayName = "Google Gemini",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
        requiresApiKey = true,
        defaultModels = listOf("gemini-2.5-flash", "gemini-2.5-pro", "gemini-2.5-flash-lite", "gemini-2.0-flash")
    ),
    OPENAI(
        displayName = "OpenAI",
        defaultBaseUrl = "https://api.openai.com/v1",
        requiresApiKey = true,
        defaultModels = listOf("gpt-4.1", "gpt-4.1-mini", "gpt-4o", "o4-mini")
    ),
    ANTHROPIC(
        displayName = "Anthropic Claude",
        defaultBaseUrl = "https://api.anthropic.com/v1",
        requiresApiKey = true,
        defaultModels = listOf("claude-sonnet-4-20250514", "claude-3-7-sonnet-20250219", "claude-3-5-haiku-20241022")
    ),
    MISTRAL(
        displayName = "Mistral AI",
        defaultBaseUrl = "https://api.mistral.ai/v1",
        requiresApiKey = true,
        defaultModels = listOf("mistral-large-latest", "mistral-small-latest", "codestral-latest")
    ),
    GROQ(
        displayName = "Groq",
        defaultBaseUrl = "https://api.groq.com/openai/v1",
        requiresApiKey = true,
        defaultModels = listOf("llama-3.3-70b-versatile", "llama-3.1-8b-instant", "mixtral-8x7b-32768")
    ),
    OPENROUTER(
        displayName = "OpenRouter",
        defaultBaseUrl = "https://openrouter.ai/api/v1",
        requiresApiKey = true,
        defaultModels = listOf("openai/gpt-4o-mini", "anthropic/claude-3.5-sonnet", "mistralai/mistral-large-latest", "meta-llama/llama-3.3-70b-instruct")
    ),
    OPENAI_COMPATIBLE(
        displayName = "Custom OpenAI-Compatible",
        defaultBaseUrl = "https://api.example.com/v1",
        requiresApiKey = true,
        defaultModels = listOf("default-model")
    ),
    CUSTOM(
        displayName = "Custom",
        defaultBaseUrl = "",
        requiresApiKey = false,
        defaultModels = listOf("custom-model")
    )
}

enum class CustomApiProtocol(
    val prefix: String,
    val displayName: String,
    val defaultEndpointPath: String
) {
    OPENAI("openai:", "OpenAI-Compatible", "chat/completions"),
    GEMINI("gemini:", "Gemini-Compatible", "models/{model}:streamGenerateContent"),
    ANTHROPIC("anthropic:", "Anthropic-Compatible", "messages");

    companion object {
        fun fromEndpointPath(rawPath: String?): CustomApiProtocol {
            val trimmed = rawPath?.trim().orEmpty()
            return when {
                trimmed.startsWith(GEMINI.prefix, ignoreCase = true) -> GEMINI
                trimmed.startsWith(ANTHROPIC.prefix, ignoreCase = true) -> ANTHROPIC
                else -> OPENAI
            }
        }

        fun stripPrefix(rawPath: String?): String {
            val trimmed = rawPath?.trim().orEmpty()
            entries.forEach { proto ->
                if (trimmed.startsWith(proto.prefix, ignoreCase = true)) {
                    return trimmed.substring(proto.prefix.length).trim()
                }
            }
            return trimmed
        }

        fun encode(protocol: CustomApiProtocol, endpointPath: String): String {
            val clean = stripPrefix(endpointPath).ifBlank { protocol.defaultEndpointPath }
            return when (protocol) {
                OPENAI -> clean
                GEMINI -> "${GEMINI.prefix}$clean"
                ANTHROPIC -> "${ANTHROPIC.prefix}$clean"
            }
        }
    }
}

enum class ConnectionStatus {
    NOT_CONFIGURED,
    CONFIGURED,
    CONNECTION_UNKNOWN,
    CONNECTION_OK,
    AUTHENTICATION_FAILED,
    RATE_LIMITED,
    PROVIDER_UNAVAILABLE,
    MODEL_UNAVAILABLE,
    CAPABILITY_MISMATCH,
    CONFIGURATION_ERROR
}

enum class CapabilitySupport { SUPPORTED, UNSUPPORTED, UNKNOWN }
enum class CapabilityConfidence { VERIFIED, DOCUMENTED, INFERRED, UNKNOWN }

data class ModelCapabilities(
    val providerType: ProviderType,
    val modelId: String,
    val displayName: String,
    val modelVersion: String = "latest",
    val contextWindow: Int,
    val maxOutputTokens: Int,
    val minInputTokens: Int = 512,
    val minOutputTokens: Int = 256,
    val supportsStreaming: CapabilitySupport = CapabilitySupport.SUPPORTED,
    val supportsToolCalling: CapabilitySupport = CapabilitySupport.SUPPORTED,
    val supportsParallelToolCalls: CapabilitySupport = CapabilitySupport.UNKNOWN,
    val supportsVision: CapabilitySupport = CapabilitySupport.UNKNOWN,
    val supportsAudioInput: CapabilitySupport = CapabilitySupport.UNSUPPORTED,
    val supportsAudioOutput: CapabilitySupport = CapabilitySupport.UNSUPPORTED,
    val supportsStructuredOutput: CapabilitySupport = CapabilitySupport.UNKNOWN,
    val supportsSystemInstructions: CapabilitySupport = CapabilitySupport.SUPPORTED,
    val supportsGoogleSearchGrounding: Boolean = false,
    val supportedParameters: Set<String> = setOf("temperature", "max_tokens"),
    val unsupportedParameters: Set<String> = emptySet(),
    val inputPricePerMillionUsd: Double? = null,
    val outputPricePerMillionUsd: Double? = null,
    val capabilityConfidence: CapabilityConfidence = CapabilityConfidence.DOCUMENTED,
    val sourceOfCapabilityData: String = "Built-in Registry"
)

sealed class TokenValidationResult {
    data class Valid(val maxInput: Int, val maxOutput: Int) : TokenValidationResult()
    data class Invalid(
        val reason: String,
        val minInput: Int,
        val maxInput: Int,
        val minOutput: Int,
        val maxOutput: Int
    ) : TokenValidationResult()
}

object TokenPolicyEngine {
    fun validateLimits(
        requestedInput: Int,
        requestedOutput: Int,
        capabilities: ModelCapabilities
    ): TokenValidationResult {
        val minIn = maxOf(512, capabilities.minInputTokens)
        val maxIn = capabilities.contextWindow
        val minOut = maxOf(128, capabilities.minOutputTokens)
        val maxOut = capabilities.maxOutputTokens

        if (requestedInput < minIn || requestedInput > maxIn) {
            return TokenValidationResult.Invalid(
                reason = "Input token limit ($requestedInput) must be between $minIn and $maxIn for ${capabilities.displayName}.",
                minInput = minIn,
                maxInput = maxIn,
                minOutput = minOut,
                maxOutput = maxOut
            )
        }
        if (requestedOutput < minOut || requestedOutput > maxOut) {
            return TokenValidationResult.Invalid(
                reason = "Output token limit ($requestedOutput) must be between $minOut and $maxOut for ${capabilities.displayName}.",
                minInput = minIn,
                maxInput = maxIn,
                minOutput = minOut,
                maxOutput = maxOut
            )
        }
        if (requestedInput + requestedOutput > capabilities.contextWindow + capabilities.maxOutputTokens &&
            requestedInput > capabilities.contextWindow
        ) {
            return TokenValidationResult.Invalid(
                reason = "Combined token budget exceeds model context window (${capabilities.contextWindow}).",
                minInput = minIn,
                maxInput = maxIn,
                minOutput = minOut,
                maxOutput = maxOut
            )
        }
        return TokenValidationResult.Valid(requestedInput, requestedOutput)
    }

    fun estimateTokens(text: String): Int {
        if (text.isBlank()) return 0
        var nonAsciiCount = 0
        for (ch in text) {
            if (ch.code > 127) nonAsciiCount++
        }
        val asciiCount = text.length - nonAsciiCount
        return ((asciiCount / 4.0) + (nonAsciiCount / 1.8)).toInt().coerceAtLeast(1)
    }
}

data class UnifiedToolSchema(
    val toolId: String,
    val description: String,
    val parametersJsonSchema: JSONObject
)

data class UnifiedToolCall(
    val callId: String,
    val toolId: String,
    val argumentsJson: String,
    val providerCallId: String? = null,
    val isThought: Boolean = false,
    val thoughtSignature: String? = null
)

data class UnifiedMessage(
    val role: String, // "system", "user", "assistant", "tool"
    val content: String,
    val toolCalls: List<UnifiedToolCall> = emptyList(),
    val toolCallId: String? = null,
    val providerCallId: String? = null,
    val toolName: String? = null,
    val imageBytesList: List<ByteArray> = emptyList()
)

data class CitationItem(
    val title: String,
    val url: String,
    val domain: String,
    val snippet: String = "",
    val retrievedAt: Long = System.currentTimeMillis(),
    val isSnippetOnly: Boolean = false
)

data class UnifiedAiRequest(
    val connectionId: String,
    val providerType: ProviderType,
    val modelId: String,
    val systemInstruction: String,
    val messages: List<UnifiedMessage>,
    val tools: List<UnifiedToolSchema> = emptyList(),
    val maxOutputTokens: Int = 8_192,
    val temperature: Float = 0.3f,
    val enableGoogleSearchGrounding: Boolean = false
)

sealed class UnifiedStreamEvent {
    data class TextDelta(val delta: String) : UnifiedStreamEvent()
    data class ReasoningDelta(val delta: String) : UnifiedStreamEvent()
    data class ToolCallRequested(val toolCall: UnifiedToolCall) : UnifiedStreamEvent()
    data class GroundingCitations(val citations: List<CitationItem>) : UnifiedStreamEvent()
    data class UsageReported(
        val inputTokens: Int,
        val outputTokens: Int,
        val cachedTokens: Int = 0,
        val totalTokens: Int,
        val isEstimated: Boolean
    ) : UnifiedStreamEvent()
    data class Completed(val finishReason: String = "stop") : UnifiedStreamEvent()
    data class Failed(
        val message: String,
        val status: ConnectionStatus = ConnectionStatus.PROVIDER_UNAVAILABLE,
        val isRetryable: Boolean = false,
        val retryAfterSeconds: Long? = null
    ) : UnifiedStreamEvent()
}
