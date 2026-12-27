package com.devlyon.oaflixstudio

import android.content.Context
import android.widget.ImageView

/** Official Manifest marks, rendered locally from vector resources. */
internal object OaflixBrandMark {
    fun image(context: Context, sizeDp: Int): ImageView {
        val density = context.resources.displayMetrics.density
        return ImageView(context).apply {
            setImageResource(R.drawable.ic_launcher_foreground)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "Manifest M brand mark"
            layoutParams = android.widget.LinearLayout.LayoutParams(
                (sizeDp * density).toInt(), (sizeDp * density).toInt()
            )
        }
    }

    fun wordmark(context: Context, widthDp: Int, heightDp: Int): ImageView {
        val density = context.resources.displayMetrics.density
        return ImageView(context).apply {
            setImageResource(R.drawable.manifest_wordmark)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "MANIFEST wordmark"
            layoutParams = android.widget.LinearLayout.LayoutParams(
                (widthDp * density).toInt(), (heightDp * density).toInt()
            )
        }
    }
}