package dev.icode.mobile.data.runtime

import dev.icode.mobile.domain.GuestDnsPacket
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.BindException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.Semaphore
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Loopback-only UDP + TCP DNS stub proxy (`127.0.0.1:<ephemeral-port>`).
 *
 * PRoot redirects guest traffic aimed at `127.0.0.53:53` (and `::ffff:127.0.0.53:53`)
 * to this port so every guest process resolves through Android's active network stack
 * (Wi-Fi, cellular, link-local IPv6, Private DNS DoT/DoH, VPNs) without rebinding
 * across network changes.
 *
 * Kept free of Android framework types so UDP/TCP framing, TxID restoration, EDNS0
 * truncation, and concurrency bounds are directly unit-testable on JVM.
 */
internal class GuestDnsProxy(
    private val resolveRaw: (query: ByteArray, onComplete: (ByteArray?) -> Unit) -> Unit,
    private val logWarning: (message: String, error: Throwable?) -> Unit = { _, _ -> },
    private val queryTimeoutMillis: Long = DEFAULT_QUERY_TIMEOUT_MILLIS,
) : Closeable {

    private val closed = AtomicBoolean(false)
    private val inFlight = Semaphore(MAX_IN_FLIGHT_QUERIES)
    private val tcpSocket: ServerSocket
    private val udpSocket: DatagramSocket
    private val workerPool: ThreadPoolExecutor
    private val udpThread: Thread
    private val tcpThread: Thread

    /** The loopback port on which both UDP and TCP listeners are bound. */
    val port: Int

    init {
        val (tcp, udp) = bindMatchingLoopbackSockets()
        tcpSocket = tcp
        udpSocket = udp
        port = tcp.localPort

        val workerIds = AtomicInteger(1)
        val daemonFactory = ThreadFactory { runnable ->
            Thread(runnable, "icode-dns-worker-${workerIds.getAndIncrement()}").apply { isDaemon = true }
        }
        workerPool = ThreadPoolExecutor(
            1,
            MAX_WORKER_THREADS,
            30L,
            TimeUnit.SECONDS,
            LinkedBlockingQueue(MAX_QUEUED_TASKS),
            daemonFactory,
        )

        udpThread = Thread(::runUdpLoop, "icode-dns-udp-$port").apply {
            isDaemon = true
            start()
        }
        tcpThread = Thread(::runTcpLoop, "icode-dns-tcp-$port").apply {
            isDaemon = true
            start()
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { udpSocket.close() }
        runCatching { tcpSocket.close() }
        workerPool.shutdownNow()
    }

    private fun runUdpLoop() {
        val receiveBuffer = ByteArray(GuestDnsPacket.MAX_UDP_PAYLOAD_BYTES)
        while (!closed.get()) {
            val packet = DatagramPacket(receiveBuffer, receiveBuffer.size)
            try {
                udpSocket.receive(packet)
            } catch (e: SocketException) {
                if (closed.get()) break
                logWarning("DNS UDP listener socket error", e)
                continue
            } catch (e: IOException) {
                if (closed.get()) break
                logWarning("DNS UDP receive error", e)
                continue
            }

            val length = packet.length
            val clientAddress = packet.socketAddress
            val query = receiveBuffer.copyOf(length)
            if (!GuestDnsPacket.isValidQuery(query)) continue

            if (!inFlight.tryAcquire()) {
                sendUdpServFail(query, clientAddress)
                continue
            }

            val submitted = runCatching {
                workerPool.execute { handleUdpQuery(query, clientAddress) }
            }.isSuccess
            if (!submitted) {
                inFlight.release()
                sendUdpServFail(query, clientAddress)
            }
        }
    }

    private fun handleUdpQuery(query: ByteArray, clientAddress: java.net.SocketAddress) {
        val completed = AtomicBoolean(false)
        val maxUdpBytes = GuestDnsPacket.clientUdpPayloadSize(query)

        fun finish(answer: ByteArray?) {
            if (!completed.compareAndSet(false, true)) return
            try {
                val baseReply = answer?.takeIf { it.size >= GuestDnsPacket.HEADER_BYTES }
                    ?: GuestDnsPacket.servFailFor(query)
                    ?: return
                val matched = GuestDnsPacket.restoreTransactionId(baseReply, query)
                val finalReply = GuestDnsPacket.fitUdpPayload(matched, maxUdpBytes)
                if (!closed.get()) {
                    udpSocket.send(DatagramPacket(finalReply, finalReply.size, clientAddress))
                }
            } catch (e: IOException) {
                if (!closed.get()) logWarning("DNS UDP reply send failed", e)
            } finally {
                inFlight.release()
            }
        }

        try {
            resolveRaw(query, ::finish)
        } catch (t: Throwable) {
            logWarning("DNS UDP upstream dispatch failed", t)
            finish(null)
        }
    }

    private fun sendUdpServFail(query: ByteArray, clientAddress: java.net.SocketAddress) {
        val reply = GuestDnsPacket.servFailFor(query) ?: return
        runCatching {
            if (!closed.get()) {
                udpSocket.send(DatagramPacket(reply, reply.size, clientAddress))
            }
        }
    }

    private fun runTcpLoop() {
        while (!closed.get()) {
            val client: Socket = try {
                tcpSocket.accept()
            } catch (e: SocketException) {
                if (closed.get()) break
                logWarning("DNS TCP listener socket error", e)
                continue
            } catch (e: IOException) {
                if (closed.get()) break
                logWarning("DNS TCP accept error", e)
                continue
            }

            if (!inFlight.tryAcquire()) {
                runCatching { client.close() }
                continue
            }

            val submitted = runCatching {
                workerPool.execute { handleTcpConnection(client) }
            }.isSuccess
            if (!submitted) {
                inFlight.release()
                runCatching { client.close() }
            }
        }
    }

    private fun handleTcpConnection(client: Socket) {
        try {
            client.use { socket ->
                socket.soTimeout = TCP_SOCKET_TIMEOUT_MILLIS
                socket.tcpNoDelay = true
                val input = DataInputStream(socket.getInputStream())
                val output = DataOutputStream(socket.getOutputStream())

                repeat(MAX_QUERIES_PER_TCP_CONNECTION) {
                    if (closed.get()) return
                    val messageLength = try {
                        input.readUnsignedShort()
                    } catch (_: EOFException) {
                        return
                    }
                    if (messageLength < GuestDnsPacket.HEADER_BYTES || messageLength > GuestDnsPacket.MAX_TCP_MESSAGE_BYTES) {
                        return
                    }
                    val query = ByteArray(messageLength)
                    input.readFully(query)
                    if (!GuestDnsPacket.isValidQuery(query)) return

                    val answer = resolveBlocking(query)
                    val baseReply = answer?.takeIf { it.size >= GuestDnsPacket.HEADER_BYTES }
                        ?: GuestDnsPacket.servFailFor(query)
                        ?: return
                    val matched = GuestDnsPacket.restoreTransactionId(baseReply, query)
                    if (matched.size > GuestDnsPacket.MAX_TCP_MESSAGE_BYTES) return

                    output.writeShort(matched.size)
                    output.write(matched)
                    output.flush()
                }
            }
        } catch (_: IOException) {
            // Client closed early or timed out; normal for DNS TCP connections.
        } finally {
            inFlight.release()
        }
    }

    private fun resolveBlocking(query: ByteArray): ByteArray? {
        val latch = CountDownLatch(1)
        val result = AtomicReference<ByteArray?>(null)
        val completed = AtomicBoolean(false)
        try {
            resolveRaw(query) { answer ->
                if (completed.compareAndSet(false, true)) {
                    result.set(answer)
                    latch.countDown()
                }
            }
            latch.await(queryTimeoutMillis, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (t: Throwable) {
            logWarning("DNS TCP upstream dispatch failed", t)
        }
        return result.get()
    }

    private companion object {
        const val MAX_BIND_ATTEMPTS = 16
        const val MAX_IN_FLIGHT_QUERIES = 64
        const val MAX_WORKER_THREADS = 16
        const val MAX_QUEUED_TASKS = 128
        const val MAX_QUERIES_PER_TCP_CONNECTION = 16
        const val TCP_SOCKET_TIMEOUT_MILLIS = 12_000
        const val DEFAULT_QUERY_TIMEOUT_MILLIS = 12_000L

        val LOOPBACK: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

        fun bindMatchingLoopbackSockets(): Pair<ServerSocket, DatagramSocket> {
            var lastError: IOException? = null
            repeat(MAX_BIND_ATTEMPTS) {
                val tcp = ServerSocket()
                try {
                    tcp.reuseAddress = true
                    tcp.bind(InetSocketAddress(LOOPBACK, 0), 32)
                    val candidatePort = tcp.localPort
                    val udp = DatagramSocket(InetSocketAddress(LOOPBACK, candidatePort))
                    return tcp to udp
                } catch (e: BindException) {
                    lastError = e
                    runCatching { tcp.close() }
                } catch (e: IOException) {
                    runCatching { tcp.close() }
                    throw e
                }
            }
            throw lastError ?: IOException("Unable to bind matching loopback TCP/UDP DNS stub sockets")
        }
    }
}
