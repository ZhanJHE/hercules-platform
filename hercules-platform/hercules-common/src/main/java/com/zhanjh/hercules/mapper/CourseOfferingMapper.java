package com.zhanjh.hercules.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.zhanjh.hercules.model.CourseOffering;
import com.zhanjh.hercules.model.CourseView;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 开课班次表 Mapper（t_course_offering）：BaseMapper 通用 CRUD + 防超选原子增减 + 课程视图 JOIN。
 *
 * <p>学期模型重构（2026-09）后，本类是选课读/写路径的核心数据访问入口：
 * <ul>
 *   <li>increase/decreaseEnrolled：对 t_course_offering.enrolled 的原子条件更新，
 *       并发选课/退课在数据库行锁下天然串行化（原 CourseMapper 的防超选语义平移而来）；</li>
 *   <li>selectViewPage：班次 × 目录 × 教师 的 JOIN 分页（列表读路径，按当前学期过滤）；</li>
 *   <li>selectViewByOfferingIds：按班次 id 批量取视图（智能体候选/我的选课组装）。</li>
 * </ul>
 *
 * <p>MyBatis 动态代理生成实现，单例无状态，线程安全。
 *
 * @author zhanjh
 * @since 0.1.0
 */
public interface CourseOfferingMapper extends BaseMapper<CourseOffering> {

    /**
     * 原子占坑：仅当仍有余量（enrolled &lt; capacity）时把 enrolled +1，保证并发选课不超容量。
     * 返回行数由调用方（EnrollmentService.enroll）判定：1-占坑成功；0-容量已满，映射为 409 冲突。
     *
     * @param id 班次主键，非 null
     * @return 受影响行数：1 表示占坑成功，0 表示容量已满或班次不存在
     */
    @Update("UPDATE t_course_offering SET enrolled = enrolled + 1, update_time = CURRENT_TIMESTAMP(3) "
            + "WHERE id = #{id} AND enrolled < capacity")
    int increaseEnrolled(@Param("id") Long id);

    /**
     * 原子退坑：仅当已选人数大于 0（enrolled &gt; 0）时把 enrolled -1，与 increaseEnrolled 对称，防止退成负数。
     *
     * @param id 班次主键，非 null
     * @return 受影响行数：1 表示退坑成功，0 表示已选人数为 0 或班次不存在
     */
    @Update("UPDATE t_course_offering SET enrolled = enrolled - 1, update_time = CURRENT_TIMESTAMP(3) "
            + "WHERE id = #{id} AND enrolled > 0")
    int decreaseEnrolled(@Param("id") Long id);

    /**
     * 课程视图分页（列表读路径）：按当前学期过滤 + 关键词模糊匹配（课程名/编码/教师名）+ 固定 id 升序。
     *
     * <p>关键词大小写无关：UPPER 双向归一（审查修复 FR-CACHE-01 配套——H2 的 LIKE 区分
     * 大小写而 MySQL ci 排序规则不区分，UPPER 后两库语义一致；缓存键已在 CacheKeys 小写化，
     * 归一方向统一为小写）。前导通配 LIKE 本就不能走 B 树索引，UPPER 不引入额外回退。
     *
     * <p>由 MybatisPlusInterceptor 的 PaginationInnerInterceptor 生成 COUNT + LIMIT；
     * 结果映射为 {@link CourseView}（无 @TableName 的只读 VO，仅作映射目标）。
     *
     * @param page       MyBatis-Plus 分页对象（current/size）
     * @param semesterId 当前学期 id（非 null）
     * @param keyword    搜索关键字（null/空白 = 全量）
     * @return 当前页视图列表
     */
    @Select("""
            <script>
            SELECT o.id, o.course_id, o.semester_id, c.course_code, c.course_name,
                   t.name AS teacher_name, c.credit, o.capacity, o.enrolled,
                   o.schedule_json, c.prerequisites_json, c.syllabus_url
            FROM t_course_offering o
            JOIN t_course c ON c.id = o.course_id
            LEFT JOIN t_teacher t ON t.id = o.teacher_id
            WHERE o.semester_id = #{semesterId} AND o.status = 1
            <if test="keyword != null and keyword != ''">
              AND (UPPER(c.course_name) LIKE CONCAT('%', UPPER(#{keyword}), '%')
                   OR UPPER(c.course_code) LIKE CONCAT('%', UPPER(#{keyword}), '%')
                   OR UPPER(t.name) LIKE CONCAT('%', UPPER(#{keyword}), '%'))
            </if>
            ORDER BY o.id
            </script>
            """)
    IPage<CourseView> selectViewPage(IPage<CourseView> page,
                                     @Param("semesterId") Long semesterId,
                                     @Param("keyword") String keyword);

    /**
     * 按班次 id 列表批量取课程视图（智能体「我的选课」/候选组装）。
     *
     * @param offeringIds 班次 id 列表，非 null
     * @return 视图列表（按传入 id 的数据库返回顺序）
     */
    @Select("""
            <script>
            SELECT o.id, o.course_id, o.semester_id, c.course_code, c.course_name,
                   t.name AS teacher_name, c.credit, o.capacity, o.enrolled,
                   o.schedule_json, c.prerequisites_json, c.syllabus_url
            FROM t_course_offering o
            JOIN t_course c ON c.id = o.course_id
            LEFT JOIN t_teacher t ON t.id = o.teacher_id
            WHERE o.id IN
            <foreach collection="offeringIds" item="oid" open="(" separator="," close=")">#{oid}</foreach>
            </script>
            """)
    List<CourseView> selectViewsByOfferingIds(@Param("offeringIds") List<Long> offeringIds);
}
