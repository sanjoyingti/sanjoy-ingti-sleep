package com.sanjoyingti.sleep.calls

import com.sanjoyingti.sleep.OffPlan
import com.sanjoyingti.sleep.State

/** One SIM, as far as this app needs to know it. */
data class Line(
    val slot: Int,
    /** Android's id for the SIM, or -1 while it is off. */
    val subId: Int,
    val name: String,
    val jio: Boolean,
    val on: Boolean,
    /** Whether the network says every call is passed on. Null when Android does not tell. */
    val diverted: Boolean?,
)

/** Something the user has to do, with whether it has been done. */
sealed interface Step {
    val slot: Int
    val name: String
    val done: Boolean

    /** @property sent the code was dialled, but the phone has not reported the divert yet. */
    data class Divert(
        override val slot: Int,
        override val name: String,
        val target: String,
        val sent: Boolean,
        override val done: Boolean,
    ) : Step

    /**
     * @property into the SIM in this phone that gets the calls, or null when they go elsewhere.
     * Only then can the divert be left on without missing calls.
     * @property kept the user chose to leave the divert on.
     * @property needsWord this phone does not report diverts, so only the user can tell.
     */
    data class RemoveDivert(
        override val slot: Int,
        override val name: String,
        val into: String?,
        val sent: Boolean,
        val kept: Boolean,
        val needsWord: Boolean,
        override val done: Boolean,
    ) : Step

    data class TurnSimOff(
        override val slot: Int,
        override val name: String,
        override val done: Boolean,
    ) : Step

    data class TurnSimOn(
        override val slot: Int,
        override val name: String,
        override val done: Boolean,
    ) : Step
}

/** Works out what is left to do from what the phone reports, so the list can never drift from it. */
object Steps {

    /** Everything needed before callers hear "switched off". */
    fun goingOff(plan: OffPlan, lines: List<Line>, state: State): List<Step> {
        val diverts = lines.filter { it.slot != plan.offSlot }.map { line ->
            val sent = line.slot in state.diverts && line.slot !in state.removing
            Step.Divert(
                slot = line.slot,
                name = line.name,
                target = plan.target,
                sent = sent,
                done = sent && (line.diverted == true || line.slot in state.confirmed),
            )
        }
        val simOff = lines.filter { it.slot == plan.offSlot }.map { line ->
            Step.TurnSimOff(line.slot, line.name, done = !line.on)
        }
        return diverts + simOff
    }

    /**
     * Everything needed before calls come in as normal again. The SIM comes first: once it is on,
     * passed-on calls ring on this phone too, and what is left is only tidying up.
     */
    fun comingBack(plan: OffPlan, lines: List<Line>, state: State): List<Step> {
        val offLine = lines.firstOrNull { it.slot == plan.offSlot }
        val simOn = listOfNotNull(offLine).map { line ->
            Step.TurnSimOn(line.slot, line.name, done = line.on)
        }
        val diverts = lines.filter { it.slot in state.diverts }.map { line ->
            val sent = line.slot in state.removing
            val needsWord = line.slot in state.confirmed
            val kept = state.keepDiverts && offLine != null
            Step.RemoveDivert(
                slot = line.slot,
                name = line.name,
                into = offLine?.name,
                sent = sent,
                kept = kept,
                needsWord = needsWord,
                done = kept || sent && line.diverted != true && !needsWord,
            )
        }
        return simOn + diverts
    }

    /**
     * Whether calls ring on this phone although some steps are left: the SIM is on, and the only
     * thing not undone yet is a divert into that same SIM.
     */
    fun ringsAlready(comingBack: List<Step>): Boolean =
        comingBack.isNotEmpty() &&
            comingBack.filterNot { it.done }.all { it is Step.RemoveDivert && it.into != null }

    /**
     * The SIM that should be off is passing its calls on. That happens when the phone dialled the
     * code with the wrong SIM.
     */
    fun wrongSim(plan: OffPlan, lines: List<Line>, state: State): Line? =
        lines.firstOrNull { it.slot == plan.offSlot && it.diverted == true }
            .takeIf { state.diverts.isNotEmpty() }
}
