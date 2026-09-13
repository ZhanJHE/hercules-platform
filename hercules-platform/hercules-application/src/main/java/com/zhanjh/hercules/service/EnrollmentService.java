package com.zhanjh.hercules.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.zhanjh.hercules.auth.JwtUtil;
import com.zhanjh.hercules.common.BusinessException;
import com.zhanjh.hercules.common.CacheKeys;
import com.zhanjh.hercules.common.JsonUtil;
import com.zhanjh.hercules.mapper.CourseOfferingMapper;
import com.zhanjh.hercules.mapper.EnrollmentMapper;
import com.zhanjh.hercules.mapper.StudentMapper;
import com.zhanjh.hercules.model.Course;
import com.zhanjh.hercules.model.CourseOffering;
import com.zhanjh.hercules.model.Enrollment;
import com.zhanjh.hercules.model.User;
import com.zhanjh.hercules.sync.config.HerculesSyncProperties;
import com.zhanjh.hercules.sync.model.VersionedValue;
import com.zhanjh.hercules.sync.producer.VersionChangeProducer;
import com.zhanjh.hercules.sync.clock.VectorClock;
import com.zhanjh.hercules.sync.support.VersionReader;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 选课写路径服务（学期模型重构 2026-09）：选课（enroll）与退课（withdraw），事务内写库，
 * 提交后经向量时钟同步链刷新班次详情缓存（course:{offeringId}）。
 *
 * <p>学期模型约束（《数据库设计.md》）：
 * <ul>
 *   <li>可选单元是<b>开课班次</b>（t_course_offering），唯一键 (student_id, offering_id)；</li>
 *   <li>只能选<b>当前学期</b>的班次（SemesterService 解析）；</li>
 *   <li>每生每学期选课<b>学分上限 25</b>（EnrollmentMapper.sumCreditsInSemester + 候选学分）；</li>
 *   <li>先修课按<b>目录课程 id</b>判定（SchedulingAgent，本层不重复校验）。</li>
 * </ul>
 *
 * <p>核心机制——「先提交、后同步」：
 * <ol>
 *   <li>事务首行对 t_student 行加 FOR UPDATE 锁（{@link StudentMapper#lockByStudentNo}），
 *       同一学生的选/退课被行锁串行化：25 学分上限的「SUM 已选学分 + 候选学分」判定
 *       读取的是串行化后的最新已提交状态，并发穿透窗口被关闭（TOCTOU 修复）；</li>
 *   <li>人数增减与选课记录状态流转在数据库事务内完成；容量约束不依赖「先查后写」，
 *       而由带 WHERE 条件的原子 UPDATE 兜底（CourseOfferingMapper.increase/decreaseEnrolled），
 *       并发下不会超选、也不会减为负数；</li>
 *   <li>事务内 publishOfferingVersion 以「存量时钟 ⊕ 本节点自增」构建版本并发布事件；</li>
 *   <li>事件由 VersionChangeEventListener 在 AFTER_COMMIT 阶段驱动消费者：
 *       更新 Redis（course:{offeringId}）、失效本机 L1、upsert t_cache_version。</li>
 * </ol>
 *
 * <p>水平越权收敛（阶段 A+ 认证）：studentId 一律取自 JWT 认证主体（requireStudentId），
 * 学生无法操作他人数据；非 STUDENT 角色调用 → 403。
 *
 * <p>线程安全性：无实例状态；并发安全依赖两级数据库行锁——学生行（FOR UPDATE，串行化
 * 同一学生的学分判定）与班次行（条件 UPDATE，防超选/防扣负），加锁顺序恒为
 * 「学生行 → 班次行」，无死锁路径。
 *
 * @author zhanjh
 * @since 0.1.0
 */
@Service
public class EnrollmentService {

    /** 每生每学期选课学分上限（固定参数，测试库口径 25）。 */
    private static final BigDecimal CREDIT_CAP_PER_SEMESTER = new BigDecimal("25");

    /** 开课班次表访问接口（t_course_offering）：含防超选的原子增减与 404 语义查询。 */
    private final CourseOfferingMapper offeringMapper;

    /** 选课记录表访问接口（t_enrollment）。 */
    private final EnrollmentMapper enrollmentMapper;

    /** 学生表访问接口（t_student）：写路径事务首行按学号取行锁，串行化同一学生的选/退课。 */
    private final StudentMapper studentMapper;

    /** 课程读路径服务：取候选班次的目录学分（25 学分上限校验用）。 */
    private final CourseService courseService;

    /** 当前学期解析服务：只能选当前学期。 */
    private final SemesterService semesterService;

    /** 版本读取器：加载缓存键的存量向量时钟（t_cache_version.vector_clock_json）。 */
    private final VersionReader versionReader;

    /** 版本变更生产者：MVP 实现为 Spring 进程内事件总线，事务提交后才被消费。 */
    private final VersionChangeProducer producer;

    /** 同步链配置：本节点时钟分量名（hercules.sync.node-id，默认 node-1）。 */
    private final HerculesSyncProperties syncProps;

    public EnrollmentService(CourseOfferingMapper offeringMapper,
                             EnrollmentMapper enrollmentMapper,
                             StudentMapper studentMapper,
                             CourseService courseService,
                             SemesterService semesterService,
                             VersionReader versionReader,
                             VersionChangeProducer producer,
                             HerculesSyncProperties syncProps) {
        this.offeringMapper = offeringMapper;
        this.enrollmentMapper = enrollmentMapper;
        this.studentMapper = studentMapper;
        this.courseService = courseService;
        this.semesterService = semesterService;
        this.versionReader = versionReader;
        this.producer = producer;
        this.syncProps = syncProps;
    }

    /**
     * 选课：为当前登录学生扣减班次余量并写入选课记录（事务内完成）。
     *
     * <p>执行步骤：
     * <ol>
     *   <li>从认证主体取 studentId（非学生角色 → 403，水平越权收敛）；</li>
     *   <li>查班次，不存在 → 404；非当前学期 → 409（只能选当前学期的课程）；班次已关闭 → 409；</li>
     *   <li>重复选课守卫：已有该班次 status=1 记录 → 409（在扣减人数之前拦截）；</li>
     *   <li>25 学分上限校验：当前学期已选学分 + 候选学分 &gt; 25 → 409；</li>
     *   <li>{@code increaseEnrolled}：{@code UPDATE t_course_offering SET enrolled = enrolled + 1
     *       WHERE id = ? AND enrolled < capacity}，0 行受影响说明余量已满 → 409（防超选核心）；</li>
     *   <li>写选课记录（t_enrollment 受 uk_student_offering 唯一键约束，每对学生-班次至多一行）：
     *       存在 status=2 历史行 → 条件 UPDATE 原地复活（0 行说明并发重选已被其他请求完成 → 409）；
     *       无任何历史行 → insert（并发双击下唯一键冲突捕获为 409）；</li>
     *   <li>发布班次版本事件（事务提交后才被消费，刷新 course:{offeringId} 缓存）。</li>
     * </ol>
     *
     * @param principal 认证主体（JWT claims，含 studentId）
     * @param offeringId 开课班次 ID
     * @return 本次生效的选课记录（新建或复活的行，status=1 已选）
     * @throws BusinessException code=403（HTTP 403）非学生角色；
     *                           code=404（HTTP 404）班次不存在；
     *                           code=409（HTTP 409）非当前学期/班次关闭/超过 25 学分上限/
     *                                             容量已满，或重复选课（含并发双击落败方）
     */
    @Transactional(timeout = 5) // 高可用加固：事务超时 5s，防慢查询长期占用连接与线程
    public Enrollment enroll(JwtUtil.AuthClaims principal, Long offeringId) {
        Long studentId = requireStudentId(principal);
        // 事务首行取学生行锁：同一学生的选/退课被行锁串行化，「25 学分上限」这类
        // 先读 SUM 后判定的约束不再有并发穿透窗口（TOCTOU 修复）；学号不存在 → 404
        lockStudent(studentId);
        CourseOffering offering = offeringMapper.selectById(offeringId);
        if (offering == null) {
            throw new BusinessException(404, "课程不存在: " + offeringId);
        }
        Long currentSemesterId = semesterService.currentSemester().getId();
        if (offering.getSemesterId() == null || !offering.getSemesterId().equals(currentSemesterId)) {
            throw new BusinessException(409, "该课程不在当前选课学期，仅可选择当前学期的课程: " + offeringId);
        }
        if (offering.getStatus() != null && offering.getStatus() != 1) {
            throw new BusinessException(409, "该课程班次已关闭: " + offeringId);
        }
        // 重复选课守卫：正常重复在扣减人数前即被拦截（并发窗口由唯一键 + 条件更新兜底）
        Enrollment active = enrollmentMapper.selectOne(new QueryWrapper<Enrollment>()
                .eq("student_id", studentId)
                .eq("offering_id", offeringId)
                .eq("status", Enrollment.STATUS_ENROLLED)
                .last("LIMIT 1"));
        if (active != null) {
            throw new BusinessException(409, "请勿重复选课: " + offeringId);
        }
        // 25 学分上限校验：当前学期已选学分（含历史学期不算）+ 候选学分
        BigDecimal candidateCredit = candidateCredit(offering);
        BigDecimal used = enrollmentMapper.sumCreditsInSemester(studentId, currentSemesterId);
        if (used == null) {
            used = BigDecimal.ZERO;
        }
        if (candidateCredit != null && used.add(candidateCredit).compareTo(CREDIT_CAP_PER_SEMESTER) > 0) {
            throw new BusinessException(409, "超过每学期 " + CREDIT_CAP_PER_SEMESTER.toPlainString()
                    + " 学分上限（当前已选 " + used.toPlainString() + "，本课程 " + candidateCredit.toPlainString() + "）");
        }
        // 原子条件更新：并发扣减由数据库行锁串行化，余量不足时 0 行受影响 → 409
        int rows = offeringMapper.increaseEnrolled(offeringId);
        if (rows == 0) {
            throw new BusinessException(409, "课程容量已满: " + offeringId);
        }
        LocalDateTime now = LocalDateTime.now();
        // 退选后再选：原地复活历史行（uk_student_offering 下每对学生-班次至多一行）；
        // WHERE status=2 的条件更新使并发重选只成功一次，0 行说明他方已复活 → 409 回滚本次扣减
        Enrollment prior = enrollmentMapper.selectOne(new QueryWrapper<Enrollment>()
                .eq("student_id", studentId)
                .eq("offering_id", offeringId)
                .orderByDesc("id")
                .last("LIMIT 1"));
        Enrollment enrollment;
        if (prior != null) {
            prior.setStatus(Enrollment.STATUS_ENROLLED);
            prior.setCreateTime(now);
            prior.setUpdateTime(now);
            int reactivated = enrollmentMapper.update(prior, new QueryWrapper<Enrollment>()
                    .eq("id", prior.getId())
                    .eq("status", Enrollment.STATUS_WITHDRAWN));
            if (reactivated == 0) {
                throw new BusinessException(409, "请勿重复选课: " + offeringId);
            }
            enrollment = prior;
        } else {
            enrollment = new Enrollment();
            enrollment.setStudentId(studentId);
            enrollment.setOfferingId(offeringId);
            enrollment.setStatus(Enrollment.STATUS_ENROLLED);
            enrollment.setCreateTime(now);
            enrollment.setUpdateTime(now);
            try {
                enrollmentMapper.insert(enrollment);
            } catch (DuplicateKeyException e) {
                // 并发双击兜底：唯一键 uk_student_offering 冲突说明另一并发请求已先行建行；
                // 抛 409 结束事务，本事务对 t_course_offering 的人数扣减一并回滚
                throw new BusinessException(409, "请勿重复选课: " + offeringId);
            }
        }
        publishOfferingVersion(offeringId);
        return enrollment;
    }

    /**
     * 退课：将当前登录学生最新一条有效选课记录置为退选，并回退班次已选人数（事务内完成）。
     *
     * @param principal 认证主体（JWT claims，含 studentId）
     * @param offeringId 开课班次 ID
     * @return 更新后的选课记录（status=2 退选）
     * @throws BusinessException code=403（HTTP 403）非学生角色；
     *                           code=404（HTTP 404）未找到有效选课记录；
     *                           code=409（HTTP 409）已选人数为 0，无法退课
     */
    @Transactional(timeout = 5) // 高可用加固：事务超时 5s
    public Enrollment withdraw(JwtUtil.AuthClaims principal, Long offeringId) {
        Long studentId = requireStudentId(principal);
        // 事务首行取学生行锁：与 enroll 保持一致的加锁顺序（学生行 → 班次行），
        // 杜绝同一学生「并发选课+退课」在学分合计读上的交错，也避免锁序不一致引发死锁
        lockStudent(studentId);
        // 条件状态流转先行：仅当存在 status=1 有效记录才置为退选。并发双击退课时，
        // 数据库行锁使后到者重估得到 0 行 → 404 结束事务，不会二次扣减人数
        // （修复前「先 SELECT 再无条件 updateById」在并发下会把 enrolled 多扣一次）
        int rows = enrollmentMapper.withdrawRow(studentId, offeringId);
        if (rows == 0) {
            throw new BusinessException(404, "未找到有效选课记录");
        }
        // 回退已选人数（enrolled>0 条件兜底；0 行说明人数已被并发破坏 → 409 回滚状态流转）
        int dec = offeringMapper.decreaseEnrolled(offeringId);
        if (dec == 0) {
            throw new BusinessException(409, "已选人数为 0，无法退课");
        }
        publishOfferingVersion(offeringId);
        // 返回值：读回该行（status=2 退选，与控制器契约一致）
        return enrollmentMapper.selectOne(new QueryWrapper<Enrollment>()
                .eq("student_id", studentId)
                .eq("offering_id", offeringId)
                .orderByDesc("id")
                .last("LIMIT 1"));
    }

    /**
     * 查询当前登录学生的全部选课记录（id 倒序：最新在前，含已退选流水）。
     *
     * @param principal 认证主体（JWT claims，含 studentId）
     * @return 选课记录列表，无记录时为空列表（非 null）
     * @throws BusinessException code=403（HTTP 403）非学生角色
     */
    public List<Enrollment> mine(JwtUtil.AuthClaims principal) {
        Long studentId = requireStudentId(principal);
        return enrollmentMapper.selectList(new QueryWrapper<Enrollment>()
                .eq("student_id", studentId)
                .orderByDesc("id"));
    }

    /**
     * 事务首行按业务学号锁学生行（SELECT ... FOR UPDATE，行锁持有至事务结束）。
     *
     * <p>作用：把同一学生的并发选课/退课串行化——25 学分上限的「SUM 已选学分 + 候选学分」
     * 判定在锁保护下读取的是串行化的最新已提交状态，并发下不可能两个请求同时读到
     * used=10 而各自写入后合计超限。
     *
     * @param studentId 学生业务号（t_enrollment.student_id）
     * @throws BusinessException code=404（HTTP 404）学号不存在（种子/数据不一致的兜底）
     */
    private void lockStudent(Long studentId) {
        if (studentMapper.lockByStudentNo(studentId) == null) {
            throw new BusinessException(404, "学生信息不存在");
        }
    }

    /**
     * 从认证主体提取学生业务号（水平越权收敛核心）。
     *
     * @param principal 认证主体
     * @return 学生业务号（t_enrollment.student_id）
     * @throws BusinessException code=403（HTTP 403）非学生角色或缺少 studentId
     */
    private Long requireStudentId(JwtUtil.AuthClaims principal) {
        if (principal == null || !User.ROLE_STUDENT.equals(principal.role()) || principal.studentId() == null) {
            throw new BusinessException(403, "仅学生角色可执行选课操作");
        }
        return principal.studentId();
    }

    /**
     * 候选班次的目录学分（25 学分上限校验用）；目录缺失视为不可选（返回 null 跳过上限判定，
     * 读路径组装时该班次也会呈现 404）。
     *
     * @param offering 班次
     * @return 目录学分或 null
     */
    private BigDecimal candidateCredit(CourseOffering offering) {
        Course catalog = courseService.getCatalog(offering.getCourseId());
        return catalog == null ? null : catalog.getCredit();
    }

    /**
     * 构建并发布班次详情的版本化值（在业务事务内调用，消费推迟到事务提交后）。
     *
     * <p>机制：同事务重读班次（读到本事务未提交的最新状态，valueJson 携带本次选/退课后的
     * 已选人数）；时钟 = 存量时钟 ⊕ 本节点分量自增；key 固定为 course:{offeringId}。
     * 事务提交后由 VersionChangeEventListener（AFTER_COMMIT）驱动消费；事务回滚则不消费。
     *
     * <p>阶段 B：transport=canal-mq 时本方法整体短路——binlog 链路是同步触发源，
     * 事务内不重读行、不加载时钟（写路径削峰）；in-process 传输保持原语义。
     *
     * @param offeringId 班次 ID
     */
    private void publishOfferingVersion(Long offeringId) {
        if (syncProps.isCanalMq()) {
            return;
        }
        // 同事务重读：读到的是本事务未提交的最新状态（含本次变更后的已选人数）
        CourseOffering fresh = offeringMapper.selectById(offeringId);
        String key = CacheKeys.course(offeringId);
        // 存量时钟 ⊕ 本节点自增：新版本与存量保持因果链，消费端据此判定 AFTER / CONCURRENT
        VectorClock incoming = versionReader.loadClock(key).increment(syncProps.getNodeId());
        producer.publish(new VersionedValue(key, JsonUtil.toJson(fresh),
                syncProps.getNodeId(), System.currentTimeMillis(), incoming));
    }
}
