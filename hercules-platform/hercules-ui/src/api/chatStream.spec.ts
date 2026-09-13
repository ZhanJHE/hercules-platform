/**
 * streamChat 流式 API 单元测试（审查加固 FR-FE-01/02 的前端规格）：
 * 空闲超时中断、断流重试（仅未收到 token 时）、首 token 后不重试。
 *
 * <p>用 stub fetch 注入可控 Response 流：超时用「永不发出数据的流」+ 假时钟推进
 * IDLE_TIMEOUT_MS；断流用「发出若干数据后 error 的流」。
 *
 * @author zhanjh
 * @since 0.2.0
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

// element-plus 仅被 request.ts 顶层引用（getChatHistory 的 http 实例），本规格不关心其行为
vi.mock('element-plus', () => ({ ElMessage: { error: vi.fn(), success: vi.fn(), warning: vi.fn() } }))

import { IDLE_TIMEOUT_MS, streamChat } from './chat'

/** 构造正常 SSE 响应（发出全部块后关闭）。 */
function sseResponse(chunks: string[]): Response {
  const stream = new ReadableStream<Uint8Array>({
    start(controller) {
      for (const chunk of chunks) {
        controller.enqueue(new TextEncoder().encode(chunk))
      }
      controller.close()
    },
  })
  return new Response(stream, { status: 200, headers: { 'Content-Type': 'text/event-stream' } })
}

/** 构造「永不发出数据」的响应（模拟模型/链路挂起）。 */
function hangResponse(): Response {
  return new Response(new ReadableStream<Uint8Array>({ start() { /* 永不发数据 */ } }), { status: 200 })
}

/** 构造「发出 chunk 后网络中断」的响应（error 延后到下一拍：undici 同步 enqueue+error 会丢弃缓冲数据）。 */
function brokenAfterResponse(chunk: string): Response {
  const stream = new ReadableStream<Uint8Array>({
    start(controller) {
      controller.enqueue(new TextEncoder().encode(chunk))
      setTimeout(() => controller.error(new Error('conn reset')), 0)
    },
  })
  return new Response(stream, { status: 200 })
}

/** 空回调集合（只关心 onToken/onError/onDone）。 */
function noopHandlers(onToken: ReturnType<typeof vi.fn>, onError: ReturnType<typeof vi.fn>, onDone: ReturnType<typeof vi.fn>) {
  return { onToken, onError, onDone, onMeta: vi.fn() }
}

describe('streamChat（空闲超时与断流重试）', () => {
  beforeEach(() => {
    vi.useFakeTimers()
  })

  afterEach(() => {
    vi.useRealTimers()
    vi.unstubAllGlobals()
  })

  it('空闲超时：60s 无任何数据 → 中断并提示，不触发 onDone', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(hangResponse()))
    const onToken = vi.fn()
    const onError = vi.fn()
    const onDone = vi.fn()

    const promise = streamChat('s', 'hi', noopHandlers(onToken, onError, onDone))
    // 推进微任务让 fetch 建立、进入首次读取（armed 60s 空闲计时）
    await vi.advanceTimersByTimeAsync(0)
    await vi.advanceTimersByTimeAsync(IDLE_TIMEOUT_MS + 100)
    await promise

    expect(onError).toHaveBeenCalledWith('响应超时，请稍后重试')
    expect(onToken).not.toHaveBeenCalled()
    expect(onDone).not.toHaveBeenCalled()
  })

  it('未收到任何 token 时网络中断：重试一次（同 sessionId 重发）并成功消费', async () => {
    vi.stubGlobal('fetch', vi.fn()
      .mockResolvedValueOnce(brokenAfterResponse('event: ping\ndata: x\n\n')) // 首个 chunk 不含 token → 未收到正文
      .mockResolvedValueOnce(sseResponse(['event: token\ndata: hi\n\n'])))

    const onToken = vi.fn()
    const onError = vi.fn()
    const onDone = vi.fn()

    const promise = streamChat('s', 'hi', noopHandlers(onToken, onError, onDone))
    await vi.advanceTimersByTimeAsync(0) // 首次读取：拿到 ping 后断流 → 进入重试退避
    await vi.advanceTimersByTimeAsync(500) // 退避结束 → 重发
    await promise

    expect(fetch).toHaveBeenCalledTimes(2)
    expect(onError).toHaveBeenCalledWith('网络中断，正在重试…')
    expect(onToken).toHaveBeenCalledWith('hi')
    expect(onDone).toHaveBeenCalledTimes(1)
  })

  it('已收到 token 后网络中断：不重试，直接提示未完成', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(brokenAfterResponse('event: token\ndata: 前\n\n')))

    const onToken = vi.fn()
    const onError = vi.fn()
    const onDone = vi.fn()

    const promise = streamChat('s', 'hi', noopHandlers(onToken, onError, onDone))
    await vi.advanceTimersByTimeAsync(0)
    await promise

    expect(fetch).toHaveBeenCalledTimes(1) // 不重试：已产生回复，避免重复计费/重复执行
    expect(onToken).toHaveBeenCalledWith('前')
    expect(onError).toHaveBeenCalledWith('网络中断，对话未完成，请重试')
    expect(onDone).not.toHaveBeenCalled()
  })

  it('外部停止（AbortSignal）原样上抛 AbortError，不提示超时', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(hangResponse()))
    const onError = vi.fn()

    const controller = new AbortController()
    const promise = streamChat('s', 'hi', noopHandlers(vi.fn(), onError, vi.fn()), controller.signal)
    await vi.advanceTimersByTimeAsync(0)
    controller.abort()

    await expect(promise).rejects.toMatchObject({ name: 'AbortError' })
    expect(onError).not.toHaveBeenCalled()
  })
})
