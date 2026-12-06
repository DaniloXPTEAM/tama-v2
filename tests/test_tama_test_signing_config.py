"""Static checks for debug signing and public Test APK artifact delivery."""

import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


class TestApkSigningConfig(unittest.TestCase):
    def test_test_variant_falls_back_to_debug_signing_without_secrets(self):
        build = (ROOT / "android/src/android/app/build.gradle.kts").read_text()
        start = build.index('create("tamaTest")')
        end = (
            build.index('create("release")', start)
            if 'create("release")' in build[start:]
            else len(build)
        )
        test_variant = build[start:end]
        self.assertIn('signingConfigs.findByName("tamaPrivateTest")', test_variant)
        self.assertIn(
            'signingConfig = signingConfigs.findByName("tamaPrivateTest") ?: '
            'signingConfigs.getByName("debug")',
            test_variant,
        )
        self.assertIn('create("tamaPrivateTest")', build)
        self.assertIn('System.getenv("TAMA_TEST_KEYSTORE_FILE")', build)

    def test_workflow_builds_without_signing_secrets_and_publishes_only_test_apk(self):
        workflow = (ROOT / ".github/workflows/android.yml").read_text()
        self.assertIn("Assemble debug-signed Test APK", workflow)
        self.assertIn("Verify separate APK identities locally", workflow)
        self.assertIn("if: ${{ always() }}", workflow)
        self.assertIn("Remove temporary build logs", workflow)
        artifact = workflow.split(
            "- name: Upload verified Test APK as a GitHub Actions artifact", 1
        )[1].split("- name: Show Test APK download link", 1)[0]
        self.assertIn("if: ${{ success() }}", artifact)
        self.assertIn("Tama-V2-Test-${{ github.sha }}", artifact)
        self.assertIn(
            "actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9", artifact
        )
        self.assertIn(
            "path: android/src/android/app/build/outputs/apk/tamaTest/app-tamaTest.apk",
            artifact,
        )
        self.assertIn("retention-days: 7", artifact)
        self.assertIn("if-no-files-found: error", artifact)
        self.assertNotIn("app-debug.apk", artifact)
        self.assertIn("steps.test_apk_artifact.outputs.artifact-url", workflow)
        for forbidden in (
            "secrets.",
            "TAMA_TEST_KEYSTORE_BASE64",
            "TAMA_TEST_STORE_PASSWORD",
            "TAMA_TEST_KEY_ALIAS",
            "TAMA_TEST_KEY_PASSWORD",
            "TAMA_TEST_DRIVE_OAUTH_JSON",
            "deliver-private-drive.py",
            "test_tama_private_drive",
            "gh release upload",
        ):
            self.assertNotIn(forbidden, workflow)


if __name__ == "__main__":
    unittest.main()
