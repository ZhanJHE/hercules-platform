package com.zhanjh.hercules.agent.port;

import com.zhanjh.hercules.model.CourseView;

import java.util.List;

/**
 * 课程查询端口（阶段 D，学期模型重构 2026-09 适配）：多智能体模块对课程读能力的唯一依赖边界，
 * 由 application 模块的 AgentPortAdapter 适配到 CourseService（走多级缓存读路径）。
 *
 * <p>端口反转动机：依赖方向 common ← cache ← sync ← agent ← application 不可成环，
 * agent 不能直接依赖 application 的服务类；经端口接口 + 适配器实现解耦。
 *
 * <p>数据形态：返回 {@link CourseView}（班次 × 目录 × 教师的视图）——id 为<b>开课班次 id</b>，
 * 检索与详情均按当前学期过滤；智能体链感知的课程即「当前可选的班次」。
 *
 * @author zhanjh
 * @since 0.1.0
 */
public interface CourseQueryPort {

    /**
     * 按关键词检索当前学期课程（匹配课程名/编号/教师名，LIKE 模糊）。
     *
     * @param keyword 关键词（null/空白 = 全量）
     * @param limit   返回上限（分页 size）
     * @return 候选课程视图列表
     */
    List<CourseView> search(String keyword, int limit);

    /**
     * 按班次主键查课程详情。
     *
     * @param id 开课班次主键
     * @return 课程视图；不存在时为 null
     */
    CourseView detail(Long id);
}
