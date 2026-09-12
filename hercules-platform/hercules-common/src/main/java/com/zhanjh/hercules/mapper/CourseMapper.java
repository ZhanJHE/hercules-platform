package com.zhanjh.hercules.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhanjh.hercules.model.Course;

/**
 * 课程目录表 Mapper（t_course，主档）：仅继承 MyBatis-Plus BaseMapper。
 *
 * <p>学期模型重构（2026-09）后，本 Mapper 只负责目录 CRUD（管理员维护、数据播种、RAG 索引
 * 读取 syllabus_text）；选课读路径（列表/详情）改由 CourseOfferingMapper 的 JOIN 查询承担，
 * 防超选的原子增减（increase/decreaseEnrolled）移到 CourseOfferingMapper（目标表 t_course_offering）。
 *
 * <p>MyBatis 动态代理生成实现，单例无状态，线程安全。
 *
 * @author zhanjh
 * @since 0.1.0
 */
public interface CourseMapper extends BaseMapper<Course> {
}
