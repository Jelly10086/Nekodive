// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0
package io.bk.nekodive.data

import android.content.Context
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

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    fun loadCached(context: Context): HitokotoQuote? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val text = prefs.getString(KEY_TEXT, null)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val source = prefs.getString(KEY_SOURCE, null)?.trim()?.takeIf { it.isNotEmpty() }
        return HitokotoQuote(text = text, source = source)
    }

    fun isCachedForToday(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val hasText = !prefs.getString(KEY_TEXT, null).isNullOrBlank()
        val cachedDate = prefs.getString(KEY_DATE, null)
        return hasText && cachedDate == LocalDate.now().toString()
    }

    suspend fun fetch(context: Context): HitokotoQuote? = withContext(Dispatchers.IO) {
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
