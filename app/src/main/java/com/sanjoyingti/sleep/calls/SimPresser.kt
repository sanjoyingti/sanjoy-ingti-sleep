package com.sanjoyingti.sleep.calls

/** The phone, as far as switching a SIM goes. The tests put a pretend phone here. */
interface SimPhone {
    fun now(): Long
    suspend fun pause(millis: Long)

    /** Whether Android says this SIM is on. Null when the app may not look. */
    fun isOn(slot: Int): Boolean?

    /** What the SIM page shows, or null while it is not on the screen. */
    fun page(): SimPage?

    /** Presses the phone's back button. */
    fun goBack()
}

/** Why a SIM could not be switched. */
enum class Why {
    /** Android has not started the accessibility service. */
    NO_SERVICE,

    /** The SIM page did not come up. */
    NO_PAGE,

    /** The page is there, but the switch of the SIM was not found on it. */
    NO_SWITCH,

    /** The switch was pressed, and the SIM stayed as it was. */
    NO_CHANGE,
}

/** @property page what was on the SIM page, to find out why it did not work. */
data class Trouble(val slot: Int?, val why: Why, val page: String)

/** Presses the switch of one SIM and says yes to the question that follows. */
class SimPresser(private val phone: SimPhone) {

    /**
     * @param names slot to name of every SIM the phone has.
     * @return null once Android says that the SIM is as wanted.
     */
    suspend fun press(slot: Int, on: Boolean, names: Map<Int, String>): Trouble? {
        val start = phone.now()
        var pressedAt = start
        var presses = 0
        var answers = 0
        var foundSwitch = false
        var last = ""

        while (true) {
            if (phone.isOn(slot) == on) return null

            val now = phone.now()
            val page = phone.page()
            if (page != null) {
                last = page.describe()
                val yes = page.yesButton
                val switch = page.switchOf(slot, names)
                if (switch != null) foundSwitch = true
                val since = now - pressedAt
                when {
                    // Asked before this SIM was touched, so it is about something else. Never agree to that.
                    yes != null && presses == 0 -> if (since > CLOSE_AFTER) {
                        phone.goBack()
                        pressedAt = now
                    }

                    yes != null -> if (since > ANSWER_AFTER) {
                        yes.press.now(asFinger = answers++ % 2 == 1)
                        pressedAt = now
                    }

                    switch == null || !switch.enabled || switch.checked == on -> Unit

                    presses == 0 || since > PRESS_AGAIN_AFTER && presses < MOST_PRESSES -> {
                        switch.press.now(asFinger = presses++ % 2 == 1)
                        pressedAt = now
                    }
                }
            }

            val waited = now - start
            val why = when {
                last.isEmpty() && waited > PAGE_PATIENCE -> Why.NO_PAGE
                last.isNotEmpty() && !foundSwitch && waited > SWITCH_PATIENCE -> Why.NO_SWITCH
                waited > SIM_PATIENCE -> Why.NO_CHANGE
                else -> null
            }
            if (why != null) return Trouble(slot, why, last)
            phone.pause(LOOK_AGAIN_AFTER)
        }
    }

    private companion object {
        const val LOOK_AGAIN_AFTER = 250L
        const val ANSWER_AFTER = 500L
        const val CLOSE_AFTER = 3_000L
        const val PRESS_AGAIN_AFTER = 6_000L
        const val MOST_PRESSES = 4

        const val PAGE_PATIENCE = 15_000L
        const val SWITCH_PATIENCE = 15_000L

        /** Logging in to the network again can take a while. */
        const val SIM_PATIENCE = 60_000L
    }
}
