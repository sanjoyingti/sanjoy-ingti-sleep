package com.sanjoyingti.sleep.keeper

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * One question of the app and the answer of the [Keeper], over a connection that stays inside the phone.
 *
 * Other apps can reach the keeper as well, or pretend to be it. So each message comes with a proof that whoever
 * sent it knows the secret, and that it was made for this conversation.
 */
internal class Talk(socket: Socket, private val secret: ByteArray, private val isKeeper: Boolean) {

    private val input = DataInputStream(socket.getInputStream())
    private val output = DataOutputStream(socket.getOutputStream())

    /** Something random from each side makes this conversation different from all others. */
    private val both: ByteArray

    init {
        val own = ByteArray(16).also(SecureRandom()::nextBytes)
        output.write(own)
        output.flush()
        val theirs = ByteArray(16).also(input::readFully)
        both = if (isKeeper) own + theirs else theirs + own
    }

    fun send(message: ByteArray) {
        output.writeInt(message.size)
        output.write(message)
        output.write(proof(isKeeper, message))
        output.flush()
    }

    /** @throws IOException when it does not come from the other side. */
    fun receive(): ByteArray {
        val size = input.readInt()
        if (size !in 0..MOST) throw IOException("A message of $size bytes")
        val message = ByteArray(size).also(input::readFully)
        val proof = ByteArray(32).also(input::readFully)
        if (!MessageDigest.isEqual(proof, proof(!isKeeper, message))) throw IOException("Someone else has answered")
        return message
    }

    private fun proof(byKeeper: Boolean, message: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(secret, "HmacSHA256"))
        update(if (byKeeper) 1 else 0)
        update(both)
        doFinal(message)
    }

    companion object {
        const val PHONE_ITSELF = "127.0.0.1"
        private const val MOST = 1 shl 22

        fun pack(words: List<String>): ByteArray = ByteArrayOutputStream().also { bytes ->
            DataOutputStream(bytes).apply {
                writeInt(words.size)
                words.forEach { word ->
                    val text = word.toByteArray()
                    writeInt(text.size)
                    write(text)
                }
            }
        }.toByteArray()

        fun unpack(bytes: ByteArray): List<String> = DataInputStream(ByteArrayInputStream(bytes)).run {
            List(readInt()) { String(ByteArray(readInt()).also(::readFully)) }
        }
    }
}
