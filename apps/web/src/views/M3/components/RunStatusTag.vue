<template>
  <span class="status-tag" :class="status" :title="meta.hint">
    <el-icon><component :is="(status && icons[status]) || Clock" /></el-icon>
    {{ meta.label }}
  </span>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import {
  CircleCheck,
  CircleClose,
  Clock,
  Loading,
  Plus,
  SwitchButton,
  VideoPause,
  Warning,
  Pointer,
} from '@element-plus/icons-vue'
import type { RunStatus } from '@contracts/types'
import { statusMeta } from '../presentation'
const props = defineProps<{ status?: RunStatus | null; size?: 'large' | 'default' | 'small' }>()
const meta = computed(() => statusMeta(props.status))
const icons = {
  CREATED: Plus,
  QUEUED: Clock,
  RUNNING: Loading,
  WAITING_HUMAN: Pointer,
  WAITING_CONFIRM: VideoPause,
  WAITING_CONFIG: Warning,
  FAILED: CircleClose,
  SUCCEEDED: CircleCheck,
  STOPPED: SwitchButton,
}
</script>

<style scoped>
.status-tag {
  padding: 4px 10px;
  border-radius: 99px;
  background: color-mix(in srgb, currentColor 9%, transparent);
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-weight: 500;
  font-size: 13px;
  color: var(--el-color-info);
  white-space: nowrap;
}
.status-tag .el-icon {
  font-size: 15px;
}
.RUNNING {
  color: var(--el-color-primary);
}
.SUCCEEDED {
  color: var(--el-color-success);
}
.WAITING_HUMAN,
.WAITING_CONFIRM {
  color: var(--el-color-warning);
}
.FAILED,
.WAITING_CONFIG {
  color: var(--el-color-danger);
}
</style>
