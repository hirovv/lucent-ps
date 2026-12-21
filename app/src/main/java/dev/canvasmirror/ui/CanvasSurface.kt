package dev.canvasmirror.ui

import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.tween
import androidx.compose.animation.splineBasedDecay
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.toSize
import dev.canvasmirror.CanvasViewport
import dev.canvasmirror.CanvasViewport.Mode
import dev.canvasmirror.Frame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Runs the one movement of the canvas that is not under a finger. */
@Stable
class CanvasMotion(private val viewport: CanvasViewport, private val scope: CoroutineScope) {
    private var job: Job? = null

    fun stop() {
        job?.cancel()
    }

    fun go(mode: Mode, anchor: Offset? = null) {
        stop()
        if (!viewport.ready) return
        val from = viewport.current()
        val to = viewport.placement(mode, anchor)
        job = scope.launch {
            animate(0f, 1f, animationSpec = tween(220)) { t, _ -> viewport.blend(from, to, t) }
            viewport.enter(mode, to.center)
        }
    }

    fun fling(velocity: Velocity, density: Density) {
        stop()
        val start = Offset(velocity.x, velocity.y)
        if (start.getDistance() < 50f) return
        job = scope.launch {
            var last = Offset.Zero
            AnimationState(Offset.VectorConverter, Offset.Zero, start).animateDecay(splineBasedDecay(density)) {
                viewport.transform(Offset.Zero, value - last, 1f)
                last = value
            }
        }
    }
}

@Composable
fun rememberCanvasMotion(viewport: CanvasViewport): CanvasMotion {
    val scope = rememberCoroutineScope()
    return remember(viewport) { CanvasMotion(viewport, scope) }
}

/** Draws the canvas. Position and picture are read while drawing, so moving it recomposes nothing. */
@Composable
fun CanvasSurface(
    viewport: CanvasViewport,
    motion: CanvasMotion,
    frame: () -> Frame?,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val paint = remember { Paint() }
    val target = remember { RectF() }
    Spacer(
        modifier
            .onSizeChanged { viewport.resize(it.toSize()) }
            .pointerInput(viewport) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { motion.go(if (viewport.mode == Mode.Actual) Mode.Fit else Mode.Actual, it) },
                )
            }
            .pointerInput(viewport) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    motion.stop()
                    val tracker = VelocityTracker()
                    var fingers = 1
                    var moving = false
                    var zoomed = 1f
                    var panned = Offset.Zero
                    do {
                        val event = awaitPointerEvent()
                        val zoom = event.calculateZoom()
                        val pan = event.calculatePan()
                        if (!moving) {
                            zoomed *= zoom
                            panned += pan
                            val spread = abs(1 - zoomed) * event.calculateCentroidSize(useCurrent = false)
                            moving = maxOf(spread, panned.getDistance()) > viewConfiguration.touchSlop
                        }
                        if (moving) {
                            val anchor = event.calculateCentroid(useCurrent = false)
                            if (anchor != Offset.Unspecified) viewport.transform(anchor, pan, zoom)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                        val down = event.changes.filter { it.pressed }
                        if (down.size != fingers) {
                            // Keep the speed when the last finger lifts, but not from a pinch.
                            if (down.isNotEmpty()) tracker.resetTracking()
                            fingers = down.size
                        }
                        if (fingers == 1) tracker.addPosition(down[0].uptimeMillis, down[0].position)
                    } while (fingers > 0)
                    if (moving) motion.fling(tracker.calculateVelocity(), this@pointerInput)
                }
            }
            .drawBehind { frame()?.let { drawFrame(it, viewport, paint, target) } }
    )
}

private fun DrawScope.drawFrame(frame: Frame, viewport: CanvasViewport, paint: Paint, target: RectF) {
    val bounds = viewport.bounds
    val enlarged = bounds.width / frame.bitmap.width
    // Exact pixels at 1:1, and visible pixels once they are large enough to judge.
    paint.isFilterBitmap = enlarged != 1f && enlarged < 3f
    target.set(bounds.left, bounds.top, bounds.right, bounds.bottom)
    drawContext.canvas.nativeCanvas.drawBitmap(frame.bitmap, null, target, paint)
}
