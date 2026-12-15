package com.example.localization

import android.os.LocaleList
import java.util.Locale

enum class AppLanguage(
    val code: String,
    val nativeLabel: String,
    val isRtl: Boolean
) {
    SYSTEM_DEFAULT("system", "System Default", false),
    ENGLISH("en", "English", false),
    PERSIAN("fa", "فارسی", true),
    ARABIC("ar", "العربية", true),
    CHINESE_SIMPLIFIED("zh", "简体中文", false),
    HINDI("hi", "हिन्दी", false),
    SPANISH("es", "Español", false),
    FRENCH("fr", "Français", false),
    PORTUGUESE("pt", "Português", false);

    companion object {
        val selectableLanguages: List<AppLanguage> = entries.toList()

        fun fromCode(code: String?): AppLanguage =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: SYSTEM_DEFAULT

        fun detectDeviceLanguage(): AppLanguage {
            val deviceLocale = LocaleList.getDefault().takeIf { !it.isEmpty }?.get(0)
                ?: Locale.getDefault()
            return when (deviceLocale.language.lowercase(Locale.ROOT)) {
                "fa" -> PERSIAN
                "ar" -> ARABIC
                "zh" -> CHINESE_SIMPLIFIED
                "hi" -> HINDI
                "es" -> SPANISH
                "fr" -> FRENCH
                "pt" -> PORTUGUESE
                "en" -> ENGLISH
                else -> ENGLISH
            }
        }

        fun resolveEffective(selected: AppLanguage): AppLanguage =
            if (selected == SYSTEM_DEFAULT) detectDeviceLanguage() else selected
    }
}
