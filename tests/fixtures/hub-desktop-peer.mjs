// Real DSH transport with an inert task handler. No Desktop UI, provider or filesystem effects.
import { createInterface } from 'node:readline'
import { pathToFileURL } from 'node:url'

const { HubClient, HubError } = await import(pathToFileURL(process.argv[2]).href)
const relay = new URL(process.argv[3])
if (relay.protocol !== 'ws:' || relay.hostname !== '127.0.0.1' || relay.pathname !== '/v1/hub') {
  throw new Error('This fixture requires an IPv4 loopback relay')
}
const client = new HubClient({
  url: relay.href,
  key: async () => process.env.TAMA_FIXTURE_HUB_KEY,
  device: () => ({ id: 'desktop-fixture', name: 'Desktop fixture', kind: 'computer', os: 'Node', version: 'fixture', actions: ['task', 'stop'] }),
})
const send = (body) => process.stdout.write(`${JSON.stringify(body)}\n`)
let calls = 0
let stopped = 0
const pending = new Map()
client.handle('task', async (args, call) => {
  const n = ++calls
  const id = `step-${n}`
  call.event({ stage: 'tool', id, name: 'fixture', summary: 'Checking a synthetic message' })
  if (args.text === 'fixture wait for stop') {
    await new Promise((resolve) => pending.set(call.id, resolve))
    throw new HubError('cancelled', 'Fixture stopped')
  }
  call.event({ stage: 'tool_result', id, name: 'fixture', ok: true, summary: 'No external effects' })
  return { text: `Desktop answer ${n}: ${args.text}` }
})
client.handle('stop', async (args) => {
  const release = pending.get(args.call)
  if (!release) return { stopped: false }
  pending.delete(args.call)
  stopped++
  release()
  return { stopped: true }
})
const welcome = Promise.withResolvers()
client.onState(() => { if (client.connected) welcome.resolve() })
client.start()
try {
  await welcome.promise
  send({ ready: true })
  for await (const line of createInterface({ input: process.stdin })) {
    const command = JSON.parse(line)
    if (command.count) send({ calls })
    else if (command.stopCount) send({ stopped, pending: pending.size })
    else {
      try {
        send(await client.call(command.to, 'task', {
          text: command.text, conversation: 'runtime-fixture-chat',
        }, { timeoutMs: 5000 }))
      } catch (error) {
        if (!(error instanceof HubError)) throw error
        send({ error: error.code, message: error.message })
      }
    }
  }
} finally {
  client.stop()
}
