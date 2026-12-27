import type { TaskDetail } from '@contracts/types'
import type { NavigationGuard } from 'vue-router'

/**
 * 创建页自由目标的硬上限：与 openapi RunTaskRequest.goal(maxLength=2000) 及服务端
 * TaskService / PromptBuilder / WorkflowService 的 2000 字校验保持一致。
 * 注意：Home 页曾把 query 截到 1500，服务端并没有 1500 的限制，属于任意截断，已移除。
 */
export const GOAL_MAX_LENGTH = 2000
/** 创建页标题输入框沿用的既有上限（100 字）。 */
export const TITLE_MAX_LENGTH = 100
/**
 * goal 放进 URL query 时按 encodeURIComponent 后的长度计的安全预算。
 * 超过这个预算仍走 query 会在 dev/反向代理的请求行上限处返回 413/431
 * （2000 个中文字符编码后可达 18000 字符）；此时改放 same-origin hash，
 * hash 不会发送给服务端，但仍在浏览器历史和刷新后保留。
 */
export const GOAL_QUERY_MAX_ENCODED_LENGTH = 2048
const GOAL_HASH_PREFIX = '#goal='
const BASE64URL_ALPHABET = /^[A-Za-z0-9_-]+$/

/**
 * 登录页把 redirect 放在查询串里。进入登录页前将创建页的长目标移回片段，
 * 登录后只在回到原创建地址时恢复。两次导航都不把目标发给服务器。
 */
export const forwardTaskGoal: NavigationGuard = (to, from) => {
  const redirect = to.query.redirect
  if (to.path === '/login' && typeof redirect === 'string') {
    const hashAt = redirect.indexOf('#')
    if (hashAt < 0) return
    const target = redirect.slice(0, hashAt)
    const hash = redirect.slice(hashAt)
    if (/^\/tasks\/new\/?(?:\?|$)/i.test(target) && hash.startsWith(GOAL_HASH_PREFIX)) {
      return { path: to.path, query: { ...to.query, redirect: target }, hash }
    }
  }
  if (from.path === '/login' && from.hash.startsWith(GOAL_HASH_PREFIX) &&
      to.name === 'task-create' && !to.hash && from.query.redirect === to.fullPath) {
    return { path: to.path, query: to.query, hash: from.hash }
  }
}

/**
 * hash 载荷使用 UTF-8 base64url（仅 A-Za-z0-9_-，无 % & + = #）。
 * vue-router 首次 push / 刷新时会对 hash 做不同次数的编码/解码；若直接放
 * encodeURIComponent(goal)，刷新后 route.hash 会变成未编码原文，再交给
 * URLSearchParams 会被 &、#、+、% 破坏。base64url 在上述往返中保持原样。
 */
function encodeGoalHashPayload(goal: string): string {
  const bytes = new TextEncoder().encode(goal)
  let binary = ''
  for (const byte of bytes) binary += String.fromCharCode(byte)
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '')
}

function decodeGoalHashPayload(payload: string): string | null {
  if (!BASE64URL_ALPHABET.test(payload)) return null
  try {
    const normalized = payload.replace(/-/g, '+').replace(/_/g, '/')
    const binary = atob(normalized + '='.repeat((4 - (normalized.length % 4)) % 4))
    const bytes = Uint8Array.from(binary, (char) => char.charCodeAt(0))
    return new TextDecoder('utf-8', { fatal: true }).decode(bytes)
  } catch {
    return null
  }
}

export interface TaskCreateLocation {
  name: 'task-create'
  query: Record<string, string>
  hash?: string
}

/**
 * 首页「立即创建」跳转创建页的 query：只 trim 首尾空白，不截断目标正文。
 * 空目标或超过契约上限时返回 null（由调用方阻止跳转，输入框本身已限制 maxlength）。
 */
export function buildGoalCreateQuery(goal: string): { goal: string } | null {
  const trimmed = goal.trim()
  if (!trimmed || trimmed.length > GOAL_MAX_LENGTH) return null
  return { goal: trimmed }
}

/**
 * 创建页路由：普通长度沿用 goal query（便于分享/深链）；编码后过长的目标
 * 放在 same-origin hash，避免请求行过大，同时保留其它 query 参数。
 */
export function buildTaskCreateLocation(rawQuery: Record<string, string>): TaskCreateLocation {
  const query = { ...rawQuery }
  const goal = query.goal ?? ''
  const encoded = goal ? encodeURIComponent(goal) : ''
  if (encoded.length > GOAL_QUERY_MAX_ENCODED_LENGTH) {
    delete query.goal
    return { name: 'task-create', query, hash: `${GOAL_HASH_PREFIX}${encodeGoalHashPayload(goal)}` }
  }
  return { name: 'task-create', query }
}

/** 从创建页的 same-origin hash 读回长目标；无关/畸形 hash 返回空串，由调用方按无目标处理。 */
export function goalFromTaskCreateHash(hash: string | null | undefined): string {
  if (!hash) return ''
  const content = hash.startsWith('#') ? hash.slice(1) : hash
  if (!content.startsWith('goal=')) return ''
  return decodeGoalHashPayload(content.slice('goal='.length)) ?? ''
}

/**
 * 「重选后重新发起 run / 再次发起」跳转创建页的 query：
 * - 保留 goal / startUrl / title / caseId（title 沿用既有的 100 字上限，goal 不截断）；
 * - 原任务使用了 Profile（profileId 非空）时，携带原始 profileId / profileVersion，
 *   让创建页预填原 Profile；若参数不完整/格式不合法/Profile 已失效或版本已变化，
 *   由创建页的 resolveProfilePrefill 统一校验后回退匿名并给出可见提示（不静默丢弃、不抛错）；
 * - 匿名任务（无 profileId）不携带这两个参数，创建页保持匿名默认。
 */
export function buildRerunQuery(
  task: Pick<TaskDetail, 'goal' | 'startUrl' | 'title' | 'caseId' | 'profileId' | 'profileVersion'>,
): Record<string, string> {
  const query: Record<string, string> = {
    goal: task.goal,
    startUrl: task.startUrl,
  }
  if (task.title) query.title = task.title.slice(0, TITLE_MAX_LENGTH)
  if (task.caseId) query.caseId = task.caseId
  const profileId = (task.profileId ?? '').trim()
  if (profileId) {
    query.profileId = profileId
    if (task.profileVersion !== null && task.profileVersion !== undefined) {
      query.profileVersion = String(task.profileVersion)
    }
  }
  return query
}
