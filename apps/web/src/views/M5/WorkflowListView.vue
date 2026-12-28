<template>
  <section class="workflow-list">
    <header class="console-heading">
      <h1>工作流</h1>
      <el-button type="primary" @click="router.push('/workflows/new')">新建模板</el-button>
    </header>
    <el-table :show-header="!compact" v-loading="loading" :data="items" empty-text="暂无工作流，点击新建模板开始">
      <template v-if="!compact">
        <el-table-column prop="name" label="名称" min-width="160" />
        <el-table-column prop="description" label="描述" min-width="220" show-overflow-tooltip>
          <template #default="{ row }">{{ row.description || '—' }}</template>
        </el-table-column>
        <el-table-column label="创建时间" width="180">
          <template #default="{ row }">{{ formatTime(row.createdAt) }}</template>
        </el-table-column>
      </template>
      <el-table-column label="操作" :width="compact ? undefined : 180">
        <template #default="{ row }">
          <div v-if="compact" class="row-summary">
            <strong>{{ row.name }}</strong>
            <span>{{ row.description || '暂无描述' }}</span>
            <span>{{ formatTime(row.createdAt) }}</span>
          </div>
          <el-button link type="primary" @click="router.push(`/workflows/${row.id}`)">运行与历史</el-button>
          <el-button link @click="router.push(`/workflows/${row.id}/edit`)">编辑</el-button>
        </template>
      </el-table-column>
    </el-table>

    <div class="pager">
      <el-pagination
        layout="prev, pager, next, total"
        :total="total"
        :page-size="size"
        :current-page="page + 1"
        @current-change="onPageChange"
      />
    </div>
  </section>
</template>

<script setup lang="ts">
import { useCompactTable } from '@/composables/useCompactTable'

import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import type { WorkflowSummary } from '@contracts/types'
import { listWorkflows } from '@/api/workflows'
import { ApiError } from '@/api/client'
import { formatTime } from './format'

const router = useRouter()
const loading = ref(false)
const items = ref<WorkflowSummary[]>([])
const page = ref(0)
const size = ref(20)
const total = ref(0)

async function load() {
  loading.value = true
  try {
    const result = await listWorkflows(page.value, size.value)
    items.value = result.items
    total.value = result.total
  } catch (err) {
    ElMessage.error(err instanceof ApiError ? err.message : '加载模板列表失败')
  } finally {
    loading.value = false
  }
}

function onPageChange(next: number) {
  page.value = next - 1
  load()
}

onMounted(load)
const compact = useCompactTable(820)
</script>

<style scoped>
.card-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 12px;
}
</style>
