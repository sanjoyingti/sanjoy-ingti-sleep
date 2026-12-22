package com.sanjoyingti.sleep

import com.sanjoyingti.sleep.calls.Carriers
import com.sanjoyingti.sleep.calls.DivertCodes
import com.sanjoyingti.sleep.calls.Line
import com.sanjoyingti.sleep.calls.PhoneNumbers
import com.sanjoyingti.sleep.calls.Step
import com.sanjoyingti.sleep.calls.Steps
import com.sanjoyingti.sleep.ui.inWords
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneNumbersTest {

    private fun clean(typed: String) = PhoneNumbers.clean(typed, indian = true)

    @Test
    fun `all the usual ways to write an Indian number give the same ten digits`() {
        val ways = listOf(
            "9876543210",
            "98765 43210",
            "98765-43210",
            "+91 98765 43210",
            "919876543210",
            "0091 98765 43210",
            "09876543210",
            " (98765) 43210 ",
        )
        ways.forEach { assertEquals(it, "9876543210", clean(it)) }
    }

    @Test
    fun `anything that cannot be an Indian mobile number is refused`() {
        val wrong = listOf(
            "", " ", "+", "987654321", "98765432101", "1234567890", "5876543210",
            "98765x3210", "*21*9876543210#", "9876543210#", "+1 212 555 0100", "98765+43210",
        )
        wrong.forEach { assertNull(it, clean(it)) }
    }

    @Test
    fun `other countries keep their own format`() {
        assertEquals("+4915112345678", PhoneNumbers.clean("+49 151 12345678", indian = false))
        assertNull(PhoneNumbers.clean("12345", indian = false))
        assertNull(PhoneNumbers.clean("**21*1234567#", indian = false))
    }

    @Test
    fun `numbers are shown the way they are read out`() {
        assertEquals("98765 43210", PhoneNumbers.pretty("9876543210"))
        assertEquals("+4915112345678", PhoneNumbers.pretty("+4915112345678"))
    }
}

class DivertCodesTest {

    @Test
    fun `Airtel uses the standard codes and Jio its own`() {
        assertEquals("**21*9876543210#", DivertCodes.on(jio = false, "9876543210"))
        assertEquals("##21#", DivertCodes.off(jio = false))
        assertEquals("*401*9876543210", DivertCodes.on(jio = true, "9876543210"))
        assertEquals("*402", DivertCodes.off(jio = true))
    }
}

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
}

class StepsTest {

    private val plan = OffPlan(offSlot = 0, target = "9876543210")
    private fun jio(on: Boolean) = Line(0, if (on) 1 else -1, "Jio", jio = true, on = on, diverted = null)
    private fun airtel(diverted: Boolean?) = Line(1, 2, "Airtel", jio = false, on = true, diverted = diverted)

    @Test
    fun `nothing is done at the start`() {
        val steps = Steps.goingOff(plan, listOf(jio(true), airtel(false)), State())
        assertEquals(2, steps.size)
        assertTrue(steps[0] is Step.Divert && steps[0].name == "Airtel")
        assertTrue(steps[1] is Step.TurnSimOff && steps[1].name == "Jio")
        assertTrue(steps.none { it.done })
    }

    @Test
    fun `a divert that was already there does not count`() {
        val steps = Steps.goingOff(plan, listOf(jio(false), airtel(true)), State())
        assertFalse(steps[0].done)
        assertTrue(steps[1].done)
    }

    @Test
    fun `the network's confirmation or the user's word finishes the divert`() {
        val sent = State(diverts = setOf(1))
        fun divert(diverted: Boolean?, state: State) =
            Steps.goingOff(plan, listOf(jio(true), airtel(diverted)), state)[0] as Step.Divert

        assertTrue(divert(false, sent).sent)
        assertFalse(divert(false, sent).done)
        assertFalse(divert(null, sent).done)
        assertTrue(divert(true, sent).done)
        assertTrue(divert(null, sent.copy(confirmed = setOf(1))).done)
    }

    @Test
    fun `coming back lists only what was changed`() {
        assertEquals(1, Steps.comingBack(plan, listOf(jio(true), airtel(false)), State()).size)
        val steps = Steps.comingBack(plan, listOf(jio(false), airtel(true)), State(diverts = setOf(1)))
        assertTrue(steps[0] is Step.TurnSimOn && steps[0].name == "Jio")
        assertTrue(steps[1] is Step.RemoveDivert && steps[1].name == "Airtel")
        assertTrue(steps.none { it.done })
    }

    @Test
    fun `coming back waits until the phone reports the divert gone`() {
        val state = State(diverts = setOf(1), removing = setOf(1))
        assertFalse(Steps.comingBack(plan, listOf(jio(true), airtel(true)), state)[1].done)
        assertTrue(Steps.comingBack(plan, listOf(jio(true), airtel(false)), state).all { it.done })
    }

    @Test
    fun `a phone that does not report diverts needs the user's word both ways`() {
        val on = State(diverts = setOf(1), confirmed = setOf(1))
        assertTrue(Steps.goingOff(plan, listOf(jio(false), airtel(null)), on).all { it.done })
        val dialled = on.copy(removing = setOf(1))
        assertFalse(Steps.comingBack(plan, listOf(jio(true), airtel(null)), dialled)[1].done)
        val told = dialled.copy(confirmed = emptySet())
        assertTrue(Steps.comingBack(plan, listOf(jio(true), airtel(null)), told).all { it.done })
    }

    @Test
    fun `a divert that stays on is done both ways`() {
        val kept = State(diverts = setOf(1), keepDiverts = true)
        assertTrue(Steps.comingBack(plan, listOf(jio(true), airtel(true)), kept).all { it.done })
        assertFalse(Steps.comingBack(plan, listOf(jio(false), airtel(true)), kept).all { it.done })
        val next = Steps.goingOff(plan, listOf(jio(true), airtel(true)), kept)
        assertEquals(listOf("Jio"), next.filterNot { it.done }.map { it.name })
    }

    @Test
    fun `a divert to a number outside this phone can never be left on`() {
        val outside = OffPlan(offSlot = null, target = "9876543210")
        val state = State(diverts = setOf(1), keepDiverts = true)
        val step = Steps.comingBack(outside, listOf(jio(true), airtel(true)), state).single() as Step.RemoveDivert
        assertNull(step.into)
        assertFalse(step.kept)
        assertFalse(step.done)
    }

    @Test
    fun `calls ring again as soon as the SIM is on, even with the divert into it`() {
        val state = State(diverts = setOf(1))
        assertFalse(Steps.ringsAlready(Steps.comingBack(plan, listOf(jio(false), airtel(true)), state)))
        assertTrue(Steps.ringsAlready(Steps.comingBack(plan, listOf(jio(true), airtel(true)), state)))
        val outside = OffPlan(offSlot = null, target = "9876543210")
        assertFalse(Steps.ringsAlready(Steps.comingBack(outside, listOf(jio(true), airtel(true)), state)))
        // Without access to the SIMs nothing is known, so nothing is claimed.
        assertFalse(Steps.ringsAlready(Steps.comingBack(plan, emptyList(), state)))
    }

    @Test
    fun `a code that went out on the wrong SIM is noticed`() {
        val sent = State(diverts = setOf(1))
        val jioDiverted = jio(true).copy(diverted = true)
        assertEquals("Jio", Steps.wrongSim(plan, listOf(jioDiverted, airtel(false)), sent)?.name)
        assertNull(Steps.wrongSim(plan, listOf(jio(true), airtel(true)), sent))
        assertNull(Steps.wrongSim(plan, listOf(jioDiverted, airtel(false)), State()))
    }

    @Test
    fun `starting again after half of the way back sends the code again`() {
        val state = State(diverts = setOf(1), removing = setOf(1))
        val divert = Steps.goingOff(plan, listOf(jio(true), airtel(false)), state)[0] as Step.Divert
        assertFalse(divert.sent)
        assertFalse(divert.done)
    }

    @Test
    fun `without a SIM to turn off every line is diverted`() {
        val both = OffPlan(offSlot = null, target = "9876543210")
        val steps = Steps.goingOff(both, listOf(jio(true), airtel(false)), State())
        assertTrue(steps.all { it is Step.Divert })
        assertEquals(listOf("Jio", "Airtel"), steps.map { it.name })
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
