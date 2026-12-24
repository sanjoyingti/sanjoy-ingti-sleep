package com.sanjoyingti.sleep

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.sanjoyingti.sleep.apps.CutoffService
import com.sanjoyingti.sleep.calls.Cutter

/** Puts everything back the way it was after the phone restarts or the app is updated. */
class StartupReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val expected = intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        if (!expected) return

        // A restart connects the SIMs anew.
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) context.store.update { copy(reconnect = false) }
        Cutter.noticeRestart(context)?.let { Status.notice(context, "The phone has restarted", it) }

        CutoffService.resume(context)
        Status.refreshCalls(context)
        HelperJob.schedule(context)
    }
}
