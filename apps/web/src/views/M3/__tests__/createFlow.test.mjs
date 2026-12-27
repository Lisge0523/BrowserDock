import assert from 'node:assert/strict'
import { after, test } from 'node:test'
import { fileURLToPath } from 'node:url'
import { createServer } from 'vite'
import { createMemoryHistory, createRouter } from 'vue-router'

// 复用应用 Vite 配置（@ / @contracts 别名、TS 转译）加载源码；不引入任何额外依赖。
const server = await createServer({
  root: fileURLToPath(new URL('../../../..', import.meta.url)),
  configFile: fileURLToPath(new URL('../../../../vite.config.ts', import.meta.url)),
  appType: 'custom',
  logLevel: 'error',
  server: { middlewareMode: true, hmr: false },
})
after(async () => {
  await server.close()
})

const {
  GOAL_MAX_LENGTH,
  GOAL_QUERY_MAX_ENCODED_LENGTH,
  buildGoalCreateQuery,
  buildRerunQuery,
  buildTaskCreateLocation,
  forwardTaskGoal,
  goalFromTaskCreateHash,
} = await server.ssrLoadModule('/src/views/M3/createFlow.ts')
const { emptyProfileChoice, resolveProfilePrefill, validateProfileSelection, buildProfilePayload } =
  await server.ssrLoadModule('/src/views/M3/profileSelection.ts')

test('目标上限与后端契约一致为 2000，不再截断到 1500', () => {
  assert.equal(GOAL_MAX_LENGTH, 2000)
  const goal1501 = '目'.repeat(1501)
  assert.deepEqual(buildGoalCreateQuery(goal1501), { goal: goal1501 })
  assert.equal(buildGoalCreateQuery(goal1501).goal.length, 1501)

  const goal2000 = '标'.repeat(2000)
  assert.deepEqual(buildGoalCreateQuery(goal2000), { goal: goal2000 })
  assert.equal(buildGoalCreateQuery(goal2000).goal.length, 2000)

  // 只 trim 首尾空白，不动正文
  const padded = `  ${'x'.repeat(1600)}  `
  assert.deepEqual(buildGoalCreateQuery(padded), { goal: 'x'.repeat(1600) })
})

test('空目标或超过 2000 字时拒绝跳转（不静默截断）', () => {
  assert.equal(buildGoalCreateQuery(''), null)
  assert.equal(buildGoalCreateQuery('   \n '), null)
  assert.equal(buildGoalCreateQuery('目'.repeat(2001)), null)
})

test('重选后重新发起：保留 goal/startUrl/title/caseId 并带上原 Profile', () => {
  const goal = '长目标'.repeat(500) + '尾部' // 1502 字，超过旧 1500 上限
  const task = {
    goal,
    startUrl: 'https://example.com/start',
    title: '标'.repeat(120),
    caseId: 'case-001',
    profileId: 'prof_shop',
    profileVersion: 3,
  }
  const query = buildRerunQuery(task)
  assert.equal(query.goal, goal)
  assert.equal(query.goal.length, 1502)
  assert.equal(query.startUrl, task.startUrl)
  assert.equal(query.title, '标'.repeat(100))
  assert.equal(query.title.length, 100)
  assert.equal(query.caseId, 'case-001')
  assert.equal(query.profileId, 'prof_shop')
  assert.equal(query.profileVersion, '3')
  // 不修改入参
  assert.equal(task.title.length, 120)
})

test('重选后重新发起：匿名任务不携带 Profile 参数', () => {
  const query = buildRerunQuery({
    goal: '打开示例站点',
    startUrl: 'https://example.com',
    title: '',
    caseId: null,
    profileId: null,
    profileVersion: null,
  })
  assert.deepEqual(query, { goal: '打开示例站点', startUrl: 'https://example.com' })
  assert.equal('profileId' in query, false)
  assert.equal('profileVersion' in query, false)
})

test('重选后重新发起：Profile 参数不完整/异常时原样交给创建页校验并提示，不静默丢弃', () => {
  const missingVersion = buildRerunQuery({
    goal: 'g',
    startUrl: 'https://example.com',
    title: 't',
    caseId: undefined,
    profileId: 'prof_shop',
    profileVersion: null,
  })
  assert.equal(missingVersion.profileId, 'prof_shop')
  assert.equal('profileVersion' in missingVersion, false)

  const zeroVersion = buildRerunQuery({
    goal: 'g',
    startUrl: 'https://example.com',
    title: '',
    caseId: '',
    profileId: 'prof_shop',
    profileVersion: 0,
  })
  assert.equal(zeroVersion.profileId, 'prof_shop')
  assert.equal(zeroVersion.profileVersion, '0')
})

const validProfile = {
  profileId: 'prof_shop',
  name: '商城账号',
  site: 'example.com',
  status: 'VALID',
  currentVersion: 3,
}

test('Profile 预填：原任务为匿名（未带参数）→ 匿名且无提示', () => {
  const result = resolveProfilePrefill('', '', [validProfile])
  assert.deepEqual(result, { choice: emptyProfileChoice(), pending: false, notice: '' })
})

test('Profile 预填：列表未加载时先按原 ID+版本暂存，标记 pending', () => {
  const result = resolveProfilePrefill('prof_shop', '3', null)
  assert.deepEqual(result, {
    choice: { mode: 'select', profileId: 'prof_shop', profileVersion: 3 },
    pending: true,
    notice: '',
  })
  // 版本号以数字传入同样接受
  assert.equal(resolveProfilePrefill('prof_shop', 3, undefined).pending, true)
})

test('Profile 预填：列表加载后原 Profile 仍有效且版本一致 → 选中原 Profile', () => {
  const result = resolveProfilePrefill('prof_shop', '3', [validProfile])
  assert.deepEqual(result, {
    choice: { mode: 'select', profileId: 'prof_shop', profileVersion: 3 },
    pending: false,
    notice: '',
  })
  assert.deepEqual(validateProfileSelection(result.choice, [validProfile]), {})
  assert.deepEqual(buildProfilePayload(result.choice, [validProfile]), {
    profileId: 'prof_shop',
    profileVersion: 3,
  })
})

test('Profile 预填：原 Profile 已不在当前项目 → 回退匿名并提示，不抛错', () => {
  const result = resolveProfilePrefill('prof_shop', '3', [
    { ...validProfile, profileId: 'prof_other' },
  ])
  assert.equal(result.pending, false)
  assert.deepEqual(result.choice, emptyProfileChoice())
  assert.match(result.notice, /prof_shop · v3/)
  assert.match(result.notice, /不在当前项目列表/)
  assert.match(result.notice, /已回退为匿名模式/)
  assert.equal(buildProfilePayload(result.choice, []), null)
})

test('Profile 预填：当前版本已变化（旧版本不可选）→ 回退匿名并提示新版本', () => {
  const result = resolveProfilePrefill('prof_shop', '3', [
    { ...validProfile, currentVersion: 4 },
  ])
  assert.equal(result.pending, false)
  assert.deepEqual(result.choice, emptyProfileChoice())
  assert.match(result.notice, /v3/)
  assert.match(result.notice, /当前版本已变为 v4/)
  assert.match(result.notice, /已回退为匿名模式/)
})

test('Profile 预填：状态不可用（过期/未验证/登录失效）→ 回退匿名并提示对应状态', () => {
  for (const [status, label] of [
    ['EXPIRED', '已过期'],
    ['UNVERIFIED', '未验证'],
    ['LOGGED_OUT', '登录态失效'],
  ]) {
    const result = resolveProfilePrefill('prof_shop', '3', [{ ...validProfile, status }])
    assert.equal(result.pending, false)
    assert.deepEqual(result.choice, emptyProfileChoice())
    assert.match(result.notice, new RegExp(label))
    assert.match(result.notice, /不可用于新任务/)
    assert.match(result.notice, /已回退为匿名模式/)
  }
})

test('Profile 预填：参数不完整或格式不合法 → 回退匿名并提示，不抛错', () => {
  const cases = [
    ['prof_shop', null],
    ['prof_shop', ''],
    ['prof_shop', '0'],
    ['prof_shop', '-1'],
    ['prof_shop', '1.5'],
    ['prof_shop', 'abc'],
    ['bad-id', '2'],
    [`prof_${'a'.repeat(65)}`, '1'],
    ['', '2'],
  ]
  for (const [id, version] of cases) {
    const result = resolveProfilePrefill(id, version, [validProfile])
    assert.equal(result.pending, false, `${id}/${version}`)
    assert.deepEqual(result.choice, emptyProfileChoice(), `${id}/${version}`)
    assert.match(result.notice, /不完整或格式不合法/, `${id}/${version}`)
    assert.match(result.notice, /已回退为匿名模式/, `${id}/${version}`)
  }
})

test('Profile 预填：有效的带前导/尾随空白 ID 会被 trim 后匹配', () => {
  const result = resolveProfilePrefill('  prof_shop  ', ' 3 ', [validProfile])
  assert.deepEqual(result.choice, { mode: 'select', profileId: 'prof_shop', profileVersion: 3 })
  assert.equal(result.notice, '')
})

test('创建页跳转：长目标改放 same-origin hash，短目标继续走 query 且保留其它参数', () => {
  const longGoal = '长'.repeat(2000)
  const location = buildTaskCreateLocation({
    goal: longGoal,
    caseId: 'case-001',
    startUrl: 'https://example.com/start',
  })
  assert.equal(location.name, 'task-create')
  assert.equal('goal' in location.query, false)
  assert.equal(location.query.caseId, 'case-001')
  assert.equal(location.query.startUrl, 'https://example.com/start')
  assert.match(location.hash, /^#goal=[A-Za-z0-9_-]+$/)
  assert.equal(location.hash.includes('%'), false)
  assert.ok(location.hash.length > GOAL_QUERY_MAX_ENCODED_LENGTH)
  assert.equal(goalFromTaskCreateHash(location.hash), longGoal)

  const short = buildTaskCreateLocation({ goal: '打开示例站点', caseId: 'case-001' })
  assert.equal(short.query.goal, '打开示例站点')
  assert.equal(short.hash, undefined)
  assert.equal(goalFromTaskCreateHash(short.hash), '')

  const ascii = 'a'.repeat(2000)
  const asciiLocation = buildTaskCreateLocation({ goal: ascii })
  assert.equal(asciiLocation.query.goal, ascii)
  assert.equal(asciiLocation.hash, undefined)
})

test('创建页 hash 目标：重新发起的长目标可完整读回，畸形 hash 不影响普通创建', () => {
  const task = {
    goal: '重选目标'.repeat(500),
    startUrl: 'https://example.com/start',
    title: '标题',
    caseId: 'case-001',
    profileId: 'prof_shop',
    profileVersion: 3,
  }
  const location = buildTaskCreateLocation(buildRerunQuery(task))
  assert.equal(location.hash !== undefined, true)
  assert.equal(location.query.caseId, 'case-001')
  assert.equal(location.query.profileId, 'prof_shop')
  assert.equal(location.query.profileVersion, '3')
  assert.equal(goalFromTaskCreateHash(location.hash), task.goal)

  const special = 'a+b & c=d #e %F0 中文'
  const specialLoc = buildTaskCreateLocation({ goal: `${special}${'x'.repeat(2050)}` })
  assert.equal(goalFromTaskCreateHash(specialLoc.hash), `${special}${'x'.repeat(2050)}`)
  assert.equal(goalFromTaskCreateHash(''), '')
  assert.equal(goalFromTaskCreateHash('#section-1'), '')
  assert.equal(goalFromTaskCreateHash('#goal='), '')
  assert.equal(goalFromTaskCreateHash('#goal=***'), '')
  assert.equal(goalFromTaskCreateHash('#goal=SGVsbG8='), '')
  assert.equal(goalFromTaskCreateHash('#goal=_w'), '')
})

test('未登录及 401 回跳时，2000 字长目标始终留在片段，刷新登录页后可读回', async () => {
  const goal = '测'.repeat(2000)
  const location = buildTaskCreateLocation({
    goal, title: '题'.repeat(100), profileId: 'prof_demo', profileVersion: '1', startUrl: 'https://example.com/',
  })
  function makeRouter() {
    const router = createRouter({
      history: createMemoryHistory(),
      routes: [
        { path: '/tasks/new', name: 'task-create', component: {} },
        { path: '/login', component: {} },
        { path: '/settings', component: {} },
      ],
    })
    router.beforeEach(forwardTaskGoal)
    return router
  }
  for (const unauthenticated of [true, false]) {
    const router = makeRouter()
    if (unauthenticated) {
      router.beforeEach((to) => to.path === '/login' || { path: '/login', query: { redirect: to.fullPath } })
      await router.push(location)
    } else {
      await router.push(location)
      await router.replace({ path: '/login', query: { redirect: router.currentRoute.value.fullPath } })
    }
    const login = router.currentRoute.value
    assert.equal(login.path, '/login')
    assert.equal(login.hash, location.hash)
    assert.equal(login.query.redirect, router.resolve(location).fullPath.split('#')[0])
    const requestPath = login.fullPath.split('#')[0]
    assert.ok(requestPath.length < 2048)
    assert.ok(!requestPath.includes(location.hash.slice(6)))
    const refreshed = makeRouter()
    await refreshed.push(login.fullPath)
    await refreshed.replace(refreshed.currentRoute.value.query.redirect)
    assert.equal(goalFromTaskCreateHash(refreshed.currentRoute.value.hash), goal)
    assert.equal(refreshed.currentRoute.value.query.profileId, 'prof_demo')
    await refreshed.push(login.fullPath)
    await refreshed.replace('/settings')
    assert.equal(refreshed.currentRoute.value.hash, '')
  }
})

test('创建页 hash 长目标：经 vue-router push、刷新/重新解析后含特殊字符仍完整', async () => {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', name: 'home', component: { template: '<div />' } },
      { path: '/tasks/new', name: 'task-create', component: { template: '<div />' } },
    ],
  })
  const goal = `请打开 https://example.com/path?a=1&b=2#frag 并搜索 C++ 与 A&B，100% 完成 😀：${'长'.repeat(1550)}`
  assert.ok(goal.length <= GOAL_MAX_LENGTH)
  const location = buildTaskCreateLocation({ goal, caseId: 'case-001', title: '特殊字符目标' })
  assert.match(location.hash, /^#goal=[A-Za-z0-9_-]+$/)

  await router.push(location)
  await router.isReady()
  assert.equal(goalFromTaskCreateHash(router.currentRoute.value.hash), goal)

  // 模拟刷新/重新打开：vue-router 会重新解析并规范化地址
  const reloaded = router.resolve(router.currentRoute.value.fullPath)
  assert.equal(reloaded.name, 'task-create')
  assert.equal(reloaded.query.caseId, 'case-001')
  assert.equal(reloaded.query.goal, undefined)
  assert.equal(goalFromTaskCreateHash(reloaded.hash), goal)
  assert.equal(router.resolve(location).hash, router.currentRoute.value.hash)
})
