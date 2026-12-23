package com.sanjoyingti.sleep

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.sanjoyingti.sleep.apps.CutoffService
import com.sanjoyingti.sleep.calls.Cutter
import com.sanjoyingti.sleep.calls.Plan
import com.sanjoyingti.sleep.calls.Sims

/** The quiet reminders in the notification shade while something is switched on. */
object Status {

    const val APPS_ID = 1
    private const val CALLS_ID = 2
    private const val NOTICE_ID = 3

    private const val CHANNEL = "status"

    fun createChannel(context: Context) {
        val channel = NotificationChannel(
            CHANNEL,
            "What is switched on",
            NotificationManager.IMPORTANCE_LOW,
        ).apply { setShowBadge(false) }
        manager(context).createNotificationChannel(channel)
    }

    /** Shown for as long as apps are cut off. */
    fun appsNotification(context: Context): Notification =
        base(context, "Apps are cut off", "Only the apps you chose have internet.")
            .setOngoing(true)
            .addAction(
                action(context, "Give apps internet", NotificationActions.APPS_ON),
            )
            .build()

    /** Shows the reminder again after the user has allowed notifications. */
    fun refreshApps(context: Context) {
        if (CutoffService.isUp.value) post(context, APPS_ID, appsNotification(context))
    }

    /** Shows, updates or removes the reminder about phone calls. One at a time, so the last one is up to date. */
    @Synchronized
    fun refreshCalls(context: Context) {
        val state = context.store.now
        val isCutting = context.cutter.status.value is Cutter.Status.Working
        val notification = when {
            state.wantsCallsCut -> when {
                context.cutter.isCut(state) ->
                    base(context, "Calls to Jio are cut", "You can't make calls with Jio until you let them in again.")
                        .addAction(Notification.Action.Builder(null, "Let calls in", callsBack(context)).build())
                isCutting -> base(context, "Cutting calls to Jio", "This can take a minute.")
                else -> base(context, "Stop phone calls is on", "Open the app to finish.")
            }

            state.hasCut ->
                if (isCutting) base(context, "Letting calls to Jio in again", "This can take a minute.")
                else base(context, "Calls to Jio can't come in yet", "Open the app to finish.")

            state.wantsSimsOff || state.wantsJioOff -> {
                // Null means the app may not look, so nothing is claimed then.
                val on = Sims(context).slotsOn()
                when {
                    on == null || Plan.next(state, on) != null ->
                        base(context, "Stop phone calls is on", "Open the app to finish.")
                    state.wantsJioOff ->
                        base(context, "Jio is switched off", "No calls and no SMS to Jio until you let them in again.")
                            .addAction(Notification.Action.Builder(null, "Let calls in", callsBack(context)).build())
                    else ->
                        base(context, "Your SIMs are switched off", "No calls and no SMS until you switch them on again.")
                            .addAction(Notification.Action.Builder(null, "Switch them on", callsBack(context)).build())
                }
            }

            Plan.isComingBack(state) -> if (state.quietPoint == QuietPoint.GONE && !state.reconnect) {
                base(context, "A SIM is still switched off", "Open the app to switch it on again.")
            } else {
                base(context, "Calls to Jio can't come in yet", "Open the app to finish.")
            }

            state.callsStopped ->
                base(context, "Phone calls are stopped", "Callers hear that you're busy.")
                    .addAction(action(context, "Let calls in", NotificationActions.CALLS_ON))

            else -> {
                manager(context).cancel(CALLS_ID)
                return
            }
        }
        post(context, CALLS_ID, notification.setOngoing(true).build())
    }

    /** Tells the user about something that changed while the app was not open. */
    fun notice(context: Context, title: String, text: String) {
        post(context, NOTICE_ID, base(context, title, text).setAutoCancel(true).build())
    }

    private fun base(context: Context, title: String, text: String): Notification.Builder =
        Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_moon)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openApp(context))
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_STATUS)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)

    fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE,
    )

    /** This is done by pressing things on the screen, so it has to go through the app itself. */
    private fun callsBack(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        1,
        Intent(context, MainActivity::class.java)
            .setAction(MainActivity.LET_CALLS_IN)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE,
    )

    private fun action(context: Context, label: String, name: String): Notification.Action {
        val intent = Intent(context, NotificationActions::class.java).setAction(name)
        val pending = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        return Notification.Action.Builder(null, label, pending).build()
    }

    private fun post(context: Context, id: Int, notification: Notification) {
        val allowed = context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED || android.os.Build.VERSION.SDK_INT < 33
        if (allowed) manager(context).notify(id, notification)
    }

    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)
}

/** The buttons on the notifications. */
class NotificationActions : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            APPS_ON -> CutoffService.stop(context)
            CALLS_ON -> {
                context.store.update { copy(callsStopped = false) }
                Status.refreshCalls(context)
            }
        }
    }

    companion object {
        const val APPS_ON = "com.sanjoyingti.sleep.APPS_ON"
        const val CALLS_ON = "com.sanjoyingti.sleep.CALLS_ON"
    }
}
