package com.zhanjh.hercules.rag.retriever;

/**
 * 一条检索命中的大纲片段（阶段 E）：由向量检索命中的 Document 映射而来。
 *
 * <p>courseId 为课程目录 id（t_course.id），供推荐智能体把片段归属到候选课程；
 * score 为相似度（[0,1]，越大越相关）。
 *
 * @author zhanjh
 * @since 0.2.0
 */
public record SyllabusChunk(Long courseId, String courseCode, String courseName, String chunkText, double score) {
}
