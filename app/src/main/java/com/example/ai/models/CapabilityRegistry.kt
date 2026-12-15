package com.example.ai.models

object CapabilityRegistry {

    private val builtInModels: List<ModelCapabilities> = listOf(
        // Google Gemini (User API Key)
        ModelCapabilities(
            providerType = ProviderType.GEMINI_KEY,
            modelId = "gemini-2.5-flash",
            displayName = "Gemini 2.5 Flash",
            contextWindow = 1_048_576,
            maxOutputTokens = 65_536,
            minInputTokens = 512,
            minOutputTokens = 256,
            supportsStreaming = CapabilitySupport.SUPPORTED,
            supportsToolCalling = CapabilitySupport.SUPPORTED,
            supportsParallelToolCalls = CapabilitySupport.SUPPORTED,
            supportsVision = CapabilitySupport.SUPPORTED,
            supportsAudioInput = CapabilitySupport.SUPPORTED,
            supportsStructuredOutput = CapabilitySupport.SUPPORTED,
            supportsGoogleSearchGrounding = true,
            capabilityConfidence = CapabilityConfidence.VERIFIED
        ),
        ModelCapabilities(
            providerType = ProviderType.GEMINI_KEY,
            modelId = "gemini-2.5-pro",
            displayName = "Gemini 2.5 Pro",
            contextWindow = 1_048_576,
            maxOutputTokens = 65_536,
            minInputTokens = 512,
            minOutputTokens = 256,
            supportsStreaming = CapabilitySupport.SUPPORTED,
            supportsToolCalling = CapabilitySupport.SUPPORTED,
            supportsParallelToolCalls = CapabilitySupport.SUPPORTED,
            supportsVision = CapabilitySupport.SUPPORTED,
            supportsAudioInput = CapabilitySupport.SUPPORTED,
            supportsStructuredOutput = CapabilitySupport.SUPPORTED,
            supportsGoogleSearchGrounding = true,
            capabilityConfidence = CapabilityConfidence.VERIFIED
        ),
        ModelCapabilities(
            providerType = ProviderType.GEMINI_KEY,
            modelId = "gemini-2.5-flash-lite",
            displayName = "Gemini 2.5 Flash-Lite",
            contextWindow = 1_048_576,
            maxOutputTokens = 65_536,
            minInputTokens = 512,
            minOutputTokens = 256,
            supportsStreaming = CapabilitySupport.SUPPORTED,
            supportsToolCalling = CapabilitySupport.SUPPORTED,
            supportsParallelToolCalls = CapabilitySupport.SUPPORTED,
            supportsVision = CapabilitySupport.SUPPORTED,
            supportsStructuredOutput = CapabilitySupport.SUPPORTED,
            supportsGoogleSearchGrounding = true,
            capabilityConfidence = CapabilityConfidence.VERIFIED
        ),
        ModelCapabilities(
            providerType = ProviderType.GEMINI_KEY,
            modelId = "gemini-2.0-flash",
            displayName = "Gemini 2.0 Flash",
            contextWindow = 1_048_576,
            maxOutputTokens = 8_192,
            minInputTokens = 512,
            minOutputTokens = 256,
            supportsStreaming = CapabilitySupport.SUPPORTED,
            supportsToolCalling = CapabilitySupport.SUPPORTED,
            supportsParallelToolCalls = CapabilitySupport.SUPPORTED,
            supportsVision = CapabilitySupport.SUPPORTED,
            supportsStructuredOutput = CapabilitySupport.SUPPORTED,
            supportsGoogleSearchGrounding = true,
            capabilityConfidence = CapabilityConfidence.DOCUMENTED
        ),
        // OpenAI
        ModelCapabilities(
            providerType = ProviderType.OPENAI,
            modelId = "gpt-4.1",
            displayName = "GPT-4.1",
            contextWindow = 1_047_576,
            maxOutputTokens = 32_768,
            minInputTokens = 512,
            minOutputTokens = 256,
            supportsStreaming = CapabilitySupport.SUPPORTED,
            supportsToolCalling = CapabilitySupport.SUPPORTED,
            supportsParallelToolCalls = CapabilitySupport.SUPPORTED,
            supportsVision = CapabilitySupport.SUPPORTED,
            supportsStructuredOutput = CapabilitySupport.SUPPORTED,
            inputPricePerMillionUsd = 2.0,
            outputPricePerMillionUsd = 8.0,
            capabilityConfidence = CapabilityConfidence.DOCUMENTED
        ),
        ModelCapabilities(
            providerType = ProviderType.OPENAI,
            modelId = "gpt-4.1-mini",
            displayName = "GPT-4.1 Mini",
            contextWindow = 1_047_576,
            maxOutputTokens = 32_768,
            minInputTokens = 512,
            minOutputTokens = 256,
            supportsStreaming = CapabilitySupport.SUPPORTED,
            supportsToolCalling = CapabilitySupport.SUPPORTED,
            supportsParallelToolCalls = CapabilitySupport.SUPPORTED,
            supportsVision = CapabilitySupport.SUPPORTED,
            inputPricePerMillionUsd = 0.4,
            outputPricePerMillionUsd = 1.6,
            capabilityConfidence = CapabilityConfidence.DOCUMENTED
        ),
        ModelCapabilities(
            providerType = ProviderType.OPENAI,
            modelId = "gpt-4o",
            displayName = "GPT-4o",
            contextWindow = 128_000,
            maxOutputTokens = 16_384,
            minInputTokens = 512,
            minOutputTokens = 256,
            supportsStreaming = CapabilitySupport.SUPPORTED,
            supportsToolCalling = CapabilitySupport.SUPPORTED,
            supportsParallelToolCalls = CapabilitySupport.SUPPORTED,
            supportsVision = CapabilitySupport.SUPPORTED,
            inputPricePerMillionUsd = 2.5,
            outputPricePerMillionUsd = 10.0,
            capabilityConfidence = CapabilityConfidence.DOCUMENTED
        ),
        ModelCapabilities(
            providerType = ProviderType.OPENAI,
            modelId = "o4-mini",
            displayName = "o4-mini",
            contextWindow = 200_000,
            maxOutputTokens = 100_000,
            minInputTokens = 512,
            minOutputTokens = 512,
            supportsStreaming = CapabilitySupport.SUPPORTED,
            supportsToolCalling = CapabilitySupport.SUPPORTED,
            supportsVision = CapabilitySupport.SUPPORTED,
            unsupportedParameters = setOf("temperature"),
            capabilityConfidence = CapabilityConfidence.DOCUMENTED
        ),
        // Anthropic
        ModelCapabilities(
            providerType = ProviderType.ANTHROPIC,
            modelId = "claude-sonnet-4-20250514",
            displayName = "Claude Sonnet 4",
            contextWindow = 200_000,
            maxOutputTokens = 16_384,
            minInputTokens = 512,
            minOutputTokens = 256,
            supportsStreaming = CapabilitySupport.SUPPORTED,
            supportsToolCalling = CapabilitySupport.SUPPORTED,
            supportsParallelToolCalls = CapabilitySupport.SUPPORTED,
            supportsVision = CapabilitySupport.SUPPORTED,
            inputPricePerMillionUsd = 3.0,
            outputPricePerMillionUsd = 15.0,
            capabilityConfidence = CapabilityConfidence.DOCUMENTED
        ),
        ModelCapabilities(
            providerType = ProviderType.ANTHROPIC,
            modelId = "claude-3-5-haiku-20241022",
            displayName = "Claude 3.5 Haiku",
            contextWindow = 200_000,
            maxOutputTokens = 8_192,
            minInputTokens = 512,
            minOutputTokens = 256,
            supportsStreaming = CapabilitySupport.SUPPORTED,
            supportsToolCalling = CapabilitySupport.SUPPORTED,
            supportsVision = CapabilitySupport.SUPPORTED,
            inputPricePerMillionUsd = 0.8,
            outputPricePerMillionUsd = 4.0,
            capabilityConfidence = CapabilityConfidence.DOCUMENTED
        ),
        // Mistral
        ModelCapabilities(
            providerType = ProviderType.MISTRAL,
            modelId = "mistral-large-latest",
            displayName = "Mistral Large",
            contextWindow = 128_000,
            maxOutputTokens = 8_192,
            minInputTokens = 512,
            minOutputTokens = 256,
            supportsStreaming = CapabilitySupport.SUPPORTED,
            supportsToolCalling = CapabilitySupport.SUPPORTED,
            supportsParallelToolCalls = CapabilitySupport.SUPPORTED,
            inputPricePerMillionUsd = 2.0,
            outputPricePerMillionUsd = 6.0,
            capabilityConfidence = CapabilityConfidence.DOCUMENTED
        ),
        ModelCapabilities(
            providerType = ProviderType.MISTRAL,
            modelId = "mistral-small-latest",
            displayName = "Mistral Small",
            contextWindow = 32_768,
            maxOutputTokens = 8_192,
            minInputTokens = 512,
            minOutputTokens = 256,
            supportsStreaming = CapabilitySupport.SUPPORTED,
            supportsToolCalling = CapabilitySupport.SUPPORTED,
            capabilityConfidence = CapabilityConfidence.DOCUMENTED
        ),
        // Groq
        ModelCapabilities(
            providerType = ProviderType.GROQ,
            modelId = "llama-3.3-70b-versatile",
            displayName = "Llama 3.3 70B (Groq)",
            contextWindow = 128_000,
            maxOutputTokens = 32_768,
            minInputTokens = 512,
            minOutputTokens = 256,
            supportsStreaming = CapabilitySupport.SUPPORTED,
            supportsToolCalling = CapabilitySupport.SUPPORTED,
            capabilityConfidence = CapabilityConfidence.DOCUMENTED
        ),
        ModelCapabilities(
            providerType = ProviderType.GROQ,
            modelId = "llama-3.1-8b-instant",
            displayName = "Llama 3.1 8B Instant (Groq)",
            contextWindow = 128_000,
            maxOutputTokens = 8_192,
            minInputTokens = 512,
            minOutputTokens = 256,
            supportsStreaming = CapabilitySupport.SUPPORTED,
            supportsToolCalling = CapabilitySupport.SUPPORTED,
            capabilityConfidence = CapabilityConfidence.DOCUMENTED
        )
    )

    fun normalizeModelId(providerType: ProviderType, requestedModelId: String): String {
        val raw = requestedModelId.trim()
        if (providerType == ProviderType.GEMINI_KEY) {
            val lower = raw.lowercase()
            if (lower in setOf("gemini-2.5-flash", "gemini-2.5-pro", "gemini-2.5-flash-lite", "gemini-2.0-flash")) {
                return lower
            }
            val legacyOrInvalid = raw.isBlank() ||
                "gemeni" in lower ||
                "gemini-1." in lower ||
                "gemini-4-hydrogen" == lower ||
                "gemini-4-argon" == lower ||
                "gemini-3.5-flash-lite" == lower ||
                "gemini-3.8-flash" == lower ||
                "gemini-pro" == lower
            if (legacyOrInvalid) {
                return when {
                    "lite" in lower -> "gemini-2.5-flash-lite"
                    "argon" in lower || "pro" in lower -> "gemini-2.5-pro"
                    else -> "gemini-2.5-flash"
                }
            }
            return raw
        }
        return raw.ifBlank { providerType.defaultModels.first() }
    }

    fun resolve(providerType: ProviderType, modelId: String): ModelCapabilities {
        val effectiveModelId = normalizeModelId(providerType, modelId)
        val exact = builtInModels.firstOrNull {
            it.providerType == providerType && it.modelId.equals(effectiveModelId, ignoreCase = true)
        }
        if (exact != null) return exact

        // Unknown / OpenRouter / Custom models must explicitly mark uncertain capabilities as UNKNOWN
        val dynamicContext = when (providerType) {
            ProviderType.OPENROUTER,
            ProviderType.CUSTOM,
            ProviderType.OPENAI_COMPATIBLE,
            ProviderType.GEMINI_KEY,
            ProviderType.OPENAI,
            ProviderType.ANTHROPIC,
            ProviderType.GROQ -> 128_000
            ProviderType.MISTRAL -> 65_536
        }
        val dynamicMaxOut = when (providerType) {
            ProviderType.CUSTOM,
            ProviderType.OPENAI_COMPATIBLE,
            ProviderType.OPENROUTER,
            ProviderType.GEMINI_KEY,
            ProviderType.OPENAI,
            ProviderType.ANTHROPIC,
            ProviderType.GROQ -> 32_768
            ProviderType.MISTRAL -> 16_384
        }
        return ModelCapabilities(
            providerType = providerType,
            modelId = effectiveModelId,
            displayName = effectiveModelId,
            contextWindow = dynamicContext,
            maxOutputTokens = dynamicMaxOut,
            minInputTokens = 512,
            minOutputTokens = 128,
            supportsStreaming = CapabilitySupport.SUPPORTED,
            supportsToolCalling = if (providerType == ProviderType.OPENAI_COMPATIBLE || providerType == ProviderType.CUSTOM) {
                CapabilitySupport.UNKNOWN
            } else {
                CapabilitySupport.SUPPORTED
            },
            supportsParallelToolCalls = CapabilitySupport.UNKNOWN,
            supportsVision = CapabilitySupport.UNKNOWN,
            supportsStructuredOutput = CapabilitySupport.UNKNOWN,
            capabilityConfidence = CapabilityConfidence.UNKNOWN,
            sourceOfCapabilityData = "Dynamic / Custom Fallback"
        )
    }
}
