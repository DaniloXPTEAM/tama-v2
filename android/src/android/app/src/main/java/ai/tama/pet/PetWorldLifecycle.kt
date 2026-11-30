package ai.tama.pet

import io.github.nanomuse.pet.PetLife
import io.github.nanomuse.pet.PetStage
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.flow.StateFlow

/** Biological growth is independent of XP and of the six existing presentation assets. */
enum class PetGrowthStage { EGG, HATCHLING, JUVENILE, ADULT }
enum class PetWorldSpecies { PIP_DRAGON }
enum class PetWorldRarity { COMMON }
enum class PetWorldSex { MALE, FEMALE }
enum class PetWorldTrait { AFFECTIONATE, CURIOUS, SHY, PLAYFUL, TEMPERAMENTAL }
enum class PetWorldElement { FIRE, ICE, LIGHTNING, EARTH, NATURE, LIGHT, SHADOW }

/** Test Habitat metadata. Name, birth/death dates, XP and the existing needs remain in PetStore. */
data class PetWorldCreature internal constructor(
    val id: UUID,
    val generation: Long,
    val stage: PetGrowthStage?, // A living legacy pet's biological stage is unresolved until its map is approved.
    val species: PetWorldSpecies,
    val rarity: PetWorldRarity,
    val sex: PetWorldSex,
    val trait: PetWorldTrait,
    val element: PetWorldElement?,
    val cleanSince: Long,
    val hatchAt: Long? = null,
    val noticeAt: Long? = null,
) {
    fun cleanliness(now: Long): Int = PetWorldLifecycle.cleanliness(cleanSince, now)
    fun awaitingBirthNotice(now: Long): Boolean = noticeAt != null && hatchAt != null && now in noticeAt until hatchAt
    fun readyToHatch(now: Long): Boolean = hatchAt != null && now >= hatchAt
    fun ageMs(life: PetLife, now: Long): Long = if (stage == PetGrowthStage.EGG) 0L
        else ((life.deathAt ?: now) - life.bornAt).coerceAtLeast(0L)
}

/** Explicit policy, with no defaults. Until approved, only an isolated instrumentation fixture supplies one. */
internal data class PetWorldTiming(
    val incubationMs: Long,
    val noticeLeadMs: Long,
    val juvenileAgeMs: Long,
    val adultAgeMs: Long,
    val unfedDeathMs: Long,
    val memorialMs: Long,
) {
    init {
        require(incubationMs > 0 && noticeLeadMs in 1..incubationMs)
        require(juvenileAgeMs > 0 && adultAgeMs > juvenileAgeMs && unfedDeathMs > 0 && memorialMs >= 0)
    }

    fun deathAt(lastFedAt: Long): Long = PetWorldLifecycle.after(lastFedAt, unfedDeathMs)
    fun memorialEndsAt(deathAt: Long): Long = PetWorldLifecycle.after(deathAt, memorialMs)
}

/** Implemented only in androidTest. There is no menu, intent or persisted switch for this clock policy. */
internal interface PetWorldRehearsal {
    val worldTiming: PetWorldTiming
    val worldClock: StateFlow<Long>? get() = null
}

internal object PetWorldLifecycle {
    private const val MAX_HYGIENE_MILLI = 100_000L
    private const val HYGIENE_LOSS_MILLI_PER_MINUTE = 16L

    /** Port of DigiBuddy PetService elapsed-minutes loss and MainActivity.cleanPet's reset to 100.
     * The timestamp avoids rounding away decay on repeated loads. In TAMA, dirt never causes death.
     */
    fun cleanliness(since: Long, now: Long): Int {
        val minutes = ((now.coerceAtLeast(0L) - since.coerceAtLeast(0L)) / 60_000L).coerceIn(0L, 6_250L)
        val milli = MAX_HYGIENE_MILLI - HYGIENE_LOSS_MILLI_PER_MINUTE * minutes
        return ((milli + 999L) / 1_000L).toInt()
    }

    fun candidateStage(stage: PetStage): PetGrowthStage = when (stage) {
        PetStage.AWAKENING, PetStage.DISCOVERY -> PetGrowthStage.HATCHLING
        PetStage.LEARNING, PetStage.COMPANION -> PetGrowthStage.JUVENILE
        PetStage.EXPLORER, PetStage.EVOLVED -> PetGrowthStage.ADULT
    }

    // Port of the separately persisted UUID and initial traits in EvoIdentity.create. Keep only
    // this game's two sexes and five behaviour traits; a seed fixes an ID's draw on repetition.
    fun create(generation: Long, stage: PetGrowthStage?, now: Long, id: UUID = UUID.randomUUID()): PetWorldCreature {
        val rng = Random(id.mostSignificantBits xor id.leastSignificantBits)
        val sex = PetWorldSex.entries[rng.nextInt(PetWorldSex.entries.size)]
        val trait = PetWorldTrait.entries[rng.nextInt(PetWorldTrait.entries.size)]
        // Only metadata, not an alternate species or a recoloured profile avatar. The spread is a rehearsal only.
        val element = if (stage == PetGrowthStage.EGG) PetWorldElement.entries[rng.nextInt(PetWorldElement.entries.size)] else null
        return PetWorldCreature(id, generation, stage, PetWorldSpecies.PIP_DRAGON, PetWorldRarity.COMMON, sex, trait, element, now)
    }

    /** Port of companion beginIncubation/maybeHatchPet: persist the choice and deadline at creation,
     * then consume the egg once, at or after that deadline. No fallback to a fresh deadline on load.
     */
    fun egg(generation: Long, now: Long, timing: PetWorldTiming, id: UUID = UUID.randomUUID()): PetWorldCreature {
        val deadline = after(now, timing.incubationMs)
        return create(generation, PetGrowthStage.EGG, now, id).copy(
            hatchAt = deadline, noticeAt = maxOf(now, deadline - timing.noticeLeadMs),
        )
    }

    fun hatch(creature: PetWorldCreature, now: Long): PetWorldCreature {
        if (creature.stage != PetGrowthStage.EGG || now < requireNotNull(creature.hatchAt)) return creature
        return creature.copy(stage = PetGrowthStage.HATCHLING, hatchAt = null, noticeAt = null, cleanSince = now)
    }

    fun grow(creature: PetWorldCreature, life: PetLife, now: Long, timing: PetWorldTiming): PetWorldCreature {
        val previous = creature.stage ?: return creature
        if (previous == PetGrowthStage.EGG) return creature
        val age = creature.ageMs(life, now)
        val target = when {
            age >= timing.adultAgeMs -> PetGrowthStage.ADULT
            age >= timing.juvenileAgeMs -> PetGrowthStage.JUVENILE
            else -> PetGrowthStage.HATCHLING
        }
        return if (target > previous) creature.copy(stage = target) else creature
    }

    fun validName(input: String): String? = input.trim().takeIf {
        it.isNotBlank() && it.codePointCount(0, it.length) <= 32 && it.none { c -> c.isISOControl() }
    }

    fun after(start: Long, durationMs: Long): Long = start + minOf(Long.MAX_VALUE - start, durationMs)
}

/** Additive version in the same SharedPreferences edit as the life record. No second database. */
internal object PetWorldCodec {
    fun encode(p: PetWorldCreature): String = listOf(
        1, p.id, p.generation, p.stage?.name.orEmpty(), p.species.name, p.rarity.name, p.sex.name, p.trait.name,
        p.element?.name.orEmpty(), p.cleanSince, p.hatchAt ?: -1L, p.noticeAt ?: -1L,
    ).joinToString("|")

    fun decode(raw: String?): PetWorldCreature? = runCatching {
        if (raw == null || raw.length > 384) return null
        val p = raw.split('|')
        require(p.size == 12 && p[0] == "1")
        val generation = p[2].toLong()
        val stage = p[3].takeIf { it.isNotEmpty() }?.let(PetGrowthStage::valueOf)
        val cleanSince = p[9].toLong()
        val hatch = p[10].toLong()
        val notice = p[11].toLong()
        require(generation >= 1L && cleanSince >= 0L)
        if (stage == PetGrowthStage.EGG) require(notice >= cleanSince && hatch >= notice)
        else require(hatch == -1L && notice == -1L)
        PetWorldCreature(UUID.fromString(p[1]), generation, stage, PetWorldSpecies.valueOf(p[4]), PetWorldRarity.valueOf(p[5]),
            PetWorldSex.valueOf(p[6]), PetWorldTrait.valueOf(p[7]), p[8].takeIf { it.isNotEmpty() }?.let(PetWorldElement::valueOf),
            cleanSince, hatch.takeIf { it >= 0L },
            notice.takeIf { it >= 0L })
    }.getOrNull()
}

/** An additive visual reaction preference, never a need, reward or condition of survival. */
internal object PetWorldReactions {
    fun curiosity(stored: Int, trait: PetWorldTrait?): Int = (stored + when (trait) {
        PetWorldTrait.CURIOUS -> 18
        PetWorldTrait.PLAYFUL -> 10
        PetWorldTrait.SHY -> -15
        else -> 0
    }).coerceIn(0, 100)
}
