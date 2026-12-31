package dev.icode.mobile.data.runtime

import java.io.File
import java.nio.file.Files
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The runtime has certificates before anything runs in it (docs/runtime-and-terminal.md). */
class GuestCertificatesTest {
    private val rootfs = Files.createTempDirectory("certificates").toFile()
    private val bundle = File(rootfs, GuestCertificates.BUNDLE)

    @After fun clean() {
        rootfs.deleteRecursively()
    }

    @Test fun `a new runtime gets the phone's, whole, and the file says whose they are`() {
        val phones = trusted()
        GuestCertificates.write(rootfs) { phones.map { it.encoded } }
        assertTrue(bundle.useLines { it.first() }.startsWith("# ${RuntimeLayout.MANAGED} "))
        val pem = bundle.readText().substringAfter('\n')
        assertEquals(phones, CertificateFactory.getInstance("X.509").generateCertificates(pem.byteInputStream()).toList())
        assertTrue(pem.lines().all { it.length <= 64 })
        assertEquals(listOf(bundle.name), bundle.parentFile!!.list()!!.toList())
    }

    @Test fun `Ubuntu's own are left alone, and Android is not even asked`() {
        bundle.parentFile!!.mkdirs()
        bundle.writeText("Ubuntu's")
        GuestCertificates.write(rootfs) { error("asked") }
        assertEquals("Ubuntu's", bundle.readText())
    }

    @Test fun `without any to give there is no empty bundle, which would trust nobody for good`() {
        GuestCertificates.write(rootfs) { emptyList() }
        assertFalse(bundle.exists())
        GuestCertificates.write(rootfs) { trusted().take(1).map { it.encoded } }
        assertTrue(bundle.length() > 0)
    }

    private fun trusted(): List<X509Certificate> = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        .apply { init(null as KeyStore?) }.trustManagers.filterIsInstance<X509TrustManager>().single().acceptedIssuers.toList().also { assertTrue(it.isNotEmpty()) }
}
