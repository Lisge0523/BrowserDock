<template>
  <section class="workflow-preview" aria-label="目标预览">
    <h3>目标预览</h3>
    <p class="goal" :class="{ placeholder: !renderedGoal }">
      {{ renderedGoal || '填写任务目标后，这里会显示替换结果。' }}
    </p>
    <span v-if="url" class="addr">{{ render(url) }}</span>
    <small v-if="missing.length" class="missing">还需填写 {{ missing.join('、') }}</small>
  </section>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { WorkflowInputParam } from '@contracts/types'

const props = defineProps<{
  goal: string
  url: string
  params: WorkflowInputParam[]
  values?: Record<string, string>
}>()

// 按服务端声明顺序替换，空白输入回退到默认值。仅生成预览，不发起任务或访问网址。
const replacements = computed(() =>
  props.params
    .filter((p) => p.name)
    .map((p) => {
      const raw = props.values?.[p.name]
      const value = typeof raw === 'string' && raw.trim() ? raw : String(p.default ?? '')
      return { name: p.name, value: value.trim() ? value : '', required: p.required }
    }),
)
const missing = computed(() => replacements.value.filter((p) => p.required && !p.value).map((p) => p.name))
const renderedGoal = computed(() => render(props.goal))

function render(template: string) {
  let out = template
  for (const { name, value, required } of replacements.value) {
    if (required && !value) continue
    const token = '{' + name + '}'
    // 参数值也可能包含其他占位符，限制预览长度，避免嵌套替换撑满页面。
    let index = 0,
      next = '',
      at = out.indexOf(token)
    while (at !== -1 && next.length < 2048) {
      next += out.slice(index, at) + value.slice(0, 2048)
      index = at + token.length
      at = out.indexOf(token, index)
    }
    out = next + out.slice(index)
    if (out.length > 2048) return out.slice(0, 2048) + '…'
  }
  return out
}
</script>

<style scoped>
.workflow-preview {
  padding: 14px 16px 15px;
  border-radius: 14px;
  background: var(--soft);
  overflow-wrap: anywhere;
}
h3 {
  margin: 0 0 8px;
  color: var(--muted);
  font-size: 12px;
  font-weight: 600;
  line-height: 1.4;
  letter-spacing: 0;
}
.goal {
  margin: 0;
  color: var(--ink);
  font-size: 14px;
  line-height: 1.7;
  white-space: pre-wrap;
}
.goal.placeholder {
  color: var(--muted);
}
.addr {
  display: block;
  margin-top: 10px;
  padding-top: 10px;
  border-top: 1px solid var(--line);
  color: var(--muted);
  font-family: var(--mono);
  font-size: 12px;
  line-height: 1.6;
}
.missing {
  display: inline-block;
  margin-top: 10px;
  padding: 3px 10px;
  border-radius: var(--radius-pill);
  background: color-mix(in srgb, var(--el-color-warning) 12%, var(--paper));
  color: var(--el-color-warning);
  font-size: 12px;
  font-weight: 600;
  line-height: 1.5;
}
</style>
