package dev.icode.mobile.data.runtime

import android.content.Context
import android.net.ConnectivityManager
import android.net.DnsResolver
import android.net.LinkProperties
import android.net.Network
import android.os.CancellationSignal
import dev.icode.mobile.data.log.BackendLog
import dev.icode.mobile.domain.GuestDnsPacket
import dev.icode.mobile.domain.GuestResolverConfig
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Process-wide coordinator for guest DNS resolution.
 *
 * Owns:
 * 1. A single [GuestDnsProxy] bound once on `127.0.0.1:<port>` for the lifetime of the app
 *    process so running PRoot sessions keep resolving seamlessly across Wi-Fi / 5G / VPN
 *    switches.
 * 2. A [ConnectivityManager.NetworkCallback] tracking Android's active [Network] and
 *    [LinkProperties] (DNS servers + search domains).
 * 3. Atomic updates to `<rootfs>/etc/resolv.conf` whenever iCode owns the file
 *    ([GuestResolverConfig.isManaged]), auto-migrating legacy v0.4.0 installs without
 *    requiring Repair Runtime while preserving user-edited configurations.
 */
internal class GuestResolver private constructor(
    private val appContext: Context,
) {
    private val startLock = Any()
    private val resolvLock = Any()
    private val rootfs: File = RuntimeLayout(appContext).rootfs

    private val connectivityManager: ConnectivityManager? =
        appContext.getSystemService(ConnectivityManager::class.java)

    private val callbackExecutor = Executors.newFixedThreadPool(
        4,
        daemonThreadFactory("icode-dns-cb"),
    )
    private val fallbackExecutor = Executors.newFixedThreadPool(
        4,
        daemonThreadFactory("icode-dns-fb"),
    )
    private val timeoutScheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor(
        daemonThreadFactory("icode-dns-timeout"),
    )

    @Volatile
    private var started = false

    @Volatile
    private var proxy: GuestDnsProxy? = null

    @Volatile
    private var activeNetwork: Network? = null

    @Volatile
    private var activeDnsServers: List<InetAddress> = emptyList()

    @Volatile
    private var activeSearchDomains: String? = null

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            activeNetwork = network
            refreshLinkProperties(network)
            syncResolvConf()
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            activeNetwork = network
            activeDnsServers = linkProperties.dnsServers.toList()
            activeSearchDomains = linkProperties.domains
            syncResolvConf()
        }

        override fun onLost(network: Network) {
            if (activeNetwork == network) {
                val current = runCatching { connectivityManager?.activeNetwork }.getOrNull()
                activeNetwork = current
                if (current != null) {
                    refreshLinkProperties(current)
                } else {
                    activeDnsServers = emptyList()
                    activeSearchDomains = null
                }
                syncResolvConf()
            }
        }
    }

    /**
     * Starts the local DNS stub proxy and network observer (idempotent), then ensures
     * `/etc/resolv.conf` matches the current runtime state.
     */
    fun ensureStarted() {
        if (!started) {
            synchronized(startLock) {
                if (!started) {
                    snapshotCurrentNetwork()
                    proxy = runCatching {
                        GuestDnsProxy(
                            resolveRaw = ::resolveViaAndroid,
                            logWarning = { message, error -> BackendLog.w(TAG, message, error) },
                        )
                    }.onFailure { error ->
                        BackendLog.w(TAG, "Local DNS stub proxy failed to bind; falling back to direct LinkProperties sync", error)
                    }.getOrNull()

                    runCatching {
                        connectivityManager?.registerDefaultNetworkCallback(networkCallback)
                    }.onFailure { error ->
                        BackendLog.w(TAG, "Could not register default network callback for guest DNS", error)
                    }
                    started = true
                }
            }
        }
    }

    /**
     * Returns the bound loopback port of the local DNS stub proxy, or `0` when running in
     * direct `/etc/resolv.conf` fallback mode.
     */
    fun proxyPort(): Int {
        ensureStarted()
        return proxy?.port ?: 0
    }

    /**
     * Atomically updates `<targetRootfs>/etc/resolv.conf` if `/etc` exists and the file is
     * managed by iCode ([GuestResolverConfig.isManaged]). Safe to call at startup, after
     * rootfs extraction/repair, and on network changes.
     */
    fun syncResolvConf(targetRootfs: File = rootfs) {
        ensureStarted()
        synchronized(resolvLock) {
            val etcDir = File(targetRootfs, "etc")
            if (!etcDir.isDirectory) return

            val resolvFile = File(etcDir, "resolv.conf")
            val existing = if (resolvFile.isFile) {
                runCatching { resolvFile.readText() }.getOrNull()
            } else {
                null
            }
            if (!GuestResolverConfig.isManaged(existing)) return

            val desired = GuestResolverConfig.render(
                proxyActive = (proxy?.port ?: 0) > 0,
                hostDnsServers = activeDnsServers.mapNotNull { it.hostAddress },
                rawSearchDomains = activeSearchDomains,
            )
            if (existing == desired) return

            writeAtomically(etcDir, resolvFile, desired)
        }
    }

    private fun snapshotCurrentNetwork() {
        val cm = connectivityManager ?: return
        runCatching {
            val net = cm.activeNetwork
            activeNetwork = net
            if (net != null) {
                refreshLinkProperties(net)
            }
        }.onFailure { error ->
            BackendLog.w(TAG, "Initial network snapshot failed", error)
        }
    }

    private fun refreshLinkProperties(network: Network) {
        val cm = connectivityManager ?: return
        val props = runCatching { cm.getLinkProperties(network) }.getOrNull() ?: return
        activeDnsServers = props.dnsServers.toList()
        activeSearchDomains = props.domains
    }

    /**
     * Primary resolution path via Android's `DnsResolver.rawQuery` (API 29+), with:
     * 1. Automatic per-query fallback to direct `LinkProperties.dnsServers` forwarding if an
     *    OEM ROM returns a `DnsException` or empty answer.
     * 2. A hedged fallback after [HEDGED_FALLBACK_DELAY_MILLIS] while keeping `rawQuery`
     *    alive — so if a router's primary link-local IPv6 resolver (`fe80::1%wlan0`) silently
     *    drops certain record types (e.g. `TXT`) and stalls `netd` for its 5s retry timer,
     *    non-link-local upstream DNS servers answer immediately while Strict Private DNS
     *    (DoT/DoH) networks remain unaffected.
     */
    private fun resolveViaAndroid(query: ByteArray, onComplete: (ByteArray?) -> Unit) {
        val delivered = AtomicBoolean(false)
        val rawFailed = AtomicBoolean(false)
        val fallbackStarted = AtomicBoolean(false)
        val fallbackFailed = AtomicBoolean(false)
        val cancellation = CancellationSignal()
        val network = activeNetwork ?: runCatching { connectivityManager?.activeNetwork }.getOrNull()

        var hedgeTask: java.util.concurrent.ScheduledFuture<*>? = null
        val timeoutTask = timeoutScheduler.schedule({
            cancellation.cancel()
            if (delivered.compareAndSet(false, true)) {
                onComplete(null)
            }
        }, QUERY_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)

        fun finish(answer: ByteArray?) {
            if (delivered.compareAndSet(false, true)) {
                hedgeTask?.cancel(false)
                timeoutTask.cancel(false)
                cancellation.cancel()
                onComplete(answer)
            }
        }

        fun onFallbackExhausted() {
            fallbackFailed.set(true)
            if (rawFailed.get()) finish(null)
        }

        fun startFallback() {
            if (!fallbackStarted.compareAndSet(false, true)) return
            fallbackDirectForward(network, query, ::finish, ::onFallbackExhausted, delivered)
        }

        fun onRawUnavailable() {
            rawFailed.set(true)
            if (fallbackFailed.get()) {
                finish(null)
            } else {
                startFallback()
            }
        }

        hedgeTask = timeoutScheduler.schedule({
            if (!delivered.get()) {
                // Keep rawQuery running in case direct port 53 is blocked (e.g. Strict DoT).
                startFallback()
            }
        }, HEDGED_FALLBACK_DELAY_MILLIS, TimeUnit.MILLISECONDS)

        try {
            DnsResolver.getInstance().rawQuery(
                network,
                query,
                DnsResolver.FLAG_EMPTY,
                callbackExecutor,
                cancellation,
                object : DnsResolver.Callback<ByteArray> {
                    override fun onAnswer(answer: ByteArray, rcode: Int) {
                        if (answer.size >= GuestDnsPacket.HEADER_BYTES) {
                            finish(answer)
                        } else {
                            onRawUnavailable()
                        }
                    }

                    override fun onError(error: DnsResolver.DnsException) {
                        onRawUnavailable()
                    }
                },
            )
        } catch (t: Throwable) {
            BackendLog.w(TAG, "DnsResolver.rawQuery threw; trying direct upstream fallback", t)
            onRawUnavailable()
        }
    }

    /**
     * Per-query fallback forwarding directly to Android's current `LinkProperties.dnsServers`
     * (preserving `Inet6Address` scope IDs such as `fe80::1%wlan0` and binding to [network]).
     * Tries non-link-local servers first since `DnsResolver.rawQuery` already queries
     * link-local router DNS first when advertised at index 0.
     */
    private fun fallbackDirectForward(
        network: Network?,
        query: ByteArray,
        finish: (ByteArray?) -> Unit,
        onExhausted: () -> Unit,
        alreadyDelivered: AtomicBoolean,
    ) {
        if (alreadyDelivered.get()) return
        val usable = activeDnsServers.filterNot { it.isLoopbackAddress || it.isAnyLocalAddress }
        if (usable.isEmpty()) {
            onExhausted()
            return
        }
        val ordered = usable.filterNot { it.isLinkLocalAddress } + usable.filter { it.isLinkLocalAddress }

        fallbackExecutor.execute {
            if (alreadyDelivered.get()) return@execute
            for (server in ordered) {
                if (alreadyDelivered.get()) return@execute
                val reply = forwardUdpThenTcp(network, server, query)
                if (reply != null && reply.size >= GuestDnsPacket.HEADER_BYTES) {
                    finish(reply)
                    return@execute
                }
            }
            onExhausted()
        }
    }

    private fun forwardUdpThenTcp(network: Network?, server: InetAddress, query: ByteArray): ByteArray? {
        val udpReply = forwardUdp(network, server, query)
        if (udpReply != null && udpReply.size >= GuestDnsPacket.HEADER_BYTES) {
            val truncated = (udpReply[2].toInt() and 0x02) != 0
            if (!truncated) return udpReply
            return forwardTcp(network, server, query) ?: udpReply
        }
        return null
    }

    private fun forwardUdp(network: Network?, server: InetAddress, query: ByteArray): ByteArray? =
        runCatching {
            DatagramSocket().use { socket ->
                if (network != null) runCatching { network.bindSocket(socket) }
                socket.soTimeout = DIRECT_FALLBACK_TIMEOUT_MILLIS
                socket.send(DatagramPacket(query, query.size, server, DNS_PORT))
                val buffer = ByteArray(GuestDnsPacket.MAX_UDP_PAYLOAD_BYTES)
                val response = DatagramPacket(buffer, buffer.size)
                socket.receive(response)
                buffer.copyOf(response.length)
            }
        }.getOrNull()

    private fun forwardTcp(network: Network?, server: InetAddress, query: ByteArray): ByteArray? =
        runCatching {
            Socket().use { socket ->
                if (network != null) runCatching { network.bindSocket(socket) }
                socket.soTimeout = DIRECT_FALLBACK_TIMEOUT_MILLIS
                socket.connect(InetSocketAddress(server, DNS_PORT), DIRECT_FALLBACK_TIMEOUT_MILLIS)
                val output = DataOutputStream(socket.getOutputStream())
                output.writeShort(query.size)
                output.write(query)
                output.flush()
                val input = DataInputStream(socket.getInputStream())
                val len = input.readUnsignedShort()
                if (len < GuestDnsPacket.HEADER_BYTES || len > GuestDnsPacket.MAX_TCP_MESSAGE_BYTES) return null
                ByteArray(len).also { input.readFully(it) }
            }
        }.getOrNull()

    private fun writeAtomically(etcDir: File, target: File, content: String) {
        val temp = File(etcDir, TEMP_RESOLV_NAME)
        try {
            temp.writeText(content)
            temp.setReadable(true, false)
            try {
                Files.move(
                    temp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: IOException) {
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (error: Throwable) {
            runCatching { temp.delete() }
            BackendLog.w(TAG, "Failed to update guest /etc/resolv.conf", error)
        }
    }

    companion object {
        private const val TAG = "dns"
        private const val DNS_PORT = 53
        private const val QUERY_TIMEOUT_MILLIS = 12_000L
        private const val HEDGED_FALLBACK_DELAY_MILLIS = 1_500L
        private const val DIRECT_FALLBACK_TIMEOUT_MILLIS = 2_000
        private const val TEMP_RESOLV_NAME = ".resolv.conf.icode.tmp"

        @Volatile
        private var instance: GuestResolver? = null

        fun get(context: Context): GuestResolver =
            instance ?: synchronized(this) {
                instance ?: GuestResolver(context.applicationContext).also { instance = it }
            }

        private fun daemonThreadFactory(prefix: String): ThreadFactory {
            var next = 1
            return ThreadFactory { runnable ->
                Thread(runnable, "$prefix-${next++}").apply { isDaemon = true }
            }
        }
    }
}
