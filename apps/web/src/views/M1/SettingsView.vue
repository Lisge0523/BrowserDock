<template>
  <div class="settings-page">
    <header class="console-heading">
      <div>
        <h1>项目设置</h1>
        <p v-if="user">{{ user.displayName }}　{{ user.email }}</p>
      </div>
      <el-button :disabled="!user" @click="logout">退出登录</el-button>
    </header>
    <el-alert v-if="errorText" :title="errorText" type="error" :closable="false" show-icon class="notice" />

    <el-form :inline="true" class="toolbar surface" @submit.prevent="create">
      <el-form-item label="新建项目">
        <el-input
          v-model="newName"
          maxlength="100"
          placeholder="项目名称，1–100 字"
          clearable
          class="name-input"
          @keyup.enter="create"
        />
      </el-form-item>
      <el-form-item>
        <el-button type="primary" :loading="creating" :disabled="!user" @click="create">创建</el-button>
        <el-button :loading="loading" :disabled="!user" @click="load">刷新</el-button>
      </el-form-item>
    </el-form>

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
            <el-tag size="small" :type="row.role === 'OWNER' ? 'success' : 'info'">{{ row.role }}</el-tag>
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
            <span>{{ row.role }} · {{ row.id === currentId ? '使用中' : '未选中' }}</span>
          </div>
          <el-button size="small" :disabled="row.id === currentId" @click="useProject(row.id)">设为当前</el-button>
        </template>
      </el-table-column>
    </el-table>

    <p class="hint">切换项目后，任务、会话与登录档案将随当前项目切换。</p>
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
const compact = useCompactTable(900)
</script>

<style scoped>
.settings-page {
  max-width: 1100px;
  margin: 0 auto;
  overflow-wrap: anywhere;
}
.toolbar {
  margin: 0 0 22px;
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  align-items: center;
}
.toolbar :deep(.el-form-item) {
  margin: 0;
}
.toolbar :deep(.el-form-item:first-child) {
  flex: 1 1 260px;
}
.toolbar :deep(.el-form-item__content) {
  min-width: 0;
}
.hint,
.muted {
  color: var(--muted);
  font-size: 13px;
}
.notice {
  margin-bottom: 16px;
}
@media (max-width: 900px) {
  .toolbar :deep(.el-form-item) {
    display: flex;
  }
}
</style>
