package dev.icode.mobile.data.voice.local

import org.junit.Assert.assertEquals
import org.junit.Test

class TinyAsrTest {
    @Test
    fun `words are written as TinyASR says they are joined`() {
        val lines = """
            [{"text":"Open","start":0.10,"end":0.30},{"text":"Chrome.","start":0.40,"end":0.90}]
            [{"text":"Then","start":1.10,"end":1.30}]

        """.trimIndent()
        assertEquals("Open Chrome. Then", TinyAsr.wordsOf(lines))
        assertEquals("你好", TinyAsr.wordsOf("""[{"text":"你","start":0,"end":1},{"text":"好","start":1,"end":2,"join":true}]"""))
        assertEquals("", TinyAsr.wordsOf(""))
    }
}
