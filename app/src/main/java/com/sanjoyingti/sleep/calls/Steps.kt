package com.sanjoyingti.sleep.calls

import com.sanjoyingti.sleep.State

/** One SIM, as far as this app needs to know it. */
data class Line(
    val slot: Int,
    val name: String,
    val on: Boolean,
)

/** One SIM on its way off or on again. */
data class SimStep(
    val line: Line,
    val turnOn: Boolean,
    /** The app is pressing the switches right now. */
    val underWay: Boolean,
) {
    val done: Boolean get() = line.on == turnOn
}

/** Works out what is left from what the phone reports, so the list can never drift from it. */
object Steps {

    fun switchingOff(lines: List<Line>, underWay: Boolean): List<SimStep> =
        lines.map { SimStep(it, turnOn = false, underWay) }

    /** Only the SIMs the app switched off. One that was off before stays off. */
    fun switchingOn(state: State, lines: List<Line>, underWay: Boolean): List<SimStep> =
        lines.filter { it.slot in state.simsOff }.map { SimStep(it, turnOn = true, underWay) }

    /**
     * The mobile data SIM goes off last and comes back first. While it is the only SIM that is on,
     * Android has no reason to give its jobs to the other one.
     */
    fun orderOff(on: Collection<Int>, dataSlot: Int?): List<Int> = on.sorted().sortedBy { it == dataSlot }
}
