// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.data

import android.content.Context
import io.bk.nekodive.i18n.AppLocaleManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.time.LocalDate
import java.util.concurrent.TimeUnit

data class HitokotoQuote(
    val text: String,
    val source: String?,
)

object HitokotoClient {
    private const val ENDPOINT = "https://v1.hitokoto.cn/?max_length=24"
    private const val PREFS_NAME = "hitokoto_cache"
    private const val KEY_TEXT = "text"
    private const val KEY_SOURCE = "source"
    private const val KEY_DATE = "date"
    private const val KEY_EN_INDEX = "en_quote_index"
    private const val KEY_EN_DATE = "en_quote_date"

    private val ENGLISH_QUOTES: List<HitokotoQuote> = listOf(
        HitokotoQuote("Simplicity is the ultimate sophistication.", "Leonardo da Vinci"),
        HitokotoQuote("Less, but better.", "Dieter Rams"),
        HitokotoQuote("Well begun is half done.", "Aristotle"),
        HitokotoQuote("Stay hungry, stay foolish.", "Whole Earth Catalog"),
        HitokotoQuote("Fortune favors the prepared mind.", "Louis Pasteur"),
        HitokotoQuote("Make it work, make it right, make it fast.", "Kent Beck"),
        HitokotoQuote("Simplicity is prerequisite for reliability.", "Edsger W. Dijkstra"),
        HitokotoQuote("The secret of getting ahead is getting started.", "Mark Twain"),
        HitokotoQuote("Good design is as little design as possible.", "Dieter Rams"),
        HitokotoQuote("Action is the foundational key to all success.", "Pablo Picasso"),
        HitokotoQuote("Details make perfection, and perfection is not a detail.", "Leonardo da Vinci"),
        HitokotoQuote("Small steps every day.", null),
    )

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    fun loadCached(context: Context): HitokotoQuote? {
        if (!AppLocaleManager.isChinese(context)) {
            return currentEnglishQuote(context)
        }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val text = prefs.getString(KEY_TEXT, null)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val source = prefs.getString(KEY_SOURCE, null)?.trim()?.takeIf { it.isNotEmpty() }
        return HitokotoQuote(text = text, source = source)
    }

    fun isCachedForToday(context: Context): Boolean {
        if (!AppLocaleManager.isChinese(context)) {
            return true
        }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val hasText = !prefs.getString(KEY_TEXT, null).isNullOrBlank()
        val cachedDate = prefs.getString(KEY_DATE, null)
        return hasText && cachedDate == LocalDate.now().toString()
    }

    suspend fun fetch(context: Context): HitokotoQuote? = withContext(Dispatchers.IO) {
        if (!AppLocaleManager.isChinese(context)) {
            return@withContext nextEnglishQuote(context)
        }
        val request = Request.Builder()
            .url(ENDPOINT)
            .get()
            .build()
        val body = try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                response.body.string()
            }
        } catch (_: Throwable) {
            return@withContext null
        }

        val quote = parseQuote(body) ?: return@withContext null
        try {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_TEXT, quote.text)
                .putString(KEY_SOURCE, quote.source)
                .putString(KEY_DATE, LocalDate.now().toString())
                .apply()
        } catch (_: Throwable) {
        }
        quote
    }

    private fun currentEnglishQuote(context: Context): HitokotoQuote {
        val today = LocalDate.now()
        val todayStr = today.toString()
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedDate = prefs.getString(KEY_EN_DATE, null)
        val index = if (savedDate == todayStr && prefs.contains(KEY_EN_INDEX)) {
            prefs.getInt(KEY_EN_INDEX, 0)
        } else {
            today.dayOfYear
        }
        return ENGLISH_QUOTES[Math.floorMod(index, ENGLISH_QUOTES.size)]
    }

    private fun nextEnglishQuote(context: Context): HitokotoQuote {
        val today = LocalDate.now()
        val todayStr = today.toString()
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val currentIndex = if (prefs.getString(KEY_EN_DATE, null) == todayStr && prefs.contains(KEY_EN_INDEX)) {
            prefs.getInt(KEY_EN_INDEX, 0)
        } else {
            today.dayOfYear
        }
        val nextIndex = Math.floorMod(currentIndex + 1, ENGLISH_QUOTES.size)
        runCatching {
            prefs.edit()
                .putInt(KEY_EN_INDEX, nextIndex)
                .putString(KEY_EN_DATE, todayStr)
                .apply()
        }
        return ENGLISH_QUOTES[nextIndex]
    }

    private fun parseQuote(rawJson: String): HitokotoQuote? = try {
        val json = JSONObject(rawJson)
        val text = json.optString("hitokoto").trim()
        if (text.isEmpty()) return null
        val from = json.optString("from").takeIf { !json.isNull("from") }?.trim().orEmpty()
        val fromWho = json.optString("from_who").takeIf { !json.isNull("from_who") }?.trim().orEmpty()
        val source = when {
            fromWho.isNotEmpty() && from.isNotEmpty() -> "$fromWho《$from》"
            from.isNotEmpty() -> "《$from》"
            fromWho.isNotEmpty() -> fromWho
            else -> null
        }
        HitokotoQuote(text = text, source = source)
    } catch (_: Throwable) {
        null
    }
}
