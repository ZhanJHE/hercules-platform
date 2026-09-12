package com.zhanjh.hercules.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

/**
 * 教师实体（t_teacher）：测试库 100 人。
 *
 * <p>班次通过 teacher_id 引用本表；读路径展示教师姓名（CourseView.teacherName），
 * 详情组装经 teacher:{id} 短 TTL 缓存。
 *
 * <p>线程安全性：普通可变 POJO，仅在单请求作用域内使用。
 *
 * @author zhanjh
 * @since 0.1.0
 */
@TableName("t_teacher")
public class Teacher {

    /** 主键，数据库自增（t_teacher.id）。 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 工号（t_teacher.teacher_no，唯一）。 */
    private String teacherNo;

    /** 姓名（t_teacher.name）。 */
    private String name;

    /** 性别：1 男 2 女（t_teacher.gender）。 */
    private Integer gender;

    /** 职称：教授/副教授/讲师/助教（t_teacher.title）。 */
    private String title;

    /** 院系 id（t_department.id，t_teacher.department_id）。 */
    private Long departmentId;

    /** 电话（t_teacher.phone）。 */
    private String phone;

    /** 邮箱（t_teacher.email）。 */
    private String email;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getTeacherNo() {
        return teacherNo;
    }

    public void setTeacherNo(String teacherNo) {
        this.teacherNo = teacherNo;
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

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public Long getDepartmentId() {
        return departmentId;
    }

    public void setDepartmentId(Long departmentId) {
        this.departmentId = departmentId;
    }

    public String getPhone() {
        return phone;
    }

    public void setPhone(String phone) {
        this.phone = phone;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }
}
