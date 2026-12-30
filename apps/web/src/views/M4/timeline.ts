import type { Recording, ReplaySummary, RunArtifact, TaskEvent } from '@contracts/types'

/** 冻结清单结构。OpenAPI 用 Recording.description 描述它，尚未生成独立 TS schema。 */
export interface RecordingManifestFrame {
  offsetMs: number
  frameKey: string
}

export interface RecordingManifest {
  version: 1
  startedAt: number
  durationMs: number
  frames: RecordingManifestFrame[]
}

export interface ManifestLoadResult {
  manifest: RecordingManifest
  warnings: string[]
}

export interface TimelineGroup {
  key: string
  step: number | null
  events: TaskEvent[]
}

export interface TimelineMarker {
  event: TaskEvent
  offsetMs: number
  positionPercent: number
}

/** 当前事件对应的步骤上下文：动作、错误和证据截图可能来自同一步骤里的其他事件。 */
export interface ReplayEventContext {
  artifact: RunArtifact | null
  stepEvents: TaskEvent[]
  actionEvent: TaskEvent | null
  anchorEvent: TaskEvent
  errorEvent: TaskEvent | null
  action: string | null
  status: string | null
  errorCode: string | null
  errorMessage: string | null
}

export class ReplayManifestError extends Error {
  constructor(message: string) {
    super(message)
    this.name = 'ReplayManifestError'
  }
}

type ManifestFetcher = typeof fetch

/**
 * 解析并校验冻结的 Recording manifest。
 *
 * <p>损坏或未知版本必须拒绝，不能猜测格式；frameCount 与 frames.length 不一致时
 * 按契约以 frames 为准，并返回 warning 供页面提示 M2 数据偏差。
 */
export function parseRecordingManifest(
  raw: unknown,
  recording?: Recording,
): ManifestLoadResult {
  if (!isRecord(raw)) {
    throw new ReplayManifestError('manifest 顶层必须是对象')
  }
  if (raw.version !== 1) {
    throw new ReplayManifestError(`不支持的 manifest version：${String(raw.version)}`)
  }
  if (!isSafeInteger(raw.startedAt)) {
    throw new ReplayManifestError('manifest.startedAt 必须是 UTC 毫秒整数')
  }
  if (!isSafeInteger(raw.durationMs) || raw.durationMs < 0) {
    throw new ReplayManifestError('manifest.durationMs 必须是非负整数')
  }
  if (!Array.isArray(raw.frames)) {
    throw new ReplayManifestError('manifest.frames 必须是数组')
  }

  const frames: RecordingManifestFrame[] = []
  const seenKeys = new Set<string>()
  let previousOffset = -1

  for (let index = 0; index < raw.frames.length; index++) {
    const candidate = raw.frames[index]
    if (!isRecord(candidate)) {
      throw new ReplayManifestError(`manifest.frames[${index}] 必须是对象`)
    }
    if (!isSafeInteger(candidate.offsetMs) || candidate.offsetMs < 0) {
      throw new ReplayManifestError(`manifest.frames[${index}].offsetMs 必须是非负整数`)
    }
    if (candidate.offsetMs > raw.durationMs) {
      throw new ReplayManifestError(
        `manifest.frames[${index}].offsetMs 超过 durationMs`,
      )
    }
    if (candidate.offsetMs <= previousOffset) {
      throw new ReplayManifestError('manifest.frames.offsetMs 必须严格递增')
    }
    if (typeof candidate.frameKey !== 'string' || !candidate.frameKey.trim()) {
      throw new ReplayManifestError(`manifest.frames[${index}].frameKey 不能为空`)
    }
    if (seenKeys.has(candidate.frameKey)) {
      throw new ReplayManifestError('manifest.frames.frameKey 必须唯一')
    }

    previousOffset = candidate.offsetMs
    seenKeys.add(candidate.frameKey)
    frames.push({
      offsetMs: candidate.offsetMs,
      frameKey: candidate.frameKey,
    })
  }

  const manifest: RecordingManifest = {
    version: 1,
    startedAt: raw.startedAt,
    durationMs: raw.durationMs,
    frames,
  }
  const warnings: string[] = []

  if (recording?.startedAt != null && recording.startedAt !== manifest.startedAt) {
    throw new ReplayManifestError('manifest.startedAt 与 Recording.startedAt 不一致')
  }
  if (recording?.durationMs != null && recording.durationMs !== manifest.durationMs) {
    throw new ReplayManifestError('manifest.durationMs 与 Recording.durationMs 不一致')
  }
  if (recording?.frameCount != null && recording.frameCount !== frames.length) {
    warnings.push(
      `Recording.frameCount=${recording.frameCount} 与 manifest.frames.length=${frames.length} 不一致，已以 manifest 为准`,
    )
  }

  return { manifest, warnings }
}

/** 事件定位到录制零点后的偏移；录制开始前的 Run 级事件收敛到 0。 */
export function eventOffsetMs(event: TaskEvent, startedAt?: number | null): number | null {
  if (startedAt == null || !Number.isFinite(event.ts)) {
    return null
  }
  return Math.max(0, event.ts - startedAt)
}

/**
 * 步骤内事件定位的关键帧统一以 agent.action 的 ts 为基准。
 * agent.observe / artifact.screenshot 发生在动作完成之后，直接拿它们自己的 ts
 * 定位会把 1 秒预算花在动作执行耗时上；Run 级事件没有步骤动作，使用自身 ts。
 */
export function anchorEventFor(event: TaskEvent, events: readonly TaskEvent[]): TaskEvent {
  if (event.step == null || event.type === 'agent.action') {
    return event
  }
  const actionEvents = events
    .filter(candidate => candidate.step === event.step && candidate.type === 'agent.action')
    .sort((left, right) => left.seq - right.seq)
  const preceding = actionEvents.filter(candidate => candidate.seq <= event.seq)
  return preceding[preceding.length - 1] ?? actionEvents[0] ?? event
}

/** 当前事件用于定位关键帧的录制偏移（步骤事件锚定到 agent.action.ts）。 */
export function eventAnchorOffsetMs(
  event: TaskEvent,
  events: readonly TaskEvent[],
  startedAt?: number | null,
): number | null {
  return eventOffsetMs(anchorEventFor(event, events), startedAt)
}

/**
 * 找当前事件关联的证据产物：同 seq 精确匹配优先；M3 的永久截图是独立的
 * artifact.screenshot 事件，因此动作/观察事件按同 step 匹配最近产物。
 */
export function artifactForEvent(
  event: TaskEvent | null,
  artifacts: readonly RunArtifact[],
): RunArtifact | null {
  if (!event) {
    return null
  }
  const exact = artifacts.find(item => item.seq === event.seq)
  if (exact) {
    return exact
  }
  if (event.step == null) {
    return null
  }
  const candidates = artifacts.filter(item => item.step === event.step)
  if (candidates.length === 0) {
    return null
  }
  return [...candidates].sort((left, right) => {
    const leftAfter = left.seq >= event.seq ? 0 : 1
    const rightAfter = right.seq >= event.seq ? 0 : 1
    if (leftAfter !== rightAfter) {
      return leftAfter - rightAfter
    }
    return Math.abs(left.seq - event.seq) - Math.abs(right.seq - event.seq)
  })[0] ?? null
}

/** 产物列表点击定位：先找同 seq 的事件，再退回同步骤的动作事件。 */
export function eventForArtifact(
  artifact: RunArtifact,
  events: readonly TaskEvent[],
): TaskEvent | null {
  const exact = events.find(event => event.seq === artifact.seq)
  if (exact) {
    return exact
  }
  if (artifact.step == null) {
    return null
  }
  const stepEvents = events
    .filter(event => event.step === artifact.step)
    .sort((left, right) => left.seq - right.seq)
  return stepEvents.find(event => event.type === 'agent.action')
    ?? stepEvents.find(event => event.action != null)
    ?? stepEvents[0]
    ?? null
}

/** 汇总当前选中事件的步骤上下文，供详情区同时展示动作、错误和证据。 */
export function resolveEventContext(
  event: TaskEvent | null,
  events: readonly TaskEvent[],
  artifacts: readonly RunArtifact[],
): ReplayEventContext | null {
  if (!event) {
    return null
  }
  const stepEvents = event.step == null
    ? [event]
    : events
      .filter(candidate => candidate.step === event.step)
      .sort((left, right) => left.seq - right.seq)
  const actionEvent = event.type === 'agent.action'
    ? event
    : stepEvents.find(candidate => candidate.type === 'agent.action')
      ?? stepEvents.find(candidate => candidate.action != null)
      ?? null
  const errorEvents = stepEvents.filter(candidate => candidate.errorCode != null || candidate.errorMessage != null)
  const ownError = event.errorCode != null || event.errorMessage != null ? event : null
  const errorEvent = ownError ?? errorEvents[errorEvents.length - 1] ?? null
  return {
    artifact: artifactForEvent(event, artifacts),
    stepEvents,
    actionEvent,
    anchorEvent: anchorEventFor(event, events),
    errorEvent,
    action: event.action ?? actionEvent?.action ?? null,
    status: event.status ?? errorEvent?.status ?? actionEvent?.status ?? null,
    errorCode: event.errorCode ?? errorEvent?.errorCode ?? null,
    errorMessage: event.errorMessage ?? errorEvent?.errorMessage ?? null,
  }
}

/** READY 但 Recording.manifestUrl 尚未生成：录像正在收尾，页面应继续短轮询。 */
export function manifestPending(summary: ReplaySummary | null): boolean {
  if (!summary || summary.replayStatus !== 'READY' || !summary.run.sessionId) {
    return false
  }
  return Boolean(summary.recording) && !summary.recording?.manifestUrl?.trim()
}

/**
 * 连续同 step 的事件归入一组；step=null 的 Run 级事件保持原顺序独立成组。
 * 这样 run.created 在顶部、run.finished 在底部，不会被硬塞进最后一个步骤。
 */
export function groupEventsByStep(events: readonly TaskEvent[]): TimelineGroup[] {
  const groups: TimelineGroup[] = []
  for (const event of events) {
    const previous = groups[groups.length - 1]
    if (previous && event.step != null && previous.step === event.step) {
      previous.events.push(event)
      continue
    }
    groups.push({
      key: event.step == null ? `run:${event.seq}` : `step:${event.step}`,
      step: event.step,
      events: [event],
    })
  }
  return groups
}

/** 生成时间轴概览标记；位置被限制在 0~100，避免坏时间戳把标记画到轨道外。 */
export function buildTimelineMarkers(
  events: readonly TaskEvent[],
  startedAt: number | null | undefined,
  durationMs: number | null | undefined,
): TimelineMarker[] {
  return events.map(event => {
    const offsetMs = eventOffsetMs(event, startedAt)
    const positionPercent = offsetMs == null || durationMs == null || durationMs <= 0
      ? 0
      : Math.min(100, Math.max(0, (offsetMs / durationMs) * 100))
    return {
      event,
      offsetMs: offsetMs ?? 0,
      positionPercent,
    }
  })
}

/** 打开回放时优先定位 failureSeq；找不到时退回第一条事件。 */
export function initialReplayEvent(
  events: readonly TaskEvent[],
  failureSeq?: number | null,
): TaskEvent | null {
  if (failureSeq != null) {
    const failed = events.find(event => event.seq === failureSeq)
    if (failed) {
      return failed
    }
  }
  return events[0] ?? null
}

/** 返回 offsetMs 不大于目标偏移的最后一个下标；没有前置项时返回 -1。 */
export function nearestPrecedingIndex(
  items: readonly { offsetMs: number }[],
  offsetMs: number,
): number {
  let low = 0
  let high = items.length - 1
  let found = -1
  while (low <= high) {
    const middle = Math.floor((low + high) / 2)
    if (items[middle].offsetMs <= offsetMs) {
      found = middle
      low = middle + 1
    } else {
      high = middle - 1
    }
  }
  return found
}

/**
 * 页面级 manifest 加载器：同一页面实例对同一清单只发一次请求。
 * 手动刷新时调用 clear() 才会重新获取。
 */
export class RecordingManifestLoader {
  private readonly cache = new Map<string, Promise<ManifestLoadResult>>()
  private readonly fetcher: ManifestFetcher

  constructor(fetcher: ManifestFetcher = globalThis.fetch.bind(globalThis)) {
    this.fetcher = fetcher
  }

  load(recording: Recording): Promise<ManifestLoadResult> {
    const url = recording.manifestUrl?.trim()
    if (!url) {
      return Promise.reject(new ReplayManifestError('Recording.manifestUrl 为空'))
    }
    const cacheKey = recording.manifestKey?.trim() || url
    const existing = this.cache.get(cacheKey)
    if (existing) {
      return existing
    }

    const pending = this.fetchAndParse(url, recording)
    this.cache.set(cacheKey, pending)
    // 失败不应被永久缓存；下一次手动重试仍应允许重新请求。
    pending.catch(() => {
      if (this.cache.get(cacheKey) === pending) {
        this.cache.delete(cacheKey)
      }
    })
    return pending
  }

  clear(): void {
    this.cache.clear()
  }

  private async fetchAndParse(url: string, recording: Recording): Promise<ManifestLoadResult> {
    // manifestUrl 是对象存储预签名地址，不是 /api 业务接口；不能走 request()，
    // 但也不附加 JWT，避免把用户凭证发给对象存储。
    const response = await this.fetcher(url, {
      method: 'GET',
      cache: 'no-store',
    })
    if (!response.ok) {
      throw new ReplayManifestError(`manifest 下载失败：HTTP ${response.status}`)
    }
    let raw: unknown
    try {
      raw = await response.json()
    } catch {
      throw new ReplayManifestError('manifest 不是合法 JSON')
    }
    return parseRecordingManifest(raw, recording)
  }
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

function isSafeInteger(value: unknown): value is number {
  return typeof value === 'number' && Number.isSafeInteger(value)
}

/** 用时间格合并命中区，不更改事件的播放偏移。没有录像区间时按序号均分。 */
export function timelineBins(markers: readonly TimelineMarker[], width: number, target: number, timed: boolean) {
  const slots = Math.max(1, Math.floor(width / target))
  const bySlot = new Map<number, TaskEvent[]>()
  markers.forEach(({ event, positionPercent }, i) => {
    const ratio = timed ? positionPercent / 100 : (i + 0.5) / markers.length
    const slot = Math.min(slots - 1, Math.max(0, Math.floor(ratio * slots)))
    const events = bySlot.get(slot) ?? []
    events.push(event)
    bySlot.set(slot, events)
  })
  return { slots, bins: [...bySlot].sort(([a], [b]) => a - b).map(([slot, events]) => ({ slot, events })) }
}
