package dev.canvasmirror

import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import androidx.activity.viewModels
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.time.Duration
import javax.crypto.spec.SecretKeySpec

const val PASSWORD = "test-password"
const val HELP = "在 Photoshop 的“首选项 > 增效工具”中勾选“启用远程连接”并设置密码。两台设备要在同一个局域网。"
const val UPRIGHT = "zh-w411dp-h914dp-port-420dpi"
const val SIDEWAYS = "zh-w914dp-h411dp-land-420dpi"

/**
 * Drives the real activity against [FakePhotoshop] and saves screenshots to build/screens. The tests
 * are spread over several classes, because Gradle runs classes at the same time.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = UPRIGHT)
abstract class ScreenTest {
    init {
        // Before the activity starts, so that tests never scan the network of whoever runs them.
        Scanner.hosts = { emptySet() }
    }

    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    protected val photoshop = FakePhotoshop(PASSWORD)

    protected val model by lazy { rule.activity.viewModels<MirrorViewModel>().value }

    @Before fun setUp() {
        val key = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
        Vault.key = { key }
    }

    @After fun tearDown() {
        photoshop.close()
        preferences().edit().clear().commit()
    }

    /** Not the application of the test: the view model factory keeps the first one it ever saw. */
    protected val app get() = model.getApplication<Application>()

    protected fun preferences() = app.getSharedPreferences("settings", 0)

    protected fun shown(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    /** Robolectric's main thread and its clock only move when told to; the sockets are real. */
    protected fun pump(ms: Long) = repeat((ms / 10).toInt()) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10))
        Thread.sleep(10)
    }

    protected fun until(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!condition()) {
            if (System.nanoTime() > end) throw AssertionError("Timed out: $what; link ${model.link}")
            pump(10)
        }
        rule.waitForIdle()
    }

    protected fun connect(password: String = PASSWORD, lossless: Boolean = false) {
        rule.runOnUiThread { model.useLossless(lossless) } // saved between tests
        val fields = rule.onAllNodes(hasSetTextAction())
        fields[0].performTextReplacement("127.0.0.1:${photoshop.port}")
        fields[1].performTextReplacement(password)
        rule.onNodeWithText("连接").performClick()
    }

    protected fun screenshot(name: String): Bitmap {
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        val file = File("build/screens/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return bitmap
    }

    protected fun leave() {
        rule.runOnUiThread { model.disconnect() }
        rule.waitForIdle()
    }

    /** Makes the fake Photoshop turn up in a search. */
    protected fun findable() {
        Scanner.port = photoshop.port
        Scanner.hosts = { setOf("127.0.0.1") }
    }

    protected fun search() {
        until("earlier search") { !model.nearby.searching }
        rule.runOnUiThread { model.search() }
        until("search") { model.nearby.searched && !model.nearby.searching }
        rule.mainClock.advanceTimeBy(2_600) // time to read the page
        rule.waitForIdle()
    }

    /** Makes [count] addresses answer. */
    protected fun crowd(count: Int, block: () -> Unit) =
        ServerSocket(0, 200, InetAddress.getByName("0.0.0.0")).use { server ->
            Scanner.port = server.localPort
            Scanner.hosts = { (1..count).map { "127.0.0.$it" }.toSet() }
            search()
            rule.waitForIdle()
            block()
        }

    protected val address get() = "127.0.0.1:${photoshop.port}"

    /** From the moment a computer is found, with the clock standing still. */
    protected fun arrive() {
        until("first search") { model.nearby.searched && !model.nearby.searching }
        findable()
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { model.search() }
        val end = System.nanoTime() + 5_000_000_000
        while (model.nearby.answering.isEmpty() && System.nanoTime() < end) pump(10)
    }
}
