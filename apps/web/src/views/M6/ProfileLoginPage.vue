<template>
  <div class="profile-login-page">
    <header class="console-heading">
      <div>
        <h1>更新登录档案</h1>
        <p v-if="profile">{{ profile.name }} · v{{ profile.currentVersion }}</p>
      </div>
      <el-button class="back-btn" @click="goBack">返回档案列表</el-button>
    </header>
    <el-alert
      v-if="!hasProject"
      title="请先在项目设置中选择当前项目，再更新登录档案。"
      type="info"
      :closable="false"
      show-icon
      class="notice"
    />

    <template v-else>
      <el-alert v-if="errorText" :title="errorText" type="error" :closable="false" show-icon class="notice" />

      <section v-if="profile" class="profile-strip surface" aria-label="档案摘要">
        <span class="profile-avatar" aria-hidden="true"><StudioIcon name="user" /></span>
        <dl class="profile-facts">
          <div class="fact fact-name">
            <dt>名称</dt>
            <dd>{{ profile.name }}</dd>
          </div>
          <div class="fact fact-site">
            <dt>站点</dt>
            <dd>{{ profile.site || '-' }}</dd>
          </div>
          <div class="fact fact-status">
            <dt>状态</dt>
            <dd>
              <el-tag :type="statusInfo(profile.status).type" size="small">
                {{ statusInfo(profile.status).label }}
              </el-tag>
            </dd>
          </div>
          <div class="fact fact-version">
            <dt>版本</dt>
            <dd>v{{ profile.currentVersion }}</dd>
          </div>
        </dl>
      </section>

      <section class="wizard surface" aria-label="登录向导">
        <div class="wizard-head">
          <div class="wizard-intro">
            <h2>登录向导</h2>
            <p>创建会话后，接管浏览器完成登录，再导出并保存登录态。每次会话只能导出一次。保存失败时请重试保存。</p>
          </div>
          <span class="progress-pill" :class="{ 'is-done': allDone }" role="status" aria-live="polite">
            <span class="progress-text">{{ progressText }}</span>
            <span class="progress-bars" aria-hidden="true">
              <i v-for="n in 4" :key="n" :class="{ 'is-on': n <= activeStep }" />
            </span>
          </span>
        </div>

        <ol class="steps" aria-label="更新登录档案步骤">
          <li class="step" :class="'is-' + step1State" :aria-current="step1State === 'current' ? 'step' : undefined">
            <div class="step-rail" aria-hidden="true">
              <span class="step-dot">{{ step1State === 'done' ? '✓' : '1' }}</span>
            </div>
            <div class="step-content">
              <div class="step-head">
                <h3 class="step-title"><span class="sr-only">步骤 1：</span>目标站点</h3>
                <span class="step-state">{{ STATE_LABEL[step1State] }}</span>
              </div>
              <el-form label-position="top" class="step-form" @submit.prevent>
                <el-form-item label="目标站点" class="target-field">
                  <el-input
                    v-model="loginUrl"
                    :disabled="hasSession || creating"
                    placeholder="例如 https://example.com 或 example.com"
                    clearable
                  />
                  <div class="form-hint">会话创建后无法更改起始站点。支持单点登录跨域跳转。</div>
                </el-form-item>
                <div class="step-actions">
                  <el-button
                    :type="!hasSession ? 'primary' : 'default'"
                    :loading="creating"
                    :disabled="!profile || hasSession || loadingProfile"
                    @click="startLoginSession"
                  >
                    创建登录会话
                  </el-button>
                  <el-button :disabled="!hasSession || !canStop" :loading="stopping" @click="stopLoginSession">
                    {{ saved ? '停止会话' : '取消并停止会话' }}
                  </el-button>
                </div>
              </el-form>
            </div>
          </li>

          <li class="step" :class="'is-' + step2State" :aria-current="step2State === 'current' ? 'step' : undefined">
            <div class="step-rail" aria-hidden="true">
              <span class="step-dot">{{ step2State === 'done' ? '✓' : '2' }}</span>
            </div>
            <div class="step-content">
              <div class="step-head">
                <h3 class="step-title"><span class="sr-only">步骤 2：</span>接管浏览器并完成登录</h3>
                <span class="step-state">{{ STATE_LABEL[step2State] }}</span>
              </div>
              <p v-if="!hasSession" class="step-empty">
                <span class="empty-icon" aria-hidden="true"><StudioIcon name="monitor" /></span>
                <span>创建会话后，浏览器画面会出现在这里。</span>
              </p>
              <template v-if="hasSession">
                <el-alert
                  v-if="loginModeNote"
                  :title="loginModeNote"
                  type="info"
                  :closable="false"
                  show-icon
                  class="inline-note"
                />
                <div class="session-state" :class="'is-' + sessionTone" role="status">
                  <span class="session-pulse" aria-hidden="true"></span>
                  <div class="session-state-copy">
                    <strong class="session-state-title">{{ sessionStateLabel }}</strong>
                    <span class="session-state-desc">{{ sessionDescription }}</span>
                    <code class="session-id">登录会话 {{ sessionId }}</code>
                  </div>
                </div>
                <div v-if="!stageReady" v-loading="true" class="waiting">正在启动浏览器会话…</div>
                <div v-else class="stage-wrap">
                  <SessionStage
                    :session-id="sessionId"
                    :project-id="projectId"
                    :auto-connect="true"
                  />
                </div>
              </template>
            </div>
          </li>

          <li class="step" :class="'is-' + step3State" :aria-current="step3State === 'current' ? 'step' : undefined">
            <div class="step-rail" aria-hidden="true">
              <span class="step-dot">{{ step3State === 'done' ? '✓' : '3' }}</span>
            </div>
            <div class="step-content">
              <div class="step-head">
                <h3 class="step-title"><span class="sr-only">步骤 3：</span>登录态</h3>
                <span class="step-state">{{ STATE_LABEL[step3State] }}</span>
              </div>
              <div class="step-actions">
                <el-button
                  :type="canExport ? 'primary' : 'default'"
                  :loading="exporting"
                  :disabled="!canExport"
                  @click="exportLoginState"
                >
                  {{ exported ? '已导出' : '导出登录态' }}
                </el-button>
                <el-button
                  :type="canSave ? 'primary' : 'default'"
                  :loading="saving"
                  :disabled="!canSave"
                  @click="saveLoginState"
                >
                  {{ saveFailed ? '重试保存登录态' : '保存登录态' }}
                </el-button>
              </div>
              <p class="form-hint" :class="{ 'is-saved': saved, 'is-ready': exported && !saved }" role="status">
                <template v-if="saved">已保存到 v{{ profile?.currentVersion }}</template>
                <template v-else-if="exported">已导出，请点击「保存登录态」</template>
                <template v-else>接管浏览器后可导出</template>
              </p>
            </div>
          </li>

          <li
            class="step"
            :class="'is-' + step4State"
            :aria-current="step4State === 'current' ? 'step' : undefined"
          >
            <div class="step-rail" aria-hidden="true">
              <span class="step-dot">{{ step4State === 'done' ? '✓' : step4State === 'attention' ? '!' : '4' }}</span>
            </div>
            <div class="step-content">
              <div class="step-head">
                <h3 class="step-title"><span class="sr-only">步骤 4：</span>停止并验证</h3>
                <span class="step-state">{{ STATE_LABEL[step4State] }}</span>
              </div>
              <div class="step-actions">
                <el-button
                  :type="saved && !verifyResult ? 'primary' : 'default'"
                  :loading="verifying"
                  :disabled="!saved || verifying"
                  @click="verifyAfterLogin"
                >
                  停止会话并验证
                </el-button>
              </div>
              <p class="form-hint">验证时会创建临时浏览器会话。</p>
              <el-alert
                v-if="verifyResult"
                :title="`验证结果：${VERIFY_RESULT_LABEL[verifyResult.result]}；档案状态：${statusInfo(verifyResult.profileStatus).label}`"
                :type="
                  verifyResult.result === 'LOGGED_IN'
                    ? 'success'
                    : verifyResult.result === 'LOGIN_REQUIRED'
                      ? 'warning'
                      : 'info'
                "
                :closable="false"
                show-icon
                class="inline-note"
              />
            </div>
          </li>
        </ol>
      </section>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import type {
  CreateSessionRequest,
  ProfileMeta,
  SessionResponse,
  SessionStorageState,
  VerifyProfileResult,
} from '@contracts/types'
import { ApiError } from '@/api/client'
import { getProjectId } from '@/api/session'
import StudioIcon from '@/components/StudioIcon.vue'
import SessionStage from '@/views/M2/SessionStage.vue'
import { createSession, stopSession } from '@/views/M2/api'
import {
  actSession,
  exportSessionStorageState,
  getProfile,
  getSession,
  getSessionObservation,
  updateStorageRef,
  verifyProfile,
} from './api'

/**
 * M6 Profile 登录页：
 * 1. 用 M2 会话（带 profileRef 时由 M2 经 C5 load 注入登录态）打开目标站点；
 * 2. 人工在 WS 画面里接管控制并登录；
 * 3. HUMAN 仍持有控制权时从 M2 导出一份 storage-state 密文，原样转存到 C5；
 * 4. 停止登录会话后调用 verify 验证登录态。
 */

const STATUS_META: Record<
  ProfileMeta['status'],
  { label: string; type: 'info' | 'success' | 'warning' | 'danger' }
> = {
  UNVERIFIED: { label: '未验证', type: 'info' },
  VALID: { label: '有效', type: 'success' },
  EXPIRED: { label: '已过期', type: 'warning' },
  LOGGED_OUT: { label: '已登出', type: 'danger' },
}

const VERIFY_RESULT_LABEL: Record<VerifyProfileResult['result'], string> = {
  LOGGED_IN: '已登录',
  LOGIN_REQUIRED: '需要登录',
  UNKNOWN: '无法判断',
}

type StepState = 'done' | 'current' | 'pending' | 'attention'

const STATE_LABEL: Record<StepState, string> = {
  done: '已完成',
  current: '进行中',
  pending: '待开始',
  attention: '需处理',
}

const route = useRoute()
const router = useRouter()
const profileId = computed(() => String(route.params.profileId ?? ''))
const projectId = ref((getProjectId() ?? '').trim())
const hasProject = computed(() => projectId.value.length > 0)

const profile = ref<ProfileMeta | null>(null)
const loadingProfile = ref(false)
const errorText = ref('')
const loginUrl = ref('')
const loginModeNote = ref('')
const creating = ref(false)
const stopping = ref(false)

const sessionId = ref('')
const session = ref<SessionResponse | null>(null)
const stageReady = ref(false)
const hasSession = computed(() => Boolean(sessionId.value))
const sessionStatus = computed(() => session.value?.status ?? '')
const sessionReady = computed(() => sessionStatus.value === 'READY')
const controlHolder = computed(() => session.value?.control.holder ?? '')
const sessionDescription = computed(() => {
  if (!sessionReady.value) return '正在等待浏览器会话就绪…'
  if (controlHolder.value === 'HUMAN') return '控制方：HUMAN（可以导出登录态）。'
  return '控制方：AGENT。请在下方画面工具栏点击「接管控制」后再登录、导出。'
})

const exported = ref(false)
const exporting = ref(false)
const exportedState = ref<SessionStorageState | null>(null)
const saved = ref(false)
const saving = ref(false)
const saveFailed = ref(false)
const verifying = ref(false)
const verifyResult = ref<VerifyProfileResult | null>(null)

const canExport = computed(
  () =>
    hasSession.value
    && sessionReady.value
    && controlHolder.value === 'HUMAN'
    && !exported.value,
)
const canSave = computed(
  () => Boolean(exported.value && exportedState.value && profile.value) && !saved.value,
)
/** 已导出但尚未保存时禁止停止会话，避免丢掉唯一一份可保存的密文。 */
const canStop = computed(
  () => hasSession.value && !(exported.value && !saved.value) && !verifying.value,
)

/** 四步向导的视觉状态：只由现有流程状态派生，不改变任何可用条件。 */
const step1State = computed<StepState>(() =>
  hasSession.value || exported.value || saved.value || verifyResult.value ? 'done' : 'current',
)
const step2State = computed<StepState>(() =>
  exported.value || saved.value ? 'done' : hasSession.value ? 'current' : 'pending',
)
const step3State = computed<StepState>(() => (saved.value ? 'done' : exported.value ? 'current' : 'pending'))
const step4State = computed<StepState>(() => {
  if (verifyResult.value?.result === 'LOGGED_IN') return 'done'
  if (verifyResult.value) return 'attention'
  return saved.value ? 'current' : 'pending'
})
const activeStep = computed(() => {
  if (saved.value) return 4
  if (exported.value) return 3
  if (hasSession.value) return 2
  return 1
})
const allDone = computed(() => verifyResult.value?.result === 'LOGGED_IN')
const progressText = computed(() => (allDone.value ? '全部完成' : `步骤 ${activeStep.value} / 4`))
const sessionTone = computed<'info' | 'success' | 'warning'>(() => {
  if (!sessionReady.value) return 'info'
  return controlHolder.value === 'HUMAN' ? 'success' : 'warning'
})
const sessionStateLabel = computed(() => {
  if (!sessionReady.value) return '正在启动浏览器会话'
  if (controlHolder.value === 'HUMAN') return '已连接 · 人机接管中'
  return '已连接 · 等待接管控制'
})

let pollTimer: number | undefined
let pollSeq = 0
let disposed = false

function statusInfo(status: string) {
  return STATUS_META[status as ProfileMeta['status']] ?? { label: status, type: 'info' as const }
}

function toMessage(err: unknown): string {
  return err instanceof Error ? err.message : String(err)
}

function sleep(ms: number): Promise<void> {
  return new Promise((resolve) => {
    window.setTimeout(resolve, ms)
  })
}

function normalizeSite(raw: string): URL | null {
  const text = raw.trim()
  if (!text) return null
  const withScheme = /^[a-z][a-z0-9+.-]*:\/\//i.test(text) ? text : `https://${text}`
  let url: URL
  try {
    url = new URL(withScheme)
  } catch {
    throw new Error('目标站点 URL 格式不正确')
  }
  if (url.protocol !== 'http:' && url.protocol !== 'https:') {
    throw new Error('目标站点只支持 http/https')
  }
  if (!url.hostname) throw new Error('目标站点 URL 缺少主机名')
  return url
}

function buildCreateRequest(
  target: ProfileMeta,
  profileRef: string | undefined,
  purpose: 'run' | 'verify',
): CreateSessionRequest {
  const body: CreateSessionRequest = {
    correlationId: `m6-login-${target.profileId}-v${target.currentVersion}`,
    purpose,
    viewport: { width: 1280, height: 720 },
    recording: { enabled: false },
    idleTimeoutSeconds: 900,
  }
  if (profileRef) body.profileRef = profileRef
  return body
}

function stopPolling() {
  if (pollTimer !== undefined) {
    window.clearInterval(pollTimer)
    pollTimer = undefined
  }
}

function startPolling() {
  stopPolling()
  pollTimer = window.setInterval(() => {
    void refreshSession()
  }, 1200)
}

function clearLocalSession() {
  stopPolling()
  sessionId.value = ''
  session.value = null
  stageReady.value = false
}

async function stopSessionQuietly(id: string) {
  try {
    await stopSession(id)
  } catch (err) {
    // stop 是幂等接口；404 说明会话已经被回收，不再当成失败。
    if (!(err instanceof ApiError && err.status === 404)) throw err
  }
}

async function discardSession() {
  const id = sessionId.value
  if (id) {
    try {
      await stopSessionQuietly(id)
    } catch {
      /* 清理失败不覆盖主错误 */
    }
  }
  clearLocalSession()
}

async function refreshProfile() {
  if (!profileId.value) return
  try {
    profile.value = await getProfile(profileId.value)
  } catch {
    /* 保留当前展示，下一次操作时再报告接口错误 */
  }
}

async function loadProfileDetail() {
  if (!profileId.value) {
    errorText.value = '缺少 profileId'
    profile.value = null
    return
  }
  loadingProfile.value = true
  errorText.value = ''
  try {
    const target = await getProfile(profileId.value)
    profile.value = target
    if (!loginUrl.value.trim()) loginUrl.value = target.site ?? ''
  } catch (err) {
    profile.value = null
    errorText.value = toMessage(err)
  } finally {
    loadingProfile.value = false
  }
}

async function waitUntilReady(id: string): Promise<SessionResponse> {
  const deadline = Date.now() + 30000
  for (;;) {
    if (disposed) throw new Error('页面已关闭')
    const current = await getSession(id)
    if (sessionId.value === id) session.value = current
    if (current.status === 'READY') return current
    if (current.status === 'FAILED') {
      const reason = current.failReason?.message ?? current.failReason?.code ?? '未知原因'
      throw new Error(`会话启动失败：${reason}`)
    }
    if (current.status === 'STOPPING' || current.status === 'STOPPED') {
      throw new Error('会话启动后已被停止')
    }
    if (Date.now() > deadline) throw new Error('等待会话就绪超时（30 秒）')
    await sleep(600)
  }
}

async function navigateToTarget(id: string, url: URL) {
  const obs = await getSessionObservation(id)
  const result = await actSession(id, {
    action: 'navigate',
    observationId: obs.observationId,
    url: url.toString(),
    expectedVersion: obs.control.version,
  })
  if (!result.ok) {
    throw new Error(result.error?.message || `导航失败（${result.error?.code ?? '未知错误'}）`)
  }
}

async function refreshSession() {
  const id = sessionId.value
  if (!id) return
  const seq = ++pollSeq
  try {
    const current = await getSession(id)
    if (id !== sessionId.value || seq !== pollSeq) return
    session.value = current
    if (current.status === 'FAILED' || current.status === 'STOPPED') {
      if (current.status === 'FAILED') {
        const reason = current.failReason?.message ?? current.failReason?.code ?? '未知原因'
        errorText.value = `登录会话失败：${reason}`
      }
      stageReady.value = false
      clearLocalSession()
    }
  } catch (err) {
    if (err instanceof ApiError && err.status === 404 && id === sessionId.value) {
      clearLocalSession()
      errorText.value = '登录会话已不存在（可能因空闲已被回收），请重新创建。'
    }
  }
}

async function startLoginSession() {
  const target = profile.value
  if (!target) return
  if (hasSession.value) {
    ElMessage.warning('当前已有登录会话，请先停止后再新建。')
    return
  }

  let url: URL | null = null
  try {
    url = normalizeSite(loginUrl.value)
  } catch (err) {
    ElMessage.warning(toMessage(err))
    return
  }

  creating.value = true
  errorText.value = ''
  loginModeNote.value = ''
  verifyResult.value = null
  exported.value = false
  exportedState.value = null
  saved.value = false
  saveFailed.value = false

  try {
    let created: SessionResponse
    const useProfileRef = target.status === 'UNVERIFIED' || target.status === 'VALID'
    if (useProfileRef) {
      const purpose: 'run' | 'verify' = target.status === 'UNVERIFIED' ? 'verify' : 'run'
      try {
        created = await createSession(buildCreateRequest(target, target.profileRef, purpose))
        loginModeNote.value =
          target.status === 'UNVERIFIED'
            // 不能用「已使用登录态」：UNVERIFIED 的 Profile 从未验证过，存储态可能是空的，
            // 说成已登录会让人以为进去就是登录后的页面，实际打开仍是登录页。只陈述"加载了存储态"这个事实。
            ? '已载入档案。该档案尚未验证，可能需要重新登录。'
            : '已载入现有登录态。保存后会生成新版本。'
      } catch (err) {
        if (
          err instanceof ApiError
          && err.status === 409
          && (
            err.code === 'profile-login-required'
            || err.code === 'profile-not-verified'
          )
        ) {
          loginModeNote.value = '未能加载登录态，已改用匿名会话打开登录页面。'
          created = await createSession(buildCreateRequest(target, undefined, 'verify'))
        } else if (err instanceof ApiError && err.code === 'profile-version-conflict') {
          await refreshProfile()
          throw new Error(`${toMessage(err)}（已刷新档案版本，请重新点击创建）`)
        } else {
          throw err
        }
      }
    } else {
      created = await createSession(buildCreateRequest(target, undefined, 'verify'))
      loginModeNote.value =
        target.status === 'EXPIRED' || target.status === 'LOGGED_OUT'
          ? '当前登录态已失效，C5 不允许加载；已用匿名会话打开登录页面，登录并保存后生成新版本。'
          : '已用匿名会话打开登录页面；保存后会生成新版本。'
    }

    sessionId.value = created.sessionId
    session.value = created
    stageReady.value = false
    await waitUntilReady(created.sessionId)
    if (disposed) return
    stageReady.value = true
    startPolling()
    if (url) {
      try {
        await navigateToTarget(created.sessionId, url)
      } catch (err) {
        errorText.value = `打开目标站点失败：${toMessage(err)}`
      }
    }
  } catch (err) {
    errorText.value = toMessage(err)
    await discardSession()
  } finally {
    creating.value = false
  }
}

async function exportLoginState() {
  const id = sessionId.value
  if (!id) return
  if (exported.value) {
    ElMessage.info('本会话已经导出过登录态；如果保存失败，请直接重试保存。')
    return
  }

  exporting.value = true
  errorText.value = ''
  try {
    const current = await getSession(id)
    if (id !== sessionId.value) return
    session.value = current
    if (current.status !== 'READY') throw new Error('会话尚未就绪，无法导出登录态')
    if (current.control.holder !== 'HUMAN') {
      throw new Error('请先点击画面工具栏的「接管控制」，控制方变为 HUMAN 后再导出登录态。')
    }
    const state = await exportSessionStorageState(id)
    exportedState.value = state
    exported.value = true
    saved.value = false
    saveFailed.value = false
    ElMessage.success('登录态已导出，请点击「保存登录态」。保存失败时请直接重试保存，不要重新导出。')
  } catch (err) {
    errorText.value = toMessage(err)
  } finally {
    exporting.value = false
  }
}

async function saveLoginState() {
  const target = profile.value
  const state = exportedState.value
  if (!target || !state || saved.value) return

  saving.value = true
  errorText.value = ''
  try {
    const updated = await updateStorageRef(target.profileId, {
      storageStateCipher: state.storageStateCipher,
      keyVersion: state.keyVersion,
      expectedVersion: target.currentVersion,
      sha256: state.sha256,
    })
    profile.value = updated
    saved.value = true
    saveFailed.value = false
    exportedState.value = null
    ElMessage.success(
      `登录态已保存为 v${updated.currentVersion}，状态：${statusInfo(updated.status).label}。请停止会话并验证。`,
    )
  } catch (err) {
    saveFailed.value = true
    errorText.value = `保存登录态失败：${toMessage(err)}`
    if (err instanceof ApiError && err.code === 'profile-version-conflict') {
      await refreshProfile()
      errorText.value =
        `保存登录态失败：档案版本已变化，已刷新到 v${profile.value?.currentVersion ?? '-'}；`
        + '请确认后重试保存（不要重新导出）。'
    }
  } finally {
    saving.value = false
  }
}

async function stopLoginSession() {
  const id = sessionId.value
  if (!id) return
  stopping.value = true
  errorText.value = ''
  try {
    await stopSessionQuietly(id)
    if (sessionId.value === id) clearLocalSession()
  } catch (err) {
    errorText.value = toMessage(err)
  } finally {
    stopping.value = false
  }
}

async function verifyAfterLogin() {
  const target = profile.value
  if (!target || !saved.value) return

  verifying.value = true
  errorText.value = ''
  try {
    const id = sessionId.value
    if (id) {
      await stopSessionQuietly(id)
      if (sessionId.value === id) clearLocalSession()
    }
    const result = await verifyProfile(target.profileId)
    verifyResult.value = result
    ElMessage({
      type: result.result === 'LOGGED_IN' ? 'success' : 'warning',
      message:
        `验证完成：${VERIFY_RESULT_LABEL[result.result]}；`
        + `档案状态：${statusInfo(result.profileStatus).label}。`,
    })
    await refreshProfile()
  } catch (err) {
    errorText.value = toMessage(err)
  } finally {
    verifying.value = false
  }
}

function goBack() {
  void router.push('/profiles')
}

watch(
  () => route.params.profileId,
  () => {
    const id = sessionId.value
    if (id) void stopSessionQuietly(id).catch(() => {})
    clearLocalSession()
    profile.value = null
    loginUrl.value = ''
    loginModeNote.value = ''
    exported.value = false
    exportedState.value = null
    saved.value = false
    verifyResult.value = null
    void loadProfileDetail()
  },
)

onMounted(() => {
  void loadProfileDetail()
})

onBeforeUnmount(() => {
  disposed = true
  stopPolling()
  const id = sessionId.value
  if (id) void stopSessionQuietly(id).catch(() => {})
  exportedState.value = null
})
</script>

<style scoped>
.profile-login-page {
  --ok-ink: color-mix(in srgb, var(--el-color-success) 72%, var(--ink));
  max-width: 1160px;
  margin: 0 auto;
}

.notice {
  margin-bottom: 12px;
}

.back-btn {
  flex: none;
}

.sr-only {
  position: absolute;
  width: 1px;
  height: 1px;
  margin: -1px;
  padding: 0;
  overflow: hidden;
  clip: rect(0 0 0 0);
  clip-path: inset(50%);
  white-space: nowrap;
  border: 0;
}

/* ── 档案摘要 info strip ─────────────────────────────── */
.profile-strip {
  display: flex;
  align-items: center;
  gap: 16px;
  padding: 18px 22px;
  margin-bottom: 14px;
}

.profile-avatar {
  flex: none;
  width: 44px;
  height: 44px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: 50%;
  color: var(--action-text);
  background: var(--action-soft);
}

.profile-avatar .studio-icon {
  width: 20px;
  height: 20px;
}

.profile-facts {
  flex: 1;
  min-width: 0;
  margin: 0;
  display: grid;
  grid-template-columns: minmax(0, 1.2fr) minmax(0, 1.5fr) auto auto;
  align-items: center;
  gap: 10px 28px;
}

.fact {
  min-width: 0;
  display: grid;
  gap: 2px;
}

.fact dt {
  color: var(--muted);
  font-size: 12px;
  font-weight: 500;
  line-height: 1.4;
  letter-spacing: 0.02em;
}

.fact dd {
  margin: 0;
  color: var(--ink);
  font-size: 14px;
  font-weight: 500;
  line-height: 1.45;
  overflow-wrap: anywhere;
}

.fact-name dd {
  font-weight: 600;
}

.fact-version dd {
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}

/* ── 向导主 surface ─────────────────────────────────── */
.wizard {
  padding: 24px 26px 8px;
}

.wizard-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px 24px;
  padding-bottom: 18px;
  border-bottom: 1px solid var(--line);
}

.wizard-intro {
  flex: 1 1 320px;
  min-width: 0;
}

.wizard-intro h2 {
  margin: 0;
  color: var(--ink);
  font-size: 19px;
  font-weight: 600;
  line-height: 1.35;
  letter-spacing: -0.02em;
}

.wizard-intro p {
  margin: 6px 0 0;
  color: var(--muted);
  font-size: 13px;
  line-height: 1.65;
}

.progress-pill {
  flex: none;
  display: inline-flex;
  align-items: center;
  gap: 9px;
  min-height: 32px;
  padding: 5px 12px;
  border-radius: var(--radius-pill);
  background: var(--action-soft);
  color: var(--action-text);
  font-size: 12.5px;
  font-weight: 600;
  line-height: 1.2;
  white-space: nowrap;
}

.progress-bars {
  display: inline-flex;
  gap: 3px;
}

.progress-bars i {
  width: 12px;
  height: 4px;
  border-radius: 999px;
  background: color-mix(in srgb, var(--action-text) 24%, transparent);
}

.progress-bars i.is-on {
  background: var(--action-fill);
}

.progress-pill.is-done {
  background: color-mix(in srgb, var(--el-color-success) 12%, var(--paper));
  color: var(--ok-ink);
}

.progress-pill.is-done .progress-bars i {
  background: color-mix(in srgb, var(--ok-ink) 24%, transparent);
}

.progress-pill.is-done .progress-bars i.is-on {
  background: var(--ok-ink);
}

/* ── 步骤时间线 ─────────────────────────────────────── */
.steps {
  margin: 0;
  padding: 0;
  list-style: none;
}

.step {
  --step-pad: 22px;
  position: relative;
  display: grid;
  grid-template-columns: 28px minmax(0, 1fr);
  column-gap: 14px;
  padding: var(--step-pad) 0;
}

.step-rail {
  position: relative;
  display: flex;
  justify-content: center;
  align-items: flex-start;
}

.step-dot {
  position: relative;
  z-index: 1;
  width: 28px;
  height: 28px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  border-radius: 50%;
  border: 1px solid transparent;
  background: var(--soft);
  color: var(--dim);
  font-size: 12.5px;
  font-weight: 600;
  line-height: 1;
  font-variant-numeric: tabular-nums;
  transition: background 0.2s ease, color 0.2s ease, box-shadow 0.2s ease;
}

.step-rail::after {
  content: '';
  position: absolute;
  left: 50%;
  top: 36px;
  bottom: calc(-2 * var(--step-pad));
  width: 1px;
  background: var(--line);
  transform: translateX(-50%);
}

.step:last-child .step-rail::after {
  display: none;
}

.step.is-current .step-dot {
  background: var(--action-fill);
  color: #fff;
  box-shadow: 0 0 0 4px var(--action-soft);
}

.step.is-done .step-dot {
  background: color-mix(in srgb, var(--el-color-success) 13%, var(--paper));
  color: var(--ok-ink);
}

.step.is-attention .step-dot {
  background: color-mix(in srgb, var(--el-color-warning) 15%, var(--paper));
  color: var(--el-color-warning);
}

.step-content {
  min-width: 0;
}

.step-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 4px 16px;
  min-height: 28px;
}

.step-title {
  margin: 0;
  color: var(--ink);
  font-size: 16px;
  font-weight: 600;
  line-height: 1.4;
  letter-spacing: -0.01em;
}

.step-state {
  flex: none;
  color: var(--dim);
  font-size: 12px;
  font-weight: 600;
  line-height: 1.4;
  white-space: nowrap;
}

.step.is-current .step-state {
  color: var(--action-text);
}

.step.is-done .step-state {
  color: var(--ok-ink);
}

.step.is-attention .step-state {
  color: var(--el-color-warning);
}

.step-form {
  margin-top: 12px;
}

.step-form :deep(.el-form-item) {
  margin-bottom: 0;
}

.target-field :deep(.el-form-item__label) {
  position: absolute;
  width: 1px;
  height: 1px;
  margin: -1px;
  padding: 0;
  overflow: hidden;
  clip: rect(0 0 0 0);
  clip-path: inset(50%);
  white-space: nowrap;
  border: 0;
}

.target-field :deep(.el-form-item__content) {
  display: block;
  margin-left: 0 !important;
  line-height: 1.5;
}

.step-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  margin-top: 14px;
}

.step-actions :deep(.el-button) {
  margin-left: 0;
}

.form-hint {
  margin: 10px 0 0;
  color: var(--muted);
  font-size: 12.5px;
  line-height: 1.6;
}

.form-hint.is-saved {
  color: var(--ok-ink);
  font-weight: 500;
}

.form-hint.is-ready {
  color: var(--action-text);
  font-weight: 500;
}

.inline-note {
  margin: 12px 0 0;
}

/* ── 步骤 2：会话状态与浏览器舞台 ───────────────────── */
.step-empty {
  display: flex;
  align-items: center;
  gap: 10px;
  margin: 12px 0 0;
  padding: 13px 14px;
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  background: var(--alt);
  color: var(--muted);
  font-size: 13px;
  line-height: 1.55;
}

.empty-icon {
  flex: none;
  width: 30px;
  height: 30px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: 50%;
  background: var(--soft);
  color: var(--dim);
}

.empty-icon .studio-icon {
  width: 16px;
  height: 16px;
}

.session-state {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  margin-top: 12px;
  padding: 12px 14px;
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  background: var(--alt);
}

.session-pulse {
  flex: none;
  width: 8px;
  height: 8px;
  margin-top: 5px;
  border-radius: 50%;
  background: var(--dim);
  box-shadow: 0 0 0 4px color-mix(in srgb, var(--dim) 20%, transparent);
}

.session-state.is-info .session-pulse {
  background: var(--action);
  box-shadow: 0 0 0 4px var(--action-soft);
  animation: session-pulse 1.8s ease-in-out infinite;
}

.session-state.is-warning {
  background: color-mix(in srgb, var(--el-color-warning) 5%, var(--paper));
  border-color: color-mix(in srgb, var(--el-color-warning) 24%, var(--line));
}

.session-state.is-warning .session-pulse {
  background: var(--el-color-warning);
  box-shadow: 0 0 0 4px color-mix(in srgb, var(--el-color-warning) 18%, transparent);
  animation: session-pulse 1.8s ease-in-out infinite;
}

.session-state.is-success {
  background: color-mix(in srgb, var(--el-color-success) 5%, var(--paper));
  border-color: color-mix(in srgb, var(--el-color-success) 24%, var(--line));
}

.session-state.is-success .session-pulse {
  background: var(--el-color-success);
  box-shadow: 0 0 0 4px color-mix(in srgb, var(--el-color-success) 16%, transparent);
}

.session-state-copy {
  min-width: 0;
  display: grid;
  gap: 3px;
}

.session-state-title {
  color: var(--ink);
  font-size: 13.5px;
  font-weight: 600;
  line-height: 1.45;
}

.session-state-desc {
  color: var(--muted);
  font-size: 12.5px;
  line-height: 1.55;
  overflow-wrap: anywhere;
}

.session-id {
  margin-top: 2px;
  color: var(--dim);
  font-family: var(--mono);
  font-size: 12px;
  line-height: 1.5;
  white-space: normal;
  overflow-wrap: anywhere;
}

@keyframes session-pulse {
  0%,
  100% {
    opacity: 1;
  }
  50% {
    opacity: 0.45;
  }
}

.waiting {
  min-height: 220px;
  margin-top: 12px;
  display: flex;
  align-items: center;
  justify-content: center;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--alt);
  color: var(--muted);
}

.stage-wrap {
  margin-top: 12px;
  border-radius: var(--radius-md);
  overflow: hidden;
}

/* M2 会话舞台自带 el-card 外观，这里只做本页内的扁平化，不改动组件本身 */
.stage-wrap :deep(.session-stage.el-card) {
  margin: 0;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--alt);
  box-shadow: none;
}

/* ── 本页禁用态：中性 soft 底 + 可读中灰字（仅作用于本页） ── */
.profile-login-page :deep(.el-button.is-disabled:not(.is-link, .is-text)) {
  --el-button-disabled-bg-color: var(--soft);
  --el-button-disabled-text-color: var(--muted);
  --el-button-disabled-border-color: transparent;
  background: var(--soft) !important;
  border-color: transparent !important;
  color: var(--muted) !important;
  opacity: 1;
  box-shadow: none !important;
}

@media (max-width: 720px) {
  .profile-strip {
    align-items: flex-start;
    gap: 12px;
    padding: 16px;
  }

  .profile-avatar {
    width: 38px;
    height: 38px;
  }

  .profile-avatar .studio-icon {
    width: 18px;
    height: 18px;
  }

  .profile-facts {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 10px 16px;
  }

  .wizard {
    padding: 20px 18px 6px;
  }

  .wizard-head {
    padding-bottom: 16px;
  }

  .wizard-intro h2 {
    font-size: 18px;
  }

  .step {
    --step-pad: 20px;
    grid-template-columns: 26px minmax(0, 1fr);
    column-gap: 12px;
  }

  .step-dot {
    width: 26px;
    height: 26px;
    font-size: 12px;
  }

  .step-rail::after {
    top: 34px;
  }

  .step-title {
    font-size: 15.5px;
  }
}

@media (max-width: 700px) {
  .profile-login-page :deep(.el-button:not(.is-link, .is-text)) {
    min-height: 44px;
  }
}

@media (max-width: 560px) {
  .step-actions {
    flex-direction: column;
    align-items: stretch;
    gap: 8px;
  }

  .step-actions :deep(.el-button) {
    width: 100%;
    padding-inline: 16px;
  }

  .back-btn {
    padding-inline: 14px;
  }
}

@media (max-width: 380px) {
  .profile-strip {
    gap: 10px;
    padding: 14px;
  }

  .profile-avatar {
    width: 34px;
    height: 34px;
  }

  .fact dt {
    font-size: 12px;
  }

  .fact dd {
    font-size: 13.5px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .session-state .session-pulse {
    animation: none !important;
  }
}
</style>
