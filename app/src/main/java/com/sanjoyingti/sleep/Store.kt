package com.sanjoyingti.sleep

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What a caller hears while phone calls are stopped. */
enum class CallMode { BUSY, SWITCHED_OFF }

/**
 * How "switched off" is done on this phone.
 *
 * @property offSlot the SIM slot the user turns off, or null when every SIM passes its calls on.
 * @property target the number the remaining SIMs pass their calls to.
 */
data class OffPlan(val offSlot: Int?, val target: String)

data class State(
    /** Apps are cut off from the internet. */
    val appsCut: Boolean = false,
    /** Apps that keep internet, or null until the user changes the list. */
    val allowed: Set<String>? = null,

    /** Phone calls are stopped. */
    val callsStopped: Boolean = false,
    val callMode: CallMode = CallMode.BUSY,

    val plan: OffPlan? = null,
    /** "Switched off" was started and the lines are not yet back to normal. */
    val engaged: Boolean = false,
    /** Slots a divert code was dialled for and not taken back yet. */
    val diverts: Set<Int> = emptySet(),
    /** Slots where the user told us the phone confirmed the divert. */
    val confirmed: Set<Int> = emptySet(),
    /** Slots the code that ends the divert was dialled for. */
    val removing: Set<Int> = emptySet(),
    /**
     * The divert stays on while calls are back to normal. Both SIMs are in this phone, so passed-on
     * calls still ring here, and next time only the other SIM has to be turned off.
     */
    val keepDiverts: Boolean = false,
    /** Names of the SIMs seen so far, so a SIM that is off can still be named. */
    val lineNames: Map<Int, String> = emptyMap(),

    val askedNotifications: Boolean = false,
)

class Store(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("sleep", Context.MODE_PRIVATE)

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
        plan = prefs.getString("planTarget", null)?.let { target ->
            OffPlan(prefs.getInt("planOffSlot", -1).takeIf { it >= 0 }, target)
        },
        engaged = prefs.getBoolean("engaged", false),
        diverts = slots("diverts"),
        confirmed = slots("confirmed"),
        removing = slots("removing"),
        keepDiverts = prefs.getBoolean("keepDiverts", false),
        lineNames = prefs.getStringSet("lineNames", emptySet()).orEmpty()
            .mapNotNull { entry ->
                val slot = entry.substringBefore(':').toIntOrNull() ?: return@mapNotNull null
                slot to entry.substringAfter(':')
            }.toMap(),
        askedNotifications = prefs.getBoolean("askedNotifications", false),
    )

    private fun write(s: State) = prefs.edit {
        putBoolean("appsCut", s.appsCut)
        if (s.allowed == null) remove("allowed") else putStringSet("allowed", s.allowed)
        putBoolean("callsStopped", s.callsStopped)
        putString("callMode", s.callMode.name)
        if (s.plan == null) {
            remove("planTarget")
            remove("planOffSlot")
        } else {
            putString("planTarget", s.plan.target)
            putInt("planOffSlot", s.plan.offSlot ?: -1)
        }
        putBoolean("engaged", s.engaged)
        putStringSet("diverts", s.diverts.map(Int::toString).toSet())
        putStringSet("confirmed", s.confirmed.map(Int::toString).toSet())
        putStringSet("removing", s.removing.map(Int::toString).toSet())
        putBoolean("keepDiverts", s.keepDiverts)
        putStringSet("lineNames", s.lineNames.map { (slot, name) -> "$slot:$name" }.toSet())
        putBoolean("askedNotifications", s.askedNotifications)
    }

    private fun slots(key: String): Set<Int> =
        prefs.getStringSet(key, emptySet()).orEmpty().mapNotNull(String::toIntOrNull).toSet()
}
