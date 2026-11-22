package ai.tama.router

/** A standalone local edit, not a model action or permission to send the file. */
internal object ReferenceEditIntent {
    // A new line can introduce an edit *or* another action. Apply the same
    // boundary to both recognizers so formatting never hides a second action.
    private const val CLAUSE = "(?:^|[,.!\\r\\n]\\s*|\\b(?:mas|but|e|and|so|apenas|somente|just|only)\\s+)"
    private val photo = Regex("\\b(?:fotos?|imagem|imagens|pictures?|images?|photos?)\\b")
    private val edit = Regex(CLAUSE + "(?:(?:por favor|please)\\s+)?" +
        "(?:edita|edite|altera|altere|muda|mude|troca|troque|ajusta|ajuste|remove|remova|" +
        "substitui|substitua|retoca|retoque|edit|change|replace|remove|adjust|retouch)\\s+" +
        "(?:(?:apenas|so|somente|only|just|a|o|as|os|um|uma|esta|essa|este|esse|mesma|mesmo|" +
        "the|this|that|same|her|his|their|its)\\s+)*" +
        "(?:foto|imagem|roupa|vestido|camisa|fundo|cenario|cor|cores|iluminacao|" +
        "picture|image|photo|clothes|clothing|dress|shirt|outfit|background|color|colour|lighting)\\b")
    private val otherAction = Regex(CLAUSE + "(?:(?:por favor|please|depois|then|tambem|also)\\s+)*" +
        "(?:descreva|descreve|analise|analisa|leia|compare|interprete|identifique|transcreva|" +
        "diga|explique|resuma|pesquise|abra|salve|apague|envie|gere|crie|desenhe|" +
        "describe|analyze|analyse|read|compare|inspect|identify|transcribe|tell|explain|summarize|" +
        "search|open|save|delete|send|generate|create|draw)\\b")
    private val conditionalOrNegated = Regex("\\b(?:nao|nunca|se|caso|talvez|not|never|if|unless|maybe|don'?t)\\b")

    fun select(text: String, hasImage: Boolean, person: Boolean, parallelTest: Boolean): Shortcut.ReferenceEdit? {
        if (!parallelTest || !person || text.any { it.isISOControl() && it !in "\t\r\n" }) return null
        val caption = text.trim()
        if (caption.length !in 1..4_000 || caption.contains("[Pasted#") ||
            caption.any { it in "\t?;`<>\"“”|&" }) return null
        val normalized = ShortcutParser.normalized(caption)
        if (!hasImage && !photo.containsMatchIn(normalized)) return null
        if (conditionalOrNegated.containsMatchIn(normalized) || otherAction.containsMatchIn(normalized) ||
            !edit.containsMatchIn(normalized)) return null
        return Shortcut.ReferenceEdit(caption)
    }
}
