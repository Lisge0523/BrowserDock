<template>
  <div class="result-panel">
    <div v-if="!run" class="result-empty">暂无运行记录，运行开始后会展示结果与证据。</div>

    <template v-else>
      <!-- 终态 / 失败 / 停止原因 -->
      <el-alert
        v-if="outcome && run.status !== 'SUCCEEDED'"
        :type="outcome.type"
        :title="outcome.title"
        :description="outcome.description"
        :closable="false"
        show-icon
        class="result-alert"
      />

      <!-- 运行未结束时的提示 -->
      <div v-if="!terminal && !run.result" class="result-running">
        运行尚未结束。结束后这里会展示结构化结果、失败原因与证据截图。
      </div>

      <!-- 成功或有结果 -->
      <div v-if="hasResult" class="result-block">
        <h2>任务结果</h2>
        <p v-if="summary" class="result-summary">{{ summary }}</p>
        <div v-if="records.length" class="data-wrap">
          <table>
            <thead>
              <tr>
                <th v-for="key in columns" :key="key">{{ key }}</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="(row, index) in records.slice(0, 100)" :key="index">
                <td v-for="key in columns" :key="key">{{ row[key] ?? '—' }}</td>
              </tr>
            </tbody>
          </table>
          <small v-if="records.length > 100">展示前 100 条，完整数据见下方。</small>
        </div>
        <details class="result-json" :open="!summary && !records.length">
          <summary>查看完整结果数据</summary>
          <pre class="result-pre">{{ prettyJson(run.result) }}</pre>
        </details>
      </div>
      <div v-else-if="terminal && run.status === 'SUCCEEDED'" class="result-block">
        <div class="result-block-title">结果</div>
        <div class="result-running">运行成功，但没有返回结构化结果数据。</div>
      </div>

      <!-- 指标 -->
      <details class="run-data">
        <summary>运行用量与时间</summary>
        <div class="result-metrics">
          <div class="metric">
            <span class="metric-label">Token 消耗</span>
            <span>{{ formatTokens(run.tokensUsed) }}</span>
          </div>
          <div class="metric">
            <span class="metric-label">开始时间</span>
            <span>{{ formatDateTime(run.startedAt) }}</span>
          </div>
          <div class="metric">
            <span class="metric-label">结束时间</span>
            <span>{{ formatDateTime(run.finishedAt) }}</span>
          </div>
          <div v-if="tokenDetail" class="metric metric-wide">
            <span class="metric-label">Token 明细</span>
            <span class="metric-value">{{ tokenDetail }}</span>
          </div>
          <div v-if="run.errorCode" class="metric metric-wide">
            <span class="metric-label">错误码</span>
            <span class="metric-value metric-code">{{ run.errorCode }}</span>
          </div>
          <div v-if="run.failureSeq" class="metric">
            <span class="metric-label">失败事件</span>
            <span class="metric-value">#{{ run.failureSeq }}</span>
          </div>
          <div v-if="run.errorMessage" class="metric metric-wide">
            <span class="metric-label">原始错误信息</span>
            <span class="metric-value">{{ run.errorMessage }}</span>
          </div>
          <div v-if="run.evidenceRetentionUntil" class="metric metric-wide">
            <span class="metric-label">证据保留至</span>
            <span class="metric-value">{{ formatDateTime(run.evidenceRetentionUntil) }}</span>
          </div>
        </div>
      </details>
      <!-- 证据截图 -->
      <div class="result-block">
        <div class="evidence-head">
          <div class="result-block-title">
            证据截图
            <span class="evidence-count">{{ screenshots.length }}</span>
          </div>
          <el-button size="small" text type="primary" :loading="artifactsLoading" @click="emit('retry-artifacts')">
            刷新证据
          </el-button>
        </div>
        <el-alert
          v-if="artifactsError"
          type="error"
          :closable="false"
          show-icon
          :title="`证据列表加载失败：${artifactsError}`"
          class="result-alert"
        />
        <div v-if="screenshots.length > 0" class="evidence-grid">
          <EvidenceScreenshot
            v-for="shot in screenshots"
            :key="shot.artifactKey || shot.seq"
            :run-id="run.runId"
            :seq="shot.seq"
            :content-path="shot.contentPath"
            :label="shotLabel(shot)"
            :file-name="shot.fileName"
            :size-bytes="shot.sizeBytes"
            :width="shot.width"
            :height="shot.height"
            :ts="shot.ts"
          />
        </div>
        <div v-else-if="artifactsLoading" class="result-empty">正在加载证据列表…</div>
        <div v-else class="result-empty">
          暂无证据截图。{{
            run.evidenceScreenshots && run.evidenceScreenshots.length > 0
              ? '运行详情中记录了证据帧，可点击「刷新证据」重试拉取。'
              : ''
          }}
        </div>
        <div
          v-if="
            screenshots.length > 0 &&
            run.evidenceScreenshots &&
            run.evidenceScreenshots.length > screenshots.length
          "
          class="evidence-tip"
        >
          run 详情中另有 {{ run.evidenceScreenshots.length - screenshots.length }} 张证据帧未出现在产物列表中。
        </div>
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { RunArtifact, RunDetail, TaskDetail } from '@contracts/types'
import EvidenceScreenshot from './EvidenceScreenshot.vue'
import {
  formatDateTime,
  formatTokens,
  isTerminalStatus,
  pickResultSummary,
  prettyJson,
} from '../presentation'
import { runFailMessage } from '../errorMessages'

const props = withDefaults(
  defineProps<{
    task: TaskDetail | null
    run: RunDetail | null
    artifacts: RunArtifact[]
    artifactsLoading?: boolean
    artifactsError?: string
  }>(),
  { artifactsLoading: false, artifactsError: '' },
)

const emit = defineEmits<{
  (e: 'retry-artifacts'): void
}>()

const terminal = computed(() => isTerminalStatus(props.run?.status))

const hasResult = computed(() => props.run !== null && props.run.result !== null && props.run.result !== undefined)

// 只将平坦记录表格化，保留原始返回值以便核对嵌套数据。
const records = computed<Record<string, unknown>[]>(() => {
  const data = props.run?.result
  if (!data) return []
  const flat = (row: unknown): row is Record<string, unknown> =>
    typeof row === 'object' && row !== null && !Array.isArray(row) &&
    Object.values(row).every(v => v == null || typeof v !== 'object')
  const items = [data.items, data.data, data.list, data.extracted].find(Array.isArray)
  if (items?.length && items.every(flat)) return items
  return flat(data) && Object.keys(data).length > 1 ? [data] : []
})
const columns = computed(() => [...new Set(records.value.slice(0, 100).flatMap(row => Object.keys(row)))])
const summary = computed(() => {
  const result = props.run?.result
  if (!result) return ''
  if (!records.value.length) return pickResultSummary(result)
  // 表格已展示数据本身，仅补充响应中独立的文字说明。
  if (records.value[0] === result) return ''
  const text = [result.summary, result.resultSummary, result.result, result.answer, result.output, result.text, result.message]
    .find((v) => typeof v === 'string' && v.trim())
  return typeof text === 'string' ? text : ''
})

const screenshots = computed(() => {
  const list = Array.isArray(props.artifacts) ? props.artifacts : []
  return list.filter((a) => a && a.kind === 'SCREENSHOT').slice().sort((a, b) => a.seq - b.seq)
})

const tokenDetail = computed(() => {
  const r = props.run
  if (!r) return ''
  const parts: string[] = []
  if (typeof r.inputTokens === 'number') parts.push(`输入 ${formatTokens(r.inputTokens)}`)
  if (typeof r.cachedTokens === 'number') parts.push(`其中缓存 ${formatTokens(r.cachedTokens)}`)
  if (typeof r.outputTokens === 'number') parts.push(`输出 ${formatTokens(r.outputTokens)}`)
  if (typeof r.budgetTokens === 'number') parts.push(`预算 ${formatTokens(r.budgetTokens)}`)
  return parts.join(' · ')
})

interface Outcome {
  type: 'success' | 'warning' | 'error' | 'info'
  title: string
  description: string
}

const outcome = computed<Outcome | null>(() => {
  const r = props.run
  if (!r) return null
  if (r.status === 'SUCCEEDED') {
    return { type: 'success', title: '任务成功完成', description: 'Agent 已结束执行并产出结果。' }
  }
  if (r.status === 'FAILED') {
    const reason = r.errorCode ? runFailMessage(r.errorCode) : ''
    const title = reason ? `任务失败：${reason}` : '任务执行失败'
    const description = r.errorMessage || (r.errorCode ? `错误码：${r.errorCode}` : '未提供更多错误信息。')
    return { type: 'error', title, description }
  }
  if (r.status === 'STOPPED') {
    const reason = r.errorCode ? runFailMessage(r.errorCode) : ''
    return {
      type: 'info',
      title: reason ? `任务已停止：${reason}` : '任务已停止',
      description: r.errorMessage || '任务被手动停止或按配置停止。',
    }
  }
  if (r.status === 'WAITING_CONFIG') {
    return {
      type: 'warning',
      title: '运行配置不可用，请重选后重新发起 run',
      description: '当前 run 无法继续，也不会自动更新配置；请到 Profile 页处理登录态，再重新提交一个新任务。',
    }
  }
  return null
})

function shotLabel(shot: RunArtifact): string {
  if (shot.step !== null && shot.step !== undefined) return `第 ${shot.step} 步`
  return `证据 #${shot.seq}`
}
</script>

<style scoped>
.result-panel {
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.result-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 4px 12px;
}
.result-title {
  font-size: 15px;
  font-weight: 600;
  color: var(--ink);
}
.result-sub {
  font-size: 12px;
  color: var(--muted);
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
}
.result-empty {
  padding: 18px 12px;
  text-align: center;
  font-size: 13px;
  color: var(--muted);
  background: var(--alt);
  border: 1px dashed var(--line);
  border-radius: 8px;
}
.result-running {
  font-size: 13px;
  line-height: 1.6;
  color: var(--muted);
}
.result-alert {
  margin-bottom: 2px;
}
.result-block {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.result-block-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--ink);
}
.result-summary {
  margin: 0;
  padding: 10px 12px;
  font-size: 14px;
  line-height: 1.65;
  color: var(--ink);
  white-space: pre-wrap;
  word-break: break-word;
  background: var(--picked);
  border: 1px solid var(--picked);
  border-radius: 8px;
}
.result-json {
  font-size: 12px;
  color: var(--muted);
}
.result-json summary {
  cursor: pointer;
  color: var(--el-color-primary);
  user-select: none;
}
.result-pre {
  margin: 8px 0 0;
  padding: 10px 12px;
  max-height: 260px;
  overflow: auto;
  font-size: 12px;
  line-height: 1.55;
  color: var(--ink);
  background: var(--alt);
  border: 1px solid var(--line);
  border-radius: 6px;
  white-space: pre-wrap;
  word-break: break-word;
}
.result-metrics {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(180px, 1fr));
  gap: 10px 16px;
  padding: 12px 14px;
  background: var(--alt);
  border: 1px solid var(--line);
  border-radius: 8px;
}
.metric {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}
.metric-wide {
  grid-column: span 2;
}
@media (max-width: 640px) {
  .metric-wide {
    grid-column: span 1;
  }
}
.metric-label {
  font-size: 12px;
  color: var(--muted);
}
.metric-value {
  font-size: 13px;
  line-height: 1.55;
  color: var(--ink);
  word-break: break-word;
}
.metric-code {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12px;
}
.evidence-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.evidence-count {
  margin-left: 6px;
  padding: 1px 8px;
  font-size: 12px;
  font-weight: 400;
  color: var(--muted);
  background: var(--soft);
  border-radius: 10px;
}
.evidence-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(220px, 1fr));
  gap: 12px;
}
.evidence-tip {
  font-size: 12px;
  line-height: 1.6;
  color: var(--el-color-warning);
}
h2 {
  margin: 0 0 10px;
  font-size: 18px;
}
.data-wrap {
  overflow-x: auto;
}
table {
  width: 100%;
  text-align: left;
  border-collapse: collapse;
}
th,
td {
  min-width: 110px;
  padding: 12px;
  border-bottom: 1px solid var(--line);
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
th {
  background: var(--soft);
  color: var(--muted);
  font-weight: 500;
}
.run-data summary {
  cursor: pointer;
  color: var(--muted);
  font-size: 13px;
}
.run-data[open] summary {
  margin-bottom: 10px;
}
.result-metrics {
  background: var(--soft);
}
</style>
