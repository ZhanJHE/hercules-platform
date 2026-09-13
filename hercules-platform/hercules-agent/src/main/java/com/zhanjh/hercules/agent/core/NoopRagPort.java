package com.zhanjh.hercules.agent.core;

import com.zhanjh.hercules.agent.port.RagPort;
import com.zhanjh.hercules.agent.port.SyllabusSnippet;

import java.util.List;

/**
 * RAG 端口空实现（阶段 E）：应用未装配真实 RAG（hercules.rag.enabled=false）时兜底，
 * 检索恒返回空——推荐智能体提示词与未接入 RAG 时逐字一致。
 *
 * <p>装配规则：由 {@link com.zhanjh.hercules.agent.config.AgentConfig} 以
 * {@code @Bean + @ConditionalOnMissingBean(RagPort)} 注册；application 的 RagPortAdapter
 * （enabled=true 时注册）会覆盖本 Bean。本类自身不带 Spring 注解，保持纯 POJO 可单测。
 *
 * @author zhanjh
 * @since 0.2.0
 */
public class NoopRagPort implements RagPort {

    /**
     * 恒返回空列表。
     *
     * @param query 查询文本（未用）
     * @param topK  上限（未用）
     * @return 空列表
     */
    @Override
    public List<SyllabusSnippet> retrieve(String query, int topK) {
        return List.of();
    }
}
