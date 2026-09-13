package com.zhanjh.hercules.agent.orchestrator;

import com.zhanjh.hercules.agent.config.AgentProperties;
import com.zhanjh.hercules.agent.core.ExecutionAgent;
import com.zhanjh.hercules.agent.core.LlmPort;
import com.zhanjh.hercules.agent.core.RecommendationAgent;
import com.zhanjh.hercules.agent.core.RoutingAgent;
import com.zhanjh.hercules.agent.core.SchedulingAgent;
import com.zhanjh.hercules.agent.port.CourseQueryPort;
import com.zhanjh.hercules.agent.port.EnrollmentPort;
import com.zhanjh.hercules.agent.support.AgentTraceWriter;
import com.zhanjh.hercules.model.CourseView;
import com.zhanjh.hercules.model.agent.AgentContext;
import com.zhanjh.hercules.model.agent.AgentType;
import reactor.core.publisher.Flux;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 编排器（阶段 D）：对话请求的总入口——意图路由 → 智能体链执行 → 输出流与结构化数据。
 *
 * <p>三条链路：
 * <ol>
 *   <li><b>RECOMMEND / UNKNOWN</b>：候选检索 + 冲突标注 → LLM 流式生成推荐（LLM 失败降级为
 *       纯文本候选列表）；</li>
 *   <li><b>ENROLL</b>：解析课程线索 → 冲突校验（纯规则）→ 通过则进入待确认状态（确认制，
 *       写操作不由 LLM 自主触发）；</li>
 *   <li><b>CONFIRM</b>：取出待确认请求 → 执行智能体调选课端口 → 结果文案。</li>
 * </ol>
 *
 * <p>输出形态：{@link Orchestration} = token 流（SSE 逐片下发）+ 元数据供应器
 * （流完成后作为 meta 事件发送，携带候选/冲突等结构化信息）。纯文本路径以单元素流统一形态。
 *
 * <p>线程安全性：无实例可变状态；会话态在 {@link ConversationHistory}（ConcurrentHashMap）。
 *
 * @author zhanjh
 * @since 0.0.1
 */
@org.springframework.stereotype.Component
public class AgentOrchestrator {

    /** 日志记录器（降级路径观测）。 */
    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(AgentOrchestrator.class);

    /** 意图路由智能体。 */
    private final RoutingAgent routingAgent;
    /** 课程推荐智能体。 */
    private final RecommendationAgent recommendationAgent;
    /** 排课冲突智能体（纯规则）。 */
    private final SchedulingAgent schedulingAgent;
    /** 执行智能体。 */
    private final ExecutionAgent executionAgent;
    /** LLM 端口（推荐解释流式生成、意图兜底分类）。 */
    private final LlmPort llm;
    /** 课程查询端口（ENROLL 分支按编码/名称定位课程）。 */
    private final CourseQueryPort courseQueryPort;
    /** 选课端口（冲突校验时取本人已选）。 */
    private final EnrollmentPort enrollmentPort;
    /** 会话历史与待确认状态。 */
    private final ConversationHistory history;
    /** trace 写入器。 */
    private final AgentTraceWriter traceWriter;
    /** 编排配置。 */
    private final AgentProperties props;

    public AgentOrchestrator(RoutingAgent routingAgent,
                             RecommendationAgent recommendationAgent,
                             SchedulingAgent schedulingAgent,
                             ExecutionAgent executionAgent,
                             LlmPort llm,
                             CourseQueryPort courseQueryPort,
                             EnrollmentPort enrollmentPort,
                             ConversationHistory history,
                             AgentTraceWriter traceWriter,
                             AgentProperties props) {
        this.routingAgent = routingAgent;
        this.recommendationAgent = recommendationAgent;
        this.schedulingAgent = schedulingAgent;
        this.executionAgent = executionAgent;
        this.llm = llm;
        this.courseQueryPort = courseQueryPort;
        this.enrollmentPort = enrollmentPort;
        this.history = history;
        this.traceWriter = traceWriter;
        this.props = props;
    }

    /**
     * 编排输出：token 流 + 元数据供应器。
     *
     * @param tokens    输出分片流（SSE token 事件）
     * @param metadata  流完成后发送的结构化数据（SSE meta 事件）
     * @author zhanjh
     * @since 0.0.1
     */
    public record Orchestration(Flux<String> tokens, Supplier<Map<String, Object>> metadata) {
    }

    /**
     * 处理一次对话请求。
     *
     * @param ctx 对话上下文（含本轮消息与历史）
     * @return 编排输出（从不为 null）
     */
    public Orchestration handle(AgentContext ctx) {
        history.addUserTurn(ctx.sessionId(), ctx.message());
        Intent intent = routingAgent.classify(ctx.message());
        // 路由意图落 trace（FR-MA-06 完整化：此前 ROUTING 从不记录）
        traceWriter.write(ctx, AgentType.ROUTING, ctx.message(), intent.name(), true);
        return switch (intent) {
            case CONFIRM -> confirm(ctx);
            case ENROLL -> enroll(ctx, intent);
            default -> recommend(ctx, intent);
        };
    }

    /**
     * 确认执行链：取出待确认请求 → 用<b>最新已选快照</b>重跑冲突校验 → 执行智能体写入选课。
     *
     * <p>审查加固（TOCTOU）：ENROLL 与 CONFIRM 之间可能已选课程发生变化（例如用户从直连
     * 接口另选了课、或有人退课腾出时间），若不重查则确认会绕过校验直接写入——重跑
     * schedulingAgent.check 把「校验」与「执行」之间的窗口关闭；写路径自身仍会重查
     * 学期/状态/重复/学分/容量（EnrollmentService），双层防御。
     *
     * @param ctx 对话上下文
     * @return 编排输出（整段文本）
     */
    private Orchestration confirm(AgentContext ctx) {
        Long courseId = history.takePendingEnrollment(ctx.sessionId());
        if (courseId == null) {
            traceWriter.write(ctx, AgentType.EXECUTION, ctx.message(), "无待确认请求", false);
            return text("当前没有待确认的选课请求。可以先说「帮我选 XX」，通过冲突校验后再回复确认。", null);
        }
        // 角色检查先于课程查询：非学生不得探测待确认课程的存在性（审查加固）
        if (!ctx.isStudent()) {
            traceWriter.write(ctx, AgentType.EXECUTION, ctx.message(), "非学生角色拒绝执行", false);
            return text("仅学生角色可以执行选课操作。", null);
        }
        CourseView course = courseQueryPort.detail(courseId);
        if (course == null) {
            traceWriter.write(ctx, AgentType.EXECUTION, ctx.message(), "待确认课程已不存在", false);
            return text("该课程已下架，无法确认选课，请重新发起选课请求。", null);
        }
        List<CourseView> mine = ctx.isStudent() ? enrollmentPort.myEnrolledCourses(ctx.studentId()) : List.of();
        SchedulingAgent.ConflictCheck recheck = schedulingAgent.check(course, mine);
        if (!recheck.passed()) {
            StringBuilder sb = new StringBuilder("《").append(course.getCourseName())
                    .append("》当前无法确认选课：\n");
            recheck.conflicts().forEach(c -> sb.append("- ").append(c).append("\n"));
            sb.append("请调整后重新发起选课请求。");
            traceWriter.write(ctx, AgentType.SCHEDULING, ctx.message(),
                    String.join("；", recheck.conflicts()), false);
            return text(sb.toString(), Map.of(
                    "intent", "CONFIRM",
                    "courseId", courseId,
                    "passed", false,
                    "conflicts", recheck.conflicts()));
        }
        ExecutionAgent.ExecOutcome outcome = executionAgent.confirmEnroll(ctx, courseId);
        traceWriter.write(ctx, AgentType.EXECUTION, ctx.message(), outcome.text(), outcome.success());
        return text(outcome.text(), outcome.data());
    }

    /**
     * 选课请求链：解析课程线索 → 冲突校验 → 通过则进入待确认状态。
     *
     * @param ctx    对话上下文
     * @param intent 意图（ENROLL，仅用于 trace 归类）
     * @return 编排输出（整段文本：确认请求或冲突明细）
     */
    private Orchestration enroll(AgentContext ctx, Intent intent) {
        RoutingAgent.CourseRef ref = routingAgent.extractCourseRef(ctx.message());
        if (ref == null) {
            traceWriter.write(ctx, AgentType.SCHEDULING, ctx.message(), "未解析出课程线索", false);
            return text("请告诉我要选的课程名称或编号，例如：帮我选 CS101，或帮我选《数据结构》。", null);
        }
        List<CourseView> matches = resolve(ref);
        if (matches.isEmpty()) {
            traceWriter.write(ctx, AgentType.SCHEDULING, ctx.message(), "未找到匹配课程", false);
            return text("没有找到对应的课程。可以用「推荐课程」浏览当前可选列表。", null);
        }
        if (matches.size() > 1) {
            traceWriter.write(ctx, AgentType.SCHEDULING, ctx.message(), "多门匹配，待用户指定", false);
            StringBuilder sb = new StringBuilder("找到多门匹配的课程，请指定课程编号：\n");
            matches.stream().limit(5).forEach(c -> sb.append("- [").append(c.getCourseCode()).append("] ")
                    .append(c.getCourseName()).append("（").append(c.getCredit()).append("学分）\n"));
            return text(sb.toString(), null);
        }
        CourseView course = matches.get(0);
        List<CourseView> mine = ctx.isStudent() ? enrollmentPort.myEnrolledCourses(ctx.studentId()) : List.of();
        SchedulingAgent.ConflictCheck check = schedulingAgent.check(course, mine);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("intent", "ENROLL");
        data.put("courseId", course.getId());
        data.put("courseName", course.getCourseName());
        data.put("passed", check.passed());
        data.put("conflicts", check.conflicts());
        traceWriter.write(ctx, AgentType.SCHEDULING, ctx.message(),
                check.passed() ? "冲突校验通过" : "冲突：" + String.join("；", check.conflicts()),
                check.passed());
        if (!check.passed()) {
            StringBuilder sb = new StringBuilder("《").append(course.getCourseName()).append("》无法选课：\n");
            check.conflicts().forEach(c -> sb.append("- ").append(c).append("\n"));
            return text(sb.toString(), data);
        }
        history.setPendingEnrollment(ctx.sessionId(), course.getId());
        return text("《" + course.getCourseName() + "》（" + course.getCourseCode()
                + "，" + course.getCredit() + "学分，教师：" + course.getTeacherName()
                + "）通过冲突校验，选课成功后总学分约 " + check.totalCreditsAfter() + "。\n"
                + "回复「确认」即可为你选课；回复其他内容则取消。", data);
    }

    /**
     * 推荐/降级链：候选检索 + 冲突标注 → LLM 流式生成（失败降级为纯文本候选）。
     *
     * @param ctx    对话上下文
     * @param intent 意图（RECOMMEND 或 UNKNOWN）
     * @return 编排输出（token 流）
     */
    private Orchestration recommend(AgentContext ctx, Intent intent) {
        RecommendationAgent.Prepared prepared = recommendationAgent.prepare(ctx);
        if (prepared.recommendations().isEmpty()) {
            return text(prepared.fallbackText(), prepared.data());
        }
        Flux<String> tokens = props.isEnabled()
                ? llmStreamWithFallback(ctx, prepared)
                : Flux.just(prepared.fallbackText());
        return new Orchestration(tokens, () -> prepared.data());
    }

    /**
     * LLM 流式生成 + 双重降级：①错误 → 候选列表纯文本；②GLM 思考吃满 token 导致正文为空
     * （token 分片数为 0）→ 流末尾自动补发候选列表，对话永不空手而归。
     *
     * @param ctx      对话上下文
     * @param prepared 推荐准备结果
     * @return token 流（永不 error、永不为空）
     */
    private Flux<String> llmStreamWithFallback(AgentContext ctx, RecommendationAgent.Prepared prepared) {
        // Flux.defer：本方法返回冷流，计时必须从「订阅时刻」起算（起点在 defer 内取）；
        // received 同样在 defer 内创建，保证多次订阅各自独立
        return Flux.defer(() -> {
            long startNanos = System.nanoTime();
            java.util.concurrent.atomic.AtomicBoolean received =
                    new java.util.concurrent.atomic.AtomicBoolean(false);
            return llm.stream(prepared.systemPrompt(), prepared.userPrompt())
                    .doOnNext(token -> {
                        if (!received.get() && !token.isBlank()) {
                            received.set(true);
                        }
                    })
                    .onErrorResume(e -> {
                        log.warn("[hercules-agent] llm stream failed, fallback to plain list: {}", e.getMessage());
                        // 标记已发内容：避免下方 concat 空正文兜底重复追加
                        received.set(true);
                        return Flux.just(prepared.fallbackText());
                    })
                    // 空正文兜底：GLM thinking 吃满 token 时 content 为空（流正常完成但无 token）
                    .concatWith(Flux.defer(() -> received.get()
                            ? Flux.empty()
                            : Flux.just(prepared.fallbackText())))
                    // 落 trace 时带上真实 LLM 耗时（含 thinking 首包延迟），供论文/排障取证
                    .doOnComplete(() -> traceWriter.write(ctx, AgentType.RECOMMENDATION,
                            ctx.message(), received.get()
                                    ? "(流式推荐，候选 " + prepared.recommendations().size() + " 条)"
                                    : "(LLM 空响应，降级候选列表 " + prepared.recommendations().size() + " 条)",
                            true, (System.nanoTime() - startNanos) / 1_000_000L));
        });
    }

    /**
     * 按线索定位课程：主键 → 精确编码 → 精确名称（多个精确名称匹配视为歧义，返回全部）。
     *
     * @param ref 课程线索
     * @return 匹配课程列表（空 = 未找到）
     */
    private List<CourseView> resolve(RoutingAgent.CourseRef ref) {
        if (ref.id() != null) {
            CourseView course = courseQueryPort.detail(ref.id());
            return course == null ? List.of() : List.of(course);
        }
        String term = ref.code() != null ? ref.code() : ref.name();
        List<CourseView> candidates = courseQueryPort.search(term, 10);
        if (candidates.isEmpty()) {
            return List.of();
        }
        List<CourseView> exact = candidates.stream()
                .filter(c -> (ref.code() != null && ref.code().equalsIgnoreCase(c.getCourseCode()))
                        || (ref.name() != null && ref.name().equals(c.getCourseName())))
                .toList();
        if (!exact.isEmpty()) {
            return exact;
        }
        // 无精确匹配时原样返回候选：唯一则直接进入校验，多个则由用户挑选（enroll 分支处理）
        return candidates;
    }

    /**
     * 构建整段文本形态的编排输出。
     *
     * @param text 文本
     * @param data 元数据，可 null
     * @return 编排输出
     */
    private Orchestration text(String text, Map<String, Object> data) {
        return new Orchestration(Flux.just(text), () -> data == null ? Map.of() : data);
    }
}
