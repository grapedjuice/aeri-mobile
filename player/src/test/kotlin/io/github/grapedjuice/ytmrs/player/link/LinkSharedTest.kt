package io.github.grapedjuice.ytmrs.player.link

import io.github.grapedjuice.ytmrs.link.LinkAddress
import org.junit.Assert.assertEquals
import org.junit.Test

class LinkSharedTest {
    private val hotspot = Subnet("192.168.43.1", 24)

    private fun iface(name: String, address: Subnet = hotspot, up: Boolean = true, loopback: Boolean = false, pointToPoint: Boolean = false) =
        Iface(name, up, loopback, pointToPoint, listOf(address))

    @Test
    fun `the hotspot's network is the phone's own`() {
        assertEquals(listOf(hotspot), LinkShared.of(listOf(iface("ap0")), emptySet()))
    }

    @Test
    fun `mobile data, tunnels and what a Network has are not`() {
        val mobile = Subnet("10.20.30.40", 8)
        val others = listOf(
            iface("rmnet_data2", mobile),
            iface("ccmni1", mobile),
            iface("v4-rmnet0", mobile),
            iface("tun0", mobile),
            iface("wlan0", Subnet("192.168.1.7", 24)),
            iface("lo", Subnet("127.0.0.1", 8), loopback = true),
            iface("ap0", up = false),
            iface("usb0", pointToPoint = true),
            iface("eth1", Subnet("100.64.0.9", 24)),
        )
        assertEquals(emptyList<Subnet>(), LinkShared.of(others, setOf("wlan0")))
        assertEquals(emptyList<Subnet>(), LinkShared.of(emptyList(), emptySet()))
    }

    @Test
    fun `one in the hotspot goes by no Network, and nothing else goes without one`() {
        val shared = listOf(hotspot)
        val there = LinkAddress("192.168.43.20")
        val elsewhere = LinkAddress("192.168.1.20")
        for (network in listOf(true, false)) assertEquals(Way.Unbound, LinkShared.way(there, shared, network, pairing = false))
        assertEquals(Way.Bound, LinkShared.way(elsewhere, shared, network = true, pairing = false))
        assertEquals(Way.None, LinkShared.way(elsewhere, shared, network = false, pairing = false))
        assertEquals(Way.None, LinkShared.way(there, emptyList(), network = false, pairing = false))
        assertEquals(Way.Unbound, LinkShared.way(elsewhere, emptyList(), network = false, pairing = true))
        assertEquals(Way.Bound, LinkShared.way(elsewhere, emptyList(), network = true, pairing = true))
    }
}
