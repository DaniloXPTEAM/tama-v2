// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.isolated

import android.content.Context
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import com.openminis.app.R
import java.util.Calendar
import org.junit.Assert.assertEquals

/** Drive the real MainActivity routes; no setContent, navigation API or scheduler writes. */
internal class RoutineMainActivityProbe(private val compose: ComposeTestRule, private val context: Context) {
    fun openAgenda(hasVisibleRoutine: Boolean) {
        val goalsTab = hasContentDescription(text(R.string.nm_tab_goals)) and
            SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
        node(goalsTab).assertIsDisplayed().performClick()
        node(hasText(text(R.string.nm_goals_title))).assertIsDisplayed()
        // Only the empty Goals page has a single "More" button. When a
        // routine exists, use the routines section's own "All routines" link.
        if (!hasVisibleRoutine) {
            node(hasText(text(R.string.nm_goals_routines_empty))).assertIsDisplayed()
            node(hasContentDescription(text(R.string.nm_more)) and hasClickAction()).performClick()
        }
        node(hasText(text(R.string.nm_routine_all)) and hasClickAction()).assertIsDisplayed().performClick()
        agendaVisible()
    }

    private fun agendaVisible() {
        node(hasText(text(R.string.scheduled_tasks_title))).assertIsDisplayed()
    }

    fun createOnce(label: String, prompt: String, at: Long) {
        node(hasContentDescription(text(R.string.scheduled_task_new)) and hasClickAction()).performClick()
        val fields = compose.onAllNodes(hasSetTextAction() and isEnabled())
        // The real 24-hour editor exposes label, hour, minute and prompt, in
        // that order. Read-only date and model pickers aren't editable fields.
        compose.waitUntil(15_000) { fields.fetchSemanticsNodes().size == 4 }
        val clock = Calendar.getInstance().apply { timeInMillis = at }
        val values = listOf(
            label, clock.get(Calendar.HOUR_OF_DAY).toString().padStart(2, '0'),
            clock.get(Calendar.MINUTE).toString().padStart(2, '0'), prompt,
        )
        values.forEachIndexed { index, value -> fields[index].performScrollTo().performTextReplacement(value) }
        node(hasText(text(R.string.scheduled_task_repeat_once)) and hasClickAction()).performScrollTo().performClick()
        node(hasText(text(R.string.scheduled_task_save)) and hasClickAction() and isEnabled()).performScrollTo().performClick()
        agendaVisible()
        node(taskRow(label)).assertIsDisplayed()
    }

    fun deleteReminder(label: String) {
        longPress(label)
        node(hasText(text(R.string.scheduled_task_menu_delete)) and hasClickAction()).performClick()
        node(hasText(text(R.string.scheduled_task_delete_title))).assertIsDisplayed()
        node(hasText(text(R.string.scheduled_task_delete_confirm)) and hasClickAction()).performClick()
        compose.waitUntil(15_000) { compose.onAllNodes(taskRow(label)).fetchSemanticsNodes().isEmpty() }
    }

    fun assertAgenda(label: String, enabled: Boolean, deletedLabel: String? = null) {
        agendaVisible()
        val row = taskRow(label)
        node(row).assertIsDisplayed()
        val toggle = node(isToggleable() and hasAnyAncestor(row)).assertIsDisplayed()
        if (enabled) toggle.assertIsOn() else toggle.assertIsOff()
        if (deletedLabel != null) assertEquals(0, compose.onAllNodes(taskRow(deletedLabel)).fetchSemanticsNodes().size)
    }

    fun openHistory(label: String, reply: String) {
        longPress(label)
        node(hasText(text(R.string.scheduled_task_menu_runs)) and hasClickAction()).performClick()
        node(hasText(text(R.string.scheduled_task_runs_title))).assertIsDisplayed()
        node(runRow(reply)).assertIsDisplayed()
    }

    fun openChatFromRun(prompt: String, reply: String) {
        node(runRow(reply)).performClick()
        // The preview isn't enough: check both rendered lines in the real chat.
        node(hasText(prompt)).assertIsDisplayed()
        node(hasText(reply)).assertIsDisplayed()
    }

    private fun longPress(label: String) {
        node(taskRow(label)).assertIsDisplayed().performTouchInput { longClick() }
    }

    private fun taskRow(label: String) = hasText(label) and SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)

    private fun runRow(reply: String) = hasText(reply) and hasClickAction()

    private fun node(matcher: SemanticsMatcher) = compose.onNode(matcher).also {
        compose.waitUntil(20_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().size == 1 }
    }

    private fun text(res: Int) = context.getString(res)
}
