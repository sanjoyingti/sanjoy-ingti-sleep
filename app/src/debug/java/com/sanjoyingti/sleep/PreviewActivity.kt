package com.sanjoyingti.sleep

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.sanjoyingti.sleep.calls.Line
import com.sanjoyingti.sleep.calls.Steps
import com.sanjoyingti.sleep.calls.Trouble
import com.sanjoyingti.sleep.calls.Why
import com.sanjoyingti.sleep.ui.AppSummary
import com.sanjoyingti.sleep.ui.CallsNow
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
        callsNow = CallsNow.RINGING,
        seesContacts = true,
        isCallerIdApp = true,
        canSwitchSims = true,
        steps = emptyList(),
        comingBack = false,
        trouble = null,
        oldDiverts = emptyList(),
        problem = null,
    )

    private fun sims(jio: Boolean, airtel: Boolean) = listOf(Line(0, "Jio", jio), Line(1, "Airtel", airtel))

    private fun off(jio: Boolean, airtel: Boolean, working: Boolean) = base.copy(
        appsOn = true,
        appsSettled = true,
        callsOn = true,
        mode = CallMode.SWITCHED_OFF,
        steps = Steps.switchingOff(sims(jio, airtel), working),
        callsNow = if (jio || airtel) CallsNow.RINGING else CallsNow.STOPPED,
    )

    private fun back(jio: Boolean, airtel: Boolean, working: Boolean) = base.copy(
        mode = CallMode.SWITCHED_OFF,
        comingBack = true,
        steps = Steps.switchingOn(State(simsOff = listOf(0, 1)), sims(jio, airtel), working),
        callsNow = if (jio && airtel) CallsNow.RINGING else CallsNow.NOT_BACK,
    )

    private fun trouble(slot: Int, why: Why) = Trouble(slot, why, "100-200 a page")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val scene = intent.getStringExtra("scene").orEmpty()
        setContent {
            if (scene.startsWith("setup")) {
                SleepTheme(Quietness.NONE) {
                    SetupScreen(
                        seesPhone = scene != "setup",
                        canPress = scene == "setup_ready",
                        cameBackWithout = scene == "setup_restricted",
                        onAllowPhone = {},
                        onOpenAccessibility = {},
                        onOpenAppInfo = {},
                        onBack = {},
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
        "off_not_set_up" -> base.copy(mode = CallMode.SWITCHED_OFF, canSwitchSims = false)
        "off_ready" -> base.copy(mode = CallMode.SWITCHED_OFF)
        "off_working" -> off(jio = true, airtel = false, working = true)
        "off_done" -> off(jio = false, airtel = false, working = false)
        "off_stuck" -> off(jio = true, airtel = false, working = false).copy(trouble = trouble(0, Why.NO_SWITCH))
        "off_busy_meanwhile" -> off(jio = true, airtel = true, working = false)
            .copy(trouble = trouble(1, Why.NO_CHANGE), callsNow = CallsNow.STOPPED)
        "back_working" -> back(jio = true, airtel = false, working = true)
        "back_stuck" -> back(jio = false, airtel = false, working = false).copy(trouble = trouble(0, Why.NO_PAGE))
        "back_not_allowed" -> back(jio = false, airtel = false, working = false).copy(canSwitchSims = false)
        "back_done" -> back(jio = true, airtel = true, working = false)
        "sims_unknown" -> off(jio = true, airtel = true, working = false).copy(steps = emptyList(), canSwitchSims = false)
        "old_divert" -> base.copy(mode = CallMode.SWITCHED_OFF, oldDiverts = listOf("Airtel"))
        else -> base
    }

    private object NoActions : HomeActions {
        override fun setApps(on: Boolean) = Unit
        override fun chooseApps() = Unit
        override fun setCalls(on: Boolean) = Unit
        override fun setMode(mode: CallMode) = Unit
        override fun setUpSwitchedOff() = Unit
        override fun allowContacts() = Unit
        override fun becomeCallerIdApp() = Unit
        override fun switchSimsAgain() = Unit
        override fun openSimPage() = Unit
        override fun copyDetails() = Unit
        override fun dialEndOfDivert(name: String) = Unit
        override fun forgetOldDiverts() = Unit
    }
}
