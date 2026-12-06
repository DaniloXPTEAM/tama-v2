"""The CI summary must print only closed, locally authored categories."""

import importlib.util
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parents[1] / "scripts/android/summarize-build-failure.py"
spec = importlib.util.spec_from_file_location("summary", SCRIPT)
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)


class FailureSummary(unittest.TestCase):
    def test_categories_are_fixed_and_unknown_stays_unknown(self):
        self.assertEqual(
            ["Compiler reported an error"], module.categories("e: file:/fixture.kt: failure", 1)
        )
        self.assertEqual(
            ["Resource pressure or terminated build process may be involved"],
            module.categories("", 137),
        )
        self.assertEqual(
            ["No known failure category was found in the captured build output"],
            module.categories("unrecognized", 1),
        )

    def test_unit_test_diagnostics_distinguish_assertions_from_missing_filters(self):
        for message, category in (
            (
                "There were failing tests. See the report at: file:///fixture",
                "Gradle reported failing unit tests",
            ),
            (
                "No tests found for given includes: [fixture]",
                "Gradle found no tests for the selected filters",
            ),
        ):
            self.assertEqual([category], module.categories(message, 1))

    def test_workflow_keeps_delivery_secrets_out_and_uploads_only_after_qa(self):
        workflow = (SCRIPT.parents[2] / ".github/workflows/android.yml").read_text()
        for step, log in (
            ("Assemble debug-signed Test APK", "tama-assemble.log"),
            ("Run parallel routing, key probe and history tests", "tama-unit-tests.log"),
            ("Compile parallel Compose instrumentation locally", "tama-compose-compile.log"),
        ):
            body = workflow.split(f"- name: {step}", 1)[1].split("- name:", 1)[0]
            for part in (
                "umask 077",
                "status=$?",
                'exit "$status"',
                "summarize-build-failure.py",
                f'> "$RUNNER_TEMP/{log}" 2>&1',
                f'rm -f "$RUNNER_TEMP/{log}"',
            ):
                self.assertIn(part, body)
            cleanup = workflow.split("- name: Remove temporary build logs", 1)[1]
            self.assertIn(f'"$RUNNER_TEMP/{log}"', cleanup)
            self.assertNotIn(f'cat "$RUNNER_TEMP/{log}"', workflow)
            self.assertNotIn(f'tee "$RUNNER_TEMP/{log}"', workflow)

        self.assertLess(
            workflow.index("- name: Assemble debug-signed Test APK"),
            workflow.index("- name: Verify separate APK identities locally"),
        )
        self.assertLess(
            workflow.index("- name: Verify separate APK identities locally"),
            workflow.index("- name: Check Android wiring and local SQLite fixture"),
        )
        self.assertLess(
            workflow.index("- name: Check Android wiring and local SQLite fixture"),
            workflow.index("- name: Run parallel routing, key probe and history tests"),
        )
        self.assertLess(
            workflow.index("- name: Run parallel routing, key probe and history tests"),
            workflow.index("- name: Run normal debug isolation tests"),
        )
        compose = workflow.index("- name: Compile parallel Compose instrumentation locally")
        artifact = workflow.index("- name: Upload verified Test APK as a GitHub Actions artifact")
        cleanup_step = workflow.index("- name: Remove temporary build logs")
        self.assertLess(workflow.index("- name: Run normal debug isolation tests"), compose)
        self.assertLess(compose, artifact)
        self.assertLess(artifact, cleanup_step)
        artifact_config = workflow[artifact:cleanup_step]
        self.assertIn("if: ${{ success() }}", artifact_config)
        self.assertIn("actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9", artifact_config)
        self.assertIn(
            "path: android/src/android/app/build/outputs/apk/tamaTest/app-tamaTest.apk",
            artifact_config,
        )
        self.assertIn("retention-days: 7", artifact_config)
        self.assertIn("steps.test_apk_artifact.outputs.artifact-url", workflow)
        self.assertNotIn("app-debug.apk", artifact_config)
        for forbidden in (
            "TAMA_TEST_DRIVE_OAUTH_JSON",
            "TAMA_TEST_KEYSTORE_BASE64",
            "TAMA_TEST_STORE_PASSWORD",
            "TAMA_TEST_KEY_ALIAS",
            "TAMA_TEST_KEY_PASSWORD",
            "deliver-private-drive.py",
            "deliver_to_drive",
            "steps.signer",
            "tama-private-apk-delivery",
            "tama-public-apk-artifact",
            "secrets.",
        ):
            self.assertNotIn(forbidden, workflow)

    def test_compiler_locations_include_only_checkout_kotlin_file_and_line(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            relative = "android/src/android/app/src/main/java/Fixture.kt"
            file = root / relative
            file.parent.mkdir(parents=True)
            file.write_text("package fixture")
            text = (
                f"e: file://{file}:18:7 fictional-sensitive-detail\n"
                "e: file:///tmp/private/Hidden.kt:18:9 denied\n"
                f"e: file://{file}:18:9 duplicate\n"
            )
            self.assertEqual([(relative, 18)], module.compiler_locations(text, root))

    def test_dependency_and_compiler_phases_do_not_echo_task_or_repository_values(self):
        text = (
            "Execution failed for task ':app:compileTamaTestAndroidTestKotlin'.\n"
            "Execution failed for task ':app:privateTaskTokenABC'.\n"
            "Could not resolve all files for configuration 'sensitive-config'.\n"
            "Could not GET 'https://unit.invalid/fixture-token'.\n"
        )
        self.assertEqual(
            [
                "Android Kotlin compilation task",
                "Gradle classpath or configuration resolution",
                "Dependency fetch or connection failure",
            ],
            module.failed_task_categories(text),
        )

    def test_junit_locations_are_limited_to_checkout_test_sources(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            relative = "android/src/android/app/src/test/java/fixture/FixtureTest.kt"
            file = root / relative
            file.parent.mkdir(parents=True)
            file.write_text(
                "package fixture\nclass FixtureTest {\n    fun `an assertion`() {}\n}\n"
            )
            reports = root / "reports"
            reports.mkdir()
            (reports / "TEST-fixture.FixtureTest.xml").write_text("""<testsuite>
                <testcase classname="fixture.FixtureTest" name="an assertion">
                    <failure message="fixture-private-text">fixture-private-text
                        at fixture.FixtureTest$an assertion$1.invokeSuspend(FixtureTest.kt:3)
                    </failure>
                </testcase>
                <testcase classname="fixture.FixtureTest" name="an assertion()">
                    <failure message="fixture-private-text"/>
                </testcase>
                <testcase classname="fixture.UntrackedTest" name="fixture-private-text"><failure/></testcase>
                <testcase classname="fixture.FixtureTest" name="fixture-private-text"/>
            </testsuite>""")
            self.assertEqual([(relative, 3)], module.unit_test_locations(reports, root))

    def test_log_data_is_never_echoed(self):
        fixture = "fixture-private-token-XYZ123"
        with tempfile.TemporaryDirectory() as tmp:
            file = Path(tmp) / "output"
            file.write_text(f"could not resolve {fixture}\n{fixture}\n")
            result = subprocess.run(
                [sys.executable, str(SCRIPT), str(file), "1"],
                check=True,
                capture_output=True,
                text=True,
            )
        self.assertNotIn(fixture, result.stdout + result.stderr)
        self.assertIn("Dependency resolution or network failure may be involved", result.stdout)


if __name__ == "__main__":
    unittest.main()
