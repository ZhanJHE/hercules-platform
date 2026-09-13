package com.zhanjh.hercules.agent.port;

import java.util.List;

/**
 * RAG 检索端口（阶段 E）：多智能体模块对课程大纲语义检索的唯一依赖边界。
 *
 * <p>端口反转动机与 CourseQueryPort 一致：agent 不感知 RAG 实现（hercules-rag 模块与
 * Redis 向量库/本地 ONNX embedding），由 application 的 RagPortAdapter 适配；实现缺失时
 * {@link com.zhanjh.hercules.agent.core.NoopRagPort}（@ConditionalOnMissingBean）兜底返回空，
 * 推荐智能体行为与未接入 RAG 时一致。
 *
 * @author zhanjh
 * @since 0.2.0
 */
public interface RagPort {

    /**
     * 语义检索课程大纲片段。
     *
     * @param query 用户查询文本（原始消息）
     * @param topK  返回片段数上限
     * @return 片段列表（RAG 不可用或检索失败时为空列表）
     */
    List<SyllabusSnippet> retrieve(String query, int topK);
}
