/**
 * 全局唯一 401 刷新协调器（审查修复 FR-FE-01）。
 *
 * <p>此前 request.ts 与 chat.ts 各自 createRefreshCoordinator 一个实例：并发 401 时两个
 * 协调器会用<b>同一旧 refreshToken</b> 并发调 /auth/refresh，第二个必然 401 →
 * 误判会话失效、清空登录态并跳登录。收敛为单一模块级实例后，任意模块的 401 都共享
 * 同一个 inflight Promise（单飞），刷新恰好一次。
 *
 * @author zhanjh
 * @since 0.2.0
 */
import { createRefreshCoordinator } from './authRefresh'
import axios from 'axios'

/** 全局唯一刷新协调器：request.ts / chat.ts 只允许 import 本实例，禁止再各自 new。 */
export const refreshCoordinator = createRefreshCoordinator(
  (url, body) => axios.post(url, body),
  () => {
    window.location.assign('/login')
  },
)
