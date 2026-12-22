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
import com.sanjoyingti.sleep.OffPlan
import com.sanjoyingti.sleep.calls.Carriers
import com.sanjoyingti.sleep.calls.PhoneNumbers
import com.sanjoyingti.sleep.calls.Step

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

    /** Switched back on, but a SIM is still off or its calls are still passed on. */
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
    val plan: OffPlan?,
    val steps: List<Step>,
    val comingBack: Boolean,
    val needsPhoneAccess: Boolean,
    val seesContacts: Boolean,
    val isCallerIdApp: Boolean,
    /** The divert was left on, so calls to one SIM always go to the other. */
    val keepsDivert: Boolean,
    /** The code probably went out on this SIM instead of the other one. */
    val wrongSim: String?,
    val problem: String?,
)

interface HomeActions {
    fun setApps(on: Boolean)
    fun chooseApps()
    fun setCalls(on: Boolean)
    fun setMode(mode: CallMode)
    fun setUpSwitchedOff()
    fun allowContacts()
    fun allowPhone()
    fun becomeCallerIdApp()
    fun dialCode(step: Step)
    fun codeWorked(step: Step)
    fun leaveDivertOn()
    fun endKeptDivert()
    fun openSimSettings()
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

/** Every step is done, so the network itself tells callers that the phone is switched off. */
private val HomeUi.saysSwitchedOff: Boolean
    get() = callsOn && mode == CallMode.SWITCHED_OFF && steps.isNotEmpty() && steps.all { it.done }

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

    CallsNow.NOT_BACK -> "Calls are not back yet" to
        if (appsCut) "Finish the steps below. Apps are still cut off."
        else "Finish the steps below to get them."

    CallsNow.RINGING -> when {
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
        Quiet("Callers hear")
        ModeChoice(ui.mode, actions::setMode)
        Spacer(Modifier.height(12.dp))

        when (ui.mode) {
            CallMode.BUSY -> BusyText(ui, actions)
            CallMode.SWITCHED_OFF -> SwitchedOffText(ui, actions)
        }
        if (ui.problem != null) Warning(ui.problem)
        if (ui.needsPhoneAccess) {
            Warning(
                "The app can no longer see your SIMs, so it does not know if they are on.",
                "Allow phone access",
                "fix_phone",
                actions::allowPhone,
            )
        }
        if (ui.steps.isNotEmpty()) StepList(ui, actions)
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
        ui.plan == null -> {
            Quiet("The network says this itself when a SIM is off. Wi-Fi keeps working, without flight mode.")
            LinkButton("Set it up", "set_up_off", actions::setUpSwitchedOff)
        }

        ui.saysSwitchedOff -> Quiet("Callers hear that the phone is switched off. Wi-Fi keeps working.")

        ui.callsOn && ui.callsNow == CallsNow.STOPPED -> Quiet(
            "Finish these and callers hear that the phone is switched off. Until then they hear that you're busy.",
        )

        ui.callsOn -> Quiet("Finish these and callers hear that the phone is switched off.")

        ui.comingBack -> Unit

        ui.keepsDivert -> {
            Quiet(ui.keptInWords())
            LinkButton("Stop passing calls on", "end_divert", actions::endKeptDivert)
        }

        else -> {
            Quiet(ui.planInWords())
            LinkButton("Change how it works", "set_up_off", actions::setUpSwitchedOff)
        }
    }
}

@Composable
private fun StepList(ui: HomeUi, actions: HomeActions) {
    if (ui.comingBack) {
        Quiet(
            if (ui.callsNow == CallsNow.NOT_BACK) "Do these to get your calls back."
            else "Your calls ring again. One thing is left:",
            Modifier.padding(top = 2.dp),
        )
    }
    if (ui.wrongSim != null) {
        Warning(
            "${ui.wrongSim} is passing its calls on too, so the code probably went out on the wrong SIM. " +
                "Dial ##21# with the ${ui.wrongSim} SIM to undo that, then dial the code below with the other SIM.",
        )
    }
    ui.steps.forEachIndexed { index, step ->
        val number = index + 1
        when (step) {
            is Step.Divert -> StepRow(
                number,
                title = if (step.done) "${step.name} calls go to ${PhoneNumbers.pretty(step.target)}"
                else "Pass ${step.name} calls to ${PhoneNumbers.pretty(step.target)}",
                detail = when {
                    step.done -> null
                    step.sent -> "Tap It worked if the phone said that call forwarding is on. If it failed, " +
                        "turn mobile data on for a moment and dial again."
                    else -> ui.howToDial(step.name)
                },
                done = step.done,
            ) {
                MainButton(if (step.sent) "Dial again" else "Dial the code", "divert_${step.slot}") {
                    actions.dialCode(step)
                }
                if (step.sent) {
                    LinkButton("It worked", "worked_${step.slot}") { actions.codeWorked(step) }
                }
            }

            is Step.TurnSimOff -> StepRow(
                number,
                title = if (step.done) "The ${step.name} SIM is off" else "Turn the ${step.name} SIM off",
                detail = if (step.done) null
                else "On the next screen switch off ${step.name} only, and leave the other SIM on.",
                done = step.done,
            ) { MainButton("Open SIM settings", "sim_off", onClick = actions::openSimSettings) }

            is Step.TurnSimOn -> StepRow(
                number,
                title = if (step.done) "The ${step.name} SIM is on" else "Turn the ${step.name} SIM on",
                detail = if (step.done) null
                else "If ${step.name} was your mobile data SIM, check that it is picked again.",
                done = step.done,
            ) { MainButton("Open SIM settings", "sim_on", onClick = actions::openSimSettings) }

            is Step.RemoveDivert -> StepRow(
                number,
                title = when {
                    step.kept -> "${step.name} calls keep going to ${step.into}"
                    step.done -> "${step.name} calls come in directly again"
                    else -> "Stop passing ${step.name} calls on"
                },
                detail = when {
                    step.done -> null
                    step.sent && step.needsWord ->
                        "Tap It worked if the phone said that call forwarding is off. If it failed, " +
                            "turn mobile data on for a moment and dial again."
                    step.sent -> "Waiting for the phone to report it. If it failed, turn mobile data on " +
                        "for a moment and dial again."
                    step.into != null -> "Or leave it on: ${step.name} calls then ring on ${step.into}, and next " +
                        "time you only turn ${step.into} off. Your plan may count them as calls you make."
                    else -> ui.howToDial(step.name)
                },
                done = step.done,
            ) {
                MainButton(if (step.sent) "Dial again" else "Dial the code", "undivert_${step.slot}") {
                    actions.dialCode(step)
                }
                if (step.sent && step.needsWord) {
                    LinkButton("It worked", "worked_${step.slot}") { actions.codeWorked(step) }
                } else if (step.into != null) {
                    LinkButton("Leave it on", "leave_divert", actions::leaveDivertOn)
                }
            }
        }
    }
}

/** Android only types network codes into the Phone app; pressing call is left to the user. */
private fun HomeUi.howToDial(name: String): String = when {
    Carriers.isJio(name) -> "The phone calls $name's code. Wait until $name confirms it."
    lineNames.size > 1 -> "The Phone app opens with $name's code typed in. Press call with the $name SIM. " +
        "If it does not let you pick, set $name for calls in SIM settings first."
    else -> "The Phone app opens with $name's code typed in. Press call."
}

private fun HomeUi.keptInWords(): String {
    val off = lineNames[plan?.offSlot] ?: "the other SIM"
    val on = lineNames.filterKeys { it != plan?.offSlot }.values.firstOrNull() ?: "One SIM"
    return "$on calls always go to $off now, so only $off has to be turned off. Wi-Fi keeps working, " +
        "without flight mode."
}

private fun HomeUi.planInWords(): String {
    val plan = plan ?: return ""
    val target = PhoneNumbers.pretty(plan.target)
    if (plan.offSlot == null) return "Your calls are passed on to $target, which has to stay switched off."
    val off = lineNames[plan.offSlot] ?: "One SIM"
    val on = lineNames.filterKeys { it != plan.offSlot }.values.firstOrNull() ?: "the other SIM"
    return "$off is turned off and $on passes its calls to it. Wi-Fi keeps working, without flight mode."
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
