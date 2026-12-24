package com.sanjoyingti.sleep.keeper

import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * A small program next to the app. The phone's debugging starts it, so it has the rights of that, and it goes on
 * when debugging over Wi-Fi is switched off again. That lets the app cut calls and bring them back without Wi-Fi,
 * until the phone restarts or USB debugging is switched off.
 *
 * It does nothing but wait for the app, and it only runs the few tools that the app needs for calls.
 */
object Keeper {

    /** The first words of what it does, apart from [ALIVE], [LAST], [RENEW] and [END]. */
    private val ALLOWED = listOf(
        listOf("content", "query", "--uri", POINTS),
        listOf("content", "insert", "--uri", POINTS),
        listOf("content", "update", "--uri", POINTS),
        listOf("content", "delete", "--uri", POINTS),
        listOf("cmd", "phone", "ims"),
        listOf("logcat", "-b", "radio", "-d"),
    )

    private const val POINTS = "content://telephony/carriers"

    const val ALIVE = "alive"

    /** What to do when the app is uninstalled comes after this word: commands, with a tab between their words. */
    const val LAST = "last"

    /** Hands over to the program of a newer version of the app. The number of that comes after this word. */
    const val RENEW = "renew"
    const val END = "end"

    const val SECRET = "SLEEP_SECRET"
    const val PORT = "SLEEP_PORT"
    const val APP = "SLEEP_APP"

    /** The number that Android has given to the app. It gets another one when it is installed anew. */
    const val USER = "SLEEP_USER"
    const val VERSION = "SLEEP_VERSION"

    /** How it shows up in the phone's list of processes. */
    const val NAME = "sanjoy_ingti_sleep_keeper"

    private const val PATIENCE = 5_000
    private const val TOOL_PATIENCE = 20L
    private const val LOOKS_EVERY = 60_000L

    /** What the phone puts before the place of an app's file. */
    private const val FILE = "package:"

    @Volatile
    private var last = emptyList<List<String>>()

    @JvmStatic
    fun main(args: Array<String>) {
        val secret = System.getenv(SECRET)?.toByteArray() ?: exitProcess(2)
        val port = System.getenv(PORT)?.toIntOrNull() ?: exitProcess(2)
        val door = open(port) ?: exitProcess(3)
        leaveWithApp()
        val hands = Executors.newCachedThreadPool()
        while (true) {
            val visitor = door.accept()
            hands.execute {
                // Whoever does not know the secret, or says nothing, is not worth a word.
                runCatching { visitor.use { serve(it, secret, door) } }
            }
        }
    }

    /** The one before it may need a moment to make room. */
    private fun open(port: Int): ServerSocket? {
        repeat(20) {
            try {
                return ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(InetAddress.getByName(Talk.PHONE_ITSELF), port))
                }
            } catch (_: IOException) {
                Thread.sleep(250)
            }
        }
        return null
    }

    /** When the app is gone, nobody needs this any more. */
    private fun leaveWithApp() {
        val app = System.getenv(APP) ?: return
        val file = File(System.getenv("CLASSPATH").orEmpty())
        // An update takes the file away as well, but then the phone still knows the app by the same number.
        fun isThere() = file.exists() || knows(run(listOf("pm", "list", "packages", "-U", app)), app, System.getenv(USER).orEmpty())
        Thread {
            while (isThere() || isThere()) Thread.sleep(LOOKS_EVERY)
            last.forEach { runCatching { run(it) } }
            exitProcess(0)
        }.apply { isDaemon = true }.start()
    }

    /**
     * @param list what the phone says about its apps, such as "package:com.example uid:10216".
     * @return false when the app is gone, or another one with the same name is there.
     */
    fun knows(list: String, app: String, user: String): Boolean {
        val line = list.lineSequence().map { it.trim() }.firstOrNull { it == "package:$app" || it.startsWith("package:$app ") }
            ?: return false
        val numbers = line.substringAfter("uid:", missingDelimiterValue = "").split(',')
        return user in numbers || numbers.all { it.isEmpty() }
    }

    private fun serve(visitor: Socket, secret: ByteArray, door: ServerSocket) {
        visitor.soTimeout = PATIENCE
        val talk = Talk(visitor, secret, isKeeper = true)
        val words = Talk.unpack(talk.receive())
        when (words.firstOrNull()) {
            ALIVE -> talk.send(System.getenv(VERSION).orEmpty().toByteArray())
            END -> {
                talk.send(ByteArray(0))
                exitProcess(0)
            }
            RENEW -> {
                door.close()
                renew(version = words[1])
                talk.send(ByteArray(0))
                exitProcess(0)
            }
            LAST -> {
                last = words.drop(1).map { it.split('\t') }.onEach(::check)
                talk.send(ByteArray(0))
            }
            else -> {
                check(words)
                talk.send(run(words).toByteArray())
            }
        }
    }

    private fun check(words: List<String>) {
        if (!isAllowed(words)) throw SecurityException("Not one of its tasks: $words")
    }

    fun isAllowed(words: List<String>): Boolean = ALLOWED.any { start ->
        words.size >= start.size && start.indices.all { if (start[it] == POINTS) isPoint(words[it]) else words[it] == start[it] } &&
            // The tool would go by the last address it is given.
            words.drop(start.size).none { it == "--uri" }
    }

    /** The entries are below the address of the list. */
    private fun isPoint(address: String) = address == POINTS || address.startsWith("$POINTS/")

    private fun run(words: List<String>): String {
        val tool = ProcessBuilder(words).redirectErrorStream(true).start()
        tool.outputStream.close()
        val end = Thread {
            if (!tool.waitFor(TOOL_PATIENCE, TimeUnit.SECONDS)) tool.destroyForcibly()
        }.apply { isDaemon = true }
        end.start()
        return tool.inputStream.bufferedReader().readText()
    }

    /** Only the phone says where the app's file is, so nobody can have anything else started with these rights. */
    private fun renew(version: String) {
        val file = run(listOf("pm", "path", System.getenv(APP).orEmpty())).lines().firstOrNull { it.startsWith(FILE) } ?: return
        ProcessBuilder("sh", "-c", startCommand(NAME)).apply {
            environment()["CLASSPATH"] = file.removePrefix(FILE).trim()
            environment()[VERSION] = version
        }.start().waitFor(5, TimeUnit.SECONDS)
    }

    /**
     * Lets go of whoever starts it, so it does not end together with that. Everything else is in the environment.
     *
     * The phone's debugging gives each command a terminal, and hangs up as soon as the command is through. That ends
     * whatever still belongs to the terminal by then, unless it does not listen to that.
     */
    fun startCommand(name: String): String = "trap '' HUP; " +
        "(setsid app_process /system/bin --nice-name=$name ${Keeper::class.java.name} </dev/null >/dev/null 2>&1 &)"
}
