package io.github.grapedjuice.ytmrs.player.link

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import io.github.grapedjuice.ytmrs.link.LinkAddress
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.SocketException

/** One of the phone's network interfaces, as far as it matters here. */
internal data class Iface(val name: String, val up: Boolean, val loopback: Boolean, val pointToPoint: Boolean, val addresses: List<Subnet>)

/** An IPv4 address of the phone's, and how many of its first bits the whole network shares. */
internal data class Subnet(val host: String, val prefix: Int) {
    fun has(a: LinkAddress): Boolean = a.within(host, prefix)
}

/** How the socket for one address is to go. */
internal enum class Way { Unbound, Bound, None }

/**
 * The networks the phone makes itself, as its hotspot or a USB or Bluetooth tether. Android
 * gives no Network for those, so they are read from the interfaces.
 */
internal object LinkShared {
    /** Mobile data and tunnels. Some of mobile data's are hidden from apps and hold a private address. */
    private val NOT_SHARED = listOf("rmnet", "ccmni", "ccemni", "cc2mni", "ccinet", "seth_", "v4-", "tun", "ppp", "pdp", "wwan")

    /** The shared networks among [interfaces]; [known] are the ones a Network belongs to. */
    fun of(interfaces: List<Iface>, known: Set<String>): List<Subnet> = interfaces
        .filter { i -> i.up && !i.loopback && !i.pointToPoint && i.name !in known && NOT_SHARED.none { i.name.startsWith(it) } }
        .flatMap { it.addresses }
        .filter { LinkAddress(it.host).home }

    /** What they are now. Not for the main thread. */
    fun read(cm: ConnectivityManager?): List<Subnet> = try {
        if (cm == null) {
            emptyList()
        } else {
            @Suppress("DEPRECATION")
            val known = cm.allNetworks.mapNotNullTo(HashSet()) { n ->
                // One the phone makes for others counts as its own too.
                val own = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM &&
                    cm.getNetworkCapabilities(n)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_LOCAL_NETWORK) == true
                if (own) null else cm.getLinkProperties(n)?.interfaceName
            }
            of(NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().mapNotNull(::iface), known)
        }
    } catch (_: SocketException) {
        emptyList()
    } catch (_: RuntimeException) {
        emptyList()
    }

    private fun iface(i: NetworkInterface): Iface? = try {
        val addresses = i.interfaceAddresses.mapNotNull { a ->
            (a.address as? Inet4Address)?.hostAddress?.let { Subnet(it, a.networkPrefixLength.toInt()) }
        }
        Iface(i.name, i.isUp, i.isLoopback, i.isPointToPoint, addresses)
    } catch (_: SocketException) {
        // Gone while it was read.
        null
    }

    /**
     * How to reach [address]. One in a [shared] network goes by no Network, as there is none for
     * it. Any other goes by the Wi-Fi or cable ([network]); without one it is not dialled, as it
     * would go over mobile data. [pairing] is asked for by hand, so it is tried all the same.
     */
    fun way(address: LinkAddress, shared: List<Subnet>, network: Boolean, pairing: Boolean): Way = when {
        shared.any { it.has(address) } -> Way.Unbound
        network -> Way.Bound
        pairing -> Way.Unbound
        else -> Way.None
    }
}
