<template>
  <div class="appearance segmented" role="group" aria-label="外观">
    <button
      v-for="choice in choices"
      :key="choice.key"
      type="button"
      :aria-pressed="appearance === choice.key"
      :title="choice.title"
      :aria-label="choice.title"
      @click="appearance = choice.key"
    >
      <el-icon><component :is="choice.icon" /></el-icon>
      <span>{{ choice.label }}</span>
    </button>
  </div>
</template>

<script setup lang="ts">
import { Sunny, Moon, Monitor } from '@element-plus/icons-vue'
import { appearance } from '@/composables/useAppearance'
const choices = [
  { key: 'light', label: '浅色', title: '浅色', icon: Sunny },
  { key: 'dark', label: '深色', title: '深色', icon: Moon },
  { key: 'auto', label: '自动', title: '跟随系统', icon: Monitor },
] as const
</script>

<style scoped>
.appearance {
  border-radius: var(--radius-md);
}
.appearance button {
  font-size: 12px;
  font-weight: 500;
  gap: 4px;
  border-radius: var(--radius-xs);
  padding: 3px 4px;
  min-height: 28px;
  color: var(--muted);
}
.appearance button[aria-pressed='true'] {
  color: var(--ink);
}
.appearance .el-icon {
  font-size: 14px;
}
</style>
