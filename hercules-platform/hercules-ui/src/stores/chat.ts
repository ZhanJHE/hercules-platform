/**
 * 对话 store（阶段 D/G）：消息流式状态机 + SSE 消费 + 会话持久化与历史恢复。
 *
 * <p>状态机：idle → sending（user 消息入列 + assistant 占位流式接收）→ idle。
 * meta 事件挂到当前 assistant 消息（候选卡/确认按钮渲染依据）；error 事件写入消息体。
 *
 * <p>审查加固（FR-FE-02，多轮记忆刷新不丢失）：sessionId 按用户持久化到 localStorage
 * （hercules.chat.session.&lt;username&gt;），页面刷新/重新进入时 restore() 从服务端
 * 回读历史（GET /chat/history/{sessionId}）——此前 ChatView 挂载即 reset()，刷新即丢上下文；
 * 换账号自动换键，天然隔离；403（会话归属他人）时重建会话。
 *
 * @author zhanjh
 * @since 0.1.0
 */
import { defineStore } from 'pinia'
import { getChatHistory, streamChat } from '@/api/chat'
import { getProfile } from '@/api/tokenBox'
import type { ChatMessage, ChatMeta } from '@/types'

/** 生成会话 ID：优先 crypto.randomUUID；非安全上下文（http 非 localhost）无该 API 时降级随机串。 */
function newSessionId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID()
  }
  return `s-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 10)}`
}

/** 会话 ID 持久化键：按用户隔离（换账号不串历史）。 */
function sessionStorageKey(): string {
  const username = getProfile()?.username ?? 'anonymous'
  return `hercules.chat.session.${username}`
}

/** 从 localStorage 恢复上次会话 ID；无记录或非法时新建。 */
function loadSavedSessionId(): string {
  if (typeof localStorage === 'undefined') {
    return newSessionId()
  }
  const saved = localStorage.getItem(sessionStorageKey())
  return saved && saved.length > 0 && saved.length <= 64 ? saved : newSessionId()
}

export const useChatStore = defineStore('chat', {
  state: () => ({
    sessionId: loadSavedSessionId(),
    messages: [] as ChatMessage[],
    sending: false,
    /** 中断控制器（停止生成按钮） */
    controller: null as AbortController | null,
  }),
  actions: {
    /** 持久化当前会话 ID（用户维度），保证刷新后能恢复同一会话。 */
    persistSession(): void {
      if (typeof localStorage === 'undefined') {
        return
      }
      try {
        localStorage.setItem(sessionStorageKey(), this.sessionId)
      } catch {
        // 存储不可用（隐私模式配额等）时静默降级：仅本次会话内可用
      }
    },
    /** 挂载时恢复历史：回读服务端内存会话（多轮记忆在刷新后不丢失）。 */
    async restore(): Promise<void> {
      if (this.sending) {
        return
      }
      this.sessionId = loadSavedSessionId()
      try {
        const turns = await getChatHistory(this.sessionId)
        this.messages = turns.map(turn => ({
          role: turn.role === 'assistant' ? 'assistant' : 'user',
          content: turn.content ?? '',
        }))
      } catch (err) {
        if ((err as { code?: number }).code === 403) {
          // 会话归属他人（换账号后沿用旧 id 等）：重建会话
          this.reset()
        }
        // 其余错误（网络/超时/404）：保留空会话即可，发送时会话正常
      }
    },
    /** 发送一条用户消息并消费 SSE 流。 */
    async send(message: string): Promise<void> {
      if (this.sending || !message.trim()) {
        return
      }
      this.persistSession()
      this.sending = true
      this.messages.push({ role: 'user', content: message })
      this.messages.push({ role: 'assistant', content: '', streaming: true })
      // 占位消息入列后从数组取 reactive proxy：后续逐 token 修改必须经 proxy 才触发渲染
      const assistant = this.messages[this.messages.length - 1]

      this.controller = new AbortController()
      const handlers = {
        onToken: (token: string) => {
          assistant.content += token
        },
        onMeta: (meta: ChatMeta) => {
          assistant.meta = { ...assistant.meta, ...meta }
        },
        onError: (message: string) => {
          assistant.content = assistant.content || message
          assistant.error = true
        },
        onDone: () => {
          assistant.streaming = false
          this.sending = false
          this.controller = null
        },
        onSessionInvalid: () => {
          // 服务端判定会话归属他人：重建会话（换 sessionId + 清空消息）后提示用户重发
          this.reset()
          this.messages.push({
            role: 'assistant',
            content: '会话已失效，请重新发送。',
            error: true,
          })
        },
      }
      try {
        await streamChat(this.sessionId, message, handlers, this.controller.signal)
      } catch (err) {
        // AbortError = 用户主动停止；其余网络错误降级提示
        if ((err as Error).name !== 'AbortError') {
          assistant.content = assistant.content || '对话服务暂时不可用，请稍后再试。'
          assistant.error = true
        }
        assistant.streaming = false
        this.sending = false
        this.controller = null
      }
    },
    /** 停止生成（AbortController 中断 fetch）。 */
    stop(): void {
      this.controller?.abort()
    },
    /** 重置会话（新会话 ID + 清空消息）；进行中的生成一并终止并复位状态机。 */
    reset(): void {
      if (this.sending) {
        this.stop()
      }
      this.sending = false
      this.controller = null
      this.sessionId = newSessionId()
      this.persistSession()
      this.messages = []
    },
    /** 显式开启新会话（工具栏「新会话」按钮）：等同 reset 并立即持久化新 ID。 */
    newSession(): void {
      this.reset()
    },
  },
})
