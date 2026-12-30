<template>
  <el-card
    ref="stageCardRef"
    shadow="never"
    class="session-stage"
    :class="{ 'is-expanded': expanded }"
    :role="expanded ? 'dialog' : undefined"
    :aria-modal="expanded ? 'true' : undefined"
    :aria-label="expanded ? '会话画面全屏查看' : undefined"
  >
    <div class="stage-bar">
      <!-- 默认只给一句人话状态；原始遥测收进下方「连接诊断」，需要时再展开。 -->
      <span
        class="stage-status"
        :class="`is-${statusTone}`"
        :role="statusTone === 'error' ? 'alert' : 'status'"
        :aria-live="statusTone === 'error' ? 'assertive' : 'polite'"
      >
        <i class="status-dot" aria-hidden="true" />
        <span class="status-text">{{ humanStatus }}</span>
      </span>
      <span class="spacer" />
      <!-- 连接 / 断开放在这里，不放到宿主页面里：断开是一次真动作（要 close socket、
           作废还在换票的那次请求、清重连定时器），只有拥有 socket 的这一层能安全地做。
           宿主想控制就连 `autoConnect`，别去够组件实例。 -->
      <div class="stage-actions">
        <template v-if="showConnect">
          <el-button v-if="!isOpen" size="small" type="primary" :loading="isConnecting" @click="connect()">
            连接
          </el-button>
          <el-button v-else size="small" @click="disconnect">断开</el-button>
        </template>
        <template v-if="showControl && isOpen">
          <!-- 没有这块就没法验证键鼠：新建会话的 control.holder 是 AGENT（SessionService:1141），
               而服务端 applyInput 硬校验 holder 必须是 HUMAN，不接管发什么都是 409。 -->
          <el-button
            v-if="control.holder === 'AGENT'"
            type="primary"
            size="small"
            :loading="controlBusy"
            @click="takeControl"
          >
            接管控制
          </el-button>
          <el-button v-else size="small" :loading="controlBusy" @click="releaseControl">归还控制</el-button>
        </template>
        <!-- V7-S3：移动端也要有明确的放大/全屏入口（文字 + 图标，触控 ≥44px）。
             用固定铺满视口的「全屏查看」层，不依赖浏览器 Fullscreen API 权限，也不改画面比例。 -->
        <el-button
          v-if="hasFrame || expanded"
          class="expand-btn"
          size="small"
          :aria-pressed="expanded"
          @click="toggleExpanded"
        >
          <StudioIcon :name="expanded ? 'shrink' : 'expand'" class="expand-icon" />
          {{ expanded ? '退出全屏' : '放大查看' }}
        </el-button>
      </div>
    </div>

    <!-- 连接错误已在状态行给出原因，这里只保留补充提示，避免同一句话出现两次 -->
    <el-alert v-if="notice" :title="notice" type="warning" show-icon :closable="false" class="stage-alert" />
    <el-alert
      v-if="inputNotice"
      :title="inputNotice"
      type="info"
      show-icon
      :closable="false"
      class="stage-alert"
    />

    <div class="stage" :class="{ 'has-frame': hasFrame }">
      <canvas
        ref="canvasRef"
        class="stage-canvas"
        :class="{ 'is-interactive': inputEnabled }"
        :width="viewport.width"
        :height="viewport.height"
      />
      <!-- 键盘与输入法的接收器。canvas 自己收不到中文输入法的组字结果，必须有一个
           可聚焦的表单元素；做成 1px 透明而不是 display:none——后者拿不到焦点，
           输入法的候选框也没有定位锚点。 -->
      <input
        ref="textSinkRef"
        class="text-sink"
        type="text"
        autocomplete="off"
        autocapitalize="off"
        spellcheck="false"
        @focus="keyboardFocused = true"
        @blur="keyboardFocused = false"
      />
      <div v-if="!hasFrame" class="stage-empty">{{ stageHint }}</div>
    </div>
    <div v-if="hasFrame && stageFocusHint" class="stage-focus-hint">
      {{ control.holder === 'HUMAN' ? stageFocusHint : (showControl ? '当前为只读模式，接管后可使用键鼠。' : '当前为只读模式') }}
    </div>

    <!-- showMeta=false 时整块诊断（含原始遥测）都不渲染；M3 任务详情传 false，不受影响。 -->
    <details v-if="showMeta" class="diagnostics">
      <summary class="diag-summary">
        <span class="diag-title">连接诊断</span>
        <span class="diag-sub">连接状态、帧率与延迟等原始指标</span>
        <i class="diag-caret" aria-hidden="true" />
      </summary>
      <div class="meta">
        <span>
          连接状态
          <b>{{ connLabel }}</b>
        </span>
        <span>
          会话状态
          <b>{{ sessionStatus || '—' }}</b>
        </span>
        <span>
          控制方
          <b>{{ control.holder }} v{{ control.version }}</b>
        </span>
        <span>
          输入
          <b>{{ inputLabel }}</b>
        </span>
        <span>
          帧率
          <b>{{ fps || '—' }}{{ fps ? ' fps' : '' }}</b>
        </span>
        <span>
          frameId
          <b>{{ lastFrameId ?? '—' }}</b>
        </span>
        <span>
          帧延迟
          <b>{{ frameLatencyMs === null ? '—' : frameLatencyMs + ' ms' }}</b>
        </span>
        <span>
          时钟偏移
          <b>{{ clockOffsetMs }} ms</b>
        </span>
        <span>
          已连接
          <b>{{ connectedSeconds }}s</b>
        </span>
        <span>
          最近一帧
          <b>{{ sinceFrameSeconds === null ? '—' : sinceFrameSeconds + 's 前' }}</b>
        </span>
        <span v-if="dialogInfo">
          页面弹窗
          <b>{{ dialogInfo.kind || 'unknown' }}</b>
        </span>
      </div>
    </details>

    <p v-if="showTip" class="tip">接管后，点击画面即可向远程浏览器发送鼠标、滚轮和键盘输入。完成后请归还控制。</p>
  </el-card>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { getProjectId } from '@/api/session'
import StudioIcon from '@/components/StudioIcon.vue'
import { useSessionSocket } from './useSessionSocket'

/**
 * 云浏览器实时画面组件：给一个 sessionId，出画面、能接管、能键鼠操作。
 *
 * **只接 prop，不读路由**。这是它能被 M3 任务详情页内嵌的前提：早先的实现里
 * `useRoute()` 写死在组件内，`?sessionId=` 是唯一入口，M3 想让任务详情页显示
 * 「这个任务正在跑的浏览器」就只能上 iframe——iframe 拿不到父页面的 Vue 状态，
 * 也没法在两块画面之间共享控制权版本号。
 *
 * 现在两个页面共用同一个组件、同一份 WS 协议实现：
 *   - M2 画面页：`/browsers?sessionId=xxx` → `<SessionStage :session-id="..." :auto-connect="false" />`
 *   - M3 任务详情：`/tasks/:id` → `<SessionStage :session-id="run.sessionId" />`
 *
 * `autoConnect` 默认为 true：内嵌场景拿到 id 就该连上；M2 画面页要等人点「连接」
 * （它有一个手输会话 ID 的演示入口），所以那边显式传 false。
 */
const props = withDefaults(
  defineProps<{
    /** 要观看的会话 ID */
    sessionId: string
    /** 项目 ID。不传则从统一会话里取（登录后由 M1 写入） */
    projectId?: string
    /** 挂载后自动连接（默认可直接用）。切会话时也会自动重连 */
    autoConnect?: boolean
    /** 是否显示「接管控制 / 归还控制」按钮。纯旁观场景可以关掉 */
    showControl?: boolean
    /** 是否显示「连接 / 断开」按钮。内嵌场景交给 autoConnect 管，可以关掉 */
    showConnect?: boolean
    /** 是否显示底部状态指标（帧率、帧延迟、帧 id 等） */
    showMeta?: boolean
    /** 是否显示底部说明文案 */
    showTip?: boolean
  }>(),
  {
    projectId: '',
    autoConnect: true,
    showControl: true,
    showConnect: true,
    showMeta: true,
    showTip: true,
  },
)

/** 项目 ID 的取值顺序要摆对：props 显式给的优先，否则用统一会话里的权威值 */
const effectiveProjectId = computed(() => props.projectId.trim() || getProjectId() || '')

const {
  errorText,
  notice,
  inputNotice,
  viewport,
  sessionStatus,
  control,
  fps,
  dialogInfo,
  hasFrame,
  lastFrameId,
  frameLatencyMs,
  clockOffsetMs,
  canvasRef,
  textSinkRef,
  keyboardFocused,
  controlBusy,
  isOpen,
  isConnecting,
  connLabel,
  stageHint,
  inputEnabled,
  inputLabel,
  stageFocusHint,
  connectedSeconds,
  sinceFrameSeconds,
  connect,
  disconnect,
  attach,
  takeControl,
  releaseControl,
} = useSessionSocket({
  projectId: () => effectiveProjectId.value,
  sessionId: () => props.sessionId,
  autoConnect: props.autoConnect,
})

/** 全屏查看：把画面卡固定铺满视口，仅放大展示，不改变画布/帧比例与输入行为 */
const expanded = ref(false)
const stageCardRef = ref<{ $el?: HTMLElement } | null>(null)

function toggleExpanded() {
  expanded.value = !expanded.value
}

/** 全屏层内可键盘到达的控件（排除不可见的输入法接收器）。 */
function focusableIn(root: HTMLElement): HTMLElement[] {
  return Array.from(
    root.querySelectorAll<HTMLElement>(
      'a[href], button:not([disabled]), input:not([disabled]):not(.text-sink), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])',
    ),
  ).filter((el) => el.offsetParent !== null)
}

function onKeydown(event: KeyboardEvent) {
  if (!expanded.value) return
  if (event.key === 'Escape') {
    expanded.value = false
    return
  }
  // 全屏层是模态对话框：Tab 只在层内循环，避免焦点跑到被遮住的页面上。
  if (event.key !== 'Tab') return
  const root = stageCardRef.value?.$el
  if (!root) return
  const nodes = focusableIn(root)
  if (!nodes.length) return
  const first = nodes[0]
  const last = nodes[nodes.length - 1]
  const active = document.activeElement as HTMLElement | null
  if (event.shiftKey) {
    if (!active || active === first || !root.contains(active)) {
      event.preventDefault()
      last.focus()
    }
  } else if (!active || active === last || !root.contains(active)) {
    event.preventDefault()
    first.focus()
  }
}

// 全屏时锁定页面滚动，退出/卸载时恢复
watch(expanded, (on) => {
  document.body.style.overflow = on ? 'hidden' : ''
})

onMounted(() => {
  attach()
  window.addEventListener('keydown', onKeydown)
})

onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKeydown)
  if (expanded.value) document.body.style.overflow = ''
})

/**
 * 顶部一行「人话状态」：正常观看时只说是否连上、画面有没有在更新。
 * READY / AGENT v1 / frameId / 帧延迟 / 时钟偏移等原始遥测全部留在「连接诊断」里。
 */
const statusTone = computed<'ok' | 'warn' | 'error' | 'idle'>(() => {
  if (errorText.value) return 'error'
  if (isOpen.value) {
    const stale = sinceFrameSeconds.value !== null && sinceFrameSeconds.value > 8
    return hasFrame.value && !stale ? 'ok' : 'warn'
  }
  if (isConnecting.value) return 'warn'
  return 'idle'
})

const humanStatus = computed(() => {
  if (errorText.value) return `连接异常：${errorText.value}`
  if (isOpen.value) {
    // 把控制权也翻译成人话：可操作 / 只读，避免用户对着画面点半天才发现没接管
    const role = control.holder === 'HUMAN' ? '已接管 · 可操作' : '已连接 · 只读'
    if (!hasFrame.value) return control.holder === 'HUMAN' ? '已接管 · 等待首帧画面' : '已连接 · 等待首帧画面'
    if (sinceFrameSeconds.value !== null && sinceFrameSeconds.value > 8) {
      return `${role} · 画面更新较慢（最近一帧 ${sinceFrameSeconds.value}s 前）`
    }
    return `${role} · 画面实时更新`
  }
  if (isConnecting.value) return '正在连接会话…'
  if (connLabel.value === '已断开') {
    return hasFrame.value ? '连接已断开 · 画面保留最后一帧' : '连接已断开'
  }
  if (props.showConnect) return '未连接 · 点击「连接」查看实时画面'
  return '未连接'
})
</script>

<style scoped>
.session-stage {
  border-radius: var(--radius-lg);
}

.stage-bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 10px;
  margin-bottom: 12px;
  min-height: 32px;
}

.stage-status {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  font-size: 13px;
  font-weight: 500;
  line-height: 1.5;
  letter-spacing: -0.005em;
  color: var(--ink);
  overflow-wrap: anywhere;
}

.status-dot {
  flex: none;
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--dim);
  box-shadow: 0 0 0 3px var(--line);
}

.stage-status.is-ok .status-dot {
  background: var(--el-color-success);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--el-color-success) 16%, transparent);
}

.stage-status.is-warn .status-dot {
  background: var(--el-color-warning);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--el-color-warning) 16%, transparent);
}

.stage-status.is-error {
  color: var(--el-color-danger);
}

.stage-status.is-error .status-dot {
  background: var(--el-color-danger);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--el-color-danger) 16%, transparent);
}

.spacer {
  flex: 1;
}

.stage-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 10px;
  min-width: 0;
}

.stage-actions :deep(.el-button + .el-button) {
  margin-left: 0;
}

.expand-icon {
  width: 16px;
  height: 16px;
  margin-right: 5px;
  vertical-align: -3px;
}

/* V7-S3 全屏查看：固定铺满视口，仅放大画面；不改画布尺寸/比例/输入坐标 */
.session-stage.el-card.is-expanded {
  position: fixed;
  inset: 0;
  z-index: 3000;
  width: 100vw;
  height: 100dvh;
  max-height: none;
  margin: 0 !important;
  border: none !important;
  border-radius: 0 !important;
  background: var(--paper) !important;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.session-stage.el-card.is-expanded :deep(.el-card__body) {
  flex: 1 1 auto;
  min-height: 0;
  display: flex;
  flex-direction: column;
  padding: 12px 16px;
  overflow: hidden;
}

.session-stage.is-expanded .stage-bar {
  flex: none;
  margin-bottom: 8px;
}

.session-stage.is-expanded .stage {
  flex: 1 1 auto;
  min-height: 0;
  border-radius: var(--radius-sm);
}

.session-stage.is-expanded .stage-canvas {
  position: absolute;
  inset: 0;
  margin: auto;
  max-width: 100%;
  max-height: 100%;
}

.session-stage.is-expanded .stage-focus-hint,
.session-stage.is-expanded .diagnostics,
.session-stage.is-expanded .tip {
  display: none;
}

.stage-alert {
  margin-bottom: 10px;
  border-radius: var(--radius-sm);
}

.stage {
  position: relative;
  background: var(--soft);
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  overflow: hidden;
  min-height: 200px;
  display: flex;
  align-items: center;
  justify-content: center;
}

.stage.has-frame {
  background: #111113;
  border-color: transparent;
}

.stage-canvas {
  display: block;
  /* 宽高都不写死，只给上限，让 canvas 按 1280x720 的原比例自己缩。
     只限宽度是不够的：16:9 的图按容器宽度撑开后，在宽屏上高度会超过一屏，
     把下面的状态栏（帧率 / 帧延迟 / frameId）整个挤到视口外——而那几个数字
     正是挂着看的时候唯一要盯的东西。留 360px 给顶部卡片和状态栏。 */
  max-width: 100%;
  max-height: max(140px, calc(100dvh - 360px));
  width: auto;
  height: auto;
  /* 拖拽时会顺带选中页面文字，选中高亮会盖在画面上，看着像画面出了问题 */
  user-select: none;
  -webkit-user-select: none;
  touch-action: none;
}

.stage-canvas.is-interactive {
  cursor: default;
}

/**
 * 键盘与输入法的接收器。
 *
 * 做成 1px 透明而不是 display:none / visibility:hidden：那两者拿不到焦点，
 * 中文输入法的候选框也没有定位锚点。pointer-events:none 保证它不挡住 canvas 的点击。
 */
.text-sink {
  position: absolute;
  left: 0;
  top: 0;
  width: 1px;
  height: 1px;
  padding: 0;
  border: 0;
  outline: none;
  opacity: 0;
  pointer-events: none;
}

.stage-focus-hint {
  margin-top: 10px;
  color: var(--muted);
  font-size: 12.5px;
  line-height: 1.6;
  text-align: center;
}

.stage-empty {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 16px;
  color: var(--muted);
  font-size: 13px;
  line-height: 1.6;
  text-align: center;
  pointer-events: none;
}

.diagnostics {
  margin-top: 10px;
  border-top: 1px solid var(--line);
}

.diag-summary {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  min-height: 38px;
  padding: 7px 2px 5px;
  list-style: none;
  cursor: pointer;
  font-size: 12.5px;
  font-weight: 500;
  line-height: 1.5;
  color: var(--muted);
  user-select: none;
  -webkit-tap-highlight-color: transparent;
}

.diag-summary::-webkit-details-marker {
  display: none;
}

.diag-summary:hover {
  color: var(--ink);
}

.diag-summary:focus-visible {
  outline: 2px solid var(--action);
  outline-offset: 2px;
  border-radius: 6px;
}

.diag-sub {
  color: var(--dim);
  font-size: 12px;
  font-weight: 400;
}

.diag-caret {
  flex: none;
  width: 7px;
  height: 7px;
  margin: 0 3px 3px 2px;
  border-right: 1.5px solid currentColor;
  border-bottom: 1.5px solid currentColor;
  transform: rotate(45deg);
  transition: transform 0.2s var(--ease-out);
}

.diagnostics[open] .diag-caret {
  margin-bottom: 0;
  margin-top: 3px;
  transform: rotate(-135deg);
}

.meta {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(132px, 1fr));
  gap: 10px 18px;
  margin: 4px 0 6px;
  padding: 12px 14px;
  background: var(--soft);
  border-radius: var(--radius-sm);
  color: var(--muted);
  font-size: 12px;
  line-height: 1.5;
}

.meta > span {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  overflow-wrap: anywhere;
}

.meta b {
  color: var(--ink);
  font-weight: 500;
  font-variant-numeric: tabular-nums;
}

.tip {
  margin: 10px 0 0;
  color: var(--muted);
  font-size: 12.5px;
  line-height: 1.7;
}

.tip code {
  background: var(--soft);
  padding: 1px 4px;
  border-radius: 3px;
}
.meta,
.tip {
  overflow-wrap: anywhere;
}

@media (max-width: 700px) {
  .stage-bar :deep(.el-button) {
    min-height: 44px;
    padding-inline: 16px;
    margin-left: 0;
  }
  .stage {
    min-height: 135px;
  }
  .diag-summary {
    min-height: 44px;
  }
}

@media (max-width: 520px) {
  .stage-bar .spacer {
    display: none;
  }
  .stage-status {
    flex: 1 1 100%;
  }
  .stage-actions {
    flex: 1 1 100%;
    width: 100%;
  }
  .stage-bar :deep(.el-button) {
    /* 允许整颗按钮换行，但按钮内文字（如「接管控制」）不被挤到断行 */
    flex: 1 1 auto;
    min-width: max-content;
    white-space: nowrap;
    margin-left: 0;
  }
}

@media (prefers-reduced-motion: no-preference) {
  .stage-status.is-ok .status-dot {
    animation: status-breathe 2.4s ease-in-out infinite;
  }
}

@keyframes status-breathe {
  0%,
  100% {
    box-shadow: 0 0 0 3px color-mix(in srgb, var(--el-color-success) 16%, transparent);
  }
  50% {
    box-shadow: 0 0 0 5px color-mix(in srgb, var(--el-color-success) 6%, transparent);
  }
}
</style>
