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
            badgeLabel = if (update.required) "REQUIRED" else update.versionName,
            title = if (update.required) "Update required (${update.versionName})" else "iCode ${update.versionName} is available",
            detail = if (update.required) {
                "This build is below the minimum supported version. Keep working and update whenever you are ready."
            } else {
                "Download in the background and install whenever you are ready."
            },
            primaryLabel = if (update.required) "Download now" else "Download",
            secondaryLabel = if (update.required) "Not now" else "Later",
            dismissible = !update.required,
        )
        is UpdateCheck.Downloading -> {
            val pct = update.fraction?.let(::percentOf)
            UpdateOffer(
                versionName = update.versionName,
                tone = UpdateOfferTone.Downloading,
                required = update.required,
                badgeLabel = pct ?: "…",
                title = "Downloading iCode ${update.versionName}",
                detail = "${update.transferred} · SHA-256 verification runs automatically.",
                primaryLabel = "Open Downloads",
                secondaryLabel = "Background",
                dismissible = false,
                progress = update.fraction,
                transferred = update.transferred,
            )
        }
        is UpdateCheck.ReadyToInstall -> UpdateOffer(
            versionName = update.versionName,
            tone = UpdateOfferTone.Ready,
            required = update.required,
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

    /**
     * Decides whether the app-wide centered update modal should open automatically without nagging:
     * optional releases pop once per version, required releases re-pop on the next foreground session,
     * downloads stay open only while watched, and verified APKs pop once when ready to install.
     */
    fun autoPrompt(
        web: WebState,
        promptedReadyVersion: String?,
        watchingDownloadVersion: String?,
        snoozedRequiredSession: Int,
        currentSession: Int,
    ): UpdateOffer? {
        val offer = standing(web.update) ?: return null
        return when (offer.tone) {
            UpdateOfferTone.Optional ->
                offer.takeIf { web.promptedUpdateVersion != it.versionName && web.dismissedUpdateVersion != it.versionName }
            UpdateOfferTone.Required ->
                offer.takeIf { currentSession > snoozedRequiredSession }
            UpdateOfferTone.Downloading ->
                offer.takeIf { watchingDownloadVersion == it.versionName }
            UpdateOfferTone.Ready ->
                offer.takeIf { promptedReadyVersion != it.versionName }
        }
    }
}
