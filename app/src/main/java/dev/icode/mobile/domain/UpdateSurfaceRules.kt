package dev.icode.mobile.domain

/** Visual tone for an app-level update availability surface (#76). */
enum class UpdateOfferTone { Optional, Required, Downloading, Ready }

/**
 * Pure presentation model derived from [UpdateCheck] so Home, Workspace, Settings Root, and the
 * update bottom sheet share one consistent, non-gating update offer (#76).
 */
data class UpdateOffer(
    val versionName: String,
    val tone: UpdateOfferTone,
    val required: Boolean,
    val chipLabel: String,
    val badgeLabel: String,
    val title: String,
    val detail: String,
    val primaryLabel: String,
    val secondaryLabel: String,
    val dismissible: Boolean,
    val progress: Float? = null,
    val transferred: String? = null,
)

/** Rules deciding when and how app-level update surfaces appear without gating local work (#76). */
object UpdateSurfaceRules {
    /** Standing update offer for Settings › Application / About regardless of optional dismissal. */
    fun standing(update: UpdateCheck): UpdateOffer? = when (update) {
        is UpdateCheck.Available -> UpdateOffer(
            versionName = update.versionName,
            tone = if (update.required) UpdateOfferTone.Required else UpdateOfferTone.Optional,
            required = update.required,
            chipLabel = if (update.required) "Update · ${update.versionName}" else "↑ ${update.versionName}",
            badgeLabel = if (update.required) "REQUIRED" else update.versionName,
            title = if (update.required) "Update required (${update.versionName})" else "iCode ${update.versionName} is available",
            detail = if (update.required) {
                "This build is below the minimum supported version. Keep working and update whenever you are ready."
            } else {
                "Download in the background and install whenever you are ready."
            },
            primaryLabel = if (update.required) "Download now" else "Download",
            secondaryLabel = if (update.required) "Not now" else "Dismiss",
            dismissible = !update.required,
        )
        is UpdateCheck.Downloading -> {
            val pct = update.fraction?.let(::percentOf)
            UpdateOffer(
                versionName = update.versionName,
                tone = UpdateOfferTone.Downloading,
                required = update.required,
                chipLabel = pct ?: "Updating…",
                badgeLabel = pct ?: "…",
                title = "Downloading iCode ${update.versionName}",
                detail = "${update.transferred} · SHA-256 verification runs automatically.",
                primaryLabel = "Open Downloads",
                secondaryLabel = "Hide",
                dismissible = false,
                progress = update.fraction,
                transferred = update.transferred,
            )
        }
        is UpdateCheck.ReadyToInstall -> UpdateOffer(
            versionName = update.versionName,
            tone = UpdateOfferTone.Ready,
            required = update.required,
            chipLabel = "Install",
            badgeLabel = "INSTALL",
            title = "iCode ${update.versionName} is ready",
            detail = "Verified SHA-256 package is ready. Tap Install to update and restart iCode.",
            primaryLabel = "Install update",
            secondaryLabel = "Later",
            dismissible = false,
            progress = 1f,
        )
        UpdateCheck.Idle, UpdateCheck.Checking, UpdateCheck.UpToDate, is UpdateCheck.Failed -> null
    }

    /**
     * App-level ambient offer for Home status bar, Settings gear dot, and Workspace rail.
     * Respects optional version dismissal; automatically re-surfaces for a newer version, required
     * updates, active downloads, or a verified APK ready to install.
     */
    fun visible(web: WebState): UpdateOffer? {
        val offer = standing(web.update) ?: return null
        if (offer.dismissible && web.dismissedUpdateVersion == offer.versionName) return null
        return offer
    }
}
