package ai.tama.diagnostics

/**
 * A deliberately closed diagnostic schema. Nothing here accepts a conversation, provider,
 * account, exception, log, path or credential. Inputs that originate as strings are parsed into
 * numbers or fixed enum values and discarded before a report can be formatted.
 */
internal object DiagnosticReport {
    enum class Variant { NORMAL_DEBUG, NORMAL_RELEASE, PARALLEL_TEST, OTHER }
    enum class Architecture { ARM64, ARM32, X86_64, X86, OTHER }
    enum class SelectedProfile { AUTO, LEAN, BASIC, FULL, UNAVAILABLE }
    enum class LastProfile { LEAN, BASIC, FULL, NOT_USED, UNAVAILABLE }
    enum class TriState { YES, NO, UNAVAILABLE }
    enum class FailureKind {
        UNREACHABLE, REGION_BLOCKED, SIGNED_OUT, QUOTA, RATE_LIMITED, NO_CREDIT,
        AUTH_REJECTED, ACCESS_DENIED, REQUEST_TOO_LARGE, RESPONSE_LIMIT,
        SERVER_ERROR, PROVIDER_ERROR, OTHER,
        TOOL_CALL_AS_TEXT, MODEL_COST_UNVERIFIED, FREE_CHAT_NOT_ALLOWED, VISION_COST_UNVERIFIED, VISION_UNAVAILABLE,
    }

    data class Version(val major: Int, val minor: Int, val patch: Int, val tamaRevision: Int?, val testRevision: Int? = null)
    data class Failure(val kind: FailureKind, val httpStatus: Int?)
    enum class ImageLane { REFERENCE_EDIT, AUXILIARY_VISION, NATIVE_VISION, AUTOMATIC_VISION }
    enum class ImageStage { MODE, ATTACHMENT, EDITOR_SELECTION, COST_PREFLIGHT, OPERATION_APPROVAL, BEFORE_SEND, TRANSPORT, RESULT, VISION_PREFLIGHT, AUTO_SELECTION }
    enum class ImageRoute { NONE, MANUAL_AGNES_EDIT, AUTOMATIC_AGNES_EDIT, NATIVE_CHAT_VISION, UNAVAILABLE }
    enum class ImageDispatch { NOT_SENT, BOUNDARY_PASSED, RESPONSE_RECEIVED, IMAGE_SAVED, UNAVAILABLE }
    enum class ImageApproval { NOT_REACHED, CHECKING, GRANTED_ONCE, NOT_GRANTED, NOT_APPLICABLE }
    enum class ImageOutcome {
        IN_PROGRESS, STOPPED, SAVED, AUTO_NO_EDIT_ROUTE, REFERENCE_UNAVAILABLE, MANUAL_ROUTE_UNAVAILABLE,
        MODEL_COST_BLOCKED, AUTOMATIC_COST_BLOCKED, FREE_ONLY_BLOCKED, OPERATION_NOT_APPROVED, AUTHORIZATION_CHANGED,
        EDIT_REFUSED, EDIT_UNCONFIRMED, AUXILIARY_VISION_DISABLED_IN_AUTO,
        VISION_NO_ELIGIBLE_ROUTE, VISION_NO_CONFIRMED_CAPABILITY, VISION_APPROVAL_MISSING, VISION_NO_CREDENTIAL,
        VISION_PROFILE_OR_BUDGET, VISION_DISPATCHED, VISION_NOT_OFFERED, VISION_ALREADY_ATTEMPTED,
    }

    enum class Requirement { CHAT, TOOLS, VISION, IMAGE_GENERATION, REFERENCE_EDIT }
    enum class PriceEvidence { UNKNOWN, DOCUMENTED_CHAT, DECLARED_IMAGE, LIST_PRICE, KEY_PLAN_UNCONFIRMED, PAYMENT_REQUIRED }
    enum class EligibilityGate {
        SELECTED, NOT_SELECTED, AUTHORIZATION_CHANGED, DUPLICATE_ID, AMBIGUOUS, DISABLED, HIDDEN, NO_CREDENTIAL,
        DESTINATION_BLOCKED, UNSUPPORTED_TRANSPORT, ROUTE_UNAVAILABLE, NOT_APPROVED, PAYMENT_REQUIRED, FREE_ONLY_BLOCKED,
        UNVERIFIED_COST, GENERAL_COST_PERMISSION, AUTOMATIC_COST_PERMISSION, FREE_ONLY_PIXELS,
        MISSING_CAPABILITY, UNKNOWN_CAPABILITY, PROFILE_TOO_SMALL, UNKNOWN_REQUEST_SIZE, CONTEXT_LIMIT,
        MINUTE_LIMIT, COOLDOWN, EXCLUDED,
    }
    data class EligibilityRow(
        val slot: Int,
        val missing: Set<Requirement>,
        val approved: Boolean,
        val price: PriceEvidence,
        /** The deciding gate, not a list of issues aggregated across other entries. */
        val gate: EligibilityGate,
    )
    /** Only short-lived positional aliases; no stable identifiers or model names. */
    class Eligibility(
        val required: Set<Requirement>,
        val count: Int,
        val selectedSlot: Int?,
        val rows: List<EligibilityRow>,
    )
    const val MAX_ELIGIBILITY_ROWS = 12

    /** These controls are sampled at the start of the recorded decision, never when copying the report. */
    data class ImageAttempt(
        val automaticSelection: Boolean?,
        val generalCostAllowed: Boolean?,
        val automaticCostAllowed: Boolean?,
        val selectedProfile: SelectedProfile,
        val effectiveProfile: LastProfile,
        val lane: ImageLane,
        val stage: ImageStage,
        val route: ImageRoute = ImageRoute.NONE,
        val dispatch: ImageDispatch = ImageDispatch.NOT_SENT,
        val approval: ImageApproval = ImageApproval.NOT_REACHED,
        val outcome: ImageOutcome = ImageOutcome.IN_PROGRESS,
        val plannedProfile: LastProfile = LastProfile.NOT_USED,
        val eligibility: Eligibility? = null,
    )

    fun selectedProfile(name: String?): SelectedProfile = when (name) {
        null -> SelectedProfile.AUTO
        "LEAN" -> SelectedProfile.LEAN
        "BASIC" -> SelectedProfile.BASIC
        "FULL" -> SelectedProfile.FULL
        else -> SelectedProfile.UNAVAILABLE
    }

    data class Snapshot(
        val version: Version?,
        val versionCode: Int,
        val variant: Variant,
        val androidApi: Int,
        val architecture: Architecture,
        val selectedProfile: SelectedProfile = SelectedProfile.UNAVAILABLE,
        val lastProfile: LastProfile = LastProfile.UNAVAILABLE,
        val streaming: TriState = TriState.UNAVAILABLE,
        val compacting: TriState = TriState.UNAVAILABLE,
        val lastFailure: Failure? = null,
        val imageAttempt: ImageAttempt? = null,
    )

    /** Only the project's numeric version convention is accepted, never an arbitrary string. */
    fun version(value: String): Version? {
        val match = Regex("""(\d{1,3})\.(\d{1,3})\.(\d{1,3})(?:-tama\.(\d{1,3})(?:-teste\.(\d{1,3}))?)?""")
            .matchEntire(value) ?: return null
        val (major, minor, patch, revision, test) = match.destructured
        return Version(major.toInt(), minor.toInt(), patch.toInt(), revision.toIntOrNull(), test.toIntOrNull())
    }

    /** Unknown or altered identifiers are never echoed. */
    fun variant(applicationId: String, buildType: String): Variant = when {
        applicationId == "ai.tama.assistant" && buildType == "debug" -> Variant.NORMAL_DEBUG
        applicationId == "ai.tama.assistant" && buildType == "release" -> Variant.NORMAL_RELEASE
        applicationId == "ai.tama.assistant.tamav2test" && buildType == "tamaTest" -> Variant.PARALLEL_TEST
        else -> Variant.OTHER
    }

    /** Do not print device-provided ABI strings outside this explicit list. */
    fun architecture(abis: List<String>): Architecture = abis.firstNotNullOfOrNull {
        when (it) {
            "arm64-v8a" -> Architecture.ARM64
            "armeabi-v7a" -> Architecture.ARM32
            "x86_64" -> Architecture.X86_64
            "x86" -> Architecture.X86
            else -> null
        }
    } ?: Architecture.OTHER

    fun flag(value: Boolean?): TriState = when (value) {
        true -> TriState.YES
        false -> TriState.NO
        null -> TriState.UNAVAILABLE
    }

    /** Fixed labels and fixed enum values make clipboard output independent of user content. */
    fun format(snapshot: Snapshot): String = buildString {
        val v = snapshot.version
        val validVersion = v?.takeIf {
            it.major in 0..999 && it.minor in 0..999 && it.patch in 0..999 &&
                (it.tamaRevision == null || it.tamaRevision in 0..999) &&
                (it.testRevision == null || (snapshot.variant == Variant.PARALLEL_TEST && it.tamaRevision != null && it.testRevision in 0..999))
        }
        val version = validVersion?.let {
            "${it.major}.${it.minor}.${it.patch}" + (it.tamaRevision?.let { rev -> "-tama.$rev" } ?: "") +
                (it.testRevision?.let { rev -> "-teste.$rev" } ?: "")
        } ?: "UNAVAILABLE"
        val packageId = when (snapshot.variant) {
            Variant.NORMAL_DEBUG, Variant.NORMAL_RELEASE -> "ai.tama.assistant"
            Variant.PARALLEL_TEST -> "ai.tama.assistant.tamav2test"
            Variant.OTHER -> "UNAVAILABLE"
        }
        val status = snapshot.lastFailure?.httpStatus?.takeIf { it in 100..599 }?.toString()
            ?: "UNAVAILABLE"
        appendLine("TAMA_DIAGNOSTIC v1")
        appendLine("app_version=$version")
        appendLine("app_version_code=${snapshot.versionCode.takeIf { it > 0 } ?: "UNAVAILABLE"}")
        appendLine("build=${snapshot.variant.name}")
        appendLine("application_id=$packageId")
        appendLine("android_api=${snapshot.androidApi.takeIf { it in 1..100 } ?: "UNAVAILABLE"}")
        appendLine("architecture=${snapshot.architecture.name}")
        appendLine("profile_selected=${snapshot.selectedProfile.name}")
        appendLine("profile_last=${snapshot.lastProfile.name}")
        appendLine("response_in_progress=${snapshot.streaming.name}")
        appendLine("compacting=${snapshot.compacting.name}")
        appendLine("last_error_kind=${snapshot.lastFailure?.kind?.name ?: "UNAVAILABLE"}")
        append("last_error_http=$status")
        if (snapshot.variant == Variant.PARALLEL_TEST) snapshot.imageAttempt?.let { attempt ->
            appendLine()
            appendLine("image_automatic_selection=${flag(attempt.automaticSelection).name}")
            appendLine("image_general_cost_allowed=${flag(attempt.generalCostAllowed).name}")
            appendLine("image_automatic_cost_allowed=${flag(attempt.automaticCostAllowed).name}")
            appendLine("image_profile_selected=${attempt.selectedProfile.name}")
            appendLine("image_profile_planned=${attempt.plannedProfile.name}")
            appendLine("image_profile_effective=${attempt.effectiveProfile.name}")
            appendLine("image_lane=${attempt.lane.name}")
            appendLine("image_stage=${attempt.stage.name}")
            appendLine("image_route=${attempt.route.name}")
            appendLine("image_dispatch=${attempt.dispatch.name}")
            appendLine("image_operation_approval=${attempt.approval.name}")
            append("image_outcome=${attempt.outcome.name}")
            attempt.eligibility?.let { selection ->
                fun needs(values: Set<Requirement>) = Requirement.entries.filter { it in values }
                    .joinToString(",") { it.name }.ifEmpty { "NONE" }
                val count = selection.count.coerceAtLeast(0)
                val rows = selection.rows.asSequence().filter { it.slot in 1..count }.distinctBy { it.slot }
                    .take(MAX_ELIGIBILITY_ROWS).toList()
                appendLine()
                appendLine("image_selection_needs=${needs(selection.required)}")
                val selected = selection.selectedSlot?.takeIf { slot -> rows.any { it.slot == slot && it.gate == EligibilityGate.SELECTED } }
                appendLine("image_selection_selected=${selected?.let { "C$it" } ?: "NONE"}")
                append("image_selection_candidates=$count")
                for (row in rows) {
                    appendLine()
                    append("image_selection_C${row.slot}=gate:${row.gate.name};missing:${needs(row.missing)};approved:${flag(row.approved).name};price:${row.price.name}")
                }
            }
        }
    }
}
