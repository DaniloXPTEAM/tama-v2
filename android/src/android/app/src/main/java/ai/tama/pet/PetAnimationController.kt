// SPDX-License-Identifier: GPL-3.0-or-later
package ai.tama.pet

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Names belong to the pet library, not to AgentMood or to XP stages. */
internal enum class PetClip(val loop: Boolean = false, val priority: Int = 0) {
    IDLE(loop = true), SLEEP(loop = true), WALK(loop = true), EGG_IDLE(loop = true),
    BLINK, STAND, HOP, PET, HAPPY, SAD_OR_SICK, EGG_WOBBLE_LEFT, EGG_WOBBLE_RIGHT, EGG_HOP,
    EAT(priority = 1), BATH(priority = 1), PLAY(priority = 1), SIT(priority = 1), GROW(priority = 2), DEATH_OR_DEPART(priority = 2),
    EGG_HATCH(priority = 3),
}

internal data class PetPlayback(val clip: PetClip, val token: Long, val owner: Any)

/** Main-thread, presentation only. Never runs a game operation or infers one from playback. */
internal class PetAnimationController(available: Set<PetClip>) {
    private val available = available.toSet()
    private val unavailable = mutableSetOf<PetClip>()
    private val _playback = MutableStateFlow<PetPlayback?>(null)
    val playback = _playback.asStateFlow()
    private var owner: Any? = null
    private var ambient = PetClip.IDLE
    private var queued: PetClip? = null
    private var serial = 0L
    private var hatchConsumed = false

    fun attach(owner: Any, ambient: PetClip): PetClip? {
        val interrupted = if (this.owner !== owner) {
            // Composition can attach the new pane before disposing the old one. The old
            // actor then cannot finish the previous clip, so report its interruption here.
            val clip = _playback.value?.clip
            this.owner = owner
            queued = null
            _playback.value = null
            clip
        } else null
        ambient(owner, ambient)
        return interrupted
    }

    fun detach(owner: Any): PetClip? {
        if (this.owner !== owner) return null
        val interrupted = _playback.value?.clip
        this.owner = null
        queued = null
        _playback.value = null
        return interrupted
    }

    fun ambient(owner: Any, clip: PetClip) {
        require(clip.loop)
        if (this.owner !== owner) return
        ambient = clip
        if (_playback.value?.clip?.loop != false) settle()
    }

    /** Only from an accepted PetStore.hatch, never from a clock tick or the resulting stage change. */
    fun afterHatchCommitted(): Boolean {
        if (owner == null || hatchConsumed || ambient != PetClip.EGG_IDLE || !canPlay(PetClip.EGG_HATCH)) return false
        hatchConsumed = true
        queued = null
        switchTo(PetClip.EGG_HATCH)
        return true
    }

    /** Called on a new touch/accepted care receipt, never from recomposition or onResume. */
    fun offer(clip: PetClip): Boolean {
        require(!clip.loop && clip != PetClip.EGG_HATCH)
        val current = _playback.value?.clip
        if (owner == null || hatchConsumed || !canPlay(clip) || current == clip || queued == clip) return false
        if (current == null || current.loop) {
            switchTo(clip)
        } else if (current == PetClip.EGG_HATCH || (queued?.priority ?: -1) >= clip.priority) {
            return false
        } else {
            queued = clip
        }
        return true
    }

    /** The delayed ambient cue is not queued behind a care action and never wakes a sleeper. */
    fun vary(expected: PetPlayback, index: Int): Boolean {
        if (_playback.value != expected || expected.clip != ambient) return false
        val candidates = when (ambient) {
            PetClip.IDLE -> bodyVariations
            PetClip.EGG_IDLE -> eggVariations
            else -> emptyList()
        }.filter(::canPlay)
        if (candidates.isEmpty()) return false
        switchTo(candidates[index.mod(candidates.size)])
        return true
    }

    fun finished(item: PetPlayback, failed: Boolean = false): Boolean {
        if (_playback.value != item || (item.clip.loop && !failed)) return false
        if (failed) unavailable += item.clip // Do not spin on a corrupt or unsupported asset.
        val next = queued
        queued = null
        if (item.clip == PetClip.EGG_HATCH) switchTo(null)
        else if (next != null && canPlay(next)) switchTo(next)
        else settle()
        return true
    }

    private fun settle() = switchTo(ambient.takeIf { !hatchConsumed && canPlay(it) })

    private fun canPlay(clip: PetClip): Boolean = clip in available && clip !in unavailable

    private fun switchTo(clip: PetClip?) {
        if (_playback.value?.clip == clip) return
        _playback.value = clip?.let { PetPlayback(it, ++serial, checkNotNull(owner)) }
    }

    private companion object {
        val bodyVariations = listOf(PetClip.BLINK, PetClip.SIT, PetClip.STAND, PetClip.HOP)
        val eggVariations = listOf(PetClip.EGG_WOBBLE_LEFT, PetClip.EGG_WOBBLE_RIGHT, PetClip.EGG_HOP)
    }
}
