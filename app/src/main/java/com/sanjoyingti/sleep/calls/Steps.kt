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

    /** @property sent the code went out, but the network has not confirmed it yet. */
    data class Divert(
        override val slot: Int,
        override val name: String,
        val target: String,
        val sent: Boolean,
        override val done: Boolean,
    ) : Step

    data class RemoveDivert(
        override val slot: Int,
        override val name: String,
        val sent: Boolean,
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

    /** Everything needed before calls come in as normal again. */
    fun comingBack(plan: OffPlan, lines: List<Line>, state: State): List<Step> {
        val diverts = lines.filter { it.slot in state.diverts }.map { line ->
            val sent = line.slot in state.removing
            Step.RemoveDivert(
                slot = line.slot,
                name = line.name,
                sent = sent,
                done = sent && line.diverted != true,
            )
        }
        val simOn = lines.filter { it.slot == plan.offSlot }.map { line ->
            Step.TurnSimOn(line.slot, line.name, done = line.on)
        }
        return diverts + simOn
    }
}
