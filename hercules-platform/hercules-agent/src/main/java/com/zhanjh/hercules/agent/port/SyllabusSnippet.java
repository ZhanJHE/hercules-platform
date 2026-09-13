package com.zhanjh.hercules.agent.port;

/**
 * 一条检索命中的大纲片段（阶段 E）：RagPort 的返回载体。
 *
 * <p>courseId 为课程目录 id（t_course.id），推荐智能体用它把片段归属到候选课程；
 * chunkText 为切块后的大纲正文，拼进提示词作为推荐理由的非结构化依据（FR-MA-03）。
 *
 * @author zhanjh
 * @since 0.2.0
 */
public record SyllabusSnippet(Long courseId, String courseCode, String courseName, String chunkText, double score) {
}
