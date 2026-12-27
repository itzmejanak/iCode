package dev.icode.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SlashCommandRulesTest {
    @Test fun `trigger only activates at index zero without whitespace`() {
        assertEquals(SlashTrigger(""), SlashCommandRules.trigger("/"))
        assertEquals(SlashTrigger("mod"), SlashCommandRules.trigger("/mod"))
        assertNull(SlashCommandRules.trigger(""))
        assertNull(SlashCommandRules.trigger("hi /mod"))
        assertNull(SlashCommandRules.trigger("/init now"))
    }

    @Test fun `catalog deduplicates lowercase names with agent command winning`() {
        val agentCompact = AgentSlashCommand("compact", "Agent native compaction", kind = AgentSlashKind.Command)
        val agentSkill = AgentSlashCommand("review-pr", "Review PR", argumentHint = "url", kind = AgentSlashKind.Skill)
        val merged = SlashCommandRules.catalog(listOf(agentCompact, agentSkill), hasWorkspace = true, externalAgent = true)

        assertEquals("Agent native compaction", merged.first { it.name == "compact" }.description)
        assertEquals(AgentSlashKind.Command, merged.first { it.name == "compact" }.kind)
        assertEquals(1, merged.count { it.name.equals("compact", ignoreCase = true) })
        assertTrue(merged.any { it.name == "model" && it.kind == AgentSlashKind.App })
        assertTrue(merged.any { it.name == "rewind" && it.kind == AgentSlashKind.App })

        val noWs = SlashCommandRules.catalog(emptyList(), hasWorkspace = false, externalAgent = true)
        assertTrue(noWs.none { it.name == "rewind" })
        assertTrue(noWs.none { it.name == "compact" })

        val builtIn = SlashCommandRules.catalog(emptyList(), hasWorkspace = false, externalAgent = false)
        assertTrue(builtIn.any { it.name == "compact" && it.kind == AgentSlashKind.App })
        assertTrue(builtIn.none { it.name == "rewind" })
    }

    @Test fun `catalog normalizes leading slash, prefers Command over Skill and App, and deduplicates mixed case`() {
        val merged = SlashCommandRules.catalog(
            listOf(
                AgentSlashCommand("/Review", "Skill review", kind = AgentSlashKind.Skill),
                AgentSlashCommand("review", "Native review", kind = AgentSlashKind.Command),
                AgentSlashCommand("/model", "Agent model switcher", kind = AgentSlashKind.Command),
                AgentSlashCommand("   ", "Blank ignored", kind = AgentSlashKind.Command),
                AgentSlashCommand("audit", "First audit", kind = AgentSlashKind.Skill),
                AgentSlashCommand("AUDIT", "Dup audit", kind = AgentSlashKind.Skill),
            ),
            hasWorkspace = true,
            externalAgent = true,
        )
        assertEquals(1, merged.count { it.name.equals("review", ignoreCase = true) })
        assertEquals(AgentSlashKind.Command, merged.first { it.name.equals("review", true) }.kind)
        assertEquals("Native review", merged.first { it.name.equals("review", true) }.description)

        assertEquals(1, merged.count { it.name.equals("model", ignoreCase = true) })
        assertEquals(AgentSlashKind.Command, merged.first { it.name.equals("model", true) }.kind)
        assertEquals(1, merged.count { it.name.equals("audit", ignoreCase = true) })
        assertEquals("First audit", merged.first { it.name.equals("audit", true) }.description)
    }

    @Test fun `filter ranks exact, prefix, substring, and description matches`() {
        val items = listOf(
            AgentSlashCommand("init", "Initialize model config"),
            AgentSlashCommand("model-info", "Inspect details"),
            AgentSlashCommand("my-model", "Custom helper"),
            AgentSlashCommand("model", "Switch model"),
        )
        assertEquals(listOf("model", "model-info", "my-model", "init"), SlashCommandRules.filter(items, "model").map { it.name })
        assertEquals(items, SlashCommandRules.filter(items, ""))
    }

    @Test fun `group sections browsing and flattens filtered results`() {
        val items = listOf(
            AgentSlashCommand("init", kind = AgentSlashKind.Command),
            AgentSlashCommand("deploy", kind = AgentSlashKind.Skill),
            AgentSlashCommand("model", kind = AgentSlashKind.App),
        )
        val browsing = SlashCommandRules.group(items, browsing = true)
        assertEquals(listOf(AgentSlashKind.Command, AgentSlashKind.Skill, AgentSlashKind.App), browsing.map { it.first })
        val filtered = SlashCommandRules.group(items, browsing = false)
        assertEquals(1, filtered.size)
        assertNull(filtered.single().first)
    }

    @Test fun `parseInvocation routes App, Command, Skill, multiline args, conflicts, and unknown text`() {
        val catalog = SlashCommandRules.catalog(
            listOf(
                AgentSlashCommand("review", kind = AgentSlashKind.Command),
                AgentSlashCommand("audit", kind = AgentSlashKind.Skill),
                AgentSlashCommand("model", "Agent native model", kind = AgentSlashKind.Command),
            ),
            hasWorkspace = true,
            externalAgent = true,
        )
        // Native agent command overrides App /model
        val nativeModel = SlashCommandRules.parseInvocation("/model", catalog) as? SlashInvocation.Agent
        assertNotNull(nativeModel)
        assertEquals("model", nativeModel!!.command.name)

        assertEquals(SlashInvocation.App("new"), SlashCommandRules.parseInvocation("/new", catalog))
        assertEquals(SlashInvocation.None, SlashCommandRules.parseInvocation("/new extra", catalog))
        assertEquals(SlashInvocation.None, SlashCommandRules.parseInvocation("/compact", catalog))

        val rev = SlashCommandRules.parseInvocation("/review branch main\nfocus security", catalog) as? SlashInvocation.Agent
        assertNotNull(rev)
        assertEquals("review", rev!!.command.name)
        assertEquals("branch main\nfocus security", rev.args)

        val skill = SlashCommandRules.parseInvocation("/audit src/", catalog) as? SlashInvocation.Agent
        assertNotNull(skill)
        assertEquals(AgentSlashKind.Skill, skill!!.command.kind)
        assertEquals("src/", skill.args)

        assertEquals(SlashInvocation.None, SlashCommandRules.parseInvocation("/unknown", catalog))
        assertEquals(SlashInvocation.None, SlashCommandRules.parseInvocation("hi /review", catalog))
    }
}
