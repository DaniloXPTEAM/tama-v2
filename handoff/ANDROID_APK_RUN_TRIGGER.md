# Consumed one-shot request: public GitHub artifact for the Android Test APK

`request_id: coder-handoff-2026-11-18-04`

## Status

The one public-artifact authorization was consumed by run `47528627349` for source
`3d6cd461638e0af9696df7bef548a03f3c2b2cee`. Artifact `15936258238` was created with SHA-256
`f1f2dadc8b932f4ea1b3cdd2c5b01e711fdaf6e52f22cb8b454e581d3817a967`, but the run failed in
`Run parallel routing, key probe and history tests`; logs could not be recovered. This artifact is
not a verified delivery and must not be used as the final APK. The authorization is consumed: do not
rerun it or create another public artifact. The exact scope assertion required by the workflow's
public-artifact gate is intentionally no longer present below. A validation-only dispatch was
attempted with `deliver_to_drive=false`, but GitHub returned HTTP 403 `Resource not accessible by
integration`; no Actions run, artifact upload, or Drive write started. The subsequent private-mode
push created run `47547261386` for source `c7f6ec65a5ced6788a9477c654c73122ba1edd02`. Native
build, APK identity, version and stable-signature checks passed; Python/Node checks passed. The
TAMA Test unit step failed at `VisionGroupDispatchWireTest.kt:52`; the private Drive step was skipped
by the new post-QA gate, and no artifact or Drive write occurred. `gh run view --log-failed` again
returned EOF, so the exact exception remains unconfirmed; do not treat this APK as a delivery.

A fixture correction was pushed as `adf3f841b35a215d1688231bba47a8a707bacef2`; run
`47549074403` then passed native builds, APK identity/signature checks and wiring checks, but the
routing test timed out waiting for the session-owned approval request at
`VisionGroupDispatchWireTest.kt:170`. Its test log was also inaccessible (`EOF`); no public artifact
or Drive write occurred. Commit `e7dd9da2af881ad13475f0ec6ae23f7515c0de1e` made the Context, preference
and bitmap fixtures explicit. Run `47551155813` confirmed the approval request is published but
failed at line 183: the helper asserted a zero cumulative MockWebServer request count even when a
test calls it twice on the same server. The next edit snapshots the request count before each
approval and verifies it stays unchanged until that specific approval; this correction is not yet
validated. That run skipped public artifact upload and Drive delivery. Run `47552705317` on
`392252bb3f62696057be4e9ffb2f2c330a11e476` then passed the wiring, routing/key/history, and
normal-debug isolation gates, but the private Drive step failed. APK identity was
`sha256=a9804fb32a2548e4c6cbac1d84bd7f758c5b9059ba6857fe4365f4fc9f5d9f80`, signer
`e59cba96efa4eb219ed5a1903fd68f87aabb6cd27507cd6f88d104e25e0f934f`, size `72910168`; this is
not a Drive-verified delivery. Log retrieval returned EOF. Searches in connected Drive for the run
ID and source-hash prefixes found no matching folder or APK. Commit
`9e1608eb853aa362d6f62566b69b186ff4650d67` adds a safe phase and HTTP-status diagnostic
while suppressing credentials, response bodies, upload URLs, and Drive IDs; a simulated failure
test verifies redaction. Run `47554326776` then passed wiring, routing/key/history, and normal-debug
isolation QA. The gated Drive step failed with the safe diagnostic
`OAuth credential parsing (JSONDecodeError)`, before token refresh or any Drive API call. No folder
or APK write was attempted, no public artifact was uploaded, and no delivery is confirmed. The built
APK SHA-256 was `c69289214dd30563cd1c277b1797b81e9d2321df9b42b4f7a05cb68eaf1a23b4`; it is not a
Drive-verified deliverable. The Actions secret `TAMA_TEST_DRIVE_OAUTH_JSON` must be corrected by a
repository maintainer to valid raw JSON containing `client_id`, `client_secret`, and `refresh_token`;
never paste or commit those values. Do not trigger another private delivery until that secret is
fixed. The public one-shot request remains consumed.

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
write or QA ran. Request `-04` corrected the base-label gate and authorized one initial attempt,
which is recorded as consumed above.

The user approved that single GitHub Actions artifact after being told that this repository is
public and anyone with repository access may download it. That authorization does not cover a second
public artifact.

## Public artifact scope, consumed

- This public scope was one-time only and is now consumed. Do not use it to trigger another artifact.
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

The original push carried `[tama-public-apk-artifact]` and passed the first-attempt check, but its
authorization is consumed. This file intentionally no longer contains the exact scope assertion
required by the public-artifact gate, so a repeat of that public request fails before toolchain setup
or secret use. A validation-only `workflow_dispatch` with `deliver_to_drive=false` creates no public
artifact and does not call Drive. It still verifies the selected base, pinned `ish` and `proot`
submodule commits, and exact checkout identity. Do not rerun the public request or automatically
retry it.

## Private-only delivery scope

The private channel does not use a GitHub artifact or release. A push marked `[tama-private-apk-delivery]`
requires the stable Test signer. The workflow now runs the Python/Node wiring checks, TAMA Test unit
suite and normal-debug isolation suite before invoking the Drive transfer; a failing gate prevents
upload. The optional Compose instrumentation compile is skipped in delivery mode. On success, the
Drive script creates a new owner-only folder, verifies permissions, and reads back the file metadata
including Drive's SHA-256 and size. It does not alter the existing TAMA Drive folder or its sharing.
No POCO install, data clearing, or product approval is authorized.

Never add a keystore, secret, token, OAuth JSON, or credential to this file, the repository, or public Actions output.
