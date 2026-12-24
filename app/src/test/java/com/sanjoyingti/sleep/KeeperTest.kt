package com.sanjoyingti.sleep

import com.sanjoyingti.sleep.calls.CallPoints
import com.sanjoyingti.sleep.calls.CallPoints.command
import com.sanjoyingti.sleep.calls.Point
import com.sanjoyingti.sleep.keeper.Keeper
import com.sanjoyingti.sleep.keeper.Talk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CompletableFuture

class KeeperTest {

    private fun talk(ofApp: String, ofKeeper: String, question: List<String>): String = ServerSocket(0).use { door ->
        val keeper = CompletableFuture.supplyAsync {
            door.accept().use { visitor ->
                visitor.soTimeout = 3_000
                val talk = Talk(visitor, ofKeeper.toByteArray(), isKeeper = true)
                talk.send(Talk.unpack(talk.receive()).joinToString("|").toByteArray())
            }
        }
        Socket("127.0.0.1", door.localPort).use { socket ->
            socket.soTimeout = 3_000
            val talk = Talk(socket, ofApp.toByteArray(), isKeeper = false)
            talk.send(Talk.pack(question))
            String(talk.receive())
        }.also { keeper.get() }
    }

    @Test
    fun `question and answer get through as they are`() {
        val question = listOf("content", "--where", "name='Büro, 1=1'", "", "a\nb")
        assertEquals(question.joinToString("|"), talk("secret", "secret", question))
    }

    @Test
    fun `whoever does not know the secret gets no answer`() {
        assertThrows(IOException::class.java) { talk("guess", "secret", listOf("alive")) }
    }

    @Test
    fun `it runs everything the app needs for calls`() {
        val points = listOf(
            Point(1, "Jio 4G", "jionet", "default,supl", 0, 0),
            Point(2, "Jio IMS", "ims", "ims", 0, 0),
        )
        val closing = CallPoints.toClose(points, "405857").map { it.command() }
        val own = CallPoints.toClose(points.take(1), "405857").map { it.command() }
        val last = CallPoints.toOpenLater(points.map { it.copy(apn = "ims.sleep-off") }, points)
        val looking = listOf(CallPoints.ofSim(1), CallPoints.ofNetwork("405857"), CallPoints.changed(points), CallPoints.dropNamed("Quiet"))
        val stronger = listOf(
            listOf("cmd", "phone", "ims", "set-ims-service", "-s", "0", "-c", "-f", "0,1", "none"),
            listOf("logcat", "-b", "radio", "-d", "-t", "3000"),
        )
        (closing + own + last + looking + stronger).forEach { assertTrue("$it", Keeper.isAllowed(it)) }
    }

    @Test
    fun `it notices when the app is gone, or was installed anew`() {
        val app = "com.sanjoyingti.sleep"
        fun knows(list: String) = Keeper.knows(list, app, "10216")
        assertTrue(knows("package:$app uid:10216\n"))
        assertTrue(knows("package:$app.debug uid:10300\npackage:$app uid:10216,1010216"))
        assertTrue("a phone that does not tell the number", knows("package:$app"))
        assertFalse(knows(""))
        assertFalse(knows("package:$app.debug uid:10216"))
        assertFalse("installed anew", knows("package:$app uid:10219"))
    }

    @Test
    fun `it runs nothing else`() {
        listOf(
            listOf("sh", "-c", "id"),
            listOf("content"),
            // The tool goes by the last address.
            listOf("content", "update", "--uri", "content://telephony/carriers", "--uri", "content://settings/secure", "--bind", "a:s:b"),
            listOf("content", "query", "--uri", "content://sms"),
            listOf("content", "query", "--uri", "content://telephony/carriers2"),
            listOf("content", "query", "--uri", "content://telephony/siminfo"),
            listOf("content", "call", "--uri", "content://telephony/carriers"),
            listOf("cmd", "phone", "restart-modem"),
            listOf("logcat"),
            listOf("pm", "path", "a"),
            emptyList(),
        ).forEach { assertFalse("$it", Keeper.isAllowed(it)) }
    }
}
