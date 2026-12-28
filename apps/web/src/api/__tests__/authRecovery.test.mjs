import assert from 'node:assert/strict'
import { after, beforeEach, test } from 'node:test'
import { fileURLToPath } from 'node:url'
import { createServer } from 'vite'

// 用最小内存 localStorage 桩模拟浏览器会话存储（session.ts 读取 window.localStorage）。
class MemoryStorage {
  #map = new Map()
  get length() {
    return this.#map.size
  }
  getItem(key) {
    return this.#map.has(key) ? this.#map.get(key) : null
  }
  setItem(key, value) {
    this.#map.set(String(key), String(value))
  }
  removeItem(key) {
    this.#map.delete(key)
  }
  clear() {
    this.#map.clear()
  }
  key(index) {
    return [...this.#map.keys()][index] ?? null
  }
}

const storage = new MemoryStorage()
globalThis.window = { localStorage: storage }

const realFetch = globalThis.fetch
let fetchImpl = async () => {
  throw new Error('fetch not mocked')
}
globalThis.fetch = (...args) => fetchImpl(...args)

const server = await createServer({
  root: fileURLToPath(new URL('../../..', import.meta.url)),
  configFile: fileURLToPath(new URL('../../../vite.config.ts', import.meta.url)),
  appType: 'custom',
  logLevel: 'error',
  server: { middlewareMode: true, hmr: false },
})

const { request, ApiError } = await server.ssrLoadModule('/src/api/m3/http.ts')
const { fetchArtifactBlob } = await server.ssrLoadModule('/src/api/m3/artifacts.ts')
const { listProfiles } = await server.ssrLoadModule('/src/api/m3/profiles.ts')
const { getProjectId, getToken, setProjectId, setToken } = await server.ssrLoadModule('/src/api/session.ts')
const {
  handleUnauthorized,
  installUnauthorizedRecovery,
  resetUnauthorizedRecoveryForTest,
  sanitizeLoginRedirect,
} = await server.ssrLoadModule('/src/api/authRecovery.ts')

after(async () => {
  resetUnauthorizedRecoveryForTest()
  globalThis.fetch = realFetch
  delete globalThis.window
  await server.close()
})

const currentPath = { value: '/tasks/t1' }
const navigations = []

function installHooks(navigate) {
  installUnauthorizedRecovery({
    getCurrentPath: () => currentPath.value,
    navigateToLogin:
      navigate ??
      ((redirect) => {
        navigations.push(redirect)
        return Promise.resolve()
      }),
  })
}

function jsonResponse(status, body) {
  const payload = typeof body === 'string' ? body : JSON.stringify(body)
  return {
    ok: status >= 200 && status < 300,
    status,
    text: async () => payload,
  }
}

beforeEach(() => {
  storage.clear()
  navigations.length = 0
  currentPath.value = '/tasks/t1'
  resetUnauthorizedRecoveryForTest()
  installHooks()
  setToken('tok-old')
  setProjectId('proj-1')
})

test('受保护接口 401：清 token 与 projectId，跳转登录并带当前完整路径回跳，同时仍抛 ApiError', async () => {
  currentPath.value = '/tasks/t1?tab=events#latest'
  fetchImpl = async () => jsonResponse(401, { status: 401, title: 'Unauthorized', code: 'unauthorized' })
  await assert.rejects(
    () => request('/tasks/t1'),
    (err) => err instanceof ApiError && err.status === 401 && err.code === 'unauthorized',
  )
  assert.equal(getToken(), null)
  assert.equal(getProjectId(), null)
  assert.deepEqual(navigations, ['/tasks/t1?tab=events#latest'])
})

test('重新发起时 Profile 预填 401 清理会话，登录后可返回原任务创建页', async () => {
  currentPath.value = '/tasks/new?profileId=prof_demo&profileVersion=1'
  fetchImpl = async (url, options) => {
    assert.equal(url, '/api/profiles')
    assert.equal(options.headers.get('X-Project-Id'), 'proj-1')
    assert.equal(options.headers.get('Authorization'), 'Bearer tok-old')
    return jsonResponse(401, { code: 'unauthorized' })
  }
  await assert.rejects(listProfiles(), (err) => err instanceof ApiError && err.status === 401)
  assert.equal(getToken(), null)
  assert.equal(getProjectId(), null)
  assert.deepEqual(navigations, [currentPath.value])
})

test('Profile 预填旧会话的 401 不能覆盖重新登录后的项目', async () => {
  fetchImpl = async () => {
    setToken('new-session')
    setProjectId('new-project')
    return jsonResponse(401, { code: 'unauthorized' })
  }
  await assert.rejects(listProfiles(), (err) => err.status === 401)
  assert.equal(getToken(), 'new-session')
  assert.equal(getProjectId(), 'new-project')
  assert.deepEqual(navigations, [])
})

test('并发 401 只清理/跳转一次（避免重复跳转与循环）', async () => {
  fetchImpl = async () => jsonResponse(401, { status: 401, title: 'Unauthorized' })
  const results = await Promise.allSettled([
    request('/tasks/t1'),
    request('/tasks/t1/runs/current'),
    request('/runs/r1/events?afterSeq=0&limit=200'),
  ])
  assert.equal(results.length, 3)
  for (const r of results) {
    assert.equal(r.status, 'rejected')
    assert.equal(r.reason.status, 401)
  }
  assert.equal(navigations.length, 1)
  assert.equal(navigations[0], '/tasks/t1')
  assert.equal(getToken(), null)
  assert.equal(getProjectId(), null)
})

test('迟到的旧请求 401：本地已换成新 token（重新登录/切账号）时不清新会话、不跳转', async () => {
  let release
  fetchImpl = () => new Promise((resolve) => {
    release = resolve
  })
  currentPath.value = '/tasks/t1'
  const pending = request('/tasks/t1')
  // 请求在途期间重新登录为另一个账号
  setToken('tok-new')
  setProjectId('proj-new')
  release(jsonResponse(401, { status: 401, title: 'Unauthorized' }))
  await assert.rejects(pending, (err) => err.status === 401 && err instanceof ApiError)
  assert.equal(getToken(), 'tok-new')
  assert.equal(getProjectId(), 'proj-new')
  assert.equal(navigations.length, 0)
})

test('已在 /login 时收到 401：只清过期会话，不再跳转（避免 redirect=/login 循环）', async () => {
  currentPath.value = '/login?redirect=%2Ftasks%2Ft1'
  fetchImpl = async () => jsonResponse(401, { status: 401, title: 'Unauthorized' })
  await assert.rejects(() => request('/tasks/t1'), (err) => err.status === 401)
  assert.equal(getToken(), null)
  assert.equal(getProjectId(), null)
  assert.equal(navigations.length, 0)
})

test('登录/注册接口自身的 401 豁免：不清理会话、不跳转，错误仍交给调用方', async () => {
  for (const path of ['/auth/login', '/auth/register', '/auth/login?x=1']) {
    setToken('tok-old')
    setProjectId('proj-1')
    navigations.length = 0
    currentPath.value = '/login'
    fetchImpl = async () => jsonResponse(401, { status: 401, title: 'Bad credentials', code: 'invalid-credentials' })
    await assert.rejects(
      () => request(path),
      (err) => err instanceof ApiError && err.status === 401 && err.code === 'invalid-credentials',
    )
    assert.equal(getToken(), 'tok-old', path)
    assert.equal(getProjectId(), 'proj-1', path)
    assert.equal(navigations.length, 0, path)
  }
})

test('非 401（403/409/500）与成功请求不触发恢复、不动已成功会话', async () => {
  for (const status of [403, 409, 500]) {
    setToken('tok-old')
    setProjectId('proj-1')
    fetchImpl = async () => jsonResponse(status, { status, title: 'Error', code: `err-${status}` })
    await assert.rejects(
      () => request('/tasks/t1'),
      (err) => err instanceof ApiError && err.status === status,
    )
    assert.equal(getToken(), 'tok-old', `status ${status}`)
    assert.equal(getProjectId(), 'proj-1', `status ${status}`)
    assert.equal(navigations.length, 0, `status ${status}`)
  }

  fetchImpl = async () => jsonResponse(200, { taskId: 't1', ok: true })
  const data = await request('/tasks/t1')
  assert.deepEqual(data, { taskId: 't1', ok: true })
  assert.equal(getToken(), 'tok-old')
  assert.equal(getProjectId(), 'proj-1')
  assert.equal(navigations.length, 0)
})

test('sanitizeLoginRedirect 只允许站内路径，拒绝 //host、外链与 /login 自身', () => {
  assert.equal(sanitizeLoginRedirect('/tasks/t1?tab=events#top'), '/tasks/t1?tab=events#top')
  assert.equal(sanitizeLoginRedirect('/tasks/new?goal=a%20b'), '/tasks/new?goal=a%20b')
  assert.equal(sanitizeLoginRedirect('/'), '/')

  for (const bad of [
    '',
    '   ',
    null,
    undefined,
    'tasks/t1',
    '//evil.example/x',
    'https://evil.example/x',
    '/login',
    '/login?redirect=%2Ftasks',
    '/login#x',
  ]) {
    assert.equal(sanitizeLoginRedirect(bad), null, String(bad))
  }
})

test('异常回跳地址（//host）回退为不带 redirect 的登录页', async () => {
  currentPath.value = '//evil.example/x'
  fetchImpl = async () => jsonResponse(401, { status: 401, title: 'Unauthorized' })
  await assert.rejects(() => request('/tasks/t1'), (err) => err.status === 401)
  assert.deepEqual(navigations, [null])
  assert.equal(getToken(), null)
  assert.equal(getProjectId(), null)
})

test('路由尚未注册（无 hooks）时只清会话不抛错；导航失败也不遮蔽原 401 ApiError', async () => {
  resetUnauthorizedRecoveryForTest()
  fetchImpl = async () => jsonResponse(401, { status: 401, title: 'Unauthorized' })
  await assert.rejects(() => request('/tasks/t1'), (err) => err.status === 401)
  assert.equal(getToken(), null)
  assert.equal(getProjectId(), null)

  setToken('tok-old')
  setProjectId('proj-1')
  installHooks(async (redirect) => {
    navigations.push(redirect)
    throw new Error('navigation aborted')
  })
  await assert.rejects(() => request('/tasks/t1'), (err) => err instanceof ApiError && err.status === 401)
  assert.equal(navigations.length, 1)
  assert.equal(getToken(), null)
  assert.equal(getProjectId(), null)
})

test('证据帧/产物取图 fetchArtifactBlob 的 401 也走统一恢复', async () => {
  let requestedUrl = ''
  fetchImpl = async (url) => {
    requestedUrl = String(url)
    return jsonResponse(401, { status: 401, title: 'Unauthorized' })
  }
  await assert.rejects(
    () => fetchArtifactBlob('/runs/r1/artifacts/content?seq=3'),
    (err) => err instanceof ApiError && err.status === 401,
  )
  assert.match(requestedUrl, /\/api\/runs\/r1\/artifacts\/content\?seq=3$/)
  assert.equal(getToken(), null)
  assert.equal(getProjectId(), null)
  assert.deepEqual(navigations, ['/tasks/t1'])
})

test('直接调用 handleUnauthorized：token 已变化则视为迟到旧响应', async () => {
  setToken('tok-current')
  setProjectId('proj-current')
  await handleUnauthorized('tok-stale')
  assert.equal(getToken(), 'tok-current')
  assert.equal(getProjectId(), 'proj-current')
  assert.equal(navigations.length, 0)
})
