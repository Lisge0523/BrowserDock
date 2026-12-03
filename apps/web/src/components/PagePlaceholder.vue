<template>
  <div class="placeholder">
    <el-card shadow="never">
      <template #header>
        <div class="card-header">
          <span>{{ title }}</span>
          <el-tag size="small" :type="owner ? 'info' : 'warning'">
            {{ owner || '未认领' }}
          </el-tag>
        </div>
      </template>
      <el-empty :description="`${title} · 一期骨架占位，待模块负责人实现`">
        <el-button type="primary" plain @click="showBoundary = !showBoundary">
          {{ showBoundary ? '收起边界' : '查看边界' }}
        </el-button>
      </el-empty>
      <el-alert
        v-if="showBoundary"
        :title="`${title} 的模块边界`"
        type="info"
        :closable="false"
        show-icon
      >
        <template #default>
          本页归属 {{ owner || '待认领模块' }}。验收与"明确不做"清单见
          <code>01-调研与方案/Mini Browser Use Agent 调研与实施方案.md 第 4、5 章</code>。
          不要跨模块改别人的页面逻辑，跨模块调用一律走第 7 章契约。
        </template>
      </el-alert>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { ref } from 'vue'

defineProps<{ title: string; owner?: string }>()
const showBoundary = ref(false)
</script>

<style scoped>
.card-header { display: flex; justify-content: space-between; align-items: center; }
code { background: #f4f4f5; padding: 1px 4px; border-radius: 3px; }
</style>
