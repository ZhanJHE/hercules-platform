/**
 * 选课 store（阶段 G）：选课/退课/我的记录。
 *
 * <p>跨 store 依赖单向：选课/退课成功后调 courseStore.fetchList 刷新容量（铁律 4）。
 *
 * @author zhanjh
 * @since 0.1.0
 */
import { defineStore } from 'pinia'
import { getCourse } from '@/api/course'
import { myEnrollments as apiMyEnrollments, withdraw as apiWithdraw, enroll as apiEnroll } from '@/api/enrollment'
import { useCourseStore } from './course'
import type { Course, Enrollment } from '@/types'

export const useEnrollmentStore = defineStore('enrollment', {
  state: () => ({
    myEnrollments: [] as Enrollment[],
    /** 有效选课（status=1）对应的课程对象列表 */
    myCourses: [] as Course[],
    enrolling: false,
    loading: false,
  }),
  getters: {
    activeEnrollments: state => state.myEnrollments.filter(e => e.status === 1),
    totalCredits: state => {
      const cents = state.myCourses.reduce((sum, c) => sum + Math.round((Number.parseFloat(String(c.credit ?? '0')) || 0) * 10), 0)
      return cents / 10
    },
  },
  actions: {
    async fetchMine(): Promise<void> {
      this.loading = true
      try {
        this.myEnrollments = await apiMyEnrollments()
        // 审查加固（FR-FE-04）：逐条 getCourse 串行（N 次往返）改 Promise.all 并行——
        // 已选课程多时详情加载从 O(N) 串行降为单次往返
        this.myCourses = await Promise.all(
          this.activeEnrollments.map(e => getCourse(e.offeringId)),
        )
      } finally {
        this.loading = false
      }
    },
    async enroll(offeringId: number): Promise<Enrollment> {
      this.enrolling = true
      try {
        const created = await apiEnroll(offeringId)
        // 单向依赖：选课成功后刷新课程列表容量
        await useCourseStore().fetchList()
        await this.fetchMine()
        return created
      } finally {
        this.enrolling = false
      }
    },
    async withdraw(offeringId: number): Promise<Enrollment> {
      const withdrawn = await apiWithdraw(offeringId)
      await useCourseStore().fetchList()
      await this.fetchMine()
      return withdrawn
    },
  },
})
