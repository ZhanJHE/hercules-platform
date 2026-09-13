package com.zhanjh.hercules.rag.indexer;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TextChunker 单元测试（阶段 E）：切块边界、句子优先、重叠与空输入。
 *
 * @author zhanjh
 * @since 0.2.0
 */
class TextChunkerTest {

    private final TextChunker chunker = new TextChunker();

    @Test
    void nullOrBlankTextYieldsEmpty() {
        assertTrue(chunker.split(null, 256, 32).isEmpty());
        assertTrue(chunker.split("", 256, 32).isEmpty());
        assertTrue(chunker.split("   ", 256, 32).isEmpty());
    }

    @Test
    void shortTextStaysSingleChunk() {
        String text = "本课程介绍操作系统的基本概念与设计原理。";
        List<String> chunks = chunker.split(text, 256, 32);
        assertEquals(List.of(text), chunks);
    }

    @Test
    void longTextSplitsAtSentenceBoundary() {
        // 每句 40 字（含句号），块长 100 → 首块在 100 前的最后一个句号（80 处）收尾
        String s1 = "第一句" + "字".repeat(37) + "。";
        String s2 = "第二句" + "字".repeat(37) + "。";
        String s3 = "第三句" + "字".repeat(37) + "。";
        String text = s1 + s2 + s3;
        List<String> chunks = chunker.split(text, 100, 10);
        assertEquals(2, chunks.size(), "80 处收尾 + 重叠续切 = 2 块");
        assertEquals(s1 + s2, chunks.get(0), "首块在句号边界收尾（不硬切在 100）");
        assertTrue(chunks.get(0).endsWith("。"));
        assertTrue(chunks.get(1).contains(s3), "次块含剩余内容（带重叠）");
    }

    @Test
    void hardCutWhenNoSentenceBoundary() {
        String text = "字".repeat(250);
        List<String> chunks = chunker.split(text, 100, 20);
        assertEquals(3, chunks.size(), "无标点 250 字按块长 100 切 3 块");
        assertEquals(100, chunks.get(0).length(), "首块 [0..100)");
        assertEquals(100, chunks.get(1).length(), "次块 [80..180)，重叠 20 字");
        assertEquals(90, chunks.get(2).length(), "末块 [160..250)");
    }

    @Test
    void overlapLargerThanChunkSizeIsClamped() {
        String text = "字".repeat(150);
        List<String> chunks = chunker.split(text, 100, 500);
        // overlap 钳制到 chunkSize-1=99：每块前进 1 字符，覆盖完整但块数多
        assertTrue(chunks.size() > 2, "钳制后不抛异常且能切出多块");
        assertTrue(chunks.stream().allMatch(c -> c.length() <= 100), "块长不超过 chunkSize");
        assertTrue(chunks.stream().mapToInt(String::length).sum() >= 150, "不丢内容");
        assertEquals(100, chunks.get(0).length());
    }
}
