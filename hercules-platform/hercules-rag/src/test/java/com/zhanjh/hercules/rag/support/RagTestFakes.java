package com.zhanjh.hercules.rag.support;

import com.zhanjh.hercules.rag.config.RagProperties;
import com.zhanjh.hercules.rag.core.RagRuntime;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.boot.autoconfigure.data.redis.RedisProperties;

import java.util.List;

/**
 * RAG 模块测试共享 fake（阶段 E）：内存版 VectorStore 与跳过真实初始化的 RagRuntime 子类，
 * 让检索/索引单测零网络、零 Redis、零 ONNX。
 *
 * @author zhanjh
 * @since 0.2.0
 */
public final class RagTestFakes {

    private RagTestFakes() {
    }

    /**
     * RagRuntime 测试子类：ensureReady 空操作，就绪状态与向量库由测试注入。
     *
     * @author zhanjh
     * @since 0.2.0
     */
    public static class FakeRuntime extends RagRuntime {

        /** 测试用向量库。 */
        private final VectorStore store;

        /** 测试用就绪标记。 */
        private final boolean ready;

        /**
         * @param store 注入的向量库
         * @param ready 就绪标记
         */
        public FakeRuntime(VectorStore store, boolean ready) {
            super(new RagProperties(), new RedisProperties(), new RagMetrics(null), "C:\\test");
            this.store = store;
            this.ready = ready;
        }

        @Override
        public synchronized void ensureReady() {
            // 跳过真实初始化（不加载 ONNX、不连 Redis）
        }

        @Override
        public boolean isReady() {
            return ready;
        }

        @Override
        public VectorStore getVectorStore() {
            return store;
        }

        @Override
        public RagMetrics getMetrics() {
            return new RagMetrics(null);
        }
    }

    /**
     * 内存版向量库：add 记录文档，similaritySearch 返回注入结果；可注入检索异常。
     *
     * @author zhanjh
     * @since 0.2.0
     */
    public static class FakeVectorStore implements VectorStore {

        /** 最近 add 的文档（索引断言用）。 */
        private final List<Document> added = new java.util.ArrayList<>();

        /** 检索结果注入点。 */
        private final List<Document> results;

        /** 最近一次检索请求。 */
        public SearchRequest lastRequest;

        /** 是否抛异常。 */
        private final boolean failOnSearch;

        /**
         * @param results 检索返回的文档
         */
        public FakeVectorStore(List<Document> results) {
            this(results, false);
        }

        /**
         * @param results       检索返回的文档
         * @param failOnSearch  检索是否抛异常
         */
        public FakeVectorStore(List<Document> results, boolean failOnSearch) {
            this.results = results == null ? List.of() : results;
            this.failOnSearch = failOnSearch;
        }

        @Override
        public void add(List<Document> documents) {
            added.addAll(documents);
        }

        /**
         * 最近一次 add 的文档。
         *
         * @return 文档列表
         */
        public List<Document> added() {
            return added;
        }

        @Override
        public void delete(List<String> idList) {
            // 未用
        }

        @Override
        public void delete(Filter.Expression filterExpression) {
            // 未用
        }

        @Override
        public List<Document> similaritySearch(SearchRequest request) {
            this.lastRequest = request;
            if (failOnSearch) {
                throw new IllegalStateException("simulated search failure");
            }
            return results;
        }
    }
}
