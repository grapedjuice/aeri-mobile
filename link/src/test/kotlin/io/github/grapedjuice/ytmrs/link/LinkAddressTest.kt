package io.github.grapedjuice.ytmrs.link

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LinkAddressTest {
    private fun at(vararg hosts: String) = hosts.map { LinkAddress(it) }

    @Test
    fun aComputerHasTheAddressesFoundAndThoseItLists() {
        assertEquals(at("192.168.1.210", "192.168.86.38"), LinkAddress.all(listOf("192.168.1.210"), "192.168.1.210,192.168.86.38", LinkAddress.PORT))
        // An older one lists none.
        assertEquals(at("192.168.1.210"), LinkAddress.all(listOf("192.168.1.210"), null, LinkAddress.PORT))
        // On the port it says, and only private ones: not public, loopback, link-local, multicast, broadcast or invalid ones.
        assertEquals(
            listOf(LinkAddress("10.0.0.4", 4000), LinkAddress("172.31.0.1", 4000), LinkAddress("172.16.0.1", 4000), LinkAddress("192.168.1.20", 4000)),
            LinkAddress.all(listOf("8.8.8.8", "169.254.3.4"), " 10.0.0.4:99,127.0.0.1,0.0.0.0,224.0.0.1,255.255.255.255,172.32.0.1,172.31.0.1,172.16.0.1,192.168.1.20:99, 172.31.0.1:99,pc.local,,1.2.3", 4000),
        )
    }

    @Test
    fun vpnAndAdvertAddressesOnlyCountWhenTheyArePrivate() {
        // WireGuard's private 10/8 counts; Tailscale's and shared CGNAT 100.64/10 and public endpoints do not.
        assertEquals(
            at("10.8.0.2", "192.168.1.20"),
            LinkAddress.all(listOf("10.8.0.2"), "100.64.0.7,100.127.255.254,203.0.113.9,8.8.8.8,192.168.1.20", LinkAddress.PORT),
        )
        assertEquals(LinkAddress.MOST, LinkAddress.all(emptyList(), (1..30).joinToString(",") { "10.0.0.$it" }, 4000).size)
        assertTrue(LinkAddress.MOST >= 16)
    }

    @Test
    fun privateRangesAreExactlyTheThreeOfThem() {
        for (host in listOf("10.0.0.0", "10.8.0.2", "10.255.255.255", "172.16.0.0", "172.20.1.2", "172.31.255.255", "192.168.0.1", "192.168.255.254")) {
            assertTrue(LinkAddress(host).isPrivate, host)
        }
        for (host in listOf("9.255.255.255", "11.0.0.0", "172.15.255.255", "172.32.0.0", "192.167.255.255", "192.169.0.0", "100.64.0.1", "100.127.255.254", "127.0.0.1", "169.254.1.1", "8.8.8.8", "203.0.113.9")) {
            assertFalse(LinkAddress(host).isPrivate, host)
        }
        assertFalse(LinkAddress("pc.local").isPrivate)
    }

    @Test
    fun theOneThatWorkedIsFirstThenThoseNearby() {
        val all = at("192.168.1.210", "10.0.0.4", "192.168.86.38", "192.168.86.40")
        val near = { a: LinkAddress -> a.within("192.168.86.29", 24) }
        assertEquals(at("192.168.86.38", "192.168.86.40", "192.168.1.210", "10.0.0.4"), LinkAddress.ordered(all, null, near))
        assertEquals(at("10.0.0.4", "192.168.86.38", "192.168.86.40", "192.168.1.210"), LinkAddress.ordered(all, LinkAddress("10.0.0.4"), near))
        assertEquals(all, LinkAddress.ordered(all, null) { false })
        assertEquals(at("10.8.0.2", "192.168.1.210"), LinkAddress.ordered(at("192.168.1.210", "10.8.0.2", "192.168.1.210"), LinkAddress("10.8.0.2")) { false })
    }

    @Test
    fun aNetworkIsAsLongAsItSays() {
        val a = LinkAddress("192.168.86.38")
        assertTrue(a.within("192.168.86.29", 24))
        assertFalse(a.within("192.168.86.29", 28))
        assertTrue(a.within("192.168.80.1", 20))
        assertFalse(a.within("192.168.87.1", 24))
        assertTrue(a.within("192.168.86.38", 32))
        assertFalse(a.within("fe80::1", 64))
    }
}
