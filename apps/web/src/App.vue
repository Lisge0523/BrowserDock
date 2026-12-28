<template>
  <el-config-provider :locale="zhCn">
    <div class="console" @keydown.esc="open = false">
      <header v-if="route.name !== 'login'" class="console-bar">
        <button class="menu-toggle" aria-label="切换导航" :aria-expanded="open" @click="open = !open">
          <el-icon><Menu /></el-icon>
        </button>
        <router-link to="/" class="wordmark" @click="open = false">
          <BrandMark />
          Mini Browser
        </router-link>
        <nav :class="{ expanded: open }" aria-label="主导航">
          <router-link
            v-for="link in links"
            :key="link.url"
            :to="link.url"
            :class="{
              active:
                link.modules.includes(String(route.meta.module)) &&
                (!link.match || route.path.startsWith(link.match)),
            }"
            @click="open = false"
          >
            <el-icon><component :is="link.icon" /></el-icon>
            {{ link.label }}
          </router-link>
        </nav>
        <router-link class="project-link" to="/settings" aria-label="项目设置" @click="open = false">
          <el-icon><Folder /></el-icon>
          <span :title="projectName">{{ projectName }}</span>
          <el-icon><Setting /></el-icon>
        </router-link>
      </header>
      <button v-if="open" class="menu-shade" aria-label="关闭导航" @click="open = false" />
      <main class="console-page" :class="'route-' + String(route.name)">
        <router-view />
      </main>
    </div>
  </el-config-provider>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { Collection, DataAnalysis, Folder, List, Menu, Monitor, Setting, User } from '@element-plus/icons-vue'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import { request } from '@/api/client'
import { getProjectId } from '@/api/session'
import BrandMark from './components/BrandMark.vue'
import './console.css'
import './views/M3/run.css'

const route = useRoute()
const open = ref(false)
const projectName = ref('项目设置')
const links = [
  { url: '/tasks', modules: ['M3', 'M4'], label: '任务', icon: List },
  { url: '/workflows', modules: ['M5'], label: '工作流', icon: Collection },
  { url: '/browsers', modules: ['M2'], label: '浏览器会话', icon: Monitor },
  { url: '/profiles', modules: ['M6'], match: '/profiles', label: '登录档案', icon: User },
  { url: '/evaluation', modules: ['M6'], match: '/evaluation', label: '评测', icon: DataAnalysis },
]

watch(
  () => route.fullPath,
  () => {
    open.value = false
    document.title = (route.meta.title || '控制台') + ' · Mini Browser'
    window.scrollTo(0, 0)
  },
  { immediate: true },
)

// 设置页负责切换项目。离开后再读取当前项目，导航本身不写会话。
watch(
  () => {
    if (!route.name || route.name === 'login' || route.name === 'settings') return null
    return getProjectId()
  },
  async (id, _, onCleanup) => {
    projectName.value = id ? '当前项目' : '项目设置'
    if (!id) return
    const controller = new AbortController()
    onCleanup(() => controller.abort())
    try {
      const { items } = await request<{ items: { id: string; name: string }[] }>('/projects', {
        signal: controller.signal,
      })
      if (!controller.signal.aborted) projectName.value = items.find((p) => p.id === id)?.name || '项目设置'
    } catch {
      if (!controller.signal.aborted) projectName.value = '项目设置'
    }
  },
  { immediate: true },
)
</script>
