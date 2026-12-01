// A disposable executor with no model, network, real account or external tools.
import { appendFileSync } from 'node:fs'
import { PersistentTaskEndpoint } from '../../lib/persistent-task-endpoint.js'
import { PersistentTurns } from '../../lib/persistent-turns.js'

const [file, serializedOwner, turn, mode] = process.argv.slice(2)
const owner = JSON.parse(serializedOwner)
const endpoint = new PersistentTaskEndpoint(await PersistentTurns.open(file))
const prepared = Promise.withResolvers()
const execution = endpoint.run(owner, turn, { id: 'fixture', event() {} }, async () => 'fixture-session',
  async (_session, _event, beginDispatch) => {
    if (mode === 'dispatched') {
      beginDispatch(() => true) // the runner accepted Stop but has not confirmed the end
      appendFileSync(file + '.effects', 'one synthetic dispatch\n', { mode: 0o600 })
    }
    prepared.resolve()
    await new Promise(() => {})
  })

// Keep the worker alive at the boundary until the parent kills it, not until a graceful flush.
process.on('message', () => {})
process.on('disconnect', () => process.exit(0))
await Promise.race([prepared.promise, execution])
const stopped = await endpoint.stop(owner, turn)
process.send({ stopped, state: endpoint.status(owner, turn).state })
await execution
