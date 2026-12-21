package dev.canvasmirror.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.currentCoroutineContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * How computers that were found make their entrance: the news in the middle of the space that the
 * form left, then as the heading of what follows, then a tank of water for each computer. A tap on
 * a card breaks its tank, and the water runs out while the password is typed.
 *
 * Only drawing. The layout has its final shape from the start.
 */
class Arrival {
    /** Seconds since the news came. */
    var time = LATE
        private set
    /** Changes with every step, to be read where something is drawn. */
    var tick by mutableIntStateOf(0)
        private set
    /** Before the water comes, there is nothing to tap yet. */
    var settling by mutableStateOf(false)
        private set
    var moving by mutableStateOf(false)
        private set

    /** The system is set to do without animations. */
    private var still = false
    private val tanks = LinkedHashMap<String, Tank>()
    private var staged = emptyList<String>()

    fun begin(addresses: List<String>) {
        tanks.clear()
        staged = addresses
        time = if (addresses.isEmpty()) LATE else 0.0
        settling = addresses.isNotEmpty()
        moving = settling
    }

    internal fun tank(address: String) = tanks[address]

    /** Called with the size of the card as soon as it is known. */
    internal fun place(address: String, width: Double, height: Double) {
        val old = tanks[address]
        if (old != null && abs(old.width - width) < 1 && abs(old.height - height) < 1) return
        val i = staged.indexOf(address)
        val fresh = i >= 0 && old == null && !still
        tanks[address] = Tank(
            width, height, if (i > 0) Tank.FILL * 0.6 else Tank.FILL, 7 + i * 31,
            // Lower cards must not splash over the one above.
            if (i > 0) 7.0 else 60.0, flipped = i % 2 == 1, full = !fresh,
        ).also {
            // Turning the device gives a tank of another size. An empty one stays empty.
            if (old != null && old.isBroken) {
                it.crack(0.0)
                it.advance(30.0)
            }
        }
        tick++
    }

    /** [x] in dp from the left. */
    fun crack(address: String, x: Double) {
        val tank = tanks[address] ?: return
        if (still || tank.isBroken) return
        tank.crack(if (tank.flipped) tank.width - x else x)
        // Without the water from above, the others fill up by themselves.
        for (other in tanks.values) if (!other.isStopped) other.alone = true
        moving = true
    }

    /** Lets time pass until everything has come to rest. */
    suspend fun run() {
        still = currentCoroutineContext()[MotionDurationScale]?.scaleFactor == 0f
        var last = 0L
        while (moving) {
            withFrameNanos { now ->
                if (last != 0L) advance(min((now - last) / 1e9, 0.05))
                last = now
            }
        }
    }

    private fun advance(by: Double) {
        if (still) {
            time = LATE
            tanks.values.forEach(Tank::fill)
        }
        time += by
        if (time > POUR) {
            var above: Tank? = null
            for (address in staged) {
                val tank = tanks[address] ?: continue
                if (above == null || above.isStopped || tank.alone) tank.advance(by)
                above = tank
            }
            for ((address, tank) in tanks) if (address !in staged) tank.advance(by)
        }
        settling = time < POUR
        moving = settling || time < POUR + 1 || tanks.values.any { !it.done }
        tick++
    }

    companion object {
        private const val LATE = 1e6
        const val SHOWN = 0.25
        const val COME = 0.35
        const val HOLD = 0.7
        const val MOVE = 0.5
        const val LEAVE = SHOWN + COME + HOLD
        const val POUR = LEAVE + MOVE * 0.8

        fun ease(time: Double, from: Double, length: Double) =
            FastOutSlowInEasing.transform(part(time, from, length).toFloat())
    }
}

/** Draws one [Tank]. Everything is in dp, with the origin at the lower left corner of the card and y down. */
internal class TankPainter {
    private val surface = Path()
    private val raised = Path()
    private val shape = Path()
    private val body = Path()
    private val gaps = Path()

    private inline fun DrawScope.inTank(block: DrawScope.() -> Unit) {
        val px = density
        withTransform({
            translate(0f, size.height)
            scale(px, px, Offset.Zero)
        }) { block() }
    }

    private fun DrawScope.shapeBody() {
        body.rewind()
        body.addRoundRect(RoundRect(Rect(0f, -size.height / density, size.width / density, 0f), CornerRadius(CORNER)))
    }

    /** What is behind the words: the walls once they are broken, and the water that has left. */
    fun DrawScope.drawBehind(tank: Tank) {
        if (!tank.isBroken) return
        shapeBody()
        inTank {
            val width = size.width / density
            gaps.rewind()
            for (hole in tank.holes) if (tank.time >= hole.from) {
                gaps.addOval(Rect(Offset(across(hole.inset, width, hole, tank), -hole.y.toFloat()), hole.r.toFloat() * 1.5f))
            }
            clipPath(gaps, ClipOp.Difference) {
                drawPath(body, Look.Line, part(tank.time, tank.broken, 0.3).toFloat(), Stroke(1f))
            }
            clipPath(body) { for (hole in tank.holes) drawBreak(tank, hole, width, wet = false) }
            for (hole in tank.holes) {
                drawLeak(tank, hole, width)
                drawChips(tank, hole, width)
            }
        }
    }

    /** The water, and [words] where it covers them. [dim] from 0 to 1 takes its brightness away. */
    fun DrawScope.drawWater(tank: Tank, dim: Float, words: DrawScope.() -> Unit) {
        val color = lerp(Look.Ink, Look.Raised, dim)
        shapeBody()
        if (tank.done && !tank.isBroken) {
            inTank { drawPath(body, color) }
            words()
            return
        }
        inTank {
            val width = size.width / density
            val high = size.height / density
            for (levels in listOf(tank.back, tank.h)) {
                val paint = if (levels === tank.h) color else BACK
                outline(tank, levels, width, high)
                clipPath(body) { drawPath(surface, paint) }
                // Above the rim there is no wall; there the water holds itself.
                clipRect(-20f, -high - 80f, width + 20f, -high) { drawPath(raised, paint) }
            }
            for (drop in tank.drops) {
                val alpha = if (drop.over) ((drop.y + Tank.SPILL_DEPTH) / 60).coerceIn(0.0, 1.0).toFloat() else 1f
                val x = (drop.x / tank.width).toFloat() * width
                drawDrop(if (tank.flipped) width - x else x, -drop.y.toFloat(), drop.r.toFloat(), drop.vy, 500f, alpha)
            }
            if (tank.isBroken) clipPath(body) {
                clipPath(surface) { for (hole in tank.holes) drawBreak(tank, hole, width, wet = true) }
            }
        }
        // The words have their own coordinates, so the outline goes to theirs.
        val px = density
        withTransform({
            translate(0f, size.height)
            scale(px, px, Offset.Zero)
            clipPath(body)
            clipPath(surface)
            scale(1 / px, 1 / px, Offset.Zero)
            translate(0f, -size.height)
        }) { words() }
    }

    private fun outline(tank: Tank, raw: DoubleArray, width: Float, high: Float) {
        val count = raw.size
        val levels = DoubleArray(count) { min(raw[if (tank.flipped) count - 1 - it else it], tank.height + tank.room) }
        repeat(3) {
            var before = levels[0]
            for (i in 1 until count - 1) {
                val own = levels[i]
                levels[i] = (before + 2 * own + levels[i + 1]) / 4
                before = own
            }
        }
        val step = width / count
        fun trace(path: Path, y: (Int) -> Float) {
            path.rewind()
            path.moveTo(0f, 0f)
            path.lineTo(0f, -y(0))
            for (i in 0 until count - 1) path.quadraticTo((i + 0.5f) * step, -y(i), (i + 1) * step, -(y(i) + y(i + 1)) / 2)
            path.lineTo(width, -y(count - 1))
            path.lineTo(width, 0f)
            path.close()
        }
        val tall = high / tank.height
        trace(surface) { (levels[it] * tall).toFloat() }
        trace(raised) {
            val edge = min(it + 0.5f, count - 0.5f - it) * step - CORNER
            val over = (levels[it] * tall - high).toFloat()
            // Below the rim it is the same line as the surface, so that the two meet without a step.
            high + if (over > 0) over * sqrt((edge / 14).coerceIn(0f, 1f)) else over
        }
    }

    /** From inwards of the wall of [hole] to a place on the card. */
    private fun across(inwards: Double, width: Float, hole: Hole, tank: Tank) =
        if (hole.far != tank.flipped) width - inwards.toFloat() else inwards.toFloat()

    private fun grey(from: Int, to: Int, k: Double) = (from + (to - from) * k).toInt().let { Color(it, it, it) }

    private fun DrawScope.polygon(spots: List<Spot>, color: Color, stroke: Float = 0f) {
        shape.rewind()
        spots.forEachIndexed { i, spot ->
            if (i == 0) shape.moveTo(spot.x.toFloat(), spot.y.toFloat()) else shape.lineTo(spot.x.toFloat(), spot.y.toFloat())
        }
        shape.close()
        drawPath(shape, color, style = if (stroke == 0f) Fill else Stroke(stroke, join = StrokeJoin.Round))
    }

    /** Drawn twice: dark on dark where the tank is empty, and in light greys over the water. */
    private fun DrawScope.drawBreak(tank: Tank, hole: Hole, width: Float, wet: Boolean) {
        val near = part(tank.time, hole.from - 0.03, 0.05).toFloat()
        val run = part(tank.time, hole.from, 0.16)
        if (near == 0f) return
        val glass = hole.glass
        val way = if (hole.far != tank.flipped) -1f else 1f
        withTransform({
            translate(across(hole.inset, width, hole, tank), -hole.y.toFloat())
            // From here on x runs into the glass and y up.
            scale(way * (0.6f + 0.4f * near), -(0.6f + 0.4f * near), Offset.Zero)
            rotate(Math.toDegrees(hole.tilt).toFloat(), Offset.Zero)
        }) {
            for (splinter in glass.splinters) {
                val tone = splinter.tone
                polygon(splinter.corners, if (wet) grey(196, 240, tone) else grey(25, 52, tone * tone))
                polygon(splinter.corners, if (wet) grey(150, 200, tone) else grey(48, 78, tone), 0.35f)
            }
            polygon(glass.opening, if (wet) Look.Ink else Look.Ground)
            // The rim of the opening is the thickness of the glass, lit from above.
            for ((a, b) in glass.opening.zipWithNext()) {
                val up = (0.5 - (a.y + b.y) / (4 * hole.r)).coerceIn(0.0, 1.0)
                drawLine(
                    if (wet) grey(70, 150, up) else grey(86, 150, up),
                    Offset(a.x.toFloat(), a.y.toFloat()), Offset(b.x.toFloat(), b.y.toFloat()), 0.7f,
                )
            }
            if (run > 0) for (line in glass.cracks) polygon(tapered(line, run), if (wet) grey(92, 92, 0.0) else grey(80, 80, 0.0))
        }
    }

    /** The first part of [line], as far as it has [run], thinning out to a point. */
    private fun tapered(line: List<Spot>, run: Double): List<Spot> {
        val steps = (line.size - 1) * run
        val thick = if (line.size > 2) 0.42 else 0.26
        val left = ArrayList<Spot>()
        val right = ArrayList<Spot>()
        for (k in 0..ceil(steps).toInt().coerceAtMost(line.size - 1)) {
            val from = line[max(0, k - 1)]
            val to = line[max(1, k)]
            val t = if (k == 0) 0.0 else min(1.0, steps - (k - 1))
            val length = hypot(to.x - from.x, to.y - from.y).coerceAtLeast(1e-6)
            val half = thick * (1 - min(k.toDouble(), steps) / (line.size - 1)) / length
            val x = from.x + (to.x - from.x) * t
            val y = from.y + (to.y - from.y) * t
            left += Spot(x - (to.y - from.y) * half, y + (to.x - from.x) * half)
            right += Spot(x + (to.y - from.y) * half, y - (to.x - from.x) * half)
        }
        return left + right.asReversed()
    }

    private fun DrawScope.drawDrop(x: Float, y: Float, r: Float, speed: Double, stretch: Float, alpha: Float) {
        val tall = r * (1 + min(0.7f, abs(speed).toFloat() / stretch))
        drawOval(Look.Ink, Offset(x - r, y - tall), Size(r * 2, tall * 2), alpha)
    }

    /**
     * A stream is smooth where it leaves. Swellings on it grow as it falls, until it comes apart
     * into drops.
     */
    private fun DrawScope.drawLeak(tank: Tank, hole: Hole, width: Float) {
        fun at(parcel: Parcel) = Offset(across(-parcel.x, width, hole, tank), -parcel.y.toFloat())
        fun uneven(parcel: Parcel) = 0.025 * exp(parcel.age * 13)
        fun thick(parcel: Parcel) = (parcel.r * (1 - 0.35 * min(1.0, parcel.age * 2.2)) *
            sqrt(max(0.0, 1 + min(1.0, uneven(parcel)) * cos(parcel.n * 2 * PI / SPAN)))).toFloat()

        var joined = false
        for ((i, parcel) in hole.water.withIndex()) {
            val follows = joined
            joined = false
            val alpha = ((parcel.y + Tank.LEAK_DEPTH) / 200).coerceIn(0.0, 1.0).toFloat()
            val place = at(parcel)
            if (parcel.n < 0) {
                drawDrop(place.x, place.y, (parcel.r * min(1.0, 0.5 + parcel.age * 8)).toFloat(), parcel.vy, 900f, alpha)
            } else if (uneven(parcel) >= 1) {
                if (parcel.n % SPAN == 0) drawDrop(place.x, place.y, parcel.r.toFloat() * 1.15f, parcel.vy, 900f, alpha)
            } else {
                val next = hole.water.getOrNull(i + 1) ?: continue
                if (parcel.last || next.n != parcel.n + 1) continue
                val a = thick(parcel)
                val b = thick(next)
                val end = at(next)
                val along = end - place
                val side = Offset(-along.y, along.x) / along.getDistance().coerceAtLeast(1e-3f)
                shape.rewind()
                shape.moveTo(place.x + side.x * a, place.y + side.y * a)
                shape.lineTo(end.x + side.x * b, end.y + side.y * b)
                shape.lineTo(end.x - side.x * b, end.y - side.y * b)
                shape.lineTo(place.x - side.x * a, place.y - side.y * a)
                shape.close()
                drawPath(shape, Look.Ink, alpha)
                if (!follows) drawCircle(Look.Ink, a, place, alpha) // a round end where it came apart
                drawCircle(Look.Ink, b, end, alpha)
                joined = true
            }
        }
        // The drop that is still gathering at the hole.
        if (hole.held > 0.05) {
            drawCircle(
                Look.Ink, 1.7f * sqrt(min(1.0, hole.held)).toFloat(),
                Offset(across(hole.inset - 0.8, width, hole, tank), -hole.y.toFloat() + 1),
            )
        }
    }

    /** Bits of glass that the water carries out at the first moment. */
    private fun DrawScope.drawChips(tank: Tank, hole: Hole, width: Float) {
        val age = tank.time - hole.from
        if (age <= 0 || age > 0.9) return
        for (chip in hole.glass.chips) {
            val x = across(hole.inset - chip.vx * age, width, hole, tank)
            val y = -(hole.y + chip.y + chip.vy * age - 700 * age * age)
            translate(x, y.toFloat()) {
                shape.rewind()
                chip.shape.forEachIndexed { k, far ->
                    val turn = chip.turn + chip.spin * age + k * 2.1
                    val corner = Offset((cos(turn) * far * chip.size).toFloat(), (sin(turn) * far * chip.size).toFloat())
                    if (k == 0) shape.moveTo(corner.x, corner.y) else shape.lineTo(corner.x, corner.y)
                }
                shape.close()
                drawPath(shape, if (chip.bright) Look.Ink else Look.Quiet, (1 - part(age, 0.45, 0.45)).toFloat())
            }
        }
    }

    private companion object {
        const val CORNER = Tank.CORNER.toFloat()
        const val SPAN = 6
        val BACK = Color(0x6BABABAB)
    }
}
