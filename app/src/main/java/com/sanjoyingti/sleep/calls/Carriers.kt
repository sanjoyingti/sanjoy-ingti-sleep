package com.sanjoyingti.sleep.calls

/** Short, familiar names for SIMs. The phone itself often says things like "Jio True5G" or "SIM 1". */
object Carriers {

    fun name(reported: List<String?>, mcc: String?, mnc: String?, slot: Int): String {
        val texts = reported.mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }
        val known = texts.firstNotNullOfOrNull { text ->
            when {
                text.contains("jio", ignoreCase = true) -> "Jio"
                text.contains("airtel", ignoreCase = true) -> "Airtel"
                text.contains("bsnl", ignoreCase = true) -> "BSNL"
                text.equals("vi", ignoreCase = true) ||
                    text.startsWith("vi ", ignoreCase = true) ||
                    text.contains("vodafone", ignoreCase = true) ||
                    text.contains("idea", ignoreCase = true) -> "Vi"
                else -> null
            }
        }
        return known
            ?: "Jio".takeIf { isJioNetwork(mcc, mnc) }
            ?: texts.firstOrNull()
            ?: "SIM ${slot + 1}"
    }

    fun isJio(name: String): Boolean = name.startsWith("Jio")

    private fun isJioNetwork(mcc: String?, mnc: String?): Boolean {
        val number = mnc?.toIntOrNull() ?: return false
        return mcc == "405" && (number == 840 || number in 854..874)
    }
}
