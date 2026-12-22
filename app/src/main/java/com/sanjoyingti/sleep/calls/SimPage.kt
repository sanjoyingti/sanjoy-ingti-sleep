package com.sanjoyingti.sleep.calls

import kotlin.math.abs

/** One thing on a page of another app, as Android describes it to an accessibility service. */
class Piece(
    val id: String?,
    val text: String?,
    val isSwitch: Boolean,
    val checked: Boolean,
    val enabled: Boolean,
    val top: Int,
    val bottom: Int,
    val press: Press = Press { false },
) {
    val middle: Int get() = (top + bottom) / 2
}

/** Presses a [Piece], either the way a screen reader does or like a finger. */
fun interface Press {
    fun now(asFinger: Boolean): Boolean
}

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

    /**
     * The switches of the SIMs from top to bottom, which is the order of the SIM slots.
     *
     * Samsung marks the name of each SIM on the page. Elsewhere the SIMs are found by their names, or
     * by "SIM 1" and "SIM 2".
     */
    fun simSwitches(names: Collection<String>): List<Piece> {
        val marked = pieces.filter { it.id?.endsWith(SAMSUNG_SIM_NAME) == true }
        val titles = marked.ifEmpty {
            pieces.filter { !it.isSwitch && it.text != null && isSim(it.text, names) }
        }
        val switches = pieces.filter { it.isSwitch }
        return titles.sortedBy { it.middle }
            .mapNotNull { title ->
                switches.minByOrNull { abs(it.middle - title.middle) }
                    ?.takeIf { abs(it.middle - title.middle) <= rowReach }
            }
            .distinct()
    }

    private fun isSim(text: String, names: Collection<String>): Boolean =
        NUMBERED.matches(text.trim()) || names.any { Carriers.same(text, it) }

    /**
     * @param names slot to name of every SIM the phone has.
     * @return the switch of the SIM in this slot, or null when it cannot be told for sure.
     */
    fun switchOf(slot: Int, names: Map<Int, String>): Piece? {
        val switches = simSwitches(names.values)
        val place = names.keys.sorted().indexOf(slot)
        return if (switches.size == names.size) switches.getOrNull(place) else switches.getOrNull(slot)
    }

    /** The page in words, to find out why it was not understood. Digits are left out: some are phone numbers. */
    fun describe(): String = pieces.joinToString("\n") { piece ->
        listOfNotNull(
            "${piece.top}-${piece.bottom}",
            piece.id,
            piece.text?.replace(Regex("\\d"), "#")?.replace('\n', ' ')?.take(60)?.let { "\"$it\"" },
            if (piece.isSwitch) (if (piece.checked) "ON" else "OFF") else null,
            "greyed out".takeUnless { piece.enabled },
        ).joinToString(" ")
    }

    companion object {
        /** Android's own name for the button that agrees in a question. Samsung uses it too. */
        const val YES_BUTTON = "android:id/button1"

        private const val SAMSUNG_SIM_NAME = ":id/simName"

        private val NUMBERED = Regex("SIM ?[12]", RegexOption.IGNORE_CASE)
    }
}
