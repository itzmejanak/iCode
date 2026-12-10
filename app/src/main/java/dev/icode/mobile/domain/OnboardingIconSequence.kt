package dev.icode.mobile.domain

import kotlin.math.max
import kotlin.math.min

/**
 * A stage in the one-time environment brand-icon reveal on onboarding screens.
 *
 * Every build resolves its own `BuildConfig.ENVIRONMENT` and plays once smoothly through the
 * release-channel progression, settling permanently on that build's channel icon (never looping).
 */
enum class OnboardingIconStage {
    Mono,
    Development,
    Staging,
    Preview,
    Beta,
    Stable,
}

/** Per-layer visibility state at normalized reveal progress `t` in `0f..1f`. */
data class IconLayerReveal(
    val stage: OnboardingIconStage,
    /** Normalized sweep progress `0f..1f` for this layer; `1f` means fully revealed, `0f` hidden. */
    val sweep: Float,
    /** True when a higher layer has already reached full opacity over this layer. */
    val occluded: Boolean,
)

object OnboardingIconSequence {
    private val pipeline = listOf(
        OnboardingIconStage.Development,
        OnboardingIconStage.Staging,
        OnboardingIconStage.Preview,
        OnboardingIconStage.Beta,
        OnboardingIconStage.Stable,
    )

    private const val LAYER_OVERLAP = 0.34f

    /**
     * Resolves the ordered channel progression for [environment] (`BuildConfig.ENVIRONMENT`).
     * Development reveals from monochrome silhouette to Dev; all later channels reveal from Dev
     * through every preceding channel up to [environment].
     */
    fun stagesFor(environment: String): List<OnboardingIconStage> {
        val target = when (environment.trim().lowercase()) {
            "development", "dev", "debug" -> OnboardingIconStage.Development
            "staging" -> OnboardingIconStage.Staging
            "preview" -> OnboardingIconStage.Preview
            "beta" -> OnboardingIconStage.Beta
            else -> OnboardingIconStage.Stable
        }
        val endIndex = pipeline.indexOf(target)
        if (endIndex <= 0) return listOf(OnboardingIconStage.Mono, OnboardingIconStage.Development)
        return pipeline.subList(0, endIndex + 1)
    }

    /** Total one-time reveal duration in milliseconds scaled smoothly by the number of transitions. */
    fun durationMillis(stages: List<OnboardingIconStage>): Int {
        val transitions = max(1, stages.size - 1)
        return 850 + transitions * 280
    }

    /**
     * Computes overlapping smooth-step sweep values for every layer in [stages] at master progress
     * [progress] (`0f..1f`). The base layer stays solid underneath while incoming layers sweep
     * across with [LAYER_OVERLAP] overlap; once a higher layer reaches full opacity, lower layers
     * are marked [IconLayerReveal.occluded] to keep anti-aliased edges crisp.
     */
    fun layersAt(stages: List<OnboardingIconStage>, progress: Float): List<IconLayerReveal> {
        if (stages.isEmpty()) return emptyList()
        val t = progress.coerceIn(0f, 1f)
        val transitions = max(1, stages.size - 1)
        val stepSpan = 1f / (transitions - LAYER_OVERLAP * (transitions - 1))
        val sweeps = FloatArray(stages.size) { idx ->
            if (idx == 0) {
                1f
            } else {
                val start = (idx - 1) * stepSpan * (1f - LAYER_OVERLAP)
                val end = start + stepSpan
                val local = ((t - start) / max(0.0001f, end - start)).coerceIn(0f, 1f)
                local * local * (3f - 2f * local)
            }
        }
        var topOpaque = 0
        for (idx in 1 until sweeps.size) {
            if (sweeps[idx] >= 0.999f) topOpaque = idx
        }
        return stages.mapIndexed { idx, stage ->
            IconLayerReveal(
                stage = stage,
                sweep = if (idx <= topOpaque) 1f else min(1f, sweeps[idx]),
                occluded = idx < topOpaque,
            )
        }
    }
}
