// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

package io.bk.nekodive.data

import android.content.Context
import android.net.Uri
import android.os.Build
import io.bk.nekodive.BuildConfig
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object LogExporter {
    private const val EXPORT_CACHE_DIR = "log_export"
    private const val ENTRY_TIME_PATTERN = "yyyy-MM-dd'T'HH:mm:ss.SSS"
    private const val FILE_TIME_PATTERN = "yyyyMMdd_HHmmss"

    private val prettyJson = Json {
        prettyPrint = true
        encodeDefaults = true
    }

    fun generateZipFileName(nowMs: Long = System.currentTimeMillis()): String {
        val stamp = SimpleDateFormat(FILE_TIME_PATTERN, Locale.US).format(Date(nowMs))
        return "NekoDive_logs_$stamp.zip"
    }

    fun formatTimestamp(epochMs: Long): String =
        SimpleDateFormat(ENTRY_TIME_PATTERN, Locale.US).format(Date(epochMs))

    fun formatShortTimestamp(epochMs: Long): String =
        SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date(epochMs))

    fun formatCompactDateTime(epochMs: Long): String =
        SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date(epochMs))

    fun levelShortCode(level: LogLevel): String = when (level) {
        LogLevel.Debug -> "D"
        LogLevel.Info -> "I"
        LogLevel.Warn -> "W"
        LogLevel.Error -> "E"
    }

    fun levelDisplayName(level: LogLevel): String = when (level) {
        LogLevel.Debug -> "DEBUG"
        LogLevel.Info -> "INFO"
        LogLevel.Warn -> "WARN"
        LogLevel.Error -> "ERROR"
    }

    fun formatEntryLine(entry: RuntimeLogEntry): String {
        val time = formatTimestamp(entry.timestamp)
        val pid = entry.uidPid.ifBlank { "-" }
        val level = levelShortCode(entry.level)
        return "[ $time $pid $level/${entry.tag} ] ${entry.message}"
    }

    fun formatEntryForCopy(entry: RuntimeLogEntry): String = buildString {
        appendLine("Time: ${formatTimestamp(entry.timestamp)}")
        appendLine("Level: ${levelDisplayName(entry.level)}")
        appendLine("Tag: ${entry.tag}")
        if (entry.uidPid.isNotBlank()) {
            appendLine("Process: ${entry.uidPid}")
        }
        append("Message:\n${entry.message}")
    }

    fun formatAllRuntimeLogs(entries: List<RuntimeLogEntry>): String =
        entries.joinToString("\n", transform = ::formatEntryLine)

    fun formatSessionForCopy(session: TaskSessionLog): String = buildString {
        appendLine("Task: ${session.prompt}")
        appendLine("Model: ${session.modelLabel}")
        appendLine("Status: ${session.status.name}")
        appendLine("Started: ${formatTimestamp(session.startedAt)}")
        session.finishedAt?.let { end ->
            val sec = ((end - session.startedAt).coerceAtLeast(0L) / 1000L)
            appendLine("Finished: ${formatTimestamp(end)} (${sec}s)")
        }
        if (session.steps.isNotEmpty()) {
            appendLine("Steps:")
            session.steps.forEach { step ->
                val mark = if (step.success) "OK" else "FAIL"
                val tier = step.tier?.takeIf { it.isNotBlank() }?.let { " [$it]" }.orEmpty()
                appendLine("  #${step.stepIndex} [$mark]$tier ${step.summary}")
                step.detail?.takeIf { it.isNotBlank() }?.let { detail ->
                    appendLine("    $detail")
                }
            }
        }
        session.finalReply?.takeIf { it.isNotBlank() }?.let { reply ->
            appendLine("Reply:")
            append(reply)
        }
    }

    fun formatAllSessions(sessions: List<TaskSessionLog>): String =
        sessions.joinToString("\n\n----------------------------------------\n\n", transform = ::formatSessionForCopy)

    fun exportZipToUri(
        context: Context,
        uri: Uri,
        sessions: List<TaskSessionLog>,
        runtimeLogs: List<RuntimeLogEntry>,
    ): Boolean = try {
        context.contentResolver.openOutputStream(uri)?.use { output ->
            writeZipToStream(output, sessions, runtimeLogs)
            true
        } ?: false
    } catch (_: Throwable) {
        false
    }

    fun createShareZipFile(
        context: Context,
        sessions: List<TaskSessionLog>,
        runtimeLogs: List<RuntimeLogEntry>,
    ): File? = try {
        val dir = File(context.cacheDir, EXPORT_CACHE_DIR).apply {
            if (!exists()) mkdirs()
        }
        val target = File(dir, generateZipFileName())
        FileOutputStream(target).use { output ->
            writeZipToStream(output, sessions, runtimeLogs)
        }
        target
    } catch (_: Throwable) {
        null
    }

    fun cleanShareCache(context: Context) {
        val dir = File(context.cacheDir, EXPORT_CACHE_DIR)
        if (dir.exists()) {
            runCatching { dir.deleteRecursively() }.onFailure { }
        }
    }

    private fun writeZipToStream(
        output: OutputStream,
        sessions: List<TaskSessionLog>,
        runtimeLogs: List<RuntimeLogEntry>,
    ) {
        ZipOutputStream(output.buffered()).use { zip ->
            writeTextEntry(zip, "device.txt", buildDeviceReport())
            writeTextEntry(zip, "runtime.log", formatAllRuntimeLogs(runtimeLogs))
            writeTextEntry(zip, "tasks.log", formatAllSessions(sessions))
            writeTextEntry(zip, "tasks.json", prettyJson.encodeToString(sessions))
        }
    }

    private fun writeTextEntry(zip: ZipOutputStream, name: String, content: String) {
        val entry = ZipEntry(name)
        zip.putNextEntry(entry)
        zip.write(content.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    private fun buildDeviceReport(): String = buildString {
        appendLine("App: ${BuildConfig.APPLICATION_ID}")
        appendLine("Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        appendLine("Build Type: ${BuildConfig.BUILD_TYPE}")
        appendLine("Exported At: ${formatTimestamp(System.currentTimeMillis())}")
        appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
        appendLine("Brand: ${Build.BRAND}")
        appendLine("Model: ${Build.MODEL}")
        appendLine("Device: ${Build.DEVICE}")
        appendLine("Product: ${Build.PRODUCT}")
        appendLine("ABIs: ${Build.SUPPORTED_ABIS.joinToString(", ")}")
        appendLine("Fingerprint: ${Build.FINGERPRINT}")
    }
}
