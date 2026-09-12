package com.zhanjh.hercules.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.zhanjh.hercules.config.SemesterProperties;
import com.zhanjh.hercules.mapper.SemesterMapper;
import com.zhanjh.hercules.model.Semester;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 当前学期解析服务（学期模型重构 2026-09）：「根据系统时间每次只能选一个学期的课程」的判定器。
 *
 * <p>解析规则：
 * <ul>
 *   <li>fixed 模式：直接返回 hercules.semester.fixed-id 指定的学期（测试环境用，
 *       避免 H2 夹具静态日期与运行日期漂移）；</li>
 *   <li>auto 模式：系统时间落在某学期 [enroll_start, enroll_end] 选课窗口内 → 该学期为当前；
 *       落在窗口外（假期）→ 取最近的未来学期；全部已过去 → 取最新学期（选课窗口已关，读路径照常展示）。</li>
 * </ul>
 * 解析结果内存缓存 60 秒（选课窗口以周为粒度变化，无需每次解析）。
 *
 * <p>线程安全性：volatile 缓存引用 + 懒加载双检；多线程首次解析重复执行无害（结果一致）。
 *
 * @author zhanjh
 * @since 0.1.0
 */
@Service
public class SemesterService {

    private static final Logger log = LoggerFactory.getLogger(SemesterService.class);

    /** 当前学期解析结果的内存缓存时长（毫秒）。 */
    private static final long CACHE_TTL_MS = 60_000L;

    /** 学期表访问接口。 */
    private final SemesterMapper semesterMapper;

    /** 学期解析配置（auto/fixed）。 */
    private final SemesterProperties props;

    /** 缓存：上次解析的学期 id 与解析时间。 */
    private volatile Cached cached;

    public SemesterService(SemesterMapper semesterMapper, SemesterProperties props) {
        this.semesterMapper = semesterMapper;
        this.props = props;
    }

    /**
     * 当前学期（从不为 null；fixed 模式下配置的学期不存在则抛 IllegalStateException 拒绝服务）。
     *
     * @return 当前学期
     */
    public Semester currentSemester() {
        if (props.isFixed()) {
            Semester fixed = semesterMapper.selectById(props.getFixedId());
            if (fixed == null) {
                throw new IllegalStateException("hercules.semester.fixed-id 指向的学期不存在: " + props.getFixedId());
            }
            return fixed;
        }
        Cached c = cached;
        if (c != null && System.currentTimeMillis() - c.resolvedAt < CACHE_TTL_MS) {
            return c.semester;
        }
        Semester resolved = resolveByTime();
        cached = new Cached(resolved, System.currentTimeMillis());
        return resolved;
    }

    /**
     * auto 模式解析：窗口命中 → 最近未来 → 最新学期。
     *
     * @return 解析出的学期（无任何学期数据时抛 IllegalStateException）
     */
    private Semester resolveByTime() {
        List<Semester> semesters = semesterMapper.selectList(
                new QueryWrapper<Semester>().orderByAsc("enroll_start"));
        if (semesters.isEmpty()) {
            throw new IllegalStateException("t_semester 没有任何学期数据，无法解析当前学期（请先播种数据）");
        }
        LocalDateTime now = LocalDateTime.now();
        for (Semester s : semesters) {
            if (s.getEnrollStart() != null && s.getEnrollEnd() != null
                    && !now.isBefore(s.getEnrollStart()) && !now.isAfter(s.getEnrollEnd())) {
                return s;
            }
        }
        // 窗口外：取最近未来学期（enroll_start 晚于 now 且最接近）；全部已过去则取最新
        Semester nearestFuture = null;
        for (Semester s : semesters) {
            if (s.getEnrollStart() != null && s.getEnrollStart().isAfter(now)) {
                if (nearestFuture == null || s.getEnrollStart().isBefore(nearestFuture.getEnrollStart())) {
                    nearestFuture = s;
                }
            }
        }
        Semester result = nearestFuture != null ? nearestFuture : semesters.get(semesters.size() - 1);
        log.info("[hercules-semester] auto-resolved current semester = {} (now={})",
                result.getSemesterCode(), now);
        return result;
    }

    /**
     * 缓存记录：学期对象 + 解析时间。
     *
     * @param semester   解析结果
     * @param resolvedAt 解析时刻（epoch 毫秒）
     * @author zhanjh
     * @since 0.1.0
     */
    private record Cached(Semester semester, long resolvedAt) {
    }
}
