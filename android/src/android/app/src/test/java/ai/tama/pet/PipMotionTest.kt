package ai.tama.pet

import io.github.nanomuse.pet.PetLive
import io.github.nanomuse.pet.PetNeeds
import io.github.nanomuse.pet.PetTurnOutcome
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PipMotionTest {
    @Test fun poseUsesNeedsUnlessThereIsARealLiveEvent() {
        val lowEnergy = PetNeeds(energy = 21, mood = 96)
        val resting = PetLive.Presence.RESTING
        assertEquals(PipPose.DOZING, PipPose.from(lowEnergy, 0L, resting))
        assertEquals(PipPose.DROWSY, PipPose.from(lowEnergy.copy(energy = 32), 0L, resting))
        assertEquals(PipPose.SUBDUED, PipPose.from(PetNeeds(satiety = 10), 0L, resting))
        assertEquals(PipPose.CONTENT, PipPose.from(PetNeeds(), 0L, resting))
        assertEquals(PipPose.WORKING, PipPose.from(lowEnergy, 0L, PetLive.Presence.WORKING))
        assertEquals(PipPose.WINCED, PipPose.from(lowEnergy, 0L, PetLive.Presence.WINCED))
        assertEquals(PipPose.PLEASED, PipPose.from(lowEnergy, 0L, PetLive.Presence.PLEASED))
        for (outcome in listOf(PetTurnOutcome.CANCELLED, PetTurnOutcome.UNKNOWN)) {
            assertNull(PetLive.afterglowFor(outcome))
            assertEquals(PipPose.DOZING, PipPose.from(lowEnergy, 0L, PetLive.presence(false, afterglow = PetLive.afterglowFor(outcome))))
        }
    }

    @Test fun calmUsesBriefNonPeriodicBlinksAndKeepsItsFeetDown() {
        fun blinks(seed: Long): List<Int> {
            val motion = PipMotion(seed)
            val instants = mutableListOf<Int>()
            var wasClosed = false
            var longestClosed = 0
            var closed = 0
            var lowStretch = 0f
            var highStretch = 0f
            repeat(2600) { tick ->
                motion.step(16L, PipPose.CONTENT, 80, 50)
                val closing = motion.blinkLid > .5f
                if (closing && !wasClosed) instants += tick
                closed = if (closing) closed + 1 else 0
                longestClosed = maxOf(closed, longestClosed)
                wasClosed = closing
                lowStretch = minOf(lowStretch, motion.frame.stretch)
                highStretch = maxOf(highStretch, motion.frame.stretch)
                assertEquals(0f, motion.frame.lift, 0f)
            }
            assertTrue(longestClosed * 16 < 210)
            assertTrue(highStretch - lowStretch > .024f)
            assertTrue(instants.size in 6..22)
            assertTrue(instants.zipWithNext { a, b -> b - a }.distinct().size >= 4)
            return instants
        }
        assertEquals(blinks(17), blinks(17))
        assertTrue(blinks(17) != blinks(34))
    }

    @Test fun touchAttendsToItsDirectionThenLetsGoWithoutAHop() {
        val motion = PipMotion(9)
        motion.step(1L, PipPose.CONTENT, 80, 50)
        motion.touch(-.8f, -.4f)
        repeat(12) { motion.step(33L, PipPose.CONTENT, 80, 50) }
        assertTrue(motion.frame.gazeX < -.55f)
        assertTrue(motion.frame.gazeY < -.25f)
        assertTrue(motion.frame.lid >= .38f)
        assertTrue(motion.frame.shift < -.02f)
        motion.touch(.9f, .3f)
        repeat(12) { motion.step(33L, PipPose.CONTENT, 80, 50) }
        assertTrue(motion.frame.gazeX > .58f)
        assertTrue(motion.frame.shift > .021f)
        repeat(44) { motion.step(33L, PipPose.CONTENT, 80, 50) }
        assertTrue(abs(motion.frame.shift) < .004f)
        assertEquals(0f, motion.frame.lift, 0f)
    }

    @Test fun aPipTapLooksUpWhileCaressClosesTheEyesAndNuzzles() {
        val tap = PipMotion(12)
        val caress = PipMotion(12)
        tap.touch(-.72f, -.4f, PipGesture.TAP)
        caress.touch(-.72f, -.4f, PipGesture.CARESS)
        repeat(20) {
            tap.step(16, PipPose.CONTENT, 80, 55)
            caress.step(16, PipPose.CONTENT, 80, 55)
        }
        assertTrue(tap.frame.headY < -.017f && tap.frame.lid < .15f)
        assertTrue(caress.frame.headY > .018f && caress.frame.lid > .79f)
        assertTrue(tap.frame.stretch - caress.frame.stretch > .029f)
        assertEquals(0f, tap.frame.lift, 0f)
        assertEquals(0f, caress.frame.lift, 0f)
        repeat(70) { caress.step(16, PipPose.WORKING, 80, 55) }
        assertTrue(caress.frame.lid < .2f)
    }

    @Test fun lowEnergyYawnsOnceThenDozesWithSlowerBreathing() {
        val sleeping = PipMotion(12)
        var maxYawn = 0f
        repeat(110) {
            sleeping.step(32L, PipPose.DOZING, 50, 40)
            maxYawn = maxOf(maxYawn, sleeping.frame.yawn)
            assertEquals(0f, sleeping.frame.lift, 0f)
        }
        assertTrue(maxYawn > .90f)
        assertTrue(sleeping.frame.lid > .88f)
        repeat(160) {
            sleeping.step(32L, PipPose.DOZING, 50, 40)
            assertEquals(0f, sleeping.frame.yawn, 0f)
        }
        sleeping.touch(.8f, -.4f)
        repeat(12) { sleeping.step(33L, PipPose.DOZING, 50, 40) }
        assertTrue(sleeping.frame.lid < .48f)
        assertEquals(0f, sleeping.frame.lift, 0f)
    }

    @Test fun confirmedSuccessHasOneTakeoffLandingAndRecoveryWhileErrorAndStopDoNotCelebrate() {
        val motion = PipMotion(42)
        repeat(20) { motion.step(33L, PipPose.WORKING, 65, 53) }
        assertTrue(motion.frame.headX > .006f)
        repeat(3) { // A pleased expression without an event does not trigger the hop.
            motion.step(33L, PipPose.PLEASED, 65, 53)
            assertEquals(0f, motion.frame.lift, 0f)
        }
        motion.confirmSuccess()
        var hops = 0
        var wasUp = false
        var phases = ""
        repeat(110) {
            motion.step(24L, PipPose.PLEASED, 65, 53)
            val frame = motion.frame
            val up = frame.lift > 0f
            if (up && !wasUp) hops++
            wasUp = up
            val phase = when {
                up -> "A"
                frame.crouch > .20f -> "C"
                else -> "_"
            }
            if (!phases.endsWith(phase)) phases += phase
        }
        assertEquals(1, hops)
        assertTrue("compress, fly, land and settle: $phases", Regex("_C_?A_?C_").matches(phases))
        assertEquals(0f, motion.frame.lift, 0f)
        assertEquals(0f, motion.frame.crouch, 0f)
        repeat(20) {
            motion.step(33L, PipPose.WINCED, 65, 53)
            assertTrue(motion.frame.lift <= 0f)
        }
        assertTrue(motion.frame.headY > .013f)
        motion.step(33L, PipPose.WORKING, 65, 53)
        repeat(60) {
            motion.step(33L, PipPose.CONTENT, 65, 53)
            assertEquals(0f, motion.frame.lift, 0f)
        }
    }

    @Test fun parkingExpiryAndTirednessDoNotQueueHopsOrRepeatThemOnReturn() {
        val motion = PipMotion(51)
        fun step(grounded: Boolean, energetic: Boolean = true) {
            motion.step(33L, PipPose.PLEASED, 80, 55, grounded = grounded, hasEnergy = energetic)
        }
        fun staysOnFloor(grounded: Boolean, energetic: Boolean = true) = repeat(45) {
            step(grounded, energetic)
            assertEquals(0f, motion.frame.lift, 0f)
        }
        motion.confirmSuccess()
        staysOnFloor(false)
        staysOnFloor(true) // feet set down only after the fresh result window
        motion.confirmSuccess()
        staysOnFloor(true, energetic = false)
        staysOnFloor(true) // regaining energy is not a new result
        motion.confirmSuccess()
        repeat(13) { step(true) }
        assertTrue(motion.frame.lift > 0f)
        motion.park()
        staysOnFloor(true)
        motion.confirmSuccess()
        motion.cancelCelebration()
        staysOnFloor(true)
    }

    @Test fun sittingUsesASoftBlendAndGivesWayToAttentionAndSleep() {
        val motion = PipMotion(45)
        repeat(40) { motion.step(33L, PipPose.CONTENT, 80, 70, seat = 1f) }
        assertTrue(motion.frame.seat > .99f)
        assertEquals(0f, motion.frame.lift, 0f)
        motion.touch(-.7f, -.4f, PipGesture.TAP)
        repeat(10) { motion.step(33L, PipPose.CONTENT, 80, 70) }
        assertEquals(PipGesture.TAP, motion.gesturePlaying)
        assertTrue(motion.frame.headY < -.012f)
        repeat(35) { motion.step(33L, PipPose.WORKING, 80, 70, seat = 1f) }
        assertEquals(0f, motion.frame.seat, 0f)
        assertEquals(null, motion.gesturePlaying)
        repeat(35) { motion.step(33L, PipPose.DOZING, 80, 70, seat = 1f) }
        assertEquals(0f, motion.frame.seat, 0f)
    }

    @Test fun returningRaisesTheHeadButDoesNotInventAnOutcome() {
        val motion = PipMotion(22)
        motion.enter()
        repeat(16) { motion.step(33L, PipPose.CALM, 80, 50) }
        assertTrue(motion.frame.headY < -.007f)
        assertEquals(0f, motion.frame.lift, 0f)
        repeat(42) { motion.step(33L, PipPose.CALM, 80, 50) }
        assertTrue(abs(motion.frame.headY) < .004f)
    }
}
