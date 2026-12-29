package com.hereliesaz.graffitixr.core.collaboration

import java.net.Inet4Address
import java.net.InetAddress
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** [LocalIp.candidates] picks what the QR advertises; [LocalIp.discover] feeds it this machine's interfaces. */
class LocalIpTest {

    private fun iface(name: String, address: String, usable: Boolean = true) =
        LocalIp.Iface(name, listOf(address), usable)

    @Test
    fun `a hotspot host advertises the hotspot, not the mobile data route`() {
        val found = LocalIp.candidates(
            listOf(iface("rmnet_data0", "10.20.30.40"), iface("ap0", "192.168.43.1")),
            routeAddress = "10.20.30.40",
        )
        assertEquals(listOf("192.168.43.1"), found)
    }

    @Test
    fun `wifi comes first and every local network is offered`() {
        val found = LocalIp.candidates(
            listOf(
                iface("tun0", "10.8.0.2"),
                iface("eth0", "192.168.1.9"),
                iface("wlan0", "192.168.0.7"),
                iface("wlan1", "192.168.5.1", usable = false),
            ),
            routeAddress = "10.8.0.2",
        )
        assertEquals(listOf("192.168.0.7", "192.168.1.9"), found)
    }

    @Test
    fun `the route address stands in when interfaces cannot be listed`() {
        assertEquals(listOf("192.168.0.7"), LocalIp.candidates(emptyList(), "192.168.0.7"))
        assertEquals(emptyList<String>(), LocalIp.candidates(emptyList(), "127.0.0.1"))
    }

    @Test
    fun `discovery reports only usable IPv4 addresses`() {
        LocalIp.discover().forEach { address ->
            val parsed = InetAddress.getByName(address)
            assertTrue(parsed is Inet4Address)
            assertFalse(parsed.isLoopbackAddress)
            assertFalse(parsed.isAnyLocalAddress)
        }
    }
}
