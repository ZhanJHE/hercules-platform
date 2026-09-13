package com.zhanjh.hercules.rag.indexer;

import java.util.ArrayList;
import java.util.List;

/**
 * 文本切块器（阶段 E）：把大纲正文切成向量化片段。
 *
 * <p>规则：文本 ≤ 块长时整体一块；超长时优先在块长前的句末标点
 * （。！？；!?;）处切分，无标点则硬切；相邻块按 overlap 字符重叠。
 * 当前语料大纲 300~500 字、块长默认 256，多数课程 1~2 块。
 *
 * <p>线程安全性：无实例可变状态，可并发调用。
 *
 * @author zhanjh
 * @since 0.2.0
 */
public class TextChunker {

    /** 句末标点（切块首选边界）。 */
    private static final String SENTENCE_ENDS = "。！？；!?;";

    /**
     * 切块。
     *
     * @param text      原文（null/空白 → 空列表）
     * @param chunkSize 块长（字符数，必须 >= 1）
     * @param overlap   重叠（字符数，>= 0 且 < chunkSize）
     * @return 非空块列表（不含空块）
     */
    public List<String> split(String text, int chunkSize, int overlap) {
        List<String> chunks = new ArrayList<>();
        if (text == null || text.isBlank() || chunkSize < 1) {
            return chunks;
        }
        if (text.length() <= chunkSize) {
            chunks.add(text);
            return chunks;
        }
        int overlapSafe = Math.min(Math.max(overlap, 0), chunkSize - 1);
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(start + chunkSize, text.length());
            if (end < text.length()) {
                int boundary = lastSentenceEnd(text, start, end);
                // 只接受越过重叠区的句号边界：否则窗口起点附近的句号会把块切成碎块
                // （如 [0..4) → [1..4) → [2..4) 级联），且切点必须保证下一窗口真实前进
                if (boundary >= start + overlapSafe) {
                    end = boundary + 1;
                }
            }
            String chunk = text.substring(start, end);
            if (!chunk.isBlank()) {
                chunks.add(chunk);
            }
            if (end >= text.length()) {
                break;
            }
            start = Math.max(end - overlapSafe, start + 1);
        }
        return chunks;
    }

    /**
     * 在 [from, to) 区间内找最后一个句末标点下标（不含则返回 -1）。
     *
     * @param text 原文
     * @param from 区间起点（含）
     * @param to   区间终点（不含）
     * @return 标点下标，无则 -1
     */
    private int lastSentenceEnd(String text, int from, int to) {
        int last = -1;
        for (int i = from; i < to; i++) {
            if (SENTENCE_ENDS.indexOf(text.charAt(i)) >= 0) {
                last = i;
            }
        }
        return last;
    }
}
