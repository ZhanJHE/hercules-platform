package com.zhanjh.hercules.sync.convert;

import com.zhanjh.hercules.model.CourseOffering;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * OfferingRowMapper 单元测试（学期模型重构 2026-09）：canal flatMessage 行数据
 * （列名 → 字符串）→ {@link CourseOffering} 的还原规则。
 *
 * <p>覆盖场景：
 * <ul>
 *   <li>全字段还原：数值列 parse 成对应类型、字符串列原样、DATETIME(3) 按格式解析；</li>
 *   <li>id 缺失/非法 → null（调用方跳过该行，无法定位缓存键）；</li>
 *   <li>数值列非法 → 字段置 null（NON_NULL 序列化下不进值 JSON，不参与合并）；</li>
 *   <li>时间列宽松解析：无毫秒格式与纯日期兜底。</li>
 * </ul>
 *
 * @author zhanjh
 * @since 0.1.0
 */
class OfferingRowMapperTest {

    /**
     * 验证点：完整行还原——数值列类型正确、字符串列原样、毫秒级时间解析。
     */
    @Test
    void mapsFullRow() {
        Map<String, String> row = new HashMap<>();
        row.put("id", "42");
        row.put("course_id", "7");
        row.put("semester_id", "1");
        row.put("teacher_id", "3");
        row.put("section_no", "2");
        row.put("capacity", "120");
        row.put("enrolled", "87");
        row.put("schedule_json", "{\"day\":1,\"sections\":[5,6]}");
        row.put("location", "教学楼A-101");
        row.put("status", "1");
        row.put("update_time", "2026-09-01 09:00:00.123");

        CourseOffering offering = OfferingRowMapper.map(row);

        assertThat(offering).isNotNull();
        assertThat(offering.getId()).isEqualTo(42L);
        assertThat(offering.getCourseId()).isEqualTo(7L);
        assertThat(offering.getSemesterId()).isEqualTo(1L);
        assertThat(offering.getTeacherId()).isEqualTo(3L);
        assertThat(offering.getSectionNo()).isEqualTo(2);
        assertThat(offering.getCapacity()).isEqualTo(120);
        assertThat(offering.getEnrolled()).isEqualTo(87);
        assertThat(offering.getScheduleJson()).isEqualTo("{\"day\":1,\"sections\":[5,6]}");
        assertThat(offering.getLocation()).isEqualTo("教学楼A-101");
        assertThat(offering.getStatus()).isEqualTo(1);
        assertThat(offering.getUpdateTime()).isEqualTo(LocalDateTime.parse("2026-09-01T09:00:00.123"));
    }

    /**
     * 验证点：id 缺失或非数字 → null（调用方跳过该行）。
     */
    @Test
    void missingOrInvalidIdYieldsNull() {
        Map<String, String> missing = Map.of("course_id", "7");
        Map<String, String> invalid = Map.of("id", "abc");

        assertThat(OfferingRowMapper.map(missing)).isNull();
        assertThat(OfferingRowMapper.map(invalid)).isNull();
    }

    /**
     * 验证点：数值列非法 → 该字段置 null（不阻断整行），空行仅剩 id。
     */
    @Test
    void invalidNumericFieldYieldsNullField() {
        Map<String, String> row = new HashMap<>();
        row.put("id", "1");
        row.put("enrolled", "not-a-number");
        row.put("capacity", "");

        CourseOffering offering = OfferingRowMapper.map(row);

        assertThat(offering).isNotNull();
        assertThat(offering.getEnrolled()).isNull();
        assertThat(offering.getCapacity()).isNull();
        assertThat(offering.getId()).isEqualTo(1L);
    }

    /**
     * 验证点：时间列宽松解析——无毫秒格式、ISO 格式、纯日期兜底，非法 → null。
     */
    @Test
    void parsesDatetimeLeniently() {
        CourseOffering noMillis = OfferingRowMapper.map(Map.of("id", "1", "update_time", "2026-09-01 09:00:00"));
        CourseOffering iso = OfferingRowMapper.map(Map.of("id", "1", "update_time", "2026-09-01T09:00:00"));
        CourseOffering dateOnly = OfferingRowMapper.map(Map.of("id", "1", "update_time", "2026-09-01"));
        CourseOffering garbage = OfferingRowMapper.map(Map.of("id", "1", "update_time", "昨日"));

        assertThat(noMillis.getUpdateTime()).isEqualTo(LocalDateTime.parse("2026-09-01T09:00:00"));
        assertThat(iso.getUpdateTime()).isEqualTo(LocalDateTime.parse("2026-09-01T09:00:00"));
        assertThat(dateOnly.getUpdateTime()).isEqualTo(LocalDateTime.parse("2026-09-01T00:00:00"));
        assertThat(garbage.getUpdateTime()).isNull();
    }
}
