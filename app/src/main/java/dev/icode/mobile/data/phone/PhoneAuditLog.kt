package dev.icode.mobile.data.phone

import dev.icode.mobile.domain.phone.ControlLayer
import dev.icode.mobile.domain.phone.ControlTier
import dev.icode.mobile.domain.phone.PhoneAuditEntry
import dev.icode.mobile.domain.phone.VerificationClass
import java.util.concurrent.atomic.AtomicLong

/**
 * Thread-safe bounded ring buffer recording redacted phone-control execution entries (#82, #86).
 * Callers must pass only safe metadata (never raw clipboard text, passwords, OTPs, or tokens).
 */
internal class PhoneAuditLog(
    private val maxEntries: Int = MAX_ENTRIES,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onChange: (List<PhoneAuditEntry>) -> Unit = {},
) {
    private val lock = Any()
    private val nextId = AtomicLong(1L)
    private val ring = ArrayDeque<PhoneAuditEntry>(maxEntries)

    fun record(
        layer: ControlLayer,
        tool: String,
        target: String,
        tier: ControlTier,
        verification: VerificationClass,
        outcome: String,
        detail: String = "",
    ): PhoneAuditEntry {
        val entry = PhoneAuditEntry(
            id = nextId.getAndIncrement(),
            timestampMs = clock(),
            layer = layer,
            tool = clean(tool, MAX_TOOL_CHARS),
            target = clean(target, MAX_TARGET_CHARS),
            tier = tier,
            verification = verification,
            outcome = clean(outcome, MAX_OUTCOME_CHARS),
            detail = clean(detail, MAX_DETAIL_CHARS),
        )
        val snapshot = synchronized(lock) {
            if (ring.size >= maxEntries) ring.removeLast()
            ring.addFirst(entry)
            ring.toList()
        }
        onChange(snapshot)
        return entry
    }

    fun entries(): List<PhoneAuditEntry> = synchronized(lock) { ring.toList() }

    fun clear() {
        val empty = synchronized(lock) {
            ring.clear()
            emptyList<PhoneAuditEntry>()
        }
        onChange(empty)
    }

    private fun clean(raw: String, max: Int): String =
        raw.replace(CONTROL_CHARS, " ").trim().take(max)

    companion object {
        const val MAX_ENTRIES = 100
        private const val MAX_TOOL_CHARS = 48
        private const val MAX_TARGET_CHARS = 80
        private const val MAX_OUTCOME_CHARS = 32
        private const val MAX_DETAIL_CHARS = 120
        private val CONTROL_CHARS = Regex("[\\p{Cntrl}]+")
    }
}
