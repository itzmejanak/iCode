package dev.icode.mobile.domain.phone

import dev.icode.mobile.domain.AgentPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhonePolicyPresetsTest {

    @Test
    fun `groups partition all phone policy categories without duplicates or omissions`() {
        val grouped = PhonePolicyGroup.entries.flatMap { it.categories }
        assertEquals(PhonePolicyCategory.entries.size, grouped.size)
        assertEquals(PhonePolicyCategory.entries.toSet(), grouped.toSet())
    }

    @Test
    fun `every preset defines all phone policy categories`() {
        PhonePolicyPreset.entries.forEach { preset ->
            assertEquals(PhonePolicyCategory.entries.toSet(), preset.tiers.keys)
        }
    }

    @Test
    fun `activePreset and isDefault match presets and return null for custom overrides`() {
        val balanced = AgentPolicy()
        assertEquals(PhonePolicyPreset.Balanced, PhonePolicyPresets.activePreset(balanced))
        assertTrue(PhonePolicyPresets.isDefault(balanced))

        val strict = AgentPolicy(phoneTiers = PhonePolicyPreset.Strict.tiers)
        assertEquals(PhonePolicyPreset.Strict, PhonePolicyPresets.activePreset(strict))
        assertFalse(PhonePolicyPresets.isDefault(strict))

        val autonomous = AgentPolicy(phoneTiers = PhonePolicyPreset.Autonomous.tiers)
        assertEquals(PhonePolicyPreset.Autonomous, PhonePolicyPresets.activePreset(autonomous))
        assertFalse(PhonePolicyPresets.isDefault(autonomous))

        val custom = AgentPolicy(
            phoneTiers = PhonePolicyCategory.defaults() + (PhonePolicyCategory.ClipboardRead to ControlTier.Never),
        )
        assertNull(PhonePolicyPresets.activePreset(custom))
        assertFalse(PhonePolicyPresets.isDefault(custom))
    }

    @Test
    fun `nextTier cycles through all four tiers in order`() {
        assertEquals(ControlTier.Notify, PhonePolicyPresets.nextTier(ControlTier.Free))
        assertEquals(ControlTier.Confirm, PhonePolicyPresets.nextTier(ControlTier.Notify))
        assertEquals(ControlTier.Never, PhonePolicyPresets.nextTier(ControlTier.Confirm))
        assertEquals(ControlTier.Free, PhonePolicyPresets.nextTier(ControlTier.Never))
    }

    @Test
    fun `summary formats presets and custom combinations accurately`() {
        assertEquals("Balanced · 4 confirm", PhonePolicyPresets.summary(AgentPolicy()))
        assertEquals(
            "Strict · 9 confirm · 1 blocked",
            PhonePolicyPresets.summary(AgentPolicy(phoneTiers = PhonePolicyPreset.Strict.tiers)),
        )
        assertEquals(
            "Autonomous · 1 confirm",
            PhonePolicyPresets.summary(AgentPolicy(phoneTiers = PhonePolicyPreset.Autonomous.tiers)),
        )
        val allFree = PhonePolicyCategory.entries.associateWith { ControlTier.Free }
        assertEquals(
            "Custom · ${PhonePolicyCategory.entries.size} silent",
            PhonePolicyPresets.summary(AgentPolicy(phoneTiers = allFree)),
        )
    }
}
