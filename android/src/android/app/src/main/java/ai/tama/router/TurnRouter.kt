package ai.tama.router

import java.text.Normalizer
import java.util.Locale

/** Capabilities describe what a turn needs; they are not evidence that a model has them. */
enum class Need { CHAT, TOOLS, VISION, IMAGE_GENERATION }

data class SessionState(
    val previousProfile: Profile? = null,
    val previousHints: Set<ToolGroup> = emptySet(),
    val previousTurnUsedTools: Boolean = false,
)

data class ProviderBudget(val tokensPerMinute: Int? = null, val maxOutputTokens: Int? = null)

sealed interface Route {
    data class Chat(
        val profile: Profile,
        val hints: Set<ToolGroup>,
        val needs: Set<Need>,
        /** The original intent is retained even if a provider budget lowers the profile. */
        val requestedProfile: Profile = profile,
        val budgetLimited: Boolean = false,
        val codeRequested: Boolean = false,
        /** Suppresses only prompt-to-image, not reading or existing editing routes. */
        val referenceImage: Boolean = false,
        /** This turn asks for web content, not just an open tab. Keep through profile fallback. */
        val browserReadRequested: Boolean = false,
    ) : Route
}

/** Deterministic, local prefilter: it never performs an action or asks a model to classify. */
object TurnRouter {
    private fun normalize(text: String): String = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "")
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .trim().replace(Regex("\\s+"), " ")

    private fun containsAny(text: String, words: List<String>): Boolean {
        val padded = " $text "
        return words.any { " $it " in padded }
    }

    // An explicit request to return code can be answered in chat. Keep every
    // other intent and all file/shell work, including the follow-up below.
    private val codeTerms = listOf("codigo", "script", "programacao", "funcao python", "funcao javascript",
        "write code", "code", "coding", "python function", "javascript function")
    private val textCode = Regex(
        "^(?:(?:por favor|please|me) )?" +
            "(?:escrev[ae]|mostr[ae]|ger[ae]|cri[ae]|faz|faca|write|show me|give me|generate|create) " +
            "(?:(?:um|uma|o|a|an|the|some|example|exemplo de|python|javascript) )*" +
            "(?:codigo|script|code|funcao|function)\\b",
    )
    private val codeAction = listOf("rode", "roda", "rodar", "execute", "executa", "executar", "run",
        "salve", "grave", "grava", "gravar", "no projeto", "in the project", "patch", "apply", "aplique", "repositorio", "repo")
    private val fileTerms = listOf("arquivo", "arquivos", "pasta", "pastas", "salva", "salvar", "edita", "editar", "instala", "instalar",
        "file", "files", "folder", "directory", "save", "edit", "install")

    private val groups = linkedMapOf(
        ToolGroup.WEB to listOf("pesquisa", "pesquise", "pesquisar", "busca", "busque", "buscar", "site", "sites", "noticia", "noticias", "navegador", "web", "website", "browse", "search", "look up", "news", "internet"),
        ToolGroup.WEB_ADVANCED to listOf("baixar", "download", "cookie", "cookies", "rolar pagina", "scroll", "login", "log in", "tela cheia", "full screen"),
        ToolGroup.FILES to (fileTerms + listOf("codigo", "script", "code")),
        ToolGroup.MEMORY to listOf("lembra", "lembrar", "memoria", "anota", "anotar", "remember", "memory", "note down"),
        ToolGroup.ANDROID to listOf("wifi", "bluetooth", "bateria", "volume", "brilho", "camera", "localizacao", "alarme", "clima", "tempo em", "abrir app", "abre o app", "abre o", "abre a", "abrir o", "abra o", "battery", "brightness", "location", "alarm", "weather", "open app", "open the app"),
        ToolGroup.SCREEN to listOf("clica", "clicar", "toca na tela", "toque na tela", "opera o app", "preenche", "click", "tap the screen", "fill in", "operate the app"),
        ToolGroup.IMAGE to listOf("imagem", "imagens", "desenha", "desenhar", "foto de", "figura", "image", "images", "draw", "picture", "photo of"),
        ToolGroup.CONFIG to listOf("configura", "configurar", "configuracao", "provedor", "modelo", "chave", "provider", "model", "api key", "configure", "settings"),
        ToolGroup.SCHEDULE to listOf("agenda", "agendar", "todo dia", "toda semana", "daqui a", "schedule", "every day", "every week", "remind me"),
        ToolGroup.SHELL to listOf("terminal", "comando", "shell", "command", "run script", "executar script"),
        ToolGroup.MEDIA to listOf("video", "videos", "audio", "clip", "video clip"),
    )
    private val urlInText = Regex("(?i)https?://[^\\s<>]+")
    private val browserVerbs = listOf("abra", "abre", "acesse", "entre", "leia", "ler", "resuma", "consulte",
        "open", "visit", "read", "summarize", "extract")

    private val readVerbs = listOf("leia", "ler", "resuma", "consulte", "read", "summarize", "extract")
    private val lookupStart = Regex(
        "^(?:(?:por favor|please|me) )*(?:pesquis[ae]|pesquisar|busc[ae]|busque|buscar|search|look up)\\b",
    )
    // The reported current-year anime ranking lacked a search verb. Keep this
    // cue specific to a public, time-bound list, not general recommendations.
    private val freshAnimeList = Regex(
        "^(?:(?:por favor|please|me) )*(?:mostr[ae]|liste|quais sao|show(?: me)?|list|what are) " +
            "(?:(?:a|uma|the) lista? (?:de|dos|of) )?(?:(?:os|the) )?" +
            "(?:melhores|mllhores|best|top(?: [0-9]+)?) animes?(?: series)? " +
            "(?:deste ano|desse ano|(?:of |from )?this year)\\b",
    )
    private val noLookup = Regex(
        "\\b(?:offline|sem (?:pesquisar|navegar|consultar|internet|web)|nao (?:pesquise|navegue|consulte)|" +
            "without (?:browsing|searching)|do not (?:browse|search))\\b",
    )

    private val risky = listOf(
        "apaga", "apagar", "apague", "exclui", "excluir", "deleta", "delete", "remove file",
        "envia", "enviar", "envie", "manda", "mandar", "send message", "post", "publicar", "paga", "pagar", "pay",
        "compra", "comprar", "buy", "transferir", "transfer money", "pagamento", "payment",
    )
    private val complex = listOf("passo a passo no app", "varias etapas", "multiplas etapas", "multi step", "multiple steps")

    fun route(
        text: String,
        session: SessionState = SessionState(),
        override: Profile? = null,
        hasImageAttachment: Boolean = false,
        hasFileAttachment: Boolean = false,
        preferTextCode: Boolean = false,
        parallelTest: Boolean = false,
    ): Route.Chat {
        val normalized = normalize(text)
        val textRequested = textCode.containsMatchIn(normalized)
        val hints = groups.filterValues { containsAny(normalized, it) }.keys.toMutableSet()
        // The dispatcher already recognizes these imperatives. A compound
        // request must get the matching schema instead of silently going LEAN.
        val explicitImage = parallelTest && ImageRequestIntent.explicit(text, parallelTest = true)
        val referenceImage = parallelTest && (hasImageAttachment || ImageRequestIntent.mentionsReference(text))
        if (explicitImage) hints += ToolGroup.IMAGE
        // A direct request to read/open a link need not contain the word "site".
        if (parallelTest && urlInText.containsMatchIn(text) && containsAny(normalized, browserVerbs)) hints += ToolGroup.WEB
        val canInferRead = parallelTest && !hasImageAttachment && !hasFileAttachment && !noLookup.containsMatchIn(normalized)
        val freshList = canInferRead && freshAnimeList.containsMatchIn(normalized)
        if (freshList) hints += ToolGroup.WEB
        val wantsWebText = canInferRead && (freshList || lookupStart.containsMatchIn(normalized) ||
            (urlInText.containsMatchIn(text) && containsAny(normalized, readVerbs)))
        if (preferTextCode && textRequested) {
            if (containsAny(normalized, codeAction) || containsAny(normalized, fileTerms)) hints += ToolGroup.FILES
            else if (!hasFileAttachment) hints.remove(ToolGroup.FILES)
        }
        if (ToolGroup.FILES in hints || hasFileAttachment) {
            hints += ToolGroup.FILES
            hints += ToolGroup.SHELL
        }
        if (ToolGroup.WEB_ADVANCED in hints) hints += ToolGroup.WEB
        val webTextOnly = wantsWebText && hints == setOf(ToolGroup.WEB)
        val riskyOrComplex = containsAny(normalized, risky) || containsAny(normalized, complex)
        val inferred = when {
            riskyOrComplex || ToolGroup.SCREEN in hints || ToolGroup.WEB_ADVANCED in hints -> Profile.FULL
            hints.isNotEmpty() -> Profile.BASIC
            else -> Profile.LEAN
        }
        val keepPrevious = session.previousTurnUsedTools && session.previousProfile != null
        if (keepPrevious) hints += session.previousHints
        val profile = override ?: if (keepPrevious) maxOf(inferred, session.previousProfile!!) else inferred
        val needs = buildSet {
            add(Need.CHAT)
            // An explicit light-mode override changes what is sent, not what the
            // person asked for. Keep the original tool requirement visible to
            // routing and warnings rather than pretending the action is possible.
            if (inferred != Profile.LEAN || profile != Profile.LEAN || (keepPrevious && session.previousProfile != Profile.LEAN)) add(Need.TOOLS)
            if (hasImageAttachment) add(Need.VISION)
            val wantsImage = explicitImage || (ToolGroup.IMAGE in hints && containsAny(normalized,
                listOf("gera", "gerar", "gere", "cria", "criar", "crie", "desenha", "draw", "generate", "create")))
            if (wantsImage && !referenceImage) {
                add(Need.IMAGE_GENERATION)
            }
        }
        val code = textRequested || containsAny(normalized, codeTerms)
        return Route.Chat(profile = profile, hints = hints, needs = needs, codeRequested = code, referenceImage = referenceImage,
            browserReadRequested = webTextOnly && !riskyOrComplex)
    }

    /**
     * Plan for up to three calls. A null limit is unknown, not a claim of unlimited quota.
     * A known budget that cannot fit even LEAN returns null; it never silently drops history.
     */
    fun fit(
        route: Route.Chat,
        budget: ProviderBudget,
        estimatedTokens: Map<Profile, Int>,
        /** Maximum for this one request, e.g. remaining account window or model context. */
        requestLimit: Long? = null,
        /** Automatic tool use cannot silently become a tool-less LEAN request. */
        minimumProfile: Profile = Profile.LEAN,
    ): Route.Chat? {
        val limit = budget.tokensPerMinute
        if (limit != null && limit <= 0) return null
        // Do not assume profile sizes are monotonic: user-provided fragments or
        // hints can make BASIC larger than FULL. Only choose an actually measured
        // profile at or below the one requested. The three-call rule uses the
        // configured TPM; a depleted window only needs to fit this one request.
        val profile = Profile.entries.filter { candidate ->
            if (candidate > route.profile || candidate < minimumProfile) return@filter false
            val estimate = estimatedTokens[candidate] ?: return@filter false
            estimate >= 0 && (limit == null || estimate.toLong() * 3 <= limit.toLong()) &&
                (requestLimit == null || estimate.toLong() <= requestLimit)
        }.maxOrNull() ?: return null
        return route.copy(profile = profile, requestedProfile = route.requestedProfile,
            budgetLimited = route.budgetLimited || profile != route.profile)
    }

    fun lower(profile: Profile): Profile? = when (profile) {
        Profile.FULL -> Profile.BASIC
        Profile.BASIC -> Profile.LEAN
        Profile.LEAN -> null
    }
}
