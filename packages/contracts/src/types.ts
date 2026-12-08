// 自动生成，请勿手改。真源：packages/contracts/openapi/v0.1.json
// 重新生成：npm run gen:types

/** RFC 9457 ProblemDetail。全组统一错误体，所有 4xx/5xx 一律用 application/problem+json 返回本 schema，禁止 inline 字符串。 */
export interface ErrorBody {
  /** urn:minibrowser:error:<code>，必须与 code 严格一致，如 urn:minibrowser:error:session-version-conflict */
  type: string
  title: string
  status: number
  detail?: string
  instance?: string
  code: ErrorCode
}

/** 全组错误码，封闭枚举。规则见 packages/contracts/README.md「错误码规则」：只追加、不删除、不改名；kebab-case 且带域前缀；调用方按 code 分支，不要按 HTTP 状态猜。各模块在自己的前缀下追加。 */
export type ErrorCode = 'invalid-argument' | 'unauthenticated' | 'project-mismatch' | 'session-not-found' | 'session-state-conflict' | 'session-version-conflict' | 'observation-stale' | 'worker-capacity-exhausted' | 'worker-unavailable' | 'internal'

export interface Viewport {
  /** 默认 1280 */
  width: number
  /** 默认 720 */
  height: number
}

export interface CreateSessionRequest {
  /** C5 Profile 引用，非明文；M2 只透传给 worker 加载，不解析、不落日志 */
  profileRef?: string
  viewport?: Viewport
  /** 导航白名单（域名后缀匹配）。为空表示不限。由 M3 传入，M2 在执行 navigate 前强校验，越界即拒 —— 双保险 */
  allowedDomains?: string[]
  recording?: RecordingOptions
  /** 空闲回收阈值（秒）；到期由服务端自动转 STOPPING；默认 600 */
  idleTimeoutSeconds?: number
}

/** 录像口径。本期只实现 KEYFRAMES（关键帧 + 事件时间轴），VIDEO 作为 Week4 增强预留。 */
export interface RecordingOptions {
  /** 默认 true */
  enabled?: boolean
  mode?: RecordingMode
  /** 关键帧采样帧率（不是推流帧率，推流固定 15fps）；越高回放越顺，存储越贵；默认 2 */
  fps?: number
}

/** KEYFRAMES = 帧对象 + 事件时间轴（本期）；VIDEO = 服务端合成视频（Week4） */
export type RecordingMode = 'KEYFRAMES' | 'VIDEO'

/** 回放产物状态。KEYFRAMES 模式下 M4 读 manifestKey 指向的 JSON 清单（每项 {ts, frameKey, eventSeq}）自行渲染时间轴。 */
export interface Recording {
  mode: RecordingMode
  /** READY 才是可回放；RECORDING 期间 manifestKey 可能为空 */
  status: 'DISABLED' | 'RECORDING' | 'READY' | 'FAILED'
  /** 时间轴清单对象 key（JSON）；仅 READY 后有效 */
  manifestKey?: string
  /** 已落盘的帧对象数 */
  frameCount?: number
  /** 时间轴零点，事件 ts 与帧 ts 都以它为基准对齐 */
  startedAt?: number
  durationMs?: number
  readyAt?: number
  /** 仅 mode=VIDEO 时有值；本期恒为空 */
  videoKey?: string
}

/** 只管浏览器本身；控制方在 control 里，不要在这里加 WAITING_HUMAN */
export type SessionStatus = 'CREATING' | 'READY' | 'STOPPING' | 'STOPPED' | 'FAILED'

export type ControlHolder = 'AGENT' | 'HUMAN'

export interface ControlState {
  holder: ControlHolder
  /** 每次转让 +1；act 与输入必须携带，M2 用它做 CAS */
  version: number
  changedAt?: number
}

export interface ControlRequest {
  holder: ControlHolder
  /** 调用方本地持有的版本；与服务端不一致返回 409，不排队、不自动重试 */
  expectedVersion: number
  reason?: 'user_takeover' | 'user_release' | 'agent_handover' | 'timeout_auto_release'
}

/** 仅用于 WS 上行文本帧，没有 POST /input 接口（HTTP 只做控制面，键鼠全走 WS）。结构与文档《详细设计》§5.4 一致：外层带 type/version，内层 event 描述具体动作。 */
export interface InputEvent {
  /** 固定为 input，用于与下行 frame/control/error 帧区分 */
  type: 'input'
  /** 必须是当前 control.version；服务端同时校验 holder==HUMAN，不符回 error(session-version-conflict) 并推一条 control 帧纠正前端，不排队 */
  version: number
  event: InputEventPayload
}

export interface SessionResponse {
  sessionId: string
  /** C1 归属，来自 X-Project-Id，不接受客户端 body 传入 */
  projectId: string
  status: SessionStatus
  control: ControlState
  viewport?: Viewport
  /** 带一次性 ticket 的 WS 地址，5 分钟有效；过期用 /ws-ticket 重取 */
  wsUrl?: string
  recording?: Recording
  failReason?: FailReason
  /** UTC 毫秒 */
  createdAt: number
  readyAt?: number
  stoppedAt?: number
  lastFrameAt?: number
  /** 最后一次 act/input 时间，空闲回收据此计时 */
  lastActiveAt?: number
  /** 该会话的空闲回收阈值，默认 600 */
  idleTimeoutSeconds?: number
}

export interface SessionListItem {
  sessionId: string
  projectId: string
  status: SessionStatus
  control: ControlState
  /** 最后一帧对应的 URL，仅用于列表展示，不作判据 */
  currentUrl?: string
  /** 距最后一次活动的秒数，管理页用来提示"将被回收" */
  idleSeconds?: number
  createdAt: number
  lastFrameAt?: number
}

export interface SessionList {
  items: SessionListItem[]
  page: number
  size: number
  /** 当前过滤条件下的总数，用于分页器 */
  total: number
}

export interface Observation {
  /** 本次观察 ID。act 必须回传；M2 每会话只保留最近一次（含元素表），旧 ID 直接 409 不执行。act 执行后该 ID 即失效，下一步必须重新观察 */
  observationId: string
  sessionId: string
  status: SessionStatus
  control: ControlState
  url: string
  title: string
  viewport?: Viewport
  screenshot?: Screenshot
  /** 可交互节点集合，顺序即 ref 下标。M2 不排序、不筛选、不做业务裁剪 */
  nodes: ObservationNode[]
  /** 截断前的节点总数；与 nodes.length 不等说明被体积保护截断 */
  nodeTotal?: number
  /** true 表示因体积保护被截断，不是业务筛选 */
  truncated?: boolean
  dialog?: DialogInfo
  capturedAt: number
}

/** 截图失败时为 null（页面 hidden、渲染超时），不阻塞动作；调用方按无图继续 */
export type Screenshot = {
  /** 临时对象 key，24h 生命周期，不等于证据 */
  key: string
  /** 预签名 URL，5 分钟有效；过期用 /snapshots 或重新观察 */
  url: string
  expiresInSeconds?: number
  width: number
  height: number
  format?: 'jpeg'
  capturedAt: number
} | null

export interface ObservationNode {
  /** 本次观察元素表的下标，从 0 开始；跨观察即失效。M2 只是给刚交出去的那张表编号，不代表元素身份、不做重要度判断 */
  ref: number
  /** 无障碍角色，如 button / textbox / link */
  role: string
  /** 可访问名称（文本） */
  name: string
  /** 输入框当前值，无则为空 */
  value?: string
  htmlTag?: string
  bounds: Bounds
  enabled: boolean
  focused?: boolean
  inViewport?: boolean
}

export interface Bounds {
  x: number
  y: number
  width: number
  height: number
}

/** 页面阻塞态；无阻塞时为 null */
export type DialogInfo = {
  kind?: 'confirm' | 'alert' | 'prompt' | 'captcha' | 'auth'
  message?: string
} | null

export interface ActRequest {
  /** wait 是唯一不作用于元素的动作，用于等异步渲染；不带业务判断 */
  action: 'click' | 'type' | 'key' | 'scroll' | 'select' | 'hover' | 'navigate' | 'wait'
  /** 必须是最近一次 observation 的 ID；不是最新一帧一律 409 且不执行（前置校验，防旧 ref 指向别的元素） */
  observationId: string
  /** 指向该 observationId 元素表的下标；与 target 二选一，同时出现以 ref 为准 */
  ref?: number
  target?: Target
  /** action=type 时必填 */
  text?: string
  /** action=key 时必填，如 Enter / Tab / Escape */
  key?: string
  /** action=select 时必填 */
  optionValue?: string
  /** action=scroll 的横向位移 */
  deltaX?: number
  /** action=scroll 的纵向位移 */
  deltaY?: number
  /** action=wait 时必填，上限 10s；M2 不做隐式等待 */
  ms?: number
  /** action=navigate 时必填，M2 校验 allowedDomains，越界返 NAVIGATION_BLOCKED */
  url?: string
  /** 控制权版本号（取自最近一次 observation 的 control.version）。仅在持有者变更时递增，act 成功不递增 */
  expectedVersion: number
}

/** 三种定位方式任选其一，优先级 role+name > selector > 坐标 */
export interface Target {
  role?: string
  name?: string
  /** 同名元素中的第几个，从 0 开始 */
  nth?: number
  /** CSS selector，兜底用 */
  selector?: string
  /** 视口坐标，action=click 时可用 */
  x?: number
  y?: number
}

export interface ActResult {
  /** 业务是否成功；false 时看 error */
  ok: boolean
  action: string
  durationMs: number
  /** URL 或 DOM 与执行前是否变化，供 M3 决定要不要重新观察 */
  pageChanged?: boolean
  /** 执行瞬间目标消失（DOM 抖动）为 true：已尝试执行、未命中，需重新观察。与 409 的 observationId 前置校验是两回事，两者都要处理 */
  staleRef?: boolean
  url?: string
  control: ControlState
  error?: ActError
}

export type ActError = {
  code?: 'TARGET_NOT_FOUND' | 'TARGET_NOT_INTERACTABLE' | 'TIMEOUT' | 'NAVIGATION_BLOCKED' | 'EVALUATION_ERROR'
  message?: string
} | null

export interface SnapshotRequest {
  /** 用途标签，如 step-7 / failure */
  label?: string
  /** 对应 M3 的步骤号，仅用于命名，M2 不解释 */
  step?: number
}

export interface SnapshotRef {
  /** 永久对象 key，写进 C3 的 screenshotKey */
  key: string
  /** 预签名 URL */
  url: string
  capturedAt: number
}

export interface WsTicket {
  ticket: string
  wsUrl: string
  /** 一次性，默认 300s */
  expiresInSeconds: number
}

export type FailReason = {
  code?: 'WORKER_LOST' | 'BROWSER_CRASH' | 'LAUNCH_TIMEOUT' | 'RESOURCE_EXHAUSTED' | 'INTERNAL'
  message?: string
} | null

/**  【2026-12-08 定稿·M3】projectId 走 X-Project-Id 头（12-07 M1 已从本 schema 删除）；12-08 新增 startUrl(必填)/title/caseId/profileVersion/deadlineSeconds/budgetTokens，删除 maxBudget。本 schema 为共享 schema，C5 等分支不得整份替换，需改请出字段请求单（G-02 ⑤）。 */
export interface RunTaskRequest {
  /** 自然语言任务目标 */
  goal: string
  /** 起始页，必须 http/https */
  startUrl: string
  /** 任务标题，不传则取 goal 前 40 字符 */
  title?: string
  /** 来源案例 ID，必须存在且 enabled=true；从案例库带入时传 */
  caseId?: string
  /** C5 Profile 资源 ID，不透明，M3 只透传不解析 */
  profileId?: string
  /** C5 Profile 版本快照（整数 revision，不用时间戳）；与 profileId 成对出现，缺一返 400 PROFILE_VERSION_INVALID，不自动补最新 */
  profileVersion?: number
  /** 步骤上限，超限即失败；默认 30 */
  maxSteps?: number
  /** run 总时长上限，超时即失败。注意与 C2 会话的 idleTimeoutSeconds(600) 是两个概念：前者是 run 寿命，后者是 session 空闲回收；默认 600 */
  deadlineSeconds?: number
  /** 预算上限，按 token 计不按钱；取代已删除的 maxBudget；默认 200000 */
  budgetTokens?: number
}

export interface TaskEvent {
  /** 服务器 UTC 毫秒 */
  ts: number
  type: string
  actor: 'AGENT' | 'HUMAN' | 'SYSTEM'
  payload?: Record<string, unknown>
  /** C4 MinIO 对象 key */
  screenshotKey?: string
}

/** 一次人工输入的具体内容。坐标一律用视口 CSS 像素（0–1280 / 0–720），不是 canvas 像素，缩放由前端换算。 */
export interface InputEventPayload {
  /** text 用于直接插入文本（中文等无法用键码表达） */
  kind: 'mouse' | 'key' | 'wheel' | 'text'
  /** mouse 用 move/down/up/click/double；key 用 press/type；text 用 insert；wheel 用 scroll */
  action?: 'move' | 'down' | 'up' | 'click' | 'double' | 'press' | 'type' | 'insert' | 'scroll'
  x?: number
  y?: number
  /** 默认 "left" */
  button?: 'left' | 'right' | 'middle'
  /** double 等于 clickCount=2，但显式给 clickCount 可以表达三击；默认 1 */
  clickCount?: number
  /** 如 Enter / Tab / Backspace */
  key?: string
  /** action=type 或 insert 时的内容 */
  text?: string
  modifiers?: ('Alt' | 'Control' | 'Meta' | 'Shift')[]
  deltaX?: number
  deltaY?: number
}
