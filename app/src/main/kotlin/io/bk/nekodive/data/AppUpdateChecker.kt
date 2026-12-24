// Copyright (C) 2026 Jelly10086
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.data

import io.bk.nekodive.BuildConfig
import io.bk.nekodive.R
import io.bk.nekodive.i18n.AppLocaleManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class ReleaseInfo(
    val tagName: String,
    val name: String,
    val notes: String,
    val pageUrl: String,
    val apkDownloadUrl: String?,
) {
    val downloadUrl: String
        get() = apkDownloadUrl ?: pageUrl
}

sealed interface UpdateCheckResult {
    data class UpdateAvailable(val release: ReleaseInfo) : UpdateCheckResult
    data class UpToDate(val latestTag: String) : UpdateCheckResult
    data class Failed(val message: String) : UpdateCheckResult
}

object AppUpdateChecker {
    private const val LATEST_RELEASE_API =
        "https://api.github.com/repos/Jelly10086/Nekodive/releases/latest"
    private const val LATEST_RELEASE_WEB =
        "https://github.com/Jelly10086/Nekodive/releases/latest"
    private const val RELEASES_PAGE_URL =
        "https://github.com/Jelly10086/Nekodive/releases"

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    private val noRedirectClient: OkHttpClient by lazy {
        client.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    suspend fun checkLatest(currentVersion: String = BuildConfig.VERSION_NAME): UpdateCheckResult =
        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url(LATEST_RELEASE_API)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "Nekodive/$currentVersion")
                .get()
                .build()

            try {
                client.newCall(request).execute().use { response ->
                    when (response.code) {
                        404 -> return@withContext UpdateCheckResult.Failed(
                            AppLocaleManager.stringOrFallback(R.string.update_no_release, "No releases published yet"),
                        )
                        403, 429 -> return@withContext checkViaWebRedirect(currentVersion)
                    }
                    if (!response.isSuccessful) {
                        return@withContext UpdateCheckResult.Failed(
                            AppLocaleManager.stringOrFallback(
                                R.string.update_check_failed_code,
                                "Update check failed (%d)",
                                response.code,
                            ),
                        )
                    }
                    val body = response.body.string()
                    val release = parseRelease(body)
                        ?: return@withContext UpdateCheckResult.Failed(
                            AppLocaleManager.stringOrFallback(
                                R.string.update_parse_failed,
                                "Failed to parse release info",
                            ),
                        )

                    if (isNewerVersion(release.tagName, currentVersion)) {
                        UpdateCheckResult.UpdateAvailable(release)
                    } else {
                        UpdateCheckResult.UpToDate(release.tagName)
                    }
                }
            } catch (_: Throwable) {
                UpdateCheckResult.Failed(
                    AppLocaleManager.stringOrFallback(
                        R.string.update_check_failed_network,
                        "Update check failed. Please check your network.",
                    ),
                )
            }
        }

    private fun checkViaWebRedirect(currentVersion: String): UpdateCheckResult {
        val request = Request.Builder()
            .url(LATEST_RELEASE_WEB)
            .header("User-Agent", "Nekodive/$currentVersion")
            .head()
            .build()
        return try {
            noRedirectClient.newCall(request).execute().use { response ->
                val location = response.header("Location").orEmpty()
                val marker = "/releases/tag/"
                val idx = location.indexOf(marker)
                if (idx == -1) {
                    return if (response.code == 404 || location.endsWith("/releases")) {
                        UpdateCheckResult.Failed(
                            AppLocaleManager.stringOrFallback(R.string.update_no_release, "No releases published yet"),
                        )
                    } else {
                        UpdateCheckResult.Failed(
                            AppLocaleManager.stringOrFallback(
                                R.string.update_rate_limited,
                                "Too many requests. Please try again later.",
                            ),
                        )
                    }
                }
                val tag = location.substring(idx + marker.length).substringBefore('?').substringBefore('#').trim()
                if (tag.isEmpty()) {
                    return UpdateCheckResult.Failed(
                        AppLocaleManager.stringOrFallback(R.string.update_no_release, "No releases published yet"),
                    )
                }
                val pageUrl = if (location.startsWith("http")) location else "https://github.com$location"
                if (isNewerVersion(tag, currentVersion)) {
                    UpdateCheckResult.UpdateAvailable(
                        ReleaseInfo(
                            tagName = tag,
                            name = tag,
                            notes = "",
                            pageUrl = pageUrl,
                            apkDownloadUrl = null,
                        ),
                    )
                } else {
                    UpdateCheckResult.UpToDate(tag)
                }
            }
        } catch (_: Throwable) {
            UpdateCheckResult.Failed(
                AppLocaleManager.stringOrFallback(
                    R.string.update_rate_limited,
                    "Too many requests. Please try again later.",
                ),
            )
        }
    }

    private fun parseRelease(rawJson: String): ReleaseInfo? = try {
        val obj = JSONObject(rawJson)
        val tagName = obj.optString("tag_name").trim()
        if (tagName.isEmpty()) return null
        val name = obj.optString("name").trim().ifEmpty { tagName }
        val notes = obj.optString("body").takeIf { !obj.isNull("body") }?.trim().orEmpty()
        val pageUrl = obj.optString("html_url").trim().ifEmpty { RELEASES_PAGE_URL }

        var apkUrl: String? = null
        val assets = obj.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val assetName = asset.optString("name")
                val url = asset.optString("browser_download_url").trim()
                if (assetName.endsWith(".apk", ignoreCase = true) && url.isNotEmpty()) {
                    apkUrl = url
                    break
                }
            }
        }

        ReleaseInfo(
            tagName = tagName,
            name = name,
            notes = notes,
            pageUrl = pageUrl,
            apkDownloadUrl = apkUrl,
        )
    } catch (_: Throwable) {
        null
    }

    internal fun isNewerVersion(remote: String, current: String): Boolean {
        val remoteParts = parseVersionParts(remote)
        val currentParts = parseVersionParts(current)
        if (remoteParts.isEmpty() || currentParts.isEmpty()) {
            return normalizeTag(remote) != normalizeTag(current)
        }
        val maxLen = maxOf(remoteParts.size, currentParts.size)
        for (i in 0 until maxLen) {
            val r = remoteParts.getOrElse(i) { 0 }
            val c = currentParts.getOrElse(i) { 0 }
            if (r != c) return r > c
        }
        return false
    }

    private fun normalizeTag(version: String): String =
        version.trim().removePrefix("v").removePrefix("V")

    private fun parseVersionParts(version: String): List<Int> {
        val core = normalizeTag(version).substringBefore('-').substringBefore('+')
        if (core.isEmpty()) return emptyList()
        return core.split('.').mapNotNull { it.toIntOrNull() }
    }
}
