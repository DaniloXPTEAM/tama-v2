package ai.tama.pet

import io.github.nanomuse.pet.PetNeeds
import io.github.nanomuse.pet.PetStage
import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PipWalkTest {
    private val biped = listOf(PipFoot(-.101f, -.023f), PipFoot(.068f, 0f))
    private val quad = listOf(PipFoot(-.19f, -.036f), PipFoot(.095f, -.073f), PipFoot(.205f, -.038f), PipFoot(-.035f, 0f))
    private val floor = HabitatFloor.ATELIER
    private val view = PipProjection(550f, 310f, 206f)

    @Test fun diagonalTravelKeepsPlantedSolesInTheSameWorldPixelsThroughDepthChanges() {
        for (stage in listOf(PetStage.COMPANION, PetStage.EVOLVED)) for (target in listOf(.30f, .74f)) {
            val feet = if (stage == PetStage.EVOLVED) quad else biped
            val rig = PipWalk(feet)
            val room = HabitatChoreography(8)
            val loc = room.blocking
            fun step() {
                room.step(16L, floor, stage, PipPose.CONTENT, PetNeeds(), 70)
                rig.step(16L, view, floor, loc)
            }
            step()
            room.invite(target, floor.back)
            val lifts = IntArray(feet.size)
            var preStep = false
            var plantFrames = 0
            repeat(135) {
                val x = loc.x
                val y = loc.y
                val previous = rig.plants.map { Triple(it.x, it.y, it.active) }
                step()
                val moving = x != loc.x || y != loc.y
                if (moving) {
                    val supports = rig.plants.count { !it.active }
                    assertTrue(supports >= feet.size / 2)
                } else if (loc.beat == HabitatBeat.TRAVEL && rig.plants.any { it.air > .025f }) preStep = true
                for (i in feet.indices) {
                    val plant = rig.plants[i]
                    if (!previous[i].third && plant.active) lifts[i]++
                    if (moving && !previous[i].third && !plant.active) {
                        val px = loc.x * view.width + rig.x(i) * view.body * loc.scale
                        val py = loc.y * view.height + rig.y(i) * view.body * loc.scale
                        assertEquals(previous[i].first, px, .001f)
                        assertEquals(previous[i].second, py, .001f)
                        plantFrames++
                    }
                    assertTrue("${stage.name} leg $i exceeded projected reach at $it", abs(rig.x(i) - feet[i].x) < .19f)
                    assertTrue(plant.air in 0f..065f)
                }
            }
            assertTrue(preStep && plantFrames > 25 && lifts.all { it >= 2 })
            assertEquals(target, loc.x, .001f)
        }
    }

    @Test fun interruptionStopsTheBodyAndFinishesOrClosesOnlyMovingSoles() {
        val walk = PipWalk(biped)
        val room = HabitatChoreography(15)
        val location = room.blocking
        fun step(pose: PipPose) {
            room.step(16L, floor, PetStage.COMPANION, pose, PetNeeds(), 65)
            walk.step(16L, view, floor, location)
        }
        step(PipPose.CONTENT)
        room.invite(.30f, floor.back)
        repeat(43) { step(PipPose.CONTENT) }
        val x = location.x
        var active = false
        repeat(68) {
            val before = walk.plants.map { Triple(it.x, it.y, it.active) }
            step(PipPose.WORKING)
            assertEquals(x, location.x, 0f)
            for (i in biped.indices) {
                val p = walk.plants[i]
                if (p.active) active = true
                if (!p.active && !before[i].third) assertEquals(0f, hypot(p.x - before[i].first, p.y - before[i].second), 0f)
            }
        }
        assertTrue(active && walk.stopped)
        for (i in biped.indices) {
            assertEquals(0f, walk.lift(i), 0f)
            assertEquals(biped[i].x, walk.x(i), .0081f)
            assertEquals(biped[i].y, walk.y(i), .0081f)
        }
    }
}
