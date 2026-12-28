<template>
  <div class="login-page">
    <div class="splash" aria-hidden="true">
      <div class="window">
        <div class="window-tools">
          <i />
          <i />
          <i />
          <span />
        </div>
        <div class="window-view"><BrandMark /></div>
      </div>
    </div>
    <section class="login-card">
      <div class="brand">
        <BrandMark />
        Mini Browser
      </div>
      <h1>{{ isRegister ? '注册账号' : '登录工作空间' }}</h1>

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
  grid-template-columns: 1.15fr 1fr;
  align-items: center;
  justify-items: center;
  background: var(--paper);
}
.splash {
  width: 100%;
  height: 100%;
  display: grid;
  place-items: center;
  overflow: hidden;
  background:
    radial-gradient(ellipse at 75% 29%, var(--side-d), transparent 62%),
    linear-gradient(155deg, var(--side-a), var(--side-b) 42%, var(--side-c));
}
.window {
  width: 74%;
  max-width: 590px;
  aspect-ratio: 1.48;
  background: var(--glass);
  border-radius: 25px;
  box-shadow:
    0 26px 65px #1b32612b,
    inset 0 1px 2px #fff9;
  display: flex;
  flex-direction: column;
  transform: perspective(1400px) rotateY(12deg) rotateZ(-5deg);
}
.window-tools {
  display: flex;
  gap: 6px;
  align-items: center;
  border-bottom: 1px solid var(--line);
  padding: 4%;
}
.window-tools i {
  background: var(--line);
  width: 10px;
  height: 10px;
  border-radius: 50%;
}
.window-tools span {
  margin-left: 10%;
  width: 48%;
  height: 20px;
  border-radius: 10px;
  background: var(--glass);
}
.window-view {
  flex: 1;
  display: grid;
  place-items: center;
}
.window-view svg {
  width: 25%;
  height: auto;
  filter: drop-shadow(0 10px 15px #346def34);
}
.login-card {
  padding: 40px 0;
}
.login-card .appearance {
  max-width: 222px;
  margin: 44px auto 0;
}
@media (max-width: 940px) {
  .login-page {
    grid-template-columns: 1fr;
    padding: 22px;
  }
  .splash {
    display: none;
  }
}

.login-card {
  width: min(100%, 370px);
  min-width: 0;
}
.brand {
  display: flex;
  align-items: center;
  gap: 9px;
  font-size: 18px;
  font-weight: 650;
  letter-spacing: -0.6px;
}
.login-card h1 {
  margin: 38px 0 27px;
  font-size: 25px;
}
.notice {
  margin-bottom: 18px;
}
.login-card :deep(.el-input__wrapper) {
  min-height: 42px;
}
.submit {
  width: 100%;
  height: 42px;
  margin-top: 4px;
}
.switch {
  margin-top: 20px;
  text-align: center;
}
</style>
