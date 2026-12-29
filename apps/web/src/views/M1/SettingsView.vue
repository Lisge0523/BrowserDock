<template>
  <div class="settings-page">
    <header class="console-heading">
      <div>
        <h1>项目设置</h1>
        <p>管理当前账号，创建或切换工作项目。</p>
      </div>
    </header>
    <section v-if="user" class="account-panel surface">
      <span class="avatar">{{ Array.from(user.displayName || user.email || '我')[0]?.toUpperCase() }}</span>
      <div class="account-info">
        <span class="eyebrow">当前账号</span>
        <strong>{{ user.displayName || '我的账号' }}</strong>
        <small>{{ user.email }}</small>
      </div>
      <el-button class="logout" @click="logout">退出登录</el-button>
    </section>

    <section class="projects-section" aria-labelledby="projects-title">
      <div class="section-head">
        <div>
          <h2 id="projects-title">我的项目</h2>
          <p>新建项目，或把某个项目设为当前工作项目。</p>
        </div>
        <span v-if="items.length" class="count-pill">共 {{ items.length }} 个</span>
      </div>
      <el-alert v-if="errorText" :title="errorText" type="error" :closable="false" show-icon class="notice" />

      <el-form :inline="true" class="toolbar surface" @submit.prevent="create">
        <el-form-item label="新建项目" class="name-item">
          <el-input
            v-model="newName"
            maxlength="100"
            placeholder="项目名称，1–100 字"
            clearable
            class="name-input"
            @keyup.enter="create"
          />
        </el-form-item>
        <el-form-item class="toolbar-actions">
          <el-button type="primary" :loading="creating" :disabled="!user" @click="create">创建</el-button>
          <el-button :loading="loading" :disabled="!user" @click="load">刷新</el-button>
        </el-form-item>
      </el-form>

      <div class="projects surface">
        <el-table
          :show-header="!compact"
          v-loading="loading"
          :data="items"
          row-key="id"
          empty-text="还没有项目，先在上方创建一个"
        >
          <template v-if="!compact">
            <el-table-column prop="name" label="项目名称" min-width="200" show-overflow-tooltip />
            <el-table-column label="我的角色" width="120">
              <template #default="{ row }">
                <el-tag size="small" :type="row.role === 'OWNER' ? 'success' : 'info'">
                  {{ roleLabel(row.role) }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="当前项目" width="120">
              <template #default="{ row }">
                <el-tag v-if="row.id === currentId" size="small" type="primary">使用中</el-tag>
                <span v-else class="muted">—</span>
              </template>
            </el-table-column>
          </template>
          <el-table-column label="操作" :width="compact ? undefined : 140">
            <template #default="{ row }">
              <div v-if="compact" class="row-summary">
                <strong>{{ row.name }}</strong>
                <span>{{ roleLabel(row.role) }} · {{ row.id === currentId ? '使用中' : '未选中' }}</span>
              </div>
              <el-button size="small" :disabled="row.id === currentId" @click="useProject(row.id)">设为当前</el-button>
            </template>
          </el-table-column>
        </el-table>

        <p class="hint">切换项目后，任务、会话与登录档案将随当前项目切换。</p>
      </div>
    </section>
  </div>
</template>

<script setup lang="ts">
import { accountLabel, projectLabel } from '@/composables/workspace'
import { useCompactTable } from '@/composables/useCompactTable'

/**
 * 项目设置页（M1 · 契约 C1）。
 *
 * 只负责三件事：展示当前账号与所属项目、创建项目、切换当前项目。
 * token / projectId 的读写统一走 @/api/session，不直接操作 localStorage。
 */
import { onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { ApiError, request } from '@/api/client'
import { getProjectId, getToken, setProjectId, setToken } from '@/api/session'
import { problemText } from './problem'

interface UserSummary {
  id: number
  email: string
  displayName?: string | null
}

interface ProjectItem {
  id: string
  name: string
  role: string
}

interface ProjectList {
  items: ProjectItem[]
}

const router = useRouter()

const user = ref<UserSummary | null>(null)
const items = ref<ProjectItem[]>([])
const currentId = ref<string | null>(getProjectId())
const loading = ref(false)
const creating = ref(false)
const newName = ref('')
const errorText = ref('')

watch([user, items, currentId], () => {
  accountLabel.value = user.value?.displayName?.trim() || user.value?.email || ''
  projectLabel.value = items.value.find((p) => p.id === currentId.value)?.name || ''
})

function isUnauthorized(err: unknown): boolean {
  // client.ts 现在抛 ApiError(status, code, detail)，message 里不再有 "HTTP 401" 前缀，
  // 只比对 message 会永远不成立，token 过期后就不会清会话跳登录页。
  if (err instanceof ApiError) {
    return err.status === 401
  }
  return err instanceof Error && err.message.startsWith('HTTP 401')
}

async function load() {
  if (!getToken()) {
    await router.replace({ path: '/login', query: { redirect: '/settings' } })
    return
  }

  loading.value = true
  errorText.value = ''
  try {
    user.value = await request<UserSummary>('/auth/me')
    const list = await request<ProjectList>('/projects')
    items.value = list.items

    // 本地记着的项目可能已经不在列表里（换了账号、被移出项目、项目被删）：
    // 必须重新校正，否则后续请求会带着无效的 X-Project-Id，后端统一报 project-mismatch。
    const stored = getProjectId()
    if (items.value.length === 0) {
      setProjectId(null)
      currentId.value = null
    } else {
      const matched = stored ? items.value.find((item) => item.id === stored) : undefined
      const resolved = matched ? matched.id : items.value[0].id
      if (resolved !== stored) {
        setProjectId(resolved)
      }
      currentId.value = resolved
    }
  } catch (err) {
    if (isUnauthorized(err)) {
      setToken(null)
      setProjectId(null)
      await router.replace({ path: '/login', query: { redirect: '/settings' } })
      return
    }
    errorText.value = problemText(err)
  } finally {
    loading.value = false
  }
}

async function create() {
  const name = newName.value.trim()
  if (!name) {
    ElMessage.warning('请填写项目名称')
    return
  }

  creating.value = true
  errorText.value = ''
  try {
    const created = await request<ProjectItem>('/projects', {
      method: 'POST',
      body: JSON.stringify({ name }),
    })
    newName.value = ''
    // 新建后直接设为当前项目：绝大多数场景下用户下一步就要用它。
    setProjectId(created.id)
    currentId.value = created.id
    ElMessage.success(`项目「${created.name}」已创建并切换为当前项目`)
    await load()
  } catch (err) {
    if (isUnauthorized(err)) {
      setToken(null)
      setProjectId(null)
      await router.replace({ path: '/login', query: { redirect: '/settings' } })
      return
    }
    errorText.value = problemText(err)
  } finally {
    creating.value = false
  }
}

function useProject(projectId: string) {
  setProjectId(projectId)
  currentId.value = projectId
  ElMessage.success('已切换当前项目')
}

async function logout() {
  setToken(null)
  setProjectId(null)
  user.value = null
  items.value = []
  currentId.value = null
  await router.replace('/login')
}

onMounted(load)
function roleLabel(role:string) {
  return role==='OWNER'?'所有者':role==='MEMBER'?'成员':role==='ADMIN'?'管理员':role
}

const compact = useCompactTable(900)
</script>

<style scoped>
.settings-page {
  max-width: 1100px;
  margin: 0 auto;
  overflow-wrap: anywhere;
}

/* 账号卡 */
.account-panel {
  display: flex;
  align-items: center;
  gap: 12px 16px;
  flex-wrap: wrap;
  padding: 20px 24px;
  border-radius: var(--radius-lg);
}
.account-panel .avatar {
  width: 48px;
  height: 48px;
  font-size: 18px;
  flex: none;
}
.account-info {
  display: grid;
  gap: 2px;
  flex: 1 1 160px;
  min-width: 0;
}
.account-info .eyebrow {
  font-size: 12px;
  font-weight: 600;
  letter-spacing: 0.06em;
  color: var(--dim);
  line-height: 1.5;
}
.account-panel strong {
  font-size: 17px;
  font-weight: 600;
  letter-spacing: -0.015em;
  line-height: 1.4;
  color: var(--ink);
  overflow-wrap: anywhere;
}
.account-info small {
  color: var(--muted);
  font-size: 13px;
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.account-panel .logout {
  margin-left: auto;
  flex: none;
  white-space: nowrap;
}

/* 项目区 */
.projects-section {
  margin-top: 32px;
}
.section-head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 10px 16px;
  flex-wrap: wrap;
  margin-bottom: 14px;
}
.section-head > div {
  min-width: 0;
}
.section-head h2 {
  margin: 0;
  font-size: 19px;
  font-weight: 600;
  line-height: 1.35;
  letter-spacing: -0.025em;
  color: var(--ink);
}
.section-head p {
  margin: 5px 0 0;
  font-size: 13px;
  line-height: 1.6;
  color: var(--muted);
}
.count-pill {
  flex: none;
  padding: 4px 11px;
  font-size: 12px;
  font-weight: 500;
  line-height: 1.5;
  color: var(--muted);
  background: var(--paper);
  border: 1px solid var(--line);
  border-radius: var(--radius-pill);
  white-space: nowrap;
}
.notice {
  margin-bottom: 14px;
  border-radius: var(--radius-sm);
}

/* 新建项目工具条 */
.toolbar.surface {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px 12px;
  margin: 0 0 14px;
  padding: 16px 20px;
  border-radius: var(--radius-lg);
}
.toolbar :deep(.el-form-item) {
  margin: 0;
  display: flex;
  align-items: center;
  min-width: 0;
}
.toolbar :deep(.el-form-item__label) {
  font-size: 13px;
  font-weight: 500;
  color: var(--muted);
  margin-right: 12px;
  line-height: 1.4;
}
.toolbar :deep(.el-form-item__content) {
  min-width: 0;
  flex: 1;
}
.toolbar .name-item {
  flex: 1 1 300px;
}
.toolbar .name-item :deep(.el-form-item__content) {
  flex: 1 1 auto;
}
.toolbar .name-input {
  width: 100%;
  min-width: 0;
}
.toolbar-actions {
  flex: none;
}
.toolbar-actions :deep(.el-form-item__content) {
  flex: none;
  flex-wrap: nowrap;
}
.toolbar-actions :deep(.el-button + .el-button) {
  margin-left: 8px;
}

/* 项目列表卡 */
.projects.surface {
  padding: 8px 22px 16px;
  border-radius: var(--radius-lg);
}
.projects :deep(.el-table) {
  background: transparent;
  --el-table-bg-color: transparent;
  --el-table-tr-bg-color: transparent;
}
.projects :deep(.el-table th.el-table__cell) {
  padding-top: 12px;
  padding-bottom: 10px;
  background: transparent;
}
.projects :deep(.el-table td.el-table__cell) {
  padding-top: 15px;
  padding-bottom: 15px;
  background: transparent;
}
.projects :deep(.el-table__empty-block) {
  min-height: 128px;
}
.projects :deep(.el-table__empty-text) {
  color: var(--muted);
  font-size: 13px;
  line-height: 1.7;
}
.hint,
.muted {
  color: var(--muted);
  font-size: 13px;
}
.hint {
  margin: 4px 0 0;
  padding-top: 12px;
  border-top: 1px solid var(--line);
  font-size: 12.5px;
  line-height: 1.7;
}

@media (max-width: 640px) {
  .account-panel {
    padding: 16px;
    gap: 10px 12px;
  }
  .account-panel .avatar {
    width: 42px;
    height: 42px;
    font-size: 16px;
  }
  .account-info {
    flex-basis: 120px;
  }
  .account-panel strong {
    font-size: 16px;
  }
  .projects-section {
    margin-top: 26px;
  }
  .section-head h2 {
    font-size: 18px;
  }
  .toolbar.surface {
    padding: 16px;
  }
  .toolbar .name-item {
    flex-basis: 100%;
  }
  .toolbar :deep(.el-form-item__label) {
    margin-right: 10px;
  }
  .toolbar-actions {
    width: 100%;
  }
  .toolbar-actions :deep(.el-form-item__content) {
    flex: 1;
    display: flex;
    gap: 8px;
  }
  .toolbar-actions :deep(.el-button) {
    flex: 1;
    min-height: 44px;
    margin-left: 0;
  }
  .toolbar-actions :deep(.el-button + .el-button) {
    margin-left: 0;
  }
  .projects.surface {
    padding: 4px 14px 14px;
  }
}
@media (max-width: 360px) {
  .account-panel .logout {
    padding-inline: 12px;
  }
}
</style>
