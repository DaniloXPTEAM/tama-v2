import assert from 'node:assert/strict'
import { fork } from 'node:child_process'
import { once } from 'node:events'
import { mkdir, mkdtemp, readFile, rm } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { test } from 'node:test'
import { LiveTurn, PersistentTurns } from '../lib/persistent-turns.js'
import { PersistentTaskEndpoint } from '../lib/persistent-task-endpoint.js'

const contract = JSON.parse(await readFile(new URL(
  '../../../android/src/android/app/src/test/resources/hub-turn-contract.json', import.meta.url,
), 'utf8'))
const { conversation, turn, other } = contract
const owner = { account: 'account-a', caller: 'phone-a', conversation }

async function fixture(t) {
  const dir = await mkdtemp(join(tmpdir(), 'nm-turns-'))
  t.after(() => rm(dir, { recursive: true, force: true }))
  const file = join(dir, 'turns.json')
  return { file, store: await PersistentTurns.open(file) }
}

test('acceptance is durable, and reconnect recovers a completed answer', async (t) => {
  const { file, store } = await fixture(t)
  await store.accept(owner, turn, async () => 'session-a', new LiveTurn())
  const recovered = await PersistentTurns.open(file)
  assert.deepEqual(recovered.status(owner, turn), contract.interrupted)
  await store.finish(owner, turn, contract.completed)
  assert.deepEqual((await PersistentTurns.open(file)).status(owner, turn), contract.completed)
})

test('concurrent duplicate acceptance creates only one session and one run', async (t) => {
  const { store } = await fixture(t)
  let created = 0
  const create = async () => { created++; return 'session-a' }
  const result = await Promise.all([store.accept(owner, turn, create, new LiveTurn()), store.accept(owner, turn, create, new LiveTurn())])
  assert.equal(created, 1)
  assert.equal(result.filter((entry) => entry.accepted).length, 1)
  await assert.rejects(store.accept(owner, other, create, new LiveTurn()), { code: 'busy' })
})

test('status and context are scoped to the authenticated caller and account', async (t) => {
  const { store } = await fixture(t)
  await store.accept(owner, turn, async () => 'session-a', new LiveTurn())
  assert.equal(store.status({ ...owner, caller: 'phone-b' }, turn), undefined)
  assert.equal(store.status({ ...owner, account: 'account-b' }, turn), undefined)
  await store.finish(owner, turn, { state: 'cancelled' })
  const next = await store.accept(owner, other, async () => assert.fail('context must be reused'), new LiveTurn())
  assert.equal(next.session, 'session-a')
})

test('failed acceptance cannot be acknowledged as durable', async (t) => {
  const { file, store } = await fixture(t)
  await rm(file, { force: true })
  await mkdir(file)
  await assert.rejects(store.accept(owner, turn, async () => 'session-a', new LiveTurn()))
  assert.equal(store.status(owner, turn), undefined)
})

test('a dropped caller can recover the answer without replaying the executor', async (t) => {
  const { file, store } = await fixture(t)
  const endpoint = new PersistentTaskEndpoint(store)
  let runs = 0
  let complete
  const answer = new Promise((resolve) => { complete = resolve })
  let acknowledge
  const accepted = new Promise((resolve) => { acknowledge = resolve })
  const call = { id: 'original', from: { id: owner.caller }, event: acknowledge }
  const send = () => endpoint.run(owner, turn, call, async () => 'session-a', async () => {
    runs++
    return answer
  })
  const pending = send()
  assert.deepEqual(await accepted, { stage: 'accepted', turn_id: turn })
  assert.equal((await PersistentTurns.open(file)).status(owner, turn).state, 'interrupted')
  assert.equal((await send()).state, 'accepted')
  complete({ text: 'finished after disconnect' })
  await pending
  assert.equal((await send()).text, 'finished after disconnect')
  assert.equal(runs, 1)
})

test('status returns live progress and only unanswered approvals', async (t) => {
  const { store } = await fixture(t)
  const endpoint = new PersistentTaskEndpoint(store)
  const call = { id: 'original', from: { id: owner.caller }, event: () => {} }
  await endpoint.run(owner, turn, call, async () => 'session-a', async (_session, emit) => {
    emit({ stage: 'text', text: 'first', partial: true })
    emit({ stage: 'text', text: 'first and second', partial: true })
    emit({ stage: 'approval', approval_id: 'answered', timeout: 30 })
    emit({ stage: 'approval_result', approval_id: 'answered', status: 'approved' })
    emit({ stage: 'approval', approval_id: 'pending', timeout: 30 })
    const status = endpoint.status(owner, turn)
    assert.equal(status.state, 'accepted')
    assert.deepEqual(status.events.map((event) => event.text ?? event.approval_id), ['first and second', 'pending'])
    return { text: 'done' }
  })
  assert.deepEqual(endpoint.status(owner, turn), { state: 'completed', text: 'done' })
})

test('a failed Stop write cannot acknowledge cancellation or unblock the prompt', { timeout: 5000 }, async (t) => {
  const { file, store } = await fixture(t)
  const endpoint = new PersistentTaskEndpoint(store)
  const preparing = Promise.withResolvers()
  const release = Promise.withResolvers()
  let dispatched = false
  const pending = endpoint.run(owner, turn, { id: 'prepare', event() {} }, async () => 'session-a',
    async (_session, _event, beginDispatch) => {
      preparing.resolve()
      await release.promise
      beginDispatch(() => false)
      dispatched = true
      return { text: 'must not be dispatched' }
    })
  await preparing.promise
  // A deterministic filesystem failure before the atomic replacement of the journal.
  await mkdir(file + '.tmp')
  try {
    await assert.rejects(endpoint.stop(owner, turn), { code: 'failed' })
    assert.equal(endpoint.status(owner, turn).state, 'accepted')
  } finally {
    release.resolve()
  }
  await assert.rejects(pending)
  assert.equal(dispatched, false)
  assert.deepEqual(endpoint.status(owner, turn), { state: 'interrupted' })
  assert.deepEqual((await PersistentTurns.open(file)).status(owner, turn), { state: 'interrupted' })
})

for (const [mode, stateBeforeLoss, stateAfterLoss] of [
  ['preparing', 'cancelled', 'cancelled'],
  ['dispatched', 'accepted', 'interrupted'],
]) {
  test(`loss of the executor after Stop while ${mode} preserves ${stateAfterLoss}, with no replay`, {
    timeout: 10000, skip: process.platform === 'win32' ? 'requires SIGKILL and Unix exit status' : false,
  }, async (t) => {
    const { file } = await fixture(t)
    const child = fork(new URL('./fixtures/persistent-stop-process.mjs', import.meta.url),
      [file, JSON.stringify(owner), turn, mode], { execArgv: [], stdio: ['ignore', 'ignore', 'inherit', 'ipc'] })
    const exit = once(child, 'exit')
    t.after(async () => {
      if (child.exitCode === null && child.signalCode === null) child.kill('SIGKILL')
      await exit
    })
    const [reply] = await Promise.race([once(child, 'message'), exit.then(([code, signal]) => {
      assert.fail(`fixture exited before Stop acknowledgement: ${code}/${signal}`)
    })])
    assert.deepEqual(reply, { stopped: true, state: stateBeforeLoss })
    assert.equal(child.kill('SIGKILL'), true)
    assert.deepEqual(await exit, [null, 'SIGKILL'])

    const endpoint = new PersistentTaskEndpoint(await PersistentTurns.open(file))
    assert.deepEqual(endpoint.status(owner, turn), { state: stateAfterLoss })
    assert.equal(await endpoint.stop(owner, turn), false)
    assert.deepEqual(await endpoint.run(owner, turn, { id: 'reconnect', event: () => assert.fail('must not send progress') },
      async () => assert.fail('must not create a session'), async () => assert.fail('must not dispatch again')), { state: stateAfterLoss })
    if (mode === 'preparing') await assert.rejects(readFile(file + '.effects'), { code: 'ENOENT' })
    else assert.equal(await readFile(file + '.effects', 'utf8'), 'one synthetic dispatch\n')
  })
}
