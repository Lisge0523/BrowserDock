<template>
  <el-container class="app-shell">
    <el-header class="app-header">
      <div class="brand" @click="router.push('/')">Mini Browser Use Agent</div>
      <el-tag v-if="route.meta.module" size="small" type="info">
        {{ route.meta.module }}
      </el-tag>
      <div class="spacer" />
      <span class="hint">一期骨架 · 页面占位</span>
    </el-header>
    <el-main class="app-main">
      <router-view />
    </el-main>
  </el-container>
</template>

<script setup lang="ts">
import { useRoute, useRouter } from 'vue-router'

const route = useRoute()
const router = useRouter()
</script>

<style>
html, body, #app { margin: 0; height: 100%; }
.app-shell { height: 100%; }
.app-header {
  display: flex; align-items: center; gap: 12px;
  background: #fff; border-bottom: 1px solid #e5e7eb;
}
.brand { font-weight: 600; cursor: pointer; }
.spacer { flex: 1; }
.hint { color: #909399; font-size: 12px; }
.app-main { background: #f5f7fa; padding: 20px; }
</style>
