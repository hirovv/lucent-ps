package dev.canvasmirror

import dev.canvasmirror.ps.PsConnection
import dev.canvasmirror.ps.PsImage
import dev.canvasmirror.ps.PsScripts
import dev.canvasmirror.ps.RefusedException
import dev.canvasmirror.ps.ScriptException
import dev.canvasmirror.ps.UnresponsiveException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.DataInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class ProtocolTest {
    private val key = PsConnection.deriveKey("abc123")

    /** Runs [client] against a server that answers every message through [answer]. */
    private fun <T> exchange(
        answer: (id: Int, socket: Socket) -> Unit,
        onEvent: (String, String) -> Unit = { _, _ -> },
        client: suspend (PsConnection) -> T,
    ): T = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
        thread(isDaemon = true) {
            runCatching {
                val socket = server.accept()
                val input = DataInputStream(socket.getInputStream())
                var id = 1
                while (true) {
                    input.readFully(ByteArray(input.readInt()))
                    answer(id++, socket)
                }
            }
        }
        runBlocking {
            PsConnection.open("127.0.0.1", server.localPort, "abc123", onEvent) {}.use { client(it) }
        }
    }

    private fun Socket.send(id: Int, type: Int, body: ByteArray) =
        getOutputStream().write(PsConnection.encode(key, id, type, body))

    /** The expected bytes are those of messages that Photoshop 27.7 accepted. */
    @Test fun `messages match the ones Photoshop accepts`() {
        val expected = "00000024000000000b5ec847160b2cc053850566160e968a4b4bad90c49b53a509f7a628380c2e06"
        val actual = PsConnection.encode(key, 7, PsConnection.TYPE_SCRIPT, "hello 画布".toByteArray())
        assertEquals(expected, actual.joinToString("") { "%02x".format(it) })
    }

    @Test fun `a picture and its description arrive in either order`() {
        val jpeg = ByteArray(200_000) { (it * 7).toByte() }
        for (pictureFirst in listOf(true, false)) {
            val reply = exchange({ id, socket ->
                val parts = listOf(3 to byteArrayOf(1) + jpeg, 2 to "described".toByteArray())
                // As in the app, a short answer proves the password before any picture.
                if (id == 1) socket.send(id, 2, "ok".toByteArray())
                else for ((type, body) in if (pictureFirst) parts else parts.reversed()) socket.send(id, type, body)
            }) { it.run("hello"); it.run("x", expectsImage = { true }) }
            assertEquals("described", reply.text)
            val image = reply.image as PsImage.Jpeg
            assertArrayEquals(jpeg, image.bytes.copyOfRange(image.offset, image.offset + image.length))
        }
    }

    @Test fun `messages survive being cut into pieces`() {
        val reply = exchange({ id, socket ->
            for (byte in PsConnection.encode(key, id, 2, "in pieces".toByteArray())) {
                socket.getOutputStream().write(byteArrayOf(byte))
                Thread.sleep(1)
            }
        }) { it.run("x") }
        assertEquals("in pieces", reply.text)
    }

    @Test fun `events are told apart from replies`() {
        val events = CopyOnWriteArrayList<String>()
        val seen = CountDownLatch(1)
        val reply = exchange({ id, socket ->
            socket.send(id, 2, "documentChanged\r63".toByteArray())
            socket.send(id, 2, "ok".toByteArray())
        }, { name, data -> events += "$name=$data"; seen.countDown() }) { it.run("x") }
        assertEquals(true, seen.await(2, TimeUnit.SECONDS))
        assertEquals("ok", reply.text)
        assertEquals(listOf("documentChanged=63"), events)
    }

    @Test fun `a plain-text answer means the password was refused`() {
        assertThrows(RefusedException::class.java) {
            exchange({ _, socket ->
                socket.getOutputStream().write(ByteBuffer.allocate(12).putInt(8).putInt(-1).putInt(0).array())
            }) { it.run("x") }
        }
    }

    @Test fun `a failing script leaves the connection usable`() {
        val reply = exchange({ id, socket ->
            if (id == 1) socket.send(id, 1, "busy".toByteArray()) else socket.send(id, 2, "ok".toByteArray())
        }) { connection ->
            val error = runCatching { connection.run("x") }.exceptionOrNull()
            assertEquals(ScriptException::class.java, error?.javaClass)
            connection.run("y")
        }
        assertEquals("ok", reply.text)
    }

    @Test fun `malformed contents end the connection, not the app`() {
        for (body in listOf(byteArrayOf(), byteArrayOf(2, 0, 0), byteArrayOf(9))) {
            assertThrows(IOException::class.java) {
                exchange({ id, socket -> socket.send(id, 3, body) }) { it.run("x", expectsImage = { true }) }
            }
        }
    }

    @Test fun `a stranger cannot make the app reserve much memory`() {
        val answer = ByteBuffer.allocate(8).putInt(100 * 1024 * 1024 + 4).putInt(0).array()
        val error = assertThrows(IOException::class.java) {
            exchange({ _, socket -> socket.getOutputStream().write(answer) }) { it.run("x", timeoutMs = 2_000) }
        }
        assertEquals("Bad message size ${100 * 1024 * 1024}", error.message)
    }

    @Test fun `silence and a dropped connection are reported`() {
        assertThrows(UnresponsiveException::class.java) { exchange({ _, _ -> }) { it.run("x", timeoutMs = 100) } }
        assertThrows(IOException::class.java) { exchange({ _, socket -> socket.close() }) { it.run("x") } }
    }

    /** Reading a whole document descriptor kept Photoshop busy for 800 ms on every refresh. */
    @Test fun `the refresh script only reads single properties`() {
        val script = PsScripts.frame(1080, 2400, 1f, PsScripts.JPEG, 24_000_000, 8192)
        fun count(text: String) = script.split(text).size - 1
        assertEquals(1, count("new ActionReference()"))
        assertEquals(count("new ActionReference()"), count("ref.putProperty("))
        assertEquals(1, count("executeActionGet("))
    }

    @Test fun `addresses are read as people type them`() {
        assertEquals(Address("192.168.1.5", 49494), Address.parse(" 192.168.1.5 "))
        assertEquals(Address("192.168.1.5", 50000), Address.parse("192.168.1.5:50000"))
        assertEquals(Address("192.168.1.5", 50000), Address.parse("192\u3002168\u30021\u30025\uFF1A50000"))
        for (bad in listOf("", ":49494", "192.168.1.5:x", "192.168.1.5:0", "http://192.168.1.5", "a b")) {
            assertEquals(bad, null, Address.parse(bad))
        }
    }
}
