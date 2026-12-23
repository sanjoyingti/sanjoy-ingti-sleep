package com.sanjoyingti.sleep.calls

import kotlin.math.abs

/**
 * The phone's SIM page. Finds the switch of each SIM on it, and nothing else: the same page has
 * switches for mobile data and backup calling, which must never be touched.
 *
 * @param pieces everything on the screen that belongs to the page, the topmost window first.
 * @param rowReach how far a switch may sit above or below the name of its SIM, in pixels.
 */
class SimPage(private val pieces: List<Piece>, private val rowReach: Int) {

    /** The question "Turn off SIM 1?" is on the screen. This is the button that says yes to it. */
    val yesButton: Piece?
        get() = pieces.firstOrNull { it.id == YES_BUTTON && it.enabled }

    /** A SIM on the page: its name, everything that is written next to its switch, and the switch. */
    private class Row(val title: Piece, val words: List<String>, val switch: Piece)

    /**
     * The SIMs from top to bottom, which is the order of the SIM slots.
     *
     * Samsung marks the name of each SIM on the page. Elsewhere the SIMs are found by their names, or
     * by "SIM 1" and "SIM 2".
     */
    private fun rows(names: Collection<String>): List<Row> {
        val texts = pieces.filter { !it.isSwitch && it.text != null }
        val switches = pieces.filter { it.isSwitch }
        val marked = texts.filter { it.id?.endsWith(SAMSUNG_SIM_NAME) == true }
        val titles = marked.ifEmpty { texts.filter { isSim(it.text!!, names) } }
        return titles.sortedBy { it.middle }.mapNotNull { title ->
            val switch = switches.minByOrNull { it.distanceTo(title) }?.takeIf { it.distanceTo(title) <= rowReach }
            switch?.let { Row(title, texts.filter { text -> text.distanceTo(it) <= rowReach }.map { text -> text.text!! }, it) }
        }.distinctBy { it.switch }
    }

    private fun Piece.distanceTo(other: Piece): Int = abs(middle - other.middle)

    fun simSwitches(names: Collection<String>): List<Piece> = rows(names).map { it.switch }

    private fun isSim(text: String, names: Collection<String>): Boolean =
        NUMBERED.matches(text.trim()) || names.any { Carriers.same(text, it) }

    /**
     * @param names slot to name of every SIM the phone has.
     * @return the switch of the SIM in this slot, or null when it cannot be told for sure. While a page
     * comes up, parts of it can be missing, and then the switch of the other SIM must not pass for this one.
     */
    fun switchOf(slot: Int, names: Map<Int, String>): Piece? {
        val rows = rows(names.values)
        // "SIM 1" and "SIM 2" leave no doubt.
        val numbers = rows.map { NUMBERED.matchEntire(it.title.text!!.trim())?.groupValues?.get(1)?.toInt() }
        if (numbers.any { it != null }) return rows.getOrNull(numbers.indexOf(slot + 1))?.switch

        // Neither does the name of the network, unless both SIMs have the same.
        val name = names[slot]
        val named = rows.filter { row -> name != null && row.words.any { Carriers.same(it, name) } }
        if (named.size == 1) return named.single().switch

        // What is left is the order, if the page shows as many SIMs as there have to be.
        return when (rows.size) {
            names.size -> rows.getOrNull(names.keys.sorted().indexOf(slot))
            SLOTS -> rows.getOrNull(slot)
            else -> null
        }?.switch
    }

    /** The page in words, to find out why it was not understood. */
    fun describe(): String = pieces.inWords()

    companion object {
        /** Android's own name for the button that agrees in a question. Samsung uses it too. */
        const val YES_BUTTON = "android:id/button1"

        private const val SAMSUNG_SIM_NAME = ":id/simName"

        private val NUMBERED = Regex("SIM ?([12])", RegexOption.IGNORE_CASE)

        private const val SLOTS = 2
    }
}
