package com.sanjoyingti.sleep.keeper

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

/** The app's way to ask its [Keeper]. */
class KeeperLine(private val port: Int, private val secret: String) {

    /**
     * @return what the keeper answers.
     * @throws IOException when it is not there.
     */
    fun ask(words: List<String>, patience: Int = 30_000): String = Socket().use { socket ->
        socket.connect(InetSocketAddress(Talk.PHONE_ITSELF, port), CONNECTS_WITHIN)
        socket.soTimeout = patience
        val talk = Talk(socket, secret.toByteArray(), isKeeper = false)
        talk.send(Talk.pack(words))
        String(talk.receive())
    }

    /** The version of the app that the keeper comes from, or null when it is not there. */
    fun version(): String? = try {
        ask(listOf(Keeper.ALIVE), patience = 3_000)
    } catch (_: IOException) {
        null
    }

    private companion object {
        const val CONNECTS_WITHIN = 2_000
    }
}
