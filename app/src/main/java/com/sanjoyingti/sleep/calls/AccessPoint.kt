package com.sanjoyingti.sleep.calls

/**
 * The entry that version 1.2 put on the phone's page "Access Point Names".
 *
 * It claimed to be for calls as well as for internet. Android then uses the internet connection for calls,
 * and Jio has none there, so they were not to get in. But Samsung's phones keep Jio's connection for calls
 * all the same. The entry is not made any more. Where it still is, it has to go: Android tries all entries
 * for calls in turn, so on a phone that goes by them calls would fail now and then.
 */
object AccessPoint {

    const val NAME = "Quiet"

    /** The fields of Samsung's form that matter for this, by the names the form has for them. */
    const val NAME_FIELD = "Name"
    const val TYPE_FIELD = "APN type"

    /** What becomes of the entry on a phone that offers no way to delete it: one for internet only. */
    val HARMLESS = mapOf(TYPE_FIELD to "default,supl")
}
