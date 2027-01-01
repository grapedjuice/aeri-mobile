package io.github.grapedjuice.ytmrs.player

import android.Manifest
import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.RouteInfo
import android.os.Build
import io.github.grapedjuice.ytmrs.link.LinkAddress
import io.github.grapedjuice.ytmrs.player.link.LinkNetworks
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.net.InetAddress
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 37])
class LocalNetworkAccessTest {
    private val app: Context get() = RuntimeEnvironment.getApplication()
    private val cm: ConnectivityManager get() = app.getSystemService(ConnectivityManager::class.java)

    @Before
    fun setUp() {
        val s = shadowOf(cm)
        LinkNetworks.allNetworks(cm).forEach(s::removeNetwork)
    }

    @Test
    fun `an address on a wifi or ethernet subnet needs the local network permission`() {
        val wifi = addNetwork(101, NetworkCapabilities.TRANSPORT_WIFI)
        val ethernet = addNetwork(102, NetworkCapabilities.TRANSPORT_ETHERNET)
        val cell = addNetwork(103, NetworkCapabilities.TRANSPORT_CELLULAR)
        val vpn = addNetwork(201, NetworkCapabilities.TRANSPORT_VPN)
        val s = shadowOf(cm)

        // A route on Wi-Fi narrower than default makes its subnet a local one.
        addRoute(wifi, "192.168.1.0", 24)
        assertTrue(onLocalNetwork(app, LinkAddress("192.168.1.20")))
        assertTrue(onLocalNetwork(app, LinkAddress("192.168.1.20", 26600)))
        assertFalse(onLocalNetwork(app, LinkAddress("192.168.2.20")))

        // VPN and cellular routes, and a default route, don't make an address local.
        addRoute(vpn, "10.8.0.0", 24)
        addRoute(vpn, "0.0.0.0", 0)
        addRoute(cell, "172.16.0.0", 12)
        assertFalse(onLocalNetwork(app, LinkAddress("10.8.0.2")))
        assertFalse(onLocalNetwork(app, LinkAddress("172.16.1.5")))
        assertFalse(onLocalNetwork(app, LinkAddress("8.8.8.8")))

        // An Ethernet address's own prefix counts even without a route.
        setLinkAddresses(ethernet, "10.10.0.9" to 24)
        assertTrue(onLocalNetwork(app, LinkAddress("10.10.0.42")))
        assertFalse(onLocalNetwork(app, LinkAddress("10.11.0.42")))

        // With the local networks gone, nothing is on the local network.
        s.removeNetwork(wifi)
        s.removeNetwork(ethernet)
        assertFalse(onLocalNetwork(app, LinkAddress("192.168.1.20")))
        assertFalse(onLocalNetwork(app, LinkAddress("10.10.0.42")))
    }

    @Test
    fun `with no networks nothing is on the local network`() {
        assertFalse(onLocalNetwork(app, LinkAddress("192.168.1.20")))
    }

    @Test
    fun `the local network permission is asked from Android 17`() {
        val s = shadowOf(app as Application)
        s.denyPermissions(Manifest.permission.ACCESS_LOCAL_NETWORK)
        if (Build.VERSION.SDK_INT >= 37) assertFalse(mayUseLocalNetwork(app)) else assertTrue(mayUseLocalNetwork(app))
        s.grantPermissions(Manifest.permission.ACCESS_LOCAL_NETWORK)
        assertTrue(mayUseLocalNetwork(app))
    }

    private fun addNetwork(id: Int, transport: Int): Network {
        val n = network(id)
        val s = shadowOf(cm)
        s.addNetwork(n, null)
        s.setNetworkCapabilities(n, capsOf(transport))
        return n
    }

    private fun network(id: Int): Network =
        Network::class.java.getDeclaredConstructor(Int::class.javaPrimitiveType).apply { isAccessible = true }.newInstance(id) as Network

    private fun capsOf(vararg transports: Int): NetworkCapabilities {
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

    private fun addRoute(n: Network, host: String, bits: Int) {
        val lp = cm.getLinkProperties(n) ?: LinkProperties()
        // The production RouteInfo constructors run SDK-side validation this Robolectric build
        // does not honour, so add the empty route and set its destination by reflection.
        val route = RouteInfo::class.java.getDeclaredConstructor().newInstance() as RouteInfo
        RouteInfo::class.java.getDeclaredField("mDestination").apply { isAccessible = true }
            .set(route, Class.forName("android.net.IpPrefix")
                .getConstructor(InetAddress::class.java, Int::class.javaPrimitiveType)
                .newInstance(InetAddress.getByName(host), bits))
        val routes = lp.javaClass.getDeclaredField("mRoutes").apply { isAccessible = true }.get(lp) as? java.util.ArrayList<RouteInfo>
            ?: error("no mRoutes")
        routes.add(route)
        shadowOf(cm).setLinkProperties(n, lp)
    }

    private fun setLinkAddresses(n: Network, vararg addresses: Pair<String, Int>) {
        val ctor = Class.forName("android.net.LinkAddress").getConstructor(InetAddress::class.java, Int::class.javaPrimitiveType)
        val list = addresses.map { (host, bits) -> ctor.newInstance(InetAddress.getByName(host), bits) as android.net.LinkAddress }
        val lp = cm.getLinkProperties(n) ?: LinkProperties()
        lp.setLinkAddresses(list)
        shadowOf(cm).setLinkProperties(n, lp)
    }
}
