// 自动生成，请勿手改。真源：packages/contracts/openapi/v0.1.json

export interface CreateSessionRequest {
  /** C1 项目隔离标识，服务端强制校验 */
  projectId: string
  /** C5 Profile 引用，非明文 */
  profileRef?: string
}

export interface RunTaskRequest {
  /** 自然语言任务目标 */
  goal: string
  projectId: string
  profileId?: string
  /** 步骤上限，超限即失败 */
  maxSteps?: number
  /** 预算上限 */
  maxBudget?: number
}

export interface TaskEvent {
  /** 服务器 UTC 毫秒 */
  ts: number
  type: string
  actor: string
  payload?: Record<string, unknown>
  /** C4 MinIO 对象 key */
  screenshotKey?: string
}
