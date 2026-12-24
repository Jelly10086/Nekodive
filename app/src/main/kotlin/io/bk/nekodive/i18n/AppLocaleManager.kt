// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.i18n

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * Coordinates Android 13+ per-app locale selection and localized resource resolution
 * across activities, overlays, foreground services, and background helpers.
 */
object AppLocaleManager {
    @Volatile
    private var appContext: Context? = null

    private val _languageFlow = MutableStateFlow(AppLanguage.SYSTEM)
    val languageFlow: StateFlow<AppLanguage> = _languageFlow.asStateFlow()

    fun init(context: Context) {
        val app = context.applicationContext ?: context
        appContext = app
        _languageFlow.value = readSystemAppLanguage(app)
    }

    fun currentLanguage(context: Context): AppLanguage {
        val resolved = readSystemAppLanguage(context)
        if (_languageFlow.value != resolved) {
            _languageFlow.value = resolved
        }
        return resolved
    }

    /**
     * Applies [language] via Android 13+ [LocaleManager], persisting it in the system
     * per-app language store and triggering configuration updates across components.
     */
    fun apply(context: Context, language: AppLanguage) {
        val app = context.applicationContext ?: context
        appContext = app
        _languageFlow.value = language
        val manager = app.getSystemService(LocaleManager::class.java) ?: return
        val targetLocale = language.toLocale()
        val locales = if (targetLocale == null) {
            LocaleList.getEmptyLocaleList()
        } else {
            LocaleList(targetLocale)
        }
        if (manager.applicationLocales != locales) {
            manager.applicationLocales = locales
        }
    }

    fun effectiveLocale(context: Context): Locale {
        val explicit = currentLanguage(context).toLocale()
        if (explicit != null) return explicit
        val configLocales = context.resources.configuration.locales
        if (!configLocales.isEmpty) {
            return configLocales[0]
        }
        return Locale.getDefault()
    }

    /**
     * Returns a [Context] whose [Configuration] matches the active per-app language so
     * services, overlay views, and background helpers never resolve stale string resources.
     */
    fun localizedContext(base: Context): Context {
        val targetLocale = currentLanguage(base).toLocale() ?: return base
        val currentLocales = base.resources.configuration.locales
        val currentPrimary = if (!currentLocales.isEmpty) currentLocales[0] else null
        if (currentPrimary != null && LocaleList.matchesLanguageAndScript(currentPrimary, targetLocale)) {
            return base
        }
        val config = Configuration(base.resources.configuration)
        config.setLocales(LocaleList(targetLocale))
        return base.createConfigurationContext(config)
    }

    fun string(context: Context, @StringRes id: Int, vararg args: Any): String {
        val localized = localizedContext(context)
        return if (args.isEmpty()) {
            localized.getString(id)
        } else {
            localized.getString(id, *args)
        }
    }

    fun string(@StringRes id: Int, vararg args: Any): String {
        val ctx = appContext
            ?: error("AppLocaleManager.init(context) must be called before zero-context string lookup")
        return string(ctx, id, *args)
    }

    fun stringOrFallback(@StringRes id: Int, fallback: String, vararg args: Any): String {
        val ctx = appContext ?: return formatFallback(fallback, *args)
        return runCatching { string(ctx, id, *args) }.getOrElse { formatFallback(fallback, *args) }
    }

    fun quantityString(
        context: Context,
        @PluralsRes id: Int,
        quantity: Int,
        vararg args: Any,
    ): String {
        val localized = localizedContext(context)
        return if (args.isEmpty()) {
            localized.resources.getQuantityString(id, quantity)
        } else {
            localized.resources.getQuantityString(id, quantity, *args)
        }
    }

    fun isChinese(context: Context): Boolean =
        effectiveLocale(context).language.equals("zh", ignoreCase = true)

    fun isChinese(): Boolean {
        val ctx = appContext ?: return Locale.getDefault().language.equals("zh", ignoreCase = true)
        return isChinese(ctx)
    }

    fun languageLabel(context: Context, language: AppLanguage): String =
        language.displayLabel(context)

    private fun readSystemAppLanguage(context: Context): AppLanguage {
        val manager = context.applicationContext.getSystemService(LocaleManager::class.java)
            ?: return _languageFlow.value
        val locales = manager.applicationLocales
        if (locales.isEmpty) return AppLanguage.SYSTEM
        return AppLanguage.fromLocale(locales[0])
    }

    private fun formatFallback(template: String, vararg args: Any): String {
        if (args.isEmpty()) return template
        return runCatching { String.format(Locale.US, template, *args) }.getOrDefault(template)
    }
}
