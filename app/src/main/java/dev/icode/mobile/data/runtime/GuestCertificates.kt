package dev.icode.mobile.data.runtime

import dev.icode.mobile.data.log.BackendLog
import java.io.File
import java.security.KeyStore
import java.util.Base64

/**
 * Whom the runtime trusts on the internet, from its first second (docs/runtime-and-terminal.md). The base
 * system has no certificates until `ca-certificates` comes with a tool, and a program that starts before
 * reads none, once: icode-agentd then failed every download, Retry too, until iCode started again. So it
 * gets the phone's own where there are none; the package puts Ubuntu's in their place when it comes.
 */
internal object GuestCertificates {
    /** Where Go, OpenSSL, GnuTLS and Python look on Ubuntu. */
    const val BUNDLE = "etc/ssl/certs/ca-certificates.crt"

    /** Leaves a bundle that is there alone; [trusted] is asked only without one. */
    fun write(rootfs: File, trusted: () -> List<ByteArray> = ::phones) {
        val bundle = File(rootfs, BUNDLE)
        if (bundle.length() > 0) return
        runCatching {
            val certificates = trusted()
            check(certificates.isNotEmpty()) { "Android names no certificate" }
            bundle.parentFile?.mkdirs()
            // Whole or not at all: what is there is never written again.
            val part = File(bundle.parentFile, ".icode-certificates")
            part.writeText(text(certificates))
            check(part.renameTo(bundle)) { "The bundle could not be put in place" }
        }.onFailure { BackendLog.w("runtime", "The runtime has no certificates yet", it) }
    }

    private fun text(certificates: List<ByteArray>): String {
        val base64 = Base64.getMimeEncoder(64, "\n".toByteArray())
        return certificates.joinToString("", "# ${RuntimeLayout.MANAGED} the phone's own certificates, until ca-certificates is installed.\n") {
            "-----BEGIN CERTIFICATE-----\n${base64.encodeToString(it)}\n-----END CERTIFICATE-----\n"
        }
    }

    /** Android's own, without those the user switched off or added: apps do not trust the added ones either. */
    private fun phones(): List<ByteArray> {
        val store = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
        return store.aliases().asSequence().filter { it.startsWith("system:") }.mapNotNull { store.getCertificate(it)?.encoded }.toList()
    }
}
