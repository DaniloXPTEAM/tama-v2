# Hub registration and journal checks (host only)

`run_hub.sh` compiles the real `HubTasks`, `LiveTurn`, `PersistentTurns` and
`PersistentTaskEndpoint`, plus extracted `HubActions.task`, `executeTask`,
`stop` and the persistent send boundary of `HeadlessChatRunner`. The latest run
passed **38 JUnit tests**. Alongside call ID reuse and setup failure, two tests
hold an accepted turn before `HubTasks` registration or during runner readiness.
Stop prevents the prompt in both cases. Journal tests check owner isolation,
reopening a cancelled snapshot and a write error with no acknowledgement.
The normal package's legacy behavior remains a compatibility control, not a
safety guarantee. The journal may emit `accepted` before an ID collision fails
as `busy`; acceptance is not proof that the prompt was sent.

Android context, account lookup, `AtomicFile`, Room/session lookup, service,
provenance, `HubClient`, transport, dispatcher and `HeadlessChatRunner` are
fakes. The tests do not compile the complete `HubActions`, run the actual
`ChatViewModel`/Room, send a request to a model, or prove cancellation on an
Android device. The witness protects the local registry, not the wire protocol.

`negative_hub.sh` changes **temporary copies only**. Seven controls remove the
collision guard, cleanup identity, Stop identity, journal witness, exact
marking, normal-package setup boundary or the veto at the persistent send.
Each named test must fail without its protection. The journal writer in the
Android JVM tests is in memory; see the [separate DSH process-loss proof](../../../docs/TAMA_V2_P13_CONTRATOS_HOST.md#p20-e-p22-autoridades-e-validacao).

## HubClient and Stop checks

`run_hub_client.sh` compiles the real `HubClient`, `RemoteDeviceTask` and
`RemoteTaskReply`. Its latest run passed **41 JUnit checks**, plus **5 existing
socket checks for each package identity**. Many use real OkHttp and loopback
MockWebServer with a synthetic target; completion, incoming-call ordering and
stale-socket race tests instead use fake sockets, controlled queues and reflection.
The UI data declarations are extracted and the Android logger, package identity and
`Hub` version are fakes. No Android device, Room, real agent, paid provider or
production relay is used.

On the parallel package, the client refuses an already-live ID before sending,
removes registrations only for their owner, keeps replies from an old incoming
worker on its original socket, and accepts only the first terminal result or
disconnect while ignoring later progress. An admission refusal skips a
potentially destructive Stop; an unrelated progress failure with the same code
still requests Stop. The normal package retains its old behavior, including its
demonstrated duplicate and terminal-overwrite risks.

For the parallel package, publication and lifecycle callbacks now check socket
identity. An old close or failure cannot retire the replacement, a stale open is
closed, and a queued incoming call checks again before starting. In deterministic
host tests, old results, welcomes and device lists paused during parsing could
not overwrite the new socket's call or state. A reservation retired before send
is not sent on a replacement; the tested wrapper skips Stop for a proven pre-send
refusal. A separate interrupted
thread test kept the refusal witness, but cancellation across coroutine boundaries
was not verified. The normal package keeps the earlier behavior. These are simulated
interleavings, not proof of Android scheduling: an action or UI callback that already
started may continue, a send on the captured old socket can race disconnection, and
`failAll` is not atomic with all registrations. These guards do not address a stale
result arriving through the *current* socket from the relay.

In a separate fake-socket test, an incoming progress send paused before enqueue and a
terminal result overtook it in the parallel package. That test failed before the fix.
The parallel `IncomingCall` now serializes `event`, `result` and `fail` per call, including
the enqueue; later events are ignored and only one terminal can win. The normal package
retains its previous behavior. A concurrent result/failure test passed 4,000 host races.
`negative_incoming_call.sh` removes the lock in temporary copies: one control reproduces
the overtaking and another forces both terminal methods past the old check before either
writes, exposing two terminals. Both failed as expected. The forced interleaving is not
an estimate of how often it occurs in practice. These checks do not prove Android scheduling
or delivery; if a socket send stalls, other replies for that call must wait. They are separate from the relay regression checks below.

Each parallel `HubClient` instance also refuses reuse of an explicit ID, including
after success or timeout. Its history is capped at **16,384 IDs**, with no
silent eviction: at the limit a new explicit call is refused before sending.
Generated IDs use a reserved prefix and a full UUID; blank, oversized or
reserved explicit IDs are refused. Fixed explanations are present in all 17
Android locales; XML checks do not validate translations or the Android UI. The
former sequential reuse probe, `run_hub_client.sh --reuse-probe`, now passes for
the **same client instance**. `negative_hub_client.sh` changes temporary copies;
its latest run observed **24 expected control failures** in the named tests, separate from
the two `negative_incoming_call.sh` controls above. The registration cleanup race is
modeled deterministically, not by Android's scheduler. The history is neither
shared with other clients/devices nor durable across client recreation: it is
not the same guarantee as relay correlation.

## Relay correlation regression checks (host only)

The local relay now binds routing to both live connections and uses different
caller and target IDs. The direct, ASGI and TCP loopback checks and the TCP
check with the real JVM `HubClient` completed successfully with synthetic data.
Cloud tests exercise timeout, terminal cleanup, socket replacement and the
bounded exact-Stop mapping. The original call stops receiving replies after a
timeout, even when an exact Stop can still be delivered. See the
[wire contract](../../../docs/hub.md#call-correlation) for the limits.

These checks did not run a full Android app, real worker, production relay or
model. They neither deploy the fix nor prove that an already-started task has
stopped during disconnect, timeout or process death. Do not rely on remote
Hub tasks for sensitive data on the strength of these checks.

## Run the JVM checks

Supply Java 17, Kotlin and its coroutines JAR, plus JUnit 4.13.2, Hamcrest 1.3
and JSON-java 20231013. Set `TAMA_JARS_DIR` and, when needed, `JUNIT_JAR`,
`HAMCREST_JAR`, `JSON_JAR` or `COROUTINES_JAR`; no binaries are bundled or
downloaded by the scripts. Run `run_hub.sh` and `negative_hub.sh`. The client
and integrated-relay scripts additionally require OkHttp 4.12.0 and Okio 3.6.0;
`run_hub_client.sh` and `negative_hub_client.sh` also require MockWebServer 4.12.0.
Run `negative_incoming_call.sh` for the two additional per-call concurrency controls. See
`../model_use_direct/README.md` for those dependencies and their limits. The relay
probes require the cloud Python dependencies; set `PYTHON` for the integrated
client/relay probe if necessary.

The 38 journal checks used JRE 21, Kotlin 2.1.0 and the compiler distribution's
coroutines JAR, JUnit 4.13.2 and Hamcrest from the coc-java package, and JSON-java
20231013 compiled from source. The earlier HubClient run used Java 17 and Kotlin
2.1.20, with OkHttp/Okio matched to Apache Solr tag checksums and MockWebServer
rebuilt from source with one adaptation. Neither run establishes Android
dependency integrity or a Gradle build.
