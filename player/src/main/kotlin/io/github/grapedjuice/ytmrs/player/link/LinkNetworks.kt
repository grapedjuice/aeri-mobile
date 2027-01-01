package io.github.grapedjuice.ytmrs.player.link

import android.annotation.SuppressLint
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import io.github.grapedjuice.ytmrs.link.LinkAddress
import io.github.grapedjuice.ytmrs.link.SocketMaker
import java.io.IOException
import java.net.Socket

/** Which networks Aeri Link listens to, stays up on, and sends its sockets over. */
internal object LinkNetworks {
    /** What kind of network a computer could be reached on. */
    enum class Kind { Local, Vpn, Other }

    fun kind(caps: NetworkCapabilities?): Kind = when {
        caps == null -> Kind.Other
        caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> Kind.Vpn
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Kind.Local
        else -> Kind.Other
    }

    /**
     * A request that hears Wi-Fi, Ethernet, mobile data, and VPNs alike. No transport types are asked
     * for, because transport types on a request are any-one-of (OR), not all-of: naming Wi-Fi and VPN
     * would also work, but naming only Wi-Fi (or leaving `NOT_VPN` on) shuts VPNs out. Capabilities
     * are left off so a VPN without `INTERNET` (a local-only tunnel) is heard too, and on Android 12+
     * the hidden `NET_CAPABILITY_NOT_VCN_MANAGED` is removed so the builder does not add it back on
     * `build()`. Android 9–11 do not know that capability and throw if asked to remove it.
     */
    @SuppressLint("WrongConstant")
    fun request(): NetworkRequest {
        val b = NetworkRequest.Builder()
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_TRUSTED)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) b.removeCapability(NET_CAPABILITY_NOT_VCN_MANAGED)
        return b.build()
    }

    @Suppress("DEPRECATION")
    private fun all(cm: ConnectivityManager?): List<Network> = cm?.allNetworks?.toList().orEmpty()

    /** Every network [cm] shows, VPNs included. */
    fun allNetworks(cm: ConnectivityManager?): List<Network> = all(cm)

    /** Whether a session stays up on a network of this [kind]: Wi-Fi, a cable, or a VPN (even over mobile data). */
    fun keepsLine(kind: Kind): Boolean = kind != Kind.Other

    /**
     * The socket paths to try at once, most general first. `null` is a socket left to Android's
     * own routing, and a [Network] is one to bind the socket to:
     * 1. Unbound, so Android's own routing sends it where the address belongs — through the VPN
     *    for tunnel addresses, on Wi-Fi or mobile data for the rest.
     * 2. Bound to each VPN network other than [default], in case the VPN is not the default network
     *    (a split-tunnel or per-app VPN) yet reaches the computer.
     * 3. Bound to each Wi-Fi or Ethernet network other than [default] as well, with or without a
     *    VPN: when Wi-Fi has no internet Android prefers mobile data, and a computer on Wi-Fi is
     *    then only reached over a socket bound to Wi-Fi (and likewise past a tunnel taking LAN).
     */
    fun paths(networks: List<Network>, default: Network?, kind: (Network) -> Kind): List<Network?> {
        val vpn = networks.filter { kind(it) == Kind.Vpn }
        val local = networks.filter { kind(it) == Kind.Local }
        val bind = (vpn + local).distinct().filter { it != default }
        return listOf<Network?>(null) + bind
    }

    /** Socket makers for [paths] (as made by [paths]). */
    fun makers(paths: List<Network?>): List<SocketMaker> = paths.map { n ->
        SocketMaker { if (n == null) Socket() else bound(n) }
    }

    /** A socket bound to [network]; closed again if that fails (e.g. a VPN does not allow bypassing it). */
    private fun bound(network: Network): Socket {
        val s = Socket()
        try {
            network.bindSocket(s)
        } catch (e: Exception) {
            // Also a SecurityException when the permission to bind is missing: never leave the socket open.
            try {
                s.close()
            } catch (_: IOException) {
            }
            throw e
        }
        return s
    }

    /** Whether [address] is in one of [routes] (destination address and prefix length, without default routes). */
    fun near(address: LinkAddress, routes: List<Pair<String?, Int>>): Boolean =
        routes.any { (host, bits) -> host != null && bits in 1..32 && address.within(host, bits) }

    /** Networks a computer can be reached over right now, of the ones [cm] shows. */
    fun usable(cm: ConnectivityManager?): List<Network> {
        if (cm == null) return emptyList()
        return all(cm).filter { keepsLine(kind(cm.getNetworkCapabilities(it))) }
    }

    /** Routes on [networks] that are narrower than a default route, for putting nearby addresses first. */
    fun routes(cm: ConnectivityManager?, networks: List<Network>): List<Pair<String?, Int>> = networks.flatMap { n ->
        cm?.getLinkProperties(n)?.routes.orEmpty().mapNotNull { r ->
            val d = r.destination
            if (d.prefixLength in 1..32) (d.address.hostAddress to d.prefixLength) else null
        }
    }

    // NetworkCapabilities.NET_CAPABILITY_NOT_VCN_MANAGED is hidden from the public SDK.
    private const val NET_CAPABILITY_NOT_VCN_MANAGED = 28
}
