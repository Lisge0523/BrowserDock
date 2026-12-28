/**
 * 统一的 401 恢复入口（M3 HTTP 适配层使用，亦可被其他模块复用）。
 *
 * 约定与 M1/M2 已有兜底保持一致：
 * - 登录态唯一真源是 @/api/session（localStorage: mb.token / mb.projectId），清 token 时连 projectId 一起清；
 * - 登录页是路由 /login，支持 ?redirect=<站内完整路径> 回跳；
 * - 路由模块在创建 router 后调用 installUnauthorizedRecovery() 注册「读当前路由 + 跳登录」能力，
 *   本模块不直接 import router，避免 router → views → api → router 的循环依赖。
 *
 * 并发/循环保护：
 * - 同一个过期 token 引发的多个并发 401 只清理一次、只跳转一次（共享进行中的跳转 Promise）；
 * - 401 到达时若本地 token 已被换成新值（用户已重新登录/切换账号），视为旧请求的迟到响应，不清会话也不跳转；
 * - 当前已在 /login 时只清理过期会话，不再跳转（也避免 redirect=/login 死循环）；
 * - 登录/注册接口自身豁免（它们的 401 是「账号或密码错误」等业务失败，由登录页展示）。
 */
import { getToken, setProjectId, setToken } from './session'

export type UnauthorizedNavigator = (redirect: string | null) => unknown

export interface UnauthorizedRecoveryHooks {
  /** 当前完整路由路径（含 query/hash），用于生成回跳地址与判断是否已在登录页。 */
  getCurrentPath: () => string | null
  /** 跳转到登录页；redirect 已清洗为站内路径或 null。 */
  navigateToLogin: UnauthorizedNavigator
}

const AUTH_EXEMPT_PATHS = new Set(['/auth/login', '/auth/register'])

let hooks: UnauthorizedRecoveryHooks | null = null
let navigating: Promise<void> | null = null

/** 登录/注册接口的 401 是业务结果，不触发「登录过期」恢复。 */
export function isAuthExemptPath(path: string): boolean {
  const clean = path.split('?')[0].split('#')[0]
  return AUTH_EXEMPT_PATHS.has(clean)
}

/** 只接受站内绝对路径作为登录后的回跳地址；/login 自身与协议相对地址（//host）不接受。 */
export function sanitizeLoginRedirect(fullPath: string | null | undefined): string | null {
  const path = (fullPath ?? '').trim()
  if (!path || !path.startsWith('/') || path.startsWith('//')) return null
  if (path === '/login' || path.startsWith('/login?') || path.startsWith('/login#')) return null
  return path
}

/** 路由创建后注册；测试里也可以注入桩实现。 */
export function installUnauthorizedRecovery(next: UnauthorizedRecoveryHooks | null): void {
  hooks = next
}

/** 测试用：恢复初始状态（不改变已写入的会话存储）。 */
export function resetUnauthorizedRecoveryForTest(): void {
  hooks = null
  navigating = null
}

function isLoginPath(fullPath: string | null): boolean {
  if (!fullPath) return false
  return fullPath === '/login' || fullPath.startsWith('/login?') || fullPath.startsWith('/login#')
}

/**
 * 处理一次 401。
 *
 * @param sentToken 该请求发出时携带的 token（未登录时为 null），用于识别迟到的旧响应。
 * @returns 跳转登录（如有）完成时 resolve；永不 reject，避免遮蔽业务错误。
 */
export async function handleUnauthorized(sentToken: string | null): Promise<void> {
  // 迟到的旧请求：本地 token 已经变化（重新登录/切账号），不能把新会话清掉。
  if ((getToken() ?? null) !== (sentToken ?? null)) return

  // 清理过期会话（幂等）；/login 页 onMounted 也会清一次，双保险。
  setToken(null)
  setProjectId(null)

  const currentPath = hooks?.getCurrentPath?.() ?? null
  if (isLoginPath(currentPath)) return
  if (navigating) return navigating

  const navigate = hooks?.navigateToLogin
  if (!navigate) {
    // 路由尚未注册（例如独立脚本/测试环境）：保留清理结果，不抛错。
    return
  }
  const redirect = sanitizeLoginRedirect(currentPath)
  navigating = Promise.resolve()
    .then(() => navigate(redirect))
    .then(() => undefined)
    .catch(() => undefined)
    .finally(() => {
      navigating = null
    })
  return navigating
}
