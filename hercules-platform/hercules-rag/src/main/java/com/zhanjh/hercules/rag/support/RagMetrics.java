package com.zhanjh.hercules.rag.support;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * RAG 监控指标（阶段 E）：检索调用/命中/错误计数与索引文档数，
 * 经 micrometer 注册到 /actuator/prometheus（与现有缓存指标同栈）。
 *
 * <p>线程安全性：Micrometer Counter 线程安全；MeterRegistry 可为 null（单元测试不装配）。
 *
 * @author zhanjh
 * @since 0.2.0
 */
public class RagMetrics {

    /** 指标名前缀。 */
    private static final String PREFIX = "hercules.rag.";

    /** 检索调用总数。 */
    private final Counter retrievalTotal;

    /** 检索有命中（返回非空）的次数。 */
    private final Counter retrievalHits;

    /** 检索异常次数（embedding/向量库不可用或调用失败）。 */
    private final Counter retrievalErrors;

    /** 当前索引文档数（启动建索引/手动重建后设置）。 */
    private volatile double indexedDocs;

    /**
     * @param registry 指标注册表（可为 null，此时用 SimpleMeterRegistry 作 no-op 目标）
     */
    public RagMetrics(MeterRegistry registry) {
        MeterRegistry target = registry != null ? registry : new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        this.retrievalTotal = Counter.builder(PREFIX + "retrieval.total").description("RAG 检索调用总数").register(target);
        this.retrievalHits = Counter.builder(PREFIX + "retrieval.hits").description("RAG 检索命中次数").register(target);
        this.retrievalErrors = Counter.builder(PREFIX + "retrieval.errors").description("RAG 检索失败次数").register(target);
        Gauge.builder(PREFIX + "index.docs", this, RagMetrics::getIndexedDocs)
                .description("RAG 索引文档数").register(target);
    }

    /**
     * 记录一次检索（含是否命中）。
     *
     * @param hit 是否返回了非空片段
     */
    public void recordRetrieval(boolean hit) {
        retrievalTotal.increment();
        if (hit) {
            retrievalHits.increment();
        }
    }

    /**
     * 记录一次检索失败。
     */
    public void recordError() {
        retrievalErrors.increment();
    }

    /**
     * 记录索引文档数。
     *
     * @param count 文档数
     */
    public void recordIndexed(int count) {
        this.indexedDocs = count;
    }

    /**
     * 读取当前索引文档数（Gauge 用）。
     *
     * @return 文档数
     */
    public double getIndexedDocs() {
        return indexedDocs;
    }
}
