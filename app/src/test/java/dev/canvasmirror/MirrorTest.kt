package dev.canvasmirror

import android.graphics.Color
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import dev.canvasmirror.CanvasViewport.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The canvas on the screen. */
class MirrorTest : ScreenTest() {
    @Test fun `connects, shows the canvas, then replaces it with a lossless picture`() {
        screenshot("connect-upright")
        connect(lossless = true)
        until("first picture") { model.frame != null }
        assertEquals(Link.Live, model.link)
        until("lossless picture") { model.frame?.lossless == true }
        assertEquals(model.viewport.view.width.toInt(), model.frame!!.bitmap.width)
        rule.runOnIdle { model.viewport.enter(Mode.Fit) }
        val shot = screenshot("live-upright")
        // The white disc of the test picture, seen through the whole pipeline.
        val b = model.viewport.bounds
        val pixel = shot.getPixel((b.left + b.width * 0.3f).toInt(), (b.top + b.height * 0.45f).toInt())
        assertTrue("disc is %08x".format(pixel), Color.red(pixel) > 250 && Color.blue(pixel) > 250)
    }

    @Test @Config(qualifiers = SIDEWAYS) fun `connect screen sideways`() {
        screenshot("connect-sideways")
    }

    @Test fun `turning keeps the link and asks for more detail`() {
        connect()
        until("first picture") { model.frame != null }
        val before = photoshop.requests.size
        RuntimeEnvironment.setQualifiers(SIDEWAYS)
        rule.activityRule.scenario.onActivity {
            it.onConfigurationChanged(RuntimeEnvironment.getApplication().resources.configuration)
        }
        rule.runOnIdle { model.viewport.resize(androidx.compose.ui.geometry.Size(2400f, 1080f)) }
        until("larger picture") { (model.frame?.bitmap?.width ?: 0) == 1920 }
        assertTrue(photoshop.requests.size > before)
        assertEquals(Link.Live, model.link)
    }

    @Test @Config(qualifiers = SIDEWAYS) fun `live view sideways`() {
        connect()
        until("first picture") { model.frame != null }
        screenshot("live-sideways")
    }

    @Test fun `follows changes, pauses, and follows a new canvas`() {
        connect(lossless = true)
        until("lossless picture") { model.frame?.lossless == true }
        photoshop.doc = FakePhotoshop.Doc(1, "Poster.psd", 1920, 1080, Color.GREEN)
        val old = model.frame
        photoshop.change()
        until("changed picture") { model.frame !== old }

        until("settled") { model.frame?.lossless == true }
        rule.runOnUiThread { model.follow(false) }
        val count = photoshop.requests.size
        photoshop.change()
        pump(1_200)
        rule.waitForIdle()
        assertEquals(count, photoshop.requests.size)

        photoshop.doc = FakePhotoshop.Doc(2, "Banner.psd", 1000, 5000)
        rule.runOnUiThread { model.follow(true) }
        until("other canvas") { model.frame?.info?.id == 2 }
        assertEquals(5000f, model.viewport.canvas.height, 0f)
        screenshot("tall-canvas")
    }

    @Test fun `a burst of changes becomes a few refreshes`() {
        connect()
        until("first picture") { model.frame != null }
        pump(500)
        val count = photoshop.requests.size
        repeat(60) { photoshop.change(); pump(10) }
        pump(1_000)
        val more = photoshop.requests.size - count
        assertTrue("$more requests", more in 1..2)
    }

    @Test fun `a long press shows where the time went`() {
        photoshop.effort = 150
        connect()
        until("first picture") { model.frame != null }
        pump(1_000)
        val old = model.frame
        photoshop.change()
        until("changed picture") { model.frame !== old }
        val timing = model.frame!!.timing
        assertTrue("$timing", timing.waiting >= 150 && timing.photoshop >= 150 && timing.kilobytes > 0)
        val parts = with(timing) { waiting + photoshop + transfer + decrypting + decoding }
        assertTrue("$timing", timing.total >= parts)

        rule.onAllNodesWithText("解码", substring = true).assertCountEquals(0)
        if (rule.onAllNodesWithText("Poster.psd").fetchSemanticsNodes().isEmpty()) {
            rule.onRoot().performTouchInput { click(center) }
            until("controls") { rule.onAllNodesWithText("Poster.psd").fetchSemanticsNodes().isNotEmpty() }
        }
        rule.onNodeWithText("Poster.psd").performTouchInput { longClick() }
        rule.onNodeWithText("解码", substring = true).assertExists()
        screenshot("timing")
    }
}
