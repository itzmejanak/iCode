package dev.icode.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class CompactFoldersTest {
    @Test fun `compacts single-child folder chain and stops at branch`() {
        val children = mapOf(
            "a" to "b",
            "b" to "c",
            "c" to null,
        )
        val chain = CompactFolders.compact("a", { it }, { it }, { children[it] })
        assertEquals("c", chain.leaf)
        assertEquals("a/b/c", chain.name)
        assertEquals(listOf("a", "b", "c"), chain.visited)
    }

    @Test fun `guards against cycles and caps depth`() {
        val loop = mapOf("a" to "b", "b" to "a")
        val cycled = CompactFolders.compact("a", { it }, { it }, { loop[it] })
        assertEquals("b", cycled.leaf)
        assertEquals("a/b", cycled.name)

        val deep = CompactFolders.compact("0", { it }, { it }, { (it.toInt() + 1).toString() }, maxDepth = 4)
        assertEquals("3", deep.leaf)
        assertEquals("0/1/2/3", deep.name)
        assertEquals(4, deep.visited.size)
    }
}
