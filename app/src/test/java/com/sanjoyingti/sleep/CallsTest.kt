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


private val names = mapOf(0 to "Jio", 1 to "Airtel")

class StepsTest {

    private val jio = Line(0, "Jio", on = true)
    private val airtel = Line(1, "Airtel", on = true)
    private val both = listOf(jio, airtel)

    private val off = State(callsStopped = true, callMode = CallMode.SWITCHED_OFF, lineNames = names)
    private val jioOff = State(callsStopped = true, callMode = CallMode.NOT_REACHABLE, lineNames = names)

    private fun State.steps(lines: List<Line> = both) = Steps.of(this, lines, underWay = false)

    @Test
    fun `a SIM is done when the phone says so, not when its switch was pressed`() {
        val steps = Steps.of(off, listOf(jio, airtel.copy(on = false)), underWay = true)
        assertEquals(listOf(false, true), steps.map { it.done })
    }

    @Test
    fun `for not reachable only Jio goes off`() {
        val step = jioOff.steps().single() as SimStep
        assertEquals("Jio" to false, step.line.name to step.done)
        assertTrue(jioOff.copy(simsOff = listOf(0)).steps(listOf(jio.copy(on = false), airtel)).single().done)
        // After both were off, Airtel has to come back.
        val rest = jioOff.copy(simsOff = listOf(0, 1)).steps(both.map { it.copy(on = false) })
        assertEquals(listOf("Jio" to true, "Airtel" to false), rest.map { (it as SimStep).line.name to it.done })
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
    fun `calls are back only when nothing is left to put right`() {
        assertEquals(emptyList<Step>(), State().steps())
        assertEquals(listOf(false, false), State(quietPoint = QuietPoint.SELECTED).steps().map { it.done })
        assertEquals(listOf(true, false), State(reconnect = true).steps().map { it.done })
        assertEquals(listOf(false, false), jioOff.copy(quietPoint = QuietPoint.SELECTED).steps().map { it.done })
        for (state in listOf(State(quietPoint = QuietPoint.TOUCHED), State(reconnect = true), State(simsOff = listOf(0)))) {
            assertTrue("$state", Plan.isComingBack(state))
            assertTrue("$state", Plan.isComingBack(state.copy(callsStopped = true, callMode = CallMode.BUSY)))
        }
        assertFalse(Plan.isComingBack(State()))
        assertFalse(Plan.isComingBack(jioOff.copy(simsOff = listOf(0))))
    }

    @Test
    fun `the mobile data SIM goes off last and comes back first`() {
        assertEquals(listOf(1, 0), Steps.orderOff(setOf(0, 1), dataSlot = 0))
        assertEquals(listOf(0, 1), Steps.orderOff(setOf(0, 1), dataSlot = 1))
        assertEquals(listOf(0, 1), Steps.orderOff(setOf(1, 0), dataSlot = null))
        assertEquals(listOf(1), Steps.orderOff(setOf(1), dataSlot = 0))
        assertEquals(emptyList<Int>(), Steps.orderOff(emptySet(), dataSlot = 0))
        assertEquals(listOf(0, 1), Steps.orderOn(listOf(1, 0, 1), dataSlot = 0))
        assertEquals(listOf(1, 0), Steps.orderOn(listOf(0, 1), dataSlot = 1))
        assertEquals(listOf(1), Steps.orderOn(listOf(1), dataSlot = 0))
    }
}

class PlanTest {

    /** Two SIMs, and Android's rules for which of them gives mobile internet. */
    private class PretendPhone(on: Set<Int> = setOf(0, 1), var data: Int? = 0) {
        var on = on
            private set
        val pressed = mutableListOf<String>()

        fun switch(slot: Int, turnOn: Boolean) {
            assertTrue("$slot is already ${if (turnOn) "on" else "off"}", (slot in on) != turnOn)
            pressed += "${names[slot]} ${if (turnOn) "on" else "off"}"
            on = if (turnOn) on + slot else on - slot
            if (data !in on && on.size == 1) data = on.single()
        }
    }

    /** Does what the plan says, the way [com.sanjoyingti.sleep.calls.Autopilot] does it. */
    private fun PretendPhone.run(start: State): State {
        var state = start
        var last: Errand? = null
        while (true) {
            val errand = Plan.next(state, on) ?: return state
            assertTrue("$errand twice, $pressed", errand != last)
            last = errand
            when (errand) {
                Errand.SET_UP -> {
                    pressed += "set up"
                    state = state.copy(settingUp = false)
                }
                Errand.RESTORE_ACCESS_POINT -> {
                    assertTrue("the Jio SIM is off", 0 in on)
                    pressed += "point"
                    state = state.copy(quietPoint = QuietPoint.GONE, reconnect = state.reconnect || state.quietPoint == QuietPoint.SELECTED)
                }
                Errand.SIMS_OFF -> {
                    val order = Plan.toSwitchOff(state, on, data)
                    state = Plan.noteDown(state, order, data)
                    order.forEach { switch(it, turnOn = false) }
                    state = state.copy(reconnect = false)
                }
                Errand.SIMS_ON -> for (slot in Plan.wantedOn(state)) {
                    switch(slot, turnOn = true)
                    state = state.copy(simsOff = state.simsOff - slot)
                }
            }
            assertTrue("$pressed", pressed.size < 12)
        }
    }

    private fun State.wants(mode: CallMode?) = copy(callsStopped = mode != null, callMode = mode ?: callMode)

    private val start = State(lineNames = names)

    @Test
    fun `for not reachable only Jio goes off, and Airtel takes over the internet`() {
        val phone = PretendPhone()
        val state = phone.run(start.wants(CallMode.NOT_REACHABLE))
        assertEquals(listOf("Jio off"), phone.pressed)
        assertEquals(1, phone.data)
        assertEquals(listOf(0), state.simsOff)

        // Jio is the SIM for mobile data again only if it comes back while no other SIM is on.
        phone.pressed.clear()
        val normal = phone.run(state.wants(null))
        assertEquals(listOf("Airtel off", "Jio on", "Airtel on"), phone.pressed)
        assertEquals(0, phone.data)
        assertFalse(Plan.isComingBack(normal))
    }

    @Test
    fun `where Airtel gives the internet anyway, it is left alone`() {
        val phone = PretendPhone(data = 1)
        phone.run(phone.run(start.wants(CallMode.NOT_REACHABLE)).wants(null))
        assertEquals(listOf("Jio off", "Jio on"), phone.pressed)
        assertEquals(1, phone.data)
    }

    @Test
    fun `from one way of stopping calls to the other no SIM is switched for nothing`() {
        val phone = PretendPhone()
        val jioOff = phone.run(start.wants(CallMode.NOT_REACHABLE))
        val allOff = phone.run(jioOff.wants(CallMode.SWITCHED_OFF))
        phone.run(allOff.wants(CallMode.NOT_REACHABLE))
        assertEquals(listOf("Jio off", "Airtel off", "Airtel on"), phone.pressed)
    }

    @Test
    fun `the access point of version 1-2 goes first`() {
        val left = start.copy(quietPoint = QuietPoint.SELECTED)
        val stopped = PretendPhone()
        stopped.run(left.wants(CallMode.NOT_REACHABLE))
        assertEquals(listOf("point", "Jio off"), stopped.pressed)
        val back = PretendPhone()
        back.run(left)
        assertEquals(listOf("point", "Airtel off", "Jio off", "Jio on", "Airtel on"), back.pressed)
    }

    @Test
    fun `from every state every wish is reached, and in the end everything is as it was`() {
        val wishes = CallMode.entries.map { it to false } + (CallMode.NOT_REACHABLE to true) + (null to false)
        fun State.wants(wish: Pair<CallMode?, Boolean>) = copy(keepsInternet = wish.second).wants(wish.first)
        for (data in listOf(0, 1)) for (point in QuietPoint.entries) for (reconnect in listOf(true, false))
            for (off in listOf(emptyList(), listOf(0), listOf(1), Steps.orderOn(listOf(0, 1), data)))
                for (from in wishes) for (to in wishes) {
                    val name = "$from to $to, $point reconnect=$reconnect off=$off data=$data"
                    val on = setOf(0, 1) - off.toSet()
                    val phone = PretendPhone(on, if (data in on) data else on.singleOrNull())
                    val state = start.copy(quietPoint = point, reconnect = reconnect, simsOff = off, dataSlot = data)
                    val between = phone.run(state.wants(from).wants(to)).let {
                        // The rest is done without the phone's settings pages.
                        if (it.wantsCallsCut) it.copy(quietPoint = QuietPoint.GONE, reconnect = false) else it
                    }
                    val wanted = when (to) {
                        CallMode.NOT_REACHABLE to false -> setOf(1)
                        CallMode.SWITCHED_OFF to false -> emptySet()
                        else -> setOf(0, 1)
                    }
                    assertEquals(name, wanted, phone.on)
                    assertEquals(name, setOf(0, 1) - wanted, between.simsOff.toSet())
                    assertEquals(name, QuietPoint.GONE to false, between.quietPoint to between.reconnect)

                    val end = phone.run(between.wants(null))
                    assertEquals(name, setOf(0, 1), phone.on)
                    assertEquals(name, data, phone.data)
                    assertFalse(name, Plan.isComingBack(end))
                }
    }

    @Test
    fun `cutting only the calls leaves the SIMs alone, and brings back what is off`() {
        val cut = start.copy(keepsInternet = true).wants(CallMode.NOT_REACHABLE)
        assertNull(Plan.next(cut, setOf(0, 1)))
        assertNull(Plan.next(cut.copy(quietPoint = QuietPoint.SELECTED, reconnect = true), setOf(0, 1)))
        assertTrue(cut.wantsCallsCut && !cut.wantsJioOff)
        assertFalse(cut.copy(callsStopped = false).wantsCallsCut)

        val phone = PretendPhone()
        val jioOff = phone.run(start.wants(CallMode.NOT_REACHABLE))
        phone.pressed.clear()
        val state = phone.run(jioOff.copy(keepsInternet = true))
        assertEquals(listOf("Airtel off", "Jio on", "Airtel on"), phone.pressed)
        assertEquals(0, phone.data)
        assertEquals(emptyList<Int>(), state.simsOff)
    }

    @Test
    fun `a SIM that was off before stays off`() {
        val phone = PretendPhone(on = setOf(0))
        val state = phone.run(start.wants(CallMode.SWITCHED_OFF))
        phone.run(state.wants(null))
        assertEquals(listOf("Jio off", "Jio on"), phone.pressed)
    }

    @Test
    fun `what the user does by hand is noticed`() {
        // Written down before Jio is switched off, and then the user leaves it on.
        val noted = Plan.noteDown(start.wants(CallMode.NOT_REACHABLE), listOf(0), data = 0)
        assertEquals(listOf(0), Plan.settle(noted, setOf(0, 1)).simsOff)
        val back = Plan.settle(noted.wants(null), setOf(0, 1))
        assertEquals(emptyList<Int>(), back.simsOff)
        assertNull(Plan.next(back, setOf(0, 1)))

        // Jio is off, and one of two SIMs comes back by hand.
        assertEquals(listOf(0), Plan.settle(noted.wants(null), setOf(1)).simsOff)
        val both = start.copy(simsOff = listOf(0, 1), dataSlot = 0)
        assertEquals(listOf(1), Plan.settle(both, setOf(0)).simsOff)
        assertEquals(Errand.SIMS_ON, Plan.next(Plan.settle(both, setOf(0)), setOf(0)))
    }

    @Test
    fun `nothing is pressed when nothing is wanted`() {
        assertNull(Plan.next(start, setOf(0, 1)))
        assertNull(Plan.next(start.wants(CallMode.BUSY), setOf(0, 1)))
        assertNull(Plan.next(start.wants(CallMode.SWITCHED_OFF), emptySet()))
        assertNull(Plan.next(start.wants(CallMode.NOT_REACHABLE), setOf(1)))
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
