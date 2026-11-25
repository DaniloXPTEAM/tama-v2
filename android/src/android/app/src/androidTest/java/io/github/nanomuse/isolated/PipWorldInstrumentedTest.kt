package io.github.nanomuse.isolated

import ai.tama.pet.PetGrowthStage
import ai.tama.pet.PetWorldRehearsal
import ai.tama.pet.PetWorldTiming
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.nanomuse.identity.NanoMuseIdentity
import io.github.nanomuse.pet.PetArchive
import io.github.nanomuse.pet.PetArchiveCodec
import io.github.nanomuse.pet.PetCareAction
import io.github.nanomuse.pet.PetLadder
import io.github.nanomuse.pet.PetLife
import io.github.nanomuse.pet.PetLifeRules
import io.github.nanomuse.pet.PetMemory
import io.github.nanomuse.pet.PetNeeds
import io.github.nanomuse.pet.PetState
import io.github.nanomuse.pet.PetStore
import io.github.nanomuse.pet.PetStreak
import io.github.nanomuse.pet.PetWardrobe
import java.util.UUID
import kotlinx.coroutines.flow.StateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

private const val HOUR = 3_600_000L
internal const val WORLD_START = 1_790_000_000_000L
private const val START = WORLD_START
private val rehearsal = PetWorldTiming(2_000L, 600L, HOUR, 2 * HOUR, 4 * HOUR, HOUR)
private val target get() = InstrumentationRegistry.getInstrumentation().targetContext

internal open class WorldPrefs(target: Context, private val filename: String) : ContextWrapper(target) {
    override fun getApplicationContext(): Context = this
    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
        super.getSharedPreferences(when (name) {
            "minis_settings" -> filename
            "tama_test_habitat" -> "${filename}_room"
            else -> name
        }, mode)
    val prefs: SharedPreferences get() = getSharedPreferences("minis_settings", Context.MODE_PRIVATE)
}

internal class WorldFixture(
    target: Context,
    filename: String,
    override val worldClock: StateFlow<Long>? = null,
) : WorldPrefs(target, filename), PetWorldRehearsal {
    override val worldTiming = rehearsal
}

private fun read(context: Context, now: Long): PetState {
    PetStore.load(context, now)
    return PetStore.state.value
}

// Zero-count missions are omitted at reset and read as explicit zeroes after reopening.
// Presence/absence hours are calculated per observation, not persisted.
private fun PetState.persisted() = copy(aloneHours = 0L, daily = daily.copy(missions = daily.missions.filterValues { it != 0 }))

@RunWith(AndroidJUnit4::class)
class PipWorldInstrumentedTest {
    private val filename = "tama_world_f1_${UUID.randomUUID()}"
    private val fixture get() = WorldFixture(target, filename)
    private val legacy get() = WorldPrefs(target, filename)

    @Before fun prepare() {
        requireIsolatedEmulator()
        assertEquals("ai.tama.assistant.tamav2test", target.packageName)
        PetStore.forgetForTests()
    }

    @After fun release() {
        PetStore.forgetForTests()
        target.deleteSharedPreferences(filename)
        target.deleteSharedPreferences("${filename}_room")
    }

    @Test fun rehearsalUsesRealStoreFromEggToAdultToOneNewEgg() {
        val ctx = fixture
        val initial = read(ctx, START)
        val egg = checkNotNull(initial.world)
        assertEquals(PetGrowthStage.EGG, egg.stage)
        assertEquals(0L, initial.life.bornAt)
        val hatchAt = checkNotNull(egg.hatchAt)
        assertEquals(START + 2_000L, hatchAt)
        assertFalse(egg.awaitingBirthNotice(START + 1_399))
        assertTrue(egg.awaitingBirthNotice(START + 1_400))
        assertFalse(PetStore.performCare(ctx, PetCareAction.FEED, START, egg.generation).accepted)
        assertEquals(PetStore.BathResult.UNAVAILABLE, PetStore.wash(ctx, egg.generation, START))
        assertEquals(-1L, PetStore.generationForRun(ctx, START))
        assertTrue(PetStore.rename(ctx, egg.id, "  Lúmen | 🐉 ", START))
        assertFalse(PetStore.hatch(ctx, egg.id, hatchAt - 1L))
        PetStore.forgetForTests()
        assertEquals(egg, read(ctx, START - 10_000L).world)
        assertTrue(PetStore.hatch(ctx, egg.id, hatchAt))
        assertFalse(PetStore.hatch(ctx, egg.id, hatchAt))
        val baby = read(ctx, hatchAt)
        assertEquals(hatchAt, baby.life.bornAt)
        assertEquals(hatchAt, baby.life.lastFedAt)
        assertEquals("Lúmen | 🐉", baby.life.name)
        assertEquals(PetGrowthStage.HATCHLING, baby.world?.stage)
        assertEquals(egg.element, baby.world?.element)
        assertEquals(egg.trait, baby.world?.trait)
        assertEquals(egg.sex, baby.world?.sex)
        assertEquals(egg.id, baby.world?.id)
        assertEquals(0L, baby.progress.xp)
        assertEquals(PetGrowthStage.HATCHLING, read(ctx, hatchAt + HOUR - 1).world?.stage)
        assertEquals(PetGrowthStage.JUVENILE, read(ctx, hatchAt + HOUR).world?.stage)
        assertEquals(PetGrowthStage.ADULT, read(ctx, hatchAt + 2 * HOUR).world?.stage)
        assertEquals(PetGrowthStage.ADULT, read(ctx, hatchAt + HOUR / 2).world?.stage)
        val fedAt = hatchAt + 3 * HOUR
        assertTrue(PetStore.performCare(ctx, PetCareAction.FEED, fedAt, egg.generation).accepted)
        val deathAt = fedAt + 4 * HOUR
        assertTrue(read(ctx, deathAt - 1).allowsCare)
        assertEquals(deathAt, read(ctx, deathAt).life.deathAt)
        assertFalse(PetStore.performCare(ctx, PetCareAction.FEED, deathAt, egg.generation).accepted)
        assertFalse(read(ctx, deathAt - 3 * HOUR).allowsCare)
        assertEquals(egg.generation, read(ctx, deathAt + HOUR - 1).life.generation)
        val longAbsence = deathAt + 80 * HOUR
        val next = read(ctx, longAbsence)
        val nextEgg = checkNotNull(next.world)
        assertEquals(PetGrowthStage.EGG, nextEgg.stage)
        assertEquals(egg.generation + 1, nextEgg.generation)
        assertNotEquals(egg.id, nextEgg.id)
        assertEquals(longAbsence + 2_000L, nextEgg.hatchAt)
        val archived = next.archives.single()
        assertEquals(egg.id, archived.world?.id)
        assertEquals(deathAt, archived.life.deathAt)
        assertEquals("Lúmen | 🐉", archived.life.name)
        assertEquals(0L, next.progress.xp)
        assertFalse(PetStore.hatch(ctx, egg.id, longAbsence + HOUR))
        PetStore.forgetForTests()
        assertEquals(next.persisted(), read(ctx, longAbsence + 3 * HOUR).persisted())
        assertTrue(PetStore.hatch(ctx, nextEgg.id, longAbsence + 3 * HOUR))
        assertEquals(nextEgg.id, read(ctx, longAbsence + 3 * HOUR).world?.id)
        assertEquals(next.archives, PetStore.state.value.archives)
        assertFalse(PetStore.performCare(ctx, PetCareAction.FEED, longAbsence + 3 * HOUR, egg.generation).accepted)
    }

    @Test fun migratesAdvancedPetWithoutReassigningItsLegacyPresentationOrProfile() {
        val ctx = legacy
        val previous = PetArchive(PetLife(6, START - 600 * HOUR, START - 580 * HOUR, START - 508 * HOUR, "Névoa"),
            PetLadder.progressFor(760L), PetNeeds(), PetWardrobe(), PetStreak(), PetMemory(), 50)
        val v1 = PetArchiveCodec.append(null, previous).dropLast(1).replaceFirst("2|", "1|")
        val v2 = PetArchiveCodec.append(null, previous.copy(life = previous.life.copy(generation = 7)))
        val oldArchive = "$v1\n$v2\nfuture_record|preserve"
        assertTrue(ctx.prefs.edit().putLong("tama.pet.xp", 50_000L)
            .putLong("tama.pet.generation_v1", 8L)
            .putLong("tama.pet.born_at_v1", START - 805 * HOUR)
            .putLong("tama.pet.last_fed_v1", START - HOUR)
            .putLong("tama.pet.last_seen", START)
            .putString("tama.pet.name_v1", "Nilo | original")
            .putInt("tama.pet.bond", 83)
            .putString("tama.pet.outfit", "moth")
            .putString("tama.pet.archives_v1", oldArchive)
            .putString("profile.marker", "unchanged").commit())
        val profile = NanoMuseIdentity.name(ctx)
        val loaded = read(ctx, START)
        assertEquals(50_000L, loaded.progress.xp)
        assertEquals(8L, loaded.life.generation)
        assertEquals(START - 805 * HOUR, loaded.life.bornAt)
        assertEquals("Nilo | original", loaded.life.name)
        assertEquals(83, loaded.needs.bond)
        assertEquals("moth", loaded.wardrobe.chosenId)
        assertEquals(listOf(6L, 7L), loaded.archives.map { it.life.generation })
        val identity = checkNotNull(loaded.world)
        assertNull(identity.stage) // The mapping has not been approved outside the rehearsal.
        assertFalse(loaded.incubating)
        val worldSaved = ctx.prefs.getString("tama.pet.world", null)
        assertFalse(worldSaved.isNullOrEmpty())
        assertFalse(PetStore.rename(ctx, UUID.randomUUID(), "Another", START))
        assertTrue(PetStore.rename(ctx, identity.id, "Pingo", START))
        PetStore.forgetForTests()
        val reopened = read(ctx, START)
        assertEquals("Pingo", reopened.life.name)
        assertEquals(loaded.copy(life = loaded.life.copy(name = "Pingo")).persisted(), reopened.persisted())
        assertEquals(worldSaved, ctx.prefs.getString("tama.pet.world", null))
        assertEquals(oldArchive, ctx.prefs.getString("tama.pet.archives_v1", null))
        assertEquals(profile, NanoMuseIdentity.name(ctx))
        assertEquals("unchanged", ctx.prefs.getString("profile.marker", null))
    }

    @Test fun preservesAnExistingMemorialAndLatchesDeathOnClockRollback() {
        val ctx = legacy
        assertTrue(ctx.prefs.edit().putLong("tama.pet.xp", 1220L)
            .putString("tama.pet.name_v1", "Estrela")
            .putLong("tama.pet.born_at_v1", START - 98 * HOUR)
            .putLong("tama.pet.last_fed_v1", START - 72 * HOUR)
            .putLong("tama.pet.death_at_v1", START)
            .putLong("tama.pet.last_seen", START).commit())
        val memorial = read(ctx, START)
        assertEquals("Estrela", memorial.life.name)
        assertFalse(memorial.allowsCare)
        assertFalse(read(ctx, START - 100 * HOUR).allowsCare)
        assertFalse(PetStore.rename(ctx, checkNotNull(memorial.world).id, "Won't change", START))
        assertEquals(1220L, read(ctx, START + PetLifeRules.GRIEF_MS - 1).progress.xp)
        val after = read(ctx, START + PetLifeRules.GRIEF_MS)
        assertEquals(2L, after.life.generation)
        assertFalse(after.incubating) // Release-equivalent Test timing still uses the legacy memorial policy.
        assertEquals("Estrela", after.archives.single().life.name)
        assertEquals(memorial.world?.id, after.archives.single().world?.id)
        PetStore.forgetForTests()
        assertEquals(after.archives, read(ctx, START + PetLifeRules.GRIEF_MS).archives)
    }

    @Test fun onlyAcceptedCareChangesStatsAndBathNeverExtendsLifeOrGrantsXp() {
        val ctx = legacy
        val initial = read(ctx, START)
        val later = START + 2 * HOUR
        val dirty = read(ctx, later)
        assertTrue(checkNotNull(dirty.world).cleanliness(later) < 100)
        assertEquals(PetStore.BathResult.UNAVAILABLE, PetStore.wash(ctx, initial.life.generation + 1, later))
        assertEquals(PetStore.BathResult.WASHED, PetStore.wash(ctx, initial.life.generation, later))
        assertEquals(PetStore.BathResult.ALREADY_CLEAN, PetStore.wash(ctx, initial.life.generation, later + 60_000L))
        PetStore.forgetForTests()
        val clean = read(ctx, later)
        assertEquals(100, clean.world?.cleanliness(later))
        assertEquals(dirty.copy(world = dirty.world?.copy(cleanSince = later)).persisted(), clean.persisted())
        assertTrue(PetStore.performCare(ctx, PetCareAction.REST, later, initial.life.generation).accepted)
        assertTrue(PetStore.performCare(ctx, PetCareAction.PLAY, later, initial.life.generation).accepted)
        assertEquals(START, PetStore.state.value.life.lastFedAt)
        assertTrue(PetStore.performCare(ctx, PetCareAction.FEED, later, initial.life.generation).accepted)
        assertEquals(later, PetStore.state.value.life.lastFedAt)
    }
}

/** Run the two methods via separate instrumentation processes with an explicit force-stop in between. */
@RunWith(AndroidJUnit4::class)
class PipWorldColdStartInstrumentedTest {
    private val file = "tama_world_f1_cold_start"
    private val context get() = WorldFixture(target, file)

    @Test fun commitBirth() {
        requireIsolatedEmulator()
        assertFalse(target.getSharedPreferences(file, Context.MODE_PRIVATE).contains("fixture.pid"))
        PetStore.forgetForTests()
        val ctx = context
        val egg = checkNotNull(read(ctx, START).world)
        assertTrue(PetStore.rename(ctx, egg.id, "Aurora", START))
        assertTrue(PetStore.hatch(ctx, egg.id, checkNotNull(egg.hatchAt)))
        assertTrue(ctx.prefs.edit().putString("fixture.id", egg.id.toString()).putInt("fixture.pid", Process.myPid()).commit())
    }

    @Test fun recoverBirthInAnotherProcess() {
        requireIsolatedEmulator()
        val ctx = context
        try {
            val pid = ctx.prefs.getInt("fixture.pid", -1)
            assertTrue(pid > 0 && pid != Process.myPid())
            val id = UUID.fromString(ctx.prefs.getString("fixture.id", ""))
            val now = START + rehearsal.incubationMs
            val before = read(ctx, now)
            assertEquals("Aurora", before.life.name)
            assertEquals(now, before.life.bornAt)
            assertEquals(id, before.world?.id)
            assertEquals(PetGrowthStage.HATCHLING, before.world?.stage)
            assertFalse(PetStore.hatch(ctx, id, now + 1))
            assertEquals(1L, PetStore.state.value.life.generation)
        } finally {
            target.deleteSharedPreferences(file)
        }
    }
}
