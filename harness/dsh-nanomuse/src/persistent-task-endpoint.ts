import { HubError, type IncomingCall } from './hub.ts'
import { LiveTurn, type PersistentTurns, type TerminalTurn, type TurnEvent, type TurnOwner } from './persistent-turns.ts'

/** Bind this invocation's cancellation to the synchronous point that sends a prompt. */
export type BeginDispatch = (cancel: () => boolean) => void

/** Transport IDs are live routing handles. The journal owns the durable turn identity. */
export class PersistentTaskEndpoint {
  constructor(private readonly journal: PersistentTurns) {}

  status(owner: TurnOwner, turn: string): Record<string, unknown> {
    const result = this.journal.status(owner, turn)
    const live = this.journal.active(owner, turn)
    return result?.state === 'accepted' && live ? { ...result, events: live.events() } : result ?? { state: 'unknown' }
  }

  stop(owner: TurnOwner, turn: string): Promise<boolean> {
    return this.journal.stop(owner, turn)
  }

  async run(
    owner: TurnOwner,
    turn: string,
    call: IncomingCall,
    create: () => Promise<string>,
    execute: (session: string, emit: (event: TurnEvent) => void, beginDispatch: BeginDispatch) => Promise<Record<string, unknown>>,
  ): Promise<Record<string, unknown>> {
    const live = new LiveTurn()
    let reservation
    try {
      reservation = await this.journal.accept(owner, turn, create, live)
    } catch (error) {
      if (error instanceof HubError) throw error
      const code = (error as { code?: string }).code
      if (code === 'usage' || code === 'busy') throw new HubError(code, (error as Error).message)
      throw new HubError('failed', 'Could not persist acceptance on the execution device')
    }
    if (!reservation.accepted) return reservation.result

    const emit = (event: TurnEvent) => {
      if (live.dispatchPrevented) return
      live.record(event)
      // Delivery is opportunistic. A vanished socket must not change the executor outcome.
      try { call.event(event) } catch { /* The caller can query the retained state. */ }
    }
    let result: TerminalTurn
    try {
      emit({ stage: 'accepted', turn_id: turn })
      if (live.dispatchPrevented) result = { state: 'cancelled' }
      else {
        const answer = await execute(reservation.session, emit, (cancel) => live.beginDispatch(cancel))
        result = { state: 'completed', text: String(answer.text ?? '') }
      }
    } catch (error) {
      const failure = error instanceof HubError ? error : new HubError('failed', 'The execution device could not finish the turn')
      result = failure.code === 'cancelled'
        ? { state: 'cancelled' }
        : { state: 'failed', error: failure.code, message: failure.message }
    }
    return this.journal.finish(owner, turn, result)
  }
}
