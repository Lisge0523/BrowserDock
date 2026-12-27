<template>
  <div class="m3-page approval-page">
    <header class="run-header">
      <div class="run-title">
        <router-link :to="detailLink" aria-label="返回任务详情">
          <el-icon><ArrowLeft /></el-icon>
        </router-link>
        <h1 :title="task?.title">{{ task?.title || '人工确认' }}</h1>
        <RunStatusTag v-if="run" :status="run.status" />
      </div>
      <div class="console-actions">
        <el-button
          :icon="Refresh"
          text
          aria-label="刷新"
          title="刷新"
          :loading="refreshing"
          :disabled="loading"
          @click="manualRefresh"
        />
        <el-button v-if="awaiting" type="danger" plain :loading="pending.stop" :disabled="busy" @click="onStop">
          停止
        </el-button>
      </div>
    </header>
    <!-- 首次加载 -->
    <div v-if="loading && !task" class="skeleton-panel">
      <el-skeleton :rows="6" animated />
    </div>

    <!-- 404 / 不存在 -->
    <div v-else-if="notFound" class="empty-panel">
      <div class="empty-title">任务不存在</div>
      <div class="empty-desc">{{ loadError || '该任务可能已被删除，或者你当前所在项目无权访问它。' }}</div>
      <el-button type="primary" plain @click="goList">返回任务列表</el-button>
    </div>

    <!-- 首次加载失败 -->
    <el-alert
      v-else-if="loadError && !task"
      type="error"
      :closable="false"
      show-icon
      :title="`任务详情加载失败：${loadError}`"
      class="approval-alert"
    >
      <template #default>
        <div class="alert-actions">
          <el-button size="small" @click="manualRefresh">重试</el-button>
          <el-button size="small" text type="primary" @click="goList">返回任务列表</el-button>
        </div>
      </template>
    </el-alert>

    <template v-else-if="task">
      <!-- 后台静默刷新失败 -->
      <el-alert
        v-if="loadError"
        type="warning"
        :closable="false"
        show-icon
        :title="`状态刷新失败，正在自动重试：${loadError}`"
        class="approval-alert"
      />

      <!-- 操作错误（含 409 / 404 刷新提示） -->
      <el-alert
        v-if="actionError"
        type="error"
        show-icon
        :title="actionError"
        class="approval-alert"
        @close="actionError = ''"
      />

      <!-- 尚无 run -->
      <div v-if="!run" class="empty-panel state-panel">
        <div class="empty-title">该任务尚未开始运行</div>
        <div class="empty-desc">
          当前没有需要确认的操作。运行开始后若 Agent 请求人工确认，本页会自动显示确认请求。
        </div>
        <div class="state-actions">
          <el-button type="primary" plain @click="goDetail">返回任务详情</el-button>
          <el-button @click="manualRefresh">刷新</el-button>
        </div>
      </div>

      <!-- WAITING_CONFIG：准终态，不可自恢复；文案只能是「重选后重新发起 run」 -->
      <div v-else-if="runStatus === 'WAITING_CONFIG'" class="state-card state-card--warning">
        <div class="state-title">登录态 / Profile 配置不可用，本次运行无法继续</div>
        <p class="state-text">
          当前 run 不会自动恢复，也不会改用新的 Profile 继续执行。请到 Profile
          页处理登录态（重新登录验证或选择可用的 Profile），然后「重选后重新发起 run」——会创建一个新任务。
        </p>
        <div class="state-actions">
          <el-button type="primary" @click="goProfiles">去 Profile 页处理</el-button>
          <el-button @click="onRerun">重选后重新发起 run</el-button>
          <el-button text type="primary" @click="goDetail">返回任务详情</el-button>
        </div>
      </div>

      <!-- 终态 -->
      <div v-else-if="runStatus && isTerminalStatus(runStatus)" class="empty-panel state-panel">
        <div class="empty-title">{{ terminalTitle }}</div>
        <div class="empty-desc">{{ terminalDesc }}</div>
        <el-button type="primary" plain @click="goDetail">返回任务详情查看结果与证据</el-button>
      </div>

      <!-- 人工接管中 -->
      <div v-else-if="runStatus === 'WAITING_HUMAN'" class="empty-panel state-panel">
        <div class="empty-title">你已接管浏览器，当前没有等待确认的操作</div>
        <div class="empty-desc">
          Agent
          正在等待你归还控制权，本次确认不再等待批准或驳回。请到任务详情页查看实时画面手动处理，完成后点击「归还控制」。
        </div>
        <el-button type="primary" plain @click="goDetail">去任务详情</el-button>
      </div>

      <!-- 有等待处理的确认请求 -->
      <section v-else-if="awaiting" class="confirm-grid">
        <div class="panel confirm-main">
          <div class="shot-block">
            <div v-if="!confirmShot" class="block-label">确认时的页面截图</div>
            <EvidenceScreenshot
              v-if="confirmShot"
              :run-id="activeRunId"
              :seq="confirmShot.seq"
              :content-path="confirmShot.contentPath"
              :label="confirmShot.label"
              :file-name="confirmShot.fileName"
              :size-bytes="confirmShot.sizeBytes"
              :width="confirmShot.width"
              :height="confirmShot.height"
              :ts="confirmShot.ts"
            />
            <div v-else-if="shotKey && shotLoading" class="shot-empty">正在定位确认截图…</div>
            <div v-else class="shot-empty">
              {{
                shotKey
                  ? '截图信息暂时无法获取，请稍后刷新或到任务详情页查看全部证据截图。'
                  : '本次确认事件未附带证据截图。'
              }}
            </div>
          </div>
        </div>
        <aside class="panel confirm-side">
          <h2>等待你的确认</h2>
          <p class="question-text">{{ confirmQuestion }}</p>
          <ul v-if="confirmOptions.length">
            <li v-for="(option, index) in confirmOptions" :key="index">{{ option }}</li>
          </ul>
          <el-alert
            v-if="confirmBlockingDialog"
            type="warning"
            :closable="false"
            title="批准后将继续处理网页上的弹窗。"
          />
          <div class="advice">
            {{
              countdown.overdue
                ? '已超过建议处理时间，仍可操作'
                : '建议处理时间还剩 ' + formatMsCountdown(countdown.remainingMs)
            }}，超时不会自动批准。
          </div>
          <div class="decisions">
            <el-button
              type="primary"
              class="decision-btn"
              :loading="pending.confirm"
              :disabled="busy"
              @click="onApprove"
            >
              批准并继续
            </el-button>
            <el-button v-if="!rejectOpen" class="decision-btn" :disabled="busy" @click="rejectOpen = true">
              驳回并说明理由
            </el-button>
            <template v-else>
              <el-input
                v-model="rejectNote"
                aria-label="驳回理由"
                type="textarea"
                :rows="3"
                maxlength="500"
                show-word-limit
                placeholder="请输入驳回理由，将反馈给执行程序"
                :disabled="busy"
                @input="rejectError = ''"
              />
              <div v-if="rejectError" class="field-error" role="alert">{{ rejectError }}</div>
              <small>累计驳回超过上限时，本次运行会结束。</small>
              <div class="console-actions">
                <el-button :disabled="busy" @click="rejectOpen = false">取消</el-button>
                <el-button type="danger" plain :loading="pending.confirm" :disabled="busy" @click="onReject">
                  确认驳回
                </el-button>
              </div>
            </template>
            <el-button
              class="decision-btn"
              data-testid="approval-takeover-awaiting"
              :loading="pending.takeover"
              :disabled="busy"
              @click="onTakeover"
            >
              我来操作
            </el-button>
          </div>
          <details class="context">
            <summary>任务目标与确认记录</summary>
            <p>{{ task.goal }}</p>
            <p>第 {{ lastConfirm?.step ?? '—' }} 步 · {{ formatDateTime(lastConfirm?.ts) }}</p>
            <p>任务编号　{{ task.taskId }}</p>
            <p>运行编号　{{ run.runId }} · 版本 {{ run.controlVersion }}</p>
            <p v-if="shotKey">截图编号　{{ shotKey }}</p>
          </details>
        </aside>
      </section>

      <!-- WAITING_CONFIRM 但事件流尚未给出可处理的确认请求 -->
      <div v-else class="empty-panel state-panel">
        <template v-if="runStatus === 'WAITING_CONFIRM'">
          <template v-if="lastResolved">
            <div class="empty-title">本次确认已提交，正在同步最新状态…</div>
            <div class="empty-desc">
              你（或协作者）已选择「{{ resolvedDecisionText }}」
              <template v-if="resolvedNote">，理由：{{ resolvedNote }}</template>
              。正在等待运行状态更新，本页会自动刷新；也可以直接前往任务详情查看后续步骤。
            </div>
          </template>
          <template v-else-if="eventsErrorText">
            <div class="empty-title">确认请求暂时无法获取</div>
            <div class="empty-desc">{{ eventsErrorText }}。事件流会自动重试，你也可以稍后点击「刷新」。</div>
          </template>
          <template v-else-if="!eventsDeliveredOnce">
            <div class="empty-title">正在获取待确认操作…</div>
            <div class="empty-desc">正在读取本次 run 的事件，定位最后一条确认请求（confirm.request）。</div>
          </template>
          <template v-else>
            <div class="empty-title">事件流中暂未找到确认请求</div>
            <div class="empty-desc">
              运行状态为等待确认，但已拉取的事件里还没有 confirm.request。页面每 1
              秒增量拉取事件，出现后会自动显示；若长时间如此，请刷新或返回任务详情。
            </div>
          </template>
        </template>
        <template v-else>
          <div class="empty-title">当前没有等待你确认的操作</div>
          <div class="empty-desc">
            Run 状态：{{ statusMeta(runStatus).label }}。若 Agent
            后续请求人工确认，本页会自动显示；你也可以返回任务详情查看进展。
          </div>
        </template>
        <div class="state-actions">
          <!-- 回退态（事件流失败/未找到 confirm.request/lastResolved 滞后）也允许直接接管：只依赖 run 仍为 WAITING_CONFIRM -->
          <el-button
            v-if="runStatus === 'WAITING_CONFIRM'"
            type="primary"
            data-testid="approval-takeover-fallback"
            :loading="pending.takeover"
            :disabled="busy"
            @click="onTakeover"
          >
            我来操作
          </el-button>
          <el-button type="primary" plain @click="goDetail">返回任务详情</el-button>
          <el-button :loading="refreshing" @click="manualRefresh">刷新</el-button>
        </div>
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ArrowLeft, Refresh } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import type {
  ConfirmRequest,
  ConfirmResponse,
  RunArtifact,
  RunDetail,
  RunStatus,
  TaskDetail,
  TaskEvent,
} from '@contracts/types'
import { asApiError, isAbortError } from '@/api/m3/http'
import { getTask } from '@/api/m3/tasks'
import { listRunArtifacts } from '@/api/m3/artifacts'
import { useRunEvents } from '@/composables/m3/useRunEvents'
import { useRunActions } from '@/composables/m3/useRunActions'
import RunStatusTag from './components/RunStatusTag.vue'
import EvidenceScreenshot from './components/EvidenceScreenshot.vue'
import {
  formatDateTime,
  formatMsCountdown,
  isTerminalStatus,
  payloadRecord,
  payloadString,
  payloadStringList,
  statusMeta,
  truncateText,
} from './presentation'
import { actionErrorFeedback, apiErrorMessage, runFailMessage } from './errorMessages'
import { buildRerunQuery, buildTaskCreateLocation } from './createFlow'

const route = useRoute()
const router = useRouter()

const taskId = computed<string>(() => String(route.params.id ?? '').trim())
const detailLink = computed(() => ({ name: 'task-detail', params: { id: taskId.value } }))

// 运行控制动作（confirm / takeover 的在途标记）
const actions = useRunActions()
const { pending } = actions
const busy = computed<boolean>(() => pending.confirm || pending.takeover || pending.stop)
const rejectOpen = ref(false)

// ---------------------------------------------------------------------------
// 任务详情 + 轮询（2s 静默刷新；run 终态后停止）
// ---------------------------------------------------------------------------
const task = ref<TaskDetail | null>(null)
const loading = ref(true)
const refreshing = ref(false)
const loadError = ref('')
const notFound = ref(false)
const actionError = ref('')

let taskSeq = 0
let taskController: AbortController | null = null
let taskTimer: number | null = null
let unloading = false

const run = computed<RunDetail | null>(() => task.value?.currentRun ?? null)
const runId = computed<string | null>(() => run.value?.runId ?? null)
const runStatus = computed<RunStatus | null>(() => run.value?.status ?? null)
const activeRunId = computed<string>(() => run.value?.runId ?? '')

function clearTaskTimer(): void {
  if (taskTimer !== null) {
    window.clearTimeout(taskTimer)
    taskTimer = null
  }
}

async function fetchTask(silent: boolean): Promise<boolean> {
  if (!taskId.value) return false
  const mySeq = ++taskSeq
  taskController?.abort()
  const abort = new AbortController()
  taskController = abort
  if (silent) {
    refreshing.value = true
  } else if (!task.value) {
    loading.value = true
  }
  try {
    const res = await getTask(taskId.value, null, abort.signal)
    if (mySeq !== taskSeq) return false
    if (!res || !res.taskId) {
      notFound.value = true
      loadError.value = '服务端返回的任务数据为空'
      clearTaskTimer()
      return false
    }
    task.value = res
    notFound.value = false
    loadError.value = ''
    return true
  } catch (err) {
    if (isAbortError(err) || mySeq !== taskSeq) return false
    const apiErr = asApiError(err)
    if (apiErr?.status === 404) {
      notFound.value = true
      loadError.value = apiErrorMessage(err, '任务不存在或已被删除')
      clearTaskTimer()
      return false
    }
    loadError.value = apiErrorMessage(err, '任务详情加载失败，请稍后重试')
    return false
  } finally {
    if (mySeq === taskSeq) {
      loading.value = false
      refreshing.value = false
      scheduleTaskPoll()
    }
  }
}

function scheduleTaskPoll(): void {
  clearTaskTimer()
  if (unloading || notFound.value) return
  // run 已终态：停止任务详情轮询（事件轮询由 useRunEvents 按同一终态判定自行停止）
  if (task.value && isTerminalStatus(run.value?.status)) return
  taskTimer = window.setTimeout(() => {
    taskTimer = null
    if (unloading || notFound.value) return
    void fetchTask(true)
  }, 2000)
}

async function manualRefresh(): Promise<void> {
  if (loading.value || refreshing.value) return
  await fetchTask(true)
}

// ---------------------------------------------------------------------------
// 事件流：1s 增量轮询（useRunEvents 负责去重、hasMore 续拉、终态停轮询）
// ---------------------------------------------------------------------------
function handleNewEvents(batch: TaskEvent[]): void {
  let needRefresh = false
  for (const ev of batch) {
    if (!ev || !ev.type) continue
    if (
      ev.type === 'confirm.request' ||
      ev.type === 'confirm.resolved' ||
      ev.type === 'run.finished' ||
      ev.type === 'run.waiting_config' ||
      ev.type === 'human.takeover' ||
      ev.type === 'human.return'
    ) {
      needRefresh = true
      break
    }
  }
  if (needRefresh) void fetchTask(true)
}

const runEvents = useRunEvents(runId, {
  intervalMs: 1000,
  limit: 200,
  isTerminal: () => isTerminalStatus(run.value?.status),
  onNewEvents: handleNewEvents,
})
const { events, loading: eventsLoading, error: eventsError, deliveredOnce: eventsDeliveredOnce } = runEvents

const eventsErrorText = computed<string>(() =>
  eventsError.value ? apiErrorMessage(eventsError.value, '事件流拉取失败，正在自动重试') : '',
)

/** 本次 run 事件中最后一条 confirm.request（按 seq 取最大）。 */
const lastConfirm = computed<TaskEvent | null>(() => {
  let found: TaskEvent | null = null
  for (const ev of events.value) {
    if (ev && ev.type === 'confirm.request') {
      if (!found || ev.seq > found.seq) found = ev
    }
  }
  return found
})

/** 针对最后一条 confirm.request 的 confirm.resolved（seq 必须更大；没有则视为尚未处理）。 */
const lastResolved = computed<TaskEvent | null>(() => {
  const req = lastConfirm.value
  if (!req) return null
  let found: TaskEvent | null = null
  for (const ev of events.value) {
    if (ev && ev.type === 'confirm.resolved' && ev.seq > req.seq) {
      if (!found || ev.seq > found.seq) found = ev
    }
  }
  return found
})

const awaiting = computed<boolean>(
  () => runStatus.value === 'WAITING_CONFIRM' && lastConfirm.value !== null && lastResolved.value === null,
)

const confirmQuestion = computed<string>(() => {
  const ev = lastConfirm.value
  if (!ev) return ''
  return payloadString(ev, 'question').trim() || 'Agent 请求你确认是否执行当前操作。'
})

const confirmOptions = computed<string[]>(() => {
  const ev = lastConfirm.value
  if (!ev) return []
  return payloadStringList(ev, 'options')
})

const confirmBlockingDialog = computed<boolean>(() => {
  const ev = lastConfirm.value
  if (!ev) return false
  const rec = payloadRecord(ev)
  return Boolean(rec?.blockingDialog)
})

const shotKey = computed<string>(() => {
  const key = lastConfirm.value?.screenshotKey
  return typeof key === 'string' ? key : ''
})

const resolvedDecisionText = computed<string>(() => {
  const ev = lastResolved.value
  if (!ev) return ''
  const decision = payloadString(ev, 'decision')
  if (decision === 'approve') return '批准'
  if (decision === 'reject') return '驳回'
  return decision || '已处理'
})

const resolvedNote = computed<string>(() => (lastResolved.value ? payloadString(lastResolved.value, 'note') : ''))

// 切换确认请求时清空上一条请求的驳回输入，避免误把旧理由提交给新的确认
watch(
  () => lastConfirm.value?.seq ?? 0,
  () => {
    rejectOpen.value = false
    rejectNote.value = ''
    rejectError.value = ''
  },
)

// ---------------------------------------------------------------------------
// 确认时的证据截图：优先按 screenshotKey 在产物清单里定位（artifactKey 与 screenshotKey 同源同值）；
// 找不到时回退按确认事件的 seq 直接取内容。清单拉取失败不阻塞确认操作。
// ---------------------------------------------------------------------------
interface ConfirmShot {
  seq: number
  contentPath: string
  label: string
  fileName: string
  sizeBytes: number
  width: number
  height: number
  ts: number
}

const screenshotArtifact = ref<RunArtifact | null>(null)
const shotLoading = ref(false)
let shotSeq = 0
let shotController: AbortController | null = null

async function loadShotArtifact(): Promise<void> {
  const rid = runId.value
  const key = shotKey.value
  const my = ++shotSeq
  shotController?.abort()
  shotController = null
  screenshotArtifact.value = null
  if (!rid || !key) {
    shotLoading.value = false
    return
  }
  shotLoading.value = true
  const abort = new AbortController()
  shotController = abort
  try {
    let afterSeq = 0
    for (let page = 0; page < 20; page += 1) {
      const res = await listRunArtifacts(rid, { kind: 'SCREENSHOT', afterSeq, limit: 100 }, abort.signal)
      if (my !== shotSeq) return
      const items = Array.isArray(res?.items) ? res.items : []
      const hit = items.find((item) => item && item.artifactKey === key)
      if (hit) {
        if (my === shotSeq) screenshotArtifact.value = hit
        return
      }
      if (!res?.hasMore || items.length === 0) break
      const lastSeq = items[items.length - 1]?.seq ?? afterSeq
      const nextSeq = typeof res.nextAfterSeq === 'number' && res.nextAfterSeq > afterSeq ? res.nextAfterSeq : lastSeq
      if (nextSeq <= afterSeq) break
      afterSeq = nextSeq
    }
  } catch (err) {
    // 清单拉取失败/被取消：静默回退到按 seq 取内容；真正取图失败由 EvidenceScreenshot 展示并可重试
    if (isAbortError(err)) return
  } finally {
    if (my === shotSeq) shotLoading.value = false
  }
}

watch([runId, shotKey], () => {
  void loadShotArtifact()
})

const confirmShot = computed<ConfirmShot | null>(() => {
  const ev = lastConfirm.value
  const rid = runId.value
  const key = shotKey.value
  if (!ev || !rid || !key) return null
  // 产物清单尚在加载：先不渲染，避免用错误的 seq 抢先取图
  if (!screenshotArtifact.value && shotLoading.value) return null
  const art = screenshotArtifact.value
  if (art) {
    return {
      seq: art.seq,
      contentPath: art.contentPath || '',
      label: '确认时的页面截图',
      fileName: art.fileName || '',
      sizeBytes: art.sizeBytes || 0,
      width: art.width ?? 0,
      height: art.height ?? 0,
      ts: art.ts || ev.ts,
    }
  }
  return {
    seq: ev.seq,
    contentPath: `/runs/${encodeURIComponent(rid)}/artifacts/content?seq=${ev.seq}`,
    label: '确认时的页面截图',
    fileName: '',
    sizeBytes: 0,
    width: 0,
    height: 0,
    ts: ev.ts,
  }
})

// ---------------------------------------------------------------------------
// 300 秒建议确认倒计时：仅展示，不触发任何自动动作
// ---------------------------------------------------------------------------
const CONFIRM_WINDOW_MS = 300_000
const nowMs = ref<number>(Date.now())
let clockTimer: number | null = null

function stopClock(): void {
  if (clockTimer !== null) {
    window.clearInterval(clockTimer)
    clockTimer = null
  }
}

function startClock(): void {
  stopClock()
  nowMs.value = Date.now()
  clockTimer = window.setInterval(() => {
    nowMs.value = Date.now()
  }, 1000)
}

const countdown = computed<{ remainingMs: number; overdue: boolean; percent: number }>(() => {
  const ev = lastConfirm.value
  const base = ev && typeof ev.ts === 'number' && Number.isFinite(ev.ts) && ev.ts > 0 ? ev.ts : 0
  if (!base) return { remainingMs: CONFIRM_WINDOW_MS, overdue: false, percent: 100 }
  const remaining = base + CONFIRM_WINDOW_MS - nowMs.value
  if (remaining <= 0) return { remainingMs: 0, overdue: true, percent: 0 }
  return {
    remainingMs: remaining,
    overdue: false,
    percent: Math.max(0, Math.min(100, Math.round((remaining / CONFIRM_WINDOW_MS) * 100))),
  }
})

// ---------------------------------------------------------------------------
// 终态文案
// ---------------------------------------------------------------------------
const terminalTitle = computed<string>(() => {
  switch (runStatus.value) {
    case 'SUCCEEDED':
      return '本次运行已成功完成，没有需要确认的操作'
    case 'STOPPED':
      return '本次运行已停止，没有需要确认的操作'
    case 'FAILED':
      return '本次运行已失败，没有需要确认的操作'
    default:
      return '本次运行已结束，没有需要确认的操作'
  }
})

const terminalDesc = computed<string>(() => {
  const r = run.value
  const status = runStatus.value
  if (!r) return ''
  if (status === 'SUCCEEDED') return '任务已成功结束，可在任务详情页查看结果与证据截图。'
  if (status === 'STOPPED') return '运行已被停止，未处理的确认请求不再生效。'
  if (status === 'FAILED') {
    const reason = runFailMessage(r.errorCode) || '运行失败'
    const detail = (r.errorMessage ?? '').trim()
    const extra = detail && detail !== reason ? `：${detail}` : ''
    return `${reason}${extra}。可在任务详情页查看失败原因与证据截图。`
  }
  return '可在任务详情页查看结果与证据。'
})

// ---------------------------------------------------------------------------
// 决定动作：批准 / 驳回（理由必填）/ 我来操作（接管后跳详情）
// ---------------------------------------------------------------------------
const rejectNote = ref('')
const rejectError = ref('')

function handleActionError(err: unknown, fallback: string): void {
  const feedback = actionErrorFeedback(err, fallback, {
    notFoundFallback: '任务或运行不存在',
    refreshHint: '已为你刷新最新状态，请核对最新的确认请求后再操作。',
  })
  actionError.value = feedback.message
  if (feedback.refresh) void fetchTask(true)
}

interface ActionContext {
  run: RunDetail
  confirm: TaskEvent
}

/** 提交前校验页面上的确认仍然有效，并取最新的 controlVersion 防误点。 */
function currentActionContext(): ActionContext | null {
  const r = run.value
  const c = lastConfirm.value
  if (!r) {
    actionError.value = '尚未获取到运行信息，请稍后重试。'
    return null
  }
  if (r.status !== 'WAITING_CONFIRM' || !c || lastResolved.value) {
    actionError.value = '当前没有等待你处理的确认请求（可能已被处理或状态已变化），已为你刷新最新状态。'
    void fetchTask(true)
    return null
  }
  return { run: r, confirm: c }
}

async function submitDecision(
  decision: 'approve' | 'reject',
  rid: string,
  controlVersion: number,
  note?: string,
): Promise<void> {
  actionError.value = ''
  rejectError.value = ''
  let res: ConfirmResponse
  try {
    const body: ConfirmRequest = { decision, controlVersion }
    if (decision === 'reject') body.note = note ?? ''
    res = await actions.confirm(rid, body)
  } catch (err) {
    handleActionError(err, decision === 'approve' ? '批准失败' : '驳回失败')
    return
  }
  if (decision === 'approve') {
    ElMessage.success('已批准，Agent 将继续执行')
  } else if (res && res.status === 'FAILED') {
    const times = typeof res.rejectCount === 'number' ? `（累计驳回 ${res.rejectCount} 次）` : ''
    ElMessage.warning(`已驳回${times}；本次运行已结束，请在任务详情查看失败原因`)
  } else {
    const times = res && typeof res.rejectCount === 'number' ? `（累计驳回 ${res.rejectCount} 次）` : ''
    ElMessage.success(`已驳回${times}，Agent 会参考你的理由调整下一步操作`)
  }
  rejectNote.value = ''
  goDetail()
}

async function onStop(): Promise<void> {
  const current = run.value
  if (!current || busy.value || !awaiting.value) return
  try {
    await ElMessageBox.confirm('停止后本次运行无法恢复，已有记录会保留。', '停止任务？', {
      confirmButtonText: '确认停止', cancelButtonText: '取消', type: 'warning',
    })
  } catch { return }
  if (busy.value || !awaiting.value || current.runId !== run.value?.runId ||
    current.controlVersion !== run.value?.controlVersion) return
  try {
    await actions.stop(current.runId)
    await fetchTask(true)
  } catch (err) { handleActionError(err, '停止任务失败') }
}

async function onApprove(): Promise<void> {
  if (busy.value) return
  const first = currentActionContext()
  if (!first) return
  let questionPreview = ''
  const q = payloadString(first.confirm, 'question').trim()
  questionPreview = truncateText(q || '确认是否执行当前操作', 60)
  try {
    await ElMessageBox.confirm(
      `批准后 Agent 会继续执行：${questionPreview}。确定批准这一步操作吗？`,
      '确认批准',
      {
        confirmButtonText: '批准并继续',
        cancelButtonText: '再看看',
        type: 'warning',
      },
    )
  } catch {
    return
  }
  // 对话框期间状态可能已被其他操作改变：重新校验并取最新 controlVersion
  const ctx = currentActionContext()
  if (!ctx) return
  await submitDecision('approve', ctx.run.runId, ctx.run.controlVersion)
}

async function onReject(): Promise<void> {
  if (busy.value) return
  const note = rejectNote.value.trim()
  if (!note) {
    rejectError.value = '驳回时必须填写理由，Agent 会参考该理由调整下一步操作。'
    return
  }
  if (note.length > 500) {
    rejectError.value = '驳回理由不能超过 500 个字符。'
    return
  }
  const ctx = currentActionContext()
  if (!ctx) return
  await submitDecision('reject', ctx.run.runId, ctx.run.controlVersion, note)
}

async function onTakeover(): Promise<void> {
  if (busy.value) return
  // 确认页的「我来操作」不依赖 confirm.request 事件：后端允许 WAITING_CONFIRM 直接转人工接管，
  // 只要页面上的 run 仍处于等待确认状态即可发起；并发冲突（如已被批准/停止）由后端 409 兜底。
  const r = run.value
  if (!r) {
    actionError.value = '尚未获取到运行信息，请稍后重试。'
    return
  }
  if (r.status !== 'WAITING_CONFIRM') {
    actionError.value = '当前没有等待你处理的确认请求（可能已被处理或状态已变化），已为你刷新最新状态。'
    void fetchTask(true)
    return
  }
  actionError.value = ''
  try {
    await actions.takeover(r.runId)
    ElMessage.success('已接管浏览器，正在前往任务详情…')
  } catch (err) {
    handleActionError(err, '接管失败')
    return
  }
  goDetail()
}

// ---------------------------------------------------------------------------
// 导航
// ---------------------------------------------------------------------------
function goList(): void {
  void router.push({ name: 'tasks' })
}

function goDetail(): void {
  const id = taskId.value
  if (!id) {
    void router.push({ name: 'tasks' })
    return
  }
  void router.push({ name: 'task-detail', params: { id } })
}

function goProfiles(): void {
  void router.push({ name: 'profiles' })
}

function onRerun(): void {
  const t = task.value
  if (!t) return
  // 重新发起 = 新建 task + run：保留 goal/startUrl/title/caseId，并带上原任务使用的 Profile 供创建页预填
  // （Profile 已失效/版本变化时创建页会回退匿名并提示；匿名任务不带 Profile 参数）。
  void router.push(buildTaskCreateLocation(buildRerunQuery(t)))
}

// ---------------------------------------------------------------------------
// 生命周期与路由参数变化
// ---------------------------------------------------------------------------
function resetForNewTask(): void {
  clearTaskTimer()
  taskSeq += 1
  taskController?.abort()
  taskController = null
  shotSeq += 1
  shotController?.abort()
  shotController = null
  task.value = null
  loading.value = true
  refreshing.value = false
  loadError.value = ''
  notFound.value = false
  actionError.value = ''
  rejectNote.value = ''
  rejectError.value = ''
  screenshotArtifact.value = null
  shotLoading.value = false
}

watch(taskId, (nextId, prevId) => {
  if (nextId === prevId) return
  resetForNewTask()
  if (nextId) {
    void fetchTask(false)
  } else {
    loading.value = false
    notFound.value = true
    loadError.value = '缺少任务 ID'
  }
})

onMounted(() => {
  unloading = false
  startClock()
  if (!taskId.value) {
    loading.value = false
    notFound.value = true
    loadError.value = '缺少任务 ID'
    return
  }
  void fetchTask(false)
})

onBeforeUnmount(() => {
  unloading = true
  clearTaskTimer()
  stopClock()
  taskSeq += 1
  taskController?.abort()
  taskController = null
  shotSeq += 1
  shotController?.abort()
  shotController = null
})
</script>

<style scoped>
.confirm-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) clamp(335px, 28vw, 450px);
  min-height: calc(100dvh - var(--nav-height) - 76px);
}
.confirm-main {
  background: #f1f3f6;
  min-width: 0;
  padding: 24px;
}
.shot-block {
  max-width: max(620px, calc(177.78dvh - 515px));
  margin: auto;
}
.shot-block :deep(.shot-meta) {
  background: white;
}
.block-label {
  color: var(--muted);
  font-size: 13px;
  margin-bottom: 10px;
}
.shot-empty {
  padding: 40px 25px;
  border: 1px dashed #c7ced8;
  text-align: center;
  color: var(--muted);
}
.confirm-side {
  border-left: 1px solid var(--line);
  padding: 24px;
  overflow-wrap: anywhere;
}
h2 {
  font-size: 17px;
  color: var(--el-color-warning);
  margin: 0;
}
.question-text {
  font-size: 15px;
  line-height: 1.8;
  white-space: pre-wrap;
}
.advice,
.context {
  font-size: 13px;
  color: var(--muted);
}
.decisions {
  display: grid;
  gap: 10px;
  margin: 20px 0;
}
.decisions .decision-btn {
  margin: 0;
  height: 42px;
  width: 100%;
}
.field-error {
  color: var(--el-color-danger);
}
.context {
  border-top: 1px solid var(--line);
  padding-top: 16px;
}
.context summary {
  cursor: pointer;
}
.state-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 9px;
}
.state-title {
  font-size: 18px;
  font-weight: 600;
}
@media (max-width: 1000px) {
  .confirm-grid {
    display: flex;
    flex-direction: column;
    justify-content: flex-end;
    min-height: auto;
  }
  .confirm-side {
    order: -1;
    padding: 18px var(--gutter);
    border: 0;
  }
  .confirm-main {
    padding: 12px;
  }
  .decisions .decision-btn {
    height: 44px;
  }
}
</style>
