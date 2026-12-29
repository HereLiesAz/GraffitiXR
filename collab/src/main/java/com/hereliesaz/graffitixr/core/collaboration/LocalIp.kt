package com.hereliesaz.graffitixr.core.collaboration

import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

internal object LocalIp {

    /** What [candidates] needs to know of a network interface. */
    data class Iface(val name: String, val addresses: List<String>, val isUsable: Boolean = true)

    /** Mobile data, VPN and placeholder interfaces: nothing on the same wall can reach these. */
    private val UNREACHABLE = listOf("rmnet", "v4-rmnet", "ccmni", "tun", "ppp", "dummy", "p2p", "clat", "v4-")

    /** Wi-Fi and hotspot first, then wired and USB tethering. */
    private val PREFERRED = listOf(listOf("wlan", "swlan", "ap", "softap"), listOf("eth", "usb", "rndis"))

    /**
     * The IPv4 addresses a co-op guest might reach this device on, best first; empty with none.
     *
     * The default route alone is not enough: on a hotspot, or on a Wi-Fi network with no internet,
     * it is mobile data. So every local interface is offered and the guest tries each.
     */
    fun discover(): List<String> {
        val interfaces = try {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().map { iface ->
                Iface(
                    name = iface.name,
                    addresses = iface.inetAddresses.toList().filterIsInstance<Inet4Address>()
                        .mapNotNull { it.hostAddress },
                    isUsable = iface.isUp && !iface.isLoopback && !iface.isPointToPoint,
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
        return candidates(interfaces, routeAddress())
    }

    fun candidates(interfaces: List<Iface>, routeAddress: String?): List<String> {
        val (excluded, local) = interfaces.partition { iface ->
            !iface.isUsable || UNREACHABLE.any { iface.name.startsWith(it) }
        }
        val ranked = local.sortedBy { iface ->
            PREFERRED.indexOfFirst { group -> group.any { iface.name.startsWith(it) } }
                .let { if (it < 0) PREFERRED.size else it }
        }.flatMap { it.addresses }
        // The route's address is the only clue where interfaces cannot be listed.
        val route = routeAddress?.takeIf { address ->
            !address.startsWith("0.") && !address.startsWith("127.") &&
                excluded.none { address in it.addresses }
        }
        return (ranked + listOfNotNull(route)).filterNot { it.startsWith("127.") }.distinct()
    }

    /** The source address of the default route. Connecting a UDP socket sends no packet. */
    private fun routeAddress(): String? = try {
        DatagramSocket().use { s ->
            s.connect(InetAddress.getByName("8.8.8.8"), 53)
            (s.localAddress as? Inet4Address)?.hostAddress
        }
    } catch (_: Exception) {
        null
    }
}
