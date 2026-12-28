<template>
  <el-card class="frame-card" shadow="never">
    <template #header>
      <div class="card-header">
        <span>关键帧</span>
        <el-tag v-if="frame" size="small" type="info">{{ frameIndex + 1 }} / {{ frameCount }}</el-tag>
      </div>
    </template>

    <div class="frame-stage">
      <el-image
        v-if="frame?.url"
        :src="frame.url"
        :preview-src-list="[frame.url]"
        fit="contain"
        preview-teleported
        class="frame-image"
        @error="$emit('frame-error')"
      >
        <template #error>
          <p class="no-frames">关键帧地址已失效，请刷新回放</p>
        </template>
      </el-image>
      <el-skeleton v-else-if="frame && loading" animated :rows="4" class="frame-skeleton" />
      <p v-else class="no-frames">{{ emptyText }}</p>
    </div>

    <div class="frame-controls">
      <el-button :disabled="!canPrevious" @click="$emit('previous')">上一帧</el-button>
      <span class="offset">
        {{ frame ? formatOffset(frame.offsetMs) : '--:--.-' }}
      </span>
      <el-button :disabled="!canNext" @click="$emit('next')">下一帧</el-button>
    </div>
  </el-card>
</template>

<script setup lang="ts">
import { formatOffset } from '../api'

interface DisplayFrame {
  offsetMs: number
  frameKey: string
  url?: string
}

defineProps<{
  frame: DisplayFrame | null
  frameIndex: number
  frameCount: number
  canPrevious: boolean
  canNext: boolean
  emptyText: string
  loading?: boolean
}>()

defineEmits<{
  previous: []
  next: []
  'frame-error': []
}>()
</script>

<style scoped>
.frame-card {
  height: 100%;
}

.card-header,
.frame-controls {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.frame-stage {
  aspect-ratio: 16 / 9;
  display: grid;
  place-items: center;
  background: #111827;
  border-radius: 8px;
  overflow: hidden;
}

.frame-image {
  width: 100%;
  height: 100%;
}

.frame-skeleton {
  width: min(520px, 88%);
  padding: 14px;
  background: var(--paper);
  border-radius: 8px;
}

.frame-controls {
  margin-top: 14px;
  flex-wrap: wrap;
}

.offset {
  color: var(--el-text-color-secondary);
  font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
  font-size: 13px;
}
.no-frames {
  padding: 14px;
  color: #e3e9f3;
  text-align: center;
  font-size: 14px;
}
.frame-stage {
  grid-template-columns: minmax(0, 1fr);
  grid-template-rows: minmax(0, 1fr);
}
</style>
