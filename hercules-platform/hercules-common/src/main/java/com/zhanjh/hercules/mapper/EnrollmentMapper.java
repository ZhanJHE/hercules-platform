package com.zhanjh.hercules.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhanjh.hercules.model.Enrollment;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;

/**
 * 学生选课记录表 Mapper（t_enrollment）：BaseMapper 通用 CRUD + 当前学期学分合计查询。
 *
 * <p>实际用到的通用能力（见 EnrollmentService）：
 * <ul>
 *   <li>insert —— 写入选课记录，status/create_time/update_time 由应用层赋值；</li>
 *   <li>selectOne + QueryWrapper —— 按 student_id + offering_id + status=1 查有效选课，
 *       配合 orderByDesc("id").last("LIMIT 1") 取最新一条；</li>
 *   <li>updateById —— 退课时更新 status 与 update_time；</li>
 *   <li>sumCreditsInSemester —— 25 学分上限校验：学生某学期有效选课的目录学分合计。</li>
 * </ul>
 *
 * <p>MyBatis 动态代理生成实现，单例无状态，线程安全。
 *
 * @author zhanjh
 * @since 0.1.0
 */
public interface EnrollmentMapper extends BaseMapper<Enrollment> {

    /**
     * 统计学生某学期有效选课（status=1）的目录学分合计（25 学分上限校验的数据源）。
     *
     * @param studentId  学生业务号，非 null
     * @param semesterId 学期 id，非 null
     * @return 学分合计；无记录返回 null（调用方按 0 处理）
     */
    @Select("SELECT COALESCE(SUM(c.credit), 0) FROM t_enrollment e "
            + "JOIN t_course_offering o ON o.id = e.offering_id "
            + "JOIN t_course c ON c.id = o.course_id "
            + "WHERE e.student_id = #{studentId} AND e.status = 1 AND o.semester_id = #{semesterId}")
    BigDecimal sumCreditsInSemester(@Param("studentId") Long studentId,
                                    @Param("semesterId") Long semesterId);

    /**
     * 条件退课：仅当存在该学生-班次的 status=1 有效记录时置为退选（status=2）。
     *
     * <p>并发双击退课的幂等基石：两个并发请求同时执行本语句时，数据库行锁使后者
     * 重估得到 0 行受影响 → 抛 404 结束事务，<b>不会</b>出现「两次扣减人数但只退一条记录」
     * 的不一致（修复前 withdraw 先 SELECT 后无条件 updateById 的缺陷）。
     *
     * @param studentId  学生业务号，非 null
     * @param offeringId 班次 id，非 null
     * @return 受影响行数：1-已置为退选；0-无有效选课记录（并发落败方）
     */
    @Update("UPDATE t_enrollment SET status = 2, update_time = CURRENT_TIMESTAMP(3) "
            + "WHERE student_id = #{studentId} AND offering_id = #{offeringId} AND status = 1")
    int withdrawRow(@Param("studentId") Long studentId,
                    @Param("offeringId") Long offeringId);
}
