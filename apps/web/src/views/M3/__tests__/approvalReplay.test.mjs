import assert from 'node:assert/strict'
import { after, test } from 'node:test'
import { fileURLToPath } from 'node:url'
import { createServer } from 'vite'

const server = await createServer({
  root: fileURLToPath(new URL('../../../..', import.meta.url)),
  configFile: fileURLToPath(new URL('../../../../vite.config.ts', import.meta.url)),
  appType: 'custom',
  logLevel: 'error',
  server: { middlewareMode: true, hmr: false },
})
after(() => server.close())
const { approvalIdentity, matchesApproval, siteHost } = await server.ssrLoadModule('/src/views/M3/approvalContext.ts')
const { savedResult } = await server.ssrLoadModule('/src/views/M3/resultLayout.ts')
const { timelineBins, buildTimelineMarkers } = await server.ssrLoadModule('/src/views/M4/timeline.ts')

const run = { runId: 'run-a', taskId: 'task-a', controlVersion: 1, pendingConfirmSeq: 9, status: 'WAITING_CONFIRM' }
const event = { runId: run.runId, type: 'confirm.request', seq: 9 }
const capture = (r = run, ev = event, synced = true) => approvalIdentity('project-a', run.taskId, r, ev, synced)

test('an unchanged poll retains a decision, every identity change invalidates it', () => {
  const original = capture()
  assert.ok(matchesApproval(original, capture({ ...run })))
  for (const key of ['projectId', 'taskId', 'runId', 'controlVersion', 'seq']) {
    assert.ok(!matchesApproval(original, { ...original, [key]: 'different' }))
  }
  const next = capture({ ...run, pendingConfirmSeq: 11 }, { ...event, seq: 11 })
  assert.ok(next && !matchesApproval(original, next))
  assert.equal(siteHost('https://username@example.com/path?q=test#hash'), 'example.com')
  assert.equal(siteHost('about:blank'), '未知站点')
})

test('missing or mismatched details, pagination and revoked requests fail closed', () => {
  for (const pendingConfirmSeq of [undefined, null, 10]) assert.equal(capture({ ...run, pendingConfirmSeq }), null)
  for (const status of ['WAITING_HUMAN', 'RUNNING', 'FAILED', 'STOPPED']) assert.equal(capture({ ...run, status }), null)
  assert.equal(capture(run, { ...event, runId: 'other' }), null)
  assert.equal(capture(run, { ...event, type: 'confirm.resolved' }), null)
  assert.equal(capture(run, event, false), null)
  assert.equal(capture(null), null)
})

test('only an explicit flag or the old envelope denotes partial data', () => {
  const wrapper = { truncated: true, originalLength: 8129 }
  assert.equal(savedResult(wrapper).partial, true)
  assert.equal(savedResult({ ...wrapper, preview: 'a' }).preview, 'a')
  assert.equal(savedResult(wrapper, false).partial, false)
  assert.equal(savedResult({ truncated: true }).partial, false)
  assert.equal(savedResult({ ...wrapper, amount: 3 }).partial, false)
  assert.equal(savedResult(null, true).partial, true)
  assert.equal(savedResult({}).summary, '未返回结果')
  assert.equal(savedResult({ note: '未提交' }).summary, '查看执行说明')
})

for (const count of [0, 1, 9, 45, 100]) {
  test('timeline preserves every event and its offset at density ' + count, () => {
    const events = Array.from({ length: count }, (_, i) => ({ seq: i + 1, ts: i * 100 }))
    const markers = buildTimelineMarkers(events, 0, 900)
    for (const target of [32, 44]) for (const timed of [false, true]) {
      const { bins, slots } = timelineBins(markers, 272, target, timed)
      assert.ok(272 / slots >= target)
      assert.deepEqual(bins.flatMap(bin => bin.events), events)
      assert.equal(new Set(bins.map(bin => bin.slot)).size, bins.length)
      assert.ok(bins.every(bin => bin.slot >= 0 && bin.slot < slots))
    }
    assert.deepEqual(markers.map(m => m.offsetMs), events.map(e => e.ts))
  })
}

test('equal timestamps share one group, zero duration uses ordinal buckets', () => {
  const markers = buildTimelineMarkers(Array.from({ length: 45 }, (_, i) => ({ seq: i + 1, ts: 0 })), 0, 900)
  assert.equal(timelineBins(markers, 320, 44, true).bins.length, 1)
  assert.equal(timelineBins(markers, 320, 44, false).bins.length, 7)
})
