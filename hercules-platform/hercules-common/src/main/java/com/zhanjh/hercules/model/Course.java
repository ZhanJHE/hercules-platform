package com.zhanjh.hercules.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 课程目录实体（t_course，主档）：一门课的稳定描述，跨学期不变。
 *
 * <p>学期模型重构（2026-09）后的职责边界：本实体只承载课程目录属性（编码/名称/学分/类别/
 * 开课院系/先修课/大纲），不再含教师、容量、已选人数、上课时间——这些是可变的<b>开课班次</b>
 * 属性，见 {@link CourseOffering}（t_course_offering）。可选的单元是班次，读路径对外统一返回
 * {@link CourseView}（班次 × 目录 × 教师 的 JOIN 只读视图）。
 *
 * <p>先修课：prerequisites_json 存<b>目录课程 id 数组</b>（本表 id 跨学期稳定），
 * 应用层经 Jackson 校验，格式如 [1,2]。
 *
 * <p>syllabus_text：教学大纲正文（300~500 字级），是 RAG 向量检索的数据源（hercules-rag 索引
 * 任务读取本列切块向量化，写入 Redis Stack）。syllabus_url 为历史占位（/syllabus/*.pdf）。
 *
 * <p>线程安全性：普通可变 POJO，仅在单请求作用域内使用，不做并发共享。
 *
 * @author zhanjh
 * @since 0.1.0
 */
@TableName("t_course")
public class Course {

    /** 主键，数据库自增（t_course.id，IdType.AUTO）；跨学期稳定，先修课引用本 id。 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 课程编码，业务上的课程唯一标识，参与列表关键词模糊匹配（t_course.course_code）。 */
    private String courseCode;

    /** 课程名称，参与列表关键词模糊匹配（t_course.course_name）。 */
    private String courseName;

    /** 学分，用 BigDecimal 承载小数学分（如 2.5），取值 1~4（t_course.credit）。 */
    private BigDecimal credit;

    /** 课程类别：公共基础/专业基础/专业核心/通识选修/实践（t_course.category）。 */
    private String category;

    /** 开课院系 id（t_department.id，t_course.department_id）。 */
    private Long departmentId;

    /**
     * 先修课程【目录】id 数组 JSON（t_course.prerequisites_json，TEXT）：如 [1,2]；
     * 应用层经 Jackson 校验；SchedulingAgent 以「学生已选班次的目录 courseId 集合」判定是否满足。
     */
    private String prerequisitesJson;

    /** 教学大纲文件 URL，可为 null（t_course.syllabus_url，历史占位）。 */
    private String syllabusUrl;

    /** 教学大纲正文，RAG 向量化的源文本（t_course.syllabus_text），可为 null。 */
    private String syllabusText;

    /** 启用状态：1 启用 0 停用（t_course.status）。 */
    private Integer status;

    /** 最后更新时间（t_course.update_time）。目录为冷数据，不纳入版本链，读路径走短 TTL 缓存。 */
    private LocalDateTime updateTime;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getCourseCode() {
        return courseCode;
    }

    public void setCourseCode(String courseCode) {
        this.courseCode = courseCode;
    }

    public String getCourseName() {
        return courseName;
    }

    public void setCourseName(String courseName) {
        this.courseName = courseName;
    }

    public BigDecimal getCredit() {
        return credit;
    }

    public void setCredit(BigDecimal credit) {
        this.credit = credit;
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = category;
    }

    public Long getDepartmentId() {
        return departmentId;
    }

    public void setDepartmentId(Long departmentId) {
        this.departmentId = departmentId;
    }

    public String getPrerequisitesJson() {
        return prerequisitesJson;
    }

    public void setPrerequisitesJson(String prerequisitesJson) {
        this.prerequisitesJson = prerequisitesJson;
    }

    public String getSyllabusUrl() {
        return syllabusUrl;
    }

    public void setSyllabusUrl(String syllabusUrl) {
        this.syllabusUrl = syllabusUrl;
    }

    public String getSyllabusText() {
        return syllabusText;
    }

    public void setSyllabusText(String syllabusText) {
        this.syllabusText = syllabusText;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public LocalDateTime getUpdateTime() {
        return updateTime;
    }

    public void setUpdateTime(LocalDateTime updateTime) {
        this.updateTime = updateTime;
    }
}
