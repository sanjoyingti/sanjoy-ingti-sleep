package com.sanjoyingti.sleep.calls

import android.telecom.Call
import android.telecom.CallScreeningService
import com.sanjoyingti.sleep.store

/**
 * Android asks this service about every incoming call before the phone rings. While calls are
 * stopped the answer is to decline, which the network passes on to the caller as "busy". That goes for
 * whatever still gets in when the phone is meant to be switched off or not reachable, too.
 */
class DeclineCallsService : CallScreeningService() {

    override fun onScreenCall(call: Call.Details) {
        val decline = call.callDirection == Call.Details.DIRECTION_INCOMING && store.now.callsStopped
        // Android does not say which SIM a call is for, but it does say which SIM is ringing.
        val sims = Sims(this)
        val throughJio = decline && store.now.isQuiet && sims.ringing()?.let { it == sims.jio()?.simSlotIndex } == true
        val response = CallResponse.Builder()
        if (decline) {
            response
                .setDisallowCall(true)
                .setRejectCall(true)
                // No missed-call alert. The call is still listed in the phone's own call history.
                .setSkipNotification(true)
        }
        respondToCall(call, response.build())
        if (throughJio) store.update { copy(jioCallAt = System.currentTimeMillis()) }
    }
}
