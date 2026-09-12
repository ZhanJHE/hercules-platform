package com.zhanjh.hercules.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhanjh.hercules.model.Teacher;

/**
 * 教师表 Mapper（t_teacher）：BaseMapper 通用 CRUD；详情组装按 teacherId 取姓名（经短 TTL 缓存）。
 *
 * @author zhanjh
 * @since 0.1.0
 */
public interface TeacherMapper extends BaseMapper<Teacher> {
}
