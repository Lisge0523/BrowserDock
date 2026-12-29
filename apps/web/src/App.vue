<template>
  <el-config-provider :locale="zhCn">
    <div class="console" :class="{ 'has-navigation': signedInPage, 'sidebar-folded': sidebarCollapsed, 'focused-page': focused }">
      <a v-if="signedInPage" class="skip-link" href="#main-content" @click.prevent="skipToMain">跳到主内容</a>
      <template v-if="signedInPage">
        <aside id="workspace-sidebar" class="workspace-sidebar">
          <div class="brand-line">
            <router-link to="/" class="wordmark" aria-label="Mini Browser 首页">
              <BrandMark />
              <strong>Mini Browser</strong>
            </router-link>
            <SidebarToggle />
          </div>
          <QuickJump :links="links" />
          <nav aria-label="主导航">
            <template v-for="item in links" :key="item.url">
              <p v-if="'group' in item" class="nav-group">{{ item.group }}</p>
              <router-link
                class="nav-entry"
                :to="item.url"
                :title="item.label"
                :aria-label="item.label"
                :class="{ selected: active === item.url }"
                :aria-current="active === item.url ? 'page' : undefined"
              >
                <StudioIcon :name="item.icon" />
                <span>{{ item.label }}</span>
                <small v-if="item.url === '/tasks' && active === '/tasks' && taskCount != null">
                  {{ taskCount }}
                </small>
              </router-link>
            </template>
          </nav>
          <div class="sidebar-footer">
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
            </router-link>
            <el-popover trigger="click" placement="top-start" :width="226" popper-class="appearance-popover">
              <template #reference>
                <button type="button" class="appearance-launch" title="外观设置" aria-label="外观设置">
                  <StudioIcon name="appearance" />
                </button>
              </template>
              <strong>外观</strong>
              <AppearancePicker />
            </el-popover>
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
        <nav v-if="!focused" class="phone-dock" aria-label="手机导航">
          <router-link
            v-for="item in primary"
            :key="item.url"
            :to="item.url"
            class="nav-entry"
            :class="{ selected: active === item.url }"
            :aria-current="active === item.url ? 'page' : undefined"
          >
            <StudioIcon :name="item.icon" />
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
              :aria-current="active === item.url ? 'page' : undefined"
              @click="open = false"
            >
              <StudioIcon :name="item.icon" />
              {{ item.label }}
            </router-link>
          </nav>
          <AppearancePicker />
        </el-drawer>
      </template>
      <main id="main-content" ref="pageRoot" class="console-page" tabindex="-1" :class="'route-' + String(route.name)">
        <router-view />
      </main>
    </div>
  </el-config-provider>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { MoreFilled } from '@element-plus/icons-vue'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import { request } from '@/api/client'
import { getProjectId } from '@/api/session'
import { useAppearance } from '@/composables/useAppearance'
import { useCompactTable } from '@/composables/useCompactTable'
import { sidebarCollapsed, taskCount, projectLabel, accountLabel } from '@/composables/workspace'
import QuickJump from './components/QuickJump.vue'
import StudioIcon from './components/StudioIcon.vue'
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
const focused = computed(() => phone.value &&
  ['approval', 'task-create', 'workflow-new', 'workflow-edit'].includes(String(route.name)))

// 软键盘会缩小可视区而不改变布局视口。放大浏览器时保留原生缩放与滚动。
function updateViewport() {
  const area = window.visualViewport
  const root = document.documentElement
  if (area && area.scale === 1 && area.height < window.innerHeight - 80) {
    root.style.setProperty('--visible-height', area.height + 'px')
    root.style.setProperty('--visible-top', area.offsetTop + 'px')
    root.classList.add('keyboard-visible')
  } else {
    root.style.removeProperty('--visible-height')
    root.style.removeProperty('--visible-top')
    root.classList.remove('keyboard-visible')
  }
}
onMounted(() => {
  updateViewport()
  window.visualViewport?.addEventListener('resize', updateViewport)
  window.visualViewport?.addEventListener('scroll', updateViewport)
})
onBeforeUnmount(() => {
  window.visualViewport?.removeEventListener('resize', updateViewport)
  window.visualViewport?.removeEventListener('scroll', updateViewport)
})
const pageRoot = ref<HTMLElement>()
function skipToMain() {
  const root = pageRoot.value
  if (!root) return
  root.focus({ preventScroll: true })
  window.scrollTo(0, 0)
}
const projectName = computed(() => projectLabel.value || '选择项目')
const initial = computed(() => Array.from(accountLabel.value.trim())[0]?.toUpperCase() || '我')
const links = [
  { url: '/tasks', label: '任务', icon: 'tasks', group: '工作区' },
  { url: '/workflows', label: '工作流', icon: 'flow' },
  { url: '/browsers', label: '浏览器会话', icon: 'monitor' },
  { url: '/profiles', label: '登录档案', icon: 'user', group: '管理' },
  { url: '/evaluation', label: '评测中心', icon: 'chart' },
  { url: '/settings', label: '项目设置', icon: 'gear' },
] as const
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
    pageRoot.value?.scrollTo(0, 0)
  },
  { immediate: true },
)
// 页面切换（含会话列表 ⇄ 观看态这一处同路径视图切换）后，让键盘与读屏用户从新页面标题继续。
// 同一视图内的查询参数变化（筛选、分页等）不抢焦点。
const focusContext = computed(() => {
  const live = route.name === 'browsers' && String(route.query.sessionId ?? '').trim() !== ''
  return `${route.path}|${live ? 'live' : ''}`
})
watch(
  focusContext,
  async (_, from) => {
    if (!from) return
    await nextTick()
    const root = pageRoot.value
    if (!root) return
    const heading = root.querySelector<HTMLElement>('h1')
    if (heading) {
      heading.setAttribute('tabindex', '-1')
      heading.focus({ preventScroll: true })
    } else {
      root.focus({ preventScroll: true })
    }
  },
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
