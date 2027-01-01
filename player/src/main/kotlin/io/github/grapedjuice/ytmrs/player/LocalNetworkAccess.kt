package io.github.grapedjuice.ytmrs.player

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Build
import androidx.core.content.ContextCompat
import io.github.grapedjuice.ytmrs.link.LinkAddress
import io.github.grapedjuice.ytmrs.player.link.LinkNetworks

/**
 * Whether the app may reach other devices on the local network. From Android 17 on the person is
 * asked about that (the app's `rememberLocalNetwork` does it); before, it always may. Look here
 * before searching the network: without it the system can put up a window of its own.
 */
fun mayUseLocalNetwork(context: Context): Boolean =
    Build.VERSION.SDK_INT < LOCAL_NETWORK_ASKED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

/** Android 17. */
private const val LOCAL_NETWORK_ASKED = 37

/**
 * Whether [address] lies in the subnet of a Wi-Fi or Ethernet network this phone is on: a route on
 * such a network narrower than default, or a prefix of one of its own addresses. From Android 17 on
 * reaching it needs the local network permission, unlike a tunnel address only the VPN routes.
 */
fun onLocalNetwork(context: Context, address: LinkAddress): Boolean {
    val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
    val local = LinkNetworks.allNetworks(cm).filter { LinkNetworks.kind(cm.getNetworkCapabilities(it)) == LinkNetworks.Kind.Local }
    if (LinkNetworks.near(address, LinkNetworks.routes(cm, local))) return true
    return local.any { n ->
        cm.getLinkProperties(n)?.linkAddresses.orEmpty().any { la ->
            val host = la.address.hostAddress
            la.prefixLength in 1..32 && host != null && address.within(host, la.prefixLength)
        }
    }
}
