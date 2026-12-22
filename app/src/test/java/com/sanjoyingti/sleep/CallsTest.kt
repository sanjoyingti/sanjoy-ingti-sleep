package com.sanjoyingti.sleep

import com.sanjoyingti.sleep.calls.Carriers
import com.sanjoyingti.sleep.calls.Line
import com.sanjoyingti.sleep.calls.Piece
import com.sanjoyingti.sleep.calls.SimPage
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

    @Test
    fun `a SIM is done when the phone says so, not when its switch was pressed`() {
        val steps = Steps.switchingOff(listOf(jio, airtel.copy(on = false)), underWay = true)
        assertEquals(listOf(false, true), steps.map { it.done })
    }

    @Test
    fun `only the SIMs the app switched off come back`() {
        val lines = listOf(jio.copy(on = false), airtel.copy(on = false))
        val steps = Steps.switchingOn(State(simsOff = listOf(1)), lines, underWay = false)
        assertEquals(listOf("Airtel"), steps.map { it.line.name })
        assertFalse(steps.single().done)
        assertTrue(Steps.switchingOn(State(simsOff = listOf(1)), listOf(jio, airtel), underWay = false).all { it.done })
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
