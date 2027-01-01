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
@Config(sdk = [28, 30, 37])
class LinkNetworksTest {
    private val wifi = network(101)
    private val cell = network(102)
    private val vpn = network(201)
    private val ethernet = network(103)
    private val caps = mutableMapOf<Network, NetworkCapabilities>()
    private val kinds: (Network) -> LinkNetworks.Kind get() = { n -> LinkNetworks.kind(caps[n]) }

    @Before
    fun setUp() {
        val cm = cm()
        LinkNetworks.allNetworks(cm).forEach { shadowOf(cm).removeNetwork(it) }
        caps[wifi] = capsOf(NetworkCapabilities.TRANSPORT_WIFI)
        caps[cell] = capsOf(NetworkCapabilities.TRANSPORT_CELLULAR)
        caps[vpn] = capsOf(NetworkCapabilities.TRANSPORT_VPN)
        caps[ethernet] = capsOf(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    private fun cm(): ConnectivityManager = RuntimeEnvironment.getApplication().getSystemService(ConnectivityManager::class.java)

    private fun capsOf(vararg transports: Int): NetworkCapabilities {
        // Builder only exists from Android 10; Android 9's NetworkCapabilities has addTransportType itself.
        try {
            val target = Class.forName("android.net.NetworkCapabilities\$Builder").getConstructor().newInstance()
            val add = target.javaClass.getMethod("addTransportType", Int::class.javaPrimitiveType)
            for (t in transports) add.invoke(target, t)
            return target.javaClass.getMethod("build").invoke(target) as NetworkCapabilities
        } catch (_: ClassNotFoundException) {
            val c = NetworkCapabilities()
            val legacyAdd = c.javaClass.getMethod("addTransportType", Int::class.javaPrimitiveType)
            for (t in transports) legacyAdd.invoke(c, t)
            return c
        }
    }

    @Test
    fun requestHearsWifiEthernetMobileDataAndVpns() {
        val r = LinkNetworks.request()
        val nc = NetworkRequestField.get(r) as NetworkCapabilities
        assertFalse(nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
        assertFalse(nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR))
        assertFalse(nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN))
        assertFalse(r.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))
        assertFalse(r.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN))
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            val unwanted = runCatching { nc.javaClass.getMethod("getForbiddenCapabilities").invoke(nc) as IntArray }
                .getOrElse { nc.javaClass.getMethod("getUnwantedCapabilities").invoke(nc) as IntArray }
            assertFalse(28 in unwanted)
        }
        // Not narrowed to one transport or to INTERNET: VPNs, Wi-Fi and mobile data all satisfy it.
        val fits = runCatching { r.javaClass.getMethod("canBeSatisfiedBy", NetworkCapabilities::class.java) }.getOrNull()
        if (fits != null) {
            assertTrue(fits.invoke(r, capsOf(NetworkCapabilities.TRANSPORT_VPN)) as Boolean)
            assertTrue(fits.invoke(r, capsOf(NetworkCapabilities.TRANSPORT_WIFI)) as Boolean)
            assertTrue(fits.invoke(r, capsOf(NetworkCapabilities.TRANSPORT_CELLULAR)) as Boolean)
        }
    }

    @Test
    fun sessionsStayUpOnLocalNetworksAndOnVpnsEvenOverMobileData() {
        assertTrue(LinkNetworks.keepsLine(LinkNetworks.kind(caps[wifi])))
        assertTrue(LinkNetworks.keepsLine(LinkNetworks.kind(caps[vpn])))
        assertTrue(LinkNetworks.keepsLine(LinkNetworks.kind(caps[ethernet])))
        assertFalse(LinkNetworks.keepsLine(LinkNetworks.kind(caps[cell])))
        assertFalse(LinkNetworks.keepsLine(LinkNetworks.kind(null)))

        val cm = cm()
        val s = shadowOf(cm)
        for ((n, c) in caps) {
            s.addNetwork(n, null)
            s.setNetworkCapabilities(n, c)
        }
        // Wi-Fi, Ethernet and a VPN keep it up; cellular alone does not.
        assertEquals(setOf(wifi, ethernet, vpn), LinkNetworks.usable(cm).toSet())
        s.removeNetwork(wifi)
        assertEquals(listOf(ethernet, vpn), LinkNetworks.usable(cm))
        s.removeNetwork(ethernet)
        assertEquals(listOf(vpn), LinkNetworks.usable(cm))
        s.removeNetwork(vpn)
        assertTrue(LinkNetworks.usable(cm).isEmpty())
        assertTrue(LinkNetworks.usable(null).isEmpty())
    }

    @Test
    fun withoutAVpnTheLocalNetworkIsBoundTooWhenItIsNotTheDefault() {
        // Phone prefers mobile data (Wi-Fi has no internet): Wi-Fi and Ethernet are tried bound as well.
        assertEquals(listOf(null, wifi), LinkNetworks.paths(listOf(wifi, cell), cell, kinds))
        assertEquals(listOf(null, wifi, ethernet), LinkNetworks.paths(listOf(wifi, ethernet, cell), cell, kinds))
        // Wi-Fi already is the default network: the unbound socket goes there.
        assertEquals(listOf(null), LinkNetworks.paths(listOf(wifi, cell), wifi, kinds))
        assertEquals(listOf(null), LinkNetworks.paths(listOf(cell), cell, kinds))
        assertEquals(listOf(null), LinkNetworks.paths(emptyList(), null, kinds))
    }

    @Test
    fun withAVpnBothTheTunnelAndTheLocalNetworkAreReachable() {
        // VPN is the default network (full or split tunnel): unbound sockets go through Android's routing (VPN for tunnel
        // addresses), and Wi-Fi-bound ones still reach a LAN computer that the tunnel would swallow.
        assertEquals(listOf(null, wifi), LinkNetworks.paths(listOf(wifi, vpn), vpn, kinds))
        // VPN over mobile data: only the unbound socket is needed; there is no local network to bind to.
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
        val NetworkRequestField = Class.forName("android.net.NetworkRequest").getField("networkCapabilities")

        fun network(id: Int): Network {
            val ctor = Network::class.java.getDeclaredConstructor(Int::class.javaPrimitiveType)
            ctor.isAccessible = true
            return ctor.newInstance(id) as Network
        }
    }
}
