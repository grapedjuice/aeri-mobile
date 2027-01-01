package io.github.grapedjuice.ytmrs.player.link

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Looper
import io.github.grapedjuice.ytmrs.innertube.scrobble.Credentials
import io.github.grapedjuice.ytmrs.innertube.scrobble.Stored
import io.github.grapedjuice.ytmrs.link.LinkAddress
import io.github.grapedjuice.ytmrs.link.LinkConnection
import io.github.grapedjuice.ytmrs.link.LinkException
import io.github.grapedjuice.ytmrs.link.LinkFail
import io.github.grapedjuice.ytmrs.link.SocketMaker
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.lang.reflect.InvocationTargetException
import java.time.Duration
import kotlin.coroutines.Continuation
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class LinkSessionTest {
    private val app: Context get() = RuntimeEnvironment.getApplication()
    private val cm: ConnectivityManager get() = app.getSystemService(ConnectivityManager::class.java)
    private val sessions = ArrayList<LinkSession>()
    private val desktops = ArrayList<TestDesktop>()
    private val vaults = HashMap<LinkSession, InMemoryCredentials>()

    @After
    fun tearDown() {
        for (s in sessions) (field(s, "scope").get(s) as CoroutineScope).cancel()
        shadowOf(Looper.getMainLooper()).idle()
        for (d in desktops) d.close()
        val sc = shadowOf(cm)
        sc.clearAllNetworks()
        sc.setActiveNetworkInfo(null)
    }

    // ------------------------------------------------------------------ losing a network

    @Test
    fun mobileDataGoingAwayDoesNotRestartALineOnWifi() {
        val wifi = addNetwork(101, NetworkCapabilities.TRANSPORT_WIFI)
        val cell = addNetwork(102, NetworkCapabilities.TRANSPORT_CELLULAR)
        val k = Computer("aaaaaaaaaaaaaaaa", "Desk", listOf(LinkAddress("192.168.1.20")), typed = listOf(LinkAddress("10.8.0.2")))
        val link = session(listOf(Kept(k, ByteArray(32))))
        val line = putLine(link, k.id, onNetwork = wifi)
        val w = prepareWatch(link, wifi, cell)

        shadowOf(cm).removeNetwork(cell)
        w.onLost(cell)
        idle()

        assertSame(line.job, field(line.raw, "job").get(line.raw))
        assertTrue(line.job!!.isActive, "the line on Wi-Fi was restarted when mobile data went")
    }

    @Test
    fun onlyTheLinesOnALostNetworkRestart() {
        val wifi = addNetwork(101, NetworkCapabilities.TRANSPORT_WIFI)
        val vpn = addNetwork(201, NetworkCapabilities.TRANSPORT_VPN)
        val a = Computer("aaaaaaaaaaaaaaaa", "OnWifi", listOf(LinkAddress("192.168.1.20")))
        val b = Computer("bbbbbbbbbbbbbbbb", "OnVpn", listOf(LinkAddress("10.8.0.9")))
        val link = session(listOf(Kept(a, ByteArray(32)), Kept(b, ByteArray(32))))
        val lineA = putLine(link, a.id, onNetwork = wifi)
        val lineB = putLine(link, b.id, onNetwork = vpn)
        val jobA = lineA.job!!
        val jobB = lineB.job!!
        val w = prepareWatch(link, wifi, vpn)

        // Wi-Fi goes; the VPN over mobile data is still up, so a line on the VPN has nothing to do.
        shadowOf(cm).removeNetwork(wifi)
        w.onLost(wifi)
        idle()

        assertNotSame(jobA, field(lineA.raw, "job").get(lineA.raw))
        assertFalse(jobA.isActive)
        assertSame(jobB, field(lineB.raw, "job").get(lineB.raw))
        assertTrue(jobB.isActive)
    }

    @Test
    fun anUnboundLineRestartsForLocalOrVpnLossNotMobileData() {
        val wifi = addNetwork(101, NetworkCapabilities.TRANSPORT_WIFI)
        val vpn = addNetwork(201, NetworkCapabilities.TRANSPORT_VPN)
        val cell = addNetwork(102, NetworkCapabilities.TRANSPORT_CELLULAR)
        val k = Computer("aaaaaaaaaaaaaaaa", "Desk", listOf(LinkAddress("192.168.1.20")))
        val link = session(listOf(Kept(k, ByteArray(32))))
        val line = putLine(link, k.id, onNetwork = null)
        val job = line.job!!
        val w = prepareWatch(link, wifi, vpn, cell)

        w.onLost(cell)
        idle()
        assertSame(job, field(line.raw, "job").get(line.raw))

        w.onLost(vpn)
        idle()
        val afterVpn = field(line.raw, "job").get(line.raw) as Job
        assertNotSame(job, afterVpn)
        assertFalse(job.isActive)

        // Even when the network's capabilities are gone from ConnectivityManager already (Android does that in onLost).
        shadowOf(cm).removeNetwork(wifi)
        cm.getNetworkCapabilities(wifi)
        w.onLost(wifi)
        idle()
        assertNotSame(afterVpn, field(line.raw, "job").get(line.raw))
    }

    @Test
    fun aLiveConnectionOnWifiSurvivesMobileDataLossAndComesBackWhenWifiIsLost() {
        val wifi = addNetwork(101, NetworkCapabilities.TRANSPORT_WIFI)
        val cell = addNetwork(102, NetworkCapabilities.TRANSPORT_CELLULAR)
        val vpn = addNetwork(201, NetworkCapabilities.TRANSPORT_VPN)
        // The unbound socket's own local address tells which network it is on.
        setLinkAddresses(wifi, "127.0.0.1" to 8)

        val cid = "0123456789abcdef"
        val key = ByteArray(32) { (it + 1).toByte() }
        val pid = LinkStore(app, InMemoryCredentials()).phoneId()
        val right = desktop(cid).also { it.phones[pid] = key }
        val computer = Computer(cid, "Desk", listOf(right.address))
        val link = session(listOf(Kept(computer, key)))
        val w = watch(link)
        field(link, "watching").set(link, true)
        seedNetworks(link, wifi, cell, vpn)

        awake(link)
        until("the computer is connected") { link.now.value.of(cid)?.on == true }
        val line = lineOf(link, cid)
        val job1 = field(line, "job").get(line) as Job
        assertTrue(job1.isActive)
        assertTrue(wifi in networksKnown(link))

        // Mobile data goes: neither the job nor the live session is touched.
        shadowOf(cm).removeNetwork(cell)
        w.onLost(cell)
        idle()
        Thread.sleep(80)
        idle()
        assertSame(job1, field(line, "job").get(line))
        assertTrue(job1.isActive)
        assertEquals(true, link.now.value.of(cid)?.on)

        // Wi-Fi itself goes (the VPN stays up, so another way can be tried at once): the line restarts and reconnects.
        shadowOf(cm).removeNetwork(wifi)
        w.onLost(wifi)
        until("the line restarted") { field(line, "job").get(line) !== job1 }
        assertFalse(job1.isActive)
        until("it reconnects") { link.now.value.of(cid)?.on == true }
        assertEquals(right.address, field(line, "connectedAt").get(line))
    }

    // ------------------------------------------------------------------ wrong computer answering first

    @Test
    fun aWrongComputerAtTheSavedAddressDoesNotStopTheRealOneBeingReached() {
        val wifi = addNetwork(101, NetworkCapabilities.TRANSPORT_WIFI)
        val cid = "0123456789abcdef"
        val key = ByteArray(32) { (it + 3).toByte() }
        val pid = LinkStore(app, InMemoryCredentials()).phoneId()
        val wrong = desktop("fedcba9876543210")
        val right = desktop(cid).also { it.phones[pid] = key }
        // Right computer answers its greeting slowly: the wrong one greets and refuses long before it.
        right.slowMs = 500
        val computer = Computer(cid, "Desk", listOf(wrong.address, right.address))
        val link = session(listOf(Kept(computer, key)))
        seedNetworks(link, wifi)

        awake(link)
        until("it connected to the right computer, not stopping on the wrong one") { link.now.value.of(cid)?.on == true }
        assertEquals(right.address, field(lineOf(link, cid), "connectedAt").get(lineOf(link, cid)))
        assertNull(link.now.value.of(cid)?.trouble)
    }

    // ------------------------------------------------------------------ typed addresses

    @Test
    fun typedAddressesSurviveAnOpenWithWhatASearchFound() {
        val key = ByteArray(32)
        val right = desktop("0123456789abcdef").also { it.phones[phoneId()] = key }
        val vpn1 = LinkAddress("10.8.0.2")
        val vpn2 = LinkAddress("172.16.1.5", 26600)
        val found = right.address
        val cid = "0123456789abcdef"
        val k = Computer(cid, "Desk", addresses = listOf(LinkAddress("192.168.1.99")), typed = listOf(vpn1, vpn2))
        val link = session(listOf(Kept(k, key)))
        val line = putLine(link, cid, onNetwork = null, job = null)

        // As `Line.open` is called with what a search found (`at`), without the typed ones in it.
        val c = runBlocking { openOnLine(line.raw, listOf(found)) }
        assertEquals(found, c.address)
        c.close()
        idle()

        val now = link.now.value.of(cid)!!.computer
        assertEquals(listOf(vpn1, vpn2), now.typed)
        assertTrue(found in now.allAddresses)
        assertTrue(vpn1 in now.allAddresses && vpn2 in now.allAddresses)
        // And it was written down with them.
        until("the typed addresses are saved") { readSavedTyped(link) == listOf(vpn1, vpn2) }
    }

    @Test
    fun addressesAddedOrRemovedDuringATryAreNotUndoneWhenItSucceeds() {
        val key = ByteArray(32)
        val right = desktop("0123456789abcdef").also { it.phones[phoneId()] = key }
        right.slowMs = 700
        val cid = "0123456789abcdef"
        val earlyTyped = LinkAddress("10.8.0.2")
        val foundKept = LinkAddress("192.168.1.20")
        val k = Computer(cid, "Desk", addresses = listOf(right.address, foundKept), typed = listOf(earlyTyped))
        val link = session(listOf(Kept(k, key)))
        // A Line in `lines` without a job of its own: wake() while trying does nothing, and open() can be run by us.
        putLine(link, cid, onNetwork = null, job = null)
        val line = lineOf(link, cid)

        val attempt = CoroutineScope(Dispatchers.Default).async {
            openOnLine(line, listOf(LinkAddress("127.0.0.1", deadPort()), right.address))
        }
        // While it is trying:
        Thread.sleep(150)
        link.addAddress(cid, LinkAddress("10.9.9.9"))
        link.addAddress(cid, LinkAddress("8.8.8.8"))
        link.addAddress(cid, LinkAddress("100.64.0.9"))
        link.removeAddress(cid, earlyTyped)
        link.removeAddress(cid, foundKept)

        val c = runBlocking { withTimeout(15_000) { attempt.await() } }
        c.close()
        val end = System.nanoTime() + 3_000_000_000L
        while (field(link, "kept").let { (it.get(link) as List<Kept>).first { ke -> ke.computer.id == cid }.computer.typed.size < 1 || (it.get(link) as List<Kept>).first { ke -> ke.computer.id == cid }.computer.typed.contains(earlyTyped) } && System.nanoTime() < end) {
            idle()
            Thread.sleep(10)
        }
        idle()

        val now = link.now.value.of(cid)!!.computer
        assertEquals(listOf(LinkAddress("10.9.9.9")), now.typed)
        assertFalse(foundKept in now.typed)
        assertFalse(earlyTyped in now.allAddresses)
        assertFalse(LinkAddress("8.8.8.8") in now.allAddresses)
        assertFalse(LinkAddress("100.64.0.9") in now.allAddresses)
    }

    @Test
    fun typedAddressesOnlyAcceptPrivateRanges() {
        val cid = "0123456789abcdef"
        val k = Computer(cid, "Desk", addresses = listOf(LinkAddress("192.168.1.20")))
        val link = session(listOf(Kept(k, ByteArray(32))))

        for (host in listOf("8.8.8.8", "100.64.0.1", "100.127.255.255", "172.15.255.255", "172.32.0.1", "11.0.0.1", "192.169.0.1", "169.254.1.1")) {
            link.addAddress(cid, LinkAddress(host))
        }
        assertEquals(emptyList(), link.now.value.of(cid)!!.computer.typed)
        assertEquals(listOf(LinkAddress("192.168.1.20")), link.now.value.of(cid)!!.computer.addresses)

        val private = listOf("10.0.0.1", "10.255.255.254", "172.16.0.1", "172.31.255.255", "192.168.1.20", "192.168.0.9")
        for (host in private) link.addAddress(cid, LinkAddress(host, 26600))
        idle()
        assertEquals(private.reversed().map { LinkAddress(it, 26600) }, link.now.value.of(cid)!!.computer.typed)
        // Learned/found ones are untouched by adding typed ones, and public ones never sneak in there either.
        assertEquals(listOf(LinkAddress("192.168.1.20")), link.now.value.of(cid)!!.computer.addresses)
    }

    @Test
    fun removeAddressKeepsTypedOnesRemovableButLeavesOneFoundAddress() {
        val cid = "0123456789abcdef"
        val typed = LinkAddress("10.8.0.2")
        val found = LinkAddress("192.168.1.20")
        val link = session(listOf(Kept(Computer(cid, "Desk", listOf(found), typed = listOf(typed)), ByteArray(32))))

        link.removeAddress(cid, typed)
        idle()
        assertEquals(listOf(found), link.now.value.of(cid)!!.computer.allAddresses)
        link.removeAddress(cid, found)
        idle()
        assertEquals(listOf(found), link.now.value.of(cid)!!.computer.allAddresses, "the last found address stays")
    }

    @Test
    fun removingTheAddressBeingConnectedToRestartsTheTry() {
        val cid = "0123456789abcdef"
        val bad = LinkAddress("192.168.1.20")
        val good = LinkAddress("192.168.1.21")
        val link = session(listOf(Kept(Computer(cid, "Desk", listOf(bad, good)), ByteArray(32))))
        val line = putLine(link, cid, onNetwork = null) // active job, connectedAt is null: a try is in flight
        val before = line.job!!

        link.removeAddress(cid, bad)
        idle()

        val now = field(line.raw, "job").get(line.raw) as Job
        assertNotSame(before, now, "removing an address while not connected should restart the try")
        assertFalse(before.isActive)
        assertEquals(listOf(good), link.now.value.of(cid)!!.computer.allAddresses)
    }

    // ------------------------------------------------------------------ what people see

    @Test
    fun unreachableWhileAVpnIsUpSaysVpnMayBeInTheWay() {
        addNetwork(101, NetworkCapabilities.TRANSPORT_WIFI)
        val vpn = addNetwork(201, NetworkCapabilities.TRANSPORT_VPN)
        val k = Computer("0123456789abcdef", "Desk", listOf(LinkAddress("127.0.0.1", deadPort())))
        val link = session(listOf(Kept(k, ByteArray(32))))
        val line = putLine(link, k.id, onNetwork = null, job = null)

        val e = runCatching { runBlocking { openOnLine(line.raw, listOf(LinkAddress("127.0.0.1", deadPort()))) } }.exceptionOrNull()
        assertTrue(e is LinkException, "expected LinkException, got $e")
        assertEquals(LinkFail.Vpn, e.why)

        // Without the VPN the same failure is simply unreachable.
        shadowOf(cm).removeNetwork(vpn)
        cm.getNetworkCapabilities(vpn)
        val e2 = runCatching { runBlocking { openOnLine(line.raw, listOf(LinkAddress("127.0.0.1", deadPort()))) } }.exceptionOrNull() as LinkException
        assertEquals(LinkFail.Unreachable, e2.why)
    }

    // ------------------------------------------------------------------ helpers

    private class InMemoryCredentials : Credentials {
        val map = HashMap<String, ByteArray>()
        override fun get(name: String): Stored<ByteArray> = map[name]?.let { Stored.Found(it.copyOf()) } ?: Stored.None
        override fun set(name: String, secret: ByteArray): Boolean { map[name] = secret.copyOf(); return true }
        override fun delete(name: String) { map.remove(name) }
    }

    private fun session(keptList: List<Kept>, vault: InMemoryCredentials = InMemoryCredentials()): LinkSession {
        val link = LinkSession(app, vault, "1.0", MutableStateFlow(false)) { emptyList() }
        sessions += link
        vaults[link] = vault
        field(link, "read").set(link, true)
        field(link, "kept").set(link, keptList)
        // All test desktops listen on loopback; redirect private addresses there so the real isPrivate path is used.
        link.socketMakers = { paths -> paths.map { SocketMaker { RedirectingSocket() } } }
        @Suppress("UNCHECKED_CAST")
        (field(link, "_now").get(link) as MutableStateFlow<LinkNow>).value =
            LinkNow(ready = true, computers = keptList.map { ComputerState(it.computer) })
        return link
    }

    /** The phone id the session and [TestDesktop] agree on. */
    private fun phoneId(): String = LinkStore(app, InMemoryCredentials()).phoneId()

    /** A socket that connects to loopback at the same port, for private test addresses. */
    private class RedirectingSocket : Socket() {
        override fun connect(endpoint: SocketAddress, timeout: Int) {
            val target = endpoint as? InetSocketAddress
            super.connect(if (target != null) InetSocketAddress("127.0.0.1", target.port) else endpoint, timeout)
        }
    }

    private fun desktop(id: String) = TestDesktop(id).also { desktops += it }

    private fun watch(link: LinkSession): ConnectivityManager.NetworkCallback =
        field(link, "watch").get(link) as ConnectivityManager.NetworkCallback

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
        // Builder is absent from the SDK 37 Robolectric stub; use the reflection helper pattern from LinkNetworksTest.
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

    private fun setLinkAddresses(n: Network, vararg addresses: Pair<String, Int>) {
        val ctor = Class.forName("android.net.LinkAddress").getConstructor(InetAddress::class.java, Int::class.javaPrimitiveType)
        val list = addresses.map { (host, bits) -> ctor.newInstance(InetAddress.getByName(host), bits) as android.net.LinkAddress }
        val lp = LinkProperties()
        lp.setLinkAddresses(list)
        shadowOf(cm).setLinkProperties(n, lp)
    }

    private fun seedNetworks(link: LinkSession, vararg ns: Network) {
        val networks = field(link, "networks").get(link) as MutableCollection<Network>
        val kinds = field(link, "networkKinds").get(link) as MutableMap<Network, LinkNetworks.Kind>
        for (n in ns) {
            networks.add(n)
            kinds[n] = LinkNetworks.kind(cm.getNetworkCapabilities(n))
        }
    }

    /** Makes [watch] callbacks live without registering Android's callback (so tests can deliver onLost directly). */
    private fun prepareWatch(link: LinkSession, vararg ns: Network): ConnectivityManager.NetworkCallback {
        field(link, "awake").set(link, true)
        field(link, "watching").set(link, true)
        seedNetworks(link, *ns)
        return watch(link)
    }

    private fun networksKnown(link: LinkSession): Collection<Network> = field(link, "networks").get(link) as Collection<Network>

    private fun putLine(link: LinkSession, id: String, onNetwork: Network?, job: Job? = null): LineHandle {
        val cls = Class.forName("${LinkSession::class.java.name}\$Line")
        val line = cls.getDeclaredConstructor(LinkSession::class.java, String::class.java).apply { isAccessible = true }.newInstance(link, id)
        (field(link, "lines").get(link) as MutableMap<String, Any>)[id] = line
        field(line, "connectedNetwork").set(line, onNetwork)
        val j = job ?: Job()
        field(line, "job").set(line, j)
        field(line, "last").set(line, j)
        return LineHandle(line, j)
    }

    private class LineHandle(val raw: Any, val job: Job?)

    private operator fun LineHandle.getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>): Any = raw

    private fun lineOf(link: LinkSession, id: String): Any = (field(link, "lines").get(link) as Map<String, Any>).getValue(id)

    private fun awake(link: LinkSession) {
        field(link, "awake").set(link, true)
        LinkSession::class.java.getDeclaredMethod("follow", Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(link, false, true)
        idle()
    }

    private fun idle() {
        shadowOf(Looper.getMainLooper()).idle()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10))
    }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000L
        while (System.nanoTime() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(15)
        }
        throw AssertionError("timed out: $what")
    }

    private fun deadPort(): Int {
        ServerSocket(0).use { return it.localPort }
    }

    private suspend fun openOnLine(line: Any, addresses: List<LinkAddress>): LinkConnection {
        val method = line.javaClass.getDeclaredMethod("open", List::class.java, Continuation::class.java).apply { isAccessible = true }
        val d = CompletableDeferred<LinkConnection>()
        try {
            val immediate = method.invoke(line, addresses, object : Continuation<Any?> {
                override val context: CoroutineContext get() = EmptyCoroutineContext
                override fun resumeWith(result: Result<Any?>) {
                    result.onSuccess { v -> if (v !== kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED) d.complete(v as LinkConnection) }
                        .onFailure { e -> d.completeExceptionally(e) }
                }
            })
            if (immediate != null && immediate !== kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED) d.complete(immediate as LinkConnection)
        } catch (e: InvocationTargetException) {
            throw e.targetException ?: e
        }
        return d.await()
    }

    private fun readSavedTyped(link: LinkSession): List<LinkAddress>? =
        (LinkStore(app, vaults.getValue(link)).computers() as? Stored.Found)?.value?.firstOrNull()?.computer?.typed

    private companion object {
        private fun field(of: Any, name: String) = of.javaClass.getDeclaredField(name).apply { isAccessible = true }
    }
}
