// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.ui.screens.workbench

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import io.bk.nekodive.R
import io.bk.nekodive.i18n.AppLocaleManager
import io.bk.nekodive.model.AttachedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

internal enum class AttachmentKind {
    Image,
    File,
    Folder,
    Path,
}

internal data class ComposerAttachment(
    val id: String = UUID.randomUUID().toString(),
    val kind: AttachmentKind,
    val displayName: String,
    val uri: Uri? = null,
    val path: String? = null,
    val mimeType: String? = null,
    val sizeBytes: Long? = null,
)

private const val MAX_IMAGE_EDGE_PX = 1600
private const val JPEG_QUALITY = 85
private const val MAX_TEXT_FILE_BYTES = 32 * 1024

internal fun resolveComposerFileAttachment(
    context: Context,
    uri: Uri,
    kind: AttachmentKind,
): ComposerAttachment {
    val resolver = context.contentResolver
    var name: String? = null
    var size: Long? = null
    runCatching {
        resolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0) name = cursor.getString(nameIdx)
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
            }
        }
    }
    val fallback = uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { null }
        ?: AppLocaleManager.string(context, R.string.wb_attachment_untitled)
    return ComposerAttachment(
        kind = kind,
        displayName = name?.ifBlank { null } ?: fallback,
        uri = uri,
        mimeType = resolver.getType(uri),
        sizeBytes = size,
    )
}

internal fun resolveComposerFolderAttachment(
    context: Context,
    uri: Uri,
): ComposerAttachment {
    val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
    val name = docId?.substringAfterLast(':')?.substringAfterLast('/')?.ifBlank { null }
        ?: uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { null }
        ?: AppLocaleManager.string(context, R.string.wb_attachment_folder_default)
    return ComposerAttachment(
        kind = AttachmentKind.Folder,
        displayName = name,
        uri = uri,
        path = docId,
    )
}

internal fun createPathAttachment(rawPath: String): ComposerAttachment {
    val cleaned = rawPath.trim()
    val name = File(cleaned).name.ifBlank { cleaned }
    return ComposerAttachment(
        kind = AttachmentKind.Path,
        displayName = name,
        path = cleaned,
    )
}

internal data class PreparedAttachments(
    val images: List<AttachedImage>,
    val contextBlock: String,
)

internal fun prepareComposerAttachments(
    context: Context,
    attachments: List<ComposerAttachment>,
): PreparedAttachments {
    val images = mutableListOf<AttachedImage>()
    val lines = mutableListOf<String>()

    attachments.forEach { item ->
        when (item.kind) {
            AttachmentKind.Image -> {
                val encoded = item.uri?.let { decodeAndCompressImage(context, it) }
                if (encoded != null) {
                    images.add(encoded)
                    lines.add(AppLocaleManager.string(context, R.string.wb_attachment_tag_image, item.displayName))
                } else {
                    lines.add(AppLocaleManager.string(context, R.string.wb_attachment_tag_image_failed, item.displayName))
                }
            }

            AttachmentKind.File -> {
                val preview = item.uri?.let { readTextPreviewIfSupported(context, it, item.mimeType, item.displayName) }
                val sizeLabel = item.sizeBytes?.let { " (${formatBytes(it)})" }.orEmpty()
                if (preview != null) {
                    lines.add(
                        AppLocaleManager.string(
                            context,
                            R.string.wb_attachment_tag_file_preview,
                            item.displayName,
                            sizeLabel,
                            preview,
                        ),
                    )
                } else {
                    lines.add(
                        AppLocaleManager.string(
                            context,
                            R.string.wb_attachment_tag_file_uri,
                            item.displayName,
                            sizeLabel,
                            item.uri.toString(),
                        ),
                    )
                }
            }

            AttachmentKind.Folder -> {
                val location = item.path ?: item.uri?.toString().orEmpty()
                lines.add(
                    AppLocaleManager.string(
                        context,
                        R.string.wb_attachment_tag_folder,
                        item.displayName,
                        location,
                    ),
                )
            }

            AttachmentKind.Path -> {
                lines.add(
                    AppLocaleManager.string(
                        context,
                        R.string.wb_attachment_tag_path,
                        item.path ?: item.displayName,
                    ),
                )
            }
        }
    }

    return PreparedAttachments(
        images = images,
        contextBlock = lines.joinToString("\n\n"),
    )
}

private fun decodeAndCompressImage(context: Context, uri: Uri): AttachedImage? = runCatching {
    val resolver = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    var sampleSize = 1
    while (max(bounds.outWidth, bounds.outHeight) / sampleSize > MAX_IMAGE_EDGE_PX * 2) {
        sampleSize *= 2
    }

    val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    val raw = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
        ?: return null
    val longest = max(raw.width, raw.height)
    val scaled = if (longest > MAX_IMAGE_EDGE_PX) {
        val ratio = MAX_IMAGE_EDGE_PX.toFloat() / longest
        Bitmap.createScaledBitmap(
            raw,
            (raw.width * ratio).roundToInt().coerceAtLeast(1),
            (raw.height * ratio).roundToInt().coerceAtLeast(1),
            true,
        ).also { if (it !== raw) raw.recycle() }
    } else {
        raw
    }

    val out = ByteArrayOutputStream()
    scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
    scaled.recycle()
    AttachedImage(mimeType = "image/jpeg", bytes = out.toByteArray())
}.getOrNull()

private fun readTextPreviewIfSupported(
    context: Context,
    uri: Uri,
    mimeType: String?,
    displayName: String,
): String? {
    val ext = displayName.substringAfterLast('.', "").lowercase()
    val looksText = (mimeType?.startsWith("text/") == true) ||
        mimeType in setOf("application/json", "application/xml", "application/javascript") ||
        ext in setOf("txt", "md", "json", "xml", "yaml", "yml", "log", "csv", "kt", "java", "py", "js", "ts", "sh", "toml", "ini", "gradle", "html", "css")
    if (!looksText) return null

    return runCatching {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            val buf = ByteArray(MAX_TEXT_FILE_BYTES + 1)
            var readTotal = 0
            while (readTotal < buf.size) {
                val n = stream.read(buf, readTotal, buf.size - readTotal)
                if (n <= 0) break
                readTotal += n
            }
            val truncated = readTotal > MAX_TEXT_FILE_BYTES
            val text = String(buf, 0, readTotal.coerceAtMost(MAX_TEXT_FILE_BYTES), Charsets.UTF_8)
            if (truncated) AppLocaleManager.string(context, R.string.wb_attachment_truncated, text) else text
        }
    }.getOrNull()
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format(java.util.Locale.US, "%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}
