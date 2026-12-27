<template>
  <div class="replay-page">
    <div class="page-header">
      <div>
        <h2>任务回放</h2>
        <div class="subline">
          <span v-if="activeRunId">Run {{ activeRunId }}</span>
          <span v-else>等待解析 Run</span>
          <span v-if="taskId">Task {{ taskId }}</span>
        </div>
      </div>
      <div class="header-actions">
        <el-tag
          v-if="summary"
          :type="statusMeta.tag"
          effect="dark"
        >
          {{ statusMeta.label }}
        </el-tag>
        <el-button :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <el-alert
      v-if="error"
      :title="error"
      type="error"
      :closable="false"
      show-icon
    />

    <template v-if="!loading && !error && !summary">
      <el-empty :description="emptyText">
        <el-button type="primary" @click="load">重新加载</el-button>
      </el-empty>
    </template>

    <template v-if="summary">
      <el-alert
        v-if="effectiveStatus !== 'READY'"
        :title="statusMeta.description"
        :type="effectiveStatus === 'FAILED' ? 'error' : 'warning'"
        :closable="false"
        show-icon
      >
        <template #default>
          <span v-if="waitingForManifest">
            录像正在收尾，页面会自动重试加载时间轴清单。
          </span>
          <span v-else-if="effectiveStatus === 'FAILED'">
            {{ summary.recording?.errorMessage ?? 'Recording 生成失败' }}
          </span>
          <span v-else-if="effectiveStatus === 'RECORDING'">
            当前可查看事件，页面每 1 秒自动刷新；录制完成后将自动接上关键帧。
          </span>
          <span v-else>
            回放区不可用，但仍保留 Run 与事件审计信息。
          </span>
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
          <span>Run 状态</span>
          <strong>{{ summary.run.status }}</strong>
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

      <el-row :gutter="16">
        <el-col :xs="24" :xl="10">
          <FrameViewer
            :frame="currentFrame"
            :frame-index="selectedFrameIndex"
            :frame-count="manifest?.frames.length ?? 0"
            :can-previous="canPreviousFrame"
            :can-next="canNextFrame"
            :can-download="Boolean(currentFrame?.url)"
            :empty-text="frameEmptyText"
            :loading="framesLoading"
            @previous="selectPreviousFrame"
            @next="selectNextFrame"
            @download="downloadCurrentFrame"
            @frame-error="retryCurrentFrame"
          />
        </el-col>
        <el-col :xs="24" :xl="9">
          <EventTimeline
            :events="events"
            :selected-seq="selectedEvent?.seq ?? null"
            :failure-seq="summary.run.failureSeq"
            :started-at="timelineStartedAt"
            :duration-ms="timelineDurationMs"
            @select="selectEvent"
          />
        </el-col>
        <el-col :xs="24" :xl="5">
          <EventDetail
            :event="selectedEvent"
            :artifact="selectedArtifact"
            :context="selectedContext"
            :frame-offset="selectedFrameOffset"
          />
        </el-col>
      </el-row>

      <el-card class="artifact-card" shadow="never">
        <template #header>
          <div class="card-header">
            <span>证据与产物</span>
            <el-tag size="small" type="info">{{ sortedArtifacts.length }} 项</el-tag>
          </div>
        </template>

        <div v-if="sortedArtifacts.length === 0" class="artifact-empty">
          {{ artifactEmptyText }}
        </div>
        <div v-else class="artifact-list">
          <div
            v-for="artifact in sortedArtifacts"
            :key="artifact.artifactKey"
            class="artifact-row"
            :class="{ selected: selectedArtifact?.artifactKey === artifact.artifactKey }"
            role="button"
            tabindex="0"
            @click="locateArtifact(artifact)"
            @keyup.enter="locateArtifact(artifact)"
          >
            <span class="artifact-seq">#{{ artifact.seq }}</span>
            <div class="artifact-main">
              <strong>{{ artifact.fileName || artifact.artifactKey }}</strong>
              <span>
                {{ artifact.kind === 'SCREENSHOT' ? '证据截图' : artifact.kind }}
                · {{ artifact.step == null ? 'Run 级' : `步骤 ${artifact.step}` }}
                · {{ formatArtifactTime(artifact.ts) }}
              </span>
            </div>
            <span class="artifact-size">{{ formatBytes(artifact.sizeBytes) }}</span>
            <el-button
              size="small"
              text
              type="primary"
              :loading="downloadingArtifactKey === artifact.artifactKey"
              @click.stop="downloadArtifactFile(artifact)"
            >
              下载
            </el-button>
          </div>
        </div>
      </el-card>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import type {
  ReplayStatus,
  ReplaySummary,
  RunArtifact,
  TaskEvent,
} from '@contracts/types'
import {
  downloadArtifact,
  downloadFrameUrl,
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
  eventAnchorOffsetMs,
  eventForArtifact,
  initialReplayEvent,
  manifestPending,
  nearestPrecedingIndex,
  RecordingManifestLoader,
  resolveEventContext,
  type RecordingManifest,
} from './timeline'
import { RecordingFrameUrlStore } from './frameUrls'
import { SerialPoller } from './polling'
import EventDetail from './components/EventDetail.vue'
import EventTimeline from './components/EventTimeline.vue'
import FrameViewer from './components/FrameViewer.vue'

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
const emptyText = ref('没有可显示的 Run')
const activeRunId = ref('')
const summary = ref<ReplaySummary | null>(null)
const manifest = ref<RecordingManifest | null>(null)
const events = ref<TaskEvent[]>([])
const artifacts = ref<RunArtifact[]>([])
const frameUrls = ref<Record<string, string>>({})
const framesLoading = ref(false)
const selectedSeq = ref<number | null>(null)
const selectedFrameIndex = ref(-1)
const downloadingArtifactKey = ref('')
let manifestRetryCount = 0
const MAX_MANIFEST_RETRIES = 10
const manifestLoader = new RecordingManifestLoader()
const frameStore = new RecordingFrameUrlStore(getRecordingFramesPage)
const frameRefreshAttempts = new Map<string, number>()
const poller = new SerialPoller(1_000, pollReplay)
let pollErrorWarned = false

const waitingForManifest = computed(() => manifestPending(summary.value))
const effectiveStatus = computed<ReplayStatus>(() => {
  if (!summary.value) {
    return 'DISABLED'
  }
  return waitingForManifest.value ? 'RECORDING' : summary.value.replayStatus
})

const statusMeta = computed(() => replayStatusMeta(effectiveStatus.value))

const selectedEvent = computed(
  () => events.value.find(event => event.seq === selectedSeq.value) ?? null,
)

const selectedContext = computed(
  () => resolveEventContext(selectedEvent.value, events.value, artifacts.value),
)

const timelineStartedAt = computed(
  () => manifest.value?.startedAt ?? summary.value?.recording?.startedAt,
)
const timelineDurationMs = computed(
  () => manifest.value?.durationMs ?? summary.value?.recording?.durationMs,
)

const selectedArtifact = computed(() => {
  return selectedContext.value?.artifact ?? null
})

const sortedArtifacts = computed(() =>
  [...artifacts.value].sort((left, right) => left.seq - right.seq),
)

const artifactEmptyText = computed(() => {
  if (effectiveStatus.value === 'RECORDING') {
    return '录像仍在生成或收尾，证据截图出现后会显示在这里。'
  }
  if (effectiveStatus.value === 'READY') {
    return '该 Run 暂无永久证据截图；关键帧仍可在左侧回看。'
  }
  return '当前状态没有可展示的证据产物。'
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
  return eventAnchorOffsetMs(selectedEvent.value, events.value, timelineStartedAt.value)
})

const frameEmptyText = computed(() => {
  if (waitingForManifest.value) {
    return '录像收尾中，正在等待时间轴清单'
  }
  switch (effectiveStatus.value) {
    case 'READY':
      return '本次录像没有关键帧'
    case 'RECORDING':
      return '关键帧仍在生成'
    case 'NO_SESSION':
      return '该 Run 没有浏览器会话'
    case 'DISABLED':
      return '该 Run 未启用录像'
    case 'FAILED':
      return 'Recording 生成失败'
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
  manifestRetryCount = 0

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
        emptyText.value = '该任务还没有 Run'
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
    if (effectiveStatus.value === 'RECORDING' || waitingForManifest.value) {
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
  if (!current.recording.manifestUrl?.trim()) {
    // 录像还在收尾：不要报成 manifest 损坏，继续由轮询等待下一轮摘要。
    return
  }
  try {
    const loaded = await manifestLoader.load(current.recording)
    manifest.value = loaded.manifest
    manifestRetryCount = 0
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
  if (!runId || !summary.value
      || (summary.value.replayStatus !== 'RECORDING' && !manifestPending(summary.value))) {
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
      if (manifestPending(next)) {
        manifestRetryCount += 1
        if (manifestRetryCount > MAX_MANIFEST_RETRIES) {
          warnings.value.push('录像时间轴清单仍未就绪，请稍后点击「刷新」重试。')
          return false
        }
        return true
      }
      await loadReadyManifest(next)
      if (!manifest.value) {
        return false
      }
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
  const offsetMs = eventAnchorOffsetMs(event, events.value, timelineStartedAt.value)
  if (offsetMs == null) {
    selectedFrameIndex.value = 0
    await ensureFramesAround(selectedFrameIndex.value)
    return
  }
  const index = nearestPrecedingIndex(manifest.value.frames, offsetMs)
  selectedFrameIndex.value = index >= 0 ? index : 0
  await ensureFramesAround(selectedFrameIndex.value)
}

async function locateArtifact(artifact: RunArtifact): Promise<void> {
  const target = eventForArtifact(artifact, events.value)
  if (target) {
    await selectEvent(target)
  }
}

async function downloadArtifactFile(artifact: RunArtifact): Promise<void> {
  if (downloadingArtifactKey.value) {
    return
  }
  downloadingArtifactKey.value = artifact.artifactKey
  try {
    await downloadArtifact(artifact)
  } catch (reason) {
    ElMessage.error(readableError(reason))
  } finally {
    downloadingArtifactKey.value = ''
  }
}

async function downloadCurrentFrame(): Promise<void> {
  const frame = currentFrame.value
  if (!frame?.url) {
    return
  }
  try {
    await downloadFrameUrl(frame.url, `frame-${String(frame.offsetMs).padStart(9, '0')}.jpg`)
  } catch (reason) {
    ElMessage.error(readableError(reason))
  }
}

function formatArtifactTime(ts: number): string {
  if (!Number.isFinite(ts) || ts <= 0) {
    return '—'
  }
  return new Date(ts).toLocaleString()
}

function formatBytes(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes <= 0) {
    return '—'
  }
  if (bytes < 1024) {
    return `${bytes} B`
  }
  if (bytes < 1024 * 1024) {
    return `${(bytes / 1024).toFixed(1)} KB`
  }
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`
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
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.page-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
}

.page-header h2 {
  margin: 0;
  font-size: 22px;
}

.subline {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  margin-top: 6px;
  color: var(--el-text-color-secondary);
  font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
  font-size: 12px;
}

.header-actions {
  display: flex;
  align-items: center;
  gap: 10px;
}

.summary-strip {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
}

.metric {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 14px 16px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  background: var(--el-bg-color);
}

.metric span {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.metric strong {
  overflow: hidden;
  color: var(--el-text-color-primary);
  font-size: 16px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.artifact-card {
  overflow: hidden;
}

.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.artifact-empty {
  padding: 20px 12px;
  color: var(--el-text-color-secondary);
  font-size: 13px;
  text-align: center;
}

.artifact-list {
  display: flex;
  flex-direction: column;
}

.artifact-row {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 10px 8px;
  border-bottom: 1px solid var(--el-border-color-lighter);
  cursor: pointer;
  transition: background-color 0.15s ease;
}

.artifact-row:last-child {
  border-bottom: 0;
}

.artifact-row:hover,
.artifact-row:focus-visible {
  outline: none;
  background: var(--el-fill-color-light);
}

.artifact-row.selected {
  background: var(--el-color-primary-light-9);
  box-shadow: inset 3px 0 var(--el-color-primary);
}

.artifact-seq {
  flex: 0 0 42px;
  color: var(--el-text-color-secondary);
  font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
  font-size: 12px;
}

.artifact-main {
  min-width: 0;
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 4px;
}

.artifact-main strong {
  overflow: hidden;
  color: var(--el-text-color-primary);
  font-size: 13px;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.artifact-main span,
.artifact-size {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.artifact-size {
  flex: 0 0 auto;
  font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
}

@media (max-width: 900px) {
  .summary-strip {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .artifact-size {
    display: none;
  }
}
</style>
