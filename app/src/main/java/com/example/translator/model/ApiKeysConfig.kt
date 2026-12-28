package com.example.translator.model

import com.example.translator.BuildConfig

data class ApiKeysConfig(
    val geminiApiKey: String = "",
    val googleCloudTtsKey: String = "",
    val googleCloudProject: String = "",
    val groqApiKey: String = "",
    val cartesiaApiKey: String = "",
) {
    fun trimmed(): ApiKeysConfig = copy(
        geminiApiKey = sanitizeCredential(geminiApiKey),
        googleCloudTtsKey = sanitizeCredential(googleCloudTtsKey),
        googleCloudProject = sanitizeCredential(googleCloudProject),
        groqApiKey = sanitizeCredential(groqApiKey),
        cartesiaApiKey = sanitizeCredential(cartesiaApiKey),
    )

    fun validationError(): String? {
        val fields = listOf(
            "Vertex AI API Key" to geminiApiKey,
            "Cloud TTS API Key" to googleCloudTtsKey,
            "Google Cloud Project Number" to googleCloudProject,
            "Groq API Key" to groqApiKey,
            "Cartesia API Key" to cartesiaApiKey,
        )
        for ((label, raw) in fields) {
            val cleaned = sanitizeCredential(raw)
            if (cleaned.isNotEmpty() && !isValidHeaderToken(cleaned)) {
                return "$label contains unsupported characters or spaces."
            }
        }
        return null
    }

    val hasGoogleCascade: Boolean
        get() = geminiApiKey.isNotBlank()

    val hasGeminiLive: Boolean
        get() = geminiApiKey.isNotBlank() && googleCloudProject.isNotBlank()

    val hasGroqCascade: Boolean
        get() = groqApiKey.isNotBlank() && cartesiaApiKey.isNotBlank()

    val hasAnyBackend: Boolean
        get() = hasGoogleCascade || hasGeminiLive || hasGroqCascade

    companion object {
        fun sanitizeCredential(value: String): String =
            value.replace("\r", "").replace("\n", "").trim()

        fun isValidHeaderToken(value: String): Boolean =
            value.isNotEmpty() && value.all { ch -> ch.code in 0x21..0x7E }

        fun fromBuildConfig(): ApiKeysConfig = ApiKeysConfig(
            geminiApiKey = BuildConfig.GEMINI_API_KEY,
            googleCloudTtsKey = BuildConfig.GOOGLE_CLOUD_TTS_KEY,
            googleCloudProject = BuildConfig.GOOGLE_CLOUD_PROJECT,
            groqApiKey = BuildConfig.GROQ_API_KEY,
            cartesiaApiKey = BuildConfig.CARTESIA_API_KEY,
        ).trimmed()

        fun resolve(
            saved: ApiKeysConfig,
            fallback: ApiKeysConfig,
        ): ApiKeysConfig {
            val cleanSaved = saved.trimmed()
            val cleanFallback = fallback.trimmed()
            return ApiKeysConfig(
                geminiApiKey = cleanSaved.geminiApiKey.ifBlank { cleanFallback.geminiApiKey },
                googleCloudTtsKey = cleanSaved.googleCloudTtsKey.ifBlank { cleanFallback.googleCloudTtsKey },
                googleCloudProject = cleanSaved.googleCloudProject.ifBlank { cleanFallback.googleCloudProject },
                groqApiKey = cleanSaved.groqApiKey.ifBlank { cleanFallback.groqApiKey },
                cartesiaApiKey = cleanSaved.cartesiaApiKey.ifBlank { cleanFallback.cartesiaApiKey },
            )
        }
    }
}
