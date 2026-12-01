"""Static integration checks, not a Compose, network, or on-device test."""

import unittest
from pathlib import Path

VM = (
    Path(__file__).resolve().parents[1]
    / "android/src/android/app/src/main/java/com/openminis/app/ui/chat/ChatViewModel.kt"
)


class ImageRetryIntegration(unittest.TestCase):
    def test_only_local_failed_image_offers_retry_and_dispatches_normally(self):
        text = VM.read_text()
        send = text.split("private fun nmSendMessage(text:", 1)[1].split(
            "private fun nmReferenceEdit(", 1
        )[0]
        for guard in (
            'APPLICATION_ID == "ai.tama.assistant.tamav2test"',
            "petGeneration != null",
            "_attachments.value.isEmpty()",
            "_pastedTexts.value.isEmpty()",
            "_editingMessageId.value == null",
            "!_hasInjectedShareContent.value",
            "nmImageRetryOffer.consume(",
            "nmStartImageShortcut(text, petGeneration, retry)",
        ):
            self.assertIn(guard, send)
        execute = text.split("private fun nmStartImageShortcut", 1)[1].split(
            "private fun nmContinueShortcutQueue", 1
        )[0]
        for guard in (
            "!reply.success",
            "_promptQueue.value.isEmpty()",
            "activeSessionId == sid",
            "nm_image_retry_question",
            "nmImageRetryOffer.offer(",
            "nmRunImageShortcut(sid, image",
        ):
            self.assertIn(guard, execute)
        self.assertIn("(image as? Shortcut.Image)?.takeIf", execute)
        self.assertNotIn("setAllowUnverifiedAutomaticCost", execute)

    def test_explicit_image_command_does_not_entangle_chat_or_queue(self):
        text = VM.read_text()
        entry = text.split("private fun nmSendMessage(text:", 1)[1].split(
            "private fun nmReferenceEdit(", 1
        )[0]
        self.assertIn("image = { image -> nmStartImageShortcut", entry)
        self.assertIn("if (imageCommand) nmShowImageCommandHint(text)", entry)
        self.assertNotIn("AutoModelStore.enabled(", entry)
        self.assertNotIn("_nmProfileOverride", entry)
        queue = text.split("private fun nmEnqueuePrompt(", 1)[1].split(
            "val prompt = QueuedPrompt", 1
        )[0]
        self.assertIn("if (nmLocalImageCommand(trimmed, petGeneration))", queue)
        self.assertIn("nmShowImageCommandHint(text)", queue)

    def test_reference_edit_precedes_chat_and_keeps_its_media_local_on_reload(self):
        text = VM.read_text()
        send = text.split("private fun nmSendMessage(text:", 1)[1].split(
            "private fun nmReferenceEdit(", 1
        )[0]
        self.assertLess(
            send.index("nmReferenceEdit(text"), send.index("ImageShortcutEligibility.dispatch(")
        )
        self.assertLess(send.index("nmReferenceEdit(text"), send.index("nmInterceptAvatar("))
        local = text.split("private fun nmStartImageShortcut(", 1)[1].split(
            "private fun nmContinueShortcutQueue(", 1
        )[0]
        self.assertIn("ReferenceEditAttachment.store(mediaStore, sid", local)
        self.assertIn("isLocalReferenceEdit = true", local)
        self.assertNotIn("prepareUserAttachments(", local)
        self.assertNotIn("runAgentLoop(", local)
        replay = text.split("private fun MessageEntity.toLLMMessage()", 1)[1].split(
            "private fun parseToolParams(", 1
        )[0]
        self.assertIn("if (localReferenceEdit) continue", replay)
        self.assertIn("if (isInterrupted && !nmLastUserReferenceEdit())", text)
        self.assertIn("if (nmLastUserReferenceEdit()) { nmOneTurnProvider = null; return }", text)
        self.assertIn("all.takeWhile { it.referenceEdit == null }", text)
        self.assertIn("next.referenceEdit?.let { edit ->", text)

    def test_stored_reference_cannot_be_loaded_into_the_chat_composer(self):
        text = VM.read_text()
        editor = text.split("fun editMessage(messageId: String)", 1)[1]
        self.assertLess(
            editor.index("msg.isLocalReferenceEdit) return null"),
            editor.index("var text = msg.content"),
        )
        screen = VM.with_name("ChatScreen.kt").read_text()
        self.assertIn(
            "onRetry = if (isStreaming || item.message.isLocalReferenceEdit) null", screen
        )
        self.assertIn(
            "onEdit = if (isStreaming || item.message.isQueued || item.message.isLocalReferenceEdit) null",
            screen,
        )

    def test_legacy_agnes_bindings_are_rejected_before_chat_client_creation(self):
        text = VM.read_text()
        restore = text.split("private fun restoreFromBinding(", 1)[1].split(
            "private fun resolveProviderFromGroup", 1
        )[0]
        self.assertLess(
            restore.index("AgnesImages.imageOnlyInTest(entry.model.id)) return false"),
            restore.index("currentProvider = nmCreateProvider"),
        )
        group = text.split("private fun resolveProviderFromGroup(", 1)[1].split(
            "fun selectGroup", 1
        )[0]
        self.assertIn(
            ".filterNot { ai.tama.media.AgnesImages.imageOnlyInTest(it.model.id) }", group
        )
        self.assertIn("!ai.tama.media.AgnesImages.imageOnlyInTest(modelId)", text)


if __name__ == "__main__":
    unittest.main()
