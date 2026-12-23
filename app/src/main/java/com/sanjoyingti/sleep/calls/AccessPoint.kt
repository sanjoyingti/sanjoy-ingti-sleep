package com.sanjoyingti.sleep.calls

/**
 * An entry on the phone's page "Access Point Names", which tells the phone how to connect to the network.
 *
 * @property fields what goes into Samsung's form, by the names the form has for it.
 */
data class AccessPoint(val name: String, val fields: Map<String, String>) {

    companion object {
        const val NAME = "Name"
        const val APN = "APN"
        const val MMSC = "MMSC"
        const val MCC = "MCC"
        const val MNC = "MNC"
        const val TYPE = "APN type"
        const val PROTOCOL = "APN protocol"

        /** Jio's internet connection. */
        const val JIO_INTERNET = "jionet"

        /**
         * Keeps Jio's internet on while calls cannot get in.
         *
         * A phone has two connections to Jio, one for internet and one named "ims" for calls. The type
         * of an entry says what it is for. When the selected entry claims to be for calls as well,
         * Android uses it for them and leaves the real one alone (DataProfileManager in Android's
         * source: the preferred profile is always used if it can satisfy the request). Jio has no calls
         * on its internet connection, so the phone cannot sign in for them and is not reachable.
         *
         * The MMSC is an address for picture messages, which this entry is not for, so it is never used.
         * It is there because Android takes two entries for the same one when they only differ in name
         * and type, and would then have mixed this one into Jio's own (TelephonyProvider).
         */
        val QUIET = AccessPoint(
            "Quiet",
            linkedMapOf(
                NAME to "Quiet",
                APN to JIO_INTERNET,
                MMSC to "http://quiet",
                TYPE to "default,supl,ims",
                PROTOCOL to "IPv4/IPv6",
            ),
        )

        /**
         * What becomes of it on a phone that offers no way to delete it. It must not go on claiming to be
         * for calls: Android tries all such entries in turn when none of them is selected, so now and then
         * calls would not get in.
         */
        val HARMLESS = AccessPoint(QUIET.name, linkedMapOf(TYPE to "default,supl"))
    }
}
