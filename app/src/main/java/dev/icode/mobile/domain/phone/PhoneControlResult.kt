package dev.icode.mobile.domain.phone

/** Typed error codes emitted by all Internal, UI, and Cooperative phone-control steps (#81–#86). */
enum class PhoneErrorCode(val wire: String) {
    NOT_FOUND("NOT_FOUND"),
    AMBIGUOUS("AMBIGUOUS"),
    PERMISSION_DENIED("PERMISSION_DENIED"),
    BACKGROUND_RESTRICTED("BACKGROUND_RESTRICTED"),
    NOT_EXPORTED("NOT_EXPORTED"),
    UNSUPPORTED_TYPE("UNSUPPORTED_TYPE"),
    UNAVAILABLE("UNAVAILABLE"),
    SCREEN_CHANGED("SCREEN_CHANGED"),
    VERIFY_FAILED("VERIFY_FAILED"),
    TIMEOUT("TIMEOUT"),
    USER_INTERRUPTED("USER_INTERRUPTED"),
    HAND_OVER("HAND_OVER"),
}

/** Disambiguated canonical candidate returned on [PhoneErrorCode.AMBIGUOUS]. */
data class PhoneCandidate(
    val packageName: String,
    val label: String,
    val activity: String? = null,
    val versionName: String? = null,
) {
    fun format(): String = buildString {
        append(label).append(" (").append(packageName)
        if (!activity.isNullOrBlank()) append('/').append(activity)
        if (!versionName.isNullOrBlank()) append(" v").append(versionName)
        append(')')
    }
}

/** Closed-loop outcome envelope for any phone-control step. */
sealed interface PhoneStepOutcome {
    data class Success(
        val layer: ControlLayer,
        val summary: String,
        val verifiedBy: VerificationClass,
        val payload: String,
        val agentObservations: Int = 0,
    ) : PhoneStepOutcome

    /** An act on the screen that was carried out, and what shows that it arrived; [instead]: the control that got the press. */
    data class Acted(val summary: String, val proof: PhoneProof, val instead: String? = null) : PhoneStepOutcome

    /** First-class interruption outcome keeping completed verified steps separate from pending work. */
    data class Interrupted(
        val completedSteps: List<String>,
        val pendingStep: String?,
        val layer: ControlLayer = ControlLayer.Ui,
    ) : PhoneStepOutcome

    data class Error(
        val code: PhoneErrorCode,
        val message: String,
        val layer: ControlLayer,
        val recovery: String? = null,
        val candidates: List<PhoneCandidate> = emptyList(),
        val step: String? = null,
        val expectedVersion: Long? = null,
        val actualVersion: Long? = null,
    ) : PhoneStepOutcome

    fun format(): String = when (this) {
        is Success -> payload
        is Acted -> when {
            proof != PhoneProof.None -> summary
            instead != null -> "$summary, but not confirmed: the phone reported the press on ${if (instead.isEmpty()) "another control" else "“$instead”"} instead"
            else -> "$summary, but not confirmed: the phone reported no press and nothing on the screen changed"
        }
        is Interrupted -> buildString {
            append("[${PhoneErrorCode.USER_INTERRUPTED.wire}] Stopped by user (${layer.label})")
            if (completedSteps.isNotEmpty()) {
                append("\nCompleted and verified (do not repeat):")
                completedSteps.forEach { append("\n- ").append(it) }
            } else {
                append("\nCompleted and verified: none")
            }
            if (!pendingStep.isNullOrBlank()) append("\nUnexecuted pending step: ").append(pendingStep)
        }
        is Error -> buildString {
            append('[').append(code.wire).append("] ").append(message)
            if (!step.isNullOrBlank()) append(" (step: ").append(step).append(')')
            if (expectedVersion != null && actualVersion != null) {
                append(" (expected v").append(expectedVersion).append(", actual v").append(actualVersion).append(')')
            }
            if (candidates.isNotEmpty()) {
                append("\nCandidates:")
                candidates.forEach { append("\n- ").append(it.format()) }
            }
            if (!recovery.isNullOrBlank()) append("\nRecovery: ").append(recovery)
        }
    }
}

/** Structured [PhoneException] carrying a typed [PhoneStepOutcome.Error] across tool boundaries. */
class PhoneControlException(val error: PhoneStepOutcome.Error) : PhoneException(error.format())

/** Bounded, redacted audit entry recorded for every phone-control execution (#82, #86). */
data class PhoneAuditEntry(
    val id: Long,
    val timestampMs: Long,
    val layer: ControlLayer,
    val tool: String,
    val target: String,
    val tier: ControlTier,
    val verification: VerificationClass,
    val outcome: String,
    val detail: String = "",
)

/** Live platform preconditions evaluated deterministically by [PhoneControlRouter]. */
data class DeviceControlState(
    val serviceOn: Boolean,
    val shizukuReady: Boolean = false,
    val iCodeForeground: Boolean = false,
    val screenLocked: Boolean = false,
)

/** Routing input for one phone-control operation. */
data class RouteRequest(
    val capabilityId: String,
    val hasCanonicalTarget: Boolean = false,
    val sensitiveBoundary: Boolean = false,
)

/** Deterministic routing decision explaining layer, deciding dimension, cost, verification, and any block. */
data class RouteDecision(
    val spec: PhoneCapabilitySpec,
    val layer: ControlLayer,
    val decidingDimension: String,
    val verification: VerificationClass,
    val expectedCost: OperationCost,
    val tier: ControlTier,
    val blocked: PhoneStepOutcome.Error? = null,
) {
    val allowed: Boolean get() = blocked == null
}

/**
 * Deterministic Internal / UI / Cooperative step router (#82).
 * Never silently falls back across layers: blocked or unimplemented capabilities return typed errors.
 */
object PhoneControlRouter {
    private const val MAX_NARRATION_CHARS = 96

    fun route(
        request: RouteRequest,
        device: DeviceControlState,
        tiers: Map<PhonePolicyCategory, ControlTier> = PhonePolicyCategory.defaults(),
    ): RouteDecision {
        val spec = PhoneCapabilityMatrix.byId(request.capabilityId) ?: return unknownDecision(request.capabilityId)
        val tier = tiers[spec.policyCategory] ?: spec.policyCategory.defaultTier
        val dimension = decidingDimension(spec, request.hasCanonicalTarget)
        val blocked = when {
            request.sensitiveBoundary -> PhoneStepOutcome.Error(
                code = PhoneErrorCode.HAND_OVER,
                message = "Sensitive boundary requires user hand-over",
                layer = spec.layer,
                recovery = "Hand this step to the user with phone_hand_over",
            )
            !spec.implemented -> PhoneStepOutcome.Error(
                code = PhoneErrorCode.UNAVAILABLE,
                message = "${spec.title} is ${spec.status.label} and not yet implemented",
                layer = spec.layer,
                recovery = "Do not silently substitute another layer; report unavailability honestly",
            )
            tier == ControlTier.Never -> PhoneStepOutcome.Error(
                code = PhoneErrorCode.PERMISSION_DENIED,
                message = "${spec.policyCategory.label} is disabled (Never) in Settings › Assistant › Phone Control",
                layer = spec.layer,
                recovery = "Ask the user to change the tier in Settings › Assistant › Phone Control",
            )
            device.screenLocked -> PhoneStepOutcome.Error(
                code = PhoneErrorCode.HAND_OVER,
                message = "Screen is locked — unlock the phone first",
                layer = spec.layer,
                recovery = "Wait for the user to unlock the device",
            )
            spec.status == CapabilityStatus.RequiresService && !device.serviceOn -> PhoneStepOutcome.Error(
                code = PhoneErrorCode.UNAVAILABLE,
                message = "Phone control is off: enable it in Settings › Assistant › Phone Control",
                layer = spec.layer,
                recovery = "Ask the user to enable Phone Control",
            )
            spec.policyCategory == PhonePolicyCategory.ClipboardRead && !device.iCodeForeground -> PhoneStepOutcome.Error(
                code = PhoneErrorCode.BACKGROUND_RESTRICTED,
                message = "Android blocks clipboard reads while iCode is in the background",
                layer = spec.layer,
                recovery = "Foreground iCode or hand over to the user to paste",
            )
            else -> null
        }
        return RouteDecision(spec, spec.layer, dimension, spec.verification, spec.cost, tier, blocked)
    }

    /** Formats a single-line redacted live narration string for the floating pill/panel. */
    fun narrate(layer: ControlLayer, action: String, target: String? = null, outcome: String? = null): String {
        val parts = listOfNotNull(
            layer.label,
            sanitize(action),
            target?.takeIf { it.isNotBlank() }?.let(::sanitize),
            outcome?.takeIf { it.isNotBlank() }?.let(::sanitize),
        )
        return parts.joinToString(" · ").take(MAX_NARRATION_CHARS)
    }

    /** Safe metadata description for sensitive values such as clipboard payloads. */
    fun redactMetadata(mimeType: String, charCount: Int): String = "$mimeType · $charCount chars (redacted)"

    private fun decidingDimension(spec: PhoneCapabilitySpec, hasCanonicalTarget: Boolean): String = when {
        spec.layer == ControlLayer.Cooperative -> "hybrid_identity_and_manipulation"
        hasCanonicalTarget && spec.layer == ControlLayer.Internal -> "canonical_internal_address"
        spec.layer == ControlLayer.Internal -> when (spec.addressing) {
            AddressingClass.CanonicalId -> "canonical_internal_address"
            AddressingClass.IntentSpec -> "typed_android_intent"
            else -> "machine_system_state"
        }
        else -> "human_ui_target"
    }

    private fun unknownDecision(id: String): RouteDecision {
        val fallback = PhoneCapabilitySpec(
            id = id,
            toolName = null,
            title = id,
            layer = ControlLayer.Internal,
            addressing = AddressingClass.SystemState,
            cost = OperationCost(0, 0),
            verification = VerificationClass.None,
            policyCategory = PhonePolicyCategory.ForegroundQuery,
            preconditions = emptyList(),
            status = CapabilityStatus.DeferredP1,
        )
        return RouteDecision(
            spec = fallback,
            layer = ControlLayer.Internal,
            decidingDimension = "unknown_capability",
            verification = VerificationClass.None,
            expectedCost = OperationCost(0, 0),
            tier = ControlTier.Never,
            blocked = PhoneStepOutcome.Error(PhoneErrorCode.NOT_FOUND, "Unknown capability “$id”", ControlLayer.Internal),
        )
    }

    private fun sanitize(text: String): String = text.replace(Regex("[\\r\\n\\t]+"), " ").trim()
}
