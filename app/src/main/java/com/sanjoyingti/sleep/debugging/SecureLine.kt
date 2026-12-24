package com.sanjoyingti.sleep.debugging

import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.security.spec.MGF1ParameterSpec
import java.security.spec.PSSParameterSpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The other side does not know this app's key, or it has ended the conversation for another reason. */
class Rejected(message: String) : IOException(message)

/**
 * The encrypted connection that Android's wireless debugging talks through: TLS 1.3, in which both sides
 * show a key of their own.
 *
 * Android's TLS for apps would do for that, but it does not hand out the secret that the pairing is tied to.
 * So this is the little of TLS 1.3 that is needed for a line from the phone to itself: one way to agree on a
 * key (P-256) and one cipher (AES-128-GCM). It does not check who the other side is, and neither does Android's
 * own debugging tool: the pairing proves that with its code.
 */
class SecureLine(input: InputStream, output: OutputStream, private val identity: Identity) {

    private val input = DataInputStream(input)
    private val output = BufferedOutputStream(output)
    private val random = SecureRandom()

    /** Everything said while shaking hands, which is what the keys are made from. */
    private val said = ByteArrayOutputStream()

    private var incoming: Protection? = null
    private var outgoing: Protection? = null
    private var exporter = ByteArray(0)

    /** Handshake messages that have come in and are not read yet. */
    private var messages = ByteArray(0)

    fun shakeHands() {
        val own = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec(CURVE), random) }.generateKeyPair()
        sendMessage(CLIENT_HELLO, hello(own.public as ECPublicKey), version = 0x0301)
        output.flush()

        val (type, theirHello) = nextMessage()
        if (type != SERVER_HELLO) throw IOException("Expected a hello, not message $type")
        val handshake = extract(derive(extract(NOTHING, NOTHING), "derived", hash(ByteArray(0))), agree(own, theirPoint(theirHello)))
        val start = hash(said.toByteArray())
        val ownSecret = derive(handshake, "c hs traffic", start)
        val theirSecret = derive(handshake, "s hs traffic", start)
        incoming = Protection(theirSecret)

        var request: ByteArray? = null
        while (true) {
            val before = hash(said.toByteArray())
            val (kind, body) = nextMessage()
            when (kind) {
                CERTIFICATE_REQUEST -> request = body.copyOfRange(1, 1 + body[0])
                FINISHED -> {
                    if (!MessageDigest.isEqual(body, finish(theirSecret, before))) throw IOException("The keys do not match")
                    break
                }
            }
        }

        val main = extract(derive(handshake, "derived", hash(ByteArray(0))), NOTHING)
        val end = hash(said.toByteArray())
        exporter = derive(main, "exp master", end)

        outgoing = Protection(ownSecret)
        request?.let { context ->
            val certificate = identity.certificate.withLength(3) + ByteArray(2)
            sendMessage(CERTIFICATE, context.withLength(1) + certificate.withLength(3))
            sendMessage(CERTIFICATE_VERIFY, bytes(RSA_PSS_SHA256 shr 8, RSA_PSS_SHA256) + signature().withLength(2))
        }
        sendMessage(FINISHED, finish(ownSecret, hash(said.toByteArray())))
        // All of it at once: the other side hangs up in the middle of it when it does not know the key.
        output.flush()

        outgoing = Protection(derive(main, "c ap traffic", end))
        incoming = Protection(derive(main, "s ap traffic", end))
    }

    /** A secret that only the two ends of this connection know. */
    fun export(label: String, length: Int): ByteArray =
        expand(derive(exporter, label, hash(ByteArray(0))), "exporter", hash(ByteArray(0)), length)

    fun write(bytes: ByteArray) {
        for (start in bytes.indices step MOST) {
            sendRecord(DATA, bytes.copyOfRange(start, minOf(start + MOST, bytes.size)))
        }
        output.flush()
    }

    /** @return what came in, or null at the end. */
    fun read(): ByteArray? {
        while (true) {
            val (type, content) = try {
                nextRecord()
            } catch (_: EOFException) {
                return null
            }
            when (type) {
                DATA -> if (content.isNotEmpty()) return content
                ALERT -> when (content[1].toInt()) {
                    CLOSED -> return null
                    CANCELLED -> Unit // The end follows.
                    else -> throw Rejected("Alert ${content[1]}")
                }
                HANDSHAKE -> {
                    messages += content
                    while (hasMessage()) later(nextMessage(isLater = true))
                }
            }
        }
    }

    /** Tickets for a next connection are of no use here. A new key has to be taken over. */
    private fun later(message: Pair<Int, ByteArray>) {
        if (message.first != KEY_UPDATE) return
        incoming = incoming?.next()
        if (message.second[0].toInt() == 1) {
            sendRecord(HANDSHAKE, bytes(KEY_UPDATE, 0, 0, 1, 0))
            output.flush()
            outgoing = outgoing?.next()
        }
    }

    // What is said while shaking hands

    private fun hello(key: ECPublicKey): ByteArray {
        val share = (bytes(P256 shr 8, P256) + key.w.encoded().withLength(2)).withLength(2)
        val extensions = extension(43, bytes(2, 3, 4)) +
            extension(10, bytes(P256 shr 8, P256).withLength(2)) +
            extension(13, bytes(8, 4, 8, 5, 8, 6, 4, 3, 4, 1).withLength(2)) +
            extension(51, share)
        return bytes(3, 3) + ByteArray(32).also(random::nextBytes) + bytes(0) +
            bytes(AES_128_GCM shr 8, AES_128_GCM).withLength(2) + bytes(1, 0) + extensions.withLength(2)
    }

    private fun extension(type: Int, content: ByteArray) = bytes(type shr 8, type) + content.withLength(2)

    /** The other side's half of the key. */
    private fun theirPoint(hello: ByteArray): ECPoint {
        val at = ByteBuffer.wrap(hello)
        at.position(2 + 32)
        at.position(at.position() + 1 + at.get(at.position()))
        if (at.short.toInt() != AES_128_GCM) throw IOException("Another cipher was chosen")
        at.get()
        var left = at.short.toInt()
        while (left > 0) {
            val type = at.short.toInt()
            val size = at.short.toInt()
            val start = at.position()
            if (type == 51 && size == 2 + 2 + 65) {
                return ECPoint(
                    BigInteger(1, hello.copyOfRange(start + 5, start + 37)),
                    BigInteger(1, hello.copyOfRange(start + 37, start + 69)),
                )
            }
            at.position(start + size)
            left -= 4 + size
        }
        throw IOException("The other side has sent no key")
    }

    private fun agree(own: KeyPair, theirs: ECPoint): ByteArray {
        val curve = AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec(CURVE)) }
            .getParameterSpec(ECParameterSpec::class.java)
        val key = KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(theirs, curve))
        return KeyAgreement.getInstance("ECDH").run {
            init(own.private)
            doPhase(key, true)
            generateSecret()
        }
    }

    private fun ECPoint.encoded(): ByteArray = bytes(4) + affineX.padded() + affineY.padded()

    private fun BigInteger.padded(): ByteArray = toByteArray().let { ByteArray(maxOf(0, 32 - it.size)) + it }.takeLast(32).toByteArray()

    private fun signature(): ByteArray {
        // Android and Java have different names for the same thing.
        val signer = runCatching { Signature.getInstance("SHA256withRSA/PSS") }.getOrElse { Signature.getInstance("RSASSA-PSS") }
        return signer.run {
            setParameter(PSSParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, 32, 1))
            initSign(identity.privateKey)
            update(ByteArray(64) { 0x20 } + "TLS 1.3, client CertificateVerify".toByteArray() + bytes(0) + hash(said.toByteArray()))
            sign()
        }
    }

    private fun finish(secret: ByteArray, soFar: ByteArray) = hmac(expand(secret, "finished", ByteArray(0), 32), soFar)

    private fun sendMessage(type: Int, body: ByteArray, version: Int = 0x0303) {
        val message = bytes(type) + body.withLength(3)
        said.write(message)
        sendRecord(HANDSHAKE, message, version)
    }

    private fun hasMessage() = messages.size >= 4 && messages.size >= 4 + messageSize()

    private fun messageSize() =
        (messages[1].toInt() and 0xff shl 16) or (messages[2].toInt() and 0xff shl 8) or (messages[3].toInt() and 0xff)

    private fun nextMessage(isLater: Boolean = false): Pair<Int, ByteArray> {
        while (!hasMessage()) {
            val (type, content) = nextRecord()
            when (type) {
                HANDSHAKE -> messages += content
                ALERT -> throw Rejected("Alert ${content[1]}")
                else -> throw IOException("Unexpected record $type")
            }
        }
        val end = 4 + messageSize()
        val message = messages.copyOf(end)
        messages = messages.copyOfRange(end, messages.size)
        if (!isLater) said.write(message)
        return message[0].toInt() to message.copyOfRange(4, end)
    }

    // Records, which is how everything travels

    private fun sendRecord(type: Int, content: ByteArray, version: Int = 0x0303) {
        val protection = outgoing
        val record = if (protection == null) {
            bytes(type, version shr 8, version) + content.withLength(2)
        } else {
            protection.seal(content + bytes(type))
        }
        output.write(record)
    }

    private fun nextRecord(): Pair<Int, ByteArray> {
        while (true) {
            val header = ByteArray(5).also(input::readFully)
            val content = ByteArray((header[3].toInt() and 0xff shl 8) or (header[4].toInt() and 0xff)).also(input::readFully)
            val type = header[0].toInt()
            // Only sent for the sake of old devices in between.
            if (type == CHANGE_CIPHER) continue
            val protection = incoming?.takeIf { type == DATA } ?: return type to content
            val inside = protection.open(header, content)
            val end = inside.indexOfLast { it.toInt() != 0 }
            if (end < 0) throw IOException("An empty record")
            return inside[end].toInt() to inside.copyOf(end)
        }
    }

    /** One direction of the connection, for as long as the key stays the same. */
    private class Protection(private val secret: ByteArray) {
        private val key = SecretKeySpec(expand(secret, "key", ByteArray(0), 16), "AES")
        private val start = expand(secret, "iv", ByteArray(0), 12)
        private var count = 0L

        fun next() = Protection(expand(secret, "traffic upd", ByteArray(0), 32))

        fun seal(content: ByteArray): ByteArray {
            val header = bytes(DATA, 3, 3) + (content.size + 16).let { bytes(it shr 8, it) }
            return header + cipher(Cipher.ENCRYPT_MODE, header).doFinal(content)
        }

        fun open(header: ByteArray, content: ByteArray): ByteArray = cipher(Cipher.DECRYPT_MODE, header).doFinal(content)

        private fun cipher(mode: Int, header: ByteArray): Cipher {
            val number = ByteBuffer.allocate(12).putInt(0).putLong(count++).array()
            val nonce = ByteArray(12) { (start[it].toInt() xor number[it].toInt()).toByte() }
            return Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, key, GCMParameterSpec(128, nonce))
                updateAAD(header)
            }
        }
    }

    private companion object {
        const val CURVE = "secp256r1"
        const val P256 = 0x0017
        const val AES_128_GCM = 0x1301
        const val RSA_PSS_SHA256 = 0x0804

        const val CHANGE_CIPHER = 20
        const val ALERT = 21
        const val HANDSHAKE = 22
        const val DATA = 23

        const val CLIENT_HELLO = 1
        const val SERVER_HELLO = 2
        const val CERTIFICATE = 11
        const val CERTIFICATE_REQUEST = 13
        const val CERTIFICATE_VERIFY = 15
        const val FINISHED = 20
        const val KEY_UPDATE = 24

        /** What an alert is about. All others are mistakes. */
        const val CLOSED = 0
        const val CANCELLED = 90

        /** The most that goes into one record. */
        const val MOST = 16_000

        val NOTHING = ByteArray(32)

        fun derive(secret: ByteArray, label: String, soFar: ByteArray) = expand(secret, label, soFar, 32)

        fun expand(secret: ByteArray, label: String, context: ByteArray, length: Int): ByteArray =
            Hkdf.expand(secret, bytes(length shr 8, length) + "tls13 $label".toByteArray().withLength(1) + context.withLength(1), length)

        fun extract(salt: ByteArray, secret: ByteArray) = hmac(salt, secret)
    }
}

/** Makes keys out of a secret. */
object Hkdf {
    fun expand(secret: ByteArray, info: ByteArray, length: Int): ByteArray {
        var result = ByteArray(0)
        var last = ByteArray(0)
        var count = 1
        while (result.size < length) {
            last = hmac(secret, last + info + bytes(count++))
            result += last
        }
        return result.copyOf(length)
    }

    fun key(secret: ByteArray, info: ByteArray, length: Int): ByteArray = expand(hmac(ByteArray(32), secret), info, length)
}

internal fun hmac(key: ByteArray, content: ByteArray): ByteArray =
    Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, "HmacSHA256"))
        doFinal(content)
    }

internal fun hash(content: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(content)

/** Only the lowest eight bits of each count. */
internal fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

/** With its length in front, in this many bytes. */
internal fun ByteArray.withLength(bytes: Int): ByteArray =
    ByteArray(bytes) { (size shr 8 * (bytes - 1 - it)).toByte() } + this
