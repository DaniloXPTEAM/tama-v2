package ai.tama.router

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ReferenceEditIntentTest {
    private val caption = "duplique a modelo e faça uma identifca só lado dela"

    @Test fun duplicatingTheSubjectBesideItselfIsAReferenceEdit() {
        for (text in listOf(caption, "Duplique a modelo e faça uma cópia idêntica ao lado dela.",
            "Duplique a personagem lado a lado", "Duplicate the model and make an identical copy next to her")) {
            assertEquals(text, Shortcut.ReferenceEdit(text), ReferenceEditIntent.select(text, true, true, true))
            assertNull(text, ImageConversationQuestion.select(text, hasNewImage = true))
            assertNull(text, ShortcutParser.parse(text, parallelTest = true))
        }
    }

    @Test fun duplicationDoesNotSelectAnOldImageOrRunOutsideParallelTest() {
        assertNull(ReferenceEditIntent.select(caption, false, true, true, afterLocalEdit = true))
        assertFalse(ReferenceEditIntent.canReuseLatest(caption, afterLocalEdit = true))
        assertNull(ReferenceEditIntent.select(caption, true, false, true))
        assertNull(ReferenceEditIntent.select(caption, true, true, false))
    }

    @Test fun questionsNegationsAndMultipleActionsAreNotStandaloneEdits() {
        for (text in listOf("A modelo foi duplicada na foto?", "Descreva as duas pessoas na foto",
            "Não duplique a modelo ao lado dela", "Duplique o modelo de IA ao lado dela",
            "Duplique a modelo ao lado dela e envie a foto", "Duplique a modelo ao lado dela e gere uma imagem")) {
            assertNull(text, ReferenceEditIntent.select(text, true, true, true))
        }
    }
}
