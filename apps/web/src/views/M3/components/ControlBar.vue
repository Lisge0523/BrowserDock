<template>
  <div class="control-bar">
    <div class="control-actions">
      <el-button v-if="canConfirm" type="primary" :disabled="busy" @click="emit('go-confirm')">去确认</el-button>
      <el-button
        v-if="canTakeover"
        type="primary"
        :loading="Boolean(pending.takeover)"
        :disabled="busy"
        @click="emit('takeover')"
      >
        接管浏览器
      </el-button>
      <el-button
        v-if="canReturn"
        type="primary"
        :loading="Boolean(pending.return)"
        :disabled="busy"
        @click="emit('return-control')"
      >
        归还控制
      </el-button>
      <el-button v-if="canRerun && showRerun" type="primary" plain :disabled="busy" @click="emit('rerun')">
        {{ rerunLabel }}
      </el-button>
      <el-button
        v-if="canStop"
        type="danger"
        plain
        :loading="Boolean(pending.stop)"
        :disabled="busy"
        @click="emit('stop')"
      >
        停止
      </el-button>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { RunStatus } from '@contracts/types'

import { isTerminalStatus } from '../presentation'

const props = withDefaults(
  defineProps<{
    status?: RunStatus | null
    pending?: { stop?: boolean; takeover?: boolean; return?: boolean; confirm?: boolean }
    /** 终态是否也显示「再次发起」。 */
    showRerun?: boolean
  }>(),
  { status: null, pending: () => ({}), showRerun: true },
)

const emit = defineEmits<{
  (e: 'stop'): void
  (e: 'takeover'): void
  (e: 'return-control'): void
  (e: 'go-confirm'): void
  (e: 'rerun'): void
}>()

const busy = computed(() =>
  Boolean(props.pending.stop || props.pending.takeover || props.pending.return || props.pending.confirm),
)

/** 状态 → 按钮矩阵（与 docs/开发文档/07-前端开发指南.md §5 一致）。 */
const canStop = computed(() =>
  props.status === 'RUNNING' || props.status === 'WAITING_HUMAN' || props.status === 'WAITING_CONFIRM' || props.status === 'WAITING_CONFIG',
)
const canTakeover = computed(() => props.status === 'RUNNING')
const canReturn = computed(() => props.status === 'WAITING_HUMAN')
const canConfirm = computed(() => props.status === 'WAITING_CONFIRM')
const canRerun = computed(() => props.status === 'WAITING_CONFIG' || isTerminalStatus(props.status))

const rerunLabel = computed(() => (props.status === 'WAITING_CONFIG' ? '重选并新建任务' : '再次发起'))

</script>

<style scoped>
.control-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.control-actions .el-button {
  margin: 0;
}
</style>
