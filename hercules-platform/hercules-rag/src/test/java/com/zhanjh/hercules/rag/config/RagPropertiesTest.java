package com.zhanjh.hercules.rag.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * RagProperties 单元测试（阶段 E）：默认值与 setter 校验。
 *
 * @author zhanjh
 * @since 0.2.0
 */
class RagPropertiesTest {

    @Test
    void defaultsMatchContract() {
        RagProperties props = new RagProperties();
        assertFalse(props.isEnabled(), "RAG 默认关闭（本机普通 Redis 无 RediSearch）");
        assertTrue(props.isIndexOnStartup());
        assertEquals(5, props.getTopK());
        assertEquals(0.4, props.getMinScore());
        assertEquals(256, props.getChunkSize());
        assertEquals(32, props.getChunkOverlap());
        assertEquals("hercules-course-syllabus", props.getIndexName());
        assertEquals("rag:course:", props.getPrefix());
        assertEquals(300, props.getIndexLockTtlSeconds());
        assertEquals("bge-small-zh-v1.5", props.getEmbedding().getModel());
        assertEquals(512, props.getEmbedding().getDimensions());
        assertEquals("hercules-rag/models", props.getEmbedding().getOnnxModelDir());
        assertFalse(props.getEmbedding().getQueryInstruction().isBlank(), "bge 查询指令默认非空");
    }

    @Test
    void invalidValuesAreRejected() {
        RagProperties props = new RagProperties();
        assertThrows(IllegalArgumentException.class, () -> props.setTopK(0));
        assertThrows(IllegalArgumentException.class, () -> props.setTopK(-1));
        assertThrows(IllegalArgumentException.class, () -> props.setMinScore(-0.1));
        assertThrows(IllegalArgumentException.class, () -> props.setMinScore(1.1));
        assertThrows(IllegalArgumentException.class, () -> props.setChunkSize(0));
        assertThrows(IllegalArgumentException.class, () -> props.setChunkOverlap(-1));
        assertThrows(IllegalArgumentException.class, () -> props.setIndexName(""));
        assertThrows(IllegalArgumentException.class, () -> props.setPrefix(null));
        assertThrows(IllegalArgumentException.class, () -> props.setIndexLockTtlSeconds(0));
        assertThrows(IllegalArgumentException.class, () -> props.getEmbedding().setModel(" "));
        assertThrows(IllegalArgumentException.class, () -> props.getEmbedding().setDimensions(0));
        assertThrows(IllegalArgumentException.class, () -> props.getEmbedding().setOnnxModelDir(""));
    }

    @Test
    void queryInstructionCanBeDisabledWithBlank() {
        RagProperties props = new RagProperties();
        props.getEmbedding().setQueryInstruction("");
        assertEquals("", props.getEmbedding().getQueryInstruction());
        props.getEmbedding().setQueryInstruction(null);
        assertEquals("", props.getEmbedding().getQueryInstruction());
    }
}
