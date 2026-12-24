package com.sanjoyingti.sleep.calls

/** The phone, as far as pressing things on its settings pages goes. The tests put a pretend phone here. */
interface Phone {
    fun now(): Long
    suspend fun pause(millis: Long)

    /** Presses the phone's back button. */
    fun goBack()

    /** What is on the screen when it is none of the expected pages, for whoever repairs the app. */
    fun whatElse(): String
}

/** Why the app did not get through a settings page. */
enum class Why {
    /** Android has not started the accessibility service. */
    NO_SERVICE,

    /** The SIM page did not come up. */
    NO_PAGE,

    /** The page is there, but the switch of the SIM was not found on it. */
    NO_SWITCH,

    /** The switch was pressed, and the SIM stayed as it was. */
    NO_CHANGE,

    /** No Jio SIM is on. */
    NO_JIO,

    /** The page with the access points did not come up. */
    NO_LIST,

    /** The list on the page is not that of the Jio SIM. */
    OTHER_SIM,

    /** The pages for access points did not go on as expected. */
    STUCK,

    /** The phone did not accept the access point. */
    REFUSED,

    /** Android did not change the access points for calls, or did not give up its service for calls. */
    NOT_CUT,

    /** The phone is not on Wi-Fi, and wireless debugging only works with that. */
    NO_WIFI,

    /** The app did not find its way to wireless debugging and its code. */
    NO_WAY,

    /** Wireless debugging did not start. */
    NO_DEBUGGING,

    /** Wireless debugging is greyed out, which Samsung's Auto Blocker does. */
    GREYED_OUT,

    /** The phone did not take the app's answer to its code. */
    NOT_PAIRED,

    /** Wireless debugging has forgotten the app. */
    FORGOTTEN,

    /** The app's helper did not start, or did not stay. */
    NO_HELPER,

    /** The access point for calls is closed, but the phone kept its connection for calls. */
    STILL_OPEN,

    /** The app itself broke. */
    MISTAKE,
}

/**
 * @property page what was on the page, to find out why it did not work.
 * @property at what the app was about to do, or what the phone said.
 */
data class Trouble(val slot: Int?, val why: Why, val page: String, val at: String = "")
