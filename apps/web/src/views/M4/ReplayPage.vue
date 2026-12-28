<template>
  <div class="replay-page">
    <header class="console-heading">
      <div class="console-actions">
        <router-link :to="{ name: 'task-detail', params: { id: taskId } }" aria-label="返回任务详情">
          ← 任务详情
        </router-link>
        <h1>任务回放</h1>
        <el-tag v-if="summary" :type="statusMeta.tag">{{ statusMeta.label }}</el-tag>
      </div>
      <el-button :loading="loading" @click="load">刷新</el-button>
    </header>

    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon />

    <template v-if="!loading && !error && !summary">
      <el-empty :description="emptyText">
        <el-button type="primary" @click="load">重新加载</el-button>
      </el-empty>
    </template>

    <template v-if="summary">
      <el-alert
        v-if="summary.replayStatus !== 'READY'"
        :title="statusMeta.description"
        :type="summary.replayStatus === 'FAILED' ? 'error' : 'warning'"
        :closable="false"
        show-icon
      >
        <template #default>
          <span v-if="summary.replayStatus === 'FAILED'">
            {{ summary.recording?.errorMessage ?? '录像生成失败' }}
          </span>
          <span v-else-if="summary.replayStatus === 'RECORDING'">
            当前可查看事件，页面每 1 秒自动刷新；录制完成后将自动接上关键帧。
          </span>
          <span v-else>暂时无法播放录像，仍可查看运行记录与事件。</span>
        </template>
      </el-alert>

      <el-alert
        v-for="warning in warnings"
        :key="warning"
        :title="warning"
        type="warning"
        :closable="false"
        show-icon
      />

      <div class="summary-strip">
        <div class="metric">
          <span>任务状态</span>
          <strong>{{ statusLabel[summary.run.status] || summary.run.status }}</strong>
        </div>
        <div class="metric">
          <span>步骤</span>
          <strong>{{ summary.run.stepsUsed ?? 0 }} / {{ summary.run.maxSteps ?? '—' }}</strong>
        </div>
        <div class="metric">
          <span>关键帧</span>
          <strong>{{ manifest?.frames.length ?? 0 }}</strong>
        </div>
        <div class="metric">
          <span>事件 / 证据</span>
          <strong>{{ events.length }} / {{ artifacts.length }}</strong>
        </div>
      </div>

      <div class="replay-layout">
        <div class="replay-frame">
          <FrameViewer
            :frame="currentFrame"
            :frame-index="selectedFrameIndex"
            :frame-count="manifest?.frames.length ?? 0"
            :can-previous="canPreviousFrame"
            :can-next="canNextFrame"
            :empty-text="frameEmptyText"
            :loading="framesLoading"
            @previous="selectPreviousFrame"
            @next="selectNextFrame"
            @frame-error="retryCurrentFrame"
          />
        </div>
        <div class="replay-events">
          <EventTimeline
            :events="events"
            :selected-seq="selectedEvent?.seq ?? null"
            :failure-seq="summary.run.failureSeq"
            :started-at="timelineStartedAt"
            :duration-ms="timelineDurationMs"
            @select="selectEvent"
          />
        </div>
        <div class="replay-detail">
          <EventDetail :event="selectedEvent" :artifact="selectedArtifact" :frame-offset="selectedFrameOffset" />
        </div>
      </div>
      <details class="ids">
        <summary>任务与运行编号</summary>
        <p>任务　{{ taskId }}</p>
        <p>运行　{{ activeRunId }}</p>
      </details>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import type {
  ReplaySummary,
  RunArtifact,
  TaskEvent,
} from '@contracts/types'
import {
  getAllArtifacts,
  getAllEvents,
  getArtifactsPage,
  getEventsPage,
  getRecordingFramesPage,
  getReplaySummary,
  getTask,
  readableError,
  replayStatusMeta,
} from './api'
import {
  eventOffsetMs,
  initialReplayEvent,
  nearestPrecedingIndex,
  RecordingManifestLoader,
  type RecordingManifest,
} from './timeline'
import { RecordingFrameUrlStore } from './frameUrls'
import { SerialPoller } from './polling'
import EventDetail from './components/EventDetail.vue'
import EventTimeline from './components/EventTimeline.vue'
import FrameViewer from './components/FrameViewer.vue'

const statusLabel: Record<string, string> = {
  CREATED: '已创建', QUEUED: '排队中', RUNNING: '运行中', WAITING_CONFIRM: '待确认',
  WAITING_HUMAN: '人工接管中', WAITING_CONFIG: '需重新配置', FAILED: '已失败',
  SUCCEEDED: '已完成', STOPPED: '已停止',
}
const route = useRoute()
const taskId = computed(() => {
  const value = route.params.id
  return Array.isArray(value) ? String(value[0] ?? '') : String(value ?? '')
})
const explicitRunId = computed(() => {
  const value = route.query.runId
  return typeof value === 'string' ? value : ''
})

const loading = ref(false)
const error = ref('')
const warnings = ref<string[]>([])
const emptyText = ref('没有可显示的运行记录')
const activeRunId = ref('')
const summary = ref<ReplaySummary | null>(null)
const manifest = ref<RecordingManifest | null>(null)
const events = ref<TaskEvent[]>([])
const artifacts = ref<RunArtifact[]>([])
const frameUrls = ref<Record<string, string>>({})
const framesLoading = ref(false)
const selectedSeq = ref<number | null>(null)
const selectedFrameIndex = ref(-1)
const manifestLoader = new RecordingManifestLoader()
const frameStore = new RecordingFrameUrlStore(getRecordingFramesPage)
const frameRefreshAttempts = new Map<string, number>()
const poller = new SerialPoller(1_000, pollReplay)
let pollErrorWarned = false

const statusMeta = computed(() => {
  if (!summary.value) {
    return replayStatusMeta('DISABLED')
  }
  return replayStatusMeta(summary.value.replayStatus)
})

const selectedEvent = computed(
  () => events.value.find(event => event.seq === selectedSeq.value) ?? null,
)

const timelineStartedAt = computed(
  () => manifest.value?.startedAt ?? summary.value?.recording?.startedAt,
)
const timelineDurationMs = computed(
  () => manifest.value?.durationMs ?? summary.value?.recording?.durationMs,
)

const selectedArtifact = computed(() => {
  if (!selectedEvent.value) {
    return null
  }
  return artifacts.value.find(item => item.seq === selectedEvent.value?.seq) ?? null
})

const currentFrame = computed(() => {
  const frame = manifest.value?.frames[selectedFrameIndex.value]
  if (!frame) {
    return null
  }
  return {
    ...frame,
    url: frameUrls.value[frame.frameKey],
  }
})

const canPreviousFrame = computed(() => selectedFrameIndex.value > 0)
const canNextFrame = computed(
  () => selectedFrameIndex.value >= 0
    && selectedFrameIndex.value < (manifest.value?.frames.length ?? 0) - 1,
)

const selectedFrameOffset = computed(() => {
  if (!selectedEvent.value) {
    return null
  }
  return eventOffsetMs(selectedEvent.value, timelineStartedAt.value)
})

const frameEmptyText = computed(() => {
  switch (summary.value?.replayStatus) {
    case 'READY':
      return '本次录像没有关键帧'
    case 'RECORDING':
      return '关键帧仍在生成'
    case 'NO_SESSION':
      return '本次运行没有浏览器会话'
    case 'DISABLED':
      return '本次运行未启用录像'
    case 'FAILED':
      return '录像生成失败'
    case 'EXPIRED':
      return '录像已超过保留期'
    default:
      return '暂无关键帧'
  }
})

async function load(): Promise<void> {
  poller.stop()
  loading.value = true
  error.value = ''
  warnings.value = []
  summary.value = null
  manifest.value = null
  events.value = []
  artifacts.value = []
  frameUrls.value = {}
  frameRefreshAttempts.clear()
  selectedSeq.value = null
  selectedFrameIndex.value = -1
  pollErrorWarned = false

  try {
    manifestLoader.clear()
    frameStore.clear()
    if (!taskId.value) {
      throw new Error('URL 缺少 taskId')
    }

    let runId = explicitRunId.value
    if (!runId) {
      const task = await getTask(taskId.value)
      runId = task.currentRun?.runId ?? ''
      if (!runId) {
        emptyText.value = '该任务还没有运行记录'
        return
      }
    }
    activeRunId.value = runId
    summary.value = await getReplaySummary(runId)

    const [eventResult, artifactResult] = await Promise.allSettled([
      getAllEvents(runId),
      getAllArtifacts(runId),
    ])

    if (eventResult.status === 'fulfilled') {
      events.value = eventResult.value
    } else {
      warnings.value.push(`事件时间轴加载失败：${readableError(eventResult.reason)}`)
    }

    if (artifactResult.status === 'fulfilled') {
      artifacts.value = artifactResult.value
    } else {
      warnings.value.push(`证据产物加载失败：${readableError(artifactResult.reason)}`)
    }

    if (summary.value.replayStatus === 'READY') {
      await loadReadyManifest(summary.value)
    }

    const initialEvent = initialReplayEvent(events.value, summary.value.run.failureSeq)
    if (initialEvent) {
      await selectEvent(initialEvent)
    }
    if (summary.value.replayStatus === 'RECORDING') {
      poller.start()
    }
  } catch (reason) {
    error.value = readableError(reason)
  } finally {
    loading.value = false
  }
}

async function loadReadyManifest(current: ReplaySummary): Promise<void> {
  if (manifest.value) {
    return
  }
  if (!current.run.sessionId) {
    return
  }
  if (!current.recording) {
    const warning = 'Recording 缺失，无法加载时间轴清单'
    if (!warnings.value.includes(warning)) {
      warnings.value.push(warning)
    }
    return
  }
  try {
    const loaded = await manifestLoader.load(current.recording)
    manifest.value = loaded.manifest
    for (const warning of loaded.warnings) {
      if (!warnings.value.includes(warning)) {
        warnings.value.push(warning)
      }
    }
  } catch (reason) {
    const warning = `时间轴清单无效或加载失败：${readableError(reason)}`
    if (!warnings.value.includes(warning)) {
      warnings.value.push(warning)
    }
  }
}

async function pollReplay(): Promise<boolean> {
  const runId = activeRunId.value
  if (!runId || summary.value?.replayStatus !== 'RECORDING') {
    return false
  }
  try {
    const next = await getReplaySummary(runId)
    if (runId !== activeRunId.value) {
      return false
    }
    summary.value = next
    await refreshIncremental(runId, next.replayStatus !== 'RECORDING')
    pollErrorWarned = false

    if (next.replayStatus === 'RECORDING') {
      return true
    }
    if (next.replayStatus === 'READY') {
      await loadReadyManifest(next)
      const target = selectedEvent.value
        ?? initialReplayEvent(events.value, next.run.failureSeq)
      if (target) {
        await selectEvent(target)
      }
    }
    return false
  } catch (reason) {
    if (!pollErrorWarned) {
      warnings.value.push(`回放自动刷新失败：${readableError(reason)}`)
      pollErrorWarned = true
    }
    return true
  }
}

async function refreshIncremental(runId: string, drain: boolean): Promise<void> {
  let eventCursor = lastSeq(events.value)
  let artifactCursor = lastSeq(artifacts.value)
  let continuePaging: boolean
  do {
    const previousEventCursor = eventCursor
    const previousArtifactCursor = artifactCursor
    const [eventPage, artifactPage] = await Promise.all([
      getEventsPage(runId, eventCursor),
      getArtifactsPage(runId, artifactCursor),
    ])
    if ((eventPage.hasMore && eventPage.nextAfterSeq <= previousEventCursor)
        || (artifactPage.hasMore && artifactPage.nextAfterSeq <= previousArtifactCursor)) {
      throw new Error('增量刷新分页游标没有前进')
    }
    events.value = mergeBySeq(events.value, eventPage.items)
    artifacts.value = mergeBySeq(artifacts.value, artifactPage.items)
    eventCursor = Math.max(eventCursor, eventPage.nextAfterSeq)
    artifactCursor = Math.max(artifactCursor, artifactPage.nextAfterSeq)
    continuePaging = drain && (eventPage.hasMore || artifactPage.hasMore)
  } while (continuePaging)
}

function lastSeq(items: readonly { seq: number }[]): number {
  return items.reduce((maximum, item) => Math.max(maximum, item.seq), 0)
}

function mergeBySeq<T extends { seq: number }>(current: readonly T[], incoming: readonly T[]): T[] {
  const bySeq = new Map<number, T>()
  for (const item of current) {
    bySeq.set(item.seq, item)
  }
  for (const item of incoming) {
    bySeq.set(item.seq, item)
  }
  return [...bySeq.values()].sort((left, right) => left.seq - right.seq)
}

async function selectEvent(event: TaskEvent): Promise<void> {
  selectedSeq.value = event.seq
  if (!manifest.value || manifest.value.frames.length === 0) {
    selectedFrameIndex.value = -1
    return
  }
  const offsetMs = eventOffsetMs(event, timelineStartedAt.value)
  if (offsetMs == null) {
    selectedFrameIndex.value = 0
    await ensureFramesAround(selectedFrameIndex.value)
    return
  }
  const index = nearestPrecedingIndex(manifest.value.frames, offsetMs)
  selectedFrameIndex.value = index >= 0 ? index : 0
  await ensureFramesAround(selectedFrameIndex.value)
}

function selectPreviousFrame(): void {
  if (canPreviousFrame.value) {
    selectedFrameIndex.value--
    void ensureFramesAround(selectedFrameIndex.value)
  }
}

function selectNextFrame(): void {
  if (canNextFrame.value) {
    selectedFrameIndex.value++
    void ensureFramesAround(selectedFrameIndex.value)
  }
}

async function ensureFramesAround(index: number): Promise<void> {
  const recording = summary.value?.recording
  const sessionId = summary.value?.run.sessionId
  if (!manifest.value || !recording || !sessionId || index < 0) {
    return
  }
  framesLoading.value = true
  try {
    const result = await frameStore.ensureAround(
      sessionId,
      manifest.value.frames,
      index,
    )
    frameUrls.value = frameStore.snapshot()
    for (const warning of result.warnings) {
      if (!warnings.value.includes(warning)) {
        warnings.value.push(warning)
      }
    }
  } catch (reason) {
    const warning = `关键帧 URL 获取失败：${readableError(reason)}`
    if (!warnings.value.includes(warning)) {
      warnings.value.push(warning)
    }
  } finally {
    framesLoading.value = false
  }
}

async function retryCurrentFrame(): Promise<void> {
  const frame = currentFrame.value
  if (!frame || !manifest.value) {
    return
  }
  const attempts = frameRefreshAttempts.get(frame.frameKey) ?? 0
  if (attempts >= 2) {
    const warning = `关键帧重新取址后仍无法加载：${frame.frameKey}`
    if (!warnings.value.includes(warning)) {
      warnings.value.push(warning)
    }
    return
  }
  frameRefreshAttempts.set(frame.frameKey, attempts + 1)
  frameStore.invalidateAround(manifest.value.frames, selectedFrameIndex.value)
  frameUrls.value = frameStore.snapshot()
  await ensureFramesAround(selectedFrameIndex.value)
}

watch([taskId, explicitRunId], load, { immediate: true })
onBeforeUnmount(() => poller.stop())
</script>

<style scoped>
.replay-page {
  display: grid;
  gap: 15px;
  grid-template-columns: minmax(0, 1fr);
}
.console-heading {
  margin: 0;
}
.console-actions {
  gap: 18px;
}
.summary-strip {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 14px;
  padding: 14px;
  background: var(--soft);
  border-block: 1px solid var(--line);
}
.metric {
  display: flex;
  align-items: baseline;
  gap: 10px;
}
.metric span,
.ids {
  color: var(--muted);
  font-size: 13px;
}
.ids {
  overflow-wrap: anywhere;
}
.ids summary {
  cursor: pointer;
}
.replay-layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr) clamp(320px, 29vw, 440px);
  gap: 16px;
  align-items: start;
}
.replay-layout > * {
  min-width: 0;
  overflow-wrap: anywhere;
}
.replay-events {
  grid-area: 1 / 2 / 3;
}
.replay-events :deep(.el-card__body) {
  max-height: 68vh;
  overflow-y: auto;
}
.replay-layout :deep(.el-card__header) {
  padding: 12px 16px;
  font-weight: 600;
  background: var(--soft);
}
.replay-layout :deep(.el-card__body) {
  padding: 14px;
}
@media (max-width: 920px) {
  .replay-layout {
    grid-template-columns: minmax(0, 1fr);
  }
  .replay-events {
    grid-area: auto;
  }
  .replay-events :deep(.el-card__body) {
    max-height: 40vh;
  }
  .summary-strip {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .metric {
    flex-wrap: wrap;
    gap: 5px;
  }
}
</style>
