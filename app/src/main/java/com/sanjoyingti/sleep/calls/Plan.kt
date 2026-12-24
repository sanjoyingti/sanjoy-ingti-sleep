package com.sanjoyingti.sleep.calls

import com.sanjoyingti.sleep.QuietPoint
import com.sanjoyingti.sleep.State

/** One thing to do on the phone's own settings pages. */
enum class Errand {
    /** Has the phone's wireless debugging start the app's helper. */
    SET_UP,
    RESTORE_ACCESS_POINT,
    SIMS_OFF,
    SIMS_ON,
}

/** Works out what comes next from how things stand, so it can take over at any point, even after a restart. */
object Plan {

    /**
     * The access point that version 1.2 made has to go by way of the phone's settings pages. When only calls
     * are to be cut, [Cutter] sees to that and needs no pages.
     */
    fun hasPoint(state: State): Boolean = state.quietPoint != QuietPoint.GONE && !state.wantsCallsCut

    private fun hasToReconnect(state: State): Boolean = state.reconnect && !state.wantsCallsCut

    private fun isJio(state: State, slot: Int): Boolean = state.lineNames[slot]?.let(Carriers::isJio) == true

    /** Which of these SIMs are to be off. */
    fun wantedOff(state: State, slots: Collection<Int>): Set<Int> = when {
        state.wantsSimsOff -> slots.toSet()
        state.wantsJioOff -> slots.filter { isJio(state, it) }.toSet()
        else -> emptySet()
    }

    /** The SIMs the app switched off that are to be on now, in the order to switch them on. */
    fun wantedOn(state: State): List<Int> {
        // The access points of a SIM can only be opened while the SIM is on.
        if (hasPoint(state)) return state.simsOff
        val off = wantedOff(state, state.simsOff)
        return state.simsOff.filter { it !in off }
    }

    /**
     * When the SIM for mobile data goes off while another one is on, Android gives that job to the other one
     * and does not give it back by itself. But the first SIM that comes on while all are off gets it. So
     * before the mobile data SIM comes back, the others go off for a moment.
     */
    private fun makesRoom(state: State, simsOn: Set<Int>): Boolean =
        state.dataSlot != null && state.dataSlot in wantedOn(state) && simsOn.isNotEmpty()

    /**
     * The SIMs that go off in [Errand.SIMS_OFF], in the order to switch them off.
     *
     * @param data the slot of the SIM for mobile data now.
     */
    fun toSwitchOff(state: State, simsOn: Set<Int>, data: Int?): List<Int> {
        val all = Steps.orderOff(simsOn, data)
        val off = wantedOff(state, simsOn)
        if (off.isNotEmpty()) return all.filter { it in off }
        if (makesRoom(state, simsOn)) return all
        // Only Jio has to connect anew. As the mobile data SIM it needs room as well when it comes back.
        val jio = all.filter { isJio(state, it) }
        return if (data in jio) all else jio
    }

    /** These SIMs are about to go off. It is written down which ones have to come back, and in which order. */
    fun noteDown(state: State, goingOff: List<Int>, data: Int?): State {
        val before = if (state.simsOff.isEmpty()) data else state.dataSlot
        return state.copy(simsOff = Steps.orderOn(goingOff + state.simsOff, before), dataSlot = before)
    }

    /** Forgets the SIMs that have to come back and are on already, because the user has seen to it by hand. */
    fun settle(state: State, simsOn: Set<Int>): State {
        val back = wantedOn(state).filter { it in simsOn }
        return state.copy(simsOff = state.simsOff - back.toSet())
    }

    /**
     * @param simsOn slots of the SIMs that are on.
     * @return null when the phone is as the user wants it.
     */
    fun next(state: State, simsOn: Set<Int>): Errand? {
        val hasPoint = hasPoint(state)
        return when {
            state.settingUp -> Errand.SET_UP
            hasPoint && state.simsOff.isEmpty() -> Errand.RESTORE_ACCESS_POINT
            // A SIM goes by its old access point again only after it has connected anew.
            !hasPoint && (hasToReconnect(state) || wantedOff(state, simsOn).isNotEmpty()) -> Errand.SIMS_OFF
            makesRoom(state, simsOn) -> Errand.SIMS_OFF
            wantedOn(state).isNotEmpty() -> Errand.SIMS_ON
            else -> null
        }
    }

    /** Something the app has changed on the phone still has to be put right before calls come in again. */
    fun isComingBack(state: State): Boolean =
        !state.wantsSimsOff && !state.wantsJioOff &&
            (hasPoint(state) || hasToReconnect(state) || state.simsOff.isNotEmpty())
}
