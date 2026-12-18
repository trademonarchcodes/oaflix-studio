package com.devlyon.oaflixstudio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** Keeps the full titled portrait poster visible inside a landscape notification banner. */
internal object OaflixNotificationArtwork {
    private const val MAX_BYTES = 10 * 1024 * 1024
    private const val MEDIA_HOST = "ucmjkynbsuwvaqtfzrcq.supabase.co"

    private fun banner(url: String?): Bitmap? = runCatching {
        if (url.isNullOrBlank()) return@runCatching null
        val sourceUrl = URL(url)
        if (sourceUrl.protocol != "https" || sourceUrl.host != MEDIA_HOST ||
            !sourceUrl.path.startsWith("/storage/v1/object/sign/oaflix-media/")) return@runCatching null
        val connection = sourceUrl.openConnection() as HttpURLConnection
        connection.connectTimeout = 4000
        connection.readTimeout = 5000
        connection.instanceFollowRedirects = false
        val bytes = try {
            if (connection.responseCode !in 200..299 || connection.contentLengthLong > MAX_BYTES) return@runCatching null
            connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(16384)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > MAX_BYTES) return@runCatching null
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
        } finally { connection.disconnect() }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
        var sample = 1
        while (bounds.outWidth / sample > 1600 || bounds.outHeight / sample > 1600) sample *= 2
        val source = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return@runCatching null
        try {
            val width = 960
            val height = 540
            val fitted = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(fitted)
            canvas.drawColor(Color.rgb(15, 15, 18))
            val scale = minOf(width.toFloat() / source.width, height.toFloat() / source.height)
            val w = source.width * scale
            val h = source.height * scale
            val left = (width - w) / 2
            val top = (height - h) / 2
            canvas.drawBitmap(source, null, RectF(left, top, left + w, top + h),
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            fitted
        } finally { source.recycle() }
    }.getOrNull()

    fun post(context: Context, id: Int, builder: NotificationCompat.Builder, message: String, url: () -> String?) {
        val manager = NotificationManagerCompat.from(context)
        // Post the text immediately, then enrich the same alert silently when artwork is available.
        builder.setOnlyAlertOnce(true)
        runCatching { manager.notify(id, builder.build()) }
        val image = banner(runCatching { url() }.getOrNull()) ?: return
        builder.setStyle(NotificationCompat.BigPictureStyle().bigPicture(image).setSummaryText(message))
        runCatching { manager.notify(id, builder.build()) }
    }
}
