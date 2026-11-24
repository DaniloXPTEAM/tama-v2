package ai.tama.router

/** Questions the app can answer from its own behavior, without a model, pixels or a price lookup. */
internal enum class ImageConversationQuestion {
    EDIT_CAPABILITY, CONFIRM_PRICE, READ_PREVIOUS;

    companion object {
        private const val lastPicture = "(?:(?:a |essa )?(?:(?:ultima|anterior) (?:imagem|foto)|(?:imagem|foto) anterior)|(?:the )?(?:last|latest|previous) (?:image|photo|picture))"
        private const val picture = "(?:$lastPicture|(?:(?:a|esta|essa|the|this) )?(?:imagem|foto|image|photo|picture))"
        private val capability = Regex(
            "^(?:(?:voce |vc )?(?:nao )?(?:consegue|pode|posso|da (?:para|pra)|tem como|e possivel) (?:editar|alterar|reusar|usar)|" +
                "(?:can (?:you|i)|can'?t you|is it possible to) (?:edit|reuse|use)|edite|edit|altere) $picture[ .?!]*$",
        )
        private val price = Regex(
            "^(?:(?:por que|porque|pq) (?:(?:eu |ainda )?precis[oa] |(?:ainda )?tem (?:de|que) )" +
                "(?:ainda )?confirmar (?:o )?(?:preco|custo)(?: (?:do modelo|desse modelo|deste modelo|da agnes|da imagem|da edicao))?|" +
                "why (?:do (?:i|we) (?:still )?need to|(?:do i|must i) (?:still )?have to) confirm (?:the )?(?:price|cost)" +
                "(?: (?:of this model|of the model|of the edit))?)[ .?!]*$",
        )
        private val read = Regex(
            "^(?:(?:descreva|analise|leia|transcreva) (?:(?:o texto da) )?|(?:describe|analyze|analyse|read|transcribe) )$lastPicture[ .?!]*$",
        )

        fun select(text: String, hasNewImage: Boolean): ImageConversationQuestion? {
            val normalized = ShortcutParser.normalized(text.trim()).replace(Regex("[ \\t]+"), " ")
            return when {
                capability.matches(normalized) -> EDIT_CAPABILITY
                price.matches(normalized) -> CONFIRM_PRICE
                !hasNewImage && read.matches(normalized) -> READ_PREVIOUS
                else -> null
            }
        }
    }
}
