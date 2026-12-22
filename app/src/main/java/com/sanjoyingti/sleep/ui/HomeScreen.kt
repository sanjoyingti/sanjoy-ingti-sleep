package com.sanjoyingti.sleep.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.sanjoyingti.sleep.CallMode
import com.sanjoyingti.sleep.calls.SimStep
import com.sanjoyingti.sleep.calls.Trouble
import com.sanjoyingti.sleep.calls.Why

/** Which apps keep internet and which lose it, in words the screen can use. */
data class AppSummary(
    val keep: List<String>,
    /** Installed calling apps that are cut off, best known first. */
    val callApps: List<String>,
    val cutCount: Int,
)

/** What really happens to a phone call at this moment, whatever the switch says. */
enum class CallsNow {
    RINGING,

    /** Declined, except for people in the contacts. */
    CONTACTS_RING,
    STOPPED,

    /** Switched back on, but a SIM is still off. */
    NOT_BACK,
}

data class HomeUi(
    val appsOn: Boolean,
    /** Apps really are cut off, not just switched on. */
    val appsSettled: Boolean,
    /** Null for the moment it takes to read the installed apps. */
    val apps: AppSummary?,
    val secondProfile: Boolean,

    val callsOn: Boolean,
    val mode: CallMode,
    /** SIM slot to name. */
    val lineNames: Map<Int, String>,
    val callsNow: CallsNow,
    val seesContacts: Boolean,
    val isCallerIdApp: Boolean,

    /** The app may switch SIMs by itself. */
    val canSwitchSims: Boolean,
    val steps: List<SimStep>,
    /** Calls are wanted again, and the app had switched SIMs off. */
    val comingBack: Boolean,
    /** Why the last try to switch a SIM did not work. */
    val trouble: Trouble?,

    /** SIMs that version 1.0 made pass their calls on, and maybe still do. */
    val oldDiverts: List<String>,
    val problem: String?,
)

interface HomeActions {
    fun setApps(on: Boolean)
    fun chooseApps()
    fun setCalls(on: Boolean)
    fun setMode(mode: CallMode)
    fun setUpSwitchedOff()
    fun allowContacts()
    fun becomeCallerIdApp()
    fun switchSimsAgain()
    fun openSimPage()
    fun copyDetails()
    fun dialEndOfDivert(name: String)
    fun forgetOldDiverts()
}

@Composable
fun HomeScreen(ui: HomeUi, actions: HomeActions) {
    val palette = LocalPalette.current
    Column(
        Modifier
            .fillMaxSize()
            .background(palette.ground)
            .verticalScroll(rememberScrollState()),
    ) {
        val (headline, detail) = ui.summary()
        Sky(ui.quietness(), headline, detail)
        AppsGroup(ui, actions)
        Divide()
        CallsGroup(ui, actions)
        Spacer(
            Modifier
                .navigationBarsPadding()
                .height(28.dp),
        )
    }
}

private val HomeUi.appsCut: Boolean get() = appsOn && appsSettled

private val HomeUi.simsUnderWay: Boolean get() = steps.any { it.underWay && !it.done }

/** The SIMs matter now, but the app may not look at them. */
private val HomeUi.simsUnknown: Boolean
    get() = steps.isEmpty() && (comingBack || callsOn && mode == CallMode.SWITCHED_OFF)

fun HomeUi.quietness(): Quietness = when {
    appsCut && callsNow == CallsNow.STOPPED -> Quietness.FULLY
    appsCut || callsNow != CallsNow.RINGING -> Quietness.PARTLY
    else -> Quietness.NONE
}

/** The two lines at the top of the screen. */
fun HomeUi.summary(): Pair<String, String> = when (callsNow) {
    CallsNow.STOPPED -> when {
        !appsCut -> "Phone calls are stopped" to "Apps still have internet."
        apps == null -> "Nobody can call you" to "You can still surf."
        apps.keep.isEmpty() -> "Nobody can call you" to "No app has internet."
        else -> "Nobody can call you" to "You can still surf in ${apps.keep.inWords()}."
    }

    CallsNow.CONTACTS_RING -> "Contacts can still call" to
        if (appsCut) "Apps are cut off, and other callers hear that you're busy."
        else "Other callers hear that you're busy."

    CallsNow.NOT_BACK -> when {
        simsUnderWay -> "Switching your SIMs on" to "This can take a minute."
        appsCut -> "Calls are not back yet" to "Finish below to get them. Apps are still cut off."
        else -> "Calls are not back yet" to "Finish below to get them."
    }

    CallsNow.RINGING -> when {
        callsOn && simsUnderWay -> "Switching your SIMs off" to "This can take a minute."
        appsCut && callsOn -> "Apps are cut off" to "Phone calls still ring until you finish below."
        appsCut -> "Apps are cut off" to "Phone calls still ring."
        callsOn -> "Phone calls still ring" to "Finish below to stop them."
        else -> "Everyone can reach you" to "Apps and phone calls work as normal."
    }
}

@Composable
private fun AppsGroup(ui: HomeUi, actions: HomeActions) {
    SwitchRow("Cut off apps", ui.appsOn, "switch_apps", actions::setApps)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
    ) {
        Quiet(ui.appsText())
        if (ui.secondProfile) {
            Warning(
                "This phone has a second space for apps (Dual Messenger, Secure Folder or a work " +
                    "profile). Android does not let this app cut off the copies in there.",
            )
        }
        LinkButton("Choose which apps keep internet", "choose_apps", actions::chooseApps)
    }
}

private fun HomeUi.appsText(): String {
    if (appsOn && !appsSettled) return "Cutting off apps."
    if (apps == null) return "Your browsers keep internet. Every other app goes offline."
    val lost = apps.lostInWords()
    val kept = apps.keep.inWords()
    return when {
        appsOn && kept.isEmpty() -> "$lost are offline. No app has internet."
        appsOn -> "$lost are offline. Only $kept can use the internet."
        kept.isEmpty() -> "$lost go offline, and no app keeps internet."
        else -> "$lost go offline. Only $kept can still use the internet."
    }
}

@Composable
private fun CallsGroup(ui: HomeUi, actions: HomeActions) {
    SwitchRow("Stop phone calls", ui.callsOn, "switch_calls", actions::setCalls)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
    ) {
        ui.oldDiverts.forEach { OldDivert(it, actions) }
        Quiet("Callers hear")
        ModeChoice(ui.mode, actions::setMode)
        Spacer(Modifier.height(12.dp))

        when (ui.mode) {
            CallMode.BUSY -> BusyText(ui, actions)
            CallMode.SWITCHED_OFF -> SwitchedOffText(ui, actions)
        }
        if (ui.simsUnknown) {
            Warning(
                "The app may no longer see your SIMs, so it does not know if they are on.",
                "Allow it again",
                "set_up_off",
                actions::setUpSwitchedOff,
            )
        }
        if (ui.steps.isNotEmpty()) Sims(ui, actions)
        if (ui.problem != null) Warning(ui.problem)
    }
}

/** Version 1.0 passed calls on. The network keeps doing that until it is told to stop. */
@Composable
private fun OldDivert(name: String, actions: HomeActions) {
    Column(Modifier.padding(bottom = 14.dp)) {
        Warning(
            "The old version made $name pass its calls on to another number. To end that, open the " +
                "Phone app with the code typed in and press call with the $name SIM.",
        )
        Actions {
            MainButton("Open Phone app", "end_divert") { actions.dialEndOfDivert(name) }
            LinkButton("It's ended", "divert_ended", actions::forgetOldDiverts)
        }
    }
}

@Composable
private fun ModeChoice(mode: CallMode, onChoose: (CallMode) -> Unit) {
    val palette = LocalPalette.current
    val options = listOf(CallMode.BUSY to "Busy", CallMode.SWITCHED_OFF to "Switched off")
    SingleChoiceSegmentedButtonRow(
        Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
    ) {
        options.forEachIndexed { index, (option, label) ->
            SegmentedButton(
                selected = mode == option,
                onClick = { onChoose(option) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
                colors = SegmentedButtonDefaults.colors(
                    activeContainerColor = palette.raised,
                    activeContentColor = palette.text,
                    activeBorderColor = palette.quiet,
                    inactiveContainerColor = palette.ground,
                    inactiveContentColor = palette.quiet,
                    inactiveBorderColor = palette.quiet,
                ),
                modifier = Modifier.testTag("mode_${option.name.lowercase()}"),
            ) { Text(label, style = Type.strong) }
        }
    }
}

@Composable
private fun BusyText(ui: HomeUi, actions: HomeActions) {
    when {
        !ui.callsOn -> Quiet(
            "Every call will be declined before the phone rings. Works with Wi-Fi and mobile data on.",
        )

        !ui.isCallerIdApp -> Warning(
            "Calls ring again, because another app is now the caller ID app.",
            "Pick this app again",
            "fix_role",
            actions::becomeCallerIdApp,
        )

        !ui.seesContacts -> Warning(
            "Calls from people in your contacts still ring. Android only lets this app decline " +
                "them if it may see your contacts.",
            "Allow contacts",
            "fix_contacts",
            actions::allowContacts,
        )

        else -> Quiet("Every call is declined before the phone rings. You can still make calls.")
    }
}

@Composable
private fun SwitchedOffText(ui: HomeUi, actions: HomeActions) {
    when {
        ui.comingBack || ui.simsUnknown -> Unit

        !ui.callsOn -> {
            val sims = ui.lineNames.values.toList().inWords().ifEmpty { "your SIMs" }
            Quiet(
                "The app switches $sims off by itself, and callers hear that the phone is switched off. " +
                    "Wi-Fi keeps working, without flight mode. Meanwhile you can't make calls or get SMS.",
            )
            if (!ui.canSwitchSims) LinkButton("Set it up once", "set_up_off", actions::setUpSwitchedOff)
        }

        ui.steps.all { it.done } -> Quiet(
            "Callers hear that the phone is switched off. Wi-Fi keeps working. You can't make calls or " +
                "get SMS until you turn this off.",
        )

        ui.simsUnderWay -> Quiet("The app presses the switches on the SIM page. Please don't touch the screen.")

        ui.callsNow == CallsNow.STOPPED -> Quiet("Until every SIM is off, callers hear that you're busy.")
    }
}

/** Every SIM on its way off or on, and what to do when one is left. */
@Composable
private fun Sims(ui: HomeUi, actions: HomeActions) {
    for (step in ui.steps) {
        StepRow(step.line.slot + 1, step.inWords(), detail = null, done = step.done, underWay = step.underWay)
    }
    if (ui.simsUnderWay || ui.steps.all { it.done }) return

    if (!ui.canSwitchSims) {
        Warning("The app may no longer switch SIMs by itself. Allow it again, or do it by hand on the SIM page.")
    } else if (ui.trouble != null) {
        Warning(ui.trouble.inWords(ui.lineNames, ui.comingBack))
    }
    Actions {
        if (ui.canSwitchSims) MainButton("Try again", "sims_again", onClick = actions::switchSimsAgain)
        else MainButton("Allow it", "set_up_off", onClick = actions::setUpSwitchedOff)
        LinkButton("Open SIM page", "open_sims", actions::openSimPage)
        if (ui.canSwitchSims && !ui.trouble?.page.isNullOrEmpty()) {
            LinkButton("Copy details", "copy_details", actions::copyDetails)
        }
    }
}

private fun SimStep.inWords(): String {
    val sim = "the ${line.name} SIM"
    return when {
        done -> "The ${line.name} SIM is ${if (turnOn) "on" else "off"}"
        underWay -> "Switching $sim ${if (turnOn) "on" else "off"}"
        else -> "The ${line.name} SIM is still ${if (turnOn) "off" else "on"}"
    }
}

private fun Trouble.inWords(names: Map<Int, String>, comingBack: Boolean): String {
    val sim = names[slot]?.let { "the $it SIM" } ?: "the SIM"
    return when (why) {
        Why.NO_SERVICE ->
            "Android has not started the app's accessibility service. Switch it off and on again in the " +
                "accessibility settings, then try again."

        // Two people with a Galaxy S21 had this after both SIMs were off, and this helped them.
        Why.NO_PAGE -> if (comingBack) {
            "The phone's SIM page did not open. If it keeps closing, restart the phone. If that does not " +
                "help, clear the data of the app called Call settings in the phone's app list."
        } else {
            "The phone's SIM page did not open."
        }

        Why.NO_SWITCH -> "The app did not find the switch of $sim on the SIM page."
        Why.NO_CHANGE -> "The switch was pressed, but $sim did not change in time."
    }
}

private fun AppSummary.lostInWords(): String {
    val named = callApps.take(2)
    val others = cutCount - named.size
    return when {
        cutCount == 0 -> "No other apps"
        named.isEmpty() -> "$cutCount apps"
        others <= 0 -> named.inWords()
        named.size == 1 -> "${named[0]} and $others other ${if (others == 1) "app" else "apps"}"
        else -> "${named[0]}, ${named[1]} and $others other ${if (others == 1) "app" else "apps"}"
    }
}

/** "Chrome", "Chrome and Google", "Chrome, Google and 3 more". */
fun List<String>.inWords(): String = when (size) {
    0 -> ""
    1 -> this[0]
    2 -> "${this[0]} and ${this[1]}"
    3 -> "${this[0]}, ${this[1]} and ${this[2]}"
    else -> "${this[0]}, ${this[1]} and ${size - 2} more"
}
