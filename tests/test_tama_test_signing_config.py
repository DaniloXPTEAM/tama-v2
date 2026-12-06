"""Static checks for the test APK's debug signing and build-only workflow."""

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

    def test_workflow_builds_without_signing_secrets_or_publication(self):
        workflow = (ROOT / ".github/workflows/android.yml").read_text()
        self.assertIn("Assemble debug-signed Test APK", workflow)
        self.assertIn("Verify separate APK identities locally", workflow)
        self.assertIn("if: ${{ always() }}", workflow)
        self.assertIn("Remove temporary build logs", workflow)
        for forbidden in (
            "secrets.",
            "TAMA_TEST_KEYSTORE_BASE64",
            "TAMA_TEST_STORE_PASSWORD",
            "TAMA_TEST_KEY_ALIAS",
            "TAMA_TEST_KEY_PASSWORD",
            "TAMA_TEST_DRIVE_OAUTH_JSON",
            "deliver-private-drive.py",
            "test_tama_private_drive",
            "actions/upload-artifact",
            "gh release upload",
        ):
            self.assertNotIn(forbidden, workflow)


if __name__ == "__main__":
    unittest.main()
