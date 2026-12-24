package com.sanjoyingti.sleep.debugging

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The phone itself. Nothing here ever talks to anyone else. */
internal const val THIS_PHONE = "127.0.0.1"

/**
 * Makes the phone's wireless debugging know this app. For that, the phone shows a code of six digits and waits
 * at a port of its own for whoever knows it.
 */
class Pairing(private val identity: Identity) {

    /** @throws IOException when it did not work, for example because the code was wrong. */
    fun pair(port: Int, code: String) {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(THIS_PHONE, port), PATIENCE)
            socket.soTimeout = PATIENCE
            val line = SecureLine(socket.getInputStream(), socket.getOutputStream(), identity)
            line.shakeHands()
            // The code only counts for this one connection.
            val password = code.toByteArray() + line.export("adb-label\u0000", 64)
            talk(line, Spake2(isClient = true, CLIENT, SERVER, password))
        }
    }

    private fun talk(line: SecureLine, spake: Spake2) {
        val inbox = Inbox(line)
        line.write(packet(CODE, spake.message))
        val key = Hkdf.key(spake.key(inbox.next(CODE)), INFO, 16)

        val own = bytes(OWN_KEY) + identity.publicLine.toByteArray()
        line.write(packet(WHO, cipher(Cipher.ENCRYPT_MODE, key).doFinal(own.copyOf(INTRODUCTION))))
        // Only a phone that shows the same code can answer so that it can be read.
        cipher(Cipher.DECRYPT_MODE, key).doFinal(inbox.next(WHO))
    }

    private fun packet(type: Int, content: ByteArray) = bytes(1, type) + content.withLength(4)

    /** There is only one message in each direction, so each has the number 0. */
    private fun cipher(mode: Int, key: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, ByteArray(12)))
    }

    private class Inbox(private val line: SecureLine) {
        private var waiting = ByteArray(0)

        fun next(type: Int): ByteArray {
            val header = take(6)
            if (header[1].toInt() != type) throw IOException("Expected ${type}, not ${header[1]}")
            val size = ByteBuffer.wrap(header, 2, 4).int
            if (size !in 1..2 * INTRODUCTION) throw IOException("A packet of $size bytes")
            return take(size)
        }

        private fun take(size: Int): ByteArray {
            val all = ByteArrayOutputStream().apply { write(waiting) }
            while (all.size() < size) all.write(line.read() ?: throw Rejected("The phone has hung up"))
            val bytes = all.toByteArray()
            waiting = bytes.copyOfRange(size, bytes.size)
            return bytes.copyOf(size)
        }
    }

    companion object {
        val CLIENT = "adb pair client\u0000".toByteArray()
        val SERVER = "adb pair server\u0000".toByteArray()
        val INFO = "adb pairing_auth aes-128-gcm key".toByteArray()

        /** What the packets are about. */
        const val CODE = 0
        const val WHO = 1

        /** The first byte of an introduction: a key follows. */
        const val OWN_KEY = 0

        /** An introduction always has this size. */
        const val INTRODUCTION = 8192

        private const val PATIENCE = 10_000
    }
}
