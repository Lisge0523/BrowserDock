<template>
  <div class="task-create-page">
    <header class="console-heading">
      <div class="console-actions">
        <el-button :icon="ArrowLeft" text aria-label="返回任务列表" @click="goBack" />
        <h1>新建任务</h1>
      </div>
      <el-button :disabled="submitting" :icon="Notebook" @click="openCases">从案例填入</el-button>
    </header>
    <el-dialog v-model="casePicker" title="案例库" width="520px">
      <el-skeleton v-if="casesLoading" :rows="3" animated />
      <el-alert v-else-if="casesError" :title="casesError" type="warning" :closable="false" />
      <p v-else-if="!cases.length">暂无可用案例，可关闭此窗口后自由填写。</p>
      <CaseCard v-for="c in cases" :key="c.caseId" :case-item="c" @select="chooseCase" />
    </el-dialog>
    <div v-if="casesLoading && !casePicker" class="case-banner case-banner--loading">正在加载案例信息…</div>
    <el-alert
      v-else-if="casesError && !casePicker"
      type="error"
      :closable="false"
      show-icon
      :title="`案例信息加载失败：${casesError}`"
      class="case-banner-alert"
    >
      <template #default>
        <div class="alert-actions">
          <el-button size="small" @click="loadCases(Boolean(queryCaseId))">重试</el-button>
          <span class="alert-tip">也可以不依赖案例，直接填写目标与起始网址。</span>
        </div>
      </template>
    </el-alert>
    <el-alert
      v-else-if="caseNotFound"
      type="warning"
      :closable="false"
      show-icon
      :title="`未找到案例「${queryCaseId}」（可能已停用或被删除），已按自由创建处理`"
      class="case-banner-alert"
    />

    <div class="edit-layout">
      <section>
        <div class="form-item">
          <label class="form-label" for="m3-create-title">
            任务名称
            <span class="optional">（可选）</span>
          </label>
          <el-input
            id="m3-create-title"
            v-model="form.title"
            placeholder="留空时取目标前 40 字"
            maxlength="100"
            show-word-limit
            clearable
            :disabled="submitting"
          />
          <div v-if="titleError" class="field-error">{{ titleError }}</div>
        </div>

        <div class="form-item">
          <label class="form-label" for="m3-create-url">
            起始网址
            <span class="required">*</span>
          </label>
          <el-input
            id="m3-create-url"
            v-model="form.startUrl"
            placeholder="https://example.com"
            clearable
            :disabled="submitting"
            @keyup.enter="submit"
          />
          <div v-if="startUrlError" class="field-error" role="alert">{{ startUrlError }}</div>
        </div>
        <!-- 案例参数 -->
        <div v-if="activeCase && activeCase.params && activeCase.params.length > 0" class="form-item">
          <CaseParamForm
            :model-value="paramValues"
            :params="activeCase.params"
            :disabled="submitting"
            @update:model-value="onParamValuesChange"
          />
          <div v-if="paramError" class="field-error">{{ paramError }}</div>
          <div v-if="templateDirtyHint" class="template-hint">
            <span>当前目标文案与按参数默认生成的结果不同，未自动覆盖。</span>
            <el-button size="small" text type="primary" :disabled="submitting" @click="regenerateGoal">
              用当前参数重新生成目标
            </el-button>
          </div>
        </div>

        <div class="form-item">
          <label class="form-label" for="m3-create-goal">
            任务目标
            <span class="required">*</span>
          </label>
          <div id="m3-create-goal">
            <GoalInput
              v-model="form.goal"
              placeholder="说明希望浏览器完成的操作和返回的结果"
              :rows="4"
              :maxlength="GOAL_MAX_LENGTH"
              :disabled="submitting"
              @submit="submit"
            />
          </div>
          <div v-if="goalError" class="field-error">{{ goalError }}</div>
        </div>
      </section>
      <aside>
        <h2>运行设置</h2>
        <div class="form-label">登录档案</div>
        <el-alert
          v-if="profileNotice"
          type="warning"
          :closable="false"
          show-icon
          :title="profileNotice"
          class="profile-prefill-alert"
        />
        <ProfileSelector
          v-model="profileChoice"
          :profiles="profiles"
          :loading="profilesLoading"
          :load-error="profilesError"
          :disabled="submitting"
          :external-errors="profileErrors"
          @refresh="loadProfiles"
        />

        <LimitForm v-model="limits" :disabled="submitting" :external-errors="limitErrors" />
        <section class="submit-bar">
          <el-alert
            v-if="submitError"
            type="error"
            :closable="false"
            show-icon
            :title="submitError"
            class="submit-alert"
          >
            <template v-if="submitErrorHint" #default>
              <div class="submit-alert-hint">{{ submitErrorHint }}</div>
            </template>
          </el-alert>
          <el-alert
            v-else-if="attempted && hasErrors"
            type="warning"
            :closable="false"
            show-icon
            title="请先修正表单中标红的问题，再提交任务"
            class="submit-alert"
          />
          <div class="submit-actions">
            <div class="submit-buttons">
              <el-button :disabled="submitting" @click="goBack">取消</el-button>
              <el-button
                type="primary"
                :icon="VideoPlay"
                :loading="submitting"
                :disabled="submitting"
                @click="submit"
              >
                {{ submitting ? '正在提交…' : '开始运行' }}
              </el-button>
            </div>
          </div>
        </section>
      </aside>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ElMessageBox } from 'element-plus'
import { ArrowLeft, Notebook, VideoPlay } from '@element-plus/icons-vue'
import CaseCard from './components/CaseCard.vue'
import { nextTick, computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import type { CaseItem, ProfileMeta, RunTaskRequest } from '@contracts/types'
import { asApiError, isAbortError } from '@/api/m3/http'
import { listCases } from '@/api/m3/cases'
import { createRun } from '@/api/m3/runs'
import { listProfiles } from '@/api/m3/profiles'
import { useProject } from '@/composables/m3/useProject'
import GoalInput from './components/GoalInput.vue'
import CaseParamForm from './components/CaseParamForm.vue'
import LimitForm from './components/LimitForm.vue'
import ProfileSelector from './components/ProfileSelector.vue'
import {
  buildLimitPayload,
  defaultLimitForm,
  validateLimitForm,
  withLimits,
  type LimitFormErrors,
  type LimitFormValue,
} from './limitForm'
import {
  buildProfilePayload,
  emptyProfileChoice,
  resolveProfilePrefill,
  validateProfileSelection,
  type ProfileChoice,
  type ProfileErrors,
} from './profileSelection'
import { renderGoalTemplate } from './presentation'
import { apiErrorMessage } from './errorMessages'
import { GOAL_MAX_LENGTH, goalFromTaskCreateHash } from './createFlow'

interface ParsedQuery {
  caseId: string
  goal: string
  startUrl: string
  title: string
  profileId: string
  profileVersion: string
  flatParams: Record<string, string>
  jsonParams: Record<string, string>
}

interface FormErrors {
  title: string
  goal: string
  startUrl: string
}

const route = useRoute()
const router = useRouter()
const { projectId } = useProject()

function queryString(value: unknown): string {
  if (Array.isArray(value)) {
    const first = value.find((v) => typeof v === 'string')
    return typeof first === 'string' ? first : ''
  }
  return typeof value === 'string' ? value : ''
}

function parseQuery(): ParsedQuery {
  const q = route.query ?? {}
  const flatParams: Record<string, string> = {}
  const reserved = ['caseId', 'goal', 'params', 'startUrl', 'title', 'profileId', 'profileVersion']
  for (const [key, value] of Object.entries(q)) {
    if (reserved.includes(key)) continue
    const text = queryString(value)
    if (text !== '') flatParams[key] = text
  }
  const jsonParams: Record<string, string> = {}
  const rawParams = queryString(q.params)
  if (rawParams) {
    try {
      const parsed: unknown = JSON.parse(rawParams)
      if (parsed !== null && typeof parsed === 'object' && !Array.isArray(parsed)) {
        for (const [key, value] of Object.entries(parsed as Record<string, unknown>)) {
          if (value !== null && value !== undefined) jsonParams[key] = String(value)
        }
      }
    } catch {
      /* params 不是合法 JSON 时忽略，参数仍可手工填写 */
    }
  }
  return {
    caseId: queryString(q.caseId).trim(),
    goal: queryString(q.goal) || goalFromTaskCreateHash(route.hash),
    startUrl: queryString(q.startUrl).trim(),
    title: queryString(q.title),
    profileId: queryString(q.profileId).trim(),
    profileVersion: queryString(q.profileVersion).trim(),
    flatParams,
    jsonParams,
  }
}

const submitting = ref(false)
const attempted = ref(false)
const submitError = ref('')
const submitErrorHint = ref('')

// 案例
const cases = ref<CaseItem[]>([])
const casesLoaded = ref(false)
const casesLoading = ref(false)
const casesError = ref('')
const queryCaseId = ref('')
const activeCase = ref<CaseItem | null>(null)
const caseNotFound = computed(() => casesLoaded.value && queryCaseId.value !== '' && activeCase.value === null)
let casesController: AbortController | null = null
let casesSeq = 0

// 表单
const form = reactive({ title: '', goal: '', startUrl: '' })
const paramValues = ref<Record<string, string>>({})
const limits = ref<LimitFormValue>(defaultLimitForm())
const profileChoice = ref<ProfileChoice>(emptyProfileChoice())
const profileNotice = ref('')
let lastAutoGoal = ''
const templateDirtyHint = ref(false)
let prefillPending = false
let lastAppliedProfileKey = ''

// Profile 列表（复用 M6 profiles 接口；X-Project-Id 由 request 自动注入）
const profiles = ref<ProfileMeta[]>([])
const profilesLoaded = ref(false)
const profilesLoading = ref(false)
const profilesError = ref('')
let profilesSeq = 0

function resetTemplateState(): void {
  lastAutoGoal = ''
  templateDirtyHint.value = false
}

function profileChoiceKey(choice: ProfileChoice): string {
  if (choice.mode === 'none') return 'none'
  return `${choice.mode}|${choice.profileId}|${choice.profileVersion ?? ''}`
}

/** 程序内更新 profileChoice 时同步记录 key，避免被 watcher 误判为「用户手动改选」。 */
function setProfileChoice(choice: ProfileChoice): void {
  lastAppliedProfileKey = profileChoiceKey(choice)
  profileChoice.value = choice
}

/**
 * 用 query 里的 profileId/profileVersion 预填 Profile：
 * - 列表尚未加载/加载失败：先按原 ID+版本预填（pending），加载成功后 reconcile；
 * - 原 Profile 已删除、版本已变化或状态不可用：回退匿名并给出可见提示（不抛错、不阻止填写）。
 */
function applyProfilePrefill(parsed: ParsedQuery): void {
  profileNotice.value = ''
  const items = profilesLoaded.value && !profilesError.value ? profiles.value : null
  const result = resolveProfilePrefill(parsed.profileId, parsed.profileVersion, items)
  prefillPending = result.pending
  setProfileChoice(result.choice)
  profileNotice.value = result.notice
  if (result.pending && !profilesLoading.value) {
    if (profilesError.value) {
      // 列表已经加载失败：无法确认原 Profile 是否可用，回退匿名并提示，避免保留一个无法提交的选中值。
      fallbackPrefillWhenProfilesUnavailable(parsed)
    } else {
      void loadProfiles()
    }
  }
}

/** Profile 列表不可用（未选项目/加载失败）时回退匿名并给出可见提示，不阻断创建页其它输入。 */
function fallbackPrefillWhenProfilesUnavailable(parsed: ParsedQuery): void {
  prefillPending = false
  setProfileChoice(emptyProfileChoice())
  const id = parsed.profileId || '（缺少 Profile ID）'
  const version = parsed.profileVersion ? `v${parsed.profileVersion}` : '（缺少版本）'
  profileNotice.value = `Profile 列表加载失败，无法确认原任务使用的 Profile（${id} · ${version}）是否仍可用，已回退为匿名模式；可重试加载后重新选择。`
}

/** Profile 列表加载成功后校正待确认的预填（原 Profile 是否仍存在/版本/状态可用）。 */
function reconcileProfilePrefill(): void {
  if (!prefillPending) return
  const parsed = parseQuery()
  const result = resolveProfilePrefill(parsed.profileId, parsed.profileVersion, profiles.value)
  prefillPending = result.pending
  setProfileChoice(result.choice)
  profileNotice.value = result.notice
}

function applyQueryToForm(): void {
  const parsed = parseQuery()
  queryCaseId.value = parsed.caseId
  const found: CaseItem | null = parsed.caseId ? cases.value.find((c) => c.caseId === parsed.caseId) ?? null : null
  activeCase.value = found

  resetTemplateState()
  form.title = parsed.title.slice(0, 100)
  attempted.value = false
  submitError.value = ''
  submitErrorHint.value = ''
  paramValues.value = {}
  limits.value = defaultLimitForm()
  profileNotice.value = ''
  prefillPending = false
  setProfileChoice(emptyProfileChoice())

  if (found) {
    const vals: Record<string, string> = {}
    for (const p of found.params ?? []) {
      const fromQuery = parsed.flatParams[p.key] ?? parsed.jsonParams[p.key]
      vals[p.key] = fromQuery !== undefined ? fromQuery : p.defaultValue ?? ''
    }
    paramValues.value = vals
    form.startUrl = parsed.startUrl || found.startUrl || ''
    const generated = renderGoalTemplate(found.goalTemplate || '', vals)
    if (parsed.goal.trim()) {
      form.goal = parsed.goal
      lastAutoGoal = generated
      templateDirtyHint.value = generated !== '' && form.goal !== generated
    } else {
      form.goal = generated
      lastAutoGoal = generated
    }
  } else {
    form.startUrl = parsed.startUrl
    form.goal = parsed.goal
  }
  applyProfilePrefill(parsed)
}

async function loadCases(apply: boolean): Promise<void> {
  const mySeq = ++casesSeq
  casesController?.abort()
  const abort = new AbortController()
  casesController = abort
  casesLoading.value = true
  casesError.value = ''
  try {
    const res = await listCases(abort.signal)
    if (mySeq !== casesSeq) return
    cases.value = Array.isArray(res?.items) ? res.items : []
    casesLoaded.value = true
  } catch (err) {
    if (isAbortError(err) || mySeq !== casesSeq) return
    casesLoaded.value = true
    casesError.value = apiErrorMessage(err, '案例加载失败，请稍后重试')
  } finally {
    if (mySeq === casesSeq) {
      casesLoading.value = false
      if (apply) applyQueryToForm()
    }
  }
}

async function loadProfiles(): Promise<void> {
  const pid = projectId.value.trim()
  if (!pid) {
    profilesError.value = '尚未选择项目，无法加载 Profile 列表；可以改用「手填 ID + 版本」'
    if (prefillPending) fallbackPrefillWhenProfilesUnavailable(parseQuery())
    return
  }
  const mySeq = ++profilesSeq
  profilesLoading.value = true
  profilesError.value = ''
  try {
    const res = await listProfiles()
    if (mySeq !== profilesSeq) return
    profiles.value = Array.isArray(res?.items) ? res.items : []
    profilesLoaded.value = true
    reconcileProfilePrefill()
  } catch (err) {
    if (mySeq !== profilesSeq) return
    // 401 已由请求层处理。迟到的旧会话响应也不能清空当前的 Profile 选择。
    if (asApiError(err)?.status === 401) return
    profilesError.value = apiErrorMessage(err, 'Profile 列表加载失败，请稍后重试')
    if (prefillPending) fallbackPrefillWhenProfilesUnavailable(parseQuery())
  } finally {
    if (mySeq === profilesSeq) profilesLoading.value = false
  }
}

function regenerateGoal(): void {
  const c = activeCase.value
  if (!c) return
  const generated = renderGoalTemplate(c.goalTemplate || '', paramValues.value)
  form.goal = generated
  lastAutoGoal = generated
  templateDirtyHint.value = false
}

function onParamValuesChange(next: Record<string, string>): void {
  paramValues.value = next
  const c = activeCase.value
  if (!c) return
  const generated = renderGoalTemplate(c.goalTemplate || '', next)
  const goalText = form.goal.trim()
  // 目标为空或仍是上一次模板生成的内容时，跟随参数自动更新；用户手动改过则不覆盖
  if (goalText === '' || form.goal === lastAutoGoal) {
    form.goal = generated
    lastAutoGoal = generated
    templateDirtyHint.value = false
  } else {
    templateDirtyHint.value = generated !== form.goal
  }
}

// ---------------------------------------------------------------------------
// 校验（attempted 之后实时展示）
// ---------------------------------------------------------------------------

function isValidHttpUrl(raw: string): boolean {
  if (!raw) return false
  try {
    const u = new URL(raw)
    return u.protocol === 'http:' || u.protocol === 'https:'
  } catch {
    return false
  }
}

const titleError = computed(() => {
  if (!attempted.value) return ''
  if (form.title.length > 100) return '任务标题不能超过 100 个字符'
  return ''
})

const goalError = computed(() => {
  if (!attempted.value) return ''
  const g = form.goal.trim()
  if (!g) return '请填写任务目标'
  if (g.length > GOAL_MAX_LENGTH) return `任务目标不能超过 ${GOAL_MAX_LENGTH} 个字符`
  if (/\{\{[^{}]*\}\}/.test(g)) return '目标中还有未替换的参数占位符，请补全下方参数或直接修改目标文案'
  return ''
})

const startUrlError = computed(() => {
  if (!attempted.value) return ''
  const raw = form.startUrl.trim()
  if (!raw) return '请填写开始地址'
  if (!isValidHttpUrl(raw)) return '开始地址必须是 http:// 或 https:// 开头的完整网址'
  return ''
})

const paramError = computed(() => {
  if (!attempted.value) return ''
  const c = activeCase.value
  if (!c || !c.params) return ''
  for (const p of c.params) {
    const value = (paramValues.value[p.key] ?? '').trim()
    if (p.required && !value) return `请填写案例参数「${p.label || p.key}」`
    if (value && p.type === 'select' && p.options && p.options.length > 0 && !p.options.includes(value)) {
      return `案例参数「${p.label || p.key}」的取值不在可选项内，请重新选择`
    }
  }
  return ''
})

const limitErrors = computed<LimitFormErrors>(() => (attempted.value ? validateLimitForm(limits.value) : {}))

const profileErrors = computed<ProfileErrors>(() => {
  if (!attempted.value) return {}
  const items = profileChoice.value.mode === 'select' && profilesLoaded.value ? profiles.value : null
  return validateProfileSelection(profileChoice.value, items)
})

const hasErrors = computed(
  () =>
    Boolean(titleError.value || goalError.value || startUrlError.value || paramError.value) ||
    Object.keys(limitErrors.value).length > 0 ||
    Object.keys(profileErrors.value).length > 0,
)

function errorSummary(err: unknown): { message: string; hint: string } {
  const apiErr = asApiError(err)
  const message = apiErrorMessage(err, '提交失败，请稍后重试')
  const status = apiErr?.status ?? 0
  const code = apiErr?.code ?? ''
  if (status === 429) {
    return { message, hint: '服务繁忙或排队已满，请稍后重试；已填写的内容不会丢失。' }
  }
  if (status === 403) {
    return { message, hint: '请确认当前账号在所选项目中有创建任务的权限，或切换到有权限的项目。' }
  }
  if (status === 400) {
    const profileCodes = ['profile-version-invalid', 'profile-not-found', 'profile-deleted', 'profile-ref-invalid']
    if (profileCodes.includes(code)) {
      return { message, hint: '请重新选择或手填可用的 Profile（ID 与版本）后再提交。' }
    }
    return { message, hint: '请对照上方字段检查填写内容后重试。' }
  }
  if (status === 409) {
    return { message, hint: '任务状态可能已变化，请返回任务列表刷新后重试。' }
  }
  if (status === 401) {
    return { message, hint: '登录状态已失效，已清理登录信息并跳转登录页；重新登录后可返回本页重新填写并提交。' }
  }
  return { message, hint: '' }
}

async function submit(): Promise<void> {
  if (submitting.value) return
  attempted.value = true
  submitError.value = ''
  submitErrorHint.value = ''
  if (hasErrors.value) {
    await nextTick()
    document.querySelector('.task-create-page :is(.field-error,.profile-error,.limit-error)')?.scrollIntoView({ block: 'center' })
    return
  }

  const limitPayload = buildLimitPayload(limits.value)
  if (!limitPayload) return
  const profileItems = profileChoice.value.mode === 'select' && profilesLoaded.value ? profiles.value : null
  const profilePayload = buildProfilePayload(profileChoice.value, profileItems)

  const titleTrim = form.title.trim()
  const payload: RunTaskRequest = {
    goal: form.goal.trim(),
    startUrl: form.startUrl.trim(),
    ...(titleTrim ? { title: titleTrim } : {}),
    ...(activeCase.value ? { caseId: activeCase.value.caseId } : {}),
    ...(profilePayload ? { profileId: profilePayload.profileId, profileVersion: profilePayload.profileVersion } : {}),
    ...withLimits(limitPayload),
    source: 'MANUAL',
  }

  submitting.value = true
  try {
    const res = await createRun(payload)
    if (!res || !res.taskId) {
      submitError.value = '提交成功但服务端未返回 taskId，请到任务列表查看'
      return
    }
    await router.replace({ name: 'task-detail', params: { id: res.taskId } })
  } catch (err) {
    const info = errorSummary(err)
    submitError.value = info.message
    submitErrorHint.value = info.hint
    const apiErr = asApiError(err)
    if (apiErr?.status === 404) {
      submitErrorHint.value = '请确认所选案例或 Profile 仍然存在，或返回任务列表刷新后重试。'
    }
  } finally {
    submitting.value = false
  }
}

const casePicker = ref(false)
async function openCases() {
  casePicker.value = true
  if (!casesLoaded.value || casesError.value) await loadCases(false)
}
async function chooseCase(item: CaseItem) {
  if (form.goal.trim() || form.startUrl.trim() || form.title.trim() || profileChoice.value.mode !== 'none' || JSON.stringify(limits.value) !== JSON.stringify(defaultLimitForm())) {
    try {
      await ElMessageBox.confirm('新案例会替换当前任务内容和运行设置。', '替换当前草稿？', {
        confirmButtonText: '替换', cancelButtonText: '保留草稿',
      })
    } catch { return }
  }
  casePicker.value = false
  const to = { name: 'task-create', query: { caseId: item.caseId } }
  if (route.fullPath === router.resolve(to).fullPath) applyQueryToForm()
  else await router.push(to)
}

function goBack(): void {
  void router.push({ name: 'tasks' })
}

watch(
  () => profileChoice.value.mode,
  (mode) => {
    if (mode === 'select' && !profilesLoaded.value && !profilesLoading.value && !profilesError.value) {
      void loadProfiles()
    }
  },
)

watch(
  form,
  () => {
    if (submitError.value) {
      submitError.value = ''
      submitErrorHint.value = ''
    }
  },
  { deep: true },
)

watch(
  profileChoice,
  () => {
    const key = profileChoiceKey(profileChoice.value)
    if (key !== lastAppliedProfileKey) {
      // 用户手动改了 Profile 选择：停止用原任务 Profile 校正，并收起回退提示。
      lastAppliedProfileKey = key
      prefillPending = false
      profileNotice.value = ''
    }
    if (submitError.value) {
      submitError.value = ''
      submitErrorHint.value = ''
    }
  },
  { deep: true },
)

watch(
  () => route.fullPath,
  () => {
    if (submitting.value) return
    // 自由创建无需请求案例。切换路由时取消在途请求，避免迟到的模板覆盖输入。
    if (!queryString(route.query.caseId).trim()) {
      casesSeq += 1
      casesController?.abort()
      casesLoading.value = false
      casesError.value = ''
      applyQueryToForm()
    } else if (casesLoaded.value && !casesError.value) {
      applyQueryToForm()
    } else {
      void loadCases(true)
    }
  },
  { immediate: true },
)

onBeforeUnmount(() => {
  casesSeq += 1
  profilesSeq += 1
  casesController?.abort()
  casesController = null
})
</script>

<style scoped>
.task-create-page {
  max-width: 1150px;
  margin: auto;
  padding: 0 var(--gutter);
}
.console-heading {
  min-height: 76px;
  border-bottom: 1px solid var(--line);
}
.edit-layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 365px;
  gap: 46px;
  padding: 4px 0 32px;
}
.edit-layout > * {
  min-width: 0;
}
aside {
  border-left: 1px solid var(--line);
  padding-left: 28px;
}
h2 {
  margin: 0 0 18px;
  font-size: 17px;
}
.form-item {
  margin-bottom: 19px;
}
.form-label {
  display: block;
  margin-bottom: 8px;
  font-weight: 500;
}
.optional,
.template-hint,
.case-banner {
  font-size: 13px;
  color: var(--muted);
}
.required,
.field-error {
  color: var(--el-color-danger);
  font-size: 13px;
}
.submit-buttons {
  display: flex;
}
.submit-buttons button {
  height: 42px;
}
.submit-buttons .el-button--primary {
  flex: 1;
}
.el-alert,
.submit-bar {
  margin: 12px 0;
}
.submit-bar {
  position: sticky;
  bottom: 0;
  background: white;
  padding-block: 10px;
  z-index: 3;
}
.task-create-page :deep(.case-param-grid) {
  display: flex;
  flex-wrap: wrap;
  gap: 14px;
}
.task-create-page :deep(.case-param-item) {
  display: flex;
  align-items: center;
  flex-direction: row;
  gap: 12px;
  margin: 0;
}
.task-create-page :deep(.case-param-item .el-form-item__label) {
  margin: 0;
}
.task-create-page :deep(.case-param-item .el-form-item__content) {
  min-width: 120px;
}
.task-create-page :deep(.param-key) {
  display: none;
}
.task-create-page :deep(.el-input-number) {
  max-width: 100%;
}
@media (max-width: 860px) {
  .edit-layout {
    display: block;
    padding-bottom: 100px;
  }
  aside {
    padding: 18px 0 0;
    border: 0;
    border-top: 1px solid var(--line);
  }
  .submit-bar {
    position: fixed;
    inset: auto 0 0;
    border-top: 1px solid var(--line);
    padding: 12px var(--gutter) calc(12px + env(safe-area-inset-bottom));
    margin: 0;
  }
  .task-create-page :deep(input),
  .task-create-page :deep(textarea) {
    scroll-margin-bottom: 110px;
  }
  .console-heading .el-button {
    padding-inline: 8px;
  }
}
</style>
