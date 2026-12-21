package dev.canvasmirror.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TankTest {
    private fun Tank.until(limit: Double, each: () -> Unit = {}, condition: () -> Boolean): Double {
        val start = time
        while (!condition()) {
            if (time - start > limit) throw AssertionError("still not after $limit s; level ${h.average()}")
            advance(0.01)
            each()
        }
        return time - start
    }

    @Test fun `fills in two seconds, goes on moving for two more, and comes to rest exactly full`() {
        // From the narrowest phones to the widest column the page allows.
        for (width in listOf(280.0, 347.0, 424.0)) {
            val tank = Tank(width, 76.0)
            var peak = 0.0
            val filled = tank.until(4.0, { peak = maxOf(peak, tank.h.max()) }) { tank.isStopped }
            assertEquals("$width", 2.0, filled, 0.15)
            println("$width rose to $peak in $filled")
            assertTrue("$width rose to $peak", peak in 78.0..115.0)
            tank.advance(1.0)
            val waves = tank.h.max() - tank.h.min()
            assertTrue("$width waves $waves", waves in 0.8..16.0)
            val rest = 1.0 + tank.until(4.0) { tank.done }
            assertEquals("$width", 3.1, rest, 0.5)
            assertTrue(tank.h.all { it == 76.0 })
        }
    }

    @Test fun `leaks through every hole, the highest dries first, and nothing is left`() {
        for (width in listOf(280.0, 347.0, 424.0)) {
            val tank = Tank(width, 76.0, full = true)
            tank.crack(200.0)
            val last = HashMap<Double, Double>()
            val fastest = HashMap<Double, Double>()
            val dry = tank.until(12.0, {
                for (hole in tank.holes) hole.water.lastOrNull()?.takeIf { it.age < 0.02 }?.let {
                    if (it.n >= 0) last[hole.y] = tank.time
                    fastest[hole.y] = maxOf(fastest[hole.y] ?: 0.0, it.vx)
                }
            }) { tank.done }
            println("$width: dry after $dry; streams end $last; fastest $fastest")
            assertEquals("$width", 7.0, dry, 1.2)
            val order = tank.holes.map { it.y }.sortedDescending()
            assertEquals(order, last.entries.sortedBy { it.value }.map { it.key })
            assertTrue(tank.h.all { it == 0.0 })
            assertTrue(tank.holes.all { it.water.isEmpty() })
        }
    }

    @Test fun `can be broken at any moment of filling, and stays broken once`() {
        for (moment in listOf(0.0, 0.05, 0.4, 1.0, 1.9, 2.5, 4.0)) {
            val tank = Tank(347.0, 76.0)
            tank.advance(moment)
            tank.crack(10.0)
            val holes = tank.holes
            tank.until(12.0) { tank.done }
            tank.crack(300.0)
            assertTrue("$moment", tank.done && tank.holes === holes)
        }
    }

    @Test fun `a tank left alone fills without a front`() {
        val tank = Tank(347.0, 76.0, 1.2, room = 7.0, flipped = true)
        tank.alone = true
        tank.until(3.0, { assertTrue(tank.h.max() - tank.h.min() < 3) }) { tank.isStopped }
        tank.until(4.0) { tank.done }
    }
}
