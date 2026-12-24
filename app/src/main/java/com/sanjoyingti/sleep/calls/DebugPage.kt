package com.sanjoyingti.sleep.calls

import android.annotation.SuppressLint
import android.content.Context

/**
 * What the things on the phone's pages for debugging are called. Each has the name in the language of the
 * phone, if the app could find it out, and the English one.
 */
class DebugWords(
    val software: List<String> = listOf("Software information"),
    val build: List<String> = listOf("Build number"),
    val warning: List<String> = listOf("Allow development settings?", "Allow development settings"),
    val wireless: List<String> = listOf("Wireless debugging", "Wi-Fi debugging"),
    val pairWithCode: List<String> = listOf("Pair device with pairing code"),
    val network: List<String> = listOf("Allow wireless debugging on this network?"),
)

/**
 * One of the phone's pages on the way to wireless debugging: about the phone, the developer options, or
 * wireless debugging itself, with whatever question is open above it.
 *
 * @param pieces everything on the screen that belongs to it, the topmost window first.
 * @param isCovered something else has the screen, such as the question for the PIN, or one that the app does not know.
 */
class DebugPage(private val pieces: List<Piece>, private val words: DebugWords, isCovered: Boolean = false) {

    private fun Piece.isOneOf(names: List<String>) = names.any(::says)

    /** The window with a question, if there is one. */
    private val question: Int? = pieces.filter { it.id in BUTTONS }.minOfOrNull { it.window }

    /** What is not behind a question. The rest is not to be pressed, just as nobody could with a finger. */
    private val front: List<Piece> = if (isCovered) emptyList() else pieces.filter { question == null || it.window <= question }

    /** A line that can be pressed and says this. The title of a page says it too, but cannot be pressed. */
    private fun line(names: List<String>): Piece? = front.firstOrNull { it.row >= 0 && it.isOneOf(names) }

    // Wireless debugging

    /** The six digits that the phone shows for pairing. */
    val code: String?
        get() = codePiece?.let(::digits)

    private val codePiece: Piece?
        get() = pieces.firstOrNull { CODE.matches(digits(it)) && portIn(it.window) != null }

    private fun digits(piece: Piece): String = piece.text.orEmpty().filterNot(Char::isWhitespace)

    /** Where the phone waits for whoever knows the code. */
    val pairingPort: Int?
        get() = codePiece?.let { portIn(it.window) }

    /** Where wireless debugging itself waits. */
    val port: Int?
        get() = pieces.map { it.window }.distinct().filter { it != codePiece?.window }.firstNotNullOfOrNull(::portIn)

    private fun portIn(window: Int): Int? = pieces.filter { it.window == window }
        .firstNotNullOfOrNull { ADDRESS.find(it.text.orEmpty())?.groupValues?.get(1)?.toInt() }

    /** It is only there while wireless debugging is on, and greyed out until that has started. */
    val pairLine: Piece? get() = line(words.pairWithCode)

    /** The page about wireless debugging is open, not just the line that leads there. */
    val isWireless: Boolean
        get() = line(words.wireless) == null && front.any { it.isOneOf(words.wireless) || it.isLabelled(words.wireless) }

    private fun Piece.isLabelled(names: List<String>) = names.any { it.equals(label?.trim(), ignoreCase = true) }

    /**
     * The one that switches wireless debugging on, at the top of its page. In case a phone only shows the bar around it,
     * that will do, but it does not tell whether it is on.
     */
    val mainSwitch: Piece?
        get() = if (!isWireless) null else front.filter { it.isSwitch }.minByOrNull { it.top }
            ?: front.firstOrNull { it.clickable && it.id.orEmpty().contains("switch") }

    // The way there

    val wirelessLine: Piece? get() = line(words.wireless)

    val softwareLine: Piece? get() = line(words.software)

    val buildLine: Piece? get() = line(words.build)

    /** The longest list on the page, if it goes on. */
    fun list(down: Boolean): Piece? =
        front.filter { if (down) it.goesDown else it.goesUp }.maxByOrNull { it.bottom - it.top }

    // Questions

    val hasQuestion: Boolean get() = question != null

    /** The button that agrees to use wireless debugging on this Wi-Fi network. */
    val allowNetwork: Piece?
        get() = pieces.firstOrNull { it.id == SimPage.YES_BUTTON && it.enabled && isAboutNetwork(it.window) }

    /** "Always allow on this network", so the phone does not ask again. */
    val alwaysAllow: Piece?
        get() = pieces.firstOrNull { it.isSwitch && isAboutNetwork(it.window) }

    /** Only this question has a box to tick for always. */
    private fun isAboutNetwork(window: Int) = pieces.filter { it.window == window }.let { question ->
        question.any { it.id == SimPage.YES_BUTTON } &&
            question.any { it.isSwitch && it.id?.endsWith(ALWAYS) == true || it.isOneOf(words.network) }
    }

    /** The button that agrees to have developer options. */
    val allowOptions: Piece?
        get() = pieces.firstOrNull { it.isOneOf(words.warning) }?.window
            ?.let { window -> pieces.firstOrNull { it.window == window && it.id == SimPage.YES_BUTTON && it.enabled } }

    /** What tells one state of the page from another. */
    fun look(): List<Any?> = listOf(
        code, isWireless, mainSwitch?.checked, mainSwitch?.enabled, pairLine?.top, pairLine?.enabled, wirelessLine?.top,
        softwareLine?.top, buildLine?.top, allowNetwork?.top, alwaysAllow?.checked, allowOptions?.top, hasQuestion,
    )

    /** There is something on the page that the app is looking for. */
    val isKnown: Boolean get() = look().dropLast(1).any { it != null && it != false }

    /** The page in words, to find out why it was not understood. */
    fun describe(): String = pieces.inWords()

    private companion object {
        val CODE = Regex("""\d{6}""")

        /** An address with a port, of either kind: 192.168.1.5:37123 or [fe80::1]:37123. */
        val ADDRESS = Regex("""(?:\d+\.\d+\.\d+\.\d+|]):(\d{2,5})\b""")

        const val ALWAYS = ":id/alwaysUse"

        /** What Android calls the buttons of a question. */
        val BUTTONS = setOf(SimPage.YES_BUTTON, "android:id/button2", "android:id/button3")
    }
}

/** Asks the phone's settings what they call these things. */
@SuppressLint("DiscouragedApi") // They are in another app, so there is no other way.
fun debugWords(context: Context): DebugWords {
    fun namedBy(app: String, vararg names: String): List<String> {
        val texts = runCatching { context.packageManager.getResourcesForApplication(app) }.getOrNull() ?: return emptyList()
        return names.mapNotNull { name ->
            runCatching { texts.getString(texts.getIdentifier(name, "string", app)) }.getOrNull()?.takeIf(String::isNotBlank)
        }
    }

    fun named(vararg names: String) = namedBy("com.android.settings", *names)

    val english = DebugWords()
    return DebugWords(
        software = named("software_information", "sec_software_information_title") + english.software,
        build = named("build_number") + english.build,
        warning = named("dev_settings_warning_title") + english.warning,
        wireless = named("enable_adb_wireless", "adb_wireless_settings") + english.wireless,
        pairWithCode = named("adb_pair_method_code_title") + english.pairWithCode,
        network = namedBy("com.android.systemui", "wifi_debugging_title") + english.network,
    )
}
