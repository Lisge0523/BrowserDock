import { getCurrentScope, onScopeDispose, ref, shallowRef, watch, type Ref } from 'vue'
import { isAbortError } from '@/api/m3/http'
import { listRunEvents } from '@/api/m3/runs'
import type { TaskEvent, TaskEventPage } from '@contracts/types'
import { pageContainsRunFinished, shouldStopPolling } from './runEventsLifecycle'

export interface UseRunEventsOptions {
  /** 轮询间隔（毫秒），默认 1000。 */
  intervalMs?: number
  /** 单次拉取条数（契约上限 500，默认 200）。 */
  limit?: number
  /** 出错后的重试间隔（毫秒），默认 2000。 */
  errorRetryMs?: number
  /**
   * 返回 true 表示调用方已确认 run 终态。
   * 注意：这不再是停表的充分条件——终态后仍会再做一次收尾拉取，直到收到 run.finished
   * 或终态后已发起 maxTerminalPolls 次轮询（兜底）。服务端 hasMore=false 不代表 run.finished
   * 已落库，不能据此停表（详见 runEventsLifecycle.ts）。
   */
  isTerminal?: () => boolean
  /** 终态确认后最多再拉多少次（兜底防止服务端异常时无限轮询），默认 6。 */
  maxTerminalPolls?: number
  /** 收到新的（已去重、按 seq 升序）事件批次。 */
  onNewEvents?: (batch: TaskEvent[]) => void
  /** 轮询失败（AbortError 除外）时回调；401 由全局客户端处理登录跳转。 */
  onError?: (error: unknown) => void
}

/**
 * 事件增量轮询：
 * - 每次 `GET /runs/{runId}/events?afterSeq=<cursor>&limit=`，1s 定时（setTimeout 链，不会重叠）；
 * - 按 seq 去重并升序保存；hasMore=true 时立即继续拉下一页，不等下一个 1s；
 * - 停表条件：仅当已应用的事件页里收到当前 run 的 run.finished（立即停）；
 *   或调用方 isTerminal() 已确认为终态后，终态后发起的轮询次数达到 maxTerminalPolls（兜底停，
 *   无论成功/失败）。后端先提交终态、另一个事务再写 run.finished，任务轮询先看到 STOPPED 时，
 *   在途或随后拉取的事件响应可能只是空页/前置事件且 hasMore=false，此时继续轮询直到收到
 *   run.finished 或用尽兜底次数；非终态始终不停表。hasMore=false 只结束单轮翻页，不停止轮询。
 * - runId 置空/变化时自动重置；seq 去重、升序与 hasMore 续拉逻辑保持不变；
 * - 卸载（scope dispose）时清定时器并 abort 在途请求。
 */
export function useRunEvents(runId: Ref<string | null>, options: UseRunEventsOptions = {}) {
  const intervalMs = options.intervalMs ?? 1000
  const limit = options.limit ?? 200
  const errorRetryMs = options.errorRetryMs ?? 2000
  const maxTerminalPolls = Math.max(1, options.maxTerminalPolls ?? 6)

  const events = shallowRef<TaskEvent[]>([])
  const lastSeq = ref(0)
  const polling = ref(false)
  const loading = ref(false)
  const error = ref<unknown>(null)
  /** 是否至少成功完成过一次增量拉取。 */
  const deliveredOnce = ref(false)
  const caughtUp = ref(false)

  let cursor = 0
  let timer: number | null = null
  let controller: AbortController | null = null
  let activeRunId: string | null = null
  let session = 0
  /** 当前 run 是否已在成功应用的事件页里看到 run.finished。 */
  let finishedSeen = false
  /** 终态确认后已发起过的 poll 次数（含在途/已结束）。 */
  let terminalPolls = 0
  const seen = new Set<number>()

  function clearTimer(): void {
    if (timer !== null) {
      window.clearTimeout(timer)
      timer = null
    }
  }

  function abortInFlight(): void {
    if (controller) {
      controller.abort()
      controller = null
    }
  }

  function applyPage(runIdValue: string, page: TaskEventPage): TaskEvent[] {
    const batch: TaskEvent[] = []
    const items = Array.isArray(page.items) ? page.items : []
    for (const ev of items) {
      if (!ev || typeof ev.seq !== 'number') continue
      if (ev.runId && ev.runId !== runIdValue) continue
      if (seen.has(ev.seq)) continue
      seen.add(ev.seq)
      batch.push(ev)
      if (ev.seq > cursor) cursor = ev.seq
    }
    const next = typeof page.nextAfterSeq === 'number' && Number.isFinite(page.nextAfterSeq) ? page.nextAfterSeq : 0
    if (next > cursor) cursor = next
    batch.sort((a, b) => a.seq - b.seq)
    if (batch.length > 0) {
      const merged = events.value.concat(batch)
      merged.sort((a, b) => a.seq - b.seq)
      events.value = merged
      const maxSeq = merged.length > 0 ? merged[merged.length - 1]?.seq ?? 0 : 0
      if (maxSeq > lastSeq.value) lastSeq.value = maxSeq
    }
    return batch
  }

  async function pollOnce(): Promise<void> {
    if (!polling.value || !activeRunId) return
    const run = activeRunId
    const mySession = session
    clearTimer()
    const startedWithTerminal = options.isTerminal?.() === true
    if (startedWithTerminal) terminalPolls += 1
    if (!controller) controller = new AbortController()
    const signal = controller.signal
    loading.value = true
    let failed = false
    try {
      // 单轮最多 500 页，防止服务端游标异常导致死循环
      for (let guard = 0; guard < 500; guard += 1) {
        const page = await listRunEvents(run, { afterSeq: cursor, limit }, signal)
        if (mySession !== session || run !== activeRunId || !polling.value) return
        const batch = applyPage(run, page)
        caughtUp.value = page.runId === run && page.hasMore === false
        deliveredOnce.value = true
        error.value = null
        if (!finishedSeen && pageContainsRunFinished(batch)) finishedSeen = true
        if (batch.length > 0) options.onNewEvents?.(batch)
        if (!page.hasMore) break
      }
    } catch (err) {
      if (isAbortError(err) || mySession !== session || run !== activeRunId) return
      caughtUp.value = false
      failed = true
      error.value = err
      options.onError?.(err)
    } finally {
      if (mySession === session && run === activeRunId) {
        loading.value = false
        if (polling.value) {
          const stop = shouldStopPolling({
            finishedSeen,
            terminalConfirmed: options.isTerminal?.() === true,
            terminalPolls,
            maxTerminalPolls,
          })
          if (stop) {
            polling.value = false
          } else {
            const delay = failed ? Math.max(errorRetryMs, intervalMs) : intervalMs
            timer = window.setTimeout(() => {
              timer = null
              void pollOnce()
            }, delay)
          }
        }
      }
    }
  }

  function stop(): void {
    polling.value = false
    session += 1
    clearTimer()
    abortInFlight()
    loading.value = false
  }

  function reset(): void {
    stop()
    activeRunId = null
    events.value = []
    seen.clear()
    cursor = 0
    lastSeq.value = 0
    error.value = null
    caughtUp.value = false
    deliveredOnce.value = false
    finishedSeen = false
    terminalPolls = 0
  }

  function begin(id: string): void {
    reset()
    activeRunId = id
    polling.value = true
    void pollOnce()
  }

  function onRunIdChange(id: string | null): void {
    if (id) {
      begin(id)
    } else {
      reset()
    }
  }

  /** 立即触发一次增量拉取（若正有请求在途则忽略）。 */
  function refreshNow(): void {
    if (!polling.value || !activeRunId || loading.value) return
    clearTimer()
    void pollOnce()
  }

  watch(runId, onRunIdChange, { immediate: true })

  if (getCurrentScope()) {
    onScopeDispose(() => {
      reset()
    })
  }

  return { events, lastSeq, polling, loading, error, deliveredOnce, caughtUp, refreshNow, stop, reset }
}
