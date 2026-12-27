package com.devlyon.oaflixstudio

import android.content.Context
import android.widget.ImageView

/** Official Manifest M brand mark, rendered from the app's local launcher vector. */
internal object OaflixBrandMark {
    fun image(context: Context, sizeDp: Int): ImageView {
        val density = context.resources.displayMetrics.density
        return ImageView(context).apply {
            setImageResource(R.drawable.ic_launcher_foreground)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "Manifest brand mark"
            layoutParams = android.widget.LinearLayout.LayoutParams(
                (sizeDp * density).toInt(), (sizeDp * density).toInt()
            )
        }
    }
}