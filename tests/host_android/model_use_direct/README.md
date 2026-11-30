# Direct model-use host checks

`run.sh` compiles the **repository's actual** `ModelUseOffloadHandler`, the OpenAI,
Gemini and Anthropic providers, the direct-use and cost guards, the mode store and
peer tracker. It runs JUnit tests in two **simulated** package identities. HTTP
fixtures use `MockWebServer` on loopback only; no real account, API key or paid
provider is used. Tests cover successful calls, settings and cost ABA, no replay
in selected cases, a peer stopped at the callback, and a stop after submission
before an image download or raw/text output write. A conservative submission
marker is not evidence that a request reached the provider or was charged.

The loopback tests drive the actual OpenAI Chat Completions, OpenAI Responses,
Anthropic and Gemini parsers. Their finish reasons and tool IDs feed the real
strict `HeadlessTurn` and the extracted saved-row serializers. They cover the
Laguna typed tool call and continuation, text pretending to be a tool call,
text-only cost refusal before a pixel request, byte-preserving native vision
versus text projection, and injected exception/cancellation of the extracted
collection path. The saved-row decoder keeps the photos of marked edits and old,
unmarked standalone edits in the UI without including them in later vision
requests. A caption that asks to describe the photo still reaches native vision.
The agent loop assembles nothing in these fixtures; tool results, UI and writes are substituted. In the normal
identity, the marker does not change history and Gemini's legacy `end_turn`
when the reason is missing remains a control.

`OpenAIRejectionWireTest` inspects the actual Chat Completions POST for each
401/402/403/404/429. A connection refusal or a read timeout before headers has
no HTTP status, even when the timeout followed a sent POST. The tests check
whether the observed `Retry-After` qualifies for agent recovery; they do not
run the agent's wait or Stop. A revoke/re-enable checks the old grant at the
client right before I/O; a new grant can start a separate request. The 503
`Retry-After: 0` control checks that the guarded Test transport cannot silently
replay while Normal still follows the legacy client policy.
`LocalOpenAiFixtureHostTest` runs the same fixture
as the isolated guest: a prompt in history, a title summary and a non-streamed
request do not use up its rejection queue.

The latest run reported **130 passes in Test and 93 in Normal**, with 1 and 14
assumption skips respectively, and no JUnit failures. The total `run` counts are
131 and 107; they include skipped cases.

**This is not an Android build or end-to-end test.** Android Context, preferences,
`BuildConfig`, the provider repository, `ProviderFactory`, offload socket, PRoot,
logging, proxy, relay and some image/diagnostic services are substituted under
`stubs/`. In particular, the factory creates only three concrete providers and
records the `record` argument; it does not exercise the real `OwnTurns` wrapper,
OAuth, network proxy, Room, UI or Android lifecycle. The peer is injected by the
test, not obtained from Android `LocalSocket.getPeerCredentials()`.

The latest host run used Java 21, Kotlin 2.1.0 and the Kotlin 1.9 distribution's
compatible coroutines JAR. If `kotlinc` runs out of heap, the suite ran with
`JAVA_OPTS='-Xmx768m -Xms64m'`.
`TAMA_JARS_DIR` must supply JUnit 4.13.2, Hamcrest 1.3, Okio 3.6.0,
OkHttp and MockWebServer 4.12.0, and org.json 20231013. Individual paths can be
set with `JUNIT_JAR`, `HAMCREST_JAR`, `OKIO_JAR`, `OKHTTP_JAR`, `MOCKWEB_JAR`,
`JSON_JAR` and `COROUTINES_JAR`; see `run.sh` for default filenames. No JAR is
checked in or downloaded by this script.

The JVM-only Okio, OkHttp and MockWebServer JARs in this run were built from
tagged source with JVM compatibility adjustments, not verified official
binaries. JSON and JUnit came from tagged source and Hamcrest from the JUnit
source tree. Use the Gradle Android tests with verified dependencies and test
on a device before treating this as a release result.
