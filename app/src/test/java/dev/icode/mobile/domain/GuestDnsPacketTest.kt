package dev.icode.mobile.domain

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuestDnsPacketTest {

    private fun buildQuery(
        id: Int = 0x1234,
        rd: Boolean = true,
        ednsUdpSize: Int? = null,
    ): ByteArray {
        val question = byteArrayOf(
            6, 'g'.code.toByte(), 'i'.code.toByte(), 't'.code.toByte(), 'h'.code.toByte(), 'u'.code.toByte(), 'b'.code.toByte(),
            3, 'c'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(),
            0,
            0, 1, // QTYPE = A
            0, 1, // QCLASS = IN
        )
        val opt = if (ednsUdpSize != null) {
            byteArrayOf(
                0, // root name
                0, 41, // TYPE = OPT
                ((ednsUdpSize ushr 8) and 0xFF).toByte(), (ednsUdpSize and 0xFF).toByte(),
                0, 0, 0, 0, // extended RCODE / flags
                0, 0, // RDLENGTH = 0
            )
        } else {
            ByteArray(0)
        }
        val header = ByteArray(12)
        header[0] = ((id ushr 8) and 0xFF).toByte()
        header[1] = (id and 0xFF).toByte()
        header[2] = if (rd) 0x01 else 0x00
        header[5] = 1 // QDCOUNT = 1
        header[11] = if (ednsUdpSize != null) 1 else 0 // ARCOUNT
        return header + question + opt
    }

    @Test
    fun `isValidQuery validates header length and QR bit`() {
        assertTrue(GuestDnsPacket.isValidQuery(buildQuery()))
        assertFalse(GuestDnsPacket.isValidQuery(ByteArray(11)))
        val response = buildQuery().also { it[2] = (it[2].toInt() or 0x80).toByte() }
        assertFalse(GuestDnsPacket.isValidQuery(response))
    }

    @Test
    fun `restoreTransactionId rewrites mismatched id without mutating input`() {
        val query = buildQuery(id = 0xABCD)
        val response = buildQuery(id = 0x0042).also { it[2] = 0x81.toByte() }
        val fixed = GuestDnsPacket.restoreTransactionId(response, query)
        assertEquals(0xAB.toByte(), fixed[0])
        assertEquals(0xCD.toByte(), fixed[1])
        assertEquals(0x00.toByte(), response[0])
    }

    @Test
    fun `clientUdpPayloadSize parses EDNS0 OPT record and clamps bounds`() {
        assertEquals(512, GuestDnsPacket.clientUdpPayloadSize(buildQuery(ednsUdpSize = null)))
        assertEquals(1232, GuestDnsPacket.clientUdpPayloadSize(buildQuery(ednsUdpSize = 1232)))
        assertEquals(512, GuestDnsPacket.clientUdpPayloadSize(buildQuery(ednsUdpSize = 256)))
        assertEquals(4096, GuestDnsPacket.clientUdpPayloadSize(buildQuery(ednsUdpSize = 8192)))
    }

    @Test
    fun `fitUdpPayload leaves small replies intact and sets TC bit cleanly on oversized replies`() {
        val query = buildQuery(id = 0x4455)
        val small = query.copyOf().also { it[2] = 0x81.toByte() }
        assertArrayEquals(small, GuestDnsPacket.fitUdpPayload(small, 512))

        val oversized = ByteArray(700)
        query.copyInto(oversized)
        oversized[2] = 0x81.toByte() // QR=1, RD=1
        oversized[7] = 5 // ANCOUNT = 5
        oversized[9] = 2 // NSCOUNT = 2
        oversized[11] = 1 // ARCOUNT = 1

        val truncated = GuestDnsPacket.fitUdpPayload(oversized, 512)
        assertEquals(query.size, truncated.size)
        assertEquals(0x83.toByte(), truncated[2]) // QR=1, TC=1, RD=1
        assertEquals(1, truncated[5].toInt()) // QDCOUNT preserved
        assertEquals(0, truncated[7].toInt()) // ANCOUNT cleared
        assertEquals(0, truncated[9].toInt()) // NSCOUNT cleared
        assertEquals(0, truncated[11].toInt()) // ARCOUNT cleared
    }

    @Test
    fun `servFailFor builds RFC 1035 SERVFAIL preserving query id and question`() {
        assertNull(GuestDnsPacket.servFailFor(ByteArray(4)))
        val query = buildQuery(id = 0xBEEF, rd = true)
        val reply = GuestDnsPacket.servFailFor(query)
        assertNotNull(reply)
        requireNotNull(reply)
        assertEquals(query.size, reply.size)
        assertEquals(0xBE.toByte(), reply[0])
        assertEquals(0xEF.toByte(), reply[1])
        assertEquals(0x81.toByte(), reply[2]) // QR=1, RD=1
        assertEquals(0x82.toByte(), reply[3]) // RA=1, RCODE=SERVFAIL(2)
        assertEquals(1, reply[5].toInt()) // QDCOUNT = 1
        assertEquals(0, reply[7].toInt()) // ANCOUNT = 0
    }
}
