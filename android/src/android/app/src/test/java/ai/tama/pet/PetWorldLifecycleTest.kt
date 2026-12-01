package ai.tama.pet

import io.github.nanomuse.pet.PetLife
import io.github.nanomuse.pet.PetStage
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PetWorldLifecycleTest {
    private val timing = PetWorldTiming(1_000, 300, 2_000, 3_000, 4_000, 500)
    private val bornAt = 2_000L
    private val id = UUID.fromString("d82bae41-682a-4535-9e55-f8a8419e344c")

    @Test fun incubationKeepsOneResultAndOneDeadline() {
        val egg = PetWorldLifecycle.egg(2, 1_000, timing, id)
        val restored = checkNotNull(PetWorldCodec.decode(PetWorldCodec.encode(egg)))
        assertEquals(egg, restored)
        assertEquals(egg, PetWorldLifecycle.egg(2, 1_000, timing, id))
        assertEquals(2_000L, egg.hatchAt)
        assertFalse(egg.awaitingBirthNotice(1_699))
        assertTrue(egg.awaitingBirthNotice(1_700))
        assertTrue(egg.awaitingBirthNotice(1_999))
        assertFalse(egg.readyToHatch(1_999))
        assertTrue(egg.readyToHatch(bornAt))
        assertEquals(egg, PetWorldLifecycle.hatch(restored, 1_999))
        val born = PetWorldLifecycle.hatch(restored, bornAt)
        assertEquals(PetGrowthStage.HATCHLING, born.stage)
        assertEquals(egg.id, born.id)
        assertEquals(egg.element, born.element)
        assertEquals(egg.trait, born.trait)
        assertEquals(egg.sex, born.sex)
        assertEquals(egg.rarity, born.rarity)
        assertEquals(egg.species, born.species)
        assertEquals(born, PetWorldLifecycle.hatch(born, Long.MAX_VALUE))
        assertEquals(born, PetWorldLifecycle.hatch(born, 999L))
    }

    @Test fun ageNotXpControlsGrowthAndCannotGoBackwards() {
        val world = PetWorldLifecycle.create(2, PetGrowthStage.HATCHLING, bornAt, id)
        val life = PetLife(2, bornAt, bornAt)
        fun stage(at: Long) = PetWorldLifecycle.grow(world, life, at, timing).stage
        assertEquals(PetGrowthStage.HATCHLING, stage(3_999))
        assertEquals(PetGrowthStage.JUVENILE, stage(4_000))
        assertEquals(PetGrowthStage.JUVENILE, stage(4_999))
        assertEquals(PetGrowthStage.ADULT, stage(5_000))
        val adult = PetWorldLifecycle.grow(world, life, 5_000, timing)
        assertEquals(adult, PetWorldLifecycle.grow(adult, life, 3_000, timing))
        assertEquals(PetGrowthStage.JUVENILE, PetWorldLifecycle.grow(world, life.copy(deathAt = 4_000), 9_000, timing).stage)
        assertNull(PetWorldLifecycle.grow(world.copy(stage = null), life, 9_000, timing).stage)
        assertEquals(listOf(PetGrowthStage.HATCHLING, PetGrowthStage.HATCHLING, PetGrowthStage.JUVENILE,
            PetGrowthStage.JUVENILE, PetGrowthStage.ADULT, PetGrowthStage.ADULT), PetStage.entries.map(PetWorldLifecycle::candidateStage))
    }

    @Test fun codecRejectsImpossibleAndUnknownRecordsWithoutInferringNewDeadline() {
        val egg = PetWorldLifecycle.egg(1, 1_000, timing, id)
        val line = PetWorldCodec.encode(egg)
        assertNull(PetWorldCodec.decode("2" + line.drop(1)))
        assertNull(PetWorldCodec.decode(line.replace("|2000|1700", "|-1|1700")))
        assertNull(PetWorldCodec.decode(line.replace("|2000|1700", "|2000|2001")))
        assertNull(PetWorldCodec.decode(line.replace("|EGG|", "|ADULT|")))
        assertNull(PetWorldCodec.decode(line.replace(id.toString(), "broken")))
        assertEquals(Long.MAX_VALUE, PetWorldLifecycle.after(Long.MAX_VALUE - 1L, 100L))
    }

    @Test fun hygieneClampsAndUsesElapsedTimeWithoutFractionalDrift() {
        val start = 100L
        assertEquals(100, PetWorldLifecycle.cleanliness(start, start - 1))
        assertEquals(100, PetWorldLifecycle.cleanliness(start, start + 62 * 60_000L))
        assertEquals(99, PetWorldLifecycle.cleanliness(start, start + 63 * 60_000L))
        assertEquals(4, PetWorldLifecycle.cleanliness(start, start + 100 * 3_600_000L))
        assertEquals(0, PetWorldLifecycle.cleanliness(start, Long.MAX_VALUE))
    }

    @Test fun namesValidateAndTemperamentOnlyBiasesCuriosity() {
        assertEquals("Lúmen | 🐉", PetWorldLifecycle.validName("  Lúmen | 🐉 "))
        assertEquals("🐉".repeat(32), PetWorldLifecycle.validName("🐉".repeat(32)))
        assertNull(PetWorldLifecycle.validName("🐉".repeat(33)))
        assertNull(PetWorldLifecycle.validName("Pip\npet"))
        assertNull(PetWorldLifecycle.validName("   "))
        assertEquals(68, PetWorldReactions.curiosity(50, PetWorldTrait.CURIOUS))
        assertEquals(35, PetWorldReactions.curiosity(50, PetWorldTrait.SHY))
        assertEquals(100, PetWorldReactions.curiosity(95, PetWorldTrait.PLAYFUL))
        assertEquals(50, PetWorldReactions.curiosity(50, null))
    }
}
