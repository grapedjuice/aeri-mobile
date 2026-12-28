package io.github.grapedjuice.ytmrs.player.link

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import io.github.grapedjuice.ytmrs.link.LinkAddress
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.Shadows.shadowOf
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class LinkNetworksTest {
    private val wifi = network(101)
    private val cell = network(102)
    private val vpn = network(201)
    private val caps = mutableMapOf<Network, NetworkCapabilities>()
    private val kinds: (Network) -> LinkNetworks.Kind get() = { n -> LinkNetworks.kind(caps[n]) }

    @Before
    fun setUp() {
        val cm = cm()
        LinkNetworks.allNetworks(cm).forEach { shadowOf(cm).removeNetwork(it) }
        caps[wifi] = capsOf(NetworkCapabilities.TRANSPORT_WIFI)
        caps[cell] = capsOf(NetworkCapabilities.TRANSPORT_CELLULAR)
        caps[vpn] = capsOf(NetworkCapabilities.TRANSPORT_VPN)
    }

    private fun cm(): ConnectivityManager = RuntimeEnvironment.getApplication().getSystemService(ConnectivityManager::class.java)

    private fun capsOf(vararg transports: Int): NetworkCapabilities {
        val b = Class.forName("android.net.NetworkCapabilities\$Builder").getConstructor().newInstance()
        val add = b.javaClass.getMethod("addTransportType", Int::class.javaPrimitiveType)
        for (t in transports) add.invoke(b, t)
        return b.javaClass.getMethod("build").invoke(b) as NetworkCapabilities
    }

    @Test
    fun requestHearsWifiEthernetMobileDataAndVpns() {
        val r = LinkNetworks.request()
        assertEquals(emptyList(), r.getTransportTypes().toList())
        assertFalse(r.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN))
        // Not narrowed to one transport or to INTERNET: VPNs, Wi-Fi and mobile data all satisfy it.
        assertTrue(r.canBeSatisfiedBy(capsOf(NetworkCapabilities.TRANSPORT_VPN)))
        assertTrue(r.canBeSatisfiedBy(capsOf(NetworkCapabilities.TRANSPORT_WIFI)))
        assertTrue(r.canBeSatisfiedBy(capsOf(NetworkCapabilities.TRANSPORT_CELLULAR)))
        assertFalse(r.canBeSatisfiedBy(null))
    }

    @Test
    fun sessionsStayUpOnLocalNetworksAndOnVpnsEvenOverMobileData() {
        assertTrue(LinkNetworks.keepsLine(LinkNetworks.kind(caps[wifi])))
        assertTrue(LinkNetworks.keepsLine(LinkNetworks.kind(caps[vpn])))
        assertFalse(LinkNetworks.keepsLine(LinkNetworks.kind(caps[cell])))
        assertFalse(LinkNetworks.keepsLine(LinkNetworks.kind(null)))

        val cm = cm()
        val s = shadowOf(cm)
        for ((n, c) in caps) {
            s.addNetwork(n, null)
            s.setNetworkCapabilities(n, c)
        }
        // Wi-Fi, cellular and a VPN: the VPN and Wi-Fi keep it up, cellular alone does not.
        assertEquals(setOf(wifi, vpn), LinkNetworks.usable(cm).toSet())
        s.removeNetwork(wifi)
        assertEquals(listOf(vpn), LinkNetworks.usable(cm))
        s.removeNetwork(vpn)
        assertTrue(LinkNetworks.usable(cm).isEmpty())
        assertTrue(LinkNetworks.usable(null).isEmpty())
    }

    @Test
    fun withoutAVpnAndroidsRoutingIsEnough() {
        assertEquals(listOf(null), LinkNetworks.paths(listOf(wifi, cell), wifi, kinds))
        assertEquals(listOf(null), LinkNetworks.paths(listOf(cell), cell, kinds))
        assertEquals(listOf(null), LinkNetworks.paths(emptyList(), null, kinds))
    }

    @Test
    fun withAVpnBothTheTunnelAndTheLocalNetworkAreReachable() {
        // VPN is the default network (full or split tunnel): unbound sockets go through Android's routing (VPN for tunnel
        // addresses), and Wi-Fi-bound ones still reach a LAN computer that the tunnel would swallow.
        assertEquals(listOf(null, wifi), LinkNetworks.paths(listOf(wifi, vpn), vpn, kinds))
        // VPN over mobile data: only the unbound socket is needed; there is no local network to bypass the tunnel with.
        assertEquals(listOf(null), LinkNetworks.paths(listOf(cell, vpn), vpn, kinds))
        // VPN up alongside Wi-Fi, but not the default network (split-tunnel or per-app): try the VPN bound too.
        assertEquals(listOf(null, vpn), LinkNetworks.paths(listOf(wifi, cell, vpn), wifi, kinds))
        // A VPN network listed twice is bound at most once.
        assertEquals(listOf(null, vpn), LinkNetworks.paths(listOf(vpn, wifi, vpn), wifi, kinds))
        // Both Wi-Fi and the VPN are bound (and each once) when mobile data is the default.
        assertEquals(listOf(null, vpn, wifi), LinkNetworks.paths(listOf(cell, vpn, wifi, wifi), cell, kinds))
    }

    @Test
    fun vpnAddressesAreNearWhenRoutesGoThroughThem() {
        val routes = listOf("10.8.0.0" to 24, "192.168.1.0" to 24, "0.0.0.0" to 0, null to 0)
        assertTrue(LinkNetworks.near(LinkAddress("10.8.0.42"), routes))
        assertTrue(LinkNetworks.near(LinkAddress("192.168.1.7"), routes))
        assertFalse(LinkNetworks.near(LinkAddress("100.64.0.9"), routes))
        // A default route (/0) does not make public addresses "near".
        assertFalse(LinkNetworks.near(LinkAddress("8.8.8.8"), routes))
    }

    private companion object {
        fun network(id: Int): Network {
            val ctor = Network::class.java.getDeclaredConstructor(Int::class.javaPrimitiveType)
            ctor.isAccessible = true
            return ctor.newInstance(id) as Network
        }
    }
}
