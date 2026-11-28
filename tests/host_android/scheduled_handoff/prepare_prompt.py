"""Run selected VM paths over fake Room, provider, UI rows and notifications.

The controlled-loop cases also use the real post-loop settlement, queue drain,
tracker publication and sync-idle observer. The model and setup are scripted.
"""

import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
MAIN = HERE.parents[2] / "android/src/android/app/src/main/java"


def section(source: str, start: str, end: str) -> str:
    if source.count(start) != 1 or source.count(end) != 1:
        raise RuntimeError(f"Cannot uniquely locate {start!r} and {end!r}")
    return start + source.split(start, 1)[1].split(end, 1)[0]


def insert(fixture: str, marker: str, source: str) -> str:
    if fixture.count(marker) != 1:
        raise RuntimeError(f"Cannot insert at {marker!r}")
    return fixture.replace(marker, source.rstrip(), 1)


def with_lifecycle(fixture: str, vm: str) -> str:
    send_loop = section(
        vm,
        "                        var headlessLoopFailed = false",
        '                AppLogger.info(TAG_STREAM, "send streamJob EXIT")',
    )
    idle = section(
        vm,
        "            var nmWasStreaming = false",
        "\n        }\n        // [T-session-paused-badge-active-false-positive]",
    )
    # Test-only observation signal, after the real idle feedback ran.
    idle = insert(
        idle,
        "                nmWasStreaming = streaming",
        "                nmWasStreaming = streaming\n"
        "                if (!streaming) check(controlled.idle.trySend(Unit).isSuccess)",
    )
    stop = section(vm, "    fun cancelStream() {", "    private fun resumeQueueAfterCancel() {")
    for marker, snippet in (
        (
            "    // @launch-stream",
            section(
                vm,
                "    private fun nmLaunchStream(",
                "    // Identifies the direct-image lifecycle",
            ),
        ),
        (
            "    // @drain-queue",
            section(
                vm,
                "    private fun nmTakeQueuedBatch():",
                "    private suspend fun injectQueuedPromptsAsNewTurn(",
            )
            + section(
                vm,
                "    private suspend fun drainQueuedPrompts(",
                "    // nanoMuse: StarPrompt counts",
            ),
        ),
        (
            "    // @publishing",
            section(
                vm,
                "    private fun publishOverlayReplyExcerpt(",
                "    // nanoMuse: read only this job's",
            )
            + section(vm, "    private fun finishStoppedReply(", "    fun cancelStream() {"),
        ),
        (
            "            // @settle-and-drain",
            section(
                send_loop,
                "                        var headlessLoopFailed = false",
                '                        AppLogger.info(TAG_STREAM, "send drainQueuedPrompts RETURN")',
            ),
        ),
        (
            "                // @finish-tracked",
            section(
                send_loop,
                "                            finishTrackedReply(trackedSessionId, trackedTurnId,",
                "                        } finally {",
            ),
        ),
        ("            // @idle-observer", idle),
        (
            "        // @stop-publish",
            section(
                stop,
                "        finishStoppedReply(stoppedBinding,",
                "        if (stoppedImageShortcut) {",
            ),
        ),
    ):
        fixture = insert(fixture, marker, snippet)
    return fixture


def prepare(output: Path) -> None:
    vm = (MAIN / "com/openminis/app/ui/chat/ChatViewModel.kt").read_text(encoding="utf-8")
    fixture = (HERE / "stubs/ChatViewModel.kt").read_text(encoding="utf-8")
    for marker, start, end in (
        (
            "    // @verified-admission",
            "    private fun nmHeadlessHasLocalComposerState(): Boolean =",
            "    fun sendMessage(text: String) = nmSendMessage",
        ),
        (
            "    // @send-prefix",
            "    private fun sendMessage(\n",
            "        // T180: allow attachments-only sends",
        ),
        (
            "        // @accept-prompt",
            "        _isStreaming.value = true\n        nmHeadlessReceipt = headless",
            "        // [T-android-thinking-indicator-linger] Invariant sweep:",
        ),
        (
            "            // @save-mark",
            "            headless?.saved(persistedUser.id)",
            "            // nanoMuse: only a person's saved line counts",
        ),
        (
            "        // @stop-prefix",
            "        // nanoMuse: request local Stop before publishing idle",
            "        // nanoMuse: block registrations while retiring BOTH",
        ),
    ):
        fixture = insert(fixture, marker, section(vm, start, end))
    fixture = with_lifecycle(fixture, vm)
    # Copy the snapshot call and relevant system-prompt fragments. The rest is fixture text.
    capture = section(
        vm,
        "    private fun nmCapturePromptInput(",
        "    // nanoMuse: an optional local, count-only snapshot for /prompt-size.",
    )
    session = section(
        vm, "            PromptSize.Section.SESSION to", "            PromptSize.Section.GOALS to"
    )
    routine_section = (
        "        ) + listOfNotNull(routineFraming?.let { PromptSize.Section.ROUTINE to it })"
    )
    if vm.count(routine_section) != 1 or fixture.count("    // @capture-prompt") != 1:
        raise RuntimeError("Cannot extract the owned routine prompt section")
    prompt_slice = (
        capture
        + """
    private fun buildSystemPrompt(onSnapshot: (PromptProfiles.Input) -> Unit, routineFraming: String?) {
        val sessionKey = session
        val volatile = listOf(
"""
        + session
        + routine_section
        + """
        onSnapshot(PromptProfiles.Input("identity", "identity", emptyList(), volatile, null))
    }
"""
    )
    fixture = fixture.replace("    // @capture-prompt", prompt_slice.rstrip(), 1)
    (output / "ChatViewModel.kt").write_text(fixture, encoding="utf-8")

    # Also run the actual Feed parser/notice code over an in-memory fixture store.
    feed = (MAIN / "io/github/nanomuse/feed/FeedFlow.kt").read_text(encoding="utf-8")
    notices = section(
        feed,
        "    fun afterTurn(context: Context",
        "    /** Appended to the system prompt of the feed's conversation",
    )
    fixture = (HERE / "stubs/FeedFlow.kt").read_text(encoding="utf-8")
    for marker, prefix in (
        ("// @feed-parser", "    private val block = Regex("),
        ("// @feed-block", "    const val BLOCK = "),
        ("// @feed-recent-state", "    /** Titles the last feed run wrote"),
    ):
        extract = (
            section(feed, prefix, "    fun init(context: Context)").rstrip()
            if marker == "// @feed-recent-state"
            else next(line for line in feed.splitlines() if line.startswith(prefix))
        )
        fixture = fixture.replace("    " + marker, extract, 1)
    for sig, statement in (
        (
            "    fun notifyIfFeed(context: Context, task: ScheduledTask): Boolean {",
            "(context as MinisApp).feedNoticeChecks.add(task.id)",
        ),
        (
            "    internal fun afterAlarmPrompt(context: Context, task: ScheduledTask, sessionId: String, reply: String): Boolean {",
            "(context as MinisApp).verifiedFeedReplies.add(reply)",
        ),
    ):
        if notices.count(sig) != 1:
            raise RuntimeError(f"Cannot model {sig!r}")
        notices = notices.replace(sig, sig + "\n        " + statement, 1)
    (output / "FeedFlow.kt").write_text(
        fixture.replace("    // @feed-notices", notices.rstrip(), 1), encoding="utf-8"
    )


if __name__ == "__main__":
    prepare(Path(sys.argv[1]))
