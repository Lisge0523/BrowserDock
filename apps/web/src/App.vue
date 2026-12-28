<template>
  <el-config-provider :locale="zhCn">
    <div class="console" :class="{ 'has-navigation': signedInPage, 'sidebar-folded': sidebarCollapsed }">
      <template v-if="signedInPage">
        <aside id="workspace-sidebar" class="workspace-sidebar">
          <router-link to="/" class="wordmark" aria-label="Mini Browser 首页">
            <BrandMark />
            <strong>Mini Browser</strong>
          </router-link>
          <nav aria-label="主导航">
            <template v-for="item in links" :key="item.url">
              <p v-if="item.group" class="nav-group">{{ item.group }}</p>
              <router-link
                class="nav-entry"
                :to="item.url"
                :title="item.label"
                :aria-label="item.label"
                :class="{ selected: active === item.url }"
              >
                <el-icon><component :is="item.icon" /></el-icon>
                <span>{{ item.label }}</span>
                <small v-if="item.url === '/tasks' && active === '/tasks' && taskCount != null">
                  {{ taskCount }}
                </small>
              </router-link>
            </template>
          </nav>
          <div class="sidebar-footer">
            <SidebarToggle v-if="route.name !== 'home' && route.name !== 'tasks'" />
            <AppearancePicker />
            <router-link
              class="project-link"
              to="/settings"
              :aria-label="'项目设置 ' + projectName"
              :title="projectName"
            >
              <span class="avatar">{{ initial }}</span>
              <span class="account">
                <strong>{{ accountLabel || '我的账号' }}</strong>
                <small>{{ projectName }}</small>
              </span>
              <el-icon><ArrowDown /></el-icon>
            </router-link>
          </div>
        </aside>
        <header class="phone-head">
          <router-link to="/" class="wordmark">
            <BrandMark />
            <strong>Mini Browser</strong>
          </router-link>
          <router-link class="phone-project" to="/settings" :aria-label="'项目设置 ' + projectName">
            <span>{{ projectName }}</span>
            <span class="avatar">{{ initial }}</span>
          </router-link>
        </header>
        <nav class="phone-dock" aria-label="手机导航">
          <router-link
            v-for="item in primary"
            :key="item.url"
            :to="item.url"
            class="nav-entry"
            :class="{ selected: active === item.url }"
          >
            <el-icon><component :is="item.icon" /></el-icon>
            {{ item.label }}
          </router-link>
          <button
            type="button"
            aria-haspopup="dialog"
            :aria-expanded="open"
            class="nav-entry"
            :class="{ selected: secondary.some((item) => item.url === active) }"
            @click="open = true"
          >
            <el-icon><MoreFilled /></el-icon>
            更多
          </button>
        </nav>
        <el-drawer
          v-model="open"
          title="更多"
          direction="btt"
          size="auto"
          append-to-body
          class="more-sheet"
          destroy-on-close
        >
          <nav aria-label="更多功能">
            <router-link
              v-for="item in secondary"
              :key="item.url"
              :to="item.url"
              class="nav-entry"
              :class="{ selected: active === item.url }"
              @click="open = false"
            >
              <el-icon><component :is="item.icon" /></el-icon>
              {{ item.label }}
            </router-link>
          </nav>
          <AppearancePicker />
        </el-drawer>
      </template>
      <main class="console-page" :class="'route-' + String(route.name)">
        <router-view />
      </main>
    </div>
  </el-config-provider>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ArrowDown, Files, DataAnalysis, List, MoreFilled, Monitor, Setting, User } from '@element-plus/icons-vue'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import { request } from '@/api/client'
import { getProjectId } from '@/api/session'
import { useAppearance } from '@/composables/useAppearance'
import { useCompactTable } from '@/composables/useCompactTable'
import { sidebarCollapsed, taskCount, projectLabel, accountLabel } from '@/composables/workspace'
import SidebarToggle from './components/SidebarToggle.vue'
import BrandMark from './components/BrandMark.vue'
import AppearancePicker from './components/AppearancePicker.vue'
import './console.css'
import './navigation.css'
import './views/M3/run.css'

useAppearance()
const route = useRoute()
const signedInPage = computed(() => !!route.name && route.name !== 'login')
const open = ref(false)
const phone = useCompactTable(700)
const projectName = computed(() => projectLabel.value || '选择项目')
const initial = computed(() => Array.from(accountLabel.value.trim())[0]?.toUpperCase() || '我')
const links = [
  { url: '/tasks', label: '任务', icon: List, group: '工作区' },
  { url: '/workflows', label: '工作流', icon: Files },
  { url: '/browsers', label: '浏览器会话', icon: Monitor },
  { url: '/profiles', label: '登录档案', icon: User, group: '管理' },
  { url: '/evaluation', label: '评测中心', icon: DataAnalysis },
  { url: '/settings', label: '项目设置', icon: Setting },
]
const primary = links.slice(0, 3)
const secondary = links.slice(3)
const active = computed(() =>
  route.path === '/' ? '/tasks' : links.find((item) => route.path.startsWith(item.url))?.url,
)
watch(phone, () => {
  open.value = false
})
watch(
  () => route.fullPath,
  () => {
    open.value = false
    document.title =
      (links.find((item) => item.url === route.path)?.label || route.meta.title || '控制台') + ' · Mini Browser'
    window.scrollTo(0, 0)
  },
  { immediate: true },
)

// 设置页已有账号和项目请求，直接同步其结果，切换账号时清空旧的展示值。
watch(
  () => (signedInPage.value ? (route.name === 'settings' ? 'settings' : 'workspace') : 'guest'),
  async (page, _, onCleanup) => {
    if (page === 'guest') {
      projectLabel.value = ''
      accountLabel.value = ''
      return
    }
    if (page === 'settings') return
    const id = getProjectId()
    const controller = new AbortController()
    const { signal } = controller
    onCleanup(() => controller.abort())
    const lookups: Promise<void>[] = []
    if (!accountLabel.value)
      lookups.push(
        request<{ displayName?: string | null; email: string }>('/auth/me', { signal }).then((user) => {
          if (!signal.aborted) accountLabel.value = user.displayName?.trim() || user.email || ''
        }),
      )
    if (id)
      lookups.push(
        request<{ items: { id: string; name: string }[] }>('/projects', { signal }).then(({ items }) => {
          if (!signal.aborted) projectLabel.value = items.find((p) => p.id === id)?.name || ''
        }),
      )
    // 侧栏展示信息缺失时仍允许使用各业务页面。
    await Promise.allSettled(lookups)
  },
  { immediate: true },
)
</script>
