package ai.tama.router

/** Classifies a person's standalone visual transformation. Never authorizes or fetches a photo. */
internal object ReferenceEditIntent {
    // Use the same clause boundaries for both action and refusal cues. A line added
    // by Android Share must not hide a second, unrelated operation.
    private const val CLAUSE = "(?:^|[,.!:\\r\\n]\\s*|\\b(?:mas|but|e|and|so|apenas|somente|just|only)\\s+)"
    private const val REQUEST = "(?:(?:agora|desta vez|now|this time)\\s+)?(?:(?:por favor|pfv|please)\\s+)?(?:(?:voce pode|pode|poderia|could you|can you)\\s+)?"
    private const val ARTICLES = "(?:(?:apenas|so|somente|only|just|a|o|as|os|um|uma|esta|essa|este|esse|mesma|mesmo|the|this|that|same|her|his|their|its)\\s+)*"
    private const val PHOTO = "(?:fotos?|imag(?:em|ens)|pictures?|images?|photos?)"
    private const val SUBJECT = "(?:modelo|pessoa|personagem|mulher|homem|sujeito|ela|ele|her|him|model|person|character|subject|woman|man)"
    private const val ATTRIBUTE = "(?:roupas?|vestidos?|camisas?|saia|biquini|figurino|maquiagem|cabelo|fundo|cenario|ambiente|paisagem|" +
        "cor|cores|iluminacao|pose|enquadramento|composicao|estilo|expressao|clothes|clothing|dress|shirt|outfit|hair|background|scene|" +
        "color|colour|lighting|pose|composition|framing|style|expression)"
    private const val CHANGE = "(?:edit[ae]|editar|adapt[ae]|adaptar|alter[ae]|alterar|mud[ae]|mudar|troc[ae]|troque|trocar|ajust[ae]|ajustar|" +
        "remov[ae]|remover|substitui|substitua|retoc[ae]|retoque|transform[ae]|transformar|recri[ae]|recriar|refaz|refaca|refazer|" +
        "edit|change|replace|remove|adjust|retouch|transform|recreate|redraw)"
    private const val LAST = "(?:ultima|anterior|last|latest|previous)"
    private val photo = Regex("\\b$PHOTO\\b")
    private val lastPhoto = Regex("\\b(?:$LAST $PHOTO|$PHOTO anterior)\\b")
    private val bareEdit = Regex("^$REQUEST$CHANGE $ARTICLES(?:$LAST )?$PHOTO(?: anterior)?[ .?!]*$")
    private val editObject = Regex(CLAUSE + REQUEST + "$CHANGE\\s+$ARTICLES(?:(?:$LAST\\s+)?$PHOTO|$ATTRIBUTE)\\b")
    private val restyle = Regex(CLAUSE + REQUEST + "(?:deixa|deixe|deixar|pinta|pinte|pintar|make|leave|paint)\\s+" +
        "$ARTICLES(?:$ATTRIBUTE|$PHOTO)\\s+(?:\\p{L}|\\d)")
    // A subject plus a new pose, action, wardrobe or setting. Neither "faça"
    // by itself nor a mention of a person is sufficient to send the image.
    private const val POSE_OR_SCENE = "(?:em\\s+pe|sentad[ao]|deitad[ao]|ajoelhad[ao]|andando|caminhando|correndo|posando|dancando|virad[ao]|" +
        "vestindo|usando|com|numa?|em|no|na|in|at|standing|sitting|walking|wearing|on)"
    private val poseOrScene = Regex(CLAUSE + REQUEST + "(?:faz|faca|fazer|coloca|coloque|colocar|poe|ponha|por|" +
        "mostra|mostre|make|put|place|show|pose)\\s+$ARTICLES$SUBJECT\\s+$POSE_OR_SCENE\\b")
    private val posedSubject = Regex("^$REQUEST(?:quero(?: ver)?|i want to see)\\s+$ARTICLES$SUBJECT\\s+$POSE_OR_SCENE\\b")
    private val keepSubjectAndPose = Regex("^$REQUEST(?:mantenha|mantem|use|usa)\\s+(?:a mesma|o mesmo)\\s+$SUBJECT\\s+" +
        "(?:e\\s+)?(?:coloque|coloca|poe|ponha|deixe|deixa|faca|faz)-[ao]\\s+$POSE_OR_SCENE\\b")
    private const val FULL_BODY = "(?:de corpo inteiro|em corpo inteiro|dos pes a cabeca|full[- ]body|full[- ]length|head to toe)"
    private val reframing = Regex(CLAUSE + REQUEST + "(?:quero(?: ver)?|gostaria de(?: ver)?|mostre|mostra|faca|i want(?: to see)?|show|make)\\s+" +
        "$ARTICLES$SUBJECT\\s+$FULL_BODY\\b")
    // Duplicating a photographed subject beside itself changes the composition, not the
    // model configuration. Only match an isolated request and an explicit image in this turn.
    // Keep the reported "identifca so lado dela" spelling local to this pattern.
    private val duplicateBeside = Regex(
        "^$REQUEST(?:duplique|duplica|duplicar|duplicate)\\s+$ARTICLES$SUBJECT\\s+" +
            "(?:(?:e\\s+(?:faz|faca|fazer)\\s+uma\\s+(?:copia(?:\\s+identica)?|identica(?:\\s+copia)?|identifca|igual)|" +
            "and\\s+make\\s+an?\\s+(?:identical\\s+)?copy)\\s+)?" +
            "(?:lado\\s+a\\s+lado|(?:ao|do|so)\\s+lado\\s+del[ae]|side[- ]by[- ]side|next\\s+to\\s+(?:her|him|them))[ .!]*$",
    )
    private val sameSubject = Regex("^(?:a mesma|o mesmo|essa|esta|esse|este|the same|this)\\s+$SUBJECT\\s+" +
        "(?:andando|caminhando|em pe|sentad[ao]|$FULL_BODY|walking|standing|sitting)\\b")
    private const val SETTING = "(?:ambiente|cenario|fundo|paisagem|local|lugar|setting|scene|background)"
    // Keeping the subject (and optionally the outfit) does not cancel the
    // transformation. A different setting is the action, not a vision question.
    private val sameSubjectInNewSetting = Regex(CLAUSE + REQUEST +
        "(?:use|usa|usar|mantenha)\\s+(?:a mesma|o mesmo)\\s+$SUBJECT\\s+" +
        "(?:com\\s+(?:a mesma|o mesmo)\\s+(?:roupas?|figurino|camisa|vestido|saia|biquini)\\s+)?" +
        "(?:em\\s+(?:uma?\\s+)?|numa?\\s+)(?:(?:outr[ao]|nov[ao])\\s+$SETTING|$SETTING\\s+diferente|cafe|praia|floresta)\\b")
    private val sameIdentity = Regex("\\b(?:d?a mesma|d?o mesmo|the same)\\s+$SUBJECT\\b")
    private val moveToSetting = Regex("^$REQUEST(?:adapte|adaptar|coloque|coloca|colocar|ponha|leve|put|place|move)\\s+" +
        "$ARTICLES$SUBJECT\\s+(?:em|numa?|na|no|in|into|at)\\s+(?:(?:um|uma|an?|the)\\s+)?" +
        "(?!(?:mesm[ao]|same)\\b)\\p{L}+")
    private val changeBackground = Regex("^$REQUEST(?:mud[ae]|mudar|troc[ae]|troque|trocar|alter[ae]|alterar|change|replace)\\s+" +
        "$ARTICLES(?:fundo|cenario|background)(?: (?:da (?:foto|imagem|modelo)|of the (?:image|photo)))? (?:para|por|to|with) \\S")
    // A composition phrased as "create" still edits the attached subject.
    // These starters bind to a pictured subject, not to an arbitrary new image.
    private const val RENDER = "(?:cri[ae]|criar|ger[ae]|gerar|faz|faca|fazer|create|generate|make)"
    private val copySubject = Regex("^$REQUEST(?:$RENDER\\s+(?:uma?|an?)\\s+(?:clone|copia(?: identica)?|(?:identical )?copy)\\s+" +
        "(?:d[aoe]|d[ae]s[st][ao]|of)\\s+|clone\\s+|copie\\s+)$ARTICLES$SUBJECT" +
        "(?:\\s+(?:da $PHOTO|of the $PHOTO|usando $ARTICLES$PHOTO|using $ARTICLES$PHOTO)(?: de referencia)?)?" +
        "(?:\\s+(?:ao lado del[ae]|lado a lado|next to (?:her|him|them)))?[ .!]*$")
    // The reported double typo is a copy command only with a photo in the draft.
    // "Cone" is also a word: do not correct it by itself or rewrite the caption.
    private val attachedCloneTypo = Regex("^$REQUEST(?:crie|criar)\\s+uma?\\s+cone\\s+da\\s+modeo[ .!]*$")
    private val renderSubject = Regex("^$REQUEST$RENDER\\s+$ARTICLES(?:nov[ao] |new )?$PHOTO\\s+" +
        "(?:d[ao]\\s+|of\\s+(?:the|this|that|same)\\s+)$ARTICLES$SUBJECT\\s+$POSE_OR_SCENE\\b")
    private const val FIRST_IMAGE = "(?:(?:primeir[ao]|first|1[ªº]?)(?:\\s+$PHOTO)?|$PHOTO\\s+#?(?:1|one))"
    private const val SECOND_IMAGE = "(?:(?:segund[ao]|second|2[ªº]?)(?:\\s+$PHOTO)?|$PHOTO\\s+#?(?:2|two))"
    private val indexedPlacement = Regex("^$REQUEST(?:use|usa|usar|coloque|coloca|colocar|poe|por|ponha|bote|" +
        "put|place|move)\\s+$ARTICLES$SUBJECT(?:\\s+(?:d[ao]|of|from)\\s+$ARTICLES$FIRST_IMAGE)?" +
        "\\s+(?:no|na|em|in|into|on)\\s+$ARTICLES$SETTING\\s+(?:d[ao]|of|from)\\s+$ARTICLES$SECOND_IMAGE\\b")
    private val secondPhoto = Regex("\\b(?:(?:segund[ao]|second|2[ªº]?)\\s+$PHOTO|$PHOTO\\s+#?(?:2|dois|two)|" +
        "(?:as duas|ambas as|both(?: the)?|two)\\s+$PHOTO)\\b")
    // Never resolve these references to the most recent image just because it exists.
    private val differentSource = Regex("\\b(?:anex[ao]|anexad[ao]|attached|uploaded|original|primeir[ao]|segund[ao]|penultim[ao]|" +
        "first|second|earlier|outra (?:foto|imagem)|other (?:image|photo|picture)|da (?:esquerda|direita)|on the (?:left|right))\\b")
    private const val WARDROBE = "(?:roupas?|figurino)"
    private const val GARMENT = "(?:saias?|tops?|vestidos?|blusas?|camisas?|calcas?|biquinis?|casacos?|shorts?|uniformes?|conjunto)"
    // In a clipped caption, "mantenha a mesma modelo [e] use só a roupa para saia…"
    // denotes a new outfit. "Use a roupa" alone or for a reading task does not.
    private val sameSubjectWithNewOutfit = Regex(CLAUSE + REQUEST +
        "(?:mantenha|mantem|use|usa)\\s+(?:a mesma|o mesmo)\\s+$SUBJECT\\s+(?:e\\s+)?" +
        "(?:(?:mude|muda|troque|troca|altere|altera|substitua)\\s+$ARTICLES$WARDROBE\\b|" +
        "(?:use|usa)\\s+(?:so|apenas|somente)\\s+(?:(?:a|o|as|os)\\s+)?$WARDROBE\\s+" +
        "(?:para|por)\\s+(?:uma?\\s+)?$GARMENT\\b)")
    private val desired = Regex(CLAUSE + REQUEST + "(?:quero|gostaria de|preciso de|i want|i would like)\\s+" +
        "(?:uma?\\s+|an?\\s+)?(?:outr[ao]|nov[ao]|diferente|another|different|new)\\s+" +
        "$ATTRIBUTE\\b")
    private val useReference = Regex("\\b(?:usa|use|usar|usando|use as|using)\\s+$ARTICLES(?:referencia|reference|$PHOTO)\\b")
    private val otherGeneration = Regex(CLAUSE + REQUEST + "(?:cri[ae]|criar|ger[ae]|gerar|desenha|desenhe|desenhar|create|generate|draw)\\b")
    private val make = Regex(CLAUSE + REQUEST + "(?:cri[ae]|criar|ger[ae]|gerar|desenha|desenhe|desenhar|" +
        "faz|faca|fazer|create|generate|draw|make)\\s+$ARTICLES(?:(?:nov[ao]|new)\\s+)?(?:$PHOTO|figura|composicao|composition)\\b")
    private val otherAction = Regex("(?:$CLAUSE|\\b(?:depois|then)\\s+)" +
        "(?:(?:por favor|please|depois|then|tambem|also)\\s+)*(?:me\\s+)?" +
        "(?:descreva|descreve|descrever|analise|analisa|analisar|leia|ler|compare|interprete|identifique|transcreva|" +
        "diga|explique|resuma|pesquise|procure|abra|acesse|salve|grave|apague|envie|manda|publique|poste|baixe|" +
        "execute|rode|instale|escreva|describe|analyze|analyse|read|compare|inspect|identify|transcribe|tell|explain|summarize|" +
        "search|open|save|delete|send|post|publish|download|execute|run|install|write)\\b")
    private val conditionalOrNegated = Regex("\\b(?:nao|nunca|se|caso|talvez|quando|not|never|if|unless|maybe|when|don'?t)\\b")
    private val questionOrLink = Regex("(?:https?://|^\\s*(?:como|o que|qual|how|what|which)\\b|\\b(?:tutorial|passo a passo)\\b)")
    // Repair only observed/common transpositions in visual words, not arbitrary
    // fuzzy matching (a typo in an instruction to read must not become an edit).
    private val typos = mapOf("iamgem" to "imagem", "imgem" to "imagem", "imgaem" to "imagem",
        "ftoo" to "foto", "recira" to "recria", "transfome" to "transforme", "composiaco" to "composicao")
    private val word = Regex("\\p{L}+")

    /** Eligibility to propose a prior file. This does not pick or authorize a source. */
    fun canReuseLatest(text: String, afterLocalEdit: Boolean): Boolean {
        val normalized = ShortcutParser.normalized(text.trim()).replace(Regex("\\s+"), " ")
        return !differentSource.containsMatchIn(normalized) && !secondPhoto.containsMatchIn(normalized) && (lastPhoto.containsMatchIn(normalized) ||
            sameIdentity.containsMatchIn(normalized) || moveToSetting.containsMatchIn(normalized) ||
            changeBackground.containsMatchIn(normalized) || (afterLocalEdit &&
                Regex("^(?:agora|desta vez|now|this time)\\b").containsMatchIn(normalized)))
    }

    fun select(
        text: String, hasImage: Boolean, person: Boolean, parallelTest: Boolean, afterLocalEdit: Boolean = false,
    ): Shortcut.ReferenceEdit? {
        if (!parallelTest || !person || text.any { it.isISOControl() && it !in "\t\r\n" }) return null
        val caption = text.trim()
        if (caption.length !in 1..4_000 || caption.contains("[Pasted#") ||
            caption.any { it in "\t;`<>\"“”|&" }) return null
        val normalized = word.replace(ShortcutParser.normalized(caption)) { typos[it.value] ?: it.value }
        val placement = indexedPlacement.containsMatchIn(normalized)
        val needsBoth = placement || secondPhoto.containsMatchIn(normalized)
        val reuse = useReference.containsMatchIn(normalized) || ImageRequestIntent.mentionsReference(normalized) || needsBoth
        val copy = copySubject.matches(normalized) || (hasImage && attachedCloneTypo.matches(normalized))
        val scene = sameSubjectInNewSetting.containsMatchIn(normalized) || moveToSetting.containsMatchIn(normalized) ||
            changeBackground.containsMatchIn(normalized)
        if (!hasImage && !afterLocalEdit && !reuse && !copy && !scene && !sameIdentity.containsMatchIn(normalized) &&
            !photo.containsMatchIn(normalized)) return null
        if (conditionalOrNegated.containsMatchIn(normalized) || otherAction.containsMatchIn(normalized) ||
            questionOrLink.containsMatchIn(normalized) || bareEdit.matches(normalized.replace(Regex("\\s+"), " ")) || ('?' in caption && !Regex("^(?:voce pode|pode|poderia|could you|can you)\\b").containsMatchIn(normalized))) return null
        val renderReference = renderSubject.containsMatchIn(normalized)
        val imageClauses = make.findAll(normalized).count()
        val newImage = imageClauses != 0
        // Independent generation remains a different operation. Combining the
        // existing reference hint with a composition request is a single edit.
        val transforms = placement || scene || editObject.containsMatchIn(normalized) || restyle.containsMatchIn(normalized) ||
            poseOrScene.containsMatchIn(normalized) || desired.containsMatchIn(normalized) ||
            keepSubjectAndPose.containsMatchIn(normalized) || (hasImage && posedSubject.containsMatchIn(normalized)) ||
            reframing.containsMatchIn(normalized) || (hasImage && duplicateBeside.matches(normalized)) ||
            ((hasImage || sameIdentity.containsMatchIn(normalized)) &&
                (sameSubject.containsMatchIn(normalized) || sameSubjectWithNewOutfit.containsMatchIn(normalized)))
        val generationClauses = otherGeneration.findAll(normalized).count()
        if (copy || renderReference) {
            if (generationClauses > 1 || imageClauses > 1) return null
        } else if (newImage || generationClauses != 0) {
            // A single new composition can use the reference, but not an edit
            // combined with another generation or a non-image output.
            if (!reuse || !newImage || generationClauses > 1 || transforms) return null
        } else if (!transforms) return null
        return Shortcut.ReferenceEdit(caption, minimumReferences = if (needsBoth) 2 else 1)
    }
}
