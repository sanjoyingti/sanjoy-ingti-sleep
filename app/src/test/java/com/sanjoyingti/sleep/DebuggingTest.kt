package com.sanjoyingti.sleep

import com.sanjoyingti.sleep.debugging.Hkdf
import com.sanjoyingti.sleep.debugging.Identity
import com.sanjoyingti.sleep.debugging.Rejected
import com.sanjoyingti.sleep.debugging.SecureLine
import com.sanjoyingti.sleep.debugging.Spake2
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.math.BigInteger
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import java.util.concurrent.CompletableFuture
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

class DebuggingTest {

    private val identity = Identity.create()

    private val certificate =
        CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(identity.certificate)) as X509Certificate

    private fun spake(isClient: Boolean, code: String): Spake2 {
        val names = listOf("client".toByteArray(), "server".toByteArray())
        return Spake2(isClient, names[if (isClient) 0 else 1], names[if (isClient) 1 else 0], code.toByteArray())
    }

    // The code

    @Test
    fun `both sides get the same key when both know the code`() {
        repeat(5) {
            val client = spake(isClient = true, "123456")
            val server = spake(isClient = false, "123456")
            assertArrayEquals(client.key(server.message), server.key(client.message))
        }
    }

    @Test
    fun `with another code the keys differ`() {
        val client = spake(isClient = true, "123456")
        val server = spake(isClient = false, "123457")
        assertFalse(client.key(server.message).contentEquals(server.key(client.message)))
    }

    @Test
    fun `what is no point of the curve is refused`() {
        assertThrows(IllegalArgumentException::class.java) { spake(isClient = true, "1").key(ByteArray(32) { 2 }) }
    }

    @Test
    fun `keys are made the way the standard says`() {
        // Test case 3 of RFC 5869.
        val key = Hkdf.key(ByteArray(22) { 0x0b }, ByteArray(0), 42)
        assertEquals(
            "8da4e775a563c18f715f802a063c5a31b8a11f5c5ee1879ec3454e5f3c738d2d9d201395faa4b61a96c8",
            key.joinToString("") { "%02x".format(it) },
        )
    }

    // The app's own key

    @Test
    fun `the certificate shows the app's key`() {
        certificate.verify(certificate.publicKey)
        certificate.checkValidity()
    }

    @Test
    fun `Android's form of the key holds the same numbers`() {
        val key = certificate.publicKey as RSAPublicKey
        val (packed, name) = identity.publicLine.split(' ')
        val bytes = ByteBuffer.wrap(Base64.getDecoder().decode(packed)).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(524, bytes.remaining())
        assertEquals(64, bytes.int)
        // n0inv times the lowest word of the modulus is -1.
        assertEquals(-1, bytes.int * key.modulus.toInt())
        assertArrayEquals(key.modulus.toByteArray().takeLast(256).reversed().toByteArray(), ByteArray(256).also(bytes::get))
        bytes.position(524 - 4)
        assertEquals(65537, bytes.int)
        assertTrue(name.isNotEmpty() && ' ' !in name)
    }

    @Test
    fun `Google's own tool writes the same key in the same way`() {
        // Made with "adb keygen". Its other half is thrown away.
        val modulus = BigInteger(
            "B7F24246874F84C4AAD5A202E82692FEA473B868DDAC13C19F916590CF1D5DCB211362AD0A2AC96179A19BEA101BDFE57FB4BEA558392D" +
                "3DE5DD89C4A55C5239A521C632C177ED7120940FF324318FF6BB7282AA8E6652EE1ECD883CE051392DCEF9062384810A1A9AE5AB75327C" +
                "0D5917A7894F39AD2617B89679A5FC63BAA51CF69287E123B9E48700097DBB427B3D6947EF72D005CFD38C6269DF1993BE2CB412A44311" +
                "514F93AEAD9DD5DBF83A85C982F161063F8221C316547935118454EC813B0B96EF05397C6934929F4063F15D5DCC487A9E3F0B4CAE6DE5" +
                "E9DA68E03AB20F9A216582B3DA90D705976AB14CC1B84CFA62A474604A5FD85A1339BE51",
            16,
        )
        val line =
            "QAAAAE+175BRvjkTWthfSmB0pGL6TLjBTLFqlwXXkNqzgmUhmg+yOuBo2unlba5MCz+eekjMXV3xY0CfkjRpfDkF75YLO4HsVIQRNXlUFsMhgj" +
                "8GYfGCyYU6+NvVna2uk09REUOkErQsvpMZ32lijNPPBdBy70dpPXtCu30JAIfkuSPhh5L2HKW6Y/yleZa4FyatOU+JpxdZDXwydavlmhoKgYQj" +
                "BvnOLTlR4DyIzR7uUmaOqoJyu/aPMSTzD5Qgce13wTLGIaU5UlylxInd5T0tOVilvrR/5d8bEOqboXlhySoKrWITIctdHc+QZZGfwROs3Wi4c6" +
                "T+kiboAqLVqsSET4dGQvK3aLSRgP7zO12hhUYxo9enb99eMfW0ZHptTAV39Xr8tb7qgPqvet1Y/M8e/ScuRELioBu2zoafGd6Sazh6ZIiZNcDZ" +
                "eURPvpowehMNnOJkaZXY6Ufvd3DBJg8L8U0eWhr843DpYhOKSfxKRCdL4NCLfdTUDDyzBDnS3hbZDQwymn4DvTiMBCHB5i6XAXUkEqGer0D2Ip" +
                "dr9M/5dCqCux/VYsvihZB1IFZKJN5JVFrzBe4geyvdrfmWWDP4yi/c/AsfMFOoqREH/oAcbzxvdIhU2JbkbSsF3nVqX6m7fbp1Ak4u9wI7D8Za" +
                "aMHhXZV0GWT4YNCKmaBtrUdDvcj5RHySUwEAAQA="
        val key = KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(modulus, 65537.toBigInteger()))
        assertEquals(line, Identity.packed(key as RSAPublicKey))
    }

    @Test
    fun `the key is kept`() {
        val file = File.createTempFile("identity", null).apply { delete() }
        val first = Identity.from(file).publicLine
        assertEquals(first, Identity.from(file).publicLine)
        file.writeText("broken")
        assertFalse(first == Identity.from(file).publicLine)
        file.delete()
    }

    // The encrypted line, with Java's own TLS at the other end

    private object Anyone : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, type: String) = Unit
        override fun checkServerTrusted(chain: Array<X509Certificate>, type: String) = Unit
        override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
    }

    private fun server(asksForKey: Boolean = true): SSLServerSocket {
        val keys = KeyStore.getInstance("PKCS12").apply {
            load(null)
            setKeyEntry("key", identity.privateKey, CharArray(0), arrayOf(certificate))
        }
        val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keys, CharArray(0)) }
        val context = SSLContext.getInstance("TLSv1.3").apply { init(managers.keyManagers, arrayOf(Anyone), null) }
        return (context.serverSocketFactory.createServerSocket(0) as SSLServerSocket).apply { needClientAuth = asksForKey }
    }

    private fun <T> talk(server: SSLServerSocket, they: (SSLSocket) -> T, we: (SecureLine) -> Unit): T = server.use {
        val theirs = CompletableFuture.supplyAsync { (server.accept() as SSLSocket).use(they) }
        Socket("127.0.0.1", server.localPort).use { socket ->
            socket.soTimeout = 10_000
            val line = SecureLine(socket.getInputStream(), socket.getOutputStream(), identity)
            line.shakeHands()
            we(line)
        }
        theirs.get()
    }

    private fun SecureLine.readAll(size: Int): ByteArray {
        var all = ByteArray(0)
        while (all.size < size) all += read()!!
        return all
    }

    @Test
    fun `the other side sees the app's key and both can talk`() {
        val long = ByteArray(100_000) { it.toByte() }
        val key = talk(
            server(),
            they = { socket ->
                val hello = socket.inputStream.readNBytes(5)
                socket.outputStream.write(hello + long)
                assertArrayEquals(long, socket.inputStream.readNBytes(long.size))
                socket.session.peerCertificates.single().publicKey
            },
            we = { line ->
                line.write("hello".toByteArray())
                val answer = line.readAll(5 + long.size)
                assertEquals("hello", String(answer.copyOf(5)))
                assertArrayEquals(long, answer.copyOfRange(5, answer.size))
                line.write(long)
                assertNull(line.read())
            },
        )
        assertEquals(certificate.publicKey, key)
    }

    @Test
    fun `it also talks to someone who does not ask for a key`() {
        val heard = talk(server(asksForKey = false), { String(it.inputStream.readNBytes(2)) }) { it.write("ok".toByteArray()) }
        assertEquals("ok", heard)
    }

    @Test
    fun `a no from the other side is told apart from a broken line`() {
        val keys = SSLContext.getInstance("TLSv1.3")
        val stranger = object : X509TrustManager by Anyone {
            override fun checkClientTrusted(chain: Array<X509Certificate>, type: String) =
                throw java.security.cert.CertificateException("Unknown")
        }
        val own = KeyStore.getInstance("PKCS12").apply {
            load(null)
            setKeyEntry("key", identity.privateKey, CharArray(0), arrayOf(certificate))
        }
        val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(own, CharArray(0)) }
        keys.init(managers.keyManagers, arrayOf(stranger), null)
        (keys.serverSocketFactory.createServerSocket(0) as SSLServerSocket).use { server ->
            server.needClientAuth = true
            CompletableFuture.runAsync {
                val socket = server.accept() as SSLSocket
                runCatching { socket.startHandshake() }
                // Read what has come in already. Otherwise the connection is reset, and the answer is lost.
                Thread.sleep(300)
            }
            Socket("127.0.0.1", server.localPort).use { socket ->
                val line = SecureLine(socket.getInputStream(), socket.getOutputStream(), identity)
                line.shakeHands()
                assertThrows(Rejected::class.java) { line.read() }
            }
        }
    }
}
