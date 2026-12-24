package com.sanjoyingti.sleep.calls

interface DebugPhone : Phone {
    /** The phone has its developer options. */
    val hasDeveloperOptions: Boolean

    /** What is on the screen of those pages, or null while none of them is. */
    fun debugPage(): DebugPage?

    /** The page where developer options are switched on. */
    suspend fun openAboutPhone(): Boolean

    suspend fun openDeveloperOptions(): Boolean

    /** Tells the user what is going on, or what only they can do. */
    suspend fun say(what: Hint)

    /** Shows the phone that the app knows the code. */
    suspend fun pair(port: Int, code: String): Boolean
}

/** What the user reads while the app is at work on the pages for debugging. */
enum class Hint {
    WORKING,

    /** The phone asks for the PIN before it lets anyone have developer options. */
    PIN,

    /** The app does not find its way there. */
    BUILD_NUMBER,

    /** The app does not find its way there. As soon as the code is on the screen, it goes on. */
    CODE,
}

/**
 * Gets the phone's wireless debugging to know this app: switches developer options and wireless debugging on,
 * has the phone show its code, and answers with it.
 *
 * It goes by what is on the screen, not by a list of steps. So when it does not get on, the user can take over
 * for a while, and whatever they open, the app goes on from there.
 */
class DebugPresser(private val phone: DebugPhone) {

    /** Where wireless debugging waits, if the page says so. */
    var port: Int? = null
        private set

    private val start = phone.now()

    /** When the page last changed in a way that matters. */
    private var gotOnAt = start
    private var pressedAt = 0L
    private var pressed = ""
    private var times = 0

    private var hadOptions = phone.hasDeveloperOptions
    private var goesDown = true

    /** The app does not find the way. */
    private var isUpToUser = false
    private var refusals = 0
    private var said: Hint? = null
    private var last = ""

    /** @return null once the phone knows the app. */
    suspend fun work(): Trouble? {
        say(Hint.WORKING)
        if (!open()) return Trouble(null, Why.NO_WAY, "")
        var lastLook: List<Any?>? = null
        var seenAt = phone.now()
        while (true) {
            val now = phone.now()
            if (!hadOptions && phone.hasDeveloperOptions) {
                hadOptions = true
                gotOnAt = now
                if (!open()) return Trouble(null, Why.NO_WAY, last)
            }
            val page = phone.debugPage()
            if (page != null) {
                last = page.describe()
                seenAt = now
                page.port?.let { port = it }
            }

            // While a page comes up or goes, a look at it can be wrong. So it takes two that agree.
            val look = page?.look()
            if (look != lastLook) {
                gotOnAt = now
                if (page?.isKnown == true) isUpToUser = false
            } else if (page != null) {
                goOn(page)?.let { return it.trouble }
            }
            lastLook = look

            if (!isUpToUser && !waitsForPin && standsStill(USER_HELPS_AFTER)) {
                isUpToUser = true
                // Looking for it has moved the list. This brings back into view what the user needs.
                if (page != null && pressed == LIST && !open()) return Trouble(null, Why.NO_WAY, last)
            }
            if (now - start > PATIENCE || !waitsForPin && now - seenAt > PAGE_PATIENCE) {
                return Trouble(null, Why.NO_WAY, last.ifEmpty(phone::whatElse))
            }
            say(hint())
            phone.pause(LOOK_AGAIN_AFTER)
        }
    }

    private class End(val trouble: Trouble?)

    private suspend fun open() = if (hadOptions) phone.openDeveloperOptions() else phone.openAboutPhone()

    private fun standsStill(millis: Long): Boolean = phone.now() - gotOnAt > millis

    private val waitsForPin: Boolean get() = !hadOptions && pressed == BUILD && times >= TAPS

    private fun hint(): Hint = when {
        waitsForPin -> Hint.PIN
        !isUpToUser -> Hint.WORKING
        hadOptions -> Hint.CODE
        else -> Hint.BUILD_NUMBER
    }

    /** Does the one thing that this page is for, if it is time for that. */
    private suspend fun goOn(page: DebugPage): End? {
        val since = phone.now() - pressedAt
        val code = page.code
        val pairingPort = page.pairingPort
        val switch = page.mainSwitch
        when {
            code != null && pairingPort != null -> {
                if (phone.pair(pairingPort, code)) return End(null)
                if (++refusals == MOST_CODES) return End(Trouble(null, Why.NOT_PAIRED, last))
                phone.goBack()
                press("another code") {}
            }

            page.allowNetwork != null -> if (since > ANSWERS_AFTER) {
                val always = page.alwaysAllow?.takeUnless { it.checked }
                // Not like a finger: this question does not want anything above it then, not even the app's own note.
                press("network") { (always ?: page.allowNetwork)?.press?.now(asFinger = false) }
            }

            page.allowOptions != null -> if (since > ANSWERS_AFTER) press("warning", page.allowOptions)

            // The phone says that the code was wrong.
            page.hasQuestion && refusals > 0 -> if (since > GOES_ON_WITHIN) {
                phone.goBack()
                press("another code") {}
            }

            page.pairLine?.enabled == true -> if (since > GOES_ON_WITHIN) press("pair", page.pairLine)

            // It is on, but has not started yet.
            page.pairLine != null && (switch == null || switch.checked || !switch.isSwitch) -> Unit

            switch?.checked == false || page.wirelessLine != null -> {
                val next = switch ?: page.wirelessLine!!
                if (!next.enabled) return if (standsStill(GREYS_OUT_WITHIN)) End(Trouble(null, Why.GREYED_OUT, last)) else null
                // It does not tell whether it is on. If it was, the line for pairing would be there by now.
                val isOnlyBar = next == switch && !next.isSwitch
                if (isOnlyBar && (pressed == SWITCH || isUpToUser || !standsStill(SHOWS_WITHIN))) return null
                if (since > GOES_ON_WITHIN) press(if (next == switch) SWITCH else "wireless", next)
            }

            !hadOptions && page.buildLine != null -> {
                // After the last one, the phone wants to see the PIN.
                val isEnough = pressed == BUILD && times % TAPS == 0
                if (since > if (isEnough) PIN_WITHIN else TAPS_EVERY) press(BUILD, page.buildLine)
            }

            !hadOptions && page.softwareLine != null -> if (since > GOES_ON_WITHIN) press("software", page.softwareLine)

            // The page is not to move under the user's finger.
            !isUpToUser && since > SCROLLS_EVERY -> {
                val list = page.list(goesDown)
                if (list == null) goesDown = !goesDown else press(LIST) { list.hands.scroll(goesDown) }
            }
        }
        return null
    }

    private suspend fun say(hint: Hint) {
        if (hint != said) phone.say(hint)
        said = hint
    }

    private fun press(name: String, piece: Piece?) = press(name) {
        when {
            piece == null -> Unit
            // Most take what a screen reader does. When that does not get through, a finger may.
            times % 3 == 0 -> piece.press.now(asFinger = true)
            piece.isSwitch || piece.clickable -> piece.press.now(asFinger = false)
            else -> piece.hands.pressRow()
        }
    }

    private fun press(name: String, how: () -> Unit) {
        times = if (name == pressed) times + 1 else 1
        pressed = name
        pressedAt = phone.now()
        how()
    }

    private companion object {
        const val BUILD = "build number"
        const val LIST = "list"
        const val SWITCH = "switch"

        /** So many on the build number bring the developer options. */
        const val TAPS = 7
        const val MOST_CODES = 3

        const val LOOK_AGAIN_AFTER = 250L
        const val TAPS_EVERY = 200L
        const val ANSWERS_AFTER = 700L
        const val SCROLLS_EVERY = 1_000L

        /** A press that has done nothing by then did not get through. */
        const val GOES_ON_WITHIN = 2_500L
        const val PIN_WITHIN = 30_000L

        /** By then everything that belongs to wireless debugging is on its page. */
        const val SHOWS_WITHIN = 3_000L

        /** A switch can also be greyed out for a moment, while it is at work. */
        const val GREYS_OUT_WITHIN = 5_000L

        /** The app has not got on for so long that the user had better help. */
        const val USER_HELPS_AFTER = 15_000L

        /** The user has gone somewhere else. */
        const val PAGE_PATIENCE = 45_000L
        const val PATIENCE = 4 * 60_000L
    }
}
