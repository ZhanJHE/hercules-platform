/**
 * 监控 store（阶段 G）：驾驶舱快照 + 20s 轮询 + 命中率采样（ECharts 数据源）。
 *
 * <p>审查加固（FR-FE-03）：页面隐藏时暂停轮询——浏览器对后台标签页的 setInterval
 * 会节流（Chrome 后台 1 次/分钟），恢复可见时立即补拉一次，避免无效请求堆积
 * 与「恢复后图表长时间空白」。
 *
 * @author zhanjh
 * @since 0.1.0
 */
import { defineStore } from 'pinia'
import { getCacheStats } from '@/api/monitor'
import type { CacheStats } from '@/types'

/** 可见性监听器（模块级持有：addEventListener/removeEventListener 需要同一函数引用）。 */
let visibilityHandler: (() => void) | null = null

export const useMonitorStore = defineStore('monitor', {
  state: () => ({
    snapshot: {} as CacheStats,
    /** 命中率采样（时间标签 + 百分比），驾驶舱折线数据源 */
    history: [] as Array<{ time: string; rate: number }>,
    loading: false,
    pollingTimer: 0,
  }),
  actions: {
    async fetchStats(): Promise<void> {
      this.loading = true
      try {
        this.snapshot = await getCacheStats()
        const rate = Math.round((this.snapshot.cacheHitRate ?? 0) * 1000) / 10
        const time = new Date().toLocaleTimeString('zh-CN', { hour12: false })
        this.history.push({ time, rate })
        if (this.history.length > 30) {
          this.history.shift()
        }
      } finally {
        this.loading = false
      }
    },
    startPolling(intervalMs = 20000): void {
      this.stopPolling()
      void this.fetchStats()
      this.pollingTimer = window.setInterval(() => {
        // 页面隐藏时跳过本轮（后台标签页定时器被节流，隐藏期轮询无意义）
        if (typeof document !== 'undefined' && document.hidden) {
          return
        }
        void this.fetchStats()
      }, intervalMs)
      // 恢复可见：立即补拉一次（后台期间可能已产生数据变化）
      visibilityHandler = () => {
        if (!document.hidden) {
          void this.fetchStats()
        }
      }
      if (typeof document !== 'undefined') {
        document.addEventListener('visibilitychange', visibilityHandler)
      }
    },
    stopPolling(): void {
      if (this.pollingTimer) {
        window.clearInterval(this.pollingTimer)
        this.pollingTimer = 0
      }
      if (visibilityHandler) {
        if (typeof document !== 'undefined') {
          document.removeEventListener('visibilitychange', visibilityHandler)
        }
        visibilityHandler = null
      }
    },
  },
})
