<template>
  <aside class="preview" aria-label="任务预览">
    <div class="preview-title">
      <h2>{{ task?.title || row.title }}</h2>
      <RunStatusTag :status="status" />
      <el-button text :icon="Fold" aria-label="收起任务预览" title="收起任务预览" @click="$emit('collapse')" />
    </div>
    <p v-if="task" class="goal">{{ task.goal }}</p>
    <el-skeleton v-if="loading && !task" :rows="3" animated />
    <el-alert v-if="error" type="warning" :title="error" :closable="false">
      <el-button link type="primary" @click="emit('refresh')">刷新预览</el-button>
    </el-alert>
    <template v-if="run">
      <section v-if="shot" class="recent">
        <EvidenceScreenshot
          :preview-url="task?.startUrl || ''"
          :key="run.runId + ':' + shot.seq"
          :run-id="run.runId"
          :seq="shot.seq"
          :content-path="shot.contentPath"
          :width="shot.width"
          :height="shot.height"
          :file-name="shot.fileName"
          :ts="shot.ts"
          label="最近截图"
        />
      </section>
      <div v-else-if="!loading && !error" class="no-shot">
        本次运行暂无截图
        <el-button link type="primary" @click="emit('refresh')">刷新预览</el-button>
      </div>
      <div class="progress">
        <strong>最近步骤</strong>
        <span>已执行 {{ run.stepsUsed ?? '—' }} 步 · 上限 {{ run.maxSteps ?? '—' }} 步</span>
      </div>
      <StepList :events="events" :limit="3" />
      <p v-if="message" class="note" :class="status">{{ message }}</p>
    </template>
    <div class="preview-actions">
      <span class="duration" v-if="row.durationMs != null">
        <el-icon><Clock /></el-icon>
        已用 {{ formatDuration(row.durationMs) }}
      </span>
      <el-button v-if="run?.status === 'RUNNING'" :icon="Pointer" :loading="pending.takeover" @click="takeControl">
        接管浏览器
      </el-button>
      <el-button v-if="status === 'WAITING_CONFIRM'" @click="open(false)">任务详情</el-button>
      <el-button type="primary" @click="open(status === 'WAITING_CONFIRM')">
        {{ nextAction }}
      </el-button>
    </div>
  </aside>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useRunActions } from '@/composables/m3/useRunActions'
import { Clock, Fold, Pointer } from '@element-plus/icons-vue'
import type { TaskDetail, TaskEvent, TaskSummary, RunArtifact } from '@contracts/types'
import { getTask } from '@/api/m3/tasks'
import { listRunArtifacts } from '@/api/m3/artifacts'
import { fetchAllRunEvents } from '@/api/m3/runs'
import { apiErrorMessage, actionErrorFeedback } from '../errorMessages'
import { formatDuration, payloadString } from '../presentation'
import EvidenceScreenshot from './EvidenceScreenshot.vue'
import RunStatusTag from './RunStatusTag.vue'
import StepList from './StepList.vue'

const props = defineProps<{ row: TaskSummary }>()
const emit = defineEmits<{ collapse: []; refresh: [] }>()
const router = useRouter()
const { pending, takeover } = useRunActions()
const task = ref<TaskDetail | null>(null)
const run = computed(() => task.value?.currentRun)
const status = computed(() => run.value?.status ?? props.row.status)
const shot = ref<RunArtifact>()
const events = ref<TaskEvent[]>([])
const loading = ref(false)
const error = ref('')
const message = computed(() => {
  if (status.value === 'WAITING_CONFIRM') {
    const ev = [...events.value]
      .reverse()
      .find((e) => e.type === 'confirm.request' || e.type === 'confirm.resolved')
    return ev?.type === 'confirm.request' ? payloadString(ev, 'question') : ''
  }
  return run.value?.errorMessage || props.row.resultSummary
})
const nextAction = computed(() => {
  switch (status.value) {
    case 'WAITING_CONFIRM':
      return '去确认'
    case 'WAITING_HUMAN':
      return '继续操作'
    case 'RUNNING':
      return '查看运行'
    case 'SUCCEEDED':
      return '查看结果'
    case 'WAITING_CONFIG':
      return '处理配置'
    case 'FAILED':
      return '查看原因'
    default:
      return '任务详情'
  }
})
function open(approval: boolean) {
  void router.push({ name: approval ? 'approval' : 'task-detail', params: { id: props.row.taskId } })
}

async function takeControl() {
  const current = run.value
  if (!current || current.status !== 'RUNNING' || pending.takeover) return
  const location = router.currentRoute.value
  try {
    await takeover(current.runId)
    if (router.currentRoute.value === location) {
      await router.push({ name: 'task-detail', params: { id: current.taskId } })
    }
  } catch (err) {
    const feedback = actionErrorFeedback(err, '接管失败', {
      notFoundFallback: '任务不存在或已被删除',
      refreshHint: '正在刷新列表，请确认任务状态后重试。',
    })
    ElMessage.warning(feedback.message)
    if (feedback.refresh) emit('refresh')
  }
}

async function latestShot(id: string, signal: AbortSignal) {
  let afterSeq = 0
  let latest: RunArtifact | undefined
  for (let index = 0; index < 30 && !signal.aborted; index++) {
    const page = await listRunArtifacts(id, { kind: 'SCREENSHOT', afterSeq, limit: 100 }, signal)
    for (const item of page.items) {
      if (item.kind === 'SCREENSHOT' && (!latest || item.seq > latest.seq)) latest = item
    }
    const next = page.nextAfterSeq ?? latest?.seq
    if (!page.hasMore || !next || next <= afterSeq || !page.items.length) break
    afterSeq = next
  }
  if (!signal.aborted) shot.value = latest
}

// 仅在选中或手动刷新时获取预览。切换行时销毁旧的截图及其 Blob URL。
watch(
  () => props.row,
  async (row, _, onCleanup) => {
    const controller = new AbortController()
    const { signal } = controller
    onCleanup(() => controller.abort())
    task.value = null
    events.value = []
    shot.value = undefined
    error.value = ''
    loading.value = true
    try {
      const result = await getTask(row.taskId, undefined, signal)
      if (signal.aborted) return
      task.value = result
      const id = result.currentRun?.runId
      if (!id) return
      const [history, picture] = await Promise.allSettled([fetchAllRunEvents(id, signal), latestShot(id, signal)])
      if (signal.aborted) return
      if (history.status === 'fulfilled') events.value = history.value
      if (history.status === 'rejected' || picture.status === 'rejected')
        error.value = '部分预览不可用，可打开详情重试'
    } catch (e) {
      if (!signal.aborted) error.value = apiErrorMessage(e, '预览加载失败')
    } finally {
      if (!signal.aborted) loading.value = false
    }
  },
  { immediate: true },
)
</script>

<style scoped>
.preview {
  background: var(--paper);
  min-width: 0;
  display: flex;
  flex-direction: column;
  padding: clamp(22px, 3.6vh, 40px) clamp(22px, 3vw, 54px) 0;
  overflow: auto;
  scrollbar-width: thin;
}
.preview > * {
  flex-shrink: 0;
}
.preview-title,
.progress,
.duration,
.preview-actions {
  display: flex;
  align-items: center;
  gap: 9px;
}
.preview-title h2 {
  margin: 0 auto 0 0;
  font-size: clamp(21px, 1.8vw, 29px);
  line-height: 1.4;
  overflow-wrap: anywhere;
  letter-spacing: -0.55px;
}
.preview-title .el-button {
  padding: 6px;
  color: var(--muted);
  font-size: 17px;
}
.goal {
  margin: 8px 0 20px;
  color: var(--muted);
  line-height: 1.7;
  white-space: pre-line;
  overflow-wrap: anywhere;
}
.no-shot {
  background: var(--alt);
  min-height: 130px;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 12px;
  border-radius: 16px;
  color: var(--muted);
}
.progress {
  justify-content: space-between;
  margin-top: clamp(16px, 3vh, 31px);
  font-size: 15px;
}
.progress span,
.duration {
  font-size: 13px;
  color: var(--muted);
  font-weight: 400;
}
.note {
  margin: 5px 0 14px;
  padding: 13px 16px;
  white-space: pre-line;
  overflow-wrap: anywhere;
  background: var(--soft);
  border-radius: 14px;
}
.note.WAITING_CONFIRM {
  background: var(--el-color-warning-light-9);
  color: var(--el-color-warning);
}
.note.FAILED {
  color: var(--el-color-danger);
}
.preview-actions {
  position: sticky;
  bottom: 0;
  background: var(--paper);
  margin-top: auto;
  justify-content: flex-end;
  padding: 16px 0 21px;
  border-top: 1px solid var(--line);
  flex-wrap: wrap;
}
.duration {
  margin-right: auto;
  gap: 6px;
}
.preview-actions .el-button {
  margin-left: 0;
  padding: 0 20px;
  min-height: 42px;
}
@media (max-height: 790px) {
  .preview {
    padding-top: 18px;
  }
  .progress {
    margin-top: 16px;
  }
  .goal {
    margin: 6px 0 14px;
  }
  .preview-actions {
    padding: 10px 0 13px;
  }
  .preview-actions .el-button {
    min-height: 38px;
  }
}
@media (max-width: 1080px) {
  .preview {
    padding-inline: 20px;
  }
  .preview-actions .el-button {
    padding-inline: 12px;
  }
}
</style>
