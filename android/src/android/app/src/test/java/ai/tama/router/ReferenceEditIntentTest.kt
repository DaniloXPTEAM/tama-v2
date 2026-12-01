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

    @Test fun cloneAndNewPoseReferToThePhotographedSubject() {
        for (text in listOf("Crie um clone da modelo", "Faça uma cópia idêntica da modelo ao lado dela",
            "Faça ela numa praia, mantendo a mesma pessoa", "Crie uma imagem da modelo sentada no sofá",
            "Quero ela deitada no sofá", "Mantenha a mesma modelo e coloque-a sentada no sofá")) {
            assertEquals(text, Shortcut.ReferenceEdit(text), ReferenceEditIntent.select(text, true, true, true))
        }
        val copy = "Crie um clone da modelo"
        assertEquals(Shortcut.ReferenceEdit(copy), ReferenceEditIntent.select(copy, false, true, true))
        assertFalse(ReferenceEditIntent.canReuseLatest(copy, afterLocalEdit = true))
        val pose = "Crie uma imagem da modelo sentada no sofá"
        assertEquals(Shortcut.ReferenceEdit(pose), ReferenceEditIntent.select(pose, false, true, true))
        assertFalse(ReferenceEditIntent.canReuseLatest(pose, afterLocalEdit = true))
        for (hasPhoto in listOf(false, true)) {
            assertNull(ReferenceEditIntent.select("Crie uma imagem de uma mulher sentada no sofá", hasPhoto, true, true))
        }
    }

    @Test fun reportedCloneTypoRequiresADraftPhotoAndKeepsTheOriginalSpelling() {
        val text = "criar uma cone da modeo"
        assertEquals(Shortcut.ReferenceEdit(text), ReferenceEditIntent.select(text, true, true, true))
        assertNull(ReferenceEditIntent.select(text, false, true, true, afterLocalEdit = true))
        assertNull(ReferenceEditIntent.select("Crie um cone para a modelo", true, true, true))
        assertNull(ReferenceEditIntent.select("Não $text", true, true, true))
        assertNull(ReferenceEditIntent.select("$text e publique", true, true, true))
    }

    @Test fun twoNamedReferencesAreRequiredEvenWithNoCurrentAttachment() {
        for (text in listOf("Põe a modelo da primeira foto no cenário da segunda foto",
            "Use a modelo da primeira imagem no cenário da segunda imagem", "Pôr a modelo no cenário da segunda imagem",
            "Coloque a modelo da foto 1 no cenário da foto 2",
            "Coloque a modelo da foto #1 no cenário da foto #2",
            "Place the woman from the first photo in the setting from the second photo",
            "Faça uma composição usando as duas fotos")) {
            for (hasPhoto in listOf(false, true)) {
                assertEquals(text, Shortcut.ReferenceEdit(text, minimumReferences = 2),
                    ReferenceEditIntent.select(text, hasPhoto, true, true, afterLocalEdit = true))
            }
            assertFalse(text, ReferenceEditIntent.canReuseLatest(text, afterLocalEdit = true))
        }
    }

    @Test fun multipleImagesDoNotTurnDescriptionAndCompoundsIntoAnEdit() {
        for (text in listOf("Compare a primeira foto com a segunda foto", "Descreva o cenário da segunda imagem",
            "Crie uma imagem da modelo no sofá e faça uma imagem de um gato", "Não crie uma cópia da modelo",
            "Crie um clone da modelo e envie a foto", "Use a modelo da primeira foto no cenário da segunda e pesquise passagens")) {
            assertNull(text, ReferenceEditIntent.select(text, true, true, true))
        }
    }
}
