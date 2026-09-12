package com.zhanjh.hercules.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

/**
 * 学生实体（t_student）：测试库 2000 人（4 个年级 × 500）。
 *
 * <p>与认证的关系：t_user.student_id 存<b>业务学号</b>（= 本表 student_no，唯一），
 * JWT 令牌里的 studentId 即学号；选课记录 t_enrollment.student_id 也是学号。
 * 演示账号（AuthUserSeeder）与测试库账号（TestDataSeeder）都从本表取学号。
 *
 * <p>线程安全性：普通可变 POJO，仅在单请求作用域内使用。
 *
 * @author zhanjh
 * @since 0.1.0
 */
@TableName("t_student")
public class Student {

    /** 主键，数据库自增（t_student.id）。 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 学号：入学年 + 4 位序号，如 20260001（t_student.student_no，唯一）。 */
    private Long studentNo;

    /** 姓名（t_student.name）。 */
    private String name;

    /** 性别：1 男 2 女（t_student.gender）。 */
    private Integer gender;

    /** 专业 id（t_major.id，t_student.major_id）。 */
    private Long majorId;

    /** 入学学年，如 2026（t_student.grade）。 */
    private String grade;

    /** 行政班，如 计科2601（t_student.class_name）。 */
    private String className;

    /** 入学年份（t_student.enroll_year，信息性）。 */
    private String enrollYear;

    /** 状态：1 在读 0 离校（t_student.status）。 */
    private Integer status;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getStudentNo() {
        return studentNo;
    }

    public void setStudentNo(Long studentNo) {
        this.studentNo = studentNo;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public Integer getGender() {
        return gender;
    }

    public void setGender(Integer gender) {
        this.gender = gender;
    }

    public Long getMajorId() {
        return majorId;
    }

    public void setMajorId(Long majorId) {
        this.majorId = majorId;
    }

    public String getGrade() {
        return grade;
    }

    public void setGrade(String grade) {
        this.grade = grade;
    }

    public String getClassName() {
        return className;
    }

    public void setClassName(String className) {
        this.className = className;
    }

    public String getEnrollYear() {
        return enrollYear;
    }

    public void setEnrollYear(String enrollYear) {
        this.enrollYear = enrollYear;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }
}
