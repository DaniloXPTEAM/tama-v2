// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.isolated

import ai.tama.pricing.ModelCostGuard
import ai.tama.router.AutoModelStore
import ai.tama.scheduled.RoutineAlarmIdentity
import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.openminis.app.BuildConfig
import com.openminis.app.MainActivity
import com.openminis.app.MinisApp
import com.openminis.app.R
import com.openminis.app.data.db.MessageEntity
import com.openminis.app.data.model.LLMModel
import com.openminis.app.data.model.ModelEntry
import com.openminis.app.data.model.ProviderCredential
import com.openminis.app.data.model.ProviderInstance
import com.openminis.app.data.model.ProviderType
import com.openminis.app.debug.HeadlessChatRunner
import com.openminis.app.scheduled.ScheduledRepeatMode
import com.openminis.app.scheduled.ScheduledRun
import com.openminis.app.scheduled.ScheduledTargetMode
import com.openminis.app.scheduled.ScheduledTask
import com.openminis.app.scheduled.ScheduledTaskAlarmReceiver
import com.openminis.app.scheduled.ScheduledTaskManager
import com.openminis.app.service.AgentForegroundService
import com.openminis.app.service.SessionActivityTracker
import com.openminis.app.ui.chat.ChatViewModel
import com.openminis.app.ui.chat.ChatViewModelStore
import io.github.nanomuse.chat.RoutineWakes
import io.github.nanomuse.cloud.NanoMuseCloud
import io.github.nanomuse.cloud.Provenance
import io.github.nanomuse.deeplink.OwnScheme
import io.github.nanomuse.goals.Goal
import io.github.nanomuse.goals.GoalStore
import io.github.nanomuse.ui.onboarding.FirstRunSetup
import java.util.Calendar
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Full local focus only. Positive deliveries are made by Android's AlarmManager, not by this test. */
@RunWith(AndroidJUnit4::class)
class ScheduledRoutineInstrumentedTest {
    companion object {
        private const val MARKER = "tama_ci_p21_once"
        private const val ONCE_PROMPT = "Escreva o lembrete de teste P21."
        private const val ONCE_REPLY = "Lembrete sintetico P21 concluido."
        private const val DAILY_PROMPT = "Verifique a meta sintetica P21."
        private const val DAILY_REPLY = "Verificacao sintetica da meta P21."
        private const val ALARM_PROMPT = "Registre esta rotina sintetica de fila."
        private const val ALARM_REPLY = "Resultado proprio da rotina de fila."
        private const val QUEUED_PROMPT = "Mensagem separada da pessoa na fila."
        private const val QUEUED_PARTIAL = "Trecho da fila local."
        private const val HUB_PROMPT = "Responda ao dispositivo sintetico P21."
        private const val PRIOR_USER = "Registro sintetico anterior."
        private const val PRIOR_REPLY = "Resposta anterior que nao pertence a rotina."
        private const val UI_LABEL = "P21 UI lembrete"
        private const val UI_PROMPT = "Registre o lembrete criado pela tela."
        private const val UI_REPLY = "Lembrete de teste entregue no chat certo."
        private const val UI_CANCELLED = "P21 UI cancelado"
        private const val UI_DENIED = "P21 UI sem aviso"
        private const val UI_DENIED_PROMPT = "Registre a rotina com as notificacoes negadas."
        private const val UI_DENIED_REPLY = "Disparo concluido sem publicar notificacao."
        private const val ROUTINE_FRAME = "This turn is a routine's, not a message the person typed"

        @BeforeClass @JvmStatic fun checkIsolation() {
            val args = InstrumentationRegistry.getArguments()
            assumeTrue(args.getString("tama_p21_routines") == "true")
            requireIsolatedEmulator()
            assertEquals("true", args.getString("tama_poco_fenced"))
            assertEquals(35, Build.VERSION.SDK_INT)
            assertEquals("ai.tama.assistant.tamav2test", BuildConfig.APPLICATION_ID)
            assertTrue(BuildConfig.TAMA_POCO_EVALUATION)
            assertTrue(BuildConfig.VERSION_NAME.endsWith("-poco-qa-local"))
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @get:Rule val ui = createEmptyComposeRule() // Only the UI cases launch an Activity.

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as MinisApp
    private val manager by lazy { ScheduledTaskManager(app) }
    private val notifications by lazy { checkNotNull(app.getSystemService(NotificationManager::class.java)) }
    private val marker by lazy { app.getSharedPreferences(MARKER, Context.MODE_PRIVATE) }
    private val uiMarker by lazy { app.getSharedPreferences("tama_ci_p21_ui", Context.MODE_PRIVATE) }
    private val scheduleUi by lazy { RoutineMainActivityProbe(ui, app) }

    @Test fun onceAlarmHandsOffAndNotifiesForItsOwnNewChat() = withFixture { fixture, binding ->
        val evidence = ReferenceEmulatorEvidence(app, "p21-once-steps.log")
        val prior = fixtureSession("P21 chat anterior", binding)
        val before = rows(prior)
        val finish = CountDownLatch(1)
        fixture.chatScript = { post ->
            if (LocalOpenAiFixture.matchesPrompt(post, ONCE_PROMPT)) {
                LocalOpenAiFixture.ChatReply.PacedText(listOf(ONCE_REPLY), finish)
            } else null
        }
        val at = firstSlot()
        val task = routine("P21 ONCE", at, ONCE_PROMPT, binding)
        try {
            ModelCostGuard.setAllowedForCurrentProcess(true)
            assertTrue(main { ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).isEmpty() })
            assertFalse(hasForegroundNotice())
            val armed = arm(task, at)
            val session = evidence.step("P21_ALARM_ONCE_HANDOFF") {
                awaitSlot(at, "ONCE provider request") { posts(fixture).isNotEmpty() }
                assertWire(fixture, ONCE_PROMPT)
                val post = posts(fixture).single()
                assertFraming(post, task, at)
                val sid = query { app.chatRepository.dao.listSessions() }.single {
                    it.title == task.label && it.source == "scheduled"
                }.id
                val vm = vm(sid)
                await("ONCE reply in flight", 8_000) { streamingPartial(vm, ONCE_REPLY) }
                assertHandoffReleased(task.id)
                assertTrue(vm.isStreaming.value)
                assertEquals(1L, finish.count)
                assertFalse(current(task).enabled)
                assertTrue(current(task).runHistory.isEmpty())
                assertNull(activeNotice(task))
                sid
            }
            evidence.step("P21_FOREGROUND_SERVICE") {
                // Requires a real promoted notification from the OS, not only a start request.
                await("FGS notification while SSE is paused", 5_000) {
                    hasForegroundNotice() && session in SessionActivityTracker.activeSessions.value
                }
                assertTrue(main { ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).isEmpty() })
                assertEquals(1L, finish.count)
                assertTrue(current(task).runHistory.isEmpty())
            }
            finish.countDown()
            val run = evidence.step("P21_ONCE_OWN_ROOM_AND_WAKE") {
                val result = awaitRuns(task, 1).single()
                assertRun(result, session, at, ONCE_REPLY)
                val storedSession = query { app.chatRepository.getSession(session) }!!
                assertEquals(binding, storedSession.modelBinding)
                assertEquals(LocalOpenAiFixture.MODEL_ID, storedSession.modelId)
                assertTurn(rows(session), task, at, ONCE_REPLY)
                assertEquals(before, rows(prior))
                result
            }
            evidence.step("P21_NOTICE_TEXT_AND_TARGET") { assertNotice(task, session, ONCE_REPLY) }
            evidence.step("P21_REPLAY_REJECTED") {
                replay(task, armed)
                assertEquals(listOf(run), current(task).runHistory)
                assertFalse(current(task).enabled)
                assertNull(alarmToken(task))
                assertWire(fixture, ONCE_PROMPT)
                assertTurn(rows(session), task, at, ONCE_REPLY)
            }
            // Reopen with the same installed pair but no live fixture, VM or provider consent.
            val turn = rows(session)
            assertTrue(marker.edit().putInt("pid", Process.myPid()).putString("task", task.id)
                .putString("session", session).putString("prior", prior).putLong("scheduled_at", at)
                .putString("user_row", turn[0].id).putString("assistant_row", turn[1].id)
                .putString("binding", binding).commit())
        } finally {
            finish.countDown()
        }
    }

    @Test fun reopensOnceHistoryRoomAndWakeInAnotherProcess() {
        val evidence = ReferenceEmulatorEvidence(app, "p21-reopen-steps.log")
        ready()
        val taskId = checkNotNull(marker.getString("task", null))
        val session = checkNotNull(marker.getString("session", null))
        val prior = checkNotNull(marker.getString("prior", null))
        val at = marker.getLong("scheduled_at", -1)
        val task = checkNotNull(manager.get(taskId))
        evidence.step("P21_DISTINCT_PROCESS") {
            val writer = marker.getInt("pid", -1)
            assertTrue(writer > 0)
            assertNotEquals(writer, Process.myPid())
            assertFalse(ModelCostGuard.permits())
            assertTrue(app.providerRepository.config.value.instances.isEmpty())
        }
        evidence.step("P21_REOPENED_ROOM_HISTORY_WAKE") {
            assertFalse(task.enabled)
            assertNull(alarmToken(task))
            assertTrue(at > 0)
            assertRun(task.runHistory.single(), session, at, ONCE_REPLY)
            val turn = rows(session)
            assertTurn(turn, task, at, ONCE_REPLY)
            assertEquals(marker.getString("user_row", null), turn[0].id)
            assertEquals(marker.getString("assistant_row", null), turn[1].id)
            assertEquals(listOf(PRIOR_USER, PRIOR_REPLY), rows(prior).map(::text))
            val reopened = query { app.chatRepository.getSession(session) }!!
            assertEquals("scheduled", reopened.source)
            assertEquals(marker.getString("binding", null), reopened.modelBinding)
            assertEquals(LocalOpenAiFixture.MODEL_ID, reopened.modelId)
        }
        manager.delete(taskId)
        deleteSession(session)
        deleteSession(prior)
        assertTrue(marker.edit().remove("task").remove("session").remove("prior").remove("pid")
            .remove("scheduled_at").remove("user_row").remove("assistant_row").remove("binding").commit())
    }

    @Test fun editsAndCancelsStaleAlarmsAndRearmsDailyAfterVeto() = withFixture { fixture, binding ->
        val evidence = ReferenceEmulatorEvidence(app, "p21-daily-steps.log")
        val session = fixtureSession("P21 chat da meta", binding)
        val vm = vm(session)
        val before = rows(session)
        val first = firstSlot()
        val second = first + 60_000
        val third = second + 60_000
        val target = ScheduledTargetMode.AppendToSession(session)
        val old = routine("P21 antes da edicao", first, "Disparo antigo P21.", binding, target, ScheduledRepeatMode.DAILY)
        val cancelled = old.copy(id = UUID.randomUUID().toString(), label = "P21 cancelado", prompt = "Disparo cancelado P21.")
        val goal = Goal(title = "P21 meta sintetica", sessionId = session, taskId = old.id)
        val goals = GoalStore.get(app)
        assertTrue(goals.upsert(goal))
        val updated = routine("P21 depois da edicao", second, DAILY_PROMPT, binding, target, ScheduledRepeatMode.DAILY)
            .copy(id = old.id, additionalTimes = listOf(clockTime(third)), hidden = true, goalId = goal.id)
        val reply = "$DAILY_REPLY\n\n```nanomuse-goal-update\n{\"progress\":35,\"note\":\"P21 meta atualizada\"}\n```"
        fixture.textChunks = listOf(reply)
        try {
            val firedArm = evidence.step("P21_EDIT_CANCEL_STALE_REJECTED") {
                // A stale delivery must not be masked by the cost veto in the later case.
                ModelCostGuard.setAllowedForCurrentProcess(true)
                val oldArm = arm(old, first)
                val cancelledArm = arm(cancelled, first)
                val oldToken = checkNotNull(alarmToken(old))
                manager.update(updated)
                val newArm = armedDelivery(updated)
                assertEquals(second, newArm.at)
                assertNotEquals(oldArm.id, newArm.id)
                assertNotEquals(oldToken, checkNotNull(alarmToken(updated)))
                manager.setEnabled(cancelled.id, false)
                assertNull(alarmToken(cancelled))
                assertFalse(current(cancelled).enabled)
                waitUntilDue(first)
                // These *negative* controls simulate copies queued before edit/cancel.
                // The replacements aren't due yet, so an early run can't pass as valid.
                replay(old, oldArm)
                replay(cancelled, cancelledArm)
                // Only the test's ordered copies reached the receiver at the retired slot.
                assertEquals(1, fireCount(old.id))
                assertEquals(1, fireCount(cancelled.id))
                assertEquals(newArm, armedDelivery(updated))
                assertTrue(current(updated).runHistory.isEmpty())
                assertTrue(current(cancelled).runHistory.isEmpty())
                assertEquals(before, rows(session))
                assertWire(fixture)
                newArm
            }
            evidence.step("P21_COST_VETO_WITHOUT_POST_OR_QUEUE") {
                ModelCostGuard.setAllowedForCurrentProcess(false)
                main { vm.setInputText("Rascunho local que deve permanecer.") }
                awaitSlot(second, "DAILY veto") { current(updated).runHistory.isNotEmpty() }
                val veto = current(updated).runHistory.single()
                assertRun(veto, session, second, app.getString(R.string.nm_model_cost_blocked), ok = false)
                assertWire(fixture)
                assertFalse(vm.isStreaming.value)
                assertTrue(vm.promptQueue.value.isEmpty())
                assertEquals("Rascunho local que deve permanecer.", vm.inputText.value)
                assertEquals(before, rows(session))
                assertTrue(before.none { RoutineWakes.wakeFor(it.id) != null })
                assertEquals(0, goals.get(goal.id)?.progress)
                assertNull(goals.get(goal.id)?.lastCheckedAt)
                assertTrue(current(updated).enabled)
                val nextArm = armedDelivery(updated)
                assertEquals(third, nextArm.at)
                // DAILY stays enabled. A duplicate of the consumed occurrence
                // must leave both its history and the next occurrence untouched.
                replay(updated, firedArm)
                assertEquals(nextArm, armedDelivery(updated))
                assertEquals(listOf(veto), current(updated).runHistory)
                assertNotice(updated, session, checkNotNull(veto.preview))
            }
            evidence.step("P21_DAILY_REARM_DELIVERS_GOAL") {
                main { vm.setInputText("") }
                ModelCostGuard.setAllowedForCurrentProcess(true)
                awaitSlot(third, "rearmed DAILY result") { current(updated).runHistory.size >= 2 }
                val (success, veto) = current(updated).runHistory.also { assertEquals(2, it.size) }
                assertTrue(success.ok)
                assertEquals(third, success.scheduledForMs)
                assertEquals(session, success.sessionId)
                assertTrue(success.preview.orEmpty().startsWith(DAILY_REPLY))
                assertEquals(second, veto.scheduledForMs)
                assertFalse(veto.ok)
                assertTrue(current(updated).enabled)
                assertTrue(armedDelivery(updated).at > third)
                assertTrue(current(cancelled).runHistory.isEmpty())
                assertWire(fixture, DAILY_PROMPT)
                assertFraming(posts(fixture).single(), updated, third)
                val messages = rows(session)
                assertEquals(before, messages.take(before.size))
                val (user, assistant) = messages.drop(before.size).also { assertEquals(2, it.size) }
                assertEquals(DAILY_PROMPT, text(user))
                assertEquals(RoutineWakes.wake(updated.label, third), RoutineWakes.wakeFor(user.id))
                assertTrue(text(assistant).startsWith(DAILY_REPLY))
                assertNull(assistant.errorInfo)
                await("goal progress from the confirmed reply", 5_000) { goals.get(goal.id)?.progress == 35 }
                assertEquals("P21 meta atualizada", goals.get(goal.id)?.lastNote)
                assertNotice(updated, session, checkNotNull(success.preview))
            }
        } finally {
            manager.delete(old.id)
            manager.delete(cancelled.id)
            goals.delete(goal.id)
            deleteSession(session)
        }
    }

    @Test fun socketStopAndLocalQueueDoNotTakeTheAlarmTurn() = withFixture { fixture, binding ->
        val evidence = ReferenceEmulatorEvidence(app, "p21-stop-steps.log")
        val session = fixtureSession("P21 chat da rotina", binding)
        val hubSession = fixtureSession("P21 chat do Hub", binding)
        val before = rows(session)
        val hubBefore = rows(hubSession)
        val finishAlarm = CountDownLatch(1)
        val finishHub = CountDownLatch(1)
        val finishQueue = CountDownLatch(1)
        fixture.chatScript = { post ->
            when {
                LocalOpenAiFixture.matchesPrompt(post, ALARM_PROMPT) ->
                    LocalOpenAiFixture.ChatReply.PacedText(listOf(ALARM_REPLY), finishAlarm)
                LocalOpenAiFixture.matchesPrompt(post, HUB_PROMPT) ->
                    LocalOpenAiFixture.ChatReply.PacedText(listOf("Trecho do Hub de teste."), finishHub, sendTerminal = false)
                LocalOpenAiFixture.matchesPrompt(post, QUEUED_PROMPT) ->
                    LocalOpenAiFixture.ChatReply.PacedText(listOf(QUEUED_PARTIAL), finishQueue, sendTerminal = false)
                else -> null
            }
        }
        val conversation = "p21-${UUID.randomUUID()}"
        // Seed the legacy conversation mapping with a fixture chat. No sign-in or persistent turn journal.
        val hubPrefs = app.getSharedPreferences("nanomuse", Context.MODE_PRIVATE)
        assertTrue(hubPrefs.edit().putString("hub.session.$conversation", hubSession).commit())
        val vm = vm(session)
        val hubVm = vm(hubSession)
        val activityIntent = OwnScheme.intent(app, Uri.parse("minis://session/$session"))
        ActivityScenario.launch<MainActivity>(activityIntent).use { scenario ->
            // Keep the activity resumed for the separate Hub run's foreground request.
            scenario.onActivity { check(!it.isFinishing) }
            LocalRoutineHubFixture(app).use { relay ->
                val at = firstSlot()
                val task = routine("P21 fila e Stop", at, ALARM_PROMPT, binding, ScheduledTargetMode.AppendToSession(session))
                try {
                    ModelCostGuard.setAllowedForCurrentProcess(true)
                    arm(task, at)
                    awaitSlot(at, "alarm before Stop") { streamingPartial(vm, ALARM_REPLY) }
                    evidence.step("P21_LOCAL_WRONG_TURN_STOP_REFUSED") {
                        assertFalse(query { HeadlessChatRunner.cancel(app, session, "p21-not-its-turn") })
                        assertTrue(vm.isStreaming.value)
                        assertTrue(current(task).runHistory.isEmpty())
                    }
                    evidence.step("P21_LOCAL_QUEUE_WAITS_FOR_ALARM") {
                        main { vm.enqueuePrompt(QUEUED_PROMPT) }
                        assertEquals(QUEUED_PROMPT, vm.promptQueue.value.single().text)
                        assertTrue(rows(session).none { text(it) == QUEUED_PROMPT })
                        assertWire(fixture, ALARM_PROMPT)
                    }
                    evidence.step("P21_HUB_SOCKET_STOP_ISOLATED") {
                        relay.call("task-1", "task", JSONObject().put("conversation", conversation).put("text", HUB_PROMPT))
                        assertEquals(hubSession, relay.thinkingSession("task-1"))
                        await("Hub reply in flight", 8_000) { streamingPartial(hubVm, "Trecho do Hub de teste.") }
                        relay.call("stop-foreign", "stop", JSONObject().put("call", "task-1"), sender = "p21-other")
                        assertFalse(relay.stopped("stop-foreign"))
                        assertTrue(hubVm.isStreaming.value)
                        relay.call("stop-own", "stop", JSONObject().put("call", "task-1"))
                        assertTrue(relay.stopped("stop-own"))
                        val terminal = relay.result("task-1")
                        assertFalse(terminal.getBoolean("ok"))
                        assertEquals("cancelled", terminal.getString("error"))
                        assertEquals(hubBefore, rows(hubSession).take(hubBefore.size))
                        assertTrue(rows(hubSession).none { RoutineWakes.wakeFor(it.id) != null })
                        assertTrue(vm.isStreaming.value)
                        assertTrue(current(task).runHistory.isEmpty())
                        assertEquals(QUEUED_PROMPT, vm.promptQueue.value.single().text)
                        assertWire(fixture, ALARM_PROMPT, HUB_PROMPT)
                        finishHub.countDown()
                    }
                    finishAlarm.countDown()
                    evidence.step("P21_QUEUE_STOP_KEEPS_OWN_HISTORY") {
                        await("local queued reply after the alarm", 12_000) { streamingPartial(vm, QUEUED_PARTIAL) }
                        val run = awaitRuns(task, 1).single()
                        assertRun(run, session, at, ALARM_REPLY)
                        assertNotice(task, session, ALARM_REPLY)
                        assertWire(fixture, ALARM_PROMPT, HUB_PROMPT, QUEUED_PROMPT)
                        assertFraming(posts(fixture).first(), task, at)
                        assertFalse(systemText(posts(fixture).last()).contains(ROUTINE_FRAME))
                        assertEquals(Provenance.RUN_PERSON, Provenance.runOf(session))
                        val alarmAnswer = rows(session).single { it.role == "assistant" && text(it) == ALARM_REPLY }
                        main { vm.cancelStream() } // local Stop entry point, not evidence of a socket call
                        await("only the queued partial was persisted as stopped", 8_000) {
                            !vm.isStreaming.value && vm.promptQueue.value.isEmpty() && rows(session).any {
                                it.role == "assistant" && text(it).startsWith(QUEUED_PARTIAL) &&
                                    text(it).contains("The user stopped this response")
                            }
                        }
                        finishQueue.countDown()
                        val stored = rows(session)
                        assertEquals(before, stored.take(before.size))
                        val own = stored.single { it.role == "user" && text(it) == ALARM_PROMPT }
                        val queued = stored.single { it.role == "user" && text(it) == QUEUED_PROMPT }
                        assertEquals(RoutineWakes.wake(task.label, at), RoutineWakes.wakeFor(own.id))
                        assertNull(RoutineWakes.wakeFor(queued.id))
                        val answer = stored.single { it.role == "assistant" && text(it) == ALARM_REPLY }
                        assertNull(answer.errorInfo)
                        assertEquals(alarmAnswer, answer)
                        assertEquals(listOf(run), current(task).runHistory)
                        assertNotice(task, session, ALARM_REPLY)
                        assertWire(fixture, ALARM_PROMPT, HUB_PROMPT, QUEUED_PROMPT)
                    }
                } finally {
                    finishAlarm.countDown()
                    finishHub.countDown()
                    finishQueue.countDown()
                    manager.delete(task.id)
                }
            }
        }
        assertTrue(hubPrefs.edit().remove("hub.session.$conversation").commit())
        deleteSession(session)
        deleteSession(hubSession)
    }

    @Test fun mainActivitySavesCancelsAndOpensTheRealAlarmChat() = withFixture { fixture, binding ->
        val evidence = ReferenceEmulatorEvidence(app, "p21-ui-write-steps.log")
        val other = fixtureSession("P21 UI outro chat", binding)
        val otherRows = rows(other)
        fixture.textChunks = listOf(UI_REPLY)
        ModelCostGuard.setAllowedForCurrentProcess(true)
        val (task, removedId) = withRealMainActivity { view ->
            view.openAgenda(hasVisibleRoutine = false)
            // Both reminders are due at the same guest minute. Start the clock
            // only once the agenda is ready; all scheduling is through Save.
            val at = uiSlot()
            val (kept, removed) = evidence.step("P21_UI_REMINDERS_SAVED") {
                view.createOnce(UI_LABEL, UI_PROMPT, at)
                view.createOnce(UI_CANCELLED, "Este lembrete nao deve disparar.", at)
                val kept = uiArmedTask(UI_LABEL, UI_PROMPT, at)
                val removed = uiArmedTask(UI_CANCELLED, "Este lembrete nao deve disparar.", at)
                kept to removed
            }
            evidence.step("P21_UI_CANCELLED_IN_AGENDA") {
                view.deleteReminder(UI_CANCELLED)
                assertTrue("Deletion must happen before the alarm is due", System.currentTimeMillis() < at)
                assertNull(manager.get(removed.id))
                assertNull(alarmToken(removed))
                view.assertAgenda(UI_LABEL, enabled = true, deletedLabel = UI_CANCELLED)
            }
            kept to removed.id
        }
        val arm = armedDelivery(task)
        val result = evidence.step("P21_UI_ALARM_WITHOUT_ACTIVITY") {
            assertNoResumedActivity()
            assertTrue("MainActivity must be closed before the alarm", System.currentTimeMillis() < arm.at)
            assertTrue(current(task).enabled)
            assertTrue(current(task).runHistory.isEmpty())
            checkNotNull(alarmToken(task))
            assertWire(fixture)
            val run = uiResult(fixture, task, arm.at, UI_REPLY)
            assertNoResumedActivity()
            // Observe the cancelled occurrence after its due time while the
            // positive control (same minute, app, permission and fixture) did fire.
            waitUntilDue(arm.at + 8_000)
            assertEquals(0, fireCount(removedId))
            assertNull(manager.get(removedId))
            assertEquals(otherRows, rows(other))
            assertWire(fixture, UI_PROMPT)
            run
        }
        val session = checkNotNull(result.sessionId)
        evidence.step("P21_UI_NOTICE_AUTHORIZED") { assertNotice(task, session, UI_REPLY) }
        evidence.step("P21_UI_HISTORY_OPENS_CHAT") {
            withRealMainActivity { view ->
                view.openAgenda(hasVisibleRoutine = true)
                view.assertAgenda(UI_LABEL, enabled = false, deletedLabel = UI_CANCELLED)
                evidence.screen(ui, "p21-ui-agenda")
                view.openHistory(UI_LABEL, UI_REPLY)
                view.openChatFromRun(UI_PROMPT, UI_REPLY)
                evidence.screen(ui, "p21-ui-chat")
            }
            assertWire(fixture, UI_PROMPT)
        }
        val stored = rows(session)
        assertTurn(stored, task, arm.at, UI_REPLY)
        assertTrue(uiMarker.edit().putInt("writer_pid", Process.myPid()).putString("task", task.id)
            .putString("deleted_task", removedId).putString("session", session).putString("other", other)
            .putString("arm", arm.id).putLong("at", arm.at).putString("user", stored[0].id)
            .putString("assistant", stored[1].id).commit())
    }

    @Test fun mainActivityRecoversAgendaAndChatWithoutDuplicatingTheAlarm() = withFixture { fixture, _ ->
        val evidence = ReferenceEmulatorEvidence(app, "p21-ui-reopen-steps.log")
        // The home requires a configured model even to navigate to Goals.
        // withFixture admitted only a new local endpoint. Do not grant cost or send.
        val task = checkNotNull(manager.get(checkNotNull(uiMarker.getString("task", null))))
        val session = checkNotNull(uiMarker.getString("session", null))
        val other = checkNotNull(uiMarker.getString("other", null))
        val deleted = checkNotNull(uiMarker.getString("deleted_task", null))
        val arm = AlarmDelivery(checkNotNull(uiMarker.getString("arm", null)), uiMarker.getLong("at", -1L))
        evidence.step("P21_UI_DISTINCT_PROCESS") {
            val writer = uiMarker.getInt("writer_pid", -1)
            assertTrue(writer > 0)
            assertNotEquals(writer, Process.myPid())
            assertFalse(ModelCostGuard.permits())
            assertWire(fixture)
        }
        evidence.step("P21_UI_AGENDA_AFTER_RESTART") {
            assertFalse(task.enabled)
            assertNull(alarmToken(task))
            assertNull(manager.get(deleted))
            assertRun(task.runHistory.single(), session, arm.at, UI_REPLY)
            val stored = rows(session)
            assertTurn(stored, task, arm.at, UI_REPLY)
            assertEquals(uiMarker.getString("user", null), stored[0].id)
            assertEquals(uiMarker.getString("assistant", null), stored[1].id)
        }
        evidence.step("P21_UI_NO_DUPLICATE_AFTER_REPLAY") {
            withRealMainActivity { view ->
                view.openAgenda(hasVisibleRoutine = true)
                view.assertAgenda(UI_LABEL, enabled = false, deletedLabel = UI_CANCELLED)
                val stored = rows(session)
                val sessions = query { app.chatRepository.dao.listSessions() }.map { it.id }.toSet()
                replay(task, arm) // Negative control only: never replaces the real positive AlarmManager fire.
                assertEquals(1, fireCount(task.id))
                view.openHistory(UI_LABEL, UI_REPLY)
                evidence.screen(ui, "p21-ui-reopened")
                view.openChatFromRun(UI_PROMPT, UI_REPLY)
                assertEquals(task, current(task))
                assertEquals(stored, rows(session))
                assertEquals(sessions, query { app.chatRepository.dao.listSessions() }.map { it.id }.toSet())
                assertEquals(listOf(PRIOR_USER, PRIOR_REPLY), rows(other).map(::text))
                assertWire(fixture)
            }
        }
        manager.delete(task.id)
        deleteSession(session)
        deleteSession(other)
        assertTrue(uiMarker.edit().clear().commit())
    }

    @Test fun mainActivityAlarmStillReachesChatWithNotificationsDenied() = withFixture(expectNotices = false) { fixture, _ ->
        val evidence = ReferenceEmulatorEvidence(app, "p21-ui-denied-steps.log")
        fixture.textChunks = listOf(UI_DENIED_REPLY)
        ModelCostGuard.setAllowedForCurrentProcess(true)
        evidence.step("P21_UI_NOTIFICATION_DENIED") { assertNoticePermission(false) }
        val task = withRealMainActivity { view ->
            view.openAgenda(hasVisibleRoutine = false)
            val at = uiSlot()
            view.createOnce(UI_DENIED, UI_DENIED_PROMPT, at)
            uiArmedTask(UI_DENIED, UI_DENIED_PROMPT, at)
        }
        val at = armedDelivery(task).at
        val result = evidence.step("P21_UI_ALARM_WITHOUT_NOTICE") {
            assertNoResumedActivity()
            assertTrue(System.currentTimeMillis() < at)
            val run = uiResult(fixture, task, at, UI_DENIED_REPLY)
            waitUntilDue(at + 8_000)
            assertNoticePermission(false)
            assertNull(activeNotice(task))
            run
        }
        evidence.step("P21_UI_DENIED_HISTORY_OPENS_CHAT") {
            withRealMainActivity { view ->
                view.openAgenda(hasVisibleRoutine = true)
                view.assertAgenda(UI_DENIED, enabled = false)
                view.openHistory(UI_DENIED, UI_DENIED_REPLY)
                view.openChatFromRun(UI_DENIED_PROMPT, UI_DENIED_REPLY)
                evidence.screen(ui, "p21-ui-denied")
            }
            assertNoticePermission(false)
            assertNull(activeNotice(task))
            assertWire(fixture, UI_DENIED_PROMPT)
        }
        manager.delete(task.id)
        deleteSession(checkNotNull(result.sessionId))
    }

    private fun <T> withRealMainActivity(exercise: (RoutineMainActivityProbe) -> T): T {
        // Provider and onboarding setup are synthetic; all agenda mutations
        // and the run-history-to-chat link below are real UI interactions.
        FirstRunSetup.markDone(app)
        FirstRunSetup.markHandsGuideSeen(app)
        return ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { check(!it.isFinishing) }
            exercise(scheduleUi)
        }
    }

    private fun uiSlot(): Long = Calendar.getInstance().apply {
        timeInMillis = System.currentTimeMillis() + 75_000
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
        add(Calendar.MINUTE, 1)
    }.timeInMillis

    private fun uiArmedTask(label: String, prompt: String, at: Long): ScheduledTask {
        val task = manager.store().all().single { it.label == label }
        assertTrue(task.enabled)
        assertEquals(ScheduledRepeatMode.ONCE, task.repeatMode)
        assertEquals(ScheduledTargetMode.NewSession, task.targetMode)
        assertEquals(prompt, task.prompt)
        assertEquals(at, armedDelivery(task).at)
        checkNotNull(alarmToken(task))
        assertTrue(task.runHistory.isEmpty())
        return task
    }

    private fun uiResult(fixture: LocalOpenAiFixture, task: ScheduledTask, at: Long, reply: String): ScheduledRun {
        awaitSlot(at, "real UI reminder delivery") { current(task).runHistory.isNotEmpty() }
        val run = current(task).runHistory.single()
        val session = checkNotNull(run.sessionId)
        assertRun(run, session, at, reply)
        assertEquals(1, fireCount(task.id))
        assertFalse(current(task).enabled)
        assertNull(alarmToken(task))
        val storedSession = checkNotNull(query { app.chatRepository.getSession(session) })
        assertEquals(task.label, storedSession.title)
        assertEquals("scheduled", storedSession.source)
        assertEquals(LocalOpenAiFixture.MODEL_ID, storedSession.modelId)
        assertTurn(rows(session), task, at, reply)
        assertWire(fixture, task.prompt)
        assertFraming(posts(fixture).single(), task, at)
        return run
    }

    private fun assertNoResumedActivity() {
        assertTrue(main { ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).isEmpty() })
    }

    private fun assertNoticePermission(expected: Boolean) {
        assertEquals(if (expected) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED,
            app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS))
        assertEquals(expected, notifications.areNotificationsEnabled())
    }

    private data class AlarmDelivery(val id: String, val at: Long)

    private fun ready() = await("application and providers ready", 45_000) {
        app.subsystemsReady() && app.providerRepositoryOrNull?.configLoaded?.value == true
    }

    private fun withFixture(expectNotices: Boolean = true, exercise: (LocalOpenAiFixture, String) -> Unit): Unit = LocalOpenAiFixture().use { fixture ->
        ready()
        val providers = app.providerRepository
        assertNull(NanoMuseCloud.account(app))
        assertTrue(providers.config.value.instances.isEmpty())
        assertFalse(AutoModelStore.enabled(app))
        assertFalse(ModelCostGuard.permits())
        assertTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            checkNotNull(app.getSystemService(AlarmManager::class.java)).canScheduleExactAlarms())
        assertNoticePermission(expectNotices)
        val endpoint = ProviderInstance(UUID.randomUUID().toString(), "P21 loopback fixture", ProviderType.openAI,
            ProviderCredential.apiKey, customBaseURL = fixture.baseUrl + "/v1")
        try {
            assertTrue(providers.addApiKeyInstanceChecked(endpoint, ""))
            val model = LLMModel(LocalOpenAiFixture.MODEL_ID, LocalOpenAiFixture.MODEL_NAME, "fixture")
            providers.addEntry(ModelEntry(endpoint.id, model, isCustom = true))
            val entry = providers.visibleEntries(endpoint.id).single { it.model.id == model.id }
            val active = providers.config.value.instances.single()
            assertEquals(fixture.baseUrl + "/v1", active.customBaseURL)
            assertEquals("", providers.usableApiKey(active))
            exercise(fixture, JSONObject().put("type", "entry").put("entryId", entry.id).toString())
        } finally {
            ModelCostGuard.setAllowedForCurrentProcess(false)
            providers.removeInstance(endpoint.id)
            AgentForegroundService.stopService(app)
        }
    }

    private fun routine(label: String, at: Long, prompt: String, binding: String,
        target: ScheduledTargetMode = ScheduledTargetMode.NewSession, repeat: ScheduledRepeatMode = ScheduledRepeatMode.ONCE,
    ): ScheduledTask {
        val (hour, minute) = clockTime(at)
        return ScheduledTask(label = label, timeOfDayHour = hour, timeOfDayMinute = minute, repeatMode = repeat,
            prompt = prompt, targetMode = target, modelId = LocalOpenAiFixture.MODEL_ID, modelBinding = binding)
    }

    private fun firstSlot(): Long = Calendar.getInstance().apply {
        timeInMillis = System.currentTimeMillis() + 10_000
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
        add(Calendar.MINUTE, 1)
    }.timeInMillis

    private fun clockTime(at: Long): Pair<Int, Int> = Calendar.getInstance().apply { timeInMillis = at }.let {
        it.get(Calendar.HOUR_OF_DAY) to it.get(Calendar.MINUTE)
    }

    private fun arm(task: ScheduledTask, at: Long): AlarmDelivery {
        assertEquals(at, task.nextTriggerMs())
        manager.create(task)
        checkNotNull(alarmToken(task))
        return armedDelivery(task).also { assertEquals(at, it.at) }
    }

    // Read-only access to the production receipt, used to replay stale delivery extras.
    private fun armedDelivery(task: ScheduledTask): AlarmDelivery {
        val prefs = app.getSharedPreferences("minis_scheduled_tasks_prefs", Context.MODE_PRIVATE)
        val encoded = checkNotNull(prefs.getString("tama_alarm_receipt:${task.id}", null))
        val (time, arm) = encoded.split(':', limit = 2)
        return AlarmDelivery(arm, time.toLong())
    }

    private fun alarmIntent(task: ScheduledTask) = Intent(app, ScheduledTaskAlarmReceiver::class.java).apply {
        action = ScheduledTaskManager.ACTION_FIRE
        data = RoutineAlarmIdentity.testData(task.id)
        putExtra(ScheduledTaskManager.EXTRA_TASK_ID, task.id)
    }

    private fun alarmToken(task: ScheduledTask): PendingIntent? = PendingIntent.getBroadcast(
        app, RoutineAlarmIdentity.requestCode(task.id), alarmIntent(task), PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun replay(task: ScheduledTask, delivery: AlarmDelivery) {
        val finished = CountDownLatch(1)
        val callback = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { finished.countDown() }
        }
        val stale = alarmIntent(task).apply {
            putExtra(ScheduledTaskManager.EXTRA_TRIGGER_AT_MS, delivery.at)
            putExtra(ScheduledTaskManager.EXTRA_ARM_ID, delivery.id)
        }
        app.sendOrderedBroadcast(stale, null, callback, null, 0, null, null)
        assertTrue("ordered stale delivery did not finish", finished.await(12, TimeUnit.SECONDS))
    }

    private fun waitUntilDue(at: Long) = awaitSlot(at, "stale slot became due") { System.currentTimeMillis() >= at }

    private fun awaitSlot(at: Long, what: String, condition: () -> Boolean) =
        await(what, (at - System.currentTimeMillis()).coerceAtLeast(0) + 22_000, condition)

    private fun current(task: ScheduledTask): ScheduledTask = checkNotNull(manager.get(task.id))

    private fun awaitRuns(task: ScheduledTask, count: Int): List<ScheduledRun> {
        await("routine history", 12_000) { current(task).runHistory.size >= count }
        return current(task).runHistory.also { assertEquals(count, it.size) }
    }

    private fun assertRun(run: ScheduledRun, session: String, at: Long, reply: String, ok: Boolean = true) {
        assertEquals(ok, run.ok)
        assertEquals(session, run.sessionId)
        assertEquals(at, run.scheduledForMs)
        assertEquals(reply, run.preview)
    }

    private fun posts(fixture: LocalOpenAiFixture): List<JSONObject> = synchronized(fixture.posts) { fixture.posts.toList() }

    private fun assertWire(fixture: LocalOpenAiFixture, vararg prompts: String) {
        val calls = posts(fixture)
        assertEquals(prompts.size, calls.size)
        assertEquals(prompts.size, synchronized(fixture.requests) { fixture.requests.count { it.startsWith("POST ") } })
        for ((post, prompt) in calls.zip(prompts)) {
            assertTrue(LocalOpenAiFixture.matchesPrompt(post, prompt))
            assertEquals(LocalOpenAiFixture.MODEL_ID, post.getString("model"))
        }
        assertTrue(fixture.errors.isEmpty())
    }

    private fun assertFraming(post: JSONObject, task: ScheduledTask, at: Long) {
        val frame = systemText(post)
        assertTrue(frame.contains(ROUTINE_FRAME))
        assertTrue(frame.contains("The routine \"${task.label}\" they set up fired at ${RoutineWakes.wake(task.label, at).time}"))
    }

    private fun systemText(post: JSONObject): String = post.getJSONArray("messages").let { messages ->
        (0 until messages.length()).map(messages::getJSONObject).filter { it.getString("role") == "system" }
            .joinToString("\n") { it.getString("content") }
    }

    private fun assertTurn(rows: List<MessageEntity>, task: ScheduledTask, at: Long, answer: String) {
        assertEquals(listOf("user", "assistant"), rows.map { it.role })
        assertEquals(task.prompt, text(rows[0]))
        assertEquals(answer, text(rows[1]))
        assertNull(rows[1].errorInfo)
        assertEquals(RoutineWakes.wake(task.label, at), RoutineWakes.wakeFor(rows[0].id))
        assertNull(RoutineWakes.wakeFor(rows[1].id))
    }

    private fun hasForegroundNotice(): Boolean = notifications.activeNotifications.any {
        it.notification.channelId == "agent_status" && it.notification.flags and Notification.FLAG_FOREGROUND_SERVICE != 0
    }

    private fun noticeId(task: ScheduledTask) = task.id.hashCode() and 0x7FFFFFFF

    private fun activeNotice(task: ScheduledTask): Notification? = notifications.activeNotifications.firstOrNull {
        it.id == noticeId(task) && it.notification.channelId == ScheduledTaskManager.CHANNEL_ID
    }?.notification

    private fun assertNotice(task: ScheduledTask, session: String, preview: String) {
        await("routine completion notification", 8_000) {
            activeNotice(task)?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString() == preview
        }
        val notification = checkNotNull(activeNotice(task))
        val title = notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        assertTrue(title.endsWith(": ${task.label}"))
        assertEquals(preview, notification.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString())
        // URI and Activity component are part of PendingIntent identity. Lookup
        // only: do not create a correct token that could mask a wrong destination.
        val expected = PendingIntent.getActivity(app, noticeId(task),
            OwnScheme.intent(app, Uri.parse("minis://session/$session"), flags = 0),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
        val actual = checkNotNull(notification.contentIntent)
        assertEquals(app.packageName, actual.creatorPackage)
        assertEquals(checkNotNull(expected), actual)
    }

    private fun assertHandoffReleased(taskId: String) {
        val elapsed = Regex("task ${Regex.escape(taskId)} handoff done in ([0-9]+)ms")
        await("receiver finished before the SSE terminal", 5_000) {
            // The production receipt is logged only *after* PendingResult.finish().
            val time = receiverLines().firstNotNullOfOrNull { elapsed.matchEntire(it)?.groupValues?.get(1)?.toLong() }
            time != null && time < 8_000
        }
    }

    private fun fireCount(taskId: String): Int = receiverLines().count { it == "fire received: task=$taskId" }

    private fun receiverLines(): List<String> {
        val fd = instrumentation.uiAutomation.executeShellCommand("logcat -d -b main --pid=${Process.myPid()} -v raw")
        return ParcelFileDescriptor.AutoCloseInputStream(fd).bufferedReader().useLines { lines ->
            // Only test-local assertions use these lines; no app logcat is copied or exported.
            lines.filter { it.startsWith("fire received: task=") || " handoff done in " in it }.toList()
        }
    }

    private fun rows(session: String): List<MessageEntity> = query { app.chatRepository.dao.loadMessages(session) }

    private fun text(row: MessageEntity): String = JSONArray(row.partsJson).let { parts ->
        (0 until parts.length()).map(parts::getJSONObject).filter { it.optString("type") == "text" }
            .joinToString("") { it.getString("value") }
    }

    private fun fixtureSession(title: String, binding: String): String = query {
        val chats = app.chatRepository
        val id = chats.createSession(LocalOpenAiFixture.MODEL_ID, title = title, memoryEnabled = false).id
        chats.updateSessionBinding(id, binding, LocalOpenAiFixture.MODEL_ID)
        fun parts(value: String) = JSONArray().put(JSONObject().put("type", "text").put("value", value)).toString()
        chats.appendMessage(id, "user", parts(PRIOR_USER))
        chats.appendMessage(id, "assistant", parts(PRIOR_REPLY))
        id
    }

    private fun deleteSession(id: String) {
        main { HeadlessChatRunner.forget(id); ChatViewModelStore.release(id) }
        query { app.chatRepository.deleteSession(id) }
    }

    private fun vm(session: String): ChatViewModel = main {
        ViewModelProvider(ChatViewModelStore.ownerFor(session), ChatViewModel.factory(session, app.chatRepository,
            app.providerRepository, app, app.memoryRepository, app.skillRepository, app.mcpRepository))[ChatViewModel::class.java]
    }.also { model ->
        query { model.nmAwaitRoutineSessionLoaded() }
        await("VM resolved the local entry", 8_000) { model.activeEntryId.value != null }
    }

    private fun streamingPartial(vm: ChatViewModel, partial: String): Boolean =
        // During SSE the canonical rows do not yet have the rendered text.
        vm.isStreaming.value && vm.streamingById.value.values.any { it.content == partial }

    private fun <T> main(block: () -> T): T = query { withContext(Dispatchers.Main) { block() } }

    private fun <T> query(block: suspend () -> T): T = runBlocking { withTimeout(12_000) { block() } }

    private fun await(what: String, timeoutMs: Long, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        do {
            if (condition()) return
            SystemClock.sleep(100)
        } while (SystemClock.elapsedRealtime() < deadline)
        throw AssertionError("Timed out waiting for $what")
    }
}
