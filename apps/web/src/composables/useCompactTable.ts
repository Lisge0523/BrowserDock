import { onUnmounted, ref } from 'vue'

/** When the full set of columns no longer fits, keep actions next to the row summary. */
export function useCompactTable(width = 820) {
  const query = window.matchMedia(`(max-width: ${width}px)`)
  const compact = ref(query.matches)
  function sync() { compact.value = query.matches }
  query.addEventListener('change', sync)
  onUnmounted(() => query.removeEventListener('change', sync))
  return compact
}
