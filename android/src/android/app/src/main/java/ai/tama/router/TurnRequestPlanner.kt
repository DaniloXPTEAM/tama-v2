package ai.tama.router

import com.openminis.app.data.model.AgentToolDefinition
import ai.tama.chat.PromptProfiles
import ai.tama.chat.PromptSize

/**
 * One outbound view, built from a snapshot of the same inputs used by the real chat.
 * It never stores or logs conversation data. The caller supplies an estimate for the
 * actual history, images, protocol overhead and model; it is not a token count or bill.
 */
object TurnRequestPlanner {
    data class Attempt(
        val route: Route.Chat,
        val system: String,
        val systemSizes: List<PromptSize.Measure<PromptSize.Section>>,
        val tools: List<AgentToolDefinition>,
        val inputEstimate: Int,
        /** Size of the system and OpenAI-shaped schemas, excluding unchanged history. */
        val fixedChars: Long,
    )

    private fun make(
        input: PromptProfiles.Input,
        originals: List<AgentToolDefinition>,
        route: Route.Chat,
        prefix: String,
        estimate: (String, List<AgentToolDefinition>) -> Int,
    ): Attempt {
        val lookupInput = if (route.browserReadRequested) input.copy(volatile = input.volatile +
            (PromptSize.Section.TOOL_STYLE to ("For this lookup, use browser_use if available. Read page text before " +
                "reporting web findings. Opening a page is not reading it. If no text is available, say so."))) else input
        val built = PromptProfiles.build(route.profile, lookupInput, route.hints)
        val actualPrefix = prefix.takeIf { it.isNotEmpty() && !built.prompt.startsWith(it) }
        val system = if (actualPrefix != null) "$actualPrefix\n\n${built.prompt}" else built.prompt
        // generate_image has only prompt/size; it cannot carry the reference.
        val eligible = if (route.referenceImage) originals.filterNot { it.name == "generate_image" } else originals
        val tools = PromptProfiles.tools(route.profile, eligible, route.hints)
        val schemaChars = PromptSize.tools(emptyList(), tools).last().afterChars
        val rows = if (actualPrefix == null) built.sizes else {
            // The authentication prefix is application-owned. Count it without retaining its text.
            val extra = actualPrefix.length + 2
            built.sizes.map { row ->
                if (row.label == PromptSize.Section.TOTAL) row.copy(
                    beforeChars = row.beforeChars + extra, afterChars = row.afterChars + extra,
                ) else row
            } + PromptSize.Measure(PromptSize.Section.PROVIDER_PREFIX, extra, extra)
        }
        return Attempt(route, system, rows, tools, estimate(system, tools).coerceAtLeast(0),
            system.length.toLong() + schemaChars.toLong())
    }

    /** Re-estimate every profile from the current history and the current provider's tools. */
    fun prepare(
        input: PromptProfiles.Input,
        originals: List<AgentToolDefinition>,
        route: Route.Chat,
        budget: ProviderBudget,
        providerPrefix: String = "",
        requestLimit: Long? = null,
        minimumProfile: Profile = Profile.LEAN,
        estimate: (String, List<AgentToolDefinition>) -> Int,
    ): Attempt? {
        val views = Profile.entries.associateWith { profile ->
            make(input, originals, route.copy(profile = profile), providerPrefix, estimate)
        }
        // The three-call estimate must leave at least one output token per call. Without
        // this, a profile exactly on the input threshold is selected, then outputLimit
        // rejects it even when a smaller profile would have room for the response.
        val withMinimumOutput = views.mapValues { (_, attempt) ->
            (attempt.inputEstimate.toLong() + 1L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }
        val fitted = TurnRouter.fit(route, budget, withMinimumOutput, requestLimit, minimumProfile) ?: return null
        return views.getValue(fitted.profile).copy(route = fitted)
    }

    /**
     * Retry an HTTP 413 only with an actually smaller fixed request. If a custom prompt makes
     * BASIC larger than FULL, skip it rather than repeat a larger or unchanged request.
     * Never executes or removes tools from the already completed history.
     */
    fun smallerAfter413(
        rejected: Attempt,
        input: PromptProfiles.Input,
        originals: List<AgentToolDefinition>,
        providerPrefix: String = "",
        estimate: (String, List<AgentToolDefinition>) -> Int,
    ): Attempt? {
        var profile = TurnRouter.lower(rejected.route.profile)
        while (profile != null) {
            val route = rejected.route.copy(profile = profile)
            val next = make(input, originals, route, providerPrefix, estimate)
            // A subset plus a shorter prompt cannot grow the tool declarations on another wire format.
            if (next.system.length < rejected.system.length && next.fixedChars < rejected.fixedChars &&
                next.tools.all { candidate -> rejected.tools.any { it.name == candidate.name } }) return next
            profile = TurnRouter.lower(profile)
        }
        return null
    }

    /** The smaller of the model context and the unspent local account window, if known. */
    fun requestLimit(budget: ProviderBudget, usedThisMinute: Long, contextLimit: Int?): Long? {
        val remaining = budget.tokensPerMinute?.let { limit ->
            (limit.toLong() - usedThisMinute.coerceAtLeast(0L)).coerceAtLeast(0L)
        }
        return listOfNotNull(remaining, contextLimit?.toLong()?.coerceAtLeast(0L)).minOrNull()
    }

    /** Reserve output within the three-call budget and this request's available space. */
    fun outputLimit(preferred: Int, budget: ProviderBudget, inputEstimate: Int, requestLimit: Long? = null): Int? {
        if (preferred <= 0 || inputEstimate < 0) return null
        var max = budget.maxOutputTokens?.takeIf { it > 0 }?.let { minOf(preferred, it) } ?: preferred
        budget.tokensPerMinute?.let { tpm ->
            if (tpm <= 0) return null
            val remaining = tpm / 3 - inputEstimate
            if (remaining <= 0) return null
            max = minOf(max, remaining)
        }
        requestLimit?.let { limit ->
            val remaining = limit - inputEstimate.toLong()
            if (remaining <= 0L) return null
            max = minOf(max.toLong(), remaining).toInt()
        }
        return max.takeIf { it > 0 }
    }
}
