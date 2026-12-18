package com.devlyon.oaflixstudio

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.util.Locale

/** Document selection must not read video contents or initialize a media decoder. */
internal object StudioDocumentInfo {
    // Pure formatter also handles flaky providers that throw or omit columns.
    fun describe(fallback: String, query: () -> Pair<String?, Long?>): String {
        val info = try { query() } catch (_: Exception) { null }
        val name = info?.first?.takeIf { it.isNotBlank() } ?: fallback
        val size = info?.second ?: -1L
        return name + if (size > 0) String.format(Locale.US, " • %.1f MB", size / 1048576.0) else ""
    }

    fun displayName(resolver: ContentResolver, uri: Uri): String {
        val fallback = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "Selected file"
        if (uri.scheme == "file") return describe(fallback) { null to fileSize(resolver, uri) }
        return describe(fallback) {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null to null
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                val name = if (nameIndex >= 0 && !cursor.isNull(nameIndex)) cursor.getString(nameIndex) else null
                val size = if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) cursor.getLong(sizeIndex) else null
                name to size
            } ?: (null to null)
        }
    }

    fun fileSize(resolver: ContentResolver, uri: Uri): Long = try {
        if (uri.scheme == "file") uri.path?.let { File(it).length() } ?: -1L
        else resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (index >= 0 && cursor.moveToFirst() && !cursor.isNull(index)) cursor.getLong(index) else -1L
        } ?: -1L
    } catch (_: Exception) { -1L }
}
