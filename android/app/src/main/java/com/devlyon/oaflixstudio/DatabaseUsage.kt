package com.devlyon.oaflixstudio

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import java.util.Locale

internal object DatabaseUsage {
    fun bytes(value: Long): String {
        if (value < 1_000) return "$value B"
        if (value < 1_000_000) return String.format(Locale.US, "%.1f KB", value / 1_000.0)
        if (value < 1_000_000_000) return String.format(Locale.US, "%.1f MB", value / 1_000_000.0)
        return String.format(Locale.US, "%.2f GB", value / 1_000_000_000.0)
    }
    fun percent(used: Long, capacity: Long?): Double? =
        capacity?.takeIf { it > 0L }?.let { used.coerceAtLeast(0L).toDouble() / it * 100 }
    fun validRef(ref: String): Boolean = Regex("^[a-z0-9]{20}$").matches(ref) && ref != "ucmjkynbsuwvaqtfzrcq"
}

internal class DatabaseUsageRing(context: Context, private val used: Long, private val capacity: Long?, private val categories: List<Long>) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val colors = listOf(Color.rgb(215,25,32), Color.rgb(246,160,70), Color.rgb(101,161,213), Color.rgb(104,105,113))
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val density = resources.displayMetrics.density
        val cx = width / 2f; val cy = height / 2f
        paint.strokeWidth = 14 * density
        val radius = (minOf(cx,cy)-paint.strokeWidth).coerceAtLeast(0f)
        val bounds = RectF(cx-radius,cy-radius,cx+radius,cy+radius)
        paint.style = Paint.Style.STROKE
        paint.color = Color.rgb(56,56,64)
        canvas.drawArc(bounds,0f,360f,false,paint)
        val denominator = (capacity ?: categories.sum()).coerceAtLeast(used).coerceAtLeast(1L).toDouble()
        var start = -90f
        categories.forEachIndexed { i, n ->
            val sweep = (n.coerceAtLeast(0L) / denominator * 360).toFloat().coerceIn(0f,(270f-start).coerceAtLeast(0f))
            paint.color = colors[i % colors.size]
            canvas.drawArc(bounds,start,sweep,false,paint)
            start += sweep
        }
        paint.style = Paint.Style.FILL; paint.color = Color.WHITE; paint.textAlign = Paint.Align.CENTER
        paint.textSize = 20 * density; paint.isFakeBoldText = true
        canvas.drawText(DatabaseUsage.bytes(used),cx,cy+2*density,paint)
        paint.isFakeBoldText = false; paint.textSize = 11*density; paint.color = Color.LTGRAY
        canvas.drawText(if (capacity == null) "Database used" else String.format(Locale.US,"%.1f%% used",DatabaseUsage.percent(used,capacity) ?: 0.0),cx,cy+20*density,paint)
    }
}
