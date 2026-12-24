package com.sanjoyingti.sleep.debugging

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Finds out where the phone's wireless debugging waits. It picks another port each time and does not tell apps
 * which one, so this knocks at all that are possible.
 */
object Ports {

    /** Where Linux puts whatever does not ask for a certain port. */
    private val ALL = 30_000..60_999

    private const val SHARE = 1_000
    private const val ANSWERS_WITHIN = 200

    /**
     * @param patience it may take a while to come up, or have to be allowed by the user.
     * @return the port, or null when wireless debugging did not show up.
     * @throws Rejected when it is there but does not know this app.
     */
    suspend fun find(identity: Identity, patience: Long): Int? = withTimeoutOrNull(patience) {
        var port = open().firstOrNull { isDebugging(it, identity) }
        while (port == null) {
            delay(500)
            port = open().firstOrNull { isDebugging(it, identity) }
        }
        port
    }

    private suspend fun open(): List<Int> = coroutineScope {
        ALL.chunked(SHARE).map { ports -> async(Dispatchers.IO) { ports.filter(::isOpen) } }.awaitAll().flatten()
    }

    private fun isOpen(port: Int): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(THIS_PHONE, port), ANSWERS_WITHIN) }
        true
    } catch (_: IOException) {
        false
    }

    private fun isDebugging(port: Int, identity: Identity): Boolean = try {
        DebuggingLine.open(port, identity).close()
        true
    } catch (rejected: Rejected) {
        throw rejected
    } catch (_: IOException) {
        false
    }
}
