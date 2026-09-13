package com.zhanjh.hercules.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhanjh.hercules.model.Student;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 学生表 Mapper（t_student）：BaseMapper 通用 CRUD；账号播种（AuthUserSeeder/TestDataSeeder）经本接口读取。
 *
 * <p>并发语义：{@link #lockByStudentNo} 以 SELECT ... FOR UPDATE 锁住学生行，
 * 用于 EnrollmentService 事务首行——同一学生的选课/退课被行锁串行化，
 * 「25 学分上限」这类先读后判的约束不再有并发穿透窗口（TOCTOU 修复）。
 *
 * @author zhanjh
 * @since 0.1.0
 */
public interface StudentMapper extends BaseMapper<Student> {

    /**
     * 以业务学号锁学生行（写路径事务首行调用）：行锁持有至事务结束，
     * 使同一学生的并发写操作串行执行；不存在该学号时返回 null。
     *
     * <p>选择行锁而非 GET_LOCK 的原因：H2（MySQL 兼容模式）支持 FOR UPDATE 但不支持
     * GET_LOCK，测试环境（H2 冒烟）与生产（MySQL）行为一致。
     *
     * @param studentNo 学生业务号（t_student.student_no，非 null）
     * @return 学生主键 id；学号不存在时返回 null
     */
    @Select("SELECT id FROM t_student WHERE student_no = #{studentNo} FOR UPDATE")
    Long lockByStudentNo(@Param("studentNo") Long studentNo);
}
