package dev.canvasmirror

import android.app.Application
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Size
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.canvasmirror.ps.PsConnection
import dev.canvasmirror.ps.PsImage
import dev.canvasmirror.ps.PsScripts
import dev.canvasmirror.ps.Receipt
import dev.canvasmirror.ps.RefusedException
import dev.canvasmirror.ps.Reply
import dev.canvasmirror.ps.ScriptException
import dev.canvasmirror.ps.UnresponsiveException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.InetAddress

enum class Problem { BadAddress, Unreachable, Refused, Lost, Unresponsive, NetworkChanged }

/** The way to Photoshop now leads through another network, so someone else may be at its address. */
private class NetworkChangedException : IOException("The network changed")

sealed interface Link {
    data class Idle(val problem: Problem? = null) : Link
    data object Connecting : Link
    data object Live : Link
    data class Retrying(val problem: Problem) : Link
}

data class Address(val host: String, val port: Int) {
    override fun toString() = if (port == PsConnection.DEFAULT_PORT) host else "$host:$port"

    companion object {
        /** Accepts "host" or "host:port", also as typed on a Chinese keyboard. */
        fun parse(text: String): Address? {
            val clean = text.trim().replace('\u3002', '.').replace('\uFF1A', ':')
            val host = clean.substringBefore(':')
            val port = if (':' in clean) clean.substringAfter(':').toIntOrNull() else PsConnection.DEFAULT_PORT
            if (host.isEmpty() || host.any { it.isWhitespace() || it == '/' }) return null
            return if (port != null && port in 1..65535) Address(host, port) else null
        }
    }
}

class MirrorViewModel(app: Application) : AndroidViewModel(app) {
    val settings = Settings(app)
    val viewport = CanvasViewport()

    var link by mutableStateOf<Link>(Link.Idle())
        private set
    var frame by mutableStateOf<Frame?>(null)
        private set
    /** Connected, but Photoshop has no open canvas. */
    var empty by mutableStateOf(false)
        private set
    var following by mutableStateOf(true)
        private set
    var lossless by mutableStateOf(settings.lossless)
        private set

    var computers by mutableStateOf(settings.computers)
        private set
    /** The computer of the latest attempt, whether or not it worked. */
    var latest by mutableStateOf("")
        private set

    private class Target(val address: Address, val password: String, val remember: Boolean) {
        /** This device's address when the connection worked. */
        var from: InetAddress? = null

        /** Photoshop answered with this password before. Only then may anything be sent again unasked. */
        val proven get() = from != null
    }

    /** The entrance of the first computers found has been shown. Once is enough. */
    internal var welcomed = false

    var nearby by mutableStateOf(Nearby())
        private set
    private var search: Job? = null
    internal var ownAddress: (PsConnection) -> InetAddress = PsConnection::localAddress

    /** Only while nothing is connected or connecting. */
    fun search() {
        if (link !is Link.Idle || search?.isActive == true) return
        search = viewModelScope.launch {
            nearby = Scanner.search(computers.map { it.address })
        }
        nearby = nearby.copy(searching = true)
    }

    private fun stopSearch() {
        search?.cancel()
        search = null
        nearby = nearby.copy(searching = false)
    }

    private var target: Target? = null
    private var job: Job? = null

    /** Wakes the refresh loop of the current connection. */
    @Volatile private var wake: Channel<Unit>? = null

    /** Set when the person here asked for a picture, which should not wait like changes do. */
    @Volatile private var urgent = false

    /** When the oldest change without a picture arrived, in [System.nanoTime]; 0 if none. */
    @Volatile private var changedAt = 0L

    /** Shows [Frame.timing] on screen. */
    var timed by mutableStateOf(false)
        private set

    fun connect(addressText: String, password: String, remember: Boolean) {
        val address = Address.parse(addressText)
        if (address == null) {
            link = Link.Idle(Problem.BadAddress)
            return
        }
        stopSearch()
        job?.cancel()
        job = null
        latest = address.toString()
        target = Target(address, password, remember)
        frame = null
        following = true
        resume()
    }

    /** False if the password is needed first. */
    fun connect(computer: Computer): Boolean {
        val password = computer.secret?.let(Vault::open) ?: return false
        connect(computer.address, password, true)
        return true
    }

    /** Uses the password of [computer] at another [address]; only after the person confirmed it. */
    fun connectMoved(computer: Computer, address: String): Boolean {
        val password = computer.secret?.let(Vault::open) ?: return false
        connect(address, password, true)
        return true
    }

    fun forget(computer: Computer) {
        settings.forget(computer.address)
        computers = settings.computers
    }

    fun clearProblem() {
        if (link is Link.Idle) link = Link.Idle()
    }

    fun disconnect() {
        target = null
        pause()
        frame = null
        empty = false
        link = Link.Idle()
    }

    /** Drops the connection while the app is in the background; the picture stays. */
    fun pause() {
        stopSearch()
        job?.cancel()
        job = null
        if (target?.proven == false) {
            // Coming back must not send the first message again, maybe to another network.
            target = null
            link = Link.Idle()
        }
    }

    fun resume() {
        val target = target ?: return
        if (job?.isActive == true) return
        job = viewModelScope.launch { keepConnected(target) }
    }

    fun follow(on: Boolean) {
        following = on
        if (on) hurry()
    }

    fun useLossless(on: Boolean) {
        lossless = on
        settings.lossless = on
        if (following) hurry()
    }

    fun toggleTiming() {
        timed = !timed
    }

    private fun hurry() {
        urgent = true
        wake?.trySend(Unit)
    }

    private suspend fun keepConnected(target: Target) {
        var wait = RETRY_FIRST
        link = if (frame == null) Link.Connecting else Link.Retrying(Problem.Lost)
        while (true) {
            val problem = try {
                serve(target) { wait = RETRY_FIRST }
            } catch (e: RefusedException) {
                giveUp(Problem.Refused)
                return
            } catch (e: NetworkChangedException) {
                giveUp(Problem.NetworkChanged)
                return
            } catch (e: UnresponsiveException) {
                if (!target.proven) {
                    giveUp(Problem.Unresponsive)
                    return
                }
                Problem.Unresponsive
            } catch (e: IOException) {
                if (!target.proven) {
                    giveUp(Problem.Unreachable)
                    return
                }
                Problem.Lost
            }
            link = Link.Retrying(problem)
            delay(wait)
            wait = (wait * 2).coerceAtMost(RETRY_MOST)
        }
    }

    private fun giveUp(problem: Problem) {
        target = null
        frame = null
        link = Link.Idle(problem)
    }

    /** Runs one connection until it fails. */
    private suspend fun serve(target: Target, onLive: () -> Unit): Nothing = coroutineScope {
        val wake = Channel<Unit>(Channel.CONFLATED)
        val connection = PsConnection.open(
            target.address.host, target.address.port, target.password,
            onEvent = { _, _ ->
                if (following) {
                    if (changedAt == 0L) changedAt = System.nanoTime()
                    wake.trySend(Unit)
                }
            },
            onClosed = { wake.close(it) },
        )
        try {
            // Reconnecting happens without asking, so nothing is sent if the network is another one.
            val from = ownAddress(connection)
            if (target.from != null && target.from != from) throw NetworkChangedException()
            // The first answer is also what proves the password.
            val name = PsScripts.parseName(connection.run(PsScripts.NAME, FIRST_ANSWER).text)
            target.from = from
            link = Link.Live
            onLive()
            val computer = withContext(Dispatchers.Default) {
                Computer(target.address.toString(), name, if (target.remember) Vault.seal(target.password) else null)
            }
            settings.remember(computer)
            computers = settings.computers
            this@MirrorViewModel.wake = wake
            PsScripts.EVENTS.forEach { event ->
                try {
                    connection.run(PsScripts.subscribe(event))
                } catch (_: ScriptException) {
                    // Older versions lack some events; the others still work.
                }
            }
            launch {
                // Ask for more detail once zooming or turning has settled.
                snapshotFlow { viewport.view to viewport.scale }.collectLatest {
                    delay(DETAIL_DELAY)
                    if (following && needsDetail()) hurry()
                }
            }
            hurry()
            refreshLoop(connection, wake)
        } finally {
            this@MirrorViewModel.wake = null
            connection.close()
        }
    }

    private fun needsDetail(): Boolean {
        val info = frame?.info ?: return false
        val wanted = viewport.scale.coerceAtMost(info.maxResolution)
        return info.resolution < wanted * 0.98f
    }

    private suspend fun refreshLoop(connection: PsConnection, wake: Channel<Unit>): Nothing {
        var polish = false
        var notBefore = 0L
        while (true) {
            val changed = wake.within(if (polish) POLISH_DELAY else PING_DELAY)
            try {
                if (changed) {
                    waitForPause(wake, notBefore)
                    urgent = false
                    polish = false
                    val started = SystemClock.uptimeMillis()
                    fetch(connection, PsScripts.JPEG)
                    val ended = SystemClock.uptimeMillis()
                    notBefore = ended + ((ended - started) * REST_FACTOR).coerceAtMost(REST_MOST)
                    polish = lossless && frame?.let(::fitsLossless) == true
                } else if (polish) {
                    polish = false
                    if (following) fetch(connection, PsScripts.PIXMAP)
                } else {
                    connection.run(PsScripts.PING)
                }
            } catch (_: ScriptException) {
                // Photoshop is in the middle of something, such as free transform. Try again soon.
                delay(BUSY_DELAY)
                if (changed) wake.trySend(Unit)
            }
        }
    }

    /**
     * Making a picture keeps Photoshop from responding, so pictures wait for a pause in the work,
     * and are spaced so that they take up at most about a fifth of its time.
     */
    private suspend fun waitForPause(wake: Channel<Unit>, notBefore: Long) {
        val latest = SystemClock.uptimeMillis() + PAUSE_MOST
        while (!urgent) {
            val now = SystemClock.uptimeMillis()
            val until = maxOf(minOf(now + PAUSE, latest), notBefore)
            if (until <= now || !wake.within(until - now)) return
        }
    }

    private fun fitsLossless(frame: Frame) =
        frame.bitmap.width.toLong() * frame.bitmap.height <= LOSSLESS_PIXELS

    private suspend fun fetch(connection: PsConnection, format: Int) {
        val view = viewport.view.takeUnless(Size::isEmpty) ?: Size(1080f, 1080f)
        val script = PsScripts.frame(
            view.width.toInt(), view.height.toInt(),
            if (viewport.ready) viewport.scale else 0f,
            format,
            maxPixels = if (format == PsScripts.JPEG) JPEG_PIXELS else LOSSLESS_PIXELS,
            maxSide = MAX_SIDE,
        )
        val asked = System.nanoTime()
        val since = changedAt.takeIf { it != 0L } ?: asked
        changedAt = 0L
        val reply = connection.run(script, expectsImage = PsScripts::sent)
        val image = reply.image
        val info = PsScripts.parseInfo(reply.text)
        if (info == null || image == null) {
            frame = null
            empty = true
            return
        }
        if (format == PsScripts.JPEG) {
            val decodingAt = System.nanoTime()
            val bitmap = withContext(Dispatchers.Default) { Pictures.decode(image, null) }
            frame = Frame(bitmap, info, false, timing(reply, since, asked, decodingAt))
        } else {
            // Photoshop may have switched canvas since the JPEG; the next event brings a new one.
            val base = frame?.takeIf { it.info.id == info.id && it.info.profile == info.profile } ?: return
            val decodingAt = System.nanoTime()
            val bitmap = withContext(Dispatchers.Default) { Pictures.decode(image, base.bitmap.colorSpace) }
            // The limit for lossless pictures is lower; zooming in must still ask for a larger JPEG.
            frame = Frame(bitmap, info.copy(maxResolution = base.info.maxResolution), true,
                timing(reply, since, asked, decodingAt))
        }
        empty = false
        viewport.show(info.id, Size(info.width.toFloat(), info.height.toFloat()))
    }

    private fun timing(reply: Reply, since: Long, asked: Long, decodingAt: Long): Timing {
        val now = System.nanoTime()
        fun ms(nanos: Long) = (nanos / 1_000_000).toInt()
        val receipt = reply.receipt ?: Receipt(decodingAt, decodingAt, 0)
        val bytes = when (val image = reply.image) {
            is PsImage.Jpeg -> image.length
            is PsImage.Pixmap -> image.rowBytes * image.height
            null -> 0
        }
        return Timing(
            waiting = ms(asked - since),
            photoshop = ms(receipt.startedAt - reply.sentAt),
            transfer = ms(receipt.endedAt - receipt.startedAt - receipt.decrypting),
            decrypting = ms(receipt.decrypting),
            decoding = ms(now - decodingAt),
            total = ms(now - since),
            kilobytes = bytes / 1024,
        )
    }

    private companion object {
        const val JPEG_PIXELS = 24_000_000 // 96 MB as a bitmap; Android refuses to draw above 100 MB
        const val LOSSLESS_PIXELS = 12_000_000
        const val MAX_SIDE = 8192
        const val FIRST_ANSWER = 15_000L
        const val PAUSE = 200L
        const val PAUSE_MOST = 1_500L
        const val REST_FACTOR = 4
        const val REST_MOST = 3_000L
        const val POLISH_DELAY = 3_000L
        const val PING_DELAY = 15_000L
        const val DETAIL_DELAY = 180L
        const val BUSY_DELAY = 700L
        const val RETRY_FIRST = 1_000L
        const val RETRY_MOST = 15_000L
    }
}

/** Waits up to [ms] for a signal. Unlike a timeout around receive(), this never loses one. */
@OptIn(ExperimentalCoroutinesApi::class)
private suspend fun Channel<Unit>.within(ms: Long): Boolean = select {
    onReceive { true }
    onTimeout(ms) { false }
}
