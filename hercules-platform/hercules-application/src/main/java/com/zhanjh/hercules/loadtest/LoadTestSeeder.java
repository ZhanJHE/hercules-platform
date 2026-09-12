package com.zhanjh.hercules.loadtest;

import com.zhanjh.hercules.service.SemesterService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Component;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 压测数据播种器（阶段 H-4 前置，学期模型重构 2026-09 适配，默认关闭）。
 *
 * <p>解决的问题：演示种子仅 50 门课，全量可被 L1 容量装下——压测会退化为
 * 「纯缓存测试」，DB 回源/单飞/列表分页深度/写并发行锁分布均无法真实观测。
 *
 * <p>学期模型适配：目录课（t_course，LOADTEST-* 前缀）与当前学期开课班次
 * （t_course_offering）一一对应——选课写路径针对班次，容量挂在班次上。
 *
 * <p>机制：开关开启（hercules.loadtest.seed=true，压测部署的 compose 环境注入）时，
 * 启动期用 JdbcTemplate 批量插入压测课程（默认补至 5000 门，幂等：按已有 LOADTEST-*
 * 目录课计数续播）；课程行分散使 500 写并发的行锁竞争均匀分布。
 * 演示种子与压测数据（LOADTEST-* 前缀）互不干扰。
 *
 * <p>容量评估：5000 行批量插入约为秒级启动开销；不上压测环境时开关关闭，零成本。
 *
 * <p>线程安全性：启动期单线程执行。
 *
 * @author zhanjh
 * @since 0.1.0
 */
@Component
@ConditionalOnProperty(name = "hercules.loadtest.seed", havingValue = "true")
public class LoadTestSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(LoadTestSeeder.class);

    private static final String COURSE_CODE_PREFIX = "LOADTEST-";
    /** 批量插入的批次大小。 */
    private static final int BATCH_SIZE = 500;

    private final JdbcTemplate jdbcTemplate;
    private final SemesterService semesterService;
    private final int courseCount;

    public LoadTestSeeder(JdbcTemplate jdbcTemplate,
                          SemesterService semesterService,
                          @org.springframework.beans.factory.annotation.Value("${hercules.loadtest.course-count:5000}")
                          int courseCount) {
        this.jdbcTemplate = jdbcTemplate;
        this.semesterService = semesterService;
        this.courseCount = courseCount;
    }

    /**
     * 启动时补齐压测课程至目标数量（幂等：已有 LOADTEST-% 行计入，重复执行续播）。
     *
     * @param args 启动参数（未使用）
     */
    @Override
    public void run(ApplicationArguments args) {
        Long existing = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM t_course WHERE course_code LIKE ?",
                Long.class, COURSE_CODE_PREFIX + "%");
        int remaining = courseCount - (existing == null ? 0 : existing.intValue());
        if (remaining <= 0) {
            log.info("[hercules-loadtest] load-test courses already sufficient ({} >= {}), skip",
                    existing, courseCount);
            return;
        }
        Long semesterId = semesterService.currentSemester().getId();
        log.info("[hercules-loadtest] seeding {} load-test courses (semester {})...", remaining, semesterId);

        Random random = new Random(42L); // 固定种子：容量/学分分布可复现
        long baseId = existing; // course_code 编号从已有数量续起，保证幂等
        for (int i = 1; i <= remaining; i++) {
            long n = baseId + i;
            String code = COURSE_CODE_PREFIX + n;
            long courseId = insertCatalog(code, "压测课程-" + n, 1.0 + (n % 8) * 0.5, "/loadtest/" + n + ".pdf");
            insertOffering(courseId, semesterId, 100000, random.nextInt(2000),
                    "{\"day\":" + (n % 5 + 1) + ",\"sections\":[" + (n % 4 + 1) + "," + (n % 4 + 2) + "]}",
                    "压测楼-" + (n % 10 + 1) + "01");
        }
        log.info("[hercules-loadtest] seeded {} load-test courses (total LOADTEST rows now ~{})",
                remaining, courseCount);
    }

    /**
     * 插入目录课程并返回生成的主键。
     *
     * @param courseCode 课程编码（LOADTEST-* 前缀）
     * @param courseName 课程名称
     * @param credit     学分
     * @param syllabusUrl 大纲占位 URL
     * @return 目录课程主键
     */
    private long insertCatalog(String courseCode, String courseName, double credit, String syllabusUrl) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO t_course (course_code, course_name, credit, category, department_id, "
                            + "prerequisites_json, syllabus_url, syllabus_text, status, update_time) "
                            + "VALUES (?, ?, ?, '实践', NULL, '[]', ?, NULL, 1, CURRENT_TIMESTAMP(3))",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, courseCode);
            ps.setString(2, courseName);
            ps.setDouble(3, credit);
            ps.setString(4, syllabusUrl);
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        if (key == null) {
            throw new IllegalStateException("[hercules-loadtest] 目录课插入未返回主键: " + courseCode);
        }
        return key.longValue();
    }

    /**
     * 插入当前学期开课班次。
     *
     * @param courseId   目录课程主键
     * @param semesterId 当前学期 id
     * @param capacity   容量（压测课 100000，永不打满，409 不污染错误率统计）
     * @param enrolled   初始已选人数（随机 0~2000，压测启动时已有人数，观察行锁竞争）
     * @param scheduleJson 上课时间 JSON
     * @param location   上课地点
     */
    private void insertOffering(long courseId, long semesterId, int capacity, int enrolled,
                                String scheduleJson, String location) {
        jdbcTemplate.update(
                "INSERT INTO t_course_offering (course_id, semester_id, teacher_id, section_no, capacity, "
                        + "enrolled, schedule_json, location, status, update_time) "
                        + "VALUES (?, ?, 1, 1, ?, ?, ?, ?, 1, CURRENT_TIMESTAMP(3))",
                courseId, semesterId, capacity, enrolled, scheduleJson, location);
    }
}
