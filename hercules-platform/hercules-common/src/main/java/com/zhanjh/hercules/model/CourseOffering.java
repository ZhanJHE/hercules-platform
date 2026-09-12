package com.zhanjh.hercules.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 开课班次实体（t_course_offering）：某学期某门课程的一个可选项。
 *
 * <p>学期模型重构（2026-09）后，选课的可选单元从「课程」变为「班次」：一门目录课程
 * （{@link Course}，t_course）在某个学期（t_semester）由某位教师（t_teacher）开一个或多个班次
 * （section_no ≥ 1）。容量/已选人数/上课时间/地点挂在班次上，每学期可不同。
 *
 * <p>enrolled 仅经 CourseOfferingMapper 的原子条件更新增减（防超选/防负数，数据库行锁兜底），
 * 取值范围 [0, capacity]；选课记录表 t_enrollment 以 offering_id 引用本表。
 *
 * <p>本实体是缓存版本链（course:{id}，id=班次 id）的缓存值：写路径（选课/退课）与
 * Binlog 同步链（t_course_offering 行）都产出本实体的 JSON，字段级 LWW 合并语义一致。
 * 目录字段（课程名/学分/先修/大纲）不在本实体上——读路径经 CourseService 组装
 * {@link CourseView}（班次 × 目录 × 教师）。
 *
 * <p>线程安全性：普通可变 POJO，仅在单请求作用域内使用，不做并发共享。
 *
 * @author zhanjh
 * @since 0.1.0
 */
@TableName("t_course_offering")
public class CourseOffering {

    /** 主键，数据库自增（t_course_offering.id）；对外即「课程 id」（列表/详情的 id）。 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 目录课程 id（t_course.id，t_course_offering.course_id）。 */
    private Long courseId;

    /** 学期 id（t_semester.id，t_course_offering.semester_id）。 */
    private Long semesterId;

    /** 任课教师 id（t_teacher.id，t_course_offering.teacher_id）。 */
    private Long teacherId;

    /** 班次序号：1 为主班次，热门课第 2 班次为 2（t_course_offering.section_no）。 */
    private Integer sectionNo;

    /** 容量上限，正整数；enrolled 达到该值时 increaseEnrolled 的条件更新不再生效（t_course_offering.capacity）。 */
    private Integer capacity;

    /** 已选人数，取值范围 [0, capacity]，仅经原子条件更新 +1/-1（t_course_offering.enrolled）。 */
    private Integer enrolled;

    /**
     * 上课时间 JSON（t_course_offering.schedule_json，TEXT）：如 {"day":1,"sections":[1,2]}，
     * day 取 1-7 对应周一至周日，sections 为节次编号列表；应用层经 Jackson 校验。
     */
    private String scheduleJson;

    /** 上课地点（t_course_offering.location），如 教学楼A-101。 */
    private String location;

    /** 开放状态：1 开放 0 关闭（t_course_offering.status）；关闭班次不可选。 */
    private Integer status;

    /** 最后更新时间（t_course_offering.update_time）；原子增减会刷新为 CURRENT_TIMESTAMP(3)。 */
    private LocalDateTime updateTime;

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

    public Long getTeacherId() {
        return teacherId;
    }

    public void setTeacherId(Long teacherId) {
        this.teacherId = teacherId;
    }

    public Integer getSectionNo() {
        return sectionNo;
    }

    public void setSectionNo(Integer sectionNo) {
        this.sectionNo = sectionNo;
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

    public String getLocation() {
        return location;
    }

    public void setLocation(String location) {
        this.location = location;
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
