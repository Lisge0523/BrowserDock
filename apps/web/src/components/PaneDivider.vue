<template>
  <div
    class="pane-divider"
    role="separator"
    tabindex="0"
    aria-orientation="vertical"
    :class="{ dragging: start !== null }"
    :aria-label="label"
    :aria-controls="controls"
    :aria-valuenow="initial"
    :aria-valuemin="min"
    :aria-valuemax="max"
    :title="label + ' · 拖动或使用左右键调整，双击恢复默认'"
    @pointerdown="begin"
    @pointermove="drag"
    @lostpointercapture="start = null"
    @dblclick="reset"
    @keydown.left.prevent="nudge(-12)"
    @keydown.right.prevent="nudge(12)"
    @keydown.home.prevent="set(min)"
    @keydown.end.prevent="set(max)"
    @keydown.enter.prevent="reset"
  ></div>
</template>
<script setup lang="ts">
import { ref } from 'vue'

const props = defineProps<{
  label: string
  controls: string
  min: number
  max: number
  initial: number
  reverse?: boolean
}>()
const width = defineModel<number>()
const start = ref<{ id: number; x: number; size: number } | null>(null)
function set(value: number) {
  width.value = Math.min(props.max, Math.max(props.min, Math.round(value)))
}
function reset() {
  width.value = undefined
}
function begin(event: PointerEvent) {
  if (!event.isPrimary || event.button !== 0) return
  const target = event.currentTarget as HTMLElement
  target.setPointerCapture(event.pointerId)
  start.value = { id: event.pointerId, x: event.clientX, size: props.initial }
}
function drag(event: PointerEvent) {
  if (!start.value || event.pointerId !== start.value.id) return
  set(start.value.size + (event.clientX - start.value.x) * (props.reverse ? -1 : 1))
}
function nudge(delta: number) {
  set(props.initial + delta * (props.reverse ? -1 : 1))
}
</script>
<style scoped>
.pane-divider {
  position: absolute;
  top: 0;
  bottom: 0;
  width: 10px;
  z-index: 10;
  cursor: col-resize;
  touch-action: none;
  user-select: none;
  display: grid;
  justify-items: center;
}
.pane-divider::before,
.pane-divider::after {
  content: '';
  grid-area: 1/1;
  width: 2px;
  background: var(--el-color-primary);
  opacity: 0;
  transition: opacity 0.15s;
}
.pane-divider::after {
  align-self: center;
  width: 4px;
  height: 32px;
  border-radius: 5px;
  background: var(--muted);
  opacity: 0.29;
}
.pane-divider:is(:hover, :focus-visible, .dragging)::before {
  opacity: 0.55;
}
.pane-divider:is(:hover, :focus-visible, .dragging)::after {
  background: var(--el-color-primary);
  opacity: 1;
}
</style>
