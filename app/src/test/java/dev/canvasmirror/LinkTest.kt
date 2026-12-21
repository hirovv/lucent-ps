package dev.canvasmirror

import android.os.Looper
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.canvasmirror.CanvasViewport.Mode
import dev.canvasmirror.ps.PsImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import java.net.InetAddress
import java.time.Duration

/** When what is sent to Photoshop, and what happens when it does not answer. */
class LinkTest : ScreenTest() {
    @Test fun `nonstop changes leave Photoshop most of its time`() {
        photoshop.effort = 200
        connect()
        until("first picture") { model.frame != null }
        pump(1_200)
        val count = photoshop.requests.size
        repeat(100) { photoshop.change(); pump(50) }
        // Five seconds or more of work: still followed, but never back to back.
        val more = photoshop.requests.size - count
        assertTrue("$more pictures", more in 2..6)
    }

    @Test fun `lossless is off until someone asks for it`() {
        app.getSharedPreferences("settings", 0).edit().clear().commit()
        assertEquals(false, Settings(app).lossless)

        connect()
        until("first picture") { model.frame != null }
        photoshop.change()
        pump(4_500)
        assertTrue(photoshop.requests.size >= 2)
        assertTrue(photoshop.requests.all { it.format == 1 })
    }

    @Test fun `reconnecting sends nothing once the network is another one`() {
        connect()
        until("first picture") { model.frame != null }
        rule.runOnUiThread { model.ownAddress = { java.net.InetAddress.getByName("10.9.9.9") } }
        val messages = photoshop.messages.get()
        photoshop.dropConnections()
        until("giving up") { model.link == Link.Idle(Problem.NetworkChanged) }
        pump(1_500)
        assertEquals(messages, photoshop.messages.get())
    }

    @Test fun `a stranger who never answers gets one message only`() {
        photoshop.silent = true
        connect()
        until("first message") { photoshop.messages.get() == 1 }
        // Far past the time limit and every retry delay.
        repeat(600) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            Thread.sleep(2)
        }
        assertEquals(Link.Idle(Problem.Unresponsive), model.link)
        assertEquals(1, photoshop.messages.get())
    }

    @Test fun `leaving the app while connecting does not send again on return`() {
        photoshop.silent = true
        connect()
        until("first message") { photoshop.messages.get() == 1 }
        rule.runOnUiThread { model.pause(); model.resume() }
        pump(1_000)
        assertEquals(Link.Idle(), model.link)
        assertEquals(1, photoshop.messages.get())
    }

    @Test fun `leaving the app while connected reconnects on return`() {
        connect()
        until("first picture") { model.frame != null }
        rule.runOnUiThread { model.pause() }
        pump(200)
        rule.runOnUiThread { model.resume() }
        until("live again") { model.link == Link.Live }
    }

    @Test fun `zooming in does not wait for a pause`() {
        photoshop.doc = FakePhotoshop.Doc(5, "Large.psd", 4000, 3000)
        photoshop.effort = 300
        connect()
        until("first picture") { model.frame != null }
        rule.runOnUiThread { model.viewport.enter(Mode.Actual) }
        val start = System.nanoTime()
        until("full detail") { model.frame?.bitmap?.width == 4000 }
        val waited = (System.nanoTime() - start) / 1_000_000
        assertTrue("$waited ms", waited < 4_000)
    }

    @Test fun `a wrong password is explained and nothing is retried`() {
        connect("not-the-password")
        until("refusal") { model.link == Link.Idle(Problem.Refused) }
        rule.onNodeWithText("Photoshop 拒绝了连接,请检查密码。").assertExists()
        screenshot("wrong-password")
    }

    @Test fun `an address without an answer is explained`() {
        val port = photoshop.port
        photoshop.close()
        rule.runOnUiThread { model.connect("127.0.0.1:$port", PASSWORD, false) }
        until("explanation") { model.link == Link.Idle(Problem.Unreachable) }
    }

    @Test fun `reconnects by itself and keeps the picture meanwhile`() {
        connect()
        until("first picture") { model.frame != null }
        photoshop.dropConnections()
        until("retrying") { model.link is Link.Retrying }
        assertTrue(model.frame != null)
        screenshot("reconnecting")
        until("live again") { model.link == Link.Live }
    }

    @Test fun `waits while Photoshop is busy and when no canvas is open`() {
        photoshop.doc = null
        connect()
        until("empty") { model.empty }
        rule.onNodeWithText("Photoshop 里没有打开的画布").assertExists()
        photoshop.doc = FakePhotoshop.Doc(3, "New.psd", 800, 800)
        photoshop.busy = true
        photoshop.change()
        pump(300)
        photoshop.busy = false
        until("canvas") { model.frame?.info?.id == 3 }
    }

    @Test fun `leaving returns to the connect screen`() {
        connect()
        until("first picture") { model.frame != null }
        until("controls") { rule.onAllNodesWithText("断开").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("断开").performClick()
        until("connect screen") { shown("连接其他电脑") }
        assertEquals(Link.Idle(), model.link)
    }

    @Test fun `transparent pixmaps are laid over white`() {
        val argb = byteArrayOf(0, 10, 20, 30, -1, 10, 20, 30, 0x80.toByte(), 0, 0, 0)
        val out = Pictures.toRgba(PsImage.Pixmap(3, 1, 12, 4, argb, 0))
        val rgba = List(12) { out.get().toInt() and 0xff }
        assertEquals(listOf(255, 255, 255, 255, 10, 20, 30, 255, 127, 127, 127, 255), rgba)
    }
}
