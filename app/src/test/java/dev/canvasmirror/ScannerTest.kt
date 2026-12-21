package dev.canvasmirror

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket

class ScannerTest {
    private fun ip(vararg parts: Int) = parts.map { it.toByte() }.toByteArray()

    @After fun tearDown() {
        Scanner.hosts = { emptySet() }
    }

    @Test fun `covers the network without itself and the reserved addresses`() {
        val hosts = Scanner.neighbours(ip(192, 168, 43, 7), 24)
        assertEquals(253, hosts.size)
        assertEquals("192.168.43.1", hosts.first())
        assertEquals("192.168.43.254", hosts.last())
        assertFalse("192.168.43.7" in hosts)
    }

    @Test fun `stays close in large networks and exact in small ones`() {
        val large = Scanner.neighbours(ip(172, 16, 200, 9), 16)
        assertEquals(253, large.size)
        assertTrue(large.all { it.startsWith("172.16.200.") })
        assertEquals(listOf("192.168.1.129", "192.168.1.130"), Scanner.neighbours(ip(192, 168, 1, 131), 29).take(2))
        assertEquals(5, Scanner.neighbours(ip(192, 168, 1, 131), 29).size)
        assertEquals(emptyList<String>(), Scanner.neighbours(ip(192, 168, 1, 131), 32))
    }

    @Test fun `leaves mobile data and tunnels alone`() {
        for (name in listOf("wlan0", "ap0", "swlan0", "eth0", "rndis0", "ap_br_swlan0", "ap_br_wlan2", "br0")) assertTrue(name, Scanner.isLocal(name))
        for (name in listOf("rmnet0", "rmnet_data1", "ccmni0", "tun0", "ppp0", "wg0", "lo", "apcli_x")) {
            assertFalse(name, Scanner.isLocal(name))
        }
    }

    @Test fun `distrusts a network where everything answers`() {
        ServerSocket(0, 200, InetAddress.getByName("0.0.0.0")).use { server ->
            Scanner.port = server.localPort
            Scanner.hosts = { (1..3).map { "127.0.0.$it" }.toSet() }
            assertEquals(3, runBlocking { Scanner.search(emptyList()) }.answering.size)
            Scanner.hosts = { (1..40).map { "127.0.0.$it" }.toSet() }
            val crowd = runBlocking { Scanner.search(emptyList()) }
            assertEquals(Nearby(searched = true, crowded = true), crowd)
            assertEquals(null, crowd.answers("127.0.0.1"))
        }
    }
}
