<template>
  <section v-loading="loading" class="workflow-edit">
    <div class="workflow-scroll">
      <header class="console-heading page-head">
        <div class="heading-main">
          <h1>{{ isEdit ? '编辑工作流模板' : '新建工作流模板' }}</h1>
          <p>设定任务目标、起始网址与运行参数，保存后即可试填和运行。</p>
        </div>
        <router-link class="back-link" to="/workflows">返回工作流</router-link>
      </header>

      <el-form :model="form" label-position="top" @submit.prevent>
        <div class="editor">
          <section class="surface editor-main" aria-label="模板内容">
            <div class="form-section">
              <div class="section-head">
                <h2>基本信息</h2>
                <p>用于在工作流列表里识别与选择这个模板。</p>
              </div>
              <el-form-item label="名称" required>
                <el-input v-model="form.name" maxlength="128" show-word-limit placeholder="例如，整理图书价格" />
              </el-form-item>
              <el-form-item label="描述">
                <el-input v-model="form.description" type="textarea" :rows="2" maxlength="512" show-word-limit />
              </el-form-item>
            </div>

            <div class="form-section">
              <div class="section-head">
                <h2>任务内容</h2>
              </div>
              <el-form-item label="任务目标模板" required>
                <el-input
                  v-model="form.goalTemplate"
                  type="textarea"
                  :rows="3"
                  placeholder="在 {site} 搜索 {keyword}，把前 3 条结果记下来"
                />
                <div class="hint">
                  用
                  <code>{参数名}</code>
                  做占位符，运行前在服务端替换成实际值。
                </div>
              </el-form-item>
              <el-form-item label="起始网址模板" required>
                <el-input v-model="form.startUrlTemplate" placeholder="https://example.com/search?q={keyword}" />
              </el-form-item>
            </div>

            <div class="form-section">
              <div class="section-head">
                <h2>输入参数</h2>
                <p>把常用的值抽成参数，运行时再填写；目标或网址里用 <code>{参数名}</code> 引用。</p>
              </div>
              <el-form-item label="参数定义">
                <div class="params">
                  <div v-if="!form.inputParams.length" class="params-empty">
                    还没有参数。添加后可在任务目标或起始网址中用 <code>{参数名}</code> 引用。
                  </div>
                  <div v-if="form.inputParams.length" class="param-head" aria-hidden="true">
                    <span>参数名</span>
                    <span>类型</span>
                    <span>默认值</span>
                    <span>必填</span>
                    <span></span>
                  </div>
                  <div v-for="(p, i) in form.inputParams" :key="i" class="param-row">
                    <el-input v-model="p.name" class="param-name" aria-label="参数名" placeholder="参数名" />
                    <el-select v-model="p.type" class="param-type" aria-label="参数类型">
                      <el-option label="string" value="string" />
                      <el-option label="number" value="number" />
                      <el-option label="boolean" value="boolean" />
                    </el-select>
                    <el-input v-model="p.default" class="param-default" aria-label="默认值" placeholder="默认值（可空）" />
                    <el-checkbox v-model="p.required" class="param-required">必填</el-checkbox>
                    <el-button link type="danger" class="param-remove" @click="form.inputParams.splice(i, 1)">删除</el-button>
                  </div>
                  <el-button link type="primary" class="add-param" @click="addParam">+ 添加参数</el-button>
                </div>
              </el-form-item>
            </div>
          </section>

          <aside class="surface editor-side" aria-label="预览与运行设置">
            <h2 class="side-title">预览与运行设置</h2>
            <WorkflowPreview :goal="form.goalTemplate" :url="form.startUrlTemplate" :params="form.inputParams" />
            <div class="side-fields">
              <el-form-item label="登录档案">
                <el-select
                  v-model="profileKey"
                  class="field-full"
                  :loading="profilesLoading"
                  clearable
                  filterable
                  placeholder="匿名访问"
                >
                  <el-option v-for="opt in profileOptions" :key="opt.key" :label="opt.label" :value="opt.key" />
                </el-select>
                <div class="hint">保存时会绑定档案当前版本。档案更新后请重新选择。</div>
              </el-form-item>

              <el-form-item label="输出格式">
                <el-input v-model="form.outputFormat" placeholder="例如：返回 JSON 数组，字段 title/url" />
              </el-form-item>

              <el-form-item label="默认上限">
                <div class="limits">
                  <span>步骤</span>
                  <el-input-number v-model="form.maxSteps" :min="1" :max="60" />
                  <span>时长（秒）</span>
                  <el-input-number v-model="form.deadlineSeconds" :min="60" :max="3600" />
                  <span>Token 预算</span>
                  <el-input-number v-model="form.budgetTokens" :min="10000" :max="2000000" :step="10000" />
                </div>
              </el-form-item>
            </div>
          </aside>
        </div>
      </el-form>
    </div>
    <footer class="action-bar" aria-label="保存操作">
      <el-button class="cancel-button" @click="router.back()">取消</el-button>
      <el-button type="primary" class="save-button" :loading="saving" @click="save">保存</el-button>
    </footer>
  </section>
</template>

<script setup lang="ts">
import WorkflowPreview from './WorkflowPreview.vue'
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import type { ProfileMeta, WorkflowInputParam, WorkflowUpsertRequest } from '@contracts/types'
import { createWorkflow, getWorkflow, listProfiles, updateWorkflow } from '@/api/workflows'
import { ApiError } from '@/api/client'

const route = useRoute()
const router = useRouter()

const id = computed(() => (route.params.id as string | undefined) ?? '')
const isEdit = computed(() => id.value !== '')
const loading = ref(false)
const saving = ref(false)

const form = ref<WorkflowUpsertRequest & { inputParams: WorkflowInputParam[] }>({
  name: '',
  description: '',
  goalTemplate: '',
  startUrlTemplate: '',
  inputParams: [],
  profileId: undefined,
  profileVersion: undefined,
  outputFormat: '',
  maxSteps: 30,
  deadlineSeconds: 600,
  budgetTokens: 200000,
})

function addParam() {
  form.value.inputParams.push({ name: '', type: 'string', default: undefined, required: false })
}

// ---- Profile 下拉：值取 id + 当前版本，成对写进表单 ----

const profiles = ref<ProfileMeta[]>([])
const profilesLoading = ref(false)

function optionKey(p: ProfileMeta) {
  return `${p.profileId}@${p.currentVersion}`
}

const profileKey = computed({
  get: () =>
    form.value.profileId && form.value.profileVersion
      ? `${form.value.profileId}@${form.value.profileVersion}`
      : '',
  set: (key: string) => {
    if (!key) {
      form.value.profileId = undefined
      form.value.profileVersion = undefined
      return
    }
    const hit = profiles.value.find(p => optionKey(p) === key)
    if (hit) {
      form.value.profileId = hit.profileId
      form.value.profileVersion = hit.currentVersion
    }
  },
})

const profileOptions = computed(() => {
  const options = profiles.value.map(p => ({
    key: optionKey(p),
    label: `${p.name}（${p.profileId} · v${p.currentVersion}）`,
  }))
  // 编辑旧模板时，库里存的版本可能已被新版本取代：列表里没有这一项，
  // 补一个提示项，让用户看见「当前存的是哪个版本」并知道需要重选。
  const currentKey = profileKey.value
  if (currentKey && !options.some(o => o.key === currentKey)) {
    options.unshift({
      key: currentKey,
      label: `已失效：${form.value.profileId} · v${form.value.profileVersion}（请重新选择）`,
    })
  }
  return options
})

async function loadProfiles() {
  profilesLoading.value = true
  try {
    profiles.value = (await listProfiles()).items ?? []
  } catch (err) {
    ElMessage.warning(
      err instanceof ApiError ? `Profile 列表加载失败：${err.message}` : 'Profile 列表加载失败，本次可先不绑定',
    )
  } finally {
    profilesLoading.value = false
  }
}

async function load() {
  if (!isEdit.value) {
    return
  }
  loading.value = true
  try {
    const w = await getWorkflow(id.value)
    form.value = {
      name: w.name,
      description: w.description ?? '',
      goalTemplate: w.goalTemplate,
      startUrlTemplate: w.startUrlTemplate,
      inputParams: (w.inputParams ?? []).map(p => ({ ...p })),
      profileId: w.profileId ?? undefined,
      profileVersion: w.profileVersion ?? undefined,
      outputFormat: w.outputFormat ?? '',
      maxSteps: w.maxSteps,
      deadlineSeconds: w.deadlineSeconds,
      budgetTokens: w.budgetTokens,
    }
  } catch (err) {
    ElMessage.error(err instanceof ApiError ? err.message : '加载模板失败')
  } finally {
    loading.value = false
  }
}

async function save() {
  saving.value = true
  try {
    const body: WorkflowUpsertRequest = {
      ...form.value,
      // 空串统一转 null，交给服务端按「可选字段」处理
      description: form.value.description || undefined,
      outputFormat: form.value.outputFormat || undefined,
      profileId: form.value.profileId || undefined,
      profileVersion: form.value.profileVersion || undefined,
      inputParams: form.value.inputParams.map(p => ({
        name: p.name,
        type: p.type ?? 'string',
        default: p.default || undefined,
        required: Boolean(p.required),
      })),
    }
    const saved = isEdit.value
      ? await updateWorkflow(id.value, body)
      : await createWorkflow(body)
    ElMessage.success('已保存')
    router.push(`/workflows/${saved.id}`)
  } catch (err) {
    ElMessage.error(err instanceof ApiError ? err.message : '保存失败')
  } finally {
    saving.value = false
  }
}

onMounted(() => {
  loadProfiles()
  load()
})
</script>

<style scoped>
.workflow-edit {
  max-width: 1160px;
  margin-inline: auto;
}
.page-head {
  align-items: flex-start;
}
.heading-main {
  min-width: 0;
  flex: 1 1 260px;
}
.back-link {
  flex: none;
  display: inline-flex;
  align-items: center;
  min-height: 40px;
  margin-top: 4px;
  padding: 0 16px;
  border-radius: var(--radius-pill);
  background: var(--paper);
  box-shadow: 0 0 0 1px var(--line);
  color: var(--ink);
  font-size: 13.5px;
  font-weight: 600;
  line-height: 1;
  text-decoration: none;
  white-space: nowrap;
  transition:
    background-color 0.16s var(--ease-out),
    box-shadow 0.16s var(--ease-out);
}
.back-link:hover {
  background: var(--soft);
  box-shadow: 0 0 0 1px var(--line-strong);
  color: var(--ink);
}
.editor {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 320px;
  gap: 24px;
  align-items: start;
}
.editor > * {
  min-width: 0;
}
.editor-main {
  padding: 26px 28px;
}
.editor-side {
  padding: 20px;
  border-radius: var(--radius-lg);
  background: var(--soft);
  box-shadow: none;
}
.editor-side :deep(.workflow-preview) {
  background: var(--paper);
  box-shadow: inset 0 0 0 1px var(--line);
}
.form-section + .form-section {
  margin-top: 24px;
  padding-top: 24px;
  border-top: 1px solid var(--line);
}
.section-head {
  margin-bottom: 14px;
}
.section-head h2 {
  margin: 0;
  color: var(--ink);
  font-size: 16px;
  font-weight: 600;
  line-height: 1.4;
  letter-spacing: 0;
}
.section-head p {
  margin: 4px 0 0;
  color: var(--muted);
  font-size: 12.5px;
  line-height: 1.6;
}
.editor :deep(.el-form-item) {
  margin-bottom: 16px;
}
.form-section > :deep(.el-form-item:last-child),
.side-fields > :deep(.el-form-item:last-child) {
  margin-bottom: 0;
}
.hint {
  width: 100%;
  margin-top: 6px;
  color: var(--muted);
  font-size: 12.5px;
  line-height: 1.6;
}
.hint code,
.section-head code,
.params-empty code {
  padding: 1px 5px;
  border-radius: 6px;
  background: var(--soft);
  color: var(--ink);
  font-family: var(--mono);
  font-size: 12px;
}
.params {
  width: 100%;
  min-width: 0;
}
.param-head {
  display: grid;
  grid-template-columns: minmax(0, 1.05fr) 104px minmax(0, 1.15fr) auto 44px;
  align-items: center;
  gap: 8px 10px;
  padding: 0 0 7px;
  border-bottom: 1px solid var(--line);
  color: var(--muted);
  font-size: 12px;
  font-weight: 500;
  line-height: 1.5;
}
.params-empty {
  margin-bottom: 8px;
  padding: 11px 14px;
  border: 1px solid var(--line);
  border-radius: 12px;
  background: var(--alt);
  color: var(--muted);
  font-size: 12.5px;
  line-height: 1.6;
}
.param-row {
  display: grid;
  grid-template-columns: minmax(0, 1.05fr) 104px minmax(0, 1.15fr) auto 44px;
  align-items: center;
  gap: 8px 10px;
  padding: 10px 0;
}
.param-row + .param-row {
  border-top: 1px solid var(--line);
}
.param-row :deep(.el-input),
.param-row :deep(.el-select) {
  width: 100%;
}
.param-row :deep(.el-input-number) {
  max-width: 100%;
}
.param-required {
  height: 38px;
  margin-right: 0;
}
.param-remove {
  justify-self: end;
  min-height: 32px;
  padding: 0 4px;
  font-size: 13px;
}
.add-param {
  margin-top: 8px;
  min-height: 34px;
  padding: 0 8px;
  font-size: 13px;
  font-weight: 600;
}
.side-title {
  margin: 0 0 12px;
  color: var(--ink);
  font-size: 15px;
  font-weight: 600;
  line-height: 1.4;
  letter-spacing: 0;
}
.side-fields {
  margin-top: 18px;
  padding-top: 18px;
  border-top: 1px solid var(--line);
}
.editor-side :deep(.el-form-item__label) {
  margin-bottom: 6px;
  line-height: 1.5;
}
.editor-side :deep(.el-select) {
  width: 100%;
}
.limits {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(104px, 152px);
  gap: 10px 12px;
  align-items: center;
  width: 100%;
}
.limits > span {
  color: var(--muted);
  font-size: 13px;
  line-height: 1.4;
}
.limits :deep(.el-input-number) {
  width: 100%;
}
.action-bar {
  position: sticky;
  bottom: 16px;
  z-index: 6;
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 8px;
  width: fit-content;
  margin: 22px 0 0 auto;
  padding: 8px;
  border-radius: var(--radius-pill);
  background: var(--paper);
  background: color-mix(in srgb, var(--paper) 92%, transparent);
  -webkit-backdrop-filter: saturate(180%) blur(20px);
  backdrop-filter: saturate(180%) blur(20px);
  box-shadow: var(--rim);
  scroll-margin-bottom: 96px;
}
.action-bar :deep(.el-button + .el-button) {
  margin-left: 0;
}
.action-bar :deep(.el-button:not(.is-link, .is-text)) {
  min-height: 40px;
  padding-inline: 22px;
}
@media (max-width: 1220px) {
  .editor {
    grid-template-columns: minmax(0, 1fr);
    gap: 18px;
  }
}
@media (max-width: 700px) {
  .page-head {
    align-items: flex-start;
    gap: 8px 12px;
    margin-bottom: 18px;
  }
  .heading-main {
    flex: 1 1 100%;
  }
  .back-link {
    min-height: 44px;
    margin-top: 0;
  }
  .editor {
    gap: 14px;
  }
  .editor-main {
    padding: 20px 18px;
  }
  .editor-side {
    padding: 18px 16px;
  }
  .form-section + .form-section {
    margin-top: 20px;
    padding-top: 20px;
  }
  .section-head h2 {
    font-size: 15.5px;
  }
  .editor :deep(.el-form-item) {
    margin-bottom: 14px;
  }
  .action-bar {
    bottom: 8px;
    width: 100%;
    margin-top: 20px;
    padding: 7px;
    gap: 7px;
    border-radius: 26px;
  }
  .action-bar :deep(.el-button:not(.is-link, .is-text)) {
    flex: 1 1 0;
    min-height: 46px;
    padding-inline: 12px;
  }
  .action-bar .save-button {
    flex: 1.45 1 0;
  }
}
@media (max-width: 640px) {
  .param-head {
    display: none;
  }
  .param-row {
    grid-template-columns: minmax(0, 1.15fr) minmax(0, 1fr);
    gap: 8px;
    padding: 12px 0;
  }
  .param-row :deep(.el-input__wrapper),
  .param-row :deep(.el-select__wrapper) {
    min-height: 44px;
  }
  .param-required {
    grid-column: 2;
    min-height: 44px;
    height: auto;
  }
  .param-remove {
    grid-column: 1 / -1;
    justify-self: end;
    min-height: 44px;
    padding: 0 8px;
  }
  .add-param {
    min-height: 44px;
  }
  .limits {
    grid-template-columns: minmax(0, 1fr) 152px;
    gap: 10px 8px;
  }
}
.workflow-scroll { display: contents; }
@media (max-width: 700px) {
  .workflow-edit { display: flex; flex-direction: column; height: 100%; padding-bottom: env(safe-area-inset-bottom); }
  .workflow-scroll { display: block; overflow: auto; scroll-padding-block: 24px; padding: 16px 2px; }
  .action-bar { position: static; flex: none; margin: 6px 0; border-radius: 16px; }
}
</style>
