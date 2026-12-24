package com.sanjoyingti.sleep.debugging

import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * How two sides that both know a short code agree on a long key, without anyone else being able to try codes.
 * Android's wireless debugging pairs like this. The way to do it in detail is that of BoringSSL's SPAKE2.
 *
 * @param isClient the side that has typed the code in. The phone's debugging is the other one.
 */
class Spake2(
    private val isClient: Boolean,
    private val ownName: ByteArray,
    private val theirName: ByteArray,
    password: ByteArray,
    random: SecureRandom = SecureRandom(),
) {
    /** A multiple of eight, so whatever small part a dishonest point has drops out. */
    private val secret = fromBytes(ByteArray(64).also(random::nextBytes)).mod(ORDER).shiftLeft(3)
    private val passwordHash = sha512(password)
    private val passwordNumber = roundedToEight(fromBytes(passwordHash).mod(ORDER))

    /** To be sent to the other side. */
    val message: ByteArray = (BASE * secret + (if (isClient) M else N) * passwordNumber).encoded()

    /** @return the key, which is only the same on both sides when both know the code. */
    fun key(theirMessage: ByteArray): ByteArray {
        val theirs = Point.decoded(theirMessage) - (if (isClient) N else M) * passwordNumber
        val shared = (theirs * secret).encoded()
        val parts = if (isClient) {
            listOf(ownName, theirName, message, theirMessage)
        } else {
            listOf(theirName, ownName, theirMessage, message)
        }
        val digest = MessageDigest.getInstance("SHA-512")
        (parts + listOf(shared, passwordHash)).forEach { part ->
            digest.update(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(part.size.toLong()).array())
            digest.update(part)
        }
        return digest.digest()
    }

    /** Adding multiples of the order changes nothing about the result but the part of it that would give bits away. */
    private fun roundedToEight(number: BigInteger): BigInteger =
        (0..2).fold(number) { sum, bit -> if (sum.testBit(bit)) sum + ORDER.shiftLeft(bit) else sum }

    /** A point of the curve edwards25519, as x = X/Z, y = Y/Z, xy = T/Z. */
    private class Point(val x: BigInteger, val y: BigInteger, val z: BigInteger, val t: BigInteger) {

        operator fun plus(o: Point): Point {
            val a = (y - x) * (o.y - o.x) % P
            val b = (y + x) * (o.y + o.x) % P
            val c = t * TWO_D % P * o.t % P
            val d = z * o.z.shiftLeft(1) % P
            val e = b - a
            val f = d - c
            val g = d + c
            val h = b + a
            return Point(e * f % P, g * h % P, f * g % P, e * h % P)
        }

        operator fun minus(o: Point) = this + Point(-o.x, o.y, o.z, -o.t)

        operator fun times(number: BigInteger): Point {
            var result = Point(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)
            for (bit in number.bitLength() - 1 downTo 0) {
                result += result
                if (number.testBit(bit)) result += this
            }
            return result
        }

        fun encoded(): ByteArray {
            val inverse = z.modInverse(P)
            val bytes = toBytes((y * inverse).mod(P))
            if ((x * inverse).mod(P).testBit(0)) bytes[31] = (bytes[31].toInt() or 0x80).toByte()
            return bytes
        }

        companion object {
            fun at(x: BigInteger, y: BigInteger) = Point(x, y, BigInteger.ONE, (x * y).mod(P))

            fun decoded(bytes: ByteArray): Point {
                require(bytes.size == 32) { "A point has 32 bytes, not ${bytes.size}" }
                val y = fromBytes(bytes).clearBit(255)
                val square = y * y % P
                // x² = (y² - 1) / (dy² + 1)
                val xx = (square - BigInteger.ONE) * (D * square + BigInteger.ONE).modInverse(P) % P
                var x = xx.modPow((P + BigInteger.valueOf(3)).shiftRight(3), P)
                if (x * x % P != xx.mod(P)) x = x * ROOT_OF_MINUS_ONE % P
                require(x * x % P == xx.mod(P)) { "Not a point of the curve" }
                if (x.testBit(0) != (bytes[31].toInt() and 0x80 != 0)) x = P - x
                return at(x, y)
            }
        }
    }

    private companion object {
        val P: BigInteger = BigInteger.ONE.shiftLeft(255) - BigInteger.valueOf(19)
        val ORDER: BigInteger = BigInteger.ONE.shiftLeft(252) + BigInteger("27742317777372353535851937790883648493")
        val D: BigInteger = (BigInteger.valueOf(-121665) * BigInteger.valueOf(121666).modInverse(P)).mod(P)
        val TWO_D: BigInteger = D.shiftLeft(1).mod(P)
        val ROOT_OF_MINUS_ONE: BigInteger = BigInteger.valueOf(2).modPow((P - BigInteger.ONE).shiftRight(2), P)

        val BASE = Point.decoded(hex("5866666666666666666666666666666666666666666666666666666666666666"))
        val M = Point.decoded(hex("5ada7e4bf6ddd9adb6626d32131c6b5c51a1e347a3478f53cfcf441b88eed12e"))
        val N = Point.decoded(hex("10e3df0ae37d8e7a99b5fe74b44672103dbddcbd06af680d71329a11693bc778"))

        /** The smallest part comes first. */
        fun fromBytes(bytes: ByteArray) = BigInteger(1, bytes.reversedArray())

        fun toBytes(number: BigInteger): ByteArray {
            val bytes = number.toByteArray().reversedArray()
            return ByteArray(32) { bytes.getOrElse(it) { 0 } }
        }

        fun sha512(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-512").digest(bytes)

        fun hex(text: String) = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
