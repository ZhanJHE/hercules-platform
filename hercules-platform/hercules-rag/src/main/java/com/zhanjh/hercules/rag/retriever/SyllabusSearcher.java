package com.zhanjh.hercules.rag.retriever;

import com.zhanjh.hercules.rag.RagKeys;
import com.zhanjh.hercules.rag.config.RagProperties;
import com.zhanjh.hercules.rag.core.RagRuntime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 课程大纲语义检索器（阶段 E）：query 向量化 → Redis 向量库 top-K 相似检索 →
 * 映射为 {@link SyllabusChunk} 片段列表。
 *
 * <p>降级语义：RAG 未就绪或检索异常 → 返回空列表并计数，不抛异常——
 * 调用方（推荐智能体）按「无大纲上下文」处理，对话质量不受影响。
 *
 * <p>查询指令：bge v1.5 检索惯例是查询侧加指令前缀、文档侧不加
 * （配置 hercules.rag.embedding.query-instruction，可置空关闭）。
 *
 * <p>线程安全性：依赖均为线程安全组件，可并发调用。
 *
 * @author zhanjh
 * @since 0.2.0
 */
@Component
@ConditionalOnProperty(prefix = "hercules.rag", name = "enabled", havingValue = "true")
public class SyllabusSearcher {

    /** 日志记录器。 */
    private static final Logger log = LoggerFactory.getLogger(SyllabusSearcher.class);

    /** RAG 运行时（惰性初始化 + 状态）。 */
    private final RagRuntime runtime;

    /** RAG 配置（top-k、相似度阈值、查询指令）。 */
    private final RagProperties props;

    /**
     * @param runtime RAG 运行时
     * @param props   RAG 配置
     */
    public SyllabusSearcher(RagRuntime runtime, RagProperties props) {
        this.runtime = runtime;
        this.props = props;
    }

    /**
     * 语义检索课程大纲片段。
     *
     * @param query 用户查询文本（原始消息，可为 null/空白）
     * @param topK  返回片段数上限
     * @return 片段列表（不可用时为空列表）
     */
    public List<SyllabusChunk> retrieve(String query, int topK) {
        runtime.ensureReady();
        if (!runtime.isReady()) {
            runtime.getMetrics().recordError();
            return List.of();
        }
        try {
            String searchText = props.getEmbedding().getQueryInstruction()
                    + (query == null ? "" : query);
            List<Document> hits = runtime.getVectorStore().similaritySearch(
                    SearchRequest.builder()
                            .query(searchText)
                            .topK(topK)
                            .similarityThreshold(props.getMinScore())
                            .build());
            List<SyllabusChunk> chunks = hits.stream().map(this::toChunk).toList();
            runtime.getMetrics().recordRetrieval(!chunks.isEmpty());
            if (!chunks.isEmpty()) {
                log.info("[hercules-rag] 检索命中 {} 篇（queryLen={}）", chunks.size(), query == null ? 0 : query.length());
            }
            return chunks;
        } catch (Exception e) {
            log.warn("[hercules-rag] 检索失败，返回空（对话不受影响）: {}", e.toString());
            runtime.getMetrics().recordError();
            return List.of();
        }
    }

    /**
     * Document → SyllabusChunk（元数据字段字符串化读取，缺失按空处理）。
     *
     * @param doc 向量检索命中的文档
     * @return 片段
     */
    private SyllabusChunk toChunk(Document doc) {
        Map<String, Object> metadata = doc.getMetadata();
        Long courseId = parseLong(metadata.get(RagKeys.META_COURSE_ID));
        String code = str(metadata.get(RagKeys.META_COURSE_CODE));
        String name = str(metadata.get(RagKeys.META_COURSE_NAME));
        double score = doc.getScore() == null ? 0.0 : doc.getScore();
        return new SyllabusChunk(courseId, code, name, doc.getText(), score);
    }

    /**
     * 元数据值转字符串（null → ""）。
     *
     * @param value 元数据值
     * @return 字符串
     */
    private String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    /**
     * 元数据值转 Long（解析失败 → null）。
     *
     * @param value 元数据值
     * @return Long 或 null
     */
    private Long parseLong(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return Long.parseLong(String.valueOf(value));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
