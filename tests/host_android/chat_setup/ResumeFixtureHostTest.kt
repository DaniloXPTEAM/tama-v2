package ai.tama.chat

import com.openminis.app.BuildConfig
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import testfixtures.resume.ChatMessage
import testfixtures.resume.LLMMessage
import testfixtures.resume.QueuedPrompt
import testfixtures.resume.ResumeFixture
import testfixtures.resume.ResumeRepository

/** Extracted resume preparation, with fake persistence and no real stream, VM, or Android. */
class ResumeFixtureHostTest {
    private fun id() = UUID.randomUUID().toString()
    private fun parallel() { BuildConfig.APPLICATION_ID = "ai.tama.assistant.tamav2test" }

    @Test fun aStoppedLocalEditCannotLaunchChatOnResumeEvenWithAnotherPromptQueued() = runBlocking {
        parallel()
        val repo = ResumeRepository()
        val fixture = ResumeFixture(this, repo, id())
        fixture._messages.value = listOf(
            ChatMessage("user", isLocalReferenceEdit = true),
            ChatMessage("user", isQueued = true),
        )
        fixture.resume()
        assertEquals(null, fixture.streamJob)
        assertTrue(repo.cleared.isEmpty())
        assertTrue(repo.appended.isEmpty())
        assertFalse(fixture.streamStarted.isCompleted)
    }

    @Test fun chatBatchEndsBeforeTheEditorAndOnlyTheFinishedOwnerCanHandItOff() = runBlocking {
        parallel()
        val fixture = ResumeFixture(CoroutineScope(coroutineContext + Dispatchers.Unconfined), ResumeRepository(), id())
        val first = QueuedPrompt("chat before edit")
        val edit = QueuedPrompt("edit with its own original", referenceEdit = "editor")
        val last = QueuedPrompt("chat after edit")
        fixture._promptQueue.value = listOf(first, edit, last)
        fixture._isStreaming.value = true
        val owner = Job().apply { complete() }
        fixture.streamJob = owner
        assertEquals(listOf(first), fixture.takeChatBatch())
        assertTrue(fixture.takeChatBatch().isEmpty())
        assertEquals(listOf(edit, last), fixture._promptQueue.value)

        fixture.finishStream(Job().apply { complete() }) // an earlier stream lost ownership
        assertTrue(fixture._isStreaming.value)
        assertTrue(fixture.handedOff.isEmpty())
        fixture.finishStream(owner)
        assertEquals(listOf(edit), fixture.handedOff)
        assertFalse(fixture._isStreaming.value)
        fixture.finishStream(owner) // Stop or repeat completion has already published idle
        assertEquals(listOf(edit), fixture.handedOff)
    }

    @Test fun cancellationDoesNotStartAnEditorFromTheCompletionCallback() = runBlocking {
        parallel()
        val fixture = ResumeFixture(CoroutineScope(coroutineContext + Dispatchers.Unconfined), ResumeRepository(), id())
        val edit = QueuedPrompt("queued reference", referenceEdit = "editor")
        fixture._promptQueue.value = listOf(edit)
        fixture._isStreaming.value = true
        val owner = Job().apply { cancel() }
        fixture.streamJob = owner
        fixture.finishStream(owner)
        assertFalse(fixture._isStreaming.value)
        assertTrue(fixture.handedOff.isEmpty())
        assertEquals(listOf(edit), fixture._promptQueue.value)
    }

    @Test fun cleanupBeforeDispatchDoesNotWriteOrAddAReminder() = runBlocking {
        parallel()
        val executor = Executors.newSingleThreadExecutor()
        val dispatcher = executor.asCoroutineDispatcher()
        val scopeJob = SupervisorJob()
        val scope = CoroutineScope(scopeJob + dispatcher)
        val blocked = CountDownLatch(1)
        val release = CountDownLatch(1)
        executor.execute { blocked.countDown(); check(release.await(5, TimeUnit.SECONDS)) }
        val session = id()
        val repo = ResumeRepository()
        val fixture = ResumeFixture(scope, repo, session)
        try {
            assertTrue(blocked.await(5, TimeUnit.SECONDS))
            fixture.resume()
            val owner = checkNotNull(fixture.streamJob)
            assertTrue(fixture._isStreaming.value)
            ChatSessionJobs.pauseSession(session)
            ChatSessionJobs.resumeSession(session)
            release.countDown()
            withTimeout(5_000) { owner.join(); fixture._isStreaming.first { !it } }
            assertTrue(owner.isCancelled)
            assertTrue(repo.cleared.isEmpty())
            assertTrue(repo.appended.isEmpty())
            assertEquals(1, fixture.agentHistory.size)
            assertFalse(fixture.streamStarted.isCompleted)
        } finally {
            release.countDown()
            ChatSessionJobs.resumeSession(session)
            scopeJob.cancel()
            dispatcher.close()
        }
    }

    @Test fun cancelledSlowErrorClearCannotStartTheReminderWrite() = runBlocking {
        parallel()
        val session = id()
        val scopeJob = SupervisorJob()
        val repo = ResumeRepository(blockClear = true)
        val fixture = ResumeFixture(CoroutineScope(scopeJob + Dispatchers.Default), repo, session)
        try {
            fixture.resume()
            val owner = checkNotNull(fixture.streamJob)
            withTimeout(5_000) { repo.clearEntered.await() }
            ChatSessionJobs.pauseSession(session)
            ChatSessionJobs.resumeSession(session)
            repo.releaseClear.countDown()
            withTimeout(5_000) { owner.join() }
            assertTrue(owner.isCancelled)
            assertEquals(listOf("$session-assistant"), repo.cleared.toList()) // fake write was already in flight
            assertTrue(repo.appended.isEmpty())
            assertEquals(1, fixture.agentHistory.size)
            assertFalse(fixture.streamStarted.isCompleted)
            assertFalse(fixture._isStreaming.value)
        } finally {
            repo.releaseClear.countDown()
            ChatSessionJobs.resumeSession(session)
            scopeJob.cancel()
        }
    }

    @Test fun cancelledSlowReminderMayPersistButCannotStartTheStream() = runBlocking {
        parallel()
        val session = id()
        val scopeJob = SupervisorJob()
        val repo = ResumeRepository(blockAppend = true)
        val fixture = ResumeFixture(CoroutineScope(scopeJob + Dispatchers.Default), repo, session)
        try {
            fixture.resume()
            val owner = checkNotNull(fixture.streamJob)
            withTimeout(5_000) { repo.appendEntered.await() }
            ChatSessionJobs.pauseSession(session)
            ChatSessionJobs.resumeSession(session)
            repo.releaseAppend.countDown()
            withTimeout(5_000) { owner.join() }
            assertTrue(owner.isCancelled)
            assertEquals(listOf(session), repo.appended.toList()) // fake in-flight write is not undone
            assertEquals(1, fixture.agentHistory.size) // cancelled before in-memory publication
            assertFalse(fixture.streamStarted.isCompleted)
            assertFalse(fixture._isStreaming.value)
        } finally {
            repo.releaseAppend.countDown()
            ChatSessionJobs.resumeSession(session)
            scopeJob.cancel()
        }
    }

    @Test fun anOlderCancelledSetupCannotHideANewerTurn() = runBlocking {
        parallel()
        val session = id()
        val scopeJob = SupervisorJob()
        val repo = ResumeRepository(blockClear = true)
        val fixture = ResumeFixture(CoroutineScope(scopeJob + Dispatchers.Default), repo, session)
        val newerOwner = Job()
        try {
            fixture.resume()
            val oldOwner = checkNotNull(fixture.streamJob)
            withTimeout(5_000) { repo.clearEntered.await() }
            ChatSessionJobs.pauseSession(session)
            ChatSessionJobs.resumeSession(session)
            fixture.streamJob = newerOwner // a later turn has claimed the UI
            fixture._isStreaming.value = true
            repo.releaseClear.countDown()
            withTimeout(5_000) { oldOwner.join() }
            assertTrue(oldOwner.isCancelled)
            assertTrue(newerOwner.isActive)
            assertTrue(fixture.streamJob === newerOwner)
            assertTrue(fixture._isStreaming.value)
            assertFalse(fixture.streamStarted.isCompleted)
        } finally {
            repo.releaseClear.countDown()
            ChatSessionJobs.resumeSession(session)
            newerOwner.cancel()
            scopeJob.cancel()
        }
    }

    @Test fun successfulResumePersistsBeforePublishingTheReminder() = runBlocking {
        parallel()
        val session = id()
        val scopeJob = SupervisorJob()
        val repo = ResumeRepository()
        val fixture = ResumeFixture(CoroutineScope(scopeJob + Dispatchers.Default), repo, session)
        try {
            fixture.resume()
            val owner = checkNotNull(fixture.streamJob)
            withTimeout(5_000) { owner.join() }
            assertFalse(owner.isCancelled)
            assertEquals(listOf("$session-assistant"), repo.cleared.toList())
            assertEquals(listOf(session), repo.appended.toList())
            assertEquals(2, fixture.agentHistory.size)
            assertEquals(LLMMessage.Role.USER, fixture.agentHistory.last().role)
            assertTrue(fixture.streamStarted.isCompleted)
        } finally { scopeJob.cancel() }
    }

    @Test fun resumeWithoutAnAssistantTailDoesNotWriteAReminder() = runBlocking {
        parallel()
        val session = id()
        val scopeJob = SupervisorJob()
        val repo = ResumeRepository()
        val fixture = ResumeFixture(CoroutineScope(scopeJob + Dispatchers.Default), repo, session)
        fixture.agentHistory.clear()
        fixture.agentHistory.add(LLMMessage(LLMMessage.Role.USER, "tool result"))
        try {
            fixture.resume()
            val owner = checkNotNull(fixture.streamJob)
            withTimeout(5_000) { owner.join() }
            assertEquals(listOf("$session-assistant"), repo.cleared.toList())
            assertTrue(repo.appended.isEmpty())
            assertEquals(1, fixture.agentHistory.size)
            assertTrue(fixture.streamStarted.isCompleted)
        } finally { scopeJob.cancel() }
    }

    @Test fun aFailedRequestWithoutASavedAssistantCannotStampAnEarlierReply() = runBlocking {
        parallel()
        val repo = ResumeRepository()
        val fixture = ResumeFixture(this, repo, id())
        val earlier = ChatMessage("assistant", sourceDbIds = listOf("prior-reply"))
        val prompt = ChatMessage("user")
        for (tail in listOf(emptyList(), listOf(ChatMessage("assistant")))) {
            fixture._messages.value = listOf(earlier, prompt) + tail
            assertEquals(null, fixture.errorRow())
            fixture.persistError(fixture.errorRow(), "synthetic-403")
        }
        assertTrue(repo.errorWrites.isEmpty())
    }

    @Test fun aSavedToolTurnKeepsItsRowEvenIfANewerReplyArrivesFirst() = runBlocking {
        parallel()
        val repo = ResumeRepository()
        val fixture = ResumeFixture(this, repo, id())
        val prompt = ChatMessage("user")
        val tool = ChatMessage("assistant", id = "tool-bubble")
        // The queued draft has no saved row and does not retire this turn.
        fixture._messages.value = listOf(prompt, tool, ChatMessage("user", isQueued = true))
        fixture.bindRow("other-session", "tool-bubble", "other-row")
        assertEquals(null, fixture.errorRow())
        fixture.bindRow(fixture.sessionId, "tool-bubble", "first-tool")
        fixture.bindRow(fixture.sessionId, "tool-bubble", "last-tool")
        val target = fixture.errorRow()
        assertEquals("last-tool", target)
        fixture._messages.value += listOf(prompt, ChatMessage("assistant", id = "newer-bubble"))
        fixture.bindRow(fixture.sessionId, "tool-bubble", "late-tool")
        assertEquals(null, fixture.errorRow())
        fixture.bindRow(fixture.sessionId, "newer-bubble", "newer-reply")
        fixture.persistError(target, "synthetic-403")
        assertEquals("newer-reply", fixture.errorRow())
        assertEquals(listOf("last-tool" to "synthetic-403"), repo.errorWrites.toList())
        assertEquals(listOf(fixture.sessionId to "last-tool"), repo.scopedTargets.toList())
    }

    @Test fun stopOnlyCleansTheCurrentUnsealedAssistant() = runBlocking {
        parallel()
        val fixture = ResumeFixture(this, ResumeRepository(), id())
        val prior = ChatMessage("assistant", id = "sealed")
        val user = ChatMessage("user")
        fixture._messages.value = listOf(user, prior)
        assertFalse(fixture.canCleanStoppedAssistant(1)) // Resume has not started a reply yet.
        fixture._messages.value += user
        assertFalse(fixture.canCleanStoppedAssistant(1)) // New prompt before first reply.
        fixture._messages.value += ChatMessage("assistant", id = "current", isStreaming = true)
        fixture._messages.value += ChatMessage("user", isQueued = true)
        assertTrue(fixture.canCleanStoppedAssistant(3))
        assertFalse(fixture.canCleanStoppedAssistant(1))
    }

    @Test fun resumingASavedPromptWithoutAReplyDoesNotClearAnOlderError() = runBlocking {
        parallel()
        val repo = ResumeRepository()
        val fixture = ResumeFixture(this, repo, id())
        fixture._messages.value += ChatMessage("user")
        fixture.agentHistory += LLMMessage(LLMMessage.Role.USER)
        fixture.resume()
        withTimeout(5_000) { checkNotNull(fixture.streamJob).join() }
        assertTrue(repo.cleared.isEmpty())
        assertTrue(repo.appended.isEmpty())
        assertTrue(fixture.streamStarted.isCompleted)
    }

    @Test fun normalPackageKeepsIndependentWritesBeforeTheQueuedSetup() = runBlocking {
        BuildConfig.APPLICATION_ID = "ai.tama.assistant"
        val executor = Executors.newSingleThreadExecutor()
        val dispatcher = executor.asCoroutineDispatcher()
        val scopeJob = SupervisorJob()
        val scope = CoroutineScope(scopeJob + dispatcher)
        val blocked = CountDownLatch(1)
        val release = CountDownLatch(1)
        executor.execute { blocked.countDown(); check(release.await(5, TimeUnit.SECONDS)) }
        val session = id()
        val repo = ResumeRepository()
        val fixture = ResumeFixture(scope, repo, session)
        try {
            assertTrue(blocked.await(5, TimeUnit.SECONDS))
            fixture.resume()
            withTimeout(5_000) { repo.clearDone.await(); repo.appendDone.await() }
            assertEquals(listOf("legacy:$session"), repo.cleared.toList())
            assertEquals(2, fixture.agentHistory.size) // original synchronous history update
            assertFalse(fixture.streamStarted.isCompleted)
            ChatSessionJobs.pauseSession(session)
            ChatSessionJobs.resumeSession(session)
            release.countDown()
            withTimeout(5_000) { fixture.streamStarted.await() }
        } finally {
            release.countDown()
            ChatSessionJobs.resumeSession(session)
            scopeJob.cancel()
            dispatcher.close()
            parallel()
        }
    }
}
