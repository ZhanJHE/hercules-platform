package com.zhanjh.hercules.agent.core;

import com.zhanjh.hercules.model.CourseView;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SchedulingAgent 单元测试（阶段 D，纯规则，学期模型重构 2026-09 适配）：
 * 时间片重叠（同学期）、先修课（任意学期已修目录课）、学分合计与 25 学分上限、脏数据容忍。
 *
 * @author zhanjh
 * @since 0.1.0
 */
class SchedulingAgentTest {

    /** 被测对象。 */
    private final SchedulingAgent schedulingAgent = new SchedulingAgent();

    /**
     * 验证点：同学期同一天节次有交集 → 时间冲突；不同天 → 无冲突；
     * 不同学期的已选班次不参与时间判定（历史学期的排课不冲突）。
     */
    @Test
    void timeOverlapOnSameDayIsDetected() {
        CourseView candidate = course(10L, 4L, 1L, "CS101", "{\"day\":1,\"sections\":[5,6]}", "[]", "3.0");
        CourseView takenSameSlot = course(20L, 2L, 1L, "MA101", "{\"day\":1,\"sections\":[6,7]}", "[]", "4.0");
        CourseView takenOtherDay = course(30L, 3L, 1L, "GE201", "{\"day\":2,\"sections\":[5,6]}", "[]", "2.0");
        CourseView takenPastSemester = course(40L, 2L, 0L, "MA101(上)", "{\"day\":1,\"sections\":[5,6]}", "[]", "4.0");

        SchedulingAgent.ConflictCheck withSame = schedulingAgent.check(candidate, List.of(takenSameSlot));
        assertThat(withSame.passed()).isFalse();
        assertThat(withSame.conflicts()).anyMatch(c -> c.contains("时间冲突"));

        SchedulingAgent.ConflictCheck withOther = schedulingAgent.check(candidate, List.of(takenOtherDay));
        assertThat(withOther.passed()).isTrue();

        SchedulingAgent.ConflictCheck withPast = schedulingAgent.check(candidate, List.of(takenPastSemester));
        assertThat(withPast.passed()).isTrue();
    }

    /**
     * 验证点：先修课（prerequisites_json 存目录课程主键 ID 列表）未满足 → 冲突；
     * 任意学期已修该目录课 → 满足（历史学期修过的先修课计入）。
     */
    @Test
    void unmetPrerequisiteIsDetected() {
        CourseView candidate = course(10L, 4L, 1L, "CS301", "[]", "[\"1\"]", "3.0");

        SchedulingAgent.ConflictCheck without = schedulingAgent.check(candidate, List.of());
        assertThat(without.passed()).isFalse();
        assertThat(without.conflicts()).anyMatch(c -> c.contains("需先修课程编号：1"));

        // 上一学期（semester 0）修过目录课 1 → 先修满足（不同学期不判时间冲突）
        CourseView donePast = course(11L, 1L, 0L, "CS101", "[]", "[]", "3.0");
        SchedulingAgent.ConflictCheck with = schedulingAgent.check(candidate, List.of(donePast));
        assertThat(with.passed()).isTrue();
    }

    /**
     * 验证点：学分合计只统计候选学期的已选 + 候选本身（历史学期学分不计入本学期合计）。
     */
    @Test
    void totalCreditsSumIsReported() {
        CourseView candidate = course(10L, 5L, 1L, "CS201", "[]", "[]", "3.0");
        CourseView taken = course(20L, 2L, 1L, "MA101", "[]", "[]", "4.5");
        CourseView takenPast = course(21L, 2L, 0L, "MA101(上)", "[]", "[]", "4.5");

        SchedulingAgent.ConflictCheck check = schedulingAgent.check(candidate, List.of(taken, takenPast));

        assertThat(check.totalCreditsAfter()).isEqualTo(7); // 3.0 + 4.5（只计同学期）→ 整数合计 7
    }

    /**
     * 验证点：候选学期合计学分 > 25 → 冲突（每生每学期 25 学分上限）。
     */
    @Test
    void creditCapExceededIsConflict() {
        CourseView candidate = course(10L, 5L, 1L, "CS201", "[]", "[]", "3.0");
        CourseView heavy = course(20L, 6L, 1L, "PE301", "[]", "[]", "23.0");

        SchedulingAgent.ConflictCheck check = schedulingAgent.check(candidate, List.of(heavy));

        assertThat(check.passed()).isFalse();
        assertThat(check.conflicts()).anyMatch(c -> c.contains("学分上限"));
        assertThat(check.totalCreditsAfter()).isEqualTo(26);
    }

    /**
     * 验证点：脏数据容忍——schedule/prerequisites 非法 JSON 或空值不抛异常、不判冲突；
     * 与候选相同班次 id 的已选课程不计时间冲突。
     */
    @Test
    void malformedJsonAndSameCourseAreTolerated() {
        CourseView candidate = course(1L, 1L, 1L, "CS101", "{bad json", "[bad", "3.0");
        CourseView sameCourse = course(1L, 1L, 1L, "CS101", "{\"day\":1,\"sections\":[5,6]}", "[]", "3.0");

        SchedulingAgent.ConflictCheck check = schedulingAgent.check(candidate, List.of(sameCourse));

        assertThat(check.passed()).isTrue();
        assertThat(check.conflicts()).isEmpty();
    }

    /**
     * 构造课程视图（id=班次 id，courseId=目录 id，semesterId=学期 id；参数对齐 t_course_offering 语义）。
     */
    private CourseView course(Long offeringId, Long courseId, Long semesterId, String code,
                              String scheduleJson, String prerequisitesJson, String credit) {
        CourseView course = new CourseView();
        course.setId(offeringId);
        course.setCourseId(courseId);
        course.setSemesterId(semesterId);
        course.setCourseCode(code);
        course.setCourseName("课程" + code);
        course.setCredit(new BigDecimal(credit));
        course.setScheduleJson(scheduleJson);
        course.setPrerequisitesJson(prerequisitesJson);
        return course;
    }
}
