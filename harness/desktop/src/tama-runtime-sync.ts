import { constants } from "node:fs";
import { open } from "node:fs/promises";
import { request } from "node:http";
import { basename } from "node:path";
import { readPrivateJson, removePrivateJson, writePrivateJson } from "./private-json";

const RUNTIME = "0.9.9.0-tama-t10";
const MAIN_PORT = 17755;
const PAGE = 500;
const PAGES_PER_SYNC = 12;
const TAIL = 100;
const BODY_LIMIT = 4 * 1024 * 1024;
const TOKEN = /^[A-Za-z0-9]{32}$/;
const GENERATION = /^[a-f0-9]{32}$/;

export class TamaSyncError extends Error {
  constructor(readonly code: "token" | "auth" | "connection" | "contract" | "resync" | "legacy" | "id") {
    super(code); // No response text, path or credential reaches logs or dialogs.
  }
}

type Kind = "gen" | "legacy" | "empty";
interface EventRef {
  ts: number;
  kind: string;
  task: string;
  step: string;
}
export interface TamaEventSnapshot {
  version: 1;
  logId: string;
  kind: Kind;
  cursor: number;
  total: number;
  tail: EventRef[];
}
export interface TamaSyncResult {
  snapshot: TamaEventSnapshot;
  rebuilt: boolean;
}

function object(value: unknown): Record<string, unknown> {
  if (!value || typeof value !== "object" || Array.isArray(value)) throw new TamaSyncError("contract");
  return value as Record<string, unknown>;
}
function position(value: unknown): number {
  if (typeof value !== "number" || !Number.isSafeInteger(value) || value < 0) throw new TamaSyncError("contract");
  return value;
}
function short(value: unknown, max: number): string {
  if (typeof value !== "string" || value.length > max) throw new TamaSyncError("contract");
  return value;
}
function identity(kind: unknown, id: unknown): { kind: Kind; logId: string } {
  if (kind === "empty" && id === "empty") return { kind, logId: id };
  if ((kind === "gen" || kind === "legacy") && typeof id === "string" && GENERATION.test(id)) return { kind, logId: id };
  throw new TamaSyncError("contract");
}
function ref(ts: unknown, kind: unknown, task: unknown, step: unknown): EventRef {
  return { ts: position(ts), kind: short(kind, 80), task: short(task, 100), step: short(step, 100) };
}
export function decodeTamaSnapshot(value: unknown): TamaEventSnapshot | undefined {
  try {
    const data = object(value);
    if (data.version !== 1 || data.kind !== "gen" || !Array.isArray(data.tail)) return undefined;
    const { logId, kind } = identity(data.kind, data.logId);
    const cursor = position(data.cursor), total = position(data.total);
    if (cursor > total || data.tail.length !== Math.min(cursor, TAIL)) return undefined;
    const tail = data.tail.map((row: unknown) => {
      const item = object(row);
      return ref(item.ts, item.kind, item.task, item.step);
    });
    return { version: 1, logId, kind, cursor, total, tail };
  } catch {
    return undefined;
  }
}

export async function readTamaToken(path: string): Promise<string> {
  if (basename(path) !== "runtime.token") throw new TamaSyncError("token");
  const file = await open(path, constants.O_RDONLY | (constants.O_NONBLOCK ?? 0))
    .catch(() => { throw new TamaSyncError("token"); });
  try {
    const stat = await file.stat();
    if (!stat.isFile() || stat.size > 64) throw new TamaSyncError("token");
    const bytes = Buffer.alloc(65);
    const { bytesRead } = await file.read(bytes, 0, bytes.length, 0);
    const token = bytes.toString("utf8", 0, bytesRead).trim();
    if (bytesRead > 64 || !TOKEN.test(token)) throw new TamaSyncError("token");
    return token;
  } catch {
    throw new TamaSyncError("token");
  } finally {
    await file.close();
  }
}

type Reply = { body: Record<string, unknown>; missing: boolean; replay: boolean | null };

function readLocal(port: number, path: string, token?: string, lookup = false): Promise<Reply> {
  return new Promise((resolve, reject) => {
    const req = request({
      hostname: "127.0.0.1", port, path, method: "GET", agent: false,
      signal: AbortSignal.timeout(4000),
      headers: { Accept: "application/json", ...(token ? { "X-TAMA-Token": token } : {}) },
    }, (res) => {
      res.on("error", () => reject(new TamaSyncError("connection")));
      const status = res.statusCode;
      if (status === 401 || status === 403) {
        res.destroy();
        reject(new TamaSyncError("auth"));
        return;
      }
      if ((status !== 200 && status !== 409 && !(lookup && status === 404))
          || !/^application\/json(?:;|$)/i.test(res.headers["content-type"] ?? "")) {
        res.destroy();
        reject(new TamaSyncError("contract"));
        return;
      }
      let size = 0;
      const chunks: Buffer[] = [];
      res.on("data", (chunk: Buffer) => {
        size += chunk.length;
        if (size > BODY_LIMIT) {
          reject(new TamaSyncError("contract"));
          req.destroy();
        } else chunks.push(chunk);
      });
      res.on("end", () => {
        try {
          const body = object(JSON.parse(Buffer.concat(chunks).toString("utf8")) as unknown);
          if (status === 409) throw new TamaSyncError(body.code === "E_RESYNC_REQUIRED" ? "resync" : "contract");
          const header = res.headers["x-tama-replay"];
          if (header !== undefined && header !== "true" && header !== "false") throw new TamaSyncError("contract");
          resolve({ body, missing: status === 404, replay: header === undefined ? null : header === "true" });
        } catch (error) {
          reject(error instanceof TamaSyncError ? error : new TamaSyncError("contract"));
        }
      });
    });
    req.on("error", () => reject(new TamaSyncError("connection")));
    req.end();
  });
}

function decodePage(body: Record<string, unknown>, since: number): TamaEventSnapshot {
  const { logId, kind } = identity(body.logIdKind, body.logId);
  const cursor = position(body.cursor), total = position(body.total);
  if (body.schemaVersion !== "m0.1-events-1" || !Array.isArray(body.events)
      || body.events.length > PAGE || cursor !== since + body.events.length || cursor > total
      || (cursor < total && body.events.length === 0) || (kind === "empty") !== (total === 0)) {
    throw new TamaSyncError("contract");
  }
  const tail = body.events.map((row: unknown) => {
    if (!Array.isArray(row) || row.length !== 5 || typeof row[4] !== "string") throw new TamaSyncError("contract");
    return ref(row[0], row[1], row[2], row[3]);  // the free-text payload is never cached
  });
  return { version: 1, logId, kind, cursor, total, tail };
}

/** Read-only native consumer. The caller commits a returned checkpoint together with its projection. */
export async function syncTamaEvents(
  token: string, cached?: TamaEventSnapshot, port = MAIN_PORT, invalidate?: () => void,
): Promise<TamaSyncResult> {
  await requireTamaRuntime(port, token);
  let base = cached === undefined ? undefined : decodeTamaSnapshot(cached);
  let rebuilt = false;
  for (;;) {
    let current = base;
    try {
      for (let i = 0; i < PAGES_PER_SYNC; i++) {
        const since = current?.cursor ?? 0;
        const query = new URLSearchParams({ since: String(since), limit: String(PAGE) });
        if (current) query.set("logId", current.logId);
        const { body } = await readLocal(port, `/v1/events?${query}`, token);
        const next = decodePage(body, since);
        if (current && (next.kind !== "gen" || current.logId !== next.logId || next.total < current.total)) {
          throw new TamaSyncError("resync");
        }
        // Legacy identity only covers the first line. Never persist or resume a legacy cursor.
        if (next.kind === "legacy" && next.cursor !== next.total) throw new TamaSyncError("legacy");
        current = { ...next, tail: [...(current?.tail ?? []), ...next.tail].slice(-TAIL) };
        if (current.cursor === current.total || i === PAGES_PER_SYNC - 1) return { snapshot: current, rebuilt };
      }
      throw new TamaSyncError("contract");
    } catch (error) {
      if (rebuilt || !(error instanceof TamaSyncError) || error.code !== "resync") throw error;
      // A retry can fail or the process can exit; a checkpoint already refused by C2
      // must not be available on the next launch, even through the fallback file.
      if (base) invalidate?.();
      base = undefined;
      rebuilt = true;
    }
  }
}

/** Save only after every page in this batch was validated. A null marker invalidates older backups. */
export async function syncTamaCheckpoint(cache: string, token: string, port = MAIN_PORT): Promise<TamaSyncResult> {
  const checkpoint = readPrivateJson(cache, (data) => {
    if (data === null) return { snapshot: undefined };
    const snapshot = decodeTamaSnapshot(data);
    return snapshot && { snapshot };
  });
  const result = await syncTamaEvents(token, checkpoint?.snapshot, port, () => removePrivateJson(cache));
  writePrivateJson(cache, result.snapshot.kind === "gen" ? result.snapshot : null);
  return result;
}

async function requireTamaRuntime(port: number, token: string): Promise<void> {
  if (!TOKEN.test(token)) throw new TamaSyncError("token");
  const { body } = await readLocal(port, "/v1/health");
  if (body.ok !== true || body.runtime !== RUNTIME) throw new TamaSyncError("contract");
}

export type TamaRequestState = "PENDING" | "INDETERMINATE" | "DONE";
export interface TamaRequestReceipt {
  op: string;
  state: TamaRequestState;
  taskId: string | null;
  receipt: Record<string, unknown> | null;
}

/** Consult an existing receipt without creating, retrying or deciding anything. */
export async function lookupTamaRequest(token: string, requestId: string, port = MAIN_PORT): Promise<{
  requests: TamaRequestReceipt[];
  replay: boolean | null;
}> {
  if (!/^[A-Za-z0-9._:-]{1,120}$/.test(requestId) || requestId === "." || requestId === "..") {
    throw new TamaSyncError("id");
  }
  await requireTamaRuntime(port, token);
  const { body, missing, replay } = await readLocal(port, `/v1/requests/${encodeURIComponent(requestId)}`, token, true);
  if (body.requestId !== requestId) throw new TamaSyncError("contract");
  if (missing) return { requests: [], replay };
  if (!Array.isArray(body.requests) || !body.requests.length) throw new TamaSyncError("contract");
  const requests = body.requests.map((row: unknown): TamaRequestReceipt => {
    const { op, state, taskId, receipt } = object(row);
    if (state !== "PENDING" && state !== "INDETERMINATE" && state !== "DONE") throw new TamaSyncError("contract");
    if (state === "DONE" && object(receipt).requestId !== requestId) throw new TamaSyncError("contract");
    if (state !== "DONE" && receipt !== null) throw new TamaSyncError("contract");
    return { op: short(op, 80), state, taskId: taskId === null ? null : short(taskId, 100),
      receipt: receipt === null ? null : object(receipt) };
  });
  return { requests, replay };
}
