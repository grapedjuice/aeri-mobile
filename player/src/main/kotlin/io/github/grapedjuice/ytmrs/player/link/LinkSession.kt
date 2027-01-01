package io.github.grapedjuice.ytmrs.player.link

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import io.github.grapedjuice.ytmrs.innertube.scrobble.Credentials
import io.github.grapedjuice.ytmrs.innertube.scrobble.Stored
import io.github.grapedjuice.ytmrs.link.LinkAddress
import io.github.grapedjuice.ytmrs.link.LinkCaps
import io.github.grapedjuice.ytmrs.link.LinkCmd
import io.github.grapedjuice.ytmrs.link.LinkConnection
import io.github.grapedjuice.ytmrs.link.LinkException
import io.github.grapedjuice.ytmrs.link.LinkFail
import io.github.grapedjuice.ytmrs.link.LinkHello
import io.github.grapedjuice.ytmrs.link.LinkIn
import io.github.grapedjuice.ytmrs.link.LinkKind
import io.github.grapedjuice.ytmrs.link.LinkPairing
import io.github.grapedjuice.ytmrs.link.LinkQueue
import io.github.grapedjuice.ytmrs.link.LinkSync
import io.github.grapedjuice.ytmrs.link.LinkWire
import io.github.grapedjuice.ytmrs.link.Paired
import io.github.grapedjuice.ytmrs.link.SocketMaker
import io.github.grapedjuice.ytmrs.player.AppLog
import io.github.grapedjuice.ytmrs.player.OnChange
import io.github.grapedjuice.ytmrs.player.readUntilKnown
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import java.net.Socket
import java.util.WeakHashMap
import kotlin.math.roundToInt

/** How the phone stands with a paired computer. */
data class ComputerState(
    val computer: Computer,
    /** Connected: both have proven who they are. */
    val on: Boolean = false,
    /** Trying to connect now. */
    val trying: Boolean = false,
    /** Why the last try came to nothing. */
    val trouble: LinkFail? = null,
    /** Where that try was. */
    val tried: List<LinkAddress> = emptyList(),
    /** What both can do ([LinkCaps], and the kinds that sync). Empty while not connected. */
    val caps: Set<String> = emptySet(),
    /** What it plays. For the one picked it stays as it last was while the connection is gone. */
    val remote: RemoteView = RemoteView(),
    /** It shows and controls what this phone plays. */
    val watches: Boolean = false,
)

/** What the app shows about Aeri Link. */
data class LinkNow(
    /** The saved computers are read. */
    val ready: Boolean = false,
    val computers: List<ComputerState> = emptyList(),
    /** The computer that Now Playing shows and controls in the place of the phone's own player. */
    val picked: String? = null,
    /** The computer the music is on its way to, or from. */
    val moving: String? = null,
    /** The app is in view. */
    val front: Boolean = false,
    /** A computer showed what the phone plays until a moment ago. */
    val watched: Boolean = false,
) {
    /** The phone is in someone's hands, or a computer shows what it plays, or did a moment ago: music may be about to move. */
    val near: Boolean get() = front || watched || computers.any { it.watches }

    fun of(id: String?): ComputerState? = computers.firstOrNull { it.computer.id == id }

    /** The picked computer. */
    val chosen: ComputerState? get() = picked?.let(::of)
}

/** Something about a computer to say in a toast; the app has the words. */
sealed interface LinkNews {
    /** The computer's name. */
    val name: String

    /** The music could not move to it: the phone plays on. */
    data class NotThere(override val name: String) : LinkNews

    /** The music could not move to the phone: the computer plays on. */
    data class NotHere(override val name: String) : LinkNews

    /** It could not play what was chosen for it. */
    data class NotPlayed(override val name: String) : LinkNews

    /** It is in a jam, where only its host says what plays. */
    data class InJam(override val name: String) : LinkNews

    /** It was picked and has been gone for too long: the phone shows its own player again. */
    data class Lost(override val name: String) : LinkNews

    /** It was forgotten, and that could not be saved: it is back the next time the app starts. */
    data class NotForgotten(override val name: String) : LinkNews

    /** [count] of its audio sources are this phone's now, too. */
    data class Sources(override val name: String, val count: Int) : LinkNews

    /** Everything kept the same with it was looked through, as "Sync now" asked. */
    data class Synced(override val name: String) : LinkNews
}

/**
 * Aeri Link: the phone's connection to Aeri on the computers it is paired with, straight to them
 * and encrypted. It is up while the app is in view and there is a network to reach a computer on
 * (Wi-Fi, a cable, or a VPN, even over mobile data), with a computer paired; it goes a minute after
 * the app does, and when the network does. It comes up for as long when something is started
 * outside the app while a computer is picked ([reach]).
 * While a computer shows and controls what the phone plays, it stays up for as long as Android
 * leaves the app its network: while music plays, and about ten minutes after it was paused.
 * It stays up too while the picked computer's media card is held ([cardUp]).
 * Otherwise nothing runs: no search, no socket, no network watch. Lives in the services,
 * outliving the screen; everything here runs on the main thread, and the work of a connection
 * off it.
 */
class LinkSession internal constructor(
    context: Context,
    vault: Credentials,
    private val version: String,
    /** Keep listening history ([io.github.grapedjuice.ytmrs.player.Listening.keep]). */
    history: StateFlow<Boolean>,
    /** What syncs, given what to tell when sources came: how many. */
    kinds: ((Int) -> Unit) -> List<LinkKind>,
) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val store = LinkStore(app, vault)
    private val discovery = LinkDiscovery(app, scope)

    /** Whether this Android has the cipher it needs (9 and later). Without it none of this is shown. */
    val available: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

    private val _now = MutableStateFlow(LinkNow())
    val now: StateFlow<LinkNow> = _now.asStateFlow()

    /** The computers on the network that take phones, paired or not. The search runs only while this is followed. */
    val found: StateFlow<List<FoundComputer>> get() = discovery.found

    /** The paired computers with their keys, in the order they were paired. */
    private var kept: List<Kept> = emptyList()
    private var read = false
    private val reading = Mutex()
    private var phone: String? = null
    private val lines = LinkedHashMap<String, Line>()

    private val _news = MutableSharedFlow<LinkNews>(extraBufferCapacity = 8)
    val news: SharedFlow<LinkNews> = _news.asSharedFlow()
    private val syncing = LinkSyncing(scope, disk, store, kinds) { name, count -> _news.tryEmit(LinkNews.Sources(name, count)) }

    init {
        // The value there is now is what the first session starts with. One read or switched
        // later may come after it: what a session shares is said at its start.
        scope.launch {
            history.drop(1).collect {
                val shared = kept.filter { it.computer.sharePlays }
                if (shared.isEmpty()) return@collect
                shared.forEach { lines[it.computer.id]?.restart() }
                follow()
            }
        }
    }

    // ------------------------------------------------------------------ when it is up

    /** How many of the app's screens are in view. */
    private var views = 0
    private val front: Boolean get() = views > 0

    /** The app is in view, or was within the last minute. */
    private var awake = false
    private var sleep: Job? = null

    /** One of the app's screens came into view, or left it. As one takes over from another there are two for a moment. */
    fun inFront(on: Boolean) {
        if (!available) return
        views = (views + if (on) 1 else -1).coerceAtLeast(0)
        _now.update { it.copy(front = front) }
        followPicked()
        if (front == !on) return
        sleep?.cancel()
        if (on) {
            awake = true
            scope.launch {
                read()
                follow()
                // Those given up on are tried again.
                lines.values.forEach { it.wake() }
            }
        } else {
            linger()
        }
    }

    /** The app is away: the connection goes in a while. */
    private fun linger() {
        sleep?.cancel()
        sleep = scope.launch {
            delay(LINGER_MS)
            awake = false
            _now.update { it.copy(watched = false) }
            follow()
        }
    }

    /** Up for another while, with the app away too. */
    private fun stayAwake() {
        if (front) return
        awake = true
        linger()
    }

    /** Tries to connect again now, to the computers that are not: a list of them is being looked at. */
    fun look() {
        scope.launch {
            read()
            lines.values.forEach { it.wake() }
        }
    }

    /** Looks through everything that syncs now and tells the computers, so that whatever either is missing goes over. */
    fun syncNow() {
        scope.launch {
            syncing.syncNow()
            // What was done is said for each computer it was done with.
            for (c in _now.value.computers.filter { it.on }) _news.tryEmit(LinkNews.Synced(c.computer.name))
        }
    }

    /** Reads what is kept, once. When the Keystore fails, the next time in view tries again. */
    private suspend fun read() = reading.withLock {
        if (read || !available) return@withLock
        val saved = withContext(disk) {
            var list: List<Kept>? = null
            readUntilKnown {
                when (val s = store.computers()) {
                    Stored.Unreadable -> false
                    Stored.None -> true.also { list = emptyList() }
                    is Stored.Found -> true.also { list = s.value }
                }
            }
            list
        } ?: return@withLock
        read = true
        val at = System.currentTimeMillis()
        kept = saved.map { Kept(it.computer.asOf(at), it.key) }
        if (kept.map { it.computer } != saved.map { it.computer }) withContext(disk) { store.save(kept) }
        _now.value = LinkNow(ready = true, computers = saved.map { ComputerState(it.computer) }, front = front)
    }

    private var watching = false
    private val networks = LinkedHashSet<Network>()

    /** What kind each known network is: `getNetworkCapabilities` of a lost one may be null already in `onLost`. */
    private val networkKinds = HashMap<Network, LinkNetworks.Kind>()

    /** What each network's addresses and routes looked like at the last [LinkSession.wake], to wake a line only on a real change. */
    private val shapes = HashMap<Network, Pair<List<String>, List<String>>>()

    /** A network's addresses and routes as plain values, for telling a real change from a repeated report. */
    private fun shape(p: LinkProperties): Pair<List<String>, List<String>> =
        p.linkAddresses.orEmpty().map { it.address.hostAddress ?: "?" }.sorted() to
            p.routes.orEmpty().map { "${it.destination?.prefixLength ?: "?"}/${it.gateway?.hostAddress ?: "?"}/${it.`interface`}" }.sorted()

    /** Which network each socket made here was bound to (null: left to Android's routing). */
    private val socketNetworks = WeakHashMap<Socket, Network?>()

    private val watch = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val kind = LinkNetworks.kind(app.getSystemService(ConnectivityManager::class.java)?.getNetworkCapabilities(network))
            networkKinds[network] = kind
            if (!watching) return
            // A new network a computer could be on (a VPN coming up, Wi-Fi): only those not connected
            // have reason to try at once. A mobile data network gives no such reason: it starts nothing.
            follow(restart = networks.add(network) && LinkNetworks.keepsLine(kind), onlyIdle = true)
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            networkKinds[network] = LinkNetworks.kind(networkCapabilities)
        }

        override fun onLost(network: Network) {
            val kind = networkKinds.remove(network)
                ?: LinkNetworks.kind(app.getSystemService(ConnectivityManager::class.java)?.getNetworkCapabilities(network))
            shapes.remove(network)
            if (!watching) return
            networks.remove(network)
            val ours = LinkNetworks.keepsLine(kind)
            follow(restart = false)
            // Only a line whose own network is gone has to find another way: mobile data going away
            // while the connection is on Wi-Fi (or the VPN over it) leaves the connection alone.
            for (line in lines.values) {
                val used = line.connectedNetwork
                if (if (used != null) used == network else ours) line.restart()
            }
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            if (!watching) return
            val kind = networkKinds[network] ?: LinkNetworks.kind(app.getSystemService(ConnectivityManager::class.java)?.getNetworkCapabilities(network))
            // Routes and addresses can change on a network that stays up (a VPN's allowed addresses):
            // only those a line could be reaching a computer on count, and only a real change is one.
            val seen = shape(linkProperties)
            if (!LinkNetworks.keepsLine(kind) || seen == shapes[network]) return
            shapes[network] = seen
            lines.values.forEach { it.wake() }
        }
    }

    /**
     * The picked computer's media card is to work with the app away, so the connection stays for
     * it. How long that is, is [CardHold]'s to say. Main thread.
     */
    internal var cardUp = false
        set(v) {
            if (field == v) return
            field = v
            follow()
        }

    /** Starts and ends what the moment asks for. */
    private fun follow(restart: Boolean = false, onlyIdle: Boolean = true) {
        val now = _now.value
        val held = (now.computers.any { it.watches } && controls?.up == true) || (cardUp && now.picked != null)
        val wanted = (awake || held) && kept.isNotEmpty()
        if (wanted != watching) watchNetworks(wanted)
        // What is changed here is noted even while the app is away: its time counts.
        syncing.follow(kept.flatMapTo(HashSet()) { syncing.offers(it.computer) })
        for (id in lines.keys - kept.map { it.computer.id }.toSet()) lines.remove(id)?.stop()
        val up = wanted && LinkNetworks.usable(app.getSystemService(ConnectivityManager::class.java)).isNotEmpty()
        for (k in kept) {
            val line = lines[k.computer.id] ?: Line(k.computer.id).also { lines[it.id] = it }
            line.follow(up, restart && (!onlyIdle || _now.value.of(k.computer.id)?.on != true))
        }
    }

    /** Wi-Fi, a cable, mobile data, and VPNs: a computer on a VPN can be anywhere, and the VPN itself may run over mobile data. */
    private fun watchNetworks(on: Boolean) {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return
        networks.clear()
        networkKinds.clear()
        try {
            if (on) {
                cm.registerNetworkCallback(LinkNetworks.request(), watch, main)
                networks.addAll(LinkNetworks.allNetworks(cm))
                for (n in networks) networkKinds[n] = LinkNetworks.kind(cm.getNetworkCapabilities(n))
            } else {
                cm.unregisterNetworkCallback(watch)
                shapes.clear()
            }
            watching = on
        } catch (_: RuntimeException) {
            // Too many callbacks already: tried again the next time in view.
            networks.clear()
            watching = false
        }
    }

    /** Socket makers for a list of paths; replaced in tests to route a private address to loopback. */
    internal var socketMakers: (List<Network?>) -> List<SocketMaker> = { LinkNetworks.makers(it) }

    /**
     * How a try goes out: by Android's own routing first (which sends tunnel addresses through a
     * VPN), and alongside it over VPN and local networks that are not already the default one.
     */
    private fun socketPaths(): List<SocketMaker> {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val paths = LinkNetworks.paths(LinkNetworks.allNetworks(cm), cm?.activeNetwork) { n -> LinkNetworks.kind(cm?.getNetworkCapabilities(n)) }
        val makers = socketMakers(paths)
        return paths.mapIndexed { i, network ->
            SocketMaker {
                makers[i].make().also { s -> synchronized(socketNetworks) { socketNetworks[s] = network } }
            }
        }
    }

    /** The network a live connection's socket goes over (its local address belongs to), or null when that cannot be told. */
    private fun networkOf(c: LinkConnection): Network? {
        val bound = synchronized(socketNetworks) { socketNetworks[c.socket] }
        if (bound != null) return bound
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return null
        val local = c.socket.localAddress?.hostAddress ?: return null
        return try {
            LinkNetworks.allNetworks(cm).firstOrNull { n ->
                cm.getLinkProperties(n)?.linkAddresses.orEmpty().any { it.address.hostAddress == local }
            }
        } catch (_: RuntimeException) {
            null
        }
    }

    /** A VPN is up (or carries what the phone sends): when nothing answers, it may be in the way (some block the local network too). */
    private val vpn: Boolean
        get() {
            val cm = app.getSystemService(ConnectivityManager::class.java)
            return cm?.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true ||
                LinkNetworks.allNetworks(cm).any { LinkNetworks.kind(cm?.getNetworkCapabilities(it)) == LinkNetworks.Kind.Vpn }
        }

    /** Runs [block]: when that reaches nobody while a VPN is on, it says so. */
    private suspend fun <T> reaching(block: suspend () -> T): T = try {
        block()
    } catch (e: LinkException) {
        throw if (e.why == LinkFail.Unreachable && vpn) LinkException(LinkFail.Vpn, e.tried) else e
    }

    /** [addresses] as they are to be tried. [last] is where the computer was reached before. */
    private fun ordered(addresses: List<LinkAddress>, last: LinkAddress?): List<LinkAddress> {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val routes = LinkNetworks.routes(cm, LinkNetworks.allNetworks(cm))
        return LinkAddress.ordered(addresses, last) { a -> LinkNetworks.near(a, routes) }
    }

    // ------------------------------------------------------------------ pairing

    /**
     * Pairs with the computer at one of [addresses], which shows [code]. One that was found goes
     * by its [id]: where it is said to be may have changed while the code was typed. Once it is
     * kept, the phone connects. Throws [LinkException].
     */
    suspend fun pair(id: String?, addresses: List<LinkAddress>, code: String): Computer = withContext(Dispatchers.Main.immediate) {
        read()
        // Nothing is written over a list that could not be read.
        if (!read) throw LinkException(LinkFail.NotSaved)
        val typedIn = addresses.filter { it.isPrivate }
        fun at() = found.value.firstOrNull { it.id == id }?.addresses ?: addresses
        val paired: Paired = reaching { LinkPairing.pair(socketPaths(), { ordered(at(), last = null) }, phoneId(), phoneName(), code) }
        AppLog.i(TAG, "link: paired with a computer")
        val was = kept.firstOrNull { it.computer.id == paired.id }?.computer
        // Typed in by hand, they stay apart from what searches find and learn.
        val typed = (was?.typed.orEmpty() + if (id == null) typedIn else emptyList()).distinct().take(LinkAddress.MOST)
        // Paired anew: what was switched on for it stays, and when it was shared since starts over.
        val computer = Computer(
            paired.id, paired.name,
            (listOfNotNull(paired.address) + at() + was?.addresses.orEmpty()).filter { it.isPrivate && it !in typed }.distinct().take(LinkAddress.MOST),
            System.currentTimeMillis(), was?.shareSources ?: false, 0, was?.sharePlays ?: false, 0,
            typed, was?.shareSettings ?: false, 0,
        )
        // Paired it is, even if whoever asked is gone by now.
        val saved = withContext(NonCancellable) { keep(kept.filter { it.computer.id != paired.id } + Kept(computer, paired.key)) }
        // Paired again, its old connection was made with the old key.
        lines[paired.id]?.restart()
        follow()
        if (!saved) throw LinkException(LinkFail.NotSaved)
        computer
    }

    /** Adds another private address where the paired computer [id] may be (such as its VPN address), and tries it now. Others are refused. */
    fun addAddress(id: String, address: LinkAddress) {
        if (!address.isPrivate) return
        val now = kept.firstOrNull { it.computer.id == id }?.computer ?: return
        if (address !in now.typed) {
            edit(id) { it.copy(typed = (listOf(address) + it.typed).take(LinkAddress.MOST)) }
        }
        lines[id]?.wake()
    }

    /** Stops trying [address] for the paired computer [id], keeping at least one; if it is connected there now, it reconnects elsewhere. */
    fun removeAddress(id: String, address: LinkAddress) {
        val now = kept.firstOrNull { it.computer.id == id }?.computer ?: return
        if (address !in now.allAddresses || (address !in now.typed && now.allAddresses.size <= 1)) return
        edit(id) { it.copy(typed = it.typed - address, addresses = it.addresses - address) }
        lines[id]?.let { line -> if (line.connectedAt == null || line.connectedAt == address) line.restart() }
    }

    /** Forgets the computer [id]: its key goes, and its connection. */
    fun forget(id: String) {
        scope.launch {
            val name = kept.firstOrNull { it.computer.id == id }?.computer?.name ?: return@launch
            if (!keep(kept.filter { it.computer.id != id })) {
                AppLog.w(TAG, "link: forgetting a computer was not saved")
                _news.tryEmit(LinkNews.NotForgotten(name))
            }
            follow()
            forgetTimes()
        }
    }

    /** When things changed is only kept for as long as there is a computer they are the same with. */
    private suspend fun forgetTimes() {
        if (kept.isEmpty()) {
            syncing.forget()
        } else {
            if (kept.none { it.computer.shareSources }) syncing.unshared(setOf(LinkCaps.SOURCES))
            if (kept.none { it.computer.sharePlays }) syncing.unshared(setOf(LinkCaps.PLAYS))
            if (kept.none { it.computer.shareSettings }) syncing.unshared(setOf(LinkCaps.SETTINGS))
        }
    }

    /** Shares this phone's sources with the computer [id], or stops to. What was sent stays there. */
    fun shareSources(id: String, on: Boolean) {
        val now = kept.firstOrNull { it.computer.id == id }?.computer ?: return
        if (now.shareSources == on) return
        edit(id) { it.copy(shareSources = on, sourcesSince = 0) }
        // Each session says at its start what is shared in it.
        lines[id]?.restart()
        follow()
        if (!on) scope.launch { forgetTimes() }
    }

    /** Shares this phone's listening history with the computer [id], or stops to. What was sent stays there. */
    fun sharePlays(id: String, on: Boolean) {
        val now = kept.firstOrNull { it.computer.id == id }?.computer ?: return
        if (now.sharePlays == on) return
        edit(id) { it.copy(sharePlays = on, playsSince = 0) }
        // Each session says at its start what is shared in it.
        lines[id]?.restart()
        follow()
        if (!on) scope.launch { forgetTimes() }
    }

    /** Keeps how songs play, and what lists show, the same as on the computer [id], or stops to. */
    fun shareSettings(id: String, on: Boolean) {
        val now = kept.firstOrNull { it.computer.id == id }?.computer ?: return
        if (now.shareSettings == on) return
        edit(id) { it.copy(shareSettings = on, settingsSince = 0) }
        // Each session says at its start what is shared in it.
        lines[id]?.restart()
        follow()
        if (!on) scope.launch { forgetTimes() }
    }

    /** Changes what is kept of the computer [id] at once on the main thread, and saves it on disk. */
    private fun edit(id: String, change: (Computer) -> Computer) {
        val old = kept.firstOrNull { it.computer.id == id } ?: return
        val new = change(old.computer)
        if (new == old.computer) return
        val list = kept.map { if (it.computer.id == id) Kept(new, it.key) else it }
        hold(list)
        scope.launch { withContext(disk) { store.save(list) } }
    }

    /** False when it could not be saved: it then holds until the app is closed. */
    private suspend fun keep(list: List<Kept>): Boolean {
        hold(list)
        return withContext(disk) { store.save(list) }
    }

    /** Holds [list] in memory on the main thread, so a wake or a try right after an edit sees it. */
    private fun hold(list: List<Kept>) {
        kept = list
        _now.update { now ->
            now.copy(
                computers = list.map { k -> now.of(k.computer.id)?.copy(computer = k.computer) ?: ComputerState(k.computer) },
                picked = now.picked?.takeIf { id -> list.any { it.computer.id == id } },
            )
        }
        followPicked()
    }

    private suspend fun phoneId(): String = phone ?: withContext(disk) { store.phoneId() }.also { phone = it }

    /** What a computer calls this phone: the name its owner gave it, else its model. */
    private fun phoneName(): String =
        LinkWire.name(Settings.Global.getString(app.contentResolver, Settings.Global.DEVICE_NAME), Build.MODEL ?: "Android")

    // ------------------------------------------------------------------ the picked computer

    /** The phone's own player, while the playback service is up. */
    internal var host: LinkHost? = null
    private val moves = LinkMoves(SystemClock::elapsedRealtime)
    private var moving: Job? = null
    private var playing: Job? = null
    private var losing: Job? = null

    /** What the picked computer has came from this phone, so it goes back with it when the phone is picked again. */
    private var sent = false

    /** Shows and controls the computer [id] in Now Playing, or the phone itself again (null). The music stays where it is. */
    fun pick(id: String?) {
        val was = _now.value.picked
        if (id == was || (id != null && _now.value.of(id) == null)) return
        _now.update { it.copy(picked = id) }
        sent = false
        playing?.cancel()
        was?.let { lines[it] }?.left()
        id?.let { lines[it] }?.picked()
        // Silent at the end of its queue or for a call, the phone would still go on by itself later.
        if (id != null) host?.let { if (!it.playing) it.pause() }
        followPicked()
        tell()
    }

    /** The phone's player, for computers that control it, while the playback service is up. */
    internal var controls: LinkControls? = null
        set(v) {
            field?.follow(null)
            field = v
            followControls()
        }

    /** The phone's player is listened to only while a computer hears what it plays. */
    private fun followControls() {
        controls?.follow(if (lines.values.any { it.answers != null }) ::tell else null)
        tell()
    }

    /** What plays here may be something else now, or somewhere else. */
    private fun tell() = lines.values.forEach { it.answers?.changed() }

    /**
     * Something is started outside the app while a computer is picked: connects to that, with the
     * app away too. False when it can't be reached in a few seconds: the phone shows its own
     * player again, as that is where it then plays.
     */
    internal suspend fun reach(): Boolean {
        if (_now.value.chosen == null) return false
        stayAwake()
        // Until it says what it plays, there is no telling whether it has anything to go on with.
        fun heard() = remote?.view?.playing != null
        if (!heard() && LinkNetworks.usable(app.getSystemService(ConnectivityManager::class.java)).isNotEmpty()) {
            follow()
            lines.values.forEach { it.wake() }
            withTimeoutOrNull(REACH_MS) { now.first { it.chosen == null || heard() } }
        }
        val c = _now.value.chosen ?: return false
        if (c.on) return true
        _news.tryEmit(LinkNews.Lost(c.computer.name))
        pick(null)
        return false
    }

    /** One picked and gone for a minute, with the app in view, is given up on. */
    private fun followPicked() {
        val c = _now.value.chosen
        if (c == null || c.on || !front) {
            losing?.cancel()
            losing = null
        } else if (losing?.isActive != true) {
            losing = scope.launch {
                delay(GIVE_UP_MS)
                _news.tryEmit(LinkNews.Lost(c.computer.name))
                pick(null)
            }
        }
    }

    private val remote: LinkRemote? get() = _now.value.picked?.let { lines[it] }?.remote

    /** Asks the picked computer for [cmd]. Nothing happens while it is away. */
    fun ask(cmd: LinkCmd) {
        remote?.ask(cmd)
    }

    /** Sets the picked computer's volume, 0 to 1. */
    fun volume(value: Float) {
        remote?.volume(value.coerceIn(0f, 1f))
    }

    /** Sets the picked computer's speed and effects, those [cmd] names. */
    fun effects(cmd: LinkCmd.Effects) {
        remote?.effects(cmd)
    }

    /** Now Playing is open: the volume keys are the picked computer's. */
    var volumeKeys = false

    /**
     * The picked computer turned up or down a step, by a volume key: how loud it is then, 0 to
     * 100. Null when the key is the phone's own.
     */
    fun volumeStep(up: Boolean): Int? {
        val r = remote?.takeIf { volumeKeys } ?: return null
        val now = r.view.playing?.state?.volume ?: return null
        val percent = ((now * 100).roundToInt() + if (up) VOLUME_STEP else -VOLUME_STEP).coerceIn(0, 100)
        r.volume(percent / 100f)
        return percent
    }

    /** Moves the music from the phone to the computer [id], and shows it there. */
    fun playThere(id: String) = move(id, { LinkNews.NotThere(it) }) { host, remote ->
        moves.toComputer(host, remote).also {
            if (it == MoveEnd.Done) {
                pick(id)
                sent = true
            }
        }
    }

    /**
     * Moves the music from the computer [id] to the phone, or on to a [speaker] of the phone's
     * ([LinkMoves.toPhone]), and shows the phone again. Explicit songs stay behind when [hideExplicit].
     */
    fun playHere(id: String, hideExplicit: Boolean, speaker: (suspend (play: Boolean) -> Boolean)? = null) = move(id, { LinkNews.NotHere(it) }) { host, remote ->
        moves.toPhone(host, remote, hideExplicit, speaker).also { if (it == MoveEnd.Done) pick(null) }
    }

    /** The computer [id] asks through [remote] for what it plays to go on here: as [playHere], unless the phone can't now. */
    private fun come(id: String, remote: LinkRemote) {
        if (host == null || moving?.isActive == true) return remote.stay()
        move(id, { LinkNews.NotHere(it) }) { host, r -> moves.come(host, r).also { if (it == MoveEnd.Done) pick(null) } }
    }

    /**
     * The phone, or a [speaker] of its, is picked in the place of the computer that is now. What
     * that plays moves along, and so does what was sent there from here. Anything else stays and
     * only the phone's own player is shown again: false then.
     */
    fun bringBack(hideExplicit: Boolean, speaker: (suspend (play: Boolean) -> Boolean)? = null): Boolean {
        val c = _now.value.chosen ?: return false
        val s = c.remote.playing?.state
        // A jam's music is everyone's in it.
        val brings = c.on && s?.track != null && !s.jam && (s.playing || s.loading || sent)
        if (brings) playHere(c.computer.id, hideExplicit, speaker) else pick(null)
        return brings
    }

    private fun move(id: String, failed: (String) -> LinkNews, run: suspend (LinkHost, LinkRemote) -> MoveEnd) {
        val name = _now.value.of(id)?.computer?.name ?: return
        if (moving?.isActive == true) return
        val host = host
        val remote = lines[id]?.remote
        if (host == null || remote == null) {
            _news.tryEmit(failed(name))
            return
        }
        playing?.cancel()
        moving = scope.launch {
            _now.update { it.copy(moving = id) }
            try {
                val end = run(host, remote)
                AppLog.i(TAG, "link: moving the music: $end")
                // A jam's refusal is said as it comes in, as any command's is.
                if (end == MoveEnd.Failed) _news.tryEmit(failed(name))
            } finally {
                _now.update { it.copy(moving = null) }
                tell()
            }
        }
    }

    /** Has the picked computer play [queue] in the place of what it plays; again before that has started, this one counts. */
    internal fun give(queue: LinkQueue) {
        val c = _now.value.chosen ?: return
        val remote = remote ?: return
        playing?.cancel()
        playing = scope.launch {
            val end = moves.give(queue, remote)
            if (end == MoveEnd.Done) sent = true
            if (end == null || end == MoveEnd.Failed) _news.tryEmit(LinkNews.NotPlayed(c.computer.name))
        }
    }

    // ------------------------------------------------------------------ one computer

    /** The connection to one paired computer: it comes up, is kept up, and comes back when it is lost. */
    private inner class Line(val id: String) {
        private var job: Job? = null
        private var last: Job? = null
        private val again = Channel<Unit>(Channel.CONFLATED)

        /** Between two tries. */
        private var waiting = false

        /** While it is connected: the address the live connection goes to. */
        var connectedAt: LinkAddress? = null
            private set

        /** While it is connected: the network the live connection goes over, when known. */
        var connectedNetwork: Network? = null
            private set

        /** While it is connected: what it plays, and asking it for things. */
        var remote: LinkRemote? = null
            private set

        /** While it is connected and can control the phone. */
        var answers: LinkAnswers? = null
            private set

        /** It was lost while it controlled the phone: until when it is wanted back at once. */
        private var missedUntil = 0L

        // Tries go on and on: what the log was told last on each of these lines isn't told again.
        private val unreached = OnChange()
        private val met = OnChange()
        private val ended = OnChange()

        /** The place of the music, for this computer. */
        private val place = object : LinkPlace {
            override val there: Boolean get() = _now.value.picked == id
            override val elsewhere: Boolean get() = _now.value.picked.let { it != null && it != id }
            override val moving: Boolean get() = _now.value.moving != null

            override fun toHere() = pick(null)

            override fun toThere() {
                pick(id)
                sent = true
            }

            override fun watched(on: Boolean) {
                val was = state?.watches == true
                show { it.copy(watches = on) }
                if (was && !on) {
                    // It may want the music back as soon.
                    _now.update { it.copy(watched = true) }
                    stayAwake()
                }
                this@LinkSession.follow()
            }
        }

        private val state: ComputerState? get() = _now.value.of(id)

        /** What this session's `hello` said the phone can do. */
        private var offered: Set<String> = emptySet()

        private fun show(change: (ComputerState) -> ComputerState) = _now.update { now ->
            now.copy(computers = now.computers.map { if (it.computer.id == id) change(it) else it })
        }

        /** It is to be up while [on] is true, and starts over now when [restart] is set. */
        fun follow(on: Boolean, restart: Boolean = false) {
            if (!on) {
                stop()
                return
            }
            if (job == null || restart) start()
        }

        /** Ends the connection for a new one, made with what is kept now. */
        fun restart() {
            if (job != null) start()
        }

        fun stop() {
            val before = job
            job = null
            before?.cancel()
        }

        private fun start() {
            val before = last
            before?.cancel()
            job = scope.launch {
                // What it shows as it ends must not come after what this one shows.
                before?.join()
                stay()
            }.also { last = it }
        }

        /** Tries again now, if it is waiting to. */
        fun wake() {
            if (waiting) again.trySend(Unit)
        }

        /** It was picked: its queue is of use, and it is wanted back when it is gone. */
        fun picked() {
            remote?.wantsQueue = true
            wake()
        }

        /** Another was picked, or the phone. */
        fun left() {
            remote?.wantsQueue = false
            if (remote == null) show { it.copy(remote = RemoteView()) }
        }

        private suspend fun stay() {
            var tries = 0
            // A search costs more than a try: it is for the first one, and when asked.
            var look = true
            while (true) {
                val since = SystemClock.elapsedRealtime()
                val was = once(look)
                if (was && SystemClock.elapsedRealtime() - since > STEADY_MS) tries = 0
                // One that says it does not know this phone will say so again.
                val used = _now.value.picked == id || moves.waitsFor(id) || SystemClock.elapsedRealtime() < missedUntil
                val wait = if (state?.trouble == LinkFail.Unpaired) null else LinkRetries.after(tries, used)
                val asked = woken(wait)
                look = asked || LinkRetries.looks(tries)
                tries = if (asked) 0 else tries + 1
            }
        }

        /** Waits [ms], or without end (null), for the next try: whether it was asked for. */
        private suspend fun woken(ms: Long?): Boolean {
            again.tryReceive()
            waiting = true
            return try {
                if (ms == null) {
                    again.receive()
                    true
                } else {
                    withTimeoutOrNull(ms) { again.receive() } != null
                }
            } finally {
                waiting = false
            }
        }

        /** One connection, from the first try to its end. False when there was none. */
        private suspend fun once(look: Boolean): Boolean {
            show { it.copy(trying = true) }
            val c = try {
                connect(look)
            } catch (e: LinkException) {
                if (unreached.changed(e.why)) AppLog.i(TAG, "link: no connection to a computer: ${e.why}")
                met.reset()
                show { it.copy(trying = false, trouble = e.why, tried = e.tried) }
                return false
            } finally {
                show { it.copy(trying = false) }
            }
            unreached.reset()
            try {
                connectedAt = c.address
                connectedNetwork = networkOf(c)
                serve(c)
            } finally {
                connectedAt = null
                connectedNetwork = null
                c.close()
                remote?.gone()
                remote = null
                answers = null
                // Not when it was let go because the service has left the foreground.
                if (state?.watches == true && watching) {
                    missedUntil = SystemClock.elapsedRealtime() + LINGER_MS
                    stayAwake()
                }
                // The picked one's song stays in view, standing still.
                val at = SystemClock.elapsedRealtime()
                show { it.copy(on = false, caps = emptySet(), watches = false, remote = if (_now.value.picked == id) it.remote.held(at) else RemoteView()) }
                followPicked()
                followControls()
            }
            return true
        }

        /** Where it last was, and then, if [look], where it says it is, or once more where it was. */
        private suspend fun connect(look: Boolean): LinkConnection {
            val last = kept.firstOrNull { it.computer.id == id }?.computer?.allAddresses ?: throw LinkException(LinkFail.Unreachable)
            val first = try {
                return open(last)
            } catch (e: LinkException) {
                e
            }
            if (!look) throw first
            val at = withTimeoutOrNull(LOOK_MS) { discovery.found.mapNotNull { l -> l.firstOrNull { it.id == id } }.first() }?.addresses ?: last
            // One that answered would only say the same again.
            if (last.containsAll(at) && first.why != LinkFail.Unreachable && first.why != LinkFail.Vpn) throw first
            try {
                return open(at)
            } catch (e: LinkException) {
                val why = if (e.why == LinkFail.Unreachable && first.why == LinkFail.Vpn) LinkFail.Vpn else e.why
                throw LinkException(why, (first.tried + e.tried).distinct())
            }
        }

        /** Connects to it at one of [addresses]: the one that worked is kept first, typed ones stay in `typed` as they are. */
        private suspend fun open(addresses: List<LinkAddress>): LinkConnection {
            val k = kept.firstOrNull { it.computer.id == id } ?: throw LinkException(LinkFail.Unreachable)
            offered = LinkCaps.FEATURES + syncing.offers(k.computer)
            val hello = LinkHello("mobile", version, phoneName(), System.currentTimeMillis(), offered)
            val at = ordered(addresses, k.computer.allAddresses.firstOrNull())
            val was = k.computer.allAddresses
            val c = reaching { LinkConnection.open(socketPaths(), at, phoneId(), Paired(id, k.computer.name, k.key), LinkConnection.Timing(clock = SystemClock::elapsedRealtime), hello) }
            // An address removed while the connection was on its way stays removed.
            val dropped = c.address in was
            edit(id) { latest -> if (dropped && c.address !in latest.typed && c.address !in latest.addresses) latest else latest.copy(addresses = (listOf(c.address) + latest.addresses).filter { it.isPrivate && it !in latest.typed }.distinct().take(LinkAddress.MOST)) }
            return c
        }

        /** Runs the session until it ends. */
        private suspend fun serve(c: LinkConnection) = coroutineScope {
            val k = kept.firstOrNull { it.computer.id == id } ?: return@coroutineScope
            val both = LinkCaps.both(c.hello.caps, offered)
            val since = SystemClock.elapsedRealtime()
            if (met.changed(both)) AppLog.i(TAG, "link: connected to a computer, ${both.sorted()}")
            show { it.copy(on = true, trouble = null, caps = both) }
            followPicked()
            val now = System.currentTimeMillis()
            val computer = k.computer.met(c.hello.caps, both, now)
            edit(id) { it.copy(name = LinkWire.name(c.hello.name, it.name), sourcesSince = computer.sourcesSince, playsSince = computer.playsSince, settingsSince = computer.settingsSince) }
            val a = if (LinkCaps.CONTROL in both) LinkAnswers(SystemClock::elapsedRealtime, { controls }, place) { c.send(it) } else null
            val r = LinkRemote(
                this, SystemClock::elapsedRealtime, jumps = (state?.remote?.jumps ?: 0) + 1, out = { c.send(it) }, computer = id, controls = a != null,
                here = {
                    pick(null)
                    a?.arrived()
                },
            ) { v -> show { it.copy(remote = v) } }
            remote = r
            answers = a
            followControls()
            r.wantsQueue = _now.value.picked == id
            val inbox = Channel<LinkIn>(INBOX)
            // Syncing may wait for the disk, or for a source to answer; what plays must not wait for it.
            val synced = Channel<LinkIn>(INBOX)
            val peer = LinkSync.Peer(both - LinkCaps.FEATURES, computer::since, ahead = c.hello.now - now) { c.send(it) }
            // Not at once: a queue that is still being changed would be told half done.
            if (a != null) launch(Dispatchers.Main) { a.run() }
            launch { syncing.serve(peer, { state?.computer?.name ?: k.computer.name }, synced) }
            launch {
                val why = c.run { inbox.trySendBlocking(it) }
                // One that held is always told of; ones that drop right away only once.
                val new = ended.changed(why)
                if (new || SystemClock.elapsedRealtime() - since > STEADY_MS) AppLog.i(TAG, "link: the connection to a computer ended: $why")
                inbox.close()
            }
            try {
                for (m in inbox) {
                    if (m is LinkIn.No && m.code == LinkMoves.JAM) _news.tryEmit(LinkNews.InJam(state?.computer?.name ?: k.computer.name))
                    when (m) {
                        is LinkIn.Items, is LinkIn.Get, is LinkIn.Put -> synced.send(m)
                        is LinkIn.Ask -> {
                            a?.hear(m)
                            // However many it asks for, the screen gets its turn.
                            yield()
                        }
                        else -> r.hear(m)
                    }
                    if (m is LinkIn.State) moves.heard(r, m.state)
                    if (m is LinkIn.Come) come(id, r)
                }
            } finally {
                // The connection's thread may be waiting for room in it.
                inbox.cancel()
                // Waits of the remote's own would hold the session open.
                coroutineContext.cancelChildren()
                if (SystemClock.elapsedRealtime() - since > STEADY_MS) met.reset()
            }
        }
    }

    private companion object {
        const val TAG = "aeri"

        /** How long the connection stays after the app has left the screen. */
        const val LINGER_MS = 60_000L

        /** How long something started outside the app waits for the picked computer. */
        const val REACH_MS = 5_000L

        /** How long a computer that is not where it was is looked for. */
        const val LOOK_MS = 10_000L

        /** How far a volume key turns a computer up or down, in percent. */
        const val VOLUME_STEP = 5

        /** How long the picked computer may be gone before the phone shows its own player again. */
        const val GIVE_UP_MS = 60_000L

        /** A connection that lasted this long was a good one: the waits start over. */
        const val STEADY_MS = 10_000L

        /** Messages taken off the network ahead of the main thread. */
        const val INBOX = 64
    }
}
