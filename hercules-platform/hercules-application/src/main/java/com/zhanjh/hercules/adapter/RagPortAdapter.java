package com.zhanjh.hercules.adapter;

import com.zhanjh.hercules.agent.port.RagPort;
import com.zhanjh.hercules.agent.port.SyllabusSnippet;
import com.zhanjh.hercules.rag.retriever.SyllabusChunk;
import com.zhanjh.hercules.rag.retriever.SyllabusSearcher;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 智能体 RAG 端口适配器（阶段 E）：把 agent 模块声明的 {@link RagPort} 适配到
 * hercules-rag 的 {@link SyllabusSearcher}（Redis 向量库 + 本地 ONNX embedding）。
 *
 * <p>依赖方向：application → agent + rag（agent 与 rag 互不感知）；
 * {@code @ConditionalOnProperty(hercules.rag.enabled=true)}：RAG 关闭时本适配器不注册，
 * agent 侧由 {@link com.zhanjh.hercules.agent.core.NoopRagPort} 兜底（恒空检索）。
 *
 * <p>线程安全性：SyllabusSearcher 线程安全，可并发调用。
 *
 * @author zhanjh
 * @since 0.2.0
 */
@Component
@ConditionalOnProperty(prefix = "hercules.rag", name = "enabled", havingValue = "true")
public class RagPortAdapter implements RagPort {

    /** 大纲语义检索器（hercules-rag）。 */
    private final SyllabusSearcher searcher;

    /**
     * @param searcher 大纲语义检索器
     */
    public RagPortAdapter(SyllabusSearcher searcher) {
        this.searcher = searcher;
    }

    /**
     * 语义检索并映射为 agent 侧片段记录。
     *
     * @param query 用户查询文本
     * @param topK  片段数上限
     * @return 片段列表（不可用/失败时为空）
     */
    @Override
    public List<SyllabusSnippet> retrieve(String query, int topK) {
        return searcher.retrieve(query, topK).stream()
                .map(this::toSnippet)
                .toList();
    }

    /**
     * rag 侧片段 → agent 侧片段（类型隔离，跨模块不共享模型）。
     *
     * @param chunk rag 侧片段
     * @return agent 侧片段
     */
    private SyllabusSnippet toSnippet(SyllabusChunk chunk) {
        return new SyllabusSnippet(chunk.courseId(), chunk.courseCode(), chunk.courseName(),
                chunk.chunkText(), chunk.score());
    }
}
