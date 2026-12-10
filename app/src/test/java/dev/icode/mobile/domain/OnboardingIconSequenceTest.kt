package dev.icode.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingIconSequenceTest {
    @Test fun `each build environment resolves its exact one-time channel sequence`() {
        assertEquals(
            listOf(OnboardingIconStage.Mono, OnboardingIconStage.Development),
            OnboardingIconSequence.stagesFor("Development"),
        )
        assertEquals(
            listOf(OnboardingIconStage.Development, OnboardingIconStage.Staging),
            OnboardingIconSequence.stagesFor("Staging"),
        )
        assertEquals(
            listOf(OnboardingIconStage.Development, OnboardingIconStage.Staging, OnboardingIconStage.Preview),
            OnboardingIconSequence.stagesFor("Preview"),
        )
        assertEquals(
            listOf(OnboardingIconStage.Development, OnboardingIconStage.Staging, OnboardingIconStage.Preview, OnboardingIconStage.Beta),
            OnboardingIconSequence.stagesFor("Beta"),
        )
        assertEquals(
            listOf(
                OnboardingIconStage.Development,
                OnboardingIconStage.Staging,
                OnboardingIconStage.Preview,
                OnboardingIconStage.Beta,
                OnboardingIconStage.Stable,
            ),
            OnboardingIconSequence.stagesFor("Stable"),
        )
    }

    @Test fun `base layer starts solid, incoming sweeps continuously, and final layer settles cleanly`() {
        val stages = OnboardingIconSequence.stagesFor("Preview")
        val start = OnboardingIconSequence.layersAt(stages, 0f)
        assertEquals(1f, start[0].sweep, 0.0001f)
        assertFalse(start[0].occluded)
        assertEquals(0f, start[1].sweep, 0.0001f)
        assertEquals(0f, start[2].sweep, 0.0001f)

        val mid = OnboardingIconSequence.layersAt(stages, 0.5f)
        assertTrue(mid[1].sweep > 0.3f)
        assertTrue(mid[2].sweep > 0f && mid[2].sweep < 1f)

        val end = OnboardingIconSequence.layersAt(stages, 1f)
        assertTrue(end[0].occluded)
        assertTrue(end[1].occluded)
        assertFalse(end[2].occluded)
        assertEquals(1f, end[2].sweep, 0.0001f)
    }
}
