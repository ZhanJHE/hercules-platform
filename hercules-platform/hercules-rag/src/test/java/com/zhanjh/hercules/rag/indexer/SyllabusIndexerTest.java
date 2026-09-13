package com.zhanjh.hercules.rag.indexer;

import com.zhanjh.hercules.mapper.CourseMapper;
import com.zhanjh.hercules.model.Course;
import com.zhanjh.hercules.rag.RagKeys;
import com.zhanjh.hercules.rag.config.RagProperties;
import com.zhanjh.hercules.rag.support.RagTestFakes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.document.Document;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * SyllabusIndexer 单元测试（阶段 E）：Mockito 桩 StringRedisTemplate/CourseMapper +
 * RagRuntime 测试子类，覆盖不可用降级、标记命中跳过与全量/强制重建。
 *
 * @author zhanjh
 * @since 0.2.0
 */
@ExtendWith(MockitoExtension.class)
class SyllabusIndexerTest {

    @Mock
    private CourseMapper courseMapper;

    @Mock
    private StringRedisTemplate redis;

    @Mock
    private ValueOperations<String, String> valueOps;

    private RagProperties props;

    private TextChunker chunker;

    @BeforeEach
    void setUp() {
        props = new RagProperties();
        chunker = new TextChunker();
        // lenient：不可用降级用例不触碰 Redis，桩允许未使用
        lenient().when(redis.opsForValue()).thenReturn(valueOps);
        lenient().when(valueOps.setIfAbsent(eq(RagKeys.INDEX_LOCK_KEY), anyString(), any(Duration.class))).thenReturn(true);
    }

    private SyllabusIndexer indexer(RagTestFakes.FakeRuntime runtime) {
        return new SyllabusIndexer(runtime, props, redis, courseMapper, chunker);
    }

    private Course course(Long id, String code, String name, String syllabus) {
        Course c = new Course();
        c.setId(id);
        c.setCourseCode(code);
        c.setCourseName(name);
        c.setSyllabusText(syllabus);
        c.setStatus(1);
        return c;
    }

    private String syllabusText(int length) {
        StringBuilder sb = new StringBuilder("本课程。");
        while (sb.length() < length) {
            sb.append("字");
        }
        return sb.toString();
    }

    @Test
    void returnsFailureWhenRuntimeUnavailable() {
        RagTestFakes.FakeRuntime runtime = new RagTestFakes.FakeRuntime(new RagTestFakes.FakeVectorStore(null), false);
        SyllabusIndexer.IndexResult result = indexer(runtime).reindex(false);
        assertFalse(result.ok());
        assertTrue(result.message().contains("不可用"));
    }

    @Test
    void skipsWhenMarkerMatches() {
        RagTestFakes.FakeVectorStore store = new RagTestFakes.FakeVectorStore(null);
        when(valueOps.get(RagKeys.INDEX_STATUS_KEY)).thenReturn(
                "{\"count\":2,\"model\":\"bge-small-zh-v1.5\",\"at\":\"2026-09-13T00:00:00\"}");
        SyllabusIndexer.IndexResult result = indexer(new RagTestFakes.FakeRuntime(store, true)).reindex(false);
        assertTrue(result.ok());
        assertTrue(result.skipped());
        verify(courseMapper, never()).selectList(any());
        assertTrue(store.added().isEmpty());
        verify(redis).delete(RagKeys.INDEX_LOCK_KEY);
    }

    @Test
    void rebuildsAllSyllabusCoursesAndWritesMarker() {
        RagTestFakes.FakeVectorStore store = new RagTestFakes.FakeVectorStore(null);
        String text = syllabusText(300);
        when(valueOps.get(RagKeys.INDEX_STATUS_KEY)).thenReturn(null);
        when(courseMapper.selectList(any())).thenReturn(List.of(
                course(1001L, "CS1001", "操作系统", text),
                course(1002L, "CS1002", "数据结构", null), // 无大纲 → 跳过
                course(1003L, "CS1003", "计算机网络", text)));
        SyllabusIndexer.IndexResult result = indexer(new RagTestFakes.FakeRuntime(store, true)).reindex(false);
        assertTrue(result.ok(), result.message());
        assertEquals(4, result.docs(), "300 字大纲按块长 256 切 2 块 × 2 门课 = 4 篇文档");
        assertEquals(4, store.added().size());
        Document first = store.added().get(0);
        assertTrue(first.getId().startsWith(props.getPrefix()));
        assertEquals(String.valueOf(1001L), first.getMetadata().get(RagKeys.META_COURSE_ID));
        assertEquals("CS1001", first.getMetadata().get(RagKeys.META_COURSE_CODE));
        // 标记已写
        ArgumentCaptor<String> keyCaptor = ArgumentCaptor.forClass(String.class);
        verify(valueOps).set(eq(RagKeys.INDEX_STATUS_KEY), keyCaptor.capture());
        assertTrue(keyCaptor.getValue().contains("\"count\":4"));
        assertTrue(keyCaptor.getValue().contains("\"model\":\"bge-small-zh-v1.5\""));
    }

    @Test
    void forceIgnoresMarkerAndRebuilds() {
        RagTestFakes.FakeVectorStore store = new RagTestFakes.FakeVectorStore(null);
        // force 路径不读标记（无需 stub get），直接全量重建
        when(courseMapper.selectList(any())).thenReturn(List.of(
                course(2001L, "AI2001", "人工智能", syllabusText(120))));
        SyllabusIndexer.IndexResult result = indexer(new RagTestFakes.FakeRuntime(store, true)).reindex(true);
        assertTrue(result.ok(), result.message());
        assertEquals(1, result.docs());
        verify(courseMapper).selectList(any());
        assertFalse(result.skipped());
    }
}
