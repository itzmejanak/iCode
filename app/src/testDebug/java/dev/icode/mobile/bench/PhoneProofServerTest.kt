package dev.icode.mobile.bench

import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The test page's own server: what a page says is kept in order, for its own run only. */
class PhoneProofServerTest {
    private val page = File("src/debug/assets/phone-proof.html")
    private val reports = ProofReports()
    private val server = runBlocking { PhoneProofServer(page.readBytes(), reports).start() }

    @After
    fun stop() = server.close()

    @Test
    fun `serves the page and keeps what it says, in order`() {
        val address = server.open(ProofCase.Growing, run = 1)
        assertEquals(page.readText(), URI(address).toURL().readText())
        assertEquals(204, say(address, """{"at":10,"items":{"tools":["",""]},"error":null}"""))
        assertEquals(204, say(address, """{"at":20,"items":{"tools":["Claude \"Code\"\nनमस्ते",""]},"error":null}"""))
        assertEquals(204, say(address, """{"at":30}"""))
        val report = reports.of(1)
        assertEquals(listOf(10L, 20L), report.states.map { it.at })
        assertEquals(ProofItem("Claude \"Code\"\nनमस्ते", heard = ""), report.states.last().items["tools"])
        assertEquals(30L, report.heardAt)
        assertNull(report.error)
    }

    @Test
    fun `a page left from another run cannot speak for this one`() {
        val address = server.open(ProofCase.Lines, run = 2)
        assertEquals(404, say(address.dropLast(1) + "1", """{"at":10,"items":{"name":["x","x"]}}"""))
        assertEquals(emptyList<ProofState>(), reports.of(2).states)
    }

    @Test
    fun `a page of the run before is sent to the next one`() {
        val before = server.open(ProofCase.Lines, run = 5)
        assertEquals(204, say(before, """{"at":10}"""))
        server.open(ProofCase.Late, run = 6)
        assertEquals(200, say(before, """{"at":20}"""))
        assertEquals("/late/6", answer)
    }

    @Test
    fun `waits for a word said after the act, or says there was none`() = runBlocking {
        val address = server.open(ProofCase.Lines, run = 3)
        say(address, """{"at":10,"items":{"name":["",""]}}""")
        assertNull(reports.after(3, at = 10, limitMillis = 50))
        val waiting = async { reports.after(3, at = 10, limitMillis = 5_000) }
        say(address, """{"at":11,"items":{"name":["Asha","Asha"]}}""")
        assertEquals("Asha", waiting.await()!!.states.last().items.getValue("name").shown)
    }

    @Test
    fun `a page that broke says so, and nonsense is refused`() {
        val address = server.open(ProofCase.Late, run = 4)
        assertEquals(400, say(address, "nonsense"))
        assertEquals(400, say(address, """{"items":{}}"""))
        say(address, """{"at":1,"items":{},"error":"x is not defined"}""")
        say(address, """{"at":2,"items":{},"error":null}""")
        assertEquals("x is not defined", reports.of(4).error)
    }

    @Test
    fun `every case has its section, and loads nothing from outside`() {
        val html = page.readText()
        val sections = Regex("""<section data-case="(\w+)">""").findAll(html).map { it.groupValues[1] }.toList()
        assertEquals(ProofCase.entries.filterNot { it.native }.map { it.id }, sections)
        assertTrue(Regex("""https?://|\bsrc=|@import|<link""").find(html) == null)
    }

    private var answer = ""

    private fun say(address: String, text: String): Int = (URI(address).toURL().openConnection() as HttpURLConnection).run {
        requestMethod = "POST"
        doOutput = true
        outputStream.use { it.write(text.toByteArray()) }
        responseCode.also { code -> if (code == 200) answer = inputStream.reader().readText() }.also { disconnect() }
    }
}
