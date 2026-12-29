<template>
  <svg width="38" height="38" viewBox="0 0 48 48" aria-hidden="true" class="brand-mark">
    <rect
      x="1"
      y="1"
      rx="13.5"
      width="46"
      height="46"
      fill="var(--brand-bg, #1d1d1f)"
      stroke="var(--brand-edge, rgba(0, 0, 0, 0.08))"
    />
    <g stroke="var(--brand-ink, #ffffff)" stroke-width="2.6" stroke-linecap="round">
      <path d="M19 35h-5a4 4 0 0 1-4-4V15a4 4 0 0 1 4-4h20a4 4 0 0 1 4 4v9M11 18h26" fill="none" />
      <path
        d="m22 24 16 6-7 2-3 7Z"
        fill="var(--brand-ink, #ffffff)"
        stroke-linejoin="round"
        stroke-width="1.6"
      />
    </g>
  </svg>
</template>

<script setup lang="ts">
</script>

<style scoped>
.brand-mark {
  flex: none;
  filter: none;
  --brand-bg: #1d1d1f;
  --brand-ink: #ffffff;
  --brand-edge: rgba(255, 255, 255, 0.12);
}
:global(html.dark) .brand-mark {
  --brand-bg: #f5f5f7;
  --brand-ink: #1d1d1f;
  --brand-edge: rgba(0, 0, 0, 0.1);
}
</style>
