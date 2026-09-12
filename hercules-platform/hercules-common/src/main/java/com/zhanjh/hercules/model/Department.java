package com.zhanjh.hercules.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

/**
 * 院系实体（t_department）：教师与学生所属院系，测试库约 10 个。
 *
 * @author zhanjh
 * @since 0.1.0
 */
@TableName("t_department")
public class Department {

    /** 主键，数据库自增（t_department.id）。 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 院系编码（t_department.dept_code，唯一）。 */
    private String deptCode;

    /** 院系名称（t_department.dept_name）。 */
    private String deptName;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getDeptCode() {
        return deptCode;
    }

    public void setDeptCode(String deptCode) {
        this.deptCode = deptCode;
    }

    public String getDeptName() {
        return deptName;
    }

    public void setDeptName(String deptName) {
        this.deptName = deptName;
    }
}
