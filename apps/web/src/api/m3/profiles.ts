import type { ProfileList } from '@contracts/types'
import { request } from './http'

/** 创建任务时读取 M6 的 Profile 列表，与提交任务共用 401 恢复流程。 */
export function listProfiles(): Promise<ProfileList> {
  return request<ProfileList>('/profiles')
}
