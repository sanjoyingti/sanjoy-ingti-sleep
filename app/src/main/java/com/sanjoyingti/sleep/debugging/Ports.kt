package com.sanjoyingti.sleep.debugging

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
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

    private const val SHARE = 500
    private const val ANSWERS_WITHIN = 200
    private const val KNOCKS_AGAIN_AFTER = 300L

    /** A few at a time, so the rest of the phone hardly notices. */
    private val knockers = Dispatchers.IO.limitedParallelism(4)

    /**
     * @param patience it may take a while to come up, or have to be allowed by the user.
     * @return the port, or null when wireless debugging did not show up.
     * @throws Rejected when it is there but does not know this app.
     */
    suspend fun find(identity: Identity, patience: Long): Int? = withTimeoutOrNull(patience) {
        open().firstOrNull { isDebugging(it, identity) }
    }

    /** Every port at which something waits, over and over, because wireless debugging may still be on its way. */
    private fun open(): Flow<Int> = channelFlow {
        while (true) {
            ALL.chunked(SHARE).map { ports ->
                launch(knockers) {
                    for (port in ports) {
                        ensureActive()
                        if (isOpen(port)) send(port)
                    }
                }
            }.joinAll()
            delay(KNOCKS_AGAIN_AFTER)
        }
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
