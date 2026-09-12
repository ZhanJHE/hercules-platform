package com.zhanjh.hercules.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 学期实体（t_semester）：大学四年共 8 个学期（每学年两学期）。
 *
 * <p>「根据系统时间每次只能选一个学期的课程」的判定依据：系统时间落在某个学期的
 * [enroll_start, enroll_end] 选课窗口内 → 该学期为当前学期（SemesterService 解析，
 * 窗口外回退到最近未来学期）。教学周为 [start_date, end_date]，与选课窗口分离。
 *
 * <p>线程安全性：普通可变 POJO，仅在单请求作用域内使用。
 *
 * @author zhanjh
 * @since 0.1.0
 */
@TableName("t_semester")
public class Semester {

    /** 主键，数据库自增（t_semester.id）。 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 学期编码，如 2026-2027-1（t_semester.semester_code，唯一）。 */
    private String semesterCode;

    /** 学期名称，如 2026-2027学年第一学期（t_semester.semester_name）。 */
    private String semesterName;

    /** 学年标签，如 2026-2027（t_semester.year_label）。 */
    private String yearLabel;

    /** 学期序号：1 秋季 2 春季（t_semester.term_no）。 */
    private Integer termNo;

    /** 教学周开始（t_semester.start_date）。 */
    private LocalDate startDate;

    /** 教学周结束（t_semester.end_date）。 */
    private LocalDate endDate;

    /** 选课窗口开始（t_semester.enroll_start）。 */
    private LocalDateTime enrollStart;

    /** 选课窗口结束（t_semester.enroll_end）。 */
    private LocalDateTime enrollEnd;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getSemesterCode() {
        return semesterCode;
    }

    public void setSemesterCode(String semesterCode) {
        this.semesterCode = semesterCode;
    }

    public String getSemesterName() {
        return semesterName;
    }

    public void setSemesterName(String semesterName) {
        this.semesterName = semesterName;
    }

    public String getYearLabel() {
        return yearLabel;
    }

    public void setYearLabel(String yearLabel) {
        this.yearLabel = yearLabel;
    }

    public Integer getTermNo() {
        return termNo;
    }

    public void setTermNo(Integer termNo) {
        this.termNo = termNo;
    }

    public LocalDate getStartDate() {
        return startDate;
    }

    public void setStartDate(LocalDate startDate) {
        this.startDate = startDate;
    }

    public LocalDate getEndDate() {
        return endDate;
    }

    public void setEndDate(LocalDate endDate) {
        this.endDate = endDate;
    }

    public LocalDateTime getEnrollStart() {
        return enrollStart;
    }

    public void setEnrollStart(LocalDateTime enrollStart) {
        this.enrollStart = enrollStart;
    }

    public LocalDateTime getEnrollEnd() {
        return enrollEnd;
    }

    public void setEnrollEnd(LocalDateTime enrollEnd) {
        this.enrollEnd = enrollEnd;
    }
}
