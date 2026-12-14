package dev.icode.mobile.data.runtime

import dev.icode.mobile.domain.GuestDnsPacket
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GuestDnsProxyTest {

    private val loopback: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

    private fun sampleQuery(id: Int = 0x2468, ednsUdpSize: Int? = null): ByteArray {
        val question = byteArrayOf(
            7, 'e'.code.toByte(), 'x'.code.toByte(), 'a'.code.toByte(), 'm'.code.toByte(),
            'p'.code.toByte(), 'l'.code.toByte(), 'e'.code.toByte(),
            3, 'c'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(),
            0,
            0, 1,
            0, 1,
        )
        val opt = if (ednsUdpSize != null) {
            byteArrayOf(
                0,
                0, 41,
                ((ednsUdpSize ushr 8) and 0xFF).toByte(), (ednsUdpSize and 0xFF).toByte(),
                0, 0, 0, 0,
                0, 0,
            )
        } else {
            ByteArray(0)
        }
        return ByteArray(12).apply {
            this[0] = ((id ushr 8) and 0xFF).toByte()
            this[1] = (id and 0xFF).toByte()
            this[2] = 0x01 // RD=1
            this[5] = 1 // QDCOUNT=1
            this[11] = if (ednsUdpSize != null) 1 else 0
        } + question + opt
    }

    private fun fakeResponse(query: ByteArray, responseId: Int, extraAnswerBytes: Int = 16): ByteArray {
        val base = ByteArray(query.size + extraAnswerBytes)
        query.copyInto(base)
        base[0] = ((responseId ushr 8) and 0xFF).toByte()
        base[1] = (responseId and 0xFF).toByte()
        base[2] = 0x81.toByte() // QR=1, RD=1
        base[3] = 0x80.toByte() // RA=1, NOERROR
        base[7] = 1 // ANCOUNT=1
        return base
    }

    @Test
    fun `UDP query restores rewritten transaction id and survives malformed packets`() {
        val proxy = GuestDnsProxy(
            resolveRaw = { query, done ->
                // Simulate Android netd rewriting TxID to 0x0001.
                done(fakeResponse(query, responseId = 0x0001))
            },
        )
        proxy.use {
            assertTrue(proxy.port > 0)
            DatagramSocket().use { client ->
                client.soTimeout = 3_000
                // Send malformed garbage first; listener must stay alive.
                client.send(DatagramPacket(byteArrayOf(1, 2, 3), 3, loopback, proxy.port))

                val query = sampleQuery(id = 0x7A9C)
                client.send(DatagramPacket(query, query.size, loopback, proxy.port))

                val buf = ByteArray(4096)
                val replyPacket = DatagramPacket(buf, buf.size)
                client.receive(replyPacket)
                val reply = buf.copyOf(replyPacket.length)

                assertEquals(0x7A.toByte(), reply[0])
                assertEquals(0x9C.toByte(), reply[1])
                assertEquals(0x81.toByte(), reply[2])
                assertEquals(1, reply[7].toInt())
            }
        }
    }

    @Test
    fun `oversized UDP answer returns clean TC=1 and TCP listener delivers full answer`() {
        val proxy = GuestDnsProxy(
            resolveRaw = { query, done ->
                done(fakeResponse(query, responseId = 0x9999, extraAnswerBytes = 900))
            },
        )
        proxy.use {
            val query = sampleQuery(id = 0x1357, ednsUdpSize = null) // 512B UDP limit

            // 1. UDP returns valid truncated TC=1 packet without mid-record corruption.
            DatagramSocket().use { udpClient ->
                udpClient.soTimeout = 3_000
                udpClient.send(DatagramPacket(query, query.size, loopback, proxy.port))
                val buf = ByteArray(4096)
                val replyPacket = DatagramPacket(buf, buf.size)
                udpClient.receive(replyPacket)
                val udpReply = buf.copyOf(replyPacket.length)

                assertEquals(0x13.toByte(), udpReply[0])
                assertEquals(0x57.toByte(), udpReply[1])
                assertTrue((udpReply[2].toInt() and 0x02) != 0) // TC=1
                assertEquals(0, udpReply[7].toInt()) // ANCOUNT=0
                assertTrue(udpReply.size <= GuestDnsPacket.DEFAULT_UDP_PAYLOAD_BYTES)
            }

            // 2. TCP retry on the exact same port gets the full untruncated answer.
            Socket().use { tcpClient ->
                tcpClient.soTimeout = 3_000
                tcpClient.connect(InetSocketAddress(loopback, proxy.port), 3_000)
                val out = DataOutputStream(tcpClient.getOutputStream())
                val input = DataInputStream(tcpClient.getInputStream())

                out.writeShort(query.size)
                out.write(query)
                out.flush()

                val len = input.readUnsignedShort()
                val tcpReply = ByteArray(len).also { input.readFully(it) }
                assertEquals(query.size + 900, tcpReply.size)
                assertEquals(0x13.toByte(), tcpReply[0])
                assertEquals(0x57.toByte(), tcpReply[1])
                assertEquals(0, tcpReply[2].toInt() and 0x02) // TC=0
                assertEquals(1, tcpReply[7].toInt()) // ANCOUNT=1
            }
        }
    }

    @Test
    fun `upstream failure returns immediate SERVFAIL instead of timing out`() {
        val proxy = GuestDnsProxy(
            resolveRaw = { _, done -> done(null) },
        )
        proxy.use {
            DatagramSocket().use { client ->
                client.soTimeout = 3_000
                val query = sampleQuery(id = 0xCAFE)
                client.send(DatagramPacket(query, query.size, loopback, proxy.port))
                val buf = ByteArray(512)
                val packet = DatagramPacket(buf, buf.size)
                client.receive(packet)
                val reply = buf.copyOf(packet.length)

                assertEquals(0xCA.toByte(), reply[0])
                assertEquals(0xFE.toByte(), reply[1])
                assertEquals(0x02, reply[3].toInt() and 0x0F) // RCODE = SERVFAIL
            }
        }
    }
}
