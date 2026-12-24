package com.sanjoyingti.sleep.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sanjoyingti.sleep.CallMode
import com.sanjoyingti.sleep.calls.CutStep
import com.sanjoyingti.sleep.calls.HelperState
import com.sanjoyingti.sleep.calls.PointStep
import com.sanjoyingti.sleep.calls.ReconnectStep
import com.sanjoyingti.sleep.calls.SimStep
import com.sanjoyingti.sleep.calls.Step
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

    /** Jio is off, but calls to another SIM ring. */
    OTHERS_RING,

    /** Only the calls to Jio are cut. Nobody has tried yet whether that works on this phone. */
    UNCHECKED,
    STOPPED,

    /** Wanted again, but the phone is not yet as it was before. */
    NOT_BACK,
}

/** How it stands with cutting only the calls to Jio. */
data class CutUi(
    val helper: HelperState,
    /** The helper only starts with that. */
    val hasWifi: Boolean = true,
    /** It is about to start on a Wi-Fi network that the phone may not allow wireless debugging on yet. */
    val asksForNetwork: Boolean = false,
    /** What a call from another phone showed, or null before that. */
    val works: Boolean?,
    val stronger: Boolean,
    /** The phone restarted by itself with the stronger way. */
    val strongerFailed: Boolean,
    /** Why the last try did not work. */
    val trouble: Trouble? = null,
    /** Calls are allowed again, but the phone has not got its connection for them back yet. */
    val isSlow: Boolean = false,
)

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
    /** SIMs that are on, other than Jio. */
    val others: List<String>,
    val callsNow: CallsNow,
    val seesContacts: Boolean,
    val isCallerIdApp: Boolean,

    val steps: List<Step>,
    /** Calls are wanted again, and the phone has to be put back to how it was before. */
    val comingBack: Boolean,
    /** Why the last try did not work. */
    val trouble: Trouble?,

    /** "Not reachable" cuts only the calls to Jio. Otherwise the SIM goes off. */
    val keepsInternet: Boolean = false,
    val cut: CutUi = CutUi(HelperState.NEW, works = null, stronger = false, strongerFailed = false),

    /** Name of the access point that was selected before that of version 1.2, if it is known. */
    val oldPoint: String,
    /** Name of the SIM that gives mobile internet now, or null when none does. */
    val internetOver: String? = null,
    /** None does, and that is not just because it is moving from one to the other. */
    val lacksInternet: Boolean = false,

    /** SIMs that version 1.0 made pass their calls on, and maybe still do. */
    val oldDiverts: List<String>,
    val problem: String?,
)

interface HomeActions {
    fun setApps(on: Boolean)
    fun chooseApps()
    fun setCalls(on: Boolean)
    fun setMode(mode: CallMode)
    fun setWay(keepsInternet: Boolean)
    fun setUp()
    fun openWifi()
    fun cutChecked(works: Boolean)
    fun tryStronger()
    fun pointsReset()
    fun copyReport()
    fun allowContacts()
    fun becomeCallerIdApp()
    fun tryAgain()
    fun openSimPage()
    fun openAccessPoints()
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

private val HomeUi.isUnderWay: Boolean get() = steps.any { it.underWay && !it.done }

private val HomeUi.cutStep: CutStep? get() = steps.filterIsInstance<CutStep>().firstOrNull()

/** The SIMs matter now, but the app may not look at them. */
private val HomeUi.simsUnknown: Boolean
    get() = steps.isEmpty() && (comingBack || callsOn && mode != CallMode.BUSY)

private val HomeUi.isDone: Boolean get() = steps.isNotEmpty() && steps.all { it.done }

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

    CallsNow.OTHERS_RING -> "Jio is not reachable" to "Calls to ${others.inWords()} still ring."

    CallsNow.UNCHECKED -> "Calls to Jio are cut" to "Check it once with a call, see below."

    CallsNow.NOT_BACK -> when {
        isUnderWay -> "Letting calls in again" to "This can take a minute."
        appsCut -> "Calls are not back yet" to "Finish below to get them. Apps are still cut off."
        else -> "Calls are not back yet" to "Finish below to get them."
    }

    CallsNow.RINGING -> when {
        callsOn && cutStep?.underWay == true -> "Cutting calls to Jio" to "This can take a minute."
        callsOn && isUnderWay && mode == CallMode.NOT_REACHABLE && !keepsInternet ->
            "Switching Jio off" to "This can take a minute."
        callsOn && isUnderWay && mode == CallMode.SWITCHED_OFF -> "Switching your SIMs off" to "This can take a minute."
        callsOn && isUnderWay -> "Getting ready" to "This can take a minute."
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
            CallMode.NOT_REACHABLE -> {
                WayChoice(ui.keepsInternet, explains = !ui.callsOn && !ui.comingBack, actions::setWay)
                if (ui.keepsInternet) CallsCutText(ui) else NotReachableText(ui, actions)
            }
            CallMode.SWITCHED_OFF -> SwitchedOffText(ui, actions)
        }
        if (ui.simsUnknown) {
            Warning(
                "The app may no longer see your SIMs, so it does not know if they are on.",
                "Allow it again",
                "set_up",
                actions::setUp,
            )
        }
        val isCut = ui.keepsInternet && ui.callsOn && ui.mode == CallMode.NOT_REACHABLE && ui.isDone
        // A tick would be wrong after a call that got through all the same.
        if (ui.steps.isNotEmpty() && !(isCut && ui.cut.works == false)) StepList(ui, actions)
        if (isCut) CallsCut(ui, actions)
        if (ui.cut.isSlow && !ui.callsOn) {
            Warning("Calls to Jio may come in again, but the phone hasn't connected for them yet. If that stays so, restart it.")
        }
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

fun CallMode.inWords(): String = when (this) {
    CallMode.BUSY -> "Busy"
    CallMode.NOT_REACHABLE -> "Not reachable"
    CallMode.SWITCHED_OFF -> "Switched off"
}

@Composable
private fun ModeChoice(mode: CallMode, onChoose: (CallMode) -> Unit) {
    val palette = LocalPalette.current
    val options = CallMode.entries
    SingleChoiceSegmentedButtonRow(
        Modifier
            .fillMaxWidth()
            // Large text needs two lines in some of them, and then all are to be as high as the highest.
            .height(IntrinsicSize.Min)
            .padding(top = 8.dp),
    ) {
        options.forEachIndexed { index, option ->
            SegmentedButton(
                selected = mode == option,
                onClick = { onChoose(option) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
                colors = SegmentedButtonDefaults.colors(
                    activeContainerColor = palette.line,
                    activeContentColor = palette.text,
                    activeBorderColor = palette.quiet,
                    inactiveContainerColor = palette.ground,
                    inactiveContentColor = palette.quiet,
                    inactiveBorderColor = palette.quiet,
                ),
                // There is no room for a tick next to three of them.
                icon = {},
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                modifier = Modifier
                    .fillMaxHeight()
                    .testTag("mode_${option.name.lowercase()}"),
            ) {
                Text(
                    option.inWords(),
                    style = Type.small,
                    fontWeight = if (mode == option) FontWeight.SemiBold else FontWeight.Medium,
                    textAlign = TextAlign.Center,
                )
            }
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

/** The two ways to be not reachable. */
@Composable
private fun WayChoice(keepsInternet: Boolean, explains: Boolean, onChoose: (Boolean) -> Unit) {
    Column(
        Modifier
            .padding(bottom = 10.dp)
            .selectableGroup(),
    ) {
        Way(
            "Keep Jio's internet on",
            "Only the calls are cut. This is new. The app sets itself up for it the first time.".takeIf { explains },
            keepsInternet,
            "way_calls",
        ) { onChoose(true) }
        Way(
            "Switch the Jio SIM off",
            "Your internet then comes from Wi-Fi or another SIM.".takeIf { explains },
            !keepsInternet,
            "way_sim",
        ) { onChoose(false) }
    }
}

@Composable
private fun Way(title: String, text: String?, chosen: Boolean, tag: String, onChoose: () -> Unit) {
    val palette = LocalPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .testTag(tag)
            .selectable(selected = chosen, role = Role.RadioButton, onClick = onChoose)
            .padding(vertical = 8.dp),
    ) {
        RadioButton(
            selected = chosen,
            onClick = null,
            colors = RadioButtonDefaults.colors(selectedColor = palette.accent, unselectedColor = palette.quiet),
            // Its middle is to be where that of the title is.
            modifier = Modifier.offset(y = (-2).dp),
        )
        Column(Modifier.padding(start = 12.dp)) {
            Text(title, style = Type.strong, color = palette.text)
            if (text != null) Quiet(text)
        }
    }
}

@Composable
private fun CallsCutText(ui: HomeUi) {
    when {
        ui.comingBack || ui.simsUnknown -> Unit

        !ui.callsOn -> Quiet(
            "People who call Jio hear that you're not reachable or switched off. Meanwhile you can't make calls with " +
                "Jio, maybe not even emergency calls, and SMS may come late.",
        )

        // The SIM has to come on first.
        ui.isUnderWay && ui.cutStep?.underWay != true -> Quiet(AT_WORK)
    }
    if (ui.cut.asksForNetwork) {
        Warning("If the phone asks whether to allow wireless debugging on this network, tick Always allow and tap Allow.")
    }
}

/** The calls to Jio are cut, as far as the app can tell. */
@Composable
private fun CallsCut(ui: HomeUi, actions: HomeActions) {
    if (ui.cut.works == null) CutCheck(ui.cut, actions)
    if (ui.cut.works == false) return CutCheck(ui.cut, actions)
    Quiet(
        "Jio's internet goes on. Until you turn this off, you can't make calls with Jio, maybe not even emergency " +
            "calls, and SMS may come late.",
        Modifier.padding(top = 14.dp),
    )
    if (ui.others.isNotEmpty()) OtherCalls(ui, ui.others.inWords(), actions)
    if (ui.cut.works == true) CutCheck(ui.cut, actions)
}

/** Only a call from another phone can show what callers hear. */
@Composable
private fun CutCheck(cut: CutUi, actions: HomeActions) {
    when {
        cut.works == true -> LinkButton("It rings after all", "cut_fails") { actions.cutChecked(false) }

        cut.works == null -> {
            Text(
                "Check it once",
                Modifier
                    .padding(top = 18.dp)
                    .semantics { heading() },
                style = Type.strong,
                color = LocalPalette.current.text,
            )
            Quiet("Call your Jio number from another phone. What does the caller hear?")
            Actions {
                MainButton("Not reachable or switched off", "cut_works") { actions.cutChecked(true) }
                LinkButton("It rings or is busy", "cut_fails") { actions.cutChecked(false) }
            }
        }

        else -> {
            Warning(
                when {
                    cut.stronger -> "Then cutting only the calls doesn't work on this phone. Busy still works, and so " +
                        "does switching the Jio SIM off while you have Wi-Fi."
                    cut.strongerFailed -> "The gentle way isn't enough on this phone, and it restarted after the " +
                        "stronger one. Busy still works, and so does switching the Jio SIM off while you have Wi-Fi."
                    else -> "Then the gentle way isn't enough on this phone. $STRONGER"
                },
            )
            if (cut.canGoFurther) {
                Quiet(
                    "Does it only ring while you are on Wi-Fi? Then switch off Wi-Fi Calling in the Phone app's settings instead.",
                    Modifier.padding(top = 10.dp),
                )
            }
            Actions {
                if (cut.canGoFurther) MainButton("Try the stronger way", "try_stronger", onClick = actions::tryStronger)
                LinkButton("Copy details", "copy_report", actions::copyReport)
            }
        }
    }
}

private val CutUi.canGoFurther: Boolean get() = !stronger && !strongerFailed

private const val STRONGER =
    "There is a stronger one: it takes the phone's service for calls away until you let calls in again or restart " +
        "the phone. It worked on one Galaxy, while another one restarted by itself."

/** What to do when the calls to Jio are not yet cut, or not yet back. */
@Composable
private fun CutHelp(step: CutStep, cut: CutUi, actions: HomeActions) {
    val waits = cut.helper == HelperState.STOPPED && !cut.hasWifi
    val trouble = when {
        waits -> NEEDS_WIFI
        cut.trouble != null -> cut.trouble.inWords(emptyMap(), comingBack = !step.cutting)
        cut.helper == HelperState.NEW -> "The app has to set itself up before it can do that."
        else -> null
    }
    val further = STRONGER.takeIf {
        step.cutting && cut.canGoFurther && cut.trouble?.why in setOf(Why.NOT_CUT, Why.STILL_OPEN)
    }
    // It is about to go to work.
    if (trouble == null) return

    val byHand = when {
        step.cutting -> null
        cut.stronger -> "Restarting the phone lets calls in as well."
        else -> "You can also do it yourself: open the access points of Jio, tap the three dots at the top and then " +
            "Reset to default."
    }
    Warning(listOfNotNull(trouble, further, byHand).joinToString(" "))
    Actions {
        if (waits) MainButton("Open Wi-Fi settings", "open_wifi", onClick = actions::openWifi)
        else MainButton(if (cut.trouble == null) "Set it up" else "Try again", "try_again", onClick = actions::tryAgain)
        if (further != null) LinkButton("Try the stronger way", "try_stronger", actions::tryStronger)
        if (byHand != null && !cut.stronger) {
            LinkButton("Open access points", "open_points", actions::openAccessPoints)
            LinkButton("I've reset them", "points_reset", actions::pointsReset)
        }
        if (cut.trouble != null) LinkButton("Copy details", "copy_report", actions::copyReport)
    }
}

private const val NEEDS_WIFI =
    "The app has to get ready again, as after every restart of the phone. Connect to Wi-Fi, and it goes on by itself."

private const val AT_WORK = "The app is working on the phone's settings pages. Please don't touch the screen."

@Composable
private fun NotReachableText(ui: HomeUi, actions: HomeActions) {
    val others = ui.others.inWords()
    when {
        ui.comingBack || ui.simsUnknown -> Unit

        !ui.callsOn -> Quiet(
            "The app switches Jio off for you, so people who call it hear that you're not reachable or switched off. " +
                "Your internet goes on over ${others.ifEmpty { "another SIM" }} or Wi-Fi. Meanwhile Jio can't be used " +
                "for calls, SMS or UPI.",
        )

        ui.isDone -> {
            val internet = when {
                others.isEmpty() -> "Wi-Fi gives you internet. "
                ui.internetOver != null -> "Your mobile internet runs over ${ui.internetOver}. "
                else -> ""
            }
            Quiet(
                "People who call Jio hear that you're not reachable or switched off. ${internet}Until you turn this " +
                    "off, Jio can't be used for calls, SMS or UPI.",
            )
            if (others.isNotEmpty()) {
                if (ui.lacksInternet) {
                    Warning(
                        "There is no mobile internet yet. Choose $others for mobile data on the phone's SIM page, and " +
                            "check that mobile data is switched on.",
                        "Open SIM page",
                        "open_sims",
                        actions::openSimPage,
                    )
                }
                OtherCalls(ui, others, actions)
            }
        }

        ui.isUnderWay -> Quiet(AT_WORK)

        ui.callsNow == CallsNow.STOPPED -> Quiet("Until Jio is off, callers hear that you're busy.")
    }
}

/** What happens to calls that are not for Jio. */
@Composable
private fun OtherCalls(ui: HomeUi, others: String, actions: HomeActions) {
    when {
        !ui.isCallerIdApp -> Warning(
            "Calls to $others still ring.",
            "Let the app decline them",
            "fix_role",
            actions::becomeCallerIdApp,
        )

        !ui.seesContacts -> Warning(
            "Calls to $others from people in your contacts still ring. Android only lets this app decline them if it " +
                "may see your contacts.",
            "Allow contacts",
            "fix_contacts",
            actions::allowContacts,
        )

        else -> Quiet("People who call $others hear that you're busy.", Modifier.padding(top = 10.dp))
    }
}

@Composable
private fun SwitchedOffText(ui: HomeUi, actions: HomeActions) {
    when {
        ui.comingBack || ui.simsUnknown -> Unit

        !ui.callsOn -> {
            val sims = ui.lineNames.values.toList().inWords().ifEmpty { "your SIMs" }
            Quiet(
                "The app switches $sims off for you, and callers hear that the phone is switched off. " +
                    "Wi-Fi keeps working, without flight mode. Meanwhile you can't make calls or get SMS.",
            )
        }

        ui.isDone -> Quiet(
            "Callers hear that the phone is switched off. Wi-Fi keeps working. You can't make calls or " +
                "get SMS until you turn this off.",
        )

        ui.isUnderWay -> Quiet(AT_WORK)

        ui.callsNow == CallsNow.STOPPED -> Quiet("Until every SIM is off, callers hear that you're busy.")
    }
}

/** Everything on the way to what the user wants, and what to do when the app gets stuck. */
@Composable
private fun StepList(ui: HomeUi, actions: HomeActions) {
    ui.steps.forEachIndexed { index, step ->
        StepRow(index + 1, step.inWords(), detail = null, done = step.done, underWay = step.underWay)
    }
    if (ui.isUnderWay || ui.isDone) return
    val left = ui.steps.first { !it.done }
    if (left is CutStep) return CutHelp(left, ui.cut, actions)

    // The access point comes first, so as long as that is not done, it is what the app is stuck at.
    val atPoint = left is PointStep
    val problem = ui.trouble?.inWords(ui.lineNames, ui.comingBack)
    val hint = when {
        problem == null -> null
        atPoint && ui.trouble?.why != Why.NO_JIO -> {
            val old = ui.oldPoint.ifEmpty { "your old one" }
            "By hand: open the access points of Jio, select $old and delete Quiet."
        }
        ui.steps.any { it is ReconnectStep && !it.done } && !atPoint -> "Or restart the phone, which also reconnects Jio."
        else -> null
    }
    if (problem != null) Warning(listOfNotNull(problem, hint).joinToString(" "))
    Actions {
        MainButton(if (ui.trouble == null) "Carry on" else "Try again", "try_again", onClick = actions::tryAgain)
        if (atPoint && ui.trouble?.why != Why.NO_JIO) LinkButton("Open access points", "open_points", actions::openAccessPoints)
        else LinkButton("Open SIM page", "open_sims", actions::openSimPage)
        if (!ui.trouble?.page.isNullOrEmpty()) LinkButton("Copy details", "copy_details", actions::copyDetails)
    }
}

private fun Step.inWords(): String = when (this) {
    is SimStep -> when {
        done -> "The ${line.name} SIM is ${if (turnOn) "on" else "off"}"
        underWay -> "Switching the ${line.name} SIM ${if (turnOn) "on" else "off"}"
        else -> "The ${line.name} SIM is still ${if (turnOn) "off" else "on"}"
    }

    is PointStep -> when {
        done -> "Jio has its old access point back"
        underWay -> "Bringing Jio's old access point back"
        else -> "Jio's old access point is not back yet"
    }

    is ReconnectStep -> when {
        done -> "Jio has reconnected"
        underWay -> "Reconnecting Jio"
        else -> "Jio has to reconnect"
    }

    is CutStep -> when {
        done -> "The calls to Jio are cut"
        underWay -> if (cutting) "Cutting the calls to Jio" else "Letting calls to Jio in again"
        else -> if (cutting) "The calls to Jio are not cut yet" else "The calls to Jio are still cut"
    }
}

private fun Trouble.inWords(names: Map<Int, String>, comingBack: Boolean): String {
    val sim = names[slot]?.let { "the $it SIM" } ?: "the SIM"
    return when (why) {
        Why.NO_SERVICE ->
            "The app could not press anything, because Android has not started it for that. Switch it off and on " +
                "again in the accessibility settings, then try again."

        // Two people with a Galaxy S21 had this after both SIMs were off, and this helped them.
        Why.NO_PAGE -> if (comingBack) {
            "The phone's SIM page did not open. If it keeps closing, restart the phone. If that does not " +
                "help, clear the data of the app called Call settings in the phone's app list."
        } else {
            "The phone's SIM page did not open."
        }

        Why.NO_SWITCH -> "The app did not find the switch of $sim on the SIM page."
        Why.NO_CHANGE -> "The switch was pressed, but $sim did not change in time."
        Why.NO_JIO -> "The app does not see a Jio SIM that is on."
        Why.NO_LIST -> "The phone's page for access points did not open."
        Why.OTHER_SIM -> "The app did not find Jio's access points on the phone's page."
        Why.STUCK -> "The app got stuck on the phone's page for access points."
        Why.REFUSED -> "The phone did not accept the access point. It says: $at"
        Why.NOT_CUT -> "Android did not go along with it. It says: $at"
        Why.NO_WIFI -> NEEDS_WIFI
        Why.NO_WAY ->
            "The app did not find its way through the phone's developer options. Try again, and if it asks for something " +
                "at the top of the screen, do that."
        Why.GREYED_OUT ->
            "The phone doesn't let anyone switch on wireless debugging. In the phone's settings, under Security and " +
                "privacy, switch off Auto Blocker. Then try again."
        // On Galaxy phones that took over the settings of an older one, this has helped with other apps that pair.
        Why.NOT_PAIRED ->
            "The phone did not accept the app's answer to its code. Switch Developer options off in the phone's settings, " +
                "restart the phone and try again."
        Why.NO_DEBUGGING ->
            "The phone's wireless debugging did not start. If the phone asks whether to allow it on this network, tap " +
                "Allow. If it doesn't ask, restart the phone and try again."
        Why.FORGOTTEN -> "The phone doesn't know the app any more, so the app has to set itself up again."
        Why.NO_HELPER -> listOfNotNull(
            "The part of the app that cuts the calls did not start. Restart the phone and try again.",
            at.takeIf(String::isNotBlank)?.let { "The phone says: $it" },
        ).joinToString(" ")
        Why.STILL_OPEN -> "The gentle way does nothing on this phone: its connection for calls stays up."
        Why.MISTAKE -> "Something in the app itself went wrong."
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
