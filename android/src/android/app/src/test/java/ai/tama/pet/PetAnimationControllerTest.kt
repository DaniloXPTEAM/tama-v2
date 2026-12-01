package ai.tama.pet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PetAnimationControllerTest {
    private val pane = Any()
    private fun controller(vararg media: PetClip) = PetAnimationController(media.toSet()).apply {
        attach(pane, PetClip.IDLE)
    }

    @Test fun actionPlaysOnceThenReturnsToTheCurrentAmbientClip() {
        val c = controller(PetClip.IDLE, PetClip.EAT, PetClip.SLEEP)
        val idle = c.playback.value
        c.attach(pane, PetClip.IDLE) // recomposition does not restart the decoder
        assertEquals(idle, c.playback.value)
        assertTrue(c.offer(PetClip.EAT))
        val eating = checkNotNull(c.playback.value)
        c.ambient(pane, PetClip.SLEEP)
        assertEquals(eating, c.playback.value)
        assertFalse(c.offer(PetClip.EAT))
        c.finished(eating)
        assertEquals(PetClip.SLEEP, c.playback.value?.clip)
        c.finished(eating) // late decoder callback must not stop rest
        assertEquals(PetClip.SLEEP, c.playback.value?.clip)
    }

    @Test fun queueHasOneSlotAndCareDisplacesAGestureNotTheCurrentAction() {
        val c = controller(PetClip.IDLE, PetClip.EAT, PetClip.HOP, PetClip.BATH, PetClip.PET)
        assertTrue(c.offer(PetClip.EAT))
        val eating = checkNotNull(c.playback.value)
        assertTrue(c.offer(PetClip.HOP))
        assertTrue(c.offer(PetClip.BATH))
        assertFalse(c.offer(PetClip.PET))
        assertEquals(eating, c.playback.value)
        c.finished(eating)
        assertEquals(PetClip.BATH, c.playback.value?.clip)
        c.finished(checkNotNull(c.playback.value))
        assertEquals(PetClip.IDLE, c.playback.value?.clip)
    }

    @Test fun hiddenOrReducedMotionDiscardsEventsAndDoesNotReplayOnReturn() {
        val c = controller(PetClip.IDLE, PetClip.HOP, PetClip.EAT)
        assertTrue(c.offer(PetClip.HOP))
        val jump = checkNotNull(c.playback.value)
        assertTrue(c.offer(PetClip.EAT))
        c.detach(pane)
        assertNull(c.playback.value)
        assertFalse(c.offer(PetClip.EAT))
        c.attach(pane, PetClip.IDLE)
        val idle = checkNotNull(c.playback.value)
        assertNotEquals(jump.token, idle.token)
        c.finished(jump)
        assertEquals(idle, c.playback.value)
    }

    @Test fun hatchTakesPriorityAndIsNeverReplayedForTheSameEgg() {
        val c = controller(PetClip.EGG_IDLE, PetClip.EGG_WOBBLE_LEFT, PetClip.EGG_HATCH)
        c.ambient(pane, PetClip.EGG_IDLE)
        assertTrue(c.offer(PetClip.EGG_WOBBLE_LEFT))
        assertTrue(c.afterHatchCommitted()) // UI calls this only after persisting birth
        assertEquals(PetClip.EGG_HATCH, c.playback.value?.clip)
        assertFalse(c.offer(PetClip.EGG_WOBBLE_LEFT))
        assertEquals(PetClip.EGG_HATCH, c.detach(pane))
        c.attach(pane, PetClip.EGG_IDLE)
        assertFalse(c.afterHatchCommitted())
        assertNull(c.playback.value)
    }

    @Test fun newPaneReportsAnInterruptedBirthBeforeTheOldPaneDisposes() {
        val c = controller(PetClip.EGG_IDLE, PetClip.EGG_HATCH)
        c.ambient(pane, PetClip.EGG_IDLE)
        assertTrue(c.afterHatchCommitted())
        val hatch = checkNotNull(c.playback.value)
        val fullscreen = Any()
        // The new actor may attach before Compose disposes the old one.
        assertEquals(PetClip.EGG_HATCH, c.attach(fullscreen, PetClip.EGG_IDLE))
        assertNull(c.detach(pane))
        assertFalse(c.finished(hatch))
        assertNull(c.attach(fullscreen, PetClip.EGG_IDLE))
        assertNull(c.playback.value)
        assertFalse(c.afterHatchCommitted())
    }

    @Test fun eachIdleVariationIsDistinctAndReturnsToTheSameEggLoop() {
        val c = controller(PetClip.EGG_IDLE, PetClip.EGG_WOBBLE_LEFT, PetClip.EGG_WOBBLE_RIGHT, PetClip.EGG_HOP)
        c.ambient(pane, PetClip.EGG_IDLE)
        val gestures = listOf(PetClip.EGG_WOBBLE_LEFT, PetClip.EGG_WOBBLE_RIGHT, PetClip.EGG_HOP)
        for ((i, clip) in gestures.withIndex()) {
            val waiting = checkNotNull(c.playback.value)
            assertTrue(c.vary(waiting, i))
            val varied = checkNotNull(c.playback.value)
            assertEquals(clip, varied.clip)
            assertFalse(c.vary(waiting, i))
            assertTrue(c.finished(varied))
            assertEquals(PetClip.EGG_IDLE, c.playback.value?.clip)
        }
    }

    @Test fun delayedAutonomyCannotInterruptCareOrWakeASleeper() {
        val c = controller(PetClip.IDLE, PetClip.BLINK, PetClip.SLEEP, PetClip.EAT)
        val idle = checkNotNull(c.playback.value)
        assertTrue(c.offer(PetClip.EAT))
        assertFalse(c.vary(idle, 0))
        c.ambient(pane, PetClip.SLEEP)
        assertEquals(PetClip.EAT, c.playback.value?.clip)
        c.finished(checkNotNull(c.playback.value))
        val sleeping = checkNotNull(c.playback.value)
        assertEquals(PetClip.SLEEP, sleeping.clip)
        assertFalse(c.vary(sleeping, 0))
        assertEquals(sleeping, c.playback.value)
    }

    @Test fun committedHatchFinishesWithoutRevertingToEggOrRepeating() {
        val c = controller(PetClip.EGG_IDLE, PetClip.EGG_HATCH)
        assertFalse(c.afterHatchCommitted()) // wrong ambient actor
        c.ambient(pane, PetClip.EGG_IDLE)
        assertTrue(c.afterHatchCommitted())
        assertTrue(c.finished(checkNotNull(c.playback.value)))
        assertNull(c.playback.value)
        assertFalse(c.afterHatchCommitted())
    }

    @Test fun noClipOrDecoderFailureDoesNotInventAnimationOrRetryLoop() {
        val c = controller(PetClip.IDLE, PetClip.BATH)
        assertFalse(c.offer(PetClip.EAT))
        val idle = checkNotNull(c.playback.value)
        c.finished(idle, failed = true)
        assertNull(c.playback.value)
        c.ambient(pane, PetClip.SLEEP)
        assertNull(c.playback.value)
        assertTrue(c.offer(PetClip.BATH))
        c.finished(checkNotNull(c.playback.value), failed = true)
        assertFalse(c.offer(PetClip.BATH))
        assertNull(c.playback.value)
    }

    @Test fun onlyTheVisibleOwnerCanFinishOrDetachAndNoAmbientDuplicate() {
        val c = controller(PetClip.IDLE, PetClip.HOP)
        assertTrue(c.offer(PetClip.HOP))
        val compact = checkNotNull(c.playback.value)
        val fullscreen = Any()
        c.attach(fullscreen, PetClip.IDLE)
        val idle = checkNotNull(c.playback.value)
        c.detach(pane)
        assertFalse(c.finished(compact))
        assertEquals(fullscreen, idle.owner)
        c.finished(idle) // spurious completion on a running loop
        assertEquals(idle, c.playback.value)
        c.detach(fullscreen)
        assertNull(c.playback.value)
    }
}
