package com.zhanjh.hercules.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhanjh.hercules.model.Semester;

/**
 * 学期表 Mapper（t_semester）：BaseMapper 通用 CRUD；当前学期解析（SemesterService）经本接口读取。
 *
 * @author zhanjh
 * @since 0.1.0
 */
public interface SemesterMapper extends BaseMapper<Semester> {
}
