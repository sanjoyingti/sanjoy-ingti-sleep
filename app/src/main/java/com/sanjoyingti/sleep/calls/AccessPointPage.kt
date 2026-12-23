package com.sanjoyingti.sleep.calls

import kotlin.math.abs

/**
 * The pages for access points as a Galaxy S25 Ultra shows them: the list, the form for one entry, and
 * the questions and menus that open above them. Little on them has a name that an app could go by, so
 * the parts are found by the words on them, which have to be English.
 *
 * Android 15 and 16 differ. On 15 an entry opens when its name is pressed and is saved from the menu
 * with the three dots. On 16 every entry has a gear for that, and the form has a button to save.
 *
 * @param pieces everything on the screen that belongs to these pages, the topmost window first.
 * @param reach how far things in the same line may lie apart up or down, in pixels.
 */
class AccessPointPage(private val pieces: List<Piece>, private val reach: Int) {

    /** An entry in the list, with the round button that selects it and the part that opens it. */
    class Entry(val name: String, private val words: List<String>, val button: Piece, val opener: Piece) {
        val isOn: Boolean get() = button.checked

        fun mentions(text: String): Boolean = words.any { it.contains(text, ignoreCase = true) }
    }

    /**
     * A question that wants a text, such as the one behind "APN type".
     *
     * @property field what it asks for, or null when that cannot be told.
     */
    class Question(val field: String?, val input: Piece, val ok: Piece?)

    /** What can be pressed now. The page below a question or a menu is still there, but out of reach. */
    private val front = pieces.filter { it.window == pieces.first().window }

    private val input = front.firstOrNull { it.editable }

    private val seesForm = front.count { piece -> ONLY_ON_FORM.any(piece::says) } >= 2

    /** The form for one entry. */
    val isForm: Boolean = seesForm && input == null

    /** The settings page further up, which has the list as one of its rows. */
    private val isAround = !isForm && front.any { piece -> AROUND.any(piece::startsLike) }

    val question: Question?
        get() = input?.let {
            Question(
                field = AccessPoint.QUIET.fields.keys.plus(listOf(AccessPoint.MCC, AccessPoint.MNC))
                    .firstOrNull { field -> front.any { piece -> piece !== input && piece.says(field) } }
                    // If the form can be seen as well, its fields are not what is asked for.
                    .takeUnless { seesForm },
                input = input,
                ok = yes ?: front.firstOrNull { piece -> piece.says("OK") },
            )
        }

    val entries: List<Entry> =
        if (isForm || isAround || input != null) emptyList()
        else front.filter { it.isSwitch && it.text.isNullOrBlank() }.sortedBy { it.middle }.mapNotNull(::entry)

    private fun entry(button: Piece): Entry? {
        val line = front.filter { !it.isSwitch && abs(it.middle - button.middle) <= reach }
        val words = line.filter { !it.text.isNullOrBlank() }.sortedBy { it.top }
        val title = words.firstOrNull() ?: return null
        val gear = line.firstOrNull {
            it.clickable && it.text.isNullOrBlank() && it.left > title.left && it.right - it.left <= 3 * reach
        }
        return Entry(title.text!!.trim(), words.map { it.text!! }, button, gear ?: title)
    }

    /** The row that leads to the list from a page further up. */
    val wayIn: Piece?
        get() = when {
            isAround -> front.lastOrNull { it.says(TITLE) }
            front.any { it.says("Wi-Fi") } -> front.lastOrNull { it.says("Mobile networks") }
            else -> null
        }

    /** The plus at the top of the list. */
    val add: Piece?
        get() {
            val icons = front.filter { it.clickable && it.enabled && !it.isSwitch }
            icons.firstOrNull { icon -> ADD.any(icon::startsLike) }?.let { return it }
            // Without words it is told by its place: at the top, next to the three dots.
            val menu = menu ?: return null
            return icons.filter { it.text.isNullOrBlank() && it.right <= menu.left + reach && abs(it.middle - menu.middle) <= reach }
                .maxByOrNull { it.left }
                ?.takeIf { menu.left - it.right <= 2 * reach }
        }

    /** The three dots at the top. */
    val menu: Piece? get() = front.firstOrNull { it.clickable && it.startsLike("More options") }

    /** The button below the form, or the item in its menu. */
    val save: Piece? get() = front.firstOrNull { it.says("Save") && it.enabled }

    val delete: Piece? get() = button("Delete")

    val reset: Piece? get() = button("Reset to default")

    /** The shortest one, because a question like "Delete access point?" begins with the same word as its button. */
    private fun button(words: String): Piece? = front.filter { it.startsLike(words) && it.enabled }
        .minByOrNull { (it.text ?: it.label).orEmpty().length }

    /** The menu of the form is open. */
    val isFormMenu: Boolean get() = !isForm && input == null && (save != null || front.any { it.says("Discard") })

    /** The choices of this field are on the screen. */
    fun asks(field: String): Boolean = !isForm && input == null && front.any { it.says(field) }

    fun choice(isIt: (String) -> Boolean): Piece? = front.firstOrNull { it.text != null && isIt(it.text) }

    /** The button that agrees to a question. */
    val yes: Piece? get() = front.firstOrNull { it.id == SimPage.YES_BUTTON && it.enabled }

    /** What a notice says, without its title and buttons: the longest text on it. */
    val notice: String get() = front.mapNotNull { it.text?.trim() }.maxByOrNull { it.length }.orEmpty()

    /** The name of a field on the form, as far as it can be seen. */
    fun title(field: String): Piece? = if (isForm) front.firstOrNull { it.says(field) } else null

    /** What is filled in for a field: empty when nothing is, and null when it cannot be seen. */
    fun value(field: String): String? {
        val title = title(field) ?: return null
        val texts = front.filter { it !== title && !it.text.isNullOrBlank() }
        val value = if (title.row >= 0) {
            texts.firstOrNull { it.row == title.row }
        } else {
            // It is in no row that can be pressed as a whole, so the value is what stands right below.
            texts.filter { it.top >= title.middle && it.top - title.bottom < reach / 2 }.minByOrNull { it.top }
        } ?: return null
        return value.text!!.trim().takeUnless { it.equals("Not set", ignoreCase = true) }.orEmpty()
    }

    val below: Piece? get() = front.firstOrNull { it.goesDown }

    val above: Piece? get() = front.firstOrNull { it.goesUp }

    /** Changes when the page has moved. */
    val position: Int get() = front.map { it.text to it.top }.hashCode()

    /**
     * The tab of a SIM, on a page that has one for each. Null when there are none.
     *
     * @param labels slot to everything a SIM may be called.
     */
    fun tab(slot: Int, labels: Map<Int, Set<String>>): Piece? {
        val top = entries.firstOrNull()?.button?.top ?: Int.MAX_VALUE
        val tabs = labels.mapValues { (at, names) ->
            front.firstOrNull { it.bottom <= top && it.isNameOf(at, names) }
        }
        return tabs[slot].takeIf { tabs.size > 1 && tabs.values.all { it != null } }
    }

    private fun Piece.isNameOf(slot: Int, names: Set<String>): Boolean {
        val shown = text?.trim().orEmpty()
        return says("SIM ${slot + 1}") || names.any { shown.isNotEmpty() && Carriers.same(shown, it) }
    }

    fun describe(): String = pieces.inWords()

    private companion object {
        const val TITLE = "Access Point Names"

        /** On the page "Mobile networks", next to the row that leads to the list. */
        val AROUND = listOf("Network operators", "Network mode", "Data roaming", "Allow 2G")

        val ADD = listOf("Add", "New", "Create")

        /** Fields that nothing but the form has. */
        val ONLY_ON_FORM = listOf(
            "Proxy", "Port", "Username", "Password", "Server", "MMSC", "MMS proxy", "MMS port", "MCC", "MNC",
            "Authentication type", "APN type", "APN protocol", "APN roaming protocol", "Enable/disable APN", "Bearer",
            "Mobile virtual network operator type", "Mobile virtual network operator value",
        )
    }
}
