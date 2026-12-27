<template>
  <ol v-if="steps.length" class="step-list">
    <li v-for="item in steps" :key="item.seq">
      <span>{{ item.step }}</span>
      <strong>{{ item.action ? actionLabel(item.action) : eventTypeLabel(item.type) }}</strong>
      <time :title="formatDateTime(item.ts)">{{ formatClock(item.ts) }}</time>
    </li>
  </ol>
  <p v-else class="muted">还没有执行步骤</p>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { TaskEvent } from '@contracts/types'
import { actionLabel, eventTypeLabel, formatClock, formatDateTime } from '../presentation'

const props = defineProps<{ events: TaskEvent[]; limit?: number }>()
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
  font-size: 13px;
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
  font: 12px var(--mono);
}
li:last-child > span {
  background: var(--picked);
  color: var(--el-color-primary);
}
strong {
  font-weight: 500;
}
time {
  margin-left: auto;
  color: var(--muted);
  font: 12px var(--mono);
}
</style>
