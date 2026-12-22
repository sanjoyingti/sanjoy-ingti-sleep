package com.sanjoyingti.sleep.calls

/** Turns what the user typed into a number the network accepts as a divert target. */
object PhoneNumbers {

    /** @return the cleaned-up number, or null when it cannot be a phone number. */
    fun clean(typed: String, indian: Boolean): String? {
        val compact = typed.filterNot { it.isWhitespace() || it in "-()." }
        if (compact.isEmpty()) return null
        if (compact.drop(1).any { !it.isDigit() }) return null
        if (!compact.first().isDigit() && compact.first() != '+') return null

        if (!indian) return compact.takeIf { it.count(Char::isDigit) in 6..15 }

        // Airtel and Jio both take the plain ten digits.
        val digits = compact.filter(Char::isDigit)
        val local = when {
            compact.startsWith("+91") && digits.length == 12 -> digits.drop(2)
            compact.startsWith("0091") && digits.length == 14 -> digits.drop(4)
            compact.startsWith("+") -> return null
            digits.length == 12 && digits.startsWith("91") -> digits.drop(2)
            digits.length == 11 && digits.startsWith("0") -> digits.drop(1)
            else -> digits
        }
        return local.takeIf { it.length == 10 && it.first() in '6'..'9' }
    }

    /** 9876543210 becomes 98765 43210, the way it is read out in India. */
    fun pretty(number: String): String =
        if (number.length == 10 && number.all(Char::isDigit)) {
            number.take(5) + " " + number.drop(5)
        } else {
            number
        }
}

/**
 * The codes that pass every call on to another number.
 *
 * Airtel, Vi and BSNL use the standard ones. Jio has its own, listed in its support pages.
 */
object DivertCodes {

    fun on(jio: Boolean, number: String): String = if (jio) "*401*$number" else "**21*$number#"

    fun off(jio: Boolean): String = if (jio) "*402" else "##21#"
}
