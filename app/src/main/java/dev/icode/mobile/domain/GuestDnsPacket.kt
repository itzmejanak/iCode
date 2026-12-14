package dev.icode.mobile.domain

/**
 * Pure RFC 1035 / RFC 6891 (EDNS0) wire-format helpers for iCode's local DNS stub proxy.
 *
 * Every function bounds-checks untrusted packet bytes so malformed inputs never throw or
 * loop indefinitely.
 */
object GuestDnsPacket {
    const val HEADER_BYTES = 12
    const val DEFAULT_UDP_PAYLOAD_BYTES = 512
    const val MAX_UDP_PAYLOAD_BYTES = 4096
    const val MAX_TCP_MESSAGE_BYTES = 65535

    private const val OPT_TYPE = 41
    private const val FLAG_QR = 0x80
    private const val FLAG_TC = 0x02
    private const val FLAG_RD = 0x01
    private const val FLAG_OPCODE_MASK = 0x78
    private const val FLAG_RA = 0x80
    private const val RCODE_SERVFAIL = 0x02

    /** True when [packet] has a valid DNS header and is a query (`QR == 0`). */
    fun isValidQuery(packet: ByteArray): Boolean {
        if (packet.size < HEADER_BYTES || packet.size > MAX_TCP_MESSAGE_BYTES) return false
        return (packet[2].toInt() and FLAG_QR) == 0
    }

    /**
     * Returns a copy of [response] whose 2-byte Transaction ID matches [query].
     * Android's `DnsResolver.rawQuery` may rewrite the Transaction ID on some ROMs;
     * restoring the client's ID keeps strict stub resolvers (glibc, Go, dig) happy.
     */
    fun restoreTransactionId(response: ByteArray, query: ByteArray): ByteArray {
        if (response.size < HEADER_BYTES || query.size < 2) return response
        if (response[0] == query[0] && response[1] == query[1]) return response
        return response.copyOf().also {
            it[0] = query[0]
            it[1] = query[1]
        }
    }

    /**
     * Extracts the client's advertised EDNS0 UDP payload size from the query's `OPT`
     * additional record (RFC 6891), clamped to `[512, 4096]`. Returns `512` when no
     * valid `OPT` record is present.
     */
    fun clientUdpPayloadSize(query: ByteArray): Int {
        if (query.size < HEADER_BYTES) return DEFAULT_UDP_PAYLOAD_BYTES
        val qdCount = readUInt16(query, 4)
        val anCount = readUInt16(query, 6)
        val nsCount = readUInt16(query, 8)
        val arCount = readUInt16(query, 10)
        if (arCount == 0) return DEFAULT_UDP_PAYLOAD_BYTES

        var offset = HEADER_BYTES
        repeat(qdCount) {
            offset = skipName(query, offset)
            if (offset < 0 || offset + 4 > query.size) return DEFAULT_UDP_PAYLOAD_BYTES
            offset += 4
        }
        repeat(anCount + nsCount) {
            offset = skipResourceRecord(query, offset)
            if (offset < 0) return DEFAULT_UDP_PAYLOAD_BYTES
        }
        repeat(arCount) {
            val nameEnd = skipName(query, offset)
            if (nameEnd < 0 || nameEnd + 10 > query.size) return DEFAULT_UDP_PAYLOAD_BYTES
            val rrType = readUInt16(query, nameEnd)
            val rrClass = readUInt16(query, nameEnd + 2)
            val rdLength = readUInt16(query, nameEnd + 8)
            val next = nameEnd + 10 + rdLength
            if (next > query.size) return DEFAULT_UDP_PAYLOAD_BYTES
            if (rrType == OPT_TYPE) {
                return rrClass.coerceIn(DEFAULT_UDP_PAYLOAD_BYTES, MAX_UDP_PAYLOAD_BYTES)
            }
            offset = next
        }
        return DEFAULT_UDP_PAYLOAD_BYTES
    }

    /**
     * Ensures [response] fits inside [maxUdpBytes]. If it exceeds [maxUdpBytes], builds
     * a valid RFC 1035 truncated (`TC=1`) response preserving the header and question
     * section (with answer/authority/additional counts zeroed) so the client retries cleanly
     * over TCP instead of receiving a mid-record corrupt packet.
     */
    fun fitUdpPayload(response: ByteArray, maxUdpBytes: Int): ByteArray {
        val limit = maxUdpBytes.coerceAtLeast(DEFAULT_UDP_PAYLOAD_BYTES)
        if (response.size <= limit || response.size < HEADER_BYTES) return response

        val qdCount = readUInt16(response, 4)
        val questionEnd = findQuestionSectionEnd(response, qdCount)
        val keepQuestion = questionEnd in HEADER_BYTES..limit
        val outLength = if (keepQuestion) questionEnd else HEADER_BYTES

        val truncated = response.copyOf(outLength)
        truncated[2] = (truncated[2].toInt() or FLAG_TC).toByte()
        if (!keepQuestion) {
            writeUInt16(truncated, 4, 0)
        }
        writeUInt16(truncated, 6, 0)  // ANCOUNT = 0
        writeUInt16(truncated, 8, 0)  // NSCOUNT = 0
        writeUInt16(truncated, 10, 0) // ARCOUNT = 0
        return truncated
    }

    /**
     * Synthesizes an immediate RFC 1035 `SERVFAIL` reply for [query] (used when the phone
     * is offline or every upstream resolver fails) so guest tools fail promptly instead
     * of stalling for full resolver timeout windows.
     */
    fun servFailFor(query: ByteArray): ByteArray? {
        if (query.size < HEADER_BYTES) return null
        val qdCount = readUInt16(query, 4)
        val questionEnd = findQuestionSectionEnd(query, qdCount)
        val keepQuestion = questionEnd in HEADER_BYTES..DEFAULT_UDP_PAYLOAD_BYTES
        val outLength = if (keepQuestion) questionEnd else HEADER_BYTES

        val reply = ByteArray(outLength)
        reply[0] = query[0]
        reply[1] = query[1]
        // QR=1, preserve OPCODE and RD, clear AA and TC.
        reply[2] = (FLAG_QR or (query[2].toInt() and (FLAG_OPCODE_MASK or FLAG_RD))).toByte()
        // RA=1, RCODE=SERVFAIL (2).
        reply[3] = (FLAG_RA or RCODE_SERVFAIL).toByte()
        if (keepQuestion) {
            writeUInt16(reply, 4, qdCount)
            query.copyInto(reply, destinationOffset = HEADER_BYTES, startIndex = HEADER_BYTES, endIndex = questionEnd)
        }
        return reply
    }

    private fun findQuestionSectionEnd(packet: ByteArray, qdCount: Int): Int {
        var offset = HEADER_BYTES
        repeat(qdCount) {
            offset = skipName(packet, offset)
            if (offset < 0 || offset + 4 > packet.size) return -1
            offset += 4
        }
        return offset
    }

    private fun skipResourceRecord(packet: ByteArray, start: Int): Int {
        val nameEnd = skipName(packet, start)
        if (nameEnd < 0 || nameEnd + 10 > packet.size) return -1
        val rdLength = readUInt16(packet, nameEnd + 8)
        val end = nameEnd + 10 + rdLength
        return if (end <= packet.size) end else -1
    }

    private fun skipName(packet: ByteArray, start: Int): Int {
        var offset = start
        var labels = 0
        while (offset < packet.size && labels < 128) {
            val len = packet[offset].toInt() and 0xFF
            when {
                len == 0 -> return offset + 1
                (len and 0xC0) == 0xC0 -> return if (offset + 2 <= packet.size) offset + 2 else -1
                (len and 0xC0) != 0 -> return -1
                else -> {
                    offset += 1 + len
                    if (offset > packet.size) return -1
                    labels++
                }
            }
        }
        return -1
    }

    private fun readUInt16(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)

    private fun writeUInt16(data: ByteArray, offset: Int, value: Int) {
        data[offset] = ((value ushr 8) and 0xFF).toByte()
        data[offset + 1] = (value and 0xFF).toByte()
    }
}
