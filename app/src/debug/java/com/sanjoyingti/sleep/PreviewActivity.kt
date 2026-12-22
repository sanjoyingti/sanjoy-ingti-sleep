package com.sanjoyingti.sleep

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.sanjoyingti.sleep.calls.Line
import com.sanjoyingti.sleep.calls.Step
import com.sanjoyingti.sleep.calls.Steps
import com.sanjoyingti.sleep.ui.AppSummary
import com.sanjoyingti.sleep.ui.CallsNow
import com.sanjoyingti.sleep.ui.HomeActions
import com.sanjoyingti.sleep.ui.HomeScreen
import com.sanjoyingti.sleep.ui.HomeUi
import com.sanjoyingti.sleep.ui.OffSetupScreen
import com.sanjoyingti.sleep.ui.Quietness
import com.sanjoyingti.sleep.ui.SleepTheme
import com.sanjoyingti.sleep.ui.quietness

/** `am start -n com.sanjoyingti.sleep.debug/com.sanjoyingti.sleep.PreviewActivity --es scene off_steps` */
class PreviewActivity : ComponentActivity() {

    private val plan = OffPlan(offSlot = 0, target = "9876543210")
    private fun jio(on: Boolean = true) = Line(0, if (on) 1 else -1, "Jio", true, on, null)
    private fun airtel(diverted: Boolean? = false) = Line(1, 2, "Airtel", false, true, diverted)

    private val base = HomeUi(
        appsOn = false,
        appsSettled = false,
        apps = AppSummary(listOf("Chrome", "Google", "Samsung Internet"), listOf("WhatsApp", "Messenger"), 86),
        secondProfile = false,
        callsOn = false,
        mode = CallMode.BUSY,
        lineNames = mapOf(0 to "Jio", 1 to "Airtel"),
        callsNow = CallsNow.RINGING,
        plan = null,
        steps = emptyList(),
        comingBack = false,
        needsPhoneAccess = false,
        seesContacts = true,
        isCallerIdApp = true,
        keepsDivert = false,
        wrongSim = null,
        problem = null,
    )

    private fun going(lines: List<Line>, state: State) = base.copy(
        appsOn = true,
        appsSettled = true,
        callsOn = true,
        mode = CallMode.SWITCHED_OFF,
        plan = plan,
        steps = Steps.goingOff(plan, lines, state),
    ).let { ui -> if (ui.steps.all(Step::done)) ui.copy(callsNow = CallsNow.STOPPED) else ui }

    private fun back(jio: Line, state: State) = base.copy(
        mode = CallMode.SWITCHED_OFF,
        plan = plan,
        comingBack = true,
        steps = Steps.comingBack(plan, listOf(jio, airtel(true)), state),
    ).let { ui -> if (Steps.ringsAlready(ui.steps)) ui else ui.copy(callsNow = CallsNow.NOT_BACK) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val scene = intent.getStringExtra("scene").orEmpty()
        setContent {
            if (scene.startsWith("setup")) {
                SleepTheme(Quietness.NONE) {
                    OffSetupScreen(
                        hasAccess = scene != "setup_no_access",
                        lines = if (scene == "setup_one") listOf(airtel()) else listOf(jio(), airtel()),
                        plan = null,
                        indian = true,
                        numberOf = { if (scene == "setup_known") "9876543210" else null },
                        onAllowPhone = {},
                        onBack = {},
                        onSave = {},
                    )
                }
            } else {
                val ui = home(scene)
                SleepTheme(ui.quietness()) { HomeScreen(ui, NoActions) }
            }
        }
    }

    private fun home(scene: String): HomeUi = when (scene) {
        "both_busy" -> base.copy(appsOn = true, appsSettled = true, callsOn = true, callsNow = CallsNow.STOPPED)
        "busy_only" -> base.copy(callsOn = true, callsNow = CallsNow.STOPPED)
        "contacts_ring" -> base.copy(callsOn = true, seesContacts = false, callsNow = CallsNow.CONTACTS_RING)
        "role_lost" -> base.copy(callsOn = true, isCallerIdApp = false)
        "second_profile" -> base.copy(appsOn = true, appsSettled = true, secondProfile = true)
        "off_no_plan" -> base.copy(mode = CallMode.SWITCHED_OFF)
        "off_ready" -> base.copy(mode = CallMode.SWITCHED_OFF, plan = plan)
        "off_steps" -> going(listOf(jio(), airtel()), State())
        "off_sent" -> going(listOf(jio(), airtel()), State(diverts = setOf(1)))
        "off_busy_meanwhile" -> going(listOf(jio(), airtel()), State(diverts = setOf(1))).copy(callsNow = CallsNow.STOPPED)
        "off_done" -> going(listOf(jio(false), airtel(true)), State(diverts = setOf(1)))
        "wrong_sim" -> going(listOf(jio().copy(diverted = true), airtel()), State(diverts = setOf(1))).copy(wrongSim = "Jio")
        "off_kept" -> base.copy(mode = CallMode.SWITCHED_OFF, plan = plan, keepsDivert = true)
        "coming_back" -> back(jio(false), State(diverts = setOf(1)))
        "coming_back_divert" -> back(jio(), State(diverts = setOf(1)))
        "coming_back_word" -> back(jio(), State(diverts = setOf(1), confirmed = setOf(1), removing = setOf(1)))
        "coming_back_kept" -> back(jio(), State(diverts = setOf(1), keepDiverts = true))
        else -> base
    }

    private object NoActions : HomeActions {
        override fun setApps(on: Boolean) = Unit
        override fun chooseApps() = Unit
        override fun setCalls(on: Boolean) = Unit
        override fun setMode(mode: CallMode) = Unit
        override fun setUpSwitchedOff() = Unit
        override fun allowContacts() = Unit
        override fun allowPhone() = Unit
        override fun becomeCallerIdApp() = Unit
        override fun dialCode(step: Step) = Unit
        override fun codeWorked(step: Step) = Unit
        override fun leaveDivertOn() = Unit
        override fun endKeptDivert() = Unit
        override fun openSimSettings() = Unit
    }
}
