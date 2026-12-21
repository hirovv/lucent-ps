package dev.canvasmirror

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import dev.canvasmirror.ps.PsConnection
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Speaks the server side of the protocol, with one canvas that tests can change. */
class FakePhotoshop(password: String) : Closeable {
    class Doc(val id: Int, val name: String, val width: Int, val height: Int, val tint: Int = 0xFFD9774F.toInt())
    class Request(val width: Int, val height: Int, val format: Int)

    @Volatile var doc: Doc? = Doc(1, "Poster.psd", 1920, 1080)
    @Volatile var busy = false
    /** Accepts everything and answers nothing, like a stranger who only collects messages. */
    @Volatile var silent = false
    /** Connections accepted, and messages received on them. */
    val connections = AtomicInteger()
    val messages = AtomicInteger()
    @Volatile var computer = "STUDIO"
    /** How long one picture takes. */
    @Volatile var effort = 0L
    val requests = CopyOnWriteArrayList<Request>()

    private val key = PsConnection.deriveKey(password)
    private val server = ServerSocket(0, 4, InetAddress.getLoopbackAddress())
    private val clients = CopyOnWriteArrayList<Socket>()
    private val subscribers = CopyOnWriteArrayList<Pair<Socket, Int>>()
    val port get() = server.localPort

    init {
        thread(isDaemon = true) {
            runCatching {
                while (true) {
                    val socket = server.accept()
                    connections.incrementAndGet()
                    clients += socket
                    thread(isDaemon = true) { runCatching { serve(socket) } }
                }
            }
        }
    }

    fun change(event: String = "documentChanged") = subscribers.forEach { (socket, id) ->
        send(socket, id, 2, "$event\r${doc?.id}".toByteArray())
    }

    fun dropConnections() {
        subscribers.clear()
        clients.forEach { it.close() }
        clients.clear()
    }

    override fun close() {
        server.close()
        dropConnections()
    }

    private fun send(socket: Socket, id: Int, type: Int, body: ByteArray) = synchronized(socket) {
        socket.getOutputStream().write(PsConnection.encode(key, id, type, body))
    }

    private fun serve(socket: Socket) {
        val input = DataInputStream(socket.getInputStream())
        while (true) {
            val payload = ByteArray(input.readInt() - 4)
            input.readInt()
            input.readFully(payload)
            messages.incrementAndGet()
            if (silent) continue
            val body = try {
                Cipher.getInstance(PsConnection.TRANSFORMATION)
                    .apply { init(Cipher.DECRYPT_MODE, key, PsConnection.IV) }.doFinal(payload)
            } catch (_: GeneralSecurityException) {
                null
            }
            if (body == null || ByteBuffer.wrap(body).getInt() != 1) {
                val text = "password".toByteArray()
                socket.getOutputStream()
                    .write(ByteBuffer.allocate(8 + text.size).putInt(text.size + 4).putInt(-1).put(text).array())
                continue
            }
            val id = ByteBuffer.wrap(body).getInt(4)
            val script = String(body, 12, body.size - 12)
            when {
                "networkEventSubscribe" in script -> {
                    if ("'documentChanged'" in script) subscribers += socket to id
                    send(socket, id, 2, "ok".toByteArray())
                }
                "COMPUTERNAME" in script -> send(socket, id, 2, "name $computer".toByteArray())
                "sendDocumentThumbnail" in script -> frame(socket, id, script)
                else -> send(socket, id, 2, "ok".toByteArray())
            }
        }
    }

    private fun frame(socket: Socket, id: Int, script: String) {
        if (busy) return send(socket, id, 1, "General Photoshop error".toByteArray())
        val doc = doc ?: return send(socket, id, 2, "{\"sent\":false}".toByteArray())
        val n = Regex("""view = \[(\d+), (\d+)], scale = ([\d.E-]+), format = (\d), limit = \[(\d+), (\d+)]""")
            .find(script)!!.groupValues.drop(1).map { it.toDouble() }
        val most = min(1.0, min(sqrt(n[4] / (doc.width.toDouble() * doc.height)), n[5] / max(doc.width, doc.height)))
        val scale = min(most, max(n[2], min(n[0] / doc.width, n[1] / doc.height)))
        val width = (doc.width * scale).roundToInt()
        val height = (doc.height * scale).roundToInt()
        val format = n[3].toInt()
        val picture = paint(doc, width, height)
        Thread.sleep(effort)
        requests += Request(width, height, format)
        send(socket, id, 3, byteArrayOf(format.toByte()) + if (format == 1) jpeg(picture) else pixmap(picture))
        val info = """{"sent":true,"id":${doc.id},"name":"${doc.name}","width":${doc.width},"height":${doc.height},""" +
            """"profile":"sRGB IEC61966-2.1","resolution":$scale,"max":$most}"""
        send(socket, id, 2, info.toByteArray())
    }

    private fun paint(doc: Doc, width: Int, height: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(width / doc.width.toFloat(), height / doc.height.toFloat())
        val w = doc.width.toFloat()
        val h = doc.height.toFloat()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(0f, 0f, w, h, doc.tint, Color.rgb(35, 52, 88), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null
        paint.color = Color.WHITE
        canvas.drawCircle(w * 0.3f, h * 0.45f, min(w, h) * 0.22f, paint)
        paint.color = Color.BLACK
        canvas.drawRect(w * 0.55f, h * 0.3f, w * 0.9f, h * 0.36f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = min(w, h) * 0.01f
        canvas.drawRect(0f, 0f, w, h, paint)
        return bitmap
    }

    private fun jpeg(bitmap: Bitmap) =
        ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }.toByteArray()

    private fun pixmap(bitmap: Bitmap): ByteArray {
        val (w, h) = bitmap.width to bitmap.height
        val pixels = IntArray(w * h).also { bitmap.getPixels(it, 0, w, 0, 0, w, h) }
        val out = ByteBuffer.allocate(15 + w * h * 3).putInt(w).putInt(h).putInt(w * 3).put(1).put(3).put(8)
        for (p in pixels) out.put((p shr 16).toByte()).put((p shr 8).toByte()).put(p.toByte())
        return out.array()
    }
}
