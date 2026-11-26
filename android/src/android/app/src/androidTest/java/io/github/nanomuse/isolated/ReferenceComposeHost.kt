// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.isolated

import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.openminis.app.BuildConfig
import com.openminis.app.MainActivity

/**
 * The personal APK deliberately has no ui-test-manifest and no test-only Activity.
 * Host isolated content in its real MainActivity, without adding anything to the app APK.
 * All other variants retain the original Compose JUnit host and test behavior.
 */
internal fun referenceComposeHost(): ComposeContentTestRule {
    if (!BuildConfig.TAMA_POCO_EVALUATION) return createComposeRule()
    val rule = createAndroidComposeRule<MainActivity>()
    return object : ComposeContentTestRule by rule {
        override fun setContent(composable: @Composable () -> Unit) {
            // ComposeContentTestRule.setContent expects an empty Activity. MainActivity
            // already owns its ComposeView, so replace its content using the Activity API.
            rule.activityRule.scenario.onActivity { activity -> activity.setContent(content = composable) }
        }
    }
}

internal fun pocoFocusedActivityIntent(): Intent {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    return Intent(Intent.ACTION_MAIN).setClass(context, MainActivity::class.java)
}
