<template>
  <div class="m2-list">
    <div class="page-header">
      <div class="header-copy">
        <h1>浏览器会话</h1>
        <p class="page-sub">查看当前项目的远程浏览器；选择“观看”打开会话画面，也可以在这里停止会话。</p>
        <div class="subline">
          <span class="stamp">每 {{ POLL_INTERVAL_MS / 1000 }} 秒自动刷新</span>
          <span v-if="lastLoadedAt" class="stamp">最近刷新 {{ lastLoadedClock }}</span>
        </div>
      </div>
      <div class="header-actions">
        <el-select
          v-model="statusFilter"
          placeholder="全部状态"
          aria-label="按状态筛选会话"
          clearable
          class="status-filter"
          @change="reload"
        >
          <el-option
            v-for="option in STATUS_OPTIONS"
            :key="option.value"
            :label="option.label"
            :value="option.value"
          />
        </el-select>
        <el-button :loading="loading" @click="load()">刷新</el-button>
        <SessionToolbar @created="onCreated" />
      </div>
    </div>

    <!-- 没有项目上下文时接口会返 403 project-mismatch，那种报错对使用者毫无指向性，
         所以在发请求之前先拦住，直接告诉他去登录/选项目。 -->
    <el-alert v-if="!projectId" title="还没选项目" type="warning" :closable="false" show-icon class="m2-alert">
      <template #default>请在项目设置中选择项目，或重新登录。</template>
    </el-alert>

    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon class="m2-alert" />

    <el-alert v-if="notice" :title="notice" type="success" :closable="false" show-icon class="m2-alert" />

    <section class="sessions surface" aria-label="会话列表">
      <el-table
        :show-header="!compact"
        v-loading="loading"
        :data="items"
        row-key="sessionId"
        class="session-table"
        :empty-text="emptyText"
        @row-dblclick="openSession"
      >
      <template v-if="!compact">
        <el-table-column label="会话" min-width="170">
          <template #default="{ row }">
            <el-tooltip :content="row.sessionId" placement="top">
              <span class="mono">{{ shortId(row.sessionId) }}</span>
            </el-tooltip>
            <!-- 来源：不加单独一列。七列在 1024 宽屏下必出横向滚动，
               而这行字本来就是「这个会话是谁开的」，和会话 ID 放一起最省地方。 -->
            <div class="src">
              <template v-if="row.correlationId">
                <el-tag size="small" type="info" effect="plain">Run</el-tag>
                <el-tooltip
                  :content="`关联 ID：${row.correlationId}（可用于查找相关会话，可能重复）`"
                  placement="top"
                >
                  <span class="corr">{{ row.correlationId.slice(0, 8) }}</span>
                </el-tooltip>
              </template>
              <span v-else class="corr dim">手工创建</span>
            </div>
          </template>
        </el-table-column>

        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="statusMeta(row.status).tag" size="small" effect="light">
              {{ statusMeta(row.status).label }}
            </el-tag>
          </template>
        </el-table-column>

        <el-table-column label="控制方" width="110">
          <template #default="{ row }">
            <span class="mono">{{ holderLabel(row.control?.holder) }}</span>
            <span class="dim">v{{ row.control?.version ?? 0 }}</span>
          </template>
        </el-table-column>

        <el-table-column label="当前页面" min-width="200">
          <template #default="{ row }">
            <!-- 这个地址是**远端浏览器**里的页面地址，不是你本机能去访问的站点：
               点它只会进入「观看这个会话」的画面页，不会新开标签页。
               早先它是纯文本，点上去毫无反应，用户会以为链接坏了——所以这里做成可点的，
               并在 tooltip 里把「点了会发生什么」说清楚。 -->
            <el-tooltip
              v-if="row.currentUrl"
              :content="`${row.currentUrl}　—　远端浏览器里的地址，点击进入观看（不会新开标签页）`"
              placement="top"
            >
              <a
                class="url"
                :class="{ 'url-live': row.status === 'READY' }"
                role="button"
                tabindex="0"
                @keydown.enter.prevent="openSession(row)"
                @keydown.space.prevent="openSession(row)"
                @click.stop="openSession(row)"
              >
                {{ row.currentUrl }}
              </a>
            </el-tooltip>
            <span v-else class="dim">—</span>
          </template>
        </el-table-column>

        <el-table-column label="空闲" width="110">
          <template #default="{ row }">
            <!-- 列表接口不返回该会话自己的 idleTimeoutSeconds，所以这里只能提示"可能被回收"，
               不能断言它一定被回收。600 是 CreateSessionRequest 的默认值，仅作参考刻度。 -->
            <span v-if="row.idleSeconds == null" class="dim">—</span>
            <el-tooltip
              v-else
              :content="`距最后一次活动 ${row.idleSeconds}s；默认阈值为 600s，实际以会话自身的 idleTimeoutSeconds 为准`"
              placement="top"
            >
              <span :class="{ idle: row.idleSeconds >= 600 }">{{ formatIdle(row.idleSeconds) }}</span>
            </el-tooltip>
          </template>
        </el-table-column>

        <el-table-column label="创建时间" width="160">
          <template #default="{ row }">
            <span class="mono">{{ formatTime(row.createdAt) }}</span>
          </template>
        </el-table-column>

        <!-- 不加 fixed="right"：六列合计已经贴近内容区宽度，固定列会浮在「创建时间」上面
           把它压掉半截（1024 宽屏下必然复现）。窄屏靠横向滚动更诚实。 -->
      </template>
      <el-table-column label="操作" :width="compact ? undefined : 150">
        <template #default="{ row }">
          <div v-if="compact" class="row-summary">
            <strong class="session-label" :title="row.sessionId">
              <StudioIcon name="monitor" />
              {{ shortId(row.sessionId) }}　
              <el-tag size="small" :type="statusMeta(row.status).tag">{{ statusMeta(row.status).label }}</el-tag>
            </strong>
            <span>{{ row.currentUrl || '等待打开页面' }}</span>
            <span>
              控制方 {{ holderLabel(row.control?.holder) }} · 空闲
              {{ row.idleSeconds == null ? '—' : formatIdle(row.idleSeconds) }}
            </span>
          </div>
          <el-button link type="primary" :disabled="row.status !== 'READY'" @click.stop="openSession(row)">
            观看
          </el-button>
          <el-button
            link
            type="danger"
            :disabled="!canStop(row.status)"
            :loading="stoppingId === row.sessionId"
            @click.stop="confirmStop(row)"
          >
            停止
          </el-button>
        </template>
      </el-table-column>
      </el-table>

      <div v-if="total > 0" class="pager">
        <el-pagination
          :current-page="page + 1"
          :page-size="size"
          :page-sizes="[10, 20, 50]"
          :total="total"
          layout="total, sizes, prev, pager, next"
          background
          @current-change="onPageChange"
          @size-change="onSizeChange"
        />
      </div>
    </section>

    <!-- 验收项「Profile、Session、Run 的定义在产品内清晰可查」。
         默认收起：老手不该被一段术语表挡在第一屏；但必须是**能点开的**，
         而不是只写在交付文档里——用户第一次看到「关联 ID」的时候就在这一页。 -->
    <el-collapse v-model="helpOpen" class="m2-help surface">
      <el-collapse-item name="glossary" title="登录档案、浏览器会话和任务运行有什么关系？">
        <dl class="glossary">
          <dt>登录档案</dt>
          <dd>
            保存浏览器的登录状态，供后续会话使用。只有状态为「有效」的档案可用于执行任务。档案过期或退出登录时，请到「登录档案」重新登录。
          </dd>
          <dt>浏览器会话</dt>
          <dd>
            每个会话对应一个独立的远程浏览器。接管后可以用键盘和鼠标操作，归还控制后由系统继续执行。空闲超时会自动停止，最后访问的网址仍会保留在列表中。
          </dd>
          <dt>任务运行</dt>
          <dd>
            每次执行任务都会使用浏览器会话。可通过关联 ID 查找该次运行使用的会话。手动创建的会话可以不填关联 ID。
          </dd>
        </dl>
      </el-collapse-item>
    </el-collapse>
  </div>
</template>

<script setup lang="ts">
import StudioIcon from '@/components/StudioIcon.vue'
import { useCompactTable } from '@/composables/useCompactTable'

import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { getProjectId, setToken, setProjectId } from '@/api/session'
import { isUnauthenticated, listSessions, readableError, stopSession } from './api'
import SessionToolbar from './SessionToolbar.vue'
import type { SessionListItem, SessionResponse, SessionStatus } from '@contracts/types'

/**
 * M2 会话列表（详细设计 §7 的 BrowserListView）。
 *
 * 边界：只看「我这个项目下有哪些会话、它们什么状态」。新建会话、接管控制权
 * 都不在这一版——建会话要选 viewport 和 profileRef，属于 SessionToolbar 的活。
 *
 * 轮询而不是 WS，是详设里写死的：列表页不需要实时帧，开 WS 只会白占执行器连接数。
 */
const POLL_INTERVAL_MS = 10_000

const router = useRouter()

const items = ref<SessionListItem[]>([])
const total = ref(0)
const page = ref(0)
const size = ref(20)
const statusFilter = ref<SessionStatus | ''>('')
const loading = ref(false)
const error = ref('')
const notice = ref('')
const lastLoadedAt = ref<number | null>(null)
const stoppingId = ref('')
const projectId = ref('')
/** 概念说明默认收起，记住用户展开过就一直展开 */
const helpOpen = ref<string[]>([])

/** 轮询定时器。放模块作用域会跨实例泄漏，所以挂在 setup 里，卸载时清掉。 */
let pollTimer: number | null = null

const STATUS_OPTIONS: Array<{ value: SessionStatus; label: string }> = [
  { value: 'CREATING', label: '启动中' },
  { value: 'READY', label: '可用' },
  { value: 'STOPPING', label: '停止中' },
  { value: 'STOPPED', label: '已停止' },
  { value: 'FAILED', label: '失败' },
]

/**
 * 状态文案。`STOPPED` 用 info 而不是灰色默认值：灰色在 Element Plus 里和"禁用"
 * 视觉上是同一类，而"已停止"是一个正常终态，不是不可用。
 */
const STATUS_META: Record<SessionStatus, { label: string; tag: 'info' | 'success' | 'warning' | 'danger' }> = {
  CREATING: { label: '启动中', tag: 'info' },
  READY: { label: '可用', tag: 'success' },
  STOPPING: { label: '停止中', tag: 'warning' },
  STOPPED: { label: '已停止', tag: 'info' },
  FAILED: { label: '失败', tag: 'danger' },
}

const emptyText = computed(() =>
  statusFilter.value ? '没有该状态的会话' : '还没有浏览器会话',
)

const lastLoadedClock = computed(() =>
  lastLoadedAt.value == null ? '' : formatTime(lastLoadedAt.value).slice(11),
)

function statusMeta(status: SessionStatus): { label: string; tag: 'info' | 'success' | 'warning' | 'danger' } {
  return STATUS_META[status] ?? { label: status ?? '未知', tag: 'info' }
}

function canStop(status: SessionStatus): boolean {
  // 幂等是服务端保证的，但界面上不该鼓励点第二次：STOPPING 已经有人在关了，
  // STOPPED / FAILED 再点只是白发一次请求。
  return status === 'CREATING' || status === 'READY'
}

function holderLabel(value?:string|null){
  return value==='AGENT'?'自动执行':value==='HUMAN'?'人工接管':value??'—'
}
function shortId(sessionId: string): string {
  if(!sessionId)return '—'
  return sessionId.length<=14?sessionId:sessionId.slice(0,6)+'…'+sessionId.slice(-4)
}

function formatTime(ms?: number | null): string {
  if (ms == null) {
    return '—'
  }
  const d = new Date(ms)
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
}

function formatIdle(seconds: number): string {
  if (seconds < 60) {
    return `${seconds}s`
  }
  const minutes = Math.floor(seconds / 60)
  if (minutes < 60) {
    return `${minutes}m${String(seconds % 60).padStart(2, '0')}s`
  }
  return `${Math.floor(minutes / 60)}h${String(minutes % 60).padStart(2, '0')}m`
}

/**
 * @param silent true 表示轮询触发的刷新：不显示 loading 骨架、失败不清表。
 *   自动刷新把表格刷成空白，比"数据旧了 10 秒"糟得多。
 */
async function load(silent = false): Promise<void> {
  if (!projectId.value) {
    items.value = []
    total.value = 0
    return
  }
  if (!silent) {
    loading.value = true
    error.value = ''
  }
  try {
    const result = await listSessions({
      status: statusFilter.value,
      page: page.value,
      size: size.value,
    })
    items.value = result.items ?? []
    total.value = result.total ?? 0
    lastLoadedAt.value = Date.now()
    error.value = ''
  } catch (reason) {
    if (isUnauthenticated(reason)) {
      // 守卫只能判断"有没有 token"，过期只能在这里兜。清干净再跳，否则守卫
      // 看到残留 token 又把用户送回这一页，形成来回弹。
      setToken(null)
      setProjectId(null)
      void router.replace({ path: '/login', query: { redirect: '/browsers' } })
      return
    }
    if (!silent) {
      items.value = []
      total.value = 0
      error.value = readableError(reason)
    }
  } finally {
    loading.value = false
  }
}

function reload(): void {
  page.value = 0
  void load()
}

function onPageChange(next: number): void {
  page.value = next - 1
  void load()
}

function onSizeChange(nextSize: number): void {
  size.value = nextSize
  page.value = 0
  void load()
}

/**
 * 参数只取用到的两个字段，让 SessionListItem 和 SessionResponse 都能直接传进来。
 *
 * 非 READY 一律**给一句话**再返回。原先这里是静默 return：双击一行什么都没发生，
 * 用户看不出是「点错了地方」还是「页面坏了」——而这正好是验收里「交互不给反馈」的典型。
 * 双击和点地址栏都会走到这里，所以提示必须说明**为什么**不能看，而不是只说「不行」。
 */
function openSession(row: { sessionId: string; status: SessionStatus }): void {
  if (row.status !== 'READY') {
    ElMessage.warning({
      message: `会话${statusMeta(row.status).label}，没有可观看的画面。浏览器还在时才能连实时通道，请先新建或等它变成「可用」。`,
      grouping: true,
    })
    return
  }
  // 画面页自己读 ?sessionId= 和 ?projectId=，所以这里只负责把两个参数带过去，
  // 不通过 props 传——同一条 URL 刷新后还能直接回到这个会话。
  void router.push({
    path: '/browsers',
    query: { sessionId: row.sessionId, projectId: projectId.value || undefined },
  })
}

/**
 * 建完就走：READY 的直接进画面（"建了就是想看"），CREATING 的留在列表——
 * 这时候连过去也只会看到空舞台，反而像"坏了"。列表的 10 秒轮询会把它转成 READY。
 */
function onCreated(session: SessionResponse): void {
  if (session.status === 'READY') {
    openSession(session)
    return
  }
  page.value = 0
  void load(true)
}

async function confirmStop(row: SessionListItem): Promise<void> {
  try {
    await ElMessageBox.confirm(
      `停止后浏览器会关掉，录像按配置保留。会话 ${shortId(row.sessionId)} 之后只能查状态，不能再接着操作。`,
      '停止这个会话？',
      {
        type: 'warning',
        confirmButtonText: '停止',
        confirmButtonType: 'danger',
        autofocus: false,
        cancelButtonText: '取消',
      },
    )
  } catch {
    return
  }
  stoppingId.value = row.sessionId
  notice.value = ''
  try {
    await stopSession(row.sessionId)
    notice.value = `已提交停止：${shortId(row.sessionId)}`
    await load(true)
  } catch (reason) {
    error.value = readableError(reason)
  } finally {
    stoppingId.value = ''
  }
}

/** 后台标签页不刷：既省一次请求，也避免回来时看到一堆过期提示。 */
function onVisibilityChange(): void {
  if (document.visibilityState === 'visible') {
    void load(true)
  }
}

onMounted(() => {
  projectId.value = getProjectId() ?? ''
  void load()
  pollTimer = window.setInterval(() => {
    if (document.visibilityState === 'visible') {
      void load(true)
    }
  }, POLL_INTERVAL_MS)
  document.addEventListener('visibilitychange', onVisibilityChange)
})

onBeforeUnmount(() => {
  if (pollTimer != null) {
    window.clearInterval(pollTimer)
    pollTimer = null
  }
  document.removeEventListener('visibilitychange', onVisibilityChange)
})
const compact = useCompactTable(1340)
</script>

<style scoped>
.m2-list {
  padding: 0;
}

.page-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 16px;
  margin-bottom: 22px;
}
.header-copy {
  min-width: 0;
  flex: 1 1 320px;
}
.page-sub {
  margin: 8px 0 0;
  max-width: 46em;
  color: var(--muted);
  font-size: 13px;
  line-height: 1.65;
}

.subline {
  display: flex;
  flex-wrap: wrap;
  gap: 2px 0;
  margin-top: 8px;
  color: var(--dim);
  font-size: 12px;
  line-height: 1.6;
}

.stamp + .stamp::before {
  content: ' · ';
  white-space: pre;
}

.header-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.header-actions :deep(.el-button) {
  margin-left: 0;
}
.header-actions :deep(.el-select__wrapper) {
  min-height: 40px;
}

.status-filter {
  width: 136px;
}

.m2-alert {
  margin-bottom: 12px;
  border-radius: var(--radius-sm);
}

/* 列表卡：纯白底 + 发丝线 + 轻阴影，表格透明融入卡片，避免零散无边界白块 */
.sessions.surface {
  padding: 6px 20px 14px;
  border-radius: var(--radius-lg);
  overflow: hidden;
}
.sessions :deep(.el-table) {
  background: transparent;
  --el-table-bg-color: transparent;
  --el-table-tr-bg-color: transparent;
  --el-table-header-bg-color: transparent;
  --el-table-row-hover-bg-color: var(--soft);
}
.sessions :deep(.el-table th.el-table__cell) {
  padding-top: 12px;
  padding-bottom: 10px;
  background: transparent;
}
.sessions :deep(.el-table td.el-table__cell) {
  padding-top: 15px;
  padding-bottom: 15px;
  background: transparent;
}
.sessions :deep(.el-table__empty-block) {
  min-height: 170px;
}
.sessions :deep(.el-table__empty-text) {
  color: var(--muted);
  font-size: 13px;
  line-height: 1.7;
}
.sessions :deep(.el-table .el-table__row:last-child td.el-table__cell) {
  border-bottom: none;
}
.sessions :deep(.el-button.is-link) {
  min-height: 34px;
  padding-inline: 6px;
}

.mono {
  font-family: var(--mono);
  font-size: 12.5px;
  letter-spacing: -0.01em;
  color: var(--ink);
}

.corr {
  margin-left: 8px;
  color: var(--muted);
  font-size: 12.5px;
}

.dim {
  margin-left: 6px;
  color: var(--muted);
  font-size: 12.5px;
}

.url {
  display: inline-block;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--muted);
  font-size: 12.5px;
  vertical-align: bottom;
}

/* 只有 READY 的才给主色和手型：否则等于在承诺一个点下去没结果的动作 */
.url-live {
  color: var(--action-text);
  cursor: pointer;
}

.url-live:hover {
  text-decoration: underline;
  text-underline-offset: 3px;
}

.src {
  margin-top: 4px;
  line-height: 18px;
}

.m2-help {
  margin: 14px 0 0;
  padding: 2px 20px 4px;
  overflow: hidden;
  --el-collapse-border-color: transparent;
  border-top: none;
  border-radius: var(--radius-lg);
}
.m2-help :deep(.el-collapse-item__header) {
  height: auto;
  min-height: 52px;
  padding: 12px 0;
  font-size: 13.5px;
  font-weight: 500;
  line-height: 1.5;
  color: var(--ink);
  background: transparent;
  border-bottom: none;
}
.m2-help :deep(.el-collapse-item__arrow) {
  color: var(--muted);
  margin-right: 2px;
}
.m2-help :deep(.el-collapse-item__wrap) {
  background: transparent;
  border-bottom: none;
}
.m2-help :deep(.el-collapse-item__content) {
  padding-bottom: 16px;
}

.glossary {
  margin: 0;
  padding: 0 2px;
  font-size: 12.5px;
  line-height: 1.85;
  color: var(--muted);
}

.glossary dt {
  margin-top: 10px;
  font-weight: 600;
  color: var(--ink);
}

.glossary dt:first-child {
  margin-top: 0;
}

.glossary dd {
  margin: 3px 0 0;
}

.idle {
  color: var(--el-color-warning);
  font-variant-numeric: tabular-nums;
}

.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 2px;
  padding-top: 10px;
  border-top: 1px solid var(--line);
}
.pager :deep(.el-pagination) {
  flex-wrap: wrap;
  justify-content: flex-end;
  row-gap: 8px;
}

.session-label {
  display: flex;
  align-items: center;
  gap: 9px;
  flex-wrap: wrap;
}
.session-label .studio-icon {
  color: var(--el-color-primary);
}
.sessions :deep(.el-table .cell) {
  overflow-wrap: anywhere;
}
@media (max-width: 700px) {
  .page-header {
    margin-bottom: 18px;
    gap: 12px;
  }
  .header-actions {
    width: 100%;
    gap: 8px;
  }
  .status-filter {
    flex: 1 1 120px;
    min-width: 0;
    width: auto;
  }
  .header-actions :deep(.el-select) {
    flex: 1 1 120px;
  }
  .header-actions :deep(.el-select__wrapper) {
    min-height: 44px;
  }
  .header-actions :deep(.el-button) {
    min-height: 44px;
    padding-inline: 14px;
  }
  .sessions.surface {
    padding: 2px 12px 12px;
  }
  .sessions :deep(.el-button.is-link) {
    min-height: 44px;
    padding-inline: 10px;
  }
  .m2-help {
    padding: 2px 16px 4px;
  }
  .m2-help :deep(.el-collapse-item__header) {
    min-height: 52px;
    font-size: 13px;
  }
  .glossary {
    overflow-wrap: anywhere;
  }
  .pager {
    justify-content: center;
  }
  .pager :deep(.el-pagination) {
    justify-content: center;
  }
}
</style>
