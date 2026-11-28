package com.openminis.app.ui.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.compose.foundation.lazy.LazyListState
import com.openminis.app.agent.Level
import com.openminis.app.agent.ToolLoopDetector
import com.openminis.app.browser.BrowserActionInput
import ai.tama.chat.AttachmentVision // nanoMuse
import ai.tama.diagnostics.DiagnosticReport
import ai.tama.diagnostics.LocalEligibility // nanoMuse: local model aliases for the selection witness.
import ai.tama.pricing.DocumentedFreeChat
import ai.tama.media.ImageShortcutRunner
import ai.tama.media.ReferenceImageEditor
import ai.tama.media.ReferenceEditAttachment
import ai.tama.media.ConversationImages
import ai.tama.router.ReferenceEditIntent
import ai.tama.router.ImageConversationQuestion
import ai.tama.router.Shortcut
import ai.tama.scheduled.TestRoutinePrompt // nanoMuse: scope a fresh alarm prompt to its own setup and stream.
import ai.tama.scheduled.TestRoutineRetry // nanoMuse: anchor unattended replay to an existing row.
import ai.tama.tools.BrowserFollowThrough
import com.openminis.app.tools.VisionGroupResolver
import com.openminis.app.browser.BrowserTabPool
import io.github.nanomuse.browser.nmBrowserHandOver // nanoMuse
import io.github.nanomuse.chat.ContextMaintenance // nanoMuse
import io.github.nanomuse.chat.CompactHistory // nanoMuse
import io.github.nanomuse.chat.CompactSummary // nanoMuse
import io.github.nanomuse.chat.CompactSummaryIdleTimeoutException // nanoMuse
import io.github.nanomuse.chat.CompactSummaryOutputException // nanoMuse
import io.github.nanomuse.chat.ContextBudget // nanoMuse
import io.github.nanomuse.chat.ContextEstimate // nanoMuse
import ai.tama.chat.PromptSize // nanoMuse: count-only prompt diagnostics
import ai.tama.chat.PromptProfiles // nanoMuse: one snapshot for the actual outbound profile
import ai.tama.router.AutoModelStore
import ai.tama.router.AutoModelRuntime
import ai.tama.router.AutoModelTurn
import ai.tama.router.ModelHealth
import ai.tama.router.ModelRouter
import ai.tama.router.Need
import ai.tama.router.Profile
import ai.tama.router.ProviderBudget
import ai.tama.router.ProviderBudgetStore
import ai.tama.router.Route
import ai.tama.router.SessionState
import ai.tama.router.TurnRequestPlanner
import ai.tama.router.TurnRouter
import io.github.nanomuse.chat.ContextCalibrationStore // nanoMuse
import io.github.nanomuse.chat.ContextTrimming // nanoMuse
import io.github.nanomuse.chat.ContextTrimStore // nanoMuse
import io.github.nanomuse.chat.ContextUsageMeter // nanoMuse
import io.github.nanomuse.chat.ContextErrors // nanoMuse
import io.github.nanomuse.chat.CheckpointReplay // nanoMuse
import io.github.nanomuse.chat.ContextTurns // nanoMuse
import com.openminis.app.data.db.MessageEntity
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Extension
import com.openminis.app.data.BPETokenizer
import com.openminis.app.data.ContextPolicy
import com.openminis.app.logging.AppLogger
import com.openminis.app.data.FileMentionIndex
import com.openminis.app.data.db.CompactMarkerEntity
import com.openminis.app.data.model.AgentContentPart
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.LLMError
import com.openminis.app.data.model.LLMMessage
import com.openminis.app.data.model.LLMModel
import com.openminis.app.data.model.LLMStreamChunk
import com.openminis.app.data.model.LLMUsage
import com.openminis.app.data.model.ModelEntry
import com.openminis.app.data.model.ModelGroup
import com.openminis.app.data.model.ProviderCredential
import com.openminis.app.data.model.ProviderInstance
import com.openminis.app.data.model.ProviderType
import com.openminis.app.data.model.RoutingStrategy
import com.openminis.app.data.model.normalizeModalityName
import com.openminis.app.data.model.hasImageInput
import com.openminis.app.data.model.ThinkingLevel
import com.openminis.app.R
import com.openminis.app.data.repository.ChatRepository
import com.openminis.app.data.repository.MemoryRepository
import com.openminis.app.data.repository.ProviderRepository
import com.openminis.app.provider.ImageBudget
import com.openminis.app.provider.LLMProvider
import com.openminis.app.provider.ProviderFactory
import com.openminis.app.provider.catalogMaxThinkingLevel
import com.openminis.app.provider.effectiveMaxThinkingLevel
import com.openminis.app.agent.shell.BashismDetector
import com.openminis.app.agent.shell.BashismReminder
import com.openminis.app.agent.shell.OnDemandBash
import com.openminis.app.sandbox.ExecutionCoordinator
import com.openminis.app.terminal.MinisOpenUrlBroker
import com.openminis.app.terminal.MinisUrlMarker
import com.openminis.app.tools.AgentTools
import com.openminis.app.tools.FileEditTool
import com.openminis.app.tools.FileReadTool
import com.openminis.app.tools.FileWriteTool
import com.openminis.app.tools.MemoryTools
import com.openminis.app.tools.ReadImageTool
import com.openminis.app.tools.ToolExecutionResult
import com.openminis.app.offload.OffloadPermissionManager
import com.openminis.app.service.SessionActivityTracker
import com.openminis.app.service.SessionConcurrencyManager
import kotlin.coroutines.EmptyCoroutineContext // nanoMuse: scoped provider dispatch guards
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.isActive
import kotlinx.coroutines.ensureActive // nanoMuse
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull // nanoMuse
import kotlinx.coroutines.yield
import org.json.JSONObject
import java.io.ByteArrayOutputStream

// [T-android-split-chat] StreamingDelta / ChatMessage / QueuedPrompt /
// ToolBlockStatus / SlashCommand / AssistantBlock moved verbatim to ChatModels.kt.

class ChatViewModel(
    internal val sessionId: String,
    private val chatRepository: ChatRepository,
    private val providerRepository: ProviderRepository,
    internal val context: Context,
    val memoryRepository: MemoryRepository? = null,
    val skillRepository: com.openminis.app.data.repository.SkillRepository? = null,
    val mcpRepository: com.openminis.app.data.repository.MCPRepository? = null,
) : ViewModel(io.github.nanomuse.cloud.Provenance.scope(sessionId)) { // nanoMuse: the scope names the chat, so every model call made under it says which conversation and turn it belongs to (relay 0.31)

    companion object {
        internal const val TAG = "ChatViewModel"

        // ── [T-android-compact-runaway] Compaction budgets ──────────────
        //
        // Compaction had no ceiling of any kind. Its only time bound was the
        // provider's OkHttp readTimeout (10 minutes on every provider), and
        // the split-retry path could issue up to 1+2+4+8 = 15 SEQUENTIAL leaf
        // calls before depth 3 stopped it. Slow-but-not-timing-out calls (a
        // rate-limited or queued model at ~80s each) therefore added up to
        // roughly 20 minutes of apparent hang — which matches the report.
        //
        // Three independent ceilings now bound it, because each catches a case
        // the others miss: the call budget stops fan-out, the wall-clock
        // timeout stops slow-but-few calls, and the existing depth cap stops
        // recursion.

        /**
         * Leaf LLM calls one compaction may issue in total, across every
         * segment. The depth-3 cap alone permits 15; this cuts the worst case
         * to a third of that while still allowing a full first split (1+2) plus
         * one deeper rescue.
         */
        internal const val MAX_COMPACT_LLM_CALLS = 6

        // nanoMuse: OpenMinis 1.15 observes stream activity; this single deadline
        // bounds every segment together, rather than cancelling a healthy stream at 150s.
        internal const val COMPACT_MAX_TOTAL_MS = 900_000L

        /**
         * Should a failed summary attempt be retried by splitting the input in
         * half? Pure predicate, in the companion so it is testable without an
         * Android-bound ViewModel; [isSegmentRetryableError] delegates here.
         *
         * Splitting only helps when the failure was caused by the SIZE of the
         * request. Unclassified errors still split — an over-length refusal
         * arrives as an untyped ProviderError on most providers, and a summary
         * built from halves beats no summary — but the classes known to be
         * size-independent are excluded, because for those a split turns one
         * failure into up to 15 sequential slow calls. That amplification is
         * what produced the 15-20 minute apparent hang.
         */
        internal fun shouldSplitOnError(error: Throwable): Boolean {
            // nanoMuse: silence, empty output and truncated output are not oversized input.
            if (error is CompactSummaryIdleTimeoutException || error is CompactSummaryOutputException) return false
            if (error is CancellationException) return false
            // nanoMuse: invalid request parameters do not improve when the input is halved.
            if (ContextErrors.isParameterRejection(error)) return false
            // nanoMuse: a content check saying no (the relay's `content_rejected`, a provider's
            // `DataInspectionFailed`) is about the words, not the size; halving sends the same
            // words twice, and one long chat was refused two hundred times in an hour that way.
            if (error is LLMError.ProviderError && io.github.nanomuse.cloud.RelayRefusal.contentCheck(error.detail)) return false
            // nanoMuse: credit/payment and access refusals cannot be fixed by splitting the input.
            if (error is LLMError.ProviderError &&
                (error.detail.startsWith("[402]") || error.detail.startsWith("HTTP 402:") ||
                    error.detail.startsWith("[403]") || error.detail.startsWith("HTTP 403:"))) return false
            if (error is LLMError) {
                return when (error) {
                    // Never worth a smaller payload:
                    //  - Cancelled: the user stopped it; retrying fights that.
                    //  - NetworkError: never reached a model, size is irrelevant.
                    //  - RateLimited (429): refusing on quota, not length —
                    //    halving just doubles the rejected calls under backoff.
                    //  - TransientError (5xx): server-side fault, payload
                    //    independent; retrying smaller multiplies the outage.
                    //  - InvalidApiKey: auth, not size.
                    is LLMError.Cancelled,
                    is LLMError.NetworkError,
                    is LLMError.RateLimited,
                    is LLMError.TransientError,
                    is LLMError.InvalidApiKey,
                    -> false
                    // ProviderError / DecodingError / Unknown stay retryable:
                    // an over-length refusal arrives as a ProviderError on most
                    // providers, and that is the case splitting exists for.
                    else -> true
                }
            }
            // Raw OkHttp/socket failures are the Android equivalent of iOS's
            // NSURLErrorDomain bail-out: offline / DNS / TLS / timeout, all
            // payload-size independent.
            if (error is java.io.IOException) return false
            return true
        }

        /**
         * [T-android-append-to-input-eats-draft] Join the composer's current
         * [draft] with an appended [snippet]. Returns null when there is
         * nothing to append (the caller then leaves the draft untouched).
         *
         * Trims the incoming SNIPPET only. The old code called
         * `draft.trimEnd()` and assigned that trimmed copy back, so "Add to
         * input" silently rewrote the user's existing draft: a deliberate
         * trailing newline — a paragraph break they had just typed — was
         * swallowed and replaced by the separator space. The draft is the
         * user's own text and must come back byte-for-byte.
         *
         * The emptiness test still runs on a trimmed VIEW of the draft (a
         * whitespace-only draft counts as empty, rather than producing a
         * leading blank run), but that trimmed value drives the DECISION
         * only — it is never assigned back. Mirrors iOS `e6c0ace6a`.
         *
         * Pure and side-effect free so it can be unit-tested without an
         * Android runtime; see `AppendToInputTest`.
         */
        internal fun joinDraftWithSnippet(draft: String, snippet: String): String? {
            val cleaned = snippet.trim()
            if (cleaned.isEmpty()) return null
            if (draft.isBlank()) return "$cleaned "
            // Preserve the draft verbatim; only add a separator when it does
            // not already end in whitespace. A trailing newline is already a
            // separator, and adding a space after it would indent the new line.
            val separator = if (draft.last().isWhitespace()) "" else " "
            return draft + separator + cleaned + " "
        }

        /**
         * [T-android-auto-grouping-injection] Strip the characters that would let
         * user-authored text escape its slot in the prompt's group list, then
         * bound the length.
         *
         * The list is rendered as `"name" — desc; "name2" — desc2`, so a quote,
         * bracket or semicolon inside a value can terminate the list early and the
         * remainder reads as instruction. Newlines do the same at the line level.
         * Collapses whitespace so a name padded with tabs/newlines can't blow the
         * budget either.
         *
         * Deliberately NOT escaping instead of stripping: the sanitized name has to
         * survive a round trip (the model echoes it back and we match it against
         * the real folder name), and an escape sequence would come back escaped.
         * Stripping keeps the value matchable — findFolderByName's trim +
         * case-fold absorbs the difference for every realistic group name.
         */
        internal fun promptSafe(raw: String, max: Int): String =
            raw.replace(Regex("[\"'\\[\\]{};\\\\]"), " ")
                // Unicode quote lookalikes: a model reads curly and CJK
                // brackets as quoting just as readily as ASCII, so leaving
                // them in re-opens the break-out the ASCII strip closes.
                .replace(Regex("[\\u2018\\u2019\\u201C\\u201D\\u300C\\u300D\\u300E\\u300F]"), " ")
                // Format/bidi controls (RLO, LRO, ZWJ...) — invisible in code
                // review, and they can reorder how the rendered line reads.
                .replace(Regex("\\p{Cf}"), "")
                // WHITESPACE: Kotlin Regex is java.util.regex WITHOUT
                // UNICODE_CHARACTER_CLASS, so plain \\s is only
                // [ \\t\\n\\x0B\\f\\r] — U+2028 LINE SEPARATOR, U+2029
                // PARAGRAPH SEPARATOR and U+0085 NEL slip through as REAL line
                // breaks, which is exactly the multi-line break-out this
                // sanitizer exists to stop. \\p{Z} additionally covers NBSP
                // (U+00A0) and the ideographic space, neither of which
                // Kotlin's trim() removes either.
                .replace(Regex("[\\s\\p{Z}\\u0085\\u2028\\u2029]+"), " ")
                .trim()
                .take(max)
                // Trim AGAIN after the cut: take() can leave a trailing space,
                // and the round-trip matcher compares trimmed values.
                .trim()

        // [T-preflight-tool-title-nonblocking] Fields kept in each tool's
        // `required` list (so the schema keeps nudging the model to emit them —
        // tool_title drives the live pill header) but which must NOT block the
        // call when absent: they carry no execution semantics, so rejecting the
        // whole call over a missing one is pure downside. Preflight skips these
        // when checking for missing required fields. Mirrors iOS
        // AIChatViewModel.preflightNonBlockingFields.
        private val PREFLIGHT_NON_BLOCKING_FIELDS = setOf("tool_title")

        /**
         * (tool name → field names) where an EMPTY STRING is a semantically
         * valid value and must not be treated as "missing".
         *
         * Distinct from [PREFLIGHT_NON_BLOCKING_FIELDS], which skips the
         * missing-field check entirely: these fields must still be PRESENT in
         * args — they are just allowed to hold "" as their content.
         *
         * The canonical case is `file_edit.new_string`, whose schema documents
         * "Use empty string to delete old_string". Blocking it broke a promised
         * deletion workflow and pushed the model into shell_execute + python
         * file-rewrite workarounds. Mirrors iOS
         * AIChatViewModel.preflightEmptyStringAllowedFields.
         * [T-preflight-empty-string-allowed]
         */
        private val PREFLIGHT_EMPTY_STRING_ALLOWED_FIELDS: Map<String, Set<String>> = mapOf(
            "file_edit" to setOf("new_string"),
        )

        /** True when "" is a legal value for this exact (tool, field) pair. */
        internal fun preflightEmptyStringAllowed(tool: String, field: String): Boolean =
            PREFLIGHT_EMPTY_STRING_ALLOWED_FIELDS[tool]?.contains(field) == true

        /**
         * Reject tool calls that have empty args or are missing required fields
         * BEFORE [executeTool] runs. Returns null when the call is well-formed,
         * or a human-readable reason string when it should be blocked.
         *
         * Driven off the canonical [AgentToolDefinition.required] list so the
         * validator never drifts from the schema published to the model. For
         * string fields we additionally require non-blank content — the model
         * occasionally emits `{"path": ""}` which passes the "key exists" check
         * but is just as broken as a missing key. We do NOT validate type beyond
         * string-emptiness here; richer schema checks (enum, regex, integer
         * range) belong in each tool's own helper because they need tool-specific
         * context.
         *
         * Mirror of iOS preflightValidateToolCall in AIChatViewModel.swift.
         *
         * Lives in the companion (and is `internal`) because it is PURE — it reads
         * only its parameters and companion constants — so unit tests can exercise
         * it without constructing a ChatViewModel and its dependency graph. Mirrors
         * the same `nonisolated static` move on iOS.
         */
        internal fun preflightValidateToolCallImpl(
            name: String,
            args: JSONObject,
            tools: List<AgentToolDefinition>,
        ): String? {
            // Unknown tool names go through to the existing `else` branch in
            // executeTool() which returns "Unknown tool: …". Preflight stays
            // silent so we don't double-fail.
            val toolDef = tools.firstOrNull { it.name == name } ?: return null
            // Required fields that actually gate execution (everything except the
            // non-blocking ones like tool_title — see PREFLIGHT_NON_BLOCKING_FIELDS).
            val enforced = toolDef.required.filter { it !in PREFLIGHT_NON_BLOCKING_FIELDS }
            // Empty args on a tool that requires anything → block. Gate on
            // `enforced` so a tool whose only required field is non-blocking isn't
            // rejected for empty args, and the message lists only real blockers.
            if (args.length() == 0 && enforced.isNotEmpty()) {
                return "Tool '$name' was called with empty arguments {} but requires: ${enforced.joinToString(", ")}."
            }
            val missing = mutableListOf<String>()
            for (field in enforced) {
                // Absent — or present as an explicit JSON null. org.json reports
                // has() == true for `{"x": null}` and opt() hands back
                // JSONObject.NULL, which is not a String, so a null previously
                // slipped through BOTH checks and reached the tool as a non-String
                // value. Both spellings are genuinely missing.
                if (!args.has(field) || args.isNull(field)) {
                    missing.add(field)
                    continue
                }
                val raw = args.opt(field)
                // Only the truly-empty literal "" is rejected — NOT whitespace.
                // The earlier `.trim().isEmpty()` over-rejected legitimate payloads,
                // most notably file_edit with `new_string: "\n"` (replace a block
                // with a newline) or `old_string: "  "` (match consecutive spaces).
                // Both are valid edits, neither is stream corruption.
                //
                // And even "" is legal for whitelisted (tool, field) pairs:
                // file_edit.new_string == "" is the documented "delete old_string"
                // form, not a missing value. [T-preflight-empty-string-allowed]
                if (raw is String && raw.isEmpty() &&
                    !preflightEmptyStringAllowed(name, field)
                ) {
                    missing.add(field)
                }
            }
            if (missing.isNotEmpty()) {
                return "Tool '$name' is missing required parameter(s): ${missing.joinToString(", ")}."
            }
            return null
        }
        // [T-android-stream-flush-dualpath] Newline fast-path thresholds (iOS parity).
        private const val NEWLINE_FLUSH_MIN_CHARS = 50
        private const val NEWLINE_FLUSH_MAX_LEN = 5_000
        // [T-android-larky-longsession-followup] see uiMessages / hasOlderMessages.
        /** Tail window size used by [uiMessages] when a session exceeds it. */
        const val INITIAL_VISIBLE_MESSAGE_CAP: Int = 200
        /** Each "load older" tap grows the cap by this many messages. */
        const val VISIBLE_MESSAGE_CAP_STEP: Int = 100
        /**
         * Sessions with this many or fewer messages bypass the windowing
         * machinery entirely — the derived `uiMessages` returns the same
         * list reference as `messages`, so Compose sees identity-equal
         * snapshots and the existing flat/stream pipeline is untouched.
         */
        const val LONG_SESSION_THRESHOLD: Int = 300
        // T258: tool block statuses with no committed tool_result. retryLast()
        // drops blocks in any of these states because they would orphan the
        // assistant tool_use entry on retry (the API rejects unmatched
        // tool_use_ids). SUCCESS / FAILED / TIMEOUT / CANCELLED all have a
        // matching tool_result row already persisted and survive the retry.
        private val IN_FLIGHT_TOOL_STATUSES = setOf(
            ToolBlockStatus.STREAMING,
            ToolBlockStatus.PENDING,
            ToolBlockStatus.RUNNING,
        )
        // T145 phase 1: dedicated tag so the streaming-state debug pipeline
        // can be filtered with `adb logcat -s Minis.ChatVMStream:D`.
        // Removed once the retry-state regression is rooted out.
        private const val TAG_STREAM = "ChatVMStream"
        /**
         * Hard ceiling on agent loop iterations within a single user turn.
         * Backstop against runaway tool-call cycles that slip past
         * [ToolLoopDetector] (e.g. visited args/results vary just enough to
         * dodge the global circuit breaker). On reaching the limit the loop
         * finalizes as resumable — see runAgentLoop's tail and
         * [finalizeAtTurnLimit] — so the user gets an inline explanation +
         * Resume button rather than a silently stuck "thinking" indicator.
         * Mirrors iOS AIChatViewModel.maxAgentTurns.
         */
        private const val MAX_AGENT_TURNS = 200
        /**
         * Hard ceiling on max_tokens we ever send to a provider, regardless
         * of what the model itself claims. Some models advertise 128K+
         * output windows that in practice produce wandering, low-signal
         * responses and burn through context budget; cap so a single turn
         * can't run away. Mirrors iOS AIChatViewModel.globalMaxTokensCeiling.
         * [T-android-global-max-tokens-128k] Raised 64K → 128K (iOS 8a401ab6):
         * 64K clipped newer large-output models AND the number-budget thinking
         * tiers whose budget is carved out of max_tokens (Anthropic legacy
         * high/xhigh/max, Qwen thinking_budget — DashScope clamps it strictly
         * below max_completion_tokens). Raising only lifts the upper bound —
         * the value is still clamped by the model's own maxOutputTokens and
         * the remaining context window in dynamicMaxTokens().
         */
        private const val GLOBAL_MAX_TOKENS_CEILING = 128_000
        /**
         * Sentinel prefix on synthetic tool_result output marking
         * user-cancelled calls. Aligned with iOS
         * AIChatViewModel.swift:5163 so a session sync'd between
         * platforms shows the same `<system-reminder>…` text the model
         * sees on the next API call (rather than "[cancelled by user]"
         * which iOS would treat as opaque tool output).
         */
        const val CANCELLED_MARKER =
            "<system-reminder>The user cancelled this operation. The returned result may be incomplete.</system-reminder>"

        /**
         * Pre-T13 cancelled marker. Kept only so [toLLMMessage]'s
         * tool-block restore can still recognise rows persisted by
         * earlier app versions and surface them as CANCELLED instead
         * of FAILED. Never emitted by this version.
         */
        private const val LEGACY_CANCELLED_MARKER = "[cancelled by user]"
        /**
         * Number of recent user-text turns kept verbatim as inference anchors when
         * compactAll runs. The summary stands in for everything older; the LLM
         * still sees the last N user-text turns + their assistant replies + tool
         * I/O so it can answer follow-ups that need verbatim detail rather than
         * the summary's distilled form. Mirrors iOS `compactKeepRecentUserTurns`.
         */
        /// Max per-tool-call retained `accumulated` JSON snapshots from
        /// `ToolInputDelta`. Drained on preflight failure for diagnosis.
        private const val TOOL_INPUT_CHUNK_RING_MAX = 10
        /** Auto-retry backoff schedule (seconds). Mirrors iOS retryDelays, scaled to task spec: 1s → 2s → 4s. */
        private val AUTO_RETRY_DELAYS_SEC = intArrayOf(1, 2, 4)

        /**
         * Factory for use with `viewModel(factory = ...)`. Binds the ChatViewModel
         * to a NavBackStackEntry's ViewModelStore so the streaming job survives
         * configuration changes (rotation) and re-entering the chat screen while
         * the backstack entry is alive.
         */
        fun factory(
            sessionId: String,
            chatRepository: ChatRepository,
            providerRepository: ProviderRepository,
            appContext: Context,
            memoryRepository: MemoryRepository?,
            skillRepository: com.openminis.app.data.repository.SkillRepository?,
            mcpRepository: com.openminis.app.data.repository.MCPRepository? = null,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return ChatViewModel(
                    sessionId = sessionId,
                    chatRepository = chatRepository,
                    providerRepository = providerRepository,
                    context = appContext,
                    memoryRepository = memoryRepository,
                    skillRepository = skillRepository,
                    mcpRepository = mcpRepository,
                ) as T
            }
        }
    }

    private val mediaStore = com.openminis.app.data.storage.MediaStore(context)

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    // ── Long-session window cap ────────────────────────────────────────
    //
    // [T-android-larky-longsession-followup] On sessions with hundreds of
    // ChatMessage entries (Larky's 612-row monster, totalChars ~1.9MB)
    // feeding the whole list into the LazyColumn pipeline caused cascading
    // main-thread cost: per-frame regex/matcher churn from streaming-side
    // detection, repeated AnnotatedString construction for re-anchored
    // items, and LRU thrash on the markdown caches. The list-virtualization
    // is fine on its own, but the streaming pipeline (combine + sample) and
    // the FlatChat flattening both walk the full list every tick.
    //
    // Strategy: keep `_messages` as the canonical full list (every legacy
    // caller — compact / fork / regenerate / agentHistory / send pipeline —
    // still sees the whole thing) and expose a derived `uiMessages` that
    // takes the TAIL N. ChatScreen consumes `uiMessages`; everything else
    // keeps reading `messages`. When the list is short (<= cap) the derived
    // value IS the source list (same reference), so this is zero-overhead
    // for normal sessions.
    //
    // Users scroll up through the windowed slice; when they reach the top
    // of the tail-window AND older messages exist, [loadOlderMessages]
    // bumps the cap by [WINDOW_STEP] and the derived flow re-emits with
    // the older slice included.
    //
    // Reset on session load (different sessionId) is wired in loadSession.

    private val _visibleMessageCap = MutableStateFlow(INITIAL_VISIBLE_MESSAGE_CAP)
    /**
     * Current tail cap. Reflective via [uiMessages]; bump with
     * [loadOlderMessages] when the user scrolls past the windowed top.
     * Reset to [INITIAL_VISIBLE_MESSAGE_CAP] each time [loadSession]
     * (re)mounts a session — different sessions shouldn't inherit each
     * other's caps.
     */
    val visibleMessageCap: StateFlow<Int> = _visibleMessageCap.asStateFlow()

    /**
     * Tail-windowed view of [messages] for ChatScreen's LazyColumn. For
     * sessions with `count <= LONG_SESSION_THRESHOLD` or `count <= cap`
     * this returns the EXACT SAME list reference as `_messages.value` —
     * Compose / collectAsState gets identity-equal snapshots, no extra
     * allocation, no behavior change for normal sessions.
     */
    val uiMessages: StateFlow<List<ChatMessage>> =
        kotlinx.coroutines.flow.combine(_messages, _visibleMessageCap) { raw, cap ->
            // [T-bridge-message-ui-leak-android] Single UI-collection sink for
            // EVERY path that pushes messages to the list (loadSession, live
            // stream append, compact rebuild, snapshot reload, sync refresh…).
            // Filter the internal role-alternation bridge here so it can never
            // surface as a chat bubble regardless of which path produced it —
            // the Android analog of iOS applySnapshot (T-bridge-message-ui-leak).
            // Today the bridge lives in agentHistory only (never in _messages),
            // so this is defensive; it guards against a future refactor routing
            // the bridge into _messages. Only allocate a new list when a bridge
            // is actually present, keeping the identity-equal fast path intact.
            val full = if (raw.any { it.isInternalBridge }) raw.filterNot { it.isInternalBridge } else raw
            if (full.size <= LONG_SESSION_THRESHOLD || full.size <= cap) full
            // [T-android-uimessages-sublist-cme] `.toList()` is defensive
            // hardening, NOT a proven fix for the reported crash. Read the
            // measured facts before changing it back.
            //
            // `subList` returns a live VIEW sharing the parent's modCount, and
            // emitting it puts that view in Compose state (ChatScreen collects
            // `uiMessages`). That is a latent hazard worth closing on its own.
            //
            // MEASURED, so nobody re-derives it: a SubList only throws
            // ConcurrentModificationException when its PARENT is structurally
            // mutated IN PLACE (add/removeAt/clear). Every write here is
            // `_messages.value = <new list>` via `+` / filterNot / map, and all
            // of those ALLOCATE A FRESH ArrayList rather than mutating — so the
            // old view's parent is never touched and no CME results. Verified on
            // a JVM probe (`base + x`, `filterNot`, `map` all return a new
            // java.util.ArrayList; comparing a stale window after such a write
            // returned OK, not CME).
            //
            // Also verified end-to-end on device (Pixel 4a, build with this
            // `.toList()` deliberately REVERTED): create a multi-turn session,
            // long-press a middle user message → 编辑 → send. `truncateBeforeEdit`
            // provably ran (8 messages → 4), storing a live SubList as
            // `_messages.value`, and a further message was sent — NO crash. The
            // next `+` copies the SubList back into a plain ArrayList, so the
            // view stops being the state before anything can invalidate it.
            //
            // The user's crash (ArrayList$SubList.equals, main thread, realme
            // RMX5010 / Android 16, 2026-08-10/11/12) therefore still has an
            // UNIDENTIFIED trigger: something must mutate a subList's parent in
            // place. That site was not found in ChatViewModel; look next at
            // ChatFlatItems / ChatScreen and at any long-lived mutableListOf
            // whose contents reach Compose.
            //
            // Keep the copy regardless: the window is a snapshot by definition,
            // so copying is also the correct semantics. Only long sessions past
            // the cap allocate; the common path above still returns `raw`
            // unchanged and stays identity-equal.
            else full.subList(full.size - cap, full.size).toList()
        }.stateIn(
            viewModelScope,
            kotlinx.coroutines.flow.SharingStarted.Eagerly,
            emptyList(),
        )

    /**
     * Whether the current session has older messages above the window.
     * ChatScreen uses this to show / hide the "Load older messages" header
     * pill on the LazyColumn.
     */
    val hasOlderMessages: StateFlow<Boolean> =
        kotlinx.coroutines.flow.combine(_messages, _visibleMessageCap) { full, cap ->
            full.size > LONG_SESSION_THRESHOLD && full.size > cap
        }.stateIn(
            viewModelScope,
            kotlinx.coroutines.flow.SharingStarted.Eagerly,
            false,
        )

    /**
     * Bump the visible cap by [VISIBLE_MESSAGE_CAP_STEP], saturating at
     * the total message count. Safe to call when there are no older
     * messages — it's a no-op (cap clamps to size). Called by the
     * LazyColumn's "load older" header when the user reaches the top of
     * the windowed slice.
     */
    fun loadOlderMessages() {
        val totalNow = _messages.value.size
        if (totalNow <= LONG_SESSION_THRESHOLD) return
        val next = (_visibleMessageCap.value + VISIBLE_MESSAGE_CAP_STEP).coerceAtMost(totalNow)
        if (next != _visibleMessageCap.value) {
            _visibleMessageCap.value = next
        }
    }

    /**
     * Streaming side-channel — see [StreamingDelta]. During a live agent
     * turn, [updateAssistantMessage] writes delta-bearing fields here
     * INSTEAD of mutating the messages list. This isolates per-token
     * updates from ChatScreen's top-level recompose scope (the 8980-line
     * mega-composable was being walked at full slot-table cost on every
     * token, costing ~94 ms per recompose). Top-level subscribers
     * (`messages.any/.associate/.isNotEmpty/.lastOrNull`) only see a new
     * list reference at turn *boundaries* — at start (message added) and
     * end (final content synced back).
     *
     * Renderers that need streaming content (AssistantText, Thinking,
     * tool pills, etc.) read this flow per-item inside their composable
     * scope so Compose's stable-skip restricts the recompose blast radius
     * to that one item.
     *
     * The map is keyed by the assistant message id; absent ⇒ no live
     * stream (turn either hasn't started or has already flushed).
     */
    private val _streamingById = MutableStateFlow<Map<String, StreamingDelta>>(emptyMap())
    val streamingById: StateFlow<Map<String, StreamingDelta>> = _streamingById.asStateFlow()

    /**
     * [T-android-stream-flush-dualpath] Per-message streaming-flush state for
     * the dual-path throttle in [updateAssistantMessage]. Keyed by messageId so
     * the throttle accumulator survives the high-frequency token calls (the
     * earlier per-fragment produceState version reset every fragment rebuild and
     * so never actually throttled — diagnostics showed every tick flushing).
     * Mirrors iOS AIChatViewModel+SSEStream's lastTextDeltaFlush/…Length.
     */
    private class StreamFlushState {
        var lastFlushMs: Long = 0L
        var lastFlushedLen: Int = 0
        var trailingJob: Job? = null
        // [T-android-stream-flush-review] Freshest suppressed delta. Updated on
        // EVERY throttled tick so the trailing job publishes the latest content
        // (not the stale value captured when the job was first scheduled) — a
        // burst of sub-throttle deltas followed by a pause would otherwise leave
        // the side channel several deltas behind.
        var pendingContent: String? = null
        var pendingBlocks: List<AssistantBlock> = emptyList()
        var pendingAwaiting: Boolean = false
    }
    private val streamFlushStates = HashMap<String, StreamFlushState>()

    /**
     * [T-android-stream-flush-review] Cancel a message's pending trailing flush
     * and drop its throttle accumulator. Call from EVERY stream-termination
     * path (natural end, cancel, turn-limit, retry-truncate, clearChat) so a
     * trailing coroutine — which runs on viewModelScope, NOT streamJob, and is
     * therefore NOT cancelled by streamJob.cancel() — can't fire after the
     * side channel was drained and re-revive a stale "thinking" overlay row.
     */
    private fun clearStreamFlushState(id: String) {
        streamFlushStates.remove(id)?.trailingJob?.cancel()
    }
    private fun clearAllStreamFlushStates() {
        streamFlushStates.values.forEach { it.trailingJob?.cancel() }
        streamFlushStates.clear()
    }
    /** Cancel + drop flush states for any message id NOT in [keptIds] (retry/truncate). */
    private fun retainStreamFlushStates(keptIds: Set<String>) {
        val drop = streamFlushStates.keys.filter { it !in keptIds }
        for (id in drop) streamFlushStates.remove(id)?.trailingJob?.cancel()
    }

    // Dual-path flush thresholds — ported from iOS. Time tiers scale with total
    // length; the newline fast-path flushes immediately on a line break once
    // enough new chars have accumulated, gated to short docs so dense
    // box-drawing streams don't pin the flush rate to the per-token cadence.
    private fun streamFlushThrottleMs(len: Int): Long = when {
        len < 500 -> 200L
        len < 2_000 -> 300L
        len < 32_000 -> 500L
        len < 64_000 -> 1_000L
        len < 128_000 -> 1_500L
        else -> 2_000L
    }

    /**
     * Composer draft. Owned by VM so it survives navigation (e.g. push EnvVars
     * and pop back) — `ChatViewModelStore` keeps the VM alive across screen
     * pushes, but `remember { … }` inside `ChatScreen` does not. Mirrors iOS
     * `AIChatView` which binds against `vm.inputText`.
     */
    private val _inputText = MutableStateFlow("")
    val inputText: StateFlow<String> = _inputText.asStateFlow()

    /**
     * [T-android-slash-menu-align-ios-prepend] One-shot caret position the
     * composer should apply on the NEXT inputText emission, mirroring iOS
     * `pendingCaret`. Null means "no override — caret to end" (the existing
     * default). Set when the slash flow prepends "/ " (caret lands at 1, right
     * after the slash, so typing filters the menu) or inserts "/<skill> "
     * (caret after the prefix, before the preserved body). The composer reads
     * it once in its inputText LaunchedEffect and clears it via [consumePendingCaret].
     */
    internal val _pendingCaret = MutableStateFlow<Int?>(null)
    val pendingCaret: StateFlow<Int?> = _pendingCaret.asStateFlow()

    /** Read-and-clear the pending caret so it applies exactly once. */
    fun consumePendingCaret(): Int? {
        val c = _pendingCaret.value
        _pendingCaret.value = null
        return c
    }

    /**
     * Chat list scroll state. Hoisted onto the VM so it survives ChatScreen
     * recomposition / disposal triggered by forward navigation (file preview,
     * env-vars push, etc.). `rememberSaveable` was insufficient because the
     * surrounding composition is re-entered on pop and the SaveableStateHolder
     * scope doesn't always restore in time — keeping the LazyListState on the
     * session-scoped VM (kept alive by ChatViewModelStore) guarantees both the
     * firstVisibleItemIndex/offset and the layoutInfo cache survive intact, so
     * the LazyColumn paints its previous viewport on the first frame instead of
     * remeasuring from index 0 (white flash).
     */
    val listState: LazyListState = LazyListState(0, 0)

    fun setInputText(value: String) {
        _inputText.value = value
    }

    /**
     * [T-selection-add-to-input] Append [snippet] to the chat composer
     * with a single trailing space:
     *   - composer empty → `"<snippet> "`
     *   - composer non-empty → `"<existing><separator><snippet> "`
     *
     * [T-android-append-to-input-eats-draft] Trim the incoming SNIPPET only.
     * The old code called `current.trimEnd()` and assigned that trimmed copy
     * back, so "Add to input" silently rewrote the user's existing draft: a
     * deliberate trailing newline (a paragraph break they had just typed) was
     * swallowed and replaced by the separator space. The draft is the user's
     * own text and must come back byte-for-byte.
     *
     * The emptiness test still runs on a trimmed view — a draft of only
     * whitespace should be treated as empty rather than producing a leading
     * blank run — but that trimmed value drives the DECISION only, never the
     * assignment. Mirrors iOS `e6c0ace6a`.
     */
    fun appendToInputText(snippet: String) {
        val joined = joinDraftWithSnippet(_inputText.value, snippet) ?: return
        _inputText.value = joined
    }

    private val _isStreaming = MutableStateFlow(false)
    val isStreaming: StateFlow<Boolean> = _isStreaming.asStateFlow()

    /**
     * T261: tool detail sheet visibility, persistent across LazyColumn
     * recomposition / item disposal so a streaming tool's sheet doesn't
     * snap shut when its pill scrolls out of viewport. Stable key = tool
     * block id (server-assigned tool_use_id). Null = closed.
     *
     * Lifecycle: opened by [openToolDetail], closed by [closeToolDetail]
     * (user dismiss) or by ChatScreen's existence-guard LaunchedEffect when
     * the underlying block is gone (T258 retry-preserve drops in-flight
     * tools, session switch, etc.). Not persisted to disk — sheet is a
     * transient UI state.
     */
    internal val _selectedToolDetailId = MutableStateFlow<String?>(null)
    val selectedToolDetailId: StateFlow<String?> = _selectedToolDetailId.asStateFlow()

    // [T-android-split-chat] openToolDetail / closeToolDetail moved to ChatViewModelUiStateExt.kt.

    /**
     * True when the user cancelled mid-turn and the conversation can be
     * resumed by re-prompting the model to pick up where it left off.
     * Mirrors iOS AIChatViewModel.canResume. Cleared by [resume], by the
     * next real [sendMessage], or on error.
     */
    private val _canResume = MutableStateFlow(false)
    val canResume: StateFlow<Boolean> = _canResume.asStateFlow()
    // nanoMuse: set when the turn ceiling stops a long task; the chat shows a "continue?" card.
    private val _nmContinueAsk = MutableStateFlow<Int?>(null)
    val nmContinueAsk: StateFlow<Int?> = _nmContinueAsk.asStateFlow()
    fun nmContinue(keepGoing: Boolean) {
        _nmContinueAsk.value = null
        if (keepGoing) resume()
    }

    /**
     * [T-android-group-pause-badge-restamp] Marks the ONE `_canResume = true`
     * assignment that is a RE-DETECTION of an interruption that already
     * happened (loadSession finding a still-unfinished DB tail, possibly days
     * old) rather than a live new interruption. Read by the badge collector to
     * decide whether the badge's entry timestamp may be overwritten — see the
     * collector's comment for why the badge must NOT be re-stamped there.
     *
     * Why a COUNTER and not a plain boolean set-then-cleared around the
     * assignment: the collector is an async `collect` on a StateFlow, running
     * on its own coroutine. A boolean cleared right after the assignment is
     * very likely already `false` by the time the collector is resumed and
     * observes the `true`, so the annotation would be lost and the stale badge
     * re-stamped anyway — the exact bug being fixed. Instead the flag is
     * STICKY: the detecting site raises it BEFORE assigning and never clears
     * it; the collector clears it only once it has actually consumed the
     * emission it annotates. The generation counter makes that consumption
     * unambiguous even if several loads race — the collector compares the
     * value it latched against the current one.
     *
     * StateFlow conflation is also handled by this shape: if `_canResume` is
     * already `true`, the re-detection assignment emits nothing at all, so the
     * collector never runs and never re-stamps — which is the desired outcome
     * (no push, no stamp change). The pending mark simply stays raised and is
     * consumed by the next `true` emission, which for this VM instance can
     * only come from the same load path re-running (every live-interruption
     * site is preceded by a `false`, i.e. by a real run that clears it — see
     * `markLiveInterruption`).
     */
    @Volatile private var redetectingInterruptedTailGen: Long = 0L
    @Volatile private var consumedRedetectGen: Long = 0L

    /**
     * Raise the re-detection mark for the next `_canResume = true` emission.
     * Mirrors iOS `isRedetectingInterruptedTail = true` at the +Persistence
     * detection site.
     */
    private fun markRedetectingInterruptedTail() {
        redetectingInterruptedTailGen += 1
    }

    /**
     * Cancel any pending re-detection mark. Called by every LIVE interruption
     * path before it sets `_canResume = true`, so an unconsumed mark left over
     * from a load (e.g. the load found the tail interrupted while `_canResume`
     * was already true, so nothing was emitted) can never leak onto a genuine
     * new interruption and suppress its re-stamp.
     */
    private fun markLiveInterruption() {
        consumedRedetectGen = redetectingInterruptedTailGen
    }

    /**
     * T187: id of a user message currently being re-edited via the
     * long-press → Edit context menu. While non-null, the composer
     * shows an "Exit Edit Mode" pill, and the next sendMessage()
     * call truncates the conversation from this message (inclusive)
     * before persisting the new content as a fresh user turn.
     * Mirrors iOS AIChatViewModel.editingMessageIndex.
     */
    private val _editingMessageId = MutableStateFlow<String?>(null)
    val editingMessageId: StateFlow<String?> = _editingMessageId.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _modelName = MutableStateFlow("")
    val modelName: StateFlow<String> = _modelName.asStateFlow()

    /** T201: gate the init-time `config.collect` re-resolver so the StateFlow's
     *  replay cache can't beat [loadSession] to setting `_modelName`. Without
     *  this, opening a session that previously fell back mid-run flashes the
     *  default model name for one frame before the persisted binding settles. */
    private val sessionLoaded = MutableStateFlow(false)

    private val _sessionTitle = MutableStateFlow("New Chat")
    val sessionTitle: StateFlow<String> = _sessionTitle.asStateFlow()

    /** T-chat-title-pill: category drives the icon shown in the sticky title
     *  pill (mirrors SessionRow's categoryStyle lookup). Null on draft sessions
     *  and until LLM title-generation tags the session. */
    private val _sessionCategory = MutableStateFlow<String?>(null)
    val sessionCategory: StateFlow<String?> = _sessionCategory.asStateFlow()

    internal val _attachments = MutableStateFlow<List<InputAttachment>>(emptyList())
    val attachments: StateFlow<List<InputAttachment>> = _attachments.asStateFlow()

    /**
     * [T-android-paste-placeholder] Long pasted blocks folded out of the
     * composer, keyed by the `[Pasted#N]` marker left in its place.
     *
     * Scoped to this ViewModel, so it is per-session by construction: the
     * store hands each session its own instance, and switching chats cannot
     * leak an id from one buffer into another's placeholders. Memory-only —
     * see [PastedText] for why persisting it would be worse than not.
     */
    private val _pastedTexts = MutableStateFlow<List<PastedText>>(emptyList())
    val pastedTexts: StateFlow<List<PastedText>> = _pastedTexts.asStateFlow()

    /**
     * Next placeholder number. Monotonic for the session's lifetime and never
     * reused, even after entries are consumed or deleted: a recycled id would
     * let a stale marker left in the draft ("I pasted, deleted the chip, then
     * pasted again") silently expand to the WRONG text. Numbers are cheap.
     */
    private var nextPasteId: Int = 1

    /**
     * [T-android-paste-placeholder] Buffer [text], returning the marker to put
     * in the composer in its place.
     */
    fun stashPastedText(text: String): String {
        val entry = PastedText(id = nextPasteId++, text = text)
        _pastedTexts.value = _pastedTexts.value + entry
        AppLogger.info(TAG, "[Paste] stashed #${entry.id} (${text.length} chars)")
        return entry.placeholder
    }

    /**
     * [T-android-paste-oversize] Turn a very large paste into a real `.txt`
     * document attachment instead of a placeholder.
     *
     * Past [PASTE_AS_FILE_THRESHOLD] the user is effectively attaching a
     * document, and the placeholder path is the wrong shape for it: the block
     * would sit in memory for the whole draft and then have to be written out
     * anyway. Routing it through the ordinary attachment pipeline instead means
     * it inherits preview, removal, the `<user-attached-files>` inventory the
     * model can `cat`, and the same upload handling as a file the user picked —
     * none of which the buffer offers.
     *
     * The bytes go to `cacheDir/pasted_text`, matching where
     * [addAttachmentFromStagedShare] puts share-inbound copies: the composer may
     * hold this for a long time before send, so it must not live anywhere the
     * system might reclaim mid-draft.
     *
     * Returns null if the write fails, and the caller then leaves the paste in
     * the text field verbatim — worse-looking than a chip, but nothing is lost.
     */
    fun stashPastedTextAsFile(text: String): InputAttachment? {
        val dir = java.io.File(context.cacheDir, "pasted_text").apply { mkdirs() }
        // Timestamp + short uuid: sorts chronologically in a file listing and
        // cannot collide when two pastes land in the same millisecond.
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US)
            .format(java.util.Date())
        val name = "Pasted_$stamp-${java.util.UUID.randomUUID().toString().take(8)}.txt"
        val file = java.io.File(dir, name)
        return try {
            file.writeText(text)
            val attachment = InputAttachment(
                fileName = name,
                uri = android.net.Uri.fromFile(file),
                mimeType = "text/plain",
                kind = InputAttachment.Kind.DOCUMENT,
            )
            addAttachment(attachment)
            AppLogger.info(
                TAG,
                "[Paste] oversize paste -> file attachment $name (${text.length} chars)",
            )
            attachment
        } catch (e: Exception) {
            AppLogger.warning(TAG, "[Paste] failed to write oversize paste: ${e.message}")
            null
        }
    }

    /**
     * Drop one buffered entry (the chip's delete button). The caller is
     * responsible for also removing the marker from the composer text — see
     * ChatScreen, which does both in one edit so the two never disagree.
     */
    fun removePastedText(id: Int) {
        _pastedTexts.value = _pastedTexts.value.filterNot { it.id == id }
    }

    /**
     * One-shot composer-side image-budget events (T-imgsize). Emitted by
     * [prepareUserAttachments] when [ImageBudget.applyMessageBudget] either
     * re-encodes oversize local attachments or drops images that would push
     * the message over the cumulative cap. ChatScreen collects this flow
     * and surfaces a localized Snackbar — provider-boundary compression
     * (history images) does not emit here to keep history-replay silent.
     */
    private val _imageBudgetEvent = MutableSharedFlow<ImageBudget.BudgetResult>(extraBufferCapacity = 4)
    val imageBudgetEvent: SharedFlow<ImageBudget.BudgetResult> = _imageBudgetEvent.asSharedFlow()

    /**
     * Request-level image-budget events (T-request-imgsize). Emitted by
     * [applyRequestImageBudget] when the cumulative history image payload
     * exceeds [ImageBudget.MAX_REQUEST_BYTES] and older images had to be
     * elided to text placeholders. Distinct from [imageBudgetEvent] so the
     * UI Snackbar can show a different message ("older images compacted")
     * and the two events don't race.
     */
    private val _requestBudgetEvent = MutableSharedFlow<ImageBudget.RequestBudgetPlan>(extraBufferCapacity = 4)
    val requestBudgetEvent: SharedFlow<ImageBudget.RequestBudgetPlan> = _requestBudgetEvent.asSharedFlow()

    /**
     * [T-android-tool-autoscroll] Fire-and-forget edge events that ask the
     * ChatScreen to scroll the LazyColumn to the visual bottom (index 0 under
     * reverseLayout). Distinct from the streaming-auto-follow collector — that
     * pipeline needs growth ticks to advance its distinctUntilChanged tuple,
     * but agent-loop START events (sendMessage, resume / "Continue", retry)
     * produce only a brief thinking placeholder before any content streams.
     * Without an explicit edge signal, the placeholder + composer interaction
     * area sits behind the input bar until the model's first token arrives
     * and the regular auto-follow finally fires. Each ViewModel entry that
     * starts a fresh agent-loop turn emits to this flow.
     */
    private val _forceScrollToBottom = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val forceScrollToBottom: SharedFlow<Unit> = _forceScrollToBottom.asSharedFlow()

    /**
     * [T-android-readaloud-stop-stale] Emitted on the FIRST text delta of a new
     * reply, so any Read Aloud still playing from the previous reply is
     * stopped before the new content starts arriving.
     *
     * Deferred to the first delta rather than fired from send(): the old reply
     * should keep playing while the model is still thinking, and only yield
     * once there is actually new text to supersede it. Mirrors iOS
     * `d2fdc784f`, which sets `hasStoppedPreviousTTS` at the same point.
     *
     * The player is screen-scoped (ChatScreen owns it), so this is a signal
     * rather than a direct call — the ViewModel has no reference to it.
     */
    private val _stopStaleReadAloud = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val stopStaleReadAloud: SharedFlow<Unit> = _stopStaleReadAloud.asSharedFlow()

    private val _availableGroups = MutableStateFlow<List<ModelGroup>>(emptyList())
    val availableGroups: StateFlow<List<ModelGroup>> = _availableGroups.asStateFlow()

    private val _selectedGroupId = MutableStateFlow<String?>(null)
    val selectedGroupId: StateFlow<String?> = _selectedGroupId.asStateFlow()

    private val _selectedGroupName = MutableStateFlow("")
    val selectedGroupName: StateFlow<String> = _selectedGroupName.asStateFlow()

    private val _providerName = MutableStateFlow("")
    val providerName: StateFlow<String> = _providerName.asStateFlow()

    /** Incremented when a model fallback occurs — UI observes this to flash the model capsule. */
    private val _fallbackTrigger = MutableStateFlow(0)
    val fallbackTrigger: StateFlow<Int> = _fallbackTrigger.asStateFlow()

    private val _activeEntryId = MutableStateFlow<String?>(null)
    val activeEntryId: StateFlow<String?> = _activeEntryId.asStateFlow()

    /** Prompts enqueued while the agent loop is running. Drained after the loop finishes. */
    private val _promptQueue = MutableStateFlow<List<QueuedPrompt>>(emptyList())
    val promptQueue: StateFlow<List<QueuedPrompt>> = _promptQueue.asStateFlow()

    /**
     * Input-token count reported by the most recent API call, used by
     * [ContextPolicy] as the "estimated tokens" gate before sending. Zero
     * means either we've never called the model or the provider didn't return
     * a usage payload — in which case we treat the turn as low-pressure.
     */
    private val _lastTurnContextTokens = MutableStateFlow(0)
    val lastTurnContextTokens: StateFlow<Int> = _lastTurnContextTokens.asStateFlow()

    /**
     * Latest compact summary for the current session, loaded from the DB on
     * [loadSession] and re-populated after [compactAll] finishes. When non-null,
     * [effectiveAgentHistory] prepends it as a `<context-summary>` user message
     * so the model sees a condensed recap of the turns we folded away while
     * keeping the full [agentHistory] on disk as an audit trail. Mirrors iOS
     * Phase-B compact semantics (summary synthesized at inference time, never
     * baked back into agentHistory).
     */
    private val _compactSummary = MutableStateFlow<String?>(null)
    val compactSummary: StateFlow<String?> = _compactSummary.asStateFlow()

    /** True when a compact-summary LLM call is in flight (UI disables further sends). */
    private val _isCompacting = MutableStateFlow(false)
    val isCompacting: StateFlow<Boolean> = _isCompacting.asStateFlow()

    /**
     * [T-android-compact-progress] Live progress of the in-flight compaction.
     *
     * Compaction could previously run for many minutes behind a single
     * unchanging "compacting" flag, which is indistinguishable from a hang —
     * the reported symptom was users staring at it for 15-20 minutes with no
     * way to tell whether it was working or wedged. This carries enough state
     * for the UI to show real movement: elapsed seconds, which segment of a
     * split is running, and how deep the split went.
     */
    data class CompactProgress(
        /** When the whole compaction started, for elapsed-time display. */
        val startedAtMs: Long,
        /** Recursion depth currently executing (0 = whole history, >0 = a split half). */
        val depth: Int = 0,
        /** Leaf LLM calls issued so far, across all segments. */
        val callsIssued: Int = 0,
        /** Total leaf calls allowed before the budget aborts the run. */
        val callBudget: Int = MAX_COMPACT_LLM_CALLS,
        /** Seconds the whole run is allowed before it is cancelled. */
        val timeoutSeconds: Int = 0,
    )

    private val _compactProgress = MutableStateFlow<CompactProgress?>(null)
    val compactProgress: StateFlow<CompactProgress?> = _compactProgress.asStateFlow()

    /**
     * Leaf LLM calls issued by the current compaction. Reset at the start of
     * each run; read/incremented from the split recursion, which can interleave
     * across suspension points, hence atomic.
     */
    private val compactCallsIssued = java.util.concurrent.atomic.AtomicInteger(0)

    /**
     * The running compaction's job, so the UI can offer a Cancel affordance.
     * Cancelling routes through the same `finally` that clears the lock, so a
     * user-cancelled compaction leaves no state behind.
     */
    private var compactJob: Job? = null

    /** Cancel an in-flight compaction. No-op when nothing is running. */
    fun cancelCompact() {
        val job = compactJob ?: return
        if (!job.isActive) return
        AppLogger.info(TAG, "[Compact] cancelled by user")
        // nanoMuse: in-loop cancellation must also finalize the active bubble and resume state (#719).
        if (_isStreaming.value) cancelStream()
        job.cancel(CancellationException("compact cancelled by user"))
    }

    /** Current auto-retry attempt number (0 = not retrying, 1..MAX = nth retry in flight). */
    private val _autoRetryAttempt = MutableStateFlow(0)
    val autoRetryAttempt: StateFlow<Int> = _autoRetryAttempt.asStateFlow()

    /** Seconds remaining in the current auto-retry countdown (0 = not counting down). */
    private val _autoRetryCountdown = MutableStateFlow(0)
    val autoRetryCountdown: StateFlow<Int> = _autoRetryCountdown.asStateFlow()

    // [T-android-stale-streamjob-clears-isstreaming] @Volatile so cross-coroutine
    // reads (the orphaned previous streamJob's tail block running on a different
    // dispatcher) see the latest assignment. Without it, an old job's
    // `if (streamJob === thisJob)` guard could read a cached reference and
    // wrongly reset _isStreaming on the new live job — the exact race XIN hit
    // 2026-06-12 20:22:26 / 20:23:25 (cancel → resume → cancel → retry, where
    // the cancelled resume's finally fired ~2s after the new retry was already
    // streaming, hiding the Stop button while the new turn was live).
    @Volatile
    private var streamJob: Job? = null

    // nanoMuse: completion may happen before a dispatched coroutine enters its body.
    // Only the owner may clear the indicator, and UI state is updated on Main.
    private fun nmIdleWhenOwnerEnds(owner: Job) {
        viewModelScope.launch {
            if (streamJob === owner) _isStreaming.value = false
        }
    }

    // nanoMuse: an older setup must not hide a newer turn's Stop control.
    private fun nmMayFinishSetup(owner: Job?): Boolean = ai.tama.chat.ChatSetupLaunch.mayUpdateOwner(
        enabled = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test",
        owner = owner, current = streamJob,
    )

    // nanoMuse: publish the child before starting it and keep it under the setup job.
    private fun nmLaunchStream(
        scope: CoroutineScope,
        routine: TestRoutinePrompt? = null, // nanoMuse: owned provenance without a shared session pin.
        block: suspend CoroutineScope.() -> Unit,
    ): Job = ai.tama.chat.ChatSetupLaunch.launchStream(
        scope = if (routine == null) scope else CoroutineScope(scope.coroutineContext + routine.provenance(context, scope.coroutineContext)),
        enabled = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test",
        onOwner = { streamJob = it; routine?.ownStream(it) },
        onFinished = ::nmFinishChatStream,
        block = block,
    )

    // nanoMuse: in Test, retire the old stream and hand an edit the slot on Main.
    // Publishing idle on IO first would let a new composer send overtake the queue.
    private fun nmFinishChatStream(owner: Job) {
        viewModelScope.launch {
            if (streamJob !== owner) return@launch
            val handOff = _isStreaming.value && !owner.isCancelled && _promptQueue.value.firstOrNull()?.referenceEdit != null
            _isStreaming.value = false
            if (handOff) nmContinueShortcutQueue()
        }
    }

    private fun nmFinishNormalStream(owner: Job?) {
        if (com.openminis.app.BuildConfig.APPLICATION_ID != "ai.tama.assistant.tamav2test" && streamJob === owner)
            _isStreaming.value = false
    }

    // Identifies the direct-image lifecycle for Stop/queue handling; it never owns another turn.
    @Volatile
    private var nmImageShortcutJob: Job? = null
    @Volatile
    private var nmImageShortcutPlaceholderId: String? = null
    @Volatile
    private var nmActiveImageShortcutCall: Job? = null
    // nanoMuse: Stop must only retire the tracker run owned by the job it cancels.
    private val nmTrackedLocalRuns = io.github.nanomuse.pet.PetRunBindings<Job>()
    private var currentProvider: LLMProvider? = null
    private var currentModel: LLMModel? = null
    // Bind opaque-history compatibility to the endpoint/account used when each client was
    // actually constructed, not a later live configuration lookup.
    private val nmProviderRoutes = java.util.Collections.synchronizedMap(
        java.util.WeakHashMap<LLMProvider, String>(),
    )
    // nanoMuse: keep Test attribution with the client even if Settings changes the selected model.
    private val nmProviderAttribution = java.util.Collections.synchronizedMap(
        java.util.WeakHashMap<LLMProvider, com.openminis.app.data.model.ModelAttributionSnapshot>(),
    )
    private class NmOwnClient(val providerId: String, val accountVersion: Long?)
    private val nmOwnClients = java.util.Collections.synchronizedMap(
        java.util.WeakHashMap<LLMProvider, NmOwnClient>(),
    )
    private fun nmCreateProvider(instance: ProviderInstance, key: String, model: LLMModel): LLMProvider {
        val snapshot = instance.copy()
        val own = if (providerRepository.tamaOwnKeyMaterial(snapshot, key)) {
            val saved = providerRepository.nmOAuthKeySnapshot(snapshot.id)
            NmOwnClient(snapshot.id, saved.version.takeIf { saved.key == key })
        } else null
        val fingerprint = AutoModelStore.historyFingerprint(context, snapshot)
        return ProviderFactory.create(snapshot, key, model, context).also {
            nmProviderRoutes[it] = fingerprint
            if (own != null) nmOwnClients[it] = own
            if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test") {
                nmProviderAttribution[it] = com.openminis.app.data.model.ModelAttributionSnapshot(
                    model.id, model.displayName, snapshot.providerType.name, snapshot.id,
                )
            }
        }
    }

    private suspend fun nmEnsureFreeChatEvidence(client: LLMProvider) {
        val own = nmOwnClients[client] ?: return
        val live = providerRepository.instance(own.providerId) ?: return
        if (!ai.tama.pricing.ModelCostGuard.permits() || !ai.tama.router.AutomaticCostGuard.permits(context) ||
            providerRepository.tamaFreeChatOnly(live)) {
            providerRepository.tamaEnsureFreeChatEvidence(own.providerId, client.model.id,
                own.accountVersion, nmRouteFingerprint(client))
        }
    }

    private fun nmOwnClientCurrent(client: LLMProvider): Boolean {
        val own = nmOwnClients[client] ?: return true
        val instance = providerRepository.instance(own.providerId) ?: return false
        return instance.isEnabled && own.accountVersion == AutoModelRuntime.accountVersion(own.providerId) &&
            nmRouteFingerprint(client) == AutoModelStore.historyFingerprint(context, instance)
    }

    // nanoMuse: keep a refresh result private and bind it to the captured account/key.
    private class NmOAuthChanged : Exception()
    private class NmOAuthRefreshResult(
        val oldKey: String?, val freshKey: String?, val snapshot: ProviderRepository.OAuthKeySnapshot,
    )

    private suspend fun nmGuardedOAuthRefresh(instance: ProviderInstance): NmOAuthRefreshResult {
        val before = providerRepository.nmOAuthKeySnapshot(instance.id)
        val manager = com.openminis.app.auth.OAuthManager.forInstance(context, instance)
        val fresh = manager?.validAccessToken()
        kotlin.coroutines.coroutineContext.ensureActive()
        if (fresh == null) {
            if (!providerRepository.nmOAuthKeyStillCurrent(before)) throw NmOAuthChanged()
            return NmOAuthRefreshResult(before.key, null, before)
        }
        if (!providerRepository.nmSaveOAuthRefresh(before, fresh)) throw NmOAuthChanged()
        val after = providerRepository.nmOAuthKeySnapshot(instance.id)
        if (after.version != before.version || after.key != fresh) throw NmOAuthChanged()
        kotlin.coroutines.coroutineContext.ensureActive()
        return NmOAuthRefreshResult(before.key, fresh, after)
    }

    /** Parallel build: resolve by live entry, not concrete client (OwnTurns can wrap it). */
    private suspend fun nmRefreshSelectedOAuth(client: LLMProvider): LLMProvider? {
        // A changed selection cannot reuse the client captured by the older turn.
        if (currentProvider !== client) return null
        val session = realSessionId.ifEmpty { sessionId }
        val entryId = _activeEntryId.value ?: return null
        val config = providerRepository.config.value
        val entry = config.modelEntries.find { it.id == entryId } ?: return null
        val instance = config.instances.find { it.id == entry.providerInstanceId } ?: return null
        if (instance.providerType != ProviderType.anthropic || instance.credentialType != ProviderCredential.oauth) return client
        // A client built for a previous account must not be reused just because
        // the new account already has a fresh access token in the mirror.
        if (nmRouteFingerprint(client) != AutoModelStore.historyFingerprint(context, instance)) return null
        val route = AutoModelStore.routeFingerprint(instance)
        val result = try {
            nmGuardedOAuthRefresh(instance)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            nmLogPrivateFailure("OAuth token refresh failed", e)
            return null
        }
        fun stillCurrent(): Boolean {
            val live = providerRepository.config.value
            val liveEntry = live.modelEntries.find { it.id == entryId } ?: return false
            val liveInstance = live.instances.find { it.id == instance.id } ?: return false
            return session == realSessionId.ifEmpty { sessionId } && currentProvider === client &&
                _activeEntryId.value == entryId && liveEntry == entry &&
                AutoModelStore.routeFingerprint(liveInstance) == route &&
                nmRouteFingerprint(client) == AutoModelStore.historyFingerprint(context, liveInstance) &&
                providerRepository.nmOAuthKeyStillCurrent(result.snapshot)
        }
        if (!stillCurrent()) return null
        val fresh = result.freshKey ?: return client
        if (fresh == result.oldKey) return client
        val refreshed = try {
            nmCreateProvider(instance, fresh, currentModel ?: client.model)
        } catch (e: Exception) {
            nmLogPrivateFailure("OAuth client update failed", e)
            return null
        }
        if (!stillCurrent()) return null
        currentProvider = refreshed
        return refreshed
    }

    private fun nmOAuthChangedMessage() {
        _error.value = context.getString(R.string.nm_auto_disabled_during_turn)
    }

    // nanoMuse: a mode is a request shape, never an authorization to use tools.
    private val _nmProfileOverride = MutableStateFlow<Profile?>(null)
    val nmProfileOverride: StateFlow<Profile?> = _nmProfileOverride.asStateFlow()
    private val _nmActiveProfile = MutableStateFlow<Profile?>(null)
    val nmActiveProfile: StateFlow<Profile?> = _nmActiveProfile.asStateFlow()
    // nanoMuse: ephemeral diagnostic state contains only a classified error and HTTP number.
    private val _nmDiagnosticOpen = MutableStateFlow(false)
    val nmDiagnosticOpen: StateFlow<Boolean> = _nmDiagnosticOpen.asStateFlow()
    private val _nmDiagnosticFailure = MutableStateFlow<ai.tama.diagnostics.DiagnosticReport.Failure?>(null)
    internal val nmDiagnosticFailure = _nmDiagnosticFailure.asStateFlow()
    private val _nmImageDiagnostic = MutableStateFlow<DiagnosticReport.ImageAttempt?>(null)
    internal val nmImageDiagnostic = _nmImageDiagnostic.asStateFlow()
    // nanoMuse: labels are visible only on-device. The clipboard schema has just aliases.
    private val _nmImageEligibility = MutableStateFlow<LocalEligibility?>(null)
    internal val nmImageEligibility = _nmImageEligibility.asStateFlow()

    private fun nmClearImageDiagnostic() {
        _nmImageDiagnostic.value = null
        _nmImageEligibility.value = null
    }
    fun nmDismissDiagnostic() { _nmDiagnosticOpen.value = false }
    @Volatile private var nmPreviousRoute = SessionState()
    // The person's preferred entry survives a temporary automatic switch in this session.
    @Volatile private var nmPreferredAutoEntryId: String? = null

    fun nmSetProfileOverride(profile: Profile?) {
        _nmProfileOverride.value = profile
    }

    // nanoMuse: a failed standalone image can offer one short-lived, session-bound retry.
    private val nmImageRetryOffer = ai.tama.router.ImageRetryOffer()

    // nanoMuse: keep colloquial Portuguese and the observed typo local to the Test app.
    private fun nmExplicitImageRequest(text: String): Boolean = ai.tama.router.ImageRequestIntent.explicit(
        text, parallelTest = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test",
    )

    // nanoMuse: a Stop can interrupt auxiliary I/O before the tool result is saved.
    private val nmAttachmentReads = AttachmentVision.RequestReads()

    // nanoMuse: an internal tool-result row is not a new user request.
    private fun nmLatestUserRequest(): LLMMessage? = agentHistory.lastOrNull { message ->
        message.role == LLMMessage.Role.USER &&
            !message.content.trimStart().startsWith("<system-reminder>") &&
            (message.content.isNotBlank() || message.imageParts.isNotEmpty() ||
                message.contentParts.any { it is AgentContentPart.ImageData ||
                    (it is AgentContentPart.Text && it.text.contains("<user-attached-files>")) })
    }

    /** Reclassify a new user turn, including queued messages and attachments. */
    private fun nmRouteLatest(preferTextCode: Boolean, configuredProfile: Profile?): Route.Chat {
        val user = nmLatestUserRequest()
        val text = user?.content.orEmpty()
        val hasImage = user?.let { AttachmentVision.paths(it).isNotEmpty() } == true
        val parallel = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"
        if (parallel && AutoModelStore.enabled(context)) {
            AttachmentVision.automaticDescription(text, hasImage, configuredProfile)?.let { return it }
        }
        return TurnRouter.route(
            text = text,
            session = nmPreviousRoute,
            override = configuredProfile,
            hasImageAttachment = hasImage,
            hasFileAttachment = user?.contentParts?.any {
                it is AgentContentPart.Text && it.text.contains("<user-attached-files>")
            } == true,
            preferTextCode = preferTextCode, // nanoMuse: no tool schema for explicit text-only code requests.
            parallelTest = parallel,
        )
    }

    /** No model inherits a different model's observed limit. Missing metadata stays unknown. */
    private fun nmBudgetForEntry(entryId: String, modelId: String): ProviderBudget {
        val config = providerRepository.config.value
        val entry = config.modelEntries.find { it.id == entryId && it.model.id == modelId }
            ?: return ProviderBudget()
        val instance = config.instances.find { it.id == entry.providerInstanceId } ?: return ProviderBudget()
        val vendor = io.github.nanomuse.cloud.ProviderCatalogue.match(
            io.github.nanomuse.cloud.ProviderCatalogue.load(context), instance,
        )
        val modelLimits = vendor?.models?.get(modelId)?.limits
        val observedTpm = modelLimits?.freeTpm ?: vendor?.limits?.freeTpm
        return ProviderBudget(
            tokensPerMinute = ProviderBudgetStore.read(context, instance.id, observedTpm),
            maxOutputTokens = modelLimits?.maxOutput ?: vendor?.limits?.maxOutput,
        )
    }

    private fun nmBudgetFor(provider: LLMProvider): ProviderBudget =
        if (this.currentProvider === provider) _activeEntryId.value?.let { nmBudgetForEntry(it, provider.model.id) }
            ?: ProviderBudget() else ProviderBudget()

    /** Unknown/one-off routes cannot assert compatibility of opaque history. */
    private fun nmRouteFingerprint(provider: LLMProvider): String? = nmProviderRoutes[provider]

    /** A temporary auto failover must not become the person's fixed manual choice. */
    private fun nmRestorePreferredForManualSend(): Boolean {
        val preferredId = nmPreferredAutoEntryId ?: return true
        if (_activeEntryId.value == preferredId) return true
        val groupId = _selectedGroupId.value
        if (groupId != null) return resolveProviderFromGroup(groupId, preferredId)
        val config = providerRepository.config.value
        val entry = config.modelEntries.find { it.id == preferredId } ?: return false
        // nanoMuse: an old preference must not restore the image entry as a chat client.
        if (ai.tama.media.AgnesImages.imageOnlyInTest(entry.model.id)) return true
        val instance = config.instances.find { it.id == entry.providerInstanceId } ?: return false
        if (entry.isHidden || !instance.isEnabled || !instance.providerType.isUsable ||
            !providerRepository.hasAnyCredential(instance)) return false
        val client = runCatching {
            nmCreateProvider(instance, providerRepository.usableApiKey(instance).orEmpty(), entry.model)
        }.getOrNull() ?: return false
        currentProvider = client
        currentModel = entry.model
        _activeEntryId.value = entry.id
        _modelName.value = entry.model.displayName
        _providerName.value = instance.label.ifEmpty { entry.model.provider }
        return true
    }

    // nanoMuse: model-scoped calibration survives Continue and process restart. The request
    // budget below is refreshed before each provider call, including model-group fallback.
    private val nmCalibrationStore by lazy { ContextCalibrationStore(context) }
    // nanoMuse: remember a provider's confirmed smaller output cap by route and model.
    private val nmOutputLimitStore by lazy { ai.tama.net.OutputLimitStore(context) }
    private var nmHistoryBudget: ContextBudget.Plan? = null
    private var nmHistoryCalibration = ContextEstimate.Calibration()

    /**
     * Does the CURRENTLY RESOLVED main model natively consume image pixels?
     *
     * Single source of truth for the three decisions that must agree: whether
     * `read_image` is exposed at all ([agentTools]), whether an attached image
     * is replaced by a Vision Group placeholder ([visionPlaceholderFor]), and
     * whether `read_image` returns pixels or routes through the Vision Group
     * ([executeReadImageTool]).
     *
     * [T-android-vision-native-check-misses-image_input] These three each used
     * to inline `inputModalities.map { it.lowercase() }.contains("image")`,
     * which only LOWERCASES. Provider APIs disagree on the spelling: OpenAI /
     * OpenRouter report "image_input", models.dev reports bare "image" (see
     * [normalizeModalityName]). So a model advertising "image_input" was read
     * as vision-capable by [hasImageInput] — which normalizes, and is what
     * `ProviderRepository.resolveVisionCandidates` filters Vision Group members
     * by — but as text-only here. A model that could see perfectly well would
     * therefore get its `read_image` result detoured through the Vision Group
     * and come back as a second-hand text description, exactly the complaint in
     * the 2026-08-28 report (which turned out to have a different cause).
     *
     * Reusing [hasImageInput] keeps this check and the Vision Group's member
     * filter on one definition, so the two can no longer disagree.
     */
    private val currentModelHasNativeVision: Boolean
        get() = currentModel?.hasImageInput == true

    /**
     * [T-token-attribution-snapshot] Which model actually served the turn being
     * persisted, for the message's attribution columns.
     *
     * Built from `currentModel` + `_activeEntryId` — the live request context —
     * and deliberately NOT from the session row. Automatic failover rewrites
     * `sessions.model_id` mid-turn (see the fallback path that reassigns
     * `_activeEntryId` / `currentModel` when a candidate fails), so a session
     * read at persist time can name a model that never produced this message.
     * Both fields here are updated by that same fallback path, so they always
     * describe the model that actually responded.
     */
    private fun currentModelSnapshot(): com.openminis.app.data.model.ModelAttributionSnapshot? {
        val model = currentModel ?: return null
        val entry = _activeEntryId.value?.let { id ->
            providerRepository.config.value.modelEntries.find { it.id == id }
        }
        val instance = entry?.let { providerRepository.instance(it.providerInstanceId) }
        return com.openminis.app.data.model.ModelAttributionSnapshot(
            modelId = model.id,
            displayName = model.displayName,
            // `.name` is the enum's stable rawValue, never the localized
            // displayName — grouping on display strings is what produced the
            // duplicate "Google" / "Gemini" / "Google Gemini" sections.
            providerTypeRaw = instance?.providerType?.name ?: "",
            providerInstanceId = entry?.providerInstanceId,
        )
    }

    // nanoMuse: no guessed instance for one-off clients that have no configured route.
    private fun nmSentModelSnapshot(client: LLMProvider): com.openminis.app.data.model.ModelAttributionSnapshot {
        val model = client.model
        return nmProviderAttribution[client]?.copy(modelId = model.id, displayName = model.displayName)
            ?: com.openminis.app.data.model.ModelAttributionSnapshot(model.id, model.displayName, "", null)
    }

    /** Structured agent history for the agent loop (contentParts-based). */
    private val agentHistory = mutableListOf<LLMMessage>()

    /**
     * All agent tool definitions, recomputed on each read so the memory
     * toggle gate (see [_memoryEnabled]) takes effect immediately when
     * the user flips /memory mid-session without forcing a VM rebuild.
     * The cost is negligible — [AgentTools.makeAgentTools] just builds a
     * fixed list of definition objects, no I/O.
     */
    // nanoMuse: keep the original definitions available for count-only before/after diagnostics.
    private fun originalAgentTools(
        model: LLMModel? = currentModel,
        visionFreeOnly: Boolean = nmFreeImageOnly(), // nanoMuse
    ): List<AgentToolDefinition> = AgentTools.makeAgentTools(
            // [T-android-vision-group / GH#182] The main model's own vision
            // capability. When false but a Vision Group is configured, read_image
            // is still exposed and routes through the group (see
            // executeReadImageTool). Note pre-vision-group Android always passed
            // the default `true` here, so read_image was already always exposed;
            // threading the real flag lets a text-only model without a Vision
            // Group correctly LOSE the tool (iOS parity), while a configured
            // Vision Group keeps it.
            supportsImageInput = model?.hasImageInput == true,
            // nanoMuse: in Test, don't advertise a vision path that cannot accept the attachment.
            visionGroupConfigured = if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
                model?.hasImageInput != true && VisionGroupResolver.attachmentAccess(providerRepository, context,
                    freeOnly = visionFreeOnly) == VisionGroupResolver.Access.READY
            else VisionGroupResolver.isConfigured(providerRepository, context),
            memoryEnabled = _memoryEnabled.value,
        )

    // nanoMuse: preserve the existing diet for all non-streaming callers, too.
    private val agentTools: List<AgentToolDefinition>
        get() = io.github.nanomuse.chat.PromptDiet.tools(originalAgentTools())

    /**
     * Per-session loop detector. Reset alongside [agentHistory] whenever the
     * conversation is rewound (edit/regenerate) so a stale tool-call window
     * can't bleed warnings into a fresh prompt.
     */
    private val toolLoopDetector = ToolLoopDetector()

    /**
     * Cached reference to the lazily-created [BrowserTabPool] so
     * [ensureSession] can re-point it at the real session id after a rename.
     * Read only through [browserTabPool]; the backing `by lazy` fills this in.
     */
    @Volatile
    private var _browserTabPoolRef: BrowserTabPool? = null

    /** Browser tab pool for browser_use tool. Lazily created on first access. */
    val browserTabPool: BrowserTabPool by lazy {
        BrowserTabPool(context).also {
            it.setSession(activeSessionId)
            // Surface download start/finish/failure as system-info notices in
            // this chat. May fire from the pool's IO scope — hop to Main since
            // appendSystemInfo does a read-modify-write on _messages.
            it.onDownloadEvent = { text ->
                viewModelScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                    appendSystemInfo(text, "info")
                }
            }
            _browserTabPoolRef = it
        }
    }

    internal val _showBrowserSheet = MutableStateFlow(false)
    val showBrowserSheet: StateFlow<Boolean> = _showBrowserSheet.asStateFlow()

    // [T-android-split-chat] toggleBrowserSheet / dismissBrowserSheet /
    // openBrowserSheetForUrl moved to ChatViewModelUiStateExt.kt.

    internal val _showMemorySheet = MutableStateFlow(false)
    val showMemorySheet: StateFlow<Boolean> = _showMemorySheet.asStateFlow()

    /** Set true by the slash-command "/clear" handler so ChatScreen can mirror
     *  it into the local Compose state that drives the existing
     *  showClearChatDialog confirmation. ChatScreen calls
     *  [ackClearChatConfirmRequest] after observing to reset back to false. */
    private val _clearChatConfirmRequested = MutableStateFlow(false)
    val clearChatConfirmRequested: StateFlow<Boolean> = _clearChatConfirmRequested.asStateFlow()

    fun ackClearChatConfirmRequest() {
        _clearChatConfirmRequested.value = false
    }

    private val _memoryToolRecords = MutableStateFlow<List<MemoryToolRecord>>(emptyList())
    val memoryToolRecords: StateFlow<List<MemoryToolRecord>> = _memoryToolRecords.asStateFlow()

    /**
     * Revoke a previously recorded memory_write by removing its entry from
     * today's or yesterday's daily log on disk, and dropping the row from
     * [memoryToolRecords] so the SessionMemorySheet reflects the removal.
     *
     * Returns the repository result so the UI can show a success / not-found
     * / I/O error dialog. The original ChatMessage tool block stays in the
     * conversation history untouched — only the on-disk entry and the
     * op-log row are mutated.
     */
    fun revokeMemoryRecord(record: MemoryToolRecord): com.openminis.app.data.repository.MemoryRepository.EntryMutationResult {
        val repo = memoryRepository
            ?: return com.openminis.app.data.repository.MemoryRepository.EntryMutationResult.IOError("Memory not available")
        val written = record.writtenContent
            ?: return com.openminis.app.data.repository.MemoryRepository.EntryMutationResult.NotFound
        val result = repo.revokeEntry(written)
        if (result is com.openminis.app.data.repository.MemoryRepository.EntryMutationResult.Success) {
            _memoryToolRecords.value = _memoryToolRecords.value - record
        }
        return result
    }

    /**
     * T149: revoke every `memory_write` tool block embedded in the supplied
     * messages. Used when a retry path truncates the conversation — the
     * deleted assistant turns may have written entries to today's daily
     * memory log, and leaving them on disk after the conversation rewinds
     * means user-visible history is gone but the side effects remain.
     *
     * We match by the `content` field of the tool args against
     * [MemoryToolRecord.writtenContent] (which is what `revokeMemoryRecord`
     * keys on). If multiple records share the same content body — possible
     * if the agent wrote the same note twice — we revoke them in the
     * reverse insertion order so the most recent disk write is removed
     * first; the repository's revokeEntry only removes the first match
     * each call, so subsequent records may end up NotFound on disk but
     * still get pulled from the in-memory record list.
     */
    private fun revokeMemoryWritesInDeletedMessages(deletedMessages: List<ChatMessage>) {
        if (memoryRepository == null) return
        val deletedContents = mutableListOf<String>()
        for (msg in deletedMessages) {
            for (block in msg.toolBlocks) {
                if (block.kind != "tool_use") continue
                if (block.toolName != "memory_write") continue
                val content = try {
                    JSONObject(block.toolArgs).optString("content", "")
                } catch (_: Exception) { "" }
                if (content.isNotBlank()) deletedContents.add(content)
            }
        }
        if (deletedContents.isEmpty()) return
        Log.i(TAG, "revokeMemoryWritesInDeletedMessages: ${deletedContents.size} write(s) to revoke")
        for (content in deletedContents.asReversed()) {
            // Find the latest matching record so revoke targets the most
            // recent disk entry first. Snapshot value because revoke mutates
            // the flow.
            val record = _memoryToolRecords.value.lastOrNull {
                it.isWrite && it.writtenContent == content
            } ?: continue
            val result = revokeMemoryRecord(record)
            Log.i(TAG, "  revoke result: ${result::class.simpleName}")
        }
    }

    /**
     * Replace the body of a previously recorded memory_write with
     * [newContent]. Mirrors iOS `MemoryWriteDetailView.replaceEntryInLog`.
     * On success, also updates the in-memory [MemoryToolRecord] so a
     * subsequent revoke or revisit sees the new body.
     */
    fun replaceMemoryRecord(
        record: MemoryToolRecord,
        newContent: String,
    ): com.openminis.app.data.repository.MemoryRepository.EntryMutationResult {
        val repo = memoryRepository
            ?: return com.openminis.app.data.repository.MemoryRepository.EntryMutationResult.IOError("Memory not available")
        val old = record.writtenContent
            ?: return com.openminis.app.data.repository.MemoryRepository.EntryMutationResult.NotFound
        val result = repo.replaceEntryBody(old, newContent)
        if (result is com.openminis.app.data.repository.MemoryRepository.EntryMutationResult.Success) {
            _memoryToolRecords.value = _memoryToolRecords.value.map {
                if (it === record) it.copy(
                    writtenContent = newContent,
                    preview = newContent.lines().firstOrNull { line -> line.isNotBlank() }?.take(100) ?: "",
                ) else it
            }
        }
        return result
    }

    // ── Slash commands (mirrors iOS AIChatViewModel) ────────────────────

    // [T-memory-global-toggle-settings-ui-android] Seed from the global
    // pref so a fresh draft VM honors the user's "memory off by default"
    // choice from Settings. For loaded sessions, `loadSession()` later
    // overwrites this with the per-session DB value, which takes
    // precedence — the global pref only applies to drafts.
    internal val _memoryEnabled =
        MutableStateFlow(com.openminis.app.data.MemoryGlobalPrefs.isGlobalEnabled(context))
    val memoryEnabled: StateFlow<Boolean> = _memoryEnabled.asStateFlow()

    internal val _thinkingLevel = MutableStateFlow(ThinkingLevel.OFF)
    val thinkingLevel: StateFlow<ThinkingLevel> = _thinkingLevel.asStateFlow()

    /**
     * [T-android-enhanced-cache] Enhanced Cache (1-hour Anthropic cache TTL)
     * toggle. Per-VM memory state, NOT persisted — mirrors iOS
     * `AIChatViewModel.enhancedCacheEnabled`. When true, the active turn's
     * AnthropicProvider is stamped with `enhancedCache = true` just before the
     * request (see the streamMessage choke point).
     */
    internal val _enhancedCacheEnabled = MutableStateFlow(false)
    val enhancedCacheEnabled: StateFlow<Boolean> = _enhancedCacheEnabled.asStateFlow()

    /**
     * [T-android-enhanced-cache] Whether the Enhanced Cache menu item is shown.
     * Mirrors iOS `showEnhancedCacheToggle` (commit 57aaf122): only visible when
     * the current session's resolved provider instance is the *official*
     * Anthropic API (`providerType == anthropic` AND `customBaseURL` is
     * blank) — relays / other providers hide it because they don't honor the
     * 1-hour cache TTL. Recomputes whenever the active entry or provider config
     * changes so switching model/provider updates visibility instantly.
     */
    val showEnhancedCacheToggle: StateFlow<Boolean> =
        kotlinx.coroutines.flow.combine(
            _activeEntryId,
            providerRepository.config,
        ) { entryId, config ->
            val entry = entryId?.let { id -> config.modelEntries.find { it.id == id } }
            val instance = entry?.let { e -> config.instances.find { it.id == e.providerInstanceId } }
            instance != null &&
                instance.providerType == com.openminis.app.data.model.ProviderType.anthropic &&
                instance.customBaseURL.isNullOrBlank()
        }.stateIn(
            viewModelScope,
            kotlinx.coroutines.flow.SharingStarted.Eagerly,
            false,
        )

    /** [T-android-enhanced-cache] True once the user accepted the one-time warning. */
    fun isEnhancedCacheConfirmed(): Boolean =
        com.openminis.app.data.EnhancedCachePrefs.isConfirmed(context)

    /**
     * [T-android-enhanced-cache] Enable Enhanced Cache after the confirmation
     * dialog was accepted (records the durable acknowledgement) and flips the
     * in-memory toggle on.
     */
    fun confirmAndEnableEnhancedCache() {
        com.openminis.app.data.EnhancedCachePrefs.setConfirmed(context)
        _enhancedCacheEnabled.value = true
    }

    /**
     * [T-android-enhanced-cache] Toggle the switch when confirmation is not
     * required (turning it OFF, or turning it ON after the user already
     * acknowledged). The confirmation-gated first enable is handled in the UI.
     */
    fun setEnhancedCacheEnabled(enabled: Boolean) {
        _enhancedCacheEnabled.value = enabled
    }

    /**
     * [T-codex-fast-mode] Fast Mode toggle state. APP-LEVEL and persisted
     * (FastModePrefs / iOS UserDefaults "codexFastModeEnabled") — unlike
     * Enhanced Cache it survives across sessions and process restarts; every
     * chat reads the same flag. The provider reads FastModePrefs directly at
     * request-build time, so this flow only drives the menu row + nav badge.
     */
    internal val _fastModeEnabled =
        MutableStateFlow(com.openminis.app.data.FastModePrefs.isEnabled())
    val fastModeEnabled: StateFlow<Boolean> = _fastModeEnabled.asStateFlow()

    fun setFastModeEnabled(enabled: Boolean) {
        com.openminis.app.data.FastModePrefs.setEnabled(context, enabled)
        _fastModeEnabled.value = enabled
    }

    /**
     * Auto-compact toggle state. APP-LEVEL and persisted
     * (AutoCompactPrefs / iOS UserDefaults "autoCompactOnThreshold").
     *
     * When on, crossing the compact threshold before a send compacts silently
     * and then sends; when off, the user is asked first. Mirrors iOS
     * `AIChatViewModel.autoCompactEnabled`.
     */
    internal val _autoCompactEnabled =
        MutableStateFlow(com.openminis.app.data.AutoCompactPrefs.isEnabled())
    val autoCompactEnabled: StateFlow<Boolean> = _autoCompactEnabled.asStateFlow()

    fun setAutoCompactEnabled(enabled: Boolean) {
        com.openminis.app.data.AutoCompactPrefs.setEnabled(context, enabled)
        _autoCompactEnabled.value = enabled
    }

    /**
     * [T-codex-fast-mode] Whether the Fast Mode menu row (and, when enabled,
     * the nav ⚡ badge) is shown. Mirrors iOS activeModelSupportsFastMode
     * (838ba929): the active model id contains "gpt" (case-insensitive —
     * matches the official fast catalog gpt-5.6-sol/terra/luna, gpt-5.5,
     * gpt-5.4) AND the request travels the Responses path — the instance has
     * useResponsesAPI on (any credential/base; Responses relays like sub2api
     * pass the tier through) OR it's the Codex OAuth route (OpenAI type +
     * oauth credential + no custom base URL). Chat-completions providers stay
     * excluded. Recomputes on entry/config changes like the Enhanced Cache
     * gate above.
     *
     * [T-android-xai-priority] xAI is a second, independent branch: xAI's
     * Priority Processing is the same `service_tier: "priority"` wire field
     * and the same user-facing promise (lower latency, higher price), so it
     * reuses this one global toggle rather than adding a competing per-provider
     * switch. The "gpt" model-id test deliberately does NOT apply — xAI's
     * models are the grok family — and neither does the Responses-path test,
     * because xAI serves Priority Processing on its Chat Completions endpoint,
     * which is the path ProviderFactory always resolves xAI to.
     */
    val showFastModeToggle: StateFlow<Boolean> =
        kotlinx.coroutines.flow.combine(
            _activeEntryId,
            providerRepository.config,
        ) { entryId, config ->
            val entry = entryId?.let { id -> config.modelEntries.find { it.id == id } }
            val instance = entry?.let { e -> config.instances.find { it.id == e.providerInstanceId } }
            val isCodexOAuth = instance != null &&
                instance.providerType == com.openminis.app.data.model.ProviderType.openAI &&
                instance.credentialType == com.openminis.app.data.model.ProviderCredential.oauth &&
                instance.customBaseURL.isNullOrBlank()
            val isXAI = instance?.providerType == com.openminis.app.data.model.ProviderType.xAI
            entry != null && instance != null &&
                (
                    isXAI ||
                        (
                            entry.model.id.contains("gpt", ignoreCase = true) &&
                                (instance.useResponsesAPI || isCodexOAuth)
                            )
                    )
        }.stateIn(
            viewModelScope,
            kotlinx.coroutines.flow.SharingStarted.Eagerly,
            false,
        )

    internal val _showSlashMenu = MutableStateFlow(false)
    val showSlashMenu: StateFlow<Boolean> = _showSlashMenu.asStateFlow()

    internal val _slashFilter = MutableStateFlow("")
    val slashFilter: StateFlow<String> = _slashFilter.asStateFlow()

    internal val _slashMenuSelectedIndex = MutableStateFlow(-1)
    val slashMenuSelectedIndex: StateFlow<Int> = _slashMenuSelectedIndex.asStateFlow()

    /**
     * [T-android-slash-menu-align-ios-prepend] The user's ORIGINAL composer
     * text, saved when the slash menu is opened via the "/" button over
     * existing content. Non-null ⇒ "over-content" mode; null ⇒ the menu was
     * opened by typing a leading "/" (the input itself is the slash query).
     *
     * Mirrors iOS `savedInputBeforeSlash`. On open we PREPEND "/ " to the
     * composer so it reads `/ <original>`; the user's subsequent typing edits
     * only the `/<filter>` token (see [updateSlashMenuState]), while
     * `<original>` is preserved here. Every exit path restores/uses this saved
     * original — never the live `/ <original>` string — so the injected "/ "
     * prefix is always stripped and the body text is never lost.
     *
     * This is the iOS-parity replacement for the earlier boolean marker. It
     * does NOT regress e48fe7a0 ("don't clear input"): the original body is
     * saved and faithfully restored on dismiss / prepended on skill select; it
     * is never discarded. The only behavioral change is that the body now sits
     * AFTER the slash token (iOS semantics) instead of being edited live.
     */
    internal var savedInputBeforeSlash: String? = null

    // ── @ file-mention picker (mirrors iOS AIChatViewModel mention*) ─────
    /**
     * Per-app singleton — scans /var/minis/{workspace,attachments,shared,
     * skills,memory}/<sessionId>/ on demand, ranks matches by basename
     * fuzzy score + scope priority. The composer hooks update*MentionMenu*
     * on every keystroke; the popup composes against [mentionEntries].
     */
    val fileMentionIndex: FileMentionIndex by lazy {
        // T219: provide the SAF-mounted external folders so `@<mountName>`
        // resolves to /var/minis/mounts/<name>/... in the chat composer.
        // PRootKernel holds the MountedFoldersStore reference (set at app
        // launch by MinisApp); reading via a closure means the index sees
        // an up-to-date snapshot on every rescan without a manual refresh.
        FileMentionIndex(
            filesDir = java.io.File(context.applicationContext.filesDir, "minis-global"),
            mountsProvider = {
                com.openminis.app.sandbox.PRootKernel
                    .mountEntriesForIndex(context.applicationContext)
            },
        )
    }

    internal val _showMentionMenu = MutableStateFlow(false)
    val showMentionMenu: StateFlow<Boolean> = _showMentionMenu.asStateFlow()

    internal val _mentionFilter = MutableStateFlow("")
    val mentionFilter: StateFlow<String> = _mentionFilter.asStateFlow()

    /** Caret index of the active `@` in [inputText], or -1 when no token is open. */
    internal val _mentionAnchor = MutableStateFlow(-1)

    /** Live-filtered candidate list. Combines the index's [FileMentionIndex.entries]
     * with [mentionFilter] so matches refresh as the user types and as the
     * background scan emits more entries. Capped at 50 like iOS. */
    // nanoMuse: online devices share the file menu, only for a leading mention.
    val mentionEntries: StateFlow<List<FileMentionIndex.Entry>> = combine(
        fileMentionIndex.entries, _mentionFilter, _mentionAnchor, _inputText, io.github.nanomuse.hub.Hub.devices,
    ) { _, filter, anchor, text, devices ->
        io.github.nanomuse.sync.DeviceMentionMenu.entries(
            text, anchor, filter, devices.filter { it.id != io.github.nanomuse.hub.Hub.deviceId(context) },
            fileMentionIndex.matches(filter, limit = 50),
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val isMentionScanning: StateFlow<Boolean>
        get() = fileMentionIndex.isScanning

    /**
     * T-at-filepicker-keyboard: highlighted row in the @-mention picker. -1 when
     * the menu is closed or the filtered list is empty. Mirrors iOS
     * `mentionSelectedIndex` so a hardware-keyboard user can Up/Down through
     * candidates and hit Return to commit the highlighted entry. Touch users
     * still tap rows directly — the highlight just shows which row Return
     * would land on.
     */
    internal val _mentionSelectedIndex = MutableStateFlow(-1)
    val mentionSelectedIndex: StateFlow<Int> = _mentionSelectedIndex.asStateFlow()

    val currentModelSupportsReasoning: Boolean
        get() = currentModel?.supportsReasoning == true

    /**
     * [T-android-thinking-level-arch] The thinking ceiling the currently-bound
     * model actually supports. Prefers the active ModelEntry's
     * effectiveMaxThinkingLevel (so a user override on the entry is honored);
     * falls back to the resolved model's catalog default when no entry is
     * pinned (e.g. a group-resolved turn) or the model isn't known.
     */
    private val currentModelMaxThinkingLevel: ThinkingLevel
        get() {
            val entry = _activeEntryId.value?.let { id ->
                providerRepository.config.value.modelEntries.find { it.id == id }
            }
            if (entry != null) {
                return entry.effectiveMaxThinkingLevel
            }
            val model = currentModel ?: return ThinkingLevel.XHIGH
            return model.catalogMaxThinkingLevel
        }

    /**
     * [T-android-thinking-level-arch] Levels the chat composer picker should
     * offer: everything up to the current model's ceiling, EXCLUDING OFF —
     * mirrors iOS availableThinkingLevels (`filter { $0 != .off && $0 <= max }`).
     * There is no standalone "Off" capsule; tapping the already-selected level
     * toggles thinking off (see ThinkingLevelPicker). setThinkingLevel
     * additionally clamps as a belt-and-suspenders defense.
     */
    val availableThinkingLevels: List<ThinkingLevel>
        get() {
            val ceiling = currentModelMaxThinkingLevel
            return ThinkingLevel.entries.filter { it != ThinkingLevel.OFF && it.rank <= ceiling.rank }
        }

    // [T-anthropic-context-window] Token Usage sheet's context-window row.
    // Route through contextWindowTokens (heuristic-backed) so models without an
    // explicit contextWindow — e.g. heuristic-only Claude/Gemini — still report
    // their real 1M window instead of showing blank.
    val currentModelContextWindow: Int?
        get() = effectiveContextWindowTokens()

    /**
     * [T-context-window-live-read] Effective context window for capacity
     * judgment (compaction warnings, tool-output offload, empty-response
     * heuristic, Token Usage sheet). Reads LIVE state on every call instead of
     * the `currentModel` snapshot, so editing the model's context window or
     * the bound group's `contextLimitTokens` takes effect on the very next
     * judgment without re-picking the model/group (mirrors iOS fcc22b66):
     *   1. the active entry's model is re-resolved from the current repository
     *      config (folds ModelOverrides live), falling back to the snapshot
     *      only when the entry can't be found (e.g. synced sessions before
     *      config finished loading);
     *   2. the result is clamped by the bound group's `contextLimitTokens`
     *      (null / <=0 = unlimited). Pre-fix that group field was write-only
     *      on Android — persisted by the group editor but never consulted at
     *      runtime.
     */
    // nanoMuse: resolve live overrides only for the route receiving this request. A temporary
    // Cloud retry or group fallback must not borrow the previous provider's model window.
    private fun nmResolvedModel(provider: LLMProvider): LLMModel =
        if (provider === currentProvider) {
            providerRepository.config.value.modelEntries.find {
                it.id == _activeEntryId.value && it.model.id == provider.model.id
            }?.model ?: provider.model
        } else provider.model

    private fun effectiveContextWindowTokens(provider: LLMProvider? = currentProvider): Int? {
        val config = providerRepository.config.value
        val liveModel = provider?.let { nmResolvedModel(it) } ?: currentModel ?: return null
        val window = liveModel.contextWindowTokens
        val groupLimit = _selectedGroupId.value
            ?.let { gid -> config.modelGroups.find { it.id == gid }?.contextLimitTokens }
            ?.takeIf { it > 0 }
        return if (groupLimit != null) minOf(window, groupLimit) else window
    }

    // nanoMuse: the usage sheet follows refreshed endpoint metadata and live overrides.
    val currentModelMaxOutputTokens: Int?
        get() = (currentProvider?.let(::nmResolvedModel) ?: currentModel)?.maxOutputTokens

    // ── Session token usage (iOS parity: TokenUsageSheet data) ─────────────

    /**
     * Aggregated token usage for this session, computed from all persisted
     * `token_usage` JSON rows. Mirrors iOS [sessionTokenStats].
     *
     * @param context the most recent [LLMUsage.latestContextTokens] — reflects
     * how much of the model's context window was consumed at the last turn.
     * @param loopCount number of agent loop iterations (approximated by
     * max(tool_use blocks, assistant message count), matching iOS).
     */
    data class SessionTokenStats(
        val input: Long,
        val output: Long,
        val cacheRead: Long,
        val cacheWrite: Long,
        val context: Int,
        val loopCount: Int,
        // nanoMuse: zero is not evidence of reported usage when no usable row exists.
        val hasReportedUsage: Boolean = false,
        val confirmedReplySteps: Int? = null,
    )

    data class ThinkingInfo(
        val supported: Boolean,
        val enabled: Boolean,
        val level: String,
    )

    /** Read-only view of the current thinking configuration for the model. */
    fun thinkingInfo(): ThinkingInfo? {
        val model = currentModel ?: return null
        val supported = model.supportsReasoning == true
        val level = _thinkingLevel.value
        val enabled = supported && level.isEnabled
        val levelText = if (enabled) level.displayName else "—"
        return ThinkingInfo(supported, enabled, levelText)
    }

    /**
     * Load session-level token aggregates from the database. Suspend so the
     * Token Usage sheet can fetch on demand without keeping a live subscription
     * — token data rarely changes mid-view, and we want to avoid reactive
     * overhead per token chunk.
     */
    suspend fun loadSessionTokenStats(): SessionTokenStats {
        val sid = realSessionId.ifEmpty { sessionId }
        val ownKey = currentProvider?.let(::nmOwnKeyFallbackTurn) == true
        if (sid.isEmpty()) return SessionTokenStats(0, 0, 0, 0, 0, 0,
            confirmedReplySteps = if (ownKey) 0 else null)
        // nanoMuse: context is the last reported positive value in chat order;
        // preserve the upstream query in the normal application.
        val usages = if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
            chatRepository.sessionTokenUsagesInChatOrder(sid) else chatRepository.sessionTokenUsages(sid)
        var input = 0L
        var output = 0L
        var cacheRead = 0L
        var cacheWrite = 0L
        var context = 0
        var hasReportedUsage = false
        for (json in usages) {
            try {
                val obj = org.json.JSONObject(json)
                // nanoMuse: malformed or absent counts must not be presented as measured zero.
                val reportedInput = obj.opt("inputTokens") as? Number
                val reportedOutput = obj.opt("outputTokens") as? Number
                if (reportedInput != null && reportedOutput != null &&
                    reportedInput.toLong() >= 0 && reportedOutput.toLong() >= 0) hasReportedUsage = true
                input += obj.optLong("inputTokens", 0L)
                output += obj.optLong("outputTokens", 0L)
                cacheRead += obj.optLong("cacheReadTokens", 0L)
                cacheWrite += obj.optLong("cacheCreationTokens", 0L)
                val ctx = obj.optInt("latestContextTokens", 0)
                if (ctx > 0) context = ctx
            } catch (_: Exception) { /* skip malformed row */ }
        }
        val snapshot = _messages.value
        val assistantCount = snapshot.count { it.role == "assistant" }
        val toolCalls = snapshot.filter { it.role == "assistant" }
            .sumOf { msg -> msg.toolBlocks.count { it.kind != "text" && it.kind != "info" } }
        val loops = maxOf(toolCalls, assistantCount)
        // nanoMuse: do not count placeholders, tool blocks or attempts that never saved a complete response.
        return SessionTokenStats(input, output, cacheRead, cacheWrite, context, loops, hasReportedUsage,
            confirmedReplySteps = if (ownKey) chatRepository.confirmedReplySteps(sid) else null)
    }

    // [T-android-split-chat] toggleMemorySheet / dismissMemorySheet moved to ChatViewModelUiStateExt.kt.

    // ── Slash command API (mirrors iOS AIChatViewModel) ─────────────────

    /** Static catalogue of available slash commands, in display order.
     *  Subtitles are placeholders here — [filteredSlashCommands] always
     *  rebuilds them with the current localized state. */
    internal val availableSlashCommands: List<SlashCommand> = listOf(
        SlashCommand(
            id = "clear",
            icon = Icons.Default.Delete,
            title = "Clear",
            subtitle = "",
        ),
        SlashCommand(
            id = "compact",
            icon = Icons.Default.Compress,
            title = "Compact",
            subtitle = "",
        ),
        SlashCommand(
            id = "memory",
            icon = Icons.Default.Psychology,
            title = "Memory",
            subtitle = "",
        ),
        SlashCommand(
            id = "thinking",
            icon = Icons.Default.Lightbulb,
            title = "Thinking",
            subtitle = "",
        ),
        // nanoMuse: local profile commands change only subsequent request shapes.
        SlashCommand(id = "leve", icon = Icons.Outlined.Build, title = "leve", subtitle = ""),
        SlashCommand(id = "agente", icon = Icons.Outlined.Build, title = "agente", subtitle = ""),
        SlashCommand(id = "auto", icon = Icons.Outlined.Build, title = "auto", subtitle = ""),
        // nanoMuse: this opens a local preview, it never sends a chat turn.
        SlashCommand(id = "diagnostico", icon = Icons.Outlined.Build, title = "diagnostico", subtitle = ""),
        // nanoMuse: a local, zero-request measurement of the current prompt and tools.
        SlashCommand(
            id = "prompt-size",
            icon = Icons.Outlined.Build,
            title = "prompt-size",
            subtitle = "",
        ),
    )

    // [T-android-split-chat] filteredSlashCommands / updateSlashMenuState /
    // showSlashMenuOverInput / dismissSlashMenu / slashMenuSetSelectedIndex moved
    // to ChatViewModelSlashExt.kt as ChatViewModel extension functions.

    // ── @ file-mention picker driver ──────────────────────────────────────
    // [T-android-split-chat] updateMentionMenuState / dismissMentionMenu /
    // mentionMenuUp / mentionMenuDown / executeSelectedMention / selectMention
    // moved to ChatViewModelMentionExt.kt as ChatViewModel extension functions.

    /**
     * Execute a slash command. Returns the text the composer should hold
     * afterward (caret via [pendingCaret] when relevant).
     *
     * [T-android-slash-menu-align-ios-prepend] Over-content (the menu was
     * opened via the "/" button, so [savedInputBeforeSlash] holds the user's
     * original text): a skill row prepends "/<skill> " to the original; an
     * action command (clear/compact/…) runs as a side effect and restores the
     * original (stripping the injected "/ "). Typed-"/" (no saved original):
     * a skill fills "/<skill> ", an action clears the input. The original body
     * is always preserved — never discarded (no regression of e48fe7a0).
     *
     * [currentInput] is retained for call-site compatibility; the body text is
     * sourced from [savedInputBeforeSlash], not the live string.
     */
    fun executeSlashCommand(cmd: SlashCommand, currentInput: String = ""): String {
        val saved = savedInputBeforeSlash
        // [T-skill-slash a88ea8f9] Skill rows aren't directly executable —
        // they're a typing aid. Fill the composer with the literal slash
        // command; the user then taps Send and the model handles the skill via
        // the existing SKILL.md fragment injection in runAgentLoop.
        if (cmd.isSkill) {
            AppLogger.info(TAG, "[Slash] tap skill id=${cmd.id} title=${cmd.title} → composer fill only")
            savedInputBeforeSlash = null
            _showSlashMenu.value = false
            _slashMenuSelectedIndex.value = -1
            val prefix = "/${cmd.title} "
            // [T-android-slash-menu-align-ios-prepend] iOS parity: over-content
            // (saved != null) → PREPEND "/<skill> " to the original, so the
            // composer reads "/<skill> <original>" with the original as args,
            // caret right after the prefix (before the original). Typed-"/"
            // (saved == null) → just "/<skill> " (the input WAS the partial
            // command). Trailing space lets the user type "/<skill> <args>".
            return if (saved != null) {
                _pendingCaret.value = prefix.length
                prefix + saved
            } else {
                prefix
            }
        }
        AppLogger.info(TAG, "[Slash] tap id=${cmd.id} title=${cmd.title} streaming=${_isStreaming.value} compacting=${_isCompacting.value}")
        savedInputBeforeSlash = null
        _showSlashMenu.value = false
        _slashMenuSelectedIndex.value = -1

        when (cmd.id) {
            "compact" -> compactAll()
            "memory" -> toggleMemoryEnabled()
            "thinking" -> toggleThinking()
            "clear" -> _clearChatConfirmRequested.value = true
            "leve" -> nmSetProfileOverride(Profile.LEAN) // nanoMuse: local, no model request
            "agente" -> nmSetProfileOverride(Profile.BASIC)
            "auto" -> nmSetProfileOverride(null)
            "diagnostico" -> _nmDiagnosticOpen.value = true // nanoMuse: preview only, no model call.
            "prompt-size" -> nmShowPromptSize() // nanoMuse: no model call, private text stays local.
            else -> AppLogger.info(TAG, "[Slash] unrecognized id=${cmd.id} — no dispatch")
        }
        // [T-android-slash-menu-align-ios-prepend] Action command: restore the
        // saved ORIGINAL (stripping the injected "/ " prefix) so the body text
        // survives — never the live "/ <original>". Typed-"/" path → clear.
        if (saved != null) {
            _pendingCaret.value = saved.length
            return saved
        }
        return ""
    }

    /** Toggle memory writes on/off, persist to DB, and append a system-info message. */
    private fun toggleMemoryEnabled() {
        val newValue = !_memoryEnabled.value
        _memoryEnabled.value = newValue
        viewModelScope.launch {
            // Toggling before the first message means the row doesn't exist
            // yet — materialize the session row so the preference lands on
            // the persisted id instead of silently updating zero rows under
            // the draft key.
            val sid = ensureSession()
            chatRepository.dao.updateMemoryEnabled(sid, if (newValue) 1 else 0)
        }
        appendSystemInfo(
            text = "Memory writes ${if (newValue) "enabled" else "disabled"}. Reads are unaffected.",
            iconKind = "memory",
        )
    }

    /** Toggle thinking between OFF and MEDIUM (matches iOS default toggle semantics). */
    private fun toggleThinking() {
        if (!currentModelSupportsReasoning) {
            appendSystemInfo(
                text = "The current model does not support deep thinking.",
                iconKind = "thinking",
            )
            return
        }
        val newLevel = if (_thinkingLevel.value.isEnabled) ThinkingLevel.OFF else ThinkingLevel.MEDIUM
        _thinkingLevel.value = newLevel
        persistThinkingOverride(newLevel)
        appendSystemInfo(
            text = "Thinking set to ${newLevel.displayName.lowercase()}.",
            iconKind = "thinking",
        )
    }

    /**
     * Set thinking level explicitly. Used by the inline level picker in the
     * `/thinking` slash row. Mirrors iOS `setThinkingLevel(_:)` — silently
     * ignored when the current model doesn't support reasoning.
     */
    fun setThinkingLevel(level: ThinkingLevel) {
        if (!currentModelSupportsReasoning) return
        // [T-android-thinking-level-arch] Double-safety clamp: the composer UI
        // already filters to availableThinkingLevels, but never fully trust the
        // caller — cap to the current model's ceiling so a stale/over-range
        // request can't persist a level the model can't reach.
        val ceiling = currentModelMaxThinkingLevel
        val clamped = if (level.rank > ceiling.rank) ceiling else level
        if (_thinkingLevel.value == clamped) return
        _thinkingLevel.value = clamped
        persistThinkingOverride(clamped)
    }

    /**
     * T239: write the user's explicit thinking-level choice back to the
     * sessions row so it survives cold-start. Stored as enum name; null
     * means "no override" (legacy behaviour). We always store a non-null
     * value here — including OFF — because the user's explicit "turn it
     * off for this session" must persist as distinct from "never set".
     *
     * Uses [ensureSession] so toggling on a draft (no DB row yet) first
     * materialises the row, mirroring how toggleMemoryEnabled lands its
     * preference on the persisted id rather than the `__new__…` draft key.
     */
    private fun persistThinkingOverride(level: ThinkingLevel) {
        viewModelScope.launch {
            val sid = ensureSession()
            chatRepository.dao.updateThinkingOverride(sid, level.name)
        }
    }

    /**
     * If `text` is a slash command literal (e.g. "/compact"), run it and
     * return true so the caller can skip the normal send path. Mirrors iOS
     * `tryExecuteInputAsSlashCommand()`. Recognized titles are matched
     * case-insensitively against [availableSlashCommands].
     *
     * Accepts both ASCII `/` and the full-width `／` (U+FF0F): some Chinese/
     * Japanese IMEs auto-substitute the full-width form when the user types
     * `/` while a CJK keyboard layout is active. We treat them identically.
     */
    fun tryExecuteInputAsSlashCommand(text: String): Boolean {
        // nanoMuse: the exact local diagnostic command never enters the normal send path.
        if (ai.tama.diagnostics.DiagnosticCommand.matches(text)) {
            executeSlashCommand(availableSlashCommands.first { it.id == "diagnostico" })
            return true
        }
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        val first = trimmed[0]
        if (first != '/' && first != '／') return false
        val name = trimmed.drop(1).lowercase()
        val cmd = availableSlashCommands.firstOrNull { it.title.lowercase() == name }
            ?: return false
        executeSlashCommand(cmd)
        return true
    }

    /**
     * Append a system-info block to the conversation. Not persisted — matches the
     * iOS `appendSystemInfo` behavior which surfaces a local notice in the chat
     * stream. Future work: wire real conversation compaction through the LLM.
     */
    private fun appendSystemInfo(text: String, iconKind: String, payload: String? = null) {
        val block = AssistantBlock(
            id = "sysinfo_${System.currentTimeMillis()}",
            kind = "info",
            content = text,
            toolName = iconKind,
            // Reuse toolArgs as a freeform payload slot — for `iconKind="compact"`
            // this carries the full summary text so the UI can show an info-icon
            // affordance opening a detail sheet (mirrors iOS CompactSummarySheet).
            toolArgs = payload.orEmpty(),
        )
        _messages.value = _messages.value + ChatMessage(
            id = "sysinfo_${System.currentTimeMillis()}",
            role = "system",
            content = "",
            toolBlocks = listOf(block),
        )
    }

    // nanoMuse: /prompt-size is a local snapshot, not a message to the model or a general log.
    private fun nmShowPromptSize() {
        if (_isStreaming.value || _isCompacting.value) {
            appendSystemInfo(context.getString(R.string.nm_prompt_size_busy), "info")
            return
        }
        val requestedSession = activeSessionId
        viewModelScope.launch(Dispatchers.IO) {
            val report = runCatching {
                var sections: List<PromptSize.Measure<PromptSize.Section>>? = null
                var input: PromptProfiles.Input? = null
                var imageReady: Boolean? = null
                buildSystemPrompt(
                    onSnapshot = { input = it },
                    onMeasured = { measured, image -> sections = measured; imageReady = image },
                )
                val before = originalAgentTools()
                val tools = PromptSize.tools(before, io.github.nanomuse.chat.PromptDiet.tools(before))
                val names = context.getString(R.string.nm_prompt_size_section_names).split('|')
                buildString {
                    appendLine(context.getString(R.string.nm_prompt_size_explanation))
                    appendLine()
                    appendLine(context.getString(R.string.nm_prompt_size_system))
                    for (row in checkNotNull(sections)) {
                        val label = names.getOrElse(row.label.ordinal) { row.label.name }
                        appendLine("$label: ${row.beforeChars} → ${row.afterChars} (~${row.beforeTokens} → ~${row.afterTokens})")
                    }
                    appendLine()
                    appendLine(context.getString(R.string.nm_prompt_size_tools))
                    for (row in tools) {
                        val label = row.label.name.lowercase(java.util.Locale.ROOT)
                        appendLine("$label: ${row.beforeChars} → ${row.afterChars} (~${row.beforeTokens} → ~${row.afterTokens})")
                    }
                    // nanoMuse: profile totals use the current snapshot and last turn's hints;
                    // they are estimates only and do not include history, images or output.
                    appendLine()
                    appendLine(context.getString(R.string.nm_router_profile_totals))
                    for (profile in Profile.entries) {
                        val hints = nmPreviousRoute.previousHints
                        val built = PromptProfiles.build(profile, checkNotNull(input), hints)
                        val schemas = PromptProfiles.tools(profile, before, hints)
                        val chars = built.prompt.length + PromptSize.tools(emptyList(), schemas).last().afterChars
                        appendLine("${profile.name}: $chars (~${PromptSize.estimateTokens(chars)})")
                    }
                    appendLine()
                    append(context.getString(when (imageReady) {
                        true -> R.string.nm_prompt_size_image_yes
                        false -> R.string.nm_prompt_size_image_no
                        null -> R.string.nm_prompt_size_image_unknown
                    }))
                }
            }
            withContext(Dispatchers.Main) {
                if (activeSessionId != requestedSession) return@withContext
                report.fold(
                    onSuccess = { appendSystemInfo(context.getString(R.string.nm_prompt_size_title), "prompt_size", payload = it) },
                    onFailure = { appendSystemInfo(context.getString(R.string.nm_prompt_size_failed), "info") },
                )
            }
        }
    }

    /**
     * Fold the current session history into a single summary stored in
     * `compact_markers`. Mirrors iOS `compactAll()` + Phase-B semantics:
     *
     *   1. Build a compact conversation transcript (role + parts preview).
     *   2. Call the **current provider's non-streaming `sendMessage`** with a
     *      hardcoded summarization system prompt that emphasises preserving
     *      paths/commands/IDs/decisions/errors/open tasks.
     *   3. Persist a `CompactMarkerEntity` via the DAO; publish via
     *      [_compactSummary] so [effectiveAgentHistory] starts injecting it.
     *   4. agentHistory itself is NOT truncated — the audit trail stays.
     *
     * Concurrency: gated by [_isCompacting] so the slash command can't
     * overlap with an in-flight streaming turn (`_isStreaming`) or another
     * compact. Runs on [Dispatchers.IO].
     */
    /**
     * Public entrypoint used by the debug RPC (`chat.session.compact`) to
     * trigger compaction without going through the ChatScreen slash-command
     * UI path. Mirrors what [executeSlashCommand]("compact") does — just
     * calls [compactAll]. RPC callers can then observe [isCompacting] flipping
     * back to false to know the run finished, and read [compactSummary] for
     * the resulting summary text.
     */
    fun runCompactNow() {
        compactAll()
    }

    /**
     * Public entrypoint for "compact up through this message" (mirrors iOS
     * AIChatViewModel.compactBefore). The chat list's long-press menu and
     * the debug RPC `chat.compact.before` route through here.
     *
     * @param dbMessageId the DB message id to use as the new marker's
     *   anchor. agentHistory range to compact = `[prevAnchor+1, anchorIdx]`
     *   where anchorIdx is the agentHistory position of this id.
     * @param includesBoundary accepted for ABI compatibility with iOS, but
     *   in v2 the anchor IS the caller-supplied message regardless — the
     *   flag is logged and ignored. (iOS made the same simplification.)
     *
     * If the id can't be resolved to an agentHistory entry, this falls
     * back to compactAll() behaviour so the user's gesture isn't lost.
     */
    fun compactBefore(dbMessageId: String, includesBoundary: Boolean = false) {
        AppLogger.info(
            TAG,
            "[Compact] compactBefore() id=${dbMessageId.take(8)} includesBoundary=$includesBoundary " +
                "(v2: includesBoundary ignored — caller-supplied id becomes the anchor)",
        )
        val history = agentHistory.toList()
        val idx = history.indexOfLast { it.dbMessageId == dbMessageId }
        if (idx < 0) {
            AppLogger.warning(
                TAG,
                "[Compact] compactBefore: id=${dbMessageId.take(8)} not in agentHistory — falling back to compactAll()",
            )
            compactAll(anchorIdxOverride = null)
            return
        }
        compactAll(anchorIdxOverride = idx)
    }

    /**
     * [T-android-auto-compact-inloop] Compact the session.
     *
     * [allowDuringProcessing] lets the in-loop guard in [runAgentLoop] compact
     * BETWEEN agent iterations, where `_isStreaming` is legitimately true. All
     * user-initiated paths keep the default (false) so the "can't compact while
     * a turn is running" guard is unchanged for them. Re-entrancy is still
     * covered by [_isCompacting]. Mirrors iOS f70ac173.
     *
     * [onFinished] fires on the IO coroutine once the compaction attempt has
     * settled (success or failure), so the loop can await it before issuing the
     * next API call — the function itself is fire-and-forget.
     */
    /**
     * Public entry: guarantees [onFinished] is invoked exactly once even when a
     * precondition rejects the request before any work is launched. The inner
     * implementation has many early returns; wrapping it here is safer than
     * threading a callback through each one, and it means an in-loop caller can
     * never hang waiting for a callback that was skipped.
     */
    private fun compactAll(
        anchorIdxOverride: Int? = null,
        allowDuringProcessing: Boolean = false,
        onFinished: ((Boolean) -> Unit)? = null,
    ) {
        var started = false
        compactAllImpl(anchorIdxOverride, allowDuringProcessing, onFinished) { started = true }
        if (!started) onFinished?.invoke(false)
    }

    private inline fun compactAllImpl(
        anchorIdxOverride: Int?,
        allowDuringProcessing: Boolean,
        noinline onFinished: ((Boolean) -> Unit)?,
        markStarted: () -> Unit,
    ) {
        AppLogger.info(TAG, "[Compact] compactAll() invoked streaming=${_isStreaming.value} compacting=${_isCompacting.value} historySize=${agentHistory.size} anchorOverride=$anchorIdxOverride inLoop=$allowDuringProcessing")
        // nanoMuse: implicit in-loop summaries are separate billable requests.
        if (allowDuringProcessing && !ai.tama.router.AutomaticCostGuard.permits(context)) {
            appendSystemInfo(context.getString(R.string.nm_auto_reason_unverified_cost), "compact")
            return
        }
        if (_isStreaming.value && !allowDuringProcessing) {
            AppLogger.info(TAG, "[Compact] aborted: stream in progress")
            appendSystemInfo(
                text = "Cannot compact while a turn is in progress. Stop the current response first.",
                iconKind = "compact",
            )
            return
        }
        if (_isCompacting.value) {
            AppLogger.info(TAG, "[Compact] aborted: another compact already in flight")
            appendSystemInfo(
                text = "A compact is already in progress. Please wait for it to finish.",
                iconKind = "compact",
            )
            return
        }
        val provider = currentProvider ?: run {
            appendSystemInfo("No provider configured. Cannot compact.", "compact")
            return
        }
        val history = agentHistory.toList()
        if (history.isEmpty()) {
            appendSystemInfo("Nothing to compact — the session is empty.", "compact")
            return
        }
        // ─── v2 unified anchor model ───────────────────────────────────
        //
        // anchor = last active agentHistory entry. The compacted range is
        // `[prev marker anchor + 1, anchor]` (or `[0, anchor]` if no prev),
        // so each compact "extends" the latest summary forward to cover all
        // new turns. effectiveAgentHistory then re-injects the LAST N
        // user-text turns LEADING UP TO the anchor as fresh context, so the
        // model still sees recent verbatim content alongside the summary.
        //
        // Mirrors iOS post-Phase-v2: anchor = last active message, no
        // "auto-keep tail" baked into the compacted range — that's a
        // read-side decoration done by effectiveAgentHistory.
        //
        // anchor must be a persisted entry (have a non-null dbMessageId).
        // The strict iOS check also requires id ∈ rawMessages DB, but DAO
        // is suspend and we'd have to relocate range calculation into the
        // launch below. As a compromise we do the dbMessageId-non-empty
        // pre-check here (catches most stale-id cases at this stage), and
        // do the rawDbIds-membership check inside the launch before the
        // marker is written. Mirrors iOS AIChatViewModel+Compaction.swift:
        // 644-657 "walk back through agentHistory looking for dbMessageId
        // AND allRaw.contains" — split across two phases to honor suspend
        // boundaries.
        val anchorIdx: Int = if (anchorIdxOverride != null) {
            // compactBefore() supplied a specific anchor — walk back from
            // there to the closest entry with a dbMessageId (mirrors the
            // tail-walk-back logic but bounded to [0..override]).
            var i = anchorIdxOverride.coerceIn(0, history.lastIndex)
            while (i >= 0 && history[i].dbMessageId.isNullOrEmpty()) i -= 1
            i
        } else {
            // compactAll() — walk back from the tail to the closest
            // persisted entry. iOS compactAll calls compactBefore with the
            // last active UI message; we go through agentHistory directly
            // since Android's agentHistory and UI list are tighter-coupled.
            var i = history.lastIndex
            while (i >= 0 && history[i].dbMessageId.isNullOrEmpty()) i -= 1
            i
        }
        if (anchorIdx < 0) {
            appendSystemInfo("Cannot compact: no persisted messages yet.", "compact")
            return
        }

        // Slice to compact = (prev marker's anchor + 1) … anchorIdx inclusive.
        // For v2 prev markers, lastCompactedMessageId IS the prev anchor —
        // start at prevIdx + 1. For v1 prev markers, firstKeptMessageId points
        // at "first kept" — start AT prevIdx (it was exclusive on right edge).
        val prev = _cachedLatestMarker
        val effectiveStartIdx: Int = if (prev == null) {
            0
        } else {
            val prevAnchorOrFirstKept: String? = if (prev.version >= 2) {
                prev.lastCompactedMessageId?.takeIf { it.isNotEmpty() }
            } else {
                prev.firstKeptMessageId?.takeIf { it.isNotEmpty() }
                    ?: prev.boundaryMessageId?.takeIf { it.isNotEmpty() }
            }
            val prevIdx = prevAnchorOrFirstKept?.let { id ->
                history.indexOfFirst { it.dbMessageId == id }
            } ?: -1
            if (prevIdx < 0) 0   // prev anchor not in current history — restart from top
            else if (prev.version >= 2) prevIdx + 1
            else prevIdx
        }
        if (effectiveStartIdx > anchorIdx) {
            appendSystemInfo("Already compacted up to this point.", "compact")
            return
        }
        val toCompact = history.subList(effectiveStartIdx, anchorIdx + 1)
        if (toCompact.isEmpty()) {
            appendSystemInfo("Nothing to compact.", "compact")
            return
        }
        // Past every precondition — from here the launch below owns the
        // onFinished callback.
        markStarted()
        _isCompacting.value = true
        // [T-android-compact-runaway] Size the wall-clock budget off the actual
        // transcript, so a long first compaction is not cut off by a limit
        // tuned for a short one. Measured on the same truncated transcript the
        // request will carry, not the raw history.
        val transcriptChars = buildConversationTextForSummary(toCompact).length
        // nanoMuse: the idle clock lives in CompactSummary.collect; total covers all splits.
        val timeoutMs = COMPACT_MAX_TOTAL_MS
        compactCallsIssued.set(0)
        _compactProgress.value = CompactProgress(
            startedAtMs = System.currentTimeMillis(),
            depth = 0,
            callsIssued = 0,
            callBudget = MAX_COMPACT_LLM_CALLS,
            timeoutSeconds = (timeoutMs / 1000L).toInt(),
        )
        AppLogger.info(
            TAG,
            "[Compact] starting: ${toCompact.size} entries, ${transcriptChars} transcript chars, " +
                "timeout=${timeoutMs / 1000}s, callBudget=$MAX_COMPACT_LLM_CALLS",
        )
        compactJob = viewModelScope.launch(Dispatchers.IO) {
            // [T-android-compact-queued-drain] Only a SUCCESSFUL compact kicks
            // the queued-prompt drain below; failure/cancel/empty-summary paths
            // keep today's behavior (queued bubbles stay pending + cancellable).
            var compactSucceeded = false
            // Distinguishes "we gave up on time" from other failures so the
            // user-facing message can say so and invite a retry.
            var timedOut = false
            try {
                val existing = _compactSummary.value
                // Mirrors iOS `generateCompactSummaryWithSplitting` — when the
                // joined transcript exceeds the model's context window, halve
                // the message list and summarize each half independently, then
                // merge. depth cap=3 prevents pathological recursion.
                //
                // [T-android-compact-runaway] withTimeout bounds the WHOLE run,
                // including every split segment. Without it the only ceiling was
                // the provider's 10-minute readTimeout multiplied by however
                // many sequential segments the split produced.
                // nanoMuse: only our own deadline returns null; provider/parent timeouts
                // retain their cause instead of being reported as a 900-second timeout.
                val summary = (withTimeoutOrNull(timeoutMs) {
                    generateCompactSummaryWithSplitting(
                        messages = toCompact,
                        previousSummary = existing,
                        depth = 0,
                        summaryProvider = provider,
                        // nanoMuse: revalidate the cost guard before every implicit leaf call.
                        automaticCostGuarded = allowDuringProcessing,
                        // nanoMuse: Continue reminders carry no new task and cannot replace
                        // the actual latest user request when constructing a checkpoint.
                        activeTask = if (allowDuringProcessing) history.lastOrNull(ContextTurns::isUserRequest)
                            ?.let { CompactSummary.activeTaskReference(it) } else null,
                    )
                } ?: throw io.github.nanomuse.chat.CompactSummaryDeadlineException()).trim()
                if (summary.isEmpty()) {
                    withContext(Dispatchers.Main) {
                        appendSystemInfo("Compaction produced no output — try again later.", "compact")
                    }
                    return@launch
                }

                val sid = realSessionId.ifEmpty { sessionId }
                // v2 marker: lastCompactedMessageId IS the anchor — single
                // source of truth. The anchor we resolved above is guaranteed
                // to have a persisted dbMessageId. Legacy fields (firstKept /
                // boundary / sortOrder) stay null/MAX so a downgraded reader
                // sees "everything compacted, nothing kept" as a graceful
                // fallback rather than a stale boundary.
                // Re-resolve anchor: now that we're inside an IO coroutine
                // we can read the messages DB to verify the dbMessageId is
                // actually persisted, not just set on the in-memory
                // LLMMessage. iOS does this belt-and-suspenders check
                // (AIChatViewModel+Compaction.swift:644-657). Walk back from
                // the original anchorIdx until we find an entry whose id is
                // both non-empty AND present in rawDbIds.
                // nanoMuse: verify the checkpoint anchor against durable messages. A failed
                // read aborts this summary instead of committing an unverified replacement.
                val rawDbIds = chatRepository.dao.loadMessages(sid).map { it.id }.toSet()
                var verifiedAnchorIdx = anchorIdx
                while (verifiedAnchorIdx >= 0) {
                    val id = history[verifiedAnchorIdx].dbMessageId
                    if (!id.isNullOrEmpty() && id in rawDbIds) break
                    verifiedAnchorIdx -= 1
                }
                if (verifiedAnchorIdx < 0) {
                    Log.w(TAG, "[Compact] No agentHistory entry has a DB-persisted dbMessageId; aborting")
                    withContext(Dispatchers.Main) {
                        appendSystemInfo("Compact failed: could not anchor to a persisted message.", "compact")
                    }
                    return@launch
                }
                if (verifiedAnchorIdx != anchorIdx) {
                    AppLogger.warning(
                        TAG,
                        "[Compact] anchor walked back from idx=$anchorIdx to idx=$verifiedAnchorIdx " +
                            "(closest with id in rawDbIds). Unsynced tail entries will fall on the active side of the divider.",
                    )
                }
                val lastCompactedDbId = history[verifiedAnchorIdx].dbMessageId
                    ?: run {
                        Log.w(TAG, "[Compact] verified anchor at idx=$verifiedAnchorIdx lost dbMessageId; aborting")
                        withContext(Dispatchers.Main) {
                            appendSystemInfo("Compact failed: anchor message id unavailable.", "compact")
                        }
                        return@launch
                    }
                val marker = CompactMarkerEntity(
                    id = java.util.UUID.randomUUID().toString(),
                    sessionId = sid,
                    summary = summary,
                    firstKeptSortOrder = Int.MAX_VALUE,   // legacy field; v2 ignores
                    compactedCount = toCompact.size,
                    createdAt = System.currentTimeMillis(),
                    uiBoundarySortOrder = null,
                    boundaryMessageId = null,
                    firstKeptMessageId = null,
                    lastCompactedMessageId = lastCompactedDbId,
                    version = 2,
                )
                // nanoMuse: install only a complete, smaller checkpoint, and only after its
                // marker is durable. Failed writes must leave the previous history usable.
                val beforeSize = ContextEstimate.request(effectiveAgentHistory())
                val candidate = dropOrphanedToolParts(effectiveAgentHistoryUncounted(summary, marker))
                val afterSize = ContextEstimate.request(candidate)
                if (afterSize >= beforeSize) {
                    AppLogger.info(TAG, "[Compact] checkpoint rejected: before=$beforeSize after=$afterSize")
                    withContext(Dispatchers.Main) {
                        appendSystemInfo(context.getString(R.string.nm_context_compact_no_gain), "compact")
                    }
                    return@launch
                }
                chatRepository.dao.insertCompactMarker(marker)
                _compactSummary.value = summary
                // Keep the marker in memory so effectiveAgentHistory() can
                // resolve the boundary on the very next outgoing turn.
                // Mirrors iOS `cachedLatestMarker = marker`.
                _cachedLatestMarker = marker
                withContext(Dispatchers.Main) {
                    // Gray out everything in the compacted range; the kept
                    // tail (last N user turns + tool/assistant follow-ups)
                    // stays full opacity. Determined by walking _messages
                    // until we pass the row whose id == lastCompactedDbId.
                    //
                    // Also drop any prior compact-divider system rows — a
                    // session shows at most one divider (the latest marker).
                    // Those old dividers are stored as system messages with
                    // a "compact" iconKind in toolBlocks[0].toolName.
                    val cutoffId: String = lastCompactedDbId
                    var passedCutoff = false   // anchor is guaranteed non-null in v2
                    val cleaned = _messages.value
                        .filterNot { msg ->
                            // Drop prior compact-divider rows; appendSystemInfo
                            // below will re-add the new one.
                            msg.role == "system" &&
                                msg.toolBlocks.firstOrNull()?.toolName == "compact"
                        }
                        .map { msg ->
                            if (msg.role == "system") msg
                            else if (passedCutoff) msg
                            else {
                                val grayed = if (msg.isCompactedHistory) msg
                                    else msg.copy(isCompactedHistory = true)
                                if (msg.id == cutoffId) passedCutoff = true
                                grayed
                            }
                        }
                    // T84: count UI bubbles in this pass's compacted range.
                    // Filters: role != system (dividers/notices don't count).
                    // Range: everything up to and including the cutoff row,
                    // since the kept-tail starts immediately after.
                    // Falls back to "all non-system" when cutoffId is null
                    // (compact-everything path), matching iOS dividerInsertIdx
                    // == messages.count behavior.
                    //
                    // We deliberately do NOT exclude `isCompactedHistory` rows.
                    // Back-to-back compacts (or compact after restoring a prior
                    // marker on session reload) leave the in-range rows already
                    // grayed; excluding them produced "0 messages compacted"
                    // even though `toCompact.size` was nonzero. The divider's
                    // count should reflect the size of THIS pass's range, not
                    // the delta of newly-grayed rows.
                    val cutoffIdx = cleaned.indexOfLast { it.id == cutoffId }
                    val compactedUICount = if (cutoffIdx < 0) {
                        cleaned.count { it.role != "system" }
                    } else {
                        cleaned.take(cutoffIdx + 1).count { it.role != "system" }
                    }
                    _messages.value = cleaned
                    AppLogger.info(TAG, "[Compact] divider: $compactedUICount UI bubbles compacted (history entries: ${toCompact.size})")
                    appendSystemInfo(
                        text = "$compactedUICount messages compacted",
                        iconKind = "compact",
                        payload = summary,
                    )
                }
                compactSucceeded = true
            } catch (_: AutomaticCompactionCostBlocked) {
                // nanoMuse: do not split or retry when the person restored the cost guard.
                withContext(Dispatchers.Main) {
                    appendSystemInfo(context.getString(R.string.nm_auto_reason_unverified_cost), "compact")
                }
            } catch (_: ai.tama.pricing.ModelCostGuard.Blocked) {
                // nanoMuse: manual summaries are separate model calls too.
                withContext(Dispatchers.Main) {
                    appendSystemInfo(context.getString(R.string.nm_model_cost_blocked), "compact")
                }
            } catch (e: CompactSummaryIdleTimeoutException) {
                // nanoMuse: distinguish a silent stream from the absolute run deadline.
                timedOut = true
                withContext(Dispatchers.Main) {
                    appendSystemInfo(
                        context.getString(R.string.nm_context_compact_idle_timeout,
                            (e.timeoutMs / 1000L).toInt(), compactCallsIssued.get()),
                        "compact",
                    )
                }
            } catch (e: io.github.nanomuse.chat.CompactSummaryDeadlineException) {
                // [T-android-compact-runaway] MUST precede the CancellationException
                // arm — TimeoutCancellationException extends it, so the generic
                // re-throw would otherwise swallow our own timeout and surface it
                // as a silent cancel with no message.
                timedOut = true
                val elapsed = (timeoutMs / 1000L).toInt()
                val calls = compactCallsIssued.get()
                Log.w(TAG, "[Compact] timed out after ${elapsed}s ($calls model call(s) issued)")
                withContext(Dispatchers.Main) {
                    appendSystemInfo(
                        // nanoMuse: report timeout separately from capacity exhaustion (#719).
                        text = context.getString(R.string.nm_context_compact_timeout, elapsed, calls),
                        iconKind = "compact",
                    )
                }
            } catch (e: CompactSummaryOutputException) {
                // nanoMuse: failed summaries leave the previous checkpoint intact.
                withContext(Dispatchers.Main) {
                    appendSystemInfo(context.getString(R.string.nm_context_compact_incomplete), "compact")
                }
            } catch (e: TimeoutCancellationException) {
                // nanoMuse: a provider-local deadline is not our 900s deadline; parent
                // cancellation still propagates without a misleading completion notice.
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                withContext(Dispatchers.Main) {
                    appendSystemInfo(context.getString(R.string.nm_context_compact_incomplete), "compact")
                }
            } catch (e: CancellationException) {
                // User-initiated (cancelCompact) or scope teardown. Tell the
                // user only if they are still around to read it; the `finally`
                // below releases the lock either way.
                if (compactJob?.isCancelled == true) {
                    runCatching {
                        withContext(NonCancellable + Dispatchers.Main) {
                            appendSystemInfo("Compaction cancelled.", "compact")
                        }
                    }
                }
                throw e
            } catch (e: Exception) {
                // nanoMuse: a provider exception can echo chat text or credentials.
                val parallel = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"
                if (parallel) Log.w(TAG, "Compaction failed") else Log.w(TAG, "Compact failed", e)
                withContext(Dispatchers.Main) {
                    appendSystemInfo(
                        text = if (parallel) context.getString(R.string.nm_error_private_generic)
                            else "Compaction failed: ${e.message ?: e.javaClass.simpleName}",
                        iconKind = "compact",
                    )
                }
            } finally {
                _isCompacting.value = false
                _compactProgress.value = null
                AppLogger.info(
                    TAG,
                    "[Compact] finished: success=$compactSucceeded timedOut=$timedOut " +
                        "calls=${compactCallsIssued.get()}",
                )
                // [T-android-auto-compact-inloop] Signal the awaiting in-loop
                // caller. In `finally` so a thrown/cancelled compaction can
                // never strand the agent loop waiting on a callback.
                onFinished?.invoke(compactSucceeded)
            }
            // [T-android-compact-queued-drain] A successful compact must let
            // any queued prompts proceed — previously nothing re-triggered the
            // drain after compact (loop-end / cancel / tool-boundary are the
            // only drain triggers), so a prompt sitting in the queue when a
            // compact ran stayed in the dashed "queued" state forever. Reuse
            // resumeQueueAfterCancel: it re-checks queue-non-empty + not-
            // streaming + not-compacting after its grace delay (so an ✕ tap at
            // the compact-finish instant is a clean no-op), refreshes OAuth,
            // and drains through the normal stream-slot machinery — no new
            // reentrancy path. Runs after `finally` so isCompacting is already
            // false. Mirrors the iOS fix for the same report.
            if (compactSucceeded && _promptQueue.value.isNotEmpty()) {
                AppLogger.info(TAG, "[Compact] success with ${_promptQueue.value.size} queued prompt(s) — kicking drain")
                resumeQueueAfterCancel()
            }
        }
    }

    /**
     * Revert the most recent compact on this session.
     *
     * Drops the latest CompactMarker (its summary is discarded), refreshes
     * [_cachedLatestMarker] / [_compactSummary] to whatever's left (or
     * null), and rebuilds the message list so the UI reflects the new (or
     * absent) divider. Effect by design:
     *   - If a previous (older) marker exists, divider snaps back to that
     *     marker's anchor; effectiveAgentHistory replays that summary.
     *   - If no previous marker exists, divider disappears, full history
     *     flows to the model again.
     *
     * Mirrors iOS `revertCompact()`. Refuses to run mid-stream.
     */
    fun revertCompact() {
        if (_isStreaming.value) {
            appendSystemInfo("Cannot revert compact while a response is in progress.", "compact")
            return
        }
        if (_isCompacting.value) {
            appendSystemInfo("Cannot revert compact while compaction is in progress.", "compact")
            return
        }
        val current = _cachedLatestMarker ?: run {
            appendSystemInfo("Nothing to revert — no compact marker on this session.", "compact")
            return
        }
        val sid = realSessionId.ifEmpty { sessionId }
        if (sid.isEmpty()) return

        viewModelScope.launch(Dispatchers.IO) {
            AppLogger.info(TAG, "[Compact] ━━━ REVERT ━━━ session=${sid.take(8)} markerId=${current.id.take(8)} v=${current.version}")
            val removed = runCatching { chatRepository.dao.deleteCompactMarker(current.id) }.getOrNull() ?: 0
            if (removed <= 0) {
                Log.w(TAG, "[Compact] revert: deleteCompactMarker returned 0 rows for id=${current.id.take(8)}")
                withContext(Dispatchers.Main) {
                    appendSystemInfo("Revert failed: marker not found in DB.", "compact")
                }
                return@launch
            }

            // Refresh cache to next-most-recent marker (or null).
            val next = chatRepository.dao.latestCompactMarker(sid)
            _cachedLatestMarker = next
            _compactSummary.value = next?.summary

            // Rebuild UI from DB so the previous marker's divider re-emerges
            // (or all dividers vanish if there are no remaining markers).
            // Drop any stale compact-divider system rows first; the reload
            // path will re-insert one only if the new latest marker calls
            // for it.
            withContext(Dispatchers.Main) {
                _messages.value = _messages.value.filterNot { msg ->
                    msg.role == "system" &&
                        msg.toolBlocks.firstOrNull()?.toolName == "compact"
                }
            }

            // Reload session messages — the existing path runs Phase 2.5
            // graying via applyCompactMarkerGraying() with the new cached
            // marker, so divider position falls back to the previous one
            // (or disappears entirely). loadSession() launches its own
            // viewModelScope job, so call from the Main thread.
            withContext(Dispatchers.Main) {
                reloadSessionFromDb()
            }

            if (next != null) {
                AppLogger.info(TAG, "[Compact] revert DONE: now showing previous marker id=${next.id.take(8)} v=${next.version}")
            } else {
                AppLogger.info(TAG, "[Compact] revert DONE: no remaining markers, full history active")
            }
        }
    }

    /**
     * Re-load the current session's UI message list from disk so any
     * cached-marker change (revert) gets re-applied through Phase-2.5-
     * style restore. Defers to the existing [loadSession] entry; that
     * function reads `_cachedLatestMarker` we just refreshed and routes
     * through [applyCompactMarkerGraying] to (re)position the divider.
     */
    private fun reloadSessionFromDb() {
        if (realSessionId.isEmpty() && sessionId.isEmpty()) return
        loadSession()
    }

    /**
     * Produce the LLM-facing view of agentHistory. Mirrors iOS
     * `effectiveAgentHistory` (AIChatViewModel.swift:3843-3876):
     *
     *   1) No marker / no summary → full agentHistory (zero-copy).
     *   2) Marker has a `firstKeptMessageId` (compactBefore at boundary) →
     *      `[summary] + agentHistory[boundaryIdx ...]`. The boundary message
     *      itself is the first kept entry.
     *   3) compactAll marker (`firstKeptMessageId = null`) → only summary +
     *      messages persisted AFTER the marker, located by
     *      `lastCompactedMessageId`. Messages inserted post-compact (the
     *      user's follow-up turn + the assistant's response) survive; the
     *      summary stands in for everything older.
     *   4) Marker present but no boundary resolvable in current history (e.g.
     *      the boundary message was deleted) → fall through to full history,
     *      same safety net iOS uses.
     *
     * Critically, we do NOT include `agentHistory[< boundaryIdx]` for case
     * (2/3) — that's how the model context stays clean after compact.
     * Earlier behaviour was [summary] + entire agentHistory, which both
     * over-stuffed the context AND duplicated tool_use/tool_result pairs the
     * marker had already replaced; that's what made follow-up turns appear
     * to lose continuity (the model got confused by the dual representation).
     */
    /**
     * Apply the request-level image-byte budget to a fully-resolved
     * message list before handing it to a provider. Images that don't
     * fit under [ImageBudget.MAX_REQUEST_BYTES] (oldest first) are
     * replaced in-place with a text placeholder that, when the original
     * bytes were offloaded to disk, points the model back to the linux
     * path so it can re-fetch via `read_image` if needed. Images that
     * never had a linuxPath are spilled to
     * `attachments/spillover/<sha1>.<ext>` lazily so the placeholder
     * still carries an addressable reference.
     *
     * Returns the budgeted message list. When nothing was elided this
     * is the same instance as [messages].
     *
     * Emits a one-shot [requestBudgetEvent] for the UI Snackbar so the
     * user knows older images were compacted into placeholders.
     */
    // nanoMuse: estimates use a preview with no spillover writes or user notifications (#719).
    private fun applyRequestImageBudget(
        messages: List<LLMMessage>,
        preview: Boolean = false,
    ): List<LLMMessage> {
        // Collect every image in chronological order so the planner can
        // walk in reverse and protect the most recent images.
        // nanoMuse: `screenshot` marks a tool-result image (a screen the agent took), which the
        // count rule below applies to; the person's own pictures are never counted (C9).
        data class ImageRef(val msgIdx: Int, val partIdx: Int, val image: ImageBudget.BudgetImage, val screenshot: Boolean = false)
        val images = mutableListOf<ImageRef>()
        messages.forEachIndexed { mi, msg ->
            msg.contentParts.forEachIndexed { pi, part ->
                when (part) {
                    is AgentContentPart.ImageData -> {
                        images.add(
                            ImageRef(
                                mi, pi,
                                ImageBudget.BudgetImage(part.data, part.linuxPath, part.mimeType),
                            )
                        )
                    }
                    is AgentContentPart.ToolResult -> {
                        val img = part.imageData
                        if (img != null) {
                            images.add(
                                ImageRef(
                                    mi, pi,
                                    ImageBudget.BudgetImage(
                                        img,
                                        part.imageLinuxPath,
                                        part.imageMimeType ?: "image/jpeg",
                                    ),
                                    screenshot = true, // nanoMuse
                                )
                            )
                        }
                    }
                    else -> Unit
                }
            }
        }
        if (images.isEmpty()) return messages

        // nanoMuse: the four newest screenshots only, whatever the bytes — the relay caps a request at 6 MiB (C9)
        val plan = io.github.nanomuse.chat.ScreenshotBudget.apply(
            ImageBudget.planRequestBudget(images.map { it.image }),
            images.map { it.image },
            images.map { it.screenshot },
        )
        if (!plan.mutated) return messages

        // For dropped images without a linuxPath, lazily spill to disk so
        // the placeholder still gives the model an addressable reference.
        val attachmentsRoot = activeSessionId?.let { sid ->
            java.io.File(context.filesDir, "minis-sessions/$sid/attachments")
        }
        val resolvedPaths = HashMap<ImageBudget.ImagePartId, String?>()
        for (ref in images) {
            val id = ImageBudget.ImagePartId.of(ref.image.data)
            if (id !in plan.droppedIds) continue
            val existing = ref.image.linuxPath
            if (existing != null) {
                resolvedPaths[id] = existing
            } else if (attachmentsRoot != null && !preview) { // nanoMuse: measuring must not write images (#719).
                resolvedPaths[id] = ImageBudget.ensureSpillover(
                    attachmentsRoot, ref.image.data, ref.image.mimeType,
                )
            } else {
                resolvedPaths[id] = null
            }
        }

        // Build a new message list with dropped image parts replaced by
        // text placeholders. Same-message multiple drops collapse cleanly
        // because we never touch parts whose ids weren't in droppedIds.
        val byMsg = images.groupBy { it.msgIdx }
        val mutated = messages.toMutableList()
        for ((mi, refs) in byMsg) {
            val msg = mutated[mi]
            val newParts = msg.contentParts.toMutableList()
            for (ref in refs) {
                val id = ImageBudget.ImagePartId.of(ref.image.data)
                if (id !in plan.droppedIds) continue
                val path = resolvedPaths[id]
                val placeholder = AgentContentPart.Text(ImageBudget.elidedImagePlaceholder(path))
                val originalPart = newParts[ref.partIdx]
                newParts[ref.partIdx] = when (originalPart) {
                    is AgentContentPart.ImageData -> placeholder
                    is AgentContentPart.ToolResult -> originalPart.copy(
                        // Strip the bytes but keep the structural ToolResult
                        // role; append the elision marker into content so
                        // the model sees it next to the rest of the tool
                        // output. linux path remains in the part for any
                        // subsequent diagnostic round-trip.
                        imageData = null,
                        imageMimeType = null,
                        content = originalPart.content +
                            (if (originalPart.content.isEmpty()) "" else "\n") +
                            ImageBudget.elidedImagePlaceholder(path),
                    )
                    else -> originalPart
                }
            }
            mutated[mi] = msg.copy(contentParts = newParts)
        }

        if (!preview) { // nanoMuse: a size check is not a new image-budget event (#719).
            _requestBudgetEvent.tryEmit(plan)
            AppLogger.info(
                TAG,
                "applyRequestImageBudget: dropped=${plan.droppedCount}/${plan.totalCount} keptBytes=${plan.keptBytes}B elidedBytes=${plan.elidedBytes}B",
            )
        }
        return mutated
    }

    /**
     * [T-android-compact-orphan-toolcall] The outgoing history, with tool
     * call/result pairing repaired. Every request goes through here — see
     * [dropOrphanedToolParts] for why the sweep exists and what it can and
     * cannot fix.
     */
    private fun effectiveAgentHistory(): List<LLMMessage> =
        dropOrphanedToolParts(effectiveAgentHistoryUncounted())

    // nanoMuse: explicit candidates let compaction validate a replacement before committing it.
    private fun effectiveAgentHistoryUncounted(
        summary: String? = _compactSummary.value,
        marker: CompactMarkerEntity? = _cachedLatestMarker,
    ): List<LLMMessage> {
        // No compact in play → return full history untouched.
        if (summary.isNullOrBlank() || marker == null) return agentHistory.toList()

        val summaryWrappedText = "<context-summary>\n" +
            "The following is a summary of the earlier conversation that was compacted to save context space.\n" +
            // nanoMuse: the checkpoint can carry current work across an in-loop compaction.
            "Completed work is background. Resume only the explicitly active task if it still agrees with the latest user request. New user instructions take precedence; never revive completed, cancelled or superseded work. Avoid repeating tools whose results are already available.\n\n" +
            summary +
            "\n</context-summary>"

        // ─── v2 markers (id-only anchor model) ─────────────────────────
        //
        // anchor = lastCompactedMessageId. What we send to the model:
        //   1. budgeted recent user-text turns BEFORE
        //      anchor (inclusive of anchor) — recent verbatim warm-up
        //   2. the summary, INLINED as a `<context-summary>` text part
        //      prepended to the first user message AFTER anchor (preserves
        //      strict role alternation — no synthetic standalone user turn)
        //   3. all messages strictly after anchor (the kept-tail "active"
        //      region — typically empty right after compact, populated as
        //      the user sends new prompts)
        //
        // If anchor unresolvable, degrade to full history (over-inform
        // beats summary-only; the M-Team session bug taught us that a lone
        // summary message paired with hot tools makes the model loop).
        if (marker.version >= 2) {
            val anchorId = marker.lastCompactedMessageId?.takeIf { it.isNotEmpty() }
            val anchorIdx = anchorId?.let { id ->
                agentHistory.indexOfLast { it.dbMessageId == id }
            } ?: -1
            if (anchorIdx < 0) {
                Log.w(TAG, "[Compact] effectiveAgentHistory v2: anchorId=${anchorId?.take(8) ?: "nil"} not in agentHistory(size=${agentHistory.size}) — degrading to full history (no summary)")
                return agentHistory.toList()
            }

            // nanoMuse: budget whole optional replay turns after charging the checkpoint,
            // fixed instructions and all post-anchor messages. No 100-message cutoff or
            // silent removal of >1k tool results from the active task.
            val postAnchor = agentHistory.drop(anchorIdx + 1)
            // nanoMuse: an internal Continue reminder does not make the real request optional.
            val hasNewUser = postAnchor.any(ContextTurns::isUserRequest)
            val plan = nmHistoryBudget ?: ContextBudget.forModel(
                effectiveContextWindowTokens() ?: 128_000,
                currentProvider?.let { it.effectiveMaxOutputTokens(it.model) } ?: 16_384,
            )
            val reserved = nmHistoryCalibration.estimate(ContextEstimate.request(
                postAnchor + LLMMessage(LLMMessage.Role.USER, summaryWrappedText),
                imageTokens = BPETokenizer::countImageTokens,
            ))
            val replayBudget = plan.replayBudget(reserved)
            val wholeTurns = CompactHistory.retainRecentTurns(
                agentHistory.subList(0, anchorIdx + 1),
                maxTokens = replayBudget,
                keepNewestTurn = !hasNewUser,
                // nanoMuse: a manual anchor can separate a call from its uncovered result.
                requiredToolIds = CompactHistory.externalToolResultIds(postAnchor),
            ) { messages ->
                nmHistoryCalibration.estimate(ContextEstimate.request(
                    messages, imageTokens = BPETokenizer::countImageTokens,
                ))
            }
            // nanoMuse: the checkpoint covers the old steps of a very long single task.
            // Replaying its entire tool chain would undo the space the summary recovered.
            val recent = CheckpointReplay.retainCovered(wholeTurns, replayBudget) { messages ->
                nmHistoryCalibration.estimate(ContextEstimate.request(
                    messages, imageTokens = BPETokenizer::countImageTokens,
                ))
            }
            val result = recent.toMutableList()

            val firstUserOffset = postAnchor.indexOfFirst(ContextTurns::isUserRequest)
            if (firstUserOffset >= 0) {
                if (firstUserOffset > 0) {
                    result.addAll(postAnchor.subList(0, firstUserOffset))
                }
                val target = postAnchor[firstUserOffset]
                // nanoMuse: providers read structured parts when present, so inject there too (#719).
                val injected = CompactHistory.prependSummary(target, summaryWrappedText)
                result.add(injected)
                if (firstUserOffset + 1 < postAnchor.size) {
                    result.addAll(postAnchor.subList(firstUserOffset + 1, postAnchor.size))
                }
            } else {
                // Rare: no user message after anchor. Append everything
                // post-anchor (typically empty) then a standalone summary
                // user turn. Safe — no later user follows it to break
                // alternation.
                result.addAll(postAnchor)
                result.add(LLMMessage(role = LLMMessage.Role.USER, content = summaryWrappedText))
            }
            return result
        }

        // ─── v1 (legacy) markers ──────────────────────────────────────
        //
        // Original behavior preserved unchanged so old markers keep
        // rendering / sending data the same way they always did.
        val summaryHead = LLMMessage(role = LLMMessage.Role.USER, content = summaryWrappedText)
        val firstKeptId = (marker.firstKeptMessageId?.takeIf { it.isNotEmpty() })
            ?: (marker.boundaryMessageId?.takeIf { it.isNotEmpty() })

        if (firstKeptId != null) {
            val keepStart = agentHistory.indexOfFirst { it.dbMessageId == firstKeptId }
            if (keepStart >= 0) {
                return buildList(agentHistory.size - keepStart + 1) {
                    add(summaryHead)
                    addAll(agentHistory.subList(keepStart, agentHistory.size))
                }
            }
            // Fall through to safety net.
        } else {
            val lcmId = marker.lastCompactedMessageId?.takeIf { it.isNotEmpty() }
            val lcmIdx = lcmId?.let { id ->
                agentHistory.indexOfLast { it.dbMessageId == id }
            } ?: -1
            val postCompactStart = lcmIdx + 1
            return buildList(agentHistory.size - postCompactStart + 1) {
                add(summaryHead)
                if (postCompactStart < agentHistory.size) {
                    addAll(agentHistory.subList(postCompactStart, agentHistory.size))
                }
            }
        }

        Log.w(TAG, "[Compact] effectiveAgentHistory: marker ${marker.id.take(8)} unresolvable in agentHistory (size=${agentHistory.size}); returning full history")
        return agentHistory.toList()
    }

    /**
     * [T-android-compact-orphan-toolcall] Last line of defence before a history
     * slice becomes a provider request: every ToolResult (function_call_output)
     * must have a matching ToolUse (function_call) in the same slice, and vice
     * versa.
     *
     * An unmatched pair is a hard 400 on OpenAI-compatible APIs —
     *     No tool call found for function call output with call_id …
     * — and because the slice is recomputed deterministically, it repeats on
     * every retry AND every fallback model, wedging the conversation until the
     * user clears the session. Port of iOS `dropOrphanedToolParts`
     * (AIChatViewModel+Persistence.swift, c7f6a299e).
     *
     * Any orphan reaching here is an upstream bug (the walk-back boundary is
     * supposed to preserve pairing), so this logs loudly rather than silently
     * papering over it:
     *   - orphaned result → drop it; its call is gone from the slice and
     *     nothing can reconstruct it.
     *   - orphaned call → synthesise an error result rather than deleting the
     *     call, because deleting would silently discard the assistant's own
     *     reasoning. The placeholder keeps the turn intact and tells the model
     *     that round failed.
     * Messages emptied by the drop are removed — a parts-less message is itself
     * invalid on several providers.
     */
    private fun dropOrphanedToolParts(history: List<LLMMessage>): List<LLMMessage> {
        val toolUseIds = HashSet<String>()
        val toolResultIds = HashSet<String>()
        for (msg in history) {
            for (part in msg.contentParts) {
                when (part) {
                    is AgentContentPart.ToolUse -> toolUseIds.add(part.id)
                    is AgentContentPart.ToolResult -> toolResultIds.add(part.id)
                    else -> {}
                }
            }
        }
        val orphanedResults = toolResultIds - toolUseIds
        val orphanedUses = HashSet(toolUseIds - toolResultIds)

        // [T-android-compact-orphan-toolcall] IN-FLIGHT EXEMPTION (iOS
        // 5d346dc2e). The tool_uses in the FINAL assistant message are not
        // orphans while the loop sits between "model asked for tools" and
        // "results appended" — agentHistory legitimately looks unpaired for
        // that whole window (the assistant turn is appended at ~7500 and its
        // tool results only at ~7517). Any snapshot taken inside that gap would
        // otherwise carry fabricated "interrupted" results for tools that were
        // about to run normally, telling the model its tools had failed.
        // Trailing unanswered calls need no repair anyway: a request ending on
        // an assistant tool_use is exactly what the API expects mid-round.
        val last = history.lastOrNull()
        if (last != null && last.role == LLMMessage.Role.ASSISTANT) {
            for (part in last.contentParts) {
                if (part is AgentContentPart.ToolUse) orphanedUses.remove(part.id)
            }
        }

        if (orphanedResults.isEmpty() && orphanedUses.isEmpty()) return history

        AppLogger.warning(
            TAG,
            "[CompactDiag] orphan tool parts in OUTGOING history — repairing. " +
                "orphanedOutputs=${orphanedResults.size} [${orphanedResults.sorted().take(3).joinToString(",")}] " +
                "orphanedCalls=${orphanedUses.size} [${orphanedUses.sorted().take(3).joinToString(",")}] " +
                "historyCount=${history.size}",
        )

        val cleaned = ArrayList<LLMMessage>(history.size)
        for (msg in history) {
            val kept = msg.contentParts.filter { part ->
                if (part is AgentContentPart.ToolResult) !orphanedResults.contains(part.id) else true
            }
            // Only drop the message when it HAD parts and lost them all. A
            // plain text message legitimately carries no contentParts and must
            // survive untouched.
            if (kept.isEmpty() && msg.contentParts.isNotEmpty()) continue
            cleaned.add(if (kept.size == msg.contentParts.size) msg else msg.copy(contentParts = kept))

            // Follow an assistant turn holding orphaned calls with the
            // placeholder results it never got, so the pair is complete.
            if (msg.role != LLMMessage.Role.ASSISTANT) continue
            val unanswered = kept.filterIsInstance<AgentContentPart.ToolUse>()
                .filter { orphanedUses.contains(it.id) }
            if (unanswered.isNotEmpty()) {
                cleaned.add(
                    LLMMessage(
                        role = LLMMessage.Role.USER,
                        content = "",
                        contentParts = unanswered.map {
                            AgentContentPart.ToolResult(
                                id = it.id,
                                name = it.name,
                                content = "Tool execution was interrupted by an unexpected error.",
                                isError = true,
                            )
                        },
                    ),
                )
            }
        }
        return cleaned
    }

    /** Latest in-memory compact marker, used by [effectiveAgentHistory] to
     * resolve boundaries the same way iOS `cachedLatestMarker` does. Refreshed
     * on every compactAll write and on session reload. */
    @Volatile
    private var _cachedLatestMarker: com.openminis.app.data.db.CompactMarkerEntity? = null

    /**
     * Result of a bounded walk-back. `priorIdx` is the agentHistory index
     * the caller should use as the start of preAnchor; `null` means even
     * the first user turn including anchor would exceed `maxMessages`, so
     * preAnchor should be empty.
     *
     * Mirrors iOS `WalkBackResult` in AIChatViewModel.swift (8b76cd74).
     */
    private data class WalkBackResult(
        val priorIdx: Int?,
        val userTextTurnsFound: Int,
        val messageCount: Int,
        /** "userTextTargetMet" | "messageCapWouldExceed" | "reachedStart" | "invalidAnchor" */
        val stopReason: String,
    )

    /**
     * Walk back from `anchorIdx` toward 0, deciding ONLY at user-message
     * boundaries whether to include the next round. Stops when:
     * - we've collected `maxUserTextTurns` user-text turns (success), OR
     * - including the next user round would push total messages over
     *   `maxMessages` (cap reason — don't split a user/assistant/tool round
     *   in the middle, otherwise a tool_use would be orphaned without its
     *   tool_result), OR
     * - we hit index 0 (start of history).
     *
     * Port of iOS `walkBackUserTurnsBounded` (AIChatViewModel.swift, 8b76cd74).
     */
    private fun walkBackUserTurnsBounded(
        anchorIdx: Int,
        maxUserTextTurns: Int,
        maxMessages: Int,
    ): WalkBackResult {
        if (anchorIdx < 0 || anchorIdx >= agentHistory.size) {
            return WalkBackResult(null, 0, 0, "invalidAnchor")
        }
        var acceptedPriorIdx: Int? = null
        var acceptedUserTextTurns = 0
        var acceptedMessageCount = 0

        var i = anchorIdx
        while (i >= 0) {
            val msg = agentHistory[i]
            if (msg.role != LLMMessage.Role.USER) {
                i -= 1
                continue
            }
            // [T-android-compact-orphan-toolcall] A user message CARRYING a
            // tool result is the second half of a round, not the start of one.
            // This walk-back's whole premise is that `role == USER` marks a
            // round boundary — but tool results are themselves persisted as
            // USER messages (see the agentHistory.add at the end of the tool
            // dispatch loop), so stopping on one cuts between an assistant's
            // tool_use and its own tool_result. The call is then discarded with
            // pre-history while the result survives in preAnchor and goes out
            // alone, which every OpenAI-compatible provider answers with
            //     400 No tool call found for function call output with call_id …
            // and, since the slice is recomputed identically on every retry and
            // fallback, the session wedges permanently. Port of iOS c7f6a299e.
            if (msg.contentParts.any { it is AgentContentPart.ToolResult }) {
                i -= 1
                continue
            }
            val candidateMessageCount = anchorIdx - i + 1
            if (candidateMessageCount > maxMessages) {
                return WalkBackResult(
                    priorIdx = acceptedPriorIdx,
                    userTextTurnsFound = acceptedUserTextTurns,
                    messageCount = acceptedMessageCount,
                    stopReason = "messageCapWouldExceed",
                )
            }
            // Accept this user as the new tentative priorIdx.
            acceptedPriorIdx = i
            acceptedMessageCount = candidateMessageCount
            val hasText = msg.content.isNotBlank() ||
                msg.contentParts.any { it is AgentContentPart.Text && it.text.isNotBlank() }
            if (hasText) {
                acceptedUserTextTurns += 1
                if (acceptedUserTextTurns >= maxUserTextTurns) {
                    return WalkBackResult(
                        priorIdx = acceptedPriorIdx,
                        userTextTurnsFound = acceptedUserTextTurns,
                        messageCount = acceptedMessageCount,
                        stopReason = "userTextTargetMet",
                    )
                }
            }
            i -= 1
        }
        return WalkBackResult(
            priorIdx = acceptedPriorIdx,
            userTextTurnsFound = acceptedUserTextTurns,
            messageCount = acceptedMessageCount,
            stopReason = "reachedStart",
        )
    }

    /**
     * Format the agent history as a plain-text transcript for the
     * summarisation LLM. Keeps role prefixes and truncates long tool arg /
     * output bodies so we stay well under any context window. Mirrors iOS
     * `buildConversationTextForSummary`.
     */
    // nanoMuse: quote transcript records once, preserve user text, preview large tool bodies.
    private fun buildConversationTextForSummary(history: List<LLMMessage>): String =
        CompactSummary.transcript(history)

    /**
     * Summarize [messages], recursively halving when a whole-input attempt
     * fails. Mirrors iOS `generateCompactSummaryWithSplitting`.
     *
     * Depth cap = 3 (matches iOS) so a pathologically large conversation
     * still terminates instead of fanning out indefinitely. At each split we
     * halve by message count, summarize each half independently, then
     * concatenate the partial summaries oldest-first. The concatenation is a
     * plain string join, NOT a further LLM call — see the comment at the join
     * for why the extra round-trip was removed. Both platforms must keep this
     * the same, or the summary a session carries differs by device.
     */
    // nanoMuse: a policy refusal is not a provider-size error and must never split.
    private class AutomaticCompactionCostBlocked : Exception()

    private suspend fun generateCompactSummaryWithSplitting(
        messages: List<LLMMessage>,
        previousSummary: String? = null,
        depth: Int = 0,
        summaryProvider: LLMProvider,
        activeTask: String?,
        automaticCostGuarded: Boolean,
    ): String {
        // nanoMuse: keep the previous checkpoint and current task explicit at every split.
        val conversationText = CompactSummary.userMessage(
            buildConversationTextForSummary(messages), previousSummary, activeTask,
        )
        // [T-android-compact-runaway] Spend one unit of the run's call budget.
        // The depth cap bounds how DEEP the recursion goes; this bounds how
        // WIDE it gets in total, which is what actually determines wall-clock
        // time when each call is slow rather than failing fast.
        val spent = compactCallsIssued.incrementAndGet()
        if (spent > MAX_COMPACT_LLM_CALLS) {
            throw IllegalStateException(
                "compaction exceeded its budget of $MAX_COMPACT_LLM_CALLS model calls"
            )
        }
        // [T-android-compact-progress] Publish before the call so the UI shows
        // the segment that is actually running, not the one that just finished.
        _compactProgress.value = _compactProgress.value?.copy(
            depth = depth,
            callsIssued = spent,
        )
        return try {
            generateCompactSummary(conversationText, summaryProvider, activeTask != null, automaticCostGuarded)
        } catch (e: CancellationException) {
            // nanoMuse: preserve caller cancellation; otherwise unwrap a local flow refusal.
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            ai.tama.pricing.ModelCostGuard.blockedCause(e)?.let { throw it }
            throw e
        } catch (e: AutomaticCompactionCostBlocked) {
            throw e
        } catch (e: Exception) {
            // nanoMuse: do not split a locally blocked cost into more requests.
            ai.tama.pricing.ModelCostGuard.blockedCause(e)?.let { throw it }
            if (!isSegmentRetryableError(e) || messages.size < 2 || depth >= 3) {
                throw e
            }
            // Don't start a split we cannot afford to finish: a half that
            // immediately throws on budget would discard the sibling's work.
            if (compactCallsIssued.get() + 2 > MAX_COMPACT_LLM_CALLS) {
                AppLogger.info(
                    TAG,
                    "[Compact] not splitting at depth=$depth — " +
                        "${compactCallsIssued.get()}/$MAX_COMPACT_LLM_CALLS calls already spent",
                )
                throw e
            }
            val mid = messages.size / 2
            val firstHalf = messages.subList(0, mid).toList()
            val secondHalf = messages.subList(mid, messages.size).toList()
            AppLogger.info(
                TAG,
                "[Compact] Splitting ${messages.size} messages into ${firstHalf.size} + ${secondHalf.size} (depth=$depth)",
            )
            // nanoMuse: feed the first checkpoint into the second segment, preserving
            // previous summaries without duplicating them or spending an extra merge call.
            val summary1 = generateCompactSummaryWithSplitting(
                firstHalf, previousSummary, depth + 1, summaryProvider, activeTask, automaticCostGuarded,
            )
            generateCompactSummaryWithSplitting(
                secondHalf, summary1, depth + 1, summaryProvider, activeTask, automaticCostGuarded,
            )
        }
    }

    /**
     * Single-shot LLM call that turns [conversationText] into a structured
     * summary. Throws on provider error so the splitter above can detect
     * context-too-large failures and retry with halved input.
     */
    // nanoMuse: observe every chunk, including reasoning, instead of waiting for sendMessage.
    private suspend fun generateCompactSummary(
        userMessage: String,
        provider: LLMProvider,
        hasActiveTask: Boolean,
        automaticCostGuarded: Boolean,
    ): String {
        val prompt = CompactSummary.systemPrompt(hasActiveTask)
        val messages = listOf(LLMMessage(LLMMessage.Role.USER, userMessage))
        val window = effectiveContextWindowTokens(provider) ?: provider.model.contextWindowTokens
        val input = ContextEstimate.request(messages, prompt)
        // nanoMuse: reserve summary output before splitting, instead of starving its completion.
        val maxOut = io.github.nanomuse.chat.CompactSummaryBudget.outputTokens(
            input, window, provider.effectiveMaxOutputTokens(provider.model),
        )
        // nanoMuse: policy may change after preparing or between split summaries.
        if (automaticCostGuarded && !ai.tama.router.AutomaticCostGuard.permits(context))
            throw AutomaticCompactionCostBlocked()
        return CompactSummary.collect(provider.streamMessage(
            messages = messages,
            systemPrompt = prompt,
            maxTokens = maxOut,
            temperature = null,
            imageParts = emptyList(),
            tools = emptyList(),
            thinkingLevel = ThinkingLevel.OFF,
        ))
    }

    /**
     * Should a failed summary attempt be retried by splitting the input in half?
     *
     * Ported from iOS `isSegmentRetryableError`
     * (AIChatViewModel+Compaction.swift:1010, T-compact-segment-retry-any-error).
     *
     * Everything EXCEPT the two cases where a smaller request cannot help:
     *   - cancellation — the user (or a session switch) stopped the work, so a
     *     retry would fight that and immediately throw again;
     *   - network/offline — the request never reached a model, so payload size
     *     is irrelevant and splitting just doubles the failed round-trips.
     *
     * This deliberately REPLACES [isContextTooLargeError] on the split path.
     * That substring allow-list tried to enumerate how every provider words an
     * over-length refusal and was provably incomplete — OpenMinis#133's
     * `[context_length_exceeded] Your input exceeds the context window of this
     * model` slipped past several variants — and every miss silently disabled
     * splitting, so compaction failed outright instead of retrying smaller.
     *
     * Splitting on an unclassified error is still the default, for that reason:
     * a summary built from halves beats no summary, so the burden of proof is
     * on NOT retrying.
     *
     * [T-android-compact-runaway] What changed is that "unclassified" no longer
     * means "everything". Splitting only helps when the failure was caused by
     * the SIZE of the request, and two error classes are known not to be:
     *
     *   - [LLMError.RateLimited] (429). The model is refusing on quota, not on
     *     length. Halving turns one rejected call into two rejected calls, each
     *     still subject to the provider's backoff — this is the exact shape
     *     that turned a single failure into ~15 sequential slow calls and the
     *     15-20 minute apparent hang users reported.
     *   - [LLMError.TransientError] (5xx / upstream). A server-side fault is
     *     independent of payload; retrying smaller just multiplies the outage.
     *
     * Both are better served by failing fast and letting the user retry the
     * whole compaction once conditions change.
     */
    private fun isSegmentRetryableError(error: Throwable): Boolean =
        shouldSplitOnError(error)

    // nanoMuse: only explicit input overflow permits a history-changing recovery attempt.
    private fun isContextTooLargeError(error: Throwable): Boolean = ContextErrors.isContextOverflow(error)

    /**
     * Consult [ContextPolicy] before sending. Returns true to proceed. The
     * Android MVP doesn't surface a "Compact before send" dialog (iOS does),
     * so we only warn via [appendSystemInfo] at the `needsCompact` /
     * `exhausted` boundaries and still allow the send. That gives the user
     * a signal to invoke `/compact` explicitly without blocking their turn.
     */
    private fun checkContextBeforeSend(): PreSendContextAction {
        val tokens = _lastTurnContextTokens.value
        if (tokens <= 0) return PreSendContextAction.PROCEED
        // [T-context-window-live-read] Live window (entry re-resolved + group
        // contextLimitTokens folded in) — not the currentModel snapshot.
        val window = effectiveContextWindowTokens() ?: return PreSendContextAction.PROCEED
        val policy = ContextPolicy.forContextWindow(window)
        return when (policy.check(tokens, window)) {
            ContextPolicy.CheckResult.OK -> PreSendContextAction.PROCEED

            // Mirrors iOS AIChatViewModel.swift:2224. Previously Android only
            // appended a notice here and sent anyway, which meant the very
            // request that tripped the threshold still went out over-length —
            // the warning arrived alongside the failure it was meant to avoid.
            ContextPolicy.CheckResult.NEEDS_COMPACT -> {
                if (com.openminis.app.data.AutoCompactPrefs.isEnabled()) {
                    AppLogger.info(
                        TAG,
                        "[Context] pre-send near capacity ($tokens / $window) — auto-compacting (pref on)",
                    )
                    PreSendContextAction.COMPACT_THEN_SEND
                } else {
                    AppLogger.info(
                        TAG,
                        "[Context] pre-send near capacity ($tokens / $window) — prompting user",
                    )
                    PreSendContextAction.ASK_USER
                }
            }

            // Exhausted tiers have compactThreshold = 0 by policy: the window is
            // too small for a summary to pay for itself, so compacting is not
            // on offer. Keep the existing advisory-and-proceed behaviour rather
            // than blocking the user out of their own chat.
            ContextPolicy.CheckResult.EXHAUSTED -> {
                val tamaV2Test = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"
                appendSystemInfo(
                    text = if (tamaV2Test) context.getString(R.string.nm_context_near_limit, tokens, window)
                        else "Context is near the model's limit ($tokens / $window tokens). Start a new chat or /compact to continue reliably.",
                    iconKind = if (tamaV2Test) "tama_context_notice" else "compact",
                )
                PreSendContextAction.PROCEED
            }
        }
    }

    /** What the pre-send context check decided. Mirrors iOS's send() branch. */
    private enum class PreSendContextAction {
        /** Under threshold (or nothing useful to do) — send as normal. */
        PROCEED,

        /** Auto-compact is on — compact silently, then send. */
        COMPACT_THEN_SEND,

        /** Auto-compact is off — raise the dialog and let the user choose. */
        ASK_USER,
    }

    /**
     * Text + attachments held back while the "Context Near Capacity" dialog is
     * up. Mirrors iOS `pendingSendText` / `pendingSendAttachments`.
     */
    private var pendingSendText: String? = null
    private var pendingSendPetGeneration: Long? = null // nanoMuse: keep the submitting Pet through compaction.

    private val _showCompactBeforeSendPrompt = MutableStateFlow(false)
    val showCompactBeforeSendPrompt: StateFlow<Boolean> = _showCompactBeforeSendPrompt.asStateFlow()

    /**
     * Dialog action: compact the history, then send what the user was holding.
     * [alsoEnableAutoCompact] backs iOS's one-tap opt-in button, which compacts
     * now AND remembers the choice for every future conversation.
     */
    fun compactAndSendPending(alsoEnableAutoCompact: Boolean = false) {
        if (alsoEnableAutoCompact) setAutoCompactEnabled(true)
        _showCompactBeforeSendPrompt.value = false
        val text = pendingSendText ?: return
        pendingSendText = null
        val petGeneration = pendingSendPetGeneration // nanoMuse: retain the original Pet across compaction.
        pendingSendPetGeneration = null // nanoMuse
        // nanoMuse: the outgoing-request guard performs one bounded attempt after the new
        // message is saved. A pre-send failure must not start the same attempt again (#719).
        sendMessage(text, skipContextCheck = true, petGeneration = petGeneration)
    }

    /** Dialog action: send without compacting. */
    fun sendPendingWithoutCompacting() {
        _showCompactBeforeSendPrompt.value = false
        val text = pendingSendText ?: return
        pendingSendText = null
        val petGeneration = pendingSendPetGeneration // nanoMuse
        pendingSendPetGeneration = null // nanoMuse
        sendMessage(text, skipContextCheck = true, petGeneration = petGeneration)
    }

    /** Dialog dismissed — restore the text to the composer so it isn't lost. */
    fun cancelCompactBeforeSend() {
        _showCompactBeforeSendPrompt.value = false
        pendingSendText?.let { _inputText.value = it }
        pendingSendText = null
        pendingSendPetGeneration = null // nanoMuse
    }

    // nanoMuse: local trims precede summaries, and an early failure can still leave room.
    private suspend fun inLoopContextCheck(
        maintenance: ContextMaintenance,
        budget: ContextBudget.Plan,
        measureContextTokens: () -> Int,
        measureRawTokens: () -> Int,
        prepareAfterSummary: suspend () -> Unit,
        allowAutomaticCompaction: Boolean = true,
    ): ContextMaintenance.Action {
        val wasDeferred = maintenance.softDeferred
        val action = maintenance.check(budget, measureContextTokens, measureRawTokens) { tokens, attempt ->
            // Compaction has its own provider call and has not yet been wired to the
            // auto-mode consent/reservation gate. Defer instead of making an untracked call.
            if (!allowAutomaticCompaction) return@check false
            if (!ai.tama.router.AutomaticCostGuard.permits(context)) {
                if (attempt == 1) appendSystemInfo(context.getString(R.string.nm_auto_reason_unverified_cost), "compact")
                return@check false
            }
            AppLogger.info(TAG, "[AutoCompact] attempt=$attempt estimated=$tokens " +
                "window=${budget.window} hardLimit=${budget.hardLimit}")
            appendSystemInfo(
                context.getString(R.string.nm_context_compacting, tokens, budget.window),
                if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test") "tama_context_notice" else "compact",
            )
            val installed = awaitCompaction()
            prepareAfterSummary()
            installed
        }
        val afterTokens = measureContextTokens()
        _lastTurnContextTokens.value = afterTokens
        if (!wasDeferred && maintenance.softDeferred && maintenance.attempts > 0 && action == ContextMaintenance.Action.PROCEED) {
            appendSystemInfo(context.getString(R.string.nm_context_compact_deferred), "compact")
            AppLogger.info(TAG, "[AutoCompact] deferred: estimated=$afterTokens window=${budget.window}")
        }
        return action
    }

    /**
     * [T-android-auto-compact-inloop] Run [compactAll] with the in-loop flag and
     * suspend until it settles. Returns whether it actually compacted.
     *
     * `compactAll` is fire-and-forget (it launches its own IO coroutine), so the
     * loop cannot simply call it and continue — the next API call would read the
     * pre-compaction history and the guard would fire again immediately.
     */
    // nanoMuse: cancelling the turn also cancels its summary; user cancellation never resumes work (#719).
    private suspend fun awaitCompaction(): Boolean =
        kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            var resumed = false
            val previousJob = compactJob
            var attemptJob: Job? = null
            compactAll(allowDuringProcessing = true) { ok ->
                if (!resumed) {
                    resumed = true
                    if (attemptJob?.isCancelled == true) {
                        cont.cancel(CancellationException("compaction cancelled"))
                    } else if (cont.isActive) {
                        cont.resume(ok) { _, _, _ -> }
                    }
                }
            }
            attemptJob = compactJob?.takeIf { it !== previousJob }
            cont.invokeOnCancellation { attemptJob?.cancel() }
        }

    // T203 part 2: these MUST be declared before `init { loadSession() }` below.
    // viewModelScope.launch defaults to Dispatchers.Main.immediate, which runs
    // the launch body synchronously up to the first suspend point — and the
    // launch body reads `isDraft` before its first suspend. If `isDraft` is
    // declared further down the class, its property initializer hasn't run yet,
    // so the read returns the JVM default (`false`), routing every draft
    // session through the load-from-DB branch. The DB lookup misses (no row
    // for `__new__…` keys), the function returns early, and no model name /
    // group name is ever set on the draft chat — exactly the bug T203 was
    // chasing through the wrong layer.
    /** Whether this is a draft session (not yet persisted to DB). */
    private val isDraft: Boolean = sessionId.startsWith("__new__")

    /** Model group ID from long-press FAB, encoded in the draft session ID.
     *  substringBefore strips the folder marker in case both are present. */
    private val initialGroupId: String? =
        sessionId.substringAfter("__grp__", "").substringBefore("__fld__")
            .takeIf { it.isNotEmpty() }

    /** Session-group (folder) id from the folder card's "New Chat in Group"
     *  menu item, encoded in the draft id. Filed at draft promotion — the
     *  folder_id row can only exist once the session does (iOS defers the
     *  same way via pendingFolderDraft). */
    private val initialFolderId: String? =
        sessionId.substringAfter("__fld__", "").substringBefore("__grp__")
            .takeIf { it.isNotEmpty() }

    // nanoMuse: observe draft promotion so presence follows the ID used by completion events.
    private val nmDisplayedSessionId = MutableStateFlow(sessionId)
    val displayedSessionId: StateFlow<String> = nmDisplayedSessionId.asStateFlow()
    internal var realSessionId: String = if (isDraft) "" else sessionId
        set(value) {
            field = value
            nmDisplayedSessionId.value = value.ifEmpty { sessionId }
        }

    // nanoMuse: the first conversation — scripted opening, "what should I call
    // you?", then the name chooser. Logic lives in io.github.nanomuse.onboarding;
    // this VM only seeds the virtual messages, intercepts the name, and appends
    // the phase addendum to the system prompt. Declared before init so
    // loadSession() can use it.
    internal val nmFirstConversation =
        io.github.nanomuse.onboarding.FirstConversation(context, memoryRepository)
    val nmNamingCard: StateFlow<io.github.nanomuse.onboarding.NamingCardState?>
        get() = nmFirstConversation.namingCard

    // nanoMuse: the home shell asks the composer to take focus (profile page →
    // "Change avatar" pre-fills the text and wants the keyboard up).
    private val _nmFocusComposer = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val nmFocusComposer: kotlinx.coroutines.flow.SharedFlow<Unit> = _nmFocusComposer

    /** Pre-fill the composer with [text] and ask for the keyboard. */
    fun nmPrefillComposer(text: String) {
        setInputText(text)
        _nmFocusComposer.tryEmit(Unit)
    }

    init {
        loadSession()
        // Wait until restored rows are installed, then drain for publications and
        // draft promotion. These local notices never enter the model's history.
        viewModelScope.launch {
            sessionLoaded.first { it }
            ai.tama.media.AutoImageNotices.forSessions(nmDisplayedSessionId).collect { notices ->
                notices.forEach { notice ->
                    val id = "nm_auto_image_${java.util.UUID.randomUUID()}"
                    val block = AssistantBlock(
                        id = id, kind = "info", toolName = "info",
                        content = context.getString(R.string.nm_auto_image_used, notice.model, notice.provider),
                    )
                    _messages.value = _messages.value + ChatMessage(
                        id = id, role = "system", content = "", toolBlocks = listOf(block),
                    )
                }
            }
        }
        // nanoMuse: rows synced from the account's other devices land in this chat while it is
        // open — reloaded from the database between turns, never under a running one; what
        // arrives during a turn is shown the moment the turn ends (C8: no reload by hand).
        viewModelScope.launch {
            var nmPulledWhileStreaming = false
            launch {
                io.github.nanomuse.sync.ConversationSync.pulled.collect { ids ->
                    if (realSessionId.ifEmpty { sessionId } !in ids) return@collect
                    if (_isStreaming.value) nmPulledWhileStreaming = true else reloadSessionFromDb()
                }
            }
            // the chat's turn count, read by the relay headers as each call goes out (Provenance)
            viewModelScope.coroutineContext[io.github.nanomuse.cloud.Provenance.Session]?.turns = { _messages.value.count { it.role == "user" } }
            var nmWasStreaming = false
            _isStreaming.collect { streaming ->
                // the turn is over: the reply goes up and the other devices hear "done" (C9)
                if (!streaming) io.github.nanomuse.sync.ConversationSync.turnEnded(realSessionId.ifEmpty { sessionId })
                // …and the record hears how it ended, when it ended short (TurnFeedback: a Stop was told at the Stop);
                // only a turn that ran here counts, not the flag's first value when the chat opens
                if (!streaming && nmWasStreaming) {
                    val routine = nmRoutinePrompt?.takeIf { it.owns(streamJob) }
                    if (routine != null) nmRoutinePrompt = null // nanoMuse: do not classify subsequent idle transitions as this run.
                    // nanoMuse: if a local batch was saved, report its end, not the alarm's.
                    val alarmOnly = routine != null && routine.queuedTurn == null
                    val reportFeedback = routine == null || routine.canReportQueuedFeedback()
                    val tail = if (routine == null) _messages.value else nmRoutineReplyRows(routine)
                    io.github.nanomuse.ui.feedback.TurnFeedback.turnEnded(
                        realSessionId.ifEmpty { sessionId },
                        errored = reportFeedback && tail.lastOrNull { !it.id.startsWith("nm_auto_image_") }?.let { it.role == "assistant" && !it.error.isNullOrBlank() } == true,
                        preserveArmedRun = alarmOnly, // nanoMuse: this alarm never armed the session.
                    )
                }
                nmWasStreaming = streaming
                if (!streaming && nmPulledWhileStreaming) {
                    // a breath after the end: the turn's last rows are still being written
                    kotlinx.coroutines.delay(1_500)
                    if (_isStreaming.value) return@collect
                    nmPulledWhileStreaming = false
                    reloadSessionFromDb()
                }
            }
        }
        // [T-session-paused-badge-active-false-positive] Drive the session-list
        // PAUSED badge directly off canResume — the authoritative "this session
        // is interrupted (tap Resume)" flag. This is the single chokepoint over
        // every _canResume setter (background-suspend cleanup, cancel cleanup,
        // loadSession DB detection, …): canResume true → badge on; false
        // (resumed / new send / completed) → badge off. Replaces both the old
        // foreground heuristic AND clear-on-open, so a session the user merely
        // glanced at but didn't resume keeps its badge, and a running/resolved
        // session never shows one.
        viewModelScope.launch {
            canResume.collect { interrupted ->
                if (interrupted) {
                    // [T-android-group-pause-badge-restamp] Only a REAL
                    // interruption re-stamps the badge's entry time. This
                    // collector is the single chokepoint over every
                    // `_canResume` setter, so it ALSO fires when loadSession
                    // merely RE-DETECTS an old interrupted tail — that is not
                    // a new entry into the paused state, and re-stamping it
                    // there is what let a days-old pause keep looking "fresh"
                    // to the group card's 24h window forever (the more often
                    // the user opened the chat, the less able it was to
                    // expire). The detecting site raises a sticky generation
                    // mark before its assignment; we consume it here, once the
                    // annotated emission has actually been observed.
                    val pendingGen = redetectingInterruptedTailGen
                    val isRedetection = pendingGen != consumedRedetectGen
                    if (isRedetection) consumedRedetectGen = pendingGen
                    com.openminis.app.service.SessionBadgeStore.push(
                        sessionId,
                        com.openminis.app.service.SessionBadgeStore.SessionBadgeState.PAUSED,
                        restamp = !isRedetection,
                    )
                } else {
                    com.openminis.app.service.SessionBadgeStore.remove(
                        sessionId,
                        com.openminis.app.service.SessionBadgeStore.SessionBadgeState.PAUSED,
                    )
                }
            }
        }
        // T-android-crash-safe-mode-v2: when the user dismisses the
        // safe-mode dialog, retry the restore that we skipped during
        // cold start. loadSession() is idempotent (re-checks isSafeMode
        // on entry; sessionLoaded gate prevents double-population), so
        // this is a clean "now finish the work you skipped" hook.
        com.openminis.app.crash.CrashFrequencyDetector
            .registerSafeModeClearedListener {
                viewModelScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                    runCatching { loadSession() }
                        .onFailure {
                            android.util.Log.w(
                                TAG,
                                "safe-mode-cleared retry loadSession failed: ${it.message}",
                            )
                        }
                }
            }
        // nanoMuse: the main chat follows the chat slot (Settings › Models, the "Use it for"
        // card, a pick in a chat's picker: ModelSlots.followPick → mainChatFollows). Its row is
        // rewritten there; this view-model lives as long as the app, so it is told as well and
        // re-resolves to the group that now leads with the pick. A draft (no row yet, not opened
        // on a group of its own) follows too: it resolved the default when it was built and
        // would otherwise send its first message through the provider the default was on then,
        // whatever the Models page says. A side chat with a row keeps its model.
        viewModelScope.launch {
            sessionLoaded.first { it }
            io.github.nanomuse.models.ModelSlots.chatSlotWritten.collect { pick ->
                val sid = realSessionId.ifEmpty { sessionId }
                val isMain = io.github.nanomuse.home.MainChat.isMain(context, sid)
                val isNew = realSessionId.isEmpty() && initialGroupId == null
                if (!io.github.nanomuse.models.MainChatFollow.shouldMove(isMain, _activeEntryId.value, _selectedGroupId.value, pick, isNew)) return@collect
                if (resolveProviderFromGroup(pick.groupId, pick.entryId)) {
                    _selectedGroupId.value = pick.groupId
                    val group = providerRepository.group(pick.groupId)
                    _selectedGroupName.value = group?.name ?: ""
                    _activeEntryId.value?.let { persistBinding(io.github.nanomuse.models.MainChatFollow.binding(pick.copy(entryId = it))) }
                    // the group's default thinking level comes along, as it does when the group is
                    // picked in this chat's own picker (applyGroupSessionDefaults) and on the
                    // iPhone; a draft has no row to write it to and keeps it in memory
                    group?.defaultThinkingLevel?.takeIf { it != _thinkingLevel.value }?.let { level ->
                        _thinkingLevel.value = level
                        if (realSessionId.isNotEmpty()) chatRepository.dao.updateThinkingOverride(realSessionId, level.name)
                    }
                    AppLogger.info(TAG, "🔀RESOLVE ${if (isMain) "main chat" else "draft"} follows the chat slot: group=${pick.groupId} entry=${_activeEntryId.value} model=${currentModel?.id}")
                }
            }
        }
        // Re-resolve provider when config changes (models may load async)
        viewModelScope.launch {
            // T306: wait for loadSession to finish BEFORE observing config.
            //
            // Pre-T306 we used a "skip first replay" trick that broke under
            // a real race: loadSession suspends inside `chatRepository.getSession`,
            // so when ProviderRepository finishes its async config load and
            // emits the populated value, the collector can fire BEFORE
            // loadSession's `restoreFromBinding(session.modelBinding)` runs.
            // The collector then resolves to the default group's first
            // entry (X), `_modelName` flips to X, and seconds later
            // restoreFromBinding finds Y and re-sets `_modelName` to Y —
            // exactly the "top model picker first shows X, then flickers and switches to Y"
            // the user reported after a fallback persisted Y.
            //
            // Awaiting `sessionLoaded == true` here means loadSession has
            // already had its turn at the persisted binding (success or
            // failure). After that, the `currentProvider == null` guard
            // below correctly captures BOTH the draft case (no binding,
            // currentProvider may still be null because config hadn't
            // loaded yet during loadSession) AND the existing-session
            // case where binding restore failed, while leaving alone any
            // session whose binding successfully resolved to its target.
            sessionLoaded.first { it }
            providerRepository.config.collect { config ->
                // T278: _availableGroups feeds the model picker sheet — it must
                // track the latest config on every emission, even after the user
                // has selected a model (currentProvider != null). The guard below
                // is for the fallback-resolution path which CAN trample the user's
                // selection; _availableGroups has no such risk because the sheet
                // re-reads it on each open.
                _availableGroups.value = config.modelGroups
                // [T-android-disabled-provider-still-selectable-via-group #34]
                // Runtime re-resolution when a GROUP-bound session's currently
                // active member has its provider DISABLED mid-session. The
                // selection paths (resolveProviderFromGroup → enabledMemberEntries)
                // already skip disabled members, but they only run while
                // currentProvider == null (cold start / fallback). Once a group
                // member is resolved, currentProvider is cached and the guard
                // below short-circuits — so if the user then disables that
                // member's provider (e.g. a Coding Plan whose quota ran out,
                // turned off to force fallback to the next provider), the stale
                // currentProvider keeps routing to the disabled provider's
                // pay-as-you-go model and bills them. Mirror iOS resolveCurrentEntry
                // (a306ce08): when the active entry's provider is no longer
                // enabled, re-resolve the group to its next enabled member. Only
                // for group bindings — a deliberate direct-entry pick is left
                // untouched (it has no in-group alternative to fall back to).
                val groupBound = _selectedGroupId.value
                val activeEntry = _activeEntryId.value
                // An automatic turn may temporarily use an approved entry outside the
                // group; the per-dispatch router rechecks availability and consent.
                val autoSelectionEnabled = AutoModelStore.enabled(context)
                // nanoMuse: a member taken out of the bound group reaches the chats already
                // open, too. Upstream re-resolved only when the member's provider was
                // disabled; a group edited in Settings (the Cloud card's "Change": the
                // recommended model swapped for another) left every open chat — the main
                // chat above all, whose view-model lives as long as the app — on the old
                // model until a restart. A member who moved the Cloud group to
                // deepseek-v4.1-flash kept talking to qwen3.8-27b and could not tell why.
                val leftGroup = groupBound != null && activeEntry != null &&
                    config.modelGroups.firstOrNull { it.id == groupBound }?.memberEntryIds?.contains(activeEntry) == false
                if (!autoSelectionEnabled && currentProvider != null && groupBound != null && activeEntry != null &&
                    config.modelEntries.isNotEmpty() &&
                    (leftGroup || !providerRepository.isEntryProviderEnabled(activeEntry))
                ) {
                    val before = activeEntry
                    val why = if (leftGroup) "left the group" else "provider disabled"
                    if (resolveProviderFromGroup(groupBound)) {
                        AppLogger.info(
                            TAG,
                            "🔀RESOLVE group=$groupBound active entry=$before $why — re-resolved to entry=${_activeEntryId.value} model=${currentModel?.id}",
                        )
                        // Persist the re-resolved member so a reload doesn't snap
                        // back to the disabled one. resolveProviderFromGroup set
                        // _activeEntryId to the actually-resolved member.
                        _activeEntryId.value?.let {
                            persistBinding("""{"type":"group","groupId":"$groupBound","lastEntryId":"$it"}""")
                        }
                    } else {
                        // Whole group is now unavailable (all members disabled /
                        // credential-less) — fall through to the default group /
                        // new-chat fallback chain by clearing the cached provider
                        // so the guard below re-runs the standard resolution.
                        AppLogger.warning(
                            TAG,
                            "🔀RESOLVE group=$groupBound active entry=$before $why and group has no enabled member — falling back",
                        )
                        currentProvider = null
                    }
                }
                // nanoMuse: a chat pinned to one of the Cloud's models (the picker in the
                // chat's menu) follows the Cloud group once that model leaves it. The group
                // is where Settings chooses the model, and a pick in the picker already
                // moves the group (ModelSlots.followPick), so the two never disagree
                // for long; a pin on a group of the person's own is left alone, as upstream.
                val pinned = if (currentProvider != null && groupBound == null && activeEntry != null) {
                    config.modelEntries.firstOrNull { it.id == activeEntry }
                } else {
                    null
                }
                if (!autoSelectionEnabled && pinned != null && io.github.nanomuse.cloud.NanoMuseCloud.owns(context, pinned)) {
                    val cloudGroup = providerRepository.defaultPrimaryGroupId
                        ?.let { id -> config.modelGroups.firstOrNull { it.id == id } }
                        ?.takeIf { io.github.nanomuse.cloud.NanoMuseCloud.ownsGroup(it.name) && pinned.id !in it.memberEntryIds }
                    if (cloudGroup != null && resolveProviderFromGroup(cloudGroup.id)) {
                        _selectedGroupId.value = cloudGroup.id
                        AppLogger.info(
                            TAG,
                            "🔀RESOLVE pinned entry=${pinned.id} left the Cloud group — now group=${cloudGroup.id} entry=${_activeEntryId.value} model=${currentModel?.id}",
                        )
                        _activeEntryId.value?.let {
                            persistBinding("""{"type":"group","groupId":"${cloudGroup.id}","lastEntryId":"$it"}""")
                        }
                    }
                }
                // nanoMuse: a pin on a provider switched off since (the Cloud instance above
                // all: Settings › Models › Use nanoMuse Cloud models) must not keep answering,
                // and spending, on it; upstream re-resolves group bindings only. Drop the
                // provider so the default chain below runs; restoreFromBinding refuses the
                // pin too, so a reload cannot bring it back.
                if (!autoSelectionEnabled && pinned != null && currentProvider != null && !providerRepository.isEntryProviderEnabled(pinned.id)) {
                    AppLogger.info(TAG, "🔀RESOLVE pinned entry=${pinned.id} provider disabled — falling back to the default")
                    currentProvider = null
                }
                if (currentProvider == null && config.modelEntries.isNotEmpty()) {
                    // T306: re-attempt the persisted binding now that config
                    // has entries. For an existing session whose loadSession
                    // ran before config finished (so restoreFromBinding fell
                    // through), the binding pointed at the right entry all
                    // along — we just couldn't resolve it. Try it again
                    // before falling back to the default group, so the
                    // fallback target survives a cold start that races
                    // ProviderRepository's async load.
                    val sid = realSessionId.takeIf { it.isNotEmpty() }
                    if (sid != null) {
                        val session = runCatching { chatRepository.getSession(sid) }.getOrNull()
                        if (session?.modelBinding != null && restoreFromBinding(session.modelBinding)) {
                            return@collect
                        }
                    }
                    val effectiveGroupId = initialGroupId ?: providerRepository.defaultPrimaryGroupId
                    var resolved = false
                    if (effectiveGroupId != null) {
                        resolved = resolveProviderFromGroup(effectiveGroupId)
                        if (resolved) {
                            _selectedGroupId.value = effectiveGroupId
                        }
                    }
                    if (!resolved) {
                        // [T-newchat-default-model-fallback-android] Same
                        // new-chat fallback chain as the draft branch in
                        // loadSession: last-used → newest-provider/newest-text.
                        // Was allVisibleEntries().firstOrNull().
                        applyNewChatDefaultModel()
                    }
                }
            }
        }
    }

    /**
     * Session ID that disk/shell-bound resources must use. Until the user sends
     * the first message, `realSessionId` is empty and we fall back to the draft
     * key. After `ensureSession()` runs, this returns the persisted id so
     * `/var/minis/{attachments,workspace,...}` mounts, browser artifacts, and
     * the PersistentShell all land in a single directory that survives re-entry.
     */
    internal val activeSessionId: String
        get() = realSessionId.ifEmpty { sessionId }

    /** Public accessor used by ChatScreen to resolve session-scoped minis:// links. */
    val currentSessionId: String
        get() = activeSessionId

    /** T-chat-title-pill-edit: load the persisted [ChatSessionEntity] for the
     *  current session so the shared edit-title sheet (reused from the session
     *  list) can be opened from the in-chat title pill. Returns null for
     *  drafts that haven't been persisted yet. */
    suspend fun loadSessionEntity(): com.openminis.app.data.db.ChatSessionEntity? {
        val sid = realSessionId.ifEmpty { return null }
        return runCatching { chatRepository.getSession(sid) }.getOrNull()
    }

    /** T-chat-title-pill-edit: update title + category from the in-chat
     *  edit sheet. Mirrors SessionListViewModel.updateTitleAndCategory but
     *  also refreshes the local StateFlows so the pill updates immediately
     *  without waiting for a session reload. */
    fun updateTitleAndCategory(title: String, category: String?) {
        val sid = realSessionId.ifEmpty { return }
        viewModelScope.launch {
            chatRepository.updateSessionTitleAndCategory(sid, title, category)
            _sessionTitle.value = title.ifBlank { "New Chat" }
            _sessionCategory.value = category
        }
    }

    /** Ensure the session exists in the database. Called before first message. */
    // nanoMuse: called only after device authentication, never persist protection against a draft key.
    suspend fun ensureSessionForProtection(): String = ensureSession()

    // nanoMuse: bind the generated id before insertion, not after all draft migration work.
    private fun nmBindPromotedSession(id: String, owner: Job?) {
        if (owner != null) {
            if (!ai.tama.chat.ChatSessionJobs.bindPromoted(id, owner)) throw CancellationException("Chat session was cleared")
            owner.ensureActive()
        }
    }

    private suspend fun ensureSession(promotionOwner: Job? = null): String {
        val existingId = realSessionId
        if (existingId.isNotEmpty()) {
            nmBindPromotedSession(existingId, promotionOwner) // nanoMuse
            return existingId
        }
        val modelId = currentModel?.id ?: providerRepository.allVisibleEntries().firstOrNull()?.model?.id ?: "unknown"
        // [T-memory-global-toggle-settings-ui-android] Snapshot the
        // current in-memory `_memoryEnabled` into the new row. For a
        // draft VM this matches the global default we seeded at
        // construction; if the user flipped /memory on the draft
        // before first send, that choice wins.
        val session = chatRepository.createSession(
            modelId = modelId,
            memoryEnabled = _memoryEnabled.value,
            beforeInsert = if (promotionOwner == null) null else { id -> nmBindPromotedSession(id, promotionOwner) }, // nanoMuse
        )
        if (promotionOwner != null) promotionOwner.ensureActive() // nanoMuse: insertion may have suspended.
        realSessionId = session.id
        // "New Chat in Group": file the just-promoted draft into its folder.
        // Unconditional (vs iOS setFolderIfUnfiled) — the session is seconds
        // old and nothing else can have filed it yet.
        initialFolderId?.let { chatRepository.setFolderForSessions(it, listOf(session.id)) }
        // Move our cached VM from the draft key ("__new__...") to the real
        // sessionId so re-entering the session reuses the same instance.
        if (isDraft) {
            ChatViewModelStore.rename(sessionId, session.id)
            nmFirstConversation.rebind(fromDraft = sessionId, toReal = session.id) // nanoMuse
            // nanoMuse: the home shell's main chat may have been this draft;
            // prompt addenda (goal creation etc.) follow the id too.
            io.github.nanomuse.home.MainChat.onPromoted(context, sessionId, session.id)
            io.github.nanomuse.chat.SessionAddenda.rebind(sessionId, session.id)
            // Bring every disk/shell resource that was opened with the draft
            // id over to the real id *before* agent tools start running against
            // the persisted session — otherwise the first tool call (e.g.
            // yt-dlp writing into /var/minis/attachments) would land in
            // minis-sessions/__new__*/… and be orphaned when the user
            // re-enters the session and everything is resolved via the real
            // id. See debug report 2026-04-21 (TikTok Chinese filename).
            migrateDraftResources(fromDraft = sessionId, toReal = session.id)
            // [T-android-session-skill-override-init-timing] Re-point any
            // session_skill_overrides / mcp_session_overrides rows written
            // pre-first-message (against `__new__<uuid>`) onto the real
            // session id, mirroring the disk-resource hop above. Without
            // this, a skill or MCP server the user toggled on the draft
            // session sheet vanishes the next time the same chat is opened
            // (the prop carries the real id by then, but the override row
            // is still stranded under the draft key). Aligns with iOS
            // ed861471 (T-ios-session-skill-override-init-timing). Cheap
            // no-op when no rows match.
            skillRepository?.renameSessionOverrides(fromDraft = sessionId, toReal = session.id)
            mcpRepository?.renameSessionOverrides(fromDraft = sessionId, toReal = session.id)
            // Re-point the lazily-created BrowserTabPool if it was already
            // instantiated against the draft key (e.g. user opened the browser
            // sheet before sending a message). Without this, cookies and
            // downloads keep flowing into the draft directory.
            _browserTabPoolRef?.setSession(session.id)
        }
        // Persist the current model binding so it survives re-entry
        val groupId = _selectedGroupId.value
        val entryId = _activeEntryId.value
        val binding = when {
            groupId != null && entryId != null -> """{"type":"group","groupId":"$groupId","lastEntryId":"$entryId"}"""
            groupId != null -> """{"type":"group","groupId":"$groupId"}"""
            entryId != null -> """{"type":"entry","entryId":"$entryId"}"""
            else -> null
        }
        if (binding != null) {
            chatRepository.updateSessionBinding(realSessionId, binding, modelId)
        }
        return realSessionId
    }

    /**
     * Move every per-session disk resource from the draft directory to the
     * real one, and tear down any shell that was started against the draft id.
     *
     * The draft key leaks into persistent shells (`ExecutionCoordinator`),
     * browser artifacts (`persistBrowserArtifact`), and the `BrowserTabPool`'s
     * cookie/state store. Before this migration ran, a tool invocation that
     * happened before the user's first message would write into the draft's
     * `minis-sessions/__new__{uuid}` directory and become invisible the
     * moment the VM was recreated under the real id — exactly the symptom
     * observed with the Chinese-named TikTok download that appeared to
     * "disappear" after `yt-dlp` reported success.
     */
    private fun migrateDraftResources(fromDraft: String, toReal: String) {
        // Stop any shell that was already spun up against the draft id; its
        // -b mount arguments were frozen to the draft directory at launch, so
        // we can't reuse it after the migration.
        runCatching { ExecutionCoordinator.sessionDidTerminate(fromDraft) }

        val base = java.io.File(context.filesDir, "minis-sessions")
        val draftBase = java.io.File(base, fromDraft)
        if (!draftBase.isDirectory) return
        val realBase = java.io.File(base, toReal).apply { mkdirs() }

        listOf("attachments", "offloads", "workspace", "browser").forEach { subdir ->
            val src = java.io.File(draftBase, subdir)
            if (!src.isDirectory) return@forEach
            val dst = java.io.File(realBase, subdir).apply { mkdirs() }
            src.listFiles()?.forEach { child ->
                val target = java.io.File(dst, child.name)
                runCatching {
                    if (!target.exists() && !child.renameTo(target)) {
                        copyRecursive(child, target)
                    }
                }.onFailure {
                    android.util.Log.w("ChatViewModel",
                        "migrateDraftResources: failed to move ${child.absolutePath} -> ${target.absolutePath}: ${it.message}")
                }
            }
        }
        runCatching { draftBase.deleteRecursively() }

        // Also rename the BrowserTabPool saved-state file (filesDir/browser_tabs/<sid>.json).
        // Otherwise the pool will load empty state on the next re-entry and the
        // user loses their open tabs even though the URLs never truly "went away".
        val tabsDir = java.io.File(context.filesDir, "browser_tabs")
        val draftTabs = java.io.File(tabsDir, "$fromDraft.json")
        if (draftTabs.exists()) {
            val realTabs = java.io.File(tabsDir, "$toReal.json")
            runCatching {
                if (!realTabs.exists()) {
                    if (!draftTabs.renameTo(realTabs)) {
                        draftTabs.copyTo(realTabs, overwrite = false)
                        draftTabs.delete()
                    }
                }
            }
        }
    }

    private fun copyRecursive(src: java.io.File, dst: java.io.File): Boolean = runCatching {
        if (src.isDirectory) {
            dst.mkdirs()
            src.listFiles()?.all { copyRecursive(it, java.io.File(dst, it.name)) } ?: true
        } else {
            src.copyTo(dst, overwrite = false)
            src.delete()
            true
        }
    }.getOrDefault(false)

    private fun loadSession() {
        _nmContinueAsk.value = null // nanoMuse: the "continue?" card belongs to the session that hit the ceiling
        // T-android-crash-detected-halt: when CrashFrequencyDetector
        // tripped (#459, ≥3 crashes in last hour), skip the heavy
        // session-restore path entirely. Re-running the same persisted
        // state is exactly what produced the burst, so we'd just feed
        // a re-crash loop while the user is staring at the share dialog.
        // The flag clears the moment the dialog closes (share / dismiss /
        // cancel) — see CrashFrequencyDetector.maybeShowOnActivity.
        if (com.openminis.app.crash.CrashFrequencyDetector.isSafeMode()) {
            android.util.Log.w(TAG, "loadSession: safe-mode active, skipping session restore")
            // [T-android-perf-logging] Surface the skip on the Perf timeline
            // too — when a crash_or_stall recovery loop is suspected, this
            // distinguishes "loadSession ran and was slow" from "loadSession
            // was skipped (safe-mode), so the stall is elsewhere".
            com.openminis.app.diagnostics.PerfLongCtx.step(
                sessionId,
                "loadSession.skipped",
                "reason=safeMode",
            )
            return
        }
        viewModelScope.launch {
            // [T-HANG-DIAG] timing markers to localise where session entry
            // stalls. Sentinel-tagged so a single grep -v can strip them
            // when this diagnostic is removed. Declared OUTSIDE the try
            // block so the EXIT log in `finally` can still read it after
            // an early-return / exception path.
            val tHangDiagStart = System.currentTimeMillis()
            println("[T-HANG-DIAG] loadSession ENTER session=$sessionId isDraft=$isDraft")
            com.openminis.app.diagnostics.PerfLongCtx.step(sessionId, "loadSession.enter", "isDraft=$isDraft")
            try {
            val config = providerRepository.config.value
            _availableGroups.value = config.modelGroups

            if (isDraft) {
                // Draft session: just set up provider using default group or first entry
                _sessionTitle.value = "New Chat"
                _sessionCategory.value = null
                val effectiveGroupId = initialGroupId ?: providerRepository.defaultPrimaryGroupId
                var resolved = false
                if (effectiveGroupId != null) {
                    resolved = resolveProviderFromGroup(effectiveGroupId)
                    if (resolved) {
                        _selectedGroupId.value = effectiveGroupId
                        // T312: pull group session defaults onto the new draft.
                        // ensureSession will persist the override once the
                        // first message is sent and the DB row materialises.
                        applyGroupSessionDefaults(effectiveGroupId)
                    }
                }
                if (!resolved) {
                    // [T-newchat-default-model-fallback-android] No default
                    // group (or it had no usable model) → last-used model, then
                    // newest-provider/newest-text-model. Was firstOrNull().
                    applyNewChatDefaultModel()
                }
                nmSeedFirstConversation() // nanoMuse: a fresh draft is where the first conversation starts
                return@launch
            }

            // Existing session: load from DB
            val session = chatRepository.getSession(sessionId) ?: return@launch
            _sessionTitle.value = session.title ?: "New Chat"
            _sessionCategory.value = session.category
            _memoryEnabled.value = session.memoryEnabled != 0
            // T239: hydrate persisted thinking-mode override. null = unset
            // (use OFF as the legacy default); non-null = explicit user
            // choice persisted across cold-start. runCatching guards against
            // a stale enum name from a future rename — fall back silently
            // rather than crashing the session load.
            _thinkingLevel.value = session.thinkingOverride
                ?.let { runCatching { ThinkingLevel.valueOf(it) }.getOrNull() }
                ?: ThinkingLevel.OFF

            // Priority 1: restore from persisted model_binding (group or entry)
            var resolved = restoreFromBinding(session.modelBinding)

            // Priority 2: fall back to stored model_id
            if (!resolved) {
                val entry = findModelEntry(session.modelId)
                if (entry != null) {
                    currentModel = entry.model
                    _modelName.value = entry.model.displayName
                    _activeEntryId.value = entry.id
                    val instance = providerRepository.instance(entry.providerInstanceId)
                    if (instance != null) {
                        // [T-android-group-resolve-skip-uncredentialed] Gate on
                        // hasAnyCredential — keying off the API key alone left a
                        // session whose model lives on an OAuth provider unable
                        // to restore, despite being signed in.
                        val apiKey = providerRepository.usableApiKey(instance) ?: ""
                        // nanoMuse: `&& instance.isEnabled`, so a remembered model on a provider
                        // switched off since (the Cloud instance) falls back to the default.
                        if (providerRepository.hasAnyCredential(instance) && instance.isEnabled) {
                            currentProvider = nmCreateProvider(instance, apiKey, entry.model)
                            _providerName.value = instance.label.ifEmpty { entry.model.provider }
                            resolved = true
                            // No binding row (e.g. a synced session that only
                            // carried model_id). If the entry belongs to the
                            // default group, adopt that group so group fallback
                            // works — otherwise buildFallbackProviders returns
                            // empty and provider errors never fall back. NOT
                            // applied to an explicit "entry" binding (user pin),
                            // which restoreFromBinding handles above. Mirrors
                            // the iOS runAgentLoop group-discovery fix.
                            val defaultGroupId = providerRepository.defaultPrimaryGroupId
                            if (defaultGroupId != null &&
                                providerRepository.group(defaultGroupId)?.memberEntryIds?.contains(entry.id) == true
                            ) {
                                _selectedGroupId.value = defaultGroupId
                            }
                        }
                    }
                }
            }

            // Priority 3: fall back to default group
            if (!resolved) {
                val defaultGroupId = providerRepository.defaultPrimaryGroupId
                if (defaultGroupId != null) {
                    resolved = resolveProviderFromGroup(defaultGroupId)
                    if (resolved) _selectedGroupId.value = defaultGroupId
                }
            }

            // [T-HANG-DIAG] measure DB load + transform separately so a long
            // load on one stage is obvious in the trace.
            //
            // T-android-gc-storm-hang-crash (P0, issue #17): on a 405-message
            // session with one 397KB user row, loadMessages + toChatMessages
            // + the agentHistory rebuild below ran on Main and triggered a
            // GC storm (34MB freed, repeated) that blocked the frame loop for
            // 58s → crash_or_stall restart. Hoist the heavy DB + JSON-parse
            // work off Main so the UI thread stays responsive even when one
            // row is large. Stays inside the existing safe-mode guard above
            // (#466/#470) — we only move work, not gating.
            val tHangDiagBeforeLoad = System.currentTimeMillis()
            data class LoadedSessionData(
                val messages: List<com.openminis.app.data.db.MessageEntity>,
                val ordered: List<ChatMessage>,
                val llmHistory: List<LLMMessage>,
                val loadMs: Long,
                val transformMs: Long,
            )
            com.openminis.app.diagnostics.PerfLongCtx.step(sessionId, "db.query.begin")
            val loaded = withContext(Dispatchers.IO) {
                val tIoBeforeLoad = System.currentTimeMillis()
                val rows = chatRepository.loadMessages(sessionId)
                val tIoAfterLoad = System.currentTimeMillis()
                com.openminis.app.diagnostics.PerfLongCtx.step(
                    sessionId,
                    "db.query.end",
                    "count=${rows.size}",
                )
                val chatUi = rows.toChatMessages()
                val tIoAfterTransform = System.currentTimeMillis()
                com.openminis.app.diagnostics.PerfLongCtx.step(
                    sessionId,
                    "toChatMessages.end",
                    "count=${chatUi.size}",
                )
                // Pre-build the LLM history list off-Main too — toLLMMessage
                // re-parses partsJson for every row, which is the second
                // contributor to the GC storm. Build into a local list and
                // bulk-append to `agentHistory` on Main below; loadSession
                // runs once at init before any other writer touches
                // agentHistory, so a bulk addAll is race-free.
                val llm = ArrayList<LLMMessage>(rows.size)
                var totalPartsChars = 0L
                for (entity in rows) {
                    totalPartsChars += entity.partsJson.length
                    llm.add(entity.toLLMMessage())
                }
                com.openminis.app.diagnostics.PerfLongCtx.step(
                    sessionId,
                    "toLLMMessage.end",
                    "count=${llm.size} totalPartsChars=$totalPartsChars",
                )
                LoadedSessionData(
                    messages = rows,
                    ordered = chatUi,
                    llmHistory = llm,
                    loadMs = tIoAfterLoad - tIoBeforeLoad,
                    transformMs = tIoAfterTransform - tIoAfterLoad,
                )
            }
            val messages = loaded.messages
            val ordered = loaded.ordered
            val tHangDiagAfterLoad = tHangDiagBeforeLoad + loaded.loadMs
            val tHangDiagAfterTransform = tHangDiagAfterLoad + loaded.transformMs
            println(
                "[T-HANG-DIAG] loadMessages session=$sessionId count=${messages.size} " +
                    "tookMs=${loaded.loadMs}",
            )
            println(
                "[T-HANG-DIAG] toChatMessages session=$sessionId tookMs=${loaded.transformMs}",
            )
            // Per-message size sketch + oversize-row scan. Pure diagnostics —
            // does a full second pass over partsJson with several substring
            // searches per row, so on a 405-row session with 1MB total it
            // adds material main-thread time. Fire-and-forget on the IO
            // dispatcher so it can't contribute to the GC-storm hang the
            // rest of this task is trying to fix.
            viewModelScope.launch(Dispatchers.IO) {
                var totalChars = 0L
                var maxChars = 0
                var withTools = 0
                var withAttachments = 0
                for (m in messages) {
                    val len = m.partsJson.length
                    totalChars += len
                    if (len > maxChars) maxChars = len
                    // ContentPart serialises its discriminator in camelCase
                    // ("toolUse" / "toolResult" — see ContentPart.PartType), so
                    // the snake_case probe this used to run matched NOTHING and
                    // reported toolMessages=0 on every session, including ones
                    // whose history is almost entirely tool traffic. That is
                    // the opposite of the signal this diagnostic exists to give
                    // — it is here to finger oversized tool_result inlines as
                    // the GC-storm culprit, and it was reporting them absent.
                    if (m.partsJson.contains("\"toolUse\"") || m.partsJson.contains("\"toolResult\"")) {
                        withTools++
                    }
                    // Same casing trap: attachments serialise as "mediaRef",
                    // never as "image"/"attachment".
                    if (m.partsJson.contains("\"mediaRef\"")) {
                        withAttachments++
                    }
                }
                println(
                    "[T-HANG-DIAG] messages-shape session=$sessionId total=${messages.size} " +
                        "totalChars=$totalChars maxChars=$maxChars toolMessages=$withTools " +
                        "attachmentMessages=$withAttachments",
                )

                // [T-HANG-DIAG] for any message ≥ 50_000 chars, log size /
                // role / createdAt / structural type markers only — NEVER
                // the partsJson content (or any prefix/suffix of it). Earlier
                // versions echoed head500/tail500 to localise the culprit;
                // now that the cause is known (oversized tool_result inlines)
                // and FileReadTool / AIChatViewModel.executeFileRead enforce
                // an 80 KB hard cap upstream, only metadata is needed for
                // future audits.
                val OVERSIZE_THRESHOLD = 50_000
                val oversized = messages.filter { it.partsJson.length >= OVERSIZE_THRESHOLD }
                if (oversized.isNotEmpty()) {
                    println(
                        "[T-HANG-DIAG] oversized-messages session=$sessionId " +
                            "count=${oversized.size} threshold=${OVERSIZE_THRESHOLD}",
                    )
                    for (m in oversized) {
                        val raw = m.partsJson
                        val len = raw.length
                        val hasToolUse = raw.contains("\"toolUse\"")
                        val hasToolResult = raw.contains("\"toolResult\"")
                        val hasImage = raw.contains("\"image\"") || raw.contains("\"image_url\"")
                        val hasBase64 = raw.contains("data:image") || raw.contains(";base64,")
                        println(
                            "[T-HANG-DIAG] oversized id=${m.id} role=${m.role} " +
                                "createdAt=${m.createdAt} len=$len " +
                                "hasToolUse=$hasToolUse hasToolResult=$hasToolResult " +
                                "hasImage=$hasImage hasBase64=$hasBase64 " +
                                "streamInterrupts=${m.streamInterruptCount}",
                        )
                    }
                }
            }

            // Rebuild agentHistory from persisted messages.
            // Pre-built off-Main inside the withContext(Dispatchers.IO) block
            // above to avoid re-parsing partsJson on the UI thread. Safe to
            // bulk-addAll here because loadSession runs once at init before
            // any sender writes into agentHistory.
            agentHistory.addAll(loaded.llmHistory)
            val tHangDiagAfterAgentHistory = System.currentTimeMillis()
            println(
                "[T-HANG-DIAG] agentHistory rebuilt session=$sessionId tookMs=${tHangDiagAfterAgentHistory - tHangDiagAfterTransform}",
            )

            // Restore the most-recent compact summary, if any, so the first
            // outgoing turn after reopening a compacted session still sees
            // the folded-away context via [effectiveAgentHistory]. Also gray
            // out every UI message that falls before the marker's boundary —
            // mirrors iOS Phase 2.5 restore (AIChatViewModel.swift:3360+).
            val marker = runCatching { chatRepository.dao.latestCompactMarker(sessionId) }
                // nanoMuse: database errors may include stored text or paths.
                .onFailure { nmLogPrivateFailure("latestCompactMarker failed", it) }
                .getOrNull()
            _compactSummary.value = marker?.summary
            _cachedLatestMarker = marker

            com.openminis.app.diagnostics.PerfLongCtx.step(
                sessionId,
                "stateflow.emit.begin",
                "count=${ordered.size}",
            )
            // [T-android-larky-longsession-followup] Reset the tail
            // window to its initial cap on every session (re)load. Without
            // this a freshly opened session would inherit the previous
            // session's enlarged cap (set via loadOlderMessages), defeating
            // the windowing intent on the first paint of every new session.
            _visibleMessageCap.value = INITIAL_VISIBLE_MESSAGE_CAP
            val restoredMessages = if (marker == null) {
                ordered
            } else {
                // Phase 2.5: build the historyDbIds set used by the
                // createdAt self-heal to filter to anchors that are
                // actually represented in agentHistory. Mirrors iOS
                // AIChatViewModel+Persistence.swift:406-408.
                val historyDbIds: Set<String> = buildSet {
                    for (m in loaded.llmHistory) {
                        m.dbMessageId?.takeIf { it.isNotEmpty() }?.let { add(it) }
                    }
                }
                applyCompactMarkerGraying(ordered, marker, loaded.messages, historyDbIds)
            }
            // A remote-row refresh or compact reload must not erase an image
            // attribution that was already drained from the in-memory queue.
            _messages.value = restoredMessages + _messages.value.filter { it.id.startsWith("nm_auto_image_") }
            nmSeedFirstConversation() // nanoMuse: re-seat the virtual opening in the session it belongs to

            // Cold-start interrupt detection: an agent loop that was killed by
            // the OS (or app force-quit) leaves agentHistory in one of four
            // tell-tale shapes. Detecting any of them lets the user tap
            // Resume to pick up where the model left off — the in-memory
            // [_canResume] flag set by [handleUserCancelledCleanup] is lost
            // across cold starts so we have to re-derive it from the DB.
            // Mirrors iOS AIChatViewModel.loadSession lines 3546-3581.
            //   Case A: last entry is user with all-toolResult parts —
            //           tools completed but the next model call never fired.
            //   Case B: last entry is assistant with any tool_use parts —
            //           the model requested tools that never executed.
            //   Case C: last entry is user with the synthetic "Continue"
            //           reminder text — text-cancel handler committed it
            //           but [resume] never re-entered the agent loop.
            //   Case D: last entry is a PLAIN-TEXT user turn that never got a
            //           reply at all — see below (GH#262/#263).
            val lastEntry = agentHistory.lastOrNull()
            // [T-android-orphan-user-tail GH#262/#263] `isActive` covers the
            // case this VM cannot see: another VM (or the foreground service)
            // is driving this very session, so `_isStreaming` is false HERE
            // while a request is genuinely in flight THERE. Without it, Case D
            // would light Resume on a turn that is merely still waiting.
            val trackerActive = SessionActivityTracker.isActive(activeSessionId)
            // nanoMuse: a tail another device wrote (a message synced in while that device
            // works on it) is not this phone's turn — no Resume banner, no PAUSED badge (C9).
            val nmRemoteTail = lastEntry != null &&
                io.github.nanomuse.sync.RemoteRows.isRemote(context, activeSessionId, lastEntry.dbMessageId)
            if (lastEntry != null && !_isStreaming.value && !trackerActive && !nmRemoteTail) {
                val isInterrupted = when (lastEntry.role) {
                    LLMMessage.Role.USER -> {
                        val parts = lastEntry.contentParts
                        val allToolResults = parts.isNotEmpty() &&
                            parts.all { it is AgentContentPart.ToolResult }
                        val isContinueReminder = parts.size == 1 &&
                            (parts.first() as? AgentContentPart.Text)?.text
                                ?.contains("The user stopped the previous response") == true
                        // Case D — a user turn with NO reply after it at all.
                        //
                        // How it is produced: send() persists the user row
                        // (~5605) BEFORE the reply lands. If the process dies
                        // in between — Android reclaiming a backgrounded app is
                        // the reported case — the assistant side never reaches
                        // the store, and it cannot be reconstructed later
                        // because persistAssistantTurn() drops any row with no
                        // parts (~9112, the guard that stops us POSTing a
                        // content-less assistant message back to the API).
                        // A network failure in Test before this turn saved an
                        // assistant row lands here too: setInlineError() did not
                        // persist an empty assistant or mark an older reply. // nanoMuse
                        //
                        // Before this case, such a tail reported canResume=false
                        // — no PAUSED badge, no Resume banner, and retryLast()
                        // bailing at its own `lastAssistantIdx < 0` guard
                        // (~5906). The session had NO recovery affordance and
                        // the user could only start a new chat.
                        //
                        // Deliberately LAST: A and C describe a turn that was
                        // mid-flight; D describes one that never started. Order
                        // keeps their more specific semantics (and logging)
                        // intact for tails that match both.
                        //
                        // False-positive safety — this must never fire on a turn
                        // that is simply still waiting. Three gates hold:
                        //   1. `!_isStreaming` (above) — send() sets it true at
                        //      ~5564, BEFORE persisting the user row at ~5605,
                        //      and clears it only in the stream epilogue, so the
                        //      whole in-flight window is excluded in-process.
                        //   2. `!trackerActive` (above) — the cross-VM case.
                        //   3. This block runs only from loadSession(), never
                        //      mid-stream.
                        // A cold start after a kill satisfies all three exactly
                        // because the process that was streaming no longer
                        // exists.
                        val isUnansweredUserTurn = !allToolResults && !isContinueReminder
                        allToolResults || isContinueReminder || isUnansweredUserTurn
                    }
                    LLMMessage.Role.ASSISTANT -> {
                        lastEntry.contentParts.any { it is AgentContentPart.ToolUse }
                    }
                    else -> false
                }
                if (isInterrupted && !nmLastUserReferenceEdit()) {
                    // [T-android-group-pause-badge-restamp] This is a
                    // RE-DETECTION of an interruption that already happened
                    // (possibly days ago) — the persisted tail still looks
                    // unfinished. It is NOT a new entry into the paused state,
                    // so the badge must keep its original entry timestamp;
                    // otherwise merely opening or cold-start scanning an old
                    // chat resets the group card's 24h freshness window and a
                    // long-stale pause flags its group forever. Raised BEFORE
                    // the assignment (the collector runs asynchronously — see
                    // the field's doc) and consumed by the collector, not here.
                    markRedetectingInterruptedTail()
                    _canResume.value = true
                    // Name the shape, not just the role: Case D (reply-less
                    // user tail) is the one that used to be invisible, so a
                    // field log has to be able to tell it from A/C.
                    val shape = when {
                        lastEntry.role == LLMMessage.Role.ASSISTANT -> "B/assistant-toolUse"
                        lastEntry.contentParts.isNotEmpty() &&
                            lastEntry.contentParts.all { it is AgentContentPart.ToolResult } -> "A/toolResult-tail"
                        lastEntry.contentParts.size == 1 &&
                            (lastEntry.contentParts.first() as? AgentContentPart.Text)?.text
                                ?.contains("The user stopped the previous response") == true -> "C/continue-reminder"
                        else -> "D/unanswered-user-turn"
                    }
                    Log.i(TAG, "loadSession: detected interrupted agent loop, canResume=true (lastRole=${lastEntry.role} shape=$shape)")
                }
            }
            } finally {
                // T201: open the gate even on early `return@launch` (draft path,
                // missing-session path) and on exception, so the init-time
                // config.collect can never deadlock waiting for us.
                sessionLoaded.value = true
                // [T-HANG-DIAG] total time spent in loadSession from ENTER to
                // either successful completion or early return. tHangDiagStart
                // was captured just inside `try` so this covers the whole
                // body the user perceives as "loading".
                println(
                    "[T-HANG-DIAG] loadSession EXIT session=$sessionId " +
                        "totalMs=${System.currentTimeMillis() - tHangDiagStart}",
                )
                com.openminis.app.diagnostics.PerfLongCtx.step(
                    sessionId,
                    "loadSession.exit",
                    "totalMs=${System.currentTimeMillis() - tHangDiagStart}",
                )
            }
        }
    }

    /**
     * Mark every non-system UI message that falls before [marker]'s boundary
     * as [ChatMessage.isCompactedHistory]. Mirrors iOS Phase 2.5 boundary
     * resolution (AIChatViewModel.swift:3380-3411) but with one improvement
     * over iOS for the compactAll case:
     *
     *   1) `firstKeptMessageId` — first kept message (divider goes BEFORE it)
     *   2) `boundaryMessageId`  — legacy alias of firstKeptMessageId
     *   3) Both null → compactAll. iOS naively places the divider at the end
     *      and grays every loaded UI message, which incorrectly gray-scales
     *      messages persisted AFTER the marker (e.g. follow-up turns sent
     *      between compact and reload). We instead use
     *      `lastCompactedMessageId` to find the last message included in the
     *      compacted range — anything after it stays active. The divider is
     *      placed immediately after that boundary.
     */
    /**
     * Phase 2.5 marker restore (Android port of iOS
     * AIChatViewModel+Persistence.swift:236+).
     *
     * Resolution order (mirrors iOS exactly):
     *   1. v2 marker (`version >= 2`) — use `lastCompactedMessageId`
     *      via sourceDbIds range → divider AFTER that UI row
     *   2. v1 compactAll-shape (firstKept/boundary both null,
     *      lcmId set) — same as 1
     *   3. v1 compactBefore (firstKeptMessageId / boundaryMessageId
     *      set) — divider BEFORE that boundary row
     *   4. **createdAt self-heal** — find the last raw with
     *      `createdAt < marker.createdAt` whose id is still in
     *      agentHistory, use it as the new anchor, REWRITE the
     *      marker as v2 + write back to DB. Next load takes the
     *      v2 fast path (no heal needed).
     *   5. Final fallback — insert divider at idx=0, gray NOTHING.
     *      This deliberately differs from the pre-T-compact-v2
     *      behaviour of "divider at bottom, gray everything" which
     *      grayed newly-sent messages on every reload (the
     *      user-reported "divider at top, new messages keep
     *      turning gray" symptom).
     *
     * Suspending because the self-heal path writes back through
     * the DAO. Caller (loadSession) is already on a coroutine.
     */
    private suspend fun applyCompactMarkerGraying(
        messages: List<ChatMessage>,
        marker: com.openminis.app.data.db.CompactMarkerEntity,
        rawMessages: List<com.openminis.app.data.db.MessageEntity>,
        historyDbIds: Set<String>,
    ): List<ChatMessage> {
        // Some legacy rows have empty-string boundaries instead of NULL —
        // treat both as "no boundary" so the compactAll path below kicks in.
        val firstKeptId = (marker.firstKeptMessageId?.takeIf { it.isNotEmpty() })
            ?: (marker.boundaryMessageId?.takeIf { it.isNotEmpty() })
        val lcmId = marker.lastCompactedMessageId?.takeIf { it.isNotEmpty() }

        // ─── Resolve insertIdx ────────────────────────────────────────
        //
        // insertIdx semantics: messages[0 until insertIdx] become grayed
        // (isCompactedHistory=true); the divider sits at insertIdx;
        // messages[insertIdx..] stay active.
        //
        // Special value -1 → "unresolved": skip the rewrite below and
        // return the messages untouched with no divider (the marker is
        // effectively invisible until the user reverts or self-heals).
        // Used when even createdAt fallback fails — better to show no
        // divider than to incorrectly gray live messages.
        var insertIdx = -1
        var healedMarker: com.openminis.app.data.db.CompactMarkerEntity? = null

        // Helper: locate the UI message whose sourceDbIds (or id) contains
        // the given dbId. Matches iOS uiIndexForAnchorRaw, which scans by
        // sourceSortOrder range; Android's equivalent is sourceDbIds.
        fun uiIdxForDbId(dbId: String): Int =
            messages.indexOfLast { msg -> dbId in msg.sourceDbIds || msg.id == dbId }

        if (firstKeptId == null) {
            // v2 OR v1 compactAll-shape — anchored by lcmId.
            val lcmIdx = lcmId?.let { uiIdxForDbId(it) } ?: -1
            if (lcmIdx >= 0) {
                // Happy path: lcmId resolves directly. Divider AFTER anchor.
                insertIdx = lcmIdx + 1
            } else {
                // lcmId missing or orphaned. Try createdAt self-heal.
                val heal = anchorByCreatedAt(rawMessages, marker.createdAt, historyDbIds)
                val healUiIdx = heal?.let { uiIdxForDbId(it.id) } ?: -1
                if (heal != null && healUiIdx >= 0) {
                    insertIdx = healUiIdx + 1
                    healedMarker = rewriteMarkerForHeal(marker, heal, rawMessages.lastOrNull())
                    AppLogger.warning(
                        TAG,
                        "[Compact] Phase2.5 self-heal: orphaned lcmId=${lcmId?.take(8) ?: "nil"} " +
                            "→ newAnchor=${heal.id.take(8)} (createdAt=${heal.createdAt}) " +
                            "→ uiIdx=$healUiIdx insertIdx=$insertIdx",
                    )
                } else {
                    // Even createdAt heal failed. Place divider at top
                    // with NO graying — this is iOS's "insertIdx=0, no
                    // gray" branch (Persistence.swift:350-351). The
                    // pre-T-compact-v2 behaviour of "cutoff = lastIndex,
                    // gray everything" produced the user-reported bug:
                    // every new message also fell within [0..cutoff]
                    // and was repeatedly grayed on each reload.
                    insertIdx = 0
                    AppLogger.warning(
                        TAG,
                        "[Compact] Phase2.5 unresolved (heal failed): marker.id=${marker.id.take(8)} " +
                            "lcmId=${lcmId?.take(8) ?: "nil"} — divider at top, no graying",
                    )
                }
            }
        } else {
            // v1 compactBefore — anchored by firstKeptId. Divider BEFORE
            // the boundary; boundary is the first active message.
            val bIdx = messages.indexOfFirst { msg ->
                firstKeptId in msg.sourceDbIds || msg.id == firstKeptId
            }
            if (bIdx >= 0) {
                insertIdx = bIdx
            } else {
                // Boundary deleted / orphaned. Try createdAt self-heal —
                // same path as compactAll, then divider AFTER the healed
                // anchor (treating this as an upgrade to v2 compactAll
                // semantics).
                val heal = anchorByCreatedAt(rawMessages, marker.createdAt, historyDbIds)
                val healUiIdx = heal?.let { uiIdxForDbId(it.id) } ?: -1
                if (heal != null && healUiIdx >= 0) {
                    insertIdx = healUiIdx + 1
                    healedMarker = rewriteMarkerForHeal(marker, heal, rawMessages.lastOrNull())
                    AppLogger.warning(
                        TAG,
                        "[Compact] Phase2.5 v1→v2 heal: firstKeptId=${firstKeptId.take(8)} orphaned " +
                            "→ newAnchor=${heal.id.take(8)} → uiIdx=$healUiIdx",
                    )
                } else {
                    insertIdx = 0
                    AppLogger.warning(
                        TAG,
                        "[Compact] Phase2.5 v1 unresolved (heal failed): firstKeptId=${firstKeptId.take(8)} — " +
                            "divider at top, no graying",
                    )
                }
            }
        }

        // ─── Persist healed marker (if any) ───────────────────────────
        //
        // Run BEFORE building the UI list so a future loadSession() picks
        // up the v2 fast path. Failure here is non-fatal — UI still
        // renders against the in-memory healed pointer.
        if (healedMarker != null) {
            runCatching { chatRepository.dao.updateCompactMarker(healedMarker) }
                // nanoMuse: database errors may include stored text or paths.
                .onFailure { nmLogPrivateFailure("updateCompactMarker (self-heal) failed", it) }
            // Refresh in-memory cache so effectiveAgentHistory and the
            // next compact pass see the upgraded marker. The caller
            // (loadSession) sets _cachedLatestMarker = marker BEFORE
            // calling us, so overwrite with the healed one now.
            _cachedLatestMarker = healedMarker
            _compactSummary.value = healedMarker.summary
        }

        // ─── Apply graying ────────────────────────────────────────────
        val grayed: List<ChatMessage> = if (insertIdx <= 0) {
            // No graying — either explicit no-gray branch or boundary at
            // index 0 (nothing to gray).
            messages
        } else {
            messages.mapIndexed { idx, msg ->
                if (idx >= insertIdx) msg
                else if (msg.role == "system") msg
                else if (msg.isCompactedHistory) msg
                else msg.copy(isCompactedHistory = true)
            }
        }

        // ─── Insert divider row ───────────────────────────────────────
        // T126-marker: match iOS `"\(insertIdx) messages compacted"`
        // (AIChatViewModel.swift:3432). Count = number of UI bubbles
        // above the divider, not marker.compactedCount (which counts raw
        // agentHistory entries — tool_use/tool_result pairs that never
        // appear as their own UI bubble).
        val compactedUICount = (0 until insertIdx.coerceIn(0, grayed.size))
            .count { grayed[it].role != "system" }
        val dividerLabel = "$compactedUICount messages compacted"
        val markerForDivider = healedMarker ?: marker
        val dividerBlock = AssistantBlock(
            id = "compact-divider-${markerForDivider.id}",
            kind = "info",
            content = dividerLabel,
            toolName = "compact",
            toolArgs = markerForDivider.summary,
        )
        val dividerMsg = ChatMessage(
            id = "compact-divider-msg-${markerForDivider.id}",
            role = "system",
            content = "",
            toolBlocks = listOf(dividerBlock),
        )
        val withDivider = grayed.toMutableList()
        withDivider.add(insertIdx.coerceIn(0, withDivider.size), dividerMsg)
        return withDivider
    }

    /**
     * createdAt self-heal: return the LAST raw message whose
     * `createdAt < markerCreatedAt` AND whose id is still represented in
     * agentHistory (filtered via [historyDbIds]). When [historyDbIds] is
     * empty (no dbIds collected — unusual), the filter degrades to "just
     * the createdAt predicate" so we still recover SOMETHING.
     *
     * Mirrors iOS AIChatViewModel+Compaction.swift:125.
     */
    private fun anchorByCreatedAt(
        rawMessages: List<com.openminis.app.data.db.MessageEntity>,
        markerCreatedAt: Long,
        historyDbIds: Set<String>,
    ): com.openminis.app.data.db.MessageEntity? {
        return rawMessages.lastOrNull { raw ->
            raw.createdAt < markerCreatedAt &&
                (historyDbIds.isEmpty() || raw.id in historyDbIds)
        }
    }

    /**
     * Build a healed v2 marker that preserves identity (id, sessionId,
     * summary, createdAt, compactedCount) but swaps `lastCompactedMessageId`
     * to the recomputed anchor, zeroes legacy fields, and bumps `version`
     * to 2. Future loads resolve through the corrected lcmId directly
     * without re-running the createdAt fallback.
     *
     * Mirrors iOS AIChatViewModel+Compaction.swift:150.
     */
    private fun rewriteMarkerForHeal(
        original: com.openminis.app.data.db.CompactMarkerEntity,
        newAnchor: com.openminis.app.data.db.MessageEntity,
        lastRaw: com.openminis.app.data.db.MessageEntity?,
    ): com.openminis.app.data.db.CompactMarkerEntity {
        // Legacy sort-order fallback writes a past-end sentinel so any
        // hypothetical v1 reader sees "everything compacted, nothing
        // kept" (graceful degradation, no overlap with live tail).
        // Android's MessageEntity doesn't carry a sortOrder column —
        // use Int.MAX_VALUE like the original compactAll write path.
        return original.copy(
            firstKeptSortOrder = Int.MAX_VALUE,
            boundaryMessageId = null,
            firstKeptMessageId = null,
            lastCompactedMessageId = newAnchor.id,
            uiBoundarySortOrder = null,
            version = 2,
        )
    }

    /** Restore a previously successful automatic route without losing the preferred group. */
    private fun restoreAutomaticOutsideGroup(groupId: String, entryId: String): Boolean {
        if (com.openminis.app.BuildConfig.APPLICATION_ID != "ai.tama.assistant.tamav2test" ||
            !AutoModelStore.enabled(context)) return false
        val config = providerRepository.config.value
        val group = config.modelGroups.find { it.id == groupId } ?: return false
        if (entryId in group.memberEntryIds) return false
        val entry = config.modelEntries.find { it.id == entryId } ?: return false
        // nanoMuse: an old automatic chat binding cannot restore an image generator.
        if (ai.tama.media.AgnesImages.imageOnlyInTest(entry.model.id)) return false
        val instance = config.instances.find { it.id == entry.providerInstanceId } ?: return false
        // nanoMuse: the main chat dispatch can re-use an already proven exact text route
        // without the blanket cost opt-in. If proof expired, leave it to the turn router.
        if (!ai.tama.router.AutomaticCostGuard.permits(context) &&
            !providerRepository.tamaDocumentedChatAllowed(instance, entry.model.id)) return false
        if (!ai.tama.router.GroupFallback.eligible(entry.isHidden, instance.isEnabled,
                instance.providerType.isUsable, providerRepository.hasAnyCredential(instance),
                AutoModelStore.approved(context, AutoModelStore.identity(entry, instance)))) return false
        val client = runCatching {
            nmCreateProvider(instance, providerRepository.usableApiKey(instance).orEmpty(), entry.model)
        }.getOrNull() ?: return false
        currentProvider = client
        currentModel = entry.model
        _activeEntryId.value = entry.id
        _modelName.value = entry.model.displayName
        _providerName.value = instance.label.ifEmpty { entry.model.provider }
        _selectedGroupName.value = group.name
        return true
    }

    /** Restore provider state from a JSON binding string. Returns true if successfully resolved. */
    private fun restoreFromBinding(bindingJson: String?): Boolean {
        bindingJson ?: return false
        return try {
            val obj = org.json.JSONObject(bindingJson)
            when (obj.optString("type")) {
                "group" -> {
                    val groupId = obj.optString("groupId").takeIf { it.isNotEmpty() } ?: return false
                    val lastEntryId = obj.optString("lastEntryId").takeIf { it.isNotEmpty() }
                    val parallel = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"
                    val outside = parallel && obj.optBoolean("autoFallback", false) && lastEntryId != null &&
                        restoreAutomaticOutsideGroup(groupId, lastEntryId)
                    val resolved = outside || resolveProviderFromGroup(groupId, lastEntryId)
                    if (resolved) {
                        _selectedGroupId.value = groupId
                        if (parallel) {
                            val group = providerRepository.group(groupId)
                            val chatMembers = group?.memberEntryIds.orEmpty().filter { id ->
                                providerRepository.config.value.modelEntries.any {
                                    it.id == id && !ai.tama.media.AgnesImages.imageOnlyInTest(it.model.id)
                                }
                            }
                            nmPreferredAutoEntryId = obj.optString("preferredEntryId").takeIf { it in chatMembers }
                                ?: _activeEntryId.value?.takeIf { it in chatMembers } ?: chatMembers.firstOrNull()
                        }
                    }
                    resolved
                }
                "entry" -> {
                    val entryId = obj.optString("entryId").takeIf { it.isNotEmpty() } ?: return false
                    val entry = providerRepository.config.value.modelEntries.find { it.id == entryId } ?: return false
                    // nanoMuse: fall through to the normal chat defaults without rewriting the saved pin.
                    if (ai.tama.media.AgnesImages.imageOnlyInTest(entry.model.id)) return false
                    val instance = providerRepository.instance(entry.providerInstanceId) ?: return false
                    // [T-android-group-resolve-skip-uncredentialed] An explicit
                    // entry pin on an OAuth provider must restore too.
                    if (!providerRepository.hasAnyCredential(instance)) return false
                    // nanoMuse: a pin on a provider that is switched off falls back to the
                    // default, as a group binding does; the Cloud instance switched off in
                    // Settings › Models must not answer a chat that once pinned one of its models.
                    if (!instance.isEnabled) return false
                    val apiKey = providerRepository.usableApiKey(instance) ?: ""
                    currentModel = entry.model
                    _modelName.value = entry.model.displayName
                    _providerName.value = instance.label.ifEmpty { entry.model.provider }
                    _selectedGroupId.value = null
                    _selectedGroupName.value = ""
                    _activeEntryId.value = entry.id
                    if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test") {
                        nmPreferredAutoEntryId = entry.id
                    }
                    currentProvider = nmCreateProvider(instance, apiKey, entry.model)
                    true
                }
                else -> false
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun resolveProviderFromGroup(groupId: String, preferredEntryId: String? = null): Boolean {
        val group = providerRepository.group(groupId) ?: return false
        // [T-android-group-resolve-skip-uncredentialed] FILTER FIRST, THEN
        // PICK — mirroring iOS `ModelGroupRouter.resolve`.
        //
        // This used to take `enabledMemberEntries.first()` and only THEN check
        // the credential, bailing out of the whole group with `?: return false`
        // when that one member had none. So a group whose first member sat on a
        // provider without a credential resolved to nothing at all, even when
        // later members were perfectly usable — and the caller fell through to
        // the new-chat default chain, which picks by "most recently added
        // provider" and therefore landed on a model that was not in the group
        // the user had selected (field report: a group of Claude+GPT entries
        // resolving to an unrelated self-hosted model on every new chat).
        //
        // The same repo already got this right one layer down:
        // buildFallbackProviders skips an uncredentialed member with
        // `?: continue`. Selection and fallback now agree.
        //
        // Note availableMemberEntries also drops HIDDEN entries, matching iOS.
        // enabledMemberEntries (still used by the settings UI) deliberately
        // does not — "switched on" is the right question there, "usable right
        // now" is the right question here.
        // nanoMuse: older mixed groups can keep their settings, but chat only uses chat entries.
        val available = providerRepository.availableMemberEntries(group)
            .filterNot { ai.tama.media.AgnesImages.imageOnlyInTest(it.model.id) }
        if (available.isEmpty()) return false

        // preferredEntryId comes from a prior session binding ("user picked
        // this entry inside the group last time"). Honor it only if it is
        // still available; otherwise fall through to the strategy so the
        // session can still proceed on a now-degraded group.
        val targetEntry = available.firstOrNull { it.id == preferredEntryId }
            ?: when (group.strategy) {
                // [T-android-group-resolve-skip-uncredentialed] Honor the
                // group's routing strategy, which initial selection previously
                // ignored entirely — loadBalance silently behaved as fallback.
                // Hashing the session id keeps the choice STABLE for a given
                // session (re-entering it must not reshuffle the model) while
                // spreading distinct sessions across members, matching iOS.
                RoutingStrategy.loadBalance ->
                    available[
                        Math.floorMod(
                            realSessionId.ifEmpty { sessionId }.hashCode(),
                            available.size,
                        ),
                    ]
                RoutingStrategy.fallback -> available.first()
            }

        val instance = providerRepository.instance(targetEntry.providerInstanceId) ?: return false
        // Non-null by construction: availableMemberEntries already required a
        // credential. An OAuth instance has no API key to pass — the factory
        // reads its token from storage — so "" is the correct argument there.
        val apiKey = providerRepository.usableApiKey(instance) ?: ""

        currentModel = targetEntry.model
        _modelName.value = targetEntry.model.displayName
        _providerName.value = instance.label.ifEmpty { targetEntry.model.provider }
        _selectedGroupName.value = group.name
        _activeEntryId.value = targetEntry.id
        currentProvider = nmCreateProvider(instance, apiKey, targetEntry.model)
        return true
    }

    fun selectGroup(groupId: String) {
        _selectedGroupId.value = groupId
        _selectedGroupName.value = providerRepository.group(groupId)?.name ?: ""
        val resolved = resolveProviderFromGroup(groupId)
        if (resolved) {
            nmPreferredAutoEntryId = _activeEntryId.value
            persistBinding("""{"type":"group","groupId":"$groupId"}""")
            applyGroupSessionDefaults(groupId)
        }
    }

    /** Select a specific entry within a group (keeps group selected). */
    fun selectGroupEntry(groupId: String, entryId: String) {
        // nanoMuse: do not swap a tap on an old image entry for a different chat route.
        if (nmBlockAgnesImageAsChat(providerRepository.config.value.modelEntries.find { it.id == entryId }?.model)) return
        _selectedGroupId.value = groupId
        _selectedGroupName.value = providerRepository.group(groupId)?.name ?: ""
        val resolved = resolveProviderFromGroup(groupId, entryId)
        if (resolved) {
            nmPreferredAutoEntryId = _activeEntryId.value
            persistBinding("""{"type":"group","groupId":"$groupId","lastEntryId":"$entryId"}""")
            applyGroupSessionDefaults(groupId)
            // [T-newchat-default-model-fallback-android] Record the actually-
            // resolved active entry as last-used (resolveProviderFromGroup may
            // fall back off a disabled member, so _activeEntryId is the truth).
            _activeEntryId.value?.let { providerRepository.lastUsedEntryId = it }
        }
    }

    /**
     * T312: mirrors iOS `AIChatViewModel.applyGroupSessionDefaults`.
     * When a session newly binds to a group (user picks the group, or a
     * draft session resolves the default group), copy the group's
     * `defaultThinkingLevel` into the session's persisted thinking_override.
     * Context limit is in-memory only on iOS; Android has no equivalent
     * runtime field yet, so we only handle thinking level here.
     *
     * Skips when the group has no default override (null) — leaves the
     * session's existing override untouched so manual user choices on a
     * pre-bound chat aren't clobbered by a later group re-select that
     * happens to land on the same default state.
     */
    private fun applyGroupSessionDefaults(groupId: String) {
        val group = providerRepository.group(groupId) ?: return
        val level = group.defaultThinkingLevel ?: return
        if (_thinkingLevel.value == level) return
        _thinkingLevel.value = level
        viewModelScope.launch {
            val sid = ensureSession()
            chatRepository.dao.updateThinkingOverride(sid, level.name)
        }
    }

    /**
     * [T-newchat-default-model-fallback-android] Resolve and apply the default
     * model for a NEW chat when no default group produced a model. Fallback
     * chain tiers 2→3 (tier 1, the default group, is handled by the caller
     * before this runs):
     *
     *   2) last-used model — the entry the user last actively selected / used,
     *      if it still exists, is visible, and its provider is enabled.
     *   3) newest provider's newest text-output model — the final catch-all so
     *      a first-ever chat with providers but no group/last-used still gets a
     *      sensible, text-capable default (image/audio-only models excluded).
     *
     * Sets currentModel / currentProvider / the name + activeEntry state flows.
     * Returns true when a model was applied. Mirrors iOS #636. The legacy
     * behaviour here was `allVisibleEntries().firstOrNull()` (the FIRST entry),
     * which ignored both last-used and add-order — replaced by this chain.
     */
    private fun applyNewChatDefaultModel(): Boolean {
        val entry = providerRepository.lastUsedVisibleEntry()?.takeUnless { ai.tama.media.AgnesImages.imageOnlyInTest(it.model.id) }
            ?: providerRepository.newestProviderNewestTextEntry()
            ?: return false
        val instance = providerRepository.instance(entry.providerInstanceId) ?: return false
        currentModel = entry.model
        _modelName.value = entry.model.displayName
        _activeEntryId.value = entry.id
        _providerName.value = instance.label.ifEmpty { entry.model.provider }
        // [T-android-group-resolve-skip-uncredentialed] Build the provider for
        // an OAuth instance too — otherwise this tier set the model name in the
        // UI but left currentProvider null, and the first send failed.
        if (providerRepository.hasAnyCredential(instance)) {
            val apiKey = providerRepository.usableApiKey(instance) ?: ""
            currentProvider = nmCreateProvider(instance, apiKey, entry.model)
        }
        return true
    }

    private fun nmBlockAgnesImageAsChat(model: LLMModel?): Boolean {
        if (!ai.tama.media.AgnesImages.imageOnlyInTest(model?.id)) return false
        _error.value = context.getString(R.string.nm_agnes_image_not_chat)
        return true
    }

    /** Select a specific model entry (bypasses group selection). */
    fun selectEntry(entryId: String) {
        val config = providerRepository.config.value
        val entry = config.modelEntries.find { it.id == entryId } ?: return
        if (nmBlockAgnesImageAsChat(entry.model)) return
        val instance = providerRepository.instance(entry.providerInstanceId) ?: return
        // [T-android-group-resolve-skip-uncredentialed] The user explicitly
        // tapped this model; refusing it because the API-key slot is empty
        // made OAuth models unselectable from the picker.
        if (!providerRepository.hasAnyCredential(instance)) return
        val apiKey = providerRepository.usableApiKey(instance) ?: ""

        currentModel = entry.model
        _modelName.value = entry.model.displayName
        _providerName.value = instance.label.ifEmpty { entry.model.provider }
        _selectedGroupId.value = null
        _selectedGroupName.value = ""
        _activeEntryId.value = entry.id
        nmPreferredAutoEntryId = entry.id
        currentProvider = nmCreateProvider(instance, apiKey, entry.model)
        persistBinding("""{"type":"entry","entryId":"$entryId"}""")
        // [T-newchat-default-model-fallback-android] Remember this as the
        // global last-used model so the NEXT new chat (when no default group
        // is set) defaults back to it. Tier 2 of the new-chat fallback chain.
        providerRepository.lastUsedEntryId = entryId
    }

    /** Persist the model binding to the DB session (no-op for draft sessions). */
    private fun persistBinding(bindingJson: String) {
        val sid = realSessionId.takeIf { it.isNotEmpty() } ?: return
        val modelId = currentModel?.id ?: return
        // nanoMuse: register the parallel write now, rather than when a launched coroutine runs.
        if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test") {
            chatRepository.nmEnqueueSessionBinding(sid, bindingJson, modelId).invokeOnCompletion { error ->
                if (error != null && error !is CancellationException) Log.w(TAG, "Model selection could not be saved")
            }
        } else viewModelScope.launch {
            chatRepository.updateSessionBinding(sid, bindingJson, modelId)
        }
    }

    private fun findModelEntry(modelId: String) =
        // nanoMuse: the legacy model_id column can still refer to a generator.
        providerRepository.allVisibleEntries().find { it.model.id == modelId && !ai.tama.media.AgnesImages.imageOnlyInTest(modelId) }

    /**
     * Build the ordered list of fallback providers for the current group,
     * starting AFTER the primary provider in the member list and cycling around.
     * This ensures that models already tried (before the primary) are at the end,
     * not the beginning — so retry doesn't re-trigger the same fallback chain.
     */
    /**
     * [T-android-fallback-entry-identity] A fallback candidate, carrying the
     * ENTRY it was built from.
     *
     * The entry id is the only unambiguous identity: two different provider
     * instances can expose the SAME `model.id` (observed in the field:
     * `deepseek-v4-flash` exists under both "DeekSeak" — api.deepseek.com — and
     * "Bailian OpenAI" — dashscope.aliyuncs.com). Recovering the entry after the
     * fact by matching `model.id` therefore picks whichever entry happens to
     * come first in `modelEntries`, which is not necessarily the one that served
     * the request.
     */
    private data class FallbackCandidate(
        val provider: LLMProvider,
        val entryId: String,
        // nanoMuse: these snapshots are populated only for the parallel build.
        val groupId: String? = null,
        val accountVersion: Long? = null,
        val ownKeyFallback: Boolean = false,
    )

    private fun buildFallbackProviders(primaryProvider: LLMProvider): List<FallbackCandidate> {
        val groupId = _selectedGroupId.value ?: return emptyList()
        val config = providerRepository.config.value
        val group = config.modelGroups.find { it.id == groupId } ?: return emptyList()
        val members = group.memberEntryIds
        // Find current provider's position in the group.
        // [T-android-fallback-entry-identity] Prefer the ACTIVE ENTRY id — the
        // model-id match below is ambiguous when two instances share a model id
        // and would anchor the cycle at the wrong member.
        val activeEntry = _activeEntryId.value
        val currentIdx = members.indexOfFirst { it == activeEntry }.takeIf { it >= 0 }
            ?: members.indexOfFirst { entryId ->
                config.modelEntries.find { it.id == entryId }?.model?.id == primaryProvider.model.id
            }
        val result = mutableListOf<FallbackCandidate>()
        val parallelTest = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"
        val ownKeyFallback = parallelTest && nmOwnKeyFallbackTurn(primaryProvider)
        val legacyOrder = (1 until members.size).map { offset ->
            val idx = if (currentIdx >= 0) (currentIdx + offset) % members.size else offset
            members[idx]
        }
        val orderedIds = if (parallelTest) {
            // nanoMuse: use entry identity, not model ID, even when the active entry
            // is outside the group. Every candidate still requires cost consent below.
            ai.tama.router.GroupFallback.candidates(members, activeEntry)
        } else legacyOrder
        for (entryId in orderedIds) {
            val entry = config.modelEntries.find { it.id == entryId } ?: continue
            if (ai.tama.media.AgnesImages.imageOnlyInTest(entry.model.id)) continue
            val instance = config.instances.find { it.id == entry.providerInstanceId } ?: continue
            // Credential test via hasAnyCredential also preserves OAuth members.
            val credentialed = providerRepository.hasAnyCredential(instance)
            if (parallelTest) {
                // nanoMuse: membership in a group is not permission to incur an
                // unknown or paid charge. The existing confirmation is per route.
                val approved = AutoModelStore.approved(context, AutoModelStore.identity(entry, instance))
                if (!ai.tama.router.GroupFallback.eligible(entry.isHidden, instance.isEnabled,
                        instance.providerType.isUsable, credentialed, approved) ||
                    !ai.tama.router.AutomaticCostGuard.permits(context)) continue
            } else if (!instance.isEnabled || !credentialed) continue
            if (ownKeyFallback && !nmOwnKeyRecipientAllowed(instance)) continue
            val accountVersion = if (parallelTest) AutoModelRuntime.accountVersion(instance.id) else null
            val apiKey = providerRepository.usableApiKey(instance) ?: ""
            val p = try {
                nmCreateProvider(instance, apiKey, entry.model)
            } catch (_: Exception) { continue }
            result.add(FallbackCandidate(provider = p, entryId = entry.id,
                groupId = if (parallelTest) groupId else null, accountVersion = accountVersion, ownKeyFallback = ownKeyFallback))
        }
        return result
    }

    // nanoMuse: skip an unconfirmed recipient rather than retrying the same key elsewhere.
    private fun nmOwnKeyRecipientAllowed(instance: ProviderInstance): Boolean {
        val key = providerRepository.tamaOwnApiKey(instance) ?: return true
        val base = if (instance.azureMode) instance.customBaseURL else ai.tama.providers.ProviderEndpoints.factoryBase(
            instance.providerType, instance.customBaseURL, instance.appendV1Suffix,
        )
        return ai.tama.providers.KeyDestinationGuard.permits(key, base)
    }

    private fun nmOwnKeyFallbackTurn(client: LLMProvider): Boolean =
        this.currentProvider === client && nmOwnClients[client] != null // no one-shot or Cloud retry

    /** Learn only from a response bound to the same saved account and recipient. */
    private suspend fun nmLearnZeroSpendLimit(
        client: LLMProvider, accountVersion: Long?, reach: io.github.nanomuse.net.ProviderReach.Reach?,
    ): Boolean {
        if (accountVersion == null || !ai.tama.net.OpenRouterSpendLimit.keyLimitIsZero(reach) ||
            currentProvider !== client) return false
        val entry = providerRepository.config.value.modelEntries.find { it.id == _activeEntryId.value } ?: return false
        val instance = providerRepository.instance(entry.providerInstanceId) ?: return false
        if (nmRouteFingerprint(client) != AutoModelStore.historyFingerprint(context, instance) ||
            !providerRepository.tamaRecordZeroSpendLimit(instance.id, accountVersion)) return false
        // Metadata only. Try already approved free routes after getting the right list.
        if (providerRepository.tamaEligibleFreeModelIds(instance.id) == null) providerRepository.refreshModels(instance)
        return true
    }

    /** A group can be edited while a failed request is waiting to retry. */
    private fun nmFallbackStillEligible(candidate: FallbackCandidate, requireFree: Boolean = false): Boolean {
        // nanoMuse: a previously approved group member is not price evidence;
        // the person may also have restored the automatic-cost guard meanwhile.
        if (!ai.tama.router.AutomaticCostGuard.permits(context)) return false
        val config = providerRepository.config.value
        val groupId = _selectedGroupId.value ?: return false
        if (candidate.groupId != groupId) return false
        val group = config.modelGroups.find { it.id == groupId } ?: return false
        val entry = config.modelEntries.find { it.id == candidate.entryId } ?: return false
        val instance = config.instances.find { it.id == entry.providerInstanceId } ?: return false
        if (!providerRepository.tamaAllowsChatModel(instance, entry.model.id, requireFree) ||
            (candidate.ownKeyFallback && !nmOwnKeyRecipientAllowed(instance))) return false
        return ai.tama.router.GroupFallback.eligible(
            hidden = entry.isHidden,
            enabled = instance.isEnabled,
            usable = instance.providerType.isUsable,
            credentialed = providerRepository.hasAnyCredential(instance),
            authorized = AutoModelStore.approved(context, AutoModelStore.identity(entry, instance)),
            stillMember = entry.id in group.memberEntryIds,
            sameModel = entry.model == candidate.provider.model,
            sameRoute = nmRouteFingerprint(candidate.provider) == AutoModelStore.historyFingerprint(context, instance),
            sameAccount = candidate.accountVersion == AutoModelRuntime.accountVersion(instance.id),
        )
    }

    /**
     * Group members that fallback skipped (disabled instance / missing
     * credential / hidden entry), with reasons. Mirrors iOS
     * ModelGroupRouter.unavailableMembers: when fallback exhausts, the user
     * needs to know WHY the other group members never got tried — e.g. the
     * Claude subscription was logged out, so every Anthropic entry was
     * silently filtered and fallback kept cycling OpenAI-only.
     */
    private fun unavailableGroupMembers(): List<String> {
        val groupId = _selectedGroupId.value ?: return emptyList()
        val config = providerRepository.config.value
        val group = config.modelGroups.find { it.id == groupId } ?: return emptyList()
        val result = mutableListOf<String>()
        for (entryId in group.memberEntryIds) {
            val entry = config.modelEntries.find { it.id == entryId } ?: continue
            val instance = config.instances.find { it.id == entry.providerInstanceId } ?: continue
            val label = instance.label.ifEmpty { entry.model.provider }
            val reason = when {
                entry.isHidden -> "Hidden"
                !instance.isEnabled -> "Disabled"
                // [T-android-group-resolve-skip-uncredentialed] Must match the
                // routing filter, or a provider the user IS signed into gets
                // reported as "Not logged in".
                !providerRepository.hasAnyCredential(instance) -> "Not logged in"
                // nanoMuse: explain why the parallel fallback skipped a configured member.
                com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test" &&
                    !AutoModelStore.approved(context, AutoModelStore.identity(entry, instance)) ->
                    context.getString(R.string.nm_auto_reason_consent)
                com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test" &&
                    !ai.tama.router.AutomaticCostGuard.permits(context) ->
                    context.getString(R.string.nm_auto_reason_unverified_cost)
                else -> continue
            }
            result.add("⚠️ ${entry.model.displayName} ($label): $reason")
        }
        return result
    }

    private fun resolveNextFallbackProvider(): LLMProvider? {
        val groupId = _selectedGroupId.value ?: return null
        val group = providerRepository.group(groupId) ?: return null
        val currentEntryId = _activeEntryId.value ?: return null
        val currentIdx = group.memberEntryIds.indexOf(currentEntryId)
        if (currentIdx < 0) return null

        val config = providerRepository.config.value
        // Try next entries in the group
        for (i in 1 until group.memberEntryIds.size) {
            val nextIdx = (currentIdx + i) % group.memberEntryIds.size
            val entryId = group.memberEntryIds[nextIdx]
            val entry = config.modelEntries.find { it.id == entryId } ?: continue
            val instance = providerRepository.instance(entry.providerInstanceId) ?: continue
            // [T-disabled-provider-via-group-android] Skip disabled
            // providers when walking the group's fallback chain so a
            // disabled provider sitting after the current entry doesn't
            // get picked up. buildFallbackProviders already does this; the
            // single-step variant here had the same bug.
            if (!instance.isEnabled) continue
            // [T-android-group-resolve-skip-uncredentialed] Same credential
            // notion as buildFallbackProviders — OAuth members belong in the
            // single-step chain too.
            if (!providerRepository.hasAnyCredential(instance)) continue
            val apiKey = providerRepository.usableApiKey(instance) ?: ""

            currentModel = entry.model
            _modelName.value = entry.model.displayName
            _activeEntryId.value = entry.id
            val provider = nmCreateProvider(instance, apiKey, entry.model)
            currentProvider = provider
            return provider
        }
        return null
    }

    // [T-android-split-chat] addAttachment / removeAttachment / clearAttachments
    // moved to ChatViewModelUiStateExt.kt (extension functions).

    /**
     * T137: Wipe in-memory and on-disk message state for the current session
     * without touching the session's chat files (workspace/, attachments/,
     * offloads/). Mirrors iOS [AIChatViewModel.clearChat] — same surface area,
     * same "files survive" guarantee.
     *
     * Cancels any in-flight stream first so the UI doesn't race the wipe.
     */
    fun clearChat() {
        if (_isStreaming.value) cancelStream()
        val sid = activeSessionId
        // End both kinds of session approval before erasing the conversation.
        OffloadPermissionManager.clearSessionGrants(sid)
        io.github.nanomuse.guard.Grants.clearSession(sid) // nanoMuse: "allow for this chat" ends with the chat
        // T-streaming-side-channel: ensure no stale stream delta survives a
        // session wipe; the messages list is about to be cleared, so any
        // pending key would be orphaned.
        // [T-android-stream-flush-review] also cancel pending trailing flushes
        // so none re-adds an orphan side-channel entry after the wipe.
        clearAllStreamFlushStates()
        _streamingById.value = emptyMap()
        // Memory state — match iOS clearChat() field list one-for-one.
        _messages.value = emptyList()
        agentHistory.clear()
        nmPreviousRoute = SessionState() // nanoMuse: a cleared chat has no prior tool turn
        _nmActiveProfile.value = null
        _nmDiagnosticFailure.value = null // nanoMuse: forget the classified failure with the chat.
        nmClearImageDiagnostic()
        _nmDiagnosticOpen.value = false
        _error.value = null
        _cachedLatestMarker = null
        toolLoopDetector.reset()
        _canResume.value = false
        _nmContinueAsk.value = null // nanoMuse
        _attachments.value = emptyList()
        _promptQueue.value = emptyList()
        _hasInjectedShareContent.value = false
        // T261: tool-detail sheet is per-session UI state — clear it so a
        // newly cleared chat doesn't briefly flash a stale tool's sheet
        // before the existence-guard catches up.
        _selectedToolDetailId.value = null
        // Drop any browser tabs the agent spawned for this session, and
        // delete the persisted tab snapshot so a future open starts clean.
        // iOS calls BrowserTabPool.deletePersistedData(for:) +
        // BrowserUseOffloadBridge.releasePool(forSession:); on Android the
        // pool is per-VM (lazy), so releasing tabs here is sufficient.
        _browserTabPoolRef?.releaseAllTabs()
        runCatching {
            java.io.File(context.filesDir, "browser_tabs/$sid.json").delete()
        }
        // nanoMuse: invalidate completed and in-flight Hands notes before clearing this conversation.
        io.github.nanomuse.hands.HandsRunMemory.shared.clear(sid)
        // Persist: drop messages + compact markers. Files (workspace,
        // attachments, offloads) intentionally retained.
        viewModelScope.launch {
            chatRepository.dao.deleteMessages(sid)
            chatRepository.dao.deleteCompactMarkers(sid)
            Log.i(TAG, "clearChat: session=$sid wiped (files preserved)")
        }
    }

    // ─── Share Injection (T51) ────────────────────────────────────────────

    /**
     * Whether the current input was seeded from a system share intent.
     * The "Move to…" capsule above the chat list is gated on this — once
     * the user starts a new turn or moves the share elsewhere we flip it
     * back to false. Mirrors iOS AIChatView.hasInjectedShareContent.
     */
    private val _hasInjectedShareContent = kotlinx.coroutines.flow.MutableStateFlow(false)
    val hasInjectedShareContent: kotlinx.coroutines.flow.StateFlow<Boolean> =
        _hasInjectedShareContent.asStateFlow()

    fun markShareInjected() { _hasInjectedShareContent.value = true }
    fun clearShareInjectedFlag() { _hasInjectedShareContent.value = false }

    /**
     * Convert a staged share file (under filesDir/share_extension/) into
     * an [InputAttachment] and add it to the composer. Called by
     * ChatScreen when draining a [com.openminis.app.share.PendingShare].
     */
    fun addAttachmentFromStagedShare(file: java.io.File): InputAttachment? {
        if (!file.exists()) return null
        val ext = file.extension.lowercase()
        val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: "application/octet-stream"
        val kind = if (mime.startsWith("image/")) InputAttachment.Kind.IMAGE
                   else InputAttachment.Kind.DOCUMENT
        // T185 fix: ChatScreen wipes the share-extension directory right
        // after this call returns (`SharedShareStore.cleanSharedFiles`),
        // so a `Uri.fromFile(<staged file>)` would dangle by the time the
        // user actually sends — the byte-read in prepareUserAttachments
        // then fails to open the stream and the image never makes it into
        // the LLM payload, leaving the model staring at "what is this?" with no
        // picture. Copy the staged bytes into our own private dir so the
        // attachment outlives the share-extension cleanup.
        val durableDir = java.io.File(context.cacheDir, "share_inbound").apply { mkdirs() }
        val durable = java.io.File(durableDir, "${java.util.UUID.randomUUID()}-${file.name}")
        try {
            file.inputStream().use { input ->
                durable.outputStream().use { output -> input.copyTo(output) }
            }
        } catch (e: Exception) {
            Log.w(TAG, "failed to copy staged share file ${file.name}: ${e.message}")
            return null
        }
        val attachment = InputAttachment(
            fileName = file.name,
            uri = android.net.Uri.fromFile(durable),
            mimeType = mime,
            kind = kind,
        )
        addAttachment(attachment)
        return attachment
    }

    // ─── Message Sending & Agent Loop ─────────────────────────────────────

    /**
     * [T-android-rerun-from-tool-block-position] Resolve the live UI assistant
     * bubble id that currently owns the tool block with [blockId] (== its
     * tool_use id). Returns null when no live bubble holds it. Used by the
     * debug RPC ([com.openminis.app.debug.HeadlessChatRunner.rerunFromToolBlock])
     * because the in-memory bubble id is a volatile `assistant_<ts>` runtime id
     * (not the DB row id a caller would read from `chat.messages.list`), so the
     * harness can't supply it directly.
     */
    fun assistantMessageIdForToolBlock(blockId: String): String? =
        _messages.value.firstOrNull { m ->
            m.role == "assistant" && m.toolBlocks.any { it.id == blockId }
        }?.id

    /**
     * [T-android-rerun-from-tool-block-position] Re-run the conversation from
     * the exact point a specific tool_use block was about to be issued —
     * BLOCK-boundary, not turn-boundary. Keeps the blocks BEFORE the target
     * tool_use in the same assistant turn; drops the target block + every
     * later block in that turn + its tool_result + all later turns, then
     * re-runs so the model re-decides from that point.
     *
     * Ported from iOS `retryFromToolBlock` (commit 0149457e). Anchor is the
     * block's tool_use id ([blockId], which for a tool_use [AssistantBlock]
     * equals its `id`) — stable + unique, NOT a positional count, so streaming
     * / merged-turn alignment can't drift the cut point.
     *
     * Degenerate case: when the target is the FIRST real block of its turn
     * (nothing precedes it), this is equivalent to truncating at the preceding
     * user message — delegate to [retryFromMessage] (the existing whole-turn
     * path) and skip the sub-message DB rewrite.
     *
     * Android does the cut DB-first (delete rows after the trimmed assistant
     * row, then rewrite that row's parts in place via
     * [ChatRepository.updateMessageParts]) and rebuilds agentHistory from the
     * trimmed DB state. The UI is trimmed in-memory (same as
     * [retryFromMessage]'s `retainedHead`, so compact-marker graying isn't
     * disturbed). Because the agent loop persists each turn as its own row and
     * `toChatMessages` merges consecutive assistant rows into one bubble, the
     * surviving trimmed turn and the new generation coalesce on the next
     * reload — no duplicate header (iOS needed an explicit resume-into-turn
     * fix for the same; Android gets it from the merge). The thinking
     * indicator shows immediately via [runAgentLoop]'s awaiting placeholder.
     *
     * No-op (returns false) when streaming, when the message/block isn't
     * found, or when the block isn't a tool_use. The caller gates the menu
     * item with the same `!isStreaming` rule, but the guard here is the source
     * of truth.
     */
    fun rerunFromToolBlock(assistantMessageId: String, blockId: String): Boolean {
        if (_isStreaming.value) return false
        val messages = _messages.value
        val asstIdx = messages.indexOfFirst { it.id == assistantMessageId }
        if (asstIdx < 0) return false
        val asstMsg = messages[asstIdx]
        val blockIdx = asstMsg.toolBlocks.indexOfFirst { it.id == blockId }
        if (blockIdx < 0) return false
        val targetBlock = asstMsg.toolBlocks[blockIdx]
        // Only a real tool_use block anchors a block cut — its id is the
        // tool_use id we match against in agentHistory / parts_json.
        if (targetBlock.kind != "tool_use" || targetBlock.id.isBlank()) return false
        // [T-android-tool-autoscroll] Start-of-turn snap — see resume().
        _forceScrollToBottom.tryEmit(Unit)
        val targetToolUseId = targetBlock.id

        // Degenerate: nothing of substance precedes the target in this turn —
        // a block cut here is identical to truncating at the preceding user
        // message, so reuse the existing whole-turn path. "Substance" = any
        // earlier block that isn't an empty text block (mirrors iOS
        // hasPrecedingContent).
        val hasPrecedingContent = asstMsg.toolBlocks.take(blockIdx).any { blk ->
            if (blk.isText) blk.content.isNotEmpty() else true
        }
        // [T-android-rerun-from-tool-deletes-earlier-turns] The degenerate
        // shortcut is ONLY equivalent to truncating at the preceding user
        // message when there is NOTHING between that user message and this
        // assistant turn. If an EARLIER assistant turn/bubble sits right before
        // this one (asstIdx-1 is also assistant), retryFromMessage(precedingUser)
        // would delete that earlier turn's tools too — exactly the "rerun from
        // the last tool wiped the tools above it / re-ran from the very start"
        // bug (logged: historySize 29 → 3 on the 2nd consecutive rerun). In
        // that case fall through to the DB-precise cut below, which keeps every
        // row before the target row (its cutPartIdx==0 branch deletes only the
        // target row onward) and preserves the earlier turns.
        val precededByUserOnly = asstIdx == 0 || messages[asstIdx - 1].role != "assistant"
        if (!hasPrecedingContent && precededByUserOnly) {
            val userMsg = (asstIdx - 1 downTo 0).asSequence()
                .map { messages[it] }
                .firstOrNull { it.role == "user" && it.content.isNotBlank() }
                ?: return false
            Log.i(TAG, "rerunFromToolBlock degenerate → retryFromMessage(precedingUser) tuId=${targetToolUseId.take(12)}")
            retryFromMessage(userMsg.id)
            return true
        }

        val initialProvider = currentProvider
        if (initialProvider == null) {
            _error.value = context.getString(R.string.nm_chat_no_model) // nanoMuse: where to fix it, in the person's language
            return false
        }
        _canResume.value = false
        _nmContinueAsk.value = null // nanoMuse
        _error.value = null

        // T149 parity: revoke memory_writes in the parts we're about to drop
        // so the on-disk daily log doesn't keep entries the user rewound past.
        // The dropped range is: the target turn's blocks FROM the target
        // onward (the target tool_use itself + any later same-turn blocks) +
        // every later message. The surviving earlier blocks of the target turn
        // are kept, so they're excluded.
        val droppedTargetTail = asstMsg.copy(
            toolBlocks = asstMsg.toolBlocks.drop(blockIdx),
        )
        val deletedMessages = listOf(droppedTargetTail) +
            messages.subList(asstIdx + 1, messages.size).toList()

        // Claim the streaming flag synchronously so a rapid second tap is
        // rejected by the entry guard (same rationale as retryFromMessage T145).
        AppLogger.info(TAG_STREAM, "rerunFromToolBlock _isStreaming=true (sync, sid=$activeSessionId)")
        _isStreaming.value = true

        // nanoMuse: reserve setup before dispatch, so Stop/deletion can retire it before a slot exists.
        ai.tama.chat.ChatSetupLaunch.launch(
            viewModelScope, activeSessionId,
            enabled = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test",
            onOwner = { streamJob = it }, onNeverStarted = ::nmIdleWhenOwnerEnds,
        ) {
            var streamLaunched = false
            try {
                if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test") coroutineContext.ensureActive()
                val sid = realSessionId.takeIf { it.isNotEmpty() } ?: sessionId

                // Locate the DB assistant row holding the target tool_use, and
                // the parts-array index of that tool_use within it.
                val dbMessages = chatRepository.loadMessages(sid)
                var cutRow: MessageEntity? = null
                var cutPartIdx = -1
                outer@ for (entity in dbMessages) {
                    if (entity.role != "assistant") continue
                    val arr = try { org.json.JSONArray(entity.partsJson) } catch (_: Exception) { continue }
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        if (o.optString("type") != "toolUse") continue
                        val tuId = o.optJSONObject("value")?.optString("toolUseId") ?: ""
                        if (tuId == targetToolUseId) {
                            cutRow = entity
                            cutPartIdx = i
                            break@outer
                        }
                    }
                }
                val row = cutRow
                if (row == null || cutPartIdx < 0) {
                    // Anchor not in DB (shouldn't happen for a rendered tool
                    // block). Abort cleanly without a half-applied truncation.
                    Log.w(TAG, "rerunFromToolBlock: toolUseId ${targetToolUseId.take(12)} not found in DB — aborting")
                    return@launch
                }

                // Trim the row's parts to those strictly before the target
                // tool_use, preserving array order (parts_json mirrors block
                // order). An assistant turn may hold text + several tool_use
                // parts; we keep everything ahead of the matched index.
                val srcArr = org.json.JSONArray(row.partsJson)
                val keptArr = org.json.JSONArray()
                for (i in 0 until cutPartIdx) keptArr.put(srcArr.get(i))

                if (cutPartIdx == 0) {
                    // Nothing precedes the target in its DB row — trimming would
                    // leave an empty assistant row. Drop the whole row instead
                    // (keepCount = its sort_order). The UI degenerate guard
                    // above normally catches this, but a merged-bubble layout
                    // could route a first-in-row tool_use here; handle it so we
                    // never persist a phantom empty assistant message.
                    chatRepository.deleteMessagesAfter(sid, row.sortOrder)
                    Log.i(TAG, "rerunFromToolBlock cut at row start (empty trim) tuId=${targetToolUseId.take(12)} keepCount=${row.sortOrder} row=${row.id.take(8)}")
                } else {
                    // Delete every row after the trimmed assistant row, then
                    // rewrite the trimmed row in place. deleteMessagesAfter
                    // keeps rows with sort_order < keepCount, so keepCount =
                    // thisRow.sortOrder + 1 drops the following tool_result row
                    // + all later turns while keeping (then overwriting) this one.
                    chatRepository.deleteMessagesAfter(sid, row.sortOrder + 1)
                    chatRepository.updateMessageParts(row.id, keptArr.toString())
                    Log.i(TAG, "rerunFromToolBlock sub-message cut tuId=${targetToolUseId.take(12)} keepCount=${row.sortOrder + 1} partIdx=$cutPartIdx trimmedRow=${row.id.take(8)}")
                }

                // T149 parity: revoke memory writes in the dropped range.
                revokeMemoryWritesInDeletedMessages(deletedMessages)

                // Trim the UI in-memory (same approach as retryFromMessage's
                // `_messages.value = retainedHead`, which doesn't reload from
                // DB and so doesn't disturb compact-marker graying): keep the
                // target assistant message with only its blocks BEFORE the
                // target, and drop every later message. Block trim mirrors the
                // parts trim above so UI ↔ history stay in lockstep.
                withContext(Dispatchers.Main) {
                    val cur = _messages.value
                    val ai = cur.indexOfFirst { it.id == assistantMessageId }
                    if (ai >= 0) {
                        val keptBlocks = cur[ai].toolBlocks.take(blockIdx)
                        if (keptBlocks.isEmpty()) {
                            // [T-android-rerun-from-tool-deletes-earlier-turns]
                            // Target was the first block of its bubble — the DB
                            // side dropped the whole row (cutPartIdx==0). Drop
                            // the bubble in the UI too instead of leaving an
                            // empty assistant message; earlier bubbles (the
                            // turns that precede this one) are preserved by
                            // subList(0, ai).
                            _messages.value = cur.subList(0, ai).toList()
                        } else {
                            // Recompute `content` from the surviving text blocks
                            // so it doesn't keep text the renderer just dropped.
                            // The chat list renders ordering from toolBlocks, but
                            // `content` feeds previews / copy, so keep it in sync.
                            val keptText = keptBlocks.filter { it.isText }
                                .joinToString("") { it.content }
                            val trimmed = cur[ai].copy(
                                content = keptText,
                                toolBlocks = keptBlocks,
                                isStreaming = false,
                            )
                            _messages.value = cur.subList(0, ai).toList() + trimmed
                        }
                    }
                }
                val keptIds = _messages.value.mapTo(mutableSetOf()) { it.id }
                retainStreamFlushStates(keptIds)
                if (_streamingById.value.isNotEmpty()) {
                    _streamingById.value = _streamingById.value.filterKeys { it in keptIds }
                }

                // Rebuild agentHistory from the trimmed DB state.
                agentHistory.clear()
                toolLoopDetector.reset()
                for (entity in chatRepository.loadMessages(sid)) {
                    agentHistory.add(entity.toLLMMessage())
                }

                streamLaunched = runRerunStreamTail(initialProvider, "rerunFromToolBlock")
            } finally {
                if (!streamLaunched && nmMayFinishSetup(coroutineContext[Job])) { // nanoMuse: do not clear a newer job.
                    AppLogger.info(TAG_STREAM, "rerunFromToolBlock _isStreaming=false (setup aborted)")
                    _isStreaming.value = false
                }
            }
        }
        return true
    }

    /**
     * Retry from a specific user message: truncate all messages after it
     * (including the assistant response), rebuild agent history, and resend.
     * Mirrors iOS's edit/retry behavior — no duplicate user messages.
     */
    fun retryFromMessage(messageId: String) = nmRetryFromMessage(messageId) // nanoMuse: manual retry keeps its path.

    // nanoMuse: a Test alarm must not take over an active turn or a local draft.
    internal fun nmRetryRoutine(retry: TestRoutineRetry) {
        if (!ai.tama.scheduled.TestRoutineWrites.enabled || nmHeadlessReceipt?.pending == true ||
            !nmRoutineRetryCanTakeChat()) return
        nmRetryFromMessage(retry.anchor.id, retry)
    }

    // nanoMuse: a timeout may only stop this replay's setup or its own stream child.
    internal fun nmCancelRoutineRetry(retry: TestRoutineRetry) {
        if (retry.owns(streamJob)) nmCancelHeadless(retry.receipt)
    }

    private fun nmRoutineRetryCanTakeChat(): Boolean = !_isCompacting.value &&
        pendingSendText == null && _promptQueue.value.isEmpty() && !nmHeadlessHasLocalComposerState()

    private fun nmRetryFromMessage(messageId: String, routine: TestRoutineRetry? = null) {
        if (_isStreaming.value) return
        if (_messages.value.any { it.id == messageId && it.isLocalReferenceEdit }) return // nanoMuse
        if (routine == null) {
            _canResume.value = false
            _nmContinueAsk.value = null // nanoMuse
        }
        val messages = _messages.value
        val index = messages.indexOfFirst { it.id == messageId }
        if (index < 0) return
        val message = messages[index]
        // [T-android-tool-autoscroll] Start-of-turn snap — see resume().
        if (routine == null) _forceScrollToBottom.tryEmit(Unit)
        if (message.role != "user" || message.content.isBlank()) return

        val initialProvider = currentProvider
        if (initialProvider == null) {
            if (routine == null) _error.value = context.getString(R.string.nm_chat_no_model) // nanoMuse
            return
        }
        val provider: LLMProvider = initialProvider

        fun rewindUi() {
            _error.value = null
            // T149: snapshot messages about to be truncated so we can revoke any
            // memory_write tool blocks they contain. Without this, a retry leaves
            // the on-disk daily log with entries the user has just rewound past.
            val deletedMessages = messages.subList(index + 1, messages.size).toList()

            // Truncate UI messages: keep up to and including this user message.
            // T189: if the retried bubble was still in the queued state (manual
            // retry of a queued message before resumeQueueAfterCancel's grace
            // window — or fallback when auto-resume is disabled), flip it out of
            // queued visuals and drop its queue entry so the upcoming send
            // doesn't double up against a later auto-drain.
            val retainedHead = messages.subList(0, index + 1).map { m ->
                if (m.id == messageId && m.isQueued) {
                    m.queuedPromptId?.let { pid ->
                        _promptQueue.value = _promptQueue.value.filterNot { it.id == pid }
                    }
                    m.copy(isQueued = false, queuedPromptId = null)
                } else m
            }
            _messages.value = retainedHead
            // T-streaming-side-channel: scrub stream deltas pointing at
            // messages we just truncated so they can't resurface later.
            val keptIds = retainedHead.mapTo(mutableSetOf()) { it.id }
            retainStreamFlushStates(keptIds)
            if (_streamingById.value.isNotEmpty()) {
                _streamingById.value = _streamingById.value.filterKeys { it in keptIds }
            }

            revokeMemoryWritesInDeletedMessages(deletedMessages)
        }
        if (routine == null) rewindUi()

        // T145: claim the streaming flag SYNCHRONOUSLY so a rapid second tap
        // (or any concurrent send/retry attempt) is rejected by the entry
        // guard. Previously this was set inside the suspended outer launch,
        // leaving a multi-second window during DB cleanup + OAuth refresh
        // where two retries could slip through and spawn duplicate streamJobs.
        // The orphaned first job's `_isStreaming = false` at completion would
        // then flip the UI to "stopped" while the second job was still running.
        AppLogger.info(TAG_STREAM, "retry _isStreaming=true (sync, sid=$activeSessionId)")
        _isStreaming.value = true
        val receipt = routine?.receipt
        if (receipt != null) {
            nmHeadlessReceipt = receipt // nanoMuse: Stop follows this accepted replay, not the session's last answer.
            receipt.start()
        }

        // nanoMuse: deletion and Stop own the retry setup, not only its later stream.
        val retryJob = ai.tama.chat.ChatSetupLaunch.launch(
            viewModelScope, activeSessionId,
            enabled = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test",
            onOwner = { owner ->
                routine?.ownSetup(owner)
                streamJob = owner
            }, onNeverStarted = ::nmIdleWhenOwnerEnds,
        ) {
            // Only an aborted setup still owns retirement here. A launched child
            // retires its own stream flag when it finishes.
            var streamLaunched = false
            try {
                if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test") coroutineContext.ensureActive()
                val sid = realSessionId.takeIf { it.isNotEmpty() } ?: sessionId
                val dbMessages = chatRepository.loadMessages(sid)
                val cutoffSortOrder = if (routine != null) {
                    val cutoff = routine.rewindCutoff(sid, dbMessages) ?: return@launch
                    coroutineContext.ensureActive()
                    // nanoMuse: don't cut a newer snapshot or a draft added while loading the anchor.
                    if (_messages.value !== messages || !nmRoutineRetryCanTakeChat() || !nmMayFinishSetup(coroutineContext[Job])) return@launch
                    _canResume.value = false
                    _nmContinueAsk.value = null
                    _forceScrollToBottom.tryEmit(Unit)
                    rewindUi()
                    cutoff
                } else {
                    // Find the DB sort_order cutoff for this user message.
                    // UI visible user messages are the N-th user msg with actual text content.
                    // Count which visible user message this is (0-based).
                    val visibleUserIndex = messages.subList(0, index + 1).count { it.role == "user" } - 1
                    // Walk DB rows, counting visible user messages (those with non-toolResult text)
                    var visibleUserCount = 0
                    var cutoffSortOrder = -1
                    for (entity in dbMessages) {
                        if (entity.role == "user") {
                            // Check if this user message has visible text (not toolResult-only).
                            // [T-ios-retry-anchor-synthetic-user] Synthetic user rows the
                            // agent loop persists WITHOUT a UI bubble — resume()'s
                            // stop-continue "<system-reminder>" message — must not count,
                            // or the cutoff anchors one user message too early and the
                            // retried bubble (plus the whole last turn) is silently
                            // dropped from the rebuilt history (mirrors the iOS fix).
                            val hasText = try {
                                val arr = org.json.JSONArray(entity.partsJson)
                                (0 until arr.length()).any { i ->
                                    val o = arr.getJSONObject(i)
                                    val v = o.optString("value", "")
                                    o.optString("type") == "text" && v.isNotBlank() &&
                                        !v.trimStart().startsWith("<system-reminder>")
                                }
                            } catch (_: Exception) { true }
                            if (hasText) {
                                if (visibleUserCount == visibleUserIndex) {
                                    cutoffSortOrder = entity.sortOrder + 1
                                    break
                                }
                                visibleUserCount++
                            }
                        }
                    }
                    cutoffSortOrder
                }
                if (cutoffSortOrder >= 0) {
                    chatRepository.deleteMessagesAfter(sid, cutoffSortOrder)
                }

                // Rebuild agentHistory from remaining DB messages.
                if (routine == null) {
                    agentHistory.clear()
                    toolLoopDetector.reset()
                }
                val remaining = chatRepository.loadMessages(sid)
                if (routine != null) {
                    coroutineContext.ensureActive()
                    if (!routine.bindAfterRewind(remaining)) return@launch
                    agentHistory.clear()
                    toolLoopDetector.reset()
                }
                for (entity in remaining) {
                    agentHistory.add(entity.toLLMMessage())
                }

                streamLaunched = runRerunStreamTail(provider, "retryFromMessage", receipt)
            } finally {
                if (!streamLaunched && nmMayFinishSetup(coroutineContext[Job])) { // nanoMuse
                    AppLogger.info(TAG_STREAM, "retry _isStreaming=false (setup aborted)")
                    _isStreaming.value = false
                }
            }
        }
        receipt?.let { owner ->
            // nanoMuse: an aborted setup or a stopped child cannot certify success.
            retryJob.invokeOnCompletion { cause -> owner.jobEnded(cause is CancellationException) }
        }
    }

    /**
     * [T-android-delete-from-here] Delete [messageId] and every message after
     * it, leaving the conversation as it stood immediately before that turn.
     * Mirrors iOS `6717c0ab0`.
     *
     * Deliberately close to — but not the same as — [retryFromMessage]. Both
     * rewind the conversation to a point, so this reuses that method's DB
     * anchoring: walk the persisted rows counting only user messages that have
     * VISIBLE text, because the agent loop also persists synthetic
     * `<system-reminder>` user rows that never rendered a bubble. Counting
     * those would anchor the cut one turn too early and silently take an extra
     * exchange with it (the iOS retry-anchor fix, ported here already).
     *
     * The one deliberate difference is the cut point: retry keeps the target
     * user message and re-sends it, so it cuts at `sortOrder + 1`. Delete From
     * Here removes the target too, so it cuts at `sortOrder`. Off-by-one in
     * either direction is silent and destructive — one strands the message the
     * user asked to delete, the other eats the preceding turn.
     *
     * No stream is started and `_isStreaming` is never claimed: this is a pure
     * truncation. It is still refused while a turn is in flight, because
     * deleting rows out from under a live agent loop would leave
     * [agentHistory] describing messages that no longer exist.
     */
    fun deleteFromMessage(messageId: String) {
        if (_isStreaming.value) return
        _canResume.value = false
        _nmContinueAsk.value = null // nanoMuse
        val messages = _messages.value
        val index = messages.indexOfFirst { it.id == messageId }
        if (index < 0) return

        // Snapshot what's about to go so any memory_write tool blocks inside
        // can be revoked — otherwise the on-disk daily log keeps entries from
        // messages the user just deleted.
        val deletedMessages = messages.subList(index, messages.size).toList()

        // Truncate the UI to everything BEFORE the target message, and drop
        // any queued prompts that belonged to the deleted range so a later
        // auto-drain can't resurrect them.
        val retainedHead = messages.subList(0, index)
        for (m in deletedMessages) {
            m.queuedPromptId?.let { pid ->
                _promptQueue.value = _promptQueue.value.filterNot { it.id == pid }
            }
        }
        _messages.value = retainedHead

        // Scrub stream deltas pointing at truncated messages so they can't
        // resurface into a row that no longer exists.
        val keptIds = retainedHead.mapTo(mutableSetOf()) { it.id }
        retainStreamFlushStates(keptIds)
        if (_streamingById.value.isNotEmpty()) {
            _streamingById.value = _streamingById.value.filterKeys { it in keptIds }
        }

        revokeMemoryWritesInDeletedMessages(deletedMessages)

        val sid = activeSessionId ?: return
        viewModelScope.launch {
            val target = messages[index]
            val cutoffSortOrder = resolveDeleteCutoffSortOrder(sid, messages, index, target)
            if (cutoffSortOrder >= 0) {
                chatRepository.deleteMessagesAfter(sid, cutoffSortOrder)
            }

            // Rebuild agentHistory from what survived, so the next turn is
            // built on the truncated conversation rather than a stale list.
            agentHistory.clear()
            toolLoopDetector.reset()
            val remaining = chatRepository.loadMessages(sid)
            for (entity in remaining) {
                agentHistory.add(entity.toLLMMessage())
            }
            // Refresh the session's last-message preview; otherwise the
            // session list keeps quoting a message that no longer exists.
            // An empty remainder clears it rather than leaving the stale text.
            runCatching {
                chatRepository.updateSessionPreview(sid, remaining.lastOrNull()?.partsJson ?: "[]")
            }
            AppLogger.info(
                TAG,
                "deleteFromMessage: cut at sortOrder=$cutoffSortOrder, " +
                    "${deletedMessages.size} message(s) removed, ${remaining.size} remain",
            )
        }
    }

    /**
     * [T-android-delete-from-here] Resolve the DB `sort_order` to cut at so
     * that [index] and everything after it is removed.
     *
     * Anchoring is by visible-user-message ordinal rather than by row id
     * because the UI list and the persisted rows are not 1:1 — see
     * [deleteFromMessage]'s note on synthetic `<system-reminder>` rows.
     *
     * When the target is an ASSISTANT message the cut is anchored to the user
     * turn it belongs to: we find the last visible user message at or before
     * [index], cut just after it, and thereby drop the assistant reply and
     * everything following. Returns -1 when no anchor can be resolved, which
     * the caller treats as "leave the DB alone".
     */
    private suspend fun resolveDeleteCutoffSortOrder(
        sid: String,
        messages: List<ChatMessage>,
        index: Int,
        target: ChatMessage,
    ): Int {
        val dbMessages = chatRepository.loadMessages(sid)
        // Which visible user message anchors the cut, 0-based.
        // Both a user target and an assistant target anchor to the same
        // ordinal — the last visible user message at or before `index`. What
        // differs is only whether the cut lands on that row or just after it,
        // resolved at the return below.
        val visibleUserIndex = messages.subList(0, index + 1).count { it.role == "user" } - 1
        // No user turn at or before the target (e.g. deleting from a leading
        // assistant/system row): everything goes.
        if (visibleUserIndex < 0) return 0
        var visibleUserCount = 0
        for (entity in dbMessages) {
            if (entity.role != "user") continue
            val hasText = try {
                val arr = org.json.JSONArray(entity.partsJson)
                (0 until arr.length()).any { i ->
                    val o = arr.getJSONObject(i)
                    val v = o.optString("value", "")
                    o.optString("type") == "text" && v.isNotBlank() &&
                        !v.trimStart().startsWith("<system-reminder>")
                }
            } catch (_: Exception) { true }
            if (!hasText) continue
            if (visibleUserCount == visibleUserIndex) {
                // Target is that user message → cut AT it (removing it).
                // Target is a later assistant reply → cut just AFTER it
                // (keeping the user turn, removing the reply onward).
                return if (target.role == "user") entity.sortOrder else entity.sortOrder + 1
            }
            visibleUserCount++
        }
        return -1
    }

    /**
     * [T-android-rerun-from-tool-block-position] Shared streaming tail used by
     * both [retryFromMessage] and [rerunFromToolBlock]: refresh the OAuth
     * token if needed, build the (OAuth-prefixed) system prompt, and launch
     * the agent-loop stream job. Callers must have already (a) claimed
     * `_isStreaming = true` synchronously, (b) truncated UI + DB to the desired
     * re-entry point, and (c) rebuilt [agentHistory]. Returns true once the
     * stream job is launched (the caller's outer `finally` resets
     * `_isStreaming` only when this returns false / throws first).
     */
    private suspend fun runRerunStreamTail(
        initialProvider: LLMProvider,
        label: String,
        headlessRetry: io.github.nanomuse.hub.HeadlessTurn.Receipt? = null, // nanoMuse: only a Test alarm waits for a verified replay.
    ): Boolean {
        var provider = initialProvider
        // Refresh OAuth token if needed
        if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test") {
            if (!AutoModelStore.enabled(context))
                provider = nmRefreshSelectedOAuth(provider) ?: run { nmOAuthChangedMessage(); return false }
        } else if ((provider as? com.openminis.app.provider.anthropic.AnthropicProvider)?.isOAuth == true) {
            try {
                val activeEntryId = _activeEntryId.value
                val entry = activeEntryId?.let { id -> providerRepository.config.value.modelEntries.find { it.id == id } }
                val instance = entry?.let { e -> providerRepository.config.value.instances.find { it.id == e.providerInstanceId } }
                if (instance != null) {
                    val manager = com.openminis.app.auth.OAuthManager.forInstance(context, instance)
                    val freshToken = manager?.validAccessToken()
                    if (freshToken != null) {
                        val storedKey = providerRepository.loadApiKey(instance.id)
                        if (freshToken != storedKey) {
                            providerRepository.saveApiKey(instance.id, freshToken, oauthRefresh = true)
                            provider = nmCreateProvider(instance, freshToken, currentModel ?: provider.model)
                            currentProvider = provider
                        }
                    }
                }
            } catch (e: Exception) {
                nmLogPrivateFailure("OAuth token refresh failed", e)
            }
        }

        // nanoMuse: rebuild the provider-specific prefix for each actual request.
        val nmPromptInput = nmCapturePromptInput()

        // _isStreaming was already set synchronously by the caller.
        val launchedProvider = provider
        // nanoMuse: in the parallel app the stream remains a child of the
        // registered setup; cleanup cannot leave an independent rerun behind.
        val streamScope = if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
            kotlinx.coroutines.CoroutineScope(kotlin.coroutines.coroutineContext) else viewModelScope
        nmLaunchStream(streamScope) {
            AppLogger.info(TAG_STREAM, "$label streamJob ENTER sid=$activeSessionId")
            try {
                val trackedSessionId = activeSessionId
                val trackedSlot = SessionConcurrencyManager.acquireSlot(trackedSessionId)
                val trackedTurnId = try { // nanoMuse: return this lease if tracker startup fails.
                    AppLogger.debug(TAG_STREAM, "$label streamJob slot acquired")
                    beginTrackedReply(trackedSessionId, requireNotNull(coroutineContext[Job]))
                } catch (e: Throwable) {
                    SessionConcurrencyManager.releaseSlot(trackedSlot)
                    throw e
                }
                try {
                    val activeFallbackStrategy = run {
                        val groupId = _selectedGroupId.value
                        groupId?.let { providerRepository.config.value.modelGroups.find { g -> g.id == it }?.fallbackStrategy }
                            ?: com.openminis.app.data.model.FallbackStrategy.default
                    }
                    val fallbackProviders = buildFallbackProviders(launchedProvider)
                    // nanoMuse: capture the replay loop's own terminal write before any queue drain.
                    var retryFailed = false
                    var retryTerminal: io.github.nanomuse.hub.HeadlessTurn.TerminalAssistant? = null
                    AppLogger.info(TAG_STREAM, "$label runAgentLoop CALL")
                    val handledLocally = runAgentLoop(
                        provider = launchedProvider,
                        promptInput = nmPromptInput,
                        fallbackProviders = fallbackProviders,
                        fallbackStrategy = activeFallbackStrategy,
                        allowQueuedInterruption = headlessRetry == null,
                        onTerminalFailure = {
                            retryFailed = true
                            SessionActivityTracker.markStreamError(trackedSessionId, trackedTurnId)
                        },
                        onTerminalAssistantSaved = { id, reason ->
                            if (headlessRetry != null) retryTerminal = io.github.nanomuse.hub.HeadlessTurn.TerminalAssistant(id, reason)
                        },
                    )
                    if (headlessRetry != null) {
                        coroutineContext.ensureActive()
                        if (retryFailed || handledLocally || _canResume.value) headlessRetry.fail()
                        else headlessRetry.complete(chatRepository.loadMessages(trackedSessionId), retryTerminal)
                    }
                    // Do not strand prompts queued while a local terminal result was pending.
                    if (headlessRetry != null || handledLocally || _promptQueue.value.any { it.referenceEdit != null }) drainQueuedPrompts(launchedProvider, activeFallbackStrategy) {
                        SessionActivityTracker.markStreamError(trackedSessionId, trackedTurnId)
                    }
                    AppLogger.info(TAG_STREAM, "$label runAgentLoop RETURN normal")
                } catch (e: CancellationException) {
                    headlessRetry?.requestStop() // nanoMuse: the owning job will settle cancellation.
                    SessionActivityTracker.markReplyIncomplete(trackedSessionId, trackedTurnId) // nanoMuse
                    AppLogger.info(TAG_STREAM, "$label runAgentLoop CANCELLED")
                    Log.d(TAG, "Agent loop cancelled")
                } catch (e: Exception) {
                    headlessRetry?.fail() // nanoMuse: an exception cannot turn a partial replay into success.
                    logTurnFailure("$label runAgentLoop EXCEPTION ${e.javaClass.simpleName}: ${e.message}",
                        "Agent loop error ($label)", e)
                    setInlineError(e) // nanoMuse: preserve the failing call's diagnostic
                    // T298: flag the upcoming setInactive() so the
                    // background completion notifier renders the ❌
                    // variant instead of a clean success.
                    SessionActivityTracker.markStreamError(trackedSessionId, trackedTurnId)
                } finally {
                    AppLogger.info(TAG_STREAM, "$label streamJob FINALLY enter")
                    // [T-android-overlay-reply-status-34599] Surface
                    // the assistant's most recent reply text to the
                    // overlay BEFORE setInactive so the post-completion
                    // overlay state (no-running, has-outcome) carries a
                    // non-null excerpt. Reading _messages here is safe:
                    // we're in the finally block of the agent loop and
                    // the stream has already flushed its last delta.

                    try {
                        finishTrackedReply(trackedSessionId, trackedTurnId)
                    } finally {
                        SessionConcurrencyManager.releaseSlot(trackedSlot)
                    }
                    AppLogger.info(TAG_STREAM, "$label streamJob FINALLY exit")
                }
            } catch (e: CancellationException) {
                headlessRetry?.requestStop() // nanoMuse: a cancelled slot wait did not run the replay.
                AppLogger.info(TAG_STREAM, "$label streamJob CANCELLED waiting for slot")
                Log.d(TAG, "Cancelled while waiting for concurrency slot")
            }
            // [T-android-stale-streamjob-clears-isstreaming] Only the current
            // streamJob is allowed to flip _isStreaming false. An orphaned
            // earlier job (cancelled but its finally still draining downstream
            // I/O) reaching this tail AFTER a fresh send/resume/retry has
            // already taken over would otherwise hide the Stop button while
            // the new turn is still streaming. See `var streamJob` KDoc and
            // XIN 2026-06-12 log (20:22:26 / 20:23:25).
            nmFinishNormalStream(coroutineContext[Job]) // nanoMuse: Test retires on Main after the slot is released.
            AppLogger.info(TAG_STREAM, "$label streamJob EXIT")
        }
        return true
    }

    /**
     * T187: enter edit mode for [messageId]. Returns the cleaned text the
     * caller should drop into the composer (with any
     * `<user-attached-files>` XML stripped), or null when the message
     * cannot be edited (streaming in progress, message missing, or not
     * a user turn). Setting `_editingMessageId` is what flips the
     * composer into edit-mode UI; the next sendMessage call sees the
     * non-null id and truncates the conversation from that point.
     * Mirrors iOS AIChatViewModel.editMessage(_:) (L2468).
     */
    fun editMessage(messageId: String): String? {
        if (_isStreaming.value) return null
        val msg = _messages.value.firstOrNull { it.id == messageId } ?: return null
        // nanoMuse: editing the stored caption via chat would reattach the private original to inference.
        if (msg.role != "user" || msg.isLocalReferenceEdit) return null
        var text = msg.content
        val startIdx = text.indexOf("<user-attached-files>")
        if (startIdx >= 0) {
            val endTag = "</user-attached-files>"
            val endIdx = text.indexOf(endTag, startIdx)
            text = if (endIdx >= 0) {
                (text.substring(0, startIdx) + text.substring(endIdx + endTag.length)).trim()
            } else {
                text.substring(0, startIdx).trim()
            }
        }
        // [T-android-edit-loses-attachments] Restore the message's attachments
        // into the composer alongside its text.
        //
        // Without this, editing a message that carried an image silently
        // dropped it: the composer showed only the text, and re-sending
        // produced a turn the model could no longer see the picture in. The
        // XML strip above is what makes the loss invisible — the
        // `<user-attached-files>` block naming the files is removed from the
        // text, so nothing on screen hints that anything was attached.
        //
        // iOS has done this since AIChatViewModel.editMessage (L3891-3920);
        // this side only ever returned the text. Android needs no copy step,
        // unlike iOS: `imageUris`/`attachmentUris` on a restored message
        // already point at files inside the app's own media store (see the
        // `mediaRef` branch of loadSessionMessages, which resolves them
        // against mediaStore.mediaBaseDir and skips any that no longer
        // exist), and that is exactly what the send path re-reads.
        //
        // Ordering matches ChatMessage's own convention — images first, then
        // files — so the composer's preview row shows them the same way the
        // sent bubble did. Names come from `attachmentNames`, which is built
        // image-first to align with these two lists; it is indexed
        // defensively anyway, since a row persisted by an older build could
        // be short.
        val restored = mutableListOf<InputAttachment>()
        msg.imageUris.forEachIndexed { i, uri ->
            val name = msg.attachmentNames.getOrNull(i) ?: uri.lastPathSegment ?: "image"
            restored.add(
                InputAttachment(
                    fileName = name,
                    uri = uri,
                    mimeType = guessMimeType(name, fallback = "image/*"),
                    kind = InputAttachment.Kind.IMAGE,
                ),
            )
        }
        msg.attachmentUris.forEachIndexed { i, uri ->
            // The non-image names occupy the suffix of attachmentNames, after
            // the imageUris-many image entries.
            val name = msg.attachmentNames.getOrNull(msg.imageUris.size + i)
                ?: uri.lastPathSegment ?: "file"
            restored.add(
                InputAttachment(
                    fileName = name,
                    uri = uri,
                    mimeType = guessMimeType(name, fallback = "application/octet-stream"),
                    kind = InputAttachment.Kind.DOCUMENT,
                ),
            )
        }
        // Replace rather than append: edit mode reloads a specific message, so
        // whatever the composer held was a different draft. Assigning even when
        // empty keeps that true for a message that genuinely had no files.
        _attachments.value = restored

        _editingMessageId.value = messageId
        AppLogger.info(
            TAG_STREAM,
            "✏️ editMessage id=${messageId.take(8)} text=${text.length}ch " +
                "attachments=${restored.size}",
        )
        return text
    }

    /**
     * [T-android-edit-attachments] Best-effort MIME for a restored attachment,
     * derived from its file extension.
     *
     * The exact type only has to be good enough for the composer chip and the
     * send path's image/non-image split; the kind is already decided by which
     * list the URI came out of, so a miss here cannot misroute an attachment.
     */
    private fun guessMimeType(fileName: String, fallback: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext.isEmpty()) return fallback
        return android.webkit.MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(ext) ?: fallback
    }

    /**
     * T187: leave edit mode without sending. Just clears the id flag —
     * caller (ChatScreen) is responsible for clearing inputText. iOS
     * parity: AIChatViewModel.cancelEdit (L2522).
     */
    fun cancelEdit() {
        if (_editingMessageId.value != null) {
            AppLogger.info(TAG_STREAM, "✏️ cancelEdit")
            // [T-android-edit-loses-attachments] Drop the attachments
            // editMessage restored, mirroring how the caller clears the text.
            //
            // Symmetry with editMessage is the whole point: it REPLACES the
            // composer's attachments with the edited message's, so leaving
            // them behind on cancel would strand files the user never picked
            // in a composer they thought they had backed out of — and the next
            // ordinary send would silently attach them.
            //
            // Guarded by the same non-null check as the log so a stray call
            // outside edit mode cannot wipe a draft's real attachments.
            _attachments.value = emptyList()
        }
        _editingMessageId.value = null
    }

    /**
     * T187: drop the message at [messageId] *and* every later message
     * (in UI, in agentHistory, and on disk) so the new sendMessage()
     * call below this can persist the edited text as a fresh user
     * turn at the same position. Reuses the cutoff-search machinery
     * from retryFromMessage but offsets by `entity.sortOrder` (not
     * +1) — retry preserves the original turn, edit replaces it.
     */
    private suspend fun truncateBeforeEdit(messageId: String) {
        val messages = _messages.value
        val index = messages.indexOfFirst { it.id == messageId }
        if (index < 0) return

        val deletedMessages = messages.subList(index, messages.size).toList()
        // [T-android-uimessages-sublist-cme] Defensive: without `.toList()` this
        // stores a live subList VIEW as `_messages.value`.
        //
        // Reproduced on device with this `.toList()` reverted (Pixel 4a): the
        // truncation ran (8 messages → 4) and a further message was sent, and it
        // did NOT crash — the next `+` copies the view into a plain ArrayList
        // before anything can invalidate it. So this line is hardening, not the
        // proven cause of the reported CME. See the long note on `uiMessages`.
        // (`deletedMessages` above already copies; this line did not.)
        val kept = messages.subList(0, index).toList()
        _messages.value = kept
        if (_streamingById.value.isNotEmpty()) {
            val keptIds = kept.mapTo(mutableSetOf()) { it.id }
            retainStreamFlushStates(keptIds)
            _streamingById.value = _streamingById.value.filterKeys { it in keptIds }
        }
        revokeMemoryWritesInDeletedMessages(deletedMessages)

        val sid = realSessionId.takeIf { it.isNotEmpty() } ?: sessionId
        // Visible-user index of the *edited* message — count user turns
        // strictly before `index`, which is the 0-based ordinal of the
        // edited turn itself.
        val visibleUserIndex = messages.subList(0, index).count { it.role == "user" }
        val dbMessages = chatRepository.loadMessages(sid)
        var visibleUserCount = 0
        var cutoffSortOrder = -1
        for (entity in dbMessages) {
            if (entity.role == "user") {
                val hasText = try {
                    val arr = org.json.JSONArray(entity.partsJson)
                    (0 until arr.length()).any { i ->
                        val o = arr.getJSONObject(i)
                        // [T-android-retry-attachment-loss] Exclude the now-
                        // persisted <user-attached-files> XML text part so this
                        // "is this a visible user bubble?" count stays identical
                        // to pre-XML-persistence behaviour. An attachments-only
                        // turn must NOT flip to hasText just because the XML
                        // inventory is now a text part — that would shift the
                        // retry/edit cutoff onto the wrong message.
                        // [T-ios-retry-anchor-synthetic-user] Likewise exclude
                        // resume()'s synthetic stop-continue <system-reminder>
                        // user row — it has no UI bubble, so counting it shifts
                        // the cutoff one user message too early.
                        o.optString("type") == "text" &&
                            stripAttachedFilesXml(o.optString("value", "")).isNotBlank() &&
                            !o.optString("value", "").trimStart().startsWith("<system-reminder>")
                    }
                } catch (_: Exception) { true }
                if (hasText) {
                    if (visibleUserCount == visibleUserIndex) {
                        // ChatDao.deleteMessagesAfter is `sort_order >= keepCount`
                        // → passing this row's sortOrder deletes IT and everything
                        // after, which is exactly what edit semantics want.
                        cutoffSortOrder = entity.sortOrder
                        break
                    }
                    visibleUserCount++
                }
            }
        }
        if (cutoffSortOrder >= 0) {
            chatRepository.deleteMessagesAfter(sid, cutoffSortOrder)
        }
        agentHistory.clear()
        toolLoopDetector.reset()
        val remaining = chatRepository.loadMessages(sid)
        for (entity in remaining) {
            agentHistory.add(entity.toLLMMessage())
        }
        AppLogger.info(
            TAG_STREAM,
            "✏️ truncateBeforeEdit cutoffSortOrder=$cutoffSortOrder remaining=${remaining.size}"
        )
    }

    /**
     * Enqueue a prompt to be injected into the currently running agent loop.
     * The message appears immediately in the chat with isQueued=true; when the
     * current agent loop finishes, drainQueuedPrompts() consumes the queue.
     * Mirrors iOS AIChatViewModel.enqueuePrompt().
     */
    // nanoMuse: a queued line keeps its original Pet even when sent again after a remote task.
    fun enqueuePrompt(text: String) = nmEnqueuePrompt(text, io.github.nanomuse.pet.PetEvents.generation(context))

    private fun nmEnqueuePrompt(text: String, petGeneration: Long?) {
        val trimmed = text.trim()
        val draft = _attachments.value
        if ((trimmed.isBlank() && draft.isEmpty()) || !_isStreaming.value) return
        if (nmImageQuestion(text, draft, petGeneration)) return
        // nanoMuse: the explicit local command must not become part of a queued chat batch.
        if (nmLocalImageCommand(trimmed, petGeneration)) {
            nmShowImageCommandHint(text)
            return
        }

        // nanoMuse: same decision as a direct send, before chat trim or batching.
        val referenceEdit = nmReferenceEdit(text, draft, petGeneration)
        val pendingAttachments = if (referenceEdit == null) {
            if (nmRejectUnsentReference(text, draft)) return
            draft
        } else nmReferenceDraftAttachments(text, draft, referenceEdit)
        if (referenceEdit != null && !nmReferenceEditReady(text, pendingAttachments, referenceEdit, queued = true)) return
        val prompt = QueuedPrompt(
            id = "queued_${System.currentTimeMillis()}_${(Math.random() * 1_000_000).toInt()}",
            text = trimmed,
            attachments = pendingAttachments,
            petGeneration = petGeneration, // nanoMuse: null means this is an automated prompt.
            referenceEdit = referenceEdit,
        )
        _promptQueue.value = _promptQueue.value + prompt

        val attachmentNames = pendingAttachments.map { it.fileName }
        val imageUris = pendingAttachments.filter { it.isImage }.map { it.uri }
        val attachmentUris = pendingAttachments.filterNot { it.isImage }.map { it.uri }
        val chatMsg = ChatMessage(
            id = "queued_msg_${prompt.id}",
            role = "user",
            content = trimmed,
            imageUris = imageUris,
            attachmentNames = attachmentNames,
            attachmentUris = attachmentUris,
            isQueued = true,
            queuedPromptId = prompt.id,
            isLocalReferenceEdit = referenceEdit != null, // nanoMuse: no retry through chat before handoff.
        )
        _messages.value = _messages.value + chatMsg
        clearAttachments()
        if (referenceEdit != null) clearShareInjectedFlag()
        Log.i(TAG, "Enqueued prompt (${trimmed.length}ch, ${pendingAttachments.size} attachments), queue=${_promptQueue.value.size}")
    }

    /** Remove a queued prompt and its chat message by prompt id. */
    fun removeQueuedPrompt(promptId: String) {
        _promptQueue.value = _promptQueue.value.filterNot { it.id == promptId }
        _messages.value = _messages.value.filterNot { it.queuedPromptId == promptId }
    }

    /** Withdraw a queued message before it gets injected into the agent loop. */
    fun withdrawQueuedMessage(messageId: String) {
        val msg = _messages.value.firstOrNull { it.id == messageId } ?: return
        if (!msg.isQueued) return
        val pid = msg.queuedPromptId ?: return
        _promptQueue.value = _promptQueue.value.filterNot { it.id == pid }
        _messages.value = _messages.value.filterNot { it.id == messageId }
        Log.i(TAG, "Withdrew queued message, queue=${_promptQueue.value.size}")
    }

    /**
     * [T-android-queued-message-interrupt-on-toolclose] Mid-tool-loop
     * interrupt: take everything in [_promptQueue] right now, finalize the
     * just-finished assistant bubble in the UI, persist a fresh user
     * message carrying the queued text + attachments, append an assistant
     * "bridge" entry into [agentHistory] (so Anthropic's
     * mergeConsecutiveSameRole doesn't fold the queued user msg into the
     * preceding tool_result), and spawn a new assistant placeholder for
     * the next iteration's response.
     *
     * Returns an [InjectedTurn] carrying the new assistantId (which the
     * caller swaps into its loop-scope `assistantId` before `continue`-ing
     * the agent loop), or `null` if every queued prompt was empty after
     * attachment processing (caller falls through to a normal next-turn
     * dispatch in that case).
     *
     * Mirrors iOS `injectQueuedPromptsAsNewTurn`
     * (AIChatViewModel.swift:2794). Unlike iOS we don't persist the bridge
     * entry — its sole purpose is to break up the consecutive-user run for
     * the next API call; chat history reconstruction would just hide it.
     */
    private data class InjectedTurn(
        val newAssistantId: String,
        val explicitImageRequest: Boolean,
        val imageShortcut: Shortcut.Image?,
    )

    // nanoMuse: one image edit owns one person's saved row, never a merged batch.
    private fun nmTakeQueuedBatch(): List<QueuedPrompt> {
        val all = _promptQueue.value
        val chatBatch = all.takeWhile { it.referenceEdit == null }
        _promptQueue.value = all.drop(chatBatch.size)
        return chatBatch
    }

    private suspend fun injectQueuedPromptsAsNewTurn(
        finishedAssistantId: String,
        finishedAccumulatedText: String,
        finishedAllToolBlocks: List<AssistantBlock>,
    ): InjectedTurn? {
        if (_promptQueue.value.isEmpty()) return null
        val queued = nmTakeQueuedBatch() // nanoMuse: don't mix an edit's reference with another request.
        if (queued.isEmpty()) return null

        // [T-android-queued-message-duplicated-on-inject] REMOVE the queued
        // placeholder bubbles (the ones enqueuePrompt added with
        // id="queued_msg_…") for the prompts we're injecting. Step (c) below
        // appends a single combined user bubble (id=userEntity.id) for the same
        // text — so flipping isQueued=false and KEEPING the placeholders (the
        // old behaviour) rendered the message TWICE: once as the un-queued
        // placeholder, once as the injected bubble. drainQueuedPrompts reuses
        // its placeholders and never re-appends, so it didn't dupe; this mid-
        // loop inject path appends a fresh bubble, so the placeholders must go.
        val queuedIds = queued.map { it.id }.toSet()
        val msgsAfterUnqueue = _messages.value.filterNot { m ->
            m.queuedPromptId != null && queuedIds.contains(m.queuedPromptId)
        }

        // Build the combined user message from all queued prompts.
        val sid = ensureSession()
        val combinedAttachments = queued.flatMap { it.attachments }
        val prepared = prepareUserAttachments(combinedAttachments, sid)

        val combinedParts = mutableListOf<AgentContentPart>()
        val combinedText = StringBuilder()
        for (prompt in queued) {
            if (prompt.text.isNotEmpty()) {
                if (combinedText.isNotEmpty()) combinedText.append("\n\n")
                combinedText.append(prompt.text)
                combinedParts.add(AgentContentPart.Text(prompt.text))
            }
        }
        prepared.imageParts.forEachIndexed { idx, part ->
            val path = if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
                    part.linuxPath else prepared.imageUploadPaths.getOrNull(idx) // nanoMuse: retain this image's own path.
            if (path != null) combinedParts.add(AgentContentPart.Text("[attached image: $path]"))
            combinedParts.add(AgentContentPart.ImageData(part.data, part.mimeType, linuxPath = path, noVisionPlaceholder = visionPlaceholderFor(path)))
        }
        prepared.attachedFilesXml?.let { combinedParts.add(AgentContentPart.Text(it)) }

        // Guard: every queued prompt produced no content (no text, no
        // image). An empty user msg is a 400 from every provider. Skip —
        // the caller falls through to a normal next-turn dispatch so the
        // loop doesn't spin.
        if (combinedParts.isEmpty()) {
            AppLogger.warning(
                TAG_STREAM,
                "injectQueuedPromptsAsNewTurn: ${queued.size} queued prompt(s) produced no content, skipping",
            )
            return null
        }

        // Bridge entry into agentHistory ONLY (not persisted). The tail
        // before this call is user(tool_result); without the bridge the
        // queued user message becomes two consecutive user roles and the
        // provider merges them — exactly the regression iOS hit at #579.
        // Empty/whitespace-only bridge text would itself be merged out by
        // some sanitizers; keep a small visible string for parity with iOS.
        agentHistory.add(
            LLMMessage(
                role = LLMMessage.Role.ASSISTANT,
                content = "(Interrupted mid-task by a new user message. Decide based on the new message and overall context whether the prior task should continue — do not forget or abandon it unless the user explicitly says to stop, or the new message makes clear it is no longer needed.)",
                contentParts = listOf(
                    AgentContentPart.Text("(Interrupted mid-task by a new user message. Decide based on the new message and overall context whether the prior task should continue — do not forget or abandon it unless the user explicitly says to stop, or the new message makes clear it is no longer needed.)"),
                ),
            ),
        )

        // Persist the queued user message as its own DB row + append to
        // agentHistory so the next API call carries it.
        val userText = combinedText.toString()
        // [T-android-paste-mediaref] Queued prompts carry markers too.
        //
        // sendMessage hands off to enqueuePrompt whenever a turn is already
        // streaming, and it no longer expands markers before doing so — so
        // without this the queued row would persist a literal `[Pasted#3]` and
        // the model would receive the marker instead of the text.
        val queuedPaste = buildPastedParts(userText, sid)
        if (queuedPaste != null) {
            _pastedTexts.value = _pastedTexts.value.filterNot { it.id in queuedPaste.consumedIds }
        }
        val userPartsJson = buildUserPartsJson(
            userText,
            prepared.mediaRefPartsJson,
            prepared.attachedFilesXml,
            bodyPartsJson = queuedPaste?.partsJson,
        )
        val userEntity = chatRepository.appendMessage(sid, "user", userPartsJson)
        // nanoMuse: one saved row can contain several queued person messages and routine prompts.
        io.github.nanomuse.pet.PetEvents.queuedChats(context, userEntity.id, queued.map {
            io.github.nanomuse.pet.PetQueuedOrigin(it.id, it.petGeneration)
        })
        io.github.nanomuse.sync.ConversationSync.sent(sid) // nanoMuse: pushed at send (C8), then "working" (C9)
        agentHistory.add(
            LLMMessage(
                role = LLMMessage.Role.USER,
                // Expanded for the model; the persisted row above stays small.
                content = queuedPaste?.modelText ?: userText,
                imageParts = prepared.imageParts,
                contentParts = queuedPaste?.let { p ->
                    // Replace the whole LEADING RUN of text parts with the one
                    // expanded body, then keep everything after it.
                    //
                    // Not "index 0": each queued prompt contributes its own text
                    // part, and combinedText joined them with blank lines —
                    // p.modelText is the expansion of that join, so it stands
                    // for all of them. The image and <user-attached-files> parts
                    // that follow must survive untouched.
                    val bodyCount = combinedParts.takeWhile { it is AgentContentPart.Text }.size
                    listOf(AgentContentPart.Text(p.modelText)) + combinedParts.drop(bodyCount)
                } ?: combinedParts,
                dbMessageId = userEntity.id,
            ),
        )

        // Finalize the just-finished assistant bubble in the UI on Main:
        // (a) un-queue the queued chat bubbles, (b) flush the side-channel
        // delta into the canonical row and clear isStreaming /
        // isAwaitingModelResponse, then (c) append the freshly-created
        // queued user ChatMessage + a NEW empty assistant placeholder so
        // the next iteration's streaming writes target the new bubble.
        val newAssistantId = "assistant_${System.currentTimeMillis()}"
        withContext(Dispatchers.Main) {
            // (a) + (b) one emit: build the post-finalize list.
            _messages.value = msgsAfterUnqueue
            updateAssistantMessage(
                finishedAssistantId,
                finishedAccumulatedText,
                false,
                finishedAllToolBlocks,
                isAwaitingModelResponse = false,
            )
            // (c) — append the queued user bubble + the new assistant
            // placeholder. Mirrors sendMessage's user-bubble append shape so
            // attachments / images / file chips render the same.
            val queuedUserMsg = ChatMessage(
                id = userEntity.id,
                role = "user",
                content = userText,
                imageUris = prepared.imageUris,
                attachmentNames = prepared.attachmentNames,
                attachmentUris = prepared.nonImageUris,
            )
            val nextAssistantMsg = ChatMessage(
                id = newAssistantId,
                role = "assistant",
                content = "",
                isStreaming = true,
                isAwaitingModelResponse = true,
                thinkingLevel = _thinkingLevel.value,
            )
            _messages.value = _messages.value + queuedUserMsg + nextAssistantMsg
            // Note: ChatScreen's `lastUserAppendMs` (the trailing-row
            // ScrollPin send-grace window) is updated reactively by
            // ChatScreen's `LaunchedEffect(messages.size)` user-send hook
            // when messages.size grows — appending the queuedUserMsg above
            // bumps the size, so the pin window opens just like a normal
            // send. No direct write needed from here (and we couldn't —
            // `lastUserAppendMs` lives in ChatScreen's composition scope).
        }

        AppLogger.info(
            TAG_STREAM,
            "injectQueuedPromptsAsNewTurn: injected ${queued.size} queued prompt(s) as new turn, " +
                "finishedId=$finishedAssistantId newId=$newAssistantId",
        )
        val person = queued.singleOrNull()
        val personWithoutMedia = person != null && person.petGeneration != null && person.attachments.isEmpty() && queuedPaste == null
        val explicitImageRequest = personWithoutMedia && nmExplicitImageRequest(person!!.text)
        val imageShortcut = person?.let {
            ai.tama.router.ImageShortcutEligibility.select(
                it.text, ai.tama.router.ImageShortcutContext(
                    person = it.petGeneration != null, batchSize = queued.size,
                    hasAttachments = it.attachments.isNotEmpty(), hasPastedContent = queuedPaste != null,
                    editing = _editingMessageId.value != null, sharedContent = _hasInjectedShareContent.value,
                    parallelTest = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test",
                ),
            )
        }
        return InjectedTurn(newAssistantId, explicitImageRequest, imageShortcut)
    }

    /**
     * Drain queued prompts after an agent loop finishes. Each queued prompt is
     * appended to agentHistory, persisted, and re-runs the agent loop.
     * Mirrors iOS AIChatViewModel.drainQueuedPrompts().
     */
    private suspend fun drainQueuedPrompts(
        provider: LLMProvider,
        fallbackStrategy: com.openminis.app.data.model.FallbackStrategy,
        routinePrompt: TestRoutinePrompt? = null, // nanoMuse: local batches following a verified alarm.
        onTerminalFailure: () -> Unit,
    ) {
        while (_promptQueue.value.isNotEmpty()) {
            val queued = nmTakeQueuedBatch() // nanoMuse: preserve standalone reference-edit boundaries.
            if (queued.isEmpty()) return // nanoMuse: nmFinishChatStream takes the edit after releasing the slot.
            Log.i(TAG, "📨[DRAIN] Draining ${queued.size} queued prompt(s): " +
                queued.joinToString(", ") { "${it.id}=${it.text.length}ch" })

            // Flip isQueued=false on corresponding chat messages so they render as sent.
            // T189: also clear queuedPromptId so a later retry of this bubble
            // doesn't try to drop a phantom queue entry (and so the field state
            // matches what retryFromMessage's truncate path now produces).
            val queuedIds = queued.map { it.id }.toSet()
            _messages.value = _messages.value.map { m ->
                if (m.queuedPromptId != null && queuedIds.contains(m.queuedPromptId)) {
                    m.copy(isQueued = false, queuedPromptId = null)
                } else m
            }

            // Build a combined user message (text + images from all queued prompts).
            // Persist as a single row.
            val sid = ensureSession()
            val combinedAttachments = queued.flatMap { it.attachments }
            val prepared = prepareUserAttachments(combinedAttachments, sid)

            // T132: same shape as sendMessage — caption(s) first, then for each
            // image emit "[attached image: <path>]" + ImageData, finally the
            // <user-attached-files> XML. Keeps caption adjacent to image and
            // lets the agent re-read the file via read_image.
            val combinedParts = mutableListOf<AgentContentPart>()
            val combinedText = StringBuilder()
            for (prompt in queued) {
                if (prompt.text.isNotEmpty()) {
                    if (combinedText.isNotEmpty()) combinedText.append("\n\n")
                    combinedText.append(prompt.text)
                    combinedParts.add(AgentContentPart.Text(prompt.text))
                }
            }
            prepared.imageParts.forEachIndexed { idx, part ->
                val path = if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
                    part.linuxPath else prepared.imageUploadPaths.getOrNull(idx) // nanoMuse: retain this image's own path.
                if (path != null) combinedParts.add(AgentContentPart.Text("[attached image: $path]"))
                combinedParts.add(AgentContentPart.ImageData(part.data, part.mimeType, linuxPath = path, noVisionPlaceholder = visionPlaceholderFor(path)))
            }
            prepared.attachedFilesXml?.let { combinedParts.add(AgentContentPart.Text(it)) }

            val userText = combinedText.toString()
            // [T-android-paste-mediaref] Same marker handling as the mid-loop
            // inject path above — see the note there for why queued prompts
            // need it at all.
            val drainPaste = buildPastedParts(userText, sid)
            if (drainPaste != null) {
                _pastedTexts.value =
                    _pastedTexts.value.filterNot { it.id in drainPaste.consumedIds }
            }
            val userPartsJson = buildUserPartsJson(
                userText,
                prepared.mediaRefPartsJson,
                prepared.attachedFilesXml,
                bodyPartsJson = drainPaste?.partsJson,
            )
            val queuedRow = chatRepository.appendMessage(sid, "user", userPartsJson) // nanoMuse: identify the saved batch.
            if (routinePrompt != null) { // nanoMuse: no handoff for an unpersisted batch or a queued reference edit.
                kotlin.coroutines.coroutineContext.ensureActive()
                routinePrompt.queuedTurnSaved(_messages.value.lastOrNull { it.role == "assistant" }?.id)
            }
            // nanoMuse: count only queued person messages, after persistence, without their text.
            io.github.nanomuse.pet.PetEvents.queuedChats(context, queuedRow.id, queued.map {
                io.github.nanomuse.pet.PetQueuedOrigin(it.id, it.petGeneration)
            })
            io.github.nanomuse.sync.ConversationSync.sent(sid) // nanoMuse: pushed at send (C8), then "working" (C9)

            agentHistory.add(LLMMessage(
                role = LLMMessage.Role.USER,
                content = drainPaste?.modelText ?: userText,
                imageParts = prepared.imageParts,
                contentParts = drainPaste?.let { p ->
                    val bodyCount = combinedParts.takeWhile { it is AgentContentPart.Text }.size
                    listOf(AgentContentPart.Text(p.modelText)) + combinedParts.drop(bodyCount)
                } ?: combinedParts,
                dbMessageId = queuedRow.id,
            ))

            try {
                val person = queued.singleOrNull()
                val personWithoutMedia = person != null && person.petGeneration != null &&
                    person.attachments.isEmpty() && drainPaste == null
                val shortcut = person?.let {
                    ai.tama.router.ImageShortcutEligibility.select(
                        it.text, ai.tama.router.ImageShortcutContext(
                            person = it.petGeneration != null, batchSize = queued.size,
                            hasAttachments = it.attachments.isNotEmpty(), hasPastedContent = drainPaste != null,
                            editing = _editingMessageId.value != null, sharedContent = _hasInjectedShareContent.value,
                            parallelTest = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test",
                        ),
                    )
                }
                if (shortcut != null) {
                    // One standalone person request remains a zero-chat-model shortcut,
                    // even when it waited behind another turn. Replace its temporary UI
                    // id with the persisted id so later edits/retries address the right row.
                    val queuedUiId = "queued_msg_${person!!.id}"
                    withContext(Dispatchers.Main) {
                        _messages.value = _messages.value.map { if (it.id == queuedUiId) it.copy(id = queuedRow.id) else it }
                    }
                    nmRunImageShortcut(sid, shortcut) { reply ->
                        if (!reply.success) onTerminalFailure()
                        withContext(Dispatchers.Main) { nmAppendAssistantLine(sid, reply.text) }
                    }
                } else {
                    val imageRequested = personWithoutMedia && nmExplicitImageRequest(person!!.text)
                    val handledLocally = runAgentLoop(
                        provider = this@ChatViewModel.currentProvider ?: provider,
                        promptInput = nmCapturePromptInput(),
                        fallbackProviders = buildFallbackProviders(this@ChatViewModel.currentProvider ?: provider),
                        fallbackStrategy = fallbackStrategy,
                        explicitImageRequest = imageRequested,
                        onTerminalFailure = onTerminalFailure,
                    )
                    if (!handledLocally) nmAfterTurn() // model turns only
                }
            } catch (e: CancellationException) {
                Log.d(TAG, "Agent loop (queued-drain) cancelled")
                // Cancel mid-drain: cancelStream() will check _promptQueue
                // and call resumeQueueAfterCancel() if anything's still pending,
                // so just propagate.
                throw e
            } catch (e: Exception) {
                logTurnFailure(null, "Agent loop (queued-drain) error", e)
                setInlineError(e) // nanoMuse: preserve the failing call's diagnostic
                onTerminalFailure()
                break
            }
        }
    }

    // nanoMuse: StarPrompt counts a task only for a turn the person started (composer, idea or
    // goal card) after the first conversation was over. The screens mark that just before
    // sendMessage; routines, the feed and goal checks (HeadlessChatRunner) never do, and the
    // screen takes the flag back when the stream ends.
    @Volatile private var nmCountableTurn = false

    fun nmMarkPersonTurn() {
        val fc = nmFirstConversation
        val sid = realSessionId.ifEmpty { sessionId }
        nmCountableTurn = io.github.nanomuse.community.StarPrompt.Gate.countsAsTask(
            personStarted = true,
            firstConversationOver = !fc.isBoundTo(sid) || fc.phase == io.github.nanomuse.onboarding.Phase.DONE,
        )
    }

    /** Whether the turn that just ended was one of the person's; reading it clears it. */
    fun nmTakeCountableTurn(): Boolean = nmCountableTurn.also { nmCountableTurn = false }

    // nanoMuse: cancellation targets the receipt belonging to the current stream.
    private var nmHeadlessReceipt: io.github.nanomuse.hub.HeadlessTurn.Receipt? = null
    private var nmRoutinePrompt: TestRoutinePrompt? = null // nanoMuse: timeout/Stop also require the alarm's job.

    // nanoMuse: a remote prompt must not consume a person's unsent media, paste or edit.
    private fun nmHeadlessHasLocalComposerState(): Boolean =
        com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test" &&
            (_attachments.value.isNotEmpty() || _pastedTexts.value.isNotEmpty() ||
                _editingMessageId.value != null || _hasInjectedShareContent.value)

    private fun nmHeadlessCanTakeChat(text: String): Boolean =
        !_isStreaming.value && !_isCompacting.value && nmHeadlessReceipt?.pending != true &&
            text.isNotBlank() && !nmHeadlessHasLocalComposerState()

    // nanoMuse: persistent remote turns must start now and own their saved user row.
    internal fun nmSendHeadless(text: String, receipt: io.github.nanomuse.hub.HeadlessTurn.Receipt) {
        if (!nmHeadlessCanTakeChat(text) || checkContextBeforeSend() == PreSendContextAction.ASK_USER) return
        // Auto-compaction still runs in the normal outgoing-request guard. Do not
        // enqueue or leave a prompt for a later dialog after reporting refusal.
        sendMessage(text, skipContextCheck = true, headless = receipt)
    }

    // nanoMuse: a new Test alarm has no right to a local draft, parked send or queued edit.
    internal suspend fun nmAwaitRoutineSessionLoaded() { sessionLoaded.first { it } }

    private fun nmRoutinePromptCanTakeChat(routine: TestRoutinePrompt): Boolean =
        ai.tama.scheduled.TestRoutineWrites.enabled && sessionLoaded.value && activeSessionId == routine.sessionId &&
            _inputText.value.isEmpty() && pendingSendText == null && _promptQueue.value.isEmpty()

    internal fun nmSendRoutinePrompt(text: String, routine: TestRoutinePrompt) {
        if (!nmRoutinePromptCanTakeChat(routine) || !nmHeadlessCanTakeChat(text) ||
            checkContextBeforeSend() == PreSendContextAction.ASK_USER) return
        sendMessage(text, skipContextCheck = true, headless = routine.receipt, routinePrompt = routine)
    }

    internal fun nmCancelRoutinePrompt(routine: TestRoutinePrompt) {
        val owner = streamJob
        if (owner?.isActive == true && routine.owns(owner)) nmCancelHeadless(routine.receipt)
    }

    // nanoMuse: an expired wait cannot cancel a later local or remote turn.
    internal fun nmCancelHeadless(receipt: io.github.nanomuse.hub.HeadlessTurn.Receipt) {
        if (nmHeadlessReceipt === receipt) nmCancelHeadless(receipt.turnId)
    }

    // nanoMuse: remote Stop cannot end local queued work after its own turn completed.
    internal fun nmCancelHeadless(turnId: String): Boolean =
        io.github.nanomuse.hub.HeadlessTurn.stop(nmHeadlessReceipt, turnId) { cancelStream() }

    fun sendMessage(text: String) = nmSendMessage(text, io.github.nanomuse.pet.PetEvents.generation(context)) // nanoMuse: capture at submission.

    internal fun nmSendAutomatedMessage(text: String) = nmSendMessage(text, null) // nanoMuse: routines and RPCs are not typed on this phone.

    private fun nmLocalImageCommand(text: String, petGeneration: Long?): Boolean =
        petGeneration != null && com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test" &&
            ai.tama.router.ShortcutParser.isImageCommand(text)

    private fun nmShowImageCommandHint(text: String) {
        appendSystemInfo(context.getString(R.string.nm_image_command_hint), "info")
        if (_inputText.value.isEmpty()) _inputText.value = text
    }

    private fun nmSendMessage(text: String, petGeneration: Long?, fromQueue: Boolean = false) { // nanoMuse: null is an automated prompt.
        if (nmImageQuestion(text, _attachments.value, petGeneration)) return
        // nanoMuse: explicit device work is routed before any local model or avatar action.
        if (nmRemoteBridge.send(text, io.github.nanomuse.hub.Hub.others(context),
                _attachments.value.isNotEmpty() || _pastedTexts.value.isNotEmpty(), _isCompacting.value,
                onUserSaved = { id -> petGeneration?.let { io.github.nanomuse.pet.PetEvents.chat(context, id, it) } })) {
            nmImageRetryOffer.clear()
            return
        }
        if (_isStreaming.value) { nmEnqueuePrompt(text, petGeneration); return }
        // nanoMuse: only an explicit answer to our own latest retry question can
        // start a fresh image attempt. Existing cost and permission checks still apply.
        if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test") {
            val retry = nmImageRetryOffer.consume(
                activeSessionId, _messages.value.lastOrNull { it.queuedPromptId == null }?.id, text,
                eligible = petGeneration != null && !_isCompacting.value && _attachments.value.isEmpty() &&
                    _pastedTexts.value.isEmpty() && _editingMessageId.value == null && !_hasInjectedShareContent.value,
                nowMillis = android.os.SystemClock.elapsedRealtime(),
            )
            if (retry != null && petGeneration != null) { nmStartImageShortcut(text, petGeneration, retry); return }
        }
        // nanoMuse: an automated prompt must not trigger a paid avatar request on its own.
        val imageCommand = nmLocalImageCommand(text, petGeneration)
        // nanoMuse: a standalone edit has no chat, OAuth refresh or vision preflight.
        // A queued item already made this decision against its own draft at submission.
        if (!fromQueue) {
            val pendingAttachments = _attachments.value
            nmReferenceEdit(text, pendingAttachments, petGeneration)?.let { edit ->
                val proposed = nmReferenceDraftAttachments(text, pendingAttachments, edit)
                if (nmReferenceEditReady(text, proposed, edit)) {
                    nmStartImageShortcut(text, requireNotNull(petGeneration), edit, proposed)
                }
                return
            }
        }
        if (nmRejectUnsentReference(text, _attachments.value)) return
        if (!imageCommand && petGeneration != null && nmInterceptAvatar(text, petGeneration)) { nmCountableTurn = false; return }
        // Both branches are explicit so the same decision can be tested with a
        // fake chat client; automated, busy or media-bearing turns fall through.
        ai.tama.router.ImageShortcutEligibility.dispatch(
            text, ai.tama.router.ImageShortcutContext(
                person = petGeneration != null, hasAttachments = _attachments.value.isNotEmpty(),
                hasPastedContent = _pastedTexts.value.isNotEmpty(), editing = _editingMessageId.value != null,
                sharedContent = _hasInjectedShareContent.value, busy = _isStreaming.value || _isCompacting.value,
                parallelTest = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test",
            ),
            image = { image -> nmStartImageShortcut(text, requireNotNull(petGeneration), image) },
            chat = {
                if (imageCommand) nmShowImageCommandHint(text)
                else sendMessage(text, skipContextCheck = false, petGeneration = petGeneration)
            },
        )
    }

    // nanoMuse: classify the person's submitted caption, not how the photo reached the composer.
    private fun nmReferenceEdit(text: String, attachments: List<InputAttachment>, person: Long?): Shortcut.ReferenceEdit? =
        ReferenceEditIntent.select(text, attachments.any { it.isImage }, person != null,
            com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test",
            afterLocalEdit = nmLastUserReferenceEdit())

    // A question does not enter either the editor or the inference queue, even while busy.
    private fun nmImageQuestion(text: String, draft: List<InputAttachment>, person: Long?): Boolean {
        if (com.openminis.app.BuildConfig.APPLICATION_ID != "ai.tama.assistant.tamav2test" || person == null) return false
        val topic = ImageConversationQuestion.select(text, draft.any { it.isImage && it.referenceFrom == null }) ?: return false
        if (!_isStreaming.value) {
            nmClearImageDiagnostic()
            _nmDiagnosticFailure.value = null
        }
        appendSystemInfo(context.getString(when (topic) {
            ImageConversationQuestion.EDIT_CAPABILITY -> R.string.nm_reference_edit_how
            ImageConversationQuestion.CONFIRM_PRICE -> R.string.nm_image_price_explanation
            ImageConversationQuestion.READ_PREVIOUS -> R.string.nm_image_read_previous
        }), "info")
        return true
    }

    private fun nmRejectUnsentReference(text: String, draft: List<InputAttachment>): Boolean {
        if (draft.none { it.referenceFrom != null }) return false
        // Do not turn a proposed edit photo into a vision or remote chat attachment.
        nmReferenceEditDraftNotice(R.string.nm_reference_edit_describe_change)
        if (_inputText.value.isEmpty()) _inputText.value = text
        return true
    }

    private fun nmReferenceDraftAttachments(text: String, draft: List<InputAttachment>, edit: Shortcut.ReferenceEdit): List<InputAttachment> {
        if (edit.minimumReferences > 1 || draft.isNotEmpty() || _editingMessageId.value != null || _pastedTexts.value.isNotEmpty() ||
            _hasInjectedShareContent.value || realSessionId.isEmpty() || !ReferenceEditIntent.canReuseLatest(text, nmLastUserReferenceEdit())) return draft
        val sid = activeSessionId
        val rows = _messages.value.asReversed().asSequence().filter { !it.isQueued && !it.isStreaming }.map { row ->
            ConversationImages.Row(
                row.id, row.persistedImageCount.takeIf { row.role == "user" } ?: 0,
                row.imageUris.singleOrNull()?.let(::nmLocalImageFile),
                row.content.takeIf { row.role == "assistant" }, row.savedLocalImage,
                row.toolBlocks.any { it.imageFilePath != null },
            )
        }
        return listOfNotNull(ConversationImages.latest(context.filesDir, sid, rows)?.let { nmChatReference(sid, it) })
    }

    private fun nmLocalImageFile(uri: Uri): java.io.File? = uri.path?.takeIf { uri.scheme == "file" && uri.authority.isNullOrEmpty() }
        ?.let { java.io.File(it) }

    private fun nmChatReference(sid: String, source: ConversationImages.Source) = InputAttachment(
        fileName = context.getString(R.string.nm_reference_edit_chat_photo), uri = Uri.fromFile(source.file),
        mimeType = "image/*", kind = InputAttachment.Kind.IMAGE,
        referenceFrom = InputAttachment.ChatImageSource(sid, source.messageId),
    )

    /** The gallery's explicit choice can name a legacy local image without trusting its Markdown. */
    internal fun nmChooseChatReference(session: String, messageId: String, model: Any): Boolean {
        val draft = _attachments.value
        if (com.openminis.app.BuildConfig.APPLICATION_ID != "ai.tama.assistant.tamav2test" || session != activeSessionId ||
            draft.size >= ReferenceEditAttachment.MAX_COUNT || draft.any { !it.isImage } || _editingMessageId.value != null || _pastedTexts.value.isNotEmpty() ||
            _hasInjectedShareContent.value || _isCompacting.value) return false
        val row = _messages.value.lastOrNull { it.id == messageId && !it.isQueued && !it.isStreaming } ?: return false
        val candidate = when (model) {
            is java.io.File -> model
            is Uri -> nmLocalImageFile(model)
            else -> null
        } ?: return false
        val belongsToRow = when (row.role) {
            "user" -> row.imageUris.any { nmLocalImageFile(it) == candidate }
            "assistant" -> ConversationImages.displaysOutput(row.content, candidate.name)
            else -> false
        }
        if (!belongsToRow) return false
        val file = ConversationImages.ownedFile(context.filesDir, session, candidate) ?: return false
        val proposed = nmChatReference(session, ConversationImages.Source(messageId, file))
        if (draft.any { it.uri == proposed.uri }) return false
        _attachments.value = draft + proposed
        return true
    }

    // nanoMuse: once recognized as an edit, an invalid draft must not fall through to chat.
    private fun nmReferenceEditReady(
        text: String, attachments: List<InputAttachment>, edit: Shortcut.ReferenceEdit, queued: Boolean = false,
    ): Boolean {
        val problem = when {
            queued && _editingMessageId.value != null -> R.string.nm_prompt_size_busy
            _isCompacting.value -> R.string.nm_reference_edit_compacting
            edit.minimumReferences > attachments.size && edit.minimumReferences > 1 -> R.string.nm_reference_edit_needs_two
            attachments.isEmpty() && _editingMessageId.value == null -> R.string.nm_reference_edit_choose_chat_photo
            attachments.size !in edit.minimumReferences..ReferenceEditAttachment.MAX_COUNT || attachments.any { !it.isImage } ->
                R.string.nm_reference_edit_attachment
            else -> return true
        }
        nmReferenceEditDraftNotice(problem)
        if (_inputText.value.isEmpty()) _inputText.value = text
        return false
    }

    private fun nmReferenceEditDraftNotice(problem: Int) {
        nmClearImageDiagnostic()
        _nmDiagnosticFailure.value = null
        appendSystemInfo(context.getString(R.string.nm_reference_edit_title) + " · " +
            context.getString(R.string.nm_image_route_line, context.getString(R.string.nm_image_no_route)) +
            " " + context.getString(problem), "info")
    }

    // nanoMuse: an orphaned local edit must not reload as a paused agent request.
    private fun nmLastUserReferenceEdit(): Boolean {
        return _messages.value.lastOrNull { it.role == "user" && !it.isQueued }?.isLocalReferenceEdit == true
    }

    // nanoMuse: isolated instrumentation can replace the editor's I/O, per VM only.
    internal var nmReferenceEditorFixture: ReferenceImageEditor? = null
        set(value) {
            check(com.openminis.app.BuildConfig.DEBUG)
            field = value
        }

    private suspend fun nmRunReferenceEdit(
        sid: String, image: Shortcut.ReferenceEdit, references: List<ReferenceEditAttachment.Saved>,
        commit: suspend (ImageShortcutRunner.Reply) -> Unit,
    ) {
        val owner = kotlin.coroutines.coroutineContext[Job]
        nmActiveImageShortcutCall = owner
        _canResume.value = false
        val profile = DiagnosticReport.selectedProfile(_nmProfileOverride.value?.name)
        var evidence: DiagnosticReport.ImageAttempt? = null
        var eligibility: LocalEligibility? = null
        nmClearImageDiagnostic() // nanoMuse: never report the previous decision as this edit.
        try {
            val editor = (if (com.openminis.app.BuildConfig.DEBUG) nmReferenceEditorFixture else null) ?: ReferenceImageEditor(context)
            val result = editor.run(sid, image, references, nmFreeImageOnly(), profile,
                showReferencePreview = true, onSelection = { eligibility = it }) { evidence = it }
            kotlin.coroutines.coroutineContext.ensureActive()
            withContext(Dispatchers.Main) {
                if (activeSessionId != sid) throw CancellationException("Chat changed before reference edit reply")
                _nmDiagnosticFailure.value = null
                _nmImageEligibility.value = eligibility
                _nmImageDiagnostic.value = evidence
                val reply = when (result) {
                    is ReferenceImageEditor.Result.Saved -> ImageShortcutRunner.Reply(result.markdown, true, result.imageName)
                    is ReferenceImageEditor.Result.Blocked -> {
                        val route = context.getString(R.string.nm_image_route_line, result.route ?: context.getString(R.string.nm_image_no_route))
                        val failure = ai.tama.media.CustomImageRoute.withRetryHint(context, context.getString(result.message), result.retryAfterSeconds)
                        val message = context.getString(R.string.nm_reference_edit_title) + " · $route " + failure
                        val link = result.settings?.let { "\n\n[${context.getString(R.string.nm_drawer_settings)}]($it)" }.orEmpty()
                        ImageShortcutRunner.Reply(message + link, false)
                    }
                }
                commit(reply)
            }
        } catch (e: CancellationException) {
            if (activeSessionId == sid && streamJob === owner) {
                _nmImageEligibility.value = eligibility
                _nmImageDiagnostic.value = evidence?.copy(outcome = DiagnosticReport.ImageOutcome.STOPPED)
            }
            throw e
        } finally {
            if (nmActiveImageShortcutCall === owner) nmActiveImageShortcutCall = null
        }
    }

    // nanoMuse: no change for stock Cloud, keyless gateways or the normal app.
    private fun nmOwnKeyImageRequest(): Boolean {
        if (com.openminis.app.BuildConfig.APPLICATION_ID != "ai.tama.assistant.tamav2test") return false
        currentProvider?.let { return nmOwnKeyFallbackTurn(it) }
        if (providerRepository.config.value.instances.none { providerRepository.tamaOwnApiKey(it) != null }) return false
        val ownImageProvider = io.github.nanomuse.avatar.ImageGen.endpoint(context)?.instance ?: return false
        return providerRepository.tamaOwnApiKey(ownImageProvider) != null
    }

    private fun nmFreeImageOnly(): Boolean = currentProvider?.let { nmOwnClients[it] }?.let { own ->
        providerRepository.instance(own.providerId)?.let(providerRepository::tamaFreeChatOnly)
    } == true

    /** Runs the native tool and retains Stop ownership until its reply is saved. */
    private suspend fun nmRunImageShortcut(
        sid: String,
        image: ai.tama.router.Shortcut.Image,
        commit: suspend (ai.tama.media.ImageShortcutRunner.Reply) -> Unit,
    ) {
        val owner = kotlin.coroutines.coroutineContext[Job]
        nmActiveImageShortcutCall = owner
        try {
            val ownKeyChat = nmOwnKeyImageRequest()
            val reply = ai.tama.media.ImageShortcutRunner.run(
                prompt = image.prompt,
                failureMessage = context.getString(
                    if (ownKeyChat) R.string.nm_image_detail_failed else R.string.nm_image_request_failed,
                ),
                settingsLabel = context.getString(R.string.nm_drawer_settings),
                safeFailureMessages = if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
                    ai.tama.tools.ImageGenerationTool.failureMessages(context) else null,
                aspectLabel = { ratio -> context.getString(R.string.nm_image_actual_aspect, ratio) },
                retryHint = { message, seconds -> ai.tama.media.CustomImageRoute.withRetryHint(context, message, seconds) },
            ) { prompt ->
                ai.tama.tools.ImageGenerationTool.execute(
                    JSONObject().put("prompt", prompt).toString(), sid, context, ownKeyChat = ownKeyChat,
                    chatFreeOnly = nmFreeImageOnly(), personShortcut = true, // nanoMuse: classified human shortcut only.
                )
            }
            kotlin.coroutines.coroutineContext.ensureActive()
            commit(reply)
        } finally {
            if (nmActiveImageShortcutCall === owner) nmActiveImageShortcutCall = null
        }
    }

    /** Starts a classified standalone person request without a chat-model call. */
    private fun nmStartImageShortcut(
        text: String, petGeneration: Long, image: Shortcut, attachments: List<InputAttachment> = emptyList(),
        fromQueue: Boolean = false,
    ) {
        val ownReferenceDraft = !fromQueue && image is Shortcut.ReferenceEdit
        val restoreShareFlag = ownReferenceDraft && _hasInjectedShareContent.value
        val editingId = _editingMessageId.value.takeIf { ownReferenceDraft }
        val originalDraft = _attachments.value.takeIf { ownReferenceDraft }.orEmpty()
        // nanoMuse: restore an unsent edit as a pair, never mix the old photo and a new draft.
        fun restoreUnsentDraft() {
            if (fromQueue || _inputText.value.isNotEmpty()) return
            if (image is Shortcut.ReferenceEdit) {
                if (_attachments.value.isNotEmpty() || _editingMessageId.value != null) return
                _attachments.value = originalDraft
                if (restoreShareFlag) markShareInjected()
                _editingMessageId.value = editingId?.takeIf { id -> _messages.value.any { it.id == id } }
            }
            _inputText.value = text
        }
        // nanoMuse: reuse image Stop/tracker/serialization, without changing generation.
        if (image is Shortcut.ReferenceEdit) {
            nmClearImageDiagnostic()
            if (!fromQueue) {
                // nanoMuse: Send while editing a caption appends a separate photo edit.
                // Keep existing rows intact and copy only these visible attachments.
                _editingMessageId.value = null
                clearAttachments()
                clearShareInjectedFlag()
            }
        }
        _error.value = null
        _canResume.value = false
        _nmContinueAsk.value = null
        nmHeadlessReceipt = null
        _isStreaming.value = true // claim synchronously; later sends enter the queue
        val placeholderId = "assistant_image_${java.util.UUID.randomUUID()}"
        // nanoMuse: reserve the setup before dispatch, even before its image attempt exists.
        ai.tama.chat.ChatSetupLaunch.launch(
            viewModelScope, activeSessionId,
            enabled = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test",
            onOwner = { owner ->
                nmImageShortcutJob = owner
                nmImageShortcutPlaceholderId = placeholderId
                streamJob = owner
            },
            onNeverStarted = { owner -> viewModelScope.launch {
                if (nmImageShortcutJob === owner) {
                    nmImageShortcutJob = null
                    nmImageShortcutPlaceholderId = null
                }
                if (streamJob === owner) {
                    restoreUnsentDraft()
                    _isStreaming.value = false
                }
            } },
            lazyInNormal = true,
            watchPromotion = true,
        ) {
            val ownJob = requireNotNull(coroutineContext[Job])
            var userRowSaved = false
            var finished = false
            val references = mutableListOf<ReferenceEditAttachment.Saved>()
            var retainingOriginals = false
            try {
                if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test") coroutineContext.ensureActive()
                // Do not race a pending reload or draft promotion.
                sessionLoaded.first { it }
                // nanoMuse: own the real id before a newly allocated row is visible.
                val promotionOwner = ownJob.takeIf { com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test" }
                val sid = ensureSession(promotionOwner)
                if (promotionOwner != null) coroutineContext.ensureActive()
                if (image is Shortcut.ReferenceEdit) {
                    if (attachments.size !in image.minimumReferences..ReferenceEditAttachment.MAX_COUNT || attachments.any { !it.isImage }) {
                        nmReferenceEditDraftNotice(R.string.nm_reference_edit_attachment)
                        return@launch
                    }
                    for (attachment in attachments) {
                        val source = attachment.referenceFrom ?: continue
                        if (sid != source.sessionId || sid != activeSessionId || _messages.value.none {
                                !it.isQueued && !it.isStreaming && (it.id == source.messageId || source.messageId in it.sourceDbIds)
                            }) {
                            nmReferenceEditDraftNotice(R.string.nm_reference_edit_choose_chat_photo)
                            return@launch
                        }
                    }
                    // Stage all originals in composer order. Never persist or send a
                    // subset when a URI expired, a previous photo vanished, or Stop fired.
                    withContext(Dispatchers.IO) {
                        for (attachment in attachments) {
                            coroutineContext.ensureActive()
                            val saved = try {
                                if (attachment.referenceFrom != null) nmLocalImageFile(attachment.uri)?.let {
                                    ReferenceEditAttachment.storeFromConversation(mediaStore, context.filesDir, sid, it)
                                } else context.contentResolver.openInputStream(attachment.uri)?.use {
                                    ReferenceEditAttachment.store(mediaStore, sid, attachment.fileName, attachment.mimeType, it)
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                null
                            }
                            if (saved == null) break
                            references += saved
                        }
                    }
                    if (references.size != attachments.size) {
                        nmReferenceEditDraftNotice(R.string.nm_reference_edit_attachment)
                        return@launch
                    }
                }
                val rowId = if (image !is Shortcut.ReferenceEdit) nmAppendUserLine(sid, text.trim(), petGeneration) else {
                    coroutineContext.ensureActive()
                    val part = JSONObject().put("type", "text").put("value", text.trim())
                        .put(ReferenceEditAttachment.LOCAL_EDIT_FIELD, true)
                    val mediaParts = references.joinToString("") { "," + buildMediaRefPartJson(it.ref) }
                    // The DAO may commit before cancellation is observed. Do not
                    // remove originals once a row could refer to them.
                    retainingOriginals = true
                    val row = chatRepository.appendMessage(sid, "user", "[$part$mediaParts]")
                    userRowSaved = true // the row may already exist if Stop races the DAO return.
                    coroutineContext.ensureActive()
                    io.github.nanomuse.pet.PetEvents.chat(context, row.id, petGeneration)
                    // nanoMuse: no inference pixels on this local turn, in memory or on reload.
                    agentHistory.add(LLMMessage(LLMMessage.Role.USER, text.trim(),
                        contentParts = listOf(AgentContentPart.Text(text.trim())), dbMessageId = row.id))
                    _messages.value = _messages.value + ChatMessage(
                        id = row.id, role = "user", content = text.trim(),
                        imageUris = references.map { Uri.fromFile(it.original) },
                        attachmentNames = references.mapNotNull { it.ref.originalFileName }, isLocalReferenceEdit = true,
                    )
                    row.id
                }
                userRowSaved = true
                io.github.nanomuse.sync.ConversationSync.sent(sid)
                io.github.nanomuse.chat.RoutineWakes.claim(sid, rowId)
                _messages.value = _messages.value + ChatMessage(
                    id = placeholderId, role = "assistant", content = "",
                    isStreaming = true, isAwaitingModelResponse = true,
                )
                val slot = SessionConcurrencyManager.acquireSlot(sid)
                val turnId = try {
                    beginTrackedReply(sid, ownJob)
                } catch (e: Throwable) {
                    SessionConcurrencyManager.releaseSlot(slot)
                    throw e
                }
                try {
                    val commit: suspend (ImageShortcutRunner.Reply) -> Unit = { reply ->
                        if (!reply.success) SessionActivityTracker.markStreamError(sid, turnId)
                        _messages.value = _messages.value.filterNot { it.id == placeholderId }
                        // nanoMuse: only offer a retry when this local question is
                        // the next unanswered turn; never replay in the background.
                        val retry = (image as? Shortcut.Image)?.takeIf {
                            com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test" &&
                                !reply.success && _promptQueue.value.isEmpty() && activeSessionId == sid
                        }
                        val shown = if (retry != null) reply.text + "\n\n" + context.getString(R.string.nm_image_retry_question) else reply.text
                        nmAppendAssistantLine(sid, shown, reply.savedImage)
                        val last = _messages.value.lastOrNull()
                        if (retry != null && _promptQueue.value.isEmpty() && activeSessionId == sid &&
                            last?.role == "assistant" && last.content == shown) {
                            nmImageRetryOffer.offer(sid, last.id, retry.prompt, android.os.SystemClock.elapsedRealtime())
                        }
                        finished = true
                    }
                    when (image) {
                        is Shortcut.ReferenceEdit -> nmRunReferenceEdit(sid, image, references, commit)
                        is Shortcut.Image -> nmRunImageShortcut(sid, image, commit)
                        else -> error("Not a local image request")
                    }
                } catch (e: CancellationException) {
                    SessionActivityTracker.markReplyIncomplete(sid, turnId)
                    throw e
                } catch (e: Exception) {
                    SessionActivityTracker.markStreamError(sid, turnId)
                    throw e
                } finally {
                    try { finishTrackedReply(sid, turnId) } finally { SessionConcurrencyManager.releaseSlot(slot) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // No provider detail or image prompt is written to the log.
                AppLogger.warning(TAG, "Image shortcut failed before it could be completed")
                if (streamJob === ownJob) _error.value = context.getString(R.string.nm_image_request_failed)
            } finally {
                if (!retainingOriginals && references.isNotEmpty()) withContext(NonCancellable + Dispatchers.IO) {
                    references.forEach { runCatching { it.original.delete() } }
                }
                if (!finished) _messages.value = _messages.value.filterNot { it.id == placeholderId }
                if (!userRowSaved && nmMayFinishSetup(ownJob)) restoreUnsentDraft()
                if (nmImageShortcutJob === ownJob) {
                    nmImageShortcutJob = null
                    nmImageShortcutPlaceholderId = null
                }
                if (streamJob === ownJob) {
                    _isStreaming.value = false
                    // Stop owns the delayed queue restart; starting a new job inside
                    // cancellation could let Stop's remaining cleanup target it.
                    if (ownJob.isActive) nmContinueShortcutQueue()
                }
            }
        }
    }

    /** Do not discard queued text when a local image turn has no chat provider. */
    private fun nmContinueShortcutQueue() {
        if (_isStreaming.value || _isCompacting.value) return
        val next = _promptQueue.value.firstOrNull() ?: return
        val localImage = ai.tama.router.ImageShortcutEligibility.select(
            next.text, ai.tama.router.ImageShortcutContext(
                person = next.petGeneration != null, hasAttachments = next.attachments.isNotEmpty(),
                hasPastedContent = _pastedTexts.value.isNotEmpty(), editing = _editingMessageId.value != null,
                sharedContent = _hasInjectedShareContent.value,
                parallelTest = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test",
            ),
        ) != null
        // nanoMuse: a queued answer to our own retry question also works without a chat model.
        val retryImage = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test" &&
            nmImageRetryOffer.matches(activeSessionId, _messages.value.lastOrNull { it.queuedPromptId == null }?.id,
                next.text, eligible = next.petGeneration != null && next.attachments.isEmpty() &&
                    _pastedTexts.value.isEmpty() && _editingMessageId.value == null && !_hasInjectedShareContent.value,
                nowMillis = android.os.SystemClock.elapsedRealtime())
        if (localImage || retryImage || next.referenceEdit != null ||
            currentProvider != null || AutoModelStore.enabled(context)) nmSendNextQueued()
        else _error.value = context.getString(R.string.nm_chat_no_model)
    }

    // nanoMuse: only the adapter touches upstream state; the lifecycle lives in RemoteChatBridge.
    private val nmRemoteBridge: io.github.nanomuse.sync.RemoteChatBridge by lazy {
        val host = object : io.github.nanomuse.sync.RemoteChatBridge.Host {
            private var trackedTurnId: String? = null
            override val busy: Boolean get() = _isStreaming.value
            override fun setBusy(value: Boolean) { _isStreaming.value = value }
            override fun error(issue: io.github.nanomuse.sync.RemoteChatBridge.Issue, device: String) {
                val resource = when (issue) {
                    io.github.nanomuse.sync.RemoteChatBridge.Issue.AMBIGUOUS -> R.string.nm_remote_ambiguous
                    io.github.nanomuse.sync.RemoteChatBridge.Issue.OFFLINE -> R.string.nm_remote_offline
                    io.github.nanomuse.sync.RemoteChatBridge.Issue.ATTACHMENTS -> R.string.nm_remote_attachments
                    io.github.nanomuse.sync.RemoteChatBridge.Issue.BUSY -> R.string.nm_remote_chat_busy
                    io.github.nanomuse.sync.RemoteChatBridge.Issue.FAILED -> R.string.nm_hub_err_generic
                }
                _error.value = context.getString(resource, device)
            }
            override fun clearDraft() {
                _error.value = null; _inputText.value = ""; _canResume.value = false
            }
            override fun restoreDraft(text: String) { if (_inputText.value.isEmpty()) _inputText.value = text }
            override suspend fun session(): String = ensureSession()
            override suspend fun user(sessionId: String, text: String) = nmAppendUserLine(sessionId, text)
            override fun started(sessionId: String) {
                trackedTurnId = SessionActivityTracker.setActive(sessionId) { nmRemoteBridge.cancel() }
            }
            override fun ended(sessionId: String, completed: Boolean, failed: Boolean) {
                val turnId = trackedTurnId ?: return
                trackedTurnId = null
                if (!SessionActivityTracker.isCurrentRun(sessionId, turnId)) return
                if (failed) SessionActivityTracker.markStreamError(sessionId, turnId)
                else if (!completed) SessionActivityTracker.markReplyIncomplete(sessionId, turnId)
                publishOverlayReplyExcerpt(sessionId)
                SessionActivityTracker.setInactive(sessionId, turnId)
            }
            override fun show(id: String, task: io.github.nanomuse.sync.RemoteChatBridge.Task) {
                val message = ChatMessage(id = "nm_remote_$id", role = "assistant", content = task.text,
                    toolBlocks = task.blocks, isStreaming = true, isAwaitingModelResponse = task.blocks.size <= 1)
                _messages.value = if (_messages.value.any { it.id == message.id }) _messages.value.map { if (it.id == message.id) message else it } else _messages.value + message
            }
            override suspend fun finish(sessionId: String, id: String, task: io.github.nanomuse.sync.RemoteChatBridge.Task) {
                nmAppendAssistantLine(sessionId, task.text)
                val savedId = _messages.value.lastOrNull()?.id
                _messages.value = _messages.value.filterNot { it.id == "nm_remote_$id" }.map {
                    if (it.id == savedId) it.copy(toolBlocks = task.blocks, error = if (task.failed) task.text else null) else it
                }
            }
            override fun afterTurn() { nmSendNextQueued() }
        }
        io.github.nanomuse.sync.RemoteChatBridge(viewModelScope, host) { device, text, id ->
            io.github.nanomuse.sync.RemoteTaskChat(context, device, text, id)
        }
    }

    private fun nmSendNextQueued() {
        if (_isStreaming.value || _promptQueue.value.isEmpty()) return
        val next = _promptQueue.value.first()
        _promptQueue.value = _promptQueue.value.drop(1)
        _messages.value = _messages.value.filterNot { it.queuedPromptId == next.id }
        next.referenceEdit?.let { edit -> // nanoMuse: queued edit never consumes the new composer draft.
            nmStartImageShortcut(next.text, requireNotNull(next.petGeneration), edit, next.attachments, fromQueue = true)
            return
        }
        val draft = _inputText.value
        val draftAttachments = _attachments.value
        _attachments.value = next.attachments
        // nanoMuse: retain the queued submission's identity and reference-edit decision.
        nmSendMessage(next.text, next.petGeneration, fromQueue = true)
        if (_inputText.value.isEmpty() || _inputText.value == draft) {
            _inputText.value = draft
            _attachments.value = draftAttachments
        }
    }

    // ─── nanoMuse: changing the face from the chat ─────────────────────────
    // See io.github.nanomuse.avatar.AvatarFlow. The request and the pick are
    // persisted as ordinary user/assistant messages (so the history stays
    // consistent and the model later sees what happened); the options card is
    // virtual while the choice is open and is persisted as a `nanomuse-avatar`
    // fence once made. The share card is virtual only — the profile page has
    // the same share button.

    private val nmAvatarCardId = "nm_avatar_options_card"
    private val nmAvatarShareId = "nm_avatar_share_card"
    private val nmAvatarConfirmId = "nm_avatar_confirm_card"

    /** A face request waiting for a yes on the cost card (pictures paid from the Cloud allowance). */
    private class NmPendingFace(val sid: String, val desc: String, val reference: android.graphics.Bitmap?, val blocked: Boolean)
    private var nmPendingFace: NmPendingFace? = null

    private fun nmInterceptAvatar(text: String, petGeneration: Long?): Boolean { // nanoMuse: saved requests retain their submitting Pet.
        val flow = io.github.nanomuse.avatar.AvatarFlow
        val sid = realSessionId.ifEmpty { sessionId }
        // A pick or "again" while the options are up in this chat.
        if (realSessionId.isNotEmpty() && flow.stage.value is io.github.nanomuse.avatar.AvatarFlow.Stage.Choosing && flow.isActiveIn(sid)) {
            when (val c = flow.parseChoice(text)) {
                is io.github.nanomuse.avatar.AvatarFlow.Choice.Index -> {
                    if (io.github.nanomuse.avatar.AvatarStudio.slots.value.getOrNull(c.index) is io.github.nanomuse.avatar.AvatarStudio.Slot.Ready) {
                        viewModelScope.launch {
                            nmAppendUserLine(sid, text, petGeneration)
                            nmChooseAvatarInternal(sid, c.index)
                        }
                        return true
                    }
                }
                io.github.nanomuse.avatar.AvatarFlow.Choice.Regenerate -> {
                    val desc = (flow.stage.value as? io.github.nanomuse.avatar.AvatarFlow.Stage.Choosing)?.description.orEmpty()
                    viewModelScope.launch {
                        nmAppendUserLine(sid, text, petGeneration)
                        if (flow.regenerate(context)) {
                            nmAppendAssistantLine(sid, context.getString(R.string.nm_avatar_drawing_again))
                            nmAnnounceWhenDrawn(sid, desc)
                        }
                    }
                    return true
                }
                null -> Unit
            }
        }
        val desc = flow.parseRequest(text) ?: return false
        // Without an image model the request goes to the chat model as usual, with a one-turn
        // note so the agent itself explains what is missing and links the setting.
        if (io.github.nanomuse.media.MediaModels.imageEndpoint(context) == null) {
            io.github.nanomuse.chat.SessionAddenda.add(sid, "nm-media-missing", io.github.nanomuse.media.MediaModels.missingImageAddendum(), turns = 1)
            return false
        }
        val referenceUri = _attachments.value.firstOrNull { it.isImage }?.uri
        _attachments.value = emptyList()
        // The first conversation's "what should I call you?" is not answered by this.
        nmFirstConversation.takeIf { it.isBoundTo(sid) }?.let { fc ->
            if (fc.phase == io.github.nanomuse.onboarding.Phase.ASK_AGENT_NAME) {
                fc.dismissChooser()
                _messages.value = _messages.value.filterNot { it.id == nmNamingCardId }
            }
        }
        viewModelScope.launch {
            // A draft main chat gets its session row first, so the request and the
            // reply persist like any other turn.
            val realSid = ensureSession()
            nmAppendUserLine(realSid, text, petGeneration)
            val reference = withContext(Dispatchers.IO) { flow.loadReference(context, referenceUri) }
            // Pictures paid from the Cloud allowance are priced first: the card says what
            // this face costs and what is left today, and nothing is drawn until the yes.
            if (io.github.nanomuse.cloud.FaceCost.onCloud(context)) {
                val job = io.github.nanomuse.cloud.FaceCost.newFace(context)
                val est = io.github.nanomuse.cloud.FaceCost.estimate(context, job)
                nmPendingFace = NmPendingFace(realSid, desc, reference, io.github.nanomuse.cloud.FaceCost.blocked(est))
                nmShowAvatarConfirmCard(io.github.nanomuse.cloud.FaceCost.describe(context, job, est))
            } else {
                nmStartFace(realSid, desc, reference)
            }
        }
        return true
    }

    private suspend fun nmStartFace(realSid: String, desc: String, reference: android.graphics.Bitmap?) {
        val flow = io.github.nanomuse.avatar.AvatarFlow
        if (flow.start(context, realSid, desc, reference)) {
            // Honest about the wait: pictures take a while, so the reply says "drawing
            // now" at once (persisted, so the transcript never ends on an unanswered
            // user turn) and "here they are" only when the tiles have actually landed.
            nmAppendAssistantLine(realSid, context.getString(R.string.nm_avatar_drawing_now, desc))
            nmShowAvatarCard()
            nmAnnounceWhenDrawn(realSid, desc)
        } else {
            // No image model: say so as the agent, and point at the setting.
            val why = io.github.nanomuse.avatar.AvatarStudio.error.value
                ?: context.getString(R.string.nm_avatar_no_provider)
            nmAppendAssistantLine(realSid, context.getString(R.string.nm_avatar_cannot_start, why))
        }
    }

    private fun nmShowAvatarConfirmCard(text: String) {
        _messages.value = _messages.value.filterNot { it.id == nmAvatarConfirmId } + ChatMessage(
            id = nmAvatarConfirmId,
            role = "system",
            content = "",
            toolBlocks = listOf(AssistantBlock(id = "${nmAvatarConfirmId}_block", kind = "nm_avatar_confirm", content = text)),
        )
    }

    /** Whether the pending face's estimate said the allowance does not cover it (the card's button reads "anyway"). */
    fun nmAvatarConfirmBlocked(): Boolean = nmPendingFace?.blocked == true

    /** "Draw it" on the cost card. */
    fun nmConfirmAvatar() {
        val pending = nmPendingFace ?: return
        nmPendingFace = null
        _messages.value = _messages.value.filterNot { it.id == nmAvatarConfirmId }
        viewModelScope.launch { nmStartFace(pending.sid, pending.desc, pending.reference) }
    }

    /** "Not now" on the cost card: the request is dropped, nothing was drawn or charged. */
    fun nmDeclineAvatar() {
        val pending = nmPendingFace ?: return
        nmPendingFace = null
        _messages.value = _messages.value.filterNot { it.id == nmAvatarConfirmId }
        viewModelScope.launch { nmAppendAssistantLine(pending.sid, context.getString(R.string.nm_face_cost_declined)) }
    }

    // ─── nanoMuse: the free allowance is spent ──────────────────────────────
    // The relay's 429 arrives through the model client as "rate limited"; the
    // structured body belongs to that exception. When the error is shown, the
    // card with the two ways on (own key, invite) is added under it — virtual,
    // never persisted.

    private val nmAllowanceCardId = "nm_allowance_card"
    private val _nmAllowance = kotlinx.coroutines.flow.MutableStateFlow<io.github.nanomuse.cloud.AllowanceSignal.Exhausted?>(null)
    val nmAllowance: kotlinx.coroutines.flow.StateFlow<io.github.nanomuse.cloud.AllowanceSignal.Exhausted?> = _nmAllowance

    /**
     * The error text to show for a failed turn — the allowance sentence when the relay said so
     * (with the ways-on card under it), the relay's other refusals as a canonical line the chat
     * renders as one sentence and a button (`RelayRefusal`: 413 → *New chat*, 401 → *Sign in*,
     * busy → *Try again* …), or the diagnostic attached to this provider exception, [fallback]
     * otherwise. Neither diagnostic is taken from another request's last-error slot.
     */
    private fun nmAllowanceErrorText(
        fallback: String,
        reach: io.github.nanomuse.net.ProviderReach.Reach? = null,
        relayError: io.github.nanomuse.cloud.AllowanceSignal.HttpError? = null,
    ): String {
        if (reach != null) {
            // nanoMuse: provider text can echo prompts, not just the captured key. Keep
            // only a fixed recognized marker in the parallel build's persisted error.
            val stored = if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
                ai.tama.net.ProviderErrorPrivacy.forStorage(reach) else reach
            return io.github.nanomuse.net.ProviderReach.canonical(stored)
        }
        relayError ?: return fallback
        val info = relayError.exhausted
        if (info == null) {
            val refusal = relayError.refusal
            // a key the relay no longer takes: the account's state follows (contract C12)
            if (refusal.kind == io.github.nanomuse.cloud.RelayRefusal.Kind.SIGNED_OUT) {
                viewModelScope.launch { runCatching { io.github.nanomuse.cloud.NanoMuseCloud.refresh(context) } }
            }
            // nanoMuse: the relay can echo private input in both message and an unknown code.
            val stored = if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
                ai.tama.net.ProviderErrorPrivacy.forStorage(refusal) else refusal
            return io.github.nanomuse.cloud.RelayRefusal.canonical(stored)
        }
        _nmAllowance.value = info
        _messages.value = _messages.value.filterNot { it.id == nmAllowanceCardId } + ChatMessage(
            id = nmAllowanceCardId,
            role = "system",
            content = "",
            toolBlocks = listOf(AssistantBlock(id = "${nmAllowanceCardId}_block", kind = "nm_allowance", content = "")),
        )
        // the cached account shows the pool as spent until the next /v1/me
        viewModelScope.launch { runCatching { io.github.nanomuse.cloud.NanoMuseCloud.refresh(context) } }
        if (info.dailyCap) return context.getString(R.string.nm_ways_title_day)
        if (info.paused) return context.getString(R.string.nm_cloud_err_allowance_paused)
        return io.github.nanomuse.cloud.NanoMuseCloud.allowanceSentence(context)
    }

    private var nmAllowanceCheckedAt = 0L

    /**
     * The 80 % heads-up, once per pool size: after a turn on the account's model, re-read the
     * account (at most once a minute) and, when the relay says `warn` and nothing has been
     * said for this pool yet, one line in the chat — never a dialog. The spent pool has its
     * own card ([nmAllowanceErrorText]).
     */
    private fun nmAllowanceHeadsUp() {
        val cloudId = io.github.nanomuse.cloud.NanoMuseCloud.instance(context)?.id ?: return
        val entryId = _activeEntryId.value ?: return
        val entry = providerRepository.config.value.modelEntries.find { it.id == entryId } ?: return
        if (entry.providerInstanceId != cloudId) return
        val now = System.currentTimeMillis()
        if (now - nmAllowanceCheckedAt < 60_000) return
        nmAllowanceCheckedAt = now
        viewModelScope.launch {
            val a = runCatching { io.github.nanomuse.cloud.NanoMuseCloud.refresh(context) }.getOrNull() ?: return@launch
            if (!a.limited || a.exhausted || !(a.warn || a.spendFraction >= 0.8f)) return@launch
            if (!io.github.nanomuse.cloud.NanoMuseCloud.markWarned(context, a.grantCny)) return@launch
            appendSystemInfo(
                context.getString(
                    R.string.nm_cloud_warn_line,
                    io.github.nanomuse.ui.cloud.money(a.leftCny.coerceAtLeast(0.0)),
                    io.github.nanomuse.ui.cloud.money(a.grantCny),
                    io.github.nanomuse.cloud.NanoMuseCloud.inviteBonusText(context),
                ),
                "info",
            )
        }
    }

    /**
     * Waits for the candidate tiles to finish (every slot Ready or Failed) and then says so in
     * the chat — "pick one" when at least one picture came, what went wrong when none did.
     * Nothing is said if the person already chose or cancelled in the meantime.
     */
    private fun nmAnnounceWhenDrawn(sid: String, desc: String) {
        viewModelScope.launch {
            val slots = io.github.nanomuse.avatar.AvatarStudio.slots.first { list ->
                list.none { it is io.github.nanomuse.avatar.AvatarStudio.Slot.Loading }
            }
            val flow = io.github.nanomuse.avatar.AvatarFlow
            if (!flow.isActiveIn(sid) || flow.stage.value !is io.github.nanomuse.avatar.AvatarFlow.Stage.Choosing) return@launch
            if (slots.any { it is io.github.nanomuse.avatar.AvatarStudio.Slot.Ready }) {
                nmAppendAssistantLine(sid, flow.optionsReadyText(context, desc))
            } else {
                val why = (slots.firstOrNull { it is io.github.nanomuse.avatar.AvatarStudio.Slot.Failed } as? io.github.nanomuse.avatar.AvatarStudio.Slot.Failed)?.message
                    ?: context.getString(R.string.nm_avatar_no_provider)
                nmAppendAssistantLine(sid, context.getString(R.string.nm_avatar_cannot_start, why))
            }
        }
    }

    private fun nmShowAvatarCard() {
        if (_messages.value.any { it.id == nmAvatarCardId }) return
        _messages.value = _messages.value.filterNot { it.id == nmAvatarShareId } + ChatMessage(
            id = nmAvatarCardId,
            role = "system",
            content = "",
            toolBlocks = listOf(AssistantBlock(id = "${nmAvatarCardId}_block", kind = "nm_avatar_options")),
        )
    }

    /** A tile on the options card was tapped. */
    fun nmChooseAvatar(index: Int) {
        val sid = realSessionId.ifEmpty { sessionId }
        val flow = io.github.nanomuse.avatar.AvatarFlow
        if (!flow.isActiveIn(sid)) return
        val petGeneration = io.github.nanomuse.pet.PetEvents.generation(context) // nanoMuse: this choice is the person's saved chat line.
        viewModelScope.launch {
            nmAppendUserLine(sid, context.getString(R.string.nm_avatar_pick_line, index + 1), petGeneration)
            nmChooseAvatarInternal(sid, index)
        }
    }

    /** "Again" on the options card. */
    fun nmRegenerateAvatar() {
        val flow = io.github.nanomuse.avatar.AvatarFlow
        val sid = realSessionId.ifEmpty { sessionId }
        val desc = (flow.stage.value as? io.github.nanomuse.avatar.AvatarFlow.Stage.Choosing)?.description.orEmpty()
        if (flow.regenerate(context) && realSessionId.isNotEmpty()) {
            viewModelScope.launch {
                nmAppendAssistantLine(sid, context.getString(R.string.nm_avatar_drawing_again))
                nmAnnounceWhenDrawn(sid, desc)
            }
        }
    }

    /** The options card was dismissed without a pick. */
    fun nmCancelAvatar() {
        io.github.nanomuse.avatar.AvatarFlow.cancel()
        _messages.value = _messages.value.filterNot { it.id == nmAvatarCardId }
    }

    fun nmDismissAvatarShare() {
        _messages.value = _messages.value.filterNot { it.id == nmAvatarShareId }
    }

    private suspend fun nmChooseAvatarInternal(sid: String, index: Int) {
        val flow = io.github.nanomuse.avatar.AvatarFlow
        val desc = (flow.stage.value as? io.github.nanomuse.avatar.AvatarFlow.Stage.Choosing)?.description ?: return
        val files = flow.choose(context, index) ?: return
        _messages.value = _messages.value.filterNot { it.id == nmAvatarCardId }
        // nanoMuse: the parallel build does not silently start separate pose or clip batches.
        val parallel = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"
        val clipsNote = when {
            parallel -> " " + context.getString(R.string.nm_avatar_background_paused)
            io.github.nanomuse.avatar.AvatarMotion.enabled(context) -> " " + context.getString(R.string.nm_avatar_clips_coming)
            else -> ""
        }
        nmAppendAssistantLine(sid, flow.adoptedText(context, desc) + clipsNote + "\n\n" + flow.optionsFence(desc, index, files))
        fun publishShare(description: String) {
            if (_messages.value.none { it.id == nmAvatarShareId }) {
                _messages.value = _messages.value + ChatMessage(
                    id = nmAvatarShareId,
                    role = "system",
                    content = "", // the description travels in the block; text here would render as a bubble
                    toolBlocks = listOf(AssistantBlock(id = "${nmAvatarShareId}_block", kind = "nm_avatar_share", content = description)),
                )
            }
        }
        // A no-work completion can happen before a SharedFlow subscriber starts.
        if (parallel) publishShare(desc) else viewModelScope.launch {
            publishShare(flow.done.first { it.sessionId == sid }.description)
        }
    }

    // nanoMuse: return the saved row and credit only the Pet present when the person submitted it.
    private suspend fun nmAppendUserLine(sid: String, text: String, petGeneration: Long? = null): String {
        val partsJson = """[{"type":"text","value":${escapeJson(text)}}]"""
        val entity = chatRepository.appendMessage(sid, "user", partsJson)
        petGeneration?.let { io.github.nanomuse.pet.PetEvents.chat(context, entity.id, it) }
        agentHistory.add(LLMMessage(role = LLMMessage.Role.USER, content = text, dbMessageId = entity.id))
        _messages.value = _messages.value + ChatMessage(id = entity.id, role = "user", content = text)
        return entity.id
    }

    private suspend fun nmAppendAssistantLine(sid: String, text: String, savedImage: String? = null) {
        val parts = listOf<AgentContentPart>(AgentContentPart.Text(text))
        val partsJson = buildAssistantPartsJson(parts)
        val withReceipt = if (savedImage == null) partsJson else org.json.JSONArray(partsJson).apply {
            getJSONObject(0).put(ConversationImages.SAVED_OUTPUT_FIELD, savedImage)
        }.toString()
        val entity = chatRepository.appendMessage(sid, "assistant", withReceipt)
        agentHistory.add(LLMMessage(role = LLMMessage.Role.ASSISTANT, content = text, contentParts = parts, dbMessageId = entity.id))
        // The transcript now ends on a reply, so a stale "interrupted" banner no longer applies.
        _canResume.value = false
        _messages.value = _messages.value + ChatMessage(
            id = entity.id,
            role = "assistant",
            content = text,
            toolBlocks = listOf(AssistantBlock(id = "${entity.id}_text", kind = "text", content = text)),
            savedLocalImage = savedImage,
        )
    }
    // ───────────────────────────────────────────────────────────────────────

    // ─── nanoMuse: first conversation ──────────────────────────────────────
    // See io.github.nanomuse.onboarding.FirstConversation for the flow. The
    // opening and the chooser are virtual messages: in _messages only, never
    // in the DB or agentHistory. The model hears about the phase through
    // buildSystemPrompt().

    private val nmNamingCardId = "nm_naming_card"

    private suspend fun nmSeedFirstConversation() {
        val fc = nmFirstConversation
        val hasSessions = runCatching { chatRepository.observeSessions().first().isNotEmpty() }.getOrDefault(true)
        if (!fc.shouldShowIntro(sessionId, hasOtherSessions = hasSessions)) return
        fc.start(sessionId)
        val intro = fc.intro().mapIndexed { i, text ->
            ChatMessage(
                id = "nm_intro_$i",
                role = "assistant",
                content = text,
                toolBlocks = listOf(AssistantBlock(id = "nm_intro_${i}_text", kind = "text", content = text)),
            )
        }
        _messages.value = intro + _messages.value.filterNot { it.id.startsWith("nm_intro_") }
        if (fc.phase == io.github.nanomuse.onboarding.Phase.ASK_AGENT_NAME) nmShowNamingCard()
    }

    private fun nmShowNamingCard() {
        if (_messages.value.any { it.id == nmNamingCardId }) return
        _messages.value = _messages.value + ChatMessage(
            id = nmNamingCardId,
            role = "system",
            content = "",
            toolBlocks = listOf(AssistantBlock(id = "${nmNamingCardId}_block", kind = "nm_naming")),
        )
    }

    // nanoMuse: what the user typed during the first conversation goes to the model as it is —
    // the model reads it (a name, a "no thanks", or something else entirely) and reports back in
    // a `nanomuse-naming` block; see FirstConversation.afterTurn.

    /** A suggestion chip was tapped: name the agent and send the name as the user's message. */
    fun nmPickName(name: String) {
        nmFirstConversation.pick(name)
        sendMessage(name, skipContextCheck = false, petGeneration = io.github.nanomuse.pet.PetEvents.generation(context)) // nanoMuse
    }

    // nanoMuse: the result's goal event belongs to this exact tracker job, not a replacement.
    private suspend fun nmAfterTurn(routinePrompt: TestRoutinePrompt? = null, verifiedReply: String? = null) {
        val petGeneration = nmPetGenerationForJob(kotlin.coroutines.coroutineContext[Job])
        val sid = routinePrompt?.sessionId ?: realSessionId.ifEmpty { sessionId }
        // Goal blocks in the reply just finished, and the turn budget of any
        // prompt addendum, are settled first — they apply to every session.
        io.github.nanomuse.chat.SessionAddenda.onTurnFinished(
            sid, exceptTag = if (routinePrompt != null) io.github.nanomuse.chat.RoutineWakes.ADDENDUM_TAG else null,
        )
        nmAllowanceHeadsUp()
        // Only the reply this turn produced: a turn that failed before its own assistant
        // message existed leaves the previous reply as the last one, with the error pinned on
        // it, and a feed run that read that reply wrote yesterday's posts again under today's
        // date (#637). The reply counts when it follows the turn's user message and carries
        // no error.
        val reply = if (routinePrompt == null) nmReplyOfThisTurn() else verifiedReply
        reply?.let { text ->
            io.github.nanomuse.goals.GoalFlow.afterTurn(context, sid, text, petGeneration) // nanoMuse: bind the completed goal to this run.
            // nanoMuse: the verified alarm worker uses the same terminal text for its own Feed notice.
            if (routinePrompt == null) io.github.nanomuse.feed.FeedFlow.afterTurn(context, sid, text)
        }
        val fc = nmFirstConversation
        if (!fc.isBoundTo(sid)) return
        val phaseBefore = fc.phase
        if (fc.afterTurn(reply)) {
            // The chooser sits under the latest question, so it moves down when the model
            // steered back after a detour.
            _messages.value = _messages.value.filterNot { it.id == nmNamingCardId }
            nmShowNamingCard()
        }
        // The agent has its name and a model just answered: the first feed day is written
        // in the background, once per install (FeedFlow).
        if (phaseBefore != io.github.nanomuse.onboarding.Phase.DONE && fc.phase == io.github.nanomuse.onboarding.Phase.DONE) {
            io.github.nanomuse.feed.FeedFlow.writeFirstDay(context)
        }
    }

    /**
     * The text of the assistant message this turn produced, or null when the turn left none:
     * the last assistant message must come after the last user message and carry no error
     * (a terminal error is pinned on the last assistant message, whichever turn wrote it).
     */
    private fun nmReplyOfThisTurn(): String? = io.github.nanomuse.chat.TurnReply.ofThisTurn(
        _messages.value.map { io.github.nanomuse.chat.TurnReply.Row(it.role, it.content, it.error) },
    )
    // ───────────────────────────────────────────────────────────────────────

    /**
     * @param skipContextCheck set by the pre-send context dialog's own actions,
     *   which have already made the compact decision. Without it the re-entrant
     *   send would re-evaluate the same (still stale until the next usage
     *   chunk) token count and pop the dialog again — iOS guards the identical
     *   re-entry with `skipCompactCheck`.
     */
    // nanoMuse: the optional receipt identifies the exact headless invocation's user row.
    private fun sendMessage(
        text: String,
        skipContextCheck: Boolean,
        headless: io.github.nanomuse.hub.HeadlessTurn.Receipt? = null,
        petGeneration: Long? = null, // nanoMuse: null means an automated prompt, not a person.
        routinePrompt: TestRoutinePrompt? = null, // nanoMuse: no session-wide wake for this send.
    ) {
        // [T-android-paste-mediaref] `[Pasted#N]` markers are NOT expanded here
        // any more.
        //
        // They used to be: this funnel substituted the full text inline, so the
        // persisted message held one enormous `text` part. That is the same
        // shape that made huge tool results freeze the app — every time the
        // bubble scrolled into view, TextKit had to lay out the whole block on
        // the main thread. The markers now survive down to the parts-building
        // step below, where each becomes its own `text/plain` mediaRef; the full
        // content is re-attached to the REQUEST from disk (see toLLMMessage and
        // the fresh-send contentParts), so the model still sees everything while
        // the bubble stays small.
        //
        // The buffer is cleared where the mediaRefs are actually written, not
        // here — clearing at this point would strip the content out from under
        // a send that then bails on the context-check paths below.
        val trimmed = text.trim()
        val parallelHeadless = headless != null &&
            com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"
        // While streaming, enqueue instead of silently dropping (iOS: send vs enqueuePrompt).
        if (_isStreaming.value) {
            // A persistent remote caller needs an immediate receipt. If the
            // chat became busy since its first check, refuse rather than enqueue
            // work that would later run without that caller's receipt.
            if (!parallelHeadless) nmEnqueuePrompt(text, petGeneration)
            return
        }
        // A composer change since the first headless check must not be consumed
        // or used as an edit by this remote turn.
        if (parallelHeadless && nmHeadlessHasLocalComposerState()) return
        if (routinePrompt != null && !nmRoutinePromptCanTakeChat(routinePrompt)) return // nanoMuse
        // T180: allow attachments-only sends (no caption). Mirrors iOS, where
        // an empty text + non-empty attachments still produces a valid user
        // message. Without this an image-only "look at this" send dropped.
        if (trimmed.isBlank() && _attachments.value.isEmpty()) return
        if (_isCompacting.value) {
            appendSystemInfo(
                text = "Wait for the current compact to finish before sending.",
                iconKind = "compact",
            )
            return
        }
        if (!AutoModelStore.enabled(context) && !nmRestorePreferredForManualSend()) {
            _error.value = context.getString(R.string.nm_chat_no_model)
            return
        }
        // nanoMuse: the local image shortcut already ran its own lane. A legacy chat pin
        // to a dedicated generator cannot go to chat/completions or a paid fallback.
        if (nmBlockAgnesImageAsChat(currentProvider?.model ?: currentModel)) {
            if (petGeneration != null && _inputText.value.isEmpty()) _inputText.value = text
            return
        }
        // Context pressure check. Unlike before, needsCompact now HOLDS the
        // send: either compact silently (auto-compact on) or ask first. The
        // whole point is that the request which tripped the threshold must not
        // be the one that goes out over-length.
        if (!skipContextCheck && !AutoModelStore.enabled(context)) {
            when (checkContextBeforeSend()) {
                PreSendContextAction.PROCEED -> {}
                PreSendContextAction.COMPACT_THEN_SEND -> {
                    pendingSendText = text
                    pendingSendPetGeneration = petGeneration // nanoMuse
                    _inputText.value = ""
                    compactAndSendPending()
                    return
                }
                PreSendContextAction.ASK_USER -> {
                    // Park the text on the VM (not the composer) so the dialog
                    // owns it; cancelCompactBeforeSend puts it back.
                    pendingSendText = text
                    pendingSendPetGeneration = petGeneration // nanoMuse
                    _inputText.value = ""
                    _showCompactBeforeSendPrompt.value = true
                    return
                }
            }
        }
        // A fresh send supersedes any pending resume — mirror iOS which clears
        // canResume at the top of send().
        _canResume.value = false
        _nmContinueAsk.value = null // nanoMuse
        // T185: clear the share-injected flag the moment the user actually
        // sends. Without this, the "Move to…" capsule (gated on
        // hasInjectedShareContent) keeps floating over the user-message row
        // after the share content has been committed — it then visually
        // collides with the user-attachment chips, which renders as the
        // "image attachment shows up as Move to" symptom in T185. Mirrors
        // iOS AIChatView.swift:2255 (`hasInjectedShareContent = false`
        // inside the send button's tap closure).
        if (!parallelHeadless && _hasInjectedShareContent.value) _hasInjectedShareContent.value = false

        // Bootstrap an approved client when no manual route was resolved. It cannot
        // dispatch: the router still qualifies the actual request and reserves quota.
        val initialProvider = currentProvider ?: if (AutoModelStore.enabled(context)) {
            val config = providerRepository.config.value
            config.modelEntries.firstNotNullOfOrNull { entry ->
                val instance = config.instances.find { it.id == entry.providerInstanceId } ?: return@firstNotNullOfOrNull null
                if (entry.isHidden || ai.tama.media.AgnesImages.imageOnlyInTest(entry.model.id) ||
                    !instance.isEnabled || !instance.providerType.isUsable || !providerRepository.hasAnyCredential(instance) ||
                    !AutoModelStore.approved(context, AutoModelStore.identity(entry, instance))) return@firstNotNullOfOrNull null
                runCatching {
                    nmCreateProvider(instance, providerRepository.usableApiKey(instance).orEmpty(), entry.model).also { client ->
                        currentProvider = client
                        currentModel = entry.model
                        _activeEntryId.value = entry.id
                        _modelName.value = entry.model.displayName
                        _providerName.value = instance.label.ifEmpty { entry.model.provider }
                    }
                }.getOrNull()
            }
        } else null
        if (initialProvider == null) {
            val automatic = AutoModelStore.enabled(context)
            _error.value = context.getString(when {
                automatic && com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test" &&
                    providerRepository.config.value.instances.any { providerRepository.tamaOwnApiKey(it) != null } -> R.string.nm_auto_no_routes
                automatic -> R.string.nm_auto_none
                else -> R.string.nm_chat_no_model
            })
            return
        }
        var provider: LLMProvider = initialProvider

        _error.value = null

        // Even if a local composer changes immediately after the guard above,
        // a parallel remote turn must not consume its attachments.
        val currentAttachments = if (parallelHeadless) emptyList() else _attachments.value
        if (!parallelHeadless) clearAttachments()

        // T145: claim _isStreaming synchronously so a rapid second tap can't
        // slip past the entry guard during DB/OAuth setup. See retryFromMessage.
        AppLogger.info(TAG_STREAM, "send _isStreaming=true (sync, sid=$activeSessionId)")
        _isStreaming.value = true
        nmHeadlessReceipt = headless // nanoMuse: a local turn replaces the previous receipt.
        nmRoutinePrompt = routinePrompt
        headless?.start() // nanoMuse: record acceptance before asynchronous setup can finish.

        // [T-android-thinking-indicator-linger] Invariant sweep: a fresh send
        // only reaches here when no turn is streaming (the _isStreaming guard
        // at the top routes mid-stream sends to enqueuePrompt). So any residual
        // _streamingById entry is an orphan stranded by a prior turn that
        // exited without draining it (e.g. a late delta re-added the entry
        // after finalizeAtTurnLimit / cancel cleared it). mergeStreamingOverlay
        // forces isStreaming=true on any message holding such an entry, so an
        // orphan would render a second "thinking" row alongside the new turn's.
        // Flush them into the canonical messages (isStreaming=false) before the
        // new streaming message is created — no two messages ever stream at once.
        if (_streamingById.value.isNotEmpty()) {
            AppLogger.warning(TAG_STREAM, "send: sweeping ${_streamingById.value.size} orphan streaming delta(s) before new turn")
            flushAllStreamingDeltas()
        }

        // T187: when the user is editing a previous message, truncate the
        // conversation from that message (inclusive) before persisting the
        // edited text as a fresh user turn. Snapshot + clear the id here so
        // any error in the truncate path doesn't leave the composer stuck
        // in edit mode.
        val editingId = if (parallelHeadless) null else _editingMessageId.value
        if (editingId != null) _editingMessageId.value = null

        // nanoMuse: do not credit a later generation for a row saved after this send began.
        val petChatGeneration = if (headless == null) petGeneration else null
        // nanoMuse: publish and reserve the setup before its dispatcher can run or deletion can race it.
        val headlessJob = ai.tama.chat.ChatSetupLaunch.launch(
            viewModelScope, activeSessionId,
            enabled = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test",
            onOwner = { streamJob = it; routinePrompt?.ownSetup(it) },
            onNeverStarted = { owner -> viewModelScope.launch {
                if (streamJob === owner) {
                    if (headless == null && _inputText.value.isEmpty()) _inputText.value = text // nanoMuse: a remote prompt is not the person's draft.
                    if (!parallelHeadless && _attachments.value.isEmpty()) _attachments.value = currentAttachments
                    if (editingId != null && _editingMessageId.value == null && _messages.value.any { it.id == editingId }) _editingMessageId.value = editingId
                    _isStreaming.value = false
                }
            } },
            watchPromotion = true,
        ) { // nanoMuse: retain the parent job that owns setup and streaming.
            streamJob = coroutineContext[Job] // nanoMuse: Stop during setup cancels it too (#340).
            var streamLaunched = false
            var userRowShown = false // nanoMuse: set once the person's line is on screen; a Stop before that gives the composer its text back (#340)
            try {
            if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test") coroutineContext.ensureActive()
            // nanoMuse: reserve the generated real id before the draft row becomes visible.
            val promotionOwner = if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
                requireNotNull(coroutineContext[Job]) else null
            val activeSessionId = ensureSession(promotionOwner)
            if (promotionOwner != null) coroutineContext.ensureActive()
            if (routinePrompt != null && routinePrompt.sessionId != activeSessionId) return@launch // nanoMuse

            // nanoMuse: refuse a stale manual OAuth client before truncating an edit,
            // consuming attachments or writing the person's message. Automatic mode
            // refreshes the actual candidate later, after it has been selected.
            if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test" && !AutoModelStore.enabled(context)) {
                val refreshed = nmRefreshSelectedOAuth(provider)
                coroutineContext.ensureActive() // nanoMuse: a completed refresh is not a cancellation barrier.
                if (refreshed == null) {
                    nmOAuthChangedMessage()
                    if (headless == null && _inputText.value.isEmpty()) _inputText.value = text
                    if (!parallelHeadless && _attachments.value.isEmpty()) _attachments.value = currentAttachments
                    if (editingId != null && _editingMessageId.value == null) _editingMessageId.value = editingId
                    return@launch
                }
                provider = refreshed
            }

            if (promotionOwner != null) coroutineContext.ensureActive()
            if (editingId != null) {
                truncateBeforeEdit(editingId)
            }
            if (promotionOwner != null) coroutineContext.ensureActive()

            val prepared = prepareUserAttachments(currentAttachments, activeSessionId)
            if (promotionOwner != null) coroutineContext.ensureActive()

            // [T-android-paste-mediaref] Fold `[Pasted#N]` markers out to disk
            // BEFORE persisting, so the stored message carries a mediaRef per
            // paste instead of one huge text part.
            val pasted = if (parallelHeadless) null else buildPastedParts(trimmed, activeSessionId)
            if (pasted != null && promotionOwner == null) {
                // Preserve normal-package timing. The parallel setup keeps its
                // buffer until the row has returned and cancellation is checked.
                _pastedTexts.value = _pastedTexts.value.filterNot { it.id in pasted.consumedIds }
            }

            // Save user message — text + persisted mediaRef parts so images survive
            // a session reload (T128). Non-image attachments still only contribute
            // their name (rendered as a file tile) and are not persisted.
            val userPartsJson = buildUserPartsJson(
                trimmed,
                prepared.mediaRefPartsJson,
                prepared.attachedFilesXml,
                bodyPartsJson = pasted?.partsJson,
            )
            if (promotionOwner != null) coroutineContext.ensureActive()
            val persistedUser = chatRepository.appendMessage(activeSessionId, "user", userPartsJson)
            if (promotionOwner != null) coroutineContext.ensureActive()
            if (pasted != null && promotionOwner != null) {
                _pastedTexts.value = _pastedTexts.value.filterNot { it.id in pasted.consumedIds }
            }
            headless?.saved(persistedUser.id) // nanoMuse: publish identity only after persistence.
            io.github.nanomuse.sync.ConversationSync.sent(activeSessionId) // nanoMuse: the person's line reaches the other devices at send (C8), then "working" (C9)
            // nanoMuse: bind the verified wake to this row before capturing the system prompt.
            val routineFraming = routinePrompt?.markSaved(context, persistedUser)
            if (routinePrompt == null) io.github.nanomuse.chat.RoutineWakes.claim(activeSessionId, persistedUser.id)
            // nanoMuse: only a person's saved line counts, not a scheduled or headless prompt.
            petChatGeneration?.let { generation ->
                io.github.nanomuse.pet.PetEvents.chat(context, persistedUser.id, generation)
            }

            val userMsg = ChatMessage(
                id = persistedUser.id,
                role = "user",
                // The bubble shows the SHORT body with markers removed; the
                // pasted blocks appear beside it as file cards (below).
                // Strip the consumed markers from the visible caption — the
                // file cards now stand for them. Only ids that actually
                // resolved are removed, so a literal the user typed for an
                // unknown id survives as text, matching how it is persisted.
                content = pasted?.let { p ->
                    p.consumedIds.fold(trimmed) { acc, id ->
                        acc.replace(PastedText.placeholderFor(id), "")
                    }.trim()
                } ?: trimmed,
                imageUris = prepared.imageUris,
                // Pasted blocks render exactly like attached documents: append
                // them to the non-image suffix, preserving the
                // images-first/files-after ordering that
                // ChatMessage.attachmentNames depends on.
                attachmentNames = prepared.attachmentNames + (pasted?.uiNames ?: emptyList()),
                attachmentUris = prepared.nonImageUris + (pasted?.uiUris ?: emptyList()),
            )
            _messages.value = _messages.value + userMsg
            userRowShown = true // nanoMuse: (#340)
            val imageParts = prepared.imageParts

            // T132: build the user contentParts in iOS order — caption first
            // (only if non-empty), then per image emit
            //   text("[attached image: /var/minis/attachments/uploads/<f>]")
            //   ImageData(<bytes>, <mime>)
            // so the caption sits adjacent to the image in the wire payload,
            // and the agent's read_image tool can resolve the same path back
            // to bytes. Trailing <user-attached-files> XML block lets the
            // model see filenames/sizes without needing tool calls.
            // [T-android-paste-mediaref] The MODEL gets the fully expanded body
            // even though the bubble and the DB row do not. This is the whole
            // point of the split: local rendering stays cheap, the prompt is
            // unchanged from what it used to be.
            //
            // On later turns the same expansion is rebuilt from disk by
            // toLLMMessage's mediaRef branch, so history replay (retry, rerun,
            // session reload, compaction) sees the identical text.
            val modelBody = pasted?.modelText ?: trimmed

            val userContentParts = mutableListOf<AgentContentPart>()
            if (modelBody.isNotEmpty()) userContentParts.add(AgentContentPart.Text(modelBody))
            imageParts.forEachIndexed { idx, part ->
                val path = if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
                    part.linuxPath else prepared.imageUploadPaths.getOrNull(idx) // nanoMuse: retain this image's own path.
                if (path != null) userContentParts.add(AgentContentPart.Text("[attached image: $path]"))
                userContentParts.add(AgentContentPart.ImageData(part.data, part.mimeType, linuxPath = path, noVisionPlaceholder = visionPlaceholderFor(path)))
            }
            prepared.attachedFilesXml?.let { userContentParts.add(AgentContentPart.Text(it)) }

            agentHistory.add(LLMMessage(
                role = LLMMessage.Role.USER,
                content = modelBody,
                imageParts = imageParts,
                contentParts = userContentParts,
                dbMessageId = persistedUser.id,
            ))

            // nanoMuse: the parallel build refreshed before writing the user row.
            // Normal-build refresh remains here, matching upstream behavior.
            if (com.openminis.app.BuildConfig.APPLICATION_ID != "ai.tama.assistant.tamav2test" &&
                (provider as? com.openminis.app.provider.anthropic.AnthropicProvider)?.isOAuth == true) {
                try {
                    val activeEntryId = _activeEntryId.value
                    val entry = activeEntryId?.let { id -> providerRepository.config.value.modelEntries.find { it.id == id } }
                    val instance = entry?.let { e -> providerRepository.config.value.instances.find { it.id == e.providerInstanceId } }
                    if (instance != null) {
                        val manager = com.openminis.app.auth.OAuthManager.forInstance(context, instance)
                        val freshToken = manager?.validAccessToken()
                        if (freshToken != null) {
                            val storedKey = providerRepository.loadApiKey(instance.id)
                            if (freshToken != storedKey) {
                                providerRepository.saveApiKey(instance.id, freshToken, oauthRefresh = true)
                                // Recreate provider with fresh token
                                provider = nmCreateProvider(instance, freshToken, currentModel ?: provider.model)
                                currentProvider = provider
                                android.util.Log.i(TAG, "OAuth token refreshed before send")
                            }
                        }
                    }
                } catch (e: Exception) {
                    nmLogPrivateFailure("OAuth token refresh failed", e)
                }
            }

            // nanoMuse: capture the session once; prefix and profile follow the actual provider.
            // nanoMuse: rebuild the provider-specific prefix for each actual request.
            val nmPromptInput = nmCapturePromptInput(routineFraming)

            // Start agent loop with fallback. _isStreaming was set synchronously at top.
            if (promotionOwner != null) coroutineContext.ensureActive()
            nmLaunchStream(this, routinePrompt) { // nanoMuse: retain the setup as the child's parent.
                AppLogger.info(TAG_STREAM, "send streamJob ENTER sid=$activeSessionId")
                try {
                    // [T-STALL-DIAG] Snapshot BEFORE the (possibly blocking)
                    // acquire. If the log shows this line and then no "slot
                    // acquired", the turn is parked in acquireSlot — and this
                    // line already records who was holding the slots, so the
                    // leak is diagnosable from a single log.
                    println(
                        "[T-STALL-DIAG] send PRE-ACQUIRE sid=$activeSessionId " +
                            SessionConcurrencyManager.diagSnapshot(),
                    )
                    // Acquire concurrency slot (suspends if at max)
                    val trackedSessionId = activeSessionId
                    val trackedSlot = SessionConcurrencyManager.acquireSlot(trackedSessionId)
                    val trackedTurnId = try { // nanoMuse: return this lease if tracker startup fails.
                        AppLogger.debug(TAG_STREAM, "send streamJob slot acquired")
                        beginTrackedReply(trackedSessionId, requireNotNull(coroutineContext[Job]))
                    } catch (e: Throwable) {
                        SessionConcurrencyManager.releaseSlot(trackedSlot)
                        throw e
                    }
                    try {

                        // Resolve the active group's fallback strategy
                        val activeFallbackStrategy = run {
                            val groupId = _selectedGroupId.value
                            groupId?.let { providerRepository.config.value.modelGroups.find { g -> g.id == it }?.fallbackStrategy }
                                ?: com.openminis.app.data.model.FallbackStrategy.default
                        }

                        // Build full fallback provider list upfront (mirrors iOS triedEntries approach)
                        val fallbackProviders = buildFallbackProviders(provider)
                        var headlessLoopFailed = false // a handled failure can still return normally.
                        var headlessTerminal: io.github.nanomuse.hub.HeadlessTurn.TerminalAssistant? = null // nanoMuse: witness the actual terminal write.

                        AppLogger.info(TAG_STREAM, "send runAgentLoop CALL")
                        val handledLocally = runAgentLoop(
                            provider = provider,
                            promptInput = nmPromptInput,
                            fallbackProviders = fallbackProviders,
                            fallbackStrategy = activeFallbackStrategy,
                            explicitImageRequest = petChatGeneration != null && headless == null &&
                                currentAttachments.isEmpty() && pasted == null &&
                                nmExplicitImageRequest(trimmed),
                            // A headless receipt must finish its own turn before local queued messages.
                            allowQueuedInterruption = headless == null,
                            onTerminalFailure = {
                                // A handled loop failure can return normally; never
                                // promote an earlier partial answer to a receipt.
                                headlessLoopFailed = true
                                SessionActivityTracker.markStreamError(trackedSessionId, trackedTurnId)
                            },
                            onTerminalAssistantSaved = { id, reason -> // nanoMuse: do not infer completion from another row.
                                if (parallelHeadless) headlessTerminal = io.github.nanomuse.hub.HeadlessTurn.TerminalAssistant(id, reason)
                            },
                        )
                        AppLogger.info(TAG_STREAM, "send runAgentLoop RETURN normal")
                        // nanoMuse: settle this turn before draining unrelated queued prompts.
                        if (routinePrompt != null) {
                            coroutineContext.ensureActive()
                            val terminalText = if (headlessLoopFailed || handledLocally) {
                                routinePrompt.receipt.fail()
                                null
                            } else {
                                val savedRows = chatRepository.dao.loadMessages(activeSessionId)
                                coroutineContext.ensureActive()
                                routinePrompt.finish(savedRows, headlessTerminal)
                            }
                            nmAfterTurn(routinePrompt, terminalText) // nanoMuse: never parse partial or unrelated UI text.
                        } else if (headless != null) {
                            val strictFailure = headlessLoopFailed &&
                                com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"
                            if (strictFailure || _canResume.value || !_messages.value.lastOrNull { it.role == "assistant" }?.error.isNullOrBlank()) headless.fail()
                            else headless.complete(chatRepository.dao.loadMessages(activeSessionId), headlessTerminal) // nanoMuse: strict receipts require this witness.
                        }
                        if (routinePrompt == null && !handledLocally) nmAfterTurn() // model-specific completion hooks
                        // Drain any prompts the user queued while this loop was running.
                        // Skipped on cancel: cancelled job won't reach here.
                        drainQueuedPrompts(provider, activeFallbackStrategy, routinePrompt = routinePrompt) { // nanoMuse: the saved batch owns its own UI outcome.
                            SessionActivityTracker.markStreamError(trackedSessionId, trackedTurnId)
                        }
                        AppLogger.info(TAG_STREAM, "send drainQueuedPrompts RETURN")
                    } catch (e: CancellationException) {
                        headless?.requestStop() // nanoMuse: idle does not imply successful completion.
                        SessionActivityTracker.markReplyIncomplete(trackedSessionId, trackedTurnId) // nanoMuse
                        AppLogger.info(TAG_STREAM, "send runAgentLoop CANCELLED")
                        Log.d(TAG, "Agent loop cancelled")
                    } catch (e: Exception) {
                        headless?.fail() // nanoMuse: a partial reply cannot turn an error into success.
                        logTurnFailure("send runAgentLoop EXCEPTION ${e.javaClass.simpleName}: ${e.message}",
                            "Agent loop error (all fallbacks exhausted)", e)
                        setInlineError(e) // nanoMuse: preserve the failing call's diagnostic
                        // T298: completion notifier should show the ❌ variant.
                        SessionActivityTracker.markStreamError(trackedSessionId, trackedTurnId)
                    } finally {
                        AppLogger.info(TAG_STREAM, "send streamJob FINALLY enter")
                        // [T-android-overlay-reply-status-34599] Surface
                        // the assistant's most recent reply text to the
                        // overlay BEFORE setInactive so the post-completion
                        // overlay state (no-running, has-outcome) carries a
                        // non-null excerpt. Reading _messages here is safe:
                        // we're in the finally block of the agent loop and
                        // the stream has already flushed its last delta.

                        try {
                            finishTrackedReply(trackedSessionId, trackedTurnId, routine = routinePrompt) // nanoMuse: only the current turn's visible text.
                        } finally {
                            SessionConcurrencyManager.releaseSlot(trackedSlot)
                        }
                        AppLogger.info(TAG_STREAM, "send streamJob FINALLY exit")
                    }
                } catch (e: CancellationException) {
                    headless?.requestStop() // nanoMuse: cancellation while waiting never completes a turn.
                    AppLogger.info(TAG_STREAM, "send streamJob CANCELLED waiting for slot")
                    Log.d(TAG, "Cancelled while waiting for concurrency slot")
                }
                // [T-android-stale-streamjob-clears-isstreaming] guard — see
                // `var streamJob` KDoc; identical pattern as runRerunStreamTail.
                nmFinishNormalStream(coroutineContext[Job]) // nanoMuse: Test retires on Main after the slot is released.
                AppLogger.info(TAG_STREAM, "send streamJob EXIT")
            }
            streamLaunched = true // nanoMuse: a launch failure still resets this setup.
            } catch (e: CancellationException) {
                headless?.requestStop() // nanoMuse: setup cancellation belongs to this receipt.
                // nanoMuse: Stop before the user row is on screen means the message was not sent; the
                // composer gets its text and attachments back instead of losing them (#340)
                if (!streamLaunched && !userRowShown && nmMayFinishSetup(coroutineContext[Job])) { // nanoMuse: an old setup cannot restore over a newer turn.
                    val normalPackage = com.openminis.app.BuildConfig.APPLICATION_ID != "ai.tama.assistant.tamav2test"
                    if ((headless == null || normalPackage) && _inputText.value.isEmpty()) _inputText.value = text
                    if (!parallelHeadless && _attachments.value.isEmpty()) _attachments.value = currentAttachments
                    if (!normalPackage && editingId != null && _editingMessageId.value == null &&
                        _messages.value.any { it.id == editingId }) _editingMessageId.value = editingId
                }
                throw e
            } finally {
                if (!streamLaunched) {
                    headless?.fail() // nanoMuse: setup ended without an executable turn.
                    if (nmMayFinishSetup(coroutineContext[Job])) { // nanoMuse: a stale setup cannot hide a newer Stop.
                        AppLogger.info(TAG_STREAM, "send _isStreaming=false (setup aborted)")
                        _isStreaming.value = false
                    }
                }
            }
        }
        // nanoMuse: setup and its child stream must finish before Stop becomes a terminal result.
        headless?.let { receipt ->
            headlessJob.invokeOnCompletion { cause -> receipt.jobEnded(cause is CancellationException) }
        }
    }

    private class LocalAutoNoCandidate(val explanation: String) : Exception(explanation)
    // nanoMuse: a local vision refusal has no provider error body or HTTP code.
    private class LocalAttachmentVision(
        val explanation: String,
        val evidence: DiagnosticReport.ImageAttempt,
        val eligibility: LocalEligibility? = null,
    ) : Exception(explanation) {
        val costBlocked = evidence.outcome in setOf(DiagnosticReport.ImageOutcome.MODEL_COST_BLOCKED,
            DiagnosticReport.ImageOutcome.AUTOMATIC_COST_BLOCKED, DiagnosticReport.ImageOutcome.FREE_ONLY_BLOCKED)
    }

    // nanoMuse: carry the diagnostic on the exception, including through wrapped Flow errors.
    private suspend fun setInlineError(error: Throwable) {
        val actual = unwrapFlowException(error)
        val llmError = actual as? LLMError
        val parallel = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"
        val detail = when (actual) {
            is LLMError.ProviderError -> actual.detail
            is LLMError.TransientError -> actual.detail
            else -> null
        }
        val none = context.getString(R.string.nm_auto_none)
        val unconfirmed = context.getString(R.string.nm_stream_unconfirmed)
        val disabled = context.getString(R.string.nm_auto_disabled_during_turn)
        if (parallel && ai.tama.net.OpenRouterSpendLimit.keyLimitIsZero(llmError?.nmProviderReach)) {
            setInlineError(context.getString(R.string.nm_reach_key_zero_body))
            return
        }
        val localMessage = if (!parallel || llmError?.nmProviderReach != null || llmError?.nmRelayError != null) {
            actual.message ?: "Unknown error"
        } else when {
            actual is ai.tama.providers.KeyDestinationGuard.Blocked -> context.getString(R.string.nm_key_destination_blocked)
            actual is ai.tama.pricing.ModelCostGuard.Blocked -> context.getString(R.string.nm_model_cost_blocked)
            actual is ai.tama.pricing.FreeModelList.Blocked -> context.getString(ai.tama.pricing.freeStatusAction(actual.status))
            actual is LocalAutoNoCandidate -> actual.explanation
            detail == unconfirmed -> unconfirmed
            detail == disabled -> disabled
            detail == context.getString(R.string.nm_own_context_limit) -> detail
            detail == none || detail?.startsWith("$none\n") == true -> none
            else -> context.getString(R.string.nm_error_private_generic)
        }
        // nanoMuse: identify the actual local guard, without guessing from the localized message.
        val localKind = if (!parallel) null else when (actual) {
            is ai.tama.pricing.ModelCostGuard.Blocked -> ai.tama.diagnostics.DiagnosticReport.FailureKind.MODEL_COST_UNVERIFIED
            is ai.tama.pricing.FreeModelList.Blocked -> ai.tama.diagnostics.DiagnosticReport.FailureKind.FREE_CHAT_NOT_ALLOWED
            else -> null
        }
        setInlineError(localMessage, llmError?.nmProviderReach, llmError?.nmRelayError, localKind)
    }

    // nanoMuse: a queued draft is not a new turn, but a submitted user message is.
    private fun nmErrorAssistantIndex(messages: List<ChatMessage>): Int {
        val assistant = messages.indexOfLast { it.role == "assistant" }
        if (com.openminis.app.BuildConfig.APPLICATION_ID != "ai.tama.assistant.tamav2test") return assistant
        val user = messages.indexOfLast { it.role == "user" && !it.isQueued }
        return if (assistant > user) assistant else -1
    }

    // nanoMuse: Stop during setup has no active reply to commit. A resumed
    // turn can still have an older, already sealed bubble after its user row.
    private fun nmCanCleanStoppedAssistant(messages: List<ChatMessage>, index: Int): Boolean {
        if (index < 0) return false
        if (com.openminis.app.BuildConfig.APPLICATION_ID != "ai.tama.assistant.tamav2test") return true
        return index == nmErrorAssistantIndex(messages) && messages[index].isStreaming
    }

    /** Set error inline on the current turn (iOS: message.error).
     *
     *  Also clears [ChatMessage.isAwaitingModelResponse] — without this, an
     *  exception thrown after a tool turn (which sets isAwaitingModelResponse=
     *  true at runAgentLoop ~4015) leaves the "nanoMuse is thinking" indicator
     *  on screen even though streaming is over. The flag is per-message and
     *  is not implicitly cleared by isStreaming=false. */
    private suspend fun setInlineError( // nanoMuse: diagnostics belong to this error
        errorText: String,
        reach: io.github.nanomuse.net.ProviderReach.Reach? = null,
        relayError: io.github.nanomuse.cloud.AllowanceSignal.HttpError? = null,
        localKind: ai.tama.diagnostics.DiagnosticReport.FailureKind? = null,
    ) {
        // nanoMuse: a stopped stream must not stamp an error after another turn starts.
        if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test") {
            kotlin.coroutines.coroutineContext.ensureActive()
        }
        // nanoMuse: retain only the error enum and bounded HTTP number, never its text or route.
        _nmDiagnosticFailure.value = if (localKind != null) ai.tama.diagnostics.DiagnosticReport.Failure(localKind, null)
            else ai.tama.diagnostics.DiagnosticCapture.failure(reach?.kind, reach?.httpStatus)
        // [T-error-persist-android] Never let an empty/blank error string reach
        // the banner. The UI gate is `message.error?.let { … }` — a non-null ""
        // would render an EMPTY error banner, and (now that errors persist) it
        // would stick across reloads. An exception with a blank `message`
        // (`e.message ?: "Unknown error"` only guards null, not "") is the
        // realistic source. Coalesce to a generic non-empty message.
        // nanoMuse: a turn refused for a spent allowance gets the plain sentence and the ways-on card;
        // a Claude sign-in on a build without its identifier gets its sentence in the person's language (#373).
        val safeError = nmAllowanceErrorText(
            io.github.nanomuse.cloud.ClaudeSignIn.userText(context, errorText).ifBlank { context.getString(R.string.error_empty_response_generic) },
            reach, relayError, // nanoMuse
        )
        // T-streaming-side-channel: before mutating the canonical message,
        // drain any in-flight streaming delta so the error frame carries
        // the actual accumulated content (otherwise the user sees content
        // snap back to a pre-stream prefix when the error banner appears).
        flushAllStreamingDeltas()
        val msgs = _messages.value.toMutableList()
        val lastAssistantIdx = nmErrorAssistantIndex(msgs) // nanoMuse
        if (lastAssistantIdx >= 0) {
            val msg = msgs[lastAssistantIdx]
            msgs[lastAssistantIdx] = msg.copy(
                error = safeError,
                isStreaming = false,
                isAwaitingModelResponse = false,
            )
            _messages.value = msgs
            // nanoMuse: capture the row this bubble actually wrote, before dispatching
            // the update. A failure before the first saved assistant row must not
            // tag the previous reply or a newer turn that wins the database race.
            val sid = realSessionId.ifEmpty { sessionId }
            val rowId = msg.sourceDbIds.lastOrNull()
            if (sid.isNotEmpty()) {
                if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test") {
                    // Complete the targeted write before publishing idle; Retry clears the same row.
                    if (rowId != null) withContext(Dispatchers.IO) { nmPersistAssistantError(sid, rowId, safeError) }
                } else {
                    viewModelScope.launch(Dispatchers.IO) { nmPersistAssistantError(sid, rowId, safeError) }
                }
            }
        } else {
            // Fall back to a top-level error if this turn has no assistant bubble.
            _error.value = safeError
        }
    }

    // nanoMuse: a turn without a saved row keeps its error in the UI only.
    private suspend fun nmPersistAssistantError(sid: String, rowId: String?, error: String) {
        try {
            if (com.openminis.app.BuildConfig.APPLICATION_ID != "ai.tama.assistant.tamav2test") {
                chatRepository.updateLastAssistantError(sid, error)
            } else if (rowId != null) {
                chatRepository.updateAssistantErrorInfo(sid, rowId, error)
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { nmLogPrivateFailure("persist error_info failed", e) }
    }

    /**
     * Show a transient error on the last assistant message while keeping isStreaming=true
     * so the "thinking" indicator and streaming UI stay intact during auto-retry countdowns.
     * Mirrors iOS streamWithAutoRetry: `chatMessage?.error = desc` without dropping the loop.
     */
    private fun setTransientInlineError(errorText: String) {
        val msgs = _messages.value.toMutableList()
        val lastAssistantIdx = msgs.indexOfLast { it.role == "assistant" }
        if (lastAssistantIdx < 0) return
        val msg = msgs[lastAssistantIdx]
        msgs[lastAssistantIdx] = msg.copy(error = errorText)
        _messages.value = msgs
    }

    /** Clear any inline error on the last assistant message (used after successful retry). */
    private suspend fun clearInlineError() {
        val msgs = _messages.value.toMutableList()
        val lastAssistantIdx = nmErrorAssistantIndex(msgs) // nanoMuse
        if (lastAssistantIdx < 0) return
        val msg = msgs[lastAssistantIdx]
        if (msg.error == null) return
        msgs[lastAssistantIdx] = msg.copy(error = null)
        _messages.value = msgs
        val sid = realSessionId.ifEmpty { sessionId }
        if (sid.isNotEmpty()) {
            val rows = msg.sourceDbIds
            if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test") {
                // nanoMuse: only this bubble's persisted rows can hold its error.
                if (rows.isNotEmpty()) withContext(Dispatchers.IO) { nmClearPersistedLastAssistantError(sid, rows) }
            } else {
                viewModelScope.launch(Dispatchers.IO) {
                    nmClearPersistedLastAssistantError(sid, rows.takeIf { it.isNotEmpty() })
                }
            }
        }
    }

    /**
     * [T-error-persist-android] Clear terminal errors before Retry/Resume.
     * nanoMuse: Test supplies the selected bubble's exact row ids, even if
     * empty. Only the legacy path can address the last assistant by session.
     */
    private suspend fun nmClearPersistedLastAssistantError(sid: String, rowIds: List<String>? = null) {
        if (sid.isEmpty()) return
        kotlin.coroutines.coroutineContext.ensureActive() // nanoMuse: a completed suspend call is not a cancellation barrier.
        try {
            if (rowIds == null) {
                if (com.openminis.app.BuildConfig.APPLICATION_ID != "ai.tama.assistant.tamav2test") {
                    chatRepository.updateLastAssistantError(sid, null)
                }
            } else for (id in rowIds) {
                kotlin.coroutines.coroutineContext.ensureActive()
                if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test") {
                    chatRepository.updateAssistantErrorInfo(sid, id, null)
                } else chatRepository.updateMessageErrorInfo(id, null)
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { nmLogPrivateFailure("clear error_info (persisted) failed", e) }
    }

    private fun clearPersistedLastAssistantError() {
        val sid = realSessionId.ifEmpty { sessionId }
        if (sid.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) { nmClearPersistedLastAssistantError(sid) }
    }

    /** Retry the last agent turn (triggered by inline error Retry button).
     *
     *  T258: ports iOS AIChatViewModel.retry() (AIChatViewModel.swift:2079).
     *  Earlier behaviour blew away the entire failed assistant ChatMessage —
     *  including its already-completed tool_use cards — and reset
     *  agentHistory back to the last "real" user message, so on Retry every
     *  succeeded tool re-executed from scratch (the bug the user reported).
     *
     *  New behaviour:
     *   - Keep the assistant ChatMessage in the UI; clear its error sticker
     *     and the streaming/awaiting flags. Drop only tool blocks still in
     *     STREAMING / PENDING / RUNNING state — those have no matching
     *     tool_result and would orphan the request body.
     *   - From agentHistory, pop ONLY a trailing assistant entry (i.e. the
     *     turn whose stream errored). If the tail is already user(tool_result),
     *     the failure happened on the NEXT LLM call before any output —
     *     history is already valid, leave it.
     *   - GC orphaned tool_result rows whose tool_use is no longer in
     *     agentHistory (defends against the API "unexpected tool_use_id" 400).
     *   - Sync the DB: if we popped a trailing assistant, drop just its
     *     persisted row so a re-load doesn't resurrect the failed turn.
     */
    // nanoMuse: "Use nanoMuse Cloud this time" — a turn on a model of the person's own that
    // failed is retried once on the relay's chat model; the chat's binding and every slot of
    // Settings → Models stay as they are (io.github.nanomuse.chat.CloudRetry).
    private var nmOneTurnProvider: LLMProvider? = null
    fun nmOffersCloudRetry(): Boolean = io.github.nanomuse.chat.CloudRetry.offered(context, _activeEntryId.value)
    fun nmRetryLastOnCloud() {
        nmOneTurnProvider = io.github.nanomuse.chat.CloudRetry.provider(context) ?: return
        retryLast()
    }

    fun retryLast() {
        if (_isStreaming.value) return
        if (nmLastUserReferenceEdit()) { nmOneTurnProvider = null; return } // nanoMuse: never replay a local edit as chat.
        // T-streaming-side-channel: belt-and-suspenders flush in case any
        // delta survived an earlier abnormal exit; retryLast is gated on
        // !isStreaming so this is normally a no-op.
        flushAllStreamingDeltas()
        val msgs = _messages.value.toMutableList()
        val lastAssistantIdx = nmErrorAssistantIndex(msgs) // nanoMuse: never retry through an older reply.
        if (lastAssistantIdx < 0) return
        // [T-android-tool-autoscroll] Start-of-turn snap — see resume().
        _forceScrollToBottom.tryEmit(Unit)

        // 1. Keep the assistant message; clear error + streaming flags + drop
        //    in-flight tool blocks (STREAMING args / PENDING dispatch /
        //    RUNNING execution all have no tool_result, so they'd orphan).
        val lastMsg = msgs[lastAssistantIdx]
        val keptToolBlocks = lastMsg.toolBlocks.filter { block ->
            block.toolStatus !in IN_FLIGHT_TOOL_STATUSES
        }
        msgs[lastAssistantIdx] = lastMsg.copy(
            error = null,
            isStreaming = false,
            isAwaitingModelResponse = false,
            toolBlocks = keptToolBlocks,
        )
        _messages.value = msgs
        // [T-error-persist-android] Clear before the retry's DB cut. A saved
        // assistant row with completed tools can survive the cut (agentHistory
        // ends in tool results); merging it on reload must not resurrect a banner.
        val parallelRetry = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"
        val retryErrorRows = lastMsg.sourceDbIds // nanoMuse: capture before the reserved write can suspend.
        if (!parallelRetry) clearPersistedLastAssistantError() // nanoMuse: parallel writes belong to the reserved setup.

        // 2. Pop ONLY a trailing assistant entry from agentHistory (mirrors
        //    iOS retry() :2107-2109). If the tail is already user(tool_result),
        //    the next-turn LLM call errored — leave history alone.
        val poppedAssistant = if (agentHistory.lastOrNull()?.role == LLMMessage.Role.ASSISTANT) {
            val last = agentHistory.removeAt(agentHistory.size - 1)
            last
        } else null

        // 3. GC orphaned tool_result parts whose tool_use is gone (mirrors
        //    iOS retry() :2114-2128). Walks backward so removeAt is safe.
        val liveToolUseIds = agentHistory.flatMap { m ->
            m.contentParts.filterIsInstance<AgentContentPart.ToolUse>().map { it.id }
        }.toSet()
        for (i in agentHistory.indices.reversed()) {
            val m = agentHistory[i]
            if (m.role != LLMMessage.Role.USER) continue
            val cleanedParts = m.contentParts.filter { p ->
                p !is AgentContentPart.ToolResult || p.id in liveToolUseIds
            }
            when {
                cleanedParts.isEmpty() && m.contentParts.isNotEmpty() ->
                    agentHistory.removeAt(i)
                cleanedParts.size < m.contentParts.size ->
                    agentHistory[i] = m.copy(contentParts = cleanedParts)
            }
        }

        // nanoMuse: one turn on the relay when the card asked for it; currentProvider is untouched
        val oneTurnProvider = nmOneTurnProvider?.also { nmOneTurnProvider = null }
        val initialProvider = oneTurnProvider ?: currentProvider ?: return
        var provider: LLMProvider = initialProvider
        _error.value = null

        // T145: claim _isStreaming synchronously — see retryFromMessage for rationale.
        AppLogger.info(TAG_STREAM, "retryLast _isStreaming=true (sync, sid=$activeSessionId)")
        _isStreaming.value = true

        // nanoMuse: reserve before DB cleanup or OAuth refresh can be dispatched.
        ai.tama.chat.ChatSetupLaunch.launch(
            viewModelScope, activeSessionId,
            enabled = parallelRetry,
            onOwner = { streamJob = it }, onNeverStarted = ::nmIdleWhenOwnerEnds,
        ) {
            var streamLaunched = false
            try {
            if (parallelRetry) coroutineContext.ensureActive()
            val sid = realSessionId.takeIf { it.isNotEmpty() } ?: sessionId
            if (parallelRetry) { // nanoMuse: cancellation propagates to this auxiliary DB update too.
                withContext(Dispatchers.IO) { nmClearPersistedLastAssistantError(sid, retryErrorRows) }
                coroutineContext.ensureActive()
            }

            // T258: only sync the DB when step 2 popped a trailing assistant
            // entry from agentHistory. In that case the persisted partial-
            // assistant row would resurrect the failed turn on next session
            // load — drop it (and only it) by deleting from its sort_order.
            // Completed assistant + tool_result rows for earlier turns are
            // unchanged and stay persisted, so retry preserves their cards.
            // toolLoopDetector keeps its accumulated state — completed tools
            // shouldn't be unlearned just because the next turn errored.
            if (poppedAssistant != null) {
                val dbMessages = chatRepository.loadMessages(sid)
                val trailingAssistantSortOrder = dbMessages
                    .lastOrNull { it.role == "assistant" }?.sortOrder
                if (trailingAssistantSortOrder != null) {
                    chatRepository.deleteMessagesAfter(sid, trailingAssistantSortOrder)
                    AppLogger.info(
                        TAG_STREAM,
                        "retryLast: deleted trailing assistant row sortOrder=$trailingAssistantSortOrder, kept ${trailingAssistantSortOrder} prior rows",
                    )
                }
            } else {
                AppLogger.info(
                    TAG_STREAM,
                    "retryLast: agentHistory tail was user(tool_result) — no DB cleanup needed",
                )
            }

            // Refresh OAuth token if needed
            if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test") {
                // nanoMuse: the explicit one-turn relay is not the selected OAuth client;
                // automatic mode refreshes its actual candidate later.
                if (oneTurnProvider == null && !AutoModelStore.enabled(context))
                    provider = nmRefreshSelectedOAuth(provider) ?: run { nmOAuthChangedMessage(); return@launch }
            } else if ((provider as? com.openminis.app.provider.anthropic.AnthropicProvider)?.isOAuth == true) {
                try {
                    val activeEntryId = _activeEntryId.value
                    val entry = activeEntryId?.let { id -> providerRepository.config.value.modelEntries.find { it.id == id } }
                    val instance = entry?.let { e -> providerRepository.config.value.instances.find { it.id == e.providerInstanceId } }
                    if (instance != null) {
                        val manager = com.openminis.app.auth.OAuthManager.forInstance(context, instance)
                        val freshToken = manager?.validAccessToken()
                        if (freshToken != null) {
                            val storedKey = providerRepository.loadApiKey(instance.id)
                            if (freshToken != storedKey) {
                                providerRepository.saveApiKey(instance.id, freshToken, oauthRefresh = true)
                                provider = nmCreateProvider(instance, freshToken, currentModel ?: provider.model)
                                currentProvider = provider
                            }
                        }
                    }
                } catch (e: Exception) {
                    nmLogPrivateFailure("OAuth token refresh failed", e)
                }
            }

            // nanoMuse: rebuild the provider-specific prefix for each actual request.
            val nmPromptInput = nmCapturePromptInput()

            // _isStreaming was already set synchronously at the top.
            nmLaunchStream(this) { // nanoMuse: setup remains the owner of this child.
                AppLogger.info(TAG_STREAM, "retryLast streamJob ENTER sid=$activeSessionId")
                try {
                    val trackedSessionId = activeSessionId
                    val trackedSlot = SessionConcurrencyManager.acquireSlot(trackedSessionId)
                    val trackedTurnId = try { // nanoMuse: return this lease if tracker startup fails.
                        AppLogger.debug(TAG_STREAM, "retryLast streamJob slot acquired")
                        beginTrackedReply(trackedSessionId, requireNotNull(coroutineContext[Job]))
                    } catch (e: Throwable) {
                        SessionConcurrencyManager.releaseSlot(trackedSlot)
                        throw e
                    }
                    try {
                        val activeFallbackStrategy = run {
                            val groupId = _selectedGroupId.value
                            groupId?.let { providerRepository.config.value.modelGroups.find { g -> g.id == it }?.fallbackStrategy }
                                ?: com.openminis.app.data.model.FallbackStrategy.default
                        }
                        val fallbackProviders = buildFallbackProviders(provider)
                        AppLogger.info(TAG_STREAM, "retryLast runAgentLoop CALL")
                        val handledLocally = runAgentLoop(
                            provider = provider,
                            promptInput = nmPromptInput,
                            fallbackProviders = fallbackProviders,
                            fallbackStrategy = activeFallbackStrategy,
                            onTerminalFailure = { SessionActivityTracker.markStreamError(trackedSessionId, trackedTurnId) },
                        )
                        AppLogger.info(TAG_STREAM, "retryLast runAgentLoop RETURN normal")
                        if (!handledLocally) nmAfterTurn() // model turns only
                        drainQueuedPrompts(provider, activeFallbackStrategy) {
                            SessionActivityTracker.markStreamError(trackedSessionId, trackedTurnId)
                        }
                        AppLogger.info(TAG_STREAM, "retryLast drainQueuedPrompts RETURN")
                    } catch (e: CancellationException) {
                        SessionActivityTracker.markReplyIncomplete(trackedSessionId, trackedTurnId) // nanoMuse
                        AppLogger.info(TAG_STREAM, "retryLast runAgentLoop CANCELLED")
                        Log.d(TAG, "Agent loop cancelled")
                    } catch (e: Exception) {
                        logTurnFailure("retryLast runAgentLoop EXCEPTION ${e.javaClass.simpleName}: ${e.message}",
                            "Agent loop error (retryLast)", e)
                        setInlineError(e) // nanoMuse: preserve the failing call's diagnostic
                        // T298: completion notifier should show the ❌ variant.
                        SessionActivityTracker.markStreamError(trackedSessionId, trackedTurnId)
                    } finally {
                        AppLogger.info(TAG_STREAM, "retryLast streamJob FINALLY enter")
                        // [T-android-overlay-reply-status-34599] Surface
                        // the assistant's most recent reply text to the
                        // overlay BEFORE setInactive so the post-completion
                        // overlay state (no-running, has-outcome) carries a
                        // non-null excerpt. Reading _messages here is safe:
                        // we're in the finally block of the agent loop and
                        // the stream has already flushed its last delta.

                        try {
                            finishTrackedReply(trackedSessionId, trackedTurnId)
                        } finally {
                            SessionConcurrencyManager.releaseSlot(trackedSlot)
                        }
                        AppLogger.info(TAG_STREAM, "retryLast streamJob FINALLY exit")
                    }
                } catch (e: CancellationException) {
                    AppLogger.info(TAG_STREAM, "retryLast streamJob CANCELLED waiting for slot")
                    Log.d(TAG, "Cancelled while waiting for concurrency slot")
                }
                // [T-android-stale-streamjob-clears-isstreaming] guard.
                nmFinishNormalStream(coroutineContext[Job]) // nanoMuse: Test retires on Main after the slot is released.
                AppLogger.info(TAG_STREAM, "retryLast streamJob EXIT")
            }
            streamLaunched = true // nanoMuse: a launch failure still resets this setup.
            } finally {
                if (!streamLaunched && nmMayFinishSetup(coroutineContext[Job])) { // nanoMuse
                    AppLogger.info(TAG_STREAM, "retryLast _isStreaming=false (setup aborted)")
                    _isStreaming.value = false
                }
            }
        }
    }

    /**
     * Unwrap exceptions thrown inside callbackFlow.
     * callbackFlow wraps internal throws into CancellationException(cause=original).
     * This extracts the original LLMError if present.
     */
    /**
     * Sanitize agentHistory before each API call to ensure tool_use/tool_result pairing.
     * Mirrors iOS AIChatViewModel pre-API validation.
     *
     * Ensures: every assistant message with tool_use is immediately followed by a user
     * message containing the matching tool_result(s). Handles:
     * - Duplicate tool IDs across messages (from provider fallback/retry)
     * - Orphaned tool_use without any tool_result
     * - Orphaned tool_result without matching tool_use
     * - Assistant text after tool_use in the same message (Anthropic rejects this)
     */
    private fun sanitizeAgentHistory() {
        // Walk through history sequentially, checking each assistant message.
        // For each assistant message with tool_use blocks, verify the NEXT message
        // is a user message with matching tool_result blocks. If not, inject them.
        var i = 0
        while (i < agentHistory.size) {
            val msg = agentHistory[i]
            if (msg.role != LLMMessage.Role.ASSISTANT) { i++; continue }

            val toolUses = msg.contentParts.filterIsInstance<AgentContentPart.ToolUse>()
            if (toolUses.isEmpty()) { i++; continue }

            val toolUseIds = toolUses.map { it.id }.toSet()

            // Check next message for matching tool_results
            val next = agentHistory.getOrNull(i + 1)
            val nextResultIds = next?.contentParts
                ?.filterIsInstance<AgentContentPart.ToolResult>()
                ?.map { it.id }?.toSet() ?: emptySet()

            val missingIds = toolUseIds - nextResultIds
            if (missingIds.isEmpty()) { i++; continue }

            // Some tool_uses have no matching tool_result in the next message.
            // If next message is a user message, add the missing results to it.
            // Otherwise, inject a new user message with placeholder results.
            val placeholders = toolUses.filter { it.id in missingIds }.map { use ->
                AgentContentPart.ToolResult(
                    id = use.id, name = use.name,
                    content = "Tool execution was interrupted by an unexpected error.",
                    isError = true,
                )
            }
            Log.w(TAG, "sanitize: injecting ${placeholders.size} placeholder tool_result(s) after history[$i]")

            if (next != null && next.role == LLMMessage.Role.USER &&
                next.contentParts.any { it is AgentContentPart.ToolResult }) {
                // Append missing results to the existing user message
                agentHistory[i + 1] = next.copy(
                    contentParts = next.contentParts + placeholders
                )
            } else {
                // Insert a new user message with just the placeholder results
                agentHistory.add(i + 1, LLMMessage(
                    role = LLMMessage.Role.USER, content = "",
                    contentParts = placeholders,
                ))
            }
            i++
        }

        // Remove orphaned tool_results (result IDs not found in any tool_use)
        val allToolUseIds = agentHistory.flatMap { it.contentParts }
            .filterIsInstance<AgentContentPart.ToolUse>().map { it.id }.toSet()
        val iter = agentHistory.listIterator()
        while (iter.hasNext()) {
            val msg = iter.next()
            if (msg.role != LLMMessage.Role.USER) continue
            val cleaned = msg.contentParts.filter { part ->
                part !is AgentContentPart.ToolResult || part.id in allToolUseIds
            }
            if (cleaned.isEmpty() && msg.content.isBlank()) {
                iter.remove()
            } else if (cleaned.size < msg.contentParts.size) {
                iter.set(msg.copy(contentParts = cleaned))
            }
        }
    }

    /** Provider exceptions may echo private prompts. Keep normal-app logs unchanged. */
    private fun logTurnFailure(streamMessage: String?, logcatMessage: String, error: Exception) {
        if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test") {
            AppLogger.error(TAG_STREAM, "Agent turn failed (${error.javaClass.simpleName})")
            Log.e(TAG, "Agent turn failed (${error.javaClass.simpleName})")
        } else {
            if (streamMessage != null) AppLogger.error(TAG_STREAM, streamMessage)
            Log.e(TAG, logcatMessage, error)
        }
    }

    // nanoMuse: OAuth/provider exceptions can echo a URL, credential or prompt.
    private fun nmLogPrivateFailure(message: String, error: Throwable) {
        Log.w(TAG, ai.tama.net.ProviderLogPrivacy.failureMessage(
            com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test", message, error.message,
        ))
    }

    private fun unwrapFlowException(e: Throwable): Throwable {
        // nanoMuse: a local cost refusal is not a provider failure or retry signal.
        ai.tama.pricing.ModelCostGuard.blockedCause(e)?.let { return it }
        var cause: Throwable? = e
        while (cause != null) {
            if (cause is com.openminis.app.data.model.LLMError) return cause
            cause = cause.cause
        }
        return e
    }

    /**
     * Compute max output tokens that fits within the remaining context window.
     * Logic mirrors iOS's dynamicMaxTokens():
     *   result = min(provider.defaultMaxTokens, max(contextWindow - inputTokens, 1))
     *
     * @param provider The current LLM provider (carries defaultMaxTokens).
     * @param lastContextTokens API-reported input token count from the last call (0 = first call).
     */
    private fun dynamicMaxTokens(provider: LLMProvider, lastContextTokens: Int = 0): Int {
        // nanoMuse: use the provider that will actually receive this request, including fallback.
        val model = nmResolvedModel(provider)
        // Ceiling: min(global cap, model.maxOutputTokens-or-provider-default).
        // The global cap means we never send more than 128K regardless of
        // what the model claims it can output.
        val maxOutputCeiling = minOf(GLOBAL_MAX_TOKENS_CEILING, provider.effectiveMaxOutputTokens(model))
        // Context window: model.contextWindow if known, else the shared
        // model-id heuristic. [T-anthropic-context-window] Route through
        // LLMModel.contextWindowTokens so the corrected Claude-1M / Gemini-1M
        // values apply here too, instead of the stale local "everything 200K"
        // copy that under-reported modern Claude/Gemini windows.
        // nanoMuse: honor the user's configured group cap as well as the selected model.
        val contextWindow = effectiveContextWindowTokens(provider) ?: model.contextWindowTokens
        if (contextWindow <= 0) return maxOutputCeiling
        val inputTokens = if (lastContextTokens > 0) lastContextTokens else 0
        val remaining = contextWindow - inputTokens
        // nanoMuse: never ask for more output than the remaining window can hold.
        val clamped = maxOf(remaining, 1)
        val result = minOf(maxOutputCeiling, clamped)
        if (result < maxOutputCeiling) {
            // nanoMuse: a custom model id is untrusted text, not a safe diagnostic field.
            if (com.openminis.app.BuildConfig.APPLICATION_ID != "ai.tama.assistant.tamav2test")
                android.util.Log.i(TAG, "dynamicMaxTokens: $result (remaining=$remaining, ceiling=$maxOutputCeiling, window=$contextWindow, input=$inputTokens, model=${model.id})")
        }
        return result
    }

    // nanoMuse: keep the context diagnostic outside the large coroutine method.
    private fun nmLogAgentContextShape() {
        // [T-android-mem-probe-trust] Send-path context shape. The existing
        // `messages-shape` probe only runs on session LOAD, so the 2026-08-15
        // log described the session as it was opened, never as it was sent —
        // and the send is where the memory goes. `historySize` alone says
        // nothing about payload: 17 messages carrying a 100 KB tool_result each
        // is a very different request from 1500 short ones. Logged once per
        // agent loop (not per turn) to stay cheap; the walk is O(parts) over
        // already-resident strings.
        runCatching {
            var chars = 0L
            var maxOne = 0
            var toolResults = 0
            var images = 0
            var imageBytes = 0L
            var audioChars = 0L
            var biggestRole = ""
            for (m in agentHistory) {
                var perMsg = m.content.length
                for (p in m.contentParts) {
                    when (p) {
                        is AgentContentPart.ToolResult -> {
                            perMsg += p.content.length
                            toolResults++
                            // Inline image bytes never reach the char count, so
                            // track them separately — an image-heavy request is
                            // a different failure shape from a text-heavy one.
                            p.imageData?.let { images++; imageBytes += it.size }
                        }
                        is AgentContentPart.Text -> perMsg += p.text.length
                        is AgentContentPart.ImageData -> { images++; imageBytes += p.data.size }
                        else -> {}
                    }
                }
                for (a in m.audioParts) audioChars += a.base64Data.length
                images += m.imageParts.size
                chars += perMsg
                if (perMsg > maxOne) { maxOne = perMsg; biggestRole = m.role.name }
            }
            AppLogger.info(
                TAG_STREAM,
                "[CtxShape] historySize=${agentHistory.size} totalChars=$chars " +
                    "maxMsgChars=$maxOne maxMsgRole=$biggestRole toolResultParts=$toolResults " +
                    "imageParts=$images imageBytes=$imageBytes audioB64Chars=$audioChars " +
                    "approxTokens=${chars / 4} " +
                    "${com.openminis.app.diagnostics.MemorySnapshot.capture().toLogString()}",
            )
        }
    }

    // nanoMuse: a leading fallback notice shifts the block slice used for persistence.
    // Only the Test discards uncommitted blocks and moves that slice to the new boundary.
    private fun nmInstallFallbackNotice(
        blocks: MutableList<AssistantBlock>, start: Int, notice: AssistantBlock, parallelTest: Boolean,
    ): Int {
        if (parallelTest) blocks.subList(start, blocks.size).clear()
        blocks.removeAll { it.kind == "info" }
        blocks.add(0, notice)
        return if (parallelTest) blocks.size else start
    }

    // nanoMuse: rewind only the active attempt, including text inserted ahead of a tool.
    private fun nmRewindToolTranscript(
        blocks: MutableList<AssistantBlock>, start: Int, text: StringBuilder, pending: StringBuilder,
    ) {
        text.setLength(0)
        pending.setLength(0)
        blocks.subList(start, blocks.size).removeAll { it.isText }
    }

    // nanoMuse: a streamed opening event alone is not a callable result.
    private fun nmDropUnfinishedTranscriptCalls(
        blocks: MutableList<AssistantBlock>, start: Int, calls: List<Triple<String, String, JSONObject>>,
    ) {
        val complete = calls.map { (id, name) -> id to name }.toSet()
        blocks.subList(start, blocks.size).removeAll { it.kind == "tool_use" && (it.id to it.toolName) !in complete }
    }

    // nanoMuse: preserve the sequential dispatch and its guards in a separate
    // method so the agent loop remains below the JVM bytecode size limit.
    private suspend fun nmDispatchToolCalls(
        toolCalls: List<Triple<String, String, JSONObject>>,
        nmRequestTools: List<AgentToolDefinition>,
        tamaV2Test: Boolean,
        nmImageGuard: ai.tama.router.ImageTurnGuard,
        toolInputChunkRings: MutableMap<String, MutableList<String>>,
        allToolBlocks: MutableList<AssistantBlock>,
        assistantId: String,
        accumulatedText: String,
        turn: Int,
        petRunGeneration: Long,
        onToolDispatched: () -> Unit,
        freeImageOnly: Boolean,
        nativeVision: Boolean,
        auxiliaryRead: AttachmentVision.ReadAttempt,
        visionFreeOnly: () -> Boolean,
        owningSession: String,
        onToolReturned: (String, JSONObject, ToolExecutionResult) -> Unit,
    ): MutableList<AgentContentPart> {
        // nanoMuse: a late tool request cannot target the chat that replaced its owner.
        suspend fun requireOwned() {
            if (!tamaV2Test) return
            kotlin.coroutines.coroutineContext.ensureActive()
            if (owningSession != activeSessionId) throw CancellationException("Chat changed during tool dispatch")
        }
        // Execute all tool calls
        val resultParts = mutableListOf<AgentContentPart>()
        for ((id, name, args) in toolCalls) {
            requireOwned()
            // nanoMuse: an unsolicited or hallucinated tool name is never dispatched,
            // especially after reducing to LEAN. RiskGate/OffloadGate still apply to
            // every tool that was actually offered.
            if (nmRequestTools.none { it.name == name }) {
                val reason = "Error: this tool was not offered in the current request and was not executed."
                val block = allToolBlocks.indexOfFirst { it.id == id }
                if (block >= 0) allToolBlocks[block] = allToolBlocks[block].copy(
                    toolStatus = ToolBlockStatus.FAILED, content = reason,
                )
                toolLoopDetector.record(name, parseToolParams(args.toString()),
                    result = null, errorMessage = reason, toolCallId = id)
                resultParts.add(AgentContentPart.ToolResult(id = id, name = name, content = reason, isError = true))
                toolInputChunkRings.remove(id)
                continue
            }
            // [T-android-overlay-tool-title] Pull tool_title uniformly
            // from args for ALL tools — without this browser_use's
            // tool_title never reached the overlay (only shell_execute
            // had a per-tool status override that surfaced it). Reading
            // it here also means new tools added later automatically
            // get title-in-overlay behavior without per-call plumbing.
            val isParallelImage = tamaV2Test && name == ai.tama.tools.ImageGenerationTool.NAME
            val dispatchToolTitle = if (isParallelImage) context.getString(R.string.nm_models_image_title) else try {
                args.optString("tool_title", "").takeIf { it.isNotBlank() }
            } catch (_: Exception) { null }
            fun markToolRunning() = SessionActivityTracker.updateToolStatus(
                status = if (isParallelImage) context.getString(R.string.nm_image_detail_preparing) else "Running: $name",
                toolName = name,
                isRunning = true,
                toolTitle = dispatchToolTitle,
            )
            if (!tamaV2Test) markToolRunning() // nanoMuse: Test starts progress only at dispatch, not during validation.
            // JSON repair (T-tool-json-repair b2c4f8a6): salvage truncated /
            // type-mismatched / typo'd args BEFORE preflight rejects them.
            // Mutates `args` in place; downstream argsStr and preflight see
            // the repaired payload. Mirrors iOS repairToolArgs in
            // AIChatViewModel.swift.
            val repairs = com.openminis.app.provider.ToolJsonRepair.repair(
                name, args, toolInputChunkRings[id]?.lastOrNull(), nmRequestTools, // nanoMuse: validate the schemas actually sent
            )
            if (repairs.isNotEmpty()) {
                if (tamaV2Test) AppLogger.warning("ToolPreflight", "Structured tool arguments needed repair: $name") // nanoMuse
                else AppLogger.warning(
                    "ToolPreflight",
                    "[ToolRepair] REPAIRED tool=$name id=$id strategies=[${repairs.joinToString(", ")}] " +
                        "argsKeys=[${args.keys().asSequence().toList().sorted().joinToString(",")}] " +
                        "rawTail=<<<${if (name == ai.tama.tools.ImageGenerationTool.NAME) "<omitted>" else toolInputChunkRings[id]?.lastOrNull()?.take(500) ?: ""}>>>"
                )
            }
            // [T-truncated-args-visibility #119] Non-null when THIS call's
            // arguments arrived truncated and were auto-closed. Only the
            // truncation strategy means the VALUE was cut short; coercion
            // and fuzzy-name repairs fix the shape of a complete argument.
            // Mirrors iOS truncationRepairTag.
            val truncationRepairTag: String? = repairs.firstOrNull { it.startsWith("truncation+") }

            // nanoMuse: don't infer a target file for vision or a URL for a truncated navigation.
            if (tamaV2Test && ((name == ReadImageTool.NAME && repairs.isNotEmpty()) ||
                    (name == "browser_use" && truncationRepairTag != null))) {
                val reason = "The tool arguments were incomplete or invalid. This call was not executed."
                val idx = allToolBlocks.indexOfFirst { it.id == id }
                if (idx >= 0) allToolBlocks[idx] = allToolBlocks[idx].copy(toolStatus = ToolBlockStatus.FAILED, content = reason)
                toolLoopDetector.record(name, parseToolParams(args.toString()), result = null, errorMessage = reason, toolCallId = id)
                resultParts.add(AgentContentPart.ToolResult(id = id, name = name, content = reason, isError = true))
                toolInputChunkRings.remove(id)
                continue
            }

            // Repaired image arguments must not cause a billable request for
            // a description or size the person or model did not provide intact.
            if (repairs.isNotEmpty() && name == ai.tama.tools.ImageGenerationTool.NAME) {
                nmImageGuard.consume(truncated = true)
                val reason = if (tamaV2Test) context.getString(R.string.nm_image_guard_invalid)
                    else "Image request was not sent because its arguments needed repair. Ask the user before trying again."
                val idx = allToolBlocks.indexOfFirst { it.id == id }
                if (idx >= 0) allToolBlocks[idx] = allToolBlocks[idx].copy(toolStatus = ToolBlockStatus.FAILED, content = reason)
                toolLoopDetector.record(name, parseToolParams(args.toString()), result = null, errorMessage = reason, toolCallId = id)
                resultParts.add(AgentContentPart.ToolResult(id = id, name = name, content = reason, isError = true))
                toolInputChunkRings.remove(id)
                continue
            }

            // [T-truncated-args-visibility #119] Refuse truncated WRITES.
            // Auto-closing an unterminated JSON string is indistinguishable
            // from the model ending `content` there, so a half file lands on
            // disk while UI and tool result both report success. For writes a
            // partial artifact is silent corruption of user data and is worse
            // than no write at all; read-only and shell tools keep the
            // repair-and-run behaviour. Mirrors iOS ConcurrentTools.
            if (truncationRepairTag != null && (name == "file_write" || name == "file_edit")) {
                val path = args.optString("path", "").ifBlank { args.optString("file_path", "") }
                AppLogger.warning(
                    "ToolPreflight",
                    "[ToolRepair] REFUSED truncated write tool=$name id=$id strategy=$truncationRepairTag path=$path"
                )
                val modelMessage = buildString {
                    append("Error: This call was NOT executed. Its argument stream was truncated ")
                    append("in transit (repair strategy: $truncationRepairTag), so the `content` ")
                    append("your client sent was cut short and would have written an incomplete file")
                    if (path.isNotBlank()) append(" to $path")
                    append(". Nothing was written to disk — the target file is unchanged.\n\n")
                    append("The most likely cause is the response hitting its output-token limit ")
                    append("mid-argument. Re-issue this write in smaller pieces: write the first ")
                    append("part, then append the rest with follow-up calls, rather than repeating ")
                    append("the same oversized call.")
                }
                val refusedIdx = allToolBlocks.indexOfFirst { it.id == id }
                if (refusedIdx >= 0) {
                    val elapsed = System.currentTimeMillis() - allToolBlocks[refusedIdx].startTimeMs
                    allToolBlocks[refusedIdx] = allToolBlocks[refusedIdx].copy(
                        toolStatus = ToolBlockStatus.FAILED,
                        content = "Blocked: arguments were truncated in transit",
                        durationMs = elapsed,
                    )
                    withContext(Dispatchers.Main) {
                        updateAssistantMessage(assistantId, accumulatedText, true, allToolBlocks)
                    }
                }
                toolLoopDetector.record(name, parseToolParams(args.toString()),
                    result = null, errorMessage = modelMessage, toolCallId = id)
                resultParts.add(AgentContentPart.ToolResult(
                    id = id, name = name,
                    content = modelMessage,
                    isError = true,
                ))
                toolInputChunkRings.remove(id)
                continue
            }
            val argsStr = args.toString()
            val paramsMap = parseToolParams(argsStr)
            // Flip PENDING → RUNNING right before the execute dispatch so the UI
            // (tool pill spinner) shows the exact moment execution begins.
            suspend fun markBlockRunning() {
                val preIdx = allToolBlocks.indexOfFirst { it.id == id }
                if (preIdx >= 0 && allToolBlocks[preIdx].toolStatus == ToolBlockStatus.PENDING) {
                    allToolBlocks[preIdx] = allToolBlocks[preIdx].copy(toolStatus = ToolBlockStatus.RUNNING)
                    withContext(Dispatchers.Main) {
                        updateAssistantMessage(assistantId, accumulatedText, true, allToolBlocks)
                    }
                }
            }
            if (!tamaV2Test) markBlockRunning() // nanoMuse

            // Loop-detector check BEFORE execution. CRITICAL outcomes short-circuit
            // the call: synthesize an error result so the tool_use/tool_result pair
            // stays balanced and the LLM sees the block reason.
            val precheck = toolLoopDetector.check(name, paramsMap)
            if (precheck.level == Level.CRITICAL) {
                val blockedMsg = precheck.message ?: "[LOOP BLOCKED] tool execution blocked"
                // nanoMuse: the detector's message can repeat an argument or path.
                if (!tamaV2Test) {
                    android.util.Log.w("ToolChain[VM]",
                        "[turn=$turn] tool BLOCKED by loop detector name=$name msg=$blockedMsg")
                    AppLogger.warning("ChatViewModel",
                        "tool blocked by loop detector name=$name reason=$blockedMsg")
                } else AppLogger.warning("ChatViewModel", "Tool blocked by loop detector")
                val blockIdx = allToolBlocks.indexOfFirst { it.id == id }
                if (blockIdx >= 0) {
                    val elapsed = System.currentTimeMillis() - allToolBlocks[blockIdx].startTimeMs
                    allToolBlocks[blockIdx] = allToolBlocks[blockIdx].copy(
                        toolStatus = ToolBlockStatus.FAILED,
                        content = blockedMsg,
                        durationMs = elapsed,
                    )
                }
                // Record the blocked attempt so consecutive blocks still
                // count toward the unknown-tool / circuit-breaker windows.
                toolLoopDetector.record(name, paramsMap,
                    result = null, errorMessage = blockedMsg, toolCallId = id)
                resultParts.add(AgentContentPart.ToolResult(
                    id = id, name = name,
                    content = blockedMsg,
                    isError = true,
                ))
                continue
            }

            // Preflight: reject empty / missing-required-field tool calls
            // BEFORE the UI flips to RUNNING and BEFORE executeTool() does
            // any actual work. Mirrors iOS preflightValidateToolCall in
            // AIChatViewModel.swift. Synthesizes a tool_result error so the
            // model can self-correct on the next turn without us spawning
            // shells or touching the filesystem on `{}` args.
            val preflightError = preflightValidateToolCall(name, args, nmRequestTools) // nanoMuse: the outbound schema, not a different profile
            if (preflightError != null) {
                val chunkRing: List<String> = toolInputChunkRings.remove(id) ?: emptyList()
                // nanoMuse: a rejected tool's argument chunks can contain private
                // prompts or credentials even when the tool never executed.
                if (tamaV2Test) {
                    AppLogger.warning("ToolPreflight", "Invalid tool call blocked")
                } else {
                    AppLogger.warning(
                        "ToolPreflight",
                        "BLOCKED tool=$name id=$id reason=\"$preflightError\" " +
                            "argsKeys=[${args.keys().asSequence().toList().sorted().joinToString(",")}] " +
                            "chunkCount=${chunkRing.size} " +
                            "lastChunk=<<<${if (name == ai.tama.tools.ImageGenerationTool.NAME) "<omitted>" else chunkRing.lastOrNull()?.take(500) ?: ""}>>>"
                    )
                    if (name != ai.tama.tools.ImageGenerationTool.NAME) chunkRing.forEachIndexed { i, snap ->
                        AppLogger.warning(
                            "ToolPreflight",
                            "  chunk[$i] bytes=${snap.toByteArray(Charsets.UTF_8).size} raw=<<<${snap.take(500)}>>>"
                        )
                    }
                }
                // English literal — string resource lookup intentionally
                // avoided to keep this commit independent of any in-flight
                // strings.xml refactor in other sessions. Promote to a
                // localized R.string entry in a follow-up if needed.
                val isolatedImageCall = tamaV2Test && name == ai.tama.tools.ImageGenerationTool.NAME
                if (isolatedImageCall) nmImageGuard.consume(truncated = true)
                val uiMessage = if (isolatedImageCall) context.getString(R.string.nm_image_guard_invalid)
                    else "Blocked invalid tool call"
                val modelMessage = if (isolatedImageCall) uiMessage else
                    "Error: Tool call rejected before execution. $preflightError The arguments your client sent were empty or missing required fields — re-issue the call with all required parameters filled in. Do not retry with the same empty arguments."
                val blockIdxPre = allToolBlocks.indexOfFirst { it.id == id }
                if (blockIdxPre >= 0) {
                    val elapsedPre = System.currentTimeMillis() - allToolBlocks[blockIdxPre].startTimeMs
                    allToolBlocks[blockIdxPre] = allToolBlocks[blockIdxPre].copy(
                        toolStatus = ToolBlockStatus.FAILED,
                        content = uiMessage,
                        durationMs = elapsedPre,
                    )
                }
                toolLoopDetector.record(
                    toolName = name, params = paramsMap,
                    result = null, errorMessage = modelMessage, toolCallId = id
                )
                resultParts.add(AgentContentPart.ToolResult(
                    id = id, name = name,
                    content = modelMessage,
                    isError = true,
                ))
                withContext(Dispatchers.Main) {
                    updateAssistantMessage(assistantId, accumulatedText, true, allToolBlocks)
                }
                continue
            }

            if (name == ai.tama.tools.ImageGenerationTool.NAME) {
                val decision = nmImageGuard.consume()
                if (decision != ai.tama.router.ImageTurnGuard.Decision.ALLOW) {
                    val reason = if (tamaV2Test) context.getString(
                        if (decision == ai.tama.router.ImageTurnGuard.Decision.NOT_REQUESTED)
                            R.string.nm_image_guard_ambiguous else R.string.nm_image_guard_repeat,
                    ) else if (decision == ai.tama.router.ImageTurnGuard.Decision.NOT_REQUESTED)
                        "Image generation was not requested explicitly by the person in this turn. Do not generate or retry."
                    else "An image was already attempted in this turn and may have been charged. Do not retry without a new user request."
                    val idx = allToolBlocks.indexOfFirst { it.id == id }
                    if (idx >= 0) allToolBlocks[idx] = allToolBlocks[idx].copy(toolStatus = ToolBlockStatus.FAILED, content = reason)
                    toolLoopDetector.record(name, paramsMap, result = null, errorMessage = reason, toolCallId = id)
                    resultParts.add(AgentContentPart.ToolResult(id = id, name = name, content = reason, isError = true))
                    toolInputChunkRings.remove(id)
                    continue
                }
            }
            val loggedArgs = if (name == ai.tama.tools.ImageGenerationTool.NAME) "<omitted>" else argsStr.take(200)
            // nanoMuse: tool input can contain arbitrary private data.
            if (!tamaV2Test) android.util.Log.d("ToolChain[VM]", "[turn=$turn] executeTool START name=$name args=$loggedArgs")
            // nanoMuse: rejected/unoffered/preflight-blocked calls must not create tool continuity.
            if (tamaV2Test) {
                markBlockRunning()
                requireOwned()
                markToolRunning()
            }
            onToolDispatched()
            val result = executeTool(name, argsStr, id, allToolBlocks, assistantId, accumulatedText,
                freeImageOnly, nativeVision, auxiliaryRead, visionFreeOnly, owningSession)
            requireOwned() // nanoMuse: do not publish a late receipt across sessions.
            // nanoMuse: only confirmed, intact writes advance the Pet bound to this tracker run.
            if (result.success && truncationRepairTag == null) {
                io.github.nanomuse.pet.PetEvents.tool(context, realSessionId.ifEmpty { sessionId }, id, name, petRunGeneration)
            }
            val loggedOutput = if (name == ai.tama.tools.ImageGenerationTool.NAME) "<omitted>" else result.output.take(200)
            // nanoMuse: tool output and titles can repeat private data.
            if (!tamaV2Test) android.util.Log.d("ToolChain[VM]", "[turn=$turn] executeTool END name=$name success=${result.success} title=${result.toolTitle} outputLen=${result.output.length} output=$loggedOutput")

            // Record post-execution. WARNING text is appended to the tool
            // result so the model sees it on its next turn. No block here —
            // CRITICAL only fires from check() and we already returned above.
            val errMsgForDetector = if (!result.success) result.output else null
            val postRecord = toolLoopDetector.record(
                toolName = name,
                params = paramsMap,
                result = if (result.success) result.output else null,
                errorMessage = errMsgForDetector,
                toolCallId = id,
            )
            val outputForLLM = if (postRecord.level == Level.WARNING && postRecord.message != null) {
                AppLogger.debug("ChatViewModel",
                    "appending loop-warning to tool result name=$name key=${postRecord.warningKey}")
                "${result.output}\n\n${postRecord.message}"
            } else {
                result.output
            }

            val blockIdx = allToolBlocks.indexOfFirst { it.id == id }
            if (blockIdx >= 0) {
                val elapsed = System.currentTimeMillis() - allToolBlocks[blockIdx].startTimeMs
                // Keep live-streamed content if it has more data than the truncated result.
                // T263: takeLast(80) was applied uniformly, but it was sized for
                // shell_execute (long stdout streams where the tail is what
                // matters). For tools whose first line carries metadata —
                // file_read's `[path | N bytes | M lines | showing A-B of M]`
                // banner, file_write/file_edit confirmations, memory_* /
                // browser_use structured headers — clipping the head dropped
                // the banner entirely. iOS routes file_read through a
                // dedicated branch (AIChatViewModel.swift:5229) and avoids
                // this; mirror that intent by gating the trim to shell_execute.
                val existingContent = allToolBlocks[blockIdx].content
                val resultContent = if (name == "shell_execute") {
                    result.output.lines().takeLast(80).joinToString("\n")
                } else {
                    result.output
                }
                val finalContent = if (tamaV2Test && (name == "browser_use" || name == ReadImageTool.NAME)) resultContent
                    else if (existingContent.length > resultContent.length) existingContent else resultContent // nanoMuse
                // [T-truncated-args-visibility #119] A call built from
                // truncated args must not render as a clean success — that
                // silence is the reported bug. Show it with the same weight
                // as the blocked path. Mirrors iOS ConcurrentTools.
                val finalStatus = when {
                    result.success && truncationRepairTag != null -> ToolBlockStatus.FAILED
                    result.success -> ToolBlockStatus.SUCCESS
                    result.timedOut -> ToolBlockStatus.TIMEOUT
                    else -> ToolBlockStatus.FAILED
                }
                // T-bg-overlay phase 1: tool finished — drop the
                // notification's indeterminate progress bar so the
                // user can tell streaming has paused (LLM step) vs
                // a tool is in flight.
                // [T-overlay-glyph-typed-outcome] Pass the typed
                // outcome so the bg overlay glyph reflects the real
                // SUCCESS / TIMEOUT / FAILED result instead of
                // text-sniffing the stale "Running: foo" status.
                val toolOutcome = when (finalStatus) {
                    ToolBlockStatus.SUCCESS -> com.openminis.app.service.ToolOutcome.Success
                    ToolBlockStatus.TIMEOUT -> com.openminis.app.service.ToolOutcome.Timeout
                    ToolBlockStatus.FAILED -> com.openminis.app.service.ToolOutcome.Error
                    else -> com.openminis.app.service.ToolOutcome.Unknown
                }
                SessionActivityTracker.clearToolRunning(toolOutcome)
                // nanoMuse: a tool title can include arguments or provider output.
                if (!tamaV2Test) android.util.Log.d("ToolChain[VM]", "[turn=$turn] block[$blockIdx] status→$finalStatus title=${result.toolTitle} contentLen=${finalContent.length}")
                allToolBlocks[blockIdx] = allToolBlocks[blockIdx].copy(
                    toolStatus = finalStatus,
                    content = finalContent,
                    toolTitle = result.toolTitle.ifEmpty { allToolBlocks[blockIdx].toolTitle },
                    durationMs = elapsed,
                    browserURL = if (tamaV2Test && name == "browser_use") result.pageURL
                        else result.pageURL ?: allToolBlocks[blockIdx].browserURL, // nanoMuse
                    imageFilePath = result.imageFilePath ?: allToolBlocks[blockIdx].imageFilePath,
                )
            }

            // [T-truncated-args-visibility #119] Tell the MODEL its own
            // arguments were altered. Writes never reach here (refused
            // above); this covers the tools we still run repaired, where the
            // model would otherwise assume the args it emitted were the args
            // that ran. Mirrors iOS ConcurrentTools.
            val outputForLLMWithNote = if (truncationRepairTag != null) {
                outputForLLM + "\n\n<system-reminder>The argument stream for this call was " +
                    "truncated in transit and auto-closed by the client (repair strategy: " +
                    "$truncationRepairTag) before execution. The arguments actually used may be " +
                    "incomplete — verify the result and re-issue the call with complete " +
                    "arguments if anything is missing.</system-reminder>"
            } else {
                outputForLLM
            }

            resultParts.add(AgentContentPart.ToolResult(
                id = id,
                name = name,
                content = outputForLLMWithNote,
                isError = !result.success || (tamaV2Test && truncationRepairTag != null), // nanoMuse
                imageData = result.imageData,
                imageMimeType = result.imageMimeType,
                imageLinuxPath = result.imageLinuxPath,
            ))
            // nanoMuse: observe returned, correlated calls, not preflight results or guessed arguments.
            if (truncationRepairTag == null) onToolReturned(name, args, result)
        }

        return resultParts
    }

    private suspend fun runAgentLoop(
        provider: LLMProvider,
        promptInput: PromptProfiles.Input,
        fallbackProviders: List<FallbackCandidate> = emptyList(),
        fallbackStrategy: com.openminis.app.data.model.FallbackStrategy = com.openminis.app.data.model.FallbackStrategy.default,
        explicitImageRequest: Boolean = false,
        allowQueuedInterruption: Boolean = true,
        onTerminalFailure: () -> Unit,
        onTerminalAssistantSaved: (String?, String?) -> Unit = { _, _ -> }, // nanoMuse: final row and finish reason for verified receipts.
    ): Boolean {
        // nanoMuse: Resume/regenerate can reach the loop without a new composer send.
        if (nmBlockAgnesImageAsChat(provider.model)) {
            onTerminalFailure()
            return false
        }
        // nanoMuse: local receipts, diagnostics and shortcuts are not model replies.
        // Goals, Feed and first-conversation hooks must not parse them as such.
        var handledLocally = false
        // nanoMuse: every write in this loop belongs to the Pet present when its tracker run began.
        val petRunGeneration = nmPetGenerationForJob(kotlin.coroutines.coroutineContext[Job])
        AppLogger.info(TAG_STREAM, "runAgentLoop ENTER provider=${provider.javaClass.simpleName} historySize=${agentHistory.size}")
        nmLogAgentContextShape()
        // [T-android-queued-message-interrupt-on-toolclose] `assistantId` is
        // normally a single message id for the whole agent loop (iOS-parity:
        // multiple tool/text turns folded into one bubble). It is reassigned
        // ONLY when a queued mid-loop prompt is injected as a new turn: the
        // just-finished bubble is sealed and a fresh assistantId starts so the
        // queued user message renders BETWEEN them. `allToolBlocks` and
        // `accumulatedText` are also reset at that point so the new bubble
        // starts empty and `buildTurnParts(allToolBlocks, turnStartBlockIndex,
        // toolInputMap)` continues to slice only the current turn's blocks
        // (turnStartBlockIndex is captured at iteration start to 0 after reset).
        var assistantId = "assistant_${System.currentTimeMillis()}"
        val allToolBlocks = mutableListOf<AssistantBlock>()
        // Per-tool ring of the most recent `accumulated` JSON snapshots emitted
        // by `LLMStreamChunk.ToolInputDelta`. Capped at TOOL_INPUT_CHUNK_RING_MAX
        // entries per tool id so memory stays bounded even on long streams.
        // The preflight validator below drains this on a blocked call so we
        // can reconstruct how the model assembled (or failed to assemble) the
        // args.
        val toolInputChunkRings: MutableMap<String, MutableList<String>> = mutableMapOf()
        var accumulatedText = ""
        var lastContextTokens = 0  // updated each turn from API usage

        // T94 fix 2: throttle text-delta UI updates to ~20fps (50ms).
        // Pre-T94 the LLMStreamChunk.Text branch hopped to Dispatchers.Main
        // for every chunk — Anthropic SSE on a slow turn fires 50-100 deltas
        // per second, each one triggering a full _messages.value reassignment
        // and a Compose recomposition of the whole chat list. The combined
        // Main-thread cost is what saturated the touch-event queue and
        // produced the "Waited 5001ms for MotionEvent" ANRs we saw on
        // host.example.com. We coalesce deltas in `pendingChunkText` and only
        // flip the UI on a 50ms timer; the per-stream end and per-retry
        // rollback paths flush whatever's pending so no characters are lost.
        // T256: tiered streaming throttle, mirrors iOS AIChatViewModel.swift
        // 6135-6155. The fixed 50ms window saturated the Pixel 4a UI thread
        // (95p frame 77ms / 29% janky). 6-segment ladder lets short replies
        // stay snappy (150ms ≈ 6.5 fps which is fine for <500-char snippets)
        // while long-form output (>32k chars) drops to 0.5-2s gates.
        // Newline fast-path keeps short messages flowing at human-readable
        // pace while still avoiding the per-token recompose storm.
        var lastUiUpdateMs = 0L
        var lastFlushedLen = 0
        // T307: per-delta String += chunk.text on Pixel-class heaps was O(n²)
        // — every SSE chunk allocated a fresh String the size of turnText so
        // far, then GC walked the entire char[]. DeepSeek V4 emitting long
        // multilingual + emoji turns blew past the 256 MB heap on Pixel 4a,
        // showing up as `AbstractStringBuilder.append:548` in
        // `ChatViewModel$runAgentLoop$5.emit`. Switch the three hot per-delta
        // accumulators (`pendingChunkText`, `turnText`, and the trailing
        // text-block's growing `content`) to StringBuilder so growth is
        // amortised O(n). Cross-turn `accumulatedText` is unaffected — it
        // grows per turn, not per delta.
        val pendingChunkSb = StringBuilder()
        // T256 tier 2: per-tool-kind input-delta gates. file_write/file_edit
        // pills churn JSON the user can't read anyway — 1Hz update is plenty;
        // other tools get 5Hz so command/url previews stay legible.
        var lastFileToolInputMs = 0L
        var lastOtherToolInputMs = 0L
        fun textDeltaThrottleMs(len: Int): Long = when {
            len < 500     -> 150L
            len < 2_000   -> 300L
            len < 32_000  -> 500L
            len < 64_000  -> 1_000L
            len < 128_000 -> 1_500L
            else          -> 2_000L
        }

        // Fallback state — mirrors iOS streamWithGroupFallback
        var currentProvider = provider
        val tamaV2Test = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"
        // In the isolated build, selecting a fallback is provisional until that route answers.
        val nmFallbackCommit = if (tamaV2Test) ai.tama.router.FallbackCommit() else null
        val nmOwnKeyTurn = tamaV2Test && nmOwnKeyFallbackTurn(provider)
        var nmManualFallback: FallbackCandidate? = null
        val nmLoopSession = realSessionId.ifEmpty { sessionId }
        // nanoMuse: capture the last persisted binding after prior queued selections.
        // A later, independent DB writer must make the fallback compare-and-set fail.
        val nmLoopJob = kotlin.coroutines.coroutineContext[Job]
        var nmPersistedBinding = if (tamaV2Test && realSessionId.isNotEmpty()) try {
            chatRepository.nmBindingSnapshot(nmLoopSession)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Log.w(TAG, "Model binding could not be read")
            null
        } else null
        data class ConfirmedRoute(
            val client: LLMProvider, val entryId: String, val providerId: String,
            val configuredModel: LLMModel, val activeModel: LLMModel?, val route: String,
            val accountVersion: Long, val modelName: String, val providerName: String,
            val groupId: String?, val groupName: String, val groupMember: Boolean,
        )
        fun captureConfirmedRoute(): ConfirmedRoute? {
            if (this@ChatViewModel.currentProvider !== currentProvider) return null
            val config = providerRepository.config.value
            val entry = config.modelEntries.find { it.id == _activeEntryId.value } ?: return null
            if (entry.model.id != currentProvider.model.id) return null
            val instance = config.instances.find { it.id == entry.providerInstanceId } ?: return null
            val route = nmRouteFingerprint(currentProvider) ?: return null
            val groupId = _selectedGroupId.value
            val groupMember = groupId?.let { id ->
                config.modelGroups.find { it.id == id }?.memberEntryIds?.contains(entry.id)
            } == true
            return ConfirmedRoute(currentProvider, entry.id, instance.id, entry.model,
                currentModel, route, AutoModelRuntime.accountVersion(instance.id),
                _modelName.value, _providerName.value, groupId, _selectedGroupName.value, groupMember)
        }
        var nmConfirmedRoute = if (tamaV2Test) captureConfirmedRoute() else null
        val nmOwnKeyOrigin = nmOwnClients[provider]?.providerId?.takeIf { nmOwnKeyTurn }
        var nmForceFreeRemainder = false
        fun nmRequireFree(): Boolean {
            if (nmOwnKeyOrigin?.let { providerRepository.instance(it)?.let(providerRepository::tamaFreeChatOnly) } == true) {
                nmForceFreeRemainder = true
            }
            if (nmForceFreeRemainder && nmLoopJob != null)
                ai.tama.media.CliImageScope.markFreeTurn(nmLoopSession, nmLoopJob) // nanoMuse: also covers managed shell calls.
            return nmForceFreeRemainder
        }
        nmRequireFree() // nanoMuse: relaxing the preference cannot widen an already-started turn.
        // Read-only preflight for an already selected own-key route, including after app restart.
        if (nmOwnKeyTurn) nmEnsureFreeChatEvidence(provider)
        fun nmFreeChatAllows(client: LLMProvider): Boolean {
            if (!tamaV2Test || this@ChatViewModel.currentProvider !== client) return true
            val entry = providerRepository.config.value.modelEntries.find { it.id == _activeEntryId.value }
            val instance = entry?.let { providerRepository.instance(it.providerInstanceId) }
            return instance?.let { providerRepository.tamaAllowsChatModel(it, client.model.id, nmRequireFree()) }
                ?: (nmOwnClients[client] == null && !nmRequireFree())
        }
        fun restoreConfirmedRoute() {
            val snapshot = nmConfirmedRoute
            val config = providerRepository.config.value
            val entry = snapshot?.let { saved -> config.modelEntries.find { it.id == saved.entryId } }
            val instance = snapshot?.let { saved -> config.instances.find { it.id == saved.providerId } }
            val valid = snapshot != null && entry != null && instance != null &&
                entry.providerInstanceId == instance.id && entry.model == snapshot.configuredModel &&
                !entry.isHidden && instance.isEnabled && instance.providerType.isUsable &&
                providerRepository.hasAnyCredential(instance) &&
                AutoModelRuntime.accountVersion(instance.id) == snapshot.accountVersion &&
                AutoModelStore.historyFingerprint(context, instance) == snapshot.route &&
                (snapshot.groupId == null || config.modelGroups.any {
                    it.id == snapshot.groupId &&
                        (if (snapshot.groupMember) entry.id in it.memberEntryIds else
                            AutoModelStore.enabled(context) && AutoModelStore.approved(context, AutoModelStore.identity(entry, instance)))
                })
            if (valid && snapshot != null) {
                this@ChatViewModel.currentProvider = snapshot.client
                currentModel = snapshot.activeModel
                _activeEntryId.value = snapshot.entryId
                _modelName.value = snapshot.modelName
                _providerName.value = snapshot.providerName
                _selectedGroupId.value = snapshot.groupId
                _selectedGroupName.value = snapshot.groupName
            } else {
                // A credential, route or group changed while waiting. Never resurrect its old client.
                this@ChatViewModel.currentProvider = null
                currentModel = null
                _activeEntryId.value = null
                _modelName.value = ""
                _providerName.value = ""
            }
        }
        // nanoMuse: prepare one outbound view and use it for both measurement and sending.
        // Original messages remain intact. Rebuilding the view on Continue reuses hashed files.
        var contextEstimate = ContextEstimate.Calibration()
        val usageMeter = ContextUsageMeter()
        var calibrationKey: String? = null
        // nanoMuse: a one-off provider may retry, but must not persist a synthetic route identity.
        var durableOutputKey: String? = null
        var calibratedModel: String? = null
        var preparedMessages: List<LLMMessage>? = null
        var requestBudget = ContextBudget.forModel(0, 0)
        var contextOverflowRetried = false
        val contextMaintenance = ContextMaintenance()
        val trimStore = ContextTrimStore(java.io.File(context.filesDir,
            "minis-sessions/${realSessionId.ifEmpty { sessionId }}/offloads/tools"))

        // nanoMuse: opaque reasoning and thought signatures never cross a model/instance
        // boundary. The saved history, tool calls and completed results remain untouched.
        fun nmHistoryForTurn(): List<LLMMessage> = effectiveAgentHistory().let {
            if (tamaV2Test) AttachmentVision.currentPixels(it, nmLatestUserRequest()) else it
        }
        fun nmRequestHistory(): List<LLMMessage> {
            val instanceId = providerRepository.config.value.modelEntries
                .find { it.id == _activeEntryId.value && it.model.id == currentProvider.model.id }
                ?.takeIf { this@ChatViewModel.currentProvider === currentProvider }
                ?.providerInstanceId
            val history = ai.tama.router.ModelRouteHistory.forProvider(
                nmHistoryForTurn(), instanceId, currentProvider.model.id, nmRouteFingerprint(currentProvider),
            )
            // nanoMuse: use the actual outbound route after fallback, not the model that accepted the attachment.
            return if (tamaV2Test && !currentProvider.model.hasImageInput) AttachmentVision.forTextModel(history) else history
        }

        // nanoMuse: this state belongs to the user turn, not the provider. A fallback
        // rebuilds prefix, tools, limits and estimates for its own actual request.
        var nmConfiguredProfile = _nmProfileOverride.value
        var nmRoute = nmRouteLatest(preferTextCode = nmOwnKeyTurn, configuredProfile = nmConfiguredProfile)
        if (tamaV2Test && nmLoopSession == activeSessionId) nmClearImageDiagnostic()
        var nmVisionDispatched = false
        // nanoMuse: these flags belong to the selecting/preflighting attempt, not the diagnostics screen.
        fun nmVisionEvidence(lane: DiagnosticReport.ImageLane, stage: DiagnosticReport.ImageStage, profile: Profile) =
            DiagnosticReport.ImageAttempt(
                AutoModelStore.enabled(context), ai.tama.pricing.ModelCostGuard.permits(), ai.tama.router.AutomaticCostGuard.permits(context),
                DiagnosticReport.selectedProfile(nmConfiguredProfile?.name), DiagnosticReport.LastProfile.NOT_USED, lane, stage,
                approval = DiagnosticReport.ImageApproval.NOT_APPLICABLE,
                plannedProfile = DiagnosticReport.LastProfile.valueOf(profile.name),
            )
        fun nmVisionRefusal(evidence: DiagnosticReport.ImageAttempt, outcome: DiagnosticReport.ImageOutcome, mayHaveRead: Boolean) =
            evidence.copy(outcome = outcome,
                route = if (mayHaveRead) DiagnosticReport.ImageRoute.UNAVAILABLE else DiagnosticReport.ImageRoute.NONE,
                dispatch = if (mayHaveRead) DiagnosticReport.ImageDispatch.UNAVAILABLE else DiagnosticReport.ImageDispatch.NOT_SENT)
        // nanoMuse: an automatic retry or follow-up cannot inherit consent from a later opt-in.
        var nmReplayConsent = ai.tama.pricing.ModelCostGuard.captureChatReplayConsent()
        var nmCurrentInput = promptInput
        var nmUsedTools = false
        var nmBrowserTurn = BrowserFollowThrough.Turn() // nanoMuse: per user turn, not global or per provider.
        // nanoMuse: even on Resume, a persisted read_image receipt is not a new spending opportunity.
        val nmRequest = nmLatestUserRequest()
        val nmReturnedInspection = if (tamaV2Test && nmRequest != null) {
            agentHistory.drop(agentHistory.indexOfLast { it === nmRequest } + 1).flatMap { message ->
                message.contentParts.filterIsInstance<AgentContentPart.ToolResult>().map { it.name }
            }.toSet()
        } else emptySet()
        var nmVisionReceiptSeen = ReadImageTool.NAME in nmReturnedInspection
        var nmAuxiliaryRead = nmAttachmentReads.forRequest(nmRequest?.dbMessageId, nmVisionReceiptSeen)
        var nmInspectionCalled = nmVisionReceiptSeen || "browser_use" in nmReturnedInspection
        var nmSavedImage = false
        fun nmNeedsAttachmentRead() = tamaV2Test && Need.VISION in nmRoute.needs &&
            !currentProvider.model.hasImageInput && !nmVisionReceiptSeen
        fun nmVisionFreeOnly(): Boolean {
            if (nmRequireFree()) return true
            val providerId = nmOwnClients[currentProvider]?.providerId
                ?: providerRepository.config.value.modelEntries.find {
                    it.id == (nmManualFallback?.entryId ?: _activeEntryId.value) && it.model.id == currentProvider.model.id
                }?.providerInstanceId
            return providerId?.let(providerRepository::instance)?.let(providerRepository::tamaFreeChatOnly) == true
        }
        fun nmOriginalsForRequest() = if (tamaV2Test) originalAgentTools(currentProvider.model,
            visionFreeOnly = nmVisionFreeOnly()) else originalAgentTools()
        // At most one native image call per explicit person turn. A failure can
        // still have been charged, so a model's retry must not dispatch again.
        val nmImageGuard = ai.tama.router.ImageTurnGuard(explicitImageRequest)
        var nmWarnedWithoutTools = false
        var nmAttempt: TurnRequestPlanner.Attempt? = null
        // Captured at dispatch, not looked up later after a settings change.
        var nmLastSentRoute: String? = null
        var nmSystemPrompt: String? = null
        var nmRequestTools: List<AgentToolDefinition> = emptyList()
        fun nmProviderPrefix(): String =
            if ((currentProvider as? com.openminis.app.provider.anthropic.AnthropicProvider)?.isOAuth == true)
                io.github.nanomuse.cloud.ClaudeSignIn.identifier else ""
        fun nmPlan(
            messages: List<LLMMessage>, budget: ProviderBudget,
            requestLimit: Long? = null, minimumProfile: Profile = Profile.LEAN,
        ): TurnRequestPlanner.Attempt? {
            // nanoMuse: an attachment can require read_image even if its caption has no image keywords.
            val route = when {
                !tamaV2Test -> nmRoute
                currentProvider.model.hasImageInput -> AttachmentVision.withNativeVision(nmRoute)
                nmNeedsAttachmentRead() -> AttachmentVision.withReadTool(nmRoute, nmConfiguredProfile)
                else -> nmRoute
            }
            return TurnRequestPlanner.prepare(nmCurrentInput, nmOriginalsForRequest(), route, budget,
                nmProviderPrefix(), requestLimit, minimumProfile) { prompt, tools ->
                val raw = ContextEstimate.request(messages, prompt, tools, imageTokens = BPETokenizer::countImageTokens)
                // Calibration can raise the estimate; never use a downward calibration as quota evidence.
                maxOf(raw, contextEstimate.estimate(raw))
            }
        }
        fun nmInstall(attempt: TurnRequestPlanner.Attempt) {
            nmAttempt = attempt
            nmRoute = attempt.route
            nmSystemPrompt = attempt.system
            nmRequestTools = attempt.tools
            _nmActiveProfile.value = attempt.route.profile
        }

        // A deliberately supplied one-turn provider remains a manual choice. Automatic
        // routing is opt-in and never sends to a model without per-route cost consent.
        val nmAutoTurn = if (AutoModelStore.enabled(context) && this@ChatViewModel.currentProvider === provider)
            AutoModelTurn(AutoModelRuntime.health, modelScopedRateLimits = tamaV2Test) else null
        if (nmAutoTurn != null && nmPreferredAutoEntryId == null) nmPreferredAutoEntryId = _activeEntryId.value
        var nmAutoCandidate: ModelRouter.Candidate? = null
        var nmAutoIdentity: AutoModelStore.Identity? = null
        var nmAutoClientAccountVersion: Long? = null
        var nmAutoNewUserTurn = true
        val nmAutoLocalBlocks = mutableMapOf<String, String>()
        val nmAutoRecheckedAccounts = mutableSetOf<String>()
        val nmFailedFreeRoutes = mutableSetOf<Pair<String, String>>()
        class AutoDispatchBlocked(val entryId: String, val explanation: String) : Exception(explanation)

        data class AutoChoice(
            val candidate: ModelRouter.Candidate,
            val entry: ModelEntry,
            val instance: ProviderInstance,
            val identity: AutoModelStore.Identity,
            val model: LLMModel,
            val accountVersion: Long,
            val groupId: String?,
            val groupMembers: List<String>?,
            val needsPixels: Boolean,
            val switchReason: String? = null,
            val price: DocumentedFreeChat.Status? = null,
            val pixelCostBlock: DiagnosticReport.EligibilityGate? = null,
            val visionSelection: DiagnosticReport.ImageAttempt? = null,
        )
        var nmAutoActiveChoice: AutoChoice? = null
        fun nmAutoNeeds(messages: List<LLMMessage>): Set<Need> = buildSet {
            // Image generation is a separate endpoint, not a property required of
            // the chat model. The media path must authorize its own image model.
            addAll(nmRoute.needs - Need.IMAGE_GENERATION)
            if (messages.any(AttachmentVision::hasPixels)) add(Need.VISION)
        }
        // nanoMuse: the same pixel predicate is used for selection and live revalidation.
        fun nmAutoPixelCostBlock(instance: ProviderInstance, automatic: Boolean): DiagnosticReport.EligibilityGate? {
            val general = ai.tama.pricing.ModelCostGuard.permits()
            val freeOnly = nmRequireFree() || providerRepository.tamaFreeChatOnly(instance)
            if (AttachmentVision.automaticPixelsAllowed(general, automatic, freeOnly)) return null
            return when {
                !general -> DiagnosticReport.EligibilityGate.GENERAL_COST_PERMISSION
                !automatic -> DiagnosticReport.EligibilityGate.AUTOMATIC_COST_PERMISSION
                else -> DiagnosticReport.EligibilityGate.FREE_ONLY_PIXELS
            }
        }
        // nanoMuse: only the main chat transport can spend this scoped proof.
        // All other automatic call sites retain the separate cost guard.
        fun nmAutoChatCostAllowed(entry: ModelEntry?, instance: ProviderInstance?, needsPixels: Boolean): Boolean {
            val automatic = ai.tama.router.AutomaticCostGuard.permits(context)
            if (tamaV2Test && needsPixels) return instance != null && nmAutoPixelCostBlock(instance, automatic) == null
            if (!tamaV2Test || instance == null || entry == null || providerRepository.tamaOwnApiKey(instance) == null) return automatic
            return providerRepository.tamaDocumentedChatAllowed(instance, entry.model.id) ||
                (automatic && ai.tama.pricing.ModelCostGuard.permits() && !nmRequireFree() &&
                    !providerRepository.tamaFreeChatOnly(instance))
        }

        fun nmAutoCapabilities(entry: ModelEntry, instance: ProviderInstance): Set<Need> {
            val vendor = io.github.nanomuse.cloud.ProviderCatalogue.match(
                io.github.nanomuse.cloud.ProviderCatalogue.load(context), instance,
            )
            val identity = AutoModelStore.identity(entry, instance)
            // nanoMuse: fresh, exact own-key metadata can describe modalities and tools
            // regardless of price. It never approves a route or bypasses a cost guard.
            val discovered = if (tamaV2Test &&
                io.github.nanomuse.cloud.NanoMuseCloud.instance(context)?.id != instance.id)
                providerRepository.tamaModelMetadata(entry, instance)?.chatCapabilities.orEmpty() else emptySet()
            val caps = AutoModelStore.capabilities(context, identity,
                vendor?.models?.get(entry.model.id)?.capabilities.orEmpty() + discovered).toMutableSet()
            val auth = vendor?.let { io.github.nanomuse.cloud.ProviderCatalogue.authOf(instance, it) }
            val authCaps = auth?.let { vendor?.authCapabilities?.get(it) }
            if (authCaps != null) {
                if ("chat" !in authCaps) caps.remove(Need.CHAT)
                if ("vision" !in authCaps) caps.remove(Need.VISION)
                if ("image" !in authCaps) caps.remove(Need.IMAGE_GENERATION)
            }
            return caps
        }
        fun nmAutoModel(entry: ModelEntry, caps: Set<Need>): LLMModel {
            val model = entry.model
            // The serializers consult model modalities, so confirmed vision must be
            // reflected there rather than guessed from the model name.
            val inputs = model.inputModalities.orEmpty().filterNot { it.normalizeModalityName() == "image" }
            return model.copy(inputModalities = (inputs + if (Need.VISION in caps) listOf("image") else emptyList())
                .ifEmpty { listOf("text") })
        }
        fun nmAutoCandidates(needsPixels: Boolean): List<AutoChoice> {
            val config = providerRepository.config.value
            val catalogue = io.github.nanomuse.cloud.ProviderCatalogue.load(context)
            // nanoMuse: in the parallel build, try the chosen group in its given order
            // before considering approved entries belonging to other providers.
            val selectedGroupId = _selectedGroupId.value
            val selectedMembers = if (tamaV2Test) selectedGroupId?.let { id ->
                config.modelGroups.find { it.id == id }?.memberEntryIds?.toList()
            } else null
            val groupMembers = selectedMembers?.distinct().orEmpty()
            // nanoMuse: prefer a freshly advertised free entry only within the
            // currently selected own-key OpenRouter account. A selected group,
            // sticky choice, Cloud route and all cost checks retain their rules.
            val activeEntry = config.modelEntries.find { it.id == _activeEntryId.value }
            val activeInstance = config.instances.find { it.id == activeEntry?.providerInstanceId }
            val freeRankInstance = activeInstance?.takeIf {
                tamaV2Test && it.providerType == ProviderType.openRouter && it.credentialType == ProviderCredential.apiKey &&
                    it.id != io.github.nanomuse.cloud.NanoMuseCloud.instance(context)?.id
            }
            val freeRankIds = freeRankInstance?.let { providerRepository.tamaEligibleFreeModelIds(it.id) }.orEmpty()
            val requiresFree = nmRequireFree()
            val allowedFreeByAccount = if (!tamaV2Test) emptyMap() else config.instances.associate { instance ->
                instance.id to when {
                    !requiresFree && !providerRepository.tamaFreeChatOnly(instance) -> null
                    providerRepository.tamaOwnApiKey(instance) == null -> emptySet()
                    else -> providerRepository.tamaEligibleFreeModelIds(instance.id).orEmpty()
                }
            }
            return config.modelEntries.toList().mapNotNull { entry ->
                if (ai.tama.media.AgnesImages.imageOnlyInTest(entry.model.id)) return@mapNotNull null
                val instance = config.instances.find { it.id == entry.providerInstanceId } ?: return@mapNotNull null
                val identity = AutoModelStore.identity(entry, instance)
                val caps = nmAutoCapabilities(entry, instance)
                if (tamaV2Test && needsPixels && !entry.model.isTextOutput) return@mapNotNull null
                val model = nmAutoModel(entry, caps)
                val recipientAllowed = !nmOwnKeyTurn || nmOwnKeyRecipientAllowed(instance)
                val onlyFree = allowedFreeByAccount[instance.id]
                val paymentRefused = providerRepository.tamaPaymentRefused(instance.id, entry.model.id)
                val freeListed = onlyFree == null || entry.model.id in onlyFree
                val supported = instance.providerType !in setOf(ProviderType.antigravity, ProviderType.unsupported)
                // nanoMuse: no price, account filter or destination failure is proof that a key is missing.
                val accessBlock = if (!tamaV2Test) null else when {
                    !recipientAllowed -> ModelRouter.AccessBlock.DESTINATION
                    paymentRefused -> ModelRouter.AccessBlock.PAYMENT
                    !freeListed -> ModelRouter.AccessBlock.FREE_ONLY
                    !supported -> ModelRouter.AccessBlock.TRANSPORT
                    else -> null
                }
                if (!tamaV2Test) {
                    // Leave the normal variant's existing routing and explanations alone.
                    if (!recipientAllowed) nmAutoLocalBlocks[entry.id] = context.getString(R.string.nm_key_destination_blocked)
                    else if (paymentRefused || !freeListed) nmAutoLocalBlocks[entry.id] = context.getString(
                        ai.tama.pricing.freeStatusAction(providerRepository.tamaFreeChatStatus(instance, entry.model.id)),
                    )
                }
                val credentialed = (tamaV2Test || (recipientAllowed && !paymentRefused && freeListed && supported)) &&
                    providerRepository.hasAnyCredential(instance)
                val price = if (tamaV2Test && (needsPixels || accessBlock == ModelRouter.AccessBlock.FREE_ONLY))
                    providerRepository.tamaFreeChatStatus(instance, entry.model.id) else null
                val pixelCostBlock = if (tamaV2Test && needsPixels)
                    nmAutoPixelCostBlock(instance, ai.tama.router.AutomaticCostGuard.permits(context)) else null
                val budget = nmBudgetForEntry(entry.id, entry.model.id)
                val vendor = io.github.nanomuse.cloud.ProviderCatalogue.match(catalogue, instance)
                val knownWindow = entry.model.contextWindow ?: vendor?.models?.get(entry.model.id)?.limits?.context
                val groupWindow = _selectedGroupId.value?.let { id ->
                    config.modelGroups.find { it.id == id }
                        ?.takeIf { !tamaV2Test || entry.id in it.memberEntryIds }
                        ?.contextLimitTokens?.takeIf { it > 0 }
                }
                val preference = if (groupMembers.isNotEmpty()) {
                    groupMembers.indexOf(entry.id).takeIf { it >= 0 } ?: groupMembers.size
                } else null
                val candidate = ModelRouter.Candidate(
                    entryId = entry.id, providerId = instance.id, capabilities = caps,
                    profile = nmRoute.requestedProfile, inputTokens = null, outputTokens = null,
                    contextLimit = listOfNotNull(knownWindow, groupWindow).minOrNull(),
                    tokensPerMinute = budget.tokensPerMinute, enabled = instance.isEnabled,
                    visible = !entry.isHidden, credentialed = credentialed,
                    automaticApproved = AutoModelStore.approved(context, identity),
                    automaticCostAllowed = if (tamaV2Test && needsPixels) pixelCostBlock == null
                        else nmAutoChatCostAllowed(entry, instance, needsPixels),
                    accessBlock = accessBlock,
                    // Catalogue ranking is not proof of a zero-cost request or spending permission.
                    verifiedFree = instance.id == freeRankInstance?.id && entry.model.id in freeRankIds,
                    preference = preference,
                    codePreference = if (tamaV2Test && nmOwnKeyTurn && nmRoute.codeRequested)
                        ai.tama.router.CodeModelPreference.rank(
                            ai.tama.providers.ProviderEndpoints.factoryBase(instance.providerType, instance.customBaseURL, instance.appendV1Suffix),
                            entry.model.id,
                        ) else 0,
                )
                AutoChoice(candidate, entry, instance, identity, model, AutoModelRuntime.accountVersion(instance.id),
                    if (tamaV2Test) selectedGroupId else null, selectedMembers, needsPixels,
                    price = price, pixelCostBlock = pixelCostBlock)
            }
        }

        // nanoMuse: a refresh or request preparation can suspend while settings change.
        // Re-read the live configuration before touching consent or installing a client.
        fun nmAutoChoiceStillEligible(choice: AutoChoice): Boolean {
            if (!AutoModelStore.enabled(context) || _selectedGroupId.value != choice.groupId) return false
            val live = providerRepository.config.value
            if (choice.groupId != null) {
                val group = live.modelGroups.find { it.id == choice.groupId } ?: return false
                if (group.memberEntryIds.toList() != choice.groupMembers) return false
            }
            val entry = live.modelEntries.find { it.id == choice.entry.id } ?: return false
            val instance = live.instances.find { it.id == entry.providerInstanceId } ?: return false
            if (!nmAutoChatCostAllowed(entry, instance, choice.needsPixels) || entry.model != choice.entry.model || entry.isHidden || !instance.isEnabled ||
                !instance.providerType.isUsable || instance.providerType == ProviderType.antigravity ||
                !providerRepository.hasAnyCredential(instance) || AutoModelStore.identity(entry, instance) != choice.identity ||
                AutoModelRuntime.accountVersion(instance.id) != choice.accountVersion) return false
            if (!AutoModelStore.approved(context, choice.identity) ||
                !providerRepository.tamaAllowsChatModel(instance, entry.model.id, nmRequireFree()) ||
                (nmOwnKeyTurn && !nmOwnKeyRecipientAllowed(instance))) return false
            val capabilities = nmAutoCapabilities(entry, instance)
            return capabilities == choice.candidate.capabilities && nmAutoModel(entry, capabilities) == choice.model
        }

        // Fit against the very same account snapshot the selector uses. A partial minute
        // lowers the profile (or output) on the sticky model before considering another.
        fun nmAutoFit(choice: AutoChoice, messages: List<LLMMessage>, snapshot: ModelHealth.Snapshot): ModelRouter.Candidate {
            val candidate = choice.candidate
            val needs = nmAutoNeeds(messages)
            if (!candidate.enabled || !candidate.visible || !candidate.credentialed || candidate.accessBlock != null ||
                !candidate.automaticApproved || !candidate.automaticCostAllowed || !candidate.capabilities.containsAll(needs) ||
                snapshot.cooldown != null) return candidate
            val entry = choice.entry
            val instance = choice.instance
            val budget = nmBudgetForEntry(entry.id, entry.model.id)
            // Another model starts with the requested profile. On the same model retain
            // a prior 413 downgrade instead of resending the rejected larger request.
            val intended = if (nmAutoCandidate?.entryId == entry.id) nmRoute
                else nmRoute.copy(profile = nmRoute.requestedProfile, budgetLimited = false)
            val minimum = if (Need.TOOLS in needs) Profile.BASIC else Profile.LEAN
            if (intended.profile < minimum) return candidate.copy(fitFailure = ModelRouter.Reason.PROFILE_TOO_SMALL)
            val history = ai.tama.router.ModelRouteHistory.forProvider(
                messages, instance.id, entry.model.id, AutoModelStore.historyFingerprint(context, instance),
            )
            val prefix = if (instance.providerType == ProviderType.anthropic &&
                instance.credentialType == ProviderCredential.oauth) io.github.nanomuse.cloud.ClaudeSignIn.identifier else ""
            val calibrationRoute = "${instance.id}|${instance.providerType}|${instance.customBaseURL.orEmpty()}|" +
                "${instance.appendV1Suffix}|${instance.useResponsesAPI}"
            val calibration = nmCalibrationStore.load(calibrationRoute, entry.model.id)
            val tools = originalAgentTools(choice.model)
            fun plan(limit: Long?): TurnRequestPlanner.Attempt? = TurnRequestPlanner.prepare(
                nmCurrentInput, tools, intended, budget, prefix, limit, minimum,
            ) { system, definitions ->
                val raw = ContextEstimate.request(history, system, definitions, imageTokens = BPETokenizer::countImageTokens)
                maxOf(raw, calibration.estimate(raw))
            }
            val available = TurnRequestPlanner.requestLimit(budget, snapshot.usedThisMinute, candidate.contextLimit)
            val attempt = plan(available)
            if (attempt == null) {
                val failure = when {
                    plan(null) == null -> ModelRouter.Reason.UNKNOWN_REQUEST_SIZE
                    candidate.contextLimit != null && plan(candidate.contextLimit.toLong()) == null -> ModelRouter.Reason.CONTEXT_LIMIT
                    else -> ModelRouter.Reason.MINUTE_LIMIT
                }
                return candidate.copy(profile = intended.profile, fitFailure = failure)
            }
            val defaultOutput = if (instance.providerType == ProviderType.anthropic) 64_000 else 16_384
            val ceiling = minOf(GLOBAL_MAX_TOKENS_CEILING, choice.model.maxOutputTokens ?: defaultOutput)
            val output = TurnRequestPlanner.outputLimit(ceiling, budget, attempt.inputEstimate, available)
            return candidate.copy(profile = attempt.route.profile, inputTokens = attempt.inputEstimate,
                outputTokens = output, fitFailure = null, tokensPerMinute = budget.tokensPerMinute)
        }
        fun nmAutoReason(reason: ModelRouter.Reason): String = context.getString(when (reason) {
            ModelRouter.Reason.DISABLED -> R.string.nm_auto_reason_disabled
            ModelRouter.Reason.HIDDEN -> R.string.nm_auto_reason_hidden
            ModelRouter.Reason.NO_CREDENTIAL -> R.string.nm_auto_reason_credential
            ModelRouter.Reason.DESTINATION_BLOCKED -> R.string.nm_key_destination_blocked
            ModelRouter.Reason.UNSUPPORTED_TRANSPORT -> R.string.nm_auto_reason_transport
            ModelRouter.Reason.PAYMENT_REQUIRED -> R.string.nm_free_paid_action
            ModelRouter.Reason.FREE_ONLY_BLOCKED -> R.string.nm_free_chat_choose
            ModelRouter.Reason.NOT_APPROVED -> R.string.nm_auto_reason_consent
            ModelRouter.Reason.UNVERIFIED_COST -> R.string.nm_auto_reason_unverified_cost
            ModelRouter.Reason.MISSING_CAPABILITY -> R.string.nm_auto_reason_capability
            ModelRouter.Reason.PROFILE_TOO_SMALL -> R.string.nm_auto_reason_profile
            ModelRouter.Reason.UNKNOWN_REQUEST_SIZE -> R.string.nm_auto_reason_size
            ModelRouter.Reason.CONTEXT_LIMIT -> R.string.nm_auto_reason_context
            ModelRouter.Reason.MINUTE_LIMIT -> R.string.nm_auto_reason_minute
            ModelRouter.Reason.COOLDOWN -> R.string.nm_auto_reason_cooldown
            ModelRouter.Reason.EXCLUDED -> R.string.nm_auto_reason_excluded
            ModelRouter.Reason.DUPLICATE_ID -> R.string.nm_auto_reason_duplicate
        })
        fun nmAutoFailureReason(reason: ModelHealth.Failure): String = context.getString(when (reason) {
            ModelHealth.Failure.RATE_LIMIT -> R.string.nm_auto_failure_rate
            ModelHealth.Failure.QUOTA -> R.string.nm_auto_failure_quota
            ModelHealth.Failure.NO_CREDIT -> R.string.nm_auto_failure_credit
            ModelHealth.Failure.KEY_SPEND_LIMIT -> R.string.nm_reach_key_zero_title
            ModelHealth.Failure.AUTH -> R.string.nm_auto_failure_auth
            ModelHealth.Failure.FORBIDDEN -> R.string.nm_auto_failure_forbidden
            ModelHealth.Failure.SERVER -> R.string.nm_auto_failure_server
            ModelHealth.Failure.NETWORK -> R.string.nm_auto_failure_network
            ModelHealth.Failure.REQUEST_TOO_LARGE -> R.string.nm_auto_failure_size
            ModelHealth.Failure.MODEL_UNAVAILABLE -> R.string.nm_auto_reason_capability
            ModelHealth.Failure.SPEND_LIMIT -> R.string.nm_auto_failure_quota
        })
        fun nmAutoWait(until: Long?): String = if (until == null) context.getString(R.string.nm_auto_wait_unknown) else {
            val remaining = (until - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0L)
            context.getString(R.string.nm_auto_wait_seconds, ((remaining + 999L) / 1000L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        }
        // nanoMuse: decorate only the reason returned by the selector. An earlier local block
        // explains EXCLUDED, not a different row's missing capability, key or consent.
        fun nmAutoGate(choice: AutoChoice?, reason: ModelRouter.Reason): DiagnosticReport.EligibilityGate =
            if (reason == ModelRouter.Reason.UNVERIFIED_COST && choice?.pixelCostBlock != null) choice.pixelCostBlock
            else DiagnosticReport.EligibilityGate.valueOf(reason.name)
        fun nmAutoExplanation(choice: AutoChoice?, reason: ModelRouter.Reason): String = when (nmAutoGate(choice, reason)) {
            DiagnosticReport.EligibilityGate.FREE_ONLY_BLOCKED ->
                context.getString(ai.tama.pricing.freeStatusAction(choice?.price))
            DiagnosticReport.EligibilityGate.GENERAL_COST_PERMISSION -> context.getString(R.string.nm_model_cost_blocked)
            DiagnosticReport.EligibilityGate.FREE_ONLY_PIXELS -> context.getString(R.string.nm_vision_free_only)
            DiagnosticReport.EligibilityGate.EXCLUDED -> choice?.entry?.id?.let { nmAutoLocalBlocks[it] } ?: nmAutoReason(reason)
            else -> nmAutoReason(reason)
        }
        fun nmVisionEligibility(
            choices: List<AutoChoice>, needs: Set<Need>, rejected: List<ModelRouter.Rejection>, selectedEntryId: String? = null,
        ): LocalEligibility {
            val refusals = rejected.associateBy { it.entryId }
            val selectedIndex = selectedEntryId?.let { id -> choices.indexOfFirst { it.entry.id == id }.takeIf { it >= 0 } }
            fun requirements(values: Set<Need>) = values.mapTo(linkedSetOf()) { DiagnosticReport.Requirement.valueOf(it.name) }
            return LocalEligibility.capture(requirements(needs), choices.size, selectedIndex,
                label = { choices[it].let { choice -> "${choice.model.id} (${choice.instance.label})" } }) { index ->
                val choice = choices[index]
                val price = when (choice.price) {
                    DocumentedFreeChat.Status.FREE -> DiagnosticReport.PriceEvidence.DOCUMENTED_CHAT
                    DocumentedFreeChat.Status.PAID -> DiagnosticReport.PriceEvidence.LIST_PRICE
                    DocumentedFreeChat.Status.FREE_PLAN_UNCONFIRMED -> DiagnosticReport.PriceEvidence.KEY_PLAN_UNCONFIRMED
                    DocumentedFreeChat.Status.PAYMENT_REQUIRED -> DiagnosticReport.PriceEvidence.PAYMENT_REQUIRED
                    else -> DiagnosticReport.PriceEvidence.UNKNOWN
                }
                val gate = refusals[choice.entry.id]?.reason?.let { nmAutoGate(choice, it) }
                    ?: if (index == selectedIndex) DiagnosticReport.EligibilityGate.SELECTED else DiagnosticReport.EligibilityGate.NOT_SELECTED
                DiagnosticReport.EligibilityRow(index + 1, requirements(needs - choice.candidate.capabilities),
                    choice.candidate.automaticApproved, price, gate)
            }
        }
        fun nmAutoNoCandidate(choices: List<AutoChoice>, none: ModelRouter.Choice.None): Exception {
            val candidates = choices.associateBy { it.entry.id }
            val byEntry = nmAutoTurn?.failureRecords().orEmpty().associateBy { it.entryId }
            val details = none.rejected.map { rejected ->
                val failed = byEntry[rejected.entryId]
                val choice = candidates[rejected.entryId]
                val reason = if (failed != null && (!tamaV2Test ||
                        rejected.reason in setOf(ModelRouter.Reason.EXCLUDED, ModelRouter.Reason.COOLDOWN)))
                        "${nmAutoFailureReason(failed.reason)} · ${nmAutoWait(failed.cooldown.untilMillis)}"
                    else if (!tamaV2Test && rejected.entryId in nmAutoLocalBlocks) nmAutoLocalBlocks.getValue(rejected.entryId)
                    else if (rejected.reason == ModelRouter.Reason.COOLDOWN)
                        "${nmAutoReason(rejected.reason)} · ${nmAutoWait(rejected.untilMillis)}"
                    else nmAutoExplanation(choice, rejected.reason)
                if (tamaV2Test && nmOwnKeyTurn) "• $reason" else "• ${choice?.entry?.model?.displayName ?: rejected.entryId}: $reason"
            }
            if (tamaV2Test && nmOwnKeyTurn) return LocalAutoNoCandidate(
                (listOf(context.getString(R.string.nm_auto_none)) + details.distinct() +
                    context.getString(R.string.nm_auto_no_routes)).joinToString("\n"),
            )
            return LLMError.ProviderError((listOf(context.getString(R.string.nm_auto_none)) + details).joinToString("\n"))
        }
        class NoLargerContext : Exception()
        suspend fun nmAutoSelect(stickyEntryId: String?, largerThanWindow: Int? = null): AutoChoice {
            val turnState = checkNotNull(nmAutoTurn)
            while (true) {
                if (!AutoModelStore.enabled(context)) throw LLMError.ProviderError(context.getString(R.string.nm_auto_disabled_during_turn))
                val messages = applyRequestImageBudget(nmHistoryForTurn(), preview = true)
                // nanoMuse: unknown or equal windows are not evidence of a larger model.
                val needs = nmAutoNeeds(messages)
                val needsPixels = Need.VISION in needs
                val vision = if (tamaV2Test && needsPixels) nmVisionEvidence(
                    DiagnosticReport.ImageLane.AUTOMATIC_VISION, DiagnosticReport.ImageStage.AUTO_SELECTION, nmRoute.profile,
                ) else null
                val choices = nmAutoCandidates(needsPixels).filter {
                    largerThanWindow == null || ai.tama.router.LargerContext.eligible(largerThanWindow, it.candidate.contextLimit)
                }
                for (choice in choices) {
                    if ((choice.instance.id to choice.model.id) in nmFailedFreeRoutes) turnState.exclude(choice.entry.id)
                }
                when (val selection = turnState.pick(choices.map { it.candidate }, needs, stickyEntryId) { candidate, snapshot ->
                    nmAutoFit(choices.first { it.candidate === candidate }, messages, snapshot)
                }) {
                    is ModelRouter.Choice.None -> {
                        if (largerThanWindow != null) throw NoLargerContext()
                        // nanoMuse: other approved accounts may lack ephemeral proof after reopen.
                        // Recover only if no approved route is ready. No imports or chat calls here.
                        val recheck = if (tamaV2Test && !needsPixels) {
                            // The candidate owns its proof, not the initial chat client. After
                            // restart the bound/default model can be Cloud, OAuth or keyless.
                            val recoverable = ai.tama.router.AutoChatEvidenceRecovery.candidates(
                                selection, choices.map { it.candidate }, needs,
                            )
                            choices.firstOrNull {
                                it.entry.id in recoverable && providerRepository.tamaOwnApiKey(it.instance) != null &&
                                    nmOwnKeyRecipientAllowed(it.instance) && providerRepository.tamaNeedsFreeChatEvidence(it.instance, it.model.id) &&
                                    nmAutoRecheckedAccounts.add(it.instance.id)
                            }
                        } else null
                        if (recheck != null) {
                            providerRepository.tamaEnsureFreeChatEvidence(recheck.instance.id, recheck.model.id,
                                recheck.accountVersion, AutoModelStore.historyFingerprint(context, recheck.instance))
                            continue
                        }
                        // nanoMuse: registered native vision is selected by ModelRouter, not by a Vision Group.
                        // Report the failed filters instead of suggesting that the user switch to Manual.
                        if (vision != null) {
                            val visionChoices = choices.filter { Need.VISION in it.candidate.capabilities && Need.CHAT in it.candidate.capabilities }
                            val ids = visionChoices.mapTo(hashSetOf()) { it.entry.id }
                            val rejected = selection.rejected.filter { it.entryId in ids }
                            val reasons = rejected.map { it.reason }.toSet()
                            val byId = visionChoices.associateBy { it.entry.id }
                            val gates = rejected.map { nmAutoGate(byId[it.entryId], it.reason) }.toSet()
                            val outcome = when {
                                visionChoices.isEmpty() -> DiagnosticReport.ImageOutcome.VISION_NO_CONFIRMED_CAPABILITY
                                reasons == setOf(ModelRouter.Reason.NOT_APPROVED) -> DiagnosticReport.ImageOutcome.VISION_APPROVAL_MISSING
                                reasons == setOf(ModelRouter.Reason.NO_CREDENTIAL) -> DiagnosticReport.ImageOutcome.VISION_NO_CREDENTIAL
                                gates == setOf(DiagnosticReport.EligibilityGate.GENERAL_COST_PERMISSION) -> DiagnosticReport.ImageOutcome.MODEL_COST_BLOCKED
                                gates == setOf(DiagnosticReport.EligibilityGate.AUTOMATIC_COST_PERMISSION) -> DiagnosticReport.ImageOutcome.AUTOMATIC_COST_BLOCKED
                                gates == setOf(DiagnosticReport.EligibilityGate.FREE_ONLY_BLOCKED) ||
                                    gates == setOf(DiagnosticReport.EligibilityGate.FREE_ONLY_PIXELS) -> DiagnosticReport.ImageOutcome.FREE_ONLY_BLOCKED
                                reasons.isNotEmpty() && reasons.all {
                                    it in setOf(ModelRouter.Reason.PROFILE_TOO_SMALL, ModelRouter.Reason.CONTEXT_LIMIT,
                                        ModelRouter.Reason.MINUTE_LIMIT, ModelRouter.Reason.UNKNOWN_REQUEST_SIZE)
                                } -> DiagnosticReport.ImageOutcome.VISION_PROFILE_OR_BUDGET
                                else -> DiagnosticReport.ImageOutcome.VISION_NO_ELIGIBLE_ROUTE
                            }
                            val audit = nmVisionEligibility(choices, needs, selection.rejected)
                            // nanoMuse: the chat explains the operation and the deciding gate;
                            // individual candidates belong only to /diagnostico.
                            val mayHaveRead = nmVisionDispatched || nmAuxiliaryRead.consumed
                            val route = context.getString(R.string.nm_image_route_line,
                                context.getString(if (mayHaveRead) R.string.nm_image_unknown_route else R.string.nm_image_no_route))
                            val reason = when (outcome) {
                                DiagnosticReport.ImageOutcome.VISION_NO_CONFIRMED_CAPABILITY -> context.getString(R.string.nm_vision_attachment_route)
                                DiagnosticReport.ImageOutcome.MODEL_COST_BLOCKED -> context.getString(R.string.nm_model_cost_blocked)
                                DiagnosticReport.ImageOutcome.AUTOMATIC_COST_BLOCKED -> context.getString(R.string.nm_auto_reason_unverified_cost)
                                DiagnosticReport.ImageOutcome.FREE_ONLY_BLOCKED -> context.getString(R.string.nm_vision_free_only)
                                else -> rejected.map { nmAutoExplanation(byId[it.entryId], it.reason) }.distinct().take(3).joinToString(" · ")
                            }
                            val next = if (mayHaveRead) context.getString(R.string.nm_image_request_failed)
                                else context.getString(R.string.nm_auto_none)
                            throw LocalAttachmentVision(
                                context.getString(R.string.nm_auto_cap_vision) + " · $route $reason $next\n\n" +
                                    "[${context.getString(R.string.nm_models_title)}](minis://settings/models)",
                                nmVisionRefusal(vision.copy(eligibility = audit.report), outcome, mayHaveRead),
                                audit,
                            )
                        }
                        throw nmAutoNoCandidate(choices, selection)
                    }
                    is ModelRouter.Choice.Selected -> {
                        val selected = choices.first { it.entry.id == selection.candidate.entryId }
                        val why = when (val cause = ai.tama.router.AutoSwitchReason.forSwitch(
                            _activeEntryId.value, selection.candidate.entryId, turnState.failureRecords(),
                            nmAutoLocalBlocks, selection.rejected,
                        )) {
                            is ai.tama.router.AutoSwitchReason.Cause.Failure -> nmAutoFailureReason(cause.reason)
                            is ai.tama.router.AutoSwitchReason.Cause.Local -> cause.explanation
                            is ai.tama.router.AutoSwitchReason.Cause.Rejected ->
                                nmAutoExplanation(choices.firstOrNull { it.entry.id == _activeEntryId.value }, cause.reason)
                            null -> if (tamaV2Test && nmOwnKeyTurn && nmRoute.codeRequested &&
                                selection.candidate.preference == null && selection.candidate.codePreference > 0 &&
                                choices.any { it.entry.id == _activeEntryId.value &&
                                    it.entry.id != selection.candidate.entryId &&
                                    it.candidate.verifiedFree == selection.candidate.verifiedFree &&
                                    it.candidate.codePreference < selection.candidate.codePreference })
                                context.getString(R.string.nm_auto_reason_code) else null
                        }
                        val checkedVision = vision?.let {
                            val audit = nmVisionEligibility(choices, needs, selection.rejected, selection.candidate.entryId)
                            it.copy(eligibility = audit.report,
                                dispatch = if (nmVisionDispatched || nmAuxiliaryRead.consumed) DiagnosticReport.ImageDispatch.UNAVAILABLE
                                    else DiagnosticReport.ImageDispatch.NOT_SENT,
                            ).also { evidence ->
                                if (nmLoopSession == activeSessionId) {
                                    _nmImageEligibility.value = audit
                                    _nmImageDiagnostic.value = evidence
                                }
                            }
                        }
                        // The actual reservation below checks the live ledger again atomically.
                        return selected.copy(candidate = selection.candidate, switchReason = why, visionSelection = checkedVision)
                    }
                }
            }
        }
        suspend fun nmAutoActivate(choice: AutoChoice, largerWindow: Boolean = false) {
            // nanoMuse: a candidate is a snapshot, not permission to use stale settings.
            if (tamaV2Test && !nmAutoChoiceStillEligible(choice)) {
                throw LLMError.ProviderError(context.getString(R.string.nm_auto_disabled_during_turn))
            }
            val config = providerRepository.config.value
            val entry = config.modelEntries.find { it.id == choice.entry.id && it.model.id == choice.entry.model.id }
            val instance = entry?.let { found -> config.instances.find { it.id == found.providerInstanceId } }
            if (entry == null || instance == null || !instance.isEnabled || entry.isHidden ||
                AutoModelStore.identity(entry, instance) != choice.identity || !providerRepository.hasAnyCredential(instance) ||
                !AutoModelStore.approved(context, choice.identity) ||
                AutoModelRuntime.accountVersion(instance.id) != choice.accountVersion) {
                throw LLMError.ProviderError(context.getString(R.string.nm_auto_disabled_during_turn))
            }
            val priorName = currentProvider.model.displayName
            val priorEntryId = _activeEntryId.value
            val priorGroupId = _selectedGroupId.value
            if (nmAutoIdentity != choice.identity || nmAutoClientAccountVersion != choice.accountVersion ||
                currentProvider.model != choice.model || this@ChatViewModel.currentProvider !== currentProvider) {
                var key = providerRepository.usableApiKey(instance).orEmpty()
                if (instance.credentialType == ProviderCredential.oauth && instance.providerType == ProviderType.anthropic) {
                    if (tamaV2Test) {
                        val refreshed = try { nmGuardedOAuthRefresh(instance) }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { throw LLMError.ProviderError(context.getString(R.string.nm_auto_disabled_during_turn)) }
                        if (!nmAutoChoiceStillEligible(choice) || refreshed.snapshot.version != choice.accountVersion ||
                            !providerRepository.nmOAuthKeyStillCurrent(refreshed.snapshot)) {
                            throw LLMError.ProviderError(context.getString(R.string.nm_auto_disabled_during_turn))
                        }
                        key = refreshed.freshKey ?: refreshed.oldKey.orEmpty()
                    } else {
                        val fresh = com.openminis.app.auth.OAuthManager.forInstance(context, instance)?.validAccessToken()
                        if (fresh != null) {
                            key = fresh
                            providerRepository.saveApiKey(instance.id, fresh, oauthRefresh = true)
                        }
                    }
                }
                // The account, model, group or capabilities may change during OAuth.
                if (if (tamaV2Test) !nmAutoChoiceStillEligible(choice) else
                        !AutoModelStore.approved(context, choice.identity) ||
                            AutoModelRuntime.accountVersion(instance.id) != choice.accountVersion) {
                    throw LLMError.ProviderError(context.getString(R.string.nm_auto_disabled_during_turn))
                }
                val client = nmCreateProvider(instance, key, choice.model)
                if (if (tamaV2Test) !nmAutoChoiceStillEligible(choice) else
                        AutoModelRuntime.accountVersion(instance.id) != choice.accountVersion ||
                            !AutoModelStore.approved(context, choice.identity)) {
                    throw LLMError.ProviderError(context.getString(R.string.nm_auto_disabled_during_turn))
                }
                fun installClient() {
                    currentProvider = client
                    this@ChatViewModel.currentProvider = client
                    _activeEntryId.value = entry.id
                    currentModel = choice.model
                    _modelName.value = choice.model.displayName
                    _providerName.value = instance.label.ifEmpty { choice.model.provider }
                    nmAutoIdentity = choice.identity
                    nmAutoClientAccountVersion = choice.accountVersion
                    preparedMessages = null
                    if (priorEntryId != entry.id) {
                        nmFallbackCommit?.switched(entry.id, _selectedGroupId.value)
                        nmRoute = nmRoute.copy(profile = nmRoute.requestedProfile, budgetLimited = false)
                        _fallbackTrigger.value++
                    }
                }
                if (tamaV2Test) withContext(Dispatchers.Main) {
                    // nanoMuse: an OAuth refresh may suspend while a person changes the
                    // model or chat. Never replace that newer choice with this old turn.
                    val liveInstance = providerRepository.config.value.instances.find { it.id == choice.identity.providerId }
                    if (nmLoopSession != realSessionId.ifEmpty { sessionId } ||
                        this@ChatViewModel.currentProvider !== currentProvider ||
                        _activeEntryId.value != priorEntryId || _selectedGroupId.value != priorGroupId ||
                        !nmAutoChoiceStillEligible(choice) || liveInstance == null ||
                        nmRouteFingerprint(client) != AutoModelStore.historyFingerprint(context, liveInstance)) {
                        throw LLMError.ProviderError(context.getString(R.string.nm_auto_disabled_during_turn))
                    }
                    installClient()
                } else installClient()
                if (priorEntryId != entry.id) {
                    withContext(Dispatchers.Main) {
                        val notice = when {
                            largerWindow && nmOwnKeyTurn -> context.getString(
                                R.string.nm_own_context_switched, priorName, choice.model.displayName)
                            choice.switchReason != null -> context.getString(
                                R.string.nm_auto_switch_reason, priorName, choice.switchReason, choice.model.displayName)
                            entry.id == nmPreferredAutoEntryId -> context.getString(R.string.nm_auto_return, choice.model.displayName)
                            else -> context.getString(R.string.nm_auto_switch, priorName, choice.model.displayName)
                        }
                        if (!tamaV2Test || (nmLoopSession == realSessionId.ifEmpty { sessionId } &&
                                this@ChatViewModel.currentProvider === client)) appendSystemInfo(notice,
                                    if (largerWindow && nmOwnKeyTurn) "tama_context_notice" else "info")
                    }
                }
            }
            nmAutoCandidate = choice.candidate
            nmAutoActiveChoice = choice
        }

        fun alignContextEstimate() {
            val config = providerRepository.config.value
            val entry = config.modelEntries.find { it.id == _activeEntryId.value }
                ?.takeIf { it.model.id == currentProvider.model.id }
            val instance = entry?.let { e -> config.instances.find { it.id == e.providerInstanceId } }
            // Store only the hashed identity. An unbound one-off provider gets an isolated key.
            val boundRoute = instance != null && this@ChatViewModel.currentProvider === currentProvider
            val key = if (boundRoute && instance != null) {
                "${instance.id}|${instance.providerType}|${instance.customBaseURL.orEmpty()}|" +
                    "${instance.appendV1Suffix}|${instance.useResponsesAPI}"
            } else "${currentProvider.javaClass.name}|${System.identityHashCode(currentProvider)}"
            durableOutputKey = key.takeIf { boundRoute } // nanoMuse: never retain one-off route identifiers.
            if (key != calibrationKey || calibratedModel != currentProvider.model.id) {
                contextEstimate = nmCalibrationStore.load(key, currentProvider.model.id)
                usageMeter.clear()
                calibrationKey = key
                calibratedModel = currentProvider.model.id
                preparedMessages = null
            }
            nmHistoryCalibration = contextEstimate
            val window = effectiveContextWindowTokens(currentProvider) ?: currentProvider.model.contextWindowTokens
            val fixed = contextEstimate.estimate(ContextEstimate.request(
                emptyList(), nmSystemPrompt, nmRequestTools,
            ))
            requestBudget = ContextBudget.forModel(window,
                currentProvider.effectiveMaxOutputTokens(nmResolvedModel(currentProvider)), fixed)
            nmHistoryBudget = requestBudget
        }
        fun rawTokens(messages: List<LLMMessage>): Int = ContextEstimate.request(
            messages, nmSystemPrompt, nmRequestTools, imageTokens = BPETokenizer::countImageTokens,
        )
        fun measureRawTokens(): Int = rawTokens(preparedMessages ?:
            applyRequestImageBudget(nmRequestHistory(), preview = true))
        fun usageSnapshot(messages: List<LLMMessage>) = usageMeter.snapshot(
            calibrationKey.orEmpty(), currentProvider.model.id, messages, nmSystemPrompt, nmRequestTools,
            requestVariant = "${currentProvider.javaClass.name}|${_thinkingLevel.value}",
        )
        fun measureContextTokens(): Int {
            alignContextEstimate()
            val messages = preparedMessages ?: applyRequestImageBudget(nmRequestHistory(), preview = true)
            return usageMeter.estimate(usageSnapshot(messages), rawTokens(messages), contextEstimate)
                .also { lastContextTokens = it }
        }
        fun measureProbeTokens(): Int = if (usageMeter.lastEstimateUsedAnchor) {
            // A provider's measured prefix cannot be overruled by a lower raw heuristic.
            lastContextTokens
        } else measureRawTokens()
        suspend fun prepareContext(force: Boolean = false) {
            alignContextEstimate()
            val source = if (force) preparedMessages ?: nmRequestHistory() else nmRequestHistory()
            val messages = applyRequestImageBudget(source)
            preparedMessages = messages
            // nanoMuse: trial/pre-trim views must not invalidate known usage. Only the final
            // prepared request is fingerprint-checked by measureContextTokens before dispatch.
            val before = contextEstimate.estimate(rawTokens(messages))
            if (force || before >= requestBudget.offloadThreshold) {
                val tight = force || before >= requestBudget.hardLimit
                val result = ContextTrimming.trim(
                    messages,
                    targetTokens = if (force) minOf(requestBudget.targetTokens, (before.toLong() * 3 / 4).toInt())
                        else requestBudget.targetTokens,
                    measure = { contextEstimate.estimate(rawTokens(it)) },
                    spill = { trimStore.write(it) },
                    options = ContextTrimming.Options(
                        keepRecentIterations = if (tight) 1 else 3,
                        allowCollapse = tight && (force || contextMaintenance.attempts > 0),
                        allowOversizedLatestResult = tight,
                    ),
                )
                preparedMessages = result.messages
                if (result.afterTokens < result.beforeTokens) {
                    AppLogger.info(TAG, "[ContextTrim] ${result.beforeTokens} -> ${result.afterTokens}; " +
                        "stages=${result.steps.joinToString()}")
                }
            }
        }
        val remainingFallbacks = fallbackProviders.toMutableList()
        val fallbackReasons = mutableListOf<String>()
        var nmGroupSwitchSource: String? = null
        var nmGroupSwitchReason: String? = null

        // Accumulate tool inputs across all turns (so persist includes all, not just current turn)
        val allToolInputs = mutableMapOf<String, String>()

        // Add placeholder assistant message (once). Mark as awaiting so the
        // "nanoMuse is thinking" indicator shows during the initial request gap
        // before the first stream chunk arrives. Mirrors iOS isAwaitingModelResponse.
        // T300: snapshot the user's current thinking level at message
        // creation so the renderer can hide Deep Thinking blocks for
        // turns the user explicitly asked not to surface, even when a
        // forced-reasoning model still streams reasoning_content.
        val turnThinkingLevel = _thinkingLevel.value
        withContext(Dispatchers.Main) {
            _messages.value = _messages.value + ChatMessage(
                id = assistantId, role = "assistant", content = "", isStreaming = true,
                isAwaitingModelResponse = true,
                thinkingLevel = turnThinkingLevel,
            )
        }

        // Tracks whether the loop was exited via a `break` (any reason — no
        // tool calls, msgIdx safety, etc.) or fell off the end of the range.
        // Set false by every break path that *isn't* "the model wanted to
        // keep going past MAX_AGENT_TURNS". Without this flag the post-loop
        // tail can't tell the runaway path apart from a normal turn ending,
        // which previously slapped a fake "200 turns hit" error on every
        // ordinary completion.
        var loopExitedNormally = false
        // [T-android-empty-after-toolresult-reminder] One-shot guard for the
        // "<system-reminder> + retry one round" recovery when the server returns
        // an empty response right after a tool result. Fires at most once per
        // runAgentLoop so it can never loop; if the reminder round is also empty
        // we surface a real error instead of a silent blank bubble. Mirrors iOS
        // AIChatViewModel.didInjectEmptyToolReminderThisRun.
        var didInjectEmptyToolReminder = false
        // [T-android-readaloud-stop-stale] One-shot per REPLY (not per turn):
        // the first text delta stops any Read Aloud still playing from the
        // previous reply. Scoped outside the turn loop so a tool-loop reply
        // that emits text across several turns doesn't re-fire it and cut off
        // its own speech mid-sentence.
        var didStopStaleReadAloud = false
        // nanoMuse: the same divider/bubble transition applies after a fallback summary.
        suspend fun resumeAfterCompaction() {
            // nanoMuse: the next request reads the new summary; ContextMaintenance
            // owns the attempt limit and prevents immediate soft-budget retries (#719).

            // [T-android-inloop-compact-divider-order / GH#235] Seal the
            // bubble this run has been writing into and continue in a
            // FRESH one below the divider.
            //
            // `assistantId` is normally ONE bubble for the whole agent
            // loop, appended before the loop starts. compactAll() then
            // tail-appends the "N messages compacted" divider, which
            // lands AFTER that still-streaming bubble — and the loop
            // `continue`s and keeps appending thinking / tool blocks
            // into it. So every token produced after the compaction
            // rendered ABOVE the divider, reading as if fresh output had
            // been filed into already-compacted history. That is the
            // reported symptom.
            //
            // Starting a new bubble rather than moving the divider is
            // plan B, matching the iOS fix (e65540b69) so both platforms
            // carry the same semantics: output produced BEFORE the
            // compaction genuinely is pre-compaction history and belongs
            // above the line; output after it belongs below. It also
            // leaves compactAll()/appendSystemInfo untouched, so the
            // user-initiated `/compact` path — which anchors on a
            // finished message and is already correct — takes zero
            // regression risk.
            //
            // Reuses the seal+swap contract the queued-prompt injection
            // path already established (see injectQueuedPromptsAsNewTurn
            // and its call site): flush the finished bubble, clear the
            // per-turn accumulators, and point `assistantId` at a fresh
            // placeholder so subsequent writes target it.
            val sealedId = assistantId
            val freshAssistantId = "assistant_${System.currentTimeMillis()}"
            withContext(Dispatchers.Main) {
                // Flush whatever the sealed bubble accumulated and stop
                // it streaming, so it renders as finished history.
                updateAssistantMessage(
                    sealedId,
                    accumulatedText,
                    false,
                    allToolBlocks,
                    isAwaitingModelResponse = false,
                )
                // If compaction fired before the bubble produced
                // anything, it would render as an empty row stranded
                // above the divider — drop it. Mirrors the iOS branch.
                val sealed = _messages.value.firstOrNull { it.id == sealedId }
                if (sealed != null &&
                    sealed.content.isEmpty() &&
                    sealed.toolBlocks.isEmpty()
                ) {
                    _messages.value = _messages.value.filterNot { it.id == sealedId }
                    AppLogger.info(
                        TAG,
                        "[Compact] in-loop: dropped empty sealed bubble $sealedId",
                    )
                }
                _messages.value = _messages.value + ChatMessage(
                    id = freshAssistantId,
                    role = "assistant",
                    content = "",
                    isStreaming = true,
                    isAwaitingModelResponse = true,
                    thinkingLevel = turnThinkingLevel,
                )
            }
            clearStreamFlushState(sealedId)
            if (_streamingById.value.containsKey(sealedId)) {
                _streamingById.value = _streamingById.value - sealedId
            }
            // Same loop-scope reset the queued-prompt swap performs, so
            // the new bubble starts empty and buildTurnParts slices only
            // the new turn's blocks.
            assistantId = freshAssistantId
            accumulatedText = ""
            allToolBlocks.clear()
            allToolInputs.clear()
            toolInputChunkRings.clear()
            AppLogger.info(
                TAG,
                "[Compact] in-loop: sealed $sealedId, continuing in $freshAssistantId below the divider",
            )
        }
        try {
        agentTurns@ for (turn in 0 until MAX_AGENT_TURNS) {
            nmReplayConsent?.requireCurrent() // nanoMuse: even compaction or a tool result cannot reopen consent.
            // Sanitize history before each API call (mirrors iOS pre-API validation)
            sanitizeAgentHistory()
            if (nmAutoTurn != null) {
                // The parallel app keeps the last successful route for the next turn;
                // manual mode may still restore the person's original preference.
                val sticky = if (nmAutoNewUserTurn && !tamaV2Test) nmPreferredAutoEntryId else _activeEntryId.value
                nmAutoActivate(nmAutoSelect(sticky))
                nmAutoNewUserTurn = false
            }

            // nanoMuse: fit on the prospective request before the context guard. If the raw
            // history is too large even for LEAN, let the existing trimming guard run first;
            // the actual prepared request must still fit before it is sent.
            alignContextEstimate()
            val nmPreview = applyRequestImageBudget(nmRequestHistory(), preview = true)
            nmInstall(nmPlan(nmPreview, nmBudgetFor(currentProvider))
                ?: checkNotNull(nmPlan(nmPreview, ProviderBudget())))
            // nanoMuse: deterministic trimming runs first and never edits saved history.
            prepareContext()
            when (inLoopContextCheck(contextMaintenance, requestBudget,
                ::measureContextTokens, ::measureProbeTokens, { prepareContext() },
                allowAutomaticCompaction = nmAutoTurn == null)) {
                ContextMaintenance.Action.PROCEED -> {}
                ContextMaintenance.Action.COMPACTED -> {
                    resumeAfterCompaction()
                    continue
                }
                ContextMaintenance.Action.STOP -> {
                    // nanoMuse: in automatic mode try only an approved, cost-permitted
                    // model with a known strictly larger window. No request has been
                    // sent in this iteration; rebuild and recheck before dispatch.
                    if (tamaV2Test && nmAutoTurn != null) {
                        val prior = _activeEntryId.value
                        if (prior != null && requestBudget.window > 0) {
                            nmAutoLocalBlocks[prior] = context.getString(R.string.nm_auto_reason_context)
                            val larger = try { nmAutoSelect(null, largerThanWindow = requestBudget.window) }
                                catch (_: NoLargerContext) { null }
                            if (larger != null) {
                                nmAutoTurn.exclude(prior)
                                nmAutoActivate(larger, largerWindow = true)
                                continue@agentTurns
                            }
                        }
                    }
                    // The loop cannot present a modal mid-flight, so stop
                    // safely: user-visible notice + resumable, without the
                    // turn-limit error overwrite.
                    AppLogger.warning(
                        TAG,
                        "[AutoCompact] stopping turn: context exhausted and compaction cannot recover",
                    )
                    // [T-android-inloop-stop-thinking-orphan] Finalize the
                    // assistant message before leaving the loop.
                    //
                    // The placeholder was created with isStreaming = true /
                    // isAwaitingModelResponse = true. Only updateAssistantMessage
                    // (isStreaming = false) or finalizeAtTurnLimit ever clears
                    // those, and this branch reaches NEITHER: appendSystemInfo
                    // appends a SEPARATE system row and never touches the
                    // placeholder, while `loopExitedNormally = true` below
                    // deliberately skips finalizeAtTurnLimit at the loop tail.
                    //
                    // Without this the bubble stays on "nanoMuse is thinking"
                    // forever — the streamJob's finally only clears the GLOBAL
                    // _isStreaming, not the per-message flags. Reachable with no
                    // failure at all: ContextPolicy gives every model with a
                    // context window under 64K `exhaustedOnly = true`, so
                    // crossing the exhaust line lands here directly.
                    withContext(Dispatchers.Main) {
                        updateAssistantMessage(
                            assistantId, accumulatedText, false, allToolBlocks,
                            isAwaitingModelResponse = false,
                        )
                        // Same orphan guard finalizeAtTurnLimit carries: the loop
                        // ran on IO while this hops to Main, so a late delta can
                        // re-add the side-channel entry after the drain, and
                        // mergeStreamingOverlay would then force isStreaming=true
                        // again with no further writer left to clear it.
                        clearStreamFlushState(assistantId)
                        if (_streamingById.value.containsKey(assistantId)) {
                            _streamingById.value = _streamingById.value - assistantId
                        }
                    }
                    // No persistAssistantTurn here: this guard runs BEFORE the
                    // turn body, so nothing new has been produced yet and the
                    // per-turn accumulators it would need
                    // (turnStartBlockIndex / lastUsage / turnReasoningContent)
                    // are not in scope. Everything from previous turns was
                    // already persisted by those turns.
                    appendSystemInfo(
                        // nanoMuse: this path now means the actual capacity reserve was reached (#719).
                        text = context.getString(if (nmOwnKeyTurn) R.string.nm_own_context_limit else R.string.nm_context_limit_reached),
                        iconKind = if (tamaV2Test) "tama_context_notice" else "compact",
                    )
                    // [T-android-group-pause-badge-restamp] A LIVE interruption just
                    // happened: this is a real entry into the paused state, so the
                    // badge's 24h freshness stamp must be refreshed. Cancel any
                    // unconsumed re-detection mark left by a prior load so it cannot
                    // suppress the re-stamp here.
                    markLiveInterruption()
                    _canResume.value = true
                    // Android's equivalent of iOS's `hitTurnLimit = false`: this
                    // is a deliberate stop, NOT the runaway-ceiling path, so the
                    // post-loop tail must not slap a fake "hit 200 turns" error
                    // on it. finalizeAtTurnLimit is skipped; the notice above is
                    // the user-visible explanation.
                    loopExitedNormally = true
                    break
                }
            }

            // Mark where this turn's blocks start in allToolBlocks so we can persist
            // only the NEW parts from this turn (not the full accumulated history).
            // Matches iOS's per-turn RawMessage persistence.
            var turnStartBlockIndex = allToolBlocks.size // nanoMuse: a Test fallback may insert a leading notice.
            var sentModel: com.openminis.app.data.model.ModelAttributionSnapshot? = null // nanoMuse: each attempt carries its own model.
            // T307: per-delta StringBuilder for the running turn text + the
            // currently-open trailing text block. `turnText` snapshots are
            // taken (via .toString()) at flush boundaries only, never per
            // delta. `currentTextBlockSb` mirrors the trailing text block's
            // growing content; reset to a fresh builder whenever a new text
            // block opens (which happens after a tool_use / thinking break
            // interrupts the text run).
            val turnTextSb = StringBuilder()
            var nmTextToolTranscript = false // nanoMuse: this is not a structured tool call or a refusal from the provider.
            var currentTextBlockSb: StringBuilder? = null
            // [T-android-tool-splits-reply-fix] Index (into allToolBlocks) of
            // THIS turn's single text block, used only when the provider's
            // streamed content is monolithic (streamTextIsMonolithic — OpenAI
            // Chat Completions). -1 until the turn's first text delta. The
            // merge scope is ONE streamed response: text arriving after a
            // tool RESULT round-trip belongs to the NEXT agent-loop turn,
            // which is a separate assistant message — so genuine
            // multi-segment turns are unaffected by the merge.
            var turnTextBlockIdx = -1
            // One-shot observability: future endpoints that adopt qwen-style
            // post-tool_calls content chunking show up in the log.
            var loggedPostToolTextMerge = false
            // Materialise the active text block's StringBuilder into its
            // immutable content. Monolithic mode targets the tracked turn
            // text block — which may NOT be the last block once trailing
            // content arrived after tool_calls; ordered mode keeps the
            // original trailing-block behaviour.
            fun materializeActiveTextBlock() {
                val sb = currentTextBlockSb ?: return
                val idx = if (currentProvider.streamTextIsMonolithic) turnTextBlockIdx else allToolBlocks.lastIndex
                if (idx >= 0 && idx < allToolBlocks.size && allToolBlocks[idx].kind == "text") {
                    allToolBlocks[idx] = allToolBlocks[idx].copy(content = sb.toString())
                }
            }
            val turnThinking = StringBuilder()
            // Opaque reasoning_content blob captured from the provider's
            // ReasoningContent stream chunk. When set (including empty string),
            // takes precedence over turnThinking concatenation so the exact
            // server-emitted value round-trips on the next request — DeepSeek V4
            // emits "" legitimately and fabricated text would be in-context-learned.
            var turnReasoningBlob: String? = null
            // T321: capture finish_reason from LLMStreamChunk.Finished so we can
            // log it at turn-end alongside the empty-turn warning.
            var turnFinishReason: String? = null
            var lastUsage: LLMUsage? = null
            val toolCalls = mutableListOf<Triple<String, String, JSONObject>>() // id, name, args
            // [T-android-gemini3-thoughtsig / #179] toolCallId -> Gemini 3.x
            // thoughtSignature for this turn's calls (null for other providers).
            val toolCallSignatures = mutableMapOf<String, String>()

            // [T-dedupe-toolcallid 03fbcbfd] Per-turn dedupe of tool_call_id.
            // Some upstream OpenAI-compatible gateways occasionally emit
            // multiple parallel tool_calls with the SAME id but different
            // name/args. Sending both back unchanged trips the receiver's
            // uniqueness check (HTTP 400 "duplicate tool_call_id"). Mirror
            // the iOS fix: the FIRST occurrence keeps the raw id, second
            // becomes "<id>-2", third "<id>-3", etc.
            //
            // Three pieces of state because Android routes ToolInputDelta
            // by chunk.id (iOS routes by name) and OpenAI emits ALL completes
            // together after finish_reason — so we can't drop the
            // "currently in-flight" map by the time completes arrive.
            //
            //   dedupeStartCounts    raw id → # ToolUseStart events seen
            //   dedupeCompleteCounts raw id → # ToolCallComplete events seen
            //   inFlightRenamedId    raw id → renamed id of the tool currently
            //                        streaming deltas (overwritten on each start)
            //
            // Start/complete ordering match: OpenAI streams emit tools in
            // `index` order at finish_reason, mirroring start order.
            val dedupeStartCounts = mutableMapOf<String, Int>()
            val dedupeCompleteCounts = mutableMapOf<String, Int>()
            val inFlightRenamedId = mutableMapOf<String, String>()
            fun dedupeToolStartId(raw: String): String {
                val n = (dedupeStartCounts[raw] ?: 0) + 1
                dedupeStartCounts[raw] = n
                val renamed = if (n == 1) raw else "$raw-$n"
                if (n > 1) {
                    // nanoMuse: raw ids originate at the provider and are not safe diagnostic text.
                    if (tamaV2Test) AppLogger.warning(TAG_STREAM, "Duplicate tool call id was renamed")
                    else AppLogger.warning(TAG_STREAM, "[ToolDedupe] duplicate tool_call id on stream start: '$raw' #$n -> renamed '$renamed'")
                }
                inFlightRenamedId[raw] = renamed
                return renamed
            }
            fun dedupeToolInputId(raw: String): String =
                inFlightRenamedId[raw] ?: raw
            fun dedupeToolCompleteId(raw: String): String {
                val n = (dedupeCompleteCounts[raw] ?: 0) + 1
                dedupeCompleteCounts[raw] = n
                return if (n == 1) raw else "$raw-$n"
            }

            // Stream the response — with auto-retry on transient errors, then fallback.
            // callbackFlow wraps throws into CancellationException(cause=LLMError),
            // so we catch at collect level and unwrap.
            var collectDone = false
            var retryAttempt = 0  // per-turn auto-retry counter (resets on each new turn)
            // nanoMuse: retry only this failed request; completed tools stay in history.
            data class PendingOutputLimit(val provider: LLMProvider, val route: String?, val model: String, val limit: Int)
            var pendingOutput: PendingOutputLimit? = null
            var outputRetried = false
            var rateRetried = false
            var lastRequestedOutput = 0
            // nanoMuse: run the stream state machine in the same coroutine, but
            // in a separate JVM method. A compaction restarts the outer agent turn.
            val nmRestartAgentTurn = ai.tama.chat.AgentStreamBlock.run streamBlock@{
                while (!collectDone) {
                    // nanoMuse: stop and revocation win before retry/fallback can prepare another request.
                    if (tamaV2Test) kotlin.coroutines.coroutineContext.ensureActive()
                    nmReplayConsent?.requireCurrent()
                    var nmTicket: ModelHealth.Ticket? = null
                    var nmDispatchStarted = false
                    var nmDispatchedFreeChat = false
                    var nmReceivedFreeChatChunk = false
                    var nmMeasuredInput = 0
                    var nmMeasuredOutput = 0
                    var nmDispatchAt = 0L
                    var nmDispatchAccountVersion: Long? = null
                    try {
                        // nanoMuse: a failed partial stream cannot confirm the next attempt's cap
                        // or carry its finish reason, reasoning or usage into another provider.
                        turnFinishReason = null
                        nmTextToolTranscript = false // nanoMuse: never carry evidence across stream attempts.
                        turnReasoningBlob = null
                        lastUsage = null
                        lastRequestedOutput = 0
                        // [T-android-enhanced-cache] Stamp the per-turn Enhanced
                        // Cache flag onto the active provider here — the single
                        // choke point every turn passes through, regardless of how
                        // currentProvider was (re)assigned by the fallback loop.
                        // Non-Anthropic providers ignore it (cast fails silently).
                        (currentProvider as? com.openminis.app.provider.anthropic.AnthropicProvider)
                            ?.enhancedCache = _enhancedCacheEnabled.value
                        // [T-STALL-DIAG] First-chunk watchdog. The reported symptom
                        // is "new session shows thinking… forever, UI empty, stop
                        // button still armed" — which is indistinguishable, in the
                        // current logs, between (a) the request never left, (b) it
                        // left and the provider never answered, and (c) it answered
                        // and the chunks were routed to the wrong session's UI.
                        //
                        // Stamp the request as it goes out, then have a detached
                        // watchdog report every 10s while NOT ONE chunk has arrived.
                        // Silence here + no network error = the request is hung
                        // below the provider (DNS/TCP/TLS/read), which no existing
                        // log covers. `firstChunkSeen` is flipped in the collector.
                        val streamStartMs = android.os.SystemClock.elapsedRealtime()
                        val firstChunkSeen = java.util.concurrent.atomic.AtomicBoolean(false)
                        val diagSid = activeSessionId
                        println(
                            "[T-STALL-DIAG] stream REQUEST-OUT sid=$diagSid turn=$turn " +
                                "provider=${currentProvider.javaClass.simpleName} " +
                                "historySize=${agentHistory.size}",
                        )
                        val firstChunkWatchdog = viewModelScope.launch(Dispatchers.IO) {
                            var waited = 0L
                            while (!firstChunkSeen.get()) {
                                kotlinx.coroutines.delay(10_000L)
                                if (firstChunkSeen.get()) break
                                waited += 10_000L
                                println(
                                    "[T-STALL-DIAG] stream NO-FIRST-CHUNK sid=$diagSid turn=$turn " +
                                        "waitedMs=$waited provider=${currentProvider.javaClass.simpleName} " +
                                        "— request sent, provider has returned NOTHING (not even message_start)",
                                )
                            }
                        }
                        try {
                        // Route through effectiveAgentHistory() so a populated
                        // [_compactSummary] is prepended as a `<context-summary>`
                        // user message. Falls through to the raw agentHistory when
                        // no compact has happened, so the common path stays zero-copy.
                        // nanoMuse: pair reported usage with this request, before any later tool output (#719).
                        // nanoMuse: a fallback provider must rebuild its own budgeted view.
                        alignContextEstimate()
                        if (preparedMessages == null) {
                            // nanoMuse: fallback may change provider, model vision and OAuth prefix.
                            val preview = applyRequestImageBudget(nmRequestHistory(), preview = true)
                            nmInstall(nmPlan(preview, nmBudgetFor(currentProvider))
                                ?: checkNotNull(nmPlan(preview, ProviderBudget())))
                            prepareContext()
                            // nanoMuse: fallback to a smaller model must pass the same guard.
                            when (inLoopContextCheck(contextMaintenance, requestBudget,
                                ::measureContextTokens, ::measureProbeTokens, { prepareContext() },
                                allowAutomaticCompaction = nmAutoTurn == null)) {
                                ContextMaintenance.Action.PROCEED -> Unit
                                ContextMaintenance.Action.COMPACTED -> {
                                    resumeAfterCompaction()
                                    return@streamBlock true
                                }
                                ContextMaintenance.Action.STOP -> {
                                    // A fallback can introduce a smaller window. This candidate has
                                    // not been sent the rebuilt request; earlier attempts may have
                                    // been sent. Keep their completed history and recheck a larger
                                    // approved candidate through the ordinary automatic selector.
                                    if (tamaV2Test && nmAutoTurn != null) {
                                        val prior = _activeEntryId.value
                                        if (prior != null && requestBudget.window > 0) {
                                            nmAutoLocalBlocks[prior] = context.getString(R.string.nm_auto_reason_context)
                                            val larger = try { nmAutoSelect(null, largerThanWindow = requestBudget.window) }
                                                catch (_: NoLargerContext) { null }
                                            if (larger != null) {
                                                nmAutoTurn.exclude(prior)
                                                nmAutoActivate(larger, largerWindow = true)
                                                return@streamBlock true
                                            }
                                        }
                                    }
                                    throw LLMError.ProviderError(context.getString(
                                        if (nmOwnKeyTurn) R.string.nm_own_context_limit else R.string.nm_context_limit_reached,
                                    ))
                                }
                            }
                        }
                        val requestMessages = checkNotNull(preparedMessages)
                        // Estimate the prepared history for each profile, including the account's
                        // live window. A tool request may not silently fall to tool-less LEAN.
                        val requestBudgetLimit = nmBudgetFor(currentProvider)
                        val autoCandidate = if (nmAutoTurn != null) checkNotNull(nmAutoCandidate) else null
                        val minimumProfile = if (autoCandidate != null && Need.TOOLS in nmAutoNeeds(requestMessages))
                            Profile.BASIC else Profile.LEAN
                        data class DispatchPlan(
                            val attempt: TurnRequestPlanner.Attempt,
                            val tools: List<AgentToolDefinition>,
                            val snapshot: ContextUsageMeter.Request,
                            val estimate: Int,
                        )
                        fun lowerForBudget(attempt: TurnRequestPlanner.Attempt): Boolean {
                            val lower = TurnRouter.lower(attempt.route.profile) ?: return false
                            if (lower < minimumProfile) return false
                            nmRoute = attempt.route.copy(profile = lower, budgetLimited = true)
                            return true
                        }
                        var dispatch: DispatchPlan? = null
                        while (dispatch == null) {
                            val health = autoCandidate?.let { AutoModelRuntime.health.snapshot(it.entryId, it.providerId) }
                            if (health?.cooldown != null) throw AutoDispatchBlocked(checkNotNull(autoCandidate).entryId,
                                "${context.getString(R.string.nm_auto_reason_cooldown)} · ${nmAutoWait(health.cooldown.untilMillis)}")
                            val available = if (autoCandidate != null && health != null)
                                TurnRequestPlanner.requestLimit(requestBudgetLimit, health.usedThisMinute, autoCandidate.contextLimit)
                                else null
                            val planned = nmPlan(requestMessages, requestBudgetLimit, available, minimumProfile)
                            if (planned == null) {
                                if (autoCandidate != null) {
                                    val withoutWindow = nmPlan(requestMessages, requestBudgetLimit,
                                        autoCandidate.contextLimit?.toLong(), minimumProfile)
                                    val reason = when {
                                        withoutWindow != null -> R.string.nm_auto_reason_minute
                                        autoCandidate.contextLimit != null &&
                                            nmPlan(requestMessages, requestBudgetLimit, null, minimumProfile) != null -> R.string.nm_auto_reason_context
                                        else -> R.string.nm_auto_reason_size
                                    }
                                    throw AutoDispatchBlocked(autoCandidate.entryId, context.getString(reason))
                                }
                                throw LLMError.ProviderError(context.getString(R.string.nm_router_budget_exhausted))
                            }
                            nmInstall(planned)
                            alignContextEstimate()
                            val tools = nmRequestTools
                            val snapshot = usageSnapshot(requestMessages)
                            val estimate = ContextEstimate.request(requestMessages, nmSystemPrompt, tools,
                                imageTokens = BPETokenizer::countImageTokens)
                            // A calibration-only probe can use the raw estimate, but a live window
                            // never treats a downward calibration as evidence of spare quota.
                            lastContextTokens = if (contextMaintenance.calibrationProbeGranted) estimate
                                else usageMeter.estimate(snapshot, estimate, contextEstimate)
                            val dispatchInput = maxOf(lastContextTokens, planned.inputEstimate, estimate)
                            val learnedLimit = durableOutputKey?.let { key ->
                                runCatching { nmOutputLimitStore.load(key, currentProvider.model.id) }.getOrNull()
                            }
                            val pendingLimit = pendingOutput?.takeIf {
                                it.provider === currentProvider && it.model == currentProvider.model.id && it.route == durableOutputKey
                            }?.limit
                            val proposedOutput = ai.tama.net.ProviderRecovery.clamp(
                                ai.tama.net.ProviderRecovery.clamp(dynamicMaxTokens(currentProvider, lastContextTokens), learnedLimit),
                                pendingLimit,
                            )
                            val output = TurnRequestPlanner.outputLimit(proposedOutput, requestBudgetLimit, dispatchInput, available)
                            if (output == null) {
                                if (autoCandidate != null && lowerForBudget(planned)) continue
                                if (autoCandidate != null) throw AutoDispatchBlocked(autoCandidate.entryId,
                                    context.getString(R.string.nm_auto_reason_size))
                                throw LLMError.ProviderError(context.getString(R.string.nm_router_budget_exhausted))
                            }
                            lastRequestedOutput = output
                            if (autoCandidate != null && nmAutoTurn != null) {
                                if (!AutoModelStore.enabled(context)) throw LLMError.ProviderError(
                                    context.getString(R.string.nm_auto_disabled_during_turn))
                                val identity = checkNotNull(nmAutoIdentity)
                                val config = providerRepository.config.value
                                val entry = config.modelEntries.find { it.id == autoCandidate.entryId && it.model.id == currentProvider.model.id }
                                val instance = entry?.let { e -> config.instances.find { it.id == e.providerInstanceId } }
                                if (!nmAutoChatCostAllowed(entry, instance, nmAutoActiveChoice?.needsPixels == true)) throw AutoDispatchBlocked(
                                    autoCandidate.entryId, context.getString(R.string.nm_auto_reason_unverified_cost))
                                val valid = entry != null && instance != null && instance.isEnabled && !entry.isHidden &&
                                    AutoModelStore.identity(entry, instance) == identity && providerRepository.hasAnyCredential(instance) &&
                                    AutoModelStore.approved(context, identity) &&
                                    nmAutoClientAccountVersion == AutoModelRuntime.accountVersion(instance.id) &&
                                    nmRouteFingerprint(currentProvider) == AutoModelStore.historyFingerprint(context, instance) &&
                                    nmAutoCapabilities(entry, instance).containsAll(nmAutoNeeds(requestMessages))
                                if (!valid) throw AutoDispatchBlocked(autoCandidate.entryId, context.getString(R.string.nm_auto_reason_consent))
                                when (val reserved = nmAutoTurn.reserveWithOutputCap(
                                    autoCandidate.copy(tokensPerMinute = requestBudgetLimit.tokensPerMinute), dispatchInput, output)) {
                                    is ModelHealth.Reservation.Granted -> {
                                        nmTicket = reserved.ticket
                                        lastRequestedOutput = checkNotNull(reserved.outputTokens)
                                    }
                                    is ModelHealth.Reservation.Full -> {
                                        // Another request consumed the remaining window after the snapshot.
                                        // Try a genuinely lower profile before excluding this entry.
                                        if (lowerForBudget(planned)) continue
                                        throw AutoDispatchBlocked(autoCandidate.entryId,
                                            "${context.getString(R.string.nm_auto_reason_minute)} · ${nmAutoWait(reserved.availableAtMillis)}")
                                    }
                                    is ModelHealth.Reservation.Blocked -> throw AutoDispatchBlocked(autoCandidate.entryId,
                                        "${context.getString(R.string.nm_auto_reason_cooldown)} · ${nmAutoWait(reserved.cooldown.untilMillis)}")
                                }
                            } else {
                                // Count manual calls too, without applying automatic-mode gates.
                                val config = providerRepository.config.value
                                val entry = config.modelEntries.find { it.id == _activeEntryId.value &&
                                    it.model.id == currentProvider.model.id && this@ChatViewModel.currentProvider === currentProvider }
                                if (entry != null) {
                                    nmTicket = (AutoModelRuntime.health.reserve(entry.providerInstanceId,
                                        dispatchInput.toLong() + output.toLong(), null) as ModelHealth.Reservation.Granted).ticket
                                }
                            }
                            dispatch = DispatchPlan(planned, tools, snapshot, estimate)
                        }
                        val outbound = checkNotNull(dispatch)
                        val planned = outbound.attempt
                        val requestTools = outbound.tools
                        val requestSnapshot = outbound.snapshot
                        val requestEstimate = outbound.estimate
                        if (!nmWarnedWithoutTools && Need.TOOLS in planned.route.needs && planned.route.profile == Profile.LEAN) {
                            nmWarnedWithoutTools = true
                            withContext(Dispatchers.Main) {
                                appendSystemInfo(context.getString(
                                    if (planned.route.budgetLimited) R.string.nm_router_budget_limited
                                    else R.string.nm_router_lean_tool_notice,
                                ), "info")
                            }
                        }
                        // The debug observer sees only counts for the exact outbound view.
                        val sizeObserver = if (com.openminis.app.BuildConfig.DEBUG) ai.tama.chat.PromptSizeTrace.observer else null
                        if (sizeObserver != null) runCatching {
                            val imageReady = runCatching { io.github.nanomuse.media.MediaModels.agentImageEndpoint(context) != null }.getOrNull()
                            sizeObserver(ai.tama.chat.PromptSizeTrace.Event.System(planned.systemSizes, imageReady))
                            sizeObserver(ai.tama.chat.PromptSizeTrace.Event.Tools(
                                PromptSize.tools(originalAgentTools(), requestTools),
                            ))
                            sizeObserver(ai.tama.chat.PromptSizeTrace.Event.Request(planned.system.length))
                        }
                        var requestUsage: LLMUsage? = null
                        // nanoMuse: the group, credentials or cost consent may have changed
                        // while retrying or preparing the request. Refuse stale candidates.
                        nmManualFallback?.let { candidate ->
                            if (nmAutoTurn == null && (candidate.provider !== currentProvider ||
                                    this@ChatViewModel.currentProvider !== currentProvider ||
                                    _activeEntryId.value != candidate.entryId || !nmFallbackStillEligible(candidate, nmRequireFree()))) {
                                throw LLMError.ProviderError(context.getString(R.string.nm_auto_disabled_during_turn))
                            }
                        }
                        // nanoMuse: recheck after all suspending preparation and the reservation.
                        if (tamaV2Test && nmAutoTurn != null) {
                            val active = checkNotNull(nmAutoCandidate)
                            if (nmLoopSession != realSessionId.ifEmpty { sessionId } ||
                                this@ChatViewModel.currentProvider !== currentProvider || _activeEntryId.value != active.entryId) {
                                throw LLMError.ProviderError(context.getString(R.string.nm_auto_disabled_during_turn))
                            }
                            val liveEntry = providerRepository.config.value.modelEntries.find { it.id == active.entryId }
                            if (!nmAutoChatCostAllowed(liveEntry, providerRepository.instance(active.providerId),
                                    Need.VISION in nmAutoNeeds(requestMessages))) {
                                throw AutoDispatchBlocked(active.entryId, context.getString(R.string.nm_auto_reason_unverified_cost))
                            }
                            if (nmAutoActiveChoice?.let(::nmAutoChoiceStillEligible) != true) {
                                throw AutoDispatchBlocked(active.entryId, context.getString(R.string.nm_auto_reason_consent))
                            }
                        }
                        // nanoMuse: an old account must not dispatch again, even after A → B → A.
                        if (!nmOwnClientCurrent(currentProvider) || (nmOwnKeyTurn && !nmOwnClientCurrent(provider))) {
                            throw LLMError.ProviderError(context.getString(R.string.nm_auto_disabled_during_turn))
                        }
                        val own = nmOwnClients[currentProvider]
                        val ownInstance = own?.let { providerRepository.instance(it.providerId) }
                        if (ownInstance != null && !nmOwnKeyRecipientAllowed(ownInstance)) {
                            throw ai.tama.providers.KeyDestinationGuard.Blocked()
                        }
                        // nanoMuse: a provisional own-key route can still require free-only tools.
                        if (ownInstance != null && nmLoopJob != null && providerRepository.tamaFreeChatOnly(ownInstance))
                            ai.tama.media.CliImageScope.markFreeTurn(nmLoopSession, nmLoopJob)
                        if (tamaV2Test && nmLoopSession != activeSessionId) throw CancellationException("Chat changed before model dispatch")
                        // nanoMuse: an unread attachment is a concrete route failure, not a
                        // request for the text-only model to explain missing pixels by guessing.
                        if (nmNeedsAttachmentRead()) {
                            val paths = nmLatestUserRequest()?.let(AttachmentVision::paths).orEmpty()
                            val freeOnly = nmVisionFreeOnly()
                            val vision = nmVisionEvidence(DiagnosticReport.ImageLane.AUXILIARY_VISION,
                                DiagnosticReport.ImageStage.VISION_PREFLIGHT, planned.route.profile)
                            val access = VisionGroupResolver.attachmentAccess(providerRepository, context, freeOnly)
                            val message = when {
                                paths.isEmpty() || paths.any { path -> path == null ||
                                    ReadImageTool.testSessionFile(path, nmLoopSession, context) == null
                                } -> R.string.nm_vision_attachment_file
                                nmAuxiliaryRead.consumed -> R.string.nm_vision_attachment_attempt
                                access == VisionGroupResolver.Access.COST_BLOCKED -> R.string.nm_model_cost_blocked
                                access != VisionGroupResolver.Access.READY -> R.string.nm_vision_attachment_route
                                requestTools.none { it.name == ReadImageTool.NAME } -> R.string.nm_vision_attachment_tools
                                else -> null
                            }
                            if (message != null) throw LocalAttachmentVision(context.getString(message), nmVisionRefusal(vision,
                                when (message) {
                                    R.string.nm_vision_attachment_file -> DiagnosticReport.ImageOutcome.REFERENCE_UNAVAILABLE
                                    R.string.nm_vision_attachment_attempt -> DiagnosticReport.ImageOutcome.VISION_ALREADY_ATTEMPTED
                                    R.string.nm_model_cost_blocked -> if (freeOnly) DiagnosticReport.ImageOutcome.FREE_ONLY_BLOCKED
                                        else DiagnosticReport.ImageOutcome.MODEL_COST_BLOCKED
                                    R.string.nm_vision_attachment_tools -> DiagnosticReport.ImageOutcome.VISION_NOT_OFFERED
                                    else -> if (access == VisionGroupResolver.Access.AUTOMATIC_BLOCKED)
                                        DiagnosticReport.ImageOutcome.AUXILIARY_VISION_DISABLED_IN_AUTO
                                        else DiagnosticReport.ImageOutcome.VISION_NO_ELIGIBLE_ROUTE
                                }, nmVisionDispatched || nmAuxiliaryRead.consumed,
                            ))
                        }
                        val needsFreeChat = !ai.tama.pricing.ModelCostGuard.permits() || nmRequireFree() ||
                            ownInstance?.let(providerRepository::tamaFreeChatOnly) == true ||
                            (nmAutoTurn != null && !ai.tama.router.AutomaticCostGuard.permits(context))
                        val freeChat = if (needsFreeChat) own?.let {
                            providerRepository.tamaFreeChatTicket(it.providerId, it.accountVersion,
                                nmRouteFingerprint(currentProvider), currentProvider.model.id)
                        } else null
                        if (!nmFreeChatAllows(currentProvider) || (needsFreeChat && ownInstance != null && freeChat == null)) {
                            throw ai.tama.pricing.FreeModelList.Blocked(
                                ownInstance?.let { providerRepository.tamaFreeChatStatus(it, currentProvider.model.id) },
                            )
                        }
                        nmLastSentRoute = nmRouteFingerprint(currentProvider)
                        // nanoMuse: tag the result with the version that built this client,
                        // never a replacement account read after the final eligibility check.
                        nmDispatchAccountVersion = if (tamaV2Test) {
                            nmAutoActiveChoice?.accountVersion ?: nmManualFallback?.accountVersion
                                ?: nmOwnClients[currentProvider]?.accountVersion
                        } else nmAutoCandidate?.providerId?.let { AutoModelRuntime.accountVersion(it) }
                        nmDispatchAt = android.os.SystemClock.elapsedRealtime()
                        // From here on a provider may have received the request, even on cancellation.
                        nmDispatchStarted = true
                        nmDispatchedFreeChat = freeChat != null
                        val nativeVision = if (tamaV2Test && currentProvider.model.hasImageInput &&
                            requestMessages.any { AttachmentVision.paths(it).isNotEmpty() }) {
                            nmVisionDispatched = true
                            (nmAutoActiveChoice?.visionSelection ?: nmVisionEvidence(
                                if (nmAutoTurn != null) DiagnosticReport.ImageLane.AUTOMATIC_VISION else DiagnosticReport.ImageLane.NATIVE_VISION,
                                DiagnosticReport.ImageStage.TRANSPORT, planned.route.profile,
                            )).copy(stage = DiagnosticReport.ImageStage.TRANSPORT,
                                plannedProfile = DiagnosticReport.LastProfile.valueOf(planned.route.profile.name),
                                route = DiagnosticReport.ImageRoute.NATIVE_CHAT_VISION, dispatch = DiagnosticReport.ImageDispatch.UNAVAILABLE,
                                outcome = DiagnosticReport.ImageOutcome.VISION_DISPATCHED).also {
                                    if (nmLoopSession == activeSessionId) _nmImageDiagnostic.value = it
                                }
                        } else null
                        // nanoMuse: carry the original consent to the worker's final dispatch check.
                        if (nmReplayConsent == null) nmReplayConsent = ai.tama.pricing.ModelCostGuard.captureChatReplayConsent()
                        val dispatchContext = (freeChat ?: EmptyCoroutineContext) + (nmReplayConsent ?: EmptyCoroutineContext)
                        if (tamaV2Test) sentModel = nmSentModelSnapshot(currentProvider) // nanoMuse
                        val providerStream = currentProvider.streamMessage(
                            requestMessages,
                            nmSystemPrompt, lastRequestedOutput,
                            tools = requestTools,
                            thinkingLevel = if (currentModelSupportsReasoning) _thinkingLevel.value else ThinkingLevel.OFF,
                        )
                        val sourceStream = if (dispatchContext == EmptyCoroutineContext) providerStream else providerStream.flowOn(dispatchContext)
                        // nanoMuse: a textual imitation can have a false success or link before the tag.
                        // Discard this attempt's text, not previous receipts or real structured events.
                        val visibleStream = if (tamaV2Test) ai.tama.media.ImageToolStream.filter(sourceStream) {
                            nmTextToolTranscript = true
                            if (nmDispatchedFreeChat) nmReceivedFreeChatChunk = true // nanoMuse: filtered content still came from the wire.
                            nmRewindToolTranscript(allToolBlocks, turnStartBlockIndex, turnTextSb, pendingChunkSb)
                            currentTextBlockSb = null
                            turnTextBlockIdx = -1
                            withContext(Dispatchers.Main) {
                                if (nmLoopSession == activeSessionId) {
                                    clearStreamFlushState(assistantId) // nanoMuse: never publish a queued snapshot of the discarded text.
                                    updateAssistantMessage(assistantId, accumulatedText, true, allToolBlocks)
                                }
                            }
                        }
                        else sourceStream
                        visibleStream.collect { chunk ->
                    if (nmDispatchedFreeChat) nmReceivedFreeChatChunk = true
                    // [T-STALL-DIAG] Mark first byte back from the provider and log
                    // the time-to-first-chunk once per turn.
                    if (firstChunkSeen.compareAndSet(false, true)) {
                        if (nativeVision != null && nmLoopSession == activeSessionId) _nmImageDiagnostic.value =
                            nativeVision.copy(dispatch = DiagnosticReport.ImageDispatch.RESPONSE_RECEIVED, effectiveProfile = nativeVision.plannedProfile)
                        println(
                            "[T-STALL-DIAG] stream FIRST-CHUNK sid=$diagSid turn=$turn " +
                                "ttfbMs=${android.os.SystemClock.elapsedRealtime() - streamStartMs} " +
                                "kind=${chunk.javaClass.simpleName}",
                        )
                    }
                    // nanoMuse: don't show unverified lookup claims, even while streaming.
                    // Keep provider reasoning for protocol replay and don't intercept structured calls.
                    val showLookupText = !tamaV2Test || nmBrowserTurn.mayShowModelText(nmRoute.browserReadRequested)
                    when (chunk) {
                        is LLMStreamChunk.ThinkingDelta -> {
                            turnThinking.append(chunk.text)
                            if (!showLookupText) return@collect
                            // Update thinking block in UI
                            val thinkIdx = allToolBlocks.indexOfFirst { it.kind == "thinking" && it.id == "thinking_$turn" }
                            if (thinkIdx < 0) {
                                allToolBlocks.add(AssistantBlock(
                                    id = "thinking_$turn",
                                    kind = "thinking",
                                    content = turnThinking.toString(),
                                    toolTitle = "Thinking",
                                ))
                            } else {
                                allToolBlocks[thinkIdx] = allToolBlocks[thinkIdx].copy(content = turnThinking.toString())
                            }
                            withContext(Dispatchers.Main) {
                                updateAssistantMessage(assistantId, accumulatedText + turnTextSb.toString(), true, allToolBlocks)
                            }
                        }
                        is LLMStreamChunk.Text -> {
                            if (!showLookupText) return@collect // nanoMuse: this answer has no current page-text receipt.
                            // [T-android-readaloud-stop-stale] First actual text of
                            // this reply — stop the previous reply's Read Aloud so
                            // old and new audio don't overlap. Deferred to here
                            // rather than fired from send() on purpose: while the
                            // model is still thinking there is nothing to supersede
                            // the old speech with, so it keeps playing until real
                            // new text arrives.
                            if (!didStopStaleReadAloud) {
                                didStopStaleReadAloud = true
                                _stopStaleReadAloud.tryEmit(Unit)
                            }
                            // Mark thinking block as done when text starts flowing
                            val thinkIdx = allToolBlocks.indexOfFirst { it.kind == "thinking" && it.id == "thinking_$turn" }
                            if (thinkIdx >= 0 && allToolBlocks[thinkIdx].toolStatus != ToolBlockStatus.SUCCESS) {
                                allToolBlocks[thinkIdx] = allToolBlocks[thinkIdx].copy(toolStatus = ToolBlockStatus.SUCCESS)
                            }
                            // T307: append-only on the StringBuilder; .toString()
                            // is taken once below at flush time, not per delta.
                            turnTextSb.append(chunk.text)
                            // Append to the trailing text block — or open a new one if the last
                            // block isn't a text block (i.e. a tool call or thinking was in between).
                            // This preserves the chronological interleaving of text and tool calls
                            // across a single assistant turn. The block's `content` field stays
                            // immutable String — we keep a parallel StringBuilder for the active
                            // block and materialise via .toString() only on flush.
                            val lastIdx = allToolBlocks.lastIndex
                            val monolithic = currentProvider.streamTextIsMonolithic
                            val activeSb = if (monolithic && turnTextBlockIdx >= 0 && currentTextBlockSb != null) {
                                // [T-android-tool-splits-reply-fix] Chat Completions
                                // content is ONE string per response — a content
                                // delta arriving after tool_calls deltas (qwen
                                // chunking artifact) is still part of the same
                                // pre-tool sentence. Merge it back instead of
                                // fabricating a post-tool text block, which split
                                // sentences mid-word in the chat UI. Scope: this
                                // streamed response only (see turnTextBlockIdx).
                                if (!loggedPostToolTextMerge &&
                                    allToolBlocks.subList(turnTextBlockIdx + 1, allToolBlocks.size).any { it.kind == "tool_use" }
                                ) {
                                    loggedPostToolTextMerge = true
                                    AppLogger.info(
                                        TAG_STREAM,
                                        "[T-android-tool-splits-reply-fix] post-tool_calls content delta merged into pre-tool text block (model=${currentProvider.model.id})",
                                    )
                                }
                                currentTextBlockSb!!.append(chunk.text)
                                currentTextBlockSb!!
                            } else if (!monolithic && lastIdx >= 0 && allToolBlocks[lastIdx].kind == "text" && currentTextBlockSb != null) {
                                currentTextBlockSb!!.append(chunk.text)
                                currentTextBlockSb!!
                            } else {
                                // New text run — either first text after a tool_use/thinking
                                // break, or first text in this turn. Open a fresh block AND
                                // a fresh accumulator. The new block's content carries the
                                // first delta verbatim; subsequent deltas append to the SB.
                                val freshSb = StringBuilder(chunk.text)
                                currentTextBlockSb = freshSb
                                val block = AssistantBlock(
                                    id = "text_${turn}_${allToolBlocks.size}",
                                    kind = "text",
                                    content = chunk.text,
                                )
                                if (monolithic) {
                                    // Single text block per response. If tool blocks
                                    // already arrived (content-after-tool_calls
                                    // chunking with no preface text), insert BEFORE
                                    // the first tool block of this turn so the
                                    // persisted order matches the canonical
                                    // {content, tool_calls} message shape.
                                    val firstToolIdx = (turnStartBlockIndex until allToolBlocks.size)
                                        .firstOrNull { allToolBlocks[it].kind == "tool_use" }
                                    if (firstToolIdx != null) {
                                        allToolBlocks.add(firstToolIdx, block)
                                        turnTextBlockIdx = firstToolIdx
                                    } else {
                                        allToolBlocks.add(block)
                                        turnTextBlockIdx = allToolBlocks.lastIndex
                                    }
                                } else {
                                    allToolBlocks.add(block)
                                }
                                freshSb
                            }
                            // T94 fix 2 + T256: tiered text-delta throttle. Mutate local
                            // state every delta (above) so block boundaries stay correct
                            // for ToolUseStart / ToolInputDelta which read allToolBlocks
                            // directly. Only push to _messages when the length-aware gate
                            // opens (or a newline lands during a short reply). Pending
                            // text lives in `pendingChunkSb` so the stream-end final
                            // flush at line ~3580 can drain it.
                            pendingChunkSb.append(chunk.text)
                            val len = turnTextSb.length
                            val unflushed = len - lastFlushedLen
                            val throttle = textDeltaThrottleMs(len)
                            val newlineFlush = len < 5_000 && chunk.text.contains('\n') && unflushed >= 50
                            val nowMs = System.currentTimeMillis()
                            if (nowMs - lastUiUpdateMs >= throttle || newlineFlush) {
                                lastUiUpdateMs = nowMs
                                lastFlushedLen = len
                                pendingChunkSb.setLength(0)
                                // Materialise SB → String for both the active block's
                                // content (so Compose sees an immutable snapshot) and
                                // for the assistant message body. These are O(n) calls
                                // but happen at throttled cadence, not per delta.
                                // (activeSb === currentTextBlockSb by construction.)
                                materializeActiveTextBlock()
                                val turnSnap = turnTextSb.toString()
                                withContext(Dispatchers.Main) {
                                    updateAssistantMessage(assistantId, accumulatedText + turnSnap, true, allToolBlocks)
                                }
                            }
                        }
                        is LLMStreamChunk.ToolUseStart -> {
                            // [T-dedupe-toolcallid] Rewrite duplicate id ASAP — the
                            // renamed value drives the AssistantBlock.id used by
                            // ToolCallComplete / ToolInputDelta lookups and ends
                            // up as the persisted tool_call_id on the next request.
                            val toolUseId = dedupeToolStartId(chunk.id)
                            // nanoMuse: tool ids and names are supplied by the provider.
                            if (!tamaV2Test) android.util.Log.d("ToolChain[VM]", "[turn=$turn] ToolUseStart id=$toolUseId name=${chunk.name}")
                            // Mark thinking block as done when tool use starts
                            val thinkIdx = allToolBlocks.indexOfFirst { it.kind == "thinking" && it.id == "thinking_$turn" }
                            if (thinkIdx >= 0 && allToolBlocks[thinkIdx].toolStatus != ToolBlockStatus.SUCCESS) {
                                allToolBlocks[thinkIdx] = allToolBlocks[thinkIdx].copy(toolStatus = ToolBlockStatus.SUCCESS)
                            }
                            // T154: when the last few text deltas landed inside the 50ms throttle
                            // window, the UI hadn't yet been pushed with the trailing text — and
                            // adding the tool_use block before that push freezes the preceding
                            // text fragment in StreamingMarkdownText (its `messageIsStreaming`
                            // flag flips off the next layout pass) with chars chopped off the
                            // end. Mirror iOS AnthropicAgentProvider.swift Step 1 / Step 2:
                            // first push the latest accumulated text *unthrottled* so the text
                            // block freezes at its complete value, yield to let Compose render
                            // it, then add the tool_use block in a separate transaction. The
                            // pendingChunkText/lastUiUpdateMs reset mirrors the throttle path
                            // so the next text delta doesn't try to flush stale state.
                            if (turnTextSb.isNotEmpty() && pendingChunkSb.isNotEmpty()) {
                                pendingChunkSb.setLength(0)
                                lastUiUpdateMs = System.currentTimeMillis()
                                lastFlushedLen = turnTextSb.length
                                // T307: pre-tool-use flush also materialises the
                                // active text block + a turn-text snapshot.
                                materializeActiveTextBlock()
                                // [T-android-tool-splits-reply-fix] Ordered mode:
                                // the tool block breaks the text run, so the next
                                // text delta opens a new block. Monolithic mode
                                // keeps the accumulator alive — same-response
                                // content deltas arriving after tool_calls merge
                                // back into the pre-tool text block instead.
                                if (!currentProvider.streamTextIsMonolithic) {
                                    currentTextBlockSb = null
                                }
                                val turnSnap = turnTextSb.toString()
                                withContext(Dispatchers.Main) {
                                    updateAssistantMessage(assistantId, accumulatedText + turnSnap, true, allToolBlocks)
                                }
                                yield()
                            }
                            // T256 tier 2: force the next ToolInputDelta to flush
                            // immediately by zeroing both gate timestamps. iOS does the
                            // same in .startToolUse (AIChatViewModel.swift:6075-6116) so
                            // the user sees the pill name/title arrive without waiting
                            // out the 1s/200ms gate.
                            lastFileToolInputMs = 0L
                            lastOtherToolInputMs = 0L
                            // Guard: only add if not already present (prevent duplicate blocks from repeated ToolUseStart)
                            if (allToolBlocks.none { it.id == toolUseId }) {
                                allToolBlocks.add(AssistantBlock(
                                    id = toolUseId,
                                    kind = "tool_use",
                                    toolName = chunk.name,
                                    toolStatus = ToolBlockStatus.STREAMING,
                                    toolTitle = friendlyToolTitle(chunk.name),
                                    startTimeMs = System.currentTimeMillis(),
                                ))
                                withContext(Dispatchers.Main) {
                                    updateAssistantMessage(assistantId, accumulatedText + turnTextSb.toString(), true, allToolBlocks)
                                }
                            }
                        }
                        is LLMStreamChunk.ToolInputDelta -> {
                            // [T-dedupe-toolcallid] Translate to the currently-in-flight
                            // renamed id so the per-tool ring + block lookup match
                            // the block that ToolUseStart created.
                            val toolInputId = dedupeToolInputId(chunk.id)
                            // nanoMuse: a tool id can itself contain private provider text.
                            if (!tamaV2Test) android.util.Log.d("ToolChain[VM]", "[turn=$turn] ToolInputDelta id=$toolInputId len=${chunk.accumulated.length}")
                            // Maintain a per-tool ring of the most recent `accumulated`
                            // snapshots so the preflight validator below can dump them
                            // when an empty/invalid call is detected. Cheap (single
                            // append + bounded trim) and lives outside any throttle so
                            // every delta lands here.
                            val ring = toolInputChunkRings.getOrPut(toolInputId) { mutableListOf() }
                            ring.add(chunk.accumulated)
                            if (ring.size > TOOL_INPUT_CHUNK_RING_MAX) {
                                // Drop from the front so we keep the most recent N.
                                ring.subList(0, ring.size - TOOL_INPUT_CHUNK_RING_MAX).clear()
                            }
                            val idx = allToolBlocks.indexOfFirst { it.id == toolInputId }
                            if (idx >= 0) {
                                val prev = allToolBlocks[idx]
                                // Stream-parse partial JSON (mirrors iOS extractPartialStringValue):
                                //   - pull "tool_title" out early so the pill header updates live
                                //   - keep the raw accumulated JSON in toolArgs so detail-sheet
                                //     renderers (extractShellCommand, args.optString("command"), …)
                                //     can pick up fields as they appear.
                                //   - leave content empty during streaming (real output arrives
                                //     after ToolCallComplete).
                                val partialTitle = if (tamaV2Test && prev.toolName == ai.tama.tools.ImageGenerationTool.NAME) null
                                    else extractPartialStringValue("tool_title", chunk.accumulated)
                                val liveTitle = when {
                                    !partialTitle.isNullOrEmpty() -> partialTitle
                                    prev.toolTitle.isNotEmpty() && prev.toolTitle != prev.toolName -> prev.toolTitle
                                    else -> friendlyToolTitle(prev.toolName)
                                }
                                allToolBlocks[idx] = prev.copy(
                                    toolArgs = chunk.accumulated,
                                    toolTitle = liveTitle,
                                    content = "",
                                )
                                // nanoMuse: the words under the face follow the pill — as soon as the
                                // model's tool_title is in, the status line says it (not only at dispatch).
                                if (!partialTitle.isNullOrEmpty() && partialTitle != SessionActivityTracker.currentToolTitle.value) {
                                    SessionActivityTracker.updateToolStatus(
                                        status = "Running: ${prev.toolName}",
                                        toolName = prev.toolName,
                                        isRunning = true,
                                        toolTitle = partialTitle,
                                    )
                                }
                                // T256 tier 2: gate UI push by tool kind. file_write/file_edit
                                // pump multi-KB JSON through the SSE — pushing every delta
                                // pegs the UI thread for no readable benefit (the user can't
                                // skim a partial JSON blob anyway). Mirrors iOS
                                // AIChatViewModel.swift:6229-6259 (1s file / 200ms other).
                                // Local state above is mutated unconditionally so when the
                                // gate eventually opens — or ToolCallComplete force-flushes —
                                // the latest accumulated args are pushed.
                                val toolName = prev.toolName
                                val isHeavyFileTool = toolName == "file_write" || toolName == "file_edit"
                                val gateMs = if (isHeavyFileTool) 1_000L else 200L
                                val nowMs = System.currentTimeMillis()
                                val lastTs = if (isHeavyFileTool) lastFileToolInputMs else lastOtherToolInputMs
                                if (nowMs - lastTs >= gateMs) {
                                    if (isHeavyFileTool) lastFileToolInputMs = nowMs
                                    else lastOtherToolInputMs = nowMs
                                    withContext(Dispatchers.Main) {
                                        updateAssistantMessage(assistantId, accumulatedText + turnTextSb.toString(), true, allToolBlocks)
                                    }
                                }
                            }
                        }
                        is LLMStreamChunk.ToolCallComplete -> {
                            // [T-dedupe-toolcallid] Rewrite duplicate id so the
                            // persisted tool_calls list, the block lookup, and
                            // the downstream tool-result join all key on the
                            // same value (matches the rename applied at start).
                            val toolCompleteId = dedupeToolCompleteId(chunk.id)
                            val loggedToolArgs = if (chunk.name == ai.tama.tools.ImageGenerationTool.NAME) "<omitted>" else chunk.args.toString().take(300)
                            // nanoMuse: no tool arguments or provider-supplied identifiers in parallel logcat.
                            if (!tamaV2Test) android.util.Log.d("ToolChain[VM]", "[turn=$turn] ToolCallComplete id=$toolCompleteId name=${chunk.name} args=$loggedToolArgs")
                            toolCalls.add(Triple(toolCompleteId, chunk.name, chunk.args))
                            // [T-android-gemini3-thoughtsig / #179] Stash the Gemini
                            // 3.x thought signature keyed by the (deduped) tool call id.
                            chunk.thoughtSignature?.let { toolCallSignatures[toolCompleteId] = it }
                            val idx = allToolBlocks.indexOfFirst { it.id == toolCompleteId }
                            if (idx >= 0) {
                                val providedTitle = if (tamaV2Test && chunk.name == ai.tama.tools.ImageGenerationTool.NAME) null
                                    else chunk.args.optString("tool_title", "").takeIf { it.isNotEmpty() }
                                val title = providedTitle ?: friendlyToolTitle(chunk.name)
                                // PENDING — JSON params fully received, waiting for execution
                                // dispatcher to invoke the tool. executeTool() flips to RUNNING.
                                allToolBlocks[idx] = allToolBlocks[idx].copy(
                                    toolStatus = ToolBlockStatus.PENDING,
                                    toolTitle = title,
                                    toolArgs = chunk.args.toString(),
                                    content = "", // Clear ToolInputDelta JSON accumulation before real output arrives
                                    // [T-android-gemini3-thoughtsig / #179] Persist the
                                    // signature onto the block so buildTurnParts (the DB
                                    // path) round-trips it. Preserve any prior value if
                                    // this chunk lacked one.
                                    thoughtSignature = chunk.thoughtSignature ?: allToolBlocks[idx].thoughtSignature,
                                )
                                withContext(Dispatchers.Main) {
                                    updateAssistantMessage(assistantId, accumulatedText + turnTextSb.toString(), true, allToolBlocks)
                                }
                            }
                        }
                        is LLMStreamChunk.Usage -> {
                            lastUsage = chunk.usage
                            // Usage chunks may split input and output; retain the largest observed
                            // values even if the stream is cancelled or later fails.
                            nmMeasuredInput = maxOf(nmMeasuredInput, ContextEstimate.inputTokens(chunk.usage))
                            nmMeasuredOutput = maxOf(nmMeasuredOutput, chunk.usage.outputTokens.coerceAtLeast(0))
                            // nanoMuse: retain the last nonempty input count and observe it once.
                            if (ContextEstimate.inputTokens(chunk.usage) > 0) requestUsage = chunk.usage
                            // Update context token count for next turn's dynamicMaxTokens()
                            // and publish to _lastTurnContextTokens so the ContextPolicy
                            // gate in [checkContextBeforeSend] can see the latest pressure
                            // without a DB round-trip.
                            // nanoMuse: calibrate only input actually reported by this chunk (#719).
                            val actualContextTokens =
                                io.github.nanomuse.chat.ContextEstimate.inputTokens(chunk.usage)
                            if (actualContextTokens > 0) {
                                lastContextTokens = actualContextTokens
                                _lastTurnContextTokens.value = lastContextTokens
                            }
                        }
                        is LLMStreamChunk.ReasoningContent -> {
                            // Opaque reasoning blob (DeepSeek/Kimi reasoning_content) — record
                            // on the last assistant turn so it echoes back on the next request.
                            // Empty strings are preserved (DeepSeek V4 emits "" on non-thinking
                            // turns and we must round-trip exactly that). No live UI surface;
                            // the thinking panel is driven by ThinkingDelta events above.
                            turnReasoningBlob = chunk.content
                        }
                        is LLMStreamChunk.Finished -> {
                            // T321: stash for empty-turn diagnostic logging below.
                            turnFinishReason = chunk.stopReason
                        }
                        is LLMStreamChunk.Started -> { /* no-op */ }
                        is LLMStreamChunk.MediaAttachment -> {
                            // [T-codex-gpt-image2-oauth-android] Model-generated
                            // media (gpt-image-2 image). Inline chat display is out
                            // of scope for this change — the image is delivered via
                            // sendMessage→LLMResponse.mediaAttachments for the
                            // minis-model-use CLI path. No-op here so the chat agent
                            // loop compiles with the new chunk variant.
                        }
                    }
                        }  // end collect
                        if (nmTextToolTranscript) { // nanoMuse: keep complete native calls, not partial pills from the same response.
                            nmDropUnfinishedTranscriptCalls(allToolBlocks, turnStartBlockIndex, toolCalls)
                        }
                        // nanoMuse: a closed, purely textual imitation is a local refusal even
                        // without a finish marker. It must not cause a resend as an empty drop.
                        val transcriptOnly = nmTextToolTranscript && toolCalls.isEmpty()
                        if (tamaV2Test && !transcriptOnly && (turnFinishReason == null ||
                                (toolCalls.isNotEmpty() && !ai.tama.router.GroupFallback.mayExecuteTools(turnFinishReason)))) {
                            // nanoMuse: do not execute a tool assembled from a dropped, truncated
                            // or refused response. A partial image call also consumes this turn's
                            // image attempt so a retry cannot turn it into an unexpected POST.
                            if (toolCalls.any { it.second == ai.tama.tools.ImageGenerationTool.NAME }) {
                                nmImageGuard.consume(truncated = true)
                            }
                            val message = context.getString(R.string.nm_stream_unconfirmed)
                            if (turnFinishReason == null) throw LLMError.TransientError(message)
                            else throw LLMError.ProviderError(message)
                        }
                        val nmModelTextPresent = !nmTextToolTranscript && turnTextSb.isNotBlank() // nanoMuse
                        val nmCleanCompletion = ai.tama.router.GroupFallback.completed(
                            turnFinishReason, nmModelTextPresent, toolCalls.isNotEmpty(),
                        )
                        if (nmTicket != null && (if (tamaV2Test) nmCleanCompletion else turnFinishReason != null)) {
                            val config = providerRepository.config.value
                            val entry = config.modelEntries.find { it.id == _activeEntryId.value && it.model.id == currentProvider.model.id }
                            if (entry != null) {
                                val latency = (android.os.SystemClock.elapsedRealtime() - nmDispatchAt).coerceAtLeast(0L)
                                // nanoMuse: generation check and health update must be atomic with
                                // account invalidation; the selected client supplied the version.
                                if (tamaV2Test && (nmAutoTurn != null || nmManualFallback != null)) {
                                    AutoModelRuntime.runIfCurrent(entry.providerInstanceId, nmDispatchAccountVersion) {
                                        AutoModelRuntime.health.success(entry.id, entry.providerInstanceId, latency)
                                    }
                                } else if (nmAutoTurn == null ||
                                    nmDispatchAccountVersion == AutoModelRuntime.accountVersion(entry.providerInstanceId)) {
                                    AutoModelRuntime.health.success(entry.id, entry.providerInstanceId, latency)
                                }
                            }
                        }
                        // nanoMuse: a clean tool request is intermediate. Persist only a final,
                        // nonempty answer, and compare against the original DB binding atomically.
                        if (nmFallbackCommit != null && ai.tama.router.GroupFallback.confirmsRoute(
                                turnFinishReason, nmModelTextPresent, toolCalls.isNotEmpty(),
                            )) withContext(NonCancellable + Dispatchers.Main) {
                            fun routeStillValid(): Boolean {
                                val live = providerRepository.config.value
                                val entry = live.modelEntries.find { it.id == _activeEntryId.value && it.model.id == currentProvider.model.id }
                                val instance = entry?.let { found -> live.instances.find { it.id == found.providerInstanceId } }
                                val selectedGroup = _selectedGroupId.value
                                return entry != null && instance != null &&
                                    ai.tama.router.GroupFallback.eligible(entry.isHidden, instance.isEnabled,
                                        instance.providerType.isUsable, providerRepository.hasAnyCredential(instance),
                                        AutoModelStore.approved(context, AutoModelStore.identity(entry, instance))) &&
                                    (selectedGroup == null || live.modelGroups.any { it.id == selectedGroup }) &&
                                    nmRouteFingerprint(currentProvider) == AutoModelStore.historyFingerprint(context, instance) &&
                                    (nmAutoTurn == null || (nmDispatchAccountVersion == AutoModelRuntime.accountVersion(instance.id) &&
                                        nmAutoActiveChoice?.let(::nmAutoChoiceStillEligible) == true)) &&
                                    (nmManualFallback == null || nmFallbackStillEligible(checkNotNull(nmManualFallback), nmRequireFree()))
                            }
                            fun stillSelected() = nmFallbackCommit.shouldRestore(
                                _activeEntryId.value, _selectedGroupId.value,
                                sameClient = this@ChatViewModel.currentProvider === currentProvider,
                                sameSession = nmLoopSession == realSessionId.ifEmpty { sessionId },
                            )
                            val expected = nmPersistedBinding
                            val config = providerRepository.config.value
                            val entry = config.modelEntries.find { it.id == _activeEntryId.value && it.model.id == currentProvider.model.id }
                            val selectedGroup = _selectedGroupId.value
                            val group = selectedGroup?.let { id -> config.modelGroups.find { it.id == id } }
                            if (expected != null && entry != null && nmLoopJob?.isActive == true &&
                                stillSelected() && routeStillValid()) {
                                val keepGroup = group != null && (entry.id in group.memberEntryIds || nmAutoTurn != null)
                                val binding = if (keepGroup && group != null) {
                                    JSONObject().put("type", "group").put("groupId", group.id).put("lastEntryId", entry.id).apply {
                                        // Keep the preferred group member when an automatic route is outside it.
                                        if (nmAutoTurn != null) {
                                            nmPreferredAutoEntryId?.takeIf { it in group.memberEntryIds }
                                                ?.let { put("preferredEntryId", it) }
                                            if (entry.id !in group.memberEntryIds) put("autoFallback", true)
                                        }
                                    }
                                } else JSONObject().put("type", "entry").put("entryId", entry.id)
                                val replacement = ai.tama.chat.SessionBindingSnapshot(binding.toString(), entry.model.id)
                                // nanoMuse: compensate even after cancellation or navigation, unless a newer write won.
                                val confirmation = ai.tama.chat.FallbackBindingConfirmation.confirm(
                                    isCurrent = { nmLoopJob?.isActive == true && stillSelected() && routeStillValid() },
                                    write = {
                                        try { chatRepository.nmTryFallbackBinding(nmLoopSession, expected, replacement) }
                                        catch (_: Exception) { Log.w(TAG, "Fallback binding could not be saved"); null }
                                    },
                                    accept = {
                                        nmFallbackCommit.confirmed(
                                            finished = true, activeEntryId = _activeEntryId.value, activeGroupId = _selectedGroupId.value,
                                            sameClient = this@ChatViewModel.currentProvider === currentProvider, sameRoute = true,
                                            sameSession = nmLoopSession == realSessionId.ifEmpty { sessionId },
                                        ) != null
                                    },
                                    restore = { version ->
                                        try { chatRepository.nmRestoreFallbackBinding(nmLoopSession, version, replacement, expected) }
                                        catch (_: Exception) { Log.w(TAG, "Fallback binding could not be restored"); false }
                                    },
                                )
                                if (confirmation == ai.tama.chat.FallbackBindingConfirmation.Outcome.CONFIRMED) {
                                    nmPersistedBinding = replacement
                                    if (!keepGroup) {
                                        _selectedGroupId.value = null
                                        _selectedGroupName.value = ""
                                    }
                                    if (nmAutoTurn == null) {
                                        nmPreferredAutoEntryId = entry.id
                                        val infoIndex = allToolBlocks.indexOfFirst { it.id == "fallback_info_$turn" }
                                        val source = nmGroupSwitchSource
                                        val reason = nmGroupSwitchReason
                                        if (infoIndex >= 0 && source != null && reason != null) {
                                            allToolBlocks[infoIndex] = allToolBlocks[infoIndex].copy(content = context.getString(
                                                R.string.nm_auto_switch_reason, source, reason, entry.model.displayName,
                                            ))
                                        }
                                    }
                                    providerRepository.lastUsedEntryId = entry.id
                                    nmConfirmedRoute = captureConfirmedRoute()
                                }
                            }
                        }
                        // nanoMuse: only the actual cap of this completed response is confirmed;
                        // the context budget might have lowered it further during the wait.
                        pendingOutput?.takeIf {
                            it.provider === currentProvider && it.model == currentProvider.model.id && it.route == durableOutputKey
                        }?.let { accepted ->
                            val confirmed = ai.tama.net.ProviderRecovery.confirmedOutput(
                                accepted.limit, lastRequestedOutput, if (tamaV2Test) nmCleanCompletion else turnFinishReason != null,
                            )
                            if (confirmed != null) {
                                accepted.route?.let { key ->
                                    runCatching { nmOutputLimitStore.save(key, accepted.model, confirmed) }
                                }
                                withContext(Dispatchers.Main) {
                                    appendSystemInfo(context.getString(R.string.nm_reach_output_adjusted, confirmed), "info")
                                }
                                pendingOutput = null
                            }
                        }
                        // nanoMuse: persist one final input sample, never partial or failed requests.
                        requestUsage?.let { usage ->
                            usageMeter.observe(requestSnapshot, ContextEstimate.inputTokens(usage), requestEstimate)
                            if (contextEstimate.observe(ContextEstimate.inputTokens(usage), requestEstimate)) {
                                calibrationKey?.let { key ->
                                    nmCalibrationStore.save(key, currentProvider.model.id, contextEstimate)
                                }
                            }
                        }
                        // T94 fix 2: flush any text that landed in the throttle
                        // window after the last UI tick. The retry-rollback /
                        // turn-finalize paths below assume _messages reflects all
                        // accumulated text-deltas, so we must not leave the last
                        // 0-50ms worth on the floor.
                        if (pendingChunkSb.isNotEmpty()) {
                            pendingChunkSb.setLength(0)
                            // T307: also flush the active text block's pending
                            // tail and snapshot turnText.
                            materializeActiveTextBlock()
                            val turnSnap = turnTextSb.toString()
                            withContext(Dispatchers.Main) {
                                updateAssistantMessage(assistantId, accumulatedText + turnSnap, true, allToolBlocks)
                            }
                        }
                        // T256: reset throttle bookkeeping for the next turn so the
                        // first delta of the next assistant message fires immediately
                        // rather than coalescing against this turn's stale baseline.
                        lastFlushedLen = 0
                        lastUiUpdateMs = 0L
                        lastFileToolInputMs = 0L
                        lastOtherToolInputMs = 0L
                        collectDone = true
                        // Stream completed without error — clear any lingering retry UI state.
                        if (_autoRetryAttempt.value != 0 || _autoRetryCountdown.value != 0) {
                            _autoRetryAttempt.value = 0
                            _autoRetryCountdown.value = 0
                        }
                        } finally {
                            // [T-STALL-DIAG] Always stop the first-chunk watchdog —
                            // success, error, or cancellation — so it can never
                            // outlive its turn and spam the log.
                            firstChunkWatchdog.cancel()
                            if (!firstChunkSeen.get()) {
                                println(
                                    "[T-STALL-DIAG] stream ENDED-WITHOUT-CHUNK sid=$diagSid turn=$turn " +
                                        "elapsedMs=${android.os.SystemClock.elapsedRealtime() - streamStartMs}",
                                )
                            }
                        }
                    } catch (e: Exception) {
                        // nanoMuse: a cancelled job must never start another request, even when
                        // its CancellationException carries a cause; active flow wrappers may unwrap.
                        if (e is CancellationException) {
                            kotlinx.coroutines.currentCoroutineContext().ensureActive()
                            if (e.cause == null) throw e
                        }
                        if (e is AutoDispatchBlocked && nmAutoTurn != null) {
                            // Nothing was sent in this attempt. A concurrent chat may have
                            // consumed the budget or the person may have revoked consent.
                            nmAutoLocalBlocks[e.entryId] = e.explanation
                            nmAutoTurn.exclude(e.entryId)
                            nmAutoActivate(nmAutoSelect(null))
                            preparedMessages = null
                            pendingOutput = null
                            outputRetried = false
                            rateRetried = false
                            retryAttempt = 0
                            continue
                        }
                        val actual = unwrapFlowException(e)
                        // nanoMuse: a cost refusal is terminal. A recipient refusal for a personal key
                        // can skip that entry, never retry the same key at a different address.
                        if (actual is LocalAttachmentVision || actual is ai.tama.pricing.ModelCostGuard.Blocked) throw actual
                        val recipientBlocked = actual is ai.tama.providers.KeyDestinationGuard.Blocked ||
                            (nmOwnKeyTurn && ai.tama.providers.KeyDestinationGuard.causedByBlock(e))
                        if (recipientBlocked && !nmOwnKeyTurn) throw actual
                        val decision = if (nmAutoTurn != null || nmFallbackCommit != null)
                            ai.tama.router.AutoModelFailure.classify(actual, nmRequestTools.isNotEmpty(),
                                switchOnAmbiguousAccessDenied = !tamaV2Test, ownKeyTurn = nmOwnKeyTurn,
                                ownKeyAutomatic = nmOwnKeyTurn && nmAutoTurn != null)
                        else null
                        if (nmAutoTurn != null && !AutoModelStore.enabled(context)) throw actual
                        val isRateLimit = actual is com.openminis.app.data.model.LLMError.RateLimited
                        // nanoMuse: a token count such as 5000 in a 400 is not an HTTP 500.
                        val reach = (actual as? LLMError)?.nmProviderReach
                        if (tamaV2Test && nmDispatchStarted && reach?.kind == io.github.nanomuse.net.ProviderReach.Kind.NO_CREDIT) {
                            nmOwnClients[currentProvider]?.let {
                                providerRepository.tamaRecordPaymentRefusal(it.providerId, currentProvider.model.id, nmDispatchAccountVersion)
                            }
                        }
                        if (tamaV2Test && nmOwnClients[currentProvider] != null &&
                            nmLearnZeroSpendLimit(currentProvider, nmDispatchAccountVersion, reach)) {
                            nmForceFreeRemainder = true
                        }
                        // nanoMuse: Manual still never replays scoped chat. Auto can try
                        // another approved route only before receiving output, and only for
                        // a classified failure. Cost protection remains on for this turn.
                        if (nmDispatchedFreeChat) {
                            if (!ai.tama.router.AutoModelFailure.canSwitchFreeChat(decision,
                                    nmOwnKeyTurn && nmAutoTurn != null, nmReceivedFreeChatChunk)) throw actual
                            nmForceFreeRemainder = true
                            // An alias of the same saved account/model is not an alternate route.
                            nmAutoCandidate?.let { nmFailedFreeRoutes.add(it.providerId to currentProvider.model.id) }
                        }
                        val freeOnlyBlocked = actual is ai.tama.pricing.FreeModelList.Blocked
                        val is5xx = reach?.httpStatus?.let { it in 500..599 } ?: (
                            actual is com.openminis.app.data.model.LLMError.ProviderError &&
                                Regex("""(?:\[5\d\d\]|\bHTTP\s+5\d\d\b)""", RegexOption.IGNORE_CASE).containsMatchIn(actual.detail)
                        )
                        // Auto-retry on transient network/5xx/transient errors on the SAME provider
                        // before considering a fallback (mirrors iOS streamWithAutoRetry).
                        val sizeRejection = reach?.kind == io.github.nanomuse.net.ProviderReach.Kind.REQUEST_TOO_LARGE ||
                            reach?.kind == io.github.nanomuse.net.ProviderReach.Kind.RESPONSE_LIMIT
                        val isTransient = !sizeRejection && (actual is com.openminis.app.data.model.LLMError.NetworkError ||
                            actual is com.openminis.app.data.model.LLMError.TransientError || is5xx)
                        // nanoMuse: a real HTTP 413 descends the profile ladder before any
                        // fallback. Retry only if the system and schema really got smaller;
                        // the completed tool results in history are never executed again.
                        val smallerProfile = if (reach?.httpStatus == 413 &&
                            reach.kind == io.github.nanomuse.net.ProviderReach.Kind.REQUEST_TOO_LARGE) {
                            nmAttempt?.let { rejected ->
                                val history = preparedMessages ?: applyRequestImageBudget(nmRequestHistory(), preview = true)
                                TurnRequestPlanner.smallerAfter413(
                                    rejected, nmCurrentInput, nmOriginalsForRequest(), nmProviderPrefix(),
                                ) { prompt, tools ->
                                    val raw = ContextEstimate.request(history, prompt, tools, imageTokens = BPETokenizer::countImageTokens)
                                    maxOf(raw, contextEstimate.estimate(raw))
                                }?.takeIf { next -> !nmNeedsAttachmentRead() || next.tools.any { it.name == ReadImageTool.NAME } }
                            }
                        } else null
                        // nanoMuse: one server-overflow retry is allowed only after local work
                        // measurably shrinks the same request. No blind resend of identical history.
                        val ownInputOverflow = nmOwnKeyTurn && !recipientBlocked &&
                            ai.tama.router.LargerContext.serverRejected(reach?.httpStatus, reach?.originalMessage)
                        var recoveredContext = false
                        if (!nmDispatchedFreeChat && smallerProfile == null && !contextOverflowRetried &&
                            (if (nmOwnKeyTurn) ownInputOverflow else isContextTooLargeError(actual))) {
                            contextOverflowRetried = true
                            val before = measureRawTokens()
                            prepareContext(force = true)
                            recoveredContext = measureRawTokens() < before
                        }
                        // nanoMuse: a verified upper bound changes the next request; a short 429
                        // gets one bounded wait. Neither path repeats already executed tools.
                        val outputRetry = ai.tama.net.ProviderRecovery.outputRetry(reach, lastRequestedOutput, outputRetried)
                        val switchBeforeRetry = nmOwnKeyTurn && remainingFallbacks.isNotEmpty() &&
                            ai.tama.router.GroupFallback.canSwitch(decision, sizeRejection)
                        val rateDelay = if (isRateLimit && nmAutoTurn == null && !switchBeforeRetry)
                            ai.tama.net.ProviderRecovery.rateDelay(reach, rateRetried) else null
                        if (!nmDispatchedFreeChat && (smallerProfile != null ||
                            (((isTransient && nmAutoTurn == null && !switchBeforeRetry) || recoveredContext || outputRetry != null || rateDelay != null) &&
                                retryAttempt < AUTO_RETRY_DELAYS_SEC.size))) {
                            if (smallerProfile != null) {
                                nmInstall(smallerProfile)
                                preparedMessages = null // recalculate the context view for this smaller shape
                                withContext(Dispatchers.Main) {
                                    appendSystemInfo(context.getString(R.string.nm_router_retry_smaller), "info")
                                }
                            }
                            if (outputRetry != null) {
                                outputRetried = true
                                pendingOutput = PendingOutputLimit(currentProvider, durableOutputKey, currentProvider.model.id, outputRetry)
                            }
                            if (rateDelay != null) rateRetried = true
                            val delaySec = when {
                                smallerProfile != null || recoveredContext || outputRetry != null -> 0
                                rateDelay != null -> rateDelay
                                else -> AUTO_RETRY_DELAYS_SEC[retryAttempt]
                            }
                            // Profile steps have their own finite ladder; they must not consume
                            // or be suppressed by the unrelated transient retry counter.
                            if (smallerProfile == null) retryAttempt += 1
                            val errDesc = actual.message ?: actual.javaClass.simpleName
                            if (tamaV2Test) Log.w(TAG, "Retrying provider request after a classified failure")
                            else Log.w(TAG, "🔁 Transient error on ${currentProvider.model.displayName}, retry $retryAttempt/${AUTO_RETRY_DELAYS_SEC.size} in ${delaySec}s: $errDesc")
                            withContext(Dispatchers.Main) {
                                _autoRetryAttempt.value = retryAttempt
                                // nanoMuse: the new retry paths state only what is actually happening.
                                val status = when {
                                    smallerProfile != null -> context.getString(R.string.nm_router_retry_smaller)
                                    outputRetry != null -> context.getString(R.string.nm_reach_output_retry, outputRetry)
                                    rateDelay != null -> context.getString(R.string.nm_reach_rate_wait, delaySec)
                                    is5xx -> context.getString(R.string.nm_reach_server_retry)
                                    else -> "$errDesc — retrying ($retryAttempt/${AUTO_RETRY_DELAYS_SEC.size})…"
                                }
                                // nanoMuse: a retry in the parallel build is not yet a terminal error card.
                                if (!tamaV2Test) setTransientInlineError(status)
                            }
                            try {
                                for (remaining in delaySec downTo 1) {
                                    _autoRetryCountdown.value = remaining
                                    if (!tamaV2Test && rateDelay != null) withContext(Dispatchers.Main) {
                                        setTransientInlineError(context.getString(R.string.nm_reach_rate_wait, remaining))
                                    }
                                    kotlinx.coroutines.delay(1000)
                                }
                            } finally {
                                _autoRetryCountdown.value = 0
                            }
                            // Clear inline error so the retry attempt can start cleanly.
                            withContext(Dispatchers.Main) {
                                clearInlineError()
                            }
                            // Roll back partial blocks from the failed stream attempt so the retried
                            // stream's deltas don't double-append on top of stale content. Previous
                            // turns (everything before turnStartBlockIndex) are preserved.
                            if (allToolBlocks.size > turnStartBlockIndex) {
                                while (allToolBlocks.size > turnStartBlockIndex) {
                                    allToolBlocks.removeAt(allToolBlocks.size - 1)
                                }
                                // [T-android-fallback-text-rewind] Keep this turn's
                                // already-streamed text on screen across the rollback.
                                // `accumulatedText` only folds in `turnTextSb` after the
                                // while loop completes successfully, so passing bare
                                // `accumulatedText` here would visibly rewind everything
                                // the user already read this turn. The next attempt
                                // streams into a fresh `turnTextSb` and re-publishes
                                // `accumulatedText + newTurnText`, so this transient
                                // value is overwritten cleanly (no duplication).
                                withContext(Dispatchers.Main) {
                                    updateAssistantMessage(assistantId, accumulatedText + turnTextSb.toString(), true, allToolBlocks)
                                }
                            }
                            // T307: SB-based per-turn accumulators reset.
                            turnTextSb.setLength(0)
                            currentTextBlockSb = null
                            // [T-android-tool-splits-reply-fix] The tracked turn
                            // text block was just rolled back with the rest of
                            // this turn's partial blocks.
                            turnTextBlockIdx = -1
                            turnThinking.clear()
                            toolCalls.clear()
                            toolCallSignatures.clear()  // [T-android-gemini3-thoughtsig / #179]
                            // T94 fix 2 + T256: throttle bookkeeping is per-stream
                            // attempt; reset alongside the partial-block rollback so
                            // the next attempt's first delta fires through immediately
                            // rather than coalescing against stale baselines.
                            pendingChunkSb.setLength(0)
                            lastUiUpdateMs = 0L
                            lastFlushedLen = 0
                            lastFileToolInputMs = 0L
                            lastOtherToolInputMs = 0L
                            continue  // retry on same provider
                        }
                        // nanoMuse: distinguish an exhausted LEAN request from a successful
                        // downgrade; retain the original provider diagnostic on the error card.
                        if (reach?.httpStatus == 413 && nmRoute.profile == Profile.LEAN) {
                            withContext(Dispatchers.Main) {
                                appendSystemInfo(context.getString(R.string.nm_router_lean_too_large), "info")
                            }
                        }
                        // Retries exhausted or non-retryable — proceed to fallback / throw.
                        _autoRetryAttempt.value = 0
                        _autoRetryCountdown.value = 0
                        // [T-android-timeout-while-running] Clear any transient
                        // inline error from the prior retry attempts before we
                        // either fall back (loop continues with a new provider)
                        // or throw (terminal setInlineError below re-sets it
                        // with the final non-retryable message). Without this,
                        // a transient banner from the previous attempt could
                        // linger as the new provider starts streaming — the
                        // updateAssistantMessage(isStreaming=true) defense
                        // catches it on the next delta, but clearing here
                        // makes the intent explicit and avoids a one-frame
                        // flash of the stale banner.
                        withContext(Dispatchers.Main) { clearInlineError() }
                        if (ownInputOverflow && nmAutoTurn == null) {
                            throw LLMError.ProviderError(context.getString(R.string.nm_own_context_limit))
                        }
                        if (nmAutoTurn != null) {
                            // nanoMuse: an explicit server input overflow can retry only on a larger,
                            // still-approved route, after the existing deterministic reduction failed.
                            val larger = if (ownInputOverflow) {
                                val prior = checkNotNull(nmAutoCandidate).entryId
                                nmAutoLocalBlocks[prior] = context.getString(R.string.nm_auto_reason_context)
                                val choice = try { nmAutoSelect(null, largerThanWindow = requestBudget.window) }
                                    catch (_: NoLargerContext) {
                                        throw LLMError.ProviderError(context.getString(R.string.nm_own_context_limit))
                                    }
                                nmAutoTurn.exclude(prior)
                                choice
                            } else null
                            // A bug, malformed request, safety refusal or cancellation must not
                            // silently trigger another potentially billable provider.
                            if (larger == null && decision == null && !recipientBlocked && !freeOnlyBlocked) throw actual
                            val failed = checkNotNull(nmAutoCandidate)
                            val expectedVersion = nmDispatchAccountVersion
                            // nanoMuse: checking a version and then recording separately permits
                            // invalidation between them. Commit each result under the same lock.
                            val recorded = if (tamaV2Test) when (decision) {
                                is ai.tama.router.AutoModelFailure.Decision.Cooldown ->
                                    AutoModelRuntime.runIfCurrent(failed.providerId, expectedVersion) {
                                        nmAutoTurn.fail(failed.entryId, failed.providerId, decision.reason,
                                            decision.retryAfterSeconds, decision.retryAfterPresent)
                                    }
                                ai.tama.router.AutoModelFailure.Decision.UnsupportedTools ->
                                    nmAutoIdentity?.let { AutoModelStore.noteUnsupportedToolsIfCurrent(context, it, expectedVersion) } == true
                                null -> false
                            } else if (expectedVersion != null && expectedVersion == AutoModelRuntime.accountVersion(failed.providerId)) {
                                when (decision) {
                                    is ai.tama.router.AutoModelFailure.Decision.Cooldown ->
                                        nmAutoTurn.fail(failed.entryId, failed.providerId, decision.reason,
                                            decision.retryAfterSeconds, decision.retryAfterPresent)
                                    ai.tama.router.AutoModelFailure.Decision.UnsupportedTools -> {
                                        nmAutoIdentity?.let { AutoModelStore.noteUnsupportedTools(context, it) }
                                        nmAutoLocalBlocks[failed.entryId] = context.getString(R.string.nm_auto_reason_capability)
                                        nmAutoTurn.exclude(failed.entryId)
                                    }
                                    null -> Unit
                                }
                                true
                            } else false
                            if (larger != null) {
                                // This is local to the request shape, not a provider health verdict.
                            } else if (recipientBlocked) {
                                nmAutoLocalBlocks[failed.entryId] = context.getString(R.string.nm_key_destination_blocked)
                                nmAutoTurn.exclude(failed.entryId)
                            } else if (freeOnlyBlocked) {
                                nmAutoLocalBlocks[failed.entryId] = context.getString(R.string.nm_free_chat_choose)
                                nmAutoTurn.exclude(failed.entryId)
                            } else if (!recorded) {
                                // Never transfer an old in-flight error to a replacement account.
                                nmAutoLocalBlocks[failed.entryId] = context.getString(R.string.nm_auto_reason_consent)
                                nmAutoTurn.exclude(failed.entryId)
                            } else if (tamaV2Test && decision == ai.tama.router.AutoModelFailure.Decision.UnsupportedTools) {
                                nmAutoLocalBlocks[failed.entryId] = context.getString(R.string.nm_auto_reason_capability)
                                nmAutoTurn.exclude(failed.entryId)
                            }
                            // Only uncommitted stream fragments are discarded. Tool calls/results
                            // from previous successful iterations remain in agentHistory.
                            while (allToolBlocks.size > turnStartBlockIndex) allToolBlocks.removeAt(allToolBlocks.size - 1)
                            withContext(Dispatchers.Main) {
                                updateAssistantMessage(assistantId, accumulatedText + turnTextSb.toString(), true, allToolBlocks)
                            }
                            turnTextSb.setLength(0)
                            currentTextBlockSb = null
                            turnTextBlockIdx = -1
                            turnThinking.clear()
                            toolCalls.clear()
                            toolCallSignatures.clear()
                            pendingChunkSb.setLength(0)
                            lastUiUpdateMs = 0L
                            lastFlushedLen = 0
                            lastFileToolInputMs = 0L
                            lastOtherToolInputMs = 0L
                            nmAutoActivate(larger ?: nmAutoSelect(null), largerWindow = larger != null)
                            preparedMessages = null
                            pendingOutput = null
                            outputRetried = false
                            rateRetried = false
                            contextOverflowRetried = false
                            retryAttempt = 0
                            continue
                        }
                        // nanoMuse: never forward an unchanged size/output rejection to a group
                        // model. Profile downgrade and an output-cap retry need their own guards.
                        val shouldFallback = if (nmFallbackCommit != null) {
                            // nanoMuse: even the "always" strategy must not forward a generic
                            // 403, malformed request, safety refusal or cancellation.
                            recipientBlocked || freeOnlyBlocked || ai.tama.router.GroupFallback.canSwitch(decision, sizeRejection)
                        } else !sizeRejection && (isRateLimit || is5xx ||
                            fallbackStrategy == com.openminis.app.data.model.FallbackStrategy.always)
                        if (nmFallbackCommit != null && this@ChatViewModel.currentProvider !== currentProvider) throw actual
                        val nextCandidate = if (!shouldFallback) null else if (nmFallbackCommit == null) {
                            remainingFallbacks.removeFirstOrNull()
                        } else {
                            // Candidates were captured before network retries. Do not dispatch to a
                            // model hidden, removed, disabled or repointed while we were waiting.
                            var eligible: FallbackCandidate? = null
                            while (eligible == null && remainingFallbacks.isNotEmpty()) {
                                val candidate = remainingFallbacks.removeAt(0)
                                if (nmFallbackStillEligible(candidate, nmRequireFree())) eligible = candidate
                            }
                            eligible
                        }
                        val next = nextCandidate?.provider
                        if (next != null && nextCandidate != null) {
                            val reason = if (nmOwnKeyTurn) when {
                                recipientBlocked -> context.getString(R.string.nm_key_destination_blocked)
                                freeOnlyBlocked -> context.getString(R.string.nm_free_chat_choose)
                                decision is ai.tama.router.AutoModelFailure.Decision.Cooldown -> nmAutoFailureReason(decision.reason)
                                else -> context.getString(R.string.nm_auto_reason_capability)
                            } else if (nmFallbackCommit != null) context.getString(when {
                                reach?.kind == io.github.nanomuse.net.ProviderReach.Kind.QUOTA -> R.string.nm_auto_failure_quota
                                isRateLimit -> R.string.nm_auto_failure_rate
                                is5xx -> R.string.nm_auto_failure_server
                                else -> R.string.nm_group_switch_other
                            }) else when {
                                isRateLimit -> "Rate limited"
                                actual is com.openminis.app.data.model.LLMError.ProviderError -> actual.detail
                                else -> actual.message ?: "Error"
                            }
                            // [T-android-model-indicator-flash-on-endpoint-retry]
                            // Same-model recovery is a TRANSPARENT retry, not a real
                            // model switch. A model group can hold several entries
                            // for the SAME modelId behind different provider
                            // instances/endpoints (e.g. deepseek-v4-flash via a dead
                            // hub.oaifree.com key + via api.deepseek.com). When the
                            // first 401s, group-fallback moves to the next instance —
                            // same modelId, different endpoint — which should recover
                            // silently. Only flash the model capsule when the
                            // resolved modelId ACTUALLY changes; an endpoint/instance-
                            // only change must not surface to the UI.
                            val isRealModelChange = next.model.id != currentProvider.model.id
                            if (nmFallbackCommit != null) {
                                nmGroupSwitchSource = currentProvider.model.displayName
                                nmGroupSwitchReason = reason
                            }
                            fallbackReasons.add("⚠️ ${currentProvider.model.displayName}: $reason")
                            // nanoMuse: provider/model labels can be user-supplied.
                            if (!tamaV2Test) Log.i(TAG, "🔀 $reason on ${currentProvider.model.displayName}, switching to ${next.model.displayName} (realModelChange=$isRealModelChange)")
                            // nanoMuse: a different route must not inherit a proposal or its one-shot flags.
                            // The existing overall retry counter remains bounded across the group.
                            pendingOutput = null
                            outputRetried = false
                            rateRetried = false
                            // nanoMuse: selection belongs to the source session and must not
                            // replace a newer user choice while a failed request was in flight.
                            val fromClient = currentProvider
                            val fromEntryId = _activeEntryId.value
                            fun installFallback() {
                                val newEntry = providerRepository.config.value.modelEntries.find {
                                    it.id == nextCandidate.entryId
                                }
                                if (nmFallbackCommit != null && newEntry == null) {
                                    throw LLMError.ProviderError(context.getString(R.string.nm_auto_disabled_during_turn))
                                }
                                currentProvider = next
                                // nanoMuse: remember the exact approved group candidate until dispatch.
                                if (nmFallbackCommit != null) nmManualFallback = nextCandidate
                                // Also update class-level provider so the next sendMessage() starts from here
                                this@ChatViewModel.currentProvider = next
                                // Update top bar model info + active entry. (For a same-
                                // model endpoint recovery these are no-ops on the visible
                                // model name, but still keep activeEntryId / provider name
                                // in sync with the instance we actually used.)
                                _modelName.value = currentProvider.model.displayName
                                // Update activeEntryId so model picker reflects the switch.
                                // [T-android-fallback-entry-identity] Look the entry up by
                                // its OWN id, carried on the candidate. The previous
                                // `find { it.model.id == currentProvider.model.id }` was
                                // ambiguous: two instances can expose the same model id, so
                                // it returned whichever entry sits earlier in modelEntries.
                                // Observed in the field — falling back onto
                                // `deepseek-v4-flash` served by "DeekSeak" showed the
                                // provider as "Bailian OpenAI", because Bailian also has a
                                // `deepseek-v4-flash` entry and happened to be found first.
                                // That also poisoned activeEntryId and the persisted
                                // binding, so re-entering the session resumed on the WRONG
                                // instance.
                                if (newEntry != null) {
                                    _activeEntryId.value = newEntry.id
                                    currentModel = newEntry.model
                                    val newInstance = providerRepository.instance(newEntry.providerInstanceId)
                                    if (newInstance != null) {
                                        _providerName.value = newInstance.label.ifEmpty { newEntry.model.provider }
                                    }
                                }
                                // Flash ONLY on a genuine model switch — never on a
                                // transparent same-model endpoint retry.
                                if (isRealModelChange) _fallbackTrigger.value++
                                val groupId = _selectedGroupId.value
                                if (nmFallbackCommit != null && newEntry != null) {
                                    nmFallbackCommit.switched(newEntry.id, groupId)
                                } else if (groupId != null && newEntry != null) {
                                    persistBinding("""{"type":"group","groupId":"$groupId","lastEntryId":"${newEntry.id}"}""")
                                } else if (newEntry != null) {
                                    persistBinding("""{"type":"entry","entryId":"${newEntry.id}"}""")
                                }
                            }
                            if (nmFallbackCommit != null) withContext(Dispatchers.Main) {
                                if (nmLoopSession != realSessionId.ifEmpty { sessionId } ||
                                    this@ChatViewModel.currentProvider !== fromClient || currentProvider !== fromClient ||
                                    _activeEntryId.value != fromEntryId || !nmFallbackStillEligible(nextCandidate, nmRequireFree())) {
                                    throw LLMError.ProviderError(context.getString(R.string.nm_auto_disabled_during_turn))
                                }
                                installFallback()
                            } else installFallback()
                            val infoText = if (nmFallbackCommit != null) context.getString(
                                R.string.nm_group_switch_attempt, fallbackReasons.last(), currentProvider.model.displayName,
                            ) else fallbackReasons.joinToString("\n") + "\n🔄 Switched to ${currentProvider.model.displayName}"
                            turnStartBlockIndex = nmInstallFallbackNotice( // nanoMuse: keep the Test write boundary after the fallback notice.
                                allToolBlocks, turnStartBlockIndex, AssistantBlock(
                                    id = "fallback_info_$turn",
                                    kind = "info",
                                    content = infoText,
                                    toolTitle = if (nmFallbackCommit != null) context.getString(R.string.nm_group_switch_title) else "Switched model",
                                    toolStatus = ToolBlockStatus.SUCCESS,
                                ), parallelTest = tamaV2Test,
                            )
                            // [T-android-fallback-text-rewind] Same as the retry-
                            // rollback path above: preserve this turn's streamed text
                            // (`turnTextSb`) on screen while we switch providers.
                            // `accumulatedText` hasn't folded it in yet, so bare
                            // `accumulatedText` would rewind the visible reply. The new
                            // provider streams into a fresh `turnTextSb` (reset just
                            // below) and re-publishes `accumulatedText + newTurnText`.
                            withContext(Dispatchers.Main) {
                                // nanoMuse: the Test never carries unconfirmed text to the next route.
                                if (tamaV2Test) clearStreamFlushState(assistantId)
                                val visibleText = if (tamaV2Test) accumulatedText else accumulatedText + turnTextSb.toString()
                                updateAssistantMessage(assistantId, visibleText, true, allToolBlocks)
                            }
                            if (tamaV2Test) { // nanoMuse: in-flight ids and quoted chunks belong to the failed stream.
                                dedupeStartCounts.clear()
                                dedupeCompleteCounts.clear()
                                inFlightRenamedId.clear()
                                toolInputChunkRings.clear()
                                pendingChunkSb.setLength(0)
                                lastUiUpdateMs = 0L
                                lastFlushedLen = 0
                            }
                            // Reset turn state for retry with new provider
                            turnTextSb.setLength(0)
                            currentTextBlockSb = null
                            // [T-android-tool-splits-reply-fix] Fresh stream from a
                            // different provider — and the add(0, info) above
                            // shifted every block index anyway.
                            turnTextBlockIdx = -1
                            turnThinking.clear()
                            toolCalls.clear()
                            toolCallSignatures.clear()  // [T-android-gemini3-thoughtsig / #179]
                            // loop continues — will retry collect with currentProvider
                        } else {
                            // All fallbacks exhausted. Surface the trail of tried
                            // models AND the group members that were silently
                            // skipped (disabled / not logged in / hidden) so the
                            // user can see why fallback never reached them —
                            // mirrors iOS streamWithGroupFallback exhausted path.
                            if (shouldFallback && nmOwnKeyTurn) throw actual
                            if (shouldFallback && tamaV2Test) {
                                // nanoMuse: do not mix raw provider text or untranslated member
                                // states into the chat. Preserve the original diagnostic on the error.
                                withContext(Dispatchers.Main) {
                                    appendSystemInfo(context.getString(R.string.nm_auto_none), "info")
                                }
                                throw actual
                            }
                            if (shouldFallback) {
                                val skipped = unavailableGroupMembers()
                                if (fallbackReasons.isNotEmpty() || skipped.isNotEmpty()) {
                                    val trail = (fallbackReasons + skipped).joinToString("\n")
                                    val finalDesc = actual.message ?: actual.toString()
                                    throw com.openminis.app.data.model.LLMError.ProviderError("$trail\n$finalDesc").apply {
                                        // nanoMuse: carry only the final failing call's diagnostics.
                                        nmProviderReach = (actual as? LLMError)?.nmProviderReach
                                        nmRelayError = (actual as? LLMError)?.nmRelayError
                                    }
                                }
                            }
                            throw actual  // re-throw unwrapped, all fallbacks exhausted
                        }
                    } finally {
                        nmTicket?.let { ticket ->
                            if (nmDispatchStarted) AutoModelRuntime.health.finish(ticket, nmMeasuredInput, nmMeasuredOutput)
                            else AutoModelRuntime.health.cancelBeforeDispatch(ticket)
                        }
                    }
                }  // end while (!collectDone)
                false
            }
            if (nmRestartAgentTurn) continue@agentTurns

            // T307: materialise the per-turn StringBuilder ONCE at the
            // turn boundary. After this point everything is plain String
            // semantics — `turnText` participates in cross-turn accumulation
            // and gets persisted into agentHistory below.
            // nanoMuse: use real browser receipts when text is missing or navigation
            // did not supply evidence. Never claim the next model consumed a result.
            val modelText = turnTextSb.toString()
            val localToolTranscript = nmTextToolTranscript && toolCalls.isEmpty() // nanoMuse: never turn XML into calls.
            val browserReport = if (!localToolTranscript && tamaV2Test && toolCalls.isEmpty())
                nmBrowserTurn.terminal(modelText, turnFinishReason, nmRoute.browserReadRequested) else null
            val turnText = if (browserReport != null) {
                val title = context.getString(when (browserReport.kind) {
                    BrowserFollowThrough.Kind.NOT_CONSULTED -> R.string.nm_browser_not_consulted
                    BrowserFollowThrough.Kind.OPENED_WITHOUT_TEXT -> R.string.nm_browser_opened_without_text
                    BrowserFollowThrough.Kind.NAVIGATION_FAILED -> R.string.nm_browser_navigation_failed
                    BrowserFollowThrough.Kind.EXTRACTION_FAILED -> R.string.nm_browser_extraction_failed
                    BrowserFollowThrough.Kind.EXTRACTED -> R.string.memory_section_tool_result
                })
                val text = if (browserReport.detail.isBlank()) title
                    else "$title\n\n${BrowserFollowThrough.excerpt(browserReport.detail)}"
                for (i in allToolBlocks.lastIndex downTo turnStartBlockIndex) {
                    if (allToolBlocks[i].isText) allToolBlocks.removeAt(i)
                }
                allToolBlocks.add(AssistantBlock("browser_report_$turn", "text", text))
                AppLogger.info(TAG_STREAM, "browser terminal report=${browserReport.kind}")
                text
            } else if (localToolTranscript) { // nanoMuse: this message is local, not a model success or a command suggestion.
                context.getString(R.string.nm_image_raw_tool_text).also { notice ->
                    allToolBlocks.add(AssistantBlock("tool_transcript_$turn", "text", notice))
                    if (nmLoopSession == activeSessionId) _nmDiagnosticFailure.value = ai.tama.diagnostics.DiagnosticReport.Failure(
                        ai.tama.diagnostics.DiagnosticReport.FailureKind.TOOL_CALL_AS_TEXT, null,
                    )
                }
            } else modelText
            // Accumulate text across turns
            if ((browserReport != null || localToolTranscript) && accumulatedText.isNotBlank()) accumulatedText += "\n\n"
            accumulatedText += turnText

            val completedOwnKeyReply = nmOwnKeyTurn && ai.tama.router.GroupFallback.completed(
                turnFinishReason, !nmTextToolTranscript && modelText.isNotBlank(), toolCalls.any { it.second.isNotBlank() }, // nanoMuse
            )
            // Build assistant contentParts for history
            val assistantParts = mutableListOf<AgentContentPart>()
            if (turnText.isNotEmpty()) {
                assistantParts.add(AgentContentPart.Text(turnText))
            }
            for ((id, name, args) in toolCalls) {
                // [T-android-gemini3-thoughtsig / #179] Attach the captured Gemini
                // 3.x signature so it round-trips through persistence and replay.
                assistantParts.add(AgentContentPart.ToolUse(id, name, args, thoughtSignature = toolCallSignatures[id]))
            }

            // Map toolUseId -> input JSON string for persistence (accumulated across turns)
            toolCalls.forEach { (id, _, args) -> allToolInputs[id] = args.toString() }
            val toolInputMap = allToolInputs
            // Prefer the opaque blob from LLMStreamChunk.ReasoningContent when the
            // provider emitted one — that path preserves empty strings (DeepSeek V4
            // `reasoning_content: ""` on non-thinking turns). Fall back to the
            // ThinkingDelta concatenation only when no blob arrived; in that case
            // an empty buffer becomes null (no field to round-trip).
            val turnReasoningContent: String? = turnReasoningBlob
                ?: turnThinking.toString().takeIf { it.isNotEmpty() }

            agentHistory.add(LLMMessage(
                role = LLMMessage.Role.ASSISTANT,
                content = turnText,
                contentParts = assistantParts,
                reasoningContent = turnReasoningContent,
                originModelId = sentModel?.modelId ?: currentProvider.model.id, // nanoMuse
                originProviderInstanceId = if (tamaV2Test) sentModel?.providerInstanceId else providerRepository.config.value.modelEntries
                    .find { it.id == _activeEntryId.value && it.model.id == currentProvider.model.id }
                    ?.takeIf { this@ChatViewModel.currentProvider === currentProvider }
                    ?.providerInstanceId,
                originRouteFingerprint = nmLastSentRoute,
            ))

            // T321: empty-turn diagnostic — fires when GPT-5.5 (or any other
            // provider) returns a turn with no visible text AND no tool calls.
            // Log only; UI behavior unchanged. Pair with OpenAIProvider SSE
            // logs to triage server-empty vs parser-drop vs swallowed-exception.
            if (turnText.isEmpty() && toolCalls.isEmpty()) {
                AppLogger.warning(
                    TAG_STREAM,
                    "empty turn detected: turn=$turn finishReason=$turnFinishReason " +
                        "reasoningLen=${turnThinking.length} reasoningBlobLen=${turnReasoningBlob?.length ?: -1} " +
                        "model=${provider.model.id} provider=${provider.name}"
                )
            }

            // If no tool calls, we're done
            if (toolCalls.isEmpty()) {
                // nanoMuse: keep the profile only when this user turn actually used tools.
                nmPreviousRoute = SessionState(nmRoute.profile, nmRoute.hints, nmUsedTools)
                AppLogger.info(TAG_STREAM, "runAgentLoop turn=$turn no tool calls → break (finishReason=$turnFinishReason)")
                withContext(Dispatchers.Main) {
                    updateAssistantMessage(assistantId, accumulatedText, false, allToolBlocks)
                }
                val turnParts = buildTurnParts(allToolBlocks, turnStartBlockIndex, toolInputMap)
                val blockMeta = allToolBlocks.filter { it.kind == "tool_use" }.associateBy { it.id }
                val terminalAssistantId = persistAssistantTurn(assistantId, turnParts, lastUsage, turnReasoningContent,
                    blockMeta, nmLastSentRoute, completedOwnKeyReply, sentModel) // nanoMuse: identify the saved final row.
                if (localToolTranscript) { // nanoMuse: not a model answer, empty-model retry, or resumable drop.
                    handledLocally = true
                    onTerminalFailure()
                    loopExitedNormally = true
                    break
                }
                // [T-error-persist-android] Empty-response hint: the model ended a
                // turn (finish=stop/end_turn) with no visible text anywhere in the
                // reply and no tool blocks — the user just sees a blank bubble.
                // Surface a hint instead. When the context is near full, point at
                // compaction; otherwise suggest retry/switch. setInlineError
                // attaches + persists onto the (empty) assistant row so the hint
                // survives a reload too.
                val hasVisibleContent = if (tamaV2Test && nmInspectionCalled) {
                    // nanoMuse: a tool pill or preamble isn't a final response. Keep intentional image-only results.
                    turnText.isNotBlank() || nmSavedImage
                } else accumulatedText.isNotBlank() ||
                    allToolBlocks.any { it.kind == "tool_use" || (it.kind == "text" && it.content.isNotBlank()) }

                // [T-android-silent-stream-drop] A turn's stopReason comes ONLY
                // from the SSE terminal event, which always carries a concrete
                // reason. A null therefore means the stream closed WITHOUT one —
                // the connection dropped mid-flight (a mid-flight throw would
                // have gone down the fallback/retry path instead, not here).
                //
                // Previously null was folded into `finishedCleanly`, so a
                // PARTIAL reply — bytes arrived, then the socket died — was
                // persisted silently as if complete. The reply just stopped with
                // no error and no way to retry: the "断流" reports. Mirrors iOS
                // d6604021.
                // Only the PARTIAL case is handled here. An EMPTY turn with a null
                // stopReason keeps falling through to the empty-turn handling
                // below (system-reminder retry, then the empty-response hint),
                // which already covers it well — re-routing it here would lose
                // that recovery.
                if (turnFinishReason == null && hasVisibleContent) {
                    AppLogger.warning(
                        TAG_STREAM,
                        "stream closed without a finish reason after ${accumulatedText.length} chars — " +
                            "surfacing as an interrupted reply (turn=$turn)",
                    )
                    withContext(Dispatchers.Main) {
                        setInlineError(
                            context.getString(R.string.chat_error_stream_dropped_partial),
                        )
                    }
                    onTerminalFailure()
                    // [T-android-group-pause-badge-restamp] A LIVE interruption just
                    // happened: this is a real entry into the paused state, so the
                    // badge's 24h freshness stamp must be refreshed. Cancel any
                    // unconsumed re-detection mark left by a prior load so it cannot
                    // suppress the re-stamp here.
                    markLiveInterruption()
                    _canResume.value = true
                    // Deliberate stop, not the runaway ceiling — keep the
                    // post-loop tail from adding a fake turn-limit error.
                    loopExitedNormally = true
                    break
                }

                // A null stopReason reaching here means an EMPTY turn, which the
                // empty-turn path below is designed to recover; treat it as
                // "clean" for that purpose exactly as before.
                val finishedCleanly = turnFinishReason == null ||
                    turnFinishReason == "stop" || turnFinishReason == "end_turn" ||
                    (tamaV2Test && turnFinishReason == "completed")
                if (!hasVisibleContent && finishedCleanly) {
                    // [T-android-empty-after-toolresult-reminder] Special case: the
                    // server returned an empty turn right after a tool result. The
                    // model owes a follow-up (next tool call or a final answer) but
                    // stalled — the user sees a blank bubble with no explanation.
                    // Inject a one-shot <system-reminder> into that tool result and
                    // retry ONE round. The guard fires at most once per run, so it
                    // can never loop; the SECOND empty falls through to the error
                    // hint below. Mirrors iOS AIChatViewModel.swift empty-after-
                    // tool-result path.
                    //
                    // The empty assistant turn was just appended (above) — drop it
                    // so the tool result is the last message and the model gets a
                    // clean "continue from here" prompt on the retry.
                    val priorIsToolResult = agentHistory.size >= 2 &&
                        agentHistory[agentHistory.size - 2].contentParts.isNotEmpty() &&
                        agentHistory[agentHistory.size - 2].contentParts.all { it is AgentContentPart.ToolResult }
                    if (!didInjectEmptyToolReminder && priorIsToolResult) {
                        didInjectEmptyToolReminder = true
                        AppLogger.warning(TAG_STREAM, "empty turn after tool result — injecting <system-reminder> and retrying one round (turn=$turn)")
                        // Remove the empty assistant turn we just added.
                        agentHistory.removeAt(agentHistory.size - 1)
                        // Inject the reminder into the last tool result's content.
                        val trIdx = agentHistory.size - 1
                        val trMsg = agentHistory[trIdx]
                        val reminder = "\n\n<system-reminder>The previous response was empty. A tool result was just provided and you MUST continue: respond with the next tool call(s) if more work is needed, or a final text answer for the user. Do not return an empty response.</system-reminder>"
                        val newParts = trMsg.contentParts.toMutableList()
                        val lastTrPartIdx = newParts.indexOfLast { it is AgentContentPart.ToolResult }
                        if (lastTrPartIdx >= 0) {
                            val part = newParts[lastTrPartIdx] as AgentContentPart.ToolResult
                            newParts[lastTrPartIdx] = part.copy(content = part.content + reminder)
                            agentHistory[trIdx] = trMsg.copy(contentParts = newParts)
                        }
                        // Retry a fresh model round with the nudged history.
                        continue
                    }
                    val window = effectiveContextWindowTokens()
                    val usedCtx = lastUsage?.latestContextTokens ?: 0
                    val contextNearFull = window != null && window > 0 && usedCtx > 0 &&
                        usedCtx.toDouble() / window.toDouble() > 0.70
                    val hint = when {
                        // Reminder already fired and the retry was ALSO empty — this
                        // is a genuine stall, not a transient blank. Point the user
                        // at retry/switch explicitly.
                        didInjectEmptyToolReminder ->
                            context.getString(R.string.error_empty_response_after_tool)
                        contextNearFull ->
                            context.getString(R.string.error_empty_response_context_large)
                        else ->
                            context.getString(R.string.error_empty_response_generic)
                    }
                    withContext(Dispatchers.Main) { setInlineError(hint) }
                    onTerminalFailure()
                }
                // Auto-title after first exchange
                if (turn == 0) generateSessionTitleIfNeeded()
                // nanoMuse: a local receipt is not a completed model synthesis.
                if (browserReport != null) {
                    handledLocally = true
                    onTerminalFailure()
                } else {
                    onTerminalAssistantSaved(terminalAssistantId, turnFinishReason) // nanoMuse: only after this loop's final write.
                }
                loopExitedNormally = true
                break
            }
            AppLogger.info(TAG_STREAM, "runAgentLoop turn=$turn dispatching ${toolCalls.size} tool call(s), continuing")

            // [T-android-session-last-message-live-tool-call] Push a live
            // preview to the session list NOW, before the (possibly long-
            // running) tools execute. The authoritative assistant row isn't
            // written until turn end (persistAssistantTurn below), so without
            // this the home list shows a stale preview — or "No messages yet"
            // for a turn that opened with a tool call and no prior text —
            // for the entire tool duration. extractTextPreview prefers the
            // assistant's partial text and falls back to the tool summary, so
            // the list reflects exactly what the model just emitted. Mirrors
            // iOS overlaying the live VM's last message over the DB value.
            run {
                val livePreviewParts = buildTurnParts(allToolBlocks, turnStartBlockIndex, toolInputMap)
                val liveMeta = allToolBlocks.filter { it.kind == "tool_use" }.associateBy { it.id }
                if (livePreviewParts.isNotEmpty()) {
                    chatRepository.updateSessionPreview(
                        realSessionId.ifEmpty { sessionId },
                        buildAssistantPartsJson(livePreviewParts, liveMeta),
                    )
                }
            }

            // nanoMuse: execute the same tool sequence in a separate coroutine method.
            if (tamaV2Test) { // nanoMuse: even a rejected tool call is not a final answer.
                if (toolCalls.any { it.second != "browser_use" }) nmBrowserTurn.otherWork()
                if (toolCalls.any { it.second == "browser_use" || it.second == ReadImageTool.NAME }) nmInspectionCalled = true
            }
            val nativeVisionForRequest = if (tamaV2Test) currentProvider.model.hasImageInput else currentModelHasNativeVision
            val resultParts = nmDispatchToolCalls(
                toolCalls = toolCalls,
                nmRequestTools = nmRequestTools,
                tamaV2Test = tamaV2Test,
                nmImageGuard = nmImageGuard,
                toolInputChunkRings = toolInputChunkRings,
                allToolBlocks = allToolBlocks,
                assistantId = assistantId,
                accumulatedText = accumulatedText,
                turn = turn,
                petRunGeneration = petRunGeneration,
                onToolDispatched = { nmUsedTools = true },
                freeImageOnly = nmRequireFree(),
                nativeVision = nativeVisionForRequest,
                auxiliaryRead = nmAuxiliaryRead,
                visionFreeOnly = ::nmVisionFreeOnly,
                owningSession = nmLoopSession,
                onToolReturned = { name, args, result ->
                    if (tamaV2Test) {
                        when (name) {
                            "browser_use" -> nmBrowserTurn.record(BrowserActionInput.parse(args.toString())?.action, result)
                            ReadImageTool.NAME -> if (!nativeVisionForRequest) nmVisionReceiptSeen = true
                            ai.tama.tools.ImageGenerationTool.NAME -> if (result.success &&
                                ai.tama.media.ImageToolPresentation.generatedMarkdown(result.imageFilePath) != null) nmSavedImage = true
                        }
                    }
                    Unit
                },
            )

            // Update UI with tool statuses. Mark as awaiting the next model
            // response so "nanoMuse is thinking" shows during the network gap
            // between tool results being sent and the next turn's first chunk.
            // Mirrors iOS isAwaitingModelResponse.
            withContext(Dispatchers.Main) {
                updateAssistantMessage(
                    assistantId, accumulatedText, true, allToolBlocks,
                    isAwaitingModelResponse = true,
                )
            }

            // Persist the assistant+tools turn (with full input JSON and thinking).
            // Capture the persisted DB id so we can back-fill agentHistory's last
            // assistant entry — compact-marker boundary resolution depends on it.
            val turnParts = buildTurnParts(allToolBlocks, turnStartBlockIndex, toolInputMap)
            val blockMeta = allToolBlocks.filter { it.kind == "tool_use" }.associateBy { it.id }
            val assistantDbId = persistAssistantTurn(assistantId, turnParts, lastUsage, turnReasoningContent,
                blockMeta, nmLastSentRoute, completedOwnKeyReply, sentModel) // nanoMuse
            if (assistantDbId != null) {
                val lastIdx = agentHistory.indexOfLast { it.role == LLMMessage.Role.ASSISTANT && it.dbMessageId == null }
                if (lastIdx >= 0) {
                    agentHistory[lastIdx] = agentHistory[lastIdx].copy(dbMessageId = assistantDbId)
                }
            }

            // Persist tool results as user-role message (mirrors iOS)
            val toolResultDbId = persistToolResultMessage(resultParts)

            // Add tool results to history
            agentHistory.add(LLMMessage(
                role = LLMMessage.Role.USER,
                content = "",
                contentParts = resultParts,
                dbMessageId = toolResultDbId,
            ))
            nmPreviousRoute = SessionState(nmRoute.profile, nmRoute.hints, nmUsedTools) // nanoMuse: survive a later interrupted request

            // Auto-title after first exchange (mirrors iOS generateSessionTitleIfNeeded)
            if (turn == 0) {
                generateSessionTitleIfNeeded()
            }

            // [T-android-queued-message-interrupt-on-toolclose] iOS d14174d3
            // parity. User report: "怎么样了" queued bubble (dashed border,
            // red X) stayed pending behind a long sync→export→read→gh-issue
            // tool chain — drainQueuedPrompts() only fires when the WHOLE
            // tool loop converges, so the queued prompt waited for the
            // entire plan to finish even though the user wanted to
            // interrupt the moment a tool closed.
            //
            // Fix: at the post-tool-result boundary (we just appended the
            // tool_result to agentHistory above), if there's anything in
            // the queue, abandon the rest of the running plan and inject
            // the queued prompt as a fresh user turn — the next iteration
            // makes a brand-new API call whose response targets the
            // queued prompt directly.
            //
            // Why not just append-and-continue: the agentHistory tail is
            // user(tool_result). Anthropic's mergeConsecutiveSameRole would
            // fold a directly-appended user(queued_text) into that
            // tool_result, so the model would read the queued prompt as
            // in-loop context for the previous turn (#579 / iOS regression).
            // Inject a minimal assistant bridge first so the sequence is
            //   …user(tool_result) → assistant(bridge) → user(queued) →
            //   …assistant(responds-to-queued).
            // The bridge lives in agentHistory only (NOT persisted) —
            // it's purely a wire-format spacer for the API call.
            if (allowQueuedInterruption && _promptQueue.value.isNotEmpty()) {
                AppLogger.info(
                    TAG_STREAM,
                    "📨[QueueInterrupt] turn=$turn ${_promptQueue.value.size} queued prompt(s) — interrupting after current tool call to start a standalone turn",
                )
                val handled = try {
                    injectQueuedPromptsAsNewTurn(
                        finishedAssistantId = assistantId,
                        finishedAccumulatedText = accumulatedText,
                        finishedAllToolBlocks = allToolBlocks,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // nanoMuse: do not print exception details from queued content in parallel.
                    if (tamaV2Test) Log.e(TAG, "injectQueuedPromptsAsNewTurn failed")
                    else Log.e(TAG, "injectQueuedPromptsAsNewTurn failed", e)
                    null
                }
                if (handled != null) {
                    val imageShortcut = handled.imageShortcut
                    if (imageShortcut != null) {
                        // The queued user row is already saved and credited. Finish it
                        // locally rather than issuing a model request for that row.
                        nmRunImageShortcut(nmLoopSession, imageShortcut) { reply ->
                            if (!reply.success) onTerminalFailure()
                            withContext(Dispatchers.Main) {
                                _messages.value = _messages.value.filterNot { it.id == handled.newAssistantId }
                                if (activeSessionId == nmLoopSession) nmAppendAssistantLine(nmLoopSession, reply.text)
                            }
                        }
                        handledLocally = true
                        loopExitedNormally = true
                        break
                    }
                    // nanoMuse: a queued interruption is a new user turn, not the old
                    // prompt under a new bubble. Keep continuity and classify its content.
                    nmPreviousRoute = SessionState(nmRoute.profile, nmRoute.hints, nmUsedTools)
                    nmConfiguredProfile = _nmProfileOverride.value
                    nmRoute = nmRouteLatest(preferTextCode = nmOwnKeyTurn, configuredProfile = nmConfiguredProfile)
                    nmVisionDispatched = false
                    if (tamaV2Test && nmLoopSession == activeSessionId) nmClearImageDiagnostic()
                    nmReplayConsent = ai.tama.pricing.ModelCostGuard.captureChatReplayConsent() // nanoMuse: new submitted turn.
                    nmCurrentInput = nmCapturePromptInput()
                    nmUsedTools = false
                    nmBrowserTurn = BrowserFollowThrough.Turn() // nanoMuse: do not attribute prior work to a queued user turn.
                    nmAuxiliaryRead = nmAttachmentReads.forRequest(nmLatestUserRequest()?.dbMessageId)
                    nmInspectionCalled = false
                    nmVisionReceiptSeen = false
                    nmSavedImage = false
                    if (tamaV2Test) didInjectEmptyToolReminder = false
                    nmImageGuard.newTurn(handled.explicitImageRequest)
                    nmWarnedWithoutTools = false
                    nmAutoTurn?.reset()
                    nmAutoLocalBlocks.clear()
                    nmFailedFreeRoutes.clear()
                    nmAutoRecheckedAccounts.clear()
                    nmAutoNewUserTurn = true
                    preparedMessages = null
                    // Switch loop-scope state to the new bubble. Subsequent
                    // iterations populate `handled.newAssistantId` and slice
                    // `allToolBlocks` from the freshly-zeroed start index
                    // (turnStartBlockIndex captures allToolBlocks.size at
                    // iteration top, so clearing means new turn's blocks
                    // span [0..size).
                    assistantId = handled.newAssistantId
                    accumulatedText = ""
                    allToolBlocks.clear()
                    allToolInputs.clear()
                    toolInputChunkRings.clear()
                    _canResume.value = false
                    continue
                }
                // null return = empty-after-build / drain rejected; fall
                // through to normal next-turn dispatch so the queue doesn't
                // pin the loop indefinitely.
            }
        }
        // Two ways to leave the for-loop above:
        //   (a) `break` from the "no tool calls" happy-path → loopExitedNormally=true,
        //       updateAssistantMessage(...false...) already cleared streaming state.
        //   (b) `for (turn in 0 until MAX_AGENT_TURNS)` exhausted → flag stays false,
        //       which means the model kept asking for tool calls past the ceiling.
        //
        // (b) is the only case that needs the inline-error/Resume hand-holding;
        // (a) must NOT be touched or every normal completion gets a fake "hit
        // 200 turns" sticker (the bug user hit at v1.4.0-dev tip).
        if (!loopExitedNormally) {
            onTerminalFailure()
            AppLogger.warning(
                TAG_STREAM,
                "runAgentLoop EXIT — hit MAX_AGENT_TURNS=$MAX_AGENT_TURNS, finalizing as resumable",
            )
            withContext(Dispatchers.Main) {
                finalizeAtTurnLimit(assistantId, accumulatedText, allToolBlocks)
            }
        } else {
            AppLogger.info(TAG_STREAM, "runAgentLoop EXIT (loop body ended naturally)")
        }
        return handledLocally
        } catch (blocked: LocalAttachmentVision) {
            // nanoMuse: save a local refusal on its own row. Do not attach the
            // failure to the last (possibly unrelated) saved assistant message.
            onTerminalFailure()
            kotlin.coroutines.coroutineContext.ensureActive()
            if (nmLoopSession != activeSessionId) throw CancellationException("Chat changed before a local reply was saved")
            val text = blocked.explanation
            val parts = listOf(AgentContentPart.Text(text))
            val row = chatRepository.appendMessage(nmLoopSession, "assistant", buildAssistantPartsJson(parts, emptyMap()))
            withContext(Dispatchers.Main) {
                if (activeSessionId != nmLoopSession) return@withContext
                agentHistory.add(LLMMessage(LLMMessage.Role.ASSISTANT, text, contentParts = parts, dbMessageId = row.id))
                _nmImageEligibility.value = blocked.eligibility
                _nmImageDiagnostic.value = blocked.evidence
                _nmDiagnosticFailure.value = ai.tama.diagnostics.DiagnosticReport.Failure(
                    if (blocked.costBlocked) ai.tama.diagnostics.DiagnosticReport.FailureKind.VISION_COST_UNVERIFIED
                    else ai.tama.diagnostics.DiagnosticReport.FailureKind.VISION_UNAVAILABLE,
                    null,
                )
                allToolBlocks.add(AssistantBlock("vision_blocked_$assistantId", "text", text))
                val visible = if (accumulatedText.isBlank()) text else "$accumulatedText\n\n$text"
                updateAssistantMessage(assistantId, visible, false, allToolBlocks)
                _canResume.value = false
            }
            return true // nanoMuse: local explanation, not a continuation response.
        } finally {
            // nanoMuse: rollback also runs on cancellation. Compare and restore on the
            // UI dispatcher so a later selection/session cannot be overwritten between them.
            if (nmFallbackCommit != null) withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main) {
                if (nmFallbackCommit.shouldRestore(
                        _activeEntryId.value, _selectedGroupId.value,
                        sameClient = this@ChatViewModel.currentProvider === currentProvider,
                        sameSession = nmLoopSession == realSessionId.ifEmpty { sessionId },
                    )) restoreConfirmedRoute()
            }
        }
    }

    /**
     * Finalize the current assistant message when [runAgentLoop] hits the
     * MAX_AGENT_TURNS ceiling. Drops the streaming/awaiting flags so the
     * "thinking" indicator clears, writes an inline error explaining *why*
     * we stopped, and arms canResume so the user can continue from here.
     * Mirrors iOS AIChatViewModel.swift:4922-4929 pattern (canResume + error).
     */
    private fun finalizeAtTurnLimit(
        assistantId: String,
        text: String,
        blocks: List<AssistantBlock>,
    ) {
        updateAssistantMessage(
            assistantId, text, false, blocks,
            isAwaitingModelResponse = false,
        )
        // [T-android-thinking-indicator-linger] updateAssistantMessage drains
        // _streamingById[assistantId] above, but the agent loop ran on
        // Dispatchers.IO while this finalize hops to Main — a late streaming
        // delta can re-add the side-channel entry AFTER the drain, and since
        // the loop has now exited no further isStreaming=false write will ever
        // clear it. mergeStreamingOverlay (ChatScreen) forces isStreaming=true
        // on any message with a side-channel entry, so that orphan keeps the
        // "thinking" row alive forever. Defensively drop the entry here as the
        // last Main-thread write of this turn.
        // [T-android-stream-flush-review] Cancel the trailing flush too, so it
        // can't re-add this orphan entry after we drop it on the error path.
        clearStreamFlushState(assistantId)
        if (_streamingById.value.containsKey(assistantId)) {
            _streamingById.value = _streamingById.value - assistantId
        }
        // nanoMuse: instead of an error, the chat asks "continue?" (the Resume state stays set
        // underneath, so the upstream banner still works if the card is dismissed).
        _nmContinueAsk.value = MAX_AGENT_TURNS
        // [T-android-group-pause-badge-restamp] A LIVE interruption just
        // happened: this is a real entry into the paused state, so the
        // badge's 24h freshness stamp must be refreshed. Cancel any
        // unconsumed re-detection mark left by a prior load so it cannot
        // suppress the re-stamp here.
        markLiveInterruption()
        _canResume.value = true
    }

    /**
     * Instance entry point used by the tool-dispatch path. The real logic lives
     * in the companion so tests can reach it without a ChatViewModel.
     */
    private fun preflightValidateToolCall(
        name: String,
        args: JSONObject,
        tools: List<AgentToolDefinition>,
    ): String? = preflightValidateToolCallImpl(name, args, tools)

    private suspend fun executeTool(
        name: String,
        argsJson: String,
        toolId: String,
        toolBlocks: MutableList<AssistantBlock>,
        assistantId: String,
        currentText: String,
        freeImageOnly: Boolean,
        nativeVision: Boolean,
        auxiliaryRead: AttachmentVision.ReadAttempt,
        visionFreeOnly: () -> Boolean,
        owningSession: String,
    ): ToolExecutionResult {
        // T330: tri-state permission gating moved into the offload IPC
        // handler (OffloadGate). The CLIs land there whether the LLM
        // emitted a named tool call or a raw shell command, so the gate
        // is consistent across both paths. The pre-check that lived here
        // (`permissionTools = {calendar, location, …}`) was effectively
        // dead since these tools have no native ChatViewModel executor
        // — they always fall through to shell_execute or the offload
        // bridge, which is now where checkPermission runs.
        val toolTitle = try { JSONObject(argsJson).optString("tool_title", name) } catch (_: Exception) { name }

        return when (name) {
            FileReadTool.NAME -> {
                val result = FileReadTool.execute(argsJson, activeSessionId, context)
                // Record skill usage when SKILL.md under /var/minis/skills/<id>/ is read.
                if (result.success) {
                    runCatching {
                        val readPath = JSONObject(argsJson).optString("path", "")
                        if (readPath.isNotEmpty()) {
                            skillRepository?.skillIdFromPath(readPath)?.let { sid ->
                                skillRepository.recordSkillUse(sid)
                            }
                        }
                    }
                }
                result
            }
            FileWriteTool.NAME -> FileWriteTool.execute(argsJson, activeSessionId, context).also {
                if (it.success) maybeReloadSkillsForPath(argsJson)
            }
            FileEditTool.NAME -> FileEditTool.execute(argsJson, activeSessionId, context).also {
                if (it.success) maybeReloadSkillsForPath(argsJson)
            }
            // T178: pass sessionId + context so read_image routes through
            // resolveSessionHostPath like file_read/write/edit do — without
            // these, the tool consults the global last-writer-wins
            // bindMounts map and would surface another session's
            // /var/minis/{workspace,attachments,offloads,browser} files.
            ReadImageTool.NAME -> executeReadImageTool(argsJson, nativeVision, auxiliaryRead, visionFreeOnly, owningSession) // nanoMuse
            ai.tama.tools.ImageGenerationTool.NAME ->
                ai.tama.tools.ImageGenerationTool.execute(argsJson, activeSessionId, context, ownKeyChat = nmOwnKeyImageRequest(),
                    freeOnly = freeImageOnly, chatFreeOnly = nmFreeImageOnly())
            "shell_execute" -> executeShellCommand(argsJson, toolId, toolBlocks, assistantId, currentText)
            "browser_use" -> executeBrowserUseTool(argsJson, owningSession) // nanoMuse
            "memory_write" -> executeMemoryWriteTool(argsJson)
            "memory_get" -> executeMemoryGetTool(argsJson)
            else -> ToolExecutionResult("Unknown tool: $name", false)
        }
    }

    /**
     * [T-android-vision-group / GH#182] Placeholder text for an image the CURRENT
     * main model can't natively see, to be carried on the outgoing image part and
     * substituted by the provider's T264 branch. Returns null when the main model
     * has native vision (pixels are attached, no placeholder needed) OR no Vision
     * Group is configured (provider falls back to its historical literal). When a
     * Vision Group IS configured, returns a hint naming [path] and steering the
     * model to call read_image — closing the loop with executeReadImageTool.
     */
    private fun visionPlaceholderFor(path: String?): String? {
        if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test") return null // nanoMuse: project at dispatch.
        if (currentModelHasNativeVision) return null
        if (!com.openminis.app.tools.VisionGroupResolver.isConfigured(providerRepository, context)) return null
        return com.openminis.app.tools.VisionGroupResolver.noVisionImagePlaceholder(path)
    }

    /**
     * [T-android-vision-group / GH#182] read_image dispatch.
     *
     * Native-vision main models keep the original behaviour exactly: the tool
     * returns the pixels and the provider attaches them.
     *
     * A main model WITHOUT native image input only reaches here because a Vision
     * Group is configured (that's the tool-exposure gate in [agentTools]). For
     * that case we do NOT return pixels — a text-only model can't decode them and
     * the provider (OpenAIProvider T264) silently drops them to a placeholder.
     * Instead we hand the bytes to the Vision Group, get a text DESCRIPTION back,
     * and return that as the tool output. `imageData` is left null so no pixels
     * are attached, but `imageFilePath` is preserved so the on-screen tool block
     * still shows the image the user's model "read". Mirrors iOS
     * AIChatViewModel+ConcurrentTools read_image branch.
     */
    private suspend fun executeReadImageTool(
        argsJson: String,
        nativeVision: Boolean,
        auxiliaryRead: AttachmentVision.ReadAttempt,
        visionFreeOnly: () -> Boolean,
        owningSession: String,
    ): ToolExecutionResult {
        val parallel = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"
        // nanoMuse: do not even open a local attachment for an ineligible auxiliary call.
        if (parallel && !nativeVision) {
            val access = VisionGroupResolver.attachmentAccess(providerRepository, context,
                visionFreeOnly())
            if (access != VisionGroupResolver.Access.READY) {
                val reason = context.getString(if (access == VisionGroupResolver.Access.COST_BLOCKED)
                    R.string.nm_model_cost_blocked else R.string.nm_vision_attachment_route)
                return ToolExecutionResult(reason, false)
            }
            if (auxiliaryRead.consumed) {
                return ToolExecutionResult(context.getString(R.string.nm_vision_attachment_attempt), false)
            }
        }
        val base = ReadImageTool.execute(argsJson, if (parallel) owningSession else activeSessionId, context)
        // [T-android-vision-group / GH#182] Optional caller instruction focusing
        // what to learn from the image.
        val customPrompt = try {
            JSONObject(argsJson).optString("prompt", "").trim().ifEmpty { null }
        } catch (_: Exception) { null }
        // Failed decode / missing file → unchanged.
        if (!base.success || base.imageData == null) return base
        if (nativeVision) {
            // The model sees the pixels itself; a prompt adds no routing here, but
            // echo it as context so the tool block reflects the model's intent.
            return if (customPrompt != null) {
                base.copy(output = base.output + "\n\n[Requested focus: " + customPrompt + "]")
            } else base
        }

        // nanoMuse: only one auxiliary attempt, even if the model changes its args or path.
        if (parallel && !auxiliaryRead.take()) return ToolExecutionResult("Vision Group retry blocked.", false)
        val bytes = base.imageData
        val mime = base.imageMimeType ?: "image/jpeg"
        val result = com.openminis.app.tools.VisionGroupResolver.describe(
            repo = providerRepository,
            context = context,
            imageData = bytes,
            mimeType = mime,
            seed = kotlin.math.abs(argsJson.hashCode()),
            customPrompt = customPrompt,
            nmFreeOnly = visionFreeOnly, // nanoMuse
            nmStillOwned = { activeSessionId == owningSession },
            // [T-vision-group-attribution / GH#182] iOS rewrites the tool block's
            // live content here so the card names the model as it works. Android
            // has no equivalent channel — no tool streams partial output to its
            // card, and the progress label ("nanoMuse is reading Image",
            // ChatToolFormatting.kt:102) is a static per-tool string. Building
            // that plumbing is a separate change, so for now the per-attempt
            // signal goes to the log, where a fallback is still traceable. The
            // RESULT-side attribution (which model answered, what was tried
            // first) is fully implemented and is what the user actually reads.
            onAttempt = { a ->
                // nanoMuse: a custom model label is not a safe log field.
                if (com.openminis.app.BuildConfig.APPLICATION_ID != "ai.tama.assistant.tamav2test")
                    android.util.Log.i(
                        "VisionGroup",
                        "[Vision] attempt ${a.index}/${a.total} via ${a.modelName}",
                    )
            },
        )
        val framed = when (result) {
            is com.openminis.app.tools.VisionGroupResolver.VisionResult.Success ->
                com.openminis.app.tools.VisionGroupResolver.framedDescription(
                    result,
                    com.openminis.app.tools.VisionGroupResolver.groupName(providerRepository),
                    question = customPrompt,
                )
            is com.openminis.app.tools.VisionGroupResolver.VisionResult.Failure ->
                com.openminis.app.tools.VisionGroupResolver.failureText(result.reason)
        }
        // nanoMuse: opening the file is not a successful interpretation.
        // Normal Android retains the upstream failure-as-text behavior.
        val failed = parallel && result is VisionGroupResolver.VisionResult.Failure
        return base.copy(
            output = base.output + "\n\n" + framed + if (failed) "\nDo not retry this vision request automatically." else "",
            success = !failed,
            imageData = null,
            imageMimeType = null,
            timedOut = (result as? VisionGroupResolver.VisionResult.Failure)?.timedOut == true,
        )
    }

    /**
     * Mirror of iOS AIChatViewModel post-tool hook (Agent/Chat/AIChatViewModel.swift:5387 / :5408):
     * when the agent writes or edits a SKILL.md inside a `/skills/` directory
     * we ask SkillRepository to re-scan disk so the new skill is visible
     * immediately, without waiting for app restart.
     */
    private fun maybeReloadSkillsForPath(argsJson: String) {
        runCatching {
            val path = JSONObject(argsJson).optString("path", "")
            if (path.contains("/skills/") && path.endsWith("SKILL.md")) {
                skillRepository?.reloadFromDisk()
            }
        }
    }

    /** Sentinel returned by the bash wrapper when bash is missing at run time,
     *  distinct from a script that legitimately exits 127 (T-bash-on-demand M5). */
    private val BASH_MISSING_SENTINEL = 119

    // nanoMuse: shell completion markers are decoded incrementally.
    /** Wrap a script to run under bash via a guest-side self-written temp file
     *  (base64, single line, self-cleaning), guarding on `command -v bash` so a
     *  vanished bash is detected precisely for inline self-heal.
     *
     *  The whole wrapper runs inside a SUBSHELL `( … )`. This is load-bearing on
     *  Android: PersistentShell drives commands as `{cmd}; echo …_EXIT_$?…` and
     *  reads the exit code from that marker line. A bare `|| exit 119` would exit
     *  the persistent shell process itself BEFORE the marker echo runs, so no
     *  marker is emitted and PersistentShell reports failure (-1) —
     *  the M5 self-heal sentinel check (== 119 / 30464) then never matches and a
     *  vanished bash is never re-installed. Wrapping in a subshell makes
     *  `exit 119` leave only the subshell, so `$?` = 119 reaches the marker. */
    private fun wrapForBash(script: String): String {
        // [T-heredoc-trailing-newline] A heredoc that ends the decoded file with
        // no trailing newline fails with "unexpected end of file". Guarantee one.
        val normalized = if (script.endsWith("\n")) script else script + "\n"
        val b64 = android.util.Base64.encodeToString(
            normalized.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)
        return "( command -v bash >/dev/null 2>&1 || exit $BASH_MISSING_SENTINEL; " +
            "printf %s '$b64' | base64 -d > /tmp/.minis-exec-\$\$.sh && " +
            "bash /tmp/.minis-exec-\$\$.sh; rc=\$?; rm -f /tmp/.minis-exec-\$\$.sh; exit \$rc )"
    }

    private suspend fun executeShellCommand(
        argsJson: String,
        toolId: String,
        toolBlocks: MutableList<AssistantBlock>,
        assistantId: String,
        currentText: String,
    ): ToolExecutionResult {
        return try {
            val args = JSONObject(argsJson)
            var command = args.optString("command", "")
            val timeoutSec = args.optInt("timeout", 900).coerceIn(1, 900)
            val delaySec = args.optInt("delay", 0).coerceAtLeast(0)
            val toolTitle = args.optString("tool_title", "shell_execute")

            if (command.isBlank()) {
                return ToolExecutionResult("Error: 'command' is required", false, toolTitle = toolTitle)
            }

            // nanoMuse: delete / send / pay stop for the user's yes; installs run with a notice.
            var nmNotice: String? = null
            run {
                val idx = toolBlocks.indexOfFirst { it.id == toolId }
                val gate = io.github.nanomuse.guard.RiskGate.checkShell(activeSessionId, command)
                when (gate) {
                    is io.github.nanomuse.guard.GateOutcome.Denied -> {
                        if (idx >= 0) toolBlocks[idx] = toolBlocks[idx].copy(content = "")
                        return ToolExecutionResult(gate.message, false, toolTitle = toolTitle)
                    }
                    is io.github.nanomuse.guard.GateOutcome.Allowed -> nmNotice = gate.notice
                }
            }

            // [T-android-overlay-finalize item 1] Removed the
            // shell-specific status hack ("shell: $toolTitle"). Since the
            // dispatch loop (~5003) now surfaces `tool_title` in the overlay
            // label uniformly via SessionActivityTracker.updateToolStatus(
            // status, toolName, isRunning, toolTitle), the per-tool override
            // produced redundant "shell / shell: <title>" rows. Lifecycle
            // status ("Running: shell_execute") set by the dispatch loop is
            // sufficient.

            // Delay execution: block the agent flow without occupying the shell,
            // allowing other concurrent tasks to use it during the wait period.
            if (delaySec > 0) {
                for (remaining in delaySec downTo 1) {
                    val idx = toolBlocks.indexOfFirst { it.id == toolId }
                    if (idx >= 0) {
                        val mm = remaining / 60
                        val ss = remaining % 60
                        val countdown = if (mm > 0) String.format("%d:%02d", mm, ss) else "${ss}s"
                        toolBlocks[idx] = toolBlocks[idx].copy(content = "⏳ Waiting $countdown before executing...")
                        withContext(Dispatchers.Main) {
                            updateAssistantMessage(assistantId, currentText, true, toolBlocks)
                        }
                    }
                    kotlinx.coroutines.delay(1000)
                }
                val idx = toolBlocks.indexOfFirst { it.id == toolId }
                if (idx >= 0) {
                    toolBlocks[idx] = toolBlocks[idx].copy(content = "")
                }
            }

            // [diag] sessionId vs realSessionId mismatch was the root cause
            // of the Chinese-emoji filename "disappears" bug. `activeSessionId`
            // resolves to the persisted id once `ensureSession()` has run, so
            // every shell runs in a directory that survives VM recreation.
            val dispatchSessionId = activeSessionId
            // nanoMuse: shell commands may contain private content or credentials.
            if (com.openminis.app.BuildConfig.APPLICATION_ID != "ai.tama.assistant.tamav2test")
                android.util.Log.w("ShellExecDiag",
                    "executeShell dispatch=$dispatchSessionId rawSessionId=$sessionId realSessionId=$realSessionId isDraft=$isDraft cmd=${command.take(120).replace('\n', ' ')}")

            // [T-bash-on-demand] Detect busybox-ash-incompatible bash syntax and,
            // if found, transparently install + switch to bash. Install time is
            // NOT charged against the command timeout (OnDemandBash has its own
            // budget). `command` is rewritten to the bash-wrapped form on the S/E
            // path; `bashReminder` is attached if we fall back to sh. Only this
            // agent path runs here; the in-app terminal is untouched.
            BashismDetector.ensureLoaded(context)
            val bashism = BashismDetector.detect(command)
            var bashReminder: String? = null
            val originalCommand = command
            var bashScript: String? = null   // set when we bash-wrapped; enables M5 self-heal retry
            if (bashism.needsBash) {
                val executor = OnDemandBash.Executor { c, t ->
                    ExecutionCoordinator.execute(sessionId = dispatchSessionId, command = c, timeout = t).exitCode
                }
                when (val outcome = OnDemandBash.ensureBash(context, executor)) {
                    is OnDemandBash.Outcome.Available -> {
                        if (bashism.mustSwitchInterpreter) {
                            // §3.2 M3: self-write the script in the guest (base64,
                            // single line, self-cleaning) and run it under bash.
                            // The `command -v bash || exit 119` guard detects a
                            // bash that vanished after our cache check (M5) so we
                            // can self-heal below instead of failing.
                            command = wrapForBash(command)
                            bashScript = originalCommand // remember for self-heal retry
                        }
                        // T1-only (script invokes bash itself) → run as-is under sh.
                    }
                    is OnDemandBash.Outcome.Unavailable ->
                        bashReminder = BashismReminder.build(bashism.hits, outcome.reason)
                }
            }

            var result = ExecutionCoordinator.execute(
                sessionId = dispatchSessionId,
                command = command,
                timeout = timeoutSec * 1000L,
                lineCallback = lc@{ rawLine ->
                    // Strip any OSC MinisOpenURL markers emitted by
                    // /usr/local/bin/minis-open and forward the captured
                    // URLs to the broker so the chat screen can present the
                    // in-app preview. Lines that were *entirely* a marker
                    // (nothing visible afterwards) are dropped so the tool
                    // output doesn't grow blank rows.
                    val (cleanedLine, capturedUrls) = MinisUrlMarker.extract(rawLine)
                    for (raw in capturedUrls) MinisOpenUrlBroker.offer(raw)
                    if (cleanedLine.isEmpty() && rawLine.isNotEmpty()) return@lc

                    val idx = toolBlocks.indexOfFirst { it.id == toolId }
                    if (idx >= 0) {
                        val current = toolBlocks[idx].content
                        val updated = if (current.isEmpty()) cleanedLine else "$current\n$cleanedLine"
                        // Keep last 50 lines for display
                        val trimmed = updated.lines().takeLast(50).joinToString("\n")
                        toolBlocks[idx] = toolBlocks[idx].copy(content = trimmed)
                        viewModelScope.launch(Dispatchers.Main) {
                            updateAssistantMessage(assistantId, currentText, true, toolBlocks)
                        }
                    }
                },
            )

            // [T-bash-on-demand] M5 self-heal: our bash wrapper returns sentinel
            // 119 when bash vanished (user apk del'd) after we cached it
            // available. Re-probe + reinstall once and rerun THIS command under
            // bash inline, so it still succeeds instead of failing.
            // Accept both the raw sentinel (119) and the wait(2)-encoded status
            // (119 << 8 = 30464) the coordinator may surface.
            if ((result.exitCode == BASH_MISSING_SENTINEL ||
                    result.exitCode == (BASH_MISSING_SENTINEL shl 8)) && bashScript != null) {
                OnDemandBash.markDisappeared()
                val executor = OnDemandBash.Executor { c, t ->
                    ExecutionCoordinator.execute(sessionId = dispatchSessionId, command = c, timeout = t).exitCode
                }
                val healed = OnDemandBash.ensureBash(context, executor)
                command = if (healed is OnDemandBash.Outcome.Available) wrapForBash(bashScript!!) else bashScript!!
                result = ExecutionCoordinator.execute(
                    sessionId = dispatchSessionId, command = command, timeout = timeoutSec * 1000L)
            }

            // Also scrub markers from the aggregated one-shot output and
            // broker any URLs that only appeared there (defensive — handles
            // executors that don't fire lineCallback for every line).
            val (cleanedOutput, oneShotUrls) = MinisUrlMarker.extract(result.output)
            for (raw in oneShotUrls) MinisOpenUrlBroker.offer(raw)
            val output = if (cleanedOutput.isBlank()) "(no output)" else cleanedOutput
            val exitInfo = if (result.exitCode != 0) " (exit code ${result.exitCode})" else ""
            // Exit code 124 is the BusyBox/GNU timeout-utility convention for
            // a command that exceeded its budget. PersistentShell returns this
            // when its `withTimeoutOrNull(timeout)` wrapper fires.
            val timedOut = result.exitCode == 124

            // Redact env-var values that leaked into the captured output
            // before the model sees them. No-op when Privacy Mode is OFF.
            // Done after exitInfo is appended so the suffix can't accidentally
            // contain a secret that escaped masking. The user-visible streamed
            // content (toolBlocks above) is intentionally left unmasked.
            val finalOutput = "$output$exitInfo"
            val (redactedOut, redactHits) = com.openminis.app.data.EnvVarRedactor.redactIfEnabled(finalOutput)
            if (redactHits > 0) {
                android.util.Log.i("EnvVarRedact", "shell_execute: masked $redactHits env-var value(s) in tool result")
            }

            // [T-bash-on-demand] M5 self-heal: bash disappeared (user apk del'd)
            // → re-probe next time.
            if (result.exitCode == 127 && bashism.mustSwitchInterpreter) {
                OnDemandBash.markDisappeared()
            }
            // §4.2: append the bashism reminder when we fell back to sh and the
            // command failed OR any silent-class rule was hit (S-class exit-0
            // exception, default-on).
            val withReminder = bashReminder?.let { rem ->
                if (result.exitCode != 0 || bashism.hasSilent) "$redactedOut\n\n$rem" else redactedOut
            } ?: redactedOut

            ToolExecutionResult(
                output = nmNotice?.let { "$withReminder\n\n$it" } ?: withReminder, // nanoMuse: install notice
                success = result.exitCode == 0,
                toolTitle = toolTitle,
                timedOut = timedOut,
            )
        } catch (e: Exception) {
            ToolExecutionResult("Error: ${e.message}", false)
        }
    }

    private suspend fun executeBrowserUseTool(argsJson: String, owningSession: String): ToolExecutionResult {
        val input = BrowserActionInput.parse(argsJson)
            ?: return ToolExecutionResult("Error: Invalid browser_use input", false)
        // nanoMuse: hand_over — the page needs the person; the browser goes to them and the call waits for Done.
        if (input.action == com.openminis.app.browser.BrowserAction.HAND_OVER) {
            return nmBrowserHandOver(input, argsJson)
        }

        val parallel = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"
        return try {
            val result = browserTabPool.execute(input)
            if (parallel) { // nanoMuse: do not send artifacts or open UI for a replaced chat.
                kotlin.coroutines.coroutineContext.ensureActive()
                if (owningSession != activeSessionId) throw CancellationException("Chat changed while using the browser")
            }
            val artifactSession = if (parallel) owningSession else activeSessionId
            val toolTitle = try {
                JSONObject(argsJson).optString("tool_title", "browser_use")
            } catch (_: Exception) { "browser_use" }
            // nanoMuse: a refused password / code field hands the browser to the user.
            if (result.text.contains(io.github.nanomuse.guard.BrowserGuard.HANDOFF_PREFIX)) {
                withContext(Dispatchers.Main) { openBrowserSheetForUrl(result.pageURL ?: "") }
            }

            // nanoMuse: a screenshot in the UI is not a model-visible extraction.
            var output = if (parallel) BrowserFollowThrough.modelOutput(input.action, result) else result.text
            var persistentImagePath: String? = result.imageFilePath
            var inferenceBytes: ByteArray? = null

            // Persist browser screenshots to /var/minis/browser/<session>/ so the
            // agent can reference them via minis:// in subsequent tool calls
            // (mirrors iOS AIChatViewModel case "browser_use").
            val base64 = result.base64Image
            var linuxImagePath: String? = null
            if (base64 != null) {
                val raw = try {
                    android.util.Base64.decode(base64, android.util.Base64.DEFAULT)
                } catch (_: Exception) { null }
                if (raw != null) {
                    // Anthropic supports up to 8000×8000 / 5MB; we standardize at 2000
                    // long edge across attachments / browser / read_image.
                    inferenceBytes = resizeJpegToMaxEdge(raw, 2000) ?: raw
                    val filename = "screenshot_${System.currentTimeMillis() / 1000}.jpg"
                    val persistPath = persistBrowserArtifact(filename, raw, artifactSession)
                    if (persistPath != null) {
                        persistentImagePath = persistPath
                        linuxImagePath = "/var/minis/browser/$filename"
                        linuxPathToMinisURL(linuxImagePath)?.let {
                            output = "$output\nminis_url: $it"
                        }
                    }
                }
            }

            // Persist fetched files (fetch action) and append minis_url
            val fetchData = result.fetchedFileData
            val fetchName = result.fetchedFileName
            if (fetchData != null && fetchName != null) {
                persistBrowserArtifact(fetchName, fetchData, artifactSession)
                linuxPathToMinisURL("/var/minis/browser/$fetchName")?.let {
                    output = "$output\nminis_url: $it"
                }
            }

            ToolExecutionResult(
                output = output,
                success = result.success,
                imageData = inferenceBytes,
                imageMimeType = if (inferenceBytes != null) "image/jpeg" else null,
                toolTitle = toolTitle,
                pageURL = result.pageURL,
                imageFilePath = persistentImagePath,
                imageLinuxPath = linuxImagePath,
                timedOut = parallel && result.timedOut, // nanoMuse
                browserTabId = result.tabId.takeIf { parallel },
                browserReadText = result.readableText.takeIf { parallel },
            )
        } catch (e: Exception) {
            val test = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"
            if (test && e is CancellationException) throw e // nanoMuse: Stop is not a browser failure.
            ToolExecutionResult(if (test) "The browser action failed." else "Error: ${e.message}", false)
        }
    }

    /**
     * Write bytes to <filesDir>/minis-sessions/<sessionId>/browser/<filename>.
     * That directory is bind-mounted to `/var/minis/browser/` so the agent can
     * read it back via file_read / file_write / minis:// URLs.
     * Returns the host absolute path on success, null otherwise.
     */
    private fun persistBrowserArtifact(filename: String, data: ByteArray, owner: String): String? {
        val sid = owner.takeIf { it.isNotEmpty() } ?: return null
        return try {
            val dir = java.io.File(context.filesDir, "minis-sessions/$sid/browser").apply { mkdirs() }
            val file = java.io.File(dir, filename)
            file.writeBytes(data)
            file.absolutePath
        } catch (e: Exception) {
            // nanoMuse: file exceptions may contain a private path.
            nmLogPrivateFailure("persistBrowserArtifact failed", e)
            null
        }
    }

    /**
     * Convert a Linux path under /var/minis/ to a percent-encoded minis:// URL.
     * Mirrors iOS AIChatViewModel.linuxPathToMinisURL.
     */
    private fun linuxPathToMinisURL(path: String): String? {
        val prefix = "/var/minis/"
        if (!path.startsWith(prefix)) return null
        val rest = path.removePrefix(prefix)
        val slash = rest.indexOf('/')
        if (slash < 0) return null
        val namespace = rest.substring(0, slash)
        val filename = rest.substring(slash + 1)
        val encoded = java.net.URLEncoder.encode(filename, "UTF-8").replace("+", "%20")
        return "minis://$namespace/$encoded"
    }

    /**
     * Resize a JPEG so its longest edge is at most `maxEdge` px. Returns null
     * if already within bounds. Mirrors iOS AIChatViewModel.resizedImageData.
     */
    private fun resizeJpegToMaxEdge(data: ByteArray, maxEdge: Int): ByteArray? {
        val bmp = android.graphics.BitmapFactory.decodeByteArray(data, 0, data.size) ?: return null
        val longest = maxOf(bmp.width, bmp.height)
        if (longest <= maxEdge) { bmp.recycle(); return null }
        val scale = maxEdge.toFloat() / longest
        val w = (bmp.width * scale).toInt()
        val h = (bmp.height * scale).toInt()
        val resized = android.graphics.Bitmap.createScaledBitmap(bmp, w, h, true)
        bmp.recycle()
        val out = java.io.ByteArrayOutputStream()
        resized.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, out)
        resized.recycle()
        return out.toByteArray()
    }

    private fun executeMemoryWriteTool(argsJson: String): ToolExecutionResult {
        val repo = memoryRepository ?: return ToolExecutionResult("Error: Memory not available", false)
        if (!_memoryEnabled.value) {
            val msg = "Memory writes are disabled for this session (user toggled /memory off). Reads remain available."
            return ToolExecutionResult(msg, false, toolTitle = "Memory (disabled)")
        }
        val result = MemoryTools.executeMemoryWrite(argsJson, repo)
        // Record for SessionMemorySheet
        val content = try {
            JSONObject(argsJson).optString("content", "")
        } catch (_: Exception) { "" }
        _memoryToolRecords.value = _memoryToolRecords.value + MemoryToolRecord(
            title = result.toolTitle,
            isWrite = true,
            preview = content.lines().firstOrNull { it.isNotBlank() }?.take(100) ?: "",
            output = result.output,
            writtenContent = content,
        )
        return ToolExecutionResult(result.output, result.success, toolTitle = result.toolTitle)
    }

    private fun executeMemoryGetTool(argsJson: String): ToolExecutionResult {
        val repo = memoryRepository ?: return ToolExecutionResult("Error: Memory not available", false)
        val result = MemoryTools.executeMemoryGet(argsJson, repo)
        val keywords = try {
            JSONObject(argsJson).optString("keywords", "")
        } catch (_: Exception) { "" }
        _memoryToolRecords.value = _memoryToolRecords.value + MemoryToolRecord(
            title = result.toolTitle,
            isWrite = false,
            preview = if (keywords.isNotBlank()) "Search: $keywords" else result.output.take(100),
            output = result.output,
            keywords = keywords,
        )
        return ToolExecutionResult(result.output, result.success, toolTitle = result.toolTitle)
    }

    // ─── UI Helpers ──────────────────────────────────────────────────────

    private fun updateAssistantMessage(
        id: String,
        content: String,
        isStreaming: Boolean,
        toolBlocks: List<AssistantBlock>,
        isAwaitingModelResponse: Boolean = false,
    ) {
        // T-streaming-side-channel: during a live turn, write high-frequency
        // fields into [_streamingById] instead of mutating the canonical
        // message list. This keeps the `messages` StateFlow reference stable
        // across the turn so ChatScreen's top-level reads
        // (`messages.any/.associate/.isNotEmpty/.lastOrNull`) don't trigger
        // a full recompose of the 8980-line composable on every token.
        //
        // On stream end (isStreaming=false), drain the accumulated delta
        // back into the canonical message in a single `_messages` emit, then
        // clear the side-channel entry so post-turn reads (history rebuild,
        // persist, agent loop) see the canonical truth.
        if (isStreaming) {
            val toolBlocksImmutable = toolBlocks.toList()

            // [T-android-stream-flush-dualpath] Dual-path flush at the
            // message-accumulation layer (NOT per-fragment, which never
            // throttled). Decide whether to publish this delta now:
            //   • structural change (toolBlocks count / awaiting flag) →
            //     publish immediately — these drive tool-bubble UI and must
            //     never be coalesced away or the bubble state stalls.
            //   • else time-path: enough ms since last publish for this length.
            //   • else newline fast-path: a line break in the newly-streamed
            //     chunk + ≥50 new chars, gated to short docs (iOS parity).
            // When none fire, stash the latest as a trailing publish so the
            // final chunk before a pause still lands; a fresh delta cancels
            // and replaces it.
            val st = streamFlushStates.getOrPut(id) {
                StreamFlushState().also { it.lastFlushedLen = 0 }
            }
            val prev = _streamingById.value[id]
            // [T-android-stream-flush-review] Structural change also covers an
            // in-place tool-block STATUS flip (running → success), not just a
            // count change — otherwise a spinner→checkmark could lag up to one
            // throttle tier. Compare a cheap (kind,status) fingerprint.
            val toolStatusChanged = prev != null &&
                prev.toolBlocks.size == toolBlocksImmutable.size &&
                toolBlocksImmutable.indices.any { i ->
                    prev.toolBlocks[i].toolStatus != toolBlocksImmutable[i].toolStatus
                }
            val structuralChange = prev == null ||
                prev.toolBlocks.size != toolBlocksImmutable.size ||
                prev.isAwaitingModelResponse != isAwaitingModelResponse ||
                toolStatusChanged
            val now = System.currentTimeMillis()
            val elapsed = now - st.lastFlushMs
            val throttle = streamFlushThrottleMs(content.length)
            val newChunk = if (content.length > st.lastFlushedLen) {
                content.substring(st.lastFlushedLen.coerceAtMost(content.length))
            } else ""
            val unflushed = content.length - st.lastFlushedLen
            val newlineFlush = content.length < NEWLINE_FLUSH_MAX_LEN &&
                newChunk.contains('\n') &&
                unflushed >= NEWLINE_FLUSH_MIN_CHARS

            fun publish(text: String, blocks: List<AssistantBlock>, awaiting: Boolean) {
                _streamingById.value = _streamingById.value + (
                    id to StreamingDelta(
                        content = text,
                        toolBlocks = blocks,
                        isAwaitingModelResponse = awaiting,
                    )
                )
                st.lastFlushMs = System.currentTimeMillis()
                st.lastFlushedLen = text.length
            }

            if (structuralChange || elapsed >= throttle || newlineFlush) {
                st.trailingJob?.cancel()
                st.trailingJob = null
                st.pendingContent = null
                publish(content, toolBlocksImmutable, isAwaitingModelResponse)
            } else {
                // Throttled: always record this delta as the freshest pending
                // value, so whenever the trailing job fires it publishes the
                // latest text — not whatever was captured when it was first
                // scheduled (review #2). Schedule the job only once.
                st.pendingContent = content
                st.pendingBlocks = toolBlocksImmutable
                st.pendingAwaiting = isAwaitingModelResponse
                if (st.trailingJob == null) {
                    val wait = (throttle - elapsed).coerceAtLeast(16L)
                    st.trailingJob = viewModelScope.launch {
                        kotlinx.coroutines.delay(wait)
                        val pc = st.pendingContent
                        if (pc != null) {
                            publish(pc, st.pendingBlocks, st.pendingAwaiting)
                            st.pendingContent = null
                        }
                        st.trailingJob = null
                    }
                }
            }
            // [T-android-timeout-while-running] If a transient banner
            // (`message.error`) is still on the canonical assistant message
            // when a fresh streaming event arrives, the banner is stale —
            // the model is producing again, by construction the prior
            // transient timeout / retry / fallback has been resolved.
            // Clear it in the same mutation. setTransientInlineError /
            // setInlineError are the only paths that write `error`; the
            // terminal path (setInlineError) sets isStreaming=false on the
            // same message in the same emit, so it cannot reach this
            // branch and the clear is safe.
            //
            // 𝙓𝙄𝙉 TG36302 (0.10): user saw a red "timeout / retry" banner
            // glued to the bottom of the conversation while the agent
            // continued running (LM Studio tool loop on 30/30, "Minis is
            // thinking" indicator). Caused by (a) the fallback-switch branch in
            // runAgentLoop not calling clearInlineError(), and (b) the
            // streaming-side-channel writing every subsequent delta into
            // _streamingById without ever touching _messages where
            // `error` lives. (a) is fixed at the fallback site; (b) is
            // fixed here defensively so any future write-path that forgets
            // to clear can't strand a stale banner across the rest of
            // the turn.
            val canonical = _messages.value
            val canonicalIdx = canonical.indexOfLast { it.id == id }
            if (canonicalIdx >= 0 && canonical[canonicalIdx].error != null) {
                val updated = canonical.toMutableList()
                updated[canonicalIdx] = canonical[canonicalIdx].copy(error = null)
                _messages.value = updated
            }
            return
        }
        // [T-android-stream-flush-dualpath] Stream end → cancel any pending
        // trailing flush and drop the throttle accumulator for this message;
        // the canonical drain below publishes the final, complete text.
        clearStreamFlushState(id)
        // Stream end → sync delta into canonical message + clear side-channel.
        val current = _messages.value
        val idx = current.indexOfLast { it.id == id }
        if (idx < 0) {
            // The message itself is gone (e.g. clearChat raced ahead) —
            // just clear any leftover stream delta and bail.
            if (_streamingById.value.containsKey(id)) {
                _streamingById.value = _streamingById.value - id
            }
            return
        }
        val updated = current.toMutableList()
        updated[idx] = current[idx].copy(
            content = content,
            isStreaming = false,
            toolBlocks = toolBlocks.toList(),
            isAwaitingModelResponse = isAwaitingModelResponse,
        )
        _messages.value = updated
        if (_streamingById.value.containsKey(id)) {
            _streamingById.value = _streamingById.value - id
        }
    }

    /**
     * Read a message's content + toolBlocks honoring any active streaming
     * delta. Use this from non-render code that needs the "current" view of
     * a message during a live turn (e.g. agent history builders, persistence
     * snapshots) without forcing the render layer to consult the delta map.
     */
    internal fun effectiveContent(id: String): String? {
        val delta = _streamingById.value[id]
        if (delta != null) return delta.content
        return _messages.value.firstOrNull { it.id == id }?.content
    }

    /**
     * Force-drain any outstanding streaming delta for [id] back into the
     * canonical message and clear the side-channel slot. Called from turn
     * exit paths (cancel / error / retry / resume / clearChat) so the
     * canonical message reflects all accumulated content even if the last
     * [updateAssistantMessage] call had isStreaming=true.
     */
    private fun flushStreamingDelta(id: String) {
        val delta = _streamingById.value[id] ?: return
        val current = _messages.value
        val idx = current.indexOfLast { it.id == id }
        if (idx >= 0) {
            val updated = current.toMutableList()
            updated[idx] = current[idx].copy(
                content = delta.content,
                isStreaming = false,
                toolBlocks = delta.toolBlocks,
                isAwaitingModelResponse = delta.isAwaitingModelResponse,
            )
            _messages.value = updated
        }
        // [T-android-stream-flush-review] Cancel the pending trailing flush
        // BEFORE clearing the side channel — otherwise its viewModelScope
        // coroutine (not cancelled by streamJob.cancel) fires later and
        // re-adds the orphan side-channel entry, reviving a stale "thinking"
        // row after the turn was stopped/drained.
        clearStreamFlushState(id)
        _streamingById.value = _streamingById.value - id
    }

    /** Drain ALL outstanding streaming deltas (called on global resets). */
    private fun flushAllStreamingDeltas() {
        clearAllStreamFlushStates()
        val pending = _streamingById.value
        if (pending.isEmpty()) return
        val current = _messages.value.toMutableList()
        var changed = false
        for ((id, delta) in pending) {
            val idx = current.indexOfLast { it.id == id }
            if (idx < 0) continue
            current[idx] = current[idx].copy(
                content = delta.content,
                isStreaming = false,
                toolBlocks = delta.toolBlocks,
                isAwaitingModelResponse = delta.isAwaitingModelResponse,
            )
            changed = true
        }
        if (changed) _messages.value = current
        _streamingById.value = emptyMap()
    }

    /**
     * Build the ordered AgentContentPart list for this turn by walking the slice of
     * `allToolBlocks` that belongs to the current turn (from `turnStartBlockIndex` to
     * the end). Text blocks become `Text`, tool_use blocks become `ToolUse` — the
     * original stream order is preserved by the list slice order. Thinking and info
     * blocks are skipped (they're persisted via `reasoningContent` or not at all).
     */
    private fun buildTurnParts(
        allToolBlocks: List<AssistantBlock>,
        turnStartBlockIndex: Int,
        toolCallInputs: Map<String, String>,
    ): List<AgentContentPart> {
        if (turnStartBlockIndex >= allToolBlocks.size) return emptyList()
        val out = mutableListOf<AgentContentPart>()
        for (i in turnStartBlockIndex until allToolBlocks.size) {
            val block = allToolBlocks[i]
            when (block.kind) {
                "text" -> if (block.content.isNotEmpty()) {
                    out.add(AgentContentPart.Text(block.content))
                }
                "tool_use" -> {
                    val name = block.toolName
                    if (name.isBlank()) continue
                    val inputStr = toolCallInputs[block.id] ?: "{}"
                    val inputJson = try { JSONObject(inputStr) } catch (_: Exception) { JSONObject() }
                    // [T-android-gemini3-thoughtsig / #179] Carry the block's
                    // signature into the persisted/replayed ToolUse.
                    out.add(AgentContentPart.ToolUse(block.id, name, inputJson, thoughtSignature = block.thoughtSignature))
                }
                // "thinking" / "info" → not persisted in parts
                else -> { /* skip */ }
            }
        }
        return out
    }

    /**
     * Persist a single agent turn: the ordered list of AgentContentParts produced
     * in this turn (text segments and tool_use blocks interleaved in the order they
     * were emitted). Mirrors iOS's per-turn `persistAgentMessage` — one DB row per
     * turn, no cross-turn accumulation, preserving `parts` array order.
     *
     * This is the right entry point for the agent loop; the legacy
     * `persistAssistantMessage(text, usage, toolBlocks, ...)` accumulated all history
     * on every call, which caused:
     *   - Duplicate tool_use rows across turns (crashed LazyColumn key uniqueness)
     *   - Orphan tool_result detection thrashing (sanitize injecting placeholders)
     *   - Lost chronological text ↔ tool_use ordering within a single turn
     */
    /**
     * Serialize a turn's [AgentContentPart] list into the on-disk parts_json
     * shape (text + toolUse blocks). Shared by [persistAssistantTurn] (the
     * authoritative per-turn row write) and the live session-list preview
     * update ([T-android-session-last-message-live-tool-call]) so both produce
     * an identical payload that [ChatRepository.extractTextPreview] understands.
     */
    private fun buildAssistantPartsJson(
        parts: List<AgentContentPart>,
        toolBlockMeta: Map<String, AssistantBlock>,
        routeFingerprint: String? = null,
        completedOwnKeyReply: Boolean = false,
    ): String = buildString {
        val completionField = if (completedOwnKeyReply) ",\"_tamaReplyCompleted\":true" else ""
        val routeField = routeFingerprint
            ?.takeIf { ai.tama.router.ModelRouteHistory.validFingerprint(it) }
            ?.let { ",\"_tamaRoute\":${escapeJson(it)}" }.orEmpty()
        append("[")
        parts.forEachIndexed { index, part ->
            if (index > 0) append(",")
            when (part) {
                is AgentContentPart.Text -> {
                    append("""{"type":"text","value":${escapeJson(part.text)}$routeField$completionField}""")
                }
                is AgentContentPart.ToolUse -> {
                    // Skip tool_use with blank name — upstream bug guard.
                    val name = part.name
                    if (name.isBlank()) return@forEachIndexed
                    val inputStr = part.input.toString()
                    val meta = toolBlockMeta[part.id]
                    val desc = meta?.toolTitle ?: ""
                    val pageURL = meta?.browserURL ?: ""
                    val imgPath = meta?.imageFilePath ?: ""
                    // [T-android-gemini3-thoughtsig / #179] Persist the captured
                    // signature (null-literal when absent) so it survives a session
                    // reload and can be replayed on the historical functionCall.
                    val sigJson = part.thoughtSignature?.let { escapeJson(it) } ?: "null"
                    append("""{"type":"toolUse","value":{"toolUseId":${escapeJson(part.id)},"name":${escapeJson(name)},"input":${escapeJson(inputStr)},"description":${escapeJson(desc)},"pageURL":${escapeJson(pageURL)},"imageFilePath":${escapeJson(imgPath)},"thoughtSignature":$sigJson}$routeField$completionField}""")
                }
                else -> { /* tool_result is persisted via persistToolResultMessage */ }
            }
        }
        append("]")
    }

    private suspend fun persistAssistantTurn(
        assistantId: String, // nanoMuse: bind this save to its original UI bubble.
        parts: List<AgentContentPart>,
        usage: LLMUsage?,
        reasoningContent: String? = null,
        toolBlockMeta: Map<String, AssistantBlock> = emptyMap(),
        routeFingerprint: String? = null,
        completedOwnKeyReply: Boolean = false,
        sentModel: com.openminis.app.data.model.ModelAttributionSnapshot? = null, // nanoMuse
    ): String? {
        if (parts.isEmpty()) return null
        val partsJson = buildAssistantPartsJson(parts, toolBlockMeta, routeFingerprint, completedOwnKeyReply)
        val tokenJson = usage?.let {
            """{"inputTokens":${it.inputTokens},"outputTokens":${it.outputTokens},"cacheCreationTokens":${it.cacheCreationInputTokens ?: 0},"cacheReadTokens":${it.cacheReadInputTokens ?: 0},"latestContextTokens":${it.latestContextTokens}}"""
        }
        val entity = chatRepository.appendMessage(
            realSessionId.ifEmpty { sessionId }, "assistant", partsJson, tokenJson,
            reasoningContent = reasoningContent,
            // nanoMuse: Test captured the actual sending model before collecting the stream.
            modelSnapshot = if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
                sentModel else currentModelSnapshot(),
        )
        if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test") withContext(Dispatchers.Main) {
            nmBindAssistantRow(entity.sessionId, assistantId, entity.id) // nanoMuse
        }
        return entity.id
    }

    // nanoMuse: called on Main. A late save must not attach to a newer bubble or another chat.
    private fun nmBindAssistantRow(savedSession: String, assistantId: String, rowId: String) {
        if (activeSessionId != savedSession) return
        val messages = _messages.value
        val index = messages.indexOfLast { it.id == assistantId && it.role == "assistant" }
        if (index < 0) return
        val bubble = messages[index]
        _messages.value = messages.toMutableList().apply {
            this[index] = bubble.copy(sourceDbIds = bubble.sourceDbIds + rowId)
        }
    }

    @Deprecated("Use persistAssistantTurn(parts, ...) for per-turn delta persistence")
    private suspend fun persistAssistantMessage(
        text: String,
        usage: LLMUsage?,
        toolBlocks: List<AssistantBlock>? = null,
        toolCallInputs: Map<String, String> = emptyMap()
        ,
        reasoningContent: String? = null,
    ) {
        if (text.isEmpty() && (toolBlocks == null || toolBlocks.isEmpty())) return

        val partsJson = buildString {
            append("[")
            var first = true
            if (text.isNotEmpty()) {
                append("""{"type":"text","value":${escapeJson(text)}}""")
                first = false
            }
            toolBlocks?.forEach { block ->
                // Only persist real tool-use blocks. text / thinking / info blocks are
                // either represented via the `text` parameter (accumulatedText) or
                // reconstructed from thinking metadata; persisting them as `toolUse`
                // produces empty-name records that Anthropic rejects with
                // "messages.N.content.M.tool_use.name: String should have at least 1 character".
                if (block.kind != "tool_use") return@forEach
                if (block.toolName.isBlank()) return@forEach  // extra safety
                if (!first) append(",")
                first = false
                val inputJson = toolCallInputs[block.id]?.let { escapeJson(it) } ?: "\"\""
                val pUrl = block.browserURL ?: ""
                val iPath = block.imageFilePath ?: ""
                append("""{"type":"toolUse","value":{"toolUseId":${escapeJson(block.id)},"name":${escapeJson(block.toolName)},"input":$inputJson,"description":${escapeJson(block.toolTitle)},"pageURL":${escapeJson(pUrl)},"imageFilePath":${escapeJson(iPath)},"thoughtSignature":null}}""")
            }
            append("]")
        }
        val tokenJson = usage?.let {
            """{"inputTokens":${it.inputTokens},"outputTokens":${it.outputTokens},"cacheCreationTokens":${it.cacheCreationInputTokens ?: 0},"cacheReadTokens":${it.cacheReadInputTokens ?: 0},"latestContextTokens":${it.latestContextTokens}}"""
        }
        chatRepository.appendMessage(
            realSessionId.ifEmpty { sessionId }, "assistant", partsJson, tokenJson,
            reasoningContent = reasoningContent,
            modelSnapshot = currentModelSnapshot(),
        )
    }

    /** Persist tool results as a user-role message (mirrors iOS behavior). */
    private suspend fun persistToolResultMessage(parts: List<AgentContentPart>): String? {
        val results = parts.filterIsInstance<AgentContentPart.ToolResult>()
        if (results.isEmpty()) return null
        val partsJson = buildString {
            append("[")
            results.forEachIndexed { index, result ->
                if (index > 0) append(",")
                val snapshotText = escapeJson(result.content.lines().takeLast(30).joinToString("\n"))
                append("""{"type":"toolResult","value":{"toolUseId":${escapeJson(result.id)},"name":${escapeJson(result.name)},"output":${escapeJson(result.content)},"success":${!result.isError},"snapshot":{"type":"text","text":$snapshotText}}}""")
            }
            append("]")
        }
        val entity = chatRepository.appendMessage(realSessionId.ifEmpty { sessionId }, "user", partsJson)
        return entity.id
    }

    // nanoMuse: retries and fallbacks derive their prompt from this exact session snapshot.
    private fun nmCapturePromptInput(routineFraming: String? = null): PromptProfiles.Input {
        var snapshot: PromptProfiles.Input? = null
        buildSystemPrompt(onSnapshot = { snapshot = it }, routineFraming = routineFraming)
        return checkNotNull(snapshot)
    }

    // nanoMuse: an optional local, count-only snapshot for /prompt-size.
    private fun buildSystemPrompt(
        onSnapshot: ((ai.tama.chat.PromptProfiles.Input) -> Unit)? = null,
        onMeasured: ((List<PromptSize.Measure<PromptSize.Section>>, Boolean?) -> Unit)? = null,
        routineFraming: String? = null, // nanoMuse: captured from the owning alarm, not from session addenda.
    ): String? {
        // Cache-friendly layout: keep `base` byte-stable by stripping out anything
        // that varies per request, then append a "Runtime context" suffix at the
        // very end with all the dynamic bits (date, timezone, locale, configured
        // minis-model-use count). OpenAI / DeepSeek prompt caching is prefix-
        // based, so the longer the static head, the better the hit rate.
        // Pre-T122 the prompt embedded `Current time: yyyy-MM-dd HH:mm` mid-base,
        // which guaranteed cache misses across minute boundaries — even a quick
        // follow-up could land on a different minute and pay full ingestion.
        val today = java.time.LocalDate.now()
        val dateStr = today.format(java.time.format.DateTimeFormatter.ISO_LOCAL_DATE)
        val tzId = java.util.TimeZone.getDefault().id
        val lang = context.resources.configuration.locales[0].toLanguageTag()

        // Count of agent-loop-visible models for the `minis-model-use` CLI
        // (exposed as a shell command via the native_offload handler).
        val modelUseCount = try { providerRepository.resolvedAgentLoopEntries().size } catch (_: Exception) { 0 }

        // [T-soul-md] Layer 1 is rendered by SystemPromptBuilder, which
        // owns the "You are <name>, a capable AI assistant running on an
        // Android device ..." identity sentence (parametric on SOUL.md's
        // `name` field) and optionally appends a clearly-labeled
        // Personality section from SOUL.md's body. The original wording
        // is preserved inside SystemPromptBuilder.IDENTITY_TEMPLATE so we
        // don't regress model behavior that depended on it. When SOUL.md
        // has no personality body, identitySection() returns the identity
        // sentence with its original single trailing space — the full
        // assembled prompt then matches the pre-SOUL prompt byte-for-byte.
        val identitySection = com.openminis.app.agent.SystemPromptBuilder.identitySection(context)
        // [T-memory-toggle-gates-injection-and-tools-android] Mirror the iOS
        // gate: when memory is disabled for this session, replace the
        // "memory_write / memory_get" tool bullets and the "Memory system:"
        // guidance block with a single explicit DISABLED notice. The model
        // never sees the tools either (filtered in agentTools above), but
        // surfacing the state in the prompt lets it explain why memories
        // aren't reachable when the user asks. The fragment / tool dual
        // gate is symmetrical: enable both or disable both, never mismatch.
        val memoryOn = _memoryEnabled.value
        // nanoMuse: share the exact memory instructions with the count-only host fixture.
        val toolListMemoryBullets = ai.tama.chat.AgentMemoryPrompt.toolList(memoryOn)
        val memorySystemSection = ai.tama.chat.AgentMemoryPrompt.guidance(memoryOn)
        // nanoMuse: the same stable template is shared with the host measurement.
        val base = ai.tama.chat.AgentBasePrompt.build(identitySection)

        // nanoMuse: match iOS suffix groups: model/tool/session state, then memory and USER.md;
        // PromptCacheLayout appends runtime context last by contract.
        // T-skillscan: rescan disk before reading the fragment so a skill
        // that an earlier turn dropped via shell `git clone` (which bypasses
        // the file_write hook below) becomes visible on the very next user
        // turn instead of "after kill app". Cheap: loadAll is a SQLite
        // SELECT + listFiles, no network.
        skillRepository?.reloadFromDisk()
        val skillFragment = skillRepository?.skillPromptFragment(activeSessionId)
        // [T-mcp-integration-android] Re-read servers.json (the CLI / file
        // browser may have changed it out-of-band) then build the Top-20
        // enabled-MCP disclosure, injected right after the skills fragment.
        mcpRepository?.reloadFromDisk()
        val mcpFragment = mcpRepository?.mcpPromptFragment(activeSessionId)
        // [T-memory-toggle-gates-injection-and-tools-android] Skip loading
        // GLOBAL.md + recent daily logs entirely when the user has turned
        // memory off for this session. Cheaper (no disk read) and — more
        // importantly — keeps the model from seeing stale persistent state
        // it can't tell the user how to manage. Skills and SOUL.md are
        // intentionally NOT gated by this toggle: skills are part of the
        // tool surface and SOUL.md is part of identity, both orthogonal
        // to the memory feature.
        val globalMemoryFragment = if (memoryOn) memoryRepository?.loadGlobalMemoryFragment() else null
        val dailyMemoryFragment = if (memoryOn) memoryRepository?.loadRecentDailyMemoryFragment() else null
        // [XSessionDiag] Hypothesis 3: ties the memory-injection sizes to a
        // SESSION id. MemoryRepository itself has no session context, so its own
        // `memory/daily-inject` line (which names the source files) cannot say who
        // received them — this line is the join key between the two. Emitted once
        // per system-prompt build, not per request iteration.
        AppLogger.info(
            "XSessionDiag",
            "[XSessionDiag] prompt/memory: session=${activeSessionId.take(8)} " +
                "memoryEnabled=$memoryOn " +
                "globalChars=${globalMemoryFragment?.length ?: 0} " +
                "dailyChars=${dailyMemoryFragment?.length ?: 0}",
        )

        // nanoMuse: cache providers match a byte prefix. Keep the safety policy and Hands ladder
        // ahead of every memory/runtime/session fragment, then append volatile data deterministically.
        val sessionKey = realSessionId.ifEmpty { sessionId }
        val runtimeContext = """
            Runtime context:
            - Current date: $dateStr ($tzId)
            - Device language: $lang
            - minis-model-use models available: $modelUseCount
        """.trimIndent()
        val namingAddendum = if (nmFirstConversation.isBoundTo(sessionKey)) {
            nmFirstConversation.promptAddendum()
        } else {
            null
        }
        // nanoMuse: label each actual section once, so diagnostics cannot change its contents
        // or order. A local command or isolated debug test receives counts, never fragments.
        val stable: List<Pair<PromptSize.Section, String?>> = listOf(
            PromptSize.Section.RISK_POLICY to io.github.nanomuse.guard.RiskPolicy.promptParagraph(),
            PromptSize.Section.HANDS to io.github.nanomuse.hands.Hands.promptParagraph(context),
        )
        val volatile: List<Pair<PromptSize.Section, String?>> = listOf(
            PromptSize.Section.SKILLS to skillFragment,
            PromptSize.Section.MCP to mcpFragment,
            PromptSize.Section.NAMING to namingAddendum,
            PromptSize.Section.MEDIA to io.github.nanomuse.media.MediaModels.promptParagraph(context),
            PromptSize.Section.COMPUTERS to io.github.nanomuse.reach.Computers.promptParagraph(context),
            PromptSize.Section.SESSION to io.github.nanomuse.chat.SessionAddenda.forPrompt(
                sessionKey, exceptTag = if (routineFraming != null) io.github.nanomuse.chat.RoutineWakes.ADDENDUM_TAG else null,
            ),
            PromptSize.Section.GOALS to io.github.nanomuse.goals.GoalFlow.systemAddendum(context, sessionKey),
            PromptSize.Section.FEED to io.github.nanomuse.feed.FeedFlow.systemAddendum(context, sessionKey),
            PromptSize.Section.MEMORY_TOOLS to toolListMemoryBullets,
            PromptSize.Section.MEMORY_GUIDANCE to memorySystemSection,
            PromptSize.Section.GLOBAL_MEMORY to globalMemoryFragment,
            PromptSize.Section.DAILY_MEMORY to dailyMemoryFragment,
            PromptSize.Section.USER_FILE to io.github.nanomuse.sysfiles.UserFile.promptFragment(context),
        ) + listOfNotNull(routineFraming?.let { PromptSize.Section.ROUTINE to it })
        // nanoMuse: capture the exact session fragments once; retries derive smaller profiles
        // from this snapshot instead of re-reading memory or rebuilding completed tool results.
        val profileInput = ai.tama.chat.PromptProfiles.Input(identitySection, base, stable, volatile, runtimeContext)
        onSnapshot?.invoke(profileInput)
        val built = ai.tama.chat.PromptProfiles.build(ai.tama.router.Profile.FULL, profileInput)
        if (onMeasured != null) runCatching {
            // nanoMuse: measure the exact compact prompt, not the former dieted template.
            val imageReady = runCatching { io.github.nanomuse.media.MediaModels.agentImageEndpoint(context) != null }.getOrNull()
            onMeasured(built.sizes, imageReady)
        }
        return built.prompt
    }

    // ─── Legacy tool execution methods (kept for compatibility) ───────────

    fun executeMemoryWrite(argsJson: String): MemoryTools.ToolResult {
        val repo = memoryRepository ?: return MemoryTools.ToolResult("Error: Memory not available", false)
        if (!_memoryEnabled.value) {
            return MemoryTools.ToolResult(
                "Memory writes are disabled for this session. Reads are still available. The user can re-enable writes via the /memory slash command.",
                false,
            )
        }
        val result = MemoryTools.executeMemoryWrite(argsJson, repo)
        val content = try {
            JSONObject(argsJson).optString("content", "")
        } catch (_: Exception) { "" }
        _memoryToolRecords.value = _memoryToolRecords.value + MemoryToolRecord(
            title = result.toolTitle,
            isWrite = true,
            preview = content.lines().firstOrNull { it.isNotBlank() }?.take(100) ?: "",
            output = result.output,
            writtenContent = content,
        )
        return result
    }

    fun executeMemoryGet(argsJson: String): MemoryTools.ToolResult {
        val repo = memoryRepository ?: return MemoryTools.ToolResult("Error: Memory not available", false)
        val result = MemoryTools.executeMemoryGet(argsJson, repo)
        val keywords = try {
            JSONObject(argsJson).optString("keywords", "")
        } catch (_: Exception) { "" }
        _memoryToolRecords.value = _memoryToolRecords.value + MemoryToolRecord(
            title = result.toolTitle,
            isWrite = false,
            preview = if (keywords.isNotBlank()) "Search: $keywords" else result.output.take(100),
            output = result.output,
            keywords = keywords,
        )
        return result
    }

    suspend fun executeBrowserUse(argsJson: String): BrowserToolResult {
        val input = BrowserActionInput.parse(argsJson)
            ?: return BrowserToolResult(text = "Error: Invalid browser_use input. Required: 'action' parameter.", success = false)

        return try {
            val result = browserTabPool.execute(input)
            BrowserToolResult(
                text = result.text,
                success = result.success,
                base64Image = result.base64Image,
                imageFilePath = result.imageFilePath,
                pageURL = result.pageURL,
            )
        } catch (e: Exception) {
            BrowserToolResult(text = "Error: ${e.message}", success = false)
        }
    }

    data class BrowserToolResult(
        val text: String,
        val success: Boolean,
        val base64Image: String? = null,
        val imageFilePath: String? = null,
        val pageURL: String? = null,
    )

    // ─── Misc Helpers ────────────────────────────────────────────────────

    /**
     * T209: resize image bytes for the LLM inference payload only — the
     * full-resolution original is preserved on disk (mediaStore + uploads
     * dir) so chat history fullscreen view, agent shell `cat`, and
     * `read_image` all see the user's original picture, matching iOS.
     *
     * Returns null when the source already fits within [maxEdge] (caller
     * should fall back to [rawBytes]) or on any decode/compress failure.
     */
    private fun resizeImageBytes(
        rawBytes: ByteArray,
        mimeType: String,
        maxEdge: Int = 2000,
    ): ByteArray? {
        return try {
            val original = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) ?: return null
            if (original.width <= maxEdge && original.height <= maxEdge) {
                original.recycle()
                return null
            }
            val scale = maxEdge.toFloat() / maxOf(original.width, original.height)
            val w = (original.width * scale).toInt()
            val h = (original.height * scale).toInt()
            val scaled = Bitmap.createScaledBitmap(original, w, h, true)
            val out = ByteArrayOutputStream()
            val format = if (mimeType.contains("png")) Bitmap.CompressFormat.PNG
            else Bitmap.CompressFormat.JPEG
            scaled.compress(format, 85, out)
            if (scaled !== original) scaled.recycle()
            original.recycle()
            out.toByteArray()
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Bundle of everything derived from a user-message's input attachments:
     * the resized in-memory image bytes for the LLM, file:// URIs of the
     * persisted copies (for stable rendering across app restarts), the
     * filenames in original attachment order (images first, then non-image
     * files — matches the rendering convention in UserAttachmentList), and
     * the mediaRef JSON parts that need to be embedded in parts_json so the
     * attachments survive a session reload (T128).
     */
    private data class PreparedAttachments(
        val imageParts: List<LLMMessage.ImagePart>,
        val imageUris: List<Uri>,
        val attachmentNames: List<String>,
        val mediaRefPartsJson: List<String>,
        // T132: iOS-parity additions so the model sees the attachment as
        // a real file in the agent's sandbox (read_image / shell_execute can
        // open these paths).
        //   imageUploadPaths: one /var/minis/attachments/uploads/<safe> per
        //     inlined image, in the same order as `imageParts`.
        //   attachedFilesXml:  null when no attachments, otherwise the
        //     <user-attached-files> XML block iOS appends to the user turn.
        val imageUploadPaths: List<String>,
        val attachedFilesXml: String?,
        // T150: file:// URIs of persisted non-image attachments, in the same
        // order as the non-image suffix of `attachmentNames`. Carried into
        // ChatMessage so the user-bubble file chip can route a tap directly
        // to FilePreviewScreen without re-resolving by filename.
        val nonImageUris: List<Uri>,
    )

    /**
     * Resize each image attachment, copy the bytes into MediaStore (private
     * filesDir/media/<date>/<sessionId>/<id>.<ext>), and return both the
     * in-memory bytes (for the LLM) and a stable file:// URI + mediaRef JSON
     * part (for persistence + reload). T150: non-image attachments take the
     * same persistence + uploadsHostDir path so they survive session reload
     * and remain visible to the agent's shell tools — but their content is
     * NOT inlined into the LLM payload (parity with iOS processAttachments,
     * AIChatViewModel.swift L1552-1645).
     */
    private fun prepareUserAttachments(
        attachments: List<InputAttachment>,
        sessionId: String,
    ): PreparedAttachments {
        val imageParts = mutableListOf<LLMMessage.ImagePart>()
        val imageUris = mutableListOf<Uri>()
        val imageNames = mutableListOf<String>()
        val nonImageNames = mutableListOf<String>()
        val nonImageUris = mutableListOf<Uri>()
        // T150: separate buffers so the persisted mediaRefPartsJson is
        // image-first, matching the on-screen UserAttachmentList ordering
        // and `attachmentNames = imageNames + nonImageNames`. On restore,
        // `loadSessionMessages` walks parts_json in array order — keeping
        // the persisted order image-first means restoredAttachmentNames
        // and restoredAttachmentUris also come out image-first/non-image-suffix.
        val imageMediaRefPartsJson = mutableListOf<String>()
        val nonImageMediaRefPartsJson = mutableListOf<String>()
        val imageUploadPaths = mutableListOf<String>()
        // T132: also write the resized bytes into the session's iSH-bound
        // attachments dir (filesDir/minis-sessions/<sid>/attachments/uploads/),
        // which is mounted at /var/minis/attachments/ inside iSH. This makes
        // the same image accessible to the agent via shell tools (read_image
        // / cat / file) and matches the iOS uploads-directory convention.
        val uploadsHostDir = java.io.File(
            context.filesDir,
            "minis-sessions/$sessionId/attachments/uploads",
        ).apply { mkdirs() }
        // Metadata captured per attachment for the <user-attached-files> XML.
        data class UploadMeta(val linuxPath: String, val size: Long, val modifiedIso: String)
        val metas = mutableListOf<UploadMeta>()
        val nowMs = System.currentTimeMillis()
        val isoFormatter = java.text.SimpleDateFormat(
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            java.util.Locale.US,
        ).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
        val nowStr = isoFormatter.format(java.util.Date(nowMs))

        for (attachment in attachments) {
            if (attachment.isImage) {
                // T209: read the original image bytes once and reuse them
                // for storage + uploads dir; only the LLM inference payload
                // gets the resized copy. Pre-T209 the resized JPEG was used
                // for all three, so chat history fullscreen view and agent
                // shell tools (read_image / cat) saw a 1024px JPEG instead
                // of the user's original picture. Matches iOS canonical
                // (AIChatViewModel.swift L1595-1617).
                val rawBytes = try {
                    context.contentResolver.openInputStream(attachment.uri)?.use { it.readBytes() }
                } catch (e: Exception) {
                    // nanoMuse: attachment names and file errors are private.
                    if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
                        Log.w(TAG, "image read failed")
                    else Log.w(TAG, "image read failed for ${attachment.fileName}: ${e.message}")
                    null
                } ?: continue
                val ref = try {
                    mediaStore.saveMedia(
                        data = rawBytes,
                        mimeType = attachment.mimeType,
                        sessionId = sessionId,
                        originalFileName = attachment.fileName,
                    )
                } catch (e: Exception) {
                    // nanoMuse: do not emit the filename or an exception stack in parallel.
                    if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
                        Log.e(TAG, "Failed to persist image attachment")
                    else Log.e(TAG, "Failed to persist image attachment ${attachment.fileName}", e)
                    continue
                }
                // Resize only for the LLM payload — token-efficient and a
                // close-enough sketch of the picture for the model. Falls
                // back to raw bytes if the source is already small or the
                // decode/compress step fails.
                val inferenceBytes = resizeImageBytes(rawBytes, attachment.mimeType, maxEdge = 2000)
                    ?: rawBytes

                // Mirror ORIGINAL bytes into the iSH uploads dir under a
                // unique safe name so agent shell tools see the full-res
                // image. Don't fail the send if this write fails —
                // image_url in the request still carries (resized) bytes;
                // the model just won't be able to ask the agent to re-read
                // the same file from shell.
                //
                // Done BEFORE ImagePart construction so the linuxPath is
                // attached to the part — request-level image budgeting
                // uses it to emit a re-fetchable text placeholder when
                // the cumulative payload would exceed the per-request cap.
                val safeName = uniqueUploadFileName(uploadsHostDir, attachment.fileName)
                val dest = java.io.File(uploadsHostDir, safeName)
                val uploadOk = try { dest.writeBytes(rawBytes); true } catch (e: Exception) {
                    // nanoMuse: filenames and file errors can contain private data.
                    if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
                        Log.w(TAG, "attachment upload write failed")
                    else Log.w(TAG, "uploads write failed for ${attachment.fileName}: ${e.message}")
                    false
                }
                val linuxPath = if (uploadOk) "/var/minis/attachments/uploads/$safeName" else null
                if (linuxPath != null) {
                    imageUploadPaths.add(linuxPath)
                    metas.add(UploadMeta(linuxPath = linuxPath, size = rawBytes.size.toLong(), modifiedIso = nowStr))
                }

                imageParts.add(LLMMessage.ImagePart(inferenceBytes, attachment.mimeType, linuxPath = linuxPath))
                val savedFile = java.io.File(mediaStore.mediaBaseDir, ref.relativePath)
                imageUris.add(Uri.fromFile(savedFile))
                imageNames.add(attachment.fileName)
                imageMediaRefPartsJson.add(buildMediaRefPartJson(ref, linuxPath = linuxPath))
                continue
            }

            // T150: non-image attachment — stream-copy to disk (no
            // resize), persist a mediaRef so the chip survives session
            // reload (T151), and put a copy in the iSH uploads dir so
            // the agent can `cat` it via shell tools. iOS parity: the
            // file content is NOT inlined into the LLM payload — it
            // only appears in <user-attached-files> XML metadata, the
            // model fetches content on demand.
            //
            // CRITICAL: we deliberately do NOT `readBytes()` the
            // attachment here. A 400MB APK shared in by the user would
            // OOM on a low-RAM device (heap growth limit ~500MB on
            // Pixel 4a); the file's not even going into the LLM
            // payload, so loading the full byte array is pointless.
            // Stream-copy to the uploads dest first, then hand that
            // file to MediaStore.saveMediaStreamed so a second
            // streaming pass produces the durable mediaRef.
            nonImageNames.add(attachment.fileName)
            val safeName = uniqueUploadFileName(uploadsHostDir, attachment.fileName)
            val dest = java.io.File(uploadsHostDir, safeName)
            val uploadOk = try {
                context.contentResolver.openInputStream(attachment.uri)?.use { input ->
                    dest.outputStream().use { output -> input.copyTo(output) }
                } != null
            } catch (e: Exception) {
                // nanoMuse: filenames and file errors can contain private data.
                if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
                    Log.w(TAG, "non-image upload write failed")
                else Log.w(TAG, "non-image upload write failed for ${attachment.fileName}: ${e.message}")
                runCatching { dest.delete() }
                false
            }
            if (!uploadOk) continue

            val ref = try {
                dest.inputStream().use { input ->
                    mediaStore.saveMediaStreamed(
                        source = input,
                        mimeType = attachment.mimeType,
                        sessionId = sessionId,
                        originalFileName = attachment.fileName,
                    )
                }
            } catch (e: Exception) {
                // nanoMuse: do not emit the filename or an exception stack in parallel.
                if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
                    Log.e(TAG, "Failed to persist non-image attachment")
                else Log.e(TAG, "Failed to persist non-image attachment ${attachment.fileName}", e)
                null
            }
            if (ref != null) {
                nonImageMediaRefPartsJson.add(buildMediaRefPartJson(ref))
                nonImageUris.add(Uri.fromFile(java.io.File(mediaStore.mediaBaseDir, ref.relativePath)))
            }

            val linuxPath = "/var/minis/attachments/uploads/$safeName"
            metas.add(UploadMeta(linuxPath = linuxPath, size = dest.length(), modifiedIso = nowStr))
        }

        // T-imgsize: byte-level budget enforcement. The resizeImageBytes pass
        // above caps *resolution* at 2000px but does nothing for the JPEG byte
        // size when the source is a 12-megapixel photo — Anthropic 413s once
        // cumulative inline image payload crosses ~30MB. ImageBudget walks
        // every image part, re-encodes oversize ones via the quality ladder,
        // and drops the tail when cumulative bytes would exceed 20MB. Result
        // is surfaced to the UI through _imageBudgetEvent so the Snackbar can
        // tell the user we touched their attachments.
        if (imageParts.isNotEmpty()) {
            val budgetResult = ImageBudget.applyMessageBudget(imageParts.map { it.data })
            // budgetResult.keptBytes.size <= imageParts.size; tail-drop the
            // parallel image-only lists symmetrically. Re-encoded bytes always
            // come out as JPEG so flip the mimeType on any part whose bytes
            // changed size (cheap proxy — never a false positive that hurts
            // semantics because the byte stream itself is the JPEG header).
            val newImageParts = budgetResult.keptBytes.mapIndexed { idx, kept ->
                val orig = imageParts[idx]
                if (kept === orig.data) orig
                else LLMMessage.ImagePart(kept, "image/jpeg", linuxPath = orig.linuxPath)
            }
            val newSize = newImageParts.size
            imageParts.clear()
            imageParts.addAll(newImageParts)
            while (imageUris.size > newSize) imageUris.removeAt(imageUris.size - 1)
            while (imageNames.size > newSize) imageNames.removeAt(imageNames.size - 1)
            while (imageMediaRefPartsJson.size > newSize) imageMediaRefPartsJson.removeAt(imageMediaRefPartsJson.size - 1)
            while (imageUploadPaths.size > newSize) imageUploadPaths.removeAt(imageUploadPaths.size - 1)
            if (budgetResult.mutated) {
                AppLogger.info(
                    TAG,
                    "[ImageBudget] compose: in=${budgetResult.keptBytes.size + budgetResult.droppedCount} kept=${budgetResult.keptBytes.size} compressed=${budgetResult.compressedCount} dropped=${budgetResult.droppedCount} totalBytes=${budgetResult.totalBytes}",
                )
                _imageBudgetEvent.tryEmit(budgetResult)
            }
        }

        // Build the <user-attached-files> XML block (iOS parity). One <file>
        // per attachment (image and non-image) that successfully landed in
        // the iSH uploads dir — gives the model a metadata-only inventory
        // it can resolve via shell tools when content is needed.
        val xml = if (metas.isEmpty()) null else buildString {
            append("<user-attached-files>\n")
            for (m in metas) {
                val urlPath = m.linuxPath.removePrefix("/var/minis/")
                append("  <file path=\"")
                append(m.linuxPath)
                append("\" url=\"minis://")
                append(urlPath)
                append("\" size=\"")
                append(m.size)
                append("\" modified=\"")
                append(m.modifiedIso)
                append("\" />\n")
            }
            append("</user-attached-files>")
        }

        // Order matches UserAttachmentList convention: images first, then files.
        return PreparedAttachments(
            imageParts = imageParts,
            imageUris = imageUris,
            attachmentNames = imageNames + nonImageNames,
            mediaRefPartsJson = imageMediaRefPartsJson + nonImageMediaRefPartsJson,
            imageUploadPaths = imageUploadPaths,
            attachedFilesXml = xml,
            nonImageUris = nonImageUris,
        )
    }

    /**
     * Compute a unique-on-disk filename inside [dir] for [original]. Strips
     * path separators, falls back to "image.jpg" if the input is empty, and
     * appends `_N` before the extension when the target already exists.
     */
    private fun uniqueUploadFileName(dir: java.io.File, original: String): String {
        val raw = original.substringAfterLast('/').substringAfterLast('\\').ifBlank { "image.jpg" }
        // Sanitize control / path-hostile chars without going overboard;
        // safe POSIX path chars are kept.
        val sanitized = raw.replace(Regex("[^A-Za-z0-9._-]"), "_")
        if (!java.io.File(dir, sanitized).exists()) return sanitized
        val dot = sanitized.lastIndexOf('.')
        val base = if (dot > 0) sanitized.substring(0, dot) else sanitized
        val ext = if (dot > 0) sanitized.substring(dot) else ""
        var n = 1
        while (true) {
            val candidate = "${base}_$n$ext"
            if (!java.io.File(dir, candidate).exists()) return candidate
            n++
        }
    }

    private fun buildMediaRefPartJson(
        ref: com.openminis.app.data.model.MediaRef,
        linuxPath: String? = null,
    ): String {
        val value = JSONObject()
            .put("id", ref.id)
            .put("relativePath", ref.relativePath)
            .put("mimeType", ref.mimeType)
        if (ref.originalFileName != null) value.put("originalFileName", ref.originalFileName)
        // Carry the iSH-visible uploads path through persistence so that
        // restored history can reconstruct AgentContentPart.ImageData with
        // its original linuxPath. Restored images that miss this field
        // (older rows written before this column existed) get linuxPath=null
        // and fall back to spillover at budget-elide time.
        if (linuxPath != null) value.put("linuxPath", linuxPath)
        return JSONObject().put("type", "mediaRef").put("value", value).toString()
    }

    /**
     * Build the parts_json array for a user message: a `text` part (omitted
     * when the user only sent attachments with no caption) followed by one
     * `mediaRef` part per persisted image. Mirrors the existing single-part
     * shape when there are no attachments.
     */
    /**
     * [T-android-paste-mediaref] What a message's `[Pasted#N]` markers turned
     * into once each was written to disk.
     *
     * @param partsJson the message's parts, in order, with each marker replaced
     *   by a `text/plain` mediaRef part and the surrounding prose kept as
     *   separate text parts.
     * @param modelText the same body with every marker expanded back to its full
     *   text — what the model must see on THIS turn. (Later turns rebuild it
     *   from disk via toLLMMessage.)
     * @param uiNames / [uiUris] the pasted blocks as attachment-style entries so
     *   the sent bubble shows a file card, exactly like a picked document.
     * @param consumedIds buffer entries actually referenced, for the caller to
     *   clear once the send is committed.
     */
    private data class PastedParts(
        val partsJson: List<String>,
        val modelText: String,
        val uiNames: List<String>,
        val uiUris: List<Uri>,
        val consumedIds: Set<Int>,
    )

    /**
     * [T-android-paste-mediaref] Write each `[Pasted#N]` in [text] to its own
     * `text/plain` media file and return the pieces the send path needs.
     *
     * This is the crux of the change. Previously the marker was substituted
     * inline and the whole block was persisted as one `text` part; now the block
     * becomes a mediaRef — the same mechanism images and documents already use —
     * so the stored message and its bubble stay small while the file on disk
     * holds the content.
     *
     * Returns null when [text] contains no live marker, letting every caller
     * keep its existing straight-line path untouched.
     */
    private fun buildPastedParts(text: String, sessionId: String): PastedParts? {
        val (chunks, consumed) = splitPastePlaceholders(text, _pastedTexts.value)
        if (consumed.isEmpty()) return null
        val byId = _pastedTexts.value.associateBy { it.id }

        val parts = mutableListOf<String>()
        val model = StringBuilder()
        val names = mutableListOf<String>()
        val uris = mutableListOf<Uri>()
        for (chunk in chunks) {
            when (chunk) {
                is PasteChunk.Text -> {
                    parts.add("""{"type":"text","value":${escapeJson(chunk.value)}}""")
                    model.append(chunk.value)
                }
                is PasteChunk.Pasted -> {
                    val entry = byId[chunk.id] ?: continue
                    val ref = try {
                        mediaStore.saveMedia(
                            data = entry.text.toByteArray(Charsets.UTF_8),
                            mimeType = PastedMedia.MIME,
                            sessionId = sessionId,
                            originalFileName = PastedMedia.fileNameFor(chunk.id),
                        )
                    } catch (e: Exception) {
                        // Disk full / unwritable: fall back to inlining this one
                        // block as text. The message is then shaped like the old
                        // behaviour — big, but complete. Losing the paste
                        // silently would be far worse than a heavy bubble.
                        AppLogger.warning(
                            TAG,
                            "[Paste] saveMedia failed for #${chunk.id}, inlining: ${e.message}",
                        )
                        parts.add("""{"type":"text","value":${escapeJson(entry.text)}}""")
                        model.append(entry.text)
                        continue
                    }
                    parts.add(buildMediaRefPartJson(ref))
                    model.append(entry.text)
                    names.add(ref.originalFileName ?: PastedMedia.fileNameFor(chunk.id))
                    uris.add(Uri.fromFile(java.io.File(mediaStore.mediaBaseDir, ref.relativePath)))
                }
            }
        }
        AppLogger.info(
            TAG,
            "[Paste] ${consumed.size} placeholder(s) -> mediaRef: " +
                "${text.length} chars in bubble, ${model.length} chars to model",
        )
        return PastedParts(parts, model.toString(), names, uris, consumed)
    }

    private fun buildUserPartsJson(
        text: String,
        mediaRefPartsJson: List<String>,
        // [T-android-retry-attachment-loss] The <user-attached-files> XML
        // inventory (non-image file paths/sizes the model uses to `cat` the
        // file). iOS persists this same XML as a trailing text part so it
        // round-trips through retry / rerun / session-reload unchanged — the
        // model keeps seeing the /var/minis/attachments/uploads/... paths.
        // Android previously only added it to the in-memory agentHistory and
        // never persisted it, so a retry silently dropped the file inventory.
        // Persist it here as a text part (iOS parity); toLLMMessage restores
        // it via the plain "text" case with zero special-casing.
        attachedFilesXml: String? = null,
        /**
         * [T-android-paste-mediaref] Pre-split body parts from
         * [buildPastedParts], used INSTEAD of the single `text` part when the
         * message contained `[Pasted#N]` markers. Already an interleaved
         * text/mediaRef sequence, so it is spliced in at the position the plain
         * text part would have occupied — order is what keeps the pasted block
         * where the user put it, between the words around it.
         */
        bodyPartsJson: List<String>? = null,
    ): String {
        val parts = mutableListOf<String>()
        if (bodyPartsJson != null) {
            parts.addAll(bodyPartsJson)
        } else if (text.isNotEmpty() || mediaRefPartsJson.isEmpty()) {
            parts.add("""{"type":"text","value":${escapeJson(text)}}""")
        }
        parts.addAll(mediaRefPartsJson)
        attachedFilesXml?.let { parts.add("""{"type":"text","value":${escapeJson(it)}}""") }
        return parts.joinToString(prefix = "[", postfix = "]", separator = ",")
    }

    /** LLM-based title + category generation, mirrors iOS generateSessionTitleIfNeeded(). */
    private var titleGenerationAttempts = 0
    private var titleGenerationInFlight = false
    private val TITLE_MAX_ATTEMPTS = 3

    // [T-android-auto-grouping-injection] Bounds on the group list folded into
    // the title-generation prompt. 30 groups × ~140 chars keeps the segment
    // well under a KB even in the worst case; the description cap matches
    // FolderEntity.DESC_MAX_CHARS, which is enforced at creation time but not
    // on rows written by older builds or by the AI-Suggest path.
    private val GROUP_CONTEXT_MAX = 30
    private val GROUP_NAME_MAX = 40
    private val GROUP_DESC_MAX = 100

    private fun generateSessionTitleIfNeeded() {
        // [T-android-titlegen-diag-logging] Unified "TitleGen" trail across
        // every path of this function — XIN 40454 reported sessions silently
        // staying "New Chat" and the failure paths were under-logged.
        // Logging only; no logic change.
        // nanoMuse: a title can be the person's first message, so omit it and
        // the session id from these diagnostics in the parallel package.
        val tamaV2Test = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"
        AppLogger.info(
            "TitleGen",
            ai.tama.net.ChatLogPrivacy.message(tamaV2Test, "title generation entered") {
                "enter session=${realSessionId.ifEmpty { sessionId }} attempts=$titleGenerationAttempts/$TITLE_MAX_ATTEMPTS " +
                    "inFlight=$titleGenerationInFlight currentTitle='${_sessionTitle.value.take(200)}'"
            },
        )
        if (titleGenerationInFlight || titleGenerationAttempts >= TITLE_MAX_ATTEMPTS) {
            AppLogger.info(
                "TitleGen",
                "skip guard=${if (titleGenerationInFlight) "inFlight" else "max-attempts ($titleGenerationAttempts/$TITLE_MAX_ATTEMPTS)"}",
            )
            return
        }
        // Skip if title already set (not "New Chat")
        if (_sessionTitle.value != "New Chat" && _sessionTitle.value.isNotEmpty()) {
            // nanoMuse: an existing title can contain private conversation text.
            AppLogger.info("TitleGen", ai.tama.net.ChatLogPrivacy.message(tamaV2Test, "title already set") {
                "skip guard=title-already-set title='${_sessionTitle.value.take(200)}'"
            })
            return
        }
        // nanoMuse: automatic titles are an extra model request, even when chat is manual.
        // Use the existing local first-message fallback until the separate cost risk is accepted.
        if (!ai.tama.router.AutomaticCostGuard.permits(context) || !ai.tama.pricing.ModelCostGuard.permits()) {
            titleGenerationInFlight = true
            viewModelScope.launch(Dispatchers.IO) {
                try { applyFallbackTitleFromFirstMessage("automatic cost not verified") }
                finally { titleGenerationInFlight = false }
            }
            return
        }
        // Prefer a dedicated sub-model (cheap, non-OAuth) — mirrors iOS resolveSubEntry.
        // Falls back to the primary provider if no sub-group is configured.
        // [T-title-gen-fallback-first-message-android] If no provider can be
        // resolved at all, the session would silently stay "New Chat". Log the
        // reason and fall back to the first user message as the title.
        val subProvider = resolveTitleProvider()
        if (subProvider == null) {
            AppLogger.info("TitleGen", "resolveTitleProvider=null — falling back to currentProvider")
        }
        val provider = subProvider ?: currentProvider
        if (provider == null) {
            AppLogger.warning("TitleGen", "no provider available (sub + current both null) — fallback-to-first-message path")
            viewModelScope.launch(Dispatchers.IO) {
                applyFallbackTitleFromFirstMessage("no provider available")
            }
            return
        }

        titleGenerationInFlight = true
        titleGenerationAttempts++

        // [T-titlegen-context-first-last-pair] Build the summary from the first
        // user + first assistant message, and — when the session has more than
        // one user turn — also the last user + last assistant message, each
        // truncated to 200 chars. This lets the title adapt when the topic
        // shifts later in a long session, instead of only seeing the opener.
        val msgs = _messages.value
        val userMessages = msgs.filter { it.role == "user" }
        val firstUser = userMessages.firstOrNull()
        if (firstUser == null) {
            AppLogger.warning("TitleGen", "skip guard=no-user-message (nothing to summarize)")
            titleGenerationInFlight = false
            return
        }
        val userText = firstUser.content.take(200)
        // First/last assistant *text* message — skip tool-only capsules whose
        // content is blank so the summary carries real assistant prose.
        val assistantTextMessages = msgs.filter { it.role == "assistant" && it.content.isNotBlank() }
        val firstAssistantText = assistantTextMessages.firstOrNull()?.content?.take(200) ?: ""
        // Only append the last pair when there is more than one user turn (i.e.
        // the first and last user messages differ) — avoids duplicating the
        // opener when the session is a single exchange.
        val hasMultipleUserTurns = userMessages.size > 1
        val lastUserText = if (hasMultipleUserTurns) userMessages.lastOrNull()?.content?.take(200) ?: "" else ""
        val lastAssistantText = if (hasMultipleUserTurns) assistantTextMessages.lastOrNull()?.content?.take(200) ?: "" else ""

        viewModelScope.launch(Dispatchers.IO) {
            try {
                // Mirror iOS callSubModelForTitle prompt shape: short cacheable system
                // prompt + user-message payload. Using the exact iOS strings keeps the
                // Anthropic prompt cache warm across title-gen calls.
                // [T-android-auto-grouping] Fold the group question into THIS
                // call — no second round-trip. With the toggle off, or with no
                // groups to offer, the prompt is byte-identical to the
                // title-only form (so the Anthropic prompt cache stays warm).
                // Port of iOS callSubModelForTitle's folderSegment.
                val autoGroupOn = com.openminis.app.ui.settings
                    .autoGroupingEnabled(context)
                val groupContext: List<String> = if (!autoGroupOn) emptyList() else {
                    // [T-android-auto-grouping-injection] Bound the group list.
                    // Group names are free-form user input with no length or
                    // content limit (only the description is capped, and only
                    // at creation time), and they are interpolated into an
                    // instruction — a name containing `" ].` can close the
                    // bracket and inject directives. Unbounded COUNT is the
                    // other half: 200 groups would add multiple KB to EVERY
                    // title generation. Newest-first (listFolders is ORDER BY
                    // updated_at DESC), so the cut drops the stalest groups.
                    //
                    // Dedup on the RENDERED name, not the raw one: sanitizing
                    // and truncating to GROUP_NAME_MAX can map two distinct
                    // folders onto the same string ("…Machine Learning Reading"
                    // and "…Machine Learning Writing" share a 40-char prefix).
                    // Offering that string twice would make the model's answer
                    // unresolvable, so drop every name that is ambiguous after
                    // rendering rather than filing the chat into a coin-flip
                    // winner. Same reason the apply side refuses ambiguous
                    // matches.
                    val rendered = chatRepository.listFolders()
                        .map { f -> f to promptSafe(f.name, GROUP_NAME_MAX) }
                        .filter { (_, n) -> n.isNotEmpty() }
                    val ambiguous = rendered
                        .groupingBy { (_, n) -> n.lowercase() }
                        .eachCount()
                        .filterValues { it > 1 }
                        .keys
                    rendered
                        .filterNot { (_, n) -> n.lowercase() in ambiguous }
                        .take(GROUP_CONTEXT_MAX)
                        .map { (f, n) ->
                            // "name — one-sentence description" when the group
                            // has one; the description exists precisely to
                            // sharpen this membership judgment.
                            val d = f.description?.takeIf { it.isNotBlank() }
                                ?.let { promptSafe(it, GROUP_DESC_MAX) }
                                ?.takeIf { it.isNotEmpty() }
                            if (d != null) "\"$n\" — $d" else "\"$n\""
                        }
                }
                val prompt = buildString {
                    append("Based on the following conversation, generate a short title (max 6 words) that captures the topic. ")
                    append("Also pick a task category from: code, writing, research, analysis, creative, chat, math, translation, health, finance, travel, education, design, productivity, support, other.\n\n")
                    if (groupContext.isNotEmpty()) {
                        // The null path is spelled out and given its own
                        // example: a closed option list pushes sub-models
                        // toward always picking something, and a wrongly-filed
                        // session costs far more than a wrong category (which
                        // only drives a row icon).
                        append("The user organizes chats into groups. Existing groups: [")
                        append(groupContext.joinToString("; "))
                        append("]. If this conversation clearly belongs to one of these groups, ")
                        append("set \"folder\" to that exact group name. ")
                        append("If it does not clearly match any group, or you are unsure, set \"folder\" to null. ")
                        append("Never invent a new group name.\n\n")
                    }
                    append("You MUST respond with valid JSON only. Example:\n")
                    if (groupContext.isEmpty()) {
                        append("{\"title\": \"Debug Login Page Issue\", \"category\": \"code\"}\n\n")
                    } else {
                        append("{\"title\": \"Debug Login Page Issue\", \"category\": \"code\", \"folder\": null}\n\n")
                    }
                    append("Conversation:\n")
                    append("User: $userText\n")
                    if (firstAssistantText.isNotEmpty()) append("Assistant: $firstAssistantText\n")
                    if (lastUserText.isNotEmpty()) append("User: $lastUserText\n")
                    if (lastAssistantText.isNotEmpty()) append("Assistant: $lastAssistantText\n")
                    append(titleLanguageDirective())
                }
                // [T-android-titlegen-systemprompt-unify] Shared with the manual
                // Regenerate path (SessionListViewModel.regenerateTitle) via the
                // single TITLE_GEN_SYSTEM_PROMPT constant so the two never drift.
                // Passed bare: for OAuth Anthropic instances,
                // AnthropicProvider.resolveSystemPrompt force-prepends the Claude
                // Code prefix block at the provider layer (and strips a
                // caller-supplied one), so no caller-side prepend is needed — the
                // previous manual prefix branch here was redundant.
                val effectiveSystemPrompt = TITLE_GEN_SYSTEM_PROMPT

                // nanoMuse: a custom model id can itself be private data.
                AppLogger.info(
                    "TitleGen",
                    ai.tama.net.ChatLogPrivacy.message(tamaV2Test, "title request dispatched") {
                        "dispatch attempt=$titleGenerationAttempts provider=${provider.javaClass.simpleName} model=${provider.model.id}"
                    },
                )
                // [T-android-titlegen-reasoning] Match iOS callSubModelForTitle:
                // explicitly disable thinking (thinkingLevel = OFF). The provider
                // layer's injectThinkingParams honors OFF — e.g. DeepSeek V4 gets
                // an explicit {"thinking":{"type":"disabled"}}, o-series/gpt-5
                // omit reasoning_effort, Anthropic sends no thinking block — so a
                // reasoning sub-model doesn't burn the whole budget on hidden
                // thinking and return empty text. As a belt-and-suspenders for
                // models where OFF is still a no-op (e.g. Qwen3, which thinks by
                // default), keep the T334 budget bump so it can finish thinking
                // and still emit the JSON. Unified with regenerateTitle's ladder.
                val titleMaxTokens = if (provider.model.supportsReasoning == true) 2048 else 100
                // nanoMuse: settings may change while title context or OAuth is prepared.
                if (!ai.tama.router.AutomaticCostGuard.permits(context) || !ai.tama.pricing.ModelCostGuard.permits()) {
                    applyFallbackTitleFromFirstMessage("automatic cost not verified")
                    return@launch
                }
                val response = provider.sendMessage(
                    messages = listOf(LLMMessage(role = LLMMessage.Role.USER, content = prompt)),
                    systemPrompt = effectiveSystemPrompt,
                    maxTokens = titleMaxTokens,
                    // Mirror iOS AIChatViewModel.swift:11244 — pass null so
                    // gpt-5.x family doesn't reject the request (only
                    // temperature=1 allowed there). buildRequestBody omits
                    // the field when null.
                    temperature = null,
                    thinkingLevel = ThinkingLevel.OFF,
                )

                // nanoMuse: model output may repeat conversation or credentials.
                AppLogger.info(
                    "TitleGen",
                    ai.tama.net.ChatLogPrivacy.message(tamaV2Test, "title response received") {
                        "response stopReason=${response.stopReason} textLen=${response.text.length} " +
                            "raw='${response.text.take(200).replace("\n", "\\n")}'"
                    },
                )
                val (title, category, folderName) = parseTitleResponse(response.text)
                if (title.isNotEmpty()) {
                    val sid = realSessionId.ifEmpty { sessionId }
                    chatRepository.updateSessionTitleAndCategory(sid, title, category)
                    withContext(Dispatchers.Main) {
                        _sessionTitle.value = title
                        _sessionCategory.value = category
                    }
                    // nanoMuse: generated titles and categories may echo private input.
                    AppLogger.info("TitleGen", ai.tama.net.ChatLogPrivacy.message(tamaV2Test, "title set") {
                        "outcome=set title='$title' category='$category'"
                    })
                    // [T-android-auto-grouping] Group assignment is best-effort
                    // and strictly SUBORDINATE to the title: a name that
                    // resolves to nothing is silently dropped (never create a
                    // group from a model's answer), and setFolderIfUnfiled
                    // means a hand-filed session is never overridden by the
                    // model's guess. Mirrors iOS.
                    if (!folderName.isNullOrEmpty()) {
                        // findFolderByName rather than a local equals: it trims
                        // BOTH sides (models routinely echo "Work " with a
                        // trailing space, which an exact equals silently
                        // rejects — the feature then looks intermittently
                        // broken), and because listFolders is ORDER BY
                        // updated_at DESC its first hit is the most recently
                        // updated duplicate. That matters when two devices
                        // created a same-named group offline: an arbitrary pick
                        // files the chat into the group the user isn't looking
                        // at. Same resolver the AI-Suggest flow uses.
                        val match = chatRepository.findFolderByName(folderName)
                            // The prompt shows SANITIZED names, so a group whose
                            // real name contains stripped characters comes back
                            // in its sanitized form and won't match directly.
                            // Fall back to comparing sanitized-to-sanitized —
                            // but REFUSE an ambiguous hit rather than taking the
                            // first. Two folders can render to the same string
                            // (truncation at GROUP_NAME_MAX, or names differing
                            // only in stripped characters); filing into an
                            // arbitrary one is a silent wrong-group move the
                            // user gets no signal about. Leaving it ungrouped is
                            // the recoverable outcome.
                            ?: chatRepository.listFolders().filter {
                                promptSafe(it.name, GROUP_NAME_MAX)
                                    .equals(folderName.trim(), ignoreCase = true)
                            }.singleOrNull()
                        if (match != null) {
                            val applied = chatRepository.setFolderIfUnfiled(match.id, sid)
                            // nanoMuse: folder names and ids are user data.
                            AppLogger.info(
                                "TitleGen",
                                ai.tama.net.ChatLogPrivacy.message(tamaV2Test, "automatic grouping checked") {
                                    "auto-group '$folderName' -> ${match.id.take(8)} applied=$applied"
                                },
                            )
                        } else {
                            AppLogger.info(
                                "TitleGen",
                                ai.tama.net.ChatLogPrivacy.message(tamaV2Test, "no matching group") {
                                    "auto-group: model offered '$folderName' but no group matches — leaving ungrouped"
                                },
                            )
                        }
                    }
                } else {
                    // [T-title-gen-fallback-first-message-android] The request
                    // succeeded but yielded no usable title — empty body or a
                    // response parseTitleResponse couldn't extract a title from
                    // (e.g. reasoning model that spent its whole budget thinking,
                    // or non-JSON output). Previously this was silent and left
                    // the session as "New Chat". Log the real cause and, on the
                    // final attempt, fall back to the first user message.
                    // nanoMuse: stop reasons may contain provider-controlled text.
                    AppLogger.warning(
                        "TitleGen",
                        ai.tama.net.ChatLogPrivacy.message(tamaV2Test, "no usable title response") {
                            "outcome=no-title attempt=$titleGenerationAttempts/$TITLE_MAX_ATTEMPTS " +
                                "(empty / unparseable response) stopReason=${response.stopReason} " +
                                "textLen=${response.text.length}"
                        },
                    )
                    if (titleGenerationAttempts >= TITLE_MAX_ATTEMPTS) {
                        AppLogger.warning("TitleGen", "outcome=gave-up ($titleGenerationAttempts/$TITLE_MAX_ATTEMPTS) — applying first-message fallback title")
                        applyFallbackTitleFromFirstMessage("empty/unparseable title response")
                    }
                }
            } catch (e: Exception) {
                // nanoMuse: a last-moment cost refusal uses the local title, without retry.
                if (ai.tama.pricing.ModelCostGuard.causedByBlock(e)) {
                    applyFallbackTitleFromFirstMessage("model cost not verified")
                    return@launch
                }
                // [T-title-gen-fallback-first-message-android] Request error /
                // timeout / provider failure. Log the concrete cause (was
                // already logged, kept) and fall back to the first user message
                // on the final attempt.
                // nanoMuse: provider exceptions can echo input, endpoints or credentials.
                AppLogger.warning(
                    "TitleGen",
                    ai.tama.net.ChatLogPrivacy.message(tamaV2Test, "title request failed") {
                        "outcome=exception attempt=$titleGenerationAttempts/$TITLE_MAX_ATTEMPTS " +
                            "${e.javaClass.simpleName}: ${e.message?.take(200)}"
                    },
                )
                if (titleGenerationAttempts >= TITLE_MAX_ATTEMPTS) {
                    AppLogger.warning("TitleGen", "outcome=gave-up ($titleGenerationAttempts/$TITLE_MAX_ATTEMPTS) — applying first-message fallback title")
                    val reason = ai.tama.net.ChatLogPrivacy.message(tamaV2Test, "request failed") {
                        "request failed: ${e.message?.take(200)}"
                    }
                    applyFallbackTitleFromFirstMessage(reason)
                }
            } finally {
                titleGenerationInFlight = false
                // [GH#210] Cancellation used to be the one exit that produced
                // NOTHING — no title, no fallback, and no terminal log line, so
                // a dispatched attempt simply vanished. That silence is how
                // this bug stayed invisible: the logs showed 6 dispatches and
                // 5 outcomes with no failure in between.
                //
                // Now a cancelled attempt still lands the first-user-message
                // fallback, so leaving the chat mid-request can no longer strand
                // a session on "New Chat".
                //
                // NonCancellable is load-bearing: we are already in a cancelled
                // scope, so without it the very first suspension point inside
                // applyFallbackTitleFromFirstMessage (the DB write) would throw
                // CancellationException again and write nothing — a fallback
                // that silently never runs is worse than none, because the log
                // line would claim it did.
                if (!isActive) {
                    // nanoMuse: do not record the session id in the parallel app.
                    AppLogger.warning(
                        "TitleGen",
                        ai.tama.net.ChatLogPrivacy.message(tamaV2Test, "title generation cancelled") {
                            "outcome=cancelled attempt=$titleGenerationAttempts/$TITLE_MAX_ATTEMPTS " +
                                "session=${(realSessionId.ifEmpty { sessionId }).take(8)} " +
                                "reason=scope-cancelled — applying first-message fallback"
                        },
                    )
                    withContext(NonCancellable) {
                        applyFallbackTitleFromFirstMessage("scope cancelled")
                    }
                }
            }
        }
    }

    /**
     * [T-title-gen-fallback-first-message-android] Set the session title to a
     * cleaned-up truncation of the first user message when LLM title generation
     * fails (request error / timeout / empty / parse failure / model
     * unavailable). Strips the trailing `<user-attached-files>` XML block,
     * collapses whitespace/newlines to single spaces, and clamps to ~30 chars
     * with an ellipsis — matching the title norm (single-line, short). No-op
     * (logged) when there's no usable first-message text.
     *
     * [GH#210] Re-reads the session from the DB first and bails if it already
     * carries a real title, mirroring iOS `applyFallbackTitle` (76e4c07bc).
     * This is not defensive noise: the title request runs 22–51s against a real
     * provider, and every caller of this function is a FAILURE exit reached at
     * the end of that window. The user has had all that time to rename the
     * session by hand, and a manual rename must always win over a machine
     * fallback derived from the opening message.
     */
    private suspend fun applyFallbackTitleFromFirstMessage(reason: String) {
        // nanoMuse: fallback reasons can include provider text and session ids.
        val tamaV2Test = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"
        val sidForCheck = realSessionId.ifEmpty { sessionId }
        val existing = chatRepository.getSession(sidForCheck)?.title?.trim()
        if (!existing.isNullOrEmpty() && existing != "New Chat") {
            AppLogger.info(
                "TitleGen",
                ai.tama.net.ChatLogPrivacy.message(tamaV2Test, "title fallback skipped") {
                    "outcome=fallback-skipped session=${sidForCheck.take(8)} reason=already-titled"
                },
            )
            return
        }
        val raw = _messages.value.firstOrNull { it.role == "user" }?.content
        var text = raw ?: ""
        // Drop the <user-attached-files> XML the composer appends so the title
        // reflects what the user actually typed, not the attachment manifest.
        val startIdx = text.indexOf("<user-attached-files>")
        if (startIdx >= 0) {
            val endTag = "</user-attached-files>"
            val endIdx = text.indexOf(endTag, startIdx)
            text = if (endIdx >= 0) {
                text.substring(0, startIdx) + text.substring(endIdx + endTag.length)
            } else {
                text.substring(0, startIdx)
            }
        }
        // Collapse all whitespace (incl. newlines) to single spaces, trim.
        val cleaned = text.replace(Regex("\\s+"), " ").trim()
        if (cleaned.isEmpty()) {
            // nanoMuse: keep the fallback reason and session out of parallel logs.
            AppLogger.warning(
                "TitleGen",
                ai.tama.net.ChatLogPrivacy.message(tamaV2Test, "title fallback unavailable") {
                    "outcome=fallback-unavailable session=${sidForCheck.take(8)} " +
                        "reason=first-user-message-empty-after-cleanup ($reason)"
                },
            )
            return
        }
        val fallbackTitle = if (cleaned.length > 30) cleaned.take(30).trimEnd() + "…" else cleaned
        chatRepository.updateSessionTitle(sidForCheck, fallbackTitle)
        withContext(Dispatchers.Main) {
            _sessionTitle.value = fallbackTitle
        }
        // nanoMuse: the reason can contain provider text, even when the title is omitted.
        AppLogger.info(
            "TitleGen",
            ai.tama.net.ChatLogPrivacy.message(tamaV2Test, "title fallback set") {
                "outcome=fallback session=${sidForCheck.take(8)} titleLen=${fallbackTitle.length} reason=$reason"
            },
        )
    }

    /**
     * Resolve the provider used for title generation. Mirrors iOS resolveSubEntry:
     * prefer an explicitly configured sub-model (cheap, non-OAuth) so title
     * generation doesn't hit the expensive primary model or fail under the
     * OAuth-Anthropic Claude-Code-only gate. Falls back to null if no sub is
     * configured — caller uses the primary provider then.
     */
    private fun resolveTitleProvider(): LLMProvider? {
        // [T-disabled-provider-via-group-android] Resolve the dedicated
        // title-generation sub-model (first enabled member of defaultSubGroupId).
        // [T-android-regenerate-title-submodel] Shares
        // ProviderRepository.resolveTitleSubEntry with the manual Regenerate
        // path so both prefer the same sub-model. Silently degrades (caller
        // falls back to the primary provider) when no sub-group is configured or
        // every member sits behind a disabled provider.
        val entry = providerRepository.resolveTitleSubEntry() ?: return null
        val instance = providerRepository.instance(entry.providerInstanceId) ?: return null
        // [T-android-keyless-provider-selection] usableApiKey — a keyless
        // self-hosted sub-model is usable; loadApiKey returned null and made
        // title generation silently fall back. See QuickTestSheet.
        var apiKey = providerRepository.usableApiKey(instance) ?: return null

        // [T-android-titlegen-oauth-refresh] Refresh the OAuth token before
        // building the provider — matches the manual Regenerate path
        // (SessionListViewModel.regenerateTitle) and iOS. Without this, an
        // OAuth sub-model (e.g. OAuth Anthropic Claude Code) with an expired
        // cached token would 401 during auto-title-gen and silently drop to the
        // first-message fallback title. A refresh failure is non-fatal: log it
        // and proceed with the stale token so the request's own 401 flows into
        // the existing error/fallback handling. runBlocking is safe here — this
        // is only reached from the suspend agent loop on a background thread.
        if (instance.credentialType == com.openminis.app.data.model.ProviderCredential.oauth) {
            try {
                if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test") {
                    val refreshed = kotlinx.coroutines.runBlocking { nmGuardedOAuthRefresh(instance) }
                    val live = providerRepository.config.value
                    val liveEntry = live.modelEntries.find { it.id == entry.id }
                    val liveInstance = live.instances.find { it.id == instance.id }
                    if (liveEntry != entry || liveInstance == null ||
                        AutoModelStore.routeFingerprint(liveInstance) != AutoModelStore.routeFingerprint(instance) ||
                        !providerRepository.nmOAuthKeyStillCurrent(refreshed.snapshot)) return null
                    apiKey = refreshed.freshKey ?: refreshed.oldKey ?: return null
                } else {
                    val manager = com.openminis.app.auth.OAuthManager.forInstance(context, instance)
                    val freshToken = kotlinx.coroutines.runBlocking { manager?.validAccessToken() }
                    if (freshToken != null && freshToken != apiKey) {
                        providerRepository.saveApiKey(instance.id, freshToken, oauthRefresh = true)
                        apiKey = freshToken
                    }
                }
            } catch (e: Exception) {
                nmLogPrivateFailure("TitleGen OAuth refresh failed", e)
                if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test") return null
            }
        }
        return nmCreateProvider(instance, apiKey, entry.model)
    }

    /** Parse LLM response for title/category JSON. Multiple fallback strategies. */
    private fun parseTitleResponse(text: String): TitleGenResult {
        val cleaned = text.trim()
            .removePrefix("```json").removePrefix("```")
            .removeSuffix("```").trim()
        // Try JSON parse
        try {
            val json = JSONObject(cleaned)
            val title = json.optString("title", "").trim()
            val category = json.optString("category", "").trim().ifEmpty { null }
            // [T-android-auto-grouping] `folder` is absent whenever
            // auto-grouping is off, and JSON null when the model declined to
            // file the chat — optString maps both to "" → null here.
            val folder = json.optString("folder", "").trim()
                .takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
            if (title.isNotEmpty()) return TitleGenResult(title, category, folder)
        } catch (_: Exception) {}
        // Regex fallback: extract "title" value
        val titleMatch = Regex("\"title\"\\s*:\\s*\"([^\"]+)\"").find(cleaned)
        val catMatch = Regex("\"category\"\\s*:\\s*\"([^\"]+)\"").find(cleaned)
        val folderMatch = Regex("\"folder\"\\s*:\\s*\"([^\"]+)\"").find(cleaned)
        if (titleMatch != null) {
            return TitleGenResult(
                titleMatch.groupValues[1].trim(),
                catMatch?.groupValues?.getOrNull(1)?.trim(),
                folderMatch?.groupValues?.getOrNull(1)?.trim()
                    ?.takeIf { !it.equals("null", ignoreCase = true) },
            )
        }
        // Plain text fallback: use first line
        val firstLine = cleaned.lines().firstOrNull()?.trim() ?: ""
        return TitleGenResult(firstLine.take(50), null, null)
    }

    /** Parsed title-generation payload. [folder] is non-null only when
     *  auto-grouping asked for it AND the model named an existing group. */
    private data class TitleGenResult(
        val title: String,
        val category: String?,
        val folder: String?,
    )

    /**
     * [T-android-overlay-reply-status-34599] Pull the most recent
     * assistant text out of `_messages` and hand it to
     * [SessionActivityTracker.publishLastReply]. The tracker truncates
     * to a fixed-width excerpt and pairs it with [sessionId] so the
     * floating overlay can render a "tap to open this chat" capsule
     * after the stream completes. No-op when no assistant message has
     * content yet (e.g. fail during the very first turn).
     */
    private fun publishOverlayReplyExcerpt(sessionId: String, routine: TestRoutinePrompt? = null) {
        val snapshot = if (routine == null) _messages.value else nmRoutineReplyRows(routine) // nanoMuse
        val text = snapshot.asReversed().firstOrNull { msg ->
            msg.role == "assistant" && msg.content.isNotBlank()
        }?.content
        SessionActivityTracker.publishLastReply(sessionId, text)
    }

    // nanoMuse: neither an empty thinking bubble nor an old reply should become the current excerpt.
    private fun nmRoutineReplyRows(routine: TestRoutinePrompt): List<ChatMessage> {
        val messages = _messages.value
        val user = messages.indexOfLast { it.role == "user" && !it.isQueued }
        if (user < 0) return emptyList()
        val queued = routine.queuedTurn
        val boundary = if (queued == null) {
            if (messages[user].id != routine.receipt.userId) return emptyList()
            user
        } else {
            // The queued user bubble may predate the alarm's last assistant bubble in the UI.
            val prior = queued.previousAssistantId?.let { id ->
                messages.indexOfLast { it.id == id }.takeIf { it >= 0 } ?: return emptyList()
            } ?: -1
            maxOf(user, prior)
        }
        return messages.subList(boundary + 1, messages.size)
    }

    // nanoMuse: read only this job's still-current tracker run; -1 cannot pay any generation.
    private fun nmPetGenerationForJob(job: Job?): Long {
        val binding = job?.let { nmTrackedLocalRuns.current(it) } ?: return -1L
        return SessionActivityTracker.petGenerationForRun(binding.sessionId, binding.turnId)
    }

    // nanoMuse: bind the run to its actual coroutine, including a Stop racing slot acquisition.
    private fun beginTrackedReply(id: String, job: Job): String {
        val binding = nmTrackedLocalRuns.begin(job, { job.isActive }) {
            val turnId = SessionActivityTracker.setActive(id, onStop = {
                if (streamJob === job) cancelStream()
                else stopObsoleteTrackedReply(job)
            })
            io.github.nanomuse.pet.PetRunBinding(id, turnId)
        } ?: throw CancellationException("Stopped before tracker start")
        // A parent scope can cancel independently of cancelStream while registration is running.
        if (!job.isActive) {
            stopObsoleteTrackedReply(job)
            throw CancellationException("Stopped during tracker start")
        }
        return binding.turnId
    }

    // nanoMuse: a callback captured by an older job must never cancel the newer streamJob.
    private fun stopObsoleteTrackedReply(job: Job) {
        val binding = nmTrackedLocalRuns.stop(job) { job.cancel() }
        finishStoppedReply(binding, publishReply = false)
    }

    private fun finishStoppedReply(
        binding: io.github.nanomuse.pet.PetRunBinding?, publishReply: Boolean, routine: TestRoutinePrompt? = null,
    ) {
        if (binding == null) return
        val (id, turnId) = binding
        SessionActivityTracker.markReplyIncomplete(id, turnId)
        if (SessionActivityTracker.isCurrentRun(id, turnId)) {
            if (publishReply) publishOverlayReplyExcerpt(id, routine)
            SessionActivityTracker.clearToolRunning(com.openminis.app.service.ToolOutcome.Cancelled)
        }
        SessionActivityTracker.setInactive(id, turnId)
    }

    // nanoMuse: every stream path shares completion classification before publishing its badge.
    private suspend fun finishTrackedReply(id: String, turnId: String, routine: TestRoutinePrompt? = null) {
        val job = kotlin.coroutines.coroutineContext[Job] ?: return
        val binding = nmTrackedLocalRuns.finish(job) ?: return
        if (binding.sessionId != id || binding.turnId != turnId) return
        if (!SessionActivityTracker.isCurrentRun(id, turnId)) return
        if (job.isCancelled) SessionActivityTracker.markReplyIncomplete(id, turnId)
        if (!SessionActivityTracker.isCurrentRun(id, turnId)) return
        publishOverlayReplyExcerpt(id, routine)
        SessionActivityTracker.setInactive(id, turnId)
    }


    fun cancelStream() {
        // nanoMuse: Stop belongs to the remote call; no local shell was started.
        if (nmRemoteBridge.cancel()) return
        // nanoMuse: request local Stop before publishing idle, but only for the alarm's own job.
        val routine = nmRoutinePrompt?.takeIf { it.owns(streamJob) }
        val stoppingRoutine = routine != null && routine.queuedTurn == null
        if (routine == null || stoppingRoutine) nmHeadlessReceipt?.requestStop()
        AppLogger.info(TAG_STREAM, "cancelStream invoked _isStreaming=false (sid=$activeSessionId)")
        // nanoMuse: neither settling the alarm nor saving a queued row refreshes the last relay ref.
        if (_isStreaming.value && (routine == null || routine.canReportQueuedFeedback()))
            io.github.nanomuse.ui.feedback.TurnFeedback.stopped(activeSessionId)
        val hasStoppedReply = routine == null || nmRoutineReplyRows(routine).any { it.role == "assistant" }
        // nanoMuse: block registrations while retiring BOTH the old chat job and
        // its managed shell peer. An offload worker can arrive after the first scan.
        val stoppedJob = streamJob
        val stoppedImageShortcut = stoppedJob != null && stoppedJob === nmImageShortcutJob
        val stoppedImageCall = stoppedJob != null && stoppedJob === nmActiveImageShortcutCall
        val stoppedImagePlaceholder = if (stoppedImageShortcut) nmImageShortcutPlaceholderId else null
        val parallelStop = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"
        val stoppedSessions = if (isDraft && realSessionId.isNotEmpty() && activeSessionId != sessionId)
            listOf(activeSessionId, sessionId) else listOf(activeSessionId)
        var stoppedVideoMayHaveSubmitted = false
        var stoppedImageMayHaveSubmitted = false
        var stoppedModelUseMayHaveSubmitted = false
        var stoppedBinding: io.github.nanomuse.pet.PetRunBinding? = null
        if (parallelStop) {
            val pausedVideos = mutableListOf<String>()
            val pausedImages = mutableListOf<String>()
            val pausedModelUse = mutableListOf<String>()
            try {
                for (sid in stoppedSessions) {
                    pausedVideos.add(sid)
                    val warning = ai.tama.media.VideoAttemptTracker.pauseSession(sid)
                    stoppedVideoMayHaveSubmitted = warning || stoppedVideoMayHaveSubmitted
                }
                for (sid in stoppedSessions) {
                    pausedImages.add(sid)
                    val warning = ai.tama.media.ImageAttemptTracker.pauseSession(sid)
                    stoppedImageMayHaveSubmitted = warning || stoppedImageMayHaveSubmitted
                }
                for (sid in stoppedSessions) {
                    pausedModelUse.add(sid)
                    val warning = ai.tama.net.ModelUseAttemptTracker.pauseSession(sid)
                    stoppedModelUseMayHaveSubmitted = warning || stoppedModelUseMayHaveSubmitted
                }
                stoppedBinding = stoppedJob?.let { job -> nmTrackedLocalRuns.stop(job) { job.cancel() } }
                // Revokes the PRoot peer before the temporary registration pauses end.
                for (sid in stoppedSessions) ExecutionCoordinator.stopCurrentCommand(sid)
            } finally {
                pausedModelUse.forEach { ai.tama.net.ModelUseAttemptTracker.resumeSession(it) }
                pausedImages.forEach { ai.tama.media.ImageAttemptTracker.resumeSession(it) }
                pausedVideos.forEach { ai.tama.media.VideoAttemptTracker.resumeSession(it) }
            }
        } else {
            stoppedBinding = stoppedJob?.let { job -> nmTrackedLocalRuns.stop(job) { job.cancel() } }
        }
        _isStreaming.value = false
        // T-streaming-side-channel: flush any in-flight delta back into the
        // canonical message so the rest of cancelStream's cleanup (publish
        // overlay excerpt, persist, retry-eligible state) sees the real
        // content rather than a stale pre-stream snapshot.
        flushAllStreamingDeltas()
        // T171: drop activity tracker immediately, don't wait for the
        // streamJob's finally block. When OkHttp is wedged in a blocking
        // execute() call.cancel() may unwind eventually but the finally
        // doesn't run until then — meanwhile RPC chat.session.status would
        // still report isRunning=true and the user thinks the stop button
        // did nothing.
        // [T-android-overlay-reply-status-34599] User-initiated cancel:
        // surface any reply we already streamed + tag outcome as
        // Cancelled so the overlay's glyph reflects the actual end
        // state (⊘) instead of carrying over the prior tool's outcome.
        // nanoMuse: never tear down another job's tracker run, even after draft promotion.
        finishStoppedReply(stoppedBinding, publishReply = hasStoppedReply && !stoppedImageShortcut && !stoppedImageCall, routine = routine) // nanoMuse
        if (stoppedImageShortcut) {
            // There may not yet be a placeholder. Generic model cleanup would
            // otherwise mistake the previous reply for this interrupted turn.
            if (stoppedImagePlaceholder != null) {
                _messages.value = _messages.value.filterNot { it.id == stoppedImagePlaceholder }
            }
            _canResume.value = false
        } else {
            // Stop whichever shell the agent loop is actually dispatching against.
            // Before `ensureSession()` that is the draft id; after, the real id.
            if (!parallelStop) {
                ExecutionCoordinator.stopCurrentCommand(activeSessionId)
                if (isDraft && realSessionId.isNotEmpty() && activeSessionId != sessionId) {
                    ExecutionCoordinator.stopCurrentCommand(sessionId)
                }
            }
            if (hasStoppedReply) handleUserCancelledCleanup()
        }
        if (stoppedImageShortcut || stoppedImageCall || stoppedImageMayHaveSubmitted) {
            // The remote service may already have received the request, even when Stop wins locally.
            appendSystemInfo(context.getString(R.string.nm_image_request_failed), "info")
        }
        if (stoppedVideoMayHaveSubmitted) {
            // nanoMuse: Stop cannot retract a task already handed to the service.
            appendSystemInfo(context.getString(R.string.nm_video_request_failed), "info")
        }
        if (stoppedModelUseMayHaveSubmitted) {
            // nanoMuse: the marker is conservative and does not prove a charge.
            appendSystemInfo(context.getString(R.string.nm_model_use_stop_warning), "info")
        }

        // T189: iOS parity (AIChatViewModel.swift L2592-2610). If the user
        // enqueued prompts during the cancelled stream, auto-resume the drain
        // instead of leaving them stuck as dashed bubbles waiting for a manual
        // long-press retry.
        val pending = _promptQueue.value
        if (pending.isNotEmpty()) {
            AppLogger.info(TAG_STREAM, "cancel — ${pending.size} queued prompt(s) remain, restarting drain")
            if (stoppedImageShortcut) ai.tama.chat.ChatSetupLaunch.launch( // nanoMuse: deletion may withdraw this delayed drain too.
                viewModelScope, activeSessionId, enabled = parallelStop,
                onOwner = {}, onNeverStarted = {},
            ) {
                kotlinx.coroutines.delay(200)
                nmContinueShortcutQueue()
            } else resumeQueueAfterCancel()
        }
    }

    /**
     * T189: spawn a fresh agent loop to drain whatever the user queued during
     * the cancelled stream. 200ms delay matches iOS resumeQueueAfterCancel
     * (Task.sleep(200_000_000)) — gives the cancelled streamJob's finally block
     * room to release the concurrency slot + write back state. Race-guards on
     * entry: empty queue (user withdrew) or already streaming (user manually
     * retried) → noop return.
     *
     * Provider / systemPrompt / fallback resolution mirrors [sendMessage]
     * verbatim (incl. OAuth token refresh + Claude Code prefix), so a queued
     * prompt drain after cancel uses the same plumbing as a fresh send.
     */
    private fun resumeQueueAfterCancel() {
        // nanoMuse: deletion can withdraw the delayed drain before it reaches a slot.
        val parallelQueue = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"
        ai.tama.chat.ChatSetupLaunch.launch(
            viewModelScope, activeSessionId, enabled = parallelQueue,
            onOwner = {}, onNeverStarted = {},
        ) {
            var claimedSetup = false
            var streamLaunched = false
            try {
            if (parallelQueue) coroutineContext.ensureActive()
            kotlinx.coroutines.delay(200)
            if (_promptQueue.value.isEmpty()) return@launch
            if (_isStreaming.value) return@launch
            // [T-android-compact-queued-drain] Defer while a compact is in
            // flight — draining would mutate agentHistory mid-marker-write.
            // Safe to just return: every SUCCESSFUL compact re-kicks this
            // function from its own tail, so a deferred drain is never lost
            // (and a failed compact leaves the queue pending by design).
            if (_isCompacting.value) {
                AppLogger.info(TAG, "resumeQueueAfterCancel: compact in flight — deferring to its completion kick")
                return@launch
            }

            val head = _promptQueue.value.firstOrNull()
            if (head?.referenceEdit != null) {
                nmSendNextQueued() // nanoMuse: a new queued person edit does not need a chat client.
                return@launch
            }
            val initialProvider = currentProvider
            if (initialProvider == null) {
                if (parallelQueue && _promptQueue.value.any { it.referenceEdit != null }) {
                    // nanoMuse: an earlier chat item must wait, not discard or be overtaken by the edit.
                    _error.value = context.getString(R.string.nm_chat_no_model)
                    return@launch
                }
                AppLogger.warning(TAG, "resumeQueueAfterCancel: no provider, dropping queue")
                _promptQueue.value = emptyList()
                _messages.value = _messages.value.filterNot { it.isQueued }
                return@launch
            }
            var provider: LLMProvider = initialProvider

            // nanoMuse: own the asynchronous refresh too, before a new tap can start another drain.
            if (parallelQueue) {
                coroutineContext.ensureActive()
                streamJob = coroutineContext[Job]
                _isStreaming.value = true
                claimedSetup = true
            }
            // Refresh OAuth token if needed (mirrors sendMessage L2477-2501).
            if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test") {
                if (!AutoModelStore.enabled(context))
                    provider = nmRefreshSelectedOAuth(provider) ?: run { nmOAuthChangedMessage(); return@launch }
            } else if ((provider as? com.openminis.app.provider.anthropic.AnthropicProvider)?.isOAuth == true) {
                try {
                    val activeEntryId = _activeEntryId.value
                    val entry = activeEntryId?.let { id -> providerRepository.config.value.modelEntries.find { it.id == id } }
                    val instance = entry?.let { e -> providerRepository.config.value.instances.find { it.id == e.providerInstanceId } }
                    if (instance != null) {
                        val manager = com.openminis.app.auth.OAuthManager.forInstance(context, instance)
                        val freshToken = manager?.validAccessToken()
                        if (freshToken != null) {
                            val storedKey = providerRepository.loadApiKey(instance.id)
                            if (freshToken != storedKey) {
                                providerRepository.saveApiKey(instance.id, freshToken, oauthRefresh = true)
                                provider = nmCreateProvider(instance, freshToken, currentModel ?: provider.model)
                                currentProvider = provider
                            }
                        }
                    }
                } catch (e: Exception) {
                    nmLogPrivateFailure("OAuth token refresh failed (resumeQueueAfterCancel)", e)
                }
            }

            // T145: claim the streaming flag synchronously before launching
            // the streamJob so a concurrent send/retry tap is rejected by the
            // entry guard. Mirrors sendMessage discipline.
            AppLogger.info(TAG_STREAM, "resumeQueueAfterCancel _isStreaming=true (sync, sid=$activeSessionId)")
            _isStreaming.value = true
            _canResume.value = false
            _error.value = null

            nmLaunchStream(this) { // nanoMuse: keep the drain under the registered setup.
                AppLogger.info(TAG_STREAM, "resumeQueueAfterCancel streamJob ENTER sid=$activeSessionId")
                try {
                    val trackedSessionId = activeSessionId
                    val trackedSlot = SessionConcurrencyManager.acquireSlot(trackedSessionId)
                    val trackedTurnId = try { // nanoMuse: return this lease if tracker startup fails.
                        AppLogger.debug(TAG_STREAM, "resumeQueueAfterCancel streamJob slot acquired")
                        beginTrackedReply(trackedSessionId, requireNotNull(coroutineContext[Job]))
                    } catch (e: Throwable) {
                        SessionConcurrencyManager.releaseSlot(trackedSlot)
                        throw e
                    }
                    try {

                        val activeFallbackStrategy = run {
                            val groupId = _selectedGroupId.value
                            groupId?.let { providerRepository.config.value.modelGroups.find { g -> g.id == it }?.fallbackStrategy }
                                ?: com.openminis.app.data.model.FallbackStrategy.default
                        }
                        AppLogger.info(TAG_STREAM, "resumeQueueAfterCancel drainQueuedPrompts CALL")
                        drainQueuedPrompts(
                            provider = provider,
                            fallbackStrategy = activeFallbackStrategy,
                            onTerminalFailure = { SessionActivityTracker.markStreamError(trackedSessionId, trackedTurnId) },
                        )
                        AppLogger.info(TAG_STREAM, "resumeQueueAfterCancel drainQueuedPrompts RETURN")
                    } catch (e: CancellationException) {
                        SessionActivityTracker.markReplyIncomplete(trackedSessionId, trackedTurnId) // nanoMuse
                        AppLogger.info(TAG_STREAM, "resumeQueueAfterCancel drain CANCELLED")
                    } catch (e: Exception) {
                        logTurnFailure("resumeQueueAfterCancel drain EXCEPTION ${e.javaClass.simpleName}: ${e.message}",
                            "Queued drain error (resumeQueueAfterCancel)", e)
                        setInlineError(e) // nanoMuse: preserve the failing call's diagnostic
                        // An error suppresses unread and remains distinct from a user cancellation.
                        SessionActivityTracker.markStreamError(trackedSessionId, trackedTurnId)
                    } finally {
                        AppLogger.info(TAG_STREAM, "resumeQueueAfterCancel streamJob FINALLY enter")
                        // [T-android-overlay-reply-status-34599] Surface
                        // the assistant's most recent reply text to the
                        // overlay BEFORE setInactive so the post-completion
                        // overlay state (no-running, has-outcome) carries a
                        // non-null excerpt. Reading _messages here is safe:
                        // we're in the finally block of the agent loop and
                        // the stream has already flushed its last delta.
                        try {
                            finishTrackedReply(trackedSessionId, trackedTurnId)
                        } finally {
                            SessionConcurrencyManager.releaseSlot(trackedSlot)
                        }
                        AppLogger.info(TAG_STREAM, "resumeQueueAfterCancel streamJob FINALLY exit")
                    }
                } catch (e: CancellationException) {
                    AppLogger.info(TAG_STREAM, "resumeQueueAfterCancel streamJob CANCELLED waiting for slot")
                }
                // [T-android-stale-streamjob-clears-isstreaming] guard.
                nmFinishNormalStream(coroutineContext[Job]) // nanoMuse: Test retires on Main after the slot is released.
                AppLogger.info(TAG_STREAM, "resumeQueueAfterCancel streamJob EXIT")
            }
            streamLaunched = true // nanoMuse: a launch failure still resets this setup.
            } finally {
                if (claimedSetup && !streamLaunched && nmMayFinishSetup(coroutineContext[Job])) {
                    _isStreaming.value = false // nanoMuse: failed refresh cannot strand the indicator.
                }
            }
        }
    }

    /**
     * After the user stops a streaming turn, reconcile UI + agentHistory so
     * the conversation is valid on the next API call and resumable via
     * [resume]. Mirrors iOS AIChatViewModel.handleUserCancelledCleanup
     * (Case 1: tool cancel, Case 2: text cancel).
     *
     *  - Case 1: any in-flight tool block is flipped to [ToolBlockStatus.CANCELLED]
     *    and a synthetic tool_result with [CANCELLED_MARKER] is persisted so
     *    tool_use/tool_result stays paired.
     *  - Case 2: if there was partial assistant text streamed (and no tool
     *    cancel), commit the partial text + a truncation `<system-reminder>`
     *    to agentHistory so the model knows the prior turn was cut short.
     *
     * Always sets [_canResume] = true when there is something to resume from.
     */
    private fun handleUserCancelledCleanup() {
        val msgs = _messages.value.toMutableList()
        val lastIdx = io.github.nanomuse.chat.InterruptedReply.lastRealAssistantIndex(msgs) // nanoMuse: never the on-screen-only intro (#340)
        if (!nmCanCleanStoppedAssistant(msgs, lastIdx)) return // nanoMuse: never re-save a sealed or earlier reply.
        var last = msgs[lastIdx]

        // T73: clear "nanoMuse is thinking…" the moment the user taps Stop.
        // isAwaitingModelResponse is set true at runAgentLoop entry (≈ line
        // 2785) so the typing indicator shows during the initial request
        // gap before the first stream chunk. The cancel paths below didn't
        // reset it, so after Stop the indicator stayed live forever even
        // though the streamJob was already torn down. Reset before either
        // case runs so both tool-cancel and text-cancel paths benefit.
        if (last.isAwaitingModelResponse) {
            last = last.copy(isAwaitingModelResponse = false)
            msgs[lastIdx] = last
            _messages.value = msgs
        }

        // Case 1: cancel during tool execution. Flip in-flight tool blocks to
        // CANCELLED and persist matching tool_result rows.
        val cancelledIds = mutableListOf<Pair<String, String>>() // (toolUseId, toolName)
        val updatedBlocks = last.toolBlocks.map { b ->
            val s = b.toolStatus
            if (s == ToolBlockStatus.STREAMING || s == ToolBlockStatus.PENDING || s == ToolBlockStatus.RUNNING) {
                if (b.kind == "tool_use") cancelledIds.add(b.id to b.toolName)
                b.copy(toolStatus = ToolBlockStatus.CANCELLED)
            } else b
        }
        val hadInflightTools = cancelledIds.isNotEmpty()
        if (hadInflightTools) {
            msgs[lastIdx] = last.copy(toolBlocks = updatedBlocks)
            _messages.value = msgs
            val parts = cancelledIds.map { (id, name) ->
                AgentContentPart.ToolResult(
                    id = id,
                    name = name,
                    content = CANCELLED_MARKER,
                    isError = true,
                )
            }
            viewModelScope.launch(Dispatchers.IO) {
                persistToolResultMessage(parts)
            }
            // [T-android-group-pause-badge-restamp] A LIVE interruption just
            // happened: this is a real entry into the paused state, so the
            // badge's 24h freshness stamp must be refreshed. Cancel any
            // unconsumed re-detection mark left by a prior load so it cannot
            // suppress the re-stamp here.
            markLiveInterruption()
            _canResume.value = true
            return
        }

        // Case 2: cancel during text streaming. If partial assistant text
        // exists and agentHistory does not already end with the assistant
        // turn we're on, commit the partial text + truncation marker so the
        // model sees an interrupted prior turn on the next call.
        val partialText = buildString {
            if (last.content.isNotEmpty()) append(last.content)
            for (b in last.toolBlocks) {
                if (b.kind == "text" && b.content.isNotEmpty()) {
                    if (isNotEmpty()) append('\n')
                    append(b.content)
                }
            }
        }
        val historyEndsWithAssistant =
            agentHistory.lastOrNull()?.role == LLMMessage.Role.ASSISTANT

        // Case 0 (T-ios-stop-clear-thinking-and-partial — Android port):
        // Stop fired while still in the pre-first-chunk thinking gap (no
        // partial text, no tool_use emitted, no committed history for this
        // turn). The placeholder ChatMessage runAgentLoop pushed at L5248 is
        // not in the DB and would otherwise render as an empty "nanoMuse" header
        // bubble with no body. Drop it so the UI snaps back to idle the
        // instant the user taps Stop. Mirrors the iOS #566/#569 boundary:
        // a candidate WITH real text or any emitted tool_use is kept (handled
        // by Case 1 / Case 2 below); a thinking-only placeholder is not.
        val hasAnyToolUse = last.toolBlocks.any { it.kind == "tool_use" }
        if (partialText.isEmpty() && !hasAnyToolUse && !historyEndsWithAssistant) {
            msgs.removeAt(lastIdx)
            _messages.value = msgs
            return
        }

        if (partialText.isNotEmpty() && !historyEndsWithAssistant) {
            val parts = listOf<AgentContentPart>(
                AgentContentPart.Text(partialText),
                AgentContentPart.Text(
                    "<system-reminder>The user stopped this response. Content may be incomplete.</system-reminder>"
                ),
            )
            agentHistory.add(
                LLMMessage(
                    role = LLMMessage.Role.ASSISTANT,
                    content = partialText,
                    contentParts = parts,
                )
            )
            viewModelScope.launch(Dispatchers.IO) {
                val partsJson = buildAssistantPartsJson(parts)
                // nanoMuse: a session id the database does not know yet (Stop inside the session insert) must not take the process down (#340)
                runCatching { chatRepository.appendMessage(activeSessionId, "assistant", partsJson) }
                    .onFailure { AppLogger.warning(TAG_STREAM, "cancel: interrupted reply not persisted: ${it.message}") }
            }
            // [T-android-group-pause-badge-restamp] A LIVE interruption just
            // happened: this is a real entry into the paused state, so the
            // badge's 24h freshness stamp must be refreshed. Cancel any
            // unconsumed re-detection mark left by a prior load so it cannot
            // suppress the re-stamp here.
            markLiveInterruption()
            _canResume.value = true
        } else if (historyEndsWithAssistant) {
            // Already committed (tool cancel path above handled or prior turn
            // wrote an assistant row). Still allow resume.
            // [T-android-group-pause-badge-restamp] A LIVE interruption just
            // happened: this is a real entry into the paused state, so the
            // badge's 24h freshness stamp must be refreshed. Cancel any
            // unconsumed re-detection mark left by a prior load so it cannot
            // suppress the re-stamp here.
            markLiveInterruption()
            _canResume.value = true
        }
    }

    /**
     * Build a JSON parts array matching the ChatRepository schema so a
     * committed interrupted-assistant turn round-trips across app restarts.
     * Only emits text parts — tool_use / tool_result paths are handled by
     * the existing persistence code in the agent loop.
     */
    private fun buildAssistantPartsJson(parts: List<AgentContentPart>): String {
        val sb = StringBuilder("[")
        var first = true
        for (p in parts) {
            if (p !is AgentContentPart.Text) continue
            if (!first) sb.append(',') else first = false
            sb.append("""{"type":"text","value":""")
            sb.append(escapeJson(p.text))
            sb.append('}')
        }
        sb.append(']')
        return sb.toString()
    }

    /**
     * Resume an interrupted agent loop. Injects a `<system-reminder>` into
     * agentHistory so the model picks up where it left off, then re-enters
     * the agent loop in a fresh [streamJob]. Mirrors iOS
     * AIChatViewModel.resume().
     *
     * Safe to call only when [canResume] is true and [isStreaming] is false.
     * Clears [_canResume] on entry so repeated taps don't stack.
     */
    fun resume() {
        if (_isStreaming.value || !_canResume.value || nmLastUserReferenceEdit()) return // nanoMuse: no replay via the text-model lane.
        val provider = currentProvider ?: run {
            _error.value = context.getString(R.string.nm_chat_no_model) // nanoMuse: where to fix it, in the person's language
            return
        }
        _canResume.value = false
        _nmContinueAsk.value = null // nanoMuse
        _error.value = null
        // [T-error-persist-android] Clear the interrupted turn's saved banner
        // before resuming, so a successful continuation doesn't resurrect it
        // on reload when Room rows are merged.
        val parallelResume = com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test"
        if (!parallelResume) clearPersistedLastAssistantError() // nanoMuse: parallel write is owned by the setup below.
        AppLogger.info(TAG, "▶️ resume: continuing partial assistant message (no new header emitted)")
        // [T-android-tool-autoscroll] Start-of-turn snap. The thinking
        // placeholder is the only visible delta until the model's first
        // token, and the auto-follow tuple won't advance until content
        // streams — ChatScreen would otherwise leave the placeholder
        // behind the input bar.
        _forceScrollToBottom.tryEmit(Unit)

        // If history ends with assistant (Case 2: text-cancel committed a
        // partial assistant turn), append a continue reminder as a user
        // message. If it ends with user tool_result (Case 1), it's already
        // a valid starting point for the next API call — no reminder needed.
        val historyEndsWithAssistant =
            agentHistory.lastOrNull()?.role == LLMMessage.Role.ASSISTANT
        val resumeReminder = if (historyEndsWithAssistant) {
            val reminder =
                "<system-reminder>The user stopped the previous response but now wants to continue. Pick up exactly where you left off.</system-reminder>"
            if (!parallelResume) { // nanoMuse: preserve the normal package's timing.
                val parts = listOf<AgentContentPart>(AgentContentPart.Text(reminder))
                agentHistory.add(
                    LLMMessage(
                        role = LLMMessage.Role.USER,
                        content = reminder,
                        contentParts = parts,
                    )
                )
                viewModelScope.launch(Dispatchers.IO) {
                    val partsJson = """[{"type":"text","value":${escapeJson(reminder)}}]"""
                    chatRepository.appendMessage(activeSessionId, "user", partsJson)
                }
            }
            reminder
        } else null

        // nanoMuse: reserve resume before its dispatcher can run, like send and retry.
        val resumeSessionId = activeSessionId
        val resumeMessages = _messages.value
        // nanoMuse: no saved assistant for this turn means no row to clear.
        val resumeErrorRows = resumeMessages.getOrNull(nmErrorAssistantIndex(resumeMessages))?.sourceDbIds.orEmpty()
        if (parallelResume) _isStreaming.value = true
        ai.tama.chat.ChatSetupLaunch.launch(
            viewModelScope, resumeSessionId, enabled = parallelResume,
            onOwner = { streamJob = it }, onNeverStarted = ::nmIdleWhenOwnerEnds,
        ) {
            var streamLaunched = false
            try {
            if (parallelResume) { // nanoMuse: both writes belong to this setup; an in-flight DB write may still commit.
                coroutineContext.ensureActive()
                withContext(Dispatchers.IO) {
                    nmClearPersistedLastAssistantError(resumeSessionId, resumeErrorRows)
                    if (resumeReminder != null) {
                        coroutineContext.ensureActive()
                        val partsJson = """[{"type":"text","value":${escapeJson(resumeReminder)}}]"""
                        chatRepository.appendMessage(resumeSessionId, "user", partsJson)
                    }
                }
                coroutineContext.ensureActive()
                if (resumeReminder != null) { // nanoMuse: publish the reminder only after its write returns.
                    agentHistory.add(
                        LLMMessage(
                            role = LLMMessage.Role.USER,
                            content = resumeReminder,
                            contentParts = listOf(AgentContentPart.Text(resumeReminder)),
                        )
                    )
                }
            }
            // nanoMuse: rebuild the provider-specific prefix for each actual request.
            val nmPromptInput = nmCapturePromptInput()

            AppLogger.info(TAG_STREAM, "resume _isStreaming=true (sid=$activeSessionId)")
            _isStreaming.value = true
            nmLaunchStream(this) { // nanoMuse: keep the child under the registered resume.
                AppLogger.info(TAG_STREAM, "resume streamJob ENTER sid=$activeSessionId")
                try {
                    val trackedSessionId = activeSessionId
                    val trackedSlot = SessionConcurrencyManager.acquireSlot(trackedSessionId)
                    val trackedTurnId = try { // nanoMuse: return this lease if tracker startup fails.
                        AppLogger.debug(TAG_STREAM, "resume streamJob slot acquired")
                        beginTrackedReply(trackedSessionId, requireNotNull(coroutineContext[Job]))
                    } catch (e: Throwable) {
                        SessionConcurrencyManager.releaseSlot(trackedSlot)
                        throw e
                    }
                    try {
                        val activeFallbackStrategy = run {
                            val groupId = _selectedGroupId.value
                            groupId?.let {
                                providerRepository.config.value.modelGroups.find { g -> g.id == it }?.fallbackStrategy
                            } ?: com.openminis.app.data.model.FallbackStrategy.default
                        }
                        val fallbackProviders = buildFallbackProviders(provider)
                        AppLogger.info(TAG_STREAM, "resume runAgentLoop CALL")
                        val handledLocally = runAgentLoop(
                            provider = provider,
                            promptInput = nmPromptInput,
                            fallbackProviders = fallbackProviders,
                            fallbackStrategy = activeFallbackStrategy,
                            onTerminalFailure = { SessionActivityTracker.markStreamError(trackedSessionId, trackedTurnId) },
                        )
                        AppLogger.info(TAG_STREAM, "resume runAgentLoop RETURN normal")
                        if (!handledLocally) nmAfterTurn() // model turns only
                        drainQueuedPrompts(provider, activeFallbackStrategy) {
                            SessionActivityTracker.markStreamError(trackedSessionId, trackedTurnId)
                        }
                        AppLogger.info(TAG_STREAM, "resume drainQueuedPrompts RETURN")
                    } catch (e: CancellationException) {
                        SessionActivityTracker.markReplyIncomplete(trackedSessionId, trackedTurnId) // nanoMuse
                        AppLogger.info(TAG_STREAM, "resume runAgentLoop CANCELLED")
                        Log.d(TAG, "Agent loop cancelled (resume)")
                    } catch (e: Exception) {
                        logTurnFailure("resume runAgentLoop EXCEPTION ${e.javaClass.simpleName}: ${e.message}",
                            "Agent loop error (resume)", e)
                        setInlineError(e) // nanoMuse: preserve the failing call's diagnostic
                        // An error suppresses unread and remains distinct from a user cancellation.
                        SessionActivityTracker.markStreamError(trackedSessionId, trackedTurnId)
                    } finally {
                        AppLogger.info(TAG_STREAM, "resume streamJob FINALLY enter")
                        // [T-android-overlay-reply-status-34599] Surface
                        // the assistant's most recent reply text to the
                        // overlay BEFORE setInactive so the post-completion
                        // overlay state (no-running, has-outcome) carries a
                        // non-null excerpt. Reading _messages here is safe:
                        // we're in the finally block of the agent loop and
                        // the stream has already flushed its last delta.
                        try {
                            finishTrackedReply(trackedSessionId, trackedTurnId)
                        } finally {
                            SessionConcurrencyManager.releaseSlot(trackedSlot)
                        }
                        AppLogger.info(TAG_STREAM, "resume streamJob FINALLY exit")
                    }
                } catch (e: CancellationException) {
                    AppLogger.info(TAG_STREAM, "resume streamJob CANCELLED waiting for slot")
                    Log.d(TAG, "Cancelled while waiting for concurrency slot (resume)")
                }
                // [T-android-stale-streamjob-clears-isstreaming] guard.
                nmFinishNormalStream(coroutineContext[Job]) // nanoMuse: Test retires on Main after the slot is released.
                AppLogger.info(TAG_STREAM, "resume streamJob EXIT")
            }
            streamLaunched = true // nanoMuse: a launch failure still resets this setup.
            } finally {
                if (parallelResume && !streamLaunched && nmMayFinishSetup(coroutineContext[Job])) {
                    _isStreaming.value = false // nanoMuse: a failed setup must not strand the indicator.
                }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        // Tear down whichever shell was actually serving this VM. Terminate
        // both ids when the rename happened, since a draft shell may still
        // linger if the agent ran a tool before `ensureSession()`.
        OffloadPermissionManager.clearSessionGrants(activeSessionId)
        ExecutionCoordinator.sessionDidTerminate(activeSessionId)
        if (activeSessionId != sessionId) {
            OffloadPermissionManager.clearSessionGrants(sessionId)
            ExecutionCoordinator.sessionDidTerminate(sessionId)
        }
    }

    /**
     * T-android-new-chat-empty-residue: when the user leaves the chat screen,
     * drop sessions that were materialised in the DB (e.g. via a thinking /
     * memory toggle in `ensureSession()`) but never received a real message.
     * Without this hook, tapping "New chat" → toggling a session-scoped
     * setting → exiting leaves an empty row at the top of the session list.
     *
     * Called from ChatScreen's onDispose. Gates:
     *   - realSessionId must be non-empty (a row was actually inserted)
     *   - not currently streaming (background agent work would be lost)
     *   - persisted message count == 0 (authoritative DB check — `_messages`
     *     also contains ephemeral system-info bubbles that aren't persisted,
     *     so a state-only check would over-count).
     *
     * Safe to call multiple times; the row-existence + count gates make it
     * idempotent. After deletion we release the cached VM so a stale entry
     * doesn't linger in `ChatViewModelStore`.
     */
    fun cleanupIfEmptyOnExit() {
        val sid = realSessionId
        if (sid.isEmpty()) return
        // nanoMuse: explicitly protected empty conversations are intentional saved rows.
        if (io.github.nanomuse.guard.SessionAccess.isProtected(sid)) return
        if (_isStreaming.value) return
        if (_attachments.value.isNotEmpty()) return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val count = chatRepository.messageCount(sid)
                if (count > 0) return@launch
                // nanoMuse: protection may have been enabled while the message count was loading.
                if (io.github.nanomuse.guard.SessionAccess.isProtected(sid)) return@launch
                AppLogger.info(
                    TAG,
                    "cleanupIfEmptyOnExit: deleting empty session $sid (no persisted messages)",
                )
                chatRepository.deleteSession(sid)
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    ChatViewModelStore.release(sid)
                }
            } catch (t: Throwable) {
                AppLogger.warning(TAG, "cleanupIfEmptyOnExit failed for $sid: ${t.message}")
            }
        }
    }

    fun clearError() {
        _error.value = null
    }

    private fun escapeJson(text: String): String {
        val sb = StringBuilder("\"")
        for (c in text) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (c.code < 0x20) sb.append("\\u%04x".format(c.code))
                    else sb.append(c)
                }
            }
        }
        sb.append("\"")
        return sb.toString()
    }

    /**
     * Convert a flat list of MessageEntity into ChatMessages, merging toolResult
     * data from user-role messages back into their corresponding AssistantBlocks.
     * This mirrors iOS's toChatMessage() which reads both toolUse and toolResult parts.
     */
    /**
     * Matches a `<system-reminder>...</system-reminder>` block, including any
     * surrounding whitespace / newlines, so a part that is *only* a reminder
     * collapses to empty text instead of leaving a blank gap. DOTALL so `.`
     * spans newlines (reminders run multi-line in the cancel/resume paths).
     *
     * Only applied at the UI-render transform — agentHistory + DB rows keep
     * the raw text so the LLM continues to see the reminder on subsequent
     * turns (matches iOS, where system-reminder text is appended to
     * agentHistory/AgentMessage parts but never to the chat-list ChatMessage).
     */
    private val systemReminderRegex =
        Regex("\\s*<system-reminder>.*?</system-reminder>\\s*", RegexOption.DOT_MATCHES_ALL)

    private fun stripSystemReminders(text: String): String =
        if (!text.contains("<system-reminder>")) text
        else systemReminderRegex.replace(text, "")

    /**
     * [T-android-retry-attachment-loss] Remove the `<user-attached-files>` XML
     * inventory from a persisted text part for DISPLAY only. The XML is now
     * persisted (iOS parity) so the model keeps the file paths across retry /
     * reload, but it must never render in the user bubble — the file chips are
     * rebuilt from the mediaRef parts instead. Mirrors the index-based strip
     * already used by editMessage / the title-fallback path.
     */
    private fun stripAttachedFilesXml(text: String): String {
        val startIdx = text.indexOf("<user-attached-files>")
        if (startIdx < 0) return text
        val endTag = "</user-attached-files>"
        val endIdx = text.indexOf(endTag, startIdx)
        return if (endIdx >= 0) {
            text.substring(0, startIdx) + text.substring(endIdx + endTag.length)
        } else {
            text.substring(0, startIdx)
        }
    }

    private fun List<MessageEntity>.toChatMessages(): List<ChatMessage> {
        // First pass: extract all toolResult data keyed by toolUseId
        val toolResultMap = mutableMapOf<String, ToolResultData>()
        for (entity in this) {
            if (entity.role != "user") continue
            try {
                val array = org.json.JSONArray(entity.partsJson)
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    if (obj.optString("type") == "toolResult") {
                        val value = obj.getJSONObject("value")
                        val toolUseId = value.optString("toolUseId", "")
                        if (toolUseId.isNotEmpty()) {
                            toolResultMap[toolUseId] = ToolResultData(
                                output = value.optString("output", ""),
                                success = value.optBoolean("success", true),
                            )
                        }
                    }
                }
            } catch (_: Exception) { /* skip malformed */ }
        }

        // Second pass: convert messages, merging tool results into blocks
        // Filter out user messages that only contain toolResult parts (no visible text)
        return mapNotNull { entity ->
            var text = ""
            var localReferenceEdit = false // nanoMuse: local edit or older standalone edit excluded from chat replay.
            var savedLocalImage: String? = null
            var persistedImageCount = 0
            val blocks = mutableListOf<AssistantBlock>()
            // T128: media attachments persisted under user messages as `mediaRef`
            // parts. Restored to file:// URIs (stable across app restarts) and
            // their original filenames so UserAttachmentList renders the same
            // tiles after a session reload.
            val restoredImageUris = mutableListOf<Uri>()
            // [T-android-paste-mediaref] Names are collected PER COLUMN and
            // concatenated image-first at the end, instead of appended to one
            // list in part order.
            //
            // UserAttachmentList splits with `allFileNames.drop(imageUris.size)`,
            // so the names list must be images-then-files regardless of the
            // order the parts appear in. That used to be automatic: attachment
            // mediaRefs were always written images-first. A pasted block breaks
            // it — it lives in the BODY, so it can precede an image part, and a
            // single in-order list would then start with a file name and shift
            // every image caption onto the wrong tile.
            val restoredImageNames = mutableListOf<String>()
            val restoredFileNames = mutableListOf<String>()
            // T150: file:// URIs of restored non-image attachments, in the
            // same order as the non-image suffix of the joined name list.
            // Powers the user-bubble file chip → FilePreviewScreen tap after
            // a session reload.
            val restoredAttachmentUris = mutableListOf<Uri>()

            if (entity.role == "assistant" && !entity.reasoningContent.isNullOrEmpty()) {
                blocks.add(AssistantBlock(
                    id = "thinking_restored_${entity.id}",
                    kind = "thinking",
                    content = entity.reasoningContent,
                    toolTitle = "Thinking",
                    toolStatus = ToolBlockStatus.SUCCESS,
                ))
            }

            try {
                val array = org.json.JSONArray(entity.partsJson)
                localReferenceEdit = entity.role == "user" && com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test" &&
                    ReferenceEditAttachment.blocksChatReplay(array)
                var textBlockCounter = 0
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    when (obj.optString("type")) {
                        "text" -> {
                            val raw = obj.optString("value", "")
                            if (entity.role == "assistant" && obj.has(ConversationImages.SAVED_OUTPUT_FIELD)) {
                                savedLocalImage = obj.optString(ConversationImages.SAVED_OUTPUT_FIELD)
                            }
                            // Strip <system-reminder>...</system-reminder> blocks
                            // here only — agentHistory in memory and the DB row
                            // both keep the raw text, so the LLM still sees the
                            // reminder on subsequent turns. UI just hides it.
                            // If a part was *only* a reminder, the cleaned
                            // string is empty and we skip it so we don't render
                            // a phantom blank text block.
                            // [T-android-retry-attachment-loss] Also strip the
                            // now-persisted <user-attached-files> XML so it
                            // doesn't render in the user bubble (file chips come
                            // from mediaRef parts). The DB row + agentHistory
                            // keep the raw XML so the model still sees paths.
                            val t = stripAttachedFilesXml(stripSystemReminders(raw)).let {
                                if (it != raw) it.trim() else it
                            }
                            if (t.isEmpty()) continue
                            text += t
                            // For assistant messages, also push the text as a block so
                            // the renderer can preserve the original text↔tool ordering.
                            // For user messages we keep using the `text` field only.
                            if (entity.role == "assistant") {
                                blocks.add(AssistantBlock(
                                    id = "text_restored_${entity.id}_${textBlockCounter++}",
                                    kind = "text",
                                    content = t,
                                ))
                            }
                        }
                        "toolUse" -> {
                            val value = obj.getJSONObject("value")
                            val toolId = value.optString("toolUseId", "")
                            if (toolId.startsWith("thinking_")) continue
                            val toolInput = value.optString("input", "")
                            // Merge tool result output (iOS: block.content = tr.output)
                            val result = toolResultMap[toolId]
                            val pageURL = value.optString("pageURL", "").ifEmpty { null }
                            val imgPath = value.optString("imageFilePath", "").ifEmpty { null }
                            blocks.add(AssistantBlock(
                                id = toolId,
                                kind = "tool_use",
                                toolName = value.optString("name", ""),
                                toolTitle = value.optString("description", ""),
                                toolArgs = toolInput,
                                content = result?.output?.lines()?.takeLast(80)?.joinToString("\n") ?: "",
                                toolStatus = when {
                                    result == null -> ToolBlockStatus.SUCCESS
                                    !result.success && (
                                        result.output.startsWith(CANCELLED_MARKER) ||
                                            result.output.startsWith(LEGACY_CANCELLED_MARKER)
                                    ) -> ToolBlockStatus.CANCELLED
                                    result.success -> ToolBlockStatus.SUCCESS
                                    else -> ToolBlockStatus.FAILED
                                },
                                browserURL = pageURL,
                                imageFilePath = imgPath,
                                // [T-android-gemini3-thoughtsig / #179] Restore the
                                // persisted signature onto the rebuilt block.
                                thoughtSignature = value.optString("thoughtSignature", "").ifEmpty { null },
                            ))
                        }
                        "mediaRef" -> {
                            if (entity.role != "user") continue
                            val value = obj.optJSONObject("value") ?: continue
                            val mime = value.optString("mimeType", "")
                            if (mime.startsWith("image/")) persistedImageCount++
                            val rel = value.optString("relativePath", "")
                            if (rel.isEmpty()) continue
                            val file = java.io.File(mediaStore.mediaBaseDir, rel)
                            if (!file.exists()) continue
                            val name = value.optString("originalFileName", "").ifEmpty { file.name }
                            // T150: branch on mime so non-image mediaRefs land
                            // in the file-chip column instead of polluting
                            // imageUris (which feeds the image gallery).
                            //
                            // [T-android-paste-mediaref] A pasted block needs no
                            // case of its own: it is text/plain, so it takes the
                            // non-image branch and renders as the same file card
                            // as an attached document — which is exactly the
                            // requested behaviour. Note this ALSO relies on
                            // parts being written images-first; a pasted ref
                            // sits in the body (possibly before an image part),
                            // so the names/uris pairing here is positional per
                            // COLUMN, not per part index, and stays consistent
                            // because each column is appended in part order.
                            if (mime.startsWith("image/")) {
                                restoredImageUris.add(Uri.fromFile(file))
                                restoredImageNames.add(name)
                            } else {
                                restoredAttachmentUris.add(Uri.fromFile(file))
                                restoredFileNames.add(name)
                            }
                        }
                        // toolResult in user messages handled in first pass above
                    }
                }
            } catch (e: Exception) {
                // T-PARTS-FALLBACK: previously this catch dumped the entire
                // partsJson into `text` as a degraded fallback. That meant
                // any malformed (or unexpectedly large) row rendered its
                // raw JSON — including any inlined base64 — as a plain
                // user/assistant bubble, which then locked up Compose's
                // StaticLayout for tens of seconds (see HangDetector report
                // for session e84882d7 / 820 KB partsJson). Replace with a
                // short, fixed-size placeholder so the row still appears
                // (so the user can delete or scroll past it) but no longer
                // pulls megabytes through the layout pass.
                // nanoMuse: parsing errors can include fragments of the private stored message.
                if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test") {
                    Log.w(TAG, "toChatMessages: stored message could not be parsed")
                } else Log.w(
                    TAG,
                    "toChatMessages: failed to parse partsJson for id=${entity.id} " +
                        "len=${entity.partsJson.length} role=${entity.role}: ${e.javaClass.simpleName}: ${e.message}",
                )
                text = "(message could not be parsed: ${e.javaClass.simpleName}, " +
                    "${entity.partsJson.length} bytes)"
            }

            // Skip user messages with no visible content (toolResult-only internal messages,
            // or messages that were entirely a system-reminder). A user message that is
            // *only* an image attachment (no caption) still has visible content and must
            // not be skipped — restoredImageUris carries it.
            if (entity.role == "user" && text.isBlank() && restoredImageUris.isEmpty()) {
                if (persistedImageCount == 0 || com.openminis.app.BuildConfig.APPLICATION_ID != "ai.tama.assistant.tamav2test") return@mapNotNull null
                text = context.getString(R.string.filepreview_image_load_error)
            }
            // Skip assistant messages that became empty after stripping system-reminders
            // and have no tool / thinking blocks to fall back on — would otherwise
            // render as a phantom blank assistant bubble.
            if (entity.role == "assistant" && text.isBlank() && blocks.isEmpty()) return@mapNotNull null
            ChatMessage(
                id = entity.id,
                role = entity.role,
                content = text,
                imageUris = restoredImageUris,
                isLocalReferenceEdit = localReferenceEdit,
                savedLocalImage = savedLocalImage,
                persistedImageCount = persistedImageCount,
                // Image names first, then file names — the invariant
                // UserAttachmentList's `drop(imageUris.size)` relies on.
                attachmentNames = restoredImageNames + restoredFileNames,
                attachmentUris = restoredAttachmentUris,
                toolBlocks = blocks,
                sourceDbIds = listOf(entity.id),
                // [T-error-persist-android] Restore the persisted terminal error
                // so the inline error banner + Retry button survive a reload.
                // Coalesce a blank value to null: the UI gate is `error?.let`, so
                // a non-null "" would render an empty banner. Defends against any
                // legacy/other-writer "" row.
                error = entity.errorInfo?.takeIf { it.isNotBlank() },
            )
        }.let { messages ->
            // Merge consecutive assistant messages into one:
            // agent loop persists each turn separately, but UI should show them as a single message.
            val merged = mutableListOf<ChatMessage>()
            for (msg in messages) {
                val prev = merged.lastOrNull()
                if (msg.role == "assistant" && prev?.role == "assistant") {
                    // Merge: combine tool blocks, append text, keep the last id.
                    // Deduplicate by block.id — the agent loop may persist the same tool
                    // use in multiple consecutive turns (as it carries tool state across),
                    // and duplicated ids would crash LazyColumn's key uniqueness check.
                    // Keep the LAST occurrence so the most recent status (e.g. SUCCESS with
                    // output) wins over an earlier STREAMING placeholder.
                    val seen = mutableSetOf<String>()
                    val combinedBlocks = (prev.toolBlocks + msg.toolBlocks)
                        .asReversed()
                        .filter { seen.add(it.id) }
                        .asReversed()
                    val combinedText = when {
                        prev.content.isBlank() -> msg.content
                        msg.content.isBlank() -> prev.content
                        else -> prev.content + "\n\n" + msg.content
                    }
                    merged[merged.lastIndex] = prev.copy(
                        id = msg.id,
                        content = combinedText,
                        savedLocalImage = msg.savedLocalImage ?: prev.savedLocalImage,
                        toolBlocks = combinedBlocks,
                        // T126-marker: keep every source dbId so Phase 2.5
                        // can resolve markers that point at any of the
                        // pre-merge rows (lastCompactedMessageId is often
                        // an assistant row that gets folded into a later
                        // assistant turn).
                        sourceDbIds = prev.sourceDbIds + msg.sourceDbIds,
                        // [T-error-persist-android] The error sticker is written
                        // to the LAST assistant row of the turn, so the later row
                        // (`msg`) wins; fall back to `prev` if only it carried one.
                        error = msg.error ?: prev.error,
                    )
                } else {
                    merged.add(msg)
                }
            }
            merged
        }
    }

    private data class ToolResultData(val output: String, val success: Boolean)

    private fun MessageEntity.toLLMMessage(): LLMMessage {
        val r = if (role == "user") LLMMessage.Role.USER else LLMMessage.Role.ASSISTANT
        val contentParts = mutableListOf<AgentContentPart>()
        val imageParts = mutableListOf<LLMMessage.ImagePart>()
        var textContent = ""

        try {
            val array = org.json.JSONArray(partsJson)
            val localReferenceEdit = role == "user" && com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test" &&
                ReferenceEditAttachment.blocksChatReplay(array)
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                when (obj.optString("type")) {
                    "text" -> {
                        val value = obj.optString("value", "")
                        // [T-android-retry-attachment-loss] The persisted
                        // <user-attached-files> XML must reach the model via a
                        // contentPart (provider prefers contentParts), but it
                        // must NOT fold into `content`. On a FRESH send the
                        // `content` field is the clean caption (`trimmed`) and
                        // the XML lives only in contentParts; keep restored
                        // messages byte-identical so `.content` consumers
                        // (summary, title fallback, edit) see the same string
                        // as a fresh turn and don't get the XML twice.
                        if (value.contains("<user-attached-files>")) {
                            contentParts.add(AgentContentPart.Text(value))
                        } else {
                            textContent += value
                            contentParts.add(AgentContentPart.Text(value))
                        }
                    }
                    "toolUse" -> {
                        val v = obj.getJSONObject("value")
                        val inputStr = v.optString("input", "{}")
                        val inputJson = try {
                            JSONObject(inputStr)
                        } catch (_: Exception) {
                            JSONObject()
                        }
                        contentParts.add(AgentContentPart.ToolUse(
                            id = v.optString("toolUseId", ""),
                            name = v.optString("name", ""),
                            input = inputJson,
                            // [T-android-gemini3-thoughtsig / #179] Restore the
                            // persisted Gemini 3.x signature so a reloaded session
                            // replays it (else the next gemini-3 turn 400s).
                            thoughtSignature = v.optString("thoughtSignature", "").ifEmpty { null },
                        ))
                    }
                    "toolResult" -> {
                        val v = obj.getJSONObject("value")
                        contentParts.add(AgentContentPart.ToolResult(
                            id = v.optString("toolUseId", ""),
                            name = v.optString("name", ""),
                            content = v.optString("output", ""),
                            isError = !v.optBoolean("success", true),
                        ))
                    }
                    "mediaRef" -> {
                        if (localReferenceEdit) continue // nanoMuse: local edit pixels are not provider history.
                        // T128: load persisted user-message images so the model
                        // sees them on subsequent turns after a session reload.
                        // T150: skip non-image mediaRefs here — their bytes
                        // shouldn't be re-inlined into the LLM payload (parity
                        // with the on-send path, which only inlines images).
                        // The original turn's <user-attached-files> XML stayed
                        // in the persisted text part, and the file is still
                        // on disk under attachments/uploads, so the agent can
                        // re-fetch via shell tools.
                        val v = obj.optJSONObject("value") ?: continue
                        val rel = v.optString("relativePath", "")
                        if (rel.isEmpty()) continue
                        val mime = v.optString("mimeType", "image/jpeg")
                        // [T-android-paste-mediaref] A pasted block is stored as
                        // a mediaRef but is CONTENT, not an attachment: read it
                        // back off disk and inline it here, restoring exactly
                        // the text the original send put in the prompt.
                        //
                        // This branch is what makes every history-replay path
                        // correct at once — session reload, retry, rerun,
                        // edit-resend and compaction all rebuild through this
                        // one converter, so none of them needs its own handling.
                        //
                        // An unreadable file degrades to skipping the part
                        // rather than aborting the message: losing one pasted
                        // block is recoverable, failing to build the request is
                        // not.
                        if (PastedMedia.isPastedRef(mime, v.optString("originalFileName", null))) {
                            val pf = java.io.File(mediaStore.mediaBaseDir, rel)
                            val body = try {
                                if (pf.exists()) pf.readText(Charsets.UTF_8) else null
                            } catch (e: Exception) {
                                AppLogger.warning(TAG, "[Paste] restore failed for $rel: ${e.message}")
                                null
                            }
                            // [T-android-paste-missing-file] An unreadable
                            // pasted file degrades to an explicit marker, never
                            // to silence.
                            //
                            // The file can genuinely disappear — the user clears
                            // app storage, a sync pass prunes it as an orphan,
                            // the disk fills mid-write. Dropping the part on the
                            // floor would leave the model reading a sentence
                            // with a hole in the middle and no way to know
                            // content was ever there, so it would answer
                            // confidently about text it never saw. Saying so
                            // lets it ask, and leaves a searchable trace when a
                            // user reports a strange reply.
                            val resolved = body ?: PastedMedia.MISSING_PLACEHOLDER
                            if (body == null) {
                                AppLogger.warning(
                                    TAG,
                                    "[Paste] missing pasted file for $rel — substituting placeholder",
                                )
                            }
                            textContent += resolved
                            contentParts.add(AgentContentPart.Text(resolved))
                            continue
                        }
                        if (!mime.startsWith("image/")) continue
                        val file = java.io.File(mediaStore.mediaBaseDir, rel)
                        if (!file.exists()) continue
                        val bytes = try { file.readBytes() } catch (_: Exception) { continue }
                        val restoredPath = v.optString("linuxPath", "").ifEmpty { null }
                        // [T-android-vision-group / GH#182] Seed the read_image
                        // hint on restored images too, so a non-vision main model
                        // with a Vision Group configured gets steered to read_image
                        // on subsequent turns after a session reload (not the bare
                        // "can't see it" literal).
                        val restoredPlaceholder = visionPlaceholderFor(restoredPath)
                        imageParts.add(LLMMessage.ImagePart(bytes, mime, linuxPath = restoredPath, noVisionPlaceholder = restoredPlaceholder))
                        contentParts.add(AgentContentPart.ImageData(bytes, mime, linuxPath = restoredPath, noVisionPlaceholder = restoredPlaceholder))
                    }
                }
            }
        } catch (_: Exception) {
            textContent = partsJson
            contentParts.add(AgentContentPart.Text(partsJson))
        }

        return LLMMessage(
            role = r,
            content = textContent,
            imageParts = imageParts,
            contentParts = contentParts,
            dbMessageId = id,
            reasoningContent = reasoningContent,
            originModelId = modelId,
            originProviderInstanceId = providerInstanceId,
            originRouteFingerprint = if (r == LLMMessage.Role.ASSISTANT)
                ai.tama.router.ModelRouteHistory.fingerprintFromPartsJson(partsJson) else null,
        )
    }

    /**
     * Extract a string value for `key` from *partial* (possibly truncated) JSON
     * without needing a complete, parseable object. Mirrors iOS
     * `extractPartialStringValue(_:from:)` in AIChatViewModel.swift.
     *
     * Returns content up to the first unescaped `"`, or the remaining buffer
     * if the closing quote has not streamed yet.
     */
    private fun extractPartialStringValue(key: String, json: String): String? {
        val patterns = listOf("\"$key\": \"", "\"$key\":\"")
        for (p in patterns) {
            val at = json.indexOf(p)
            if (at < 0) continue
            val after = json.substring(at + p.length)
            return unescapePartialJsonString(findUnescapedEnd(after))
        }
        return null
    }

    /** Return substring up to the first unescaped `"`, or the whole string if none. */
    private fun findUnescapedEnd(s: String): String {
        var i = 0
        val n = s.length
        while (i < n) {
            val c = s[i]
            if (c == '\\') {
                // Skip escaped character (could be `\"`, `\\`, `\n`, etc.)
                i += 2
                continue
            }
            if (c == '"') return s.substring(0, i)
            i++
        }
        return s
    }

    /** Unescape common JSON string escapes. */
    private fun unescapePartialJsonString(s: String): String =
        s.replace("\\n", "\n")
            .replace("\\t", "\t")
            .replace("\\\"", "\"")
            .replace("\\/", "/")
            .replace("\\\\", "\\")

    /**
     * Humanize a snake_case tool name into a Title-Case label for pill headers
     * while the model's own `tool_title` arg has not yet streamed in.
     * e.g. `file_write` → "Write File", `shell_execute` → "Execute Shell".
     */
    private fun friendlyToolTitle(toolName: String): String = when (toolName) {
        "shell_execute" -> "Execute Shell"
        "file_read" -> "Read File"
        "file_write" -> "Write File"
        "file_edit" -> "Edit File"
        "browser_use" -> "Browse Web"
        "read_image" -> "Read Image"
        ai.tama.tools.ImageGenerationTool.NAME ->
            if (com.openminis.app.BuildConfig.APPLICATION_ID == "ai.tama.assistant.tamav2test")
                context.getString(R.string.nm_models_image_title) else "Generate Image"
        "memory_write" -> "Write Memory"
        "memory_get" -> "Read Memory"
        "web_search" -> "Search Web"
        else -> toolName
            .split('_')
            .filter { it.isNotEmpty() }
            .joinToString(" ") { it.replaceFirstChar { ch -> ch.uppercase() } }
    }

    /**
     * Parse the JSON tool-arguments string into a plain Map for the loop
     * detector. Malformed JSON degrades gracefully to an empty map — the
     * detector still hashes the tool name, so identical bad calls are still
     * detected as a loop.
     */
    private fun parseToolParams(argsJson: String): Map<String, Any?> {
        if (argsJson.isBlank()) return emptyMap()
        return try {
            val obj = JSONObject(argsJson)
            val out = HashMap<String, Any?>(obj.length())
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.get(k)
                out[k] = if (v == JSONObject.NULL) null else v
            }
            out
        } catch (_: Exception) {
            emptyMap()
        }
    }
}
