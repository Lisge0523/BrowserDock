<template>
  <svg
    class="studio-icon"
    aria-hidden="true"
    viewBox="0 0 24 24"
    width="20"
    height="20"
    fill="none"
    stroke="currentColor"
    stroke-width="1.75"
    stroke-linecap="round"
    stroke-linejoin="round"
  >
    <path :d="paths[name]" />
  </svg>
</template>
<script lang="ts">
const paths = {
  tasks: 'M10 6h11M10 12h11M10 18h11M2.5 5.8 4 7.3 7 4M3 12h2m-2 6h2',
  flow: 'm3 7 9-5 9 5-9 5zM3 12l9 5 9-5M3 17l9 5 9-5',
  monitor: 'M2.5 6a2 2 0 0 1 2-2h15a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-15a2 2 0 0 1-2-2zM3 9h18M6 6.5h.1M9 6.5h.1',
  user: 'M15.8 8a3.8 3.8 0 1 1-7.6 0 3.8 3.8 0 0 1 7.6 0M4.5 20a7.5 6 0 0 1 15 0',
  chart: 'M4 20v-7h3v7zM10.5 20V8h3v12zM17 20V3h3v17z',
  gear: 'M9.5 3h5l.6 2.4 2.3 1.3 2.3-.7 2.2 4-1.9 1.7v1.9l1.5 1.6-2.4 4-2.2-.8-2.1 1.2-.4 2.1H9.6l-.5-2.1-2-1.2-2.3.8-2.3-4 1.6-1.6v-2.2L2.4 10l2.3-4 2-1.3zM15.5 12a3.5 3.5 0 1 1-7 0 3.5 3.5 0 0 1 7 0',
  pen: 'M4 20l1.1-5.5L16.7 3a1.5 1.5 0 0 1 2.1 0L21 5.3a1.5 1.5 0 0 1 0 2.1L9.4 19zM14 6l4.5 4.5',
  book: 'M3 4h5q4 0 4 3v13q-1-2-4-2H3zM21 4h-5q-4 0-4 3v13q1-2 4-2h5z',
  cursor: 'M4 3l16 8-7 2-2 7zM14 14l6 6',
  search: 'M17 10a7 7 0 1 1-14 0 7 7 0 1 1 14 0m-2 5 6 6',
  tune: 'M3 7h4m4 0h10M3 17h10m4 0h4M11 7a2 2 0 1 1-4 0 2 2 0 0 1 4 0m6 10a2 2 0 1 1-4 0 2 2 0 0 1 4 0',
  expand: 'M9 4H4v5m11-5h5v5M4 15v5h5m11-5v5h-5',
  shrink: 'M4 9h5V4m6 0v5h5M9 20v-5H4m11 5v-5h5',
  arrow: 'M4 12h16m-6-6 6 6-6 6',
  appearance: 'M12 3a9 9 0 1 1 0 18 9 9 0 1 1 0-18M12 3v18M9 4v16M6 6v12',
  plus: 'M4 12h16M12 4v16',
}
export type StudioSymbol = keyof typeof paths
</script>
<script setup lang="ts">
defineProps<{ name: StudioSymbol }>()
</script>
<style scoped>
.studio-icon {
  flex: none;
  vertical-align: middle;
}
</style>
