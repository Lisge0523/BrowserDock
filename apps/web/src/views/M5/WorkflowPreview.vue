<template>
  <section class="workflow-preview">
    <h3>目标预览</h3>
    <p>{{ render(goal) || '填写任务目标后，这里会显示替换结果。' }}</p>
    <span class="addr" v-if="url">{{ render(url) }}</span>
    <small v-if="missing.length">还需填写 {{ missing.join('、') }}</small>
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
  padding: 16px 18px;
  margin-bottom: 18px;
  border-radius: 15px;
  background: var(--picked);
  overflow-wrap: anywhere;
}
h3 {
  font-size: 14px;
  margin: 0 0 7px;
}
p {
  line-height: 1.7;
  margin: 0;
  white-space: pre-wrap;
}
.addr,
small {
  display: block;
  font-size: 12px;
  color: var(--muted);
  margin-top: 8px;
}
small {
  color: var(--el-color-warning);
}
</style>
