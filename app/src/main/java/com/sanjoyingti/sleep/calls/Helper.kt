package com.sanjoyingti.sleep.calls

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import com.sanjoyingti.sleep.apps.CutRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import moe.shizuku.server.IRemoteProcess
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku
import java.util.concurrent.TimeUnit

/** How far Shizuku is on this phone. */
enum class HelperState {
    MISSING,

    /** Installed, but a version that breaks on this Android. */
    OLD,

    /** Installed, but not started since the phone was. */
    STOPPED,

    /** Running, but this app is not allowed to use it. */
    NOT_ALLOWED,
    READY,
}

/**
 * Shizuku, a free app that the user starts through Android's wireless debugging. It runs the phone's own
 * tools for apps that the user has allowed there, with the rights a computer has on the debugging cable.
 */
class Helper(private val context: Context) : Shell {

    private val _state = MutableStateFlow(HelperState.MISSING)
    val state: StateFlow<HelperState> = _state

    /** The user has said no in Shizuku. It then only asks again after the app was allowed on its own page. */
    var isRefused = false
        private set

    init {
        Shizuku.addBinderReceivedListenerSticky { look() }
        Shizuku.addBinderDeadListener { look() }
        Shizuku.addRequestPermissionResultListener { _, _ -> look() }
        look()
    }

    fun look() {
        val runs = Shizuku.pingBinder()
        val allowed = runs && runCatching { Shizuku.checkSelfPermission() }.getOrNull() == PackageManager.PERMISSION_GRANTED
        isRefused = runs && !allowed && runCatching { Shizuku.shouldShowRequestPermissionRationale() }.getOrDefault(false)
        _state.value = when {
            allowed -> HelperState.READY
            runs -> HelperState.NOT_ALLOWED
            else -> whenNotRunning()
        }
    }

    private fun whenNotRunning(): HelperState {
        val version = try {
            context.packageManager.getPackageInfo(PACKAGE, 0).longVersionCode
        } catch (_: PackageManager.NameNotFoundException) {
            return HelperState.MISSING
        }
        // Earlier ones end by themselves on Android 17, and fail in other ways on Android 16.
        return if (version < GOOD_FROM && Build.VERSION.SDK_INT >= 36) HelperState.OLD else HelperState.STOPPED
    }

    /** Shizuku puts the question to the user. */
    fun ask() {
        runCatching { Shizuku.requestPermission(0) }
    }

    /**
     * Shizuku starts the tool itself. It could also run a part of this app with its rights, but that fails on
     * Android 17.
     */
    override suspend fun run(command: List<String>): String = withContext(Dispatchers.IO) {
        val binder = Shizuku.getBinder() ?: throw Refused("Shizuku has stopped")
        try {
            val process = IShizukuService.Stub.asInterface(binder).newProcess(command.toTypedArray(), null, null)
            printed(process)
        } catch (mistake: RemoteException) {
            throw Refused("Shizuku has stopped: ${mistake.message}")
        } catch (mistake: SecurityException) {
            throw Refused("Shizuku does not allow it: ${mistake.message}")
        } catch (mistake: IllegalStateException) {
            throw Refused("Shizuku could not run it: ${mistake.message}")
        }
    }

    private suspend fun printed(process: IRemoteProcess): String = coroutineScope {
        // At the same time, because a tool waits when nobody reads what it says.
        val said = async { process.inputStream.text() }
        val complained = async { process.errorStream.text() }
        if (!process.waitForTimeout(PATIENCE, TimeUnit.MILLISECONDS.name)) process.destroy()
        said.await() + complained.await()
    }

    private fun ParcelFileDescriptor.text(): String =
        ParcelFileDescriptor.AutoCloseInputStream(this).bufferedReader().use { it.readText() }

    companion object {
        const val PACKAGE = CutRules.SHIZUKU

        /** The version code of 13.6.0. */
        private const val GOOD_FROM = 1086L

        /** Straight from Shizuku's own releases, so the download starts at once. */
        const val DOWNLOAD =
            "https://github.com/RikkaApps/Shizuku/releases/download/v13.6.0/shizuku-v13.6.0.r1086.2650830c-release.apk"

        private const val PATIENCE = 20_000L
    }
}
