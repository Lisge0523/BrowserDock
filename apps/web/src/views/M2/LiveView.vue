<template>
  <div class="m2-live">
    <!-- 页级唯一 h1：App.vue 在列表→观看（仅 query 变化）后可把焦点移到这里。 -->
    <header class="watch-head">
      <h1 tabindex="-1">会话观看</h1>
      <p class="watch-sub">实时查看远程浏览器画面；需要键鼠操作时请先接管控制。</p>
    </header>
    <details class="connection surface">
      <summary>
        <span class="summary-title">连接设置</span>
        <span class="summary-sub">项目 ID 与会话 ID</span>
      </summary>
      <el-form :inline="true" class="conn-form" @submit.prevent>
        <el-form-item label="项目">
          <el-input
            v-model="projectIdDraft"
            placeholder="X-Project-Id"
            clearable
            class="w-220"
            @change="commitProjectId"
          />
        </el-form-item>
        <el-form-item label="会话">
          <el-input
            v-model="sessionIdDraft"
            placeholder="sessionId"
            clearable
            class="w-260"
            @change="commitSessionId"
          />
        </el-form-item>
      </el-form>

      <p class="form-hint">修改项目或会话后按回车应用。连接状态和控制权显示在画面上方。</p>
    </details>

    <SessionStage :session-id="sessionId" :project-id="projectId" />
  </div>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { useRoute } from 'vue-router'
import { getProjectId } from '@/api/session'
import SessionStage from './SessionStage.vue'

/**
 * M2 画面页的**页面外壳**：只负责三件事——读 URL、记住上次手输的 projectId、把两个 ID
 * 交给画面组件。WS 握手、帧渲染、键鼠上行、接管全在 `useSessionSocket` + `SessionStage` 里。
 *
 * 之所以要这层壳：`?sessionId=` 是「当前在看哪个会话」的唯一真源（详细设计 §7，
 * 刷新页面、复制链接给同事、浏览器后退三种情况行为一致），而 `useRoute()` 是页面级能力。
 * 画面组件一旦自己读路由，M3 任务详情页就没法内嵌它——那儿没有 `?sessionId=`。
 */

const route = useRoute()

function readQuery(key: string): string {
  const v = route.query[key]
  return typeof v === 'string' ? v : ''
}

/**
 * 记住 projectId 纯属减少手输：这个页面演示时要反复刷新，每次重填一串 UUID 很容易填错，
 * 而填错的表现是 403 / 4403，看起来像「代码坏了」。只是本地便利，不是契约的一部分。
 *
 * 但取值顺序要摆对：统一会话（`mb.projectId`，登录后由 M1 写入）才是权威值。
 * 早先这里只认自己这个 key，结果是「列表页按新项目拉、画面页还在用上次手输的旧 ID」，
 * 换项目后必现 403 而看不出原因。URL 上的 `?projectId=` 排第一，是因为列表页点「观看」
 * 时明确指定了要在哪个项目下看这个会话，那一刻它比任何本地缓存都可信。
 */
const STORAGE_KEY = 'm2.live.projectId'

function readStoredProjectId(): string {
  const unified = getProjectId()
  if (unified) {
    return unified
  }
  try {
    return window.localStorage.getItem(STORAGE_KEY) ?? ''
  } catch {
    return ''
  }
}

function storeProjectId(value: string): void {
  try {
    window.localStorage.setItem(STORAGE_KEY, value)
  } catch {
    /* 隐私模式下 localStorage 会抛，忽略即可 */
  }
}

/** 输入框里正在编辑的值。它和真正传给画面组件的值分开，避免每敲一个字符就重连一次 */
const projectIdDraft = ref(readQuery('projectId') || readStoredProjectId())
const sessionIdDraft = ref(readQuery('sessionId'))

/** 真正生效的值。画面组件监听它，变了就关旧通道、开新通道 */
const projectId = ref(projectIdDraft.value)
const sessionId = ref(sessionIdDraft.value)

function commitProjectId(): void {
  const next = projectIdDraft.value.trim()
  projectId.value = next
  storeProjectId(next)
}

function commitSessionId(): void {
  sessionId.value = sessionIdDraft.value.trim()
}
</script>

<style scoped>
.m2-live {
  display: flex;
  flex-direction: column;
  gap: 14px;
  min-width: 0;
}

.watch-head {
  display: grid;
  gap: 6px;
  min-width: 0;
}

.watch-head h1 {
  margin: 0;
  outline-offset: 2px;
}

.watch-sub {
  margin: 0;
  color: var(--muted);
  font-size: 13px;
  line-height: 1.6;
}

.connection.surface {
  padding: 2px 20px 4px;
  border-radius: var(--radius-lg);
  overflow: hidden;
}
.connection summary {
  display: flex;
  align-items: center;
  gap: 8px;
  min-height: 50px;
  padding: 12px 0;
  list-style: none;
  cursor: pointer;
  color: var(--ink);
  -webkit-tap-highlight-color: transparent;
}
.connection summary::-webkit-details-marker {
  display: none;
}
.connection summary:focus-visible {
  outline: 2px solid var(--action);
  outline-offset: 2px;
  border-radius: 6px;
}
.summary-title {
  font-size: 13.5px;
  font-weight: 500;
  line-height: 1.5;
}
.summary-sub {
  color: var(--dim);
  font-size: 12px;
  font-weight: 400;
  line-height: 1.5;
  min-width: 0;
  overflow-wrap: anywhere;
}
.connection summary::after {
  content: '';
  flex: none;
  width: 7px;
  height: 7px;
  margin: 0 4px 3px auto;
  border-right: 1.5px solid var(--muted);
  border-bottom: 1.5px solid var(--muted);
  transform: rotate(45deg);
  transition: transform 0.2s var(--ease-out);
}
.connection[open] summary::after {
  margin-bottom: 0;
  margin-top: 3px;
  transform: rotate(-135deg);
}
.connection[open] {
  padding-bottom: 16px;
}

.conn-form {
  margin-bottom: 0;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 20px;
}
.conn-form :deep(.el-form-item) {
  margin: 0 0 12px;
  display: flex;
  align-items: center;
  min-width: 0;
}
.conn-form :deep(.el-form-item__label) {
  font-size: 13px;
  font-weight: 500;
  color: var(--muted);
  margin-right: 10px;
}
.conn-form :deep(.el-form-item__content) {
  min-width: 0;
}

.w-220 {
  width: 220px;
  max-width: 100%;
}

.w-260 {
  width: 260px;
  max-width: 100%;
}

.form-hint {
  margin: 0;
  color: var(--muted);
  font-size: 12.5px;
  line-height: 1.75;
}
.conn-form :deep(.el-input) {
  max-width: 100%;
}
@media (max-width: 640px) {
  .connection.surface {
    padding: 2px 16px 4px;
  }
  .connection summary {
    min-height: 52px;
  }
  .conn-form {
    display: grid;
    grid-template-columns: minmax(0, 1fr);
    gap: 12px;
  }
  .conn-form :deep(.el-form-item) {
    display: grid;
    grid-template-columns: auto minmax(0, 1fr);
    gap: 8px;
    margin: 0;
    width: 100%;
  }
  .conn-form :deep(.el-form-item__label) {
    margin-right: 0;
  }
  .conn-form :deep(.el-input__wrapper) {
    min-height: 44px;
  }
  .w-220,
  .w-260 {
    width: 100%;
  }
  .form-hint {
    margin-top: 12px;
  }
}
</style>
