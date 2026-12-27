import type { TaskEvent } from '@contracts/types'

/**
 * 事件轮询单轮结束后的停表判定（纯函数，便于用 Node 内置测试复跑）。
 *
 * 背景：任务轮询（TaskDetailView 的 scheduleTaskPoll）与事件轮询（useRunEvents）是两条独立链路。
 * 后端 RunFinisher 的终态收尾分两个事务：先 CAS 提交 run.status 终态，再在另一个事务里写
 * run.finished 并更新 run。因此任务轮询可能先看到 STOPPED/COMPLETED 等终态；此时事件轮询在途或
 * 随后发起的某次拉取，可能只返回空页/前置事件且 hasMore=false——这只是「当前游标已追平当前已落库
 * 的事件」，并不代表尾部事件（run.waiting_config / run.finished 等）已经写完。若据此停表，迟到的
 * run.finished 永远不会被拉到，TaskDetailView 的 handleNewEvents 也就不会触发详情/产物刷新。
 *
 * 所以停表规则是：
 *   - 只有真正在已应用的事件页里收到当前 run 的 run.finished → 立即停表；
 *   - 未见 run.finished 时，即使终态已确认、服务端明确返回 hasMore=false，也要继续轮询
 *     （hasMore 只决定单轮内是否继续翻页，不能决定是否永久停表）；
 *   - 非终态：始终不停表；
 *   - 兜底：终态确认后最多再发起 maxTerminalPolls 次轮询，达到上限即停（无论本轮成功还是失败），
 *     避免服务端异常或事件缺失导致无限轮询。
 */
export interface TerminalPollingDecision {
  /** 已应用的事件页里是否出现过当前 run 的 run.finished。 */
  finishedSeen: boolean
  /** 调用方（任务轮询）当前是否已确认 run 处于终态。 */
  terminalConfirmed: boolean
  /** 终态确认后已发起过的 poll 次数（含本轮）。 */
  terminalPolls: number
  /** 终态后最多再拉多少次。 */
  maxTerminalPolls: number
}

export function shouldStopPolling(input: TerminalPollingDecision): boolean {
  if (input.finishedSeen) return true
  if (!input.terminalConfirmed) return false
  return input.terminalPolls >= input.maxTerminalPolls
}

/** 判断一页（已去重、按 seq 升序）事件里是否包含当前 run 的 run.finished。 */
export function pageContainsRunFinished(batch: TaskEvent[] | null | undefined): boolean {
  if (!Array.isArray(batch)) return false
  for (const ev of batch) {
    if (ev && ev.type === 'run.finished') return true
  }
  return false
}
