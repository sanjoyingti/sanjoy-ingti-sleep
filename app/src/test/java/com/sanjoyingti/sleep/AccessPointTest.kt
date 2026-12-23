package com.sanjoyingti.sleep

import com.sanjoyingti.sleep.calls.AccessPoint
import com.sanjoyingti.sleep.calls.AccessPointPage
import com.sanjoyingti.sleep.calls.AccessPointPhone
import com.sanjoyingti.sleep.calls.AccessPointPresser
import com.sanjoyingti.sleep.calls.Hands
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
import kotlin.random.Random

/** How the pages of a Galaxy S25 Ultra differ between versions of Android. */
private enum class Look { ANDROID_15, ANDROID_16 }

/**
 * A pretend Galaxy S25 Ultra with its pages for access points, as pictured in the guides of EE (Android 15)
 * and Vodafone (Android 16). What is pressed takes effect after a moment, and until then the old page
 * is still there. Everything that this app has no business to press is noted in [wrong].
 */
private class PretendPages(
    private val look: Look = Look.ANDROID_16,
    /** How long the phone takes to react to a press. */
    private val slowness: Long = 600,
    private val opensAfter: Long = 1_200,
    /** Each SIM has a tab, and the page opens with that of the other SIM. */
    private val tabs: Boolean = false,
    private val icons: Boolean = true,
    private val canDelete: Boolean = true,
    private val asksBeforeDeleting: Boolean = false,
    /** The page "Mobile networks" comes first. */
    private val startsFurtherUp: Boolean = false,
    private val refusal: String? = null,
    /** The buttons of a question do not have Android's own names. */
    private val namesButtons: Boolean = true,
    /** Every page offers to scroll, although there is nothing to scroll to. */
    private val pretendsToScroll: Boolean = false,
    /** Android does not tell which texts of the form are in one row. */
    private val hasRows: Boolean = true,
    /** Questions open on the form itself and not in a window above it. */
    private val sameWindow: Boolean = false,
    /** How this phone writes "IPv4/IPv6". */
    private val both: String = "IPv4/IPv6",
    /** The form does not know the numbers of the network. */
    private val knowsNetwork: Boolean = true,
    /** A page only reacts to a finger, not to the way a screen reader presses. */
    private val wantsFinger: Boolean = false,
    /** Something is in the way of fingers. */
    private val stopsFinger: Boolean = false,
    /** Now and then a look at the page misses parts of it, or all of it. */
    private val flicker: Random? = null,
    /** Android mixes entries that differ in nothing but name and type. */
    private val mixes: Boolean = true,
    val jio: MutableList<Entry> = mutableListOf(jioEntry(on = true)),
) : AccessPointPhone {

    data class Entry(val fields: MutableMap<String, String>, var on: Boolean = false) {
        val name: String get() = fields["Name"].orEmpty()
    }

    val airtel = mutableListOf(
        Entry(mutableMapOf("Name" to "Airtel Internet", "APN" to "airtelgprs.com", "APN type" to "default"), on = true),
    )
    val wrong = mutableListOf<String>()
    val history = mutableListOf<String>()
    val touched = mutableListOf<String>()
    var timesSelecting = 0

    private var clock = 0L
    private val due = mutableListOf<Pair<Long, () -> Unit>>()

    private var further = startsFurtherUp
    private var list = if (tabs) airtel else jio

    /** The entry whose form is open, and a copy of its fields while they are edited. */
    private var editing: Entry? = null
    private var form: MutableMap<String, String>? = null
    private var top = 0
    private var listTop = 0

    private var popup: Popup? = null
    private var typed = ""

    private sealed interface Popup {
        data class Text(val field: String) : Popup
        data class Choices(val field: String, val choices: List<String>) : Popup
        data class Menu(val items: List<String>) : Popup
        data class Question(val words: String, val yes: () -> Unit) : Popup
        data class Notice(val words: String) : Popup
    }

    override fun now() = clock

    override suspend fun pause(millis: Long) {
        clock += millis
        while (true) {
            val next = due.filter { it.first <= clock }.minByOrNull { it.first } ?: return
            due -= next
            next.second()
        }
    }

    override fun touching(selected: String) {
        touched += selected
    }

    override fun selecting() {
        timesSelecting++
    }

    override fun whatElse() = "On the screen: something else"

    override fun goBack() {
        history += "back"
        later { if (popup != null) popup = null else if (form != null) form = null else wrong += "left the list" }
    }

    private fun later(action: () -> Unit) {
        due += clock + slowness to action
    }

    // What is on the screen

    private val pieces = mutableListOf<Piece>()
    private var rows = 0

    override fun accessPointPage(): AccessPointPage? {
        if (clock < opensAfter) return null
        pieces.clear()
        rows = 0
        popup?.let(::draw)
        val window = if (popup == null || sameWindow && popup is Popup.Text) 0 else 1
        when {
            further -> drawMobileNetworks(window)
            form != null -> drawForm(window, form!!)
            else -> drawList(window)
        }
        if (flicker == null || flicker.nextInt(3) > 0) return AccessPointPage(pieces.toList(), reach = 80)
        val left = pieces.filter { flicker.nextInt(3) > 0 }
        return if (left.isEmpty() || flicker.nextInt(5) == 0) null else AccessPointPage(left, reach = 80)
    }

    private fun add(
        text: String? = null, label: String? = null, id: String? = null, window: Int, row: Int = 0, y: Int, x: Int = 80,
        width: Int = 600, isSwitch: Boolean = false, checked: Boolean = false, enabled: Boolean = true, selected: Boolean = false,
        editable: Boolean = false, isPicture: Boolean = false, below: Boolean = false, above: Boolean = false, scroll: (Boolean) -> Unit = {}, press: (() -> Unit)? = null,
    ) {
        val act = press ?: {}
        pieces += Piece(
            id, text, isSwitch, checked, enabled, y, y + 60,
            press = Press { asFinger -> if (if (asFinger) !stopsFinger else !wantsFinger) act(); true },
            label = label, selected = selected, clickable = press != null && row == 0 && !isPicture, editable = editable,
            goesDown = below, goesUp = above, window = window, row = if (row == 0) ++rows else row, left = x, right = x + width,
            hands = object : Hands {
                override fun pressRow(): Boolean { if (!wantsFinger) act(); return true }
                override fun write(text: String): Boolean { typed = text; return true }
                override fun scroll(down: Boolean): Boolean { scroll(down); return true }
            },
        )
    }

    private fun drawMobileNetworks(window: Int) {
        add("Mobile networks", window = window, y = 200)
        add("Data roaming", window = window, y = 400) { wrong += "Data roaming" }
        add(window = window, y = 400, x = 1200, width = 120, isSwitch = true) { wrong += "Data roaming" }
        add("Network mode Jio", window = window, y = 600) { wrong += "Network mode" }
        add("Access Point Names", window = window, y = 800) { later { further = false } }
        add("Network operators", window = window, y = 1000) { wrong += "Network operators" }
    }

    private fun drawList(window: Int) {
        add(label = "Navigate up", window = window, y = 200, x = 20, width = 100) { wrong += "Navigate up" }
        add("Access Point Names", window = window, y = 200, x = 140)
        add(label = "Add".takeIf { icons }, window = window, y = 200, x = 1150, width = 110) {
            later { form = blank(); editing = null; top = 0; listTop = 0 }
        }
        add(label = "More options", window = window, y = 200, x = 1270, width = 110) {
            later { popup = Popup.Menu(listOf("Reset to default")) }
        }
        if (pretendsToScroll) add(window = window, y = 380, below = true, above = true)
        if (list.size > ENTRIES) {
            add(window = window, y = 380, below = listTop < list.size - ENTRIES, above = listTop > 0, scroll = { down ->
                later { listTop = (listTop + if (down) ENTRIES - 1 else 1 - ENTRIES).coerceIn(0, list.size - ENTRIES) }
            })
        }
        if (tabs) {
            add("Jio", window = window, y = 340, x = 80, width = 500, selected = list === jio) { later { list = jio } }
            add("Airtel", window = window, y = 340, x = 720, width = 500, selected = list === airtel) { later { list = airtel } }
        }
        list.drop(listTop).take(ENTRIES).forEachIndexed { i, entry ->
            val y = 520 + 240 * i
            val select = { later { if (list === airtel) wrong += "selected on Airtel"; list.forEach { it.on = it === entry }; history += "select ${entry.name}" } }
            val open = { later { form = entry.fields.toMutableMap(); editing = entry; top = 0 } }
            add(window = window, y = y + 15, x = 80, width = 90, isSwitch = true, checked = entry.on, isPicture = look == Look.ANDROID_16, press = select)
            add(entry.name, window = window, y = y - 15, x = 240, press = if (look == Look.ANDROID_16) select else open)
            add(entry.fields["APN"], window = window, y = y + 45, x = 240)
            if (look == Look.ANDROID_16) add(label = "Settings".takeIf { icons }, window = window, y = y + 15, x = 1200, width = 130, press = open)
        }
    }

    private fun blank() = mutableMapOf("APN protocol" to "IPv4").apply {
        if (knowsNetwork) putAll(mapOf("MCC" to "405", "MNC" to "857"))
    }

    private fun drawForm(window: Int, fields: MutableMap<String, String>) {
        add("Edit access point", window = window, y = 200)
        if (look == Look.ANDROID_15) {
            add(label = "More options", window = window, y = 200, x = 1270, width = 110) {
                later { popup = Popup.Menu(listOfNotNull("Delete APN".takeIf { editing != null && canDelete }, "Save", "Discard")) }
            }
        } else {
            add("Cancel", window = window, y = 2900) { wrong += "Cancel" }
            if (editing != null && canDelete) add("Delete", window = window, y = 2900, x = 500, width = 200) { delete() }
            add("Save", window = window, y = 2900, x = 800, enabled = fields["Name"] != null && fields["APN"] != null) { save() }
        }
        val more = top < FIELDS.size - ROWS
        add(window = window, y = 380, below = more || pretendsToScroll, above = top > 0 || pretendsToScroll, scroll = { down ->
            later { top = (top + if (down) ROWS - 1 else 1 - ROWS).coerceIn(0, FIELDS.size - ROWS) }
        })
        FIELDS.drop(top).take(ROWS).forEachIndexed { i, field ->
            val row = if (hasRows) ++rows else -1
            add(field, window = window, row = row, y = 400 + 260 * i) { open(field) }
            // The value of the last row is hidden behind the edge of the page.
            if (i < ROWS - 1) add(fields[field] ?: "Not set", window = window, row = row, y = 470 + 260 * i) { open(field) }
        }
    }

    private fun open(field: String) = later {
        typed = form?.get(field).orEmpty()
        popup = when (field) {
            "APN protocol" -> Popup.Choices(field, listOf("IPv4", "IPv6", both))
            in OURS -> Popup.Text(field)
            else -> Popup.Text(field).also { wrong += field }
        }
    }

    private fun draw(popup: Popup) {
        val close = { this.popup = null }
        when (popup) {
            is Popup.Text -> {
                add(popup.field, window = 0, y = 2000)
                add(typed.ifEmpty { null }, window = 0, y = 2100, editable = true)
                add("Cancel", id = "android:id/button2", window = 0, y = 2300) { wrong += "Cancel" }
                add("OK", id = "android:id/button1", window = 0, y = 2300, x = 800) {
                    val text = typed
                    later { close(); if (text.isEmpty()) form?.remove(popup.field) else form?.set(popup.field, text) }
                }
            }
            is Popup.Choices -> {
                add(popup.field, window = 0, y = 1900)
                popup.choices.forEachIndexed { i, choice ->
                    add(choice, window = 0, y = 2050 + 150 * i, isSwitch = true, checked = form?.get(popup.field) == choice) {
                        later { close(); form?.set(popup.field, choice) }
                    }
                }
                add("Cancel", id = "android:id/button2", window = 0, y = 2600) { wrong += "Cancel" }
            }
            is Popup.Menu -> popup.items.forEachIndexed { i, item ->
                add(item, window = 0, y = 300 + 150 * i, x = 900) {
                    later {
                        close()
                        when (item) {
                            "Save" -> save()
                            "Delete APN" -> delete()
                            "Reset to default" -> this.popup = Popup.Question("Reset access points?") {
                                history += "reset"
                                list.clear()
                                list += jioEntry(on = false)
                            }
                            else -> wrong += item
                        }
                    }
                }
            }
            is Popup.Question -> {
                add(popup.words, window = 0, y = 2000)
                add("Cancel", id = "android:id/button2", window = 0, y = 2300) { wrong += "Cancel" }
                add(popup.words.substringBefore(' '), id = "android:id/button1".takeIf { namesButtons }, window = 0, y = 2300, x = 800) {
                    later { close(); popup.yes() }
                }
            }
            is Popup.Notice -> {
                add("Attention", window = 0, y = 1900)
                add(popup.words, window = 0, y = 2000)
                add("OK", id = "android:id/button1", window = 0, y = 2300) { later(close) }
            }
        }
    }

    private fun save() = later {
        val fields = form ?: return@later
        when {
            refusal != null -> popup = Popup.Notice(refusal)
            fields["MCC"]?.length != 3 -> popup = Popup.Notice("MCC field must be 3 digits.")
            else -> {
                val twin = list.firstOrNull { it !== editing && mixes && it.sameAs(fields) }
                val entry = editing ?: twin ?: Entry(mutableMapOf()).also { list += it }
                if (editing != null && twin != null) list -= twin
                entry.fields.clear()
                entry.fields += fields
                history += "save ${entry.name}"
                form = null
            }
        }
    }

    private fun Entry.sameAs(other: Map<String, String>) =
        (UNIQUE + "APN protocol").all { fields[it].orEmpty() == other[it].orEmpty() }

    private fun delete() {
        val remove = {
            history += "delete ${editing?.name}"
            if (list === airtel) wrong += "deleted on Airtel"
            list -= editing!!
            form = null
        }
        later { if (asksBeforeDeleting) popup = Popup.Question("Delete access point?", remove) else remove() }
    }

    companion object {
        /** How many rows of the form and how many entries of the list fit on the screen. */
        const val ROWS = 9
        const val ENTRIES = 8
        val FIELDS = listOf(
            "Name", "APN", "Proxy", "Port", "Username", "Password", "Server", "MMSC", "MMS proxy", "MMS port", "MCC", "MNC",
            "Authentication type", "APN type", "APN protocol", "APN roaming protocol", "Enable/disable APN", "Bearer",
        )
        val OURS = setOf("Name", "APN", "MMSC", "MCC", "MNC", "APN type")
        val UNIQUE = listOf("APN", "Proxy", "Port", "MMSC", "MMS proxy", "MMS port", "MCC", "MNC")

        fun jioEntry(on: Boolean) = Entry(
            mutableMapOf(
                "Name" to "Jio 4G", "APN" to "jionet", "MCC" to "405", "MNC" to "857",
                "APN type" to "default,supl,ia", "APN protocol" to "IPv4/IPv6",
            ),
            on,
        )

        fun quiet(on: Boolean, vararg change: Pair<String, String?>) = Entry(
            (AccessPoint.QUIET.fields + mapOf("MCC" to "405", "MNC" to "857")).toMutableMap().apply {
                change.forEach { (field, value) -> if (value == null) remove(field) else put(field, value) }
            },
            on,
        )
    }
}

class AccessPointPresserTest {

    private val labels = mapOf(0 to setOf("Jio"), 1 to setOf("Airtel", "Airtel 4G"))
    private val network = mapOf("MCC" to "405", "MNC" to "857")

    private fun PretendPages.use(): Trouble? =
        runBlocking { AccessPointPresser(this@use, 0, labels, network).use(AccessPoint.QUIET) }

    private fun PretendPages.drop(before: String = "Jio 4G"): Trouble? =
        runBlocking { AccessPointPresser(this@drop, 0, labels, network).drop(AccessPoint.QUIET, before) }

    private fun PretendPages.on() = jio.filter { it.on }.map { it.name }

    private fun assertQuietIsRight(phone: PretendPages) {
        assertEquals(listOf("Quiet"), phone.on())
        val quiet = phone.jio.single { it.name == "Quiet" }.fields
        assertEquals("jionet", quiet["APN"])
        assertEquals("default,supl,ims", quiet["APN type"])
        assertEquals("IPv4/IPv6", quiet["APN protocol"])
        assertEquals("405" to "857", quiet["MCC"] to quiet["MNC"])
        assertEquals("the phone's own entry was changed", PretendPages.jioEntry(on = false), phone.jio.single { it.name == "Jio 4G" })
        assertEquals(emptyList<String>(), phone.wrong)
    }

    @Test
    fun `it makes the entry, selects it, and later leaves everything as it was`() {
        for (look in Look.entries) {
            val phone = PretendPages(look)
            assertNull(phone.use())
            assertQuietIsRight(phone)
            assertEquals(setOf("Jio 4G"), phone.touched.toSet())
            assertEquals(listOf("save Quiet", "select Quiet"), phone.history)
            assertTrue("$look took ${phone.now()} ms", phone.now() < 40_000)

            assertNull(phone.drop())
            assertEquals(listOf(PretendPages.jioEntry(on = true)), phone.jio)
            assertEquals(listOf("save Quiet", "select Quiet", "select Jio 4G", "delete Quiet"), phone.history)
            assertEquals(2, phone.timesSelecting)
            assertEquals(emptyList<String>(), phone.wrong)
        }
    }

    @Test
    fun `a slow phone and one that only reacts to a finger get there too`() {
        for (look in Look.entries) for (phone in listOf(
            PretendPages(look, slowness = 2_200, opensAfter = 9_000),
            PretendPages(look, slowness = 50),
            PretendPages(look, wantsFinger = true),
            PretendPages(look, stopsFinger = true),
            PretendPages(look, icons = false),
        )) {
            assertNull(phone.use())
            assertQuietIsRight(phone)
            assertNull(phone.drop())
            assertEquals(listOf(PretendPages.jioEntry(on = true)), phone.jio)
            assertEquals(emptyList<String>(), phone.wrong)
        }
    }

    @Test
    fun `with a tab for each SIM it goes to Jio and leaves Airtel alone`() {
        for (look in Look.entries) {
            val phone = PretendPages(look, tabs = true)
            val airtel = phone.airtel.map { it.copy() }
            assertNull(phone.use())
            assertQuietIsRight(phone)
            assertNull(phone.drop())
            assertEquals(airtel, phone.airtel)
            assertEquals(emptyList<String>(), phone.wrong)
        }
    }

    @Test
    fun `it finds the list from the page Mobile networks`() {
        val phone = PretendPages(startsFurtherUp = true)
        assertNull(phone.use())
        assertQuietIsRight(phone)
    }

    @Test
    fun `it fills in the numbers of the network when the phone does not`() {
        val phone = PretendPages(knowsNetwork = false)
        assertNull(phone.use())
        assertQuietIsRight(phone)
    }

    @Test
    fun `an entry typed in by hand is put right`() {
        for (look in Look.entries) {
            val typo = PretendPages.quiet(on = false, "APN type" to "default,supl,imz", "MMSC" to null, "APN protocol" to "IPv4")
            val phone = PretendPages(look, jio = mutableListOf(PretendPages.jioEntry(on = true), typo))
            assertNull(phone.use())
            assertQuietIsRight(phone)
            assertEquals("http://quiet", phone.jio.single { it.on }.fields["MMSC"])
        }
    }

    @Test
    fun `when the phone's own entry was swallowed, it comes back in the end`() {
        for (look in Look.entries) {
            // By hand and without the extra detail, Android would have mixed the two.
            val phone = PretendPages(look, jio = mutableListOf(PretendPages.quiet(on = true, "MMSC" to null)))
            assertNull(phone.use())
            assertEquals(listOf("Quiet"), phone.on())
            assertNull(phone.drop(before = ""))
            assertEquals(listOf(PretendPages.jioEntry(on = true)), phone.jio)
            assertTrue("reset" in phone.history)
            assertEquals(emptyList<String>(), phone.wrong)
        }
    }

    @Test
    fun `the list is never reset while there is another entry`() {
        val phone = PretendPages(Look.ANDROID_15)
        assertNull(phone.use())
        assertNull(phone.drop(before = "gone meanwhile"))
        assertFalse("reset" in phone.history)
        assertEquals(listOf("Jio 4G"), phone.on())
    }

    @Test
    fun `where nothing can be deleted, the entry stops claiming to be for calls`() {
        for (look in Look.entries) {
            val phone = PretendPages(look, canDelete = false)
            assertNull(phone.use())
            assertNull(phone.drop())
            assertEquals(listOf("Jio 4G"), phone.on())
            assertEquals("default,supl", phone.jio.single { it.name == "Quiet" }.fields["APN type"])

            // And the next time it is used again.
            assertNull(phone.use())
            assertQuietIsRight(phone)
        }
    }

    @Test
    fun `it agrees when the phone asks before deleting`() {
        for (look in Look.entries) for (names in listOf(true, false)) {
            val phone = PretendPages(look, asksBeforeDeleting = true, namesButtons = names)
            assertNull(phone.use())
            assertNull(phone.drop())
            assertEquals(listOf(PretendPages.jioEntry(on = true)), phone.jio)
        }
    }

    @Test
    fun `nothing is done when everything is already as it should be`() {
        val phone = PretendPages()
        assertNull(phone.drop())
        assertEquals(emptyList<String>(), phone.history)
        assertEquals(0, phone.timesSelecting)
    }

    @Test
    fun `the phone's refusal is passed on in its own words`() {
        val phone = PretendPages(refusal = "Carrier does not allow adding APNs of type ims.")
        val trouble = phone.use()
        assertEquals(Why.REFUSED, trouble?.why)
        assertEquals("Carrier does not allow adding APNs of type ims.", trouble?.at)
        assertEquals(listOf("Jio 4G"), phone.on())
    }

    @Test
    fun `it does not touch the list of another SIM`() {
        val phone = PretendPages(jio = mutableListOf(
            PretendPages.Entry(mutableMapOf("Name" to "Airtel Internet", "APN" to "airtelgprs.com"), on = true),
        ))
        assertEquals(Why.OTHER_SIM, phone.use()?.why)
        assertEquals(emptyList<String>(), phone.history + phone.wrong + phone.touched)
    }

    @Test
    fun `looks that miss parts of the page do not lead to anything wrong`() {
        for (look in Look.entries) for (seed in 1..150) {
            val other = PretendPages.Entry(mutableMapOf("Name" to "Mine", "APN" to "mine"))
            val phone = PretendPages(look, flicker = Random(seed), jio = mutableListOf(PretendPages.jioEntry(on = true), other))
            assertNull("$look $seed", phone.use())
            assertQuietIsRight(phone)
            assertEquals("$look $seed", 3, phone.jio.size)
            assertNull("$look $seed", phone.drop())
            assertEquals("$look $seed", listOf(PretendPages.jioEntry(on = true), other), phone.jio)
            assertFalse("$look $seed", "reset" in phone.history)
            assertEquals("$look $seed", emptyList<String>(), phone.wrong)
        }
    }

    @Test
    fun `lists that only pretend to scroll and forms without rows do not stop it`() {
        for (look in Look.entries) for (phone in listOf(
            PretendPages(look, pretendsToScroll = true),
            PretendPages(look, hasRows = false),
        )) {
            assertNull(phone.use())
            assertQuietIsRight(phone)
            assertTrue("$look took ${phone.now()} ms", phone.now() < 45_000)
            assertNull(phone.drop())
            assertEquals(listOf(PretendPages.jioEntry(on = true)), phone.jio)
            assertEquals(emptyList<String>(), phone.wrong)
        }
    }

    @Test
    fun `in a list longer than the screen the entry is found, new or old`() {
        for (look in Look.entries) {
            val others = (1..14).map { i ->
                PretendPages.Entry(mutableMapOf("Name" to "Test $i", "APN" to "test$i"))
            }
            val phone = PretendPages(look, jio = (listOf(PretendPages.jioEntry(on = true)) + others).toMutableList())
            assertNull(phone.use())
            assertQuietIsRight(phone)
            assertEquals(16, phone.jio.size)
            assertNull(phone.use())
            assertEquals(16, phone.jio.size)
            assertNull(phone.drop())
            assertEquals(15, phone.jio.size)
            assertEquals(listOf("Jio 4G"), phone.on())
            assertEquals(emptyList<String>(), phone.wrong)
        }
    }

    @Test
    fun `an entry that is not known is not selected`() {
        val others = mutableListOf(
            PretendPages.quiet(on = true),
            PretendPages.Entry(mutableMapOf("Name" to "Mine", "APN" to "mine")),
        )
        val phone = PretendPages(jio = others)
        assertEquals(Why.OTHER_SIM, phone.drop()?.why)
        assertEquals(listOf("Quiet"), phone.on())
        assertFalse("reset" in phone.history)
    }

    @Test
    fun `it copes with questions on the form itself and with other spellings`() {
        for (look in Look.entries) {
            val same = PretendPages(look, sameWindow = true)
            assertNull(same.use())
            assertQuietIsRight(same)

            val other = PretendPages(look, both = "IPV4V6")
            assertNull(other.use())
            assertEquals("IPV4V6", other.jio.single { it.on }.fields["APN protocol"])
            assertEquals(emptyList<String>(), other.wrong)
        }
    }

    @Test
    fun `a page that never comes is reported, with what is there instead`() {
        val trouble = PretendPages(opensAfter = 900_000).use()
        assertEquals(Why.NO_LIST, trouble?.why)
        assertEquals("On the screen: something else", trouble?.page)
    }
}
