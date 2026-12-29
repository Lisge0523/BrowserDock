<template>
  <div class="login-page">
    <div class="splash" aria-hidden="true">
      <div class="splash-copy">
        <span class="splash-eyebrow"><i class="splash-dot" />Mini Browser · 浏览器自动化</span>
        <h2 class="splash-title">把网页操作，<br />交给看得见的助手。</h2>
        <p class="splash-lead">实时观看浏览器里的每一步，必要时随时接管；任务结束后，完整过程仍可回看。</p>
      </div>
      <div class="splash-art">
        <WindowSketch mode="login" />
      </div>
    </div>
    <section class="login-card">
      <div class="brand">
        <BrandMark />
        <span>Mini Browser</span>
      </div>
      <div class="card-head">
        <h1>{{ isRegister ? '注册账号' : '登录工作空间' }}</h1>
        <p class="card-sub">
          {{ isRegister ? '创建一个账号，开始管理你的项目与浏览器会话。' : '使用邮箱和密码登录，继续你的浏览器会话。' }}
        </p>
      </div>

      <el-alert v-if="errorText" :title="errorText" type="error" :closable="false" show-icon class="notice" />
      <el-alert v-if="okText" :title="okText" type="success" :closable="false" show-icon class="notice" />

      <el-form ref="formRef" :model="form" :rules="rules" label-position="top" @submit.prevent="submit">
        <el-form-item label="邮箱" prop="email">
          <el-input v-model="form.email" placeholder="you@example.com" autocomplete="username" clearable />
        </el-form-item>

        <el-form-item label="密码" prop="password">
          <el-input
            v-model="form.password"
            type="password"
            show-password
            :autocomplete="isRegister ? 'new-password' : 'current-password'"
            placeholder="8–72 位可见字符"
            @keyup.enter="submit"
          />
        </el-form-item>

        <el-form-item v-if="isRegister" label="显示名（可选）">
          <el-input v-model="form.displayName" maxlength="50" placeholder="最多 50 字" />
        </el-form-item>

        <el-button type="primary" class="submit" :loading="loading" native-type="submit">
          {{ isRegister ? '注册' : '登录' }}
        </el-button>
      </el-form>

      <div class="switch">
        <el-link type="primary" :underline="false" @click="toggleMode">
          {{ isRegister ? '已有账号？去登录' : '没有账号？去注册' }}
        </el-link>
      </div>
      <AppearancePicker />
    </section>
  </div>
</template>

<script setup lang="ts">
import AppearancePicker from '@/components/AppearancePicker.vue'
import WindowSketch from '@/components/WindowSketch.vue'
import BrandMark from '@/components/BrandMark.vue'

/**
 * 登录 / 注册页（M1 · 契约 C1）。
 *
 * 写入侧职责：登录成功后调 setToken()，再拉一次 GET /projects 决定 X-Project-Id，
 * 调 setProjectId()。读侧与请求头自动注入由 @/api/session + client.ts 完成。
 */
import { onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { request } from '@/api/client'
import { setProjectId, setToken } from '@/api/session'
import { problemText } from './problem'

interface LoginResponse {
  token: string
  tokenType: string
  expiresIn: number
  user: { id: number; email: string; displayName?: string | null }
}

interface ProjectList {
  items: Array<{ id: string; name: string; role: string }>
}

const router = useRouter()
const route = useRoute()

const formRef = ref<FormInstance>()
const loading = ref(false)
const isRegister = ref(false)
const errorText = ref('')
const okText = ref('')

const form = reactive({
  email: '',
  password: '',
  displayName: '',
})

/**
 * 进登录页先清空本地会话。
 *
 * client.ts 会给所有请求注入 Authorization。如果 localStorage 里还留着过期的 token，
 * 连 /auth/login 和 /auth/register 都会被 BearerTokenAuthenticationFilter 拦成 401
 * ——它们虽然在白名单里，但"带了无效凭证"会先被拒。
 * 实测：登录接口带一个假 Bearer 头 → 401；不带 → 200。
 */
onMounted(() => {
  setToken(null)
  setProjectId(null)
})

const rules: FormRules = {
  email: [
    { required: true, message: '请输入邮箱', trigger: 'blur' },
    { type: 'email', message: '邮箱格式不正确', trigger: 'blur' },
  ],
  password: [
    { required: true, message: '请输入密码', trigger: 'blur' },
    { min: 8, max: 72, message: '密码长度需为 8–72 位', trigger: 'blur' },
  ],
}

function toggleMode() {
  isRegister.value = !isRegister.value
  errorText.value = ''
  okText.value = ''
}

/** 登录成功后决定去哪：没有项目时先去建项目，否则优先回到被守卫拦下的页面。 */
function nextTarget(projectCount: number): string {
  // 没有任何项目时，其他模块的接口都会因为缺 X-Project-Id 返回 403，
  // 先把用户送到设置页建项目，比回到来源页更有意义。
  if (projectCount === 0) {
    return '/settings'
  }
  const redirect = route.query.redirect
  if (typeof redirect === 'string' && redirect.startsWith('/') && redirect !== '/login') {
    return redirect
  }
  return '/'
}

async function submit() {
  if (!formRef.value) {
    return
  }
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) {
    return
  }

  loading.value = true
  errorText.value = ''
  okText.value = ''

  try {
    if (isRegister.value) {
      await request('/auth/register', {
        method: 'POST',
        body: JSON.stringify({
          email: form.email,
          password: form.password,
          displayName: form.displayName.trim() || undefined,
        }),
      })
      isRegister.value = false
      form.password = ''
      okText.value = '注册成功，请用刚设置的密码登录'
      return
    }

    const resp = await request<LoginResponse>('/auth/login', {
      method: 'POST',
      body: JSON.stringify({ email: form.email, password: form.password }),
    })

    // 必须先落 token，下面的 GET /projects 才会被 client.ts 注入 Authorization。
    setToken(resp.token)

    const projects = await request<ProjectList>('/projects')
    setProjectId(projects.items[0]?.id ?? null)

    if (projects.items.length === 0) {
      ElMessage.warning('账号下还没有项目，先创建一个')
    }
    await router.replace(nextTarget(projects.items.length))
  } catch (err) {
    // 登录中途失败时不要把半截会话留在本地。
    setToken(null)
    setProjectId(null)
    errorText.value = problemText(err)
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
.login-page {
  min-height: 100dvh;
  display: grid;
  /* V7-L1：桌面等宽双栏，左侧品牌与插画、右侧登录卡；窄屏再切单列。 */
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
  align-items: center;
  justify-content: center;
  gap: clamp(32px, 5vw, 96px);
  width: 100%;
  max-width: 1360px;
  margin-inline: auto;
  padding: clamp(32px, 4.5vw, 64px) clamp(24px, 5vw, 88px);
  background: var(--canvas);
}
.splash {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: clamp(24px, 3.4vw, 48px);
  min-width: 0;
  width: 100%;
  max-width: 600px;
  justify-self: center;
}
.splash-copy {
  display: grid;
  gap: 16px;
  min-width: 0;
}
.splash-eyebrow {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-size: 12.5px;
  font-weight: 600;
  letter-spacing: 0.02em;
  color: var(--muted);
}
.splash-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--action);
  box-shadow: 0 0 0 4px var(--action-soft);
}
.splash-title {
  margin: 0;
  font-size: clamp(34px, 3.7vw, 52px);
  font-weight: 600;
  line-height: 1.14;
  letter-spacing: -0.035em;
  color: var(--ink);
}
.splash-lead {
  margin: 0;
  max-width: 27em;
  font-size: 15px;
  line-height: 1.75;
  color: var(--muted);
}
.splash-art {
  width: 100%;
  max-width: 520px;
  padding-left: 4px;
}
.splash-art .illustration {
  width: 100%;
  max-width: 100%;
}
.login-card {
  width: 100%;
  max-width: 440px;
  justify-self: center;
  min-width: 0;
  padding: clamp(28px, 3.2vw, 44px);
  background: var(--paper);
  border: 1px solid var(--line);
  border-radius: var(--radius-xl);
  box-shadow:
    var(--rim),
    0 32px 80px rgba(0, 0, 0, 0.06);
}
.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 17px;
  font-weight: 600;
  letter-spacing: -0.03em;
  color: var(--ink);
}
.brand :deep(.brand-mark) {
  width: 34px;
  height: 34px;
}
.card-head {
  margin: 28px 0 24px;
}
.login-card h1 {
  margin: 0;
  font-size: 28px;
  font-weight: 600;
  line-height: 1.24;
  letter-spacing: -0.035em;
  color: var(--ink);
}
.card-sub {
  margin: 10px 0 0;
  font-size: 13.5px;
  line-height: 1.7;
  color: var(--muted);
}
.notice {
  margin-bottom: 16px;
  border-radius: var(--radius-sm);
}
.login-card :deep(.el-form-item) {
  margin-bottom: 18px;
}
.login-card :deep(.el-form-item__label) {
  margin-bottom: 6px;
  font-size: 13px;
  font-weight: 500;
  line-height: 20px;
  color: var(--muted);
}
.login-card :deep(.el-input__wrapper) {
  min-height: 44px;
  border-radius: 12px;
  padding-inline: 14px;
}
.login-card :deep(.el-input__inner) {
  font-size: 14.5px;
}
.login-card :deep(.el-form-item__error) {
  padding-top: 4px;
}
.login-card :deep(.el-button.submit) {
  width: 100%;
  min-height: 46px;
  height: 46px;
  margin-top: 6px;
  font-size: 15px;
  letter-spacing: 0.01em;
}
.switch {
  margin-top: 22px;
  text-align: center;
  font-size: 13px;
  line-height: 1.6;
}
.switch :deep(.el-link) {
  font-size: 13px;
  font-weight: 500;
  min-height: 36px;
  padding-inline: 8px;
}
.login-card .appearance {
  max-width: 222px;
  margin: 26px auto 0;
}
.login-card .appearance :deep(button) {
  min-height: 36px;
}
@media (max-width: 1024px) {
  .login-page {
    grid-template-columns: minmax(0, 520px);
    justify-content: center;
    align-content: start;
    gap: 24px;
    padding: 32px 24px 44px;
  }
  .splash {
    max-width: 100%;
    justify-self: start;
    gap: 0;
  }
  .splash-art {
    display: none;
  }
  .splash-title {
    font-size: clamp(26px, 5vw, 34px);
  }
  .splash-lead {
    font-size: 14px;
  }
  .login-card {
    max-width: 100%;
    justify-self: stretch;
  }
}
@media (max-width: 700px) {
  .splash { display: none; }
  .login-card :deep(.el-input__inner) { font-size: 16px; }
  .login-card :deep(.el-form-item) { margin-bottom: 24px; }
  .login-card :deep(.el-form-item__error) { position: static; padding-top: 6px; }
}
@media (max-width: 480px) {
  .login-page {
    padding: 22px 14px 32px;
    gap: 18px;
  }
  .login-card {
    padding: 24px 18px;
    border-radius: var(--radius-lg);
  }
  .card-head {
    margin: 22px 0 20px;
  }
  .login-card :deep(.el-button.submit) {
    min-height: 48px;
    height: 48px;
  }
  .switch :deep(.el-link) {
    min-height: 44px;
  }
  .login-card .appearance :deep(button) {
    min-height: 44px;
  }
}
@media (max-width: 820px) {
  .login-card h1 {
    font-size: 22px;
    line-height: 1.25;
  }
}
</style>
