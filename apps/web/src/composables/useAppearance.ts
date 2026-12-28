import { onBeforeUnmount, ref, watch } from 'vue'

export type Appearance = 'light' | 'dark' | 'auto'
const storageKey = 'mb.appearance'
function readPreference(): Appearance {
  try {
    const value = localStorage.getItem(storageKey)
    if (value === 'light' || value === 'dark') return value
  } catch { /* 受限浏览器仍可在本次会话中切换。 */ }
  return 'auto'
}

export const appearance = ref<Appearance>(readPreference())

// 只在 App 挂载一次。弹窗和消息由 Element Plus 传送到 body，因而也需继承主题。
export function useAppearance() {
  const system = window.matchMedia('(prefers-color-scheme: dark)')
  function update() {
    const value = appearance.value
    document.documentElement.classList.toggle('dark', value === 'dark' || (value === 'auto' && system.matches))
  }
  update()
  watch(appearance, value => {
    update()
    try { localStorage.setItem(storageKey, value) } catch { /* 保留内存中的选择。 */ }
  })
  system.addEventListener('change', update)
  onBeforeUnmount(() => system.removeEventListener('change', update))
}
