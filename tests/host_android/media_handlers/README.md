# Media handler host checks

This JVM simulation compiles the repository's real `MediaOffloadHandler`, image
and video attempt trackers, image dispatch and gate, permission manager, account
and cost witnesses, and the media-service interfaces. The tests use in-memory
media services or a loopback Agnes transport; **no real account or provider**
is contacted. The two simulated package identities run the image and video
handlers, diagnostics and session-binding checks. The latest run reported
86 Test passes and 34 normal passes, with 1 and 53 assumption skips respectively
and no JUnit failures (87 cases in each identity, including skips).

The reference editor tests use distinct synthetic PNGs, verify the original
bytes and fresh permission, and exercise Stop before the transport boundary
and during output encoding. The new PNG is removed if Stop wins during that
write. The image service does not perform a real edit. The intent regression covers
the reported caption with trailing and interior line breaks, while keeping
questions, second actions and negation outside the standalone edit.

The existing test classes use Mockito to create an Android `Context`. Because
Mockito and the Android runtime are not part of this harness, `prepare_tests.py`
creates temporary copies replacing **only that context fixture and its stubbing**
with `stubs/Context.kt`; it does not edit the repository's tests or production
handler. It fails if the expected fixtures have changed. Other boundaries are
substituted too: Android graphics, resources and preferences, actual image/video
transports, risk gate, model selection, PRoot mounts, socket and shell coordinator.
`SandboxPaths` itself is real; the fake kernel adds no mounts.
In particular `ExecutionCoordinator.stopCurrentCommand` is a stub here; the
separate `offload_peers` harness tests the real coordinator with a fake shell.

Run with Java 17 or newer, Kotlin and its coroutines JAR plus `TAMA_JARS_DIR`
pointing at JUnit 4.13.2, Hamcrest 1.3, org.json 20231013, Okio 3.6.0 and
OkHttp 4.12.0. See `run.sh` for individual JAR overrides. No binary is bundled
or downloaded. The latest run used Kotlin 2.1.0, Java 21, and JARs compiled
from tagged sources (or from the JUnit source tree for Hamcrest), including
JVM-only adjustments to the networking libraries. `stubs/BuildConfig.kt` only
simulates application IDs.

This does **not** prove a Gradle Android build, actual `LocalSocket` credentials,
PRoot, the permission dialog, Room, UI, an image/video service or a device.
Run the unmodified Android tests with the real SDK and dependencies and validate
on the target device before making a release claim.
