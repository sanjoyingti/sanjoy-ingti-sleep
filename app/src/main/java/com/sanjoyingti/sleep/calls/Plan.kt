package com.sanjoyingti.sleep.calls

import com.sanjoyingti.sleep.QuietPoint
import com.sanjoyingti.sleep.State

/** One thing to do on the phone's own settings pages. */
enum class Errand { SET_ACCESS_POINT, RESTORE_ACCESS_POINT, SIMS_OFF, SIMS_ON }

/** Works out what comes next from how things stand, so it can take over at any point, even after a restart. */
object Plan {

    /**
     * @param simsOn slots of the SIMs that are on.
     * @return null when the phone is as the user wants it.
     */
    fun next(state: State, simsOn: Set<Int>): Errand? = when {
        state.quietPoint != state.wantedPoint -> when {
            // The access points of a SIM can only be opened while the SIM is on.
            state.simsOff.isNotEmpty() -> Errand.SIMS_ON
            state.wantsQuiet -> Errand.SET_ACCESS_POINT
            else -> Errand.RESTORE_ACCESS_POINT
        }

        // A SIM connects anew by going off and on again.
        state.reconnect -> Errand.SIMS_OFF
        state.wantsSimsOff -> Errand.SIMS_OFF.takeIf { simsOn.isNotEmpty() }
        state.simsOff.isNotEmpty() -> Errand.SIMS_ON
        else -> null
    }

    /** Something the app has changed on the phone still has to be put right before calls come in again. */
    fun isComingBack(state: State): Boolean =
        !state.wantsSimsOff && !state.wantsQuiet &&
            (state.quietPoint != QuietPoint.GONE || state.reconnect || state.simsOff.isNotEmpty())

    private val State.wantedPoint: QuietPoint get() = if (wantsQuiet) QuietPoint.SELECTED else QuietPoint.GONE
}
