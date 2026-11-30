package ai.tama.pet

import io.github.nanomuse.pet.PetStage
import org.junit.Assert.assertEquals
import org.junit.Test

class PipCareArtScopeTest {
    @Test fun previewDoesNotReplaceEggsOrAnyOlderArt() {
        for (stage in PetStage.entries) for (growth in listOf(null) + PetGrowthStage.entries) {
            val allowed = stage == PetStage.AWAKENING && (growth == null || growth == PetGrowthStage.HATCHLING)
            assertEquals("$stage, $growth", allowed, matchesPipCareArt(stage, PetWorldSpecies.PIP_DRAGON, growth))
        }
        assertEquals(true, matchesPipCareArt(PetStage.AWAKENING, null, null))
    }
}
