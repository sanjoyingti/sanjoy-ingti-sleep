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

    /** Shows, updates or removes the reminder about phone calls. */
    fun refreshCalls(context: Context) {
        val state = context.store.now
        val notification = when {
            state.callsStopped && state.callMode == CallMode.BUSY ->
                base(context, "Phone calls are stopped", "Callers hear that you're busy.").apply {
                    // "Switched off" has steps on the screen to undo, so only "Busy" gets a button here.
                    if (!state.engaged) {
                        addAction(action(context, "Let calls in", NotificationActions.CALLS_ON))
                    }
                }

            // Whether the steps are done is only known while the app is open, so this does not claim it.
            state.callsStopped ->
                base(context, "Stop phone calls is on", "Callers hear \"switched off\" once its steps are done.")

            state.engaged ->
                base(context, "Phone calls are not fully back yet", "Open the app to finish.")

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
