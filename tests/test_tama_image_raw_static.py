"""Static wiring checks; does not exercise Compose or a real model."""

import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1] / "android/src/android/app/src/main/java"


class ImageRawWiring(unittest.TestCase):
    def test_parallel_filter_covers_followups_and_preserves_native_events(self):
        vm = (ROOT / "com/openminis/app/ui/chat/ChatViewModel.kt").read_text()
        dispatch = vm.split("val sourceStream =", 1)[1].split("visibleStream.collect", 1)[0]
        self.assertIn("val visibleStream = if (tamaV2Test)", dispatch)
        self.assertIn("ImageToolStream.filter(sourceStream", dispatch)
        self.assertIn("else sourceStream", dispatch)
        self.assertIn("nmImageGuard.newTurn(handled.explicitImageRequest)", vm)
        stream = (ROOT / "ai/tama/media/ImageToolStream.kt").read_text()
        self.assertIn("if (chunk is LLMStreamChunk.Text)", stream)
        self.assertIn("emit(chunk)", stream)
        self.assertNotIn("execute(", stream)

    def test_raw_transcript_notice_is_local_and_does_not_erase_structured_events(self):
        vm = (ROOT / "com/openminis/app/ui/chat/ChatViewModel.kt").read_text()
        filter_callback = vm.split("ImageToolStream.filter(sourceStream) {", 1)[1].split(
            "else sourceStream", 1
        )[0]
        self.assertIn(
            "nmRewindToolTranscript(allToolBlocks, turnStartBlockIndex, turnTextSb, pendingChunkSb)",
            filter_callback,
        )
        self.assertIn("clearStreamFlushState(assistantId)", filter_callback)
        self.assertNotIn("toolCalls.clear()", filter_callback)
        self.assertIn("turnStartBlockIndex = nmInstallFallbackNotice(", vm)
        self.assertIn("nmTextToolTranscript && toolCalls.isEmpty()", vm)
        self.assertIn("tamaV2Test && !transcriptOnly && (turnFinishReason == null", vm)
        self.assertIn(
            "val nmModelTextPresent = !nmTextToolTranscript && turnTextSb.isNotBlank()", vm
        )
        witness = vm.split("val completedOwnKeyReply =", 1)[1].split("val assistantParts", 1)[0]
        self.assertIn("!nmTextToolTranscript && modelText.isNotBlank()", witness)
        saved = vm.split("val terminalAssistantId = persistAssistantTurn", 1)[1]
        terminal, remaining = saved.split("// [T-error-persist-android] Empty-response hint", 1)
        self.assertIn("if (localToolTranscript)", terminal)
        self.assertIn("handledLocally = true", terminal)
        self.assertIn("onTerminalFailure()", terminal)
        self.assertIn("break", terminal)
        self.assertNotIn("onTerminalAssistantSaved(", terminal)
        self.assertIn("onTerminalAssistantSaved(terminalAssistantId", remaining)
        for path in ROOT.parent.glob("res/values*/nm_strings.xml"):
            line = next(
                (
                    line
                    for line in path.read_text().splitlines()
                    if 'name="nm_image_raw_tool_text"' in line
                ),
                "",
            )
            self.assertNotIn("/imagem", line, str(path))

    def test_missing_local_image_file_does_not_build_a_preview(self):
        renderer = (ROOT / "com/openminis/app/ui/chat/StreamingMarkdownText.kt").read_text()
        image = renderer.split("is MdBlock.Image -> {", 1)[1].split("is MdBlock.Video", 1)[0]
        self.assertIn('block.url.startsWith("minis://attachments/") && file == null', image)
        guard = image.split("file == null) {", 1)[1].split("SubcomposeAsyncImage(", 1)[0]
        self.assertIn("R.string.filepreview_image_load_error", guard)
        self.assertIn("return", guard)


if __name__ == "__main__":
    unittest.main()
