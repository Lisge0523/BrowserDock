<template>
  <div class="case-library">
    <div class="console-heading">
      <strong>从案例开始</strong>
      <el-button text :loading="loading" @click="reload">刷新案例</el-button>
    </div>
    <el-alert v-if="loadError" :title="loadError" type="warning" :closable="false" />
    <p v-if="!caseItems.length && !loading && !loadError">还没有可用案例，可以直接填写目标。</p>
    <CaseCard v-for="c in caseItems" :key="c.caseId" :case-item="c" @select="goCreateWithCase" />
    <details>
      <summary>直接输入任务目标</summary>
      <GoalInput v-model="goal" :rows="3" :maxlength="GOAL_MAX_LENGTH" @submit="goCreateWithGoal">
        <template #actions>
          <el-button type="primary" :disabled="!canCreateWithGoal" @click="goCreateWithGoal">继续设置</el-button>
        </template>
      </GoalInput>
    </details>
    <el-button v-if="!caseItems.length" @click="goCreatePlain">新建空白任务</el-button>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import type { CaseItem } from '@contracts/types'
import { listCases } from '@/api/m3/cases'
import { isAbortError } from '@/api/m3/http'
import GoalInput from './GoalInput.vue'
import CaseCard from './CaseCard.vue'
import { apiErrorMessage } from '../errorMessages'
import { buildGoalCreateQuery, buildTaskCreateLocation, GOAL_MAX_LENGTH } from '../createFlow'

const router = useRouter()

const goal = ref('')

const caseItems = ref<CaseItem[]>([])
const loading = ref(false)
const loadError = ref('')
let controller: AbortController | null = null
let loadSeq = 0

const canCreateWithGoal = computed(
  () => goal.value.trim().length > 0 && goal.value.trim().length <= GOAL_MAX_LENGTH,
)

async function reload(): Promise<void> {
  const mySeq = ++loadSeq
  controller?.abort()
  const abort = new AbortController()
  controller = abort
  loading.value = true
  loadError.value = ''
  try {
    const res = await listCases(abort.signal)
    if (mySeq !== loadSeq) return
    const items = Array.isArray(res?.items) ? res.items : []
    caseItems.value = items.filter((c): c is CaseItem => Boolean(c && c.caseId && c.title))
  } catch (err) {
    if (isAbortError(err) || mySeq !== loadSeq) return
    loadError.value = apiErrorMessage(err, '案例加载失败，请稍后重试')
  } finally {
    if (mySeq === loadSeq) loading.value = false
  }
}

function goCreateWithGoal(): void {
  if (!canCreateWithGoal.value) return
  // 与后端契约一致：最多 2000 字，整段带到创建页，不再截断到 1500。
  const query = buildGoalCreateQuery(goal.value)
  if (!query) return
  void router.push(buildTaskCreateLocation(query))
}

function goCreatePlain(): void {
  void router.push({ name: 'task-create' })
}

function goCreateWithCase(caseItem: CaseItem): void {
  const query: Record<string, string> = { caseId: caseItem.caseId }
  // 已填写的目标完整带到创建页：创建页在「手写目标 + caseId」并存时保留手写目标并提示可重新生成，
  // 避免点案例时非预期丢失用户输入；目标为空时仍按案例模板自动生成。
  const goalQuery = buildGoalCreateQuery(goal.value)
  if (goalQuery) query.goal = goalQuery.goal
  void router.push(buildTaskCreateLocation(query))
}

onBeforeUnmount(() => {
  loadSeq++
  controller?.abort()
})

onMounted(() => {
  void reload()
})
</script>

<style scoped>
.console-heading {
  margin: 0;
  border-bottom: 1px solid var(--line);
}
summary {
  cursor: pointer;
  padding: 16px 0;
  color: var(--el-color-primary);
}
</style>
