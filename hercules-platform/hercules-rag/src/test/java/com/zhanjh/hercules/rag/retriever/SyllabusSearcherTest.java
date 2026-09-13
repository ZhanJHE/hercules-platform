package com.zhanjh.hercules.rag.retriever;

import com.zhanjh.hercules.rag.RagKeys;
import com.zhanjh.hercules.rag.config.RagProperties;
import com.zhanjh.hercules.rag.support.RagTestFakes;
import org.springframework.ai.document.Document;

import java.util.List;
import java.util.Map;

/**
 * SyllabusSearcher 单元测试（阶段 E）：内存版 VectorStore + RagRuntime 测试子类，
 * 覆盖命中映射、RAG 不可用降级、检索异常降级与元数据缺失容错。
 *
 * @author zhanjh
 * @since 0.2.0
 */
class SyllabusSearcherTest {

    private Document doc(String id, String courseId, String code, String name, String text, double score) {
        Map<String, Object> metadata = new java.util.LinkedHashMap<>();
        metadata.put(RagKeys.META_COURSE_ID, courseId);
        metadata.put(RagKeys.META_COURSE_CODE, code);
        metadata.put(RagKeys.META_COURSE_NAME, name);
        metadata.put(RagKeys.META_CHUNK_INDEX, 0);
        return Document.builder().id(id).text(text).metadata(metadata).score(score).build();
    }

    @org.junit.jupiter.api.Test
    void mapsHitsToChunksWithScore() {
        RagTestFakes.FakeVectorStore store = new RagTestFakes.FakeVectorStore(List.of(
                doc("rag:course:1001:0", "1001", "CS1001", "操作系统", "本课程介绍进程与内存管理。", 0.88)));
        RagProperties props = new RagProperties();
        SyllabusSearcher searcher = new SyllabusSearcher(new RagTestFakes.FakeRuntime(store, true), props);
        List<SyllabusChunk> chunks = searcher.retrieve("想学操作系统", 5);
        org.junit.jupiter.api.Assertions.assertEquals(1, chunks.size());
        SyllabusChunk chunk = chunks.get(0);
        org.junit.jupiter.api.Assertions.assertEquals(1001L, chunk.courseId());
        org.junit.jupiter.api.Assertions.assertEquals("CS1001", chunk.courseCode());
        org.junit.jupiter.api.Assertions.assertEquals("操作系统", chunk.courseName());
        org.junit.jupiter.api.Assertions.assertEquals("本课程介绍进程与内存管理。", chunk.chunkText());
        org.junit.jupiter.api.Assertions.assertEquals(0.88, chunk.score(), 1e-6);
        // 查询指令前缀已拼入检索查询
        org.junit.jupiter.api.Assertions.assertTrue(
                store.lastRequest.getQuery().startsWith(props.getEmbedding().getQueryInstruction()));
        org.junit.jupiter.api.Assertions.assertEquals(5, store.lastRequest.getTopK());
        org.junit.jupiter.api.Assertions.assertEquals(0.4, store.lastRequest.getSimilarityThreshold());
    }

    @org.junit.jupiter.api.Test
    void returnsEmptyWhenRuntimeNotReady() {
        RagTestFakes.FakeVectorStore store = new RagTestFakes.FakeVectorStore(List.of(
                doc("rag:course:1001:0", "1001", "CS1001", "操作系统", "内容", 0.9)));
        SyllabusSearcher searcher = new SyllabusSearcher(new RagTestFakes.FakeRuntime(store, false), new RagProperties());
        org.junit.jupiter.api.Assertions.assertTrue(searcher.retrieve("操作系统", 5).isEmpty());
    }

    @org.junit.jupiter.api.Test
    void returnsEmptyOnSearchFailure() {
        RagTestFakes.FakeVectorStore store = new RagTestFakes.FakeVectorStore(List.of(), true);
        SyllabusSearcher searcher = new SyllabusSearcher(new RagTestFakes.FakeRuntime(store, true), new RagProperties());
        org.junit.jupiter.api.Assertions.assertTrue(searcher.retrieve("操作系统", 5).isEmpty());
    }

    @org.junit.jupiter.api.Test
    void toleratesMissingMetadata() {
        Document doc = Document.builder().id("rag:course:7:0").text("孤立片段").build();
        RagTestFakes.FakeVectorStore store = new RagTestFakes.FakeVectorStore(List.of(doc));
        SyllabusSearcher searcher = new SyllabusSearcher(new RagTestFakes.FakeRuntime(store, true), new RagProperties());
        List<SyllabusChunk> chunks = searcher.retrieve("内容", 5);
        org.junit.jupiter.api.Assertions.assertEquals(1, chunks.size());
        org.junit.jupiter.api.Assertions.assertNull(chunks.get(0).courseId());
        org.junit.jupiter.api.Assertions.assertEquals("", chunks.get(0).courseCode());
    }
}
