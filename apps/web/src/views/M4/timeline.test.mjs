import test from 'node:test'
import assert from 'node:assert/strict'
import {
  anchorEventFor,
  artifactForEvent,
  eventAnchorOffsetMs,
  eventForArtifact,
  manifestPending,
  resolveEventContext,
} from './timeline.ts'

const event = (seq, overrides = {}) => ({
  runId: 'run-1',
  seq,
  ts: 1_000 + seq * 100,
  type: 'system',
  actor: 'AGENT',
  step: null,
  action: null,
  status: null,
  errorCode: null,
  errorMessage: null,
  screenshotKey: null,
  payload: null,
  ...overrides,
})

const artifact = (seq, step) => ({
  artifactKey: `snap-run-${seq}.jpg`,
  kind: 'SCREENSHOT',
  step,
  seq,
  ts: 1_000 + seq * 100,
  fileName: `step-${step}-${seq}.jpg`,
  mimeType: 'image/jpeg',
  sizeBytes: 100,
  contentPath: `/api/runs/run-1/artifacts/content?seq=${seq}`,
})

const stepEvents = [
  event(1, { type: 'run.created', actor: 'SYSTEM' }),
  event(2, { type: 'run.step.start', actor: 'SYSTEM', step: 1, status: 'RUNNING' }),
  event(3, { type: 'agent.action', step: 1, action: 'navigate', status: 'RUNNING' }),
  event(4, {
    type: 'agent.observe',
    step: 1,
    action: 'navigate',
    status: 'RUNNING',
    errorCode: 'STALE_REF',
    errorMessage: '页面已变化',
  }),
  event(5, { type: 'artifact.screenshot', step: 1 }),
  event(6, { type: 'run.finished', actor: 'AGENT', step: null, status: 'SUCCEEDED' }),
]

const artifacts = [artifact(5, 1)]

test('步骤事件按同一步骤匹配独立 artifact.screenshot 产物', () => {
  const action = stepEvents.find(item => item.seq === 3)
  const observe = stepEvents.find(item => item.seq === 4)
  const screenshot = stepEvents.find(item => item.seq === 5)
  const runFinished = stepEvents.find(item => item.seq === 6)

  assert.equal(artifactForEvent(action, artifacts)?.seq, 5)
  assert.equal(artifactForEvent(observe, artifacts)?.seq, 5)
  assert.equal(artifactForEvent(screenshot, artifacts)?.seq, 5)
  assert.equal(artifactForEvent(runFinished, artifacts), null)
})

test('步骤内观察和证据事件统一用 agent.action.ts 作为关键帧定位基准', () => {
  const action = stepEvents.find(item => item.seq === 3)
  const observe = stepEvents.find(item => item.seq === 4)
  const screenshot = stepEvents.find(item => item.seq === 5)
  const runFinished = stepEvents.find(item => item.seq === 6)

  assert.equal(anchorEventFor(observe, stepEvents).seq, 3)
  assert.equal(anchorEventFor(screenshot, stepEvents).seq, 3)
  assert.equal(anchorEventFor(runFinished, stepEvents).seq, 6)
  assert.equal(eventAnchorOffsetMs(action, stepEvents, 1_000), 300)
  assert.equal(eventAnchorOffsetMs(observe, stepEvents, 1_000), 300)
  assert.equal(eventAnchorOffsetMs(screenshot, stepEvents, 1_000), 300)
  assert.equal(eventAnchorOffsetMs(runFinished, stepEvents, 1_000), 600)
})

test('证据事件从同步骤动作和观察事件补齐动作、错误与截图', () => {
  const screenshot = stepEvents.find(item => item.seq === 5)
  const context = resolveEventContext(screenshot, stepEvents, artifacts)

  assert.equal(context?.artifact?.seq, 5)
  assert.equal(context?.actionEvent?.seq, 3)
  assert.equal(context?.anchorEvent.seq, 3)
  assert.equal(context?.action, 'navigate')
  assert.equal(context?.errorCode, 'STALE_REF')
  assert.equal(context?.errorMessage, '页面已变化')
})

test('产物列表定位优先命中同 seq 事件，缺失时回退同步骤动作事件', () => {
  const screenshot = stepEvents.find(item => item.seq === 5)
  assert.equal(eventForArtifact(artifacts[0], stepEvents)?.seq, screenshot?.seq)

  const withoutScreenshotEvent = stepEvents.filter(item => item.seq !== 5)
  assert.equal(eventForArtifact(artifacts[0], withoutScreenshotEvent)?.seq, 3)
})

test('READY 但 manifestUrl 尚未生成的摘要继续等待收尾', () => {
  const base = {
    run: { sessionId: 'session-1' },
    replayStatus: 'READY',
    recording: { status: 'READY', manifestUrl: '' },
  }
  assert.equal(manifestPending(base), true)
  assert.equal(manifestPending({ ...base, recording: { status: 'READY', manifestUrl: 'http://x/manifest' } }), false)
  assert.equal(manifestPending({ ...base, replayStatus: 'RECORDING' }), false)
  assert.equal(manifestPending({ ...base, recording: undefined }), false)
  assert.equal(manifestPending({ ...base, run: { sessionId: null } }), false)
})
