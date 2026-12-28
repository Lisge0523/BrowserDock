<template>
  <section class="workflow-list">
    <header class="console-heading">
      <h1>工作流</h1>
      <el-button type="primary" @click="router.push('/workflows/new')">新建模板</el-button>
    </header>

    <div v-loading="loading" class="templates" :class="{ single: !items.length }">
      <section>
        <div class="surface library">
          <el-empty v-if="!items.length && !loading" description="暂无工作流，点击新建模板开始" />
          <article v-for="row in items" :key="row.id" class="template-row" :class="{ chosen: row.id === chosen }">
            <span class="flow-symbol">
              <el-icon><Files /></el-icon>
            </span>
            <div class="description">
              <strong>{{ row.name }}</strong>
              <p>{{ row.description || '暂无描述' }}</p>
              <time>{{ formatTime(row.createdAt) }}</time>
            </div>
            <div class="console-actions">
              <el-button link type="primary" @click="router.push(`/workflows/${row.id}`)">运行与历史</el-button>
              <el-button size="small" @click="router.push(`/workflows/${row.id}/edit`)">编辑</el-button>
            </div>
          </article>
        </div>
        <div v-if="total" class="pager">
          <el-pagination
            layout="prev, pager, next, total"
            :total="total"
            :page-size="size"
            :current-page="page + 1"
            @current-change="onPageChange"
          />
        </div>
      </section>
      <aside v-if="items.length" class="surface">
        <h2>试填模板参数</h2>
        <el-form label-position="top" @submit.prevent>
          <el-form-item label="选择模板">
            <el-select v-model="chosen">
              <el-option v-for="item in items" :key="item.id" :label="item.name" :value="item.id" />
            </el-select>
          </el-form-item>
          <el-skeleton v-if="previewLoading" :rows="3" animated />
          <el-alert v-else-if="previewError" type="warning" :closable="false" title="无法读取模板">
            <el-button link @click="loadPreview()">重试</el-button>
          </el-alert>
          <template v-else-if="preview">
            <el-form-item v-for="p in preview.inputParams" :key="p.name" :label="p.name" :required="!!p.required">
              <el-input v-model="values[p.name]" :placeholder="p.default ? '默认值 ' + p.default : '输入参数值'" />
            </el-form-item>
            <WorkflowPreview
              :goal="preview.goalTemplate"
              :url="preview.startUrlTemplate"
              :params="preview.inputParams ?? []"
              :values="values"
            />
            <small>试填只在本页预览，不会发起任务。</small>
          </template>
        </el-form>
      </aside>
    </div>
  </section>
</template>

<script setup lang="ts">
import { Files } from '@element-plus/icons-vue'
import WorkflowPreview from './WorkflowPreview.vue'

import { onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import type { Workflow, WorkflowSummary } from '@contracts/types'
import { getWorkflow, listWorkflows } from '@/api/workflows'
import { ApiError } from '@/api/client'
import { formatTime } from './format'

const router = useRouter()
const loading = ref(false)
const items = ref<WorkflowSummary[]>([])
const page = ref(0)
const size = ref(20)
const total = ref(0)

const chosen = ref('')
const preview = ref<Workflow>()
const previewLoading = ref(false)
const previewError = ref(false)
const values = ref<Record<string, string>>({})
let seq = 0
async function loadPreview() {
  const request = ++seq
  preview.value = undefined
  previewError.value = false
  previewLoading.value = !!chosen.value
  if (!chosen.value) return
  try {
    const detail = await getWorkflow(chosen.value)
    if (request !== seq) return
    values.value = Object.fromEntries((detail.inputParams ?? []).map((p) => [p.name, p.default ?? '']))
    preview.value = detail
  } catch {
    if (request === seq) previewError.value = true
  } finally {
    if (request === seq) previewLoading.value = false
  }
}
watch(chosen, loadPreview)

async function load() {
  loading.value = true
  try {
    const result = await listWorkflows(page.value, size.value)
    items.value = result.items
    chosen.value = result.items[0]?.id ?? ''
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
</script>

<style scoped>
.workflow-list {
  max-width: 1350px;
  margin: auto;
}
.templates {
  display: grid;
  grid-template-columns: minmax(0, 1.6fr) minmax(309px, 1fr);
  gap: 22px;
  align-items: start;
}
.templates > section {
  min-width: 0;
}
.templates.single {
  grid-template-columns: 1fr;
}
.library {
  padding: 8px;
}
.template-row {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 21px 16px;
  flex-wrap: wrap;
  position: relative;
}
.template-row + .template-row::before {
  content: '';
  height: 1px;
  position: absolute;
  top: 0;
  left: 70px;
  right: 15px;
  background: var(--line);
}
.flow-symbol {
  height: 38px;
  width: 38px;
  display: grid;
  place-items: center;
  border-radius: 50%;
  background: var(--soft);
  font-size: 20px;
  color: var(--muted);
}
.chosen .flow-symbol {
  background: var(--picked);
  color: var(--el-color-primary);
}
.description {
  flex: 1 1 170px;
  overflow-wrap: anywhere;
}
.description strong {
  font-size: 16px;
}
.description p {
  margin: 4px 0;
  color: var(--muted);
}
time,
small {
  font-size: 12px;
  color: var(--muted);
}
h2 {
  font-size: 18px;
  margin: 0 0 18px;
}
.pager {
  display: flex;
  justify-content: flex-end;
  margin: 14px 0;
}
@media (max-width: 990px) {
  .templates {
    grid-template-columns: minmax(0, 1fr);
  }
}
@media (max-width: 640px) {
  .template-row {
    padding: 15px 9px;
    align-items: start;
    gap: 10px;
  }
  .description {
    flex-basis: calc(100% - 50px);
  }
  .template-row .console-actions {
    margin-left: 48px;
  }
}
</style>
