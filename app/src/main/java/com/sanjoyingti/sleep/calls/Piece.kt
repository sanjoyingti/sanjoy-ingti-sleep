package com.sanjoyingti.sleep.calls

/** One thing on a page of another app, as Android describes it to an accessibility service. */
class Piece(
    val id: String?,
    val text: String?,
    /** Can be on or off: a switch, or the round button in front of a choice. */
    val isSwitch: Boolean,
    val checked: Boolean,
    val enabled: Boolean,
    val top: Int,
    val bottom: Int,
    val press: Press = Press { false },
    /** What a screen reader says for an icon. */
    val label: String? = null,
    /** Marked as the current one, like a tab. */
    val selected: Boolean = false,
    val clickable: Boolean = false,
    val editable: Boolean = false,
    /** A list that goes on below or above what can be seen of it. */
    val goesDown: Boolean = false,
    val goesUp: Boolean = false,
    /** 0 is the topmost window. A question or a menu has a window of its own, above its page. */
    val window: Int = 0,
    /** The same number for everything in one row that is pressed as a whole. */
    val row: Int = 0,
    val left: Int = 0,
    val right: Int = 0,
    val hands: Hands = Hands.None,
) {
    val middle: Int get() = (top + bottom) / 2

    fun says(words: String): Boolean = text?.trim().equals(words, ignoreCase = true)

    /** What it says begins like this, no matter if it is written on it or read out for its icon. */
    fun startsLike(words: String): Boolean =
        listOf(text, label).any { it.orEmpty().trim().startsWith(words, ignoreCase = true) }
}

/** Presses a [Piece], either the way a screen reader does or like a finger. */
fun interface Press {
    fun now(asFinger: Boolean): Boolean
}

/** What else can be done with a [Piece]. */
interface Hands {
    /** Presses the row this piece is in. */
    fun pressRow(): Boolean

    /** Puts this into a text field, in place of what was there. */
    fun write(text: String): Boolean

    /** Shows the next part of a list. */
    fun scroll(down: Boolean): Boolean

    object None : Hands {
        override fun pressRow() = false
        override fun write(text: String) = false
        override fun scroll(down: Boolean) = false
    }
}

/** A page in words, to find out why it was not understood. Digits are left out: some are phone numbers. */
fun List<Piece>.inWords(): String = joinToString("\n") { piece ->
    listOfNotNull(
        "w${piece.window}",
        "${piece.left},${piece.top}-${piece.right},${piece.bottom}",
        piece.id,
        piece.text?.masked()?.let { "\"$it\"" },
        piece.label?.masked()?.let { "[$it]" },
        if (piece.isSwitch) (if (piece.checked) "ON" else "OFF") else null,
        "selected".takeIf { piece.selected },
        "can be pressed".takeIf { piece.clickable },
        "text field".takeIf { piece.editable },
        "goes down".takeIf { piece.goesDown },
        "goes up".takeIf { piece.goesUp },
        "greyed out".takeUnless { piece.enabled },
    ).joinToString(" ")
}

private fun String.masked(): String = replace(Regex("\\d"), "#").replace('\n', ' ').take(60)
