package ai.tama.pet

import io.github.nanomuse.pet.PetNeeds
import io.github.nanomuse.pet.PetStage
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HabitatChoreographyTest {
    @Test fun `awake Pip visits different places within each safe strip`() {
        for (floor in HabitatFloor.entries) for (stage in PetStage.entries) {
            val show = HabitatChoreography(41)
            show.enter()
            val beats = mutableSetOf<HabitatBeat>()
            var low = 1f
            var high = 0f
            var last = show.blocking.x
            repeat(2_000) {
                show.step(33, floor, stage, PipPose.CONTENT, PetNeeds(), 75)
                val actor = show.blocking
                assertTrue(actor.x in floor.left..floor.right && actor.y in floor.back..floor.front)
                assertTrue("position jumped between frames", abs(actor.x - last) < .025f)
                assertTrue(actor.scale in .87f..1.041f)
                low = minOf(low, actor.x)
                high = maxOf(high, actor.x)
                last = actor.x
                beats += actor.beat
            }
            assertTrue("$stage in $floor did not travel", high - low > (if (stage == PetStage.AWAKENING) .14f else .17f))
            assertTrue(HabitatBeat.TRAVEL in beats && HabitatBeat.INVESTIGATE in beats && HabitatBeat.OBSERVE in beats)
            assertEquals(stage >= PetStage.COMPANION, HabitatBeat.PLAY in beats)
        }
    }

    @Test fun `quiet seated visits vary and keep the root still until the rise`() {
        for (stage in PetStage.entries) {
            val show = HabitatChoreography(711)
            val starts = mutableListOf<Int>()
            var previous = HabitatBeat.GREET
            var wasSeated = 0f
            repeat(3_640) { tick ->
                val x = show.blocking.x
                val y = show.blocking.y
                show.step(33, HabitatFloor.ATELIER, stage, PipPose.CONTENT, PetNeeds(), 81)
                val current = show.blocking
                if (current.beat == HabitatBeat.SEATED) {
                    if (previous != HabitatBeat.SEATED) starts += tick
                    assertEquals(x, current.x, 0f)
                    assertEquals(y, current.y, 0f)
                    assertTrue(abs(current.seat - wasSeated) < .11f)
                } else {
                    assertEquals(0f, current.seat, 0f)
                    if (previous == HabitatBeat.SEATED) assertTrue(wasSeated < .03f)
                }
                previous = current.beat
                wasSeated = current.seat
            }
            assertTrue("$stage must sit more than once during a long awake visit", starts.size >= 4)
            assertTrue(starts.zipWithNext { a, b -> b - a }.distinct().size >= 3)
        }
    }

    @Test fun `tired Pip finds a nook and very low energy ends excursions`() {
        val show = HabitatChoreography(23)
        val floor = HabitatFloor.BEACH
        val low = PetNeeds(energy = 40)
        repeat(200) { show.step(33, floor, PetStage.LEARNING, PipPose.DROWSY, low, 100) }
        assertEquals(HabitatBeat.REST, show.blocking.beat)
        assertEquals(floor.nook, show.blocking.x, .01f)
        repeat(240) {
            show.invite(floor.right, floor.front)
            show.step(33, floor, PetStage.LEARNING, PipPose.DOZING, low.copy(energy = 21), 100)
            assertEquals(HabitatBeat.REST, show.blocking.beat)
            assertEquals(floor.nook, show.blocking.x, .01f)
        }
    }

    @Test fun `touch and strokes replace one activity while work clears pending invites`() {
        val show = HabitatChoreography(73)
        val floor = HabitatFloor.ATELIER
        val stage = PetStage.EXPLORER
        val needs = PetNeeds(bond = 85)
        fun step(pose: PipPose = PipPose.CONTENT) = show.step(33, floor, stage, pose, needs, 80)
        show.touch(false)
        step()
        assertEquals(HabitatBeat.GREET, show.blocking.beat)
        assertTrue(show.blocking.cueOpacity > .9f)
        assertEquals(HabitatCue.TOUCH, show.blocking.cue)
        show.touch(false)
        step()
        assertEquals(HabitatBeat.GREET, show.blocking.beat)
        assertEquals(HabitatCue.TOUCH, show.blocking.cue)
        show.touch(true)
        step()
        assertEquals(HabitatBeat.AFFECTION, show.blocking.beat)
        assertEquals(HabitatCue.CARESS, show.blocking.cue)
        show.invite(.97f, .95f)
        step()
        repeat(13) { step() }
        assertEquals(HabitatBeat.TRAVEL, show.blocking.beat)
        val pinned = show.blocking.x
        for (pose in listOf(PipPose.WORKING, PipPose.PLEASED, PipPose.WINCED, PipPose.WORKING)) {
            show.invite(.2f, .79f)
            show.touch(true)
            step(pose)
            assertEquals(HabitatBeat.AGENT, show.blocking.beat)
            assertEquals(pinned, show.blocking.x, 0f)
            assertEquals(0f, show.blocking.cueOpacity, 0f)
        }
        repeat(27) {
            // The transition after Cancel/Stop is a pause, not a queued invitation/play beat.
            step()
            assertEquals(HabitatBeat.OBSERVE, show.blocking.beat)
            assertEquals(pinned, show.blocking.x, 0f)
        }
    }

    @Test fun `the built-in monitor hotspot survives a different crop, not a photo swap`() {
        assertTrue(HabitatFloor.ATELIER.hitsLandmark(.80f, .55f, 2.34f))
        assertTrue(HabitatFloor.ATELIER.hitsLandmark(.91f, .55f, 1.56f))
        assertTrue(!HabitatFloor.ATELIER.hitsLandmark(.18f, .56f, 1.56f))
        assertTrue(!HabitatFloor.PHOTO.hitsLandmark(.91f, .55f, 1.56f))
    }

    @Test fun `bath takes the floor until the agent needs it`() {
        val show = HabitatChoreography(9)
        val floor = HabitatFloor.ATELIER
        show.bathe()
        show.step(33, floor, PetStage.LEARNING, PipPose.CONTENT, PetNeeds(), 80)
        assertEquals(HabitatBeat.BATH, show.blocking.beat)
        show.invite(.10f, .95f)
        show.touch(true)
        show.step(33, floor, PetStage.LEARNING, PipPose.CONTENT, PetNeeds(), 80)
        assertEquals(HabitatBeat.BATH, show.blocking.beat)
        show.step(33, floor, PetStage.LEARNING, PipPose.WORKING, PetNeeds(), 80)
        assertEquals(HabitatBeat.AGENT, show.blocking.beat)
    }

    @Test fun `entering again clears stale touch and taking a paused frame does not advance time`() {
        val show = HabitatChoreography(7)
        val floor = HabitatFloor.NIGHT
        show.invite(.9f, .9f)
        show.touch(true)
        show.enter()
        val frame = show.blocking
        repeat(20) { show.step(33, floor, PetStage.EVOLVED, PipPose.CONTENT, PetNeeds(), 71) }
        assertEquals(0f, frame.cueOpacity, 0f)
        val x = frame.x
        show.park()
        repeat(2_000) { assertEquals(x, show.blocking.x, 0f) }
    }
}
