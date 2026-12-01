// Opt-in host integration. Use compiled, reviewed REV7 classes and a network namespace with only lo.
import { strict as assert } from "node:assert";
import { execFile, spawn } from "node:child_process";
import { randomBytes } from "node:crypto";
import { mkdtemp, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test } from "node:test";
import { setTimeout as delay } from "node:timers/promises";
import { promisify } from "node:util";
import { lookupTamaRequest, readTamaToken } from "../out/tama-runtime-sync.js";

const java = process.env.TAMA_REV7_JAVA;
const classes = process.env.TAMA_REV7_CLASSES;
const port = 17755;
const base = `http://127.0.0.1:${port}`;
const exec = promisify(execFile);
const reader = `
  import { readTamaToken, syncTamaCheckpoint } from ${JSON.stringify(new URL("../out/tama-runtime-sync.js", import.meta.url))};
  const [file, cache] = process.argv.slice(1);
  const result = await syncTamaCheckpoint(cache, await readTamaToken(file));
  console.log(JSON.stringify(result));
`;

test("two isolated Desktop Node clients sync against actual REV7, including restart and m0.1 receipt", {
  skip: !java || !classes ? "opt in with the compiled external REV7 fixture" : false, timeout: 45_000,
}, async () => {
  const dir = await mkdtemp(join(tmpdir(), "tama-desktop-rev7-"));
  const state = join(dir, "runtime");
  const keyFile = join(state, "runtime.token");
  let processHandle;
  let exited;
  async function stop(signal = "SIGTERM") {
    if (!processHandle) return;
    processHandle.kill(signal);
    await exited;
    processHandle = undefined;
  }
  async function start() {
    // Never route a test to an existing Runtime.
    const existing = await fetch(`${base}/v1/health`, { signal: AbortSignal.timeout(1_000) }).catch(() => null);
    assert.equal(existing, null);
    processHandle = spawn(java, ["-Dfile.encoding=UTF-8", "-cp", classes, "ai.tamagotchi.f8.runtime.TamaRuntimeMain",
      state, String(port), "--executor", "none", "--planner", "deterministic", "--bind", "loopback", "--durable", "on"], {
      cwd: dir, stdio: ["ignore", "ignore", "ignore"], env: { PATH: process.env.PATH, HOME: dir, LC_ALL: "C.UTF-8" },
    });
    exited = new Promise((resolve, reject) => { processHandle.once("exit", resolve); processHandle.once("error", reject); });
    for (let i = 0; i < 80; i++) {
      assert.equal(processHandle.exitCode, null, "the fixture Runtime exited before readiness");
      const health = await fetch(`${base}/v1/health`, { signal: AbortSignal.timeout(800) }).catch(() => null);
      if (health?.ok) return;
      await delay(50);
    }
    assert.fail("the fixture Runtime did not become ready");
  }
  function read(client) {
    return exec(process.execPath, ["--input-type=module", "-e", reader, keyFile, join(dir, `${client}.json`)],
      { timeout: 8_000 }).then(({ stdout }) => JSON.parse(stdout));
  }
  async function fixturePlan(token, requestId, text) {
    return fetch(`${base}/v1/plan`, { method: "POST", redirect: "error", signal: AbortSignal.timeout(6_000),
      headers: { "Content-Type": "application/json", "X-TAMA-Contract": "m0.1", "X-TAMA-Token": token },
      body: JSON.stringify({ requestId, text }) });
  }
  try {
    await start();
    const token = await readTamaToken(keyFile);
    const fresh = await read("a");
    assert.equal(fresh.snapshot.kind, "empty");
    const id = "desktop-fixture:01";
    const first = await fixturePlan(token, id, "plano: calcula 7+5; calcula 8*2");
    assert.equal(first.status, 201);
    const receipt = await first.json();
    const initial = await read("a");
    assert.equal(initial.snapshot.kind, "gen");
    assert.ok(initial.snapshot.cursor > 0);
    assert.equal(initial.rebuilt, false);
    await stop();
    await start();
    const [resumed, secondReader] = await Promise.all([read("a"), read("b")]);
    assert.deepEqual(resumed.snapshot, secondReader.snapshot);
    assert.equal(resumed.snapshot.logId, initial.snapshot.logId);
    assert.equal(resumed.rebuilt, false);
    const lookup = await lookupTamaRequest(token, id, port);
    assert.equal(lookup.replay, null, "GET is lookup; it is not a replay of the POST");
    assert.equal(lookup.requests.length, 1);
    assert.equal(lookup.requests[0].state, "DONE");
    assert.deepEqual(lookup.requests[0].receipt, receipt);
    const replay = await fixturePlan(token, id, "plano: calcula 7+5; calcula 8*2");
    assert.equal(replay.status, 200);
    assert.equal(replay.headers.get("X-TAMA-Replay"), "true");
    assert.deepEqual(await replay.json(), receipt);
    const conflicting = await fixturePlan(token, id, "plano: calcula 8+6");
    assert.equal(conflicting.status, 409);
    assert.equal((await conflicting.json()).code, "E_REQUEST_CONFLICT");
    assert.equal((await read("a")).snapshot.cursor, resumed.snapshot.cursor);

    await stop();
    const newToken = randomBytes(16).toString("hex");
    await writeFile(keyFile, `${newToken}\n`, { mode: 0o600 });
    await rm(join(state, "tasks", "events.jsonl"));
    await start();
    await assert.rejects(lookupTamaRequest(token, id, port), { code: "auth" });
    const [resetA, resetB] = await Promise.all([read("a"), read("b")]);
    assert.deepEqual(resetA, resetB);
    assert.equal(resetA.rebuilt, true);
    assert.equal(resetA.snapshot.kind, "empty");
    assert.deepEqual(resetA.snapshot.tail, []);
    const next = await fixturePlan(newToken, "desktop-fixture:02", "plano: calcula 8+6");
    assert.equal(next.status, 201);
    await next.json();
    const replacement = await read("b");
    assert.equal(replacement.snapshot.kind, "gen");
    assert.notEqual(replacement.snapshot.logId, initial.snapshot.logId);
    assert.equal(replacement.rebuilt, false);
  } finally {
    await stop("SIGKILL");
    await rm(dir, { recursive: true, force: true });
  }
});
