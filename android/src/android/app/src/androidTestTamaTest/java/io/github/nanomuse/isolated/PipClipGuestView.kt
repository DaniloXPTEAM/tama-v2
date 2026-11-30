package io.github.nanomuse.isolated

import ai.tama.pet.PetAnimatedView
import android.graphics.drawable.AnimatedImageDrawable
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario

/** A paused Activity has no root in Compose's test registry. Observe the real native views instead. */
internal fun ActivityScenario<ComponentActivity>.awaitNoRunningPetGif() {
    fun running(view: View): Boolean {
        if (view is PetAnimatedView && (view.drawable as? AnimatedImageDrawable)?.isRunning == true) return true
        return view is ViewGroup && (0 until view.childCount).any { running(view.getChildAt(it)) }
    }
    val deadline = SystemClock.uptimeMillis() + 5_000L
    do {
        var active = false
        onActivity { active = running(it.window.decorView) }
        if (!active) return
        SystemClock.sleep(80L)
    } while (SystemClock.uptimeMillis() < deadline)
    error("Pet animation not released on Activity pause")
}
