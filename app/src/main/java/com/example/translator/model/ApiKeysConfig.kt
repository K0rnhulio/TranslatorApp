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
        geminiApiKey = geminiApiKey.trim(),
        googleCloudTtsKey = googleCloudTtsKey.trim(),
        googleCloudProject = googleCloudProject.trim(),
        groqApiKey = groqApiKey.trim(),
        cartesiaApiKey = cartesiaApiKey.trim(),
    )

    val hasGoogleCascade: Boolean
        get() = geminiApiKey.isNotBlank()

    val hasGeminiLive: Boolean
        get() = geminiApiKey.isNotBlank() && googleCloudProject.isNotBlank()

    val hasGroqCascade: Boolean
        get() = groqApiKey.isNotBlank() && cartesiaApiKey.isNotBlank()

    val hasAnyBackend: Boolean
        get() = hasGoogleCascade || hasGeminiLive || hasGroqCascade

    companion object {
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
