package dev.canvasmirror.ui

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/** How far [time] is into a stretch that starts at [from]: 0 before, 1 after. */
internal fun part(time: Double, from: Double, length: Double) = ((time - from) / length).coerceIn(0.0, 1.0)

internal class Spot(val x: Double, val y: Double)

/** A drop in the air. [over] if it ran over the rim, so that it falls past the tank. */
internal class Drop(var x: Double, var y: Double, val vx: Double, var vy: Double, val r: Double, val over: Boolean)

/** A bit of leaking water; [x] counts outwards from the wall. [n] numbers a stream, and is -1 for a single drop. */
internal class Parcel(var x: Double, var y: Double, val vx: Double, var vy: Double, val r: Double, val n: Int) {
    var age = 0.0
    var last = false
}

internal class Chip(
    val y: Double, val vx: Double, val vy: Double, val size: Double, val turn: Double, val spin: Double,
    val shape: List<Double>, val bright: Boolean,
)

internal class Splinter(val corners: List<Spot>, val tone: Double)

/** Broken glass around a hole at (0, 0), with x inwards and y up. */
internal class Glass(
    val opening: List<Spot>, val splinters: List<Splinter>, val cracks: List<List<Spot>>, val chips: List<Chip>,
)

/** A hole in the wall at the height [y]; on a rounded corner it lies [inset] further in and points down by [tilt]. */
internal class Hole(
    val y: Double, val far: Boolean, val r: Double, val inset: Double, val tilt: Double, val from: Double, val glass: Glass,
) {
    val water = ArrayDeque<Parcel>()
    var held = 0.0
    var next = 0.0
    var count = 0
}

/**
 * Water in a tank, in dp and seconds: the shallow water equations on a line of columns. [h] is the
 * depth of a column and u the speed between two of them, so waves travel, meet and bounce off the
 * walls by themselves. x runs away from the wall where the water wells up; y runs up from the floor.
 */
internal class Tank(
    val width: Double,
    val height: Double,
    private val seconds: Double = FILL,
    private var seed: Int = 7,
    /** How far waves may rise over the rim. */
    val room: Double = 60.0,
    /** Drawn the other way round, with the water coming from the right. */
    val flipped: Boolean = false,
    full: Boolean = false,
) {
    /** Columns of one width in tanks of any width, because the water moves differently on another grid. */
    private val columns = max(24, (width / COLUMN).roundToInt())
    val h = DoubleArray(columns) { if (full) height else 0.0 }
    /** The far side of the surface, which follows a little later. */
    val back = h.copyOf()
    val drops = ArrayList<Drop>()
    var holes = emptyList<Hole>()
        private set
    var time = 0.0
        private set
    /** When the last water came in. */
    var stopped = if (full) 0.0 else Double.NaN
        private set
    var broken = Double.NaN
        private set
    /** Nothing moves any more. */
    var done = full
        private set
    /** Fills evenly and by itself, because nothing runs over from the tank above any more. */
    var alone = false

    val isStopped get() = !stopped.isNaN()
    val isBroken get() = !broken.isNaN()

    private val dx = width / columns
    private val u = DoubleArray(columns + 1)
    private val f = DoubleArray(columns + 1)
    private val c = DoubleArray(columns + 1)
    private val d = DoubleArray(columns + 1)
    private var poured = 0.0
    private var spill = 0.0
    private var splash = 0.0
    private var wall = 0.0
    private var scale = 1.0

    /** Seeded, so that it always looks as it did when it was tuned. */
    private fun random(): Double {
        seed += 0x6D2B79F5
        var t = (seed xor (seed ushr 15)) * (1 or seed)
        t = (t + (t xor (t ushr 7)) * (61 or t)) xor t
        return ((t xor (t ushr 14)).toLong() and 0xffffffffL) / 4294967296.0
    }

    private fun pick(from: Double, to: Double) = from + (to - from) * random()

    private var due = 0.0

    fun advance(by: Double) {
        due += by
        while (due >= STEP) {
            due -= STEP
            if (!done) step(STEP)
        }
    }

    fun fill() {
        h.fill(height)
        back.fill(height)
        u.fill(0.0)
        drops.clear()
        if (!isStopped) stopped = time
        done = true
    }

    private fun step(dt: Double) {
        time += dt
        pour(dt)
        val since = if (isStopped) time - stopped else 0.0
        press(dt)
        // After the pouring, small waves go on for a while. Only at the very end are they brought to rest.
        val rest = 0.4 + AFTER
        flow(dt, if (isBroken) DAMP * 0.7 else DAMP + 1.6 * part(since, 0.0, 0.6) + 5 * part(since, rest, 0.6))
        runOver(dt, since)
        if (isBroken) leak(dt)

        val settle = if (isBroken) 0.0 else part(since, rest + 0.1, 0.5)
        val full = if (isBroken) 0.0 else part(since, 0.35, 0.5)
        val level = h.average()
        for (i in 0 until columns) {
            h[i] += (height - level) * full * 3 * dt // The skin draws back to the rim, the waves stay.
            if (settle > 0) h[i] += (height - h[i]) * (settle * settle * 14 * dt)
            back[i] += (h[i] - back[i]) * dt * 9
        }
        for (drop in drops) {
            drop.vy -= 1300 * dt
            drop.x += drop.vx * dt
            drop.y += drop.vy * dt
        }
        drops.removeAll {
            if (it.over) it.y < -SPILL_DEPTH else it.vy < 0 && (it.x < 0 || it.x > width || it.y < h[column(it.x)])
        }
        if (!isBroken && since > rest + 0.7) {
            h.fill(height)
            back.fill(height)
            u.fill(0.0)
            done = drops.isEmpty()
        }
    }

    private fun column(x: Double) = floor(x / dx).toInt().coerceIn(0, columns - 1)

    /** Wells up along the near wall, steadily and then thinning out. */
    private fun pour(dt: Double) {
        if (isStopped) return
        val total = width * (height + BULGE)
        val q = total / seconds * 1.34 * ((1 - poured / total) / 0.16).coerceIn(0.12, 1.0)
        val wide = if (alone) 1e4 else 9 + 0.25 * h[0]
        fun share(i: Int) = exp(-((i + 0.5) * dx / wide).pow(2))
        var sum = 0.0
        for (i in 0 until columns) sum += share(i)
        for (i in 0 until columns) {
            val add = q * dt / dx * share(i) / sum
            if (add < 1e-7) continue
            h[i] += add
            // Not driven away from the wall faster than it comes.
            if (!alone) u[i + 1] += (PUSH * 0.3 - u[i + 1]) * add / (h[i] + 1)
        }
        poured += q * dt
        if (poured >= total) stopped = time
    }

    /**
     * What the slope of the surface adds to the speeds, into d. In water this deep, short waves are
     * slower than long ones, so a steep front breaks up into a train of waves (the Boussinesq term):
     * (1 - k d2/dx2) d = slope. Its full strength would leave only one slow swell in a tank this small.
     */
    private fun press(dt: Double) {
        val g = SPEED * SPEED / height
        val k = RIPPLE * 0.06 * min(height, h.average()).pow(2) / (dx * dx)
        c[0] = 0.0
        d[0] = 0.0
        for (i in 1 until columns) {
            val m = 1 + 2 * k + k * c[i - 1]
            c[i] = -k / m
            d[i] = (-g * (h[i] - h[i - 1]) / dx * dt + k * d[i - 1]) / m
        }
        d[columns] = 0.0
        for (i in columns - 1 downTo 1) d[i] -= c[i] * d[i + 1]
    }

    private fun flow(dt: Double, drag: Double) {
        for (i in 1 until columns) {
            val a = h[i - 1]
            val b = h[i]
            if (a < 0.02 && b < 0.02) {
                f[i] = 0.0
                continue
            }
            val v = u[i]
            val carried = if (v > 0) v * (v - u[i - 1]) / dx else v * (u[i + 1] - v) / dx
            var w = v + d[i] + dt * (-carried + 90 * (u[i + 1] - 2 * v + u[i - 1]) / (dx * dx))
            val depth = if (w > 0) a else b
            w /= 1 + dt * (drag + 0.02 * abs(w) / (depth + 2))
            f[i] = if (depth < 0.02) 0.0 else w.coerceIn(-1500.0, 1500.0)
        }
        for (i in 1 until columns) u[i] = f[i]
        for (i in 1 until columns) f[i] = u[i] * if (u[i] > 0) h[i - 1] else h[i]
        // Waves break: what is too steep or too high tumbles down to its neighbours.
        val top = minOf(h.average() + CREST, height + CREST * 0.45, height + room * 0.5)
        for (i in 1 until columns) {
            val slope = (h[i] - h[i - 1]) / dx
            val steep = abs(slope)
            val high = ((max(h[i], h[i - 1]) - top) / 4).coerceIn(0.0, 1.0)
            f[i] -= sign(slope) * min(3000 * max(0.0, steep - 0.8) + high * 5000 * steep, 5000 * steep)
        }
        f[0] = 0.0
        f[columns] = 0.0
        for (i in 0 until columns) h[i] = max(0.0, h[i] - dt * (f[i + 1] - f[i]) / dx)
    }

    /** Surface tension holds a little more than the tank does. What is beyond runs over the far wall. */
    private fun runOver(dt: Double, since: Double) {
        val holds = height + max(if (since > 0.9) 3.0 else 0.0, BULGE * 0.75 * (1 - part(since, 0.35, 0.5)))
        var end = 0.0
        for (i in columns - 4 until columns) end += h[i] / 4
        if (end > holds) {
            val out = min((end - holds) * 0.5, (end - holds).pow(1.5) * 6 * dt)
            for (i in columns - 4 until columns) h[i] = max(0.0, h[i] - out)
            spill += min(out * 4 * dx * 0.075, dt * 32)
            if (spill > 1) {
                spill -= 1
                add(Drop(width + 1, height + pick(0.0, 2.0), pick(14.0, 48.0), pick(10.0, 50.0), pick(1.0, 2.3), true))
            }
        }
        // A front that hits the far wall throws up some drops.
        val rise = (end - wall) / dt
        wall = end
        if (rise > 180 && end < height * 1.2) {
            splash += dt * rise * 0.12
            if (splash > 1) {
                splash = 0.0
                add(Drop(width - pick(3.0, 11.0), end, pick(-140.0, -20.0), pick(90.0, 260.0), pick(0.8, 2.0), false))
            }
        }
    }

    private fun add(drop: Drop) {
        if (drops.size < 60) drops += drop
    }

    /** Someone tapped at [x]: the walls give way, the highest hole first. */
    fun crack(x: Double) {
        if (isBroken) return
        broken = time
        if (!isStopped) stopped = time
        done = false
        val places = HOLES.sortedByDescending { it.y }
        holes = places.mapIndexed { i, place ->
            val y = if (place.y > CORNER) place.y * height / 76 else place.y
            // The corners are rounded, so a low hole is on the curve and faces down a little.
            val below = max(0.0, CORNER - y)
            val inset = CORNER - sqrt(CORNER * CORNER - below * below)
            val tilt = asin(below / CORNER)
            val nearWords = place.far == flipped
            Hole(y, place.far, place.r, inset, tilt, time + 0.06 + i * 0.11, shatter(place.r, if (nearWords) 13.0 else 24.0))
        }
        // How much each hole lets out, so that a full tank takes about as long as it should.
        var level = height
        var needed = 0.0
        while (level > holes.last().y + 1 && needed < 5_000) {
            level -= holes.sumOf { outflow(level, it) } / width * 0.05
            needed += 0.05
        }
        scale = needed / DRAIN
        // The tap itself pushes the water aside.
        for (i in 1 until columns) {
            val away = (i * dx - x) / 26
            u[i] += 85 * away * exp(-away * away)
        }
    }

    private fun covered(level: Double, hole: Hole) = ((level - hole.y + hole.r) / (2 * hole.r)).coerceIn(0.0, 1.0)

    /** Torricelli: the speed comes from the depth of the water over the part of the hole that is under water. */
    private fun speed(level: Double, hole: Hole) =
        sqrt(2 * GRAVITY * max(0.0, level - (hole.y - hole.r + covered(level, hole) * hole.r)))

    private fun outflow(level: Double, hole: Hole) = covered(level, hole) * 2 * hole.r * speed(level, hole) * 0.6

    private fun leak(dt: Double) {
        for (hole in holes) {
            if (time < hole.from) continue
            val cells = if (hole.far) columns - REACH until columns else 0 until REACH
            val level = cells.sumOf { h[it] } / REACH
            val open = part(time, hole.from, 0.18)
            val out = outflow(level, hole) * open * scale * dt / (REACH * dx)
            for (i in cells) h[i] = max(0.0, h[i] - out)

            val strength = covered(level, hole) * min(1.0, speed(level, hole) / 150) * open
            if (strength > 0.16) {
                // A running stream, as a row of small parcels that each keep the speed they left with.
                if (time >= hole.next) {
                    hole.next = time + 0.008
                    val v = 5 + speed(level, hole) * JET
                    hole.water += Parcel(
                        -hole.inset, hole.y, v * cos(hole.tilt), -v * sin(hole.tilt), hole.r * sqrt(strength), hole.count++,
                    )
                }
            } else {
                hole.water.lastOrNull()?.last = true
                if (strength > 0.004) {
                    // Too little for a stream: it gathers at the hole and falls in drops, further and further apart.
                    hole.held += strength * 60 * dt
                    if (hole.held > 1) {
                        hole.held = 0.0
                        hole.water += Parcel(1.5 - hole.inset, hole.y - 1, 4.0, 0.0, 1.7, -1)
                    }
                } else {
                    hole.held = max(0.0, hole.held - dt)
                }
            }
            for (parcel in hole.water) {
                parcel.vy -= GRAVITY * dt
                parcel.x += parcel.vx * dt
                parcel.y += parcel.vy * dt
                parcel.age += dt
            }
            while (hole.water.isNotEmpty() && hole.water.first().y < -LEAK_DEPTH) hole.water.removeFirst()
        }
        // Below the lowest hole there is only a film left, which dries up.
        val film = holes.last().y + 2
        val mean = h.average()
        if (mean < film) for (i in 0 until columns) h[i] *= 1 - (0.6 + 3.6 * (1 - mean / film)) * dt
        if (h.max() < 0.3 && time > holes.last().from + 0.3) {
            h.fill(0.0)
            back.fill(0.0)
            done = drops.isEmpty() && holes.all { it.water.isEmpty() }
            // One last drop may stay where it is.
        }
    }

    /**
     * A broken place in the glass, seen from the front: an opening with uneven edges, a ring of
     * splinters that catch the light differently, and a few cracks that run on and thin out.
     * Nothing reaches further in than [room], where the words are.
     */
    private fun shatter(r: Double, room: Double): Glass {
        class Ray(val turn: Double, val inner: Double, val outer: Double)

        val rays = List(RAYS + 1) { i ->
            val edge = i == 0 || i == RAYS
            val turn = -PI / 2 + PI * (i + if (edge) 0.0 else pick(-0.3, 0.3)) / RAYS
            // Openings are taller than deep. Splinters differ in length, but not by turns, which would make a star.
            val inner = r * if (edge) 1.5 else pick(0.95, 1.5)
            val length = if (edge) pick(3.0, 6.5) else SPLINTERS[(random() * SPLINTERS.size).toInt()] + pick(-0.5, 0.5)
            Ray(turn, inner, inner + length)
        }
        fun at(turn: Double, far: Double) = Spot(min(room, cos(turn) * far), sin(turn) * far)

        val splinters = (0 until RAYS).flatMap { i ->
            val pi = at(rays[i].turn, rays[i].inner)
            val po = at(rays[i].turn, rays[i].outer)
            val qi = at(rays[i + 1].turn, rays[i + 1].inner)
            val qo = at(rays[i + 1].turn, rays[i + 1].outer)
            // Split along alternating diagonals into triangles, as glass breaks.
            val pair = if (i % 2 == 1) listOf(listOf(pi, po, qi), listOf(po, qo, qi)) else listOf(listOf(pi, po, qo), listOf(pi, qo, qi))
            pair.map { Splinter(it, random()) }
        }
        val cracks = ArrayList<List<Spot>>()
        for (i in if (room > 20) listOf(1, 3, 5, 6) else listOf(1, 5, 6)) {
            var turn = rays[i].turn
            val length = pick(7.0, 13.0) * if (room > 20) 1.25 else 0.6 + 0.5 * abs(sin(turn))
            val line = arrayListOf(at(turn, rays[i].outer))
            fun on(from: Spot, turn: Double, by: Double) =
                Spot((from.x + cos(turn) * by).coerceIn(0.5, room), from.y + sin(turn) * by)
            repeat(3) {
                turn += pick(-0.38, 0.38)
                line += on(line.last(), turn, length / 3)
            }
            cracks += line
            // One side branch, thinner and shorter.
            if (i == 1 || i == 5) cracks += listOf(line[1], on(line[1], turn + if (random() < 0.5) -0.75 else 0.75, length * 0.42))
        }
        val chips = List(5) {
            Chip(
                pick(-r, r), pick(35.0, 150.0), pick(-10.0, 130.0), pick(1.1, 2.6), pick(0.0, 6.0), pick(-14.0, 14.0),
                listOf(pick(0.7, 1.2), pick(0.5, 1.0), pick(0.6, 1.1)), random() > 0.5,
            )
        }
        return Glass(rays.map { at(it.turn, it.inner) }, splinters, cracks, chips)
    }

    private class Place(val y: Double, val far: Boolean, val r: Double)

    companion object {
        private const val COLUMN = 3.6
        const val CORNER = 18.0
        const val FILL = 2.0
        const val SPILL_DEPTH = 70.0
        const val LEAK_DEPTH = 430.0
        private const val STEP = 0.001
        private const val SPEED = 480.0
        private const val PUSH = 500.0
        private const val DAMP = 1.15
        private const val BULGE = 5.0
        private const val CREST = 18.0
        private const val RIPPLE = 2.0
        private const val AFTER = 2.0
        private const val JET = 0.3
        private const val GRAVITY = 1500.0
        /** Of the streams alone; with the last drops, a full tank is dry after about 7 s. */
        private const val DRAIN = 4.9
        private const val REACH = 5
        private const val RAYS = 7
        private val SPLINTERS = doubleArrayOf(3.4, 5.6, 4.3, 6.2)

        private val HOLES = listOf(Place(8.0, false, 2.6), Place(47.0, true, 2.3), Place(32.0, false, 2.1), Place(18.0, true, 2.5))
    }
}
