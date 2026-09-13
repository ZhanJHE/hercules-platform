package com.zhanjh.hercules.auth;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.zhanjh.hercules.mapper.StudentMapper;
import com.zhanjh.hercules.mapper.UserMapper;
import com.zhanjh.hercules.model.Student;
import com.zhanjh.hercules.model.User;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 演示账号播种器：应用启动时幂等写入种子账号（BCrypt 密文在启动时生成）。
 *
 * <p>为什么不写进 data.sql：BCrypt 密文含随机盐，静态写入要么硬编码「已泄露」的
 * 固定密文、要么无法保证正确性；由启动器调用 PasswordEncoder 现场编码最稳妥，
 * 且幂等（按 username 查重）。
 *
 * <p>学期模型重构（2026-09）后，学生账号的 student_id 不再写死 2024000N，而是从
 * t_student 取前 N 名学生的业务学号（student_no）——演示账号与测试库学生数据同源。
 * 全量 2000 学生账号由 TestDataSeeder（hercules.testdata.seed=true）创建，
 * 本类只负责 admin 与 st001~st{N} 演示账号。
 *
 * <p>种子账号（答辩演示用，生产环境必须删除）：
 * <ul>
 *   <li>admin / admin123 —— ADMIN（student_id = null）</li>
 *   <li>st001 / 123456 —— STUDENT（student_id = 首名学生学号）</li>
 *   <li>st002 / 123456 —— STUDENT（student_id = 次名学生学号）</li>
 *   <li>…</li>
 * </ul>
 *
 * <p>开关（审查修复 FR-AUTH-03）：hercules.auth.seed-demo-accounts=false 时整个播种器不装配
 * （生产环境必须关闭——内置固定口令的演示账号是现实风险；默认 true 保持开发/演示开箱即用）。
 *
 * <p>线程安全性：启动期单线程执行。
 *
 * @author zhanjh
 * @since 0.1.0
 */
@Component
@ConditionalOnProperty(name = "hercules.auth.seed-demo-accounts", havingValue = "true", matchIfMissing = true)
@Order(Ordered.HIGHEST_PRECEDENCE + 1) // 晚于 TestDataSeeder（+0）：学生数据先就位再挂演示账号
public class AuthUserSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AuthUserSeeder.class);

    private final UserMapper userMapper;
    private final StudentMapper studentMapper;
    private final PasswordEncoder passwordEncoder;
    /** 演示学生账号数量（hercules.auth.demo-student-count）：st001~st{N}，student_id 取前 N 名学生的学号；压测期 compose 调大为 60。 */
    private final int demoStudentCount;

    public AuthUserSeeder(UserMapper userMapper,
                          StudentMapper studentMapper,
                          PasswordEncoder passwordEncoder,
                          @org.springframework.beans.factory.annotation.Value("${hercules.auth.demo-student-count:3}")
                          int demoStudentCount) {
        this.userMapper = userMapper;
        this.studentMapper = studentMapper;
        this.passwordEncoder = passwordEncoder;
        this.demoStudentCount = demoStudentCount;
    }

    /**
     * 启动时幂等播种账号：管理员 1 个 + 学生账号 demoStudentCount 个
     * （st001~st{N}，student_id 取 t_student 按 id 升序的前 N 名学生的 student_no），
     * 按 username 查重，存在即跳过。
     *
     * @param args 启动参数（未使用）
     */
    @Override
    public void run(ApplicationArguments args) {
        seed("admin", "admin123", User.ROLE_ADMIN, null);
        List<Student> students = studentMapper.selectList(new QueryWrapper<Student>()
                .orderByAsc("id")
                .last("LIMIT " + Math.max(demoStudentCount, 0)));
        int i = 0;
        for (Student student : students) {
            i++;
            if (i > demoStudentCount) {
                break;
            }
            seed(String.format("st%03d", i), "123456", User.ROLE_STUDENT, student.getStudentNo());
        }
        if (i < demoStudentCount) {
            log.warn("[hercules-auth] t_student 只有 {} 名学生，仅播种 st001~st{}（配置要求 {} 个）",
                    students.size(), i, demoStudentCount);
        }
    }

    /**
     * 幂等播种单个账号：username 已存在则跳过。
     *
     * @param username    登录名
     * @param rawPassword 明文密码（仅启动期内存中存在，BCrypt 后入库）
     * @param role        角色
     * @param studentId   学生业务号（管理员为 null）
     */
    private void seed(String username, String rawPassword, String role, Long studentId) {
        Long exists = userMapper.selectCount(new QueryWrapper<User>().eq("username", username));
        if (exists != null && exists > 0) {
            return;
        }
        User user = new User();
        user.setUsername(username);
        user.setPassword(passwordEncoder.encode(rawPassword));
        user.setRole(role);
        user.setStudentId(studentId);
        user.setStatus(1);
        user.setCreateTime(LocalDateTime.now());
        userMapper.insert(user);
        log.info("[hercules-auth] seeded demo user '{}' ({})", username, role);
    }
}
