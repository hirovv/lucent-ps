package dev.canvasmirror

import dev.canvasmirror.ps.PsConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket

/** Addresses that accept connections on Photoshop's port. That says nothing about who they are. */
data class Nearby(
    val searching: Boolean = false,
    val searched: Boolean = false,
    val answering: Set<String> = emptySet(),
    /** So much answered that none of it means anything. */
    val crowded: Boolean = false,
) {
    /** Null if unknown. */
    fun answers(address: String) = if (searched && !crowded) address in answering else null
}

/**
 * Looks for Photoshop on the local network by opening and closing connections. It never sends
 * anything: a message is encrypted with a key made from the password, so a stranger who receives
 * one can try to guess the password from it.
 */
object Scanner {
    private const val TIMEOUT = 400
    private const val AT_ONCE = 64

    /** More answers than this come from something that accepts everything, such as some VPNs. */
    internal const val PLAUSIBLE = 16

    /** Local networks only. Mobile data has private addresses too, but other people are on it. */
    private val LOCAL = listOf(
        "wlan", "swlan", "wifi", "eth", "usb", "rndis", "ncm",
        "ap", "softap", "ap_br_wlan", "ap_br_swlan", "br", // hotspots
    )

    internal var port = PsConnection.DEFAULT_PORT
    internal var hosts: () -> Set<String> = ::localHosts

    /** Checks the local networks, and the [known] addresses wherever they are. */
    suspend fun search(known: List<String>): Nearby = withContext(Dispatchers.IO.limitedParallelism(AT_ONCE)) {
        val local = runCatching { hosts() }.getOrDefault(emptySet()).map { Address(it, port) }
        val answers = coroutineScope {
            (local + known.mapNotNull(Address::parse)).distinct()
                .map { async { it.takeIf(::answers) } }.awaitAll().filterNotNull()
        }
        if (answers.size > PLAUSIBLE) Nearby(searched = true, crowded = true)
        else Nearby(searched = true, answering = answers.map { it.toString() }.toSet())
    }

    private fun answers(address: Address) = runCatching {
        Socket().use { it.connect(InetSocketAddress(address.host, address.port), TIMEOUT) }
    }.isSuccess

    private fun localHosts(): Set<String> =
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { it.isUp && !it.isLoopback && !it.isPointToPoint && isLocal(it.name) }
            .flatMap { it.interfaceAddresses }
            .flatMap { entry ->
                val own = entry.address as? Inet4Address
                if (own == null || !own.isSiteLocalAddress) emptyList()
                else neighbours(own.address, entry.networkPrefixLength.toInt())
            }.toSet()

    internal fun isLocal(name: String) = LOCAL.any { name.startsWith(it) && name.drop(it.length).all(Char::isDigit) }

    /** Everyone else in the network of [own], or in its 256 addresses if the network is larger. */
    internal fun neighbours(own: ByteArray, prefix: Int): List<String> {
        val address = own.fold(0) { sum, byte -> (sum shl 8) or (byte.toInt() and 0xff) }
        val bits = (32 - prefix.coerceIn(24, 32))
        val first = address shr bits shl bits
        return (1 until (1 shl bits) - 1).map { first + it }.filter { it != address }
            .map { ip -> listOf(24, 16, 8, 0).joinToString(".") { (ip ushr it and 0xff).toString() } }
    }
}
