package dev.icode.mobile.data.runtime

import android.net.DnsResolver
import android.net.Network
import android.os.CancellationSignal
import dev.icode.mobile.data.log.BackendLog
import dev.icode.mobile.domain.GuestDnsPacket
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
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Android upstream DNS resolution (`DnsResolver.rawQuery` + hedged direct `LinkProperties`
 * UDP/TCP fallback) and atomic `/etc/resolv.conf` writes used by [GuestResolver].
 */
internal object GuestDnsUpstream {
    private const val TAG = "dns"
    private const val DNS_PORT = 53
    private const val QUERY_TIMEOUT_MILLIS = 12_000L
    private const val HEDGED_FALLBACK_DELAY_MILLIS = 1_500L
    private const val DIRECT_TIMEOUT_MILLIS = 2_000
    private const val TEMP_RESOLV_NAME = ".resolv.conf.icode.tmp"

    private val callbackExecutor = Executors.newFixedThreadPool(4, daemonThreadFactory("icode-dns-cb"))
    private val fallbackExecutor = Executors.newFixedThreadPool(4, daemonThreadFactory("icode-dns-fb"))
    private val timeoutScheduler: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor(daemonThreadFactory("icode-dns-timeout"))

    /**
     * Resolves a raw DNS query via Android's `DnsResolver.rawQuery` (API 29+), with a
     * hedged direct fallback to [fallbackServers] after [HEDGED_FALLBACK_DELAY_MILLIS]
     * while keeping `rawQuery` alive for Strict Private DNS (DoT/DoH) networks.
     */
    fun resolve(
        network: Network?,
        fallbackServers: List<InetAddress>,
        query: ByteArray,
        onComplete: (ByteArray?) -> Unit,
    ) {
        val delivered = AtomicBoolean(false)
        val rawFailed = AtomicBoolean(false)
        val fallbackStarted = AtomicBoolean(false)
        val fallbackFailed = AtomicBoolean(false)
        val cancellation = CancellationSignal()

        var hedgeTask: ScheduledFuture<*>? = null
        val timeoutTask = timeoutScheduler.schedule({
            cancellation.cancel()
            if (delivered.compareAndSet(false, true)) onComplete(null)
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
            fallbackDirectForward(network, fallbackServers, query, ::finish, ::onFallbackExhausted, delivered)
        }

        fun onRawUnavailable() {
            rawFailed.set(true)
            if (fallbackFailed.get()) finish(null) else startFallback()
        }

        hedgeTask = timeoutScheduler.schedule({
            if (!delivered.get()) startFallback()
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
                        if (answer.size >= GuestDnsPacket.HEADER_BYTES) finish(answer) else onRawUnavailable()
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

    fun writeResolvConfAtomically(etcDir: File, target: File, content: String) {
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

    private fun fallbackDirectForward(
        network: Network?,
        servers: List<InetAddress>,
        query: ByteArray,
        finish: (ByteArray?) -> Unit,
        onExhausted: () -> Unit,
        alreadyDelivered: AtomicBoolean,
    ) {
        if (alreadyDelivered.get()) return
        val usable = servers.filterNot { it.isLoopbackAddress || it.isAnyLocalAddress }
        if (usable.isEmpty()) {
            onExhausted()
            return
        }
        // Prefer non-link-local upstreams first since netd already tried link-local router DNS.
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
                socket.soTimeout = DIRECT_TIMEOUT_MILLIS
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
                socket.soTimeout = DIRECT_TIMEOUT_MILLIS
                socket.connect(InetSocketAddress(server, DNS_PORT), DIRECT_TIMEOUT_MILLIS)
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

    private fun daemonThreadFactory(prefix: String): ThreadFactory {
        var next = 1
        return ThreadFactory { runnable ->
            Thread(runnable, "$prefix-${next++}").apply { isDaemon = true }
        }
    }
}
