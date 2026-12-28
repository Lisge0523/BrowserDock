<template>
  <div class="limit-form">
    <div class="limit-grid">
      <div v-for="rule in LIMIT_RULES" :key="rule.field" class="limit-field">
        <label class="limit-label" :title="rule.hint" :for="inputId(rule.field)">
          {{ rule.label }}
        </label>
        <el-input
          :id="inputId(rule.field)"
          :model-value="textOf(rule.field)"
          type="number"
          :min="rule.min"
          :max="rule.max"
          :step="rule.field === 'budgetTokens' ? 10000 : 1"
          :disabled="disabled"
          :class="{ 'is-invalid': Boolean(errors[rule.field]) }"
          @update:model-value="onInput(rule.field, $event)"
        >
          <template #suffix>
            <span class="limit-unit">{{ rule.unit }}</span>
          </template>
        </el-input>
        <div v-if="errors[rule.field]" class="limit-error">{{ errors[rule.field] }}</div>
      </div>
    </div>
    <div class="limit-footer">
      <span :title="defaultSummary">达到任一上限时任务结束</span>
      <el-button size="small" text :disabled="disabled" @click="restoreDefaults">恢复默认</el-button>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import {
  LIMIT_RULES,
  defaultLimitForm,
  parseLimitInput,
  validateLimitForm,
  type LimitField,
  type LimitFormErrors,
  type LimitFormValue,
} from '../limitForm'

const props = withDefaults(
  defineProps<{
    modelValue: LimitFormValue
    disabled?: boolean
    /** 外部（提交时）补充的错误，会覆盖/合并内部校验。 */
    externalErrors?: LimitFormErrors
  }>(),
  { disabled: false, externalErrors: () => ({}) },
)

const emit = defineEmits<{
  (e: 'update:modelValue', value: LimitFormValue): void
}>()

const errors = computed<LimitFormErrors>(() => ({
  ...validateLimitForm(props.modelValue),
  ...props.externalErrors,
}))

const defaultSummary = computed(() =>
  LIMIT_RULES.map((rule) => `${rule.label} ${rule.defaultValue.toLocaleString('en-US')} ${rule.unit === 'tokens' ? '' : rule.unit}`.trim()).join(' · '),
)

function inputId(field: LimitField): string {
  return `m3-limit-${field}`
}

function textOf(field: LimitField): string {
  const v = props.modelValue[field]
  return v === null || v === undefined ? '' : String(v)
}

function onInput(field: LimitField, raw: unknown): void {
  emit('update:modelValue', { ...props.modelValue, [field]: parseLimitInput(raw) })
}

function restoreDefaults(): void {
  emit('update:modelValue', defaultLimitForm())
}
</script>

<style scoped>
.limit-form {
  margin-top: 18px;
  border-top: 1px solid var(--line);
  padding-top: 18px;
}
.limit-field {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(150px, 52%);
  align-items: center;
  margin-bottom: 12px;
}
.limit-unit,
.limit-footer {
  font-size: 12px;
  color: var(--muted);
}
.limit-footer {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.limit-error {
  grid-column: 1/-1;
  color: var(--el-color-danger);
  font-size: 12px;
}
</style>
