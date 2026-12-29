<template>
  <div class="m2-toolbar">
    <el-button type="primary" @click="open">新建会话</el-button>

    <el-dialog
      class="form-dialog"
      v-model="visible"
      title="新建浏览器会话"
      width="min(640px, calc(100vw - 24px))"
      :close-on-click-modal="false"
      @closed="reset"
    >
      <el-form class="session-form" label-position="top" :disabled="submitting">
        <el-form-item label="视口">
          <el-radio-group v-model="viewportPreset" class="viewport-options">
            <el-radio-button value="1280x720">1280 × 720</el-radio-button>
            <el-radio-button value="1920x1080">1920 × 1080</el-radio-button>
            <el-radio-button value="custom">自定义</el-radio-button>
          </el-radio-group>
          <div v-if="viewportPreset === 'custom'" class="custom-viewport" ref="customSize">
            <el-input-number v-model="customWidth" :min="1" :step="10" controls-position="right" />
            <span class="times">×</span>
            <el-input-number v-model="customHeight" :min="1" :step="10" controls-position="right" />
          </div>
        </el-form-item>

        <el-form-item label="用途">
          <el-radio-group v-model="purpose" class="purpose-options">
            <el-radio value="run">执行任务</el-radio>
            <el-radio value="verify">验证登录态</el-radio>
          </el-radio-group>
          <div class="hint">验证登录态时也可以使用匿名会话。</div>
        </el-form-item>
        <details class="form-options">
          <summary>录制与回收<small>{{ recordingEnabled ? recordingFps + ' fps' : '不录像' }} · {{ idleTimeoutSeconds }} 秒后回收</small></summary>
          <el-form-item label="空闲回收">
            <el-input-number
              v-model="idleTimeoutSeconds"
              :min="60"
              :max="3600"
              :step="60"
              controls-position="right"
              class="w-160"
            />
            <span class="unit">秒</span>
            <div class="hint">超时后会话将自动停止。仅观看画面不会重置计时。</div>
          </el-form-item>

          <el-form-item label="录像">
            <el-switch v-model="recordingEnabled" />
            <template v-if="recordingEnabled">
              <span class="unit">关键帧</span>
              <el-select v-model="recordingFps" class="w-120">
                <el-option v-for="fps in [2, 5, 10]" :key="fps" :label="`${fps} fps`" :value="fps" />
              </el-select>
              <div class="hint">仅影响回放的关键帧采样频率，实时画面不受影响。</div>
            </template>
          </el-form-item>
        </details>

        <details ref="references" class="form-options">
          <summary>登录档案与业务标识<small>{{ profileRef.trim() ? '已指定档案' : '匿名会话' }}</small></summary>
          <el-form-item label="登录档案引用">
            <el-input
              v-model="profileRef"
              placeholder="例如 prf_xxx@v1（选填）"
              maxlength="96"
              clearable
              class="w-full"
            />
            <div class="hint">留空将创建匿名会话。填写档案引用可加载已保存的登录态。</div>
          </el-form-item>

          <el-form-item label="业务标识">
            <el-input
              v-model="correlationId"
              placeholder="可填写任务运行 ID，便于查找关联会话"
              maxlength="64"
              clearable
              class="w-full"
            />
          </el-form-item>
        </details>
      </el-form>

      <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon class="m2-alert" />

      <template #footer>
        <div class="dialog-footer">
          <el-button @click="visible = false">取消</el-button>
          <el-button type="primary" :loading="submitting" @click="submit">创建</el-button>
        </div>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { createSession, readableError } from './api'
import type { SessionResponse } from '@contracts/types'

/**
 * 新建会话（详细设计 §7 的 SessionToolbar）。
 *
 * 为什么所有字段都给了默认值：这一页是给人和演示用的，进来说"建一个"就该能建成。
 * 但每个默认值都得在界面上写清它的含义——尤其「空闲回收」和「用途」，
 * 这两个是验收时最容易被追问"为什么 10 分钟就没了"的地方。
 *
 * 不做的：allowedDomains（导航白名单由 M3 按任务传，人工点两下用不上）、
 * 批量创建（一期没有这个需求，多会话靠多点几次）。
 */
const emit = defineEmits<{ created: [session: SessionResponse] }>()

const visible = ref(false)
const submitting = ref(false)
const error = ref('')

const viewportPreset = ref<'1280x720' | '1920x1080' | 'custom'>('1280x720')
const customSize = ref<HTMLElement>()
watch(viewportPreset, async preset => {
  if (preset !== 'custom') return
  await nextTick()
  customSize.value?.querySelector('input')?.focus()
})
const customWidth = ref(1280)
const customHeight = ref(720)
const idleTimeoutSeconds = ref(600)
const recordingEnabled = ref(true)
const recordingFps = ref(2)
const purpose = ref<'run' | 'verify'>('run')
const references = ref<HTMLDetailsElement>()
const profileRef = ref('')
const correlationId = ref('')

/** 契约 pattern：^prf_[A-Za-z0-9_]+@v[1-9][0-9]*$。前端先挡一道，省一次 400 往返。 */
const PROFILE_REF_PATTERN = /^prf_[A-Za-z0-9_]+@v[1-9][0-9]*$/

const viewport = computed(() => {
  if (viewportPreset.value === '1280x720') {
    return { width: 1280, height: 720 }
  }
  if (viewportPreset.value === '1920x1080') {
    return { width: 1920, height: 1080 }
  }
  return { width: customWidth.value, height: customHeight.value }
})

function open(): void {
  visible.value = true
}

function reset(): void {
  error.value = ''
  submitting.value = false
}

async function submit(): Promise<void> {
  error.value = ''

  const ref = profileRef.value.trim()
  if (ref && !PROFILE_REF_PATTERN.test(ref)) {
    if (references.value) {
      references.value.open = true
      await nextTick()
      references.value.querySelector('input')?.focus()
    }
    error.value = '登录档案引用的格式是 prf_<id>@v<版本号>，例如 prf_abc123@v1。'
    return
  }

  submitting.value = true
  try {
    const session = await createSession({
      viewport: viewport.value,
      idleTimeoutSeconds: idleTimeoutSeconds.value,
      recording: recordingEnabled.value
        ? { enabled: true, mode: 'KEYFRAMES', fps: recordingFps.value }
        : { enabled: false },
      purpose: purpose.value,
      // 空串不发：契约里这几个字段是「没传就没有」，发空串等于传了一个非法值。
      ...(ref ? { profileRef: ref } : {}),
      ...(correlationId.value.trim() ? { correlationId: correlationId.value.trim() } : {}),
    })

    visible.value = false
    ElMessage.success(
      session.status === 'READY'
        ? `会话已就绪：${session.sessionId.slice(0, 8)}`
        : `已提交创建：${session.sessionId.slice(0, 8)}（${session.status}）`,
    )
    emit('created', session)
  } catch (reason) {
    error.value = readableError(reason)
  } finally {
    submitting.value = false
  }
}
</script>

<style scoped>
.m2-toolbar {
  display: inline-flex;
}

.session-form :deep(.el-form-item) {
  margin-bottom: 18px;
}

.session-form :deep(.el-form-item__label) {
  margin-bottom: 6px;
  height: auto;
  line-height: 1.5;
  font-size: 13px;
  font-weight: 500;
  color: var(--muted);
}

.session-form :deep(.el-form-item__content) {
  flex-wrap: wrap;
  align-items: center;
  row-gap: 6px;
}

/* 视口预设：从 Element 的连体段控改成一组独立的浅色胶囊，选中态用单一蓝 */
.viewport-options {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  --el-radio-button-bg-color: var(--paper);
  --el-radio-button-text-color: var(--ink);
  --el-radio-button-border-color: var(--line);
  --el-radio-button-checked-bg-color: var(--action-soft);
  --el-radio-button-checked-text-color: var(--action-text);
  --el-radio-button-checked-border-color: transparent;
}

.viewport-options :deep(.el-radio-button__inner) {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-height: 38px;
  padding: 0 14px;
  font-size: 13px;
  font-weight: 500;
  line-height: 1;
  border: 1px solid var(--line) !important;
  border-radius: var(--radius-pill) !important;
  background: var(--paper);
  color: var(--ink);
  box-shadow: none !important;
  transition: background-color 0.18s var(--ease-out), color 0.18s var(--ease-out), border-color 0.18s var(--ease-out);
}

.viewport-options :deep(.el-radio-button__original-radio:checked + .el-radio-button__inner) {
  background: var(--action-soft) !important;
  border-color: var(--action-text) !important;
  color: var(--action-text) !important;
  box-shadow: none !important;
}

.viewport-options :deep(.el-radio-button:focus-visible .el-radio-button__inner) {
  outline: 2px solid var(--action);
  outline-offset: 2px;
}

.purpose-options {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 2px 20px;
}

.purpose-options :deep(.el-radio) {
  height: 36px;
  margin-right: 0;
}

.purpose-options :deep(.el-radio__label) {
  font-size: 13.5px;
  color: var(--ink);
}

.custom-viewport {
  display: flex;
  width: min(100%, 380px);
  align-items: center;
  gap: 10px;
  margin-top: 10px;
}

.custom-viewport :deep(.el-input-number) {
  flex: 1;
  min-width: 0;
  width: auto;
}

.times {
  color: var(--muted);
  font-size: 13px;
}

.w-120 {
  width: 112px;
  margin-left: 8px;
}

.w-160 {
  width: 160px;
  max-width: 100%;
}

.w-full {
  width: 100%;
}

.unit {
  margin-left: 8px;
  color: var(--muted);
  font-size: 13px;
  white-space: nowrap;
}

.hint {
  flex: 0 0 100%;
  width: 100%;
  margin-top: 2px;
  color: var(--muted);
  font-size: 12.5px;
  line-height: 1.65;
}

.m2-alert {
  margin-top: 4px;
  border-radius: var(--radius-sm);
}

.dialog-footer {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}

.dialog-footer :deep(.el-button) {
  margin-left: 0;
  min-width: 76px;
}

@media (max-width: 640px) {
  .session-form :deep(.el-form-item) {
    margin-bottom: 16px;
  }
  .viewport-options :deep(.el-radio-button__inner) {
    min-height: 44px;
    padding-inline: 14px;
  }
  .purpose-options :deep(.el-radio) {
    height: 44px;
  }
  .session-form :deep(.el-input__wrapper),
  .session-form :deep(.el-select__wrapper) {
    min-height: 44px;
  }
  .session-form :deep(.el-input-number .el-input__wrapper) {
    padding-left: 6px;
    padding-right: 36px;
  }
  .session-form :deep(.el-input-number__increase),
  .session-form :deep(.el-input-number__decrease) {
    width: 34px;
  }
  .w-160 {
    flex: 1 1 120px;
    width: auto;
    min-width: 0;
  }
  .w-120 {
    flex: 1 1 88px;
    width: auto;
    min-width: 90px;
  }
  .dialog-footer :deep(.el-button) {
    flex: 1;
    min-height: 46px;
  }
}
</style>
