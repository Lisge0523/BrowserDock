<template>
  <button
    type="button"
    class="sidebar-toggle"
    aria-controls="workspace-sidebar"
    :aria-expanded="!sidebarCollapsed"
    :title="label"
    :aria-label="label"
    @click="sidebarCollapsed = !sidebarCollapsed"
  >
    <svg
      width="20"
      height="20"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      stroke-width="1.7"
      stroke-linecap="round"
      aria-hidden="true"
    >
      <rect x="2" y="4" width="20" height="16" rx="3" />
      <path d="M9 4v16M5.5 8h.1m-.1 4h.1m-.1 4h.1" />
    </svg>
  </button>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { sidebarCollapsed } from '@/composables/workspace'
const label = computed(() => (sidebarCollapsed.value ? '展开侧栏' : '收起侧栏'))
</script>

<style scoped>
.sidebar-toggle {
  display: grid;
  place-items: center;
  flex: none;
  color: var(--muted);
  width: 30px;
  height: 30px;
  border: 0;
  border-radius: 9px;
  background: none;
  cursor: pointer;
  padding: 0;
  transition:
    background-color 0.16s ease,
    color 0.16s ease;
}
.sidebar-toggle:hover {
  background: var(--hover);
  color: var(--ink);
}
@media (max-width: 700px) {
  .sidebar-toggle {
    display: none;
  }
}
</style>
