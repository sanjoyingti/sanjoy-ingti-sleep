package com.sanjoyingti.sleep

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.sanjoyingti.sleep.calls.CutStep
import com.sanjoyingti.sleep.calls.HelperState
import com.sanjoyingti.sleep.calls.Line
import com.sanjoyingti.sleep.calls.Steps
import com.sanjoyingti.sleep.calls.Trouble
import com.sanjoyingti.sleep.calls.Why
import com.sanjoyingti.sleep.ui.AppSummary
import com.sanjoyingti.sleep.ui.CallsNow
import com.sanjoyingti.sleep.ui.CutUi
import com.sanjoyingti.sleep.ui.HelperActions
import com.sanjoyingti.sleep.ui.HelperScreen
import com.sanjoyingti.sleep.ui.HelperUi
import com.sanjoyingti.sleep.ui.HomeActions
import com.sanjoyingti.sleep.ui.HomeScreen
import com.sanjoyingti.sleep.ui.HomeUi
import com.sanjoyingti.sleep.ui.Quietness
import com.sanjoyingti.sleep.ui.SetupScreen
import com.sanjoyingti.sleep.ui.SleepTheme
import com.sanjoyingti.sleep.ui.quietness

/** `am start -n com.sanjoyingti.sleep.debug/com.sanjoyingti.sleep.PreviewActivity --es scene off_working` */
class PreviewActivity : ComponentActivity() {

    private val base = HomeUi(
        appsOn = false,
        appsSettled = false,
        apps = AppSummary(listOf("Chrome", "Google", "Samsung Internet"), listOf("WhatsApp", "Messenger"), 86),
        secondProfile = false,
        callsOn = false,
        mode = CallMode.BUSY,
        lineNames = mapOf(0 to "Jio", 1 to "Airtel"),
        others = listOf("Airtel"),
        callsNow = CallsNow.RINGING,
        seesContacts = true,
        isCallerIdApp = true,
        steps = emptyList(),
        comingBack = false,
        trouble = null,
        oldPoint = "Jio 4G",
        internetOver = "Airtel",
        oldDiverts = emptyList(),
        problem = null,
    )

    private fun sims(jio: Boolean, airtel: Boolean) = listOf(Line(0, "Jio", jio), Line(1, "Airtel", airtel))

    private fun off(jio: Boolean, airtel: Boolean, working: Boolean) = base.copy(
        appsOn = true,
        appsSettled = true,
        callsOn = true,
        mode = CallMode.SWITCHED_OFF,
        steps = Steps.of(State(callsStopped = true, callMode = CallMode.SWITCHED_OFF), sims(jio, airtel), working),
        callsNow = if (jio || airtel) CallsNow.RINGING else CallsNow.STOPPED,
    )

    private fun back(jio: Boolean, airtel: Boolean, working: Boolean) = base.copy(
        mode = CallMode.SWITCHED_OFF,
        comingBack = true,
        steps = Steps.of(State(simsOff = listOf(0, 1)), sims(jio, airtel), working),
        callsNow = if (jio && airtel) CallsNow.RINGING else CallsNow.NOT_BACK,
    )

    private val names = mapOf(0 to "Jio", 1 to "Airtel")

    private fun jio(off: Boolean, working: Boolean, point: QuietPoint = QuietPoint.GONE) = base.copy(
        appsOn = true,
        appsSettled = true,
        callsOn = true,
        mode = CallMode.NOT_REACHABLE,
        steps = Steps.of(
            State(callsStopped = true, callMode = CallMode.NOT_REACHABLE, lineNames = names, quietPoint = point),
            sims(jio = !off, airtel = true),
            working,
        ),
        callsNow = CallsNow.STOPPED,
    )

    private fun jioBack(working: Boolean, point: QuietPoint = QuietPoint.GONE) = base.copy(
        mode = CallMode.NOT_REACHABLE,
        comingBack = true,
        steps = Steps.of(
            State(simsOff = listOf(0).takeIf { point == QuietPoint.GONE }.orEmpty(), lineNames = names, quietPoint = point),
            sims(jio = point != QuietPoint.GONE, airtel = true),
            working,
        ),
        callsNow = CallsNow.NOT_BACK,
    )

    private fun cut(done: Boolean, working: Boolean = false, helper: HelperState = HelperState.READY, works: Boolean? = null) =
        base.copy(
            appsOn = true,
            appsSettled = true,
            callsOn = true,
            mode = CallMode.NOT_REACHABLE,
            keepsInternet = true,
            lineNames = mapOf(0 to "Jio"),
            others = emptyList(),
            isCallerIdApp = false,
            steps = listOf(CutStep(cutting = true, done = done, underWay = working)),
            cut = CutUi(helper, works, stronger = false, strongerFailed = false),
            callsNow = when {
                !done || works == false -> CallsNow.RINGING
                works == true -> CallsNow.STOPPED
                else -> CallsNow.UNCHECKED
            },
        )

    private fun cutBack(helper: HelperState, working: Boolean = false) = cut(done = false).copy(
        callsOn = false,
        comingBack = true,
        steps = listOf(CutStep(cutting = false, done = false, underWay = working)),
        cut = CutUi(helper, works = true, stronger = false, strongerFailed = false),
        callsNow = CallsNow.NOT_BACK,
    )

    private fun trouble(slot: Int, why: Why, at: String = "") = Trouble(slot, why, "100-200 a page", at)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val scene = intent.getStringExtra("scene").orEmpty()
        setContent {
            if (scene.startsWith("helper")) {
                SleepTheme(Quietness.NONE) { HelperScreen(helper(scene), NoActions) {} }
            } else if (scene.startsWith("allow")) {
                SleepTheme(Quietness.NONE) {
                    SetupScreen(
                        mode = CallMode.NOT_REACHABLE.takeUnless { scene == "allow_back" },
                        seesPhone = scene != "allow_phone",
                        canPress = false,
                        hasShortcut = scene in setOf("allow_shortcut", "allow_back"),
                        cameBackWithout = scene == "allow_restricted",
                        byHand = if (scene == "allow_back") "switch Jio on" else "switch Jio off",
                        onAllowPhone = {},
                        onOpenAccessibility = {},
                        onOpenAppInfo = {},
                        onByHand = {},
                        onBack = {},
                    )
                }
            } else {
                val ui = home(scene)
                SleepTheme(ui.quietness()) { HomeScreen(ui, NoActions) }
            }
        }
    }

    private fun helper(scene: String) = HelperUi(
        state = when (scene) {
            "helper_get" -> HelperState.MISSING
            "helper_old" -> HelperState.OLD
            "helper_allow", "helper_refused" -> HelperState.NOT_ALLOWED
            else -> HelperState.STOPPED
        },
        knownHere = scene in setOf("helper_again", "helper_again_off"),
        seesPhone = scene != "helper_get",
        hasDeveloperOptions = scene !in setOf("helper_developer", "helper_again_off"),
        hasUsbDebugging = scene !in setOf("helper_developer", "helper_usb", "helper_again_off"),
        isRefused = scene == "helper_refused",
    )

    private fun home(scene: String): HomeUi = when (scene) {
        "cut_ready" -> cut(done = false).copy(callsOn = false, steps = emptyList(), appsOn = false)
        "cut_working" -> cut(done = false, working = true)
        "cut_check" -> cut(done = true)
        "cut_check_airtel" -> cut(done = true).copy(others = listOf("Airtel"), lineNames = names)
        "cut_done" -> cut(done = true, works = true)
        "cut_fails" -> cut(done = true, works = false)
        "cut_fails_too" -> cut(done = true, works = false).run { copy(cut = cut.copy(stronger = true)) }
        "cut_no_helper" -> cut(done = false, helper = HelperState.STOPPED)
        "cut_stuck" -> cut(done = false).run { copy(cut = cut.copy(trouble = trouble(0, Why.STILL_OPEN))) }
        "cut_back" -> cutBack(HelperState.READY, working = true)
        "cut_back_no_helper" -> cutBack(HelperState.STOPPED)
        "both_busy" -> base.copy(appsOn = true, appsSettled = true, callsOn = true, callsNow = CallsNow.STOPPED)
        "busy_only" -> base.copy(callsOn = true, callsNow = CallsNow.STOPPED)
        "contacts_ring" -> base.copy(callsOn = true, seesContacts = false, callsNow = CallsNow.CONTACTS_RING)
        "role_lost" -> base.copy(callsOn = true, isCallerIdApp = false)
        "second_profile" -> base.copy(appsOn = true, appsSettled = true, secondProfile = true)
        "off_ready" -> base.copy(mode = CallMode.SWITCHED_OFF)
        "off_working" -> off(jio = true, airtel = false, working = true)
        "off_done" -> off(jio = false, airtel = false, working = false)
        "off_stuck" -> off(jio = true, airtel = false, working = false).copy(trouble = trouble(0, Why.NO_SWITCH))
        "off_busy_meanwhile" -> off(jio = true, airtel = true, working = false)
            .copy(trouble = trouble(1, Why.NO_CHANGE), callsNow = CallsNow.STOPPED)
        "back_working" -> back(jio = true, airtel = false, working = true)
        "back_stuck" -> back(jio = false, airtel = false, working = false).copy(trouble = trouble(0, Why.NO_PAGE))
        "back_waiting" -> back(jio = false, airtel = false, working = false)
        "back_done" -> back(jio = true, airtel = true, working = false)
        "jio_ready" -> base.copy(mode = CallMode.NOT_REACHABLE)
        "jio_working" -> jio(off = false, working = true).copy(isCallerIdApp = false, callsNow = CallsNow.RINGING)
        "jio_done" -> jio(off = true, working = false)
        "jio_others_ring" -> jio(off = true, working = false).copy(isCallerIdApp = false, callsNow = CallsNow.OTHERS_RING)
        "jio_no_internet" -> jio(off = true, working = false).copy(internetOver = null, lacksInternet = true)
        "jio_only" -> jio(off = true, working = false).copy(others = emptyList(), internetOver = null)
        "jio_stuck" -> jio(off = false, working = false).copy(trouble = trouble(0, Why.NO_CHANGE))
        "jio_cleaning" -> jio(off = false, working = true, QuietPoint.SELECTED)
        "jio_not_cleaned" -> jio(off = false, working = false, QuietPoint.SELECTED).copy(trouble = trouble(0, Why.STUCK, "delete"))
        "jio_back" -> jioBack(working = true)
        "jio_back_cleaning" -> jioBack(working = false, QuietPoint.SELECTED)
        "sims_unknown" -> off(jio = true, airtel = true, working = false).copy(steps = emptyList())
        "old_divert" -> base.copy(mode = CallMode.SWITCHED_OFF, oldDiverts = listOf("Airtel"))
        else -> base
    }

    private object NoActions : HomeActions, HelperActions {
        override fun setWay(keepsInternet: Boolean) = Unit
        override fun setUpHelper() = Unit
        override fun cutChecked(works: Boolean) = Unit
        override fun tryStronger() = Unit
        override fun tryCutAgain() = Unit
        override fun pointsReset() = Unit
        override fun copyReport() = Unit
        override fun allowPhone() = Unit
        override fun getHelper() = Unit
        override fun openAboutPhone() = Unit
        override fun openDeveloperOptions() = Unit
        override fun openHelper() = Unit
        override fun askHelper() = Unit
        override fun setApps(on: Boolean) = Unit
        override fun chooseApps() = Unit
        override fun setCalls(on: Boolean) = Unit
        override fun setMode(mode: CallMode) = Unit
        override fun setUp() = Unit
        override fun allowContacts() = Unit
        override fun becomeCallerIdApp() = Unit
        override fun tryAgain() = Unit
        override fun openSimPage() = Unit
        override fun openAccessPoints() = Unit
        override fun copyDetails() = Unit
        override fun dialEndOfDivert(name: String) = Unit
        override fun forgetOldDiverts() = Unit
    }
}
