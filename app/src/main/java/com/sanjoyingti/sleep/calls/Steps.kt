package com.sanjoyingti.sleep.calls

import com.sanjoyingti.sleep.State

/** One SIM, as far as this app needs to know it. */
data class Line(
    val slot: Int,
    val name: String,
    val on: Boolean,
)

/** Something on the way to what the user wants. */
sealed interface Step {
    val done: Boolean

    /** The app is working on it right now. */
    val underWay: Boolean
}

/** One SIM on its way off or on again. */
data class SimStep(val line: Line, val turnOn: Boolean, override val underWay: Boolean) : Step {
    override val done: Boolean get() = line.on == turnOn
}

/** The access point that version 1.2 made goes, and the one from before comes back. */
data class PointStep(override val done: Boolean, override val underWay: Boolean) : Step

/** The Jio SIM connects anew, because it only goes by another access point from then on. */
data class ReconnectStep(override val done: Boolean, override val underWay: Boolean) : Step

/** Only the calls to Jio are cut, or let in again. */
data class CutStep(val cutting: Boolean, override val done: Boolean, override val underWay: Boolean) : Step

/** Works out what is left from how things stand, so the list can never drift from it. */
object Steps {

    /** @param lines empty when the app may not look at the SIMs. */
    fun of(state: State, lines: List<Line>, underWay: Boolean): List<Step> {
        if (lines.isEmpty()) return emptyList()
        val hasPoint = Plan.hasPoint(state)
        val off = Plan.wantedOff(state, lines.map { it.slot })
        // Only the SIMs the app switched off come back. One that was off before stays off.
        val on = Plan.wantedOn(state).filter { it !in off }

        val point = if (hasPoint || state.reconnect && !state.wantsCallsCut) listOf(PointStep(done = !hasPoint, underWay)) else emptyList()
        if (off.isEmpty() && point.isNotEmpty()) return point + ReconnectStep(done = false, underWay)
        return point +
            lines.filter { it.slot in off }.map { SimStep(it, turnOn = false, underWay) } +
            lines.filter { it.slot in on }.map { SimStep(it, turnOn = true, underWay) }
    }

    /**
     * The mobile data SIM goes off last. While it is the only SIM that is on, Android has no reason to give
     * its jobs to the other one.
     */
    fun orderOff(slots: Collection<Int>, dataSlot: Int?): List<Int> = slots.sorted().sortedBy { it == dataSlot }

    /** And it comes back first, for the same reason. */
    fun orderOn(slots: Collection<Int>, dataSlot: Int?): List<Int> =
        slots.toSet().sorted().sortedByDescending { it == dataSlot }
}
