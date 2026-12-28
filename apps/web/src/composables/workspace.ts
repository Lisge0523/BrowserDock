import { ref } from 'vue'

// 只共享界面显示值。凭据和实际项目选择仍由 api/session.ts 管理。
export const sidebarCollapsed = ref(false)
export const projectLabel = ref('')
export const accountLabel = ref('')
export const taskCount = ref<number | null>(null)
