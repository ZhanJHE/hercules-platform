package com.zhanjh.hercules;

import com.zhanjh.hercules.auth.JwtUtil;
import com.zhanjh.hercules.common.BusinessException;
import com.zhanjh.hercules.mapper.CourseMapper;
import com.zhanjh.hercules.mapper.CourseOfferingMapper;
import com.zhanjh.hercules.mapper.EnrollmentMapper;
import com.zhanjh.hercules.mapper.StudentMapper;
import com.zhanjh.hercules.model.Course;
import com.zhanjh.hercules.model.CourseOffering;
import com.zhanjh.hercules.model.Enrollment;
import com.zhanjh.hercules.model.Student;
import com.zhanjh.hercules.model.User;
import com.zhanjh.hercules.service.EnrollmentService;
import com.zhanjh.hercules.testsupport.TestStubsConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 写路径并发正确性测试（审查 S1/S2 修复的回归护栏）：
 * <ul>
 *   <li>25 学分上限并发穿透（TOCTOU）：同一学生并发选 3 门各 9.9 学分的课（合计 29.7 &gt; 25），
 *       学生行 FOR UPDATE 锁（StudentMapper.lockByStudentNo）串行化后
 *       恰 2 门成功、1 门 409「学分上限」——修复前无锁会 3 门全部通过造成超限；</li>
 *   <li>退课并发双击多扣：两个并发退课同一班次，条件状态流转（withdrawRow）
 *       使恰一个成功、另一个 404，enrolled 只减一次——修复前会两次扣减造成
 *       enrolled 与真实记录永久不一致。</li>
 * </ul>
 *
 * <p>隔离性：自建独立学生（20240005）+ 独立课程/班次夹具，@AfterEach 清理，
 * 与 HerculesApplicationTests 的共享 H2 状态互不干扰；直接调用 EnrollmentService
 * （构造 JWT claims），不走 HTTP。
 *
 * @author zhanjh
 * @since 0.2.0
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestStubsConfig.class)
class EnrollmentServiceConcurrencyTest {

    /** 并发测试专用学生业务号（不在 AuthUserSeeder 的 st001~st004 之列，避免与冒烟测试纠缠）。 */
    private static final long TEST_STUDENT_NO = 20240005L;

    @Autowired
    private EnrollmentService enrollmentService;
    @Autowired
    private StudentMapper studentMapper;
    @Autowired
    private CourseMapper courseMapper;
    @Autowired
    private CourseOfferingMapper offeringMapper;
    @Autowired
    private EnrollmentMapper enrollmentMapper;

    /** t_student 自增主键（清理用）。 */
    private Long studentId;
    /** 本用例创建的课程/班次/选课记录主键（@AfterEach 清理）。 */
    private final List<Long> createdCourses = new ArrayList<>();
    private final List<Long> createdOfferings = new ArrayList<>();
    private final List<Long> createdEnrollments = new ArrayList<>();

    @BeforeEach
    void setUp() {
        Student s = new Student();
        s.setStudentNo(TEST_STUDENT_NO);
        s.setName("并发测试学生");
        s.setMajorId(1L);
        s.setGrade("2024");
        s.setStatus(1);
        studentMapper.insert(s);
        studentId = s.getId();
    }

    @AfterEach
    void tearDown() {
        createdEnrollments.forEach(enrollmentMapper::deleteById);
        createdOfferings.forEach(offeringMapper::deleteById);
        createdCourses.forEach(courseMapper::deleteById);
        studentMapper.deleteById(studentId);
    }

    /**
     * 审查 S1（25 学分上限 TOCTOU）回归护栏：同一学生并发选 3 门各 9.9 学分的课
     * （合计 29.7 &gt; 25，单门 9.9 &le; 25），学生行锁串行化后恰 2 成 1 败，
     * 最终已选学分 = 19.8（&le; 25）——修复前无锁会 3 门全部通过造成超限。
     */
    @Test
    void concurrentEnrollCannotExceedCreditCap() throws Exception {
        // t_course.credit 为 DECIMAL(2,1)：单门上限 9.9（生产 schema 同约束）
        Long offeringA = newOffering(newCourse("TST-HI-1", new BigDecimal("9.9")));
        Long offeringB = newOffering(newCourse("TST-HI-2", new BigDecimal("9.9")));
        Long offeringC = newOffering(newCourse("TST-HI-3", new BigDecimal("9.9")));

        List<Result> results = runConcurrently(
                () -> runEnroll(offeringA),
                () -> runEnroll(offeringB),
                () -> runEnroll(offeringC));

        long okCount = results.stream().filter(r -> r.ok).count();
        long capCount = results.stream().filter(r -> !r.ok && r.message.contains("学分上限")).count();
        assertThat(okCount).isEqualTo(2);
        assertThat(capCount).isEqualTo(1);
        assertThat(results.stream().filter(r -> !r.ok).map(r -> r.message).findFirst().orElse(""))
                .contains("学分上限");

        // 串行化后的已选学分恰好等于两门 9.9（不可能超过 25）
        BigDecimal used = enrollmentMapper.sumCreditsInSemester(TEST_STUDENT_NO, 1L);
        assertThat(used).isNotNull();
        assertThat(used).isEqualByComparingTo(new BigDecimal("19.8"));
        assertThat(used).isLessThanOrEqualTo(new BigDecimal("25"));
    }

    /**
     * 审查 S2（退课并发双击多扣）回归护栏：两个并发退课同一班次，
     * 条件状态流转使恰一个成功、另一个 404，enrolled 恰好减 1。
     */
    @Test
    void concurrentWithdrawDecrementsEnrolledExactlyOnce() throws Exception {
        Long offeringId = newOffering(newCourse("TST-LO", new BigDecimal("3.0")));
        Enrollment enrolled = enrollmentService.enroll(claims(), offeringId);
        synchronized (createdEnrollments) {
            createdEnrollments.add(enrolled.getId());
        }
        int before = offeringMapper.selectById(offeringId).getEnrolled(); // =1

        List<Result> results = runConcurrently(
                () -> runWithdraw(offeringId),
                () -> runWithdraw(offeringId));

        long okCount = results.stream().filter(r -> r.ok).count();
        long notFoundCount = results.stream().filter(r -> !r.ok && r.message.contains("未找到有效选课记录")).count();
        assertThat(okCount).isEqualTo(1);
        assertThat(notFoundCount).isEqualTo(1);

        int after = offeringMapper.selectById(offeringId).getEnrolled();
        assertThat(after).isEqualTo(before - 1); // 只减一次，而非两次
        assertThat(after).isZero();
    }

    /** 并发执行多个任务（屏障同发，10s 超时），返回各自结果。 */
    private List<Result> runConcurrently(ThrowingTask... tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.length);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Result>> futures = new ArrayList<>();
            for (ThrowingTask task : tasks) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return task.run();
                }));
            }
            start.countDown();
            List<Result> results = new ArrayList<>();
            for (Future<Result> f : futures) {
                results.add(f.get(10, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private Result runEnroll(Long offeringId) {
        try {
            Enrollment e = enrollmentService.enroll(claims(), offeringId);
            synchronized (createdEnrollments) {
                createdEnrollments.add(e.getId());
            }
            return new Result(true, "ok");
        } catch (BusinessException ex) {
            return new Result(false, ex.getMessage());
        }
    }

    private Result runWithdraw(Long offeringId) {
        try {
            enrollmentService.withdraw(claims(), offeringId);
            return new Result(true, "ok");
        } catch (BusinessException ex) {
            return new Result(false, ex.getMessage());
        }
    }

    private JwtUtil.AuthClaims claims() {
        return new JwtUtil.AuthClaims(1L, "concurrent-st", User.ROLE_STUDENT,
                TEST_STUDENT_NO, "jti-test", System.currentTimeMillis() + 60_000);
    }

    private Long newCourse(String code, BigDecimal credit) {
        Course c = new Course();
        c.setCourseCode(code);
        c.setCourseName(code);
        c.setCredit(credit);
        c.setCategory("专业核心");
        c.setDepartmentId(1L);
        c.setPrerequisitesJson("[]");
        c.setStatus(1);
        c.setUpdateTime(LocalDateTime.now()); // t_course.update_time NOT NULL
        courseMapper.insert(c);
        createdCourses.add(c.getId());
        return c.getId();
    }

    private Long newOffering(Long courseId) {
        CourseOffering o = new CourseOffering();
        o.setCourseId(courseId);
        o.setSemesterId(1L);
        o.setSectionNo(1);
        o.setCapacity(100);
        o.setEnrolled(0);
        o.setScheduleJson("{\"day\":1,\"sections\":[1,2]}");
        o.setLocation("教学楼X-101");
        o.setStatus(1);
        o.setUpdateTime(LocalDateTime.now()); // t_course_offering.update_time NOT NULL
        offeringMapper.insert(o);
        createdOfferings.add(o.getId());
        return o.getId();
    }

    /** 任务执行结果：ok-成功；message-BusinessException 消息（成功时 "ok"）。 */
    private record Result(boolean ok, String message) {
    }

    /** 可抛受检异常的任务函数式接口。 */
    @FunctionalInterface
    private interface ThrowingTask {
        Result run() throws Exception;
    }
}
