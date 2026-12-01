import { mkdir, open, readFile, rename, rm } from 'node:fs/promises'
import { dirname } from 'node:path'
import { HubError } from './hub.ts'

export type TurnEvent = Record<string, unknown>

export class LiveTurn {
  private dispatch: 'preparing' | 'prevented' | { cancel: () => boolean } = 'preparing'
  private readonly recent: TurnEvent[] = []
  private readonly approvals = new Map<string, { event: TurnEvent; expiry: number }>()

  get dispatchPrevented(): boolean { return this.dispatch === 'prevented' }

  beginDispatch(cancel: () => boolean): void {
    if (this.dispatch !== 'preparing') throw new HubError('cancelled', 'This task was stopped before dispatch')
    this.dispatch = { cancel }
  }

  preventDispatch(): boolean {
    if (typeof this.dispatch !== 'string') return false
    this.dispatch = 'prevented'
    return true
  }

  stopDispatched(): boolean {
    return typeof this.dispatch !== 'string' && this.dispatch.cancel()
  }

  record(event: TurnEvent): void {
    if (JSON.stringify(event).length > 4000) return
    if (event.stage === 'approval' && typeof event.approval_id === 'string') {
      const seconds = Number(event.timeout)
      if (seconds > 0 && Number.isFinite(seconds)) {
        this.approvals.set(event.approval_id, { event, expiry: Date.now() + seconds * 1000 })
      }
    } else if (event.stage === 'approval_result') {
      this.approvals.delete(String(event.approval_id))
    } else if (['thinking', 'tool', 'tool_result', 'text'].includes(String(event.stage))) {
      if (event.stage === 'text' && this.recent.at(-1)?.partial === true) this.recent.pop()
      this.recent.push(event)
      if (this.recent.length > 8) this.recent.shift()
    }
  }

  events(): TurnEvent[] {
    const now = Date.now()
    const approvals = [...this.approvals.values()]
      .filter(({ expiry }) => expiry > now)
      .slice(-4)
      .map(({ event, expiry }) => ({ ...event, timeout: Math.ceil((expiry - now) / 1000) }))
    return [...this.recent, ...approvals]
  }
}

export interface TurnOwner {
  account: string
  caller: string
  conversation: string
}

export type TerminalTurn =
  | { state: 'cancelled' | 'interrupted' }
  | { state: 'completed'; text: string }
  | { state: 'failed'; error: string; message: string }
export type TurnResult = { state: 'accepted' } | TerminalTurn

type Conversation = { session: string; turns: Record<string, TurnResult> }
type Journal = Record<string, Conversation>
const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/

function ownerKey(owner: TurnOwner): string {
  return JSON.stringify([owner.account, owner.caller, owner.conversation])
}

function scopedKey(owner: TurnOwner, turn: string): string {
  if (!owner.account || !owner.caller || !uuid.test(owner.conversation) || !uuid.test(turn)) {
    throw Object.assign(new Error('A conversation UUID and turn UUID are required'), { code: 'usage' })
  }
  return ownerKey(owner)
}

/** One journal per executor process. A published snapshot always follows its disk commit. */
export class PersistentTurns {
  private readonly live = new Map<string, LiveTurn>()
  private queue: Promise<unknown> = Promise.resolve()
  private readonly file: string
  private journal: Journal

  private constructor(file: string, journal: Journal) {
    this.file = file
    this.journal = journal
  }

  static async open(file: string): Promise<PersistentTurns> {
    try {
      return new PersistentTurns(file, JSON.parse(await readFile(file, 'utf8')) as Journal)
    } catch (error) {
      if ((error as NodeJS.ErrnoException).code !== 'ENOENT') throw error
      return new PersistentTurns(file, {})
    }
  }

  status(owner: TurnOwner, turn: string): TurnResult | undefined {
    const key = scopedKey(owner, turn)
    const result = this.journal[key]?.turns[turn]
    return result?.state === 'accepted' && !this.live.has(key + turn) ? { state: 'interrupted' } : result
  }

  active(owner: TurnOwner, turn: string): LiveTurn | undefined {
    const key = ownerKey(owner)
    return this.journal[key]?.turns[turn]?.state === 'accepted' ? this.live.get(key + turn) : undefined
  }

  accept(owner: TurnOwner, turn: string, create: () => Promise<string>, invocation: LiveTurn) {
    return this.serial(async () => {
      const key = scopedKey(owner, turn)
      const prior = this.journal[key]
      const existing = this.status(owner, turn)
      if (existing) return { accepted: false, session: prior!.session, result: existing }
      if (Object.keys(prior?.turns ?? {}).some((id) => this.live.has(key + id))) {
        throw Object.assign(new Error('This conversation is already running a turn'), { code: 'busy' })
      }
      const session = prior?.session ?? await create()
      const result: TurnResult = { state: 'accepted' }
      const next = { ...this.journal, [key]: { session, turns: { ...prior?.turns, [turn]: result } } }
      await this.write(next)
      // Publish the snapshot and its invocation together, without an await between them.
      this.live.set(key + turn, invocation)
      this.journal = next
      return { accepted: true, session, result }
    })
  }

  async stop(owner: TurnOwner, turn: string): Promise<boolean> {
    const invocation = this.active(owner, turn)
    if (!invocation) return false
    // Latch immediately, even when another conversation is waiting for I/O.
    // For a dispatched turn the closure must still match the exact runner.
    if (!invocation.preventDispatch()) return invocation.stopDispatched()
    const key = scopedKey(owner, turn)
    return this.serial(async () => {
      const current = this.journal[key]?.turns[turn]
      if (current?.state === 'cancelled') return true // the runner committed it first
      if (current?.state !== 'accepted' || this.live.get(key + turn) !== invocation) return false
      try {
        await this.saveResult(key, turn, { state: 'cancelled' })
      } catch {
        // A failed commit does not reopen the gate or acknowledge the Stop.
        throw new HubError('failed', 'Could not persist cancellation on the execution device')
      }
      return true
    })
  }

  finish(owner: TurnOwner, turn: string, result: TerminalTurn): Promise<TerminalTurn> {
    return this.serial(async () => {
      const key = scopedKey(owner, turn)
      const invocation = this.live.get(key + turn)
      const current = this.journal[key]?.turns[turn]
      if (!invocation || !current) throw new Error('The turn is not live')
      try {
        if (current.state !== 'accepted') return current
        const terminal = invocation.dispatchPrevented ? { state: 'cancelled' } as const : result
        await this.saveResult(key, turn, terminal)
        return terminal
      } finally {
        this.live.delete(key + turn)
      }
    })
  }

  private async saveResult(key: string, turn: string, result: TerminalTurn): Promise<void> {
    const conversation = this.journal[key]!
    const next = { ...this.journal, [key]: { ...conversation, turns: { ...conversation.turns, [turn]: result } } }
    await this.write(next)
    this.journal = next
  }

  private serial<T>(action: () => Promise<T>): Promise<T> {
    const pending = this.queue.then(action)
    this.queue = pending.catch(() => undefined)
    return pending
  }

  private async write(next: Journal): Promise<void> {
    await mkdir(dirname(this.file), { recursive: true })
    const temp = this.file + '.tmp'
    try {
      const handle = await open(temp, 'w', 0o600)
      try {
        await handle.writeFile(JSON.stringify(next))
        await handle.sync()
      } finally {
        await handle.close()
      }
      await rename(temp, this.file)
    } catch (error) {
      await rm(temp, { force: true }).catch(() => undefined)
      throw error
    }
  }
}
