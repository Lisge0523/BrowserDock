import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { test } from 'node:test'

const read = (name) => readFileSync(new URL(`../${name}`, import.meta.url), 'utf8')
const squash = (text) => text.replace(/\s+/g, ' ').trim()
const evaluation = read('EvaluationPage.vue')
const profiles = read('ProfilesPage.vue')

test('E2：评测紧凑卡行的批次编号常显、单行省略并可复制', () => {
  const tpl = squash(evaluation)
  assert.ok(!tpl.includes('<details class="batch">'), '紧凑卡行不应再用默认折叠的 details 展示批次编号')
  assert.ok(!tpl.includes('<summary>批次编号</summary>'))
  assert.ok(
    tpl.includes(
      '<div class="eval-batch"> <span class="batch-label">批次编号</span> <code class="batch-id" :title="row.runId">{{ row.runId }}</code>',
    ),
    '批次编号应带完整文本与 title，始终渲染在卡行内',
  )
  assert.ok(tpl.includes(':aria-label="`复制批次编号 ${row.runId}`"'))
  assert.ok(tpl.includes('@click="copyRunId(row.runId)"'))
  assert.ok(tpl.includes('async function copyRunId(runId: string)'))
  assert.ok(tpl.includes('navigator.clipboard?.writeText'))
  assert.ok(tpl.includes('navigator.clipboard.writeText(runId)'))
  assert.ok(tpl.includes('fallbackCopy(runId)'))
  assert.ok(tpl.includes("ElMessage.success('批次编号已复制')"))
  assert.ok(tpl.includes("ElMessage.error('复制失败，请手动选择批次编号复制')"))
})

test('E2：批次编号不撑破 320/390 单列，桌面详细表与动作保持不变', () => {
  const tpl = squash(evaluation)
  assert.ok(
    tpl.includes(
      '.eval-batch { display: flex; align-items: center; gap: 6px; min-width: 0; max-width: 100%;',
    ),
  )
  assert.ok(
    tpl.includes(
      '.batch-id { flex: 1 1 auto; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap;',
    ),
    '长 runId 必须单行省略而不能换行撑高卡片',
  )
  assert.ok(tpl.includes('.evaluation-page .eval-batch .batch-copy { flex: none;'))
  assert.ok(
    tpl.includes(
      '.evaluation-page .eval-batch .batch-copy { min-height: 44px; padding-inline: 10px; }',
    ),
    '移动端复制按钮保持 44px 触控高度',
  )
  assert.ok(tpl.includes('<template v-if="!compact">'))
  assert.ok(
    tpl.includes('<el-table-column prop="runId" label="评测批次" min-width="150" show-overflow-tooltip />'),
  )
  assert.ok(tpl.includes('const compact = useCompactTable(1480)'))
  assert.ok(tpl.includes('openDetail(row.runId)'))
  assert.ok(tpl.includes('@click="cancelRun(row)"'))
  assert.ok(!/<details class="batch"/.test(evaluation))
})

test('P2：验证 loading 不再挂在「更多」触发按钮上，改由行内状态与菜单项表达', () => {
  const tpl = squash(profiles)
  const start = tpl.indexOf('<el-button class="more-button"')
  assert.ok(start > 0, '应存在「更多」触发按钮')
  const moreButton = tpl.slice(start, tpl.indexOf('更多 </el-button>', start))
  assert.ok(!moreButton.includes(':loading'), '「更多」不是被加载的操作，不能显示 loading')
  assert.ok(
    moreButton.includes(':disabled="verifyingId === row.profileId || deletingId === row.profileId"'),
    '验证中仍应禁用该行「更多」，避免并发打开菜单',
  )
  assert.ok(moreButton.includes('aria-haspopup="menu"'))
  assert.ok(moreButton.includes(':aria-expanded="openMenuId === row.profileId ? \'true\' : \'false\'"'))
  assert.ok(moreButton.includes(':data-profile-id="row.profileId"'))
  assert.ok(
    tpl.includes(
      "{{ verifyingId === row.profileId ? '验证中…' : (row.status === 'VALID' ? '重新验证' : '验证') }}",
    ),
    '验证菜单项在验证中应显示「验证中…」',
  )
  assert.ok(
    tpl.includes(
      '<p v-if="verifyingId === row.profileId" class="row-busy" role="status" aria-live="polite"> <span class="busy-dot" aria-hidden="true" /> 验证中… </p>',
    ),
    '验证明细应以行内状态区告知进度，并让读屏播报',
  )
  assert.ok(tpl.includes('.row-busy { display: flex; align-items: center; gap: 6px;'))
  assert.ok(tpl.includes('.busy-dot { flex: none;'))
  assert.ok(tpl.includes('@media (prefers-reduced-motion: reduce) { .busy-dot { animation: none; } }'))
})

test('P2：登录态失效时「加载」不可用原因对键盘/读屏可达，触发后仍只提示不加载', () => {
  const tpl = squash(profiles)
  const start = tpl.indexOf(':command="{ action: \'load\', row }"')
  assert.ok(start > 0, '应存在加载菜单项')
  const item = tpl.slice(start, tpl.indexOf('</el-dropdown-item>', start))
  assert.ok(item.includes('class="menu-load"'))
  assert.ok(item.includes(':class="{ \'menu-unavailable\': !canLoad(row) }"'))
  assert.ok(item.includes(':aria-label="'))
  assert.ok(item.includes('加载当前不可用：登录态已失效，请先点击页面登录或手工更新'))
  assert.ok(
    !item.includes(':disabled="!canLoad(row)"'),
    '不可加载项不能真正 disabled，否则 Element Plus 的 roving focus 会跳过它、点击也不触发原因提示',
  )
  assert.ok(item.includes('登录态已失效，请先点击「页面登录」或「手工更新」'))
  assert.ok(
    tpl.includes(
      "if (!canLoad(row)) { ElMessage.warning('登录态已过期或已登出，请先点击「页面登录」或「手工更新」') return }",
    ),
    'openLoad 守卫应保留，键盘触发不可用项时只给出同样口径的警告',
  )
  assert.ok(
    tpl.includes(
      ':global(.profiles-more-menu .el-dropdown-menu__item.menu-unavailable) { color: var(--muted); cursor: not-allowed; }',
    ),
  )
  assert.ok(
    tpl.includes(':global(.profiles-more-menu .el-dropdown-menu__item.menu-unavailable:focus-visible)'),
    '可聚焦的不可用项必须有清晰的焦点样式',
  )
})

test('P2：Esc 关闭菜单后焦点回到触发的「更多」按钮，卸载时移除监听', () => {
  const tpl = squash(profiles)
  assert.ok(tpl.includes('@visible-change="(visible: boolean) => handleMenuVisible(visible, row.profileId)"'))
  assert.ok(tpl.includes("const openMenuId = ref('')"))
  assert.ok(tpl.includes('function handleMenuVisible(visible: boolean, profileId: string)'))
  assert.ok(tpl.includes("if (event.key !== 'Escape' && event.key !== 'Esc') return"))
  assert.ok(tpl.includes('window.setTimeout(() => {'))
  assert.ok(tpl.includes('focusMoreButton(profileId)'))
  assert.ok(tpl.includes('.profiles-page .more-button[data-profile-id='))
  assert.ok(tpl.includes("window.addEventListener('keydown', handleMenuEscape, true)"))
  assert.ok(tpl.includes("window.removeEventListener('keydown', handleMenuEscape, true)"))
  assert.ok(tpl.includes('onBeforeUnmount('))
})
