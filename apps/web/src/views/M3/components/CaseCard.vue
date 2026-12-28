<template>
  <button type="button" class="case-card" :disabled="disabled" @click="$emit('select', caseItem)">
    <el-icon><Document /></el-icon>
    <span>
      <strong>{{ caseItem.title }}</strong>
      <small>{{ domain }}</small>
    </span>
    <el-icon><ArrowRight /></el-icon>
  </button>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { ArrowRight, Document } from '@element-plus/icons-vue'
import type { CaseItem } from '@contracts/types'
const props = defineProps<{ caseItem: CaseItem; disabled?: boolean }>()
defineEmits<{ select: [item: CaseItem] }>()
const domain = computed(() => {
  try {
    return new URL(props.caseItem.startUrl).hostname
  } catch {
    return props.caseItem.description || props.caseItem.startUrl
  }
})
</script>

<style scoped>
.case-card {
  display: flex;
  align-items: center;
  gap: 16px;
  padding: 14px 12px;
  border-radius: 14px;
  margin: 6px 0;
  width: 100%;
  cursor: pointer;
  background: var(--paper);
  border: 0;

  color: var(--ink);
  font-size: 14px;
  text-align: left;
  overflow-wrap: anywhere;
}
.case-card .el-icon:first-child {
  background: var(--picked);
  color: var(--el-color-primary);
  width: 36px;
  height: 36px;
  border-radius: 50%;
}
.case-card:hover {
  color: var(--el-color-primary);
  background: var(--soft);
}
.case-card .el-icon:last-child {
  margin-left: auto;
}
small {
  display: block;
  margin-top: 4px;
  color: var(--muted);
  font-size: 12px;
}
</style>
