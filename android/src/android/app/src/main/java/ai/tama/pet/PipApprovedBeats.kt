package ai.tama.pet

/** Poses retargeted from the approved 03/04 clips, not a replacement for the stage paintings. */
internal object PipApprovedBeats {
    const val MAX_LIFT = .113f
    const val START_WINDOW_MS = 510L

    // 03: bend, hold a quiet seated pose, then rise before travel starts again.
    fun seat(elapsed: Long, remaining: Long): Float = PipMotion.smooth(
        minOf(elapsed / 540f, remaining / 620f),
    )

    // 04: compress, one takeoff/apex/landing, recovery glance and blink. Fit the poses into the
    // existing confirmed-result window instead of stretching the tracker or replaying the GIF.
    fun air(ms: Long): Float {
        if (ms !in 240L..795L) return 0f
        val t = (ms - 240L) / 555f
        return 4f * t * (1f - t)
    }

    fun crouch(ms: Long): Float = .90f * beat(ms, 0, 172, 240) + .72f * beat(ms, 795, 900, 1_120)

    fun recoverLook(ms: Long): Float = beat(ms, 1_070, 1_310, 1_805)
    fun recoverBlink(ms: Long): Float = beat(ms, 1_390, 1_510, 1_675)

    private fun beat(ms: Long, start: Long, peak: Long, end: Long): Float = PipMotion.smooth(
        minOf((ms - start).toFloat() / (peak - start), (end - ms).toFloat() / (end - peak)),
    )
}
