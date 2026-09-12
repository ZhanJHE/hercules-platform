package com.zhanjh.hercules.model;

import java.math.BigDecimal;

/**
 * 课程只读视图（CourseView）：对外「课程」的统一形态 = 开课班次 × 课程目录 × 教师 的 JOIN。
 *
 * <p>学期模型重构（2026-09）后的读路径契约：课程列表/详情/智能体候选返回的都是本视图。
 * 字段构成：
 * <ul>
 *   <li>id —— 班次 id（t_course_offering.id），选课请求体与详情缓存的键；</li>
 *   <li>courseId —— 目录课程 id（t_course.id），先修课判定按此字段；</li>
 *   <li>semesterId —— 学期 id，读路径按当前学期过滤、前端展示学期；</li>
 *   <li>courseCode/courseName/credit/prerequisitesJson/syllabusUrl —— 目录字段（t_course）；</li>
 *   <li>teacherName —— 教师姓名（t_teacher.name）；</li>
 *   <li>capacity/enrolled/scheduleJson —— 班次字段（t_course_offering）。</li>
 * </ul>
 *
 * <p>组装方式：列表走 JOIN SQL（CourseOfferingMapper.selectViewPage）；详情由 CourseService
 * 从两级缓存取班次（course:{id}，版本链）+ 目录（catalog:{courseId}，短 TTL）+ 教师
 * （teacher:{teacherId}，短 TTL）组装。本类不映射数据库表（无 @TableName），
 * MyBatis-Plus 仅作结果映射目标。
 *
 * <p>线程安全性：普通可变 POJO，仅在单请求作用域内使用。
 *
 * @author zhanjh
 * @since 0.1.0
 */
public class CourseView {

    /** 班次 id（t_course_offering.id）；选课请求与缓存键的 id。 */
    private Long id;

    /** 目录课程 id（t_course.id），先修课判定按此。 */
    private Long courseId;

    /** 学期 id（t_semester.id）。 */
    private Long semesterId;

    /** 课程编码（t_course.course_code），参与关键词匹配。 */
    private String courseCode;

    /** 课程名称（t_course.course_name），参与关键词匹配。 */
    private String courseName;

    /** 任课教师姓名（t_teacher.name），参与关键词匹配。 */
    private String teacherName;

    /** 学分（t_course.credit，1~4）。 */
    private BigDecimal credit;

    /** 班次容量（t_course_offering.capacity）。 */
    private Integer capacity;

    /** 已选人数（t_course_offering.enrolled）。 */
    private Integer enrolled;

    /** 上课时间 JSON（t_course_offering.schedule_json）。 */
    private String scheduleJson;

    /** 先修课程【目录】id 数组 JSON（t_course.prerequisites_json）。 */
    private String prerequisitesJson;

    /** 大纲文件 URL（t_course.syllabus_url，历史占位）。 */
    private String syllabusUrl;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getCourseId() {
        return courseId;
    }

    public void setCourseId(Long courseId) {
        this.courseId = courseId;
    }

    public Long getSemesterId() {
        return semesterId;
    }

    public void setSemesterId(Long semesterId) {
        this.semesterId = semesterId;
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

    public String getTeacherName() {
        return teacherName;
    }

    public void setTeacherName(String teacherName) {
        this.teacherName = teacherName;
    }

    public BigDecimal getCredit() {
        return credit;
    }

    public void setCredit(BigDecimal credit) {
        this.credit = credit;
    }

    public Integer getCapacity() {
        return capacity;
    }

    public void setCapacity(Integer capacity) {
        this.capacity = capacity;
    }

    public Integer getEnrolled() {
        return enrolled;
    }

    public void setEnrolled(Integer enrolled) {
        this.enrolled = enrolled;
    }

    public String getScheduleJson() {
        return scheduleJson;
    }

    public void setScheduleJson(String scheduleJson) {
        this.scheduleJson = scheduleJson;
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
}
