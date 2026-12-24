package com.sanjoyingti.sleep.debugging

import java.io.File
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Signature
import java.security.interfaces.RSAPrivateCrtKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAPublicKeySpec
import java.util.Base64

/** Who this app is to the phone's debugging: a key that it keeps to itself, like a computer has one. */
class Identity(private val key: RSAPrivateCrtKey) {

    private val publicKey =
        KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(key.modulus, key.publicExponent)) as RSAPublicKey

    val privateKey: PrivateKey get() = key

    /** The key in the form that wireless debugging wants to be shown. Only the key in it counts. */
    val certificate: ByteArray by lazy {
        val method = der(0x30, der(0x06, hex("2a864886f70d01010b")) + der(0x05))
        val name = der(0x30, der(0x31, der(0x30, der(0x06, hex("550403")) + der(0x0c, NAME.toByteArray()))))
        val times = der(0x30, der(0x17, "200101000000Z".toByteArray()) + der(0x17, "491231235959Z".toByteArray()))
        val content = der(0x30, der(0xa0, der(0x02, bytes(2))) + der(0x02, bytes(1)) + method + name + times + name + publicKey.encoded)
        val signature = Signature.getInstance("SHA256withRSA").run {
            initSign(key)
            update(content)
            sign()
        }
        der(0x30, content + method + der(0x03, bytes(0) + signature))
    }

    /** The key in the form that Android keeps it in, with the name that the phone shows under Paired devices. */
    val publicLine: String by lazy { "${packed(publicKey)} $NAME" }

    private fun der(tag: Int, content: ByteArray = ByteArray(0)): ByteArray {
        val length = when {
            content.size < 0x80 -> bytes(content.size)
            content.size < 0x100 -> bytes(0x81, content.size)
            else -> bytes(0x82, content.size shr 8, content.size)
        }
        return bytes(tag) + length + content
    }

    private fun hex(text: String) = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    companion object {
        const val NAME = "sanjoy-ingti-sleep@this-phone"
        private const val BYTES = 256

        internal fun packed(key: RSAPublicKey): String {
            val word = BigInteger.ONE.shiftLeft(32)
            val numbers = ByteBuffer.allocate(4 + 4 + BYTES + BYTES + 4).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(BYTES / 4)
                .putInt((word - key.modulus.modInverse(word)).toInt())
                .put(key.modulus.smallestFirst())
                .put(BigInteger.ONE.shiftLeft(2 * 8 * BYTES).mod(key.modulus).smallestFirst())
                .putInt(key.publicExponent.toInt())
            return Base64.getEncoder().encodeToString(numbers.array())
        }

        private fun BigInteger.smallestFirst(): ByteArray {
            val bytes = toByteArray().reversedArray()
            return ByteArray(BYTES) { bytes.getOrElse(it) { 0 } }
        }

        fun create() = Identity(
            KeyPairGenerator.getInstance("RSA").apply { initialize(8 * BYTES) }.generateKeyPair().private as RSAPrivateCrtKey,
        )

        /** The one kept in this file, or a new one that is kept there from now on. */
        @Synchronized
        fun from(file: File): Identity {
            val kept = runCatching {
                Identity(KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(file.readBytes())) as RSAPrivateCrtKey)
            }.getOrNull()
            return kept ?: create().also { file.writeBytes(it.privateKey.encoded) }
        }
    }
}
