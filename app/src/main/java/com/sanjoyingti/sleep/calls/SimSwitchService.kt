package com.sanjoyingti.sleep.calls

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.provider.Settings
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.sanjoyingti.sleep.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The hands of [SimSwitcher]: sees the phone's SIM page and presses switches on it. Android gives
 * apps no other way to switch a SIM off.
 *
 * It does nothing by itself. The screen is only read while [SimSwitcher] asks for [page].
 */
class SimSwitchService : AccessibilityService() {

    override fun onServiceConnected() {
        _connected.value = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        leave()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        leave()
        super.onDestroy()
    }

    private fun leave() {
        if (_connected.value === this) _connected.value = null
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    /** What the SIM page shows now, or null while it is not on the screen. */
    fun page(): SimPage? {
        // Android hands out what it remembers of a page, and misses changes: a switch could look greyed
        // out long after it is not. So every look starts afresh.
        val forgets = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        if (forgets) clearCache()

        val roots = runCatching { windows }.getOrNull().orEmpty()
            .sortedByDescending { it.layer }
            .mapNotNull { it.root }
            .filter { it.packageName?.toString() in PAGES }
        if (roots.isEmpty()) return null

        val pieces = mutableListOf<Piece>()
        val waiting = ArrayDeque(roots)
        while (waiting.isNotEmpty() && pieces.size < MOST_PIECES) {
            val node = waiting.removeFirst()
            if (!forgets && !node.refresh()) continue
            pieces += piece(node)
            for (i in 0 until node.childCount) node.getChild(i)?.let(waiting::addLast)
        }
        return SimPage(pieces, rowReach = (ROW_REACH_DP * resources.displayMetrics.density).toInt())
    }

    private fun piece(node: AccessibilityNodeInfo): Piece {
        val place = Rect().also(node::getBoundsInScreen)
        return Piece(
            id = node.viewIdResourceName,
            text = node.text?.toString()?.takeIf(String::isNotBlank),
            isSwitch = node.isCheckable,
            checked = node.isOn(),
            enabled = node.isEnabled,
            top = place.top,
            bottom = place.bottom,
        ) { asFinger ->
            if (asFinger || !node.isClickable) touch(place) else node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
    }

    // Android 16 also knows "partly on", which no SIM switch uses.
    @Suppress("DEPRECATION")
    private fun AccessibilityNodeInfo.isOn(): Boolean = isChecked

    private fun touch(place: Rect): Boolean {
        val finger = Path().apply { moveTo(place.exactCenterX(), place.exactCenterY()) }
        val tap = GestureDescription.StrokeDescription(finger, 0, ViewConfiguration.getTapTimeout().toLong())
        return dispatchGesture(GestureDescription.Builder().addStroke(tap).build(), null, null)
    }

    /** Closes the SIM page and shows this app again. */
    fun comeBack() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
    }

    companion object {
        /** The apps the SIM page belongs to: Samsung's call settings, and Android's own settings. */
        val PAGES = setOf("com.samsung.android.app.telephonyui", "com.android.settings")

        private const val MOST_PIECES = 800
        private const val ROW_REACH_DP = 44

        private val _connected = MutableStateFlow<SimSwitchService?>(null)

        /** The running service. Null for a moment after the app starts, even if it is allowed. */
        val connected: StateFlow<SimSwitchService?> = _connected

        fun isAllowed(context: Context): Boolean {
            val own = ComponentName(context, SimSwitchService::class.java)
            val allowed = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            )
            return allowed.orEmpty().split(':').any { ComponentName.unflattenFromString(it) == own }
        }
    }
}
