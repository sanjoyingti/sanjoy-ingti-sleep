package com.sanjoyingti.sleep

import com.sanjoyingti.sleep.calls.CutStep
import com.sanjoyingti.sleep.calls.Line
import com.sanjoyingti.sleep.calls.Steps
import com.sanjoyingti.sleep.ui.AppSummary
import com.sanjoyingti.sleep.ui.CallsNow
import com.sanjoyingti.sleep.ui.HomeUi
import com.sanjoyingti.sleep.ui.Quietness
import com.sanjoyingti.sleep.ui.quietness
import com.sanjoyingti.sleep.ui.summary
import org.junit.Assert.assertEquals
import org.junit.Test

/** The top of the screen must never claim more than is true. */
class SummaryTest {

    private fun ui(apps: Boolean, switch: Boolean, now: CallsNow) = HomeUi(
        appsOn = apps,
        appsSettled = apps,
        apps = AppSummary(listOf("Chrome"), listOf("WhatsApp"), 12),
        secondProfile = false,
        callsOn = switch,
        mode = CallMode.BUSY,
        lineNames = emptyMap(),
        others = emptyList(),
        callsNow = now,
        seesContacts = true,
        isCallerIdApp = true,
        steps = emptyList(),
        comingBack = false,
        trouble = null,
        oldPoint = "",
        oldDiverts = emptyList(),
        problem = null,
    )

    @Test
    fun `nobody can call only when both really work`() {
        val claims = "Nobody can call you"
        for (apps in listOf(true, false)) for (switch in listOf(true, false)) for (now in CallsNow.entries) {
            val ui = ui(apps, switch, now)
            val both = apps && now == CallsNow.STOPPED
            assertEquals("$apps $switch $now", both, ui.summary().first == claims)
            assertEquals("$apps $switch $now", both, ui.quietness() == Quietness.FULLY)
        }
    }

    @Test
    fun `everyone can reach you only when nothing is switched on`() {
        for (apps in listOf(true, false)) for (switch in listOf(true, false)) for (now in CallsNow.entries) {
            val normal = !apps && !switch && now == CallsNow.RINGING
            assertEquals("$apps $switch $now", normal, ui(apps, switch, now).summary().first == "Everyone can reach you")
        }
    }

    @Test
    fun `an unfinished wall does not count as cut off`() {
        val ui = ui(apps = true, switch = false, now = CallsNow.RINGING).copy(appsSettled = false)
        assertEquals(Quietness.NONE, ui.quietness())
        assertEquals("Everyone can reach you", ui.summary().first)
    }

    @Test
    fun `while SIMs are being switched it does not claim to be done`() {
        val state = State(callsStopped = true, callMode = CallMode.SWITCHED_OFF)
        val steps = Steps.of(state, listOf(Line(0, "Jio", on = true)), underWay = true)
        val ui = ui(apps = true, switch = true, now = CallsNow.RINGING).copy(mode = CallMode.SWITCHED_OFF, steps = steps)
        assertEquals("Switching your SIMs off", ui.summary().first)
        assertEquals("Calls are not back yet", ui.copy(callsNow = CallsNow.NOT_BACK, steps = emptyList()).summary().first)
    }

    @Test
    fun `cutting only the calls is not praised before someone has tried it`() {
        val ui = ui(apps = true, switch = true, now = CallsNow.RINGING)
            .copy(mode = CallMode.NOT_REACHABLE, keepsInternet = true, steps = listOf(CutStep(cutting = true, done = false, underWay = true)))
        assertEquals("Cutting calls to Jio", ui.summary().first)
        val cut = ui.copy(callsNow = CallsNow.UNCHECKED, steps = listOf(CutStep(cutting = true, done = true, underWay = false)))
        assertEquals("Calls to Jio are cut" to "Check it once with a call, see below.", cut.summary())
        assertEquals(Quietness.PARTLY, cut.quietness())
        val back = ui.copy(callsNow = CallsNow.NOT_BACK, callsOn = false, steps = listOf(CutStep(cutting = false, done = false, underWay = true)))
        assertEquals("Letting calls in again", back.summary().first)
    }
}
