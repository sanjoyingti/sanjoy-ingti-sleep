package com.sanjoyingti.sleep.apps

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.core.content.ContextCompat
import com.sanjoyingti.sleep.R
import com.sanjoyingti.sleep.Status
import com.sanjoyingti.sleep.store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Cuts apps off from the internet.
 *
 * Android has one way for a normal app to do this: a VPN. This one leads nowhere. The apps to cut
 * off are routed into it and everything they send is dropped on the phone. Browsers are not routed
 * into it at all, so they use Wi-Fi directly, at full speed.
 */
class CutoffService : VpnService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var building: Job? = null

    /**
     * Open for as long as apps are cut off. Closing it gives them internet again. Only touched in
     * the synchronized functions below.
     */
    private var wall: ParcelFileDescriptor? = null

    /** An app installed while apps are cut off has to be cut off too. */
    private val packageChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_PACKAGE_REMOVED &&
                intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
            ) return
            build(settle = 1_500)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val changes = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        }
        ContextCompat.registerReceiver(
            this,
            packageChanges,
            changes,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        scope.launch {
            store.state.map { it.allowed }.distinctUntilChanged().drop(1).collect { build() }
        }
        scope.launch {
            store.state.map { it.appsCut }.distinctUntilChanged().drop(1).collect { wanted ->
                if (!wanted) finish()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(
            Status.APPS_ID,
            Status.appsNotification(this),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED,
        )
        if (!store.now.appsCut) {
            finish()
            return START_NOT_STICKY
        }
        if (!up.value) build()
        return START_STICKY
    }

    private fun build(settle: Long = 0) {
        building?.cancel()
        building = scope.launch {
            delay(settle)
            if (!store.now.appsCut) return@launch
            val next = runCatching { raise() }
                .onFailure { Log.w(TAG, "Could not cut off apps", it) }
                .getOrNull()
            if (next == null) giveUp() else stand(next)
        }
    }

    /** @return null when Android no longer allows this app to set up the VPN. */
    private fun raise(): ParcelFileDescriptor? {
        val builder = Builder()
            .setSession(getString(R.string.app_name))
            .setConfigureIntent(Status.openApp(this))
            // Private addresses that are never used for anything.
            .addAddress("10.111.0.1", 32)
            .addAddress("fd00:5a:1::1", 128)
            .addRoute("0.0.0.0", 0)
            .addRoute("::", 0)
            .setMtu(1500)

        var count = 0
        for (pkg in AppCatalog(this).toCut(store.now.allowed)) {
            try {
                builder.addAllowedApplication(pkg)
                count++
            } catch (_: PackageManager.NameNotFoundException) {
                // Uninstalled a moment ago.
            }
        }
        // With an empty list Android would route every app into the wall, browsers included.
        if (count == 0) builder.addAllowedApplication(packageName)

        // Nothing ever reads from the wall: Android's own small queue fills up and drops the rest.
        return builder.establish()
    }

    @Synchronized
    private fun stand(next: ParcelFileDescriptor) {
        if (!store.now.appsCut) {
            next.closeQuietly()
            return
        }
        // Android already moved the apps to the new wall, so they never get a gap to slip through.
        wall?.closeQuietly()
        wall = next
        up.value = true
    }

    @Synchronized
    private fun finish() {
        wall?.closeQuietly()
        wall = null
        up.value = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun giveUp() {
        store.update { copy(appsCut = false) }
        Status.notice(
            this,
            "Apps could not be cut off",
            "Android did not allow the VPN. Open the app and switch it on again.",
        )
    }

    /** Another VPN app took over, or the user disconnected this one in Android's settings. */
    override fun onRevoke() {
        store.update { copy(appsCut = false) }
        Status.notice(
            this,
            "Apps have internet again",
            "The VPN was switched off, or another VPN app took its place.",
        )
    }

    override fun onDestroy() {
        unregisterReceiver(packageChanges)
        scope.cancel()
        finish()
        super.onDestroy()
    }

    private fun ParcelFileDescriptor.closeQuietly() {
        runCatching { close() }
    }

    companion object {
        private const val TAG = "CutoffService"

        private val up = MutableStateFlow(false)

        /** True while the wall is really standing, not just switched on. */
        val isUp: StateFlow<Boolean> = up

        /** Needs [VpnService.prepare] to have been approved. */
        fun start(context: Context) {
            context.store.update { copy(appsCut = true) }
            context.startForegroundService(Intent(context, CutoffService::class.java))
        }

        /** The running service notices that it is no longer wanted and takes the wall down. */
        fun stop(context: Context) {
            context.store.update { copy(appsCut = false) }
        }

        /** Raises the wall again if it was up before the phone restarted. */
        fun resume(context: Context) {
            if (!context.store.now.appsCut || up.value) return
            if (prepare(context) == null) {
                context.startForegroundService(Intent(context, CutoffService::class.java))
            } else {
                context.store.update { copy(appsCut = false) }
                Status.notice(
                    context,
                    "Apps have internet again",
                    "Android needs you to switch the cut-off on once more.",
                )
            }
        }
    }
}
