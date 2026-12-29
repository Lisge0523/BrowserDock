<template>
  <el-card class="timeline-card" shadow="never">
    <template #header>
      <div class="card-header">
        <span class="card-title">事件时间轴</span>
        <el-tag size="small" type="info">{{ events.length }} 条</el-tag>
      </div>
    </template>

    <template v-if="events.length">
      <div class="rail-caption">
        <span>{{ timed ? '按录制时间' : '按事件顺序' }}</span>
        <button v-if="failed" type="button" @click="choose(failed)">定位失败 #{{ failed.seq }}</button>
      </div>
      <div ref="trackEl" class="overview-track" role="group" aria-label="事件分组" @keydown.esc="collapse">
        <div class="overview-rail" :style="{ gridTemplateColumns: 'repeat(' + layout.slots + ', minmax(0, 1fr))' }">
          <button
            v-for="(bin, index) in layout.bins" :key="bin.slot"
            class="overview-marker" type="button"
            :class="{ selected: contains(bin.events, selectedSeq), failure: contains(bin.events, failureSeq) }"
            :style="{ gridColumn: bin.slot + 1 }"
            :aria-label="groupLabel(bin.events)"
            :title="groupLabel(bin.events)"
            :aria-expanded="bin.events.length > 1 ? activeSlot === bin.slot : undefined"
            :aria-current="contains(bin.events, selectedSeq) ? 'true' : undefined"
            :tabindex="contains(bin.events, selectedSeq) || (selectedSeq == null && index === 0) ? 0 : -1"
            @click="openGroup(bin.slot, bin.events)" @keydown="onMarkerKeydown($event, index)"
          ><span>{{ bin.events.length === 1 ? '•' : bin.events.length }}</span></button>
        </div>
        <div v-if="expanded" ref="picker" class="event-picker">
          <strong v-if="contains(expanded.events, failureSeq)">含失败事件</strong>
          <button v-for="item in expanded.events" :key="item.seq" type="button"
            :class="{ failure: item.seq === failureSeq }" @click="choose(item)">
            <span>#{{ item.seq }} · {{ relativeTime(item.ts) }}</span>
            {{ item.step == null ? '' : '第 ' + item.step + ' 步 · ' }}{{ label(item) }}
            {{ item.seq === failureSeq ? '（失败）' : '' }}
          </button>
        </div>
      </div>
    </template>

    <el-scrollbar max-height="var(--timeline-scroll-max, 560px)">
      <div v-if="events.length === 0" class="empty">
        <el-empty description="暂无事件" :image-size="64" />
      </div>
      <section
        v-for="group in groups"
        :key="group.key"
        class="event-group"
      >
        <div class="group-title">
          {{ group.step == null ? '运行事件' : `步骤 ${group.step}` }}
        </div>
        <button
          v-for="event in group.events"
          :key="event.seq"
          type="button"
          class="event-row"
          :aria-pressed="event.seq === selectedSeq"
          :class="{
            selected: event.seq === selectedSeq,
            failure: event.seq === failureSeq,
          }"
          @click="$emit('select', event)"
        >
          <span class="seq">#{{ event.seq }}</span>
          <span class="body">
            <span class="title">
              <span class="type-dot" :class="`tone-${eventTone(event)}`" aria-hidden="true"></span>
              <span class="type" :title="event.type">{{ eventTypeLabel(event.type) }}</span>
              <el-tag v-if="event.seq === failureSeq" size="small" type="danger">失败</el-tag>
            </span>
            <span class="meta">
              <span class="time">{{ relativeTime(event.ts) }}</span>
              <span v-if="event.action" class="action">{{ actionLabel(event.action) }}</span>
              <span class="actor">{{ event.actor === 'HUMAN' ? '人工' : event.actor === 'SYSTEM' ? '系统' : 'Agent' }}</span>
            </span>
          </span>
        </button>
      </section>
    </el-scrollbar>
  </el-card>
</template>

<script setup lang="ts">
import type { TaskEvent } from '@contracts/types'
import { computed, nextTick, ref, watch } from 'vue'
import { actionLabel, eventTypeLabel } from '../../M3/presentation'
import { formatOffset } from '../api'
import {
  timelineBins,
  buildTimelineMarkers,
  groupEventsByStep,
} from '../timeline'

const props = defineProps<{
  events: TaskEvent[]
  selectedSeq: number | null
  failureSeq?: number | null
  startedAt?: number | null
  durationMs?: number | null
}>()

const emit = defineEmits<{
  select: [event: TaskEvent]
}>()

const groups = computed(() => groupEventsByStep(props.events))
const markers = computed(() => buildTimelineMarkers(
  props.events,
  props.startedAt,
  props.durationMs,
))
const timed = computed(() => props.startedAt != null && (props.durationMs ?? 0) > 0)
const trackEl = ref<HTMLElement | null>(null)
const picker = ref<HTMLElement>()
const activeSlot = ref<number | null>(null)
const width = ref(0)
const target = ref(44)
const layout = computed(() => timelineBins(markers.value, width.value, target.value, timed.value))
const failed = computed(() => props.events.find(item => item.seq === props.failureSeq))
const expanded = computed(() => layout.value.bins.find(bin => bin.slot === activeSlot.value))

watch(trackEl, (el, _, cleanup) => {
  if (!el) return
  const media = window.matchMedia('(any-pointer: coarse), (max-width: 700px)')
  const measure = () => {
    width.value = el.getBoundingClientRect().width
    target.value = media.matches ? 44 : 32
  }
  const observer = new ResizeObserver(measure)
  observer.observe(el)
  media.addEventListener('change', measure)
  measure()
  cleanup(() => { observer.disconnect(); media.removeEventListener('change', measure) })
})
watch([() => layout.value.slots, () => props.events[0]?.runId], () => { activeSlot.value = null })

function contains(items: TaskEvent[], seq?: number | null) {
  return items.some(item => item.seq === seq)
}

function label(event: TaskEvent) {
  return actionLabel(event.action) || eventTypeLabel(event.type)
}

function groupLabel(items: TaskEvent[]) {
  const first = items[0]!
  const text = items.length === 1 ? '#' + first.seq + ' ' + label(first) : items.length + ' 条事件，从 #' + first.seq + ' 开始'
  return text + (contains(items, props.failureSeq) ? '，含失败' : '')
}

function collapse() {
  if (activeSlot.value == null) return
  const index = layout.value.bins.findIndex(bin => bin.slot === activeSlot.value)
  activeSlot.value = null
  trackEl.value?.querySelectorAll<HTMLElement>('.overview-marker')[index]?.focus({ preventScroll: true })
}

function choose(event: TaskEvent) {
  collapse()
  emit('select', event)
}

function openGroup(slot: number, items: TaskEvent[]) {
  if (items.length === 1) {
    activeSlot.value = null
    return choose(items[0]!)
  }
  if (slot === activeSlot.value) return collapse()
  activeSlot.value = slot
  void nextTick(() => picker.value?.querySelector('button')?.focus({ preventScroll: true }))
}

function eventTone(event: TaskEvent): 'neutral' | 'action' | 'warning' | 'success' {
  if (event.type.startsWith('agent.')) {
    return 'action'
  }
  if (event.type.startsWith('human.') || event.type.startsWith('confirm.')) {
    return 'warning'
  }
  if (event.type.startsWith('artifact.')) {
    return 'success'
  }
  return 'neutral'
}

function onMarkerKeydown(keyboardEvent: KeyboardEvent, index: number): void {
  const keys = ['ArrowLeft', 'ArrowRight', 'ArrowUp', 'ArrowDown', 'Home', 'End']
  if (!keys.includes(keyboardEvent.key)) {
    return
  }
  keyboardEvent.preventDefault()
  let targetIndex = index
  if (keyboardEvent.key === 'Home') {
    targetIndex = 0
  } else if (keyboardEvent.key === 'End') {
    targetIndex = layout.value.bins.length - 1
  } else if (keyboardEvent.key === 'ArrowRight' || keyboardEvent.key === 'ArrowDown') {
    targetIndex = Math.min(layout.value.bins.length - 1, index + 1)
  } else {
    targetIndex = Math.max(0, index - 1)
  }
  activeSlot.value = null
  void nextTick(() => {
    trackEl.value?.querySelectorAll<HTMLElement>('.overview-marker')[targetIndex]?.focus()
  })
}

function relativeTime(ts: number): string {
  if (props.startedAt == null) {
    return new Date(ts).toLocaleTimeString()
  }
  return formatOffset(Math.max(0, ts - props.startedAt))
}
</script>

<style scoped>
.timeline-card {
  --timeline-scroll-max: min(68vh, 640px);
  min-width: 0;
}

.timeline-card :deep(.el-card__body) {
  padding: 0;
}

.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.card-title {
  color: var(--ink);
  font-size: 16px;
  font-weight: 600;
  line-height: 1.4;
  letter-spacing: 0;
}

.empty {
  padding: 24px 16px 34px;
}

.rail-caption {
  display: flex; align-items: center; justify-content: space-between; min-height: 42px;
  padding: 0 16px; color: var(--muted); font-size: 13px;
}
.rail-caption button, .event-picker button, .overview-marker {
  min-height: 44px; border: 0; padding: 0; font: inherit; background: transparent; color: inherit; cursor: pointer;
}
.overview-track { margin: 0 14px 10px; }
.overview-rail { display: grid; background: var(--soft); border-radius: 14px; }
.overview-marker { min-width: 0; display: grid; place-items: center; border-radius: 12px; }
.overview-marker span {
  display: grid; place-items: center; min-width: 28px; height: 28px; font-size: 13px;
  font-weight: 600; border-radius: 50%; background: var(--paper); color: var(--ink);
}
.overview-marker:is(:hover, [aria-expanded=true]) span {
  background: var(--action-soft); color: var(--action-text);
}
.overview-marker.selected span {
  background: var(--action); color: white;
}
.overview-marker.failure span { box-shadow: inset 0 0 0 2px var(--el-color-danger); }
.rail-caption button, .event-picker .failure, .event-picker strong { color: var(--el-color-danger); }
.event-picker {
  display: grid; margin-top: 6px; padding: 6px; border: 1px solid var(--line);
  border-radius: 12px; max-height: 220px; overflow: auto; font-size: 13px;
}
.event-picker button { text-align: left; border-radius: 8px; padding: 6px; overflow-wrap: anywhere; }
.event-picker button span { color: var(--muted); margin-right: 8px; font-variant-numeric: tabular-nums; }
.event-picker button:hover { background: var(--soft); }
.overview-marker:focus-visible {
  outline: 2px solid var(--action);
  outline-offset: -2px;
}

.timeline-card :deep(.el-scrollbar__thumb) {
  background-color: color-mix(in srgb, var(--muted) 32%, transparent);
}

.timeline-card :deep(.el-scrollbar__thumb:hover) {
  background-color: color-mix(in srgb, var(--muted) 52%, transparent);
}

.event-group {
  min-width: 0;
}

.group-title {
  position: sticky;
  top: 0;
  z-index: 2;
  padding: 13px 24px 7px;
  border-bottom: 1px solid var(--line);
  background: var(--paper);
  color: var(--muted);
  font-size: 12px;
  font-weight: 600;
  line-height: 1.5;
  letter-spacing: 0;
}

.event-row {
  display: grid;
  grid-template-columns: 30px minmax(0, 1fr);
  column-gap: 10px;
  align-items: start;
  width: 100%;
  margin: 0;
  padding: 11px 24px;
  border: 0;
  border-bottom: 1px solid var(--line);
  border-radius: 0;
  background: transparent;
  color: inherit;
  font: inherit;
  text-align: left;
  cursor: pointer;
  transition: background-color 0.16s var(--ease-out);
}

.event-row:hover {
  background: var(--hover);
}

.event-row.selected {
  background: var(--picked);
}

.event-row:focus-visible {
  outline: 2px solid var(--action);
  outline-offset: -2px;
}

.seq {
  padding-top: 2px;
  color: var(--muted);
  font-family: var(--mono);
  font-size: 12px;
  font-weight: 500;
  line-height: 1.45;
  font-variant-numeric: tabular-nums;
  letter-spacing: 0;
  white-space: nowrap;
}

.body {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}

.title {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px 7px;
  min-width: 0;
}

.type-dot {
  flex: none;
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--dim);
}

.tone-neutral {
  background: var(--dim);
}

.tone-action {
  background: var(--action);
}

.tone-warning {
  background: var(--el-color-warning);
}

.tone-success {
  background: var(--el-color-success);
}

.event-row.failure .type-dot {
  background: var(--el-color-danger);
}

.type {
  color: var(--ink);
  font-family: var(--mono);
  font-size: 12.5px;
  font-weight: 600;
  line-height: 1.5;
  letter-spacing: 0;
  overflow-wrap: anywhere;
}

.meta {
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 2px 8px;
  min-width: 0;
  color: var(--muted);
  font-size: 12px;
  line-height: 1.5;
}

.time {
  font-family: var(--mono);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
  letter-spacing: 0;
  white-space: nowrap;
}

.action {
  overflow-wrap: anywhere;
}

.actor {
  margin-left: auto;
  padding-left: 8px;
  color: var(--muted);
  font-size: 12px;
  font-weight: 600;
  letter-spacing: 0;
  text-transform: uppercase;
  white-space: nowrap;
}

.event-row.selected .seq,
.event-row.selected .time {
  color: var(--action-text);
}

@media (max-width: 1110px) {
  .timeline-card {
    --timeline-scroll-max: min(46vh, 440px);
  }
}

@media (max-width: 820px) {
  .overview-track {
    margin: 0 12px 8px;
  }

  .group-title {
    padding: 12px 18px 6px;
  }

  .event-row {
    grid-template-columns: 28px minmax(0, 1fr);
    column-gap: 8px;
    min-height: 56px;
    padding: 11px 18px;
  }
}

@media (max-width: 700px) {
  .timeline-card {
    --timeline-scroll-max: min(44vh, 400px);
  }
}
</style>
