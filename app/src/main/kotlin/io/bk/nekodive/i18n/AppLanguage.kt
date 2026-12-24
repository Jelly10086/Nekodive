// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.i18n

import android.content.Context
import io.bk.nekodive.R
import kotlinx.serialization.Serializable
import java.util.Locale

@Serializable
enum class AppLanguage(val languageTag: String?) {
    SYSTEM(null),
    ENGLISH("en"),
    SIMPLIFIED_CHINESE("zh-CN"),
    ;

    /** Native self-name for explicit languages, or null for [SYSTEM] which is localized. */
    val nativeLabel: String?
        get() = when (this) {
            SYSTEM -> null
            ENGLISH -> "English"
            SIMPLIFIED_CHINESE -> "中文 (简体中文)"
        }

    fun toLocale(): Locale? = languageTag?.let(Locale::forLanguageTag)

    fun displayLabel(context: Context): String =
        nativeLabel ?: AppLocaleManager.string(context, R.string.language_follow_system)

    companion object {
        fun fromLocale(locale: Locale?): AppLanguage {
            if (locale == null) return SYSTEM
            return when (locale.language.lowercase(Locale.ROOT)) {
                "zh" -> SIMPLIFIED_CHINESE
                "en" -> ENGLISH
                else -> SYSTEM
            }
        }

        fun fromLanguageTag(tag: String?): AppLanguage {
            val normalized = tag?.trim().orEmpty()
            if (normalized.isEmpty()) return SYSTEM
            return fromLocale(Locale.forLanguageTag(normalized))
        }
    }
}
