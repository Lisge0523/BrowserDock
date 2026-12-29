<template>
  <div class="workflow-detail" v-loading="loading">
    <header class="console-heading page-head">
      <div class="heading-main">
        <span class="eyebrow">工作流模板</span>
        <h1>{{ detail?.name || '工作流' }}</h1>
      </div>
      <div class="header-actions">
        <el-button link class="back-list" @click="router.push('/workflows')">返回列表</el-button>
        <el-button @click="router.push(`/workflows/${id}/edit`)">编辑模板</el-button>
      </div>
    </header>

    <el-card shadow="never" class="detail-card">
      <template v-if="detail">
        <p v-if="detail.description" class="workflow-brief">{{ detail.description }}</p>
        <dl class="template-data">
          <dt>任务目标模板</dt>
          <dd>{{ detail.goalTemplate }}</dd>
          <dt>起始网址模板</dt>
          <dd class="source-url">{{ detail.startUrlTemplate }}</dd>
          <dt>登录档案</dt>
          <dd>{{ detail.profileId ? detail.profileId + ' · v' + detail.profileVersion : '未绑定' }}</dd>
          <dt>默认上限</dt>
          <dd>{{ detail.maxSteps }} 步 · {{ detail.deadlineSeconds }} 秒 · {{ detail.budgetTokens }} tokens</dd>
        </dl>

        <div class="run-section">
          <div class="section-head">
            <h2>运行参数</h2>
            <p>填写参数并运行，预览会随输入实时更新。</p>
          </div>
          <div class="run-grid">
            <el-form label-position="top" class="run-form" @submit.prevent>
              <el-form-item v-for="p in params" :key="p.name" :label="p.name" :required="Boolean(p.required)">
                <el-input v-model="values[p.name]" :placeholder="p.default ? `默认：${p.default}` : '输入参数值'" />
              </el-form-item>
              <div v-if="params.length === 0" class="hint no-params">该模板没有参数，直接运行即可。</div>
              <div class="run-action">
                <el-button type="primary" class="run-button" :loading="running" @click="run">运行</el-button>
                <span v-if="lastRun" class="hint submit-hint">
                  已提交：taskId {{ lastRun.taskId }} / runId {{ lastRun.runId }}。
                  <el-button link type="primary" @click="router.push(`/tasks/${lastRun.taskId}`)">
                    查看任务执行过程
                  </el-button>
                </span>
              </div>
            </el-form>
            <WorkflowPreview
              :goal="detail.goalTemplate"
              :url="detail.startUrlTemplate"
              :params="params"
              :values="values"
            />
          </div>
        </div>
      </template>
      <div v-else-if="detailError && !loading" class="detail-fallback">
        <p>模板信息加载失败，请重试。</p>
        <el-button @click="loadDetail">重新加载</el-button>
      </div>
    </el-card>

    <el-card shadow="never" class="detail-card history">
      <template #header>
        <div class="card-header">
          <h2 class="history-title">运行历史</h2>
          <el-button link type="primary" class="refresh-button" @click="loadRuns">刷新</el-button>
        </div>
      </template>

      <el-table :show-header="!compact" v-loading="runsLoading" :data="runs" class="history-table">
        <template v-if="!compact">
          <el-table-column label="发起时间" width="180">
            <template #default="{ row }">{{ formatTime(row.createdAt) }}</template>
          </el-table-column>
          <el-table-column prop="renderedGoal" label="实际任务目标" min-width="260" show-overflow-tooltip />
          <el-table-column label="运行编号" width="260">
            <template #default="{ row }">
              <div class="run-id-cell">
                <span class="run-id-text" :title="row.runId">{{ row.runId }}</span>
                <el-button link class="copy-id" aria-label="复制运行编号" @click="copyRunId(row.runId)">复制</el-button>
              </div>
            </template>
          </el-table-column>
        </template>
        <el-table-column label="状态 / 执行过程" :width="compact ? undefined : 160">
          <template #default="{ row }">
            <div v-if="compact" class="row-summary">
              <strong>{{ row.renderedGoal }}</strong>
              <span class="row-sub">
                <span>{{ formatTime(row.createdAt) }}</span>
                <span class="run-id-text" :title="row.runId">{{ row.runId }}</span>
                <el-button link class="copy-id" aria-label="复制运行编号" @click="copyRunId(row.runId)">复制</el-button>
              </span>
            </div>
            <!-- M5 不复制 run 状态（真源在 M3），这里只给跳转入口 -->
            <el-button link type="primary" @click="router.push(`/tasks/${row.taskId}`)">查看任务</el-button>
          </template>
        </el-table-column>
        <template #empty>
          <div v-if="runsError" class="history-empty">
            <p>运行历史加载失败</p>
            <small>请检查网络后重新加载。</small>
            <el-button @click="loadRuns">重新加载</el-button>
          </div>
          <div v-else class="history-empty">
            <span class="empty-mark"><StudioIcon name="flow" /></span>
            <p>还没有运行记录</p>
            <small>填写上方参数并点击「运行」，提交后的任务会出现在这里。</small>
          </div>
        </template>
      </el-table>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import StudioIcon from '@/components/StudioIcon.vue'
import { useCompactTable } from '@/composables/useCompactTable'

import WorkflowPreview from './WorkflowPreview.vue'
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import type { RunWorkflowResponse, Workflow, WorkflowRun } from '@contracts/types'
import { getWorkflow, listWorkflowRuns, runWorkflow } from '@/api/workflows'
import { ApiError } from '@/api/client'
import { formatTime } from './format'

const route = useRoute()
const router = useRouter()
const id = computed(() => route.params.id as string)

const loading = ref(false)
const running = ref(false)
const runsLoading = ref(false)
const detail = ref<Workflow | null>(null)
const detailError = ref(false)
const runs = ref<WorkflowRun[]>([])
const runsError = ref(false)
const values = ref<Record<string, string>>({})
const lastRun = ref<RunWorkflowResponse | null>(null)

const params = computed(() => detail.value?.inputParams ?? [])

async function loadDetail() {
  loading.value = true
  detailError.value = false
  try {
    detail.value = await getWorkflow(id.value)
    values.value = {}
    for (const p of detail.value.inputParams ?? []) {
      values.value[p.name] = p.default ?? ''
    }
  } catch (err) {
    detailError.value = true
    ElMessage.error(err instanceof ApiError ? err.message : '加载模板失败')
  } finally {
    loading.value = false
  }
}

async function loadRuns() {
  runsLoading.value = true
  runsError.value = false
  try {
    const result = await listWorkflowRuns(id.value)
    runs.value = result.items
  } catch (err) {
    runsError.value = true
    ElMessage.error(err instanceof ApiError ? err.message : '加载运行历史失败')
  } finally {
    runsLoading.value = false
  }
}

function fallbackCopy(text: string) {
  const area = document.createElement('textarea')
  area.value = text
  area.setAttribute('readonly', 'true')
  area.style.position = 'fixed'
  area.style.top = '-1000px'
  area.style.opacity = '0'
  document.body.appendChild(area)
  area.select()
  const copied = document.execCommand('copy')
  document.body.removeChild(area)
  if (!copied) {
    throw new Error('copy failed')
  }
}

async function copyRunId(runId: string) {
  if (!runId) {
    return
  }
  try {
    if (navigator.clipboard?.writeText) {
      await navigator.clipboard.writeText(runId)
    } else {
      fallbackCopy(runId)
    }
    ElMessage.success('运行编号已复制')
  } catch {
    try {
      fallbackCopy(runId)
      ElMessage.success('运行编号已复制')
    } catch {
      ElMessage.error('复制失败，请手动选择复制')
    }
  }
}

async function run() {
  running.value = true
  try {
    lastRun.value = await runWorkflow(id.value, { params: values.value })
    ElMessage.success('运行已提交（202）')
    await loadRuns()
  } catch (err) {
    if (err instanceof ApiError && err.code === 'profile-version-invalid') {
      // 契约规定这个码的客户端动作是「重新选 Profile」，不是改参数重提
      ElMessage.error('模板绑定的 Profile 版本已失效，请编辑模板重新选择 Profile')
    } else {
      ElMessage.error(err instanceof ApiError ? err.message : '运行失败')
    }
  } finally {
    running.value = false
  }
}

onMounted(async () => {
  await loadDetail()
  await loadRuns()
})
const compact = useCompactTable(1270)
</script>

<style scoped>
.workflow-detail {
  max-width: 1120px;
  margin-inline: auto;
  overflow-wrap: anywhere;
}
.page-head {
  align-items: center;
  margin-bottom: 24px;
}
.heading-main {
  min-width: 0;
}
.eyebrow {
  display: block;
  margin-bottom: 4px;
  color: var(--muted);
  font-size: 12px;
  font-weight: 600;
  line-height: 1.4;
  letter-spacing: 0;
}
.detail-card {
  margin-bottom: 18px;
}
.history {
  margin-bottom: 0;
}
.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px 16px;
  width: 100%;
}
.history-title {
  margin: 0;
  color: var(--ink);
  font-size: 17px;
  font-weight: 600;
  line-height: 1.4;
  letter-spacing: 0;
}
.header-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  margin-left: auto;
}
.header-actions :deep(.el-button + .el-button) {
  margin-left: 0;
}
.header-actions :deep(.el-button.is-link) {
  min-height: 40px;
  padding: 0 10px;
  font-size: 13.5px;
  font-weight: 600;
}
.header-actions :deep(.el-button:not(.is-link, .is-text)) {
  min-height: 40px;
  padding-inline: 18px;
  font-size: 13.5px;
}
.card-header :deep(.refresh-button) {
  min-height: 36px;
  padding: 0 8px;
  font-size: 13px;
  font-weight: 600;
}
.workflow-brief {
  margin: 0 0 18px;
  color: var(--muted);
  font-size: 14px;
  line-height: 1.65;
}
.run-id-cell {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.run-id-text {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--muted);
  font-family: var(--mono);
  font-size: 12px;
  line-height: 1.6;
}
.workflow-detail .run-id-cell .copy-id.el-button,
.workflow-detail .row-sub .copy-id.el-button {
  flex: none;
  min-height: 32px;
  margin-left: -2px;
  padding: 0 6px;
  color: var(--muted);
  font-size: 12px;
  font-weight: 600;
  letter-spacing: 0;
}
.workflow-detail .run-id-cell .copy-id.el-button:hover,
.workflow-detail .row-sub .copy-id.el-button:hover {
  background: var(--action-soft);
}
.row-sub {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 2px 8px;
  min-width: 0;
  color: var(--muted);
}
.row-sub .run-id-text {
  display: inline-block;
  flex: 0 1 auto;
  max-width: 100%;
}
.template-data {
  display: grid;
  grid-template-columns: 104px minmax(0, 1fr);
  gap: 12px 20px;
  margin: 0;
  padding: 0 0 22px;
  border-bottom: 1px solid var(--line);
  line-height: 1.65;
}
.template-data dt {
  color: var(--muted);
  font-size: 12.5px;
  line-height: 1.8;
}
.template-data dd {
  margin: 0;
  color: var(--ink);
  font-size: 14px;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.template-data .source-url {
  color: var(--muted);
  font-family: var(--mono);
  font-size: 12.5px;
  line-height: 1.85;
}
.run-section {
  margin-top: 22px;
}
.section-head {
  margin-bottom: 16px;
}
.section-head h2 {
  margin: 0;
  color: var(--ink);
  font-size: 17px;
  font-weight: 600;
  line-height: 1.4;
  letter-spacing: 0;
}
.section-head p {
  margin: 4px 0 0;
  color: var(--muted);
  font-size: 12.5px;
  line-height: 1.55;
}
.run-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.05fr) minmax(0, 0.95fr);
  gap: 28px;
  align-items: start;
}
.run-grid > * {
  min-width: 0;
}
.run-form :deep(.el-form-item) {
  margin-bottom: 14px;
}
.run-form :deep(.el-form-item__label) {
  margin-bottom: 5px;
  line-height: 1.5;
}
.hint {
  color: var(--muted);
  font-size: 12.5px;
  line-height: 1.7;
}
.no-params {
  margin-bottom: 14px;
  padding: 11px 14px;
  border-radius: 12px;
  background: var(--soft);
}
.run-action {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 14px;
  margin-top: 6px;
}
.run-action .run-button {
  min-height: 44px;
  padding: 0 30px;
  font-size: 14px;
}
.submit-hint {
  flex: 1 1 220px;
  margin: 0;
}
.submit-hint :deep(.el-button.is-link) {
  min-height: 32px;
  padding: 0 4px;
  font-size: 12.5px;
  font-weight: 600;
}
.detail-fallback {
  padding: 8px 0 6px;
}
.detail-fallback p {
  margin: 0 0 12px;
  color: var(--muted);
  font-size: 14px;
}
.history-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
  padding: 22px 12px 26px;
  text-align: center;
  line-height: 1.55;
}
.empty-mark {
  display: grid;
  place-items: center;
  width: 42px;
  height: 42px;
  margin-bottom: 6px;
  border-radius: 50%;
  background: var(--soft);
  color: var(--muted);
}
.empty-mark :deep(svg) {
  width: 19px;
  height: 19px;
}
.history-empty p {
  margin: 0;
  color: var(--ink);
  font-size: 14px;
  font-weight: 600;
}
.history-empty small {
  max-width: 320px;
  color: var(--muted);
  font-size: 12.5px;
  line-height: 1.6;
}
.history-empty .el-button {
  margin-top: 10px;
  min-height: 36px;
}
.history :deep(.el-table__empty-block) {
  min-height: 180px;
  width: 100%;
}
.history :deep(.el-table__empty-text) {
  width: 100%;
  max-width: 100%;
  line-height: 1.5;
  color: var(--muted);
}
@media (max-width: 1040px) {
  .run-grid {
    grid-template-columns: minmax(0, 1fr);
    gap: 20px;
  }
}
@media (max-width: 700px) {
  .page-head {
    align-items: flex-start;
    margin-bottom: 18px;
  }
  .header-actions :deep(.el-button.is-link) {
    min-height: 44px;
  }
  .header-actions :deep(.el-button:not(.is-link, .is-text)) {
    min-height: 44px;
  }
  .run-action .run-button {
    min-height: 46px;
    padding-inline: 28px;
  }
  .submit-hint :deep(.el-button.is-link) {
    min-height: 44px;
    padding: 0 8px;
  }
  .card-header :deep(.refresh-button) {
    min-height: 44px;
    padding: 0 10px;
  }
  .history-empty .el-button {
    min-height: 44px;
  }
  .workflow-detail .row-sub .copy-id.el-button {
    min-height: 44px;
  }
}
@media (max-width: 600px) {
  .template-data {
    grid-template-columns: minmax(0, 1fr);
    gap: 0;
    padding-bottom: 18px;
  }
  .template-data dt {
    margin-top: 12px;
    line-height: 1.5;
  }
  .template-data dt:first-child {
    margin-top: 0;
  }
  .template-data dd {
    margin-top: 3px;
  }
  .history-title {
    font-size: 16.5px;
  }
  .card-header {
    gap: 8px 12px;
  }
}
</style>
