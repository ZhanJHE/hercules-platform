package com.zhanjh.hercules.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhanjh.hercules.model.Student;

/**
 * 学生表 Mapper（t_student）：BaseMapper 通用 CRUD；账号播种（AuthUserSeeder/TestDataSeeder）经本接口读取。
 *
 * @author zhanjh
 * @since 0.1.0
 */
public interface StudentMapper extends BaseMapper<Student> {
}
