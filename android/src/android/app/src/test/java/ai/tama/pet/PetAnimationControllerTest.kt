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
        c.finished(pane, eating.token)
        assertEquals(PetClip.SLEEP, c.playback.value?.clip)
        c.finished(pane, eating.token) // late decoder callback must not stop rest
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
        c.finished(pane, eating.token)
        assertEquals(PetClip.BATH, c.playback.value?.clip)
        c.finished(pane, checkNotNull(c.playback.value).token)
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
        c.finished(pane, jump.token)
        assertEquals(idle, c.playback.value)
    }

    @Test fun hatchTakesPriorityAndIsNeverReplayedForTheSameEgg() {
        val c = controller(PetClip.EGG_IDLE, PetClip.EGG_WOBBLE_LEFT, PetClip.EGG_HATCH)
        c.ambient(pane, PetClip.EGG_IDLE)
        assertTrue(c.offer(PetClip.EGG_WOBBLE_LEFT))
        assertTrue(c.offer(PetClip.EGG_HATCH)) // UI calls this only after persisting birth
        assertEquals(PetClip.EGG_HATCH, c.playback.value?.clip)
        assertFalse(c.offer(PetClip.EGG_WOBBLE_LEFT))
        c.detach(pane)
        c.attach(pane, PetClip.EGG_IDLE)
        assertFalse(c.offer(PetClip.EGG_HATCH))
        assertEquals(PetClip.EGG_IDLE, c.playback.value?.clip)
    }

    @Test fun noClipOrDecoderFailureDoesNotInventAnimationOrRetryLoop() {
        val c = controller(PetClip.IDLE, PetClip.BATH)
        assertFalse(c.offer(PetClip.EAT))
        val idle = checkNotNull(c.playback.value)
        c.finished(pane, idle.token, failed = true)
        assertNull(c.playback.value)
        c.ambient(pane, PetClip.SLEEP)
        assertNull(c.playback.value)
        assertTrue(c.offer(PetClip.BATH))
        c.finished(pane, checkNotNull(c.playback.value).token, failed = true)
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
        c.finished(pane, compact.token)
        c.finished(fullscreen, idle.token) // spurious completion on a running loop
        assertEquals(idle, c.playback.value)
        c.detach(fullscreen)
        assertNull(c.playback.value)
    }
}
