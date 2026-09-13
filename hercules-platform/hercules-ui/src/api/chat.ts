/**
 * 对话领域 API（阶段 D/G）：POST SSE 流式（fetch + ReadableStream，EventSource 不支持 POST）。
 *
 * <p>事件流：token*（正文分片）→ meta（结构化数据 JSON）→ 完成；error 事件为兜底提示。
 * 401 时静默刷新一次并重放（与 axios 拦截器同语义，fetch 不经过 axios）；
 * 403（会话归属他人）回调 onSessionInvalid，由上层重建会话。
 *
 * <p>审查加固（FR-FE-01/02）：
 * <ul>
 *   <li>401 刷新统一走 {@link refreshCoordinator}（全局单实例单飞）——此前本文件自带
 *       一个协调器，与 request.ts 并发 401 时会用同一旧 refreshToken 并发刷新、后者必 401
 *       误登出；</li>
 *   <li>空闲超时：60s 无任何数据视为链路/模型挂起，主动中断并提示（GLM 首包延迟上限场景）；
 *       超时通过「内部 AbortController + 逐次读取竞争」双保险实现，可单测；</li>
 *   <li>断流重试：网络中断时若<b>尚未收到任何 token</b> 则用同 sessionId 重试一次
 *       （未产生任何回复，重试不重复计费）；已收到 token 只提示不重发。</li>
 * </ul>
 *
 * @author zhanjh
 * @since 0.1.0
 */
import { getAccessToken } from './tokenBox'
import { refreshCoordinator } from './refreshCoordinator'
import { http } from './request'
import { SseStreamParser } from '@/utils/sseParser'
import type { ChatMeta } from '@/types'

export interface ChatStreamHandlers {
  onToken: (token: string) => void
  onMeta: (meta: ChatMeta) => void
  onError: (message: string) => void
  onDone: () => void
  /** 会话归属他人（HTTP 403）：上层应重建会话后提示用户重发（可选）。 */
  onSessionInvalid?: () => void
}

/** 空闲超时：两次数据之间允许的最大静默时长（首包延迟上限也按此计）。 */
export const IDLE_TIMEOUT_MS = 60_000

/** 网络中断后重试前的退避时长。 */
const RETRY_DELAY_MS = 500

const delay = (ms: number) => new Promise<void>(resolve => setTimeout(resolve, ms))

/**
 * 拉取某会话的历史（GET /api/v1/chat/history/{sessionId}，未知会话返回空列表）。
 *
 * <p>恢复场景（页面刷新/重新进入）：前端按用户持久化 sessionId，挂载时回读历史，
 * 使多轮记忆在刷新后不丢失；会话归属由服务端强制，越权返回 403（调用方捕获后重建）。
 *
 * @param sessionId 会话标识
 * @returns 历史发言（role 取 "user"/"assistant"）
 */
export async function getChatHistory(sessionId: string): Promise<Array<{ role: string; content: string }>> {
  const turns = await http.get(`/v1/chat/history/${sessionId}`)
  return Array.isArray(turns) ? turns as Array<{ role: string; content: string }> : []
}

/**
 * 发起对话并消费 SSE 流，直至服务端完成或 signal 中断。
 *
 * @param sessionId 会话标识
 * @param message   用户消息
 * @param handlers  事件回调
 * @param signal    中断控制器（停止生成按钮）
 */
export async function streamChat(sessionId: string, message: string, handlers: ChatStreamHandlers, signal?: AbortSignal): Promise<void> {
  // 内部 AbortController：外部停止信号与空闲超时统一经它终止（fetch 需真实 signal 才能中断网络读）
  const controller = new AbortController()
  const onExternalAbort = (): void => controller.abort()
  if (signal) {
    if (signal.aborted) {
      controller.abort()
    } else {
      signal.addEventListener('abort', onExternalAbort, { once: true })
    }
  }

  let idleFired = false
  let idleTimer: ReturnType<typeof setTimeout> | undefined
  const clearIdle = (): void => {
    if (idleTimer !== undefined) {
      clearTimeout(idleTimer)
      idleTimer = undefined
    }
  }
  /** 标记空闲超时：abort 网络读（真实 fetch 场景）并由竞争 Promise 兜底中断读取循环。 */
  const fireIdle = (): void => {
    idleFired = true
    controller.abort()
  }

  /** 是否已收到首个 token（决定断流时可否安全重试）。 */
  const receivedAny = { value: false }

  const send = () => fetch('/api/v1/chat', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Authorization: `Bearer ${getAccessToken() ?? ''}`,
    },
    body: JSON.stringify({ sessionId, message }),
    signal: controller.signal,
  })

  /** 打开流：首次 401 静默刷新后重放一次。 */
  const openStream = async (): Promise<Response> => {
    let response = await send()
    if (response.status === 401) {
      await refreshCoordinator.refreshOnce()
      response = await send()
    }
    return response
  }

  /** 消费 SSE 主体；空闲超时以「timer 竞争」中断，网络中断/外部停止原样上抛。 */
  const consume = async (body: ReadableStream<Uint8Array>): Promise<void> => {
    const reader = body.getReader()
    const decoder = new TextDecoder('utf-8')
    const parser = new SseStreamParser()
    // 内部控制器终止时，中断「当前这一轮」的读取（单监听器，随流结束移除）
    let currentAbortReject: (() => void) | null = null
    const onControllerAbort = (): void => {
      currentAbortReject?.()
    }
    controller.signal.addEventListener('abort', onControllerAbort)

    const dispatch = (event: { event: string; data: string }): void => {
      if (event.event === 'token') {
        receivedAny.value = true
        handlers.onToken(event.data)
      } else if (event.event === 'meta') {
        try {
          handlers.onMeta(JSON.parse(event.data) as ChatMeta)
        } catch {
          // meta 解析失败不中断正文
        }
      } else if (event.event === 'error') {
        handlers.onError(event.data)
      }
    }

    /**
     * 单次读取：与「空闲超时 timer」竞争——mock 流不响应 abort 时也能按时中断。
     * 注意：计时器拒绝必须直通 race（不得经过外层 finish 守卫），否则 race 的拒绝
     * 会被守卫吞掉、读取循环永久挂起（曾因此导致测试超时）。
     */
    const readWithIdle = (): Promise<ReadableStreamReadResult<Uint8Array>> =>
      new Promise<ReadableStreamReadResult<Uint8Array>>((resolve, reject) => {
        let settled = false
        const finish = (fn: () => void): void => {
          if (!settled) {
            settled = true
            fn()
          }
        }
        currentAbortReject = () => {
          const err = new Error('aborted')
          err.name = 'AbortError'
          finish(() => reject(err))
        }
        let rejectIdle!: (err: Error) => void
        const idlePromise = new Promise<never>((_, rejectTimer) => {
          rejectIdle = rejectTimer
        })
        clearIdle()
        idleTimer = setTimeout(() => {
          fireIdle()
          rejectIdle(new Error('chat-idle-timeout'))
        }, IDLE_TIMEOUT_MS)
        void Promise.race([reader.read(), idlePromise]).then(
          result => finish(() => resolve(result)),
          error => finish(() => reject(error)),
        )
      })

    try {
      for (;;) {
        let chunk: ReadableStreamReadResult<Uint8Array>
        try {
          chunk = await readWithIdle()
        } catch (err) {
          if (idleFired) {
            handlers.onError('响应超时，请稍后重试')
            return
          }
          // 外部停止（AbortError）或网络中断：交外层区分处理
          throw err
        }
        if (chunk.done) {
          clearIdle()
          parser.finish().forEach(dispatch)
          handlers.onDone()
          return
        }
        parser.push(decoder.decode(chunk.value, { stream: true })).forEach(dispatch)
      }
    } finally {
      currentAbortReject = null
      controller.signal.removeEventListener('abort', onControllerAbort)
    }
  }

  try {
    let response = await openStream()
    if (response.status === 403) {
      // 会话归属他人（换账号后沿用旧 sessionId 等）：交由上层重建会话，不当作普通失败
      handlers.onSessionInvalid?.()
      return
    }
    if (!response.ok || !response.body) {
      handlers.onError(`对话请求失败（HTTP ${response.status}）`)
      return
    }
    try {
      await consume(response.body)
    } catch (err) {
      if (signal?.aborted) {
        throw err // 用户主动停止：原样上抛（store 按 AbortError 静默处理）
      }
      if (idleFired) {
        return // 已提示超时
      }
      // 网络中断：未收到任何 token 才重试一次（避免重复计费/重复执行）
      if (!receivedAny.value) {
        handlers.onError('网络中断，正在重试…')
        await delay(RETRY_DELAY_MS)
        const retry = await openStream()
        if (retry.status === 403) {
          handlers.onSessionInvalid?.()
          return
        }
        if (!retry.ok || !retry.body) {
          handlers.onError(`对话请求失败（HTTP ${retry.status}）`)
          return
        }
        try {
          await consume(retry.body)
        } catch (retryErr) {
          if (signal?.aborted) {
            throw retryErr
          }
          if (!idleFired) {
            handlers.onError('网络中断，对话未完成，请重试')
          }
        }
        return
      }
      handlers.onError('网络中断，对话未完成，请重试')
    }
  } finally {
    clearIdle()
    signal?.removeEventListener('abort', onExternalAbort)
  }
}
