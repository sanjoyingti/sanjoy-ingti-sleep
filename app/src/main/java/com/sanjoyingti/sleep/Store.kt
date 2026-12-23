package com.sanjoyingti.sleep

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What a caller hears while phone calls are stopped. */
enum class CallMode {
    /** Every call is declined. */
    BUSY,

    /** The Jio SIM stays on for the internet, but cannot be reached for calls. */
    NOT_REACHABLE,

    /** Every SIM is off. */
    SWITCHED_OFF,
}

/** Where the app's own access point stands, see [com.sanjoyingti.sleep.calls.AccessPoint.QUIET]. */
enum class QuietPoint {
    /** The phone's list is as it was before. */
    GONE,

    /** It may be on the list. */
    TOUCHED,

    /** It is the one the Jio SIM is to go by. */
    SELECTED,
}

data class State(
    /** Apps are cut off from the internet. */
    val appsCut: Boolean = false,
    /** Apps that keep internet, or null until the user changes the list. */
    val allowed: Set<String>? = null,

    /** Phone calls are stopped. */
    val callsStopped: Boolean = false,
    val callMode: CallMode = CallMode.BUSY,

    /** SIMs the app switched off, by slot, in the order to switch them on again. */
    val simsOff: List<Int> = emptyList(),
    /** SIMs whose switch on the SIM page is off, while Android's own list still has them. */
    val offByPage: Set<Int> = emptySet(),
    /** The SIM that was used for mobile data before that. */
    val dataSlot: Int? = null,
    /** Names of the SIMs seen so far, so a SIM that is off can still be named. */
    val lineNames: Map<Int, String> = emptyMap(),

    val quietPoint: QuietPoint = QuietPoint.GONE,
    /** Name of the access point that was selected before. */
    val oldPoint: String = "",
    /** Another access point was selected, and the SIM goes by the one before until it connects anew. */
    val reconnect: Boolean = false,
    /** When somebody last got through to the Jio SIM although it should not be reachable, or 0. */
    val jioCallAt: Long = 0,

    /** SIMs that version 1.0 made pass their calls on, which the network does until told to stop. */
    val oldDiverts: Set<Int> = emptySet(),

    val askedNotifications: Boolean = false,
) {
    val wantsSimsOff: Boolean get() = callsStopped && callMode == CallMode.SWITCHED_OFF
    val wantsQuiet: Boolean get() = callsStopped && callMode == CallMode.NOT_REACHABLE
    val isQuiet: Boolean
        get() = wantsQuiet && quietPoint == QuietPoint.SELECTED && !reconnect && simsOff.isEmpty()
}

class Store(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("sleep", Context.MODE_PRIVATE)

    init {
        leaveVersion1Behind()
    }

    private val _state = MutableStateFlow(read())
    val state: StateFlow<State> = _state

    val now: State get() = _state.value

    @Synchronized
    fun update(change: State.() -> State) {
        val next = _state.value.change()
        if (next == _state.value) return
        write(next)
        _state.value = next
    }

    private fun read() = State(
        appsCut = prefs.getBoolean("appsCut", false),
        allowed = prefs.getStringSet("allowed", null)?.toSet(),
        callsStopped = prefs.getBoolean("callsStopped", false),
        callMode = CallMode.entries.firstOrNull { it.name == prefs.getString("callMode", null) }
            ?: CallMode.BUSY,
        simsOff = slots("simsOff"),
        offByPage = slots("offByPage").toSet(),
        dataSlot = prefs.getInt("dataSlot", -1).takeIf { it >= 0 },
        lineNames = prefs.getStringSet("lineNames", emptySet()).orEmpty()
            .mapNotNull { entry ->
                val slot = entry.substringBefore(':').toIntOrNull() ?: return@mapNotNull null
                slot to entry.substringAfter(':')
            }.toMap(),
        quietPoint = QuietPoint.entries.firstOrNull { it.name == prefs.getString("quietPoint", null) }
            ?: QuietPoint.GONE,
        oldPoint = prefs.getString("oldPoint", null).orEmpty(),
        reconnect = prefs.getBoolean("reconnect", false),
        jioCallAt = prefs.getLong("jioCallAt", 0),
        oldDiverts = slots("oldDiverts").toSet(),
        askedNotifications = prefs.getBoolean("askedNotifications", false),
    )

    private fun write(s: State) = prefs.edit {
        putBoolean("appsCut", s.appsCut)
        if (s.allowed == null) remove("allowed") else putStringSet("allowed", s.allowed)
        putBoolean("callsStopped", s.callsStopped)
        putString("callMode", s.callMode.name)
        putString("simsOff", s.simsOff.joinToString(","))
        putString("offByPage", s.offByPage.joinToString(","))
        putInt("dataSlot", s.dataSlot ?: -1)
        putStringSet("lineNames", s.lineNames.map { (slot, name) -> "$slot:$name" }.toSet())
        putString("quietPoint", s.quietPoint.name)
        putString("oldPoint", s.oldPoint)
        putBoolean("reconnect", s.reconnect)
        putLong("jioCallAt", s.jioCallAt)
        putString("oldDiverts", s.oldDiverts.joinToString(","))
        putBoolean("askedNotifications", s.askedNotifications)
    }

    /**
     * Version 1.0 reached "switched off" by passing one SIM's calls on to the other. That way is
     * gone, but what it changed has to be undone: the network goes on passing calls on, and a SIM
     * may still be off.
     */
    private fun leaveVersion1Behind() {
        if ("diverts" !in prefs) return
        val offSlot = prefs.getInt("planOffSlot", -1)
        prefs.edit {
            putString("oldDiverts", prefs.getStringSet("diverts", emptySet()).orEmpty().joinToString(","))
            if (prefs.getBoolean("engaged", false) && offSlot >= 0) putString("simsOff", "$offSlot")
            if (prefs.getString("callMode", null) == CallMode.SWITCHED_OFF.name) putBoolean("callsStopped", false)
            OLD_KEYS.forEach(::remove)
        }
    }

    private fun slots(key: String): List<Int> =
        prefs.getString(key, null).orEmpty().split(',').mapNotNull(String::toIntOrNull)

    private companion object {
        val OLD_KEYS =
            listOf("planTarget", "planOffSlot", "engaged", "diverts", "confirmed", "removing", "keepDiverts")
    }
}
