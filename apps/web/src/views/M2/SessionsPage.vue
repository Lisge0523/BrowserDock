<template>
  <div class="m2-sessions">
    <!-- 返回条放在容器里而不是画面页内部：LiveView 是纯观看组件，
         它不该知道自己被谁挂载、也不该负责导航。 -->
    <div v-if="viewing" class="back-bar">
      <el-button link type="primary" @click="backToList">← 返回会话列表</el-button>
      <span class="back-sub">
        会话
        <span class="mono">{{ shortId }}</span>
      </span>
    </div>

    <BrowserListView v-if="!viewing" />
    <!-- 用 v-if 而不是 v-show：离开画面页必须销毁组件，才能触发 LiveView 的
         onBeforeUnmount 去断开 WS 并清掉重连定时器。藏起来的话通道一直挂着。 -->
    <LiveView v-else />
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import BrowserListView from './BrowserListView.vue'
import LiveView from './LiveView.vue'

/**
 * /browsers 的容器：列表 ⇄ 画面。
 *
 * 路径保持 /browsers 不变（详细设计 §7：路由与 meta.module 不动，只换 component）。
 * 用 URL 上的 `?sessionId=` 作为"当前在看哪个会话"的唯一真源，而不是组件内部状态：
 * 刷新页面、从列表页复制链接给同事、浏览器后退，三种情况行为一致。
 */
const route = useRoute()
const router = useRouter()

const viewing = computed(() => String(route.query.sessionId ?? '').trim() !== '')

const shortId = computed(() => String(route.query.sessionId ?? '').slice(0, 8))

function backToList(): void {
  void router.push({ path: '/browsers' })
}
</script>

<style scoped>
.m2-sessions {
  min-width: 0;
  padding: 0;
}

.back-bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 12px;
  margin-bottom: 14px;
}

.back-bar :deep(.el-button.is-link) {
  min-height: 40px;
  padding: 0 4px;
  font-size: 13.5px;
  font-weight: 500;
  color: var(--action-text);
}

.back-bar :deep(.el-button.is-link:focus-visible) {
  outline: 2px solid var(--action);
  outline-offset: 2px;
  border-radius: 6px;
}

.back-sub {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 12px;
  color: var(--muted);
  background: var(--paper);
  border: 1px solid var(--line);
  border-radius: var(--radius-pill);
  font-size: 12px;
  line-height: 1.5;
  min-width: 0;
  max-width: 100%;
}

.mono {
  font-family: var(--mono);
  color: var(--ink);
  font-size: 12px;
  overflow-wrap: anywhere;
}

@media (max-width: 700px) {
  /* V7-M2：移动端返回入口触控高度 ≥44px */
  .back-bar :deep(.el-button.is-link) {
    min-height: 44px;
    padding-inline: 8px;
  }
}
</style>
