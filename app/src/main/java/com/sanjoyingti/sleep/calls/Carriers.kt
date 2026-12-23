package com.sanjoyingti.sleep.calls

/** Short, familiar names for SIMs. The phone itself often says things like "Jio True5G" or "SIM 1". */
object Carriers {

    fun name(reported: List<String?>, mcc: String?, mnc: String?, slot: Int): String {
        val texts = reported.mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }
        return texts.firstNotNullOfOrNull(::known)
            ?: "Jio".takeIf { isJioNetwork(mcc, mnc) }
            ?: texts.firstOrNull()
            ?: "SIM ${slot + 1}"
    }

    /** Whether a text on one of the phone's pages is the name of this SIM. */
    fun same(text: String, name: String): Boolean {
        val shown = text.trim()
        return shown.equals(name, ignoreCase = true) || known(shown).let { it != null && it == known(name) }
    }

    fun isJio(name: String): Boolean = name.startsWith("Jio")

    private fun known(text: String): String? = when {
        text.contains("jio", ignoreCase = true) -> "Jio"
        text.contains("airtel", ignoreCase = true) -> "Airtel"
        text.contains("bsnl", ignoreCase = true) -> "BSNL"
        text.equals("vi", ignoreCase = true) ||
            text.startsWith("vi ", ignoreCase = true) ||
            text.contains("vodafone", ignoreCase = true) ||
            text.contains("idea", ignoreCase = true) -> "Vi"
        else -> null
    }

    private fun isJioNetwork(mcc: String?, mnc: String?): Boolean {
        val number = mnc?.toIntOrNull() ?: return false
        return mcc == "405" && (number == 840 || number in 854..874)
    }
}
