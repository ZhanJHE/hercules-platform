package com.zhanjh.hercules.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

/**
 * 专业实体（t_major）：学生所属专业，测试库约 15 个，挂在院系下。
 *
 * @author zhanjh
 * @since 0.1.0
 */
@TableName("t_major")
public class Major {

    /** 主键，数据库自增（t_major.id）。 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 专业编码（t_major.major_code，唯一）。 */
    private String majorCode;

    /** 专业名称（t_major.major_name）。 */
    private String majorName;

    /** 所属院系 id（t_department.id，t_major.department_id）。 */
    private Long departmentId;

    /** 毕业学分要求（t_major.credit_requirement，信息性）。 */
    private Integer creditRequirement;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getMajorCode() {
        return majorCode;
    }

    public void setMajorCode(String majorCode) {
        this.majorCode = majorCode;
    }

    public String getMajorName() {
        return majorName;
    }

    public void setMajorName(String majorName) {
        this.majorName = majorName;
    }

    public Long getDepartmentId() {
        return departmentId;
    }

    public void setDepartmentId(Long departmentId) {
        this.departmentId = departmentId;
    }

    public Integer getCreditRequirement() {
        return creditRequirement;
    }

    public void setCreditRequirement(Integer creditRequirement) {
        this.creditRequirement = creditRequirement;
    }
}
