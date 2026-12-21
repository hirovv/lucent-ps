package dev.canvasmirror

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import dev.canvasmirror.CanvasViewport.Mode
import org.junit.Assert.assertEquals
import org.junit.Test

class CanvasViewportTest {
    private val upright = Size(1080f, 2400f)
    private val turned = Size(2400f, 1080f)

    private fun viewport(canvas: Size = Size(1920f, 1080f)) = CanvasViewport().apply {
        resize(upright)
        show(1, canvas)
    }

    private fun assertNear(expected: Offset, actual: Offset) {
        assertEquals(expected.x, actual.x, 0.6f)
        assertEquals(expected.y, actual.y, 0.6f)
    }

    @Test fun `fit is worked out again when the device turns`() = with(viewport()) {
        assertEquals(1080f / 1920f, scale, 1e-4f)
        resize(turned)
        assertEquals(1f, scale, 1e-4f)
        assertEquals(Mode.Fit, mode)
    }

    @Test fun `actual pixels keep scale and centre when the device turns`() = with(viewport(Size(6000f, 6000f))) {
        enter(Mode.Actual, Offset(2500f, 3100f))
        resize(turned)
        assertEquals(1f, scale, 0f)
        assertNear(Offset(2500f, 3100f), center)
    }

    @Test fun `free zoom keeps scale and centre when the device turns`() = with(viewport(Size(6000f, 6000f))) {
        enter(Mode.Actual, Offset(3000f, 3000f))
        zoomTo(2.5f)
        val before = center
        resize(turned)
        assertEquals(Mode.Free, mode)
        assertEquals(2.5f, scale, 1e-4f)
        assertNear(before, center)
    }

    @Test fun `pinching keeps the point under the fingers`() = with(viewport(Size(6000f, 6000f))) {
        enter(Mode.Actual, Offset(3000f, 3000f))
        val anchor = Offset(300f, 700f)
        fun under(p: Offset) = (p - bounds.topLeft) / scale
        val before = under(anchor)
        transform(anchor, Offset(40f, -25f), 1.7f)
        assertNear(before, under(anchor + Offset(40f, -25f)))
    }

    @Test fun `the canvas never leaves the screen edge behind`() = with(viewport(Size(6000f, 6000f))) {
        enter(Mode.Actual)
        transform(Offset.Zero, Offset(1e6f, 1e6f), 1f)
        assertNear(Offset.Zero, bounds.topLeft)
        transform(Offset.Zero, Offset(-1e6f, -1e6f), 1f)
        assertNear(Offset(1080f, 2400f), bounds.bottomRight)
    }

    @Test fun `zoom stays within its limits`() = with(viewport()) {
        zoomTo(1e6f)
        assertEquals(maxScale, scale, 1e-3f)
        zoomTo(1e-6f)
        assertEquals(minScale, scale, 1e-3f)
    }

    @Test fun `cropping keeps the mode and a new canvas starts from its middle`() = with(viewport(Size(6000f, 6000f))) {
        enter(Mode.Actual, Offset(1000f, 1500f))
        show(1, Size(5000f, 5000f))
        assertEquals(Mode.Actual, mode)
        assertNear(Offset(1000f, 1500f), center)
        show(2, Size(4000f, 4000f))
        assertEquals(Mode.Actual, mode)
        assertNear(Offset(2000f, 2000f), center)
    }

    @Test fun `a tiny canvas can be enlarged past the usual limit`() = with(viewport(Size(16f, 16f))) {
        assertEquals(67.5f, scale, 1e-3f)
        zoomTo(200f)
        assertEquals(200f, scale, 1e-2f)
    }

    @Test fun `switching mode ends exactly where it aimed`() = with(viewport(Size(6000f, 4000f))) {
        val from = current()
        val to = placement(Mode.Actual, Offset(200f, 1200f))
        blend(from, to, 1f)
        assertEquals(1f, scale, 1e-4f)
        assertNear(to.center, center)
    }
}
