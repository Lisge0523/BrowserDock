<template>
  <aside class="preview" aria-label="任务预览">
    <div class="preview-head">
      <strong>任务预览</strong>
      <el-button text :icon="Fold" aria-label="收起任务预览" title="收起任务预览" @click="$emit('collapse')" />
    </div>
    <div class="preview-title">
      <h2>{{ task?.title || row.title }}</h2>
      <RunStatusTag :status="status" />
    </div>
    <p v-if="task" class="goal">{{ task.goal }}</p>
    <el-skeleton v-if="loading && !task" :rows="3" animated />
    <el-alert v-if="error" type="warning" :title="error" :closable="false" />
    <template v-if="run">
      <section v-if="shot" class="recent">
        <div class="url" :title="task?.startUrl">{{ task?.startUrl }}</div>
        <EvidenceScreenshot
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
      <div class="progress">
        <strong>执行进度</strong>
        <span>{{ formatSteps(run.stepsUsed, run.maxSteps) }} 步</span>
      </div>
      <StepList :events="events" :limit="3" />
      <p v-if="message" class="goal">{{ message }}</p>
    </template>
    <div class="preview-actions">
      <el-button v-if="run?.status === 'RUNNING'" :icon="Pointer" :loading="pending.takeover" @click="takeControl">
        接管浏览器
      </el-button>
      <el-button v-if="status === 'WAITING_CONFIRM'" @click="open(false)">任务详情</el-button>
      <el-button type="primary" :icon="ArrowRight" @click="open(status === 'WAITING_CONFIRM')">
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
import { ArrowRight, Fold, Pointer } from '@element-plus/icons-vue'
import type { TaskDetail, TaskEvent, TaskSummary, RunArtifact } from '@contracts/types'
import { getTask } from '@/api/m3/tasks'
import { listRunArtifacts } from '@/api/m3/artifacts'
import { fetchAllRunEvents } from '@/api/m3/runs'
import { apiErrorMessage, actionErrorFeedback } from '../errorMessages'
import { formatSteps, payloadString } from '../presentation'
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
  min-width: 0;
  background: #fafbfc;
  border-left: 1px solid var(--line);
  padding: 0 clamp(18px, 2vw, 32px) 24px;
}
.preview-head,
.preview-title,
.progress {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
}
.preview-head {
  height: 64px;
  border-bottom: 1px solid var(--line);
}
.preview-title {
  margin-top: 20px;
}
h2 {
  font-size: 18px;
  overflow-wrap: anywhere;
  margin: 0;
}
.goal {
  color: #505969;
  font-size: 13px;
  line-height: 1.8;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  max-height: 6em;
  overflow: auto;
  margin: 8px 0 16px;
}
.recent {
  margin: 14px 0;
}
.url {
  background: #f3f5f8;
  border: 1px solid var(--line);
  border-bottom: 0;
  border-radius: 5px 5px 0 0;
  padding: 7px 11px;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  font-size: 12px;
}
.recent :deep(.evidence-shot) {
  border-radius: 0 0 5px 5px;
}
.recent :deep(.shot-meta) {
  display: flex;
  flex-flow: row wrap;
  justify-content: space-between;
  align-items: center;
  padding: 5px 9px;
}
.recent :deep(.shot-sub) {
  display: none;
}
.progress {
  border-top: 1px solid var(--line);
  margin-top: 14px;
  padding-top: 14px;
}
.progress span {
  color: var(--muted);
  font-size: 13px;
}
.preview-actions {
  display: flex;
  padding: 12px 0;
  position: sticky;
  bottom: 0;
  background: #fafbfc;
}
.preview-actions button {
  flex: 1;
  padding-inline: 9px;
  min-height: 37px;
}
@media (max-height: 815px) {
  .preview-head {
    height: 51px;
  }
  .preview-title {
    margin-top: 14px;
  }
  .preview :deep(.step-list) {
    margin: 4px 0;
  }
}
</style>
