package com.sanjoyingti.sleep.calls

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log
import androidx.core.content.edit
import com.sanjoyingti.sleep.BuildConfig
import com.sanjoyingti.sleep.debugging.DebuggingLine
import com.sanjoyingti.sleep.debugging.Identity
import com.sanjoyingti.sleep.debugging.Pairing
import com.sanjoyingti.sleep.debugging.Ports
import com.sanjoyingti.sleep.debugging.Rejected
import com.sanjoyingti.sleep.keeper.Keeper
import com.sanjoyingti.sleep.keeper.KeeperLine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.ServerSocket
import java.security.SecureRandom

/** How far the app is with its own helper. */
enum class HelperState {
    /** The phone's wireless debugging has to get to know this app first. [DebugPresser] sees to that. */
    NEW,

    /** The app can start it by itself, as soon as there is Wi-Fi. */
    STOPPED,
    STARTING,
    READY,
}

/**
 * Runs the phone's own tools for the app, with the rights that a computer has on the debugging cable.
 *
 * The phone's wireless debugging starts a [Keeper] for that. The keeper stays when wireless debugging is
 * switched off again and Wi-Fi is gone, until the phone restarts or USB debugging is switched off.
 */
class Helper(private val context: Context) : Shell {

    private val prefs = context.getSharedPreferences("helper", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val starting = Mutex()
    private val identity by lazy { Identity.from(File(context.filesDir, "debugging.key")) }
    val wifi = Wifi(context)

    /** Wireless debugging has taken this app in. It may forget it again. */
    private var isKnown: Boolean
        get() = prefs.getBoolean(KNOWN, false)
        set(value) = prefs.edit { putBoolean(KNOWN, value) }

    /** The app may switch wireless debugging on by itself, so nobody has to press anything. */
    private val mayStart: Boolean
        get() = isKnown && context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED

    private val _state = MutableStateFlow(if (mayStart) HelperState.STOPPED else HelperState.NEW)
    val state: StateFlow<HelperState> = _state

    val hasDeveloperOptions: Boolean
        get() = Settings.Global.getInt(context.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1

    init {
        look()
    }

    /** Someone may have stopped it. */
    fun look() {
        scope.launch { if (!starting.isLocked) lookNow() }
    }

    suspend fun isThere(): Boolean = withContext(Dispatchers.IO) { lookNow() }

    /** @return whether it runs. */
    private fun lookNow(): Boolean {
        var version = line()?.version()
        if (version != null && version != VERSION) version = renew()
        _state.value = when {
            version != null -> HelperState.READY
            mayStart -> HelperState.STOPPED
            else -> HelperState.NEW
        }
        return version != null
    }

    private fun line(): KeeperLine? = prefs.getString(SECRET, null)?.let { KeeperLine(prefs.getInt(PORT, 0), it) }

    /**
     * The app was updated, so the program of the old version makes room for that of the new one.
     *
     * @return the version that runs after that.
     */
    private fun renew(): String? {
        runCatching { line()?.ask(listOf(Keeper.RENEW, context.applicationInfo.sourceDir, VERSION)) }
        if (waitFor(VERSION::equals)) tellLast()
        return line()?.version()
    }

    private fun waitFor(version: (String?) -> Boolean): Boolean {
        repeat(80) { if (version(line()?.version())) return true else Thread.sleep(250) }
        return false
    }

    override suspend fun run(command: List<String>): String = withContext(Dispatchers.IO) {
        try {
            line()?.ask(command) ?: throw Refused("The helper was never started")
        } catch (problem: IOException) {
            throw Refused("The helper does not answer: ${problem.message}")
        }
    }

    /**
     * Whoever uninstalls the app while calls are cut would never get them back. So the keeper runs these commands
     * when the app is gone.
     */
    suspend fun keepForLast(commands: List<List<String>>) = withContext(Dispatchers.IO) {
        prefs.edit { putString(LAST, commands.joinToString("\n") { it.joinToString("\t") }) }
        tellLast()
    }

    private fun tellLast() {
        val commands = prefs.getString(LAST, null).orEmpty().lines().filter(String::isNotEmpty)
        runCatching { line()?.ask(listOf(Keeper.LAST) + commands) }.onFailure { Log.w(TAG, "The keeper was not told", it) }
    }

    /** Answers the code that the phone shows. */
    suspend fun pair(port: Int, code: String): Boolean = withContext(Dispatchers.IO) {
        try {
            Pairing(identity).pair(port, code)
            isKnown = true
            true
        } catch (problem: Exception) {
            Log.w(TAG, "The phone did not take the answer to its code", problem)
            false
        }
    }

    /**
     * Has wireless debugging start the keeper.
     *
     * @param port where wireless debugging waits, if that is known already.
     * @return null once it runs.
     */
    suspend fun start(port: Int? = null): Trouble? = starting.withLock {
        withContext(Dispatchers.IO) {
            if (lookNow()) return@withContext null
            if (!isKnown) return@withContext Trouble(null, Why.FORGOTTEN, "")
            if (!wifi.isOn) return@withContext Trouble(null, Why.NO_WIFI, "")
            _state.value = HelperState.STARTING
            var trouble: Trouble? = null
            try {
                trouble = startOver(port)
            } finally {
                if (withContext(NonCancellable) { lookNow() }) trouble = null
            }
            if (trouble == null) prefs.edit { putStringSet(PLACES, places + listOfNotNull(wifi.mark)) }
            trouble
        }
    }

    /** Where it was started before, so the phone won't ask whether to allow wireless debugging there. */
    private val places: Set<String> get() = prefs.getStringSet(PLACES, null).orEmpty()

    val knowsPlace: Boolean get() = wifi.mark in places

    /**
     * The same without bothering the user, and only as long as they have not switched the developer options off.
     *
     * @return whether it makes sense to try that again later.
     */
    suspend fun startQuietly(): Boolean {
        if (state.value == HelperState.STOPPED && hasDeveloperOptions && knowsPlace) start()
        return state.value == HelperState.STOPPED && hasDeveloperOptions
    }

    private suspend fun startOver(known: Int?): Trouble? {
        var problem = ""
        var isPrepared = false
        // The same for each try, so it does not matter if one of them only comes up after the next has begun.
        prefs.edit(commit = true) {
            putString(SECRET, ByteArray(32).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) })
            putInt(PORT, ServerSocket(0).use { it.localPort })
        }
        try {
            // Settings that it needs may restart the phone's debugging, which then waits at another port.
            repeat(TRIES) { round ->
                try {
                    switchWirelessDebugging(on = true)
                    val port = known.takeIf { round == 0 } ?: Ports.find(identity, PATIENCE)
                        ?: return Trouble(null, Why.NO_DEBUGGING, "", problem)
                    if (!isPrepared) DebuggingLine.open(port, identity).use(::prepare)
                    isPrepared = true
                    DebuggingLine.open(port, identity).use(::launch)
                    // It has to stay when that is gone.
                    switchWirelessDebugging(on = false)
                    delay(STAYS_FOR)
                    if (line()?.version() != null) return null
                    problem = "It did not stay"
                } catch (rejected: Rejected) {
                    // The phone takes a moment to write down whom it has just got to know.
                    problem = rejected.message.orEmpty()
                    if (round < TRIES - 1) return@repeat delay(KNOWS_WITHIN)
                    isKnown = false
                    return Trouble(null, Why.FORGOTTEN, "", problem)
                } catch (broken: IOException) {
                    Log.w(TAG, "It did not start", broken)
                    problem = broken.message.orEmpty()
                }
            }
        } finally {
            switchWirelessDebugging(on = false)
        }
        return Trouble(null, Why.NO_HELPER, "", problem)
    }

    /** What the user would otherwise have to switch on by hand. */
    private fun prepare(line: DebuggingLine) {
        // From now on the app can switch wireless debugging on by itself.
        line.run("pm grant ${context.packageName} ${Manifest.permission.WRITE_SECURE_SETTINGS}")
        // Without this, debugging would end together with Wi-Fi, and the keeper with it.
        line.run("settings put global ${Settings.Global.ADB_ENABLED} 1")
        // Otherwise the phone forgets the app after a week.
        line.run("settings put global $FORGETS_AFTER 0")
        // USB only charges until the user chooses something else. Where it is set to file transfer, which is so on Galaxy
        // phones, debugging would end and start anew each time the phone is unlocked.
        line.run("svc usb setScreenUnlockedFunctions")
    }

    private fun launch(line: DebuggingLine) {
        val values = mapOf(
            Keeper.PORT to prefs.getInt(PORT, 0),
            Keeper.APP to context.packageName,
            Keeper.USER to context.applicationInfo.uid,
            Keeper.VERSION to VERSION,
            "CLASSPATH" to context.applicationInfo.sourceDir,
        ).map { (name, value) -> "export $name='$value'; " }.joinToString("")
        // The secret goes another way than the command, which others may see.
        val said = line.run(
            "read -r ${Keeper.SECRET}; export ${Keeper.SECRET}; $values${Keeper.startCommand(Keeper.NAME)}",
            input = "${prefs.getString(SECRET, null)}\n",
        )
        if (!waitFor { it != null }) throw IOException("No answer from it. The phone says: ${said.trim().take(300)}")
        tellLast()
    }

    /** It is only on while it is needed. */
    private fun switchWirelessDebugging(on: Boolean) {
        if (!mayStart) return
        fun set(name: String, value: Int) = Settings.Global.putInt(context.contentResolver, name, value)
        try {
            if (on) {
                set(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 1)
                set(Settings.Global.ADB_ENABLED, 1)
            }
            set(WIRELESS_DEBUGGING, if (on) 1 else 0)
        } catch (refused: SecurityException) {
            Log.w(TAG, "The phone does not let the app switch wireless debugging", refused)
        }
    }

    fun report(): String = "helper ${state.value}, known $isKnown, may start $mayStart, Wi-Fi ${wifi.isOn}, " +
        "developer options $hasDeveloperOptions"

    private companion object {
        const val TAG = "Helper"
        const val VERSION = "${BuildConfig.VERSION_CODE}"

        // What is kept.
        const val KNOWN = "known"
        const val SECRET = "secret"
        const val PORT = "port"
        const val PLACES = "places"
        const val LAST = "last"

        const val TRIES = 3
        const val STAYS_FOR = 2_500L
        const val KNOWS_WITHIN = 2_000L

        /** Long enough for the user to allow a Wi-Fi network that the phone does not trust yet. */
        const val PATIENCE = 45_000L

        // Android's names for these are not open to apps.
        const val WIRELESS_DEBUGGING = "adb_wifi_enabled"
        const val FORGETS_AFTER = "adb_allowed_connection_time"
    }
}
