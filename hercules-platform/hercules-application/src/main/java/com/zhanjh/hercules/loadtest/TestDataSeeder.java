package com.zhanjh.hercules.loadtest;

import com.zhanjh.hercules.mapper.UserMapper;
import com.zhanjh.hercules.model.User;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * 测试库数据播种器（学期模型重构 2026-09，默认关闭）。
 *
 * <p>数据来源：《开发文档/测试数据生成.md》的 Python 生成器（tools/data-gen/generate.py）
 * 产出的 TSV 文件（2000 学生 / 100 教师 / 150 目录课 / 8 学期 / 1360 班次 / 约 11.7 万选课行）。
 * 加载路径：hercules.testdata.dir（本机默认 tools/data-gen/output；容器经 /app/data 挂载）。
 *
 * <p>机制：
 * <ul>
 *   <li>开关 hercules.testdata.seed=true 时启动导入；幂等：t_semester 行数 ≥ 8 视为已播种，跳过；
 *       （H2 测试夹具 data.sql 只含 1 个学期，不会误判）；</li>
 *   <li>全表 INSERT IGNORE：院系/专业/学期-1 与 data.sql 夹具是同一实体（夹具 id 1~4/1~9/1），
 *       夹具行已存在则跳过；教师/学生/目录课/班次/选课均为生成器专属 id 段，不会与夹具冲突；</li>
 *   <li>TSV 编码 UTF-8、首行表头、\t 分隔（生成器保证字段内无制表符）；列按表头名映射，按表批量插入；</li>
 *   <li>t_user 学生账号（2000 个）由本类创建：username=学号、密码统一 BCrypt(hercules.testdata.student-password)，
 *       强度 10 并行计算（一次性约 30~60 秒），幂等按 username 查重——BCrypt 无法在标准库 Python 生成，
 *       故账号统一由 Java 侧创建；</li>
 *   <li>演示账号 st001~st{N} 与 admin 由 AuthUserSeeder 负责（本类 @Order 更靠前，先导入学生再挂账号）。</li>
 * </ul>
 *
 * <p>线程安全性：启动期单线程执行（t_user BCrypt 内部并行）。
 *
 * @author zhanjh
 * @since 0.1.0
 */
@Component
@ConditionalOnProperty(name = "hercules.testdata.seed", havingValue = "true")
@Order(Ordered.HIGHEST_PRECEDENCE) // 先于 AuthUserSeeder：学生/学期数据先就位
public class TestDataSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(TestDataSeeder.class);

    /** 已播种判定阈值：完整测试库含 8 个学期，夹具仅 1 个。 */
    private static final int SEEDED_SEMESTER_COUNT = 8;

    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private final JdbcTemplate jdbcTemplate;
    private final UserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    /** 测试数据目录（hercules.testdata.dir；容器为 /app/data）。 */
    private final String dataDir;
    /** 学生账号统一密码（hercules.testdata.student-password，明文仅启动期存在）。 */
    private final String studentPassword;

    public TestDataSeeder(JdbcTemplate jdbcTemplate,
                          UserMapper userMapper,
                          PasswordEncoder passwordEncoder,
                          @org.springframework.beans.factory.annotation.Value("${hercules.testdata.dir:tools/data-gen/output}")
                          String dataDir,
                          @org.springframework.beans.factory.annotation.Value("${hercules.testdata.student-password:123456}")
                          String studentPassword) {
        this.jdbcTemplate = jdbcTemplate;
        this.userMapper = userMapper;
        this.passwordEncoder = passwordEncoder;
        this.dataDir = dataDir;
        this.studentPassword = studentPassword;
    }

    /**
     * 启动时导入测试数据（幂等：t_semester ≥ 8 即已播种，跳过）。
     *
     * @param args 启动参数（未使用）
     */
    @Override
    public void run(ApplicationArguments args) {
        Long semesters = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM t_semester", Long.class);
        if (semesters != null && semesters >= SEEDED_SEMESTER_COUNT) {
            log.info("[hercules-testdata] already seeded ({} semesters >= {}), skip import", semesters, SEEDED_SEMESTER_COUNT);
            return;
        }
        Path dir = Path.of(dataDir);
        if (!Files.isDirectory(dir)) {
            log.warn("[hercules-testdata] data dir not found: {} (seed disabled or TSVs not generated)", dir.toAbsolutePath());
            return;
        }
        log.info("[hercules-testdata] importing test data from {}", dir.toAbsolutePath());

        List<Map<String, String>> departments = readTsv(dir, "department.tsv");
        List<Map<String, String>> majors = readTsv(dir, "major.tsv");
        List<Map<String, String>> semestersData = readTsv(dir, "semester.tsv");
        List<Map<String, String>> teachers = readTsv(dir, "teacher.tsv");
        List<Map<String, String>> students = readTsv(dir, "student.tsv");
        List<Map<String, String>> courses = readTsv(dir, "course.tsv");
        List<Map<String, String>> offerings = readTsv(dir, "course_offering.tsv");
        List<Map<String, String>> enrollments = readTsv(dir, "enrollment.tsv");

        insertDepartments(departments);
        insertMajors(majors);
        insertSemesters(semestersData);
        insertTeachers(teachers);
        insertStudents(students);
        insertCourses(courses);
        insertOfferings(offerings);
        insertEnrollments(enrollments);
        createStudentUsers(students);

        log.info("[hercules-testdata] import done: departments={}, majors={}, semesters={}, teachers={}, "
                        + "students={}, courses={}, offerings={}, enrollments={}",
                departments.size(), majors.size(), semestersData.size(), teachers.size(),
                students.size(), courses.size(), offerings.size(), enrollments.size());
    }

    private void insertDepartments(List<Map<String, String>> rows) {
        String sql = "INSERT IGNORE INTO t_department (id, dept_code, dept_name) VALUES (?, ?, ?)";
        batch(sql, rows, (r, ps) -> {
            ps.setLong(1, id(r));
            ps.setString(2, r.get("dept_code"));
            ps.setString(3, r.get("dept_name"));
        });
    }

    private void insertMajors(List<Map<String, String>> rows) {
        String sql = "INSERT IGNORE INTO t_major (id, major_code, major_name, department_id, credit_requirement) "
                + "VALUES (?, ?, ?, ?, ?)";
        batch(sql, rows, (r, ps) -> {
            ps.setLong(1, id(r));
            ps.setString(2, r.get("major_code"));
            ps.setString(3, r.get("major_name"));
            ps.setLong(4, id(r.get("department_id")));
            ps.setInt(5, intOf(r.get("credit_requirement"), 160));
        });
    }

    private void insertSemesters(List<Map<String, String>> rows) {
        String sql = "INSERT IGNORE INTO t_semester (id, semester_code, semester_name, year_label, term_no, "
                + "start_date, end_date, enroll_start, enroll_end) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";
        batch(sql, rows, (r, ps) -> {
            ps.setLong(1, id(r));
            ps.setString(2, r.get("semester_code"));
            ps.setString(3, r.get("semester_name"));
            ps.setString(4, r.get("year_label"));
            ps.setInt(5, intOf(r.get("term_no"), 1));
            ps.setObject(6, LocalDateParse(r.get("start_date")));
            ps.setObject(7, LocalDateParse(r.get("end_date")));
            ps.setObject(8, LocalDateTimeParse(r.get("enroll_start")));
            ps.setObject(9, LocalDateTimeParse(r.get("enroll_end")));
        });
    }

    private void insertTeachers(List<Map<String, String>> rows) {
        String sql = "INSERT IGNORE INTO t_teacher (id, teacher_no, name, gender, title, department_id, phone, email) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)";
        batch(sql, rows, (r, ps) -> {
            ps.setLong(1, id(r));
            ps.setString(2, r.get("teacher_no"));
            ps.setString(3, r.get("name"));
            ps.setInt(4, intOf(r.get("gender"), 1));
            ps.setString(5, r.get("title"));
            ps.setLong(6, id(r.get("department_id")));
            ps.setString(7, r.get("phone"));
            ps.setString(8, r.get("email"));
        });
    }

    private void insertStudents(List<Map<String, String>> rows) {
        String sql = "INSERT IGNORE INTO t_student (id, student_no, name, gender, major_id, grade, class_name, "
                + "enroll_year, status) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 1)";
        batch(sql, rows, (r, ps) -> {
            ps.setLong(1, id(r));
            ps.setLong(2, Long.parseLong(r.get("student_no")));
            ps.setString(3, r.get("name"));
            ps.setInt(4, intOf(r.get("gender"), 1));
            ps.setLong(5, id(r.get("major_id")));
            ps.setString(6, r.get("grade"));
            ps.setString(7, r.get("class_name"));
            ps.setString(8, r.get("enroll_year"));
        });
    }

    private void insertCourses(List<Map<String, String>> rows) {
        String sql = "INSERT IGNORE INTO t_course (id, course_code, course_name, credit, category, department_id, "
                + "prerequisites_json, syllabus_url, syllabus_text, status, update_time) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?)";
        batch(sql, rows, (r, ps) -> {
            ps.setLong(1, id(r));
            ps.setString(2, r.get("course_code"));
            ps.setString(3, r.get("course_name"));
            ps.setBigDecimal(4, new java.math.BigDecimal(r.get("credit")));
            ps.setString(5, r.get("category"));
            ps.setLong(6, id(r.get("department_id")));
            ps.setString(7, r.get("prerequisites_json"));
            ps.setString(8, r.get("syllabus_url"));
            ps.setString(9, r.get("syllabus_text"));
            ps.setObject(10, LocalDateTimeParse(r.get("update_time")));
        });
    }

    private void insertOfferings(List<Map<String, String>> rows) {
        String sql = "INSERT IGNORE INTO t_course_offering (id, course_id, semester_id, teacher_id, section_no, "
                + "capacity, enrolled, schedule_json, location, status, update_time) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?)";
        batch(sql, rows, (r, ps) -> {
            ps.setLong(1, id(r));
            ps.setLong(2, id(r.get("course_id")));
            ps.setLong(3, id(r.get("semester_id")));
            ps.setLong(4, id(r.get("teacher_id")));
            ps.setInt(5, intOf(r.get("section_no"), 1));
            ps.setInt(6, intOf(r.get("capacity"), 120));
            ps.setInt(7, intOf(r.get("enrolled"), 0));
            ps.setString(8, r.get("schedule_json"));
            ps.setString(9, r.get("location"));
            ps.setObject(10, LocalDateTimeParse(r.get("update_time")));
        });
    }

    private void insertEnrollments(List<Map<String, String>> rows) {
        String sql = "INSERT IGNORE INTO t_enrollment (id, student_id, offering_id, status, create_time, update_time) "
                + "VALUES (?, ?, ?, ?, ?, ?)";
        batch(sql, rows, (r, ps) -> {
            ps.setLong(1, id(r));
            ps.setLong(2, Long.parseLong(r.get("student_id")));
            ps.setLong(3, id(r.get("offering_id")));
            ps.setInt(4, intOf(r.get("status"), 1));
            ps.setObject(5, LocalDateTimeParse(r.get("create_time")));
            ps.setObject(6, LocalDateTimeParse(r.get("update_time")));
        });
    }

    /**
     * 为学生账号创建 t_user（username=学号，密码统一 BCrypt，并行、按 username 幂等）。
     *
     * @param students 学生行数据（含 student_no）
     */
    private void createStudentUsers(List<Map<String, String>> students) {
        // 幂等：逐条按 username 查重（启动期一次性，2000 次查询可接受；保证重复启动安全）
        try (ExecutorService pool = Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors() / 2 + 1)) {
            List<Future<?>> futures = new ArrayList<>();
            for (Map<String, String> student : students) {
                long studentNo = Long.parseLong(student.get("student_no"));
                futures.add(pool.submit(() -> {
                    String username = String.valueOf(studentNo);
                    Long exists = userMapper.selectCount(
                            new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<User>()
                                    .eq("username", username));
                    if (exists != null && exists > 0) {
                        return;
                    }
                    User user = new User();
                    user.setUsername(username);
                    user.setPassword(passwordEncoder.encode(studentPassword));
                    user.setRole(User.ROLE_STUDENT);
                    user.setStudentId(studentNo);
                    user.setStatus(1);
                    user.setCreateTime(LocalDateTime.now());
                    userMapper.insert(user);
                }));
            }
            for (Future<?> f : futures) {
                try {
                    f.get();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("[hercules-testdata] 学生账号创建被中断", e);
                } catch (ExecutionException e) {
                    throw new IllegalStateException("[hercules-testdata] 学生账号创建失败", e.getCause());
                }
            }
        }
        log.info("[hercules-testdata] student accounts ensured for {} students (username=学号, BCrypt)", students.size());
    }

    // ===== TSV 解析与批量插入基础设施 =====

    /** 表头 → 行数据的 TSV 读取（UTF-8、首行表头、\t 分隔；字段内不允许制表符/换行）。 */
    private List<Map<String, String>> readTsv(Path dir, String file) {
        Path path = dir.resolve(file);
        if (!Files.exists(path)) {
            throw new IllegalStateException("[hercules-testdata] 缺少数据文件: " + path.toAbsolutePath());
        }
        try {
            List<String> lines = Files.readAllLines(path, StandardCharsets.UTF_8);
            List<Map<String, String>> rows = new ArrayList<>(lines.size());
            if (lines.isEmpty()) {
                return rows;
            }
            String[] header = lines.get(0).split("\t", -1);
            for (int i = 1; i < lines.size(); i++) {
                String line = lines.get(i);
                if (line.isBlank()) {
                    continue;
                }
                String[] cols = line.split("\t", -1);
                Map<String, String> row = new HashMap<>();
                for (int c = 0; c < header.length; c++) {
                    row.put(header[c], c < cols.length ? cols[c] : "");
                }
                rows.add(row);
            }
            return rows;
        } catch (IOException e) {
            throw new IllegalStateException("[hercules-testdata] 读取数据文件失败: " + path, e);
        }
    }

    /** 批量插入（逐行 PreparedStatementSetter 绑定版本，兼容 MySQL/H2）。 */
    private void batch(String sql, List<Map<String, String>> rows, RowBinder binder) {
        if (rows.isEmpty()) {
            return;
        }
        // 逐行执行（数据量为万级以内，保证插入顺序与显式 id 一致；无需 JDBC 批处理优化）
        for (Map<String, String> row : rows) {
            jdbcTemplate.update(sql, ps -> binder.bind(row, ps));
        }
    }

    private static long id(Map<String, String> row) {
        return Long.parseLong(row.get("id"));
    }

    private static long id(String v) {
        return Long.parseLong(v);
    }

    private static int intOf(String v, int def) {
        if (v == null || v.isBlank()) {
            return def;
        }
        return Integer.parseInt(v);
    }

    private static java.time.LocalDate LocalDateParse(String v) {
        return java.time.LocalDate.parse(v, DATE);
    }

    private static java.time.LocalDateTime LocalDateTimeParse(String v) {
        return java.time.LocalDateTime.parse(v, DATE_TIME);
    }

    /** 行绑定回调：把一行数据绑定到 PreparedStatement 的占位符（允许抛 SQLException）。 */
    @FunctionalInterface
    private interface RowBinder {
        void bind(Map<String, String> row, java.sql.PreparedStatement ps) throws java.sql.SQLException;
    }
}

