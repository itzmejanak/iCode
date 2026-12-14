package dev.icode.mobile.data.runtime

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import dev.icode.mobile.data.log.BackendLog
import dev.icode.mobile.domain.GuestResolverConfig
import java.io.File
import java.net.InetAddress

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
 *    ([GuestResolverConfig.isManaged]), auto-migrating legacy installs without requiring
 *    Repair Runtime while preserving user-edited configurations.
 */
internal class GuestResolver private constructor(
    private val appContext: Context,
) {
    private val startLock = Any()
    private val resolvLock = Any()
    private val rootfs: File = RuntimeLayout(appContext).rootfs

    private val connectivityManager: ConnectivityManager? =
        appContext.getSystemService(ConnectivityManager::class.java)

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

    /** Starts the local DNS stub proxy and network observer (idempotent). */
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

    /** Returns the bound loopback port of the DNS stub proxy, or `0` in direct fallback mode. */
    fun proxyPort(): Int {
        ensureStarted()
        return proxy?.port ?: 0
    }

    /**
     * Atomically updates `<targetRootfs>/etc/resolv.conf` if `/etc` exists and the file is
     * managed by iCode ([GuestResolverConfig.isManaged]).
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

            GuestDnsUpstream.writeResolvConfAtomically(etcDir, resolvFile, desired)
        }
    }

    private fun resolveViaAndroid(query: ByteArray, onComplete: (ByteArray?) -> Unit) {
        val network = activeNetwork ?: runCatching { connectivityManager?.activeNetwork }.getOrNull()
        GuestDnsUpstream.resolve(network, activeDnsServers, query, onComplete)
    }

    private fun snapshotCurrentNetwork() {
        val cm = connectivityManager ?: return
        runCatching {
            val net = cm.activeNetwork
            activeNetwork = net
            if (net != null) refreshLinkProperties(net)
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

    companion object {
        private const val TAG = "dns"

        @Volatile
        private var instance: GuestResolver? = null

        fun get(context: Context): GuestResolver =
            instance ?: synchronized(this) {
                instance ?: GuestResolver(context.applicationContext).also { instance = it }
            }
    }
}
