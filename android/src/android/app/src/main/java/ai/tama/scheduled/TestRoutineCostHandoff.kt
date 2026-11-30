// SPDX-License-Identifier: GPL-3.0-or-later
package ai.tama.scheduled

import ai.tama.pricing.ModelCostGuard
import ai.tama.router.AutoModelStore

/** Observes policy changes during a Test alarm handoff. Does not grant model access. */
internal class TestRoutineCostHandoff private constructor(
    private val modelState: ModelCostGuard.Observation,
    private val automaticRevision: Long,
) {
    class Changed : Exception("Routine cost policy changed before chat handoff")

    fun requireCurrent() {
        if (!modelState.isCurrent() || AutoModelStore.automaticPolicyRevision() != automaticRevision) throw Changed()
    }

    companion object {
        fun capture(fromAlarm: Boolean): TestRoutineCostHandoff? {
            if (!fromAlarm || !TestRoutineWrites.enabled) return null
            // Also observe a denied state: an opt-in later is not consent for this occurrence.
            return TestRoutineCostHandoff(ModelCostGuard.observeState(), AutoModelStore.automaticPolicyRevision())
        }
    }
}
