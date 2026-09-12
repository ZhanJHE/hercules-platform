package com.zhanjh.hercules.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 学期解析配置项（前缀 hercules.semester，学期模型重构 2026-09）。
 *
 * <p>「根据系统时间每次只能选一个学期的课程」的解析模式：
 * <ul>
 *   <li>auto（默认）：按系统时间落在哪个学期的选课窗口 [enroll_start, enroll_end] 判定当前学期，
 *       窗口外回退最近未来学期——随日期推进自动轮到下一学期；</li>
 *   <li>fixed：固定返回指定学期（hercules.semester.fixed-id），测试环境用，
 *       避免 H2 夹具的静态日期与运行日期漂移。</li>
 * </ul>
 *
 * <p>setter 即校验，配置错误拒绝启动。
 *
 * @author zhanjh
 * @since 0.1.0
 */
@ConfigurationProperties(prefix = "hercules.semester")
public class SemesterProperties {

    /** 解析模式：auto（按时间窗口）/ fixed（固定学期）。 */
    private String mode = "auto";

    /** fixed 模式下的固定学期 id。 */
    private Long fixedId;

    /**
     * 是否 fixed 模式。
     *
     * @return true-fixed；false-auto
     */
    public boolean isFixed() {
        return "fixed".equalsIgnoreCase(mode);
    }

    /**
     * 读取解析模式。
     *
     * @return auto 或 fixed
     */
    public String getMode() {
        return mode;
    }

    /**
     * 覆盖解析模式。
     *
     * @param mode auto 或 fixed
     * @throws IllegalArgumentException 非法值抛出
     */
    public void setMode(String mode) {
        if (mode == null || !(mode.equalsIgnoreCase("auto") || mode.equalsIgnoreCase("fixed"))) {
            throw new IllegalArgumentException("hercules.semester.mode 只能是 auto 或 fixed，实际值: " + mode);
        }
        this.mode = mode;
    }

    /**
     * 读取固定学期 id。
     *
     * @return 学期 id；auto 模式下可为 null
     */
    public Long getFixedId() {
        return fixedId;
    }

    /**
     * 覆盖固定学期 id。
     *
     * @param fixedId 学期 id；fixed 模式必须为正
     * @throws IllegalArgumentException fixed 模式下非正数抛出
     */
    public void setFixedId(Long fixedId) {
        if (isFixed() && (fixedId == null || fixedId < 1)) {
            throw new IllegalArgumentException("hercules.semester.fixed-id 在 fixed 模式下必须 >= 1，实际值: " + fixedId);
        }
        this.fixedId = fixedId;
    }
}
