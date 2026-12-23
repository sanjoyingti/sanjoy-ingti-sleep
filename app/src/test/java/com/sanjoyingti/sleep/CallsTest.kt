package com.sanjoyingti.sleep

import com.sanjoyingti.sleep.calls.Carriers
import com.sanjoyingti.sleep.calls.Errand
import com.sanjoyingti.sleep.calls.Line
import com.sanjoyingti.sleep.calls.Piece
import com.sanjoyingti.sleep.calls.Plan
import com.sanjoyingti.sleep.calls.SimPage
import com.sanjoyingti.sleep.calls.SimStep
import com.sanjoyingti.sleep.calls.Step
import com.sanjoyingti.sleep.calls.Steps
import com.sanjoyingti.sleep.ui.inWords
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CarriersTest {

    @Test
    fun `familiar names win over what the phone reports`() {
        assertEquals("Jio", Carriers.name(listOf("Jio 4G", "Jio True5G"), "405", "861", 0))
        assertEquals("Airtel", Carriers.name(listOf("airtel"), "404", "31", 1))
        assertEquals("Vi", Carriers.name(listOf("Vi India"), "404", "20", 1))
        assertEquals("BSNL", Carriers.name(listOf("BSNL Mobile"), "404", "80", 0))
    }

    @Test
    fun `Jio is recognised by its network number when the name is missing`() {
        assertEquals("Jio", Carriers.name(listOf(null, ""), "405", "857", 0))
        assertEquals("Jio", Carriers.name(listOf("SIM 1"), "405", "840", 0))
        assertEquals("SIM 2", Carriers.name(listOf(null, " "), "404", "10", 1))
        assertEquals("Vivacom", Carriers.name(listOf("Vivacom"), "284", "03", 0))
    }

    @Test
    fun `a name on the SIM page is matched to the SIM, however it is written`() {
        assertTrue(Carriers.same("Jio True5G", "Jio"))
        assertTrue(Carriers.same(" airtel ", "Airtel"))
        assertTrue(Carriers.same("T-Mobile", "T-Mobile"))
        assertFalse(Carriers.same("Jio True5G", "Airtel"))
        assertFalse(Carriers.same("Mobile data", "T-Mobile"))
        assertFalse(Carriers.same("SIM 2", "SIM 1"))
    }
}


class StepsTest {

    private val jio = Line(0, "Jio", on = true)
    private val airtel = Line(1, "Airtel", on = true)
    private val both = listOf(jio, airtel)

    private val off = State(callsStopped = true, callMode = CallMode.SWITCHED_OFF)
    private val quiet = State(callsStopped = true, callMode = CallMode.NOT_REACHABLE)

    private fun State.steps(lines: List<Line> = both) = Steps.of(this, lines, underWay = false)

    @Test
    fun `a SIM is done when the phone says so, not when its switch was pressed`() {
        val steps = Steps.of(off, listOf(jio, airtel.copy(on = false)), underWay = true)
        assertEquals(listOf(false, true), steps.map { it.done })
    }

    @Test
    fun `only the SIMs the app switched off come back`() {
        val none = both.map { it.copy(on = false) }
        val step = State(simsOff = listOf(1)).steps(none).single() as SimStep
        assertEquals("Airtel", step.line.name)
        assertFalse(step.done)
        assertTrue(State(simsOff = listOf(1)).steps().all { it.done })
    }

    @Test
    fun `Jio is not reachable only once it has connected anew`() {
        assertEquals(listOf(false, false), quiet.steps().map { it.done })
        assertEquals(listOf(false, false), quiet.copy(quietPoint = QuietPoint.TOUCHED).steps().map { it.done })
        assertEquals(listOf(true, false), quiet.copy(quietPoint = QuietPoint.SELECTED, reconnect = true).steps().map { it.done })
        assertEquals(listOf(true, true), quiet.copy(quietPoint = QuietPoint.SELECTED).steps().map { it.done })
        // A SIM that did not come back is named.
        val stuck = quiet.copy(quietPoint = QuietPoint.SELECTED, simsOff = listOf(0, 1)).steps(listOf(jio, airtel.copy(on = false)))
        assertEquals(listOf(true, true, false), stuck.map { it.done })
    }

    @Test
    fun `calls are back only when nothing is left to put right`() {
        assertEquals(emptyList<Step>(), State().steps())
        assertEquals(listOf(false, false), State(quietPoint = QuietPoint.SELECTED).steps().map { it.done })
        assertEquals(listOf(true, false), State(reconnect = true).steps().map { it.done })
        for (state in listOf(State(quietPoint = QuietPoint.TOUCHED), State(reconnect = true), State(simsOff = listOf(0)))) {
            assertTrue("$state", Plan.isComingBack(state))
            assertTrue("$state", Plan.isComingBack(state.copy(callsStopped = true, callMode = CallMode.BUSY)))
        }
        assertFalse(Plan.isComingBack(State()))
        assertFalse(Plan.isComingBack(quiet.copy(quietPoint = QuietPoint.SELECTED)))
    }

    @Test
    fun `the mobile data SIM goes off last, so it comes back first`() {
        assertEquals(listOf(1, 0), Steps.orderOff(setOf(0, 1), dataSlot = 0))
        assertEquals(listOf(0, 1), Steps.orderOff(setOf(0, 1), dataSlot = 1))
        assertEquals(listOf(0, 1), Steps.orderOff(setOf(1, 0), dataSlot = null))
        assertEquals(listOf(1), Steps.orderOff(setOf(1), dataSlot = 0))
        assertEquals(emptyList<Int>(), Steps.orderOff(emptySet(), dataSlot = 0))
    }
}

class PlanTest {

    private val both = setOf(0, 1)

    /** Does what the plan says, the way [com.sanjoyingti.sleep.calls.Autopilot] notes it down. */
    private fun run(start: State, on: Set<Int> = both): Pair<List<Errand>, State> {
        var state = start
        var simsOn = on
        val errands = mutableListOf<Errand>()
        while (true) {
            val errand = Plan.next(state, simsOn) ?: return errands to state
            errands += errand
            assertTrue("$errands", errands.size < 9)
            when (errand) {
                Errand.SET_ACCESS_POINT -> {
                    assertTrue("the Jio SIM is off", 0 in simsOn)
                    state = state.copy(quietPoint = QuietPoint.SELECTED, reconnect = true)
                }
                Errand.RESTORE_ACCESS_POINT -> {
                    assertTrue("the Jio SIM is off", 0 in simsOn)
                    state = state.copy(quietPoint = QuietPoint.GONE, reconnect = state.reconnect || state.quietPoint == QuietPoint.SELECTED)
                }
                Errand.SIMS_OFF -> {
                    state = state.copy(simsOff = (simsOn.toList() + state.simsOff).distinct(), reconnect = false)
                    simsOn = emptySet()
                }
                Errand.SIMS_ON -> {
                    simsOn = simsOn + state.simsOff
                    state = state.copy(simsOff = emptyList())
                }
            }
        }
    }

    private fun State.wants(mode: CallMode?) = copy(callsStopped = mode != null, callMode = mode ?: callMode)

    @Test
    fun `Jio gets its access point and connects anew, and the other way round`() {
        val (there, quiet) = run(State().wants(CallMode.NOT_REACHABLE))
        assertEquals(listOf(Errand.SET_ACCESS_POINT, Errand.SIMS_OFF, Errand.SIMS_ON), there)
        assertTrue(quiet.isQuiet)

        val (back, normal) = run(quiet.wants(null))
        assertEquals(listOf(Errand.RESTORE_ACCESS_POINT, Errand.SIMS_OFF, Errand.SIMS_ON), back)
        assertFalse(Plan.isComingBack(normal))
    }

    @Test
    fun `from every state every wish is reached`() {
        val wishes = CallMode.entries + null
        for (from in wishes) for (point in QuietPoint.entries) for (reconnect in listOf(true, false))
            for (off in listOf(emptyList(), listOf(0), listOf(1, 0))) for (to in wishes) {
                val start = State(quietPoint = point, reconnect = reconnect, simsOff = off).wants(from).wants(to)
                val (errands, end) = run(start, both - off.toSet())
                val name = "$from $point reconnect=$reconnect off=$off to $to: $errands"
                assertEquals(name, to == CallMode.NOT_REACHABLE, end.isQuiet)
                assertEquals(name, to == CallMode.SWITCHED_OFF, end.simsOff.isNotEmpty())
                assertEquals(name, to == CallMode.NOT_REACHABLE, end.quietPoint != QuietPoint.GONE)
                assertFalse(name, end.reconnect)
            }
    }

    @Test
    fun `going from not reachable to switched off takes the SIMs off only once`() {
        val quiet = State(quietPoint = QuietPoint.SELECTED).wants(CallMode.SWITCHED_OFF)
        assertEquals(listOf(Errand.RESTORE_ACCESS_POINT, Errand.SIMS_OFF), run(quiet).first)
    }

    @Test
    fun `nothing is pressed when nothing is wanted`() {
        assertNull(Plan.next(State(), both))
        assertNull(Plan.next(State().wants(CallMode.BUSY), both))
        assertNull(Plan.next(State().wants(CallMode.SWITCHED_OFF), emptySet()))
    }
}

class SimPageTest {

    private val names = mapOf(0 to "Jio", 1 to "Airtel")

    private fun text(text: String, top: Int, id: String? = null) =
        Piece(id, text, isSwitch = false, checked = false, enabled = true, top, top + 60)

    private fun switch(top: Int, on: Boolean = true, enabled: Boolean = true) =
        Piece("android:id/switch_widget", null, isSwitch = true, checked = on, enabled, top, top + 70)

    private fun simName(text: String, top: Int) =
        text(text, top, "com.samsung.android.app.telephonyui:id/simName")

    /** The SIM manager of a Galaxy S25 Ultra: two SIMs, and further down a switch that is none of our business. */
    private fun samsung(first: Piece, second: Piece, vararg more: Piece) = SimPage(
        listOf(
            text("SIM manager", 260),
            text("SIM cards", 460),
            simName("SIM 1", 560), text("Jio True5G", 630, "x:id/plmn"), first,
            simName("SIM 2", 850), text("airtel", 920, "x:id/plmn"), second,
            text("Preferred SIMs", 1580),
            text("Calls", 1700), text("SIM 1", 1770),
            text("Mobile data", 2130), text("SIM 1", 2200),
            text("Data switching and backup calling", 2420), switch(2415, on = false),
            *more,
        ),
        rowReach = 116,
    )

    @Test
    fun `on a Galaxy the two SIM switches are found, and the third switch is left alone`() {
        val first = switch(615)
        val second = switch(905)
        val page = samsung(first, second)
        assertEquals(listOf(first, second), page.simSwitches(names.values))
        assertSame(first, page.switchOf(0, names))
        assertSame(second, page.switchOf(1, names))
    }

    @Test
    fun `nicknames on the page do not matter`() {
        val page = SimPage(
            listOf(simName("Office", 560), switch(615), simName("Home", 850), switch(905)),
            rowReach = 116,
        )
        assertEquals(2, page.simSwitches(names.values).size)
        assertSame(page.simSwitches(names.values)[1], page.switchOf(1, names))
    }

    @Test
    fun `with one of the two switches missing, the other one does not pass for it`() {
        val second = switch(905)
        fun check(page: SimPage) {
            assertNull(page.switchOf(0, names))
            assertNull(page.switchOf(0, mapOf(0 to "Jio")))
        }
        check(SimPage(listOf(simName("SIM 1", 560), simName("SIM 2", 850), second), rowReach = 116))
        check(SimPage(listOf(simName("SIM 2", 850), text("airtel", 920), second), rowReach = 116))
        assertNull(SimPage(listOf(simName("Home", 850), second), rowReach = 116).switchOf(0, names))
        val page = SimPage(listOf(simName("Home", 850), text("airtel", 920), second), rowReach = 116)
        assertNull(page.switchOf(0, names))
        assertSame(second, page.switchOf(1, names))
    }

    @Test
    fun `a SIM without a switch next to it is never mixed up with another switch`() {
        val page = SimPage(
            listOf(simName("SIM 1", 560), simName("SIM 2", 850), text("Data switching", 2420), switch(2415)),
            rowReach = 116,
        )
        assertEquals(emptyList<Piece>(), page.simSwitches(names.values))
        assertNull(page.switchOf(0, names))
    }

    @Test
    fun `on other phones the SIM is found by its name`() {
        val sim = switch(690)
        val page = SimPage(
            listOf(
                text("SIMs", 480), text("T-Mobile", 660), text("+1 555-123-4567", 720), sim,
                text("Mobile data", 860), text("Mobile data", 980), switch(1010),
            ),
            rowReach = 116,
        )
        assertEquals(listOf(sim), page.simSwitches(listOf("T-Mobile")))
        assertSame(sim, page.switchOf(0, mapOf(0 to "T-Mobile")))
        // A single SIM in the second slot is still the only one on the page.
        assertSame(sim, page.switchOf(1, mapOf(1 to "T-Mobile")))
        assertNull(page.switchOf(0, mapOf(0 to "Jio")))
    }

    @Test
    fun `yes is only the button that agrees`() {
        fun button(id: String, enabled: Boolean = true) = Piece(id, "x", false, false, enabled, 0, 10)
        val yes = button("android:id/button1")
        assertSame(yes, SimPage(listOf(button("android:id/button2"), yes), 10).yesButton)
        assertNull(SimPage(listOf(button("android:id/button2"), button("x:id/button1")), 10).yesButton)
        assertNull(SimPage(listOf(button("android:id/button1", enabled = false)), 10).yesButton)
    }

    @Test
    fun `the details for repair hold no phone numbers`() {
        val text = samsung(switch(615), switch(905), text("+91 98765 43210", 700)).describe()
        assertFalse(text, "98765" in text)
        assertTrue(text, "x:id/plmn" in text && "ON" in text && "OFF" in text)
    }
}

class WordsTest {

    @Test
    fun `lists read like a sentence`() {
        assertEquals("", emptyList<String>().inWords())
        assertEquals("Chrome", listOf("Chrome").inWords())
        assertEquals("Chrome and Google", listOf("Chrome", "Google").inWords())
        assertEquals("Chrome, Google and Opera", listOf("Chrome", "Google", "Opera").inWords())
        assertEquals("Chrome, Google and 2 more", listOf("Chrome", "Google", "Opera", "Edge").inWords())
    }
}
