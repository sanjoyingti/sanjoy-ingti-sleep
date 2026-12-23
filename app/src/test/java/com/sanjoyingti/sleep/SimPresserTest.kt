package com.sanjoyingti.sleep

import com.sanjoyingti.sleep.calls.Piece
import com.sanjoyingti.sleep.calls.Press
import com.sanjoyingti.sleep.calls.SimPage
import com.sanjoyingti.sleep.calls.SimPhone
import com.sanjoyingti.sleep.calls.SimPresser
import com.sanjoyingti.sleep.calls.Trouble
import com.sanjoyingti.sleep.calls.Why
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * A pretend Galaxy S25 Ultra with a Jio and an Airtel SIM. Its SIM page behaves like the real one: a
 * press on a switch brings up a question, and after a yes it takes a few seconds until the SIM has
 * changed, with the switches greyed out meanwhile.
 */
private class PretendGalaxy(
    private val opensAfter: Long = 1_200,
    var changeTakes: Long = 4_000,
    /** The switches cannot be pressed while a SIM is changing. */
    private val greysOut: Boolean = true,
    /** The page only reacts to a finger, not to the way a screen reader presses. */
    private val wantsFinger: Boolean = false,
    /** After the first SIM went off, the page asks something else. */
    private val asksSomethingElse: Boolean = false,
    private val marksNames: Boolean = true,
    private val title: String = "SIM",
    /** Android's own list of SIMs goes on showing a SIM that is off. */
    private val listsWrongly: Boolean = false,
    /** How long a SIM needs after its switch went on until Android lists it. */
    private val readyAfter: Long = 0,
    /** Now and then a look at the page misses parts of it, or all of it. */
    private val flicker: Random? = null,
    /** What is written below the names of the SIMs. */
    private val networks: List<String>? = null,
) : SimPhone {

    private var clock = 0L
    val on = mutableMapOf(0 to true, 1 to true)
    var dataSwitching = false
    var agreedToSomethingElse = false
    var questions = 0
    val history = mutableListOf<String>()

    private var question: Int? = null
    private var otherQuestion = false
    private var changing: Pair<Int, Long>? = null

    override fun now() = clock

    override suspend fun pause(millis: Long) {
        clock += millis
        val (slot, readyAt) = changing ?: return
        if (clock < readyAt) return
        on[slot] = !on.getValue(slot)
        this.readyAt[slot] = clock + readyAfter
        history += "SIM ${slot + 1} ${if (on.getValue(slot)) "on" else "off"}"
        changing = null
        if (asksSomethingElse && history.size == 1) otherQuestion = true
    }

    private val offByPage = mutableSetOf<Int>()

    private val readyAt = mutableMapOf(0 to 0L, 1 to 0L)

    override fun isOn(slot: Int) =
        (listsWrongly || on.getValue(slot) && clock >= readyAt.getValue(slot)) && slot !in offByPage

    override fun pageSays(slot: Int, on: Boolean) {
        if (on) offByPage -= slot else offByPage += slot
    }

    override fun whatElse() = "On the screen: something else"

    override fun goBack() {
        question = null
        otherQuestion = false
    }

    override fun simPage(): SimPage? {
        if (clock < opensAfter) return null
        val pieces = mutableListOf<Piece>()
        if (question != null || otherQuestion) {
            pieces += button("android:id/button2") { question = null; otherQuestion = false }
            pieces += button("android:id/button1") {
                if (otherQuestion) agreedToSomethingElse = true
                question?.let { if (changing == null) changing = it to clock + changeTakes }
                question = null
                otherQuestion = false
            }
        }
        for (slot in 0..1) {
            val top = 560 + 290 * slot
            val id = "com.samsung.android.app.telephonyui:id/simName".takeIf { marksNames }
            pieces += Piece(id, if (networks == null) "$title ${slot + 1}" else "Nickname", false, false, true, top, top + 60)
            networks?.let { pieces += Piece(null, it[slot], false, false, true, top + 70, top + 120) }
            pieces += Piece(
                "android:id/switch_widget", null, true, on.getValue(slot), changing == null || !greysOut, top + 50, top + 120,
                hand { if (question == null) { question = slot; questions++ } },
            )
        }
        pieces += Piece(null, "Data switching and backup calling", false, false, true, 2420, 2480)
        pieces += Piece("android:id/switch_widget", null, true, dataSwitching, true, 2415, 2485, hand { dataSwitching = !dataSwitching })
        if (flicker == null || flicker.nextInt(3) > 0) return SimPage(pieces, rowReach = 116)
        val left = pieces.filter { flicker.nextInt(3) > 0 }
        return if (left.isEmpty()) null else SimPage(left, rowReach = 116)
    }

    private fun button(id: String, action: () -> Unit) = Piece(id, "x", false, false, true, 2000, 2080, hand(action))

    private fun hand(action: () -> Unit) = Press { asFinger ->
        if (asFinger || !wantsFinger) action()
        true
    }
}

class SimPresserTest {

    private val names = mapOf(0 to "Jio", 1 to "Airtel")

    private fun PretendGalaxy.switch(on: Boolean, vararg slots: Int): Trouble? = runBlocking {
        val presser = SimPresser(this@switch)
        slots.asSequence().map { runBlocking { presser.press(it, on, names) } }.firstOrNull { it != null }
    }

    @Test
    fun `both SIMs go off one after the other and come back the other way round`() {
        val phone = PretendGalaxy()
        assertNull(phone.switch(on = false, 1, 0))
        assertEquals(mapOf(0 to false, 1 to false), phone.on)
        assertTrue("took ${phone.now()} ms", phone.now() < 15_000)

        assertNull(phone.switch(on = true, 0, 1))
        assertEquals(listOf("SIM 2 off", "SIM 1 off", "SIM 1 on", "SIM 2 on"), phone.history)
        assertFalse("the data switch was touched", phone.dataSwitching)
    }

    @Test
    fun `a slow phone gets the time it needs`() {
        val phone = PretendGalaxy(opensAfter = 9_000, changeTakes = 25_000)
        assertNull(phone.switch(on = false, 0, 1))
        assertEquals(listOf("SIM 1 off", "SIM 2 off"), phone.history)
    }

    @Test
    fun `a page that ignores the first press is pressed again like a finger would`() {
        val phone = PretendGalaxy(wantsFinger = true)
        assertNull(phone.switch(on = false, 0, 1))
        assertEquals(listOf("SIM 1 off", "SIM 2 off"), phone.history)
    }

    @Test
    fun `a question about something else is closed, never answered with yes`() {
        val phone = PretendGalaxy(asksSomethingElse = true)
        assertNull(phone.switch(on = false, 1, 0))
        assertFalse(phone.agreedToSomethingElse)
        assertEquals(listOf("SIM 2 off", "SIM 1 off"), phone.history)
    }

    @Test
    fun `the page is believed when Android's own list does not follow`() {
        val phone = PretendGalaxy(listsWrongly = true)
        assertNull(phone.switch(on = false, 1, 0))
        assertEquals(mapOf(0 to false, 1 to false), phone.on)
        assertEquals(listOf(false, false), listOf(phone.isOn(0), phone.isOn(1)))

        assertNull(phone.switch(on = true, 0, 1))
        assertEquals(mapOf(0 to true, 1 to true), phone.on)
        assertEquals(listOf(true, true), listOf(phone.isOn(0), phone.isOn(1)))
    }

    @Test
    fun `a SIM that went off too late to be noticed is switched on again all the same`() {
        val phone = PretendGalaxy(changeTakes = 70_000, listsWrongly = true)
        assertEquals(Why.NO_CHANGE, phone.switch(on = false, 0)?.why)
        runBlocking { phone.pause(20_000) }
        assertFalse(phone.on.getValue(0))
        phone.changeTakes = 4_000
        assertNull(phone.switch(on = true, 0))
        assertTrue(phone.on.getValue(0))
    }

    @Test
    fun `a SIM that will not come back is not said to be on`() {
        val phone = PretendGalaxy(changeTakes = 70_000, listsWrongly = true)
        phone.switch(on = false, 0)
        runBlocking { phone.pause(20_000) }
        phone.changeTakes = 900_000
        assertEquals(Why.NO_CHANGE, phone.switch(on = true, 0)?.why)
        assertFalse(phone.isOn(0))
    }

    @Test
    fun `a SIM that shows on but is not ready yet counts as on once it is`() {
        val phone = PretendGalaxy(readyAfter = 90_000)
        assertNull(phone.switch(on = false, 0))
        assertEquals(Why.NO_CHANGE, phone.switch(on = true, 0)?.why)
        assertFalse(phone.isOn(0))
        runBlocking { phone.pause(60_000) }
        assertTrue(phone.isOn(0))
    }

    @Test
    fun `a slow change is not disturbed by pressing again`() {
        val phone = PretendGalaxy(changeTakes = 12_000, greysOut = false)
        assertNull(phone.switch(on = false, 0))
        assertEquals(1, phone.questions)
    }

    @Test
    fun `without a readable page Android's word counts for a SIM that is on`() {
        assertNull(PretendGalaxy(opensAfter = 900_000).switch(on = true, 0))
    }

    @Test
    fun `a SIM that is already as wanted is not touched`() {
        val phone = PretendGalaxy()
        assertNull(phone.switch(on = true, 0, 1))
        assertEquals(emptyList<String>(), phone.history)
    }

    @Test
    fun `Samsung's own names are enough when the page does not mark them`() {
        val phone = PretendGalaxy(marksNames = false)
        assertNull(phone.switch(on = false, 1, 0))
        assertEquals(listOf("SIM 2 off", "SIM 1 off"), phone.history)
        assertFalse(phone.dataSwitching)
    }

    @Test
    fun `looks that miss parts of the page do not switch the wrong SIM`() {
        for (seed in 1..150) for (networks in listOf(null, listOf("Jio True5G", "airtel"))) {
            val phone = PretendGalaxy(flicker = Random(seed), listsWrongly = true, networks = networks)
            assertNull("$seed $networks", phone.switch(on = false, 1, 0))
            assertNull("$seed $networks", phone.switch(on = true, 0, 1))
            assertEquals("$seed $networks", listOf("SIM 2 off", "SIM 1 off", "SIM 1 on", "SIM 2 on"), phone.history)
            assertFalse("$seed $networks", phone.dataSwitching)
        }
    }

    @Test
    fun `it says what went wrong and presses nothing it does not know`() {
        assertEquals(Why.NO_PAGE, PretendGalaxy(opensAfter = 900_000).switch(on = false, 0)?.why)

        val strange = PretendGalaxy(marksNames = false, title = "Karte")
        val trouble = strange.switch(on = false, 0)
        assertEquals(Why.NO_SWITCH, trouble?.why)
        assertTrue(trouble!!.page.contains("Data switching"))
        assertFalse(strange.dataSwitching)

        val stubborn = PretendGalaxy(changeTakes = 900_000)
        assertEquals(Why.NO_CHANGE, stubborn.switch(on = false, 0)?.why)
    }
}
