package com.sanjoyingti.sleep.calls

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import com.sanjoyingti.sleep.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The eyes and hands of [Autopilot] on the phone's pages for SIMs and access points. Android gives apps no
 * other way to change anything there.
 *
 * It does nothing by itself. The screen is only read while [Autopilot] asks for [pieces], and when that is
 * done, [Autopilot] switches the service off.
 *
 * Its name stays, whatever else it learns to press: Android would take one with another name for a new
 * service, and the user would have to allow it again.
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

    /**
     * Everything on the phone's settings pages now, the topmost window first. Empty while none is on the screen.
     *
     * @param withQuestions also what the phone itself asks, apart from these pages.
     */
    fun pieces(withQuestions: Boolean = false): List<Piece> {
        // Android hands out what it remembers of a page, and misses changes: a switch could look greyed
        // out long after it is not. So every look starts afresh.
        val forgets = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        if (forgets) clearCache()

        val pieces = mutableListOf<Piece>()

        /** @param row the row to press that this is a part of. */
        fun collect(node: AccessibilityNodeInfo, window: Int, row: Int) {
            if (pieces.size >= MOST_PIECES || !forgets && !node.refresh()) return
            val here = if (node.isClickable) pieces.size else row
            pieces += piece(node, window, here)
            for (i in 0 until node.childCount) node.getChild(i)?.let { collect(it, window, here) }
        }

        runCatching { windows }.getOrNull().orEmpty()
            .sortedByDescending { it.layer }
            .mapNotNull { it.root }
            .filter { it.packageName?.toString() in PAGES || withQuestions && it.isQuestion() }
            .forEachIndexed { window, root -> collect(root, window, row = -1) }
        return pieces
    }

    /** Something else than these pages or a question has the screen now. */
    fun isCovered(): Boolean {
        val focused = runCatching { windows }.getOrNull().orEmpty().firstOrNull { it.isFocused } ?: return false
        val root = focused.root ?: return true
        return root.packageName?.toString() !in PAGES && !root.isQuestion()
    }

    /** Not the status bar and whatever else belongs to the same part of the phone. */
    private fun AccessibilityNodeInfo.isQuestion() = packageName?.toString() == QUESTIONS &&
        findAccessibilityNodeInfosByViewId(SimPage.YES_BUTTON).orEmpty().isNotEmpty()

    /** The apps on the screen, for when none of the pages is. */
    fun whatElse(): String = runCatching { windows }.getOrNull().orEmpty()
        .mapNotNull { it.root?.packageName }.distinct()
        .joinToString(prefix = "On the screen: ")

    private fun piece(node: AccessibilityNodeInfo, window: Int, row: Int): Piece {
        val place = Rect().also(node::getBoundsInScreen)
        return Piece(
            id = node.viewIdResourceName,
            text = node.text?.toString()?.takeIf(String::isNotBlank),
            isSwitch = node.isCheckable,
            checked = node.isOn(),
            enabled = node.isEnabled,
            top = place.top,
            bottom = place.bottom,
            press = { asFinger ->
                if (asFinger || !node.isClickable) touch(place) else node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            },
            label = node.contentDescription?.toString()?.takeIf(String::isNotBlank),
            selected = node.isSelected,
            clickable = node.isClickable,
            editable = node.isEditable,
            goesDown = AccessibilityAction.ACTION_SCROLL_FORWARD in node.actionList,
            goesUp = AccessibilityAction.ACTION_SCROLL_BACKWARD in node.actionList,
            window = window,
            row = row,
            left = place.left,
            right = place.right,
            hands = NodeHands(node, place),
        )
    }

    private inner class NodeHands(private val node: AccessibilityNodeInfo, private val place: Rect) : Hands {

        override fun pressRow(): Boolean {
            val row = generateSequence(node) { it.parent }.firstOrNull { it.isClickable } ?: return touch(place)
            return row.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }

        override fun write(text: String): Boolean = node.performAction(
            AccessibilityNodeInfo.ACTION_SET_TEXT,
            Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) },
        )

        override fun scroll(down: Boolean): Boolean = node.performAction(
            if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD,
        )
    }

    // Android 16 also knows "partly on", which no SIM switch uses.
    @Suppress("DEPRECATION")
    private fun AccessibilityNodeInfo.isOn(): Boolean = isChecked

    private fun touch(place: Rect): Boolean {
        val finger = Path().apply {
            moveTo(place.exactCenterX(), place.exactCenterY())
            // Android 17 takes a path without a line for an empty one and refuses it.
            lineTo(place.exactCenterX(), place.exactCenterY())
        }
        val tap = GestureDescription.StrokeDescription(finger, 0, ViewConfiguration.getTapTimeout().toLong())
        return dispatchGesture(GestureDescription.Builder().addStroke(tap).build(), null, null)
    }

    fun pixels(dp: Int): Int = (dp * resources.displayMetrics.density).toInt()

    /** Shows this app again, in place of the settings page. */
    fun comeBack() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
    }

    /** Gives the permission back, as if the user had switched it off in the accessibility settings. */
    fun switchOff() {
        runCatching { disableSelf() }
    }

    companion object {
        /** The apps those pages belong to: Samsung's call settings, and Android's own settings. */
        val PAGES = setOf("com.samsung.android.app.telephonyui", "com.android.settings")

        /** The part of the phone that asks whether to use wireless debugging on a Wi-Fi network. */
        private const val QUESTIONS = "com.android.systemui"

        private const val MOST_PIECES = 800

        private val _connected = MutableStateFlow<SimSwitchService?>(null)

        /** The running service. Null for a moment after the app starts, even if it is allowed. */
        val connected: StateFlow<SimSwitchService?> = _connected

        fun isAllowed(context: Context): Boolean = isListed(context, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)

        /** Holding both volume buttons switches this service on, because the user has chosen it for that. */
        fun hasShortcut(context: Context): Boolean = isListed(context, VOLUME_BUTTONS)

        private const val VOLUME_BUTTONS = "accessibility_shortcut_target_service"

        private fun isListed(context: Context, setting: String): Boolean {
            val own = ComponentName(context, SimSwitchService::class.java)
            // Apps may read both, but a phone maker could see that differently.
            val names = runCatching { Settings.Secure.getString(context.contentResolver, setting) }.getOrNull()
            return names.orEmpty().split(':').any { ComponentName.unflattenFromString(it) == own }
        }
    }
}
