package com.sanjoyingti.sleep.calls

import com.sanjoyingti.sleep.QuietPoint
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

/** @property use the app's own access point is wanted, or else the one that was there before. */
data class PointStep(val use: Boolean, override val done: Boolean, override val underWay: Boolean) : Step

/** The Jio SIM connects anew, because it only goes by another access point from then on. */
data class ReconnectStep(override val done: Boolean, override val underWay: Boolean) : Step

/** Works out what is left from how things stand, so the list can never drift from it. */
object Steps {

    /** @param lines empty when the app may not look at the SIMs. */
    fun of(state: State, lines: List<Line>, underWay: Boolean): List<Step> = when {
        lines.isEmpty() -> emptyList()
        state.wantsSimsOff -> pointBack(state, underWay) + lines.map { SimStep(it, turnOn = false, underWay) }
        state.wantsQuiet -> {
            val isSelected = state.quietPoint == QuietPoint.SELECTED
            listOf(PointStep(use = true, isSelected, underWay)) + simsBack(state, lines, underWay).ifEmpty {
                listOf(ReconnectStep(isSelected && !state.reconnect, underWay))
            }
        }
        else -> pointBack(state, underWay) + when {
            state.quietPoint != QuietPoint.GONE || state.reconnect -> listOf(ReconnectStep(done = false, underWay))
            else -> simsBack(state, lines, underWay)
        }
    }

    private fun pointBack(state: State, underWay: Boolean): List<Step> =
        if (state.quietPoint == QuietPoint.GONE && !state.reconnect) emptyList()
        else listOf(PointStep(use = false, done = state.quietPoint == QuietPoint.GONE, underWay))

    /** Only the SIMs the app switched off. One that was off before stays off. */
    private fun simsBack(state: State, lines: List<Line>, underWay: Boolean): List<SimStep> =
        lines.filter { it.slot in state.simsOff }.map { SimStep(it, turnOn = true, underWay) }

    /**
     * The mobile data SIM goes off last and comes back first. While it is the only SIM that is on,
     * Android has no reason to give its jobs to the other one.
     */
    fun orderOff(on: Collection<Int>, dataSlot: Int?): List<Int> = on.sorted().sortedBy { it == dataSlot }
}
