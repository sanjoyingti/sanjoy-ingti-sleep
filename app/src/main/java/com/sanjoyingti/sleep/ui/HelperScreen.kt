package com.sanjoyingti.sleep.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sanjoyingti.sleep.calls.HelperState

/** What the page about Shizuku needs to know. */
data class HelperUi(
    val state: HelperState,
    /** It has worked on this phone before, so it only has to be started again. */
    val knownHere: Boolean,
    val seesPhone: Boolean,
    val hasDeveloperOptions: Boolean,
    val hasUsbDebugging: Boolean,
    /** The user has said no when Shizuku asked. */
    val isRefused: Boolean,
    /** The user has been to Shizuku and is back, but the app does not see it running. */
    val cameBackWithout: Boolean = false,
)

interface HelperActions {
    fun allowPhone()
    fun getHelper()
    fun openAboutPhone()
    fun openDeveloperOptions()
    fun openHelper()
    fun askHelper()
}

private class Task(
    val title: String,
    val done: Boolean,
    val texts: List<String>,
    val buttons: @Composable () -> Unit,
)

/**
 * Leads through setting up Shizuku, one thing at a time. The app notices by itself when something is done,
 * and the page closes when Shizuku is ready.
 */
@Composable
fun HelperScreen(ui: HelperUi, actions: HelperActions, onBack: () -> Unit) {
    val palette = LocalPalette.current
    // The page stays the same while the user is on it, even when Shizuku has just started for the first time.
    val atFirst = remember { ui }
    val again = atFirst.knownHere && atFirst.state != HelperState.MISSING && atFirst.state != HelperState.OLD
    val tasks = listOfNotNull(
        phone(ui, actions).takeIf { !atFirst.seesPhone },
        get(ui, actions).takeIf { !again },
        // Whoever has switched these off for a bank app needs them again.
        developerOptions(ui, actions).takeIf { !again || !atFirst.hasDeveloperOptions },
        usbDebugging(ui, actions).takeIf { !again || !atFirst.hasUsbDebugging },
        if (again) startAgain(ui, actions) else connect(ui, actions),
        allow(ui, actions),
    )
    val current = tasks.indexOfFirst { !it.done }

    Column(
        Modifier
            .fillMaxSize()
            .background(palette.ground)
            .statusBarsPadding(),
    ) {
        ScreenTitle(if (again) "Start Shizuku again" else "Set up Shizuku", onBack)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp),
        ) {
            Quiet(
                if (again) {
                    "Shizuku stops when the phone restarts or USB debugging is switched off. Starting it again takes " +
                        "Wi-Fi and a minute."
                } else {
                    "Android doesn't let an app cut only the calls. Shizuku, a free and open app, can help with that. " +
                        "You need Wi-Fi to set it up. After that it works without."
                },
                Modifier.padding(top = 6.dp),
            )
            tasks.forEachIndexed { index, task ->
                StepRow(index + 1, task.title, detail = null, done = task.done)
                if (index == current) {
                    Column(Modifier.padding(start = 42.dp)) {
                        task.texts.forEachIndexed { line, text ->
                            Quiet(text, Modifier.padding(top = if (line == 0) 4.dp else 10.dp))
                        }
                        Actions(task.buttons)
                    }
                }
            }
            Spacer(
                Modifier
                    .navigationBarsPadding()
                    .height(28.dp),
            )
        }
    }
}

/** On Android 17 Shizuku only tells apps that come to the front after it has started. */
private const val ONCE_MORE = "Does Shizuku say that it is running? Then open it once more and come back here."

private val HelperUi.runs: Boolean get() = state == HelperState.NOT_ALLOWED || state == HelperState.READY

private fun phone(ui: HelperUi, actions: HelperActions) = Task(
    "Phone access",
    ui.seesPhone,
    listOf("So the app sees which SIM is Jio. Android asks for this once."),
) { MainButton("Allow phone access", "allow_phone", onClick = actions::allowPhone) }

private fun get(ui: HelperUi, actions: HelperActions) = Task(
    "Get Shizuku",
    done = ui.runs || ui.state == HelperState.STOPPED,
    texts = listOf(
        if (ui.state == HelperState.OLD) {
            "The Shizuku on this phone is too old for its Android. If the new one doesn't install, uninstall the " +
                "old one first."
        } else {
            "The file comes from Shizuku's own page on GitHub. Open it when it's there and tap Install."
        },
    ),
) { MainButton("Download Shizuku", "get_helper", onClick = actions::getHelper) }

private fun developerOptions(ui: HelperUi, actions: HelperActions) = Task(
    "Switch on developer options",
    done = ui.runs || ui.hasDeveloperOptions,
    texts = listOf(
        "Open Software information on the next page and tap Build number 7 times.",
        "UPI in Samsung Wallet and some bank apps don't work while these options are on. You can switch them off when " +
            "you need such an app. Calls stay cut then, but Shizuku has to be started again.",
    ),
) { MainButton("Open About phone", "open_about", onClick = actions::openAboutPhone) }

private fun usbDebugging(ui: HelperUi, actions: HelperActions) = Task(
    "Switch on USB debugging",
    done = ui.runs || ui.hasUsbDebugging,
    texts = listOf(
        "It's in the developer options, and it keeps Shizuku running when you leave your Wi-Fi.",
        "Is it greyed out? Then first switch off Auto Blocker in the phone's settings, under Security and privacy.",
        "Further down, set Default USB configuration to Charging phone only. Otherwise Samsung may stop Shizuku.",
    ),
) { MainButton("Open developer options", "open_developer", onClick = actions::openDeveloperOptions) }

private fun connect(ui: HelperUi, actions: HelperActions) = Task(
    "Connect Shizuku",
    done = ui.runs,
    texts = listOfNotNull(
        "In Shizuku, tap Pairing and allow its notifications.",
        "In the developer options, tap the words Wireless debugging, not the switch next to them. Switch it on " +
            "there, allow it for your Wi-Fi and tap Pair device with pairing code.",
        "Leave that code on the screen, pull down the notifications, tap Enter pairing code and type it in.",
        "Go back to Shizuku's first page and tap Start.",
        ONCE_MORE.takeIf { ui.cameBackWithout },
    ),
) {
    MainButton("Open Shizuku", "open_helper", onClick = actions::openHelper)
    LinkButton("Open developer options", "open_developer", actions::openDeveloperOptions)
}

private fun startAgain(ui: HelperUi, actions: HelperActions) = Task(
    "Start Shizuku",
    done = ui.runs,
    texts = listOfNotNull(
        "In the developer options, switch on Wireless debugging.",
        "Then open Shizuku and tap Start. If that doesn't work, tap Pairing first, like the first time.",
        ONCE_MORE.takeIf { ui.cameBackWithout },
    ),
) {
    MainButton("Open developer options", "open_developer", onClick = actions::openDeveloperOptions)
    LinkButton("Open Shizuku", "open_helper", actions::openHelper)
}

private fun allow(ui: HelperUi, actions: HelperActions) = Task(
    "Let this app use Shizuku",
    done = ui.state == HelperState.READY,
    texts = listOf(
        if (ui.isRefused) {
            "Shizuku was told not to allow it. Open Shizuku, tap the line about authorized applications and switch on " +
                "Sanjoy ingti sleep."
        } else {
            "Shizuku asks you. Tap Allow all the time."
        },
    ),
) {
    if (ui.isRefused) MainButton("Open Shizuku", "open_helper", onClick = actions::openHelper)
    else MainButton("Allow", "ask_helper", onClick = actions::askHelper)
}
