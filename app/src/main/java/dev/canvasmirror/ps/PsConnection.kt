package dev.canvasmirror.ps

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Photoshop answered in plain text, which is how it reports a password it cannot use. */
class RefusedException(status: Int) : IOException("Photoshop refused the request (status $status)")

/** Photoshop did not answer in time. A modal dialog there has this effect. */
class UnresponsiveException : IOException("Photoshop did not answer")

/** A script failed inside Photoshop. The connection itself is still good. */
class ScriptException(message: String) : Exception(message)

sealed interface PsImage {
    class Jpeg(val bytes: ByteArray, val offset: Int, val length: Int) : PsImage

    /** 8-bit RGB (3 channels) or ARGB (4 channels), top row first. */
    class Pixmap(
        val width: Int, val height: Int, val rowBytes: Int, val channels: Int,
        val bytes: ByteArray, val offset: Int,
    ) : PsImage
}

/** When a message was received, in [System.nanoTime], and how much of that went into decrypting. */
class Receipt(val startedAt: Long, val endedAt: Long, val decrypting: Long)

/** [sentAt] and [receipt] describe the picture, if there is one. */
class Reply(val text: String, val image: PsImage?, val sentAt: Long, val receipt: Receipt?)

/**
 * One connection to Photoshop's remote connection server.
 *
 * Frame: uint32 length, int32 status, then an encrypted payload of
 * uint32 version, uint32 transaction id, uint32 type, body.
 */
class PsConnection private constructor(
    private val socket: Socket,
    private val key: SecretKey,
    private val onEvent: (name: String, data: String) -> Unit,
    private val onClosed: (IOException) -> Unit,
) : Closeable {

    private class Pending(val expectsImage: (String) -> Boolean) {
        val done = CompletableDeferred<Reply>()
        var text: String? = null
        var image: PsImage? = null
        var receipt: Receipt? = null
        @Volatile var sentAt = 0L

        fun settle() {
            val text = text ?: return
            if (image != null || !expectsImage(text)) done.complete(Reply(text, image, sentAt, receipt))
        }
    }

    /** This device's own address on the network that leads to Photoshop. */
    val localAddress: InetAddress = socket.localAddress

    private val pending = ConcurrentHashMap<Int, Pending>()
    private val nextId = AtomicInteger(1)
    private val closed = AtomicBoolean(false)

    @Volatile private var failure: IOException? = null

    /** Runs [script]. With [expectsImage], also waits for the image sent under the same id. */
    suspend fun run(
        script: String,
        timeoutMs: Long = 30_000,
        expectsImage: (String) -> Boolean = { false },
    ): Reply {
        val id = nextId.getAndIncrement()
        val entry = Pending(expectsImage)
        pending[id] = entry
        try {
            // Checked after registering, so a close in between is never missed.
            failure?.let { throw it }
            val message = encode(key, id, TYPE_SCRIPT, script.toByteArray())
            withContext(Dispatchers.IO) {
                entry.sentAt = System.nanoTime()
                synchronized(socket) { socket.getOutputStream().write(message) }
            }
            return withTimeoutOrNull(timeoutMs) { entry.done.await() } ?: throw UnresponsiveException()
        } finally {
            pending.remove(id)
        }
    }

    override fun close() = shutDown(IOException("Connection closed"))

    private fun shutDown(reason: IOException) {
        if (!closed.compareAndSet(false, true)) return
        failure = reason
        runCatching { socket.close() }
        pending.values.forEach { it.done.completeExceptionally(reason) }
        onClosed(reason)
    }

    private fun readLoop() {
        try {
            val input = DataInputStream(BufferedInputStream(socket.getInputStream(), CHUNK))
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val chunk = ByteArray(CHUNK)
            // True once a message decrypts properly, so the other side knows the password.
            var proven = false
            while (true) {
                val size = input.readInt() - 4
                val startedAt = System.nanoTime()
                var decrypting = 0L
                val status = input.readInt()
                if (status != 0) throw RefusedException(status)
                val most = if (proven) MAX_PAYLOAD else MAX_UNPROVEN
                if (size !in 16..most || size % 8 != 0) throw IOException("Bad message size $size")

                // Decrypt while receiving, so large pictures do not wait twice.
                cipher.init(Cipher.DECRYPT_MODE, key, IV)
                val body = ByteArray(size + 16)
                var received = 0
                var length = 0
                while (received < size) {
                    val n = input.read(chunk, 0, minOf(CHUNK, size - received))
                    if (n < 0) throw IOException("Connection ended")
                    received += n
                    val at = System.nanoTime()
                    length += cipher.update(chunk, 0, n, body, length)
                    decrypting += System.nanoTime() - at
                }
                length += cipher.doFinal(body, length)
                if (length < HEADER || ByteBuffer.wrap(body).getInt() != 1) throw IOException("Bad message")
                proven = true
                dispatch(body, length, Receipt(startedAt, System.nanoTime(), decrypting))
            }
        } catch (e: IOException) {
            shutDown(e)
        } catch (e: GeneralSecurityException) {
            shutDown(IOException("Could not decrypt a message", e))
        } catch (e: RuntimeException) {
            // Malformed contents must end the connection, not the app.
            shutDown(IOException("Could not read a message", e))
        } catch (e: OutOfMemoryError) {
            shutDown(IOException("Picture too large", e))
        }
    }

    private fun dispatch(body: ByteArray, length: Int, receipt: Receipt) {
        val header = ByteBuffer.wrap(body, 0, length)
        header.getInt()
        val id = header.getInt()
        val type = header.getInt()
        val entry = pending[id]
        when (type) {
            TYPE_ERROR ->
                entry?.done?.completeExceptionally(ScriptException(String(body, HEADER, length - HEADER)))

            TYPE_IMAGE -> entry?.let {
                it.image = parseImage(body, length)
                it.receipt = receipt
                it.settle()
            }

            TYPE_SCRIPT -> {
                val text = String(body, HEADER, length - HEADER)
                val cut = text.indexOf('\r')
                if (cut > 0 && text.substring(0, cut).all { it.isLetterOrDigit() || it == '_' }) {
                    onEvent(text.substring(0, cut), text.substring(cut + 1))
                } else {
                    entry?.let { it.text = text; it.settle() }
                }
            }
        }
    }

    companion object {
        const val DEFAULT_PORT = 49494
        internal const val TYPE_ERROR = 1
        internal const val TYPE_SCRIPT = 2
        internal const val TYPE_IMAGE = 3
        internal const val HEADER = 12
        internal const val TRANSFORMATION = "DESede/CBC/PKCS5Padding"
        internal val IV = IvParameterSpec(byteArrayOf(0, 0, 0, 0, 0x5d, 0x26, 0, 0))
        private const val CHUNK = 64 * 1024
        private const val MAX_PAYLOAD = 160 * 1024 * 1024
        private const val MAX_UNPROVEN = 64 * 1024

        /** Connects. The password is only checked by Photoshop, on the first [run]. */
        suspend fun open(
            host: String,
            port: Int,
            password: String,
            onEvent: (name: String, data: String) -> Unit,
            onClosed: (IOException) -> Unit,
        ): PsConnection = withContext(Dispatchers.IO) {
            val key = deriveKey(password)
            val socket = Socket()
            try {
                socket.tcpNoDelay = true
                socket.keepAlive = true
                socket.connect(InetSocketAddress(host, port), 5_000)
            } catch (e: Exception) {
                socket.close()
                throw e as? IOException ?: IOException("Cannot connect", e)
            }
            PsConnection(socket, key, onEvent, onClosed).also {
                Thread(it::readLoop, "photoshop-reader").apply { isDaemon = true }.start()
            }
        }

        internal fun deriveKey(password: String): SecretKey {
            val spec = PBEKeySpec(password.toCharArray(), "Adobe Photoshop".toByteArray(), 1000, 24 * 8)
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded
            return SecretKeySpec(bytes, "DESede")
        }

        internal fun encode(key: SecretKey, id: Int, type: Int, body: ByteArray): ByteArray {
            val plain = ByteBuffer.allocate(HEADER + body.size).putInt(1).putInt(id).putInt(type).put(body)
            val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key, IV) }
            val payload = cipher.doFinal(plain.array())
            return ByteBuffer.allocate(8 + payload.size).putInt(payload.size + 4).putInt(0).put(payload).array()
        }

        internal fun parseImage(body: ByteArray, length: Int): PsImage {
            val data = ByteBuffer.wrap(body, HEADER, length - HEADER)
            return when (val format = data.get().toInt()) {
                1 -> PsImage.Jpeg(body, data.position(), data.remaining())
                2 -> {
                    val width = data.getInt()
                    val height = data.getInt()
                    val rowBytes = data.getInt()
                    data.get() // colour mode, always RGB
                    val channels = data.get().toInt()
                    val bits = data.get().toInt()
                    val fits = width > 0 && height > 0 && bits == 8 && channels in 3..4 &&
                        rowBytes >= width.toLong() * channels && rowBytes.toLong() * height <= data.remaining()
                    if (!fits) throw IOException("Unsupported pixmap: $width x $height, $channels x $bits bit")
                    PsImage.Pixmap(width, height, rowBytes, channels, body, data.position())
                }
                else -> throw IOException("Unknown image format $format")
            }
        }
    }
}
