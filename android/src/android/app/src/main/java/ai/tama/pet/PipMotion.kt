package ai.tama.pet

import io.github.nanomuse.pet.PetLive
import io.github.nanomuse.pet.PetMood
import io.github.nanomuse.pet.PetNeeds
import kotlin.math.sin
import kotlin.random.Random

/** Presentation only. Derived again from the existing pet and confirmed task state on entry. */
internal enum class PipPose {
    CALM, CONTENT, SUBDUED, DROWSY, DOZING, WORKING, PLEASED, WINCED;

    val resting: Boolean get() = this != WORKING && this != PLEASED && this != WINCED
    val tired: Boolean get() = this == DROWSY || this == DOZING

    companion object {
        fun from(needs: PetNeeds, aloneHours: Long, presence: PetLive.Presence): PipPose = when (presence) {
            PetLive.Presence.WORKING -> WORKING
            PetLive.Presence.PLEASED -> PLEASED
            PetLive.Presence.WINCED -> WINCED
            PetLive.Presence.RESTING -> when {
                needs.energy < PetNeeds.NEEDY_THRESHOLD -> DOZING
                needs.energy < PetNeeds.CONTENT_THRESHOLD -> DROWSY
                else -> when (PetMood.of(needs, aloneHours = aloneHours)) {
                    PetMood.CONTENT -> CONTENT
                    PetMood.NEEDY, PetMood.GRUMPY -> SUBDUED
                    else -> CALM
                }
            }
        }
    }
}

internal enum class PipGesture { LEGACY, TAP, CARESS }

/** Pixels are calibrated by the renderer. Values here are independent of resolution and refresh rate. */
internal class PipFrame {
    var stretch = 0f
    var lift = 0f
    var shift = 0f
    var tilt = 0f
    var headX = 0f
    var headY = 0f
    var gazeX = 0f
    var gazeY = 0f
    var lid = 0f
    var yawn = 0f
    var wing = 0f
    var tail = 0f
    var seat = 0f
    var crouch = 0f
}

/**
 * One local clock per visible Pip. Outcomes change the posture; only blink/roam timing varies.
 * No storage, need writes, reward calls, or clocks tied to wall time. The view stops this clock
 * when covered, scrolled away, or paused. All frame storage is reused.
 */
internal class PipMotion(seed: Long) {
    val frame = PipFrame()
    private val variation = Random(seed)
    private var time = 0L
    private var poseAt = 0L
    private var pose: PipPose? = null
    private var phase = 0f
    private var blinkAt = variation.nextLong(750L, 1_650L)
    private var blinkLength = 175L
    private var doubleBlink = false
    private var roamAt = 1_800L
    private var roamX = 0f
    private var roamY = 0f
    private var touchAt = Long.MIN_VALUE / 2
    private var enterAt = Long.MIN_VALUE / 2
    private var gesture = PipGesture.LEGACY
    private var touchX = 0f
    private var touchY = 0f
    private var hopPendingAt = NO_EVENT
    private var hopAt = NO_EVENT
    var gesturePlaying: PipGesture? = null
        private set

    fun enter() { enterAt = time }

    fun touch(x: Float, y: Float, kind: PipGesture = PipGesture.LEGACY) {
        // Mashing the surface doesn't stack reactions or integrate extra movement.
        touchAt = time
        gesture = kind
        touchX = x.coerceIn(-1f, 1f)
        touchY = y.coerceIn(-1f, 1f)
    }

    fun clearTouch() {
        touchAt = NO_EVENT
        gesturePlaying = null
    }

    fun confirmSuccess() {
        cancelCelebration()
        hopPendingAt = time
    }

    fun cancelCelebration() {
        hopAt = NO_EVENT
        hopPendingAt = NO_EVENT
    }

    fun park() {
        clearTouch()
        cancelCelebration()
        frame.seat = 0f
        frame.crouch = 0f
        frame.lift = 0f
    }

    fun step(
        elapsed: Long, next: PipPose, bond: Int, curiosity: Int,
        seat: Float = 0f, grounded: Boolean = true, hasEnergy: Boolean = true, customAvatar: Boolean = false,
    ) {
        val dt = elapsed.coerceIn(1L, 80L)
        time += dt
        if (pose != next) {
            // A new task or outcome replaces, rather than layers over, a previous reaction.
            if (!next.resting) clearTouch()
            if (pose?.tired != true || !next.tired) poseAt = time
            pose = next
        }
        val age = time - poseAt
        val ease = (dt / 125f).coerceAtMost(1f)
        val tired = next.tired
        val sleeping = next == PipPose.DOZING
        val subdued = tired || next == PipPose.SUBDUED
        val working = next == PipPose.WORKING
        val warmth = bond.coerceIn(0, 100) / 100f
        val interest = curiosity.coerceIn(0, 100) / 100f

        val touchAge = time - touchAt
        val tap = when (gesture) {
            PipGesture.TAP -> envelope(touchAge, 860L, 85L, 570L)
            PipGesture.CARESS -> 0f
            PipGesture.LEGACY -> envelope(touchAge, if (tired) 1_460L else 1_230L, 140L, 520L)
        }
        val cuddle = if (next.resting && !sleeping) when (gesture) {
            PipGesture.CARESS -> envelope(touchAge, 1_540L, 240L, 530L)
            PipGesture.LEGACY -> envelope(touchAge - 185L, 680L, 155L, 295L)
            PipGesture.TAP -> 0f
        } else 0f
        val nuzzle = if (gesture == PipGesture.CARESS) cuddle else 0f
        gesturePlaying = when {
            nuzzle > .12f -> PipGesture.CARESS
            gesture == PipGesture.TAP && tap > .12f -> PipGesture.TAP
            else -> null
        }
        val flinch = if (gesture == PipGesture.TAP) tap else 0f
        val greeting = if (next.resting) envelope(time - enterAt - 100L, 1_100L, 225L, 510L) else 0f
        val yawn = if (tired) envelope(age - 760L, 1_150L, 320L, 515L) * (1f - tap) else 0f
        val nod = if (working) envelope(age, 520L, 145L, 300L) else 0f
        val delight = if (next == PipPose.PLEASED) envelope(age, 930L, 215L, 455L) else 0f
        if (next != PipPose.PLEASED) hopAt = NO_EVENT
        if (hopPendingAt != NO_EVENT) {
            val missed = time - hopPendingAt >= PipApprovedBeats.START_WINDOW_MS
            if (missed || !hasEnergy || customAvatar || next == PipPose.WINCED) {
                hopPendingAt = NO_EVENT
            } else if (next == PipPose.PLEASED && grounded) {
                hopAt = time
                hopPendingAt = NO_EVENT
            }
        }
        val hopAge = time - hopAt
        val legacyHop = if (customAvatar && next == PipPose.PLEASED) {
            envelope(age - 85L, 470L, 190L, 235L) + .36f * envelope(age - 540L, 360L, 127L, 200L)
        } else 0f
        val hop = PipApprovedBeats.air(hopAge)
        val recover = if (hopAt != NO_EVENT) PipApprovedBeats.recoverLook(hopAge) else 0f
        val recoveryBlink = if (hopAt != NO_EVENT) PipApprovedBeats.recoverBlink(hopAge) else 0f
        val wince = if (next == PipPose.WINCED) envelope(age, 1_450L, 125L, 805L) else 0f

        // Drift toward short, held points of attention rather than continuously scanning in circles.
        if (time >= roamAt) {
            roamAt = time + variation.nextLong(1_650L, 4_400L)
            roamX = (variation.nextFloat() * 2f - 1f) * (.30f + .44f * interest)
            roamY = (variation.nextFloat() - .58f) * .65f
        }
        val focus = if (working) .54f else if (subdued) .18f else 1f
        val lookX = (if (working) .48f else roamX * focus) * (1f - tap - nuzzle) + (tap + nuzzle) * touchX + recover * .54f
        val lookY = (if (working) .13f else roamY * focus) * (1f - tap - nuzzle) + tap * touchY - nuzzle * .37f

        phase += dt * (if (sleeping) .00134f else if (working) .00213f else .00167f)
        if (phase >= TAU) phase -= TAU
        val breath = sin(phase)
        val blink = blinkAmount(tired, working)
        val restLid = when (next) {
            PipPose.DOZING -> .94f * smooth((age - 650L) / 2_100f)
            PipPose.DROWSY -> .52f
            PipPose.SUBDUED -> .16f
            else -> if (working) .13f else 0f
        } * (1f - tap * .68f - greeting * .18f)
        val seatedLid = frame.seat * .21f * (1f - tap)
        frame.lid = approach(frame.lid, maxOf(restLid + seatedLid, maxOf(cuddle * .85f, nuzzle * .99f), delight * .53f, wince * .69f, yawn * .66f), ease)
        // Blink itself is quick; don't low-pass it into a prolonged squint.
        blinkLid = maxOf(frame.lid, blink, recoveryBlink * .96f)
        frame.gazeX = approach(frame.gazeX, lookX, ease)
        frame.gazeY = approach(frame.gazeY, lookY, ease)
        frame.headX = approach(frame.headX, lookX * .020f + tap * touchX * (.010f + warmth * .008f) + nuzzle * (.018f + touchX * .018f), ease)
        frame.headY = approach(frame.headY, (if (sleeping) .026f else if (tired) .014f else 0f) + wince * .022f +
            nod * .016f - greeting * .013f - yawn * .012f - cuddle * .008f + nuzzle * .036f - flinch * .025f, ease)
        frame.stretch = approach(frame.stretch, breath * (if (sleeping) .012f else .016f) +
            tap * (.010f + warmth * .018f) - nuzzle * .040f + delight * .028f - wince * .026f - if (tired) .027f else 0f, ease)
        val betterSeated = approach(frame.seat, if (next.resting && !tired && grounded) seat else 0f, ease)
        frame.seat = if (betterSeated > .001f) betterSeated else 0f
        frame.crouch = if (hopAt != NO_EVENT) PipApprovedBeats.crouch(hopAge) else 0f
        frame.lift = hop * PipApprovedBeats.MAX_LIFT + legacyHop * .054f - wince * .012f
        frame.shift = approach(frame.shift, tap * touchX * (.024f + .014f * warmth) +
            if (working) .014f else -wince * .013f, ease)
        frame.tilt = approach(frame.tilt, lookX * (if (subdued) 1.2f else 1.8f) + tap * touchX * 2.9f - wince * 1.7f + nuzzle * 3.3f, ease)
        frame.yawn = yawn
        frame.wing = approach(frame.wing, breath * (if (subdued) .16f else .31f) + hop * .77f +
            legacyHop * .77f + tap * .24f + flinch * .38f - nuzzle * .43f - wince * .30f, ease)
        frame.tail = approach(frame.tail, sin(phase + 1.35f) * (if (subdued) .19f else .49f) +
            (if (next == PipPose.CONTENT) .16f else 0f) * roamX + tap * touchX * .30f + nuzzle * sin(touchAge * .010f) * .88f, ease)
    }

    var blinkLid = 0f
        private set

    private fun blinkAmount(tired: Boolean, working: Boolean): Float {
        val since = time - blinkAt
        if (since < 0) return 0f
        if (since <= blinkLength) return envelope(since, blinkLength, blinkLength * 2 / 5, blinkLength * 3 / 5)
        if (!doubleBlink && variation.nextInt(6) == 0) {
            doubleBlink = true
            blinkAt = time + variation.nextLong(120L, 220L)
        } else {
            doubleBlink = false
            blinkAt = time + when {
                tired -> variation.nextLong(2_100L, 4_400L)
                working -> variation.nextLong(3_550L, 6_800L)
                else -> variation.nextLong(2_750L, 5_900L)
            }
        }
        blinkLength = if (tired) variation.nextLong(190L, 255L) else variation.nextLong(146L, 206L)
        return 0f
    }

    private fun envelope(age: Long, span: Long, attack: Long, release: Long): Float {
        if (age <= 0L || age >= span) return 0f
        return smooth(minOf(age / attack.toFloat(), (span - age) / release.toFloat()))
    }

    private fun approach(value: Float, target: Float, ease: Float) = value + (target - value) * ease

    companion object {
        private const val TAU = 6.2831855f
        private const val NO_EVENT = Long.MIN_VALUE / 2
        fun smooth(value: Float): Float = value.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
    }
}
