package dev.canvasmirror

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Where the canvas sits on the screen: [scale] is screen pixels per canvas pixel, and [center]
 * is the canvas point in the middle of the screen. Turning the device changes neither, except
 * in [Mode.Fit] and [Mode.Fill], which are worked out again for the new shape.
 */
@Stable
class CanvasViewport {
    enum class Mode { Fit, Fill, Actual, Free }

    class Placement(val scale: Float, val center: Offset)

    var view by mutableStateOf(Size.Zero)
        private set
    var canvas by mutableStateOf(Size.Zero)
        private set
    var mode by mutableStateOf(Mode.Fit)
        private set
    var scale by mutableFloatStateOf(1f)
        private set
    var center by mutableStateOf(Offset.Zero)
        private set
    private var canvasId: Int? = null

    val ready get() = !view.isEmpty() && !canvas.isEmpty()
    val fitScale get() = if (ready) min(view.width / canvas.width, view.height / canvas.height) else 1f
    val fillScale get() = if (ready) max(view.width / canvas.width, view.height / canvas.height) else 1f
    val minScale get() = min(fitScale, 1f) / 2
    val maxScale get() = max(8f, fillScale * 4)

    /** The canvas in screen pixels, on whole pixels at 1:1 so that it stays sharp. */
    val bounds: Rect
        get() {
            var left = view.width / 2 - center.x * scale
            var top = view.height / 2 - center.y * scale
            if (scale == 1f) {
                left = left.roundToInt().toFloat()
                top = top.roundToInt().toFloat()
            }
            return Rect(left, top, left + canvas.width * scale, top + canvas.height * scale)
        }

    fun resize(size: Size) {
        if (size == view || size.isEmpty()) return
        view = size
        settle()
    }

    /** Keeps the mode for every canvas. A different canvas starts from its middle. */
    fun show(id: Int, size: Size) {
        if (id == canvasId && size == canvas) return
        if (id != canvasId) {
            center = Offset(size.width / 2, size.height / 2)
            if (mode == Mode.Free) mode = Mode.Fit
        }
        canvasId = id
        canvas = size
        settle()
    }

    /** Moves by [pan] and zooms by [zoom] around the screen point [anchor]. */
    fun transform(anchor: Offset, pan: Offset, zoom: Float) {
        if (!ready) return
        val next = (scale * zoom).coerceIn(minScale, maxScale)
        val point = toCanvas(anchor)
        val target = anchor + pan
        if (next != scale) mode = Mode.Free
        place(next, point - (target - Offset(view.width / 2, view.height / 2)) / next)
    }

    fun zoomTo(value: Float) = transform(Offset(view.width / 2, view.height / 2), Offset.Zero, value / scale)

    /** Where [mode] would put the canvas, keeping the screen point [anchor] in place if it can. */
    fun placement(mode: Mode, anchor: Offset? = null): Placement {
        val target = scaleOf(mode)
        if (mode == Mode.Fit) return Placement(target, Offset(canvas.width / 2, canvas.height / 2))
        val middle = Offset(view.width / 2, view.height / 2)
        val at = anchor ?: middle
        return Placement(target, clamp(target, toCanvas(at) - (at - middle) / target))
    }

    /** Goes [t] of the way between two placements, turning around one fixed point. */
    fun blend(from: Placement, to: Placement, t: Float) {
        val s = from.scale * (to.scale / from.scale).pow(t)
        val span = 1 / to.scale - 1 / from.scale
        val k = if (abs(span) < 1e-6f) t else (1 / s - 1 / from.scale) / span
        mode = Mode.Free
        scale = s
        center = from.center + (to.center - from.center) * k
    }

    fun current() = Placement(scale, center)

    fun enter(mode: Mode, center: Offset = this.center) {
        this.mode = mode
        this.center = center
        settle()
    }

    private fun scaleOf(mode: Mode) = when (mode) {
        Mode.Fit -> fitScale
        Mode.Fill -> fillScale
        Mode.Actual -> 1f
        Mode.Free -> scale.coerceIn(minScale, maxScale)
    }

    private fun toCanvas(screen: Offset) = center + (screen - Offset(view.width / 2, view.height / 2)) / scale

    private fun settle() {
        if (ready) place(scaleOf(mode), center)
    }

    private fun place(scale: Float, center: Offset) {
        this.scale = scale
        this.center = clamp(scale, center)
    }

    /** Centres the canvas where it is smaller than the screen, and stops at its edges elsewhere. */
    private fun clamp(scale: Float, center: Offset): Offset {
        fun axis(value: Float, canvas: Float, view: Float): Float {
            val half = view / scale / 2
            return if (canvas <= half * 2) canvas / 2 else value.coerceIn(half, canvas - half)
        }
        return Offset(axis(center.x, canvas.width, view.width), axis(center.y, canvas.height, view.height))
    }
}
