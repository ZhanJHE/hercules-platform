package com.zhanjh.hercules.common;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 缓存键约定单元测试（学期模型重构 2026-09 适配）：详情键、列表键的学期段、
 * 大小写归一、空白占位与键段转义。
 *
 * <p>覆盖场景：
 * <ul>
 *   <li>详情键 course:{offeringId} 与冷数据键 catalog:{courseId} / teacher:{teacherId}；</li>
 *   <li>无关键词（null/空白）→ "-" 占位；</li>
 *   <li>关键词 trim + 大小写归一（"Java"/"java" 命中同一键，MySQL 默认排序规则大小写不敏感，
 *       归一不改变语义、只消除键分裂）；</li>
 *   <li>列表键带学期段：同页同词不同学期不共享缓存条目；</li>
 *   <li>":" 与 "%" 转义回归（防止键段碰撞）。</li>
 * </ul>
 *
 * @author zhanjh
 * @since 0.1.0
 */
class CacheKeysTest {

    /**
     * 验证点：班次详情键为 course:{offeringId} 格式；目录/教师为短 TTL 冷数据键。
     */
    @Test
    void detailKeysFollowPrefixIdFormat() {
        assertThat(CacheKeys.course(1L)).isEqualTo("course:1");
        assertThat(CacheKeys.course(39L)).isEqualTo("course:39");
        assertThat(CacheKeys.catalog(1L)).isEqualTo("catalog:1");
        assertThat(CacheKeys.teacher(3L)).isEqualTo("teacher:3");
    }

    /**
     * 验证点：null 与空白关键词均以 "-" 占位，命中同一个"无关键词"列表键。
     */
    @Test
    void nullOrBlankKeywordUsesDashPlaceholder() {
        assertThat(CacheKeys.courseList(1, 10, null, 1L)).isEqualTo("course:list:1:10:-:1");
        assertThat(CacheKeys.courseList(1, 10, "   ", 1L)).isEqualTo("course:list:1:10:-:1");
    }

    /**
     * 验证点：关键词 trim 且大小写归一——同一词的不同写法共享同一缓存条目。
     */
    @Test
    void keywordIsTrimmedAndCaseNormalized() {
        assertThat(CacheKeys.courseList(1, 10, "  Java ", 1L)).isEqualTo("course:list:1:10:java:1");
        assertThat(CacheKeys.courseList(2, 10, "JAVA", 1L)).isEqualTo(CacheKeys.courseList(2, 10, "java", 1L));
        assertThat(CacheKeys.courseList(2, 10, "数据结构", 1L))
                .isEqualTo(CacheKeys.courseList(2, 10, "  数据结构  ", 1L));
    }

    /**
     * 验证点：列表键带学期段——同一页码/关键词在不同学期是不间缓存条目。
     */
    @Test
    void listKeyCarriesSemesterSegment() {
        assertThat(CacheKeys.courseList(1, 10, "java", 1L)).isNotEqualTo(CacheKeys.courseList(1, 10, "java", 2L));
        assertThat(CacheKeys.courseList(1, 10, null, 3L)).isEqualTo("course:list:1:10:-:3");
    }

    /**
     * 验证点：":" 与 "%" 仍按既有规则转义，键段结构无歧义（先小写归一再转义，故 "%3A" → "%253a"）。
     */
    @Test
    void colonAndPercentAreEscaped() {
        assertThat(CacheKeys.courseList(1, 10, "a:1", 1L)).isEqualTo("course:list:1:10:a%3A1:1");
        assertThat(CacheKeys.courseList(1, 10, "100%", 1L)).isEqualTo("course:list:1:10:100%25:1");
        assertThat(CacheKeys.courseList(1, 10, "%3A", 1L)).isEqualTo("course:list:1:10:%253a:1");
    }
}
