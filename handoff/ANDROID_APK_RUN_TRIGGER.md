# One-shot request: public GitHub artifact for the Android Test APK

`request_id: coder-handoff-2026-11-18-04`

## Previous request result

Request `coder-handoff-2026-11-18-02` ran as `47517363484` on source `c34fb12e25413f32c12e5c601cd46f11d460acb1`.
The Test and normal debug APKs assembled; the Test identity, version metadata and stable signer
checks passed. The private Drive delivery step failed, so all later QA steps were skipped. The run
has no GitHub artifact, and the Drive connected to this session has no item matching that run. The
APK digest observed on the runner was `3041ce768c2585654be2ff6264b042801b856aa87304450d8cf3f2f92c696415`,
but that ephemeral file is not available for download now. No device was changed.

Request `coder-handoff-2026-11-18-03` created run `47528542557`, which stopped at the source-pin
gate before toolchain setup or secret use: the workflow expected the prior Portuguese base label,
while the request recorded the same pinned SHA under its English label. No build, artifact, Drive
write or QA ran. This request `-04` aligns the gate with the documented English label and authorizes
one initial attempt.

The user explicitly approved a GitHub Actions artifact after being told that this repository is
public and anyone with repository access may download the artifact.

## Public artifact scope

- Public artifact mode: only the Test APK; seven-day retention; repository is public and artifact may be downloaded by anyone with repository access.
- Upload only `android/src/android/app/build/outputs/apk/tamaTest/app-tamaTest.apk`, after package/version/ABI/hash checks and verification with the stable Test signing certificate.
- Name the artifact `Tama-V2-Test-<full commit SHA>`. Do not upload the normal debug APK, keystore, OAuth data, or other files.
- Skip the Drive transfer in this mode. The artifact is uploaded before post-build QA; later QA failure must not erase a verified artifact.
- No GitHub Release, POCO install, data clearing, device QA, or product approval is authorized by this request.

## Pinned source

- Branch: `arena/cfeb18b9-tama-v2`
- Selected remote base: `45c3a4f13b7d778ab9ad41280cf64639cffc3f52`
- Base tree: `d4d95d4ec20fcfd3b1761c66be04949fffb91d2e`
- The built source is the full commit that changes this request and the workflow, not the base SHA. The run must confirm `GITHUB_SHA` equals the checked-out commit.

## One-shot integrity gate

The push must carry the marker `[tama-public-apk-artifact]`, change this request file, and be the first run attempt. Before toolchain setup or secret use, the workflow verifies the request ID and artifact scope above, the selected base, the pinned `ish` and `proot` submodule commits, and exact checkout identity. The stable Test signer is required; Drive OAuth is not used in this mode. Do not rerun or automatically retry this request.

Never add a keystore, secret, token, OAuth JSON, or credential to this file, the repository, or public Actions output.
