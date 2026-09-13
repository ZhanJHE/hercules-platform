package com.zhanjh.hercules.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.zhanjh.hercules.cache.core.CacheManager;
import com.zhanjh.hercules.common.CacheKeys;
import com.zhanjh.hercules.common.JsonUtil;
import com.zhanjh.hercules.common.PageResult;
import com.zhanjh.hercules.mapper.CourseMapper;
import com.zhanjh.hercules.mapper.CourseOfferingMapper;
import com.zhanjh.hercules.mapper.TeacherMapper;
import com.zhanjh.hercules.model.Course;
import com.zhanjh.hercules.model.CourseOffering;
import com.zhanjh.hercules.model.CourseView;
import com.zhanjh.hercules.model.Teacher;
import org.springframework.stereotype.Service;

/**
 * 课程读路径服务（学期模型重构 2026-09）：对外统一返回 {@link CourseView}（班次 × 目录 × 教师）。
 *
 * <p>职责与缓存键约定（详见《包结构说明》第四节）：
 * <ul>
 *   <li>详情：班次从版本链键 {@code course:{offeringId}} 读（写路径/同步链维护），
 *       目录从短 TTL 键 {@code catalog:{courseId}} 读（冷数据，不纳入版本链），
 *       教师从短 TTL 键 {@code teacher:{teacherId}} 读，逐级回填后组装 CourseView；</li>
 *   <li>列表：按当前学期过滤的 JOIN 分页，列表键 {@code course:list:{page}:{size}:{keyword}:{semester}}，
 *       10s 短 TTL（最终一致），不纳入版本链。</li>
 * </ul>
 *
 * <p>缓存值统一以 JSON 字符串承载：查库结果先经 JsonUtil 序列化再逐级回填，
 * 读取后反序列化还原，保证 L1/L2/DB 三层数据形态一致。
 *
 * <p>线程安全性：本类无实例状态，依赖均为无状态 Bean，可安全并发调用；
 * 并发回源由 MultiLevelCacheManager 与 Caffeine 自身语义兜底。
 *
 * @author zhanjh
 * @since 0.1.0
 */
@Service
public class CourseService {

    /** 开课班次表访问接口（t_course_offering）：详情回源 + JOIN 分页。 */
    private final CourseOfferingMapper offeringMapper;

    /** 课程目录表访问接口（t_course）：目录详情回源。 */
    private final CourseMapper courseMapper;

    /** 教师表访问接口（t_teacher）：教师姓名回源。 */
    private final TeacherMapper teacherMapper;

    /** 多级缓存门面：承担 L1/L2 读取、逐级回填与读写统计计数。 */
    private final CacheManager cacheManager;

    /** 当前学期解析服务：列表与详情按当前学期过滤。 */
    private final SemesterService semesterService;

    public CourseService(CourseOfferingMapper offeringMapper,
                         CourseMapper courseMapper,
                         TeacherMapper teacherMapper,
                         CacheManager cacheManager,
                         SemesterService semesterService) {
        this.offeringMapper = offeringMapper;
        this.courseMapper = courseMapper;
        this.teacherMapper = teacherMapper;
        this.cacheManager = cacheManager;
        this.semesterService = semesterService;
    }

    /**
     * 按班次 ID 查询课程详情（CourseView；id 即班次 id）。
     *
     * <p>cache-aside 读取顺序：班次走版本链详情键 {@code course:{id}}（L1 → L2 → DB 回源逐级回填），
     * 目录/教师走短 TTL 键。班次不存在时返回 null，由 Controller 层转换为 404。
     *
     * @param offeringId 班次主键 ID
     * @return 课程视图；班次不存在时返回 {@code null}
     */
    public CourseView getCourse(Long offeringId) {
        String key = CacheKeys.course(offeringId);
        String json = cacheManager.get(key, () -> {
            CourseOffering offering = offeringMapper.selectById(offeringId);
            return offering == null ? null : JsonUtil.toJson(offering);
        });
        if (json == null) {
            return null;
        }
        CourseOffering offering = JsonUtil.parse(json, CourseOffering.class);
        return assemble(offering);
    }

    /**
     * 分页 + 关键字查询当前学期课程列表（列表键 {@code course:list:{page}:{size}:{keyword}:{semester}}）。
     *
     * @param page    页码，从 1 开始
     * @param size    每页条数
     * @param keyword 搜索关键字（匹配课程名/课程编码/教师名）；null 或空白时全量分页
     * @return 自定义分页结果（total/current/size/records）
     */
    public PageResult<CourseView> list(int page, int size, String keyword) {
        Long semesterId = semesterService.currentSemester().getId();
        String key = CacheKeys.courseList(page, size, keyword, semesterId);
        String json = cacheManager.get(key, () -> JsonUtil.toJson(queryDb(page, size, keyword, semesterId)));
        return JsonUtil.parse(json, new TypeReference<PageResult<CourseView>>() {
        });
    }

    /**
     * 目录课程详情（短 TTL 键 catalog:{courseId}，冷数据）。
     *
     * @param courseId 目录课程主键
     * @return 目录课程；不存在时为 null
     */
    public Course getCatalog(Long courseId) {
        if (courseId == null) {
            return null;
        }
        String key = CacheKeys.catalog(courseId);
        String json = cacheManager.get(key, () -> {
            Course course = courseMapper.selectById(courseId);
            return course == null ? null : JsonUtil.toJson(course);
        });
        return JsonUtil.parse(json, Course.class);
    }

    /**
     * 教师详情（短 TTL 键 teacher:{teacherId}，冷数据；详情组装取姓名用）。
     *
     * @param teacherId 教师主键，可为 null
     * @return 教师；teacherId 为 null 或不存在时为 null
     */
    public Teacher getTeacher(Long teacherId) {
        if (teacherId == null) {
            return null;
        }
        String key = CacheKeys.teacher(teacherId);
        String json = cacheManager.get(key, () -> {
            Teacher teacher = teacherMapper.selectById(teacherId);
            return teacher == null ? null : JsonUtil.toJson(teacher);
        });
        return JsonUtil.parse(json, Teacher.class);
    }

    /**
     * 真正的 DB 分页查询（仅列表缓存未命中时执行）：班次 × 目录 × 教师 JOIN，
     * 按当前学期过滤 + 关键词 OR LIKE + 固定 id 升序。
     *
     * @param page      页码（从 1 开始）
     * @param size      每页条数
     * @param keyword   搜索关键字；null 或空白时不加过滤
     * @param semesterId 当前学期 id
     * @return 当前页课程视图与分页元信息
     */
    private PageResult<CourseView> queryDb(int page, int size, String keyword, Long semesterId) {
        Page<CourseView> p = new Page<>(page, size);
        // 审查修复（FR-CACHE-01）：与 CacheKeys.courseList 的归一化保持一致（trim + toLowerCase）——
        // 此前仅 trim，导致 "CS101" 与 "cs101" 命中不同缓存键但查同一批数据（重复回源/缓存膨胀）
        String kw = (keyword == null || keyword.isBlank())
                ? null : keyword.trim().toLowerCase(java.util.Locale.ROOT);
        IPage<CourseView> result = offeringMapper.selectViewPage(p, semesterId, kw);
        return new PageResult<>(result.getTotal(), result.getCurrent(), result.getSize(), result.getRecords());
    }

    /**
     * 组装课程视图：班次（可变，版本链缓存）+ 目录（冷，短 TTL）+ 教师姓名（冷，短 TTL）。
     *
     * @param offering 班次对象，不应为 null
     * @return 课程视图；目录缺失时返回 null（数据不一致由回源路径自然呈现 404）
     */
    private CourseView assemble(CourseOffering offering) {
        Course catalog = getCatalog(offering.getCourseId());
        if (catalog == null) {
            return null;
        }
        Teacher teacher = getTeacher(offering.getTeacherId());
        CourseView view = new CourseView();
        view.setId(offering.getId());
        view.setCourseId(offering.getCourseId());
        view.setSemesterId(offering.getSemesterId());
        view.setCourseCode(catalog.getCourseCode());
        view.setCourseName(catalog.getCourseName());
        view.setTeacherName(teacher == null ? null : teacher.getName());
        view.setCredit(catalog.getCredit());
        view.setCapacity(offering.getCapacity());
        view.setEnrolled(offering.getEnrolled());
        view.setScheduleJson(offering.getScheduleJson());
        view.setPrerequisitesJson(catalog.getPrerequisitesJson());
        view.setSyllabusUrl(catalog.getSyllabusUrl());
        return view;
    }
}
