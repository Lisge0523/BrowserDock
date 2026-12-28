<template>
  <div class="desk" :class="{ divided: !compact && !collapsed && selected }">
    <section class="task-list-page">
      <div class="queue-head">
        <header class="console-heading">
          <div class="console-actions">
            <SidebarToggle />
            <h1>任务</h1>
          </div>
          <div class="console-actions">
            <el-button v-if="!isFirstVisit" link type="primary" :icon="Notebook" @click="showCases = true">
              案例库
            </el-button>
            <el-button
              type="primary"
              circle
              :icon="Plus"
              title="新建任务"
              aria-label="新建任务"
              @click="goCreate"
            />
          </div>
        </header>
        <div v-if="!isFirstVisit" class="tools">
          <div class="search">
            <el-input
              v-model="keywordInput"
              clearable
              aria-label="搜索标题或目标"
              placeholder="搜索标题或目标"
              @keyup.enter="applyFilters"
              @clear="onKeywordClear"
              @focus="filterPopover?.hide()"
            >
              <template #prefix>
                <button aria-label="搜索" @click="applyFilters">
                  <el-icon><Search /></el-icon>
                </button>
              </template>

              <template #suffix>
                <el-popover ref="filterPopover" trigger="click" width="225" placement="bottom-end">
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
              </template>
            </el-input>
          </div>
          <div class="tabs segmented">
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
        </div>
      </div>
      <div v-if="isFirstVisit" class="first">
        <h2>新建你的第一个任务</h2>
        <CaseLibrary />
      </div>
      <template v-else>
        <el-alert v-if="loadError" type="error" :title="loadError" :closable="false">
          <el-button text @click="reload">重试</el-button>
        </el-alert>
        <div v-else v-loading="loading" class="records">
          <div
            v-for="row in tasks"
            :key="row.taskId"
            class="record"
            :class="{ active: !collapsed && selected?.taskId === row.taskId }"
            @click="onRowClick(row)"
          >
            <span class="origin" :class="row.source">
              <el-icon>
                <component
                  :is="row.source === 'WORKFLOW' ? Files : row.source === 'EVAL' ? DataAnalysis : EditPen"
                />
              </el-icon>
            </span>
            <div class="info">
              <button
                class="row-title"
                :aria-pressed="!compact && !collapsed ? selected?.taskId === row.taskId : undefined"
                :title="row.title"
                @click.stop="onRowClick(row)"
              >
                {{ row.title }}
              </button>
              <span class="details" :title="formatSteps(row.stepsUsed, row.maxSteps) + ' 步'">
                {{ taskSourceLabel(row.source) }} · {{ row.stepsUsed ?? '—' }} 步 ·
                {{ formatDuration(row.durationMs) }}
              </span>
            </div>
            <span v-if="collapsed && !compact" class="summary" :title="row.resultSummary || ''">
              {{ truncateText(row.resultSummary || '—', 120) }}
            </span>
            <div class="meta">
              <button
                class="open-detail"
                :aria-label="'打开详情 ' + row.title"
                :title="'打开详情 · ' + formatDateTime(row.createdAt)"
                @click.stop="goDetail(row)"
              >
                <time>{{ createdTime(row.createdAt) }}</time>
              </button>
              <RunStatusTag :status="row.status" />
            </div>
          </div>
          <div v-if="!loading && !tasks.length" class="empty">
            没有符合条件的任务
            <el-button text type="primary" @click="resetFilters">重置筛选</el-button>
          </div>
        </div>

        <div class="pager">
          <span>共 {{ total }} 项任务</span>
          <div class="console-actions">
            <el-button :icon="Refresh" :loading="loading" aria-label="刷新列表" title="刷新列表" @click="reload" />
            <el-button
              v-if="collapsed && !compact"
              :icon="Expand"
              title="显示任务预览"
              aria-label="显示任务预览"
              @click="collapsed = false"
            />
          </div>
          <el-pagination
            v-if="total > 10 || size > 10"
            size="small"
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
import {
  DataAnalysis,
  EditPen,
  Files,
  Expand,
  Filter,
  Notebook,
  Plus,
  Refresh,
  Search,
} from '@element-plus/icons-vue'
import SidebarToggle from '@/components/SidebarToggle.vue'
import { taskCount } from '@/composables/workspace'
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

const filterPopover = ref<{ hide: () => void }>()
function dismissFilter(event: KeyboardEvent) {
  if (event.key === 'Escape') filterPopover.value?.hide()
}
const showCases = ref(false)
const collapsed = ref(false)
const narrow = window.matchMedia('(max-width: 980px)')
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
function createdTime(ts?: number | null) {
  const date = formatDateTime(ts)
  if (date === '—') return date
  return date.slice(date.slice(0, 10) === formatDateTime(Date.now()).slice(0, 10) ? 11 : 5, 16)
}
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
    if (!appliedKeyword.value && !statusFilter.value.length) taskCount.value = total.value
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
  filterPopover.value?.hide()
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
  document.removeEventListener('keydown', dismissFilter)
  taskCount.value = null
  narrow.removeEventListener('change', resize)
  loadSeq++
  controller?.abort()
})
onMounted(() => {
  document.addEventListener('keydown', dismissFilter)
  narrow.addEventListener('change', resize)
  void fetchTasks()
})
</script>

<style scoped>
.desk {
  background: var(--alt);
  min-height: calc(100dvh - var(--nav-height));
}
.divided {
  display: grid;
  grid-template-columns: clamp(357px, 30vw, 495px) minmax(0, 1fr);
  height: 100dvh;
}
.task-list-page {
  --gap: 20px;
  max-width: 970px;
  margin: 0 auto;
  min-width: 0;
}
.divided .task-list-page {
  margin: 0;
  overflow-y: auto;
  border-right: 1px solid var(--line);
  scrollbar-width: thin;
}
.queue-head {
  position: sticky;
  z-index: 9;
  top: var(--nav-height);
  background: var(--alt);
  padding: 21px var(--gap) 10px;
}
.console-heading {
  margin: 0 0 16px;
}
.console-heading .el-button.is-circle {
  min-height: 34px;
  width: 34px;
  height: 34px;
  font-size: 18px;
}
.console-heading .el-button.is-link {
  margin-right: 4px;
}
.tools {
  display: grid;
  gap: 11px;
}
.search :deep(.el-input__wrapper) {
  box-shadow: none;
  background: var(--hover);
  padding-inline: 9px 3px;
}
.search :deep(.is-focus) {
  box-shadow: 0 0 0 2px var(--el-color-primary);
}
.search :deep(.el-input__prefix-inner button) {
  display: flex;
  border: none;
  background: none;
  color: var(--dim);
  font-size: 17px;
  cursor: pointer;
  padding: 4px 0;
}
.search :deep(.el-input__suffix-inner .el-button),
.pager .el-button {
  background: transparent;
  border: none;
  min-height: 32px;
  padding: 0 8px;
  margin: 0;
  font-size: 16px;
  color: var(--muted);
}
.search :deep(.el-input__suffix-inner .el-button span) {
  font-size: 12px;
}
.status-checks {
  display: grid;
}
.count {
  background: var(--el-color-warning-light-9);
  color: var(--el-color-warning);
  min-width: 17px;
  border-radius: 99px;
  font-size: 11px;
}
.records {
  padding: 3px calc(var(--gap) - 9px) 0;
  min-height: 100px;
}
.record {
  position: relative;
  display: flex;
  align-items: center;
  min-height: 84px;
  gap: 11px;
  padding: 12px;
  cursor: pointer;
  border-radius: 14px;
}
.record:not(:last-child)::after {
  content: '';
  height: 1px;
  position: absolute;
  bottom: 0;
  left: 60px;
  right: 13px;
  background: var(--line);
}
.record.active::after,
.record:has(+ .active)::after {
  display: none;
}
.record:hover {
  background: var(--hover);
}
.record.active {
  background: var(--picked);
  box-shadow: inset 0 0 0 1px var(--el-color-primary-light-8);
}
.origin {
  display: grid;
  place-items: center;
  flex: none;
  width: 36px;
  height: 36px;
  border-radius: 50%;
  color: var(--el-color-primary);
  font-size: 18px;
  background: color-mix(in srgb, currentColor 8%, transparent);
}
.origin.WORKFLOW {
  color: #8056df;
}
.origin.EVAL {
  color: var(--el-color-warning);
}
:global(.dark .origin.WORKFLOW) {
  color: #bb9eff;
}
.active .origin {
  background: var(--paper);
  box-shadow: 0 1px 4px #182c4610;
}
.info,
.meta {
  display: grid;
  gap: 5px;
  min-width: 0;
}
.info {
  flex: 1;
}
.meta {
  text-align: right;
  justify-items: end;
  flex: none;
  font-size: 12px;
  color: var(--muted);
}
.row-title,
.open-detail {
  padding: 0;
  border: 0;
  background: none;
  color: inherit;
  font: inherit;
  cursor: pointer;
}
.row-title {
  text-align: left;
  font-size: 15px;
  font-weight: 600;
}
.row-title,
.details,
.summary {
  text-overflow: ellipsis;
  overflow: hidden;
  white-space: nowrap;
}
.summary {
  flex: 1;
}
.open-detail:hover {
  color: var(--el-color-primary);
  text-decoration: underline;
}
.details,
.summary,
.pager {
  color: var(--muted);
  font-size: 13px;
}
.meta :deep(.status-tag) {
  background: none;
  padding: 0;
  font-size: 12px;
}
.meta :deep(.el-icon) {
  font-size: 13px;
}
.pager {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  padding: 10px var(--gap) 24px;
  gap: 6px;
}
.pager .el-pagination {
  width: 100%;
  justify-content: center;
}
.first,
.empty {
  padding: 20px var(--gap);
  text-align: center;
}
.first {
  max-width: 650px;
  text-align: left;
  margin: auto;
}
@media (max-height: 810px) {
  .record {
    min-height: 75px;
  }
  .queue-head {
    padding-top: 15px;
  }
  .console-heading {
    margin-bottom: 11px;
  }
}
@media (min-width: 981px) and (max-height: 754px) {
  .record {
    min-height: 69px;
    padding-block: 9px;
  }
  .pager {
    padding-block: 6px 13px;
  }
}
@media (max-width: 700px) {
  .desk,
  .queue-head {
    background: var(--paper);
  }
  .task-list-page {
    --gap: 17px;
  }
  .queue-head {
    padding-block: 15px 7px;
  }
  .console-heading h1 {
    font-size: 25px;
  }
  .console-heading {
    margin-bottom: 12px;
  }
  .record {
    min-height: 73px;
    gap: 10px;
    padding: 9px 10px;
  }
  .details {
    font-size: 12px;
  }
  .origin {
    width: 34px;
    height: 34px;
  }
  .pager {
    padding-bottom: 6px;
  }
}
@media (max-width: 370px) {
  .task-list-page {
    --gap: 13px;
  }
  .origin {
    display: none;
  }
  .record::after {
    left: 11px;
  }
  .tabs button {
    font-size: 12px;
    gap: 2px;
  }
}
</style>
