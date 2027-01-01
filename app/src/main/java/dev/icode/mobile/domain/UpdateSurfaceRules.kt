package dev.icode.mobile.domain

enum class UpdateOfferTone { Optional, Required, Downloading, Ready }

/** How an update stands, for the tag beside About in Settings and the dot on a workspace's gear (#76); the line of news says the rest. */
data class UpdateOffer(val versionName: String, val tone: UpdateOfferTone, val badgeLabel: String, val title: String)

object UpdateSurfaceRules {
    /** Settings has it whether or not it was put away. */
    fun standing(update: UpdateCheck): UpdateOffer? = when (update) {
        is UpdateCheck.Available ->
            if (update.required) UpdateOffer(update.versionName, UpdateOfferTone.Required, "REQUIRED", "iCode needs an update")
            else UpdateOffer(update.versionName, UpdateOfferTone.Optional, update.versionName, "iCode ${update.versionName} is there")
        is UpdateCheck.Downloading -> UpdateOffer(update.versionName, UpdateOfferTone.Downloading, update.fraction?.let(::percentOf) ?: "…", "Downloading iCode ${update.versionName}")
        is UpdateCheck.ReadyToInstall -> UpdateOffer(update.versionName, UpdateOfferTone.Ready, "INSTALL", "iCode ${update.versionName} is ready")
        UpdateCheck.Idle, UpdateCheck.Checking, UpdateCheck.UpToDate, is UpdateCheck.Failed -> null
    }

    /** The gear's dot: not for an offer the user put away, until a newer one comes. */
    fun visible(web: WebState): UpdateOffer? =
        standing(web.update)?.takeUnless { it.tone == UpdateOfferTone.Optional && web.dismissedUpdateVersion == it.versionName }
}
