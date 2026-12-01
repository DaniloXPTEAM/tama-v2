import { strict as assert } from "node:assert";
import { randomBytes } from "node:crypto";
import { mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { createServer } from "node:http";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test } from "node:test";
import { decodeTamaSnapshot, lookupTamaRequest, readTamaToken, syncTamaCheckpoint, syncTamaEvents } from "../out/tama-runtime-sync.js";
import { readPrivateJson, writePrivateJson } from "../out/private-json.js";

const row = (index) => [1700000000000 + index, "TASK_DONE", `task-${index}`, "", "private fixture text"];
const generationA = "a".repeat(32);
const generationB = "b".repeat(32);
const requestId = "fixture:receipt-1";
const token = randomBytes(16).toString("hex");
const health = { ok: true, runtime: "0.9.9.0-tama-t10" };
const json = (res, status, value, headers = {}) => {
  res.writeHead(status, { "Content-Type": "application/json; charset=utf-8", ...headers });
  res.end(JSON.stringify(value));
};

async function runtime(t, init = {}) {
  const fixture = { kind: "gen", logId: generationA, count: 501, token, calls: [], health, ...init };
  const server = createServer((req, res) => {
    const url = new URL(req.url, "http://127.0.0.1");
    fixture.calls.push({ path: url.pathname, id: url.searchParams.get("logId"), since: url.searchParams.get("since") });
    assert.equal(req.method, "GET");
    assert.equal(req.headers.origin, undefined);
    assert.match(req.headers.host, /^127\.0\.0\.1:\d+$/);
    if (url.pathname === "/v1/health") {
      assert.equal(req.headers["x-tama-token"], undefined);
      json(res, 200, fixture.health);
      return;
    }
    if (req.headers["x-tama-token"] !== fixture.token) return json(res, 401, { error: "secret fixture" });
    if (fixture.override?.(req, res, url)) return;
    if (url.pathname.startsWith("/v1/requests/")) {
      const id = decodeURIComponent(url.pathname.slice(13));
      if (id !== requestId) return json(res, 404, { requestId: id });
      return json(res, 200, { requestId, requests: fixture.requests }, fixture.replyHeaders);
    }
    assert.equal(url.pathname, "/v1/events");
    const since = Number(url.searchParams.get("since"));
    const limit = Number(url.searchParams.get("limit"));
    const id = url.searchParams.get("logId");
    if (since > fixture.count || (id && id !== fixture.logId) || (since && id && fixture.kind === "legacy")) {
      return json(res, 409, { code: "E_RESYNC_REQUIRED", reason: "fixture divergence" });
    }
    const count = Math.min(limit, fixture.count - since);
    json(res, 200, { schemaVersion: "m0.1-events-1", logIdKind: fixture.kind, logId: fixture.logId,
      cursor: since + count, total: fixture.count, optionalFutureField: true,
      events: Array.from({ length: count }, (_, i) => row(since + i)) });
  });
  await new Promise((resolve, reject) => { server.once("error", reject); server.listen(0, "127.0.0.1", resolve); });
  t.after(() => new Promise((resolve, reject) => server.close((err) => err ? reject(err) : resolve())));
  return Object.assign(fixture, { port: server.address().port });
}

test("two desktop cursors consume distinct pages, checkpoint, reopen and advance without duplicate rows", async (t) => {
  const rt = await runtime(t);
  const dir = await mkdtemp(join(tmpdir(), "tama-checkpoint-"));
  t.after(() => rm(dir, { recursive: true, force: true }));
  const checkpoints = [join(dir, "a.json"), join(dir, "b.json")];
  const snapshots = await Promise.all(checkpoints.map(async (path) => {
    const { snapshot, rebuilt } = await syncTamaEvents(token, undefined, rt.port);
    assert.equal(snapshot.cursor, 501);
    assert.equal(snapshot.tail.length, 100);
    assert.equal(snapshot.tail.at(-1).task, "task-500");
    assert.equal(rebuilt, false);
    writePrivateJson(path, snapshot);
    assert.doesNotMatch(await readFile(path, "utf8"), /private fixture text/);
    return snapshot;
  }));
  assert.deepEqual(snapshots[0], snapshots[1]);
  assert.equal(rt.calls.filter((c) => c.since === "500" && c.id === generationA).length, 2);
  rt.count++;
  for (const path of checkpoints) {
    const old = readPrivateJson(path, decodeTamaSnapshot);
    assert.equal(old.cursor, 501);
    const { snapshot } = await syncTamaEvents(token, old, rt.port);
    assert.equal(snapshot.cursor, 502);
    assert.deepEqual(snapshot.tail.slice(-2).map((e) => e.task), ["task-500", "task-501"]);
    assert.equal(new Set(snapshot.tail.map((e) => e.task)).size, 100);
  }
});

test("409 replaces the tail after a different generation, even with the same first line", async (t) => {
  const rt = await runtime(t);
  const { snapshot: before } = await syncTamaEvents(token, undefined, rt.port);
  rt.logId = generationB;
  rt.count = 8;
  const result = await syncTamaEvents(token, before, rt.port);
  assert.equal(result.rebuilt, true);
  assert.equal(result.snapshot.logId, generationB);
  assert.equal(result.snapshot.cursor, 8);
  assert.deepEqual(result.snapshot.tail.map((e) => e.task), Array.from({ length: 8 }, (_, i) => `task-${i}`));
  assert.equal(before.cursor, 501);
  assert.deepEqual(rt.calls.filter((c) => c.since != null).slice(-2).map((c) => [c.since, c.id]), [
    ["501", generationA], ["0", null],
  ]);
});

test("a second resync refusal does not mutate the caller's original snapshot", async (t) => {
  const rt = await runtime(t);
  const { snapshot } = await syncTamaEvents(token, undefined, rt.port);
  const before = structuredClone(snapshot);
  rt.override = (_req, res) => { json(res, 409, { code: "E_RESYNC_REQUIRED" }); return true; };
  const callsBefore = rt.calls.length;
  await assert.rejects(syncTamaEvents(token, snapshot, rt.port), { code: "resync" });
  assert.deepEqual(snapshot, before);
  assert.equal(rt.calls.length - callsBefore, 3);
});

test("a 409 invalidates an old disk checkpoint even when its rebuild fails", async (t) => {
  const rt = await runtime(t, { count: 2 });
  const dir = await mkdtemp(join(tmpdir(), "tama-checkpoint-"));
  t.after(() => rm(dir, { recursive: true, force: true }));
  const cache = join(dir, "events.json");
  const before = await syncTamaCheckpoint(cache, token, rt.port);
  assert.equal(before.snapshot.logId, generationA);
  await syncTamaCheckpoint(cache, token, rt.port); // creates a fallback of the obsolete generation
  assert.equal(JSON.parse(await readFile(`${cache}.bak`, "utf8")).logId, generationA);
  rt.calls.length = 0;
  rt.logId = generationB;
  rt.override = (_req, res, url) => {
    if (url.searchParams.get("since") !== "0") return false; // the fixture responds with the real C2 409
    json(res, 503, { error: "fixture temporarily unavailable" });
    return true;
  };
  await assert.rejects(syncTamaCheckpoint(cache, token, rt.port), { code: "contract" });
  for (const path of [cache, `${cache}.bak`]) await assert.rejects(readFile(path), { code: "ENOENT" });
  rt.override = undefined;
  const after = await syncTamaCheckpoint(cache, token, rt.port);
  assert.equal(after.snapshot.logId, generationB);
  assert.equal(after.snapshot.cursor, 2);
  assert.deepEqual(rt.calls.filter((c) => c.since !== null).map((c) => [c.since, c.id]), [
    ["2", generationA], ["0", null], ["0", null],
  ]);
});

test("a transient read failure without divergence preserves the last verified cursor", async (t) => {
  const rt = await runtime(t, { count: 2 });
  const dir = await mkdtemp(join(tmpdir(), "tama-checkpoint-"));
  t.after(() => rm(dir, { recursive: true, force: true }));
  const cache = join(dir, "events.json");
  await syncTamaCheckpoint(cache, token, rt.port);
  const before = await readFile(cache, "utf8");
  rt.override = (_req, res) => { json(res, 503, {}); return true; };
  await assert.rejects(syncTamaCheckpoint(cache, token, rt.port), { code: "contract" });
  assert.equal(await readFile(cache, "utf8"), before);
  rt.override = undefined;
  await syncTamaCheckpoint(cache, token, rt.port);
  assert.equal(rt.calls.at(-1).since, "2");
  assert.equal(rt.calls.at(-1).id, generationA);
});

test("empty and legacy logs are not checkpoints, and a large legacy log is refused", async (t) => {
  const rt = await runtime(t, { kind: "empty", logId: "empty", count: 0 });
  const empty = (await syncTamaEvents(token, undefined, rt.port)).snapshot;
  assert.equal(empty.kind, "empty");
  assert.deepEqual(empty.tail, []);
  assert.equal(decodeTamaSnapshot(empty), undefined);
  Object.assign(rt, { kind: "legacy", logId: generationA, count: 5 });
  const legacy = (await syncTamaEvents(token, empty, rt.port)).snapshot;
  assert.equal(legacy.kind, "legacy");
  assert.equal(decodeTamaSnapshot(legacy), undefined);
  assert.equal(rt.calls.at(-1).id, null);
  rt.count = 501;
  await assert.rejects(syncTamaEvents(token, undefined, rt.port), { code: "legacy" });
  assert.equal(rt.calls.at(-1).since, "0");
});

test("replacement by an empty log does not retain a previous generation", async (t) => {
  const rt = await runtime(t);
  const { snapshot } = await syncTamaEvents(token, undefined, rt.port);
  Object.assign(rt, { kind: "empty", logId: "empty", count: 0 });
  const empty = await syncTamaEvents(token, snapshot, rt.port);
  assert.ok(empty.rebuilt);
  assert.equal(empty.snapshot.cursor, 0);
  assert.deepEqual(empty.snapshot.tail, []);
});

test("no token before health, redirect is not followed, revoked token cannot read the log", async (t) => {
  const rt = await runtime(t, { health: { ...health, runtime: "not Tama" }, count: 1 });
  await assert.rejects(syncTamaEvents(token, undefined, rt.port), { code: "contract" });
  assert.deepEqual(rt.calls.map((c) => c.path), ["/v1/health"]);
  rt.health = health;
  rt.override = (_req, res) => { res.writeHead(307, { Location: "/redirected" }).end(); return true; };
  await assert.rejects(syncTamaEvents(token, undefined, rt.port), { code: "contract" });
  assert.equal(rt.calls.some((c) => c.path === "/redirected"), false);
  rt.token = randomBytes(16).toString("hex");
  await assert.rejects(syncTamaEvents(token, undefined, rt.port), { code: "auth", message: "auth" });
});

test("invalid cursor, oversized body and duplicate replay markers fail closed", async (t) => {
  const rt = await runtime(t, { override: (_req, res) => {
    json(res, 200, { schemaVersion: "m0.1-events-1", logIdKind: "gen", logId: generationA,
      cursor: 2, total: 2, events: [row(0)] }); return true;
  } });
  await assert.rejects(syncTamaEvents(token, undefined, rt.port), { code: "contract" });
  rt.override = (_req, res) => { json(res, 200, { payload: "x".repeat(4 * 1024 * 1024) }); return true; };
  await assert.rejects(syncTamaEvents(token, undefined, rt.port), { code: "contract" });
  rt.override = (_req, res) => { json(res, 200, {}, { "X-TAMA-Replay": ["true", "false"] }); return true; };
  await assert.rejects(lookupTamaRequest(token, requestId, rt.port), { code: "contract" });
});

test("receipt lookup preserves state, the returned receipt and the replay marker", async (t) => {
  const receipt = { contract: "m0.1", requestId, taskId: "task-1" };
  const requests = [
    { op: "plan", state: "INDETERMINATE", taskId: null, receipt: null },
    { op: "task.create", state: "DONE", taskId: "task-1", receipt },
  ];
  const rt = await runtime(t, { requests, replyHeaders: { "X-TAMA-Replay": "true" } });
  assert.deepEqual(await lookupTamaRequest(token, requestId, rt.port), { requests, replay: true });
  rt.replyHeaders = {};
  assert.deepEqual(await lookupTamaRequest(token, requestId, rt.port), { requests, replay: null });
  assert.deepEqual(await lookupTamaRequest(token, "missing", rt.port), { requests: [], replay: null });
  await assert.rejects(lookupTamaRequest(token, "bad/path", rt.port), { code: "id" });
  requests[1].receipt = { ...receipt, requestId: "wrong" };
  await assert.rejects(lookupTamaRequest(token, requestId, rt.port), { code: "contract" });
});

test("the selected token file is read boundedly and rotation is picked up on the next read", async (t) => {
  const dir = await mkdtemp(join(tmpdir(), "tama-runtime-file-"));
  t.after(() => rm(dir, { recursive: true, force: true }));
  const path = join(dir, "runtime.token");
  await assert.rejects(readTamaToken(path), { code: "token" });
  await writeFile(path, `${token}\n`, { mode: 0o600 });
  assert.equal(await readTamaToken(path), token);
  const next = randomBytes(16).toString("hex");
  await writeFile(path, next);
  assert.equal(await readTamaToken(path), next);
  await writeFile(path, `${next}\n${token}`);
  await assert.rejects(readTamaToken(path), { code: "token" });
});
