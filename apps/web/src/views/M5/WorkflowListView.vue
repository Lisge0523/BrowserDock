<template>
  <section class="workflow-list">
    <header class="console-heading page-head">
      <div class="heading-main">
        <h1>工作流</h1>
        <p v-if="total">共 {{ total }} 个模板</p>
      </div>
      <el-button type="primary" class="create-button" @click="router.push('/workflows/new')">
        <StudioIcon class="plus" name="plus" />
        新建模板
      </el-button>
    </header>

    <div v-loading="loading" class="templates" :class="{ single: !items.length }">
      <section class="library-column" aria-label="模板列表">
        <div class="surface library">
          <el-empty v-if="!items.length && !loading" description="暂无工作流，点击新建模板开始" />
          <article v-for="row in items" :key="row.id" class="template-row" :class="{ chosen: row.id === chosen }">
            <span class="flow-symbol"><StudioIcon name="flow" /></span>
            <div class="description">
              <button
                type="button"
                class="choose-flow"
                :title="'试填模板 · ' + row.name"
                :aria-pressed="row.id === chosen"
                @click="tryTemplate(row.id)"
              >
                {{ row.name }}
              </button>
              <p>{{ row.description || '暂无描述' }}</p>
              <div class="row-meta">
                <time>{{ formatTime(row.createdAt) }}</time>
                <span v-if="row.id === chosen" class="picked-flag">试填中</span>
              </div>
            </div>
            <div class="console-actions row-actions">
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
      <aside
        v-if="items.length"
        class="surface try-panel"
        tabindex="-1"
        ref="previewPanel"
        aria-label="试填模板参数"
      >
        <div class="panel-head">
          <h2>试填模板参数</h2>
          <p>选择模板并填写参数，实时查看替换后的目标与网址。</p>
        </div>
        <el-form class="try-form" label-position="top" @submit.prevent>
          <el-form-item label="选择模板">
            <el-select v-model="chosen">
              <el-option v-for="item in items" :key="item.id" :label="item.name" :value="item.id" />
            </el-select>
          </el-form-item>
          <el-skeleton v-if="previewLoading" :rows="3" animated />
          <el-alert v-else-if="previewError" type="warning" :closable="false" title="无法读取模板" class="preview-alert">
            <el-button link @click="loadPreview()">重试</el-button>
          </el-alert>
          <template v-else-if="preview">
            <el-form-item v-for="p in preview.inputParams" :key="p.name" :label="p.name" :required="!!p.required">
              <el-input v-model="values[p.name]" :placeholder="p.default ? '默认值 ' + p.default : '输入参数值'" />
            </el-form-item>
            <WorkflowPreview
              class="try-preview"
              :goal="preview.goalTemplate"
              :url="preview.startUrlTemplate"
              :params="preview.inputParams ?? []"
              :values="values"
            />
            <small class="panel-note">试填只在本页预览，不会发起任务。</small>
          </template>
        </el-form>
      </aside>
    </div>
  </section>
</template>

<script setup lang="ts">
import StudioIcon from '@/components/StudioIcon.vue'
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
const previewPanel = ref<HTMLElement>()
function tryTemplate(id: string) {
  chosen.value = id
  if (window.matchMedia('(max-width:990px)').matches) {
    previewPanel.value?.focus({ preventScroll: true })
    previewPanel.value?.scrollIntoView({ block: 'start' })
  }
}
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
  max-width: 1220px;
  margin-inline: auto;
}
.page-head {
  align-items: center;
  margin-bottom: 24px;
}
.heading-main {
  min-width: 0;
}
.create-button {
  flex: none;
}
.plus {
  width: 17px;
  height: 17px;
  margin-right: 5px;
}
.templates {
  display: grid;
  grid-template-columns: minmax(0, 1.6fr) minmax(300px, 1fr);
  gap: 22px;
  align-items: start;
}
.templates > section {
  min-width: 0;
}
.templates.single {
  grid-template-columns: minmax(0, 1fr);
}
.library {
  padding: 10px;
}
.template-row {
  position: relative;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 14px;
  padding: 18px 16px;
  border-radius: 16px;
  transition: background-color 0.18s var(--ease-out);
}
.template-row + .template-row::before {
  content: '';
  position: absolute;
  top: 0;
  left: 70px;
  right: 16px;
  height: 1px;
  background: var(--line);
}
.template-row.chosen + .template-row::before,
.template-row + .template-row.chosen::before {
  display: none;
}
.template-row:not(.chosen):hover {
  background: var(--hover);
}
.template-row.chosen {
  background: var(--picked);
}
.flow-symbol {
  flex: none;
  display: grid;
  place-items: center;
  width: 40px;
  height: 40px;
  border-radius: 12px;
  background: var(--soft);
  color: var(--muted);
  transition:
    background-color 0.18s var(--ease-out),
    color 0.18s var(--ease-out);
}
.flow-symbol :deep(svg) {
  width: 20px;
  height: 20px;
}
.chosen .flow-symbol {
  color: var(--action-text);
}
.description {
  flex: 1 1 180px;
  min-width: 0;
  overflow-wrap: anywhere;
}
.description .choose-flow {
  display: inline-flex;
  align-items: center;
  max-width: 100%;
  min-height: 30px;
  margin: -3px 0;
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--ink);
  font: inherit;
  font-size: 16px;
  font-weight: 600;
  line-height: 1.4;
  letter-spacing: 0;
  text-align: left;
  overflow-wrap: anywhere;
  cursor: pointer;
  transition: color 0.16s var(--ease-out);
}
.description .choose-flow:hover {
  color: var(--action-text);
}
.description p {
  margin: 3px 0 0;
  color: var(--muted);
  font-size: 13px;
  line-height: 1.55;
}
.row-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 8px;
  margin-top: 8px;
}
time {
  color: var(--muted);
  font-size: 12px;
  line-height: 1.5;
  font-variant-numeric: tabular-nums;
}
.picked-flag {
  display: inline-flex;
  align-items: center;
  height: 21px;
  padding: 0 8px;
  border-radius: var(--radius-pill);
  background: var(--action-soft);
  color: var(--action-text);
  font-size: 12px;
  font-weight: 600;
  line-height: 1;
  letter-spacing: 0;
  white-space: nowrap;
}
.row-actions {
  flex: none;
  align-items: center;
  gap: 6px;
  margin-left: auto;
}
.row-actions :deep(.el-button + .el-button) {
  margin-left: 0;
}
.row-actions :deep(.el-button.is-link) {
  min-height: 34px;
  padding: 0 8px;
  font-size: 13px;
  font-weight: 600;
}
.pager {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  margin: 14px 2px 0;
}
.pager :deep(.el-pagination) {
  align-items: center;
  flex-wrap: wrap;
  column-gap: 6px;
  row-gap: 8px;
}
.pager :deep(.el-pagination__total) {
  margin: 0 0 0 6px;
}
.try-panel {
  padding: 22px 22px 20px;
  scroll-margin-top: 16px;
}
.try-panel:focus {
  outline: 0;
}
.try-panel:focus-visible {
  outline: 2px solid var(--action);
  outline-offset: 2px;
}
.panel-head {
  margin-bottom: 16px;
}
.panel-head h2 {
  margin: 0;
  color: var(--ink);
  font-size: 17px;
  font-weight: 600;
  line-height: 1.4;
  letter-spacing: 0;
}
.panel-head p {
  margin: 4px 0 0;
  color: var(--muted);
  font-size: 12.5px;
  line-height: 1.55;
}
.try-form :deep(.el-form-item) {
  margin-bottom: 14px;
}
.try-form :deep(.el-form-item__label) {
  margin-bottom: 5px;
  line-height: 1.5;
}
.try-form :deep(.el-select) {
  width: 100%;
}
.preview-alert {
  margin-bottom: 14px;
}
.try-preview {
  margin-bottom: 12px;
}
.panel-note {
  display: block;
  margin: 0;
  color: var(--muted);
  font-size: 12px;
  line-height: 1.6;
}
@media (min-width: 991px) {
  .try-panel {
    position: sticky;
    top: 24px;
    max-height: calc(100dvh - 48px);
    overflow-y: auto;
    scrollbar-width: thin;
  }
}
@media (max-width: 990px) {
  .templates {
    grid-template-columns: minmax(0, 1fr);
  }
  .try-panel {
    scroll-margin-top: 12px;
  }
}
@media (max-width: 640px) {
  .page-head {
    flex-wrap: nowrap;
    align-items: center;
    gap: 12px;
    margin-bottom: 18px;
  }
  .console-heading.page-head .create-button {
    min-height: 44px;
    padding-inline: 16px;
  }
  .templates {
    gap: 14px;
  }
  .library {
    padding: 6px;
  }
  .template-row {
    display: grid;
    grid-template-columns: 40px minmax(0, 1fr);
    align-items: start;
    gap: 2px 12px;
    padding: 14px 12px 10px;
  }
  .template-row + .template-row::before {
    left: 64px;
    right: 12px;
  }
  .flow-symbol {
    grid-column: 1;
    grid-row: 1;
    margin-top: 2px;
  }
  .description {
    grid-column: 2;
    grid-row: 1;
    flex: none;
  }
  .description .choose-flow {
    min-height: 44px;
    margin: -6px 0 -2px;
    font-size: 16px;
  }
  .row-meta {
    margin-top: 4px;
  }
  .row-actions {
    grid-column: 2;
    grid-row: 2;
    justify-content: flex-start;
    gap: 6px;
    margin: 4px 0 0 -8px;
  }
  .row-actions :deep(.el-button.is-link) {
    min-height: 44px;
  }
  .row-actions :deep(.el-button:not(.is-link)) {
    min-height: 44px;
    padding-inline: 16px;
  }
  .try-panel {
    padding: 18px 16px 16px;
    border-radius: 20px;
  }
  .try-form :deep(.el-input__wrapper),
  .try-form :deep(.el-select__wrapper) {
    min-height: 44px;
  }
  .try-form :deep(.el-button.is-link) {
    min-height: 44px;
  }
  .pager {
    justify-content: center;
    margin-top: 12px;
  }
}
</style>
