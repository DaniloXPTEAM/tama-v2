package ai.tama.router

import org.junit.Assert.*
import org.junit.Test

class ImageConversationQuestionTest {
    @Test fun exactScreenshotQuestionsDoNotRequestEditingOrGeneration() {
        val capability = "não consegue editar a última imagem ?"
        val price = "pq ainda precisa confirmar preço desse modelo ?"
        for ((text, answer) in listOf(capability to ImageConversationQuestion.EDIT_CAPABILITY,
            price to ImageConversationQuestion.CONFIRM_PRICE, "Edite a última foto." to ImageConversationQuestion.EDIT_CAPABILITY)) {
            for (attached in listOf(false, true)) {
                assertEquals(answer, ImageConversationQuestion.select(text, attached))
                assertNull(ReferenceEditIntent.select(text, attached, person = true, parallelTest = true, afterLocalEdit = true))
            }
            assertFalse(ImageRequestIntent.explicit(text, parallelTest = true))
            assertNull(ShortcutParser.parse(text, parallelTest = true))
        }
    }

    @Test fun distinguishALegitimateContinuationFromAQuestionOrDifferentSource() {
        val requests = listOf(
            "use a mesma modelo com a mesma roupa em outro ambiente",
            "Adaptar a modelo em outro ambiente.",
            "Coloque a mesma modelo em um café.",
            "Adapte a modelo em uma estação de trem.",
            "Mude o fundo para um café.",
            "Pode editar a última imagem para mudar a roupa?",
            "Crie uma imagem da mesma modelo em um café.",
        )
        for (text in requests) {
            assertNull(ImageConversationQuestion.select(text, false))
            assertEquals(text, Shortcut.ReferenceEdit(text), ReferenceEditIntent.select(text, false, true, true))
            assertTrue(text, ReferenceEditIntent.canReuseLatest(text, afterLocalEdit = false))
            assertNull(ShortcutParser.parse(text, parallelTest = true))
            assertNull(ReferenceEditIntent.select(text, false, false, true))
            assertNull(ReferenceEditIntent.select(text, false, true, false))
        }
        for (text in listOf("Mude a roupa da foto anexada para saia branca", "Mude o fundo da primeira foto para azul",
            "Agora deixe a penúltima foto em preto e branco")) {
            assertFalse(text, ReferenceEditIntent.canReuseLatest(text, afterLocalEdit = true))
        }
        assertNull(ReferenceEditIntent.select("Não mude o fundo para um café", false, true, true, afterLocalEdit = true))
        assertNull(ReferenceEditIntent.select("Descreva a última imagem", false, true, true, afterLocalEdit = true))
    }

    @Test fun actualReadingOfANewAttachmentIsNotAnsweredLocally() {
        assertEquals(ImageConversationQuestion.READ_PREVIOUS, ImageConversationQuestion.select("Descreva a última imagem", false))
        assertNull(ImageConversationQuestion.select("Descreva a última imagem", true))
        assertNull(ImageConversationQuestion.select("Leia o texto desta foto", true))
        assertNull(ImageConversationQuestion.select("Qual é o preço do almoço?", false))
    }
}
