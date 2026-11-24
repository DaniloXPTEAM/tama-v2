// SPDX-License-Identifier: GPL-3.0-or-later
package ai.tama.pet

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Names belong to the pet library, not to AgentMood or to XP stages. */
internal enum class PetClip(val loop: Boolean = false, val priority: Int = 0) {
    IDLE(loop = true), SLEEP(loop = true), WALK(loop = true), EGG_IDLE(loop = true),
    BLINK, SIT, STAND, HOP, PET, PLAY, HAPPY, SAD_OR_SICK, EGG_WOBBLE_LEFT, EGG_WOBBLE_RIGHT, EGG_HOP,
    EAT(priority = 1), BATH(priority = 1), GROW(priority = 2), DEATH_OR_DEPART(priority = 2),
    EGG_HATCH(priority = 3),
}

internal data class PetPlayback(val clip: PetClip, val token: Long)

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

    fun attach(owner: Any, ambient: PetClip) {
        if (this.owner !== owner) {
            // Only one visible actor can own a decoder (compact and expanded share a session).
            this.owner = owner
            queued = null
            _playback.value = null
        }
        ambient(owner, ambient)
    }

    fun detach(owner: Any) {
        if (this.owner !== owner) return
        this.owner = null
        queued = null
        _playback.value = null
    }

    fun ambient(owner: Any, clip: PetClip) {
        require(clip.loop)
        if (this.owner !== owner) return
        ambient = clip
        if (_playback.value?.clip?.loop != false) settle()
    }

    /** Called on a new touch/accepted care receipt, never from recomposition or onResume. */
    fun offer(clip: PetClip): Boolean {
        require(!clip.loop)
        val current = _playback.value?.clip
        if (owner == null || !canPlay(clip) || current == clip || queued == clip) return false
        if (clip == PetClip.EGG_HATCH) {
            // Caller must already have committed the hatch. Never re-queue a birth.
            if (hatchConsumed) return false
            hatchConsumed = true
            queued = null
            switchTo(clip)
        } else if (current == null || current.loop) {
            switchTo(clip)
        } else if (current == PetClip.EGG_HATCH || (queued?.priority ?: -1) >= clip.priority) {
            return false
        } else {
            queued = clip
        }
        return true
    }

    fun finished(owner: Any, token: Long, failed: Boolean = false) {
        val current = _playback.value ?: return
        if (this.owner !== owner || current.token != token || (current.clip.loop && !failed)) return
        if (failed) unavailable += current.clip // Do not spin on a corrupt or unsupported asset.
        val next = queued
        queued = null
        if (next != null && canPlay(next)) switchTo(next) else settle()
    }

    private fun settle() {
        // A missing sleep/walk clip does not invent another action or animate a still across the floor.
        val fallback = if (ambient == PetClip.EGG_IDLE) PetClip.EGG_IDLE else PetClip.IDLE
        switchTo(ambient.takeIf(::canPlay) ?: fallback.takeIf(::canPlay))
    }

    private fun canPlay(clip: PetClip): Boolean = clip in available && clip !in unavailable

    private fun switchTo(clip: PetClip?) {
        if (_playback.value?.clip == clip) return
        _playback.value = clip?.let { PetPlayback(it, ++serial) }
    }
}
