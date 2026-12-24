package com.sanjoyingti.sleep.debugging

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A line to the phone's own debugging, which runs the phone's tools with the rights that a computer has on
 * the debugging cable. It is what `adb connect` does, for the phone itself.
 */
class DebuggingLine private constructor(private val socket: Socket, private val line: SecureLine) : Closeable {

    private var waiting = ByteArray(0)
    private var streams = 0

    /**
     * Runs this in the phone's shell.
     *
     * @param input what the shell can read, for what is not to be seen in the command.
     * @return what it printed.
     */
    fun run(command: String, input: String = ""): String {
        val own = ++streams
        send(Message(OPEN, own, 0, "shell:$command\u0000".toByteArray()))
        val said = ByteArrayOutputStream()
        var theirs = 0
        while (true) {
            val message = receive()
            if (message.second != own) continue
            when (message.command) {
                OKAY -> {
                    val isFirst = theirs == 0
                    theirs = message.first
                    if (isFirst && input.isNotEmpty()) send(Message(WRITE, own, theirs, input.toByteArray()))
                }
                WRITE -> {
                    said.write(message.content)
                    send(Message(OKAY, own, message.first))
                }
                CLOSE -> {
                    if (theirs == 0) throw IOException("The phone does not run it")
                    send(Message(CLOSE, own, theirs))
                    return said.toString()
                }
            }
        }
    }

    override fun close() = socket.close()

    private fun send(message: Message) = line.write(message.packed())

    private fun receive(): Message {
        val header = ByteBuffer.wrap(take(Message.HEADER)).order(ByteOrder.LITTLE_ENDIAN)
        val message = Message(header.int, header.int, header.int)
        val size = header.int
        if (size !in 0..Message.MOST) throw IOException("A message of $size bytes")
        return Message(message.command, message.first, message.second, take(size))
    }

    private fun take(size: Int): ByteArray {
        while (waiting.size < size) waiting += line.read() ?: throw Rejected("The phone has hung up")
        return waiting.copyOf(size).also { waiting = waiting.copyOfRange(size, waiting.size) }
    }

    private class Message(val command: Int, val first: Int, val second: Int, val content: ByteArray = ByteArray(0)) {

        fun packed(): ByteArray = ByteBuffer.allocate(HEADER + content.size).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(command).putInt(first).putInt(second).putInt(content.size)
            .putInt(content.sumOf { it.toInt() and 0xff }).putInt(command.inv())
            .put(content)
            .array()

        companion object {
            const val HEADER = 24
            const val MOST = 1 shl 20
        }
    }

    companion object {
        private const val CONNECT = 0x4e584e43
        private const val START_TLS = 0x534c5453
        private const val OPEN = 0x4e45504f
        private const val OKAY = 0x59414b4f
        private const val WRITE = 0x45545257
        private const val CLOSE = 0x45534c43

        private const val VERSION = 0x01000001
        private const val TLS_VERSION = 0x01000000
        private const val PATIENCE = 30_000
        private const val CONNECTS_WITHIN = 3_000
        private const val ANSWERS_WITHIN = 2_000

        /**
         * @throws Rejected when the phone does not know this app, or not any more.
         * @throws IOException when nothing like that waits at this port.
         */
        fun open(port: Int, identity: Identity): DebuggingLine {
            val socket = Socket()
            try {
                socket.connect(InetSocketAddress(THIS_PHONE, port), CONNECTS_WITHIN)
                // Whatever else waits there may not say anything at all.
                socket.soTimeout = ANSWERS_WITHIN
                val output = socket.getOutputStream()
                val input = DataInputStream(socket.getInputStream())
                output.write(Message(CONNECT, VERSION, Message.MOST, "host::\u0000".toByteArray()).packed())
                output.flush()
                val answer = ByteBuffer.wrap(ByteArray(Message.HEADER).also(input::readFully)).order(ByteOrder.LITTLE_ENDIAN)
                if (answer.int != START_TLS) throw IOException("Not wireless debugging")
                output.write(Message(START_TLS, TLS_VERSION, 0).packed())
                output.flush()

                socket.soTimeout = PATIENCE
                val secure = SecureLine(input, output, identity)
                secure.shakeHands()
                val line = DebuggingLine(socket, secure)
                val hello = try {
                    line.receive()
                } catch (problem: IOException) {
                    // It only looks at the key after everything has been said, and then hangs up if it is a stranger's.
                    throw Rejected("The phone does not know this app: ${problem.message}")
                }
                if (hello.command != CONNECT) throw IOException("The phone did not say hello")
                return line
            } catch (problem: Exception) {
                socket.close()
                throw if (problem is EOFException) IOException("The phone has hung up at once") else problem
            }
        }
    }
}
