package ai.tama.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticReportTest {
    private fun snapshot() = DiagnosticReport.Snapshot(
        version = DiagnosticReport.version("1.0.9-tama.1"),
        versionCode = 530,
        variant = DiagnosticReport.variant("ai.tama.assistant.tamav2test", "tamaTest"),
        androidApi = 35,
        architecture = DiagnosticReport.architecture(listOf("arm64-v8a", "armeabi-v7a")),
        selectedProfile = DiagnosticReport.SelectedProfile.AUTO,
        lastProfile = DiagnosticReport.LastProfile.FULL,
        streaming = DiagnosticReport.TriState.NO,
        compacting = DiagnosticReport.TriState.NO,
        lastFailure = DiagnosticReport.Failure(DiagnosticReport.FailureKind.RATE_LIMITED, 429),
    )

    @Test fun `the report contains only the documented fixed fields`() {
        val report = DiagnosticReport.format(snapshot())
        assertEquals(
            setOf(
                "app_version", "app_version_code", "build", "application_id", "android_api",
                "architecture", "profile_selected", "profile_last", "response_in_progress",
                "compacting", "last_error_kind", "last_error_http",
            ),
            report.lineSequence().drop(1).map { it.substringBefore('=') }.toSet(),
        )
        assertTrue(report.startsWith("TAMA_DIAGNOSTIC v1\n"))
        assertTrue(report.contains("app_version=1.0.9-tama.1"))
        assertTrue(report.contains("application_id=ai.tama.assistant.tamav2test"))
        assertTrue(report.contains("profile_last=FULL"))
        assertTrue(report.contains("last_error_kind=RATE_LIMITED\nlast_error_http=429"))
    }

    @Test fun `arbitrary build and device strings cannot enter the report`() {
        val conversation = "private-conversation-canary"
        val credential = "fake-credential-canary"
        val address = "private-host-canary"
        val bad = snapshot().copy(
            version = DiagnosticReport.version("$conversation-$credential"),
            variant = DiagnosticReport.variant(credential, address),
            architecture = DiagnosticReport.architecture(listOf(conversation, address)),
        )
        val report = DiagnosticReport.format(bad)
        listOf(conversation, credential, address).forEach { assertFalse(report.contains(it)) }
        assertTrue(report.contains("app_version=UNAVAILABLE"))
        assertTrue(report.contains("application_id=UNAVAILABLE"))
        assertTrue(report.contains("architecture=OTHER"))
    }

    @Test fun `invalid numbers and missing state are explicit instead of guessed`() {
        val bad = snapshot().copy(
            version = DiagnosticReport.Version(-1, 0, 0, null),
            versionCode = -1,
            androidApi = 999,
            lastFailure = DiagnosticReport.Failure(DiagnosticReport.FailureKind.OTHER, 999),
        )
        val report = DiagnosticReport.format(bad)
        assertTrue(report.contains("app_version=UNAVAILABLE"))
        assertTrue(report.contains("app_version_code=UNAVAILABLE"))
        assertTrue(report.contains("android_api=UNAVAILABLE"))
        assertTrue(report.endsWith("last_error_http=UNAVAILABLE"))
        assertEquals(DiagnosticReport.TriState.UNAVAILABLE, DiagnosticReport.flag(null))
        assertNull(DiagnosticReport.version("1.0.9-suffix-with-untrusted-data"))
    }

    @Test fun `the known Test suffix and explicit local reasons need no raw logs`() {
        val version = DiagnosticReport.version("1.0.9-tama.1-teste.3")
        assertEquals(3, checkNotNull(version).testRevision)
        for (kind in listOf(DiagnosticReport.FailureKind.TOOL_CALL_AS_TEXT,
            DiagnosticReport.FailureKind.MODEL_COST_UNVERIFIED, DiagnosticReport.FailureKind.FREE_CHAT_NOT_ALLOWED,
            DiagnosticReport.FailureKind.VISION_COST_UNVERIFIED, DiagnosticReport.FailureKind.VISION_UNAVAILABLE)) {
            val report = DiagnosticReport.format(snapshot().copy(version = version,
                lastFailure = DiagnosticReport.Failure(kind, null)))
            assertTrue(report.contains("app_version=1.0.9-tama.1-teste.3\n"))
            assertTrue(report.endsWith("last_error_kind=$kind\nlast_error_http=UNAVAILABLE"))
        }
        assertNull(DiagnosticReport.version("1.0.9-tama.1-teste.3-arbitrary"))
        assertNull(DiagnosticReport.version("1.0.9-teste.3"))
        assertTrue(DiagnosticReport.format(snapshot().copy(version = version, variant = DiagnosticReport.Variant.NORMAL_DEBUG))
            .contains("app_version=UNAVAILABLE"))
    }

    @Test fun `image witness is separate from current profile and previous HTTP error`() {
        val attempt = DiagnosticReport.ImageAttempt(true, false, true, DiagnosticReport.SelectedProfile.AUTO,
            DiagnosticReport.LastProfile.NOT_USED, DiagnosticReport.ImageLane.AUTOMATIC_VISION,
            DiagnosticReport.ImageStage.AUTO_SELECTION, approval = DiagnosticReport.ImageApproval.NOT_APPLICABLE,
            outcome = DiagnosticReport.ImageOutcome.VISION_APPROVAL_MISSING, plannedProfile = DiagnosticReport.LastProfile.BASIC)
        val report = DiagnosticReport.format(snapshot().copy(imageAttempt = attempt))
        for (line in listOf("profile_last=FULL", "last_error_http=429", "image_automatic_selection=YES",
            "image_general_cost_allowed=NO", "image_automatic_cost_allowed=YES", "image_profile_selected=AUTO",
            "image_profile_planned=BASIC", "image_profile_effective=NOT_USED", "image_lane=AUTOMATIC_VISION", "image_stage=AUTO_SELECTION",
            "image_route=NONE", "image_dispatch=NOT_SENT", "image_operation_approval=NOT_APPLICABLE",
            "image_outcome=VISION_APPROVAL_MISSING")) assertTrue(line, line in report.lineSequence().toList())
        val normal = DiagnosticReport.format(snapshot().copy(imageAttempt = attempt, variant = DiagnosticReport.Variant.NORMAL_DEBUG))
        assertFalse(normal.contains("image_"))
    }

    @Test fun `eligibility reports per-row gates without copying the local model labels`() {
        val requires = setOf(DiagnosticReport.Requirement.CHAT, DiagnosticReport.Requirement.VISION)
        val gate = DiagnosticReport.EligibilityGate.SELECTED
        val selection = LocalEligibility.capture(requires, 40, 39, label = { "PRIVATE-MODEL-$it" }) { index ->
            DiagnosticReport.EligibilityRow(0,
                if (index == 0) setOf(DiagnosticReport.Requirement.VISION) else emptySet(),
                index != 1, if (index == 0) DiagnosticReport.PriceEvidence.LIST_PRICE else DiagnosticReport.PriceEvidence.UNKNOWN,
                when (index) {
                    0 -> DiagnosticReport.EligibilityGate.FREE_ONLY_BLOCKED
                    1 -> DiagnosticReport.EligibilityGate.NOT_APPROVED
                    39 -> gate
                    else -> DiagnosticReport.EligibilityGate.NOT_SELECTED
                })
        }
        val attempt = DiagnosticReport.ImageAttempt(true, false, false, DiagnosticReport.SelectedProfile.AUTO,
            DiagnosticReport.LastProfile.NOT_USED, DiagnosticReport.ImageLane.AUTOMATIC_VISION,
            DiagnosticReport.ImageStage.AUTO_SELECTION, eligibility = selection.report)
        val report = DiagnosticReport.format(snapshot().copy(imageAttempt = attempt))
        val lines = report.lineSequence().toSet()
        assertTrue("image_selection_needs=CHAT,VISION" in lines)
        assertTrue("image_selection_selected=C40" in lines)
        assertTrue("image_selection_candidates=40" in lines)
        assertTrue("image_selection_C1=gate:FREE_ONLY_BLOCKED;missing:VISION;approved:YES;price:LIST_PRICE" in lines)
        assertTrue("image_selection_C2=gate:NOT_APPROVED;missing:NONE;approved:NO;price:UNKNOWN" in lines)
        assertTrue("image_selection_C40=gate:SELECTED;missing:NONE;approved:YES;price:UNKNOWN" in lines)
        assertTrue("image_dispatch=NOT_SENT" in lines)
        assertEquals(DiagnosticReport.MAX_ELIGIBILITY_ROWS, lines.count { it.startsWith("image_selection_C") })
        assertEquals(40 to "PRIVATE-MODEL-39", selection.labels.last())
        assertFalse(report.contains("PRIVATE-MODEL"))
    }

    @Test fun `only known variants and processor names are shown`() {
        assertEquals(DiagnosticReport.Variant.NORMAL_DEBUG,
            DiagnosticReport.variant("ai.tama.assistant", "debug"))
        assertEquals(DiagnosticReport.Variant.NORMAL_RELEASE,
            DiagnosticReport.variant("ai.tama.assistant", "release"))
        assertEquals(DiagnosticReport.Variant.OTHER,
            DiagnosticReport.variant("ai.tama.assistant", "tamaTest"))
        assertEquals(DiagnosticReport.Architecture.OTHER, DiagnosticReport.architecture(emptyList()))
        assertEquals(DiagnosticReport.Architecture.X86_64,
            DiagnosticReport.architecture(listOf("unknown", "x86_64")))
    }
}
