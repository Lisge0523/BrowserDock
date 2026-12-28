<template>
  <svg width="38" height="38" viewBox="0 0 48 48" aria-hidden="true" class="brand-mark">
    <defs>
      <linearGradient :id="gradient" x1="0" y1="0" x2=".35" y2="1">
        <stop stop-color="#53beff" />
        <stop offset=".53" stop-color="#1682ff" />
        <stop offset="1" stop-color="#1558e1" />
      </linearGradient>
    </defs>
    <rect x="1" y="1" rx="13" width="46" height="46" :fill="'url(#' + gradient + ')'" stroke="#ffffff88" />
    <g stroke="white" stroke-width="2.65" stroke-linecap="round">
      <path d="M19 35h-5a4 4 0 0 1-4-4V15a4 4 0 0 1 4-4h20a4 4 0 0 1 4 4v9M11 18h26" fill="none" />
      <path d="m22 24 16 6-7 2-3 7Z" fill="white" stroke-linejoin="round" stroke-width="1.7" />
    </g>
  </svg>
</template>

<script setup lang="ts">
import { useId } from 'vue'
const gradient = useId()
</script>

<style scoped>
.brand-mark {
  flex: none;
  filter: drop-shadow(0 2px 3px #00458b20);
}
</style>
