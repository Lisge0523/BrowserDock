<template>
  <div class="desk" :class="{ divided: !compact && !collapsed && selected }">
    <section class="task-list-page">
      <header class="console-heading">
        <h1>任务列表</h1>
        <div class="console-actions">
          <el-button v-if="!isFirstVisit" :icon="Notebook" @click="showCases = true">案例库</el-button>
          <el-button type="primary" :icon="Plus" @click="goCreate">新建任务</el-button>
        </div>
      </header>
      <div v-if="isFirstVisit" class="first">
        <h2>新建你的第一个任务</h2>
        <CaseLibrary />
      </div>
      <template v-else>
        <div class="tools">
          <div class="tabs">
            <button
              v-for="f in filters"
              :key="f.label"
              :aria-pressed="statusFilter.join() === f.values.join()"
              @click="setFilter(f.values)"
            >
              {{ f.label }}
              <span v-if="f.values[0] === 'WAITING_CONFIRM' && pendingCount" class="count">
                {{ pendingCount }}
              </span>
            </button>
          </div>
          <div class="search console-actions">
            <el-input
              v-model="keywordInput"
              clearable
              aria-label="搜索标题或目标"
              placeholder="搜索标题或目标"
              @keyup.enter="applyFilters"
              @clear="onKeywordClear"
            >
              <template #suffix>
                <button aria-label="搜索" @click="applyFilters">
                  <el-icon><Search /></el-icon>
                </button>
              </template>
            </el-input>
            <el-popover trigger="click" width="225" placement="bottom-end">
              <template #reference>
                <el-button :icon="Filter" title="筛选状态" aria-label="筛选状态">
                  <span v-if="statusFilter.length">{{ statusFilter.length }}</span>
                </el-button>
              </template>
              <el-checkbox-group v-model="statusFilter" class="status-checks" @change="applyFilters">
                <el-checkbox v-for="opt in RUN_STATUS_OPTIONS" :key="opt.value" :value="opt.value">
                  {{ opt.label }}
                </el-checkbox>
              </el-checkbox-group>
              <el-button text type="primary" @click="resetFilters">重置筛选</el-button>
            </el-popover>
            <el-button :icon="Refresh" :loading="loading" aria-label="刷新列表" title="刷新列表" @click="reload" />
            <el-button
              v-if="collapsed && !compact"
              :icon="Expand"
              title="显示任务预览"
              aria-label="显示任务预览"
              @click="collapsed = false"
            />
          </div>
        </div>
        <el-alert v-if="loadError" type="error" :title="loadError" :closable="false">
          <el-button text @click="reload">重试</el-button>
        </el-alert>
        <div v-else v-loading="loading" class="records">
          <div class="line labels" aria-hidden="true">
            <span>任务名称</span>
            <span>状态</span>
            <span class="source">来源</span>
            <span class="steps">步数</span>
            <span class="elapsed">耗时</span>
            <span class="summary">结果摘要</span>
            <span>创建时间</span>
            <span />
          </div>
          <div
            v-for="row in tasks"
            :key="row.taskId"
            class="line record"
            :class="{ active: selected?.taskId === row.taskId }"
            @click="onRowClick(row)"
          >
            <button class="row-title" :title="row.title" @click.stop="onRowClick(row)">{{ row.title }}</button>
            <RunStatusTag :status="row.status" />
            <span class="source">{{ taskSourceLabel(row.source) }}</span>
            <span class="steps">{{ formatSteps(row.stepsUsed, row.maxSteps) }}</span>
            <span class="elapsed">{{ formatDuration(row.durationMs) }}</span>
            <span class="summary" :title="row.resultSummary || ''">
              {{ truncateText(row.resultSummary || '—', 120) }}
            </span>
            <time :title="formatDateTime(row.createdAt)">{{ formatDateTime(row.createdAt).slice(5, 16) }}</time>
            <button
              class="open-detail"
              :aria-label="'打开详情 ' + row.title"
              title="打开详情"
              @click.stop="goDetail(row)"
            >
              <el-icon><ArrowRight /></el-icon>
            </button>
          </div>
          <div v-if="!loading && !tasks.length" class="empty">
            没有符合条件的任务
            <el-button text type="primary" @click="resetFilters">重置筛选</el-button>
          </div>
        </div>
        <div v-if="total" class="pager">
          <span>共 {{ total }} 条</span>
          <el-pagination
            :current-page="page + 1"
            :page-size="size"
            :total="total"
            :pager-count="5"
            :disabled="loading"
            :page-sizes="[10, 20, 50]"
            layout="sizes, prev, pager, next"
            @current-change="onPageChange"
            @size-change="onSizeChange"
          />
        </div>
      </template>
    </section>
    <TaskPreview
      v-if="selected && !collapsed && !compact"
      :row="selected"
      @collapse="collapsed = true"
      @refresh="reload"
    />
    <el-dialog v-model="showCases" width="520px" title="案例库" destroy-on-close>
      <CaseLibrary />
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import type { RunStatus, TaskSummary } from '@contracts/types'
import { isAbortError } from '@/api/m3/http'
import { listTasks } from '@/api/m3/tasks'
import { ArrowRight, Expand, Filter, Notebook, Plus, Refresh, Search } from '@element-plus/icons-vue'
import CaseLibrary from './components/CaseLibrary.vue'
import TaskPreview from './components/TaskPreview.vue'
import RunStatusTag from './components/RunStatusTag.vue'
import {
  RUN_STATUS_OPTIONS,
  formatDateTime,
  formatDuration,
  formatSteps,
  taskSourceLabel,
  truncateText,
} from './presentation'
import { apiErrorMessage } from './errorMessages'

const router = useRouter()

const keywordInput = ref('')
const appliedKeyword = ref('')
const statusFilter = ref<RunStatus[]>([])
const page = ref(0)
const size = ref(10)
const total = ref(0)
const pendingCount = ref(0)
const tasks = ref<TaskSummary[]>([])
const loading = ref(false)
const loadError = ref('')
let controller: AbortController | null = null
let loadSeq = 0

const showCases = ref(false)
const collapsed = ref(false)
const narrow = window.matchMedia('(max-width: 1000px)')
const compact = ref(narrow.matches)
const selectedId = ref('')
const selected = computed(() => tasks.value.find((t) => t.taskId === selectedId.value) ?? tasks.value[0])
const filters: { label: string; values: RunStatus[] }[] = [
  { label: '全部', values: [] },
  { label: '运行中', values: ['RUNNING'] },
  { label: '待确认', values: ['WAITING_CONFIRM'] },
  { label: '异常', values: ['FAILED', 'WAITING_CONFIG'] },
]
const isFirstVisit = computed(
  () =>
    !loading.value &&
    !loadError.value &&
    !total.value &&
    !appliedKeyword.value &&
    !statusFilter.value.length &&
    page.value === 0,
)
function setFilter(values: RunStatus[]) {
  statusFilter.value = [...values]
  applyFilters()
}
function resize() {
  compact.value = narrow.matches
}

async function fetchTasks(): Promise<void> {
  appliedKeyword.value = keywordInput.value.trim()
  const mySeq = ++loadSeq
  controller?.abort()
  const abort = new AbortController()
  controller = abort
  loading.value = true
  loadError.value = ''
  // 角标始终取整个项目的待确认总数，不能从当前分页推算。
  void listTasks({ statuses: ['WAITING_CONFIRM'], size: 1 }, abort.signal)
    .then((data) => {
      if (mySeq === loadSeq) pendingCount.value = data.total
    })
    .catch(() => {
      if (mySeq === loadSeq) pendingCount.value = 0
    })
  try {
    const res = await listTasks(
      {
        page: page.value,
        size: size.value,
        statuses: statusFilter.value.slice(),
        keyword: appliedKeyword.value,
      },
      abort.signal,
    )
    if (mySeq !== loadSeq) return
    const items = Array.isArray(res?.items) ? res.items : []
    tasks.value = items
    const resTotal = typeof res?.total === 'number' && Number.isFinite(res.total) ? res.total : items.length
    total.value = Math.max(0, resTotal)
  } catch (err) {
    if (isAbortError(err) || mySeq !== loadSeq) return
    loadError.value = apiErrorMessage(err, '任务列表加载失败，请稍后重试')
    tasks.value = []
    total.value = 0
  } finally {
    if (mySeq === loadSeq) loading.value = false
  }
}

function reload(): Promise<void> {
  return fetchTasks()
}

function applyFilters(): void {
  page.value = 0
  void fetchTasks()
}

function onKeywordClear(): void {
  keywordInput.value = ''
  applyFilters()
}

function resetFilters(): void {
  keywordInput.value = ''
  statusFilter.value = []
  page.value = 0
  size.value = 10
  void fetchTasks()
}

function onPageChange(nextOneBased: number): void {
  const next = Math.max(0, nextOneBased - 1)
  if (next === page.value) return
  page.value = next
  void fetchTasks()
}

function onSizeChange(nextSize: number): void {
  size.value = nextSize
  page.value = 0
  void fetchTasks()
}

function onRowClick(row: TaskSummary): void {
  if (!row || !row.taskId) return
  if (!compact.value && !collapsed.value) selectedId.value = row.taskId
  else if (row.status === 'WAITING_CONFIRM') goApproval(row)
  else goDetail(row)
}

function goDetail(row: TaskSummary): void {
  void router.push({ name: 'task-detail', params: { id: row.taskId } })
}

function goApproval(row: TaskSummary): void {
  void router.push({ name: 'approval', params: { id: row.taskId } })
}

function goCreate(): void {
  void router.push({ name: 'task-create' })
}

onBeforeUnmount(() => {
  narrow.removeEventListener('change', resize)
  loadSeq++
  controller?.abort()
})
onMounted(() => {
  narrow.addEventListener('change', resize)
  void fetchTasks()
})
</script>

<style scoped>
.divided {
  display: grid;
  grid-template-columns: minmax(0, 1fr) clamp(340px, 30vw, 490px);
  min-height: calc(100dvh - var(--nav-height));
}
.task-list-page {
  padding: 0 var(--gutter) 20px;
  min-width: 0;
}
.console-heading {
  min-height: 94px;
  margin: 0;
}
.first {
  max-width: 640px;
  margin: 3vh auto;
}
.first h2 {
  font-size: 21px;
}
.tools,
.tabs,
.pager {
  display: flex;
  align-items: center;
  gap: 18px;
  justify-content: space-between;
}
.tools {
  border-bottom: 1px solid var(--line);
}
button:not(.el-button) {
  cursor: pointer;
  border: 0;
  background: transparent;
  color: inherit;
  font-size: 14px;
  text-align: left;
  padding: 0;
}
.count {
  background: #fcf0da;
  color: #884604;
  font-size: 12px;
  padding: 1px 5px;
  border-radius: 3px;
}
.tabs button {
  color: var(--muted);
  height: 50px;
  white-space: nowrap;
}
.tabs button[aria-pressed='true'] {
  color: var(--el-color-primary);
  font-weight: 600;
  box-shadow: inset 0 -2px currentColor;
}
.search {
  gap: 7px;
  flex-wrap: nowrap;
  padding-bottom: 9px;
  min-width: 0;
}
.search .el-input {
  width: clamp(150px, 15vw, 230px);
}
.search .el-button {
  padding: 0 9px;
}
.search :deep(.el-input__suffix-inner) {
  pointer-events: auto;
}
.status-checks {
  display: grid;
}
.line {
  display: grid;
  padding: 0 8px 0 14px;
  gap: 8px;
  align-items: center;
  grid-template-columns: minmax(0, 1fr) 14% 11% 10% 12% 20% 96px 24px;
  border-bottom: 1px solid #e9ecf1;
  font-size: 13px;
  color: #485363;
}
.divided .line {
  grid-template-columns: minmax(0, 1fr) 15% 12% 11% 12% 96px 24px;
}
.labels {
  background: #f7f8fa;
  min-height: 39px;
  font-size: 12px;
}
.record {
  min-height: clamp(46px, 6.1vh, 60px);
  cursor: pointer;
}
.record:hover {
  background: var(--soft);
}
.divided .active {
  background: var(--picked);
  box-shadow: inset 3px 0 var(--el-color-primary);
}
.line .row-title,
.summary {
  white-space: nowrap;
  text-overflow: ellipsis;
  overflow: hidden;
}
.line button.row-title {
  color: var(--ink);
  min-height: 32px;
}
.divided .active .row-title {
  color: #163f9b;
  font-weight: 600;
}
.open-detail {
  height: 34px;
}
.record .steps,
.record time {
  font-family: var(--mono);
}
.divided .summary {
  display: none;
}
.pager {
  padding: 14px 0 0;
  font-size: 13px;
  color: var(--muted);
  flex-wrap: wrap;
}
.empty {
  padding: 60px 0;
  text-align: center;
}
@media (max-height: 815px) {
  .console-heading {
    min-height: 76px;
  }
  .labels {
    min-height: 35px;
  }
  .record {
    min-height: 43px;
  }
  .pager {
    padding-top: 9px;
  }
}
@media (max-width: 1180px) {
  .divided .line,
  .line {
    grid-template-columns: minmax(0, 1fr) 18% 14% 14% 96px 24px;
  }
  .summary,
  .source {
    display: none;
  }
}
@media (max-width: 720px) {
  .console-heading {
    min-height: 80px;
  }
  .console-heading .el-button {
    padding-inline: 10px;
  }
  .tools {
    flex-direction: column-reverse;
    align-items: stretch;
    gap: 0;
  }
  .search .el-input {
    flex: 1;
    width: auto;
  }
  .tabs {
    justify-content: flex-start;
    gap: 22px;
  }
  .labels,
  .elapsed,
  .steps {
    display: none;
  }
  .record {
    grid-template-columns: minmax(0, 1fr) auto 20px;
    gap: 2px 10px;
    padding: 8px 0;
  }
  .record .source {
    display: block;
    font-size: 12px;
  }
  .record .status-tag,
  time {
    justify-self: end;
  }
  .open-detail {
    grid-column: 3;
    grid-row: 1/3;
  }
  .pager {
    gap: 4px;
  }
}
</style>
