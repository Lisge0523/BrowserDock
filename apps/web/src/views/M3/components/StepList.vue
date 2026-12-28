<template>
  <ol v-if="steps.length" class="step-list">
    <li v-for="item in steps" :key="item.seq">
      <span
        v-if="item.step != null && observed.has(item.step)"
        class="observed"
        role="img"
        :aria-label="'第 ' + item.step + ' 步执行成功'"
        :title="'第 ' + item.step + ' 步执行成功'"
      >
        <el-icon><Check /></el-icon>
      </span>
      <span v-else>{{ item.step }}</span>
      <strong>{{ item.action ? actionLabel(item.action) : eventTypeLabel(item.type) }}</strong>
      <time :title="formatDateTime(item.ts)">{{ formatClock(item.ts) }}</time>
    </li>
  </ol>
  <p v-else class="muted">还没有执行步骤</p>
</template>

<script setup lang="ts">
import { Check } from '@element-plus/icons-vue'
import { computed } from 'vue'
import type { TaskEvent } from '@contracts/types'
import { actionLabel, eventTypeLabel, formatClock, formatDateTime } from '../presentation'

const props = defineProps<{ events: TaskEvent[]; limit?: number }>()
// 只有动作观测明确成功时才打勾，后续出现新步骤不能证明上一步已经成功。
const observed = computed(() => {
  const result = new Set<number>()
  for (const event of props.events) {
    if (event.type !== 'agent.observe' || event.step == null) continue
    if (event.payload?.ok === true && !event.errorCode) result.add(event.step)
    else result.delete(event.step)
  }
  return result
})
const steps = computed(() => {
  const byStep = new Map<number, TaskEvent>()
  for (const e of props.events) {
    if (e.step == null) continue
    const old = byStep.get(e.step)
    if (!old || (e.action && (!old.action || e.seq > old.seq))) byStep.set(e.step, e)
  }
  const items = [...byStep.values()].sort((a, b) => a.seq - b.seq)
  return props.limit ? items.slice(-props.limit) : items
})
</script>

<style scoped>
.step-list {
  list-style: none;
  padding: 0;
  margin: 10px 0;
  font-size: 14px;
}
li {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 9px 0;
  position: relative;
}
li:not(:last-child)::after {
  content: '';
  width: 1px;
  background: var(--line);
  position: absolute;
  top: 31px;
  height: 18px;
  left: 11px;
}
li > span {
  width: 22px;
  height: 22px;
  display: grid;
  place-items: center;
  border-radius: 50%;
  border: 1px solid var(--line);
  font: 600 12px var(--el-font-family);
  color: var(--muted);
}
li > .observed {
  background: color-mix(in srgb, var(--el-color-success) 11%, transparent);
  color: var(--el-color-success);
  border-color: transparent;
  font-size: 14px;
}
li:last-child > span:not(.observed) {
  background: var(--action);
  box-shadow: 0 0 0 4px var(--picked);
  color: white;
}
strong {
  font-weight: 500;
}
time {
  margin-left: auto;
  color: var(--muted);
  font-size: 12px;
}
li:last-child strong {
  font-weight: 600;
}
</style>
