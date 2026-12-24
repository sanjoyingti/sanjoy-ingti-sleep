package com.sanjoyingti.sleep

import com.sanjoyingti.sleep.calls.DebugPage
import com.sanjoyingti.sleep.calls.DebugPhone
import com.sanjoyingti.sleep.calls.DebugPresser
import com.sanjoyingti.sleep.calls.DebugWords
import com.sanjoyingti.sleep.calls.Hands
import com.sanjoyingti.sleep.calls.Hint
import com.sanjoyingti.sleep.calls.Piece
import com.sanjoyingti.sleep.calls.Press
import com.sanjoyingti.sleep.calls.Trouble
import com.sanjoyingti.sleep.calls.Why
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A pretend Galaxy, as far as the pages for its developer options go. A page comes up a while after a press. */
private class PretendSettings(
    private var options: Boolean = false,
    private val hasPin: Boolean = true,
    /** One UI 9 asks once more. */
    private val warns: Boolean = true,
    /** How far down the list wireless debugging is, in screens. The page opens at the first one. */
    private val wirelessAt: Int = 2,
    private val opensAt: Int = 0,
    private val isGreyedOut: Boolean = false,
    /** A network that the phone does not trust yet. */
    private val asksForNetwork: Boolean = true,
    /** Its question for that is another one than Android's own. */
    private val asksStrangely: Boolean = false,
    /** The PIN is asked for above the page, not on one of its own. */
    private val pinAbove: Boolean = false,
    /** The switch at the top of a page cannot be told from the bar around it. */
    private val hasOnlyBar: Boolean = false,
    private var isWirelessOn: Boolean = false,
    /** The line for pairing is always there, and greyed out until wireless debugging has started. */
    private val greysOutPairing: Boolean = false,
    /** Wireless debugging takes this long to start once it is on. */
    private val startsWithin: Long = 0,
    /** The box to tick for always has another name than usual. */
    private val alwaysId: String = "android:id/alwaysUse",
    private var wrongCodes: Int = 0,
    private val pageTakes: Long = 600,
    private val wantsFinger: Boolean = false,
    /** What the user does by themselves, and when. */
    private val user: Map<Long, PretendSettings.() -> Unit> = emptyMap(),
    private val names: DebugWords = DebugWords(),
) : DebugPhone {

    enum class Page { HOME, ABOUT, SOFTWARE, PIN, WARNING, OPTIONS, WIRELESS, NETWORK, CODE, WRONG }

    private var clock = 0L
    private var page = Page.HOME
    private var next: Pair<Long, Page>? = null
    private var screen = 0
    private var taps = 0
    private var always = false
    private var userActs = user.toList().sortedBy { it.first }

    val hints = mutableListOf<Hint>()
    val paired = mutableListOf<Pair<Int, String>>()
    val touched = mutableListOf<String>()

    override fun now() = clock

    override suspend fun pause(millis: Long) {
        clock += millis
        next?.let { (time, coming) -> if (clock >= time) { page = coming; next = null } }
        val (time, act) = userActs.firstOrNull() ?: return
        if (clock >= time) {
            userActs = userActs.drop(1)
            act()
        }
    }

    fun go(to: Page) {
        next = clock + pageTakes to to
        if (to == Page.OPTIONS) screen = opensAt
    }

    fun enterPin() {
        check(page == Page.PIN) { "No PIN is asked for on $page" }
        if (warns) go(Page.WARNING) else gotOptions()
    }

    private fun gotOptions() {
        options = true
        go(Page.SOFTWARE)
    }

    override val hasDeveloperOptions get() = options

    override suspend fun openAboutPhone() = true.also { go(Page.ABOUT) }

    var timesOpened = 0

    override suspend fun openDeveloperOptions() = true.also { go(Page.OPTIONS); timesOpened++ }

    override suspend fun say(what: Hint) {
        hints += what
    }

    override fun goBack() {
        if (page == Page.CODE || page == Page.WRONG) page = Page.WIRELESS
    }

    override fun whatElse() = "On the screen: something else"

    override suspend fun pair(port: Int, code: String): Boolean {
        clock += 1_000
        paired += port to code
        if (wrongCodes-- > 0) return false.also { go(Page.WRONG) }
        go(Page.WIRELESS)
        return true
    }

    fun allowNetwork() {
        check(page == Page.NETWORK) { "Nobody asks for that on $page" }
        isOn()
        go(Page.WIRELESS)
    }

    private val isCovered get() = page == Page.PIN && pinAbove || page == Page.NETWORK && asksStrangely

    override fun debugPage(): DebugPage? = pieces()?.let { DebugPage(it, names, isCovered) }

    private fun pieces(): List<Piece>? = when (page) {
        Page.HOME -> null
        Page.ABOUT -> listOf(title("About phone"), row("Legal information", 900)) + row(names.software.last(), 1100, "software") { go(Page.SOFTWARE) }
        Page.SOFTWARE -> software()
        Page.PIN -> if (pinAbove) software() else listOf(title("Confirm PIN"), Piece(null, "••", false, false, true, 900, 980, editable = true))
        Page.WARNING -> question(names.warning.last(), "warning") { gotOptions() } + software().map { it.behind() }
        Page.OPTIONS -> options()
        Page.WIRELESS -> wireless()
        Page.NETWORK -> if (asksStrangely) wireless() else network() + wireless().map { it.behind() }
        Page.WRONG -> listOf(
            Piece("a:id/title", "Couldn't pair", false, false, true, 800, 860),
            Piece("android:id/button1", "OK", false, false, true, 1700, 1760, clickable = true, press = { error("not that button") }),
        ) + wireless().map { it.behind() }
        Page.CODE -> listOf(
            Piece("a:id/title", "Pair with device", false, false, true, 800, 860),
            Piece("a:id/pairing_code", "0${paired.size}2 4${paired.size}7", false, false, true, 900, 960),
            Piece("a:id/ip_addr", "192.168.31.7:4${paired.size}111", false, false, true, 1000, 1060),
        ) + wireless().map { it.behind() }
    }

    private fun software() = listOf(title(names.software.last()), row("One UI version", 400), row("Android version", 600)) +
        row(names.build.last(), 1500, "build") { if (++taps == 7) { taps = 0; if (hasPin) go(Page.PIN) else gotOptions() } }

    private fun options(): List<Piece> {
        val list = Piece(
            null, null, false, false, true, 300, 2700, goesDown = screen < 5, goesUp = screen > 0,
            hands = object : Hands by Hands.None {
                override fun scroll(down: Boolean) = true.also { screen += if (down) 1 else -1 }
            },
        )
        val here = if (screen != wirelessAt) listOf(row("Something else $screen", 700)) else {
            listOf(
                Piece(null, names.wireless.last(), false, false, !isGreyedOut, 800, 860, row = 5, hands = hands("wireless") { go(Page.WIRELESS) }, press = finger("wireless") { go(Page.WIRELESS) }),
                Piece("android:id/switch_widget", null, true, isWirelessOn, !isGreyedOut, 800, 860, row = 6, press = { error("not that switch") }),
            )
        }
        return listOf(title("Developer options"), list) + here
    }

    private fun wireless(): List<Piece> {
        val switch = Piece(
            if (hasOnlyBar) "a:id/sesl_switchbar_container" else "a:id/switch_widget", null, !hasOnlyBar, isWirelessOn && !hasOnlyBar,
            true, 400, 480, row = 2, clickable = true, press = hand("switch") { if (isWirelessOn) isWirelessOn = false else switchOn() },
        )
        val off = listOf(title(names.wireless.last()), Piece(null, "Off", false, false, true, 400, 480, row = 2), switch)
        val hasStarted = isWirelessOn && clock >= onSince + startsWithin
        val pair = Piece(
            null, names.pairWithCode.last(), false, false, hasStarted, 1200, 1260, row = 1200,
            press = finger("pair") { go(Page.CODE) }, hands = hands("pair") { go(Page.CODE) },
        )
        if (!isWirelessOn) return if (greysOutPairing) off + pair else off
        val address = if (hasStarted) "192.168.31.7:37123" else "Unavailable"
        return listOf(title(names.wireless.last()), switch, Piece(null, address, false, false, true, 900, 960, row = 4), pair)
    }

    private var onSince = 0L

    private fun switchOn() {
        if (asksForNetwork) go(Page.NETWORK) else isOn()
    }

    private fun isOn() {
        isWirelessOn = true
        onSince = clock
    }

    private fun network() = question("Allow wireless debugging on this network?", "network") {
        check(always) { "The box was not ticked" }
        isOn()
        go(Page.WIRELESS)
    } + Piece(alwaysId, "Always allow on this network", true, always, true, 1500, 1560, press = hand("always") { always = true })

    private fun question(text: String, name: String, yes: () -> Unit) = listOf(
        Piece("android:id/alertTitle", text, false, false, true, 1300, 1360),
        Piece("android:id/button2", "Cancel", false, false, true, 1700, 1760, press = { error("not no") }),
        Piece("android:id/button1", "OK", false, false, true, 1700, 1760, clickable = true, press = hand(name, yes)),
    )

    private fun title(text: String) = Piece(null, text, false, false, true, 100, 180, row = -1)

    private fun row(text: String, top: Int, name: String = text, action: () -> Unit = { error("not $text") }) =
        Piece(null, text, false, false, true, top, top + 60, row = top, press = finger(name, action), hands = hands(name, action))

    private fun hand(name: String, action: () -> Unit) = Press { asFinger ->
        if (asFinger || !wantsFinger) act(name, action)
        true
    }

    private fun finger(name: String, action: () -> Unit) = Press { act(name, action); true }

    private fun hands(name: String, action: () -> Unit) = object : Hands by Hands.None {
        override fun pressRow() = true.also { if (!wantsFinger) act(name, action) }
    }

    /** What is pressed while the next page is on its way does nothing. */
    private fun act(name: String, action: () -> Unit) {
        touched += name
        if (next == null) action()
    }

    private fun Piece.behind() = Piece(
        id, text, isSwitch, checked, enabled, top, bottom, press, label, selected, clickable, editable, goesDown, goesUp,
        window = window + 1, row, left, right, hands,
    )
}

class DebugPresserTest {

    private fun PretendSettings.work(): Pair<Trouble?, Int?> = runBlocking {
        val presser = DebugPresser(this@work)
        presser.work() to presser.port
    }

    @Test
    fun `from nothing to a phone that knows the app, with only the PIN from the user`() {
        val phone = PretendSettings(user = mapOf(12_000L to { enterPin() }))
        assertEquals(null to 37123, phone.work())
        assertEquals(listOf(40111 to "002407"), phone.paired)
        assertEquals(listOf(Hint.WORKING, Hint.PIN, Hint.WORKING), phone.hints)
        assertEquals(7, phone.touched.count { it == "build" })
        assertEquals(1, phone.touched.count { it == "always" })
        assertTrue("took ${phone.now()} ms", phone.now() < 45_000)
    }

    @Test
    fun `while the phone asks for the PIN above the page, nothing on the page is pressed`() {
        val phone = PretendSettings(pinAbove = true, user = mapOf(100_000L to { enterPin() }))
        assertNull(phone.work().first)
        assertEquals(listOf(Hint.WORKING, Hint.PIN, Hint.WORKING), phone.hints)
        assertEquals(7, phone.touched.count { it == "build" })
    }

    @Test
    fun `a question about the network that it does not know is for the user`() {
        val phone = PretendSettings(options = true, asksStrangely = true, user = mapOf(30_000L to { allowNetwork() }))
        assertNull(phone.work().first)
        assertEquals("nothing is pressed behind it", 1, phone.touched.count { it == "switch" })
        assertEquals(listOf(Hint.WORKING, Hint.CODE, Hint.WORKING), phone.hints)
    }

    @Test
    fun `without a PIN the user has nothing to do`() {
        val phone = PretendSettings(hasPin = false)
        assertNull(phone.work().first)
        assertFalse(Hint.CODE in phone.hints || Hint.BUILD_NUMBER in phone.hints)
    }

    @Test
    fun `whoever has the developer options already is quicker`() {
        val phone = PretendSettings(options = true, asksForNetwork = false)
        assertNull(phone.work().first)
        assertEquals(listOf(Hint.WORKING), phone.hints)
        assertFalse("build" in phone.touched)
        assertTrue("took ${phone.now()} ms", phone.now() < 20_000)
    }

    @Test
    fun `a bar that does not tell whether it is on`() {
        for (asks in listOf(true, false)) {
            val phone = PretendSettings(options = true, hasOnlyBar = true, asksForNetwork = asks)
            assertNull(phone.work().first)
            assertEquals(1, phone.touched.count { it == "switch" })
            assertEquals(listOf(Hint.WORKING), phone.hints)
        }
        val on = PretendSettings(options = true, hasOnlyBar = true, isWirelessOn = true)
        assertNull(on.work().first)
        assertFalse("switch" in on.touched)
    }

    @Test
    fun `lines that are greyed out until wireless debugging has started`() {
        for (onlyBar in listOf(true, false)) for (takes in listOf(0L, 9_000L)) {
            val phone = PretendSettings(options = true, greysOutPairing = !onlyBar, hasOnlyBar = onlyBar, startsWithin = takes)
            assertNull(phone.work().first)
            assertEquals("$onlyBar $takes", 1, phone.touched.count { it == "switch" })
            assertEquals(1, phone.touched.count { it == "pair" })
            assertEquals(listOf(Hint.WORKING), phone.hints)
        }
    }

    @Test
    fun `it knows the question about the network by its words as well`() {
        val phone = PretendSettings(options = true, alwaysId = "com.android.systemui:id/checkbox")
        assertNull(phone.work().first)
        assertEquals(1, phone.touched.count { it == "always" })
        assertEquals(1, phone.touched.count { it == "network" })
        assertEquals(listOf(Hint.WORKING), phone.hints)
    }

    @Test
    fun `it looks above as well`() {
        val phone = PretendSettings(options = true, wirelessAt = 1, opensAt = 3)
        assertNull(phone.work().first)
    }

    @Test
    fun `slow pages and pages that only react to a finger`() {
        assertNull(PretendSettings(options = true, pageTakes = 4_000).work().first)
        val phone = PretendSettings(options = true, wantsFinger = true, asksForNetwork = false)
        assertNull(phone.work().first)
    }

    @Test
    fun `a code that the phone does not accept is tried anew`() {
        val phone = PretendSettings(options = true, wrongCodes = 2)
        assertNull(phone.work().first)
        assertEquals(listOf(40111 to "002407", 41111 to "012417", 42111 to "022427"), phone.paired)

        assertEquals(Why.NOT_PAIRED, PretendSettings(options = true, wrongCodes = 9).work().first?.why)
    }

    @Test
    fun `Auto Blocker greys it out`() {
        val trouble = PretendSettings(options = true, isGreyedOut = true).work().first
        assertEquals(Why.GREYED_OUT, trouble?.why)
        assertTrue(trouble!!.page, "greyed out" in trouble.page)
    }

    @Test
    fun `when it does not find the way, the user can show it the code`() {
        val phone = PretendSettings(
            options = true, wirelessAt = 99, asksForNetwork = false,
            user = mapOf(
                25_000L to { go(PretendSettings.Page.WIRELESS) },
            ),
        )
        assertNull(phone.work().first)
        assertEquals(listOf(Hint.WORKING, Hint.CODE, Hint.WORKING), phone.hints)
        assertEquals("the list is back where it was", 2, phone.timesOpened)
    }

    @Test
    fun `a page that the app does not know at all stays as the user has left it`() {
        val phone = PretendSettings(options = true, wirelessAt = 99, user = mapOf(3_000L to { go(PretendSettings.Page.PIN) }))
        assertEquals(Why.NO_WAY, phone.work().first?.why)
        assertEquals(listOf(Hint.WORKING, Hint.CODE), phone.hints)
    }

    @Test
    fun `it gives up when nobody helps, or when the user leaves`() {
        val alone = PretendSettings(options = true, wirelessAt = 99)
        assertEquals(Why.NO_WAY, alone.work().first?.why)
        assertTrue("took ${alone.now()} ms", alone.now() in 180_000..300_000)

        val left = PretendSettings(options = true, wirelessAt = 99, user = mapOf(3_000L to { go(PretendSettings.Page.HOME) }))
        assertEquals(Why.NO_WAY, left.work().first?.why)
        assertTrue("took ${left.now()} ms", left.now() < 60_000)
    }

    @Test
    fun `it knows the names of the phone's own language`() {
        val german = DebugWords(
            software = listOf("Softwareinformationen"), build = listOf("Buildnummer"),
            warning = listOf("Entwicklungseinstellungen zulassen?"), wireless = listOf("Debugging über WLAN"),
            pairWithCode = listOf("Gerät über einen Kopplungscode koppeln"),
        )
        val phone = PretendSettings(names = german, user = mapOf(12_000L to { enterPin() }))
        assertNull(phone.work().first)
    }

    @Test
    fun `an address of the newer kind has a port too`() {
        fun page(text: String) = DebugPage(listOf(Piece(null, text, false, false, true, 0, 10)), DebugWords())
        assertEquals(37123, page("[fe80::1c2d:3e4f]:37123").port)
        assertEquals(5555, page("10.0.2.16:5555").port)
        assertNull(page("Build 12:34567").port)
    }
}
