package ai.tama.pet

import io.github.nanomuse.pet.PetNeeds
import io.github.nanomuse.pet.PetStage
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random

/** The painted rooms have no geometry. These conservative floor bands stop before the props. */
internal enum class HabitatFloor(
    val left: Float, val right: Float, val back: Float, val front: Float,
    val nook: Float, val landmark: Float, private val prop: HabitatProp? = null,
) {
    ATELIER(.29f, .75f, .80f, .94f, .40f, .72f, HabitatProp(.67f, .90f, .30f, .76f)),
    BEACH(.28f, .75f, .82f, .95f, .35f, .73f, HabitatProp(.60f, .97f, .49f, .78f)),
    FALLS(.30f, .75f, .84f, .95f, .42f, .64f, HabitatProp(.59f, .83f, .28f, .77f)),
    LAB(.28f, .75f, .81f, .94f, .39f, .73f, HabitatProp(.60f, .92f, .27f, .73f)),
    NIGHT(.29f, .75f, .83f, .95f, .41f, .67f, HabitatProp(.43f, .78f, .60f, .78f)),
    PHOTO(.27f, .75f, .83f, .95f, .40f, .69f);

    fun depth(y: Float): Float = ((y - back) / (front - back)).coerceIn(0f, 1f)
    fun y(depth: Float): Float = back + (front - back) * depth

    /** Map a tap into the built-in painting, which is center-cropped by the scene. */
    fun hitsLandmark(x: Float, y: Float, viewportRatio: Float): Boolean {
        val hotspot = prop ?: return false
        val width = minOf(1f, viewportRatio / ART_RATIO)
        val height = minOf(1f, ART_RATIO / viewportRatio)
        return hotspot.contains(.5f + (x - .5f) * width, .5f + (y - .5f) * height)
    }

    companion object {
        private const val ART_RATIO = 1400f / 600f
        fun forRoom(room: HabitatRoom): HabitatFloor = when (room) {
            HabitatRoom.ATELIER -> ATELIER
            HabitatRoom.BEACH -> BEACH
            HabitatRoom.FALLS -> FALLS
            HabitatRoom.LAB -> LAB
            HabitatRoom.NIGHT -> NIGHT
            HabitatRoom.PHOTO -> PHOTO
        }
    }
}

private class HabitatProp(val left: Float, val right: Float, val top: Float, val bottom: Float) {
    fun contains(x: Float, y: Float) = x >= left && x <= right && y >= top && y <= bottom
}

internal enum class HabitatBeat { GREET, OBSERVE, TRAVEL, INVESTIGATE, REST, SEATED, PLAY, AFFECTION, BATH, AGENT }
internal enum class HabitatCue { TOUCH, CARESS, PLACE }

/** Mutable render data, confined to the UI thread. No per-tick object or path creation. */
internal class HabitatBlocking {
    var x = .55f
    var y = .91f
    var scale = 1f
    var beat = HabitatBeat.GREET
    var cueX = .55f
    var cueY = .91f
    var cueOpacity = 0f
    var cue = HabitatCue.PLACE
    var destinationX = x
    var destinationY = y
    var travelId = 0
    var seat = 0f
}

/**
 * Room choreography: destinations and projected root only. PipWalk owns the contacts.
 * Decisions are local and disposable; they cannot award XP, update needs or perform an action.
 */
internal class HabitatChoreography(seed: Long) {
    val blocking = HabitatBlocking()
    private val random = Random(seed)
    private var floor = HabitatFloor.ATELIER
    private var time = 0L
    private var depth = .70f
    private var next = 1_450L
    private var previousPose: PipPose? = null
    private var x0 = blocking.x
    private var z0 = depth
    private var x1 = blocking.x
    private var z1 = depth
    private var started = 0L
    private var duration = 1L
    private var finish = HabitatBeat.OBSERVE
    private var roaming = 0
    private var cueAt = -2_000L
    private var pending = false
    private var bath = false
    private var pendingX = 0f
    private var pendingY = 0f
    private var touched = false
    private var stroked = false
    // Independent rotation of short seated visits, not a loop of the whole clip.
    private val restTiming = Random(seed xor 0x5EA7L)
    private var sitAgain = restTiming.nextLong(6_700L, 10_200L)
    private var sitStarted = 0L

    fun enter() {
        blocking.beat = HabitatBeat.GREET
        next = time + 1_350L
        park()
    }

    fun park() {
        pending = false
        touched = false
        stroked = false
        bath = false
        blocking.cueOpacity = 0f
        blocking.seat = 0f
        cueAt = time - 2_000L
    }

    fun interruptPreviewVisit() {
        park()
        stop(HabitatBeat.OBSERVE, 1_050L)
    }

    fun invite(x: Float, y: Float) {
        if (!x.isFinite() || !y.isFinite()) return
        pendingX = x
        pendingY = y
        pending = true
    }

    fun touch(stroke: Boolean) {
        touched = true
        stroked = stroked || stroke
    }

    fun bathe() { bath = true }

    fun step(
        elapsedMs: Long, room: HabitatFloor, stage: PetStage, pose: PipPose, needs: PetNeeds,
        curiosity: Int, requestedOnly: Boolean = false,
    ) {
        time += elapsedMs.coerceIn(1L, 80L)
        if (room != floor) {
            floor = room
            blocking.x = blocking.x.coerceIn(room.left, room.right)
            stop(HabitatBeat.OBSERVE, 850L)
            park()
        }
        val enteringRest = previousPose?.resting == false && pose.resting
        previousPose = pose
        val hasTouch = touched
        val wasStroke = stroked
        val hasInvite = pending
        val hasBath = bath
        bath = false
        touched = false
        stroked = false
        pending = false
        when {
            !pose.resting -> {
                // Existing attention/success/error frames take priority over every room action.
                stop(HabitatBeat.AGENT, 1_000L)
                cueAt = time - 2_000L
            }
            enteringRest -> stop(HabitatBeat.OBSERVE, 1_050L)
            hasBath -> {
                stop(HabitatBeat.BATH, 1_550L)
                cueAt = time - 2_000L
            }
            blocking.beat == HabitatBeat.BATH && time < next -> Unit
            pose == PipPose.DOZING -> stop(HabitatBeat.REST, 1_100L)
            pose == PipPose.DROWSY && blocking.beat == HabitatBeat.SEATED -> choose(stage, pose, needs, curiosity)
            hasTouch -> {
                stop(if (wasStroke) HabitatBeat.AFFECTION else HabitatBeat.GREET, 1_400L)
                cue(if (wasStroke) HabitatCue.CARESS else HabitatCue.TOUCH, blocking.x, floor.y(depth))
            }
            hasInvite && needs.energy >= PetNeeds.CONTENT_THRESHOLD -> {
                val x = pendingX.coerceIn(floor.left, floor.right)
                val z = floor.depth(pendingY)
                cue(HabitatCue.PLACE, x, floor.y(z))
                travel(x, z, HabitatBeat.INVESTIGATE, stage, requestedOnly)
            }
            blocking.beat == HabitatBeat.TRAVEL -> {
                val t = ((time - started).toFloat() / duration).coerceIn(0f, 1f)
                val eased = PipMotion.smooth(t)
                blocking.x = x0 + (x1 - x0) * eased
                depth = z0 + (z1 - z0) * eased
                if (t >= 1f) {
                    stop(finish, dwell(finish, stage))
                    if (finish == HabitatBeat.PLAY || finish == HabitatBeat.INVESTIGATE) {
                        cue(HabitatCue.PLACE, blocking.x, floor.y(depth))
                    }
                }
            }
            !requestedOnly && time >= next -> choose(stage, pose, needs, curiosity.coerceIn(0, 100))
        }
        blocking.seat = if (blocking.beat == HabitatBeat.SEATED) {
            PipApprovedBeats.seat(time - sitStarted, next - time)
        } else 0f
        blocking.y = floor.y(depth)
        blocking.scale = .87f + .17f * depth
        val cueLength = if (blocking.cue == HabitatCue.CARESS) 1_150f else 720f
        blocking.cueOpacity = (1f - (time - cueAt) / cueLength).coerceIn(0f, 1f)
    }

    private fun choose(stage: PetStage, pose: PipPose, needs: PetNeeds, curiosity: Int) {
        if (pose.tired) {
            if (blocking.beat != HabitatBeat.REST && abs(blocking.x - floor.nook) > .035f) {
                travel(floor.nook, .78f, HabitatBeat.REST, stage)
            } else {
                stop(HabitatBeat.REST, random.nextLong(3_900L, 6_500L))
            }
            return
        }
        if (time >= sitAgain && needs.energy >= PetNeeds.CONTENT_THRESHOLD) {
            sitStarted = time
            val wait = restTiming.nextLong(2_850L, 4_150L)
            sitAgain = time + wait + restTiming.nextLong(9_000L, 17_000L)
            stop(HabitatBeat.SEATED, wait)
            return
        }
        roaming++
        when {
            pose == PipPose.SUBDUED -> {
                val nextX = if (abs(blocking.x - floor.nook) < .05f) floor.nook + .12f else floor.nook
                travel(nextX, .74f, HabitatBeat.REST, stage)
            }
            stage.ordinal >= PetStage.COMPANION.ordinal && needs.mood >= 72 && needs.energy >= 70 && roaming % 5 == 0 -> {
                // A short visit to the front edge, then a pause to attend to the viewer.
                travel(if (needs.bond >= 70) .54f else .61f, .97f, HabitatBeat.PLAY, stage)
            }
            curiosity >= 42 && roaming % 3 == 1 -> travel(floor.landmark, .19f, HabitatBeat.INVESTIGATE, stage)
            needs.bond >= 65 && roaming % 4 == 2 -> travel(.48f, .90f, HabitatBeat.OBSERVE, stage)
            else -> {
                // Do not repeatedly choose a target under the feet. The early stages prefer shorter visits.
                val direction = if (blocking.x > (floor.left + floor.right) * .5f) -1f else 1f
                val span = (.13f + stage.ordinal * .027f) * (.83f + random.nextFloat() * .34f)
                travel(blocking.x + direction * span, .28f + random.nextFloat() * .62f, HabitatBeat.OBSERVE, stage)
            }
        }
    }

    private fun dwell(beat: HabitatBeat, stage: PetStage): Long = when (beat) {
        HabitatBeat.INVESTIGATE -> random.nextLong(1_400L, 2_650L)
        HabitatBeat.REST -> random.nextLong(3_900L, 5_700L)
        HabitatBeat.PLAY -> 1_050L
        else -> random.nextLong(850L, 1_950L) + if (stage == PetStage.AWAKENING) 420L else 0L
    }

    private fun travel(target: Float, targetDepth: Float, end: HabitatBeat, stage: PetStage, explicitPreview: Boolean = false) {
        x0 = blocking.x
        z0 = depth
        x1 = target.coerceIn(floor.left, floor.right)
        z1 = targetDepth.coerceIn(0f, 1f)
        // The stage limits the length, not the art or animation attached to that stage.
        if (!explicitPreview && stage == PetStage.AWAKENING) x1 = x0 + (x1 - x0).coerceIn(-.17f, .17f)
        val distance = hypot(x1 - x0, (z1 - z0) * (floor.front - floor.back))
        if (distance < .023f) {
            stop(end, dwell(end, stage))
            return
        }
        duration = (680L + (distance * 4_800f).toLong()).coerceAtMost(2_600L)
        if (end == HabitatBeat.REST) duration += 500L
        // Anticipation: let the first paw lead while the body is still over its support.
        started = time + 140L
        blocking.destinationX = x1
        blocking.destinationY = floor.y(z1)
        blocking.travelId++
        finish = end
        blocking.beat = HabitatBeat.TRAVEL
    }

    private fun stop(beat: HabitatBeat, wait: Long) {
        blocking.beat = beat
        next = time + wait
    }

    private fun cue(kind: HabitatCue, x: Float, y: Float) {
        blocking.cue = kind
        cueAt = time
        blocking.cueX = x
        blocking.cueY = y
    }
}
