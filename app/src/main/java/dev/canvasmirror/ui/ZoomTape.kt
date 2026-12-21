package dev.canvasmirror.ui

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import dev.canvasmirror.CanvasViewport
import dev.canvasmirror.R
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt

private val OCTAVE = 96.dp

fun percent(scale: Float): String {
    val value = scale * 100
    return if (value < 10) "${(value * 10).roundToInt() / 10f}%" else "${value.roundToInt()}%"
}

/**
 * A ruler of zoom levels that slides under a fixed pointer, doubling every [OCTAVE]. Triangles
 * mark where this canvas fits and fills this screen, so the two shapes can be compared.
 */
@Composable
fun ZoomTape(viewport: CanvasViewport, vertical: Boolean, onUse: () -> Unit, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer(cacheSize = 32)
    val haptics = LocalHapticFeedback.current
    val use by rememberUpdatedState(onUse)
    val triangle = remember { Path() }
    val label = stringResource(R.string.zoom)

    Spacer(
        modifier
            .semantics {
                contentDescription = label
                stateDescription = percent(viewport.scale)
                val low = log2(viewport.minScale)
                val high = log2(viewport.maxScale)
                progressBarRangeInfo = ProgressBarRangeInfo(log2(viewport.scale).coerceIn(low, high), low..high)
                setProgress { viewport.zoomTo(2f.pow(it)); true }
            }
            .pointerInput(viewport, vertical) {
                var free = 1f
                var held: Float? = null
                detectDragGestures(onDragStart = { free = viewport.scale; held = null }) { change, drag ->
                    change.consume()
                    use()
                    val travel = if (vertical) drag.y else -drag.x
                    free = (free * 2f.pow(travel / OCTAVE.toPx())).coerceIn(viewport.minScale, viewport.maxScale)
                    val stop = listOf(viewport.fitScale, viewport.fillScale, 1f)
                        .minBy { abs(log2(it / free)) }.takeIf { abs(log2(it / free)) < 0.05f }
                    if (stop != null && stop != held) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    held = stop
                    viewport.zoomTo(stop ?: free)
                }
            }
            .clipToBounds()
            .drawBehind {
                val octave = OCTAVE.toPx()
                val length = if (vertical) size.height else size.width
                val reachIn = 16.dp.toPx() // stops short of the numbers
                val now = log2(viewport.scale)
                val low = log2(viewport.minScale)
                val high = log2(viewport.maxScale)
                fun at(level: Float) = length / 2 + (level - now) * octave * if (vertical) -1 else 1
                fun point(along: Float, across: Float) = if (vertical) Offset(across, along) else Offset(along, across)

                val reach = length / 2 / octave + 0.5f
                val first = ceil(maxOf(low, now - reach) * 8).toInt()
                val last = floor(minOf(high, now + reach) * 8).toInt()
                for (i in first..last) {
                    val along = at(i / 8f)
                    val whole = i % 8 == 0
                    val tick = (if (whole) 14.dp else if (i % 4 == 0) 9.dp else 6.dp).toPx()
                    drawLine(if (whole) Look.Quiet else Look.Line, point(along, 0f), point(along, tick), 1.dp.toPx())
                    if (whole) {
                        val text = measurer.measure(percent(2f.pow(i / 8)), Look.Small)
                        val across = 17.dp.toPx()
                        val corner = if (vertical) {
                            Offset(across, along - text.size.height / 2f)
                        } else {
                            Offset(along - text.size.width / 2f, across)
                        }
                        drawText(text, topLeft = corner)
                    }
                }
                for (mark in listOf(viewport.fitScale, viewport.fillScale)) {
                    val along = at(log2(mark))
                    val base = 5.dp.toPx()
                    val tip = point(along, base * 1.5f)
                    val a = point(along - base, 0f)
                    val b = point(along + base, 0f)
                    triangle.rewind()
                    triangle.moveTo(a.x, a.y)
                    triangle.lineTo(b.x, b.y)
                    triangle.lineTo(tip.x, tip.y)
                    triangle.close()
                    drawPath(triangle, Look.Quiet)
                }
                val thick = 2.dp.toPx()
                drawRect(
                    Look.Ink, point(length / 2 - thick / 2, 0f),
                    if (vertical) Size(reachIn, thick) else Size(thick, reachIn),
                )
            }
    )
}
