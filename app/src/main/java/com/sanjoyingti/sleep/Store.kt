package com.sanjoyingti.sleep

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.sanjoyingti.sleep.calls.Point
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What a caller hears while phone calls are stopped. */
enum class CallMode {
    /** Every call is declined. */
    BUSY,

    /** The Jio SIM is off, or only its calls are cut. See [State.keepsInternet]. */
    NOT_REACHABLE,

    /** Every SIM is off. */
    SWITCHED_OFF,
}

/**
 * Where the access point stands that version 1.2 made to keep calls out of Jio. Samsung's phones do not go by
 * it for calls, so it is not made any more, but on a phone that still has it, it has to go.
 */
enum class QuietPoint {
    /** The phone's list is as it was before. */
    GONE,

    /** It may be on the list. */
    TOUCHED,

    /** It is the one the Jio SIM goes by. */
    SELECTED,
}

/**
 * The access point for calls is closed, or is being closed.
 *
 * @property before the entries that were changed for that, as they were.
 * @property isComplete all of it went through.
 * @property sawLine the app could see the phone's connection for calls before that.
 */
data class Closed(val before: List<Point>, val isComplete: Boolean, val sawLine: Boolean)

/**
 * The phone's service for calls was taken away from Android, which lasts until the phone restarts.
 *
 * @property starts how often the phone had been started by then.
 * @property at when that was, in milliseconds since 1970.
 */
data class Unbound(val slot: Int, val starts: Int, val at: Long)

data class State(
    /** Apps are cut off from the internet. */
    val appsCut: Boolean = false,
    /** Apps that keep internet, or null until the user changes the list. */
    val allowed: Set<String>? = null,

    /** Phone calls are stopped. */
    val callsStopped: Boolean = false,
    val callMode: CallMode = CallMode.BUSY,
    /** "Not reachable" cuts only the calls to Jio, and its internet goes on. Otherwise the SIM goes off. */
    val keepsInternet: Boolean = false,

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

    val closed: Closed? = null,
    val unbound: Unbound? = null,
    /** Calls are cut in the stronger way, because the gentle one was not enough. */
    val stronger: Boolean = false,
    /** The phone restarted by itself with the stronger way, so that is not used any more. */
    val strongerFailed: Boolean = false,
    /** What a call from another phone showed about cutting only the calls, or null before that. */
    val cutWorks: Boolean? = null,
    /** The user has read what else does not work while calls are cut. */
    val knowsCut: Boolean = false,
    /** Shizuku has worked on this phone before, so it only has to be started again. */
    val hadHelper: Boolean = false,

    /** SIMs that version 1.0 made pass their calls on, which the network does until told to stop. */
    val oldDiverts: Set<Int> = emptySet(),

    val askedNotifications: Boolean = false,
) {
    val wantsSimsOff: Boolean get() = callsStopped && callMode == CallMode.SWITCHED_OFF
    val wantsJioOff: Boolean get() = callsStopped && callMode == CallMode.NOT_REACHABLE && !keepsInternet

    /** Jio stays on, and only its calls are to be cut. */
    val wantsCallsCut: Boolean get() = callsStopped && callMode == CallMode.NOT_REACHABLE && keepsInternet

    /** Something was changed on the phone to cut calls, and it is not undone yet. */
    val hasCut: Boolean get() = closed != null || unbound != null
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

    /** Waits until everything is on the disk, for when the phone may go down any moment. */
    fun flush() = prefs.edit(commit = true) {}

    private fun read() = State(
        appsCut = prefs.getBoolean("appsCut", false),
        allowed = prefs.getStringSet("allowed", null)?.toSet(),
        callsStopped = prefs.getBoolean("callsStopped", false),
        callMode = CallMode.entries.firstOrNull { it.name == prefs.getString("callMode", null) }
            ?: CallMode.BUSY,
        keepsInternet = prefs.getBoolean("keepsInternet", false),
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
        closed = prefs.getString("closed", null)?.let { text ->
            Closed(
                before = text.lines().mapNotNull(::point),
                isComplete = prefs.getBoolean("closedComplete", false),
                sawLine = prefs.getBoolean("closedSawLine", false),
            )
        },
        unbound = prefs.getString("unbound", null)?.split(' ')?.mapNotNull(String::toLongOrNull)
            ?.takeIf { it.size == 3 }?.let { (slot, starts, at) -> Unbound(slot.toInt(), starts.toInt(), at) },
        stronger = prefs.getBoolean("stronger", false),
        strongerFailed = prefs.getBoolean("strongerFailed", false),
        cutWorks = if ("cutWorks" in prefs) prefs.getBoolean("cutWorks", false) else null,
        knowsCut = prefs.getBoolean("knowsCut", false),
        hadHelper = prefs.getBoolean("hadHelper", false),
        oldDiverts = slots("oldDiverts").toSet(),
        askedNotifications = prefs.getBoolean("askedNotifications", false),
    )

    private fun write(s: State) = prefs.edit {
        putBoolean("appsCut", s.appsCut)
        if (s.allowed == null) remove("allowed") else putStringSet("allowed", s.allowed)
        putBoolean("callsStopped", s.callsStopped)
        putString("callMode", s.callMode.name)
        putBoolean("keepsInternet", s.keepsInternet)
        putString("simsOff", s.simsOff.joinToString(","))
        putString("offByPage", s.offByPage.joinToString(","))
        putInt("dataSlot", s.dataSlot ?: -1)
        putStringSet("lineNames", s.lineNames.map { (slot, name) -> "$slot:$name" }.toSet())
        putString("quietPoint", s.quietPoint.name)
        putString("oldPoint", s.oldPoint)
        putBoolean("reconnect", s.reconnect)
        putString("closed", s.closed?.before?.joinToString("\n", transform = ::text))
        putBoolean("closedComplete", s.closed?.isComplete == true)
        putBoolean("closedSawLine", s.closed?.sawLine == true)
        putString("unbound", s.unbound?.run { "$slot $starts $at" })
        putBoolean("stronger", s.stronger)
        putBoolean("strongerFailed", s.strongerFailed)
        if (s.cutWorks == null) remove("cutWorks") else putBoolean("cutWorks", s.cutWorks)
        putBoolean("knowsCut", s.knowsCut)
        putBoolean("hadHelper", s.hadHelper)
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

    private fun text(p: Point) = listOf(p.id, p.networks, p.edited, p.apn, p.types, p.name).joinToString("\t")

    private fun point(text: String): Point? {
        val parts = text.split('\t').takeIf { it.size >= 6 } ?: return null
        return Point(
            id = parts[0].toLongOrNull() ?: return null,
            networks = parts[1].toLongOrNull() ?: return null,
            edited = parts[2].toIntOrNull() ?: return null,
            apn = parts[3],
            types = parts[4],
            name = parts.drop(5).joinToString("\t"),
        )
    }

    private companion object {
        val OLD_KEYS =
            listOf("planTarget", "planOffSlot", "engaged", "diverts", "confirmed", "removing", "keepDiverts")
    }
}
