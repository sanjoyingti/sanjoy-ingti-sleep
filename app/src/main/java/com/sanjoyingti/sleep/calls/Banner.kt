package com.sanjoyingti.sleep.calls

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.TextView
import com.sanjoyingti.sleep.R

/**
 * A line at the top of the screen that says what the app is doing on the phone's settings pages.
 *
 * It also keeps the screen on. The work can take longer than the phone waits before it locks itself, and
 * on a locked phone nothing on those pages can be pressed.
 *
 * To be used on the main thread.
 */
class Banner(private val service: AccessibilityService) {

    private val windows = service.getSystemService(WindowManager::class.java)
    private var shown: TextView? = null

    /** Shows this, in place of what was there before. */
    fun say(text: String) {
        shown?.let {
            it.text = text
            return
        }
        val line = line().also { it.text = text }
        // The work goes on without it just as well, so it must not stand in the way.
        if (runCatching { windows.addView(line, place()) }.isSuccess) shown = line
    }

    fun hide() {
        shown?.let { runCatching { windows.removeView(it) } }
        shown = null
    }

    private fun line() = TextView(service).apply {
        textSize = 16f
        setTextColor(context.getColor(R.color.moonlight))
        setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_stat_moon, 0, 0, 0)
        compoundDrawablePadding = dp(12)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(18), dp(14), dp(22), dp(14))
        maxWidth = resources.displayMetrics.widthPixels - dp(32)
        background = GradientDrawable().apply {
            setColor(context.getColor(R.color.night))
            cornerRadius = dp(26).toFloat()
        }
    }

    /** Touches go through it to the page below. */
    private fun place() = LayoutParams(
        LayoutParams.WRAP_CONTENT,
        LayoutParams.WRAP_CONTENT,
        LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE or LayoutParams.FLAG_KEEP_SCREEN_ON,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        y = dp(8)
    }

    private fun dp(size: Int): Int = (size * service.resources.displayMetrics.density).toInt()
}
