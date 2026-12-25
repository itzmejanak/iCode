package dev.icode.mobile.data.agents

import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentdHostTest {
    @Test fun `parseReadyPort reads valid ready lines and rejects invalid ones`() {
        assertEquals(41234, AgentdHost.parseReadyPort("READY port=41234"))
        assertEquals(80, AgentdHost.parseReadyPort("  READY   port=80  "))
        assertEquals(65535, AgentdHost.parseReadyPort("READY port=65535"))

        assertNull(AgentdHost.parseReadyPort(""))
        assertNull(AgentdHost.parseReadyPort("READY port=0"))
        assertNull(AgentdHost.parseReadyPort("READY port=-1"))
        assertNull(AgentdHost.parseReadyPort("READY port=65536"))
        assertNull(AgentdHost.parseReadyPort("READY port=abc"))
        assertNull(AgentdHost.parseReadyPort("listening on 1234"))
    }

    @Test fun `extractIfChanged unpacks once, skips matching stamp, and updates atomically on change`() {
        val dir = Files.createTempDirectory("agentd-host-test").toFile()
        try {
            val target = File(dir, "usr/local/bin/icode-agentd")
            val stamp = File(dir, "usr/local/bin/.icode-agentd.sha256")
            val v1 = "binary-v1".toByteArray()
            val v2 = "binary-v2-longer".toByteArray()

            // First extraction writes binary, marks executable, and saves stamp.
            assertTrue(AgentdHost.extractIfChanged({ ByteArrayInputStream(v1) }, "aaa111", target, stamp))
            assertArrayEquals(v1, target.readBytes())
            assertTrue(target.canExecute())
            assertEquals("aaa111", stamp.readText())

            // Matching stamp skips re-extraction even if stream would throw.
            assertFalse(AgentdHost.extractIfChanged({ error("should not read") }, "aaa111", target, stamp))

            // New stamp replaces binary and stamp cleanly with no .tmp leftovers.
            assertTrue(AgentdHost.extractIfChanged({ ByteArrayInputStream(v2) }, "bbb222", target, stamp))
            assertArrayEquals(v2, target.readBytes())
            assertTrue(target.canExecute())
            assertEquals("bbb222", stamp.readText())
            assertTrue(target.parentFile!!.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `generateAgentdToken produces unique 64-char lowercase hex strings`() {
        val a = AgentdHost.generateAgentdToken()
        val b = AgentdHost.generateAgentdToken()
        val hex = Regex("^[0-9a-f]{64}$")
        assertTrue(hex.matches(a))
        assertTrue(hex.matches(b))
        assertNotEquals(a, b)
    }
}
