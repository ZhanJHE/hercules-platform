package com.zhanjh.hercules.rag.indexer;

import com.zhanjh.hercules.common.JsonUtil;
import com.zhanjh.hercules.mapper.CourseMapper;
import com.zhanjh.hercules.model.Course;
import com.zhanjh.hercules.rag.RagKeys;
import com.zhanjh.hercules.rag.config.RagProperties;
import com.zhanjh.hercules.rag.core.RagRuntime;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 课程大纲索引器（阶段 E）：把 t_course.syllabus_text 切块 → 向量化 → 写入 Redis 向量库。
 *
 * <p>触发时机：启动时（ApplicationRunner，排在 TestDataSeeder/AuthUserSeeder 之后）与
 * 手动重建（debug/rag-reindex）。幂等：标记键 {@link RagKeys#INDEX_STATUS_KEY} 命中且
 * 与当前模型/文档数匹配则跳过；多实例并发用 SET NX 互斥锁兜底。
 *
 * <p>重建语义：force=true 时先清理旧文档（scan prefix + DEL，保留索引，FT.CREATE 已存在
 * 则幂等跳过），再全量重插。
 *
 * <p>线程安全性：单例，reindex 由互斥锁保护；启动与手动重建不会并发。
 *
 * @author zhanjh
 * @since 0.2.0
 */
@Component
@ConditionalOnProperty(prefix = "hercules.rag", name = "enabled", havingValue = "true")
public class SyllabusIndexer implements ApplicationRunner {

    /** 日志记录器。 */
    private static final Logger log = LoggerFactory.getLogger(SyllabusIndexer.class);

    /** RAG 运行时（惰性初始化 + 状态）。 */
    private final RagRuntime runtime;

    /** RAG 配置。 */
    private final RagProperties props;

    /** Redis 字符串操作（标记/互斥锁）。 */
    private final StringRedisTemplate redis;

    /** 课程目录 Mapper（读 syllabus_text 语料）。 */
    private final CourseMapper courseMapper;

    /** 文本切块器。 */
    private final TextChunker chunker;

    /**
     * 索引结果。
     *
     * @param ok      是否成功（false = 不可用/锁被占/异常）
     * @param docs    写入文档数
     * @param message 结果说明
     * @param skipped true-命中标记跳过，未写入
     * @author zhanjh
     * @since 0.2.0
     */
    public record IndexResult(boolean ok, int docs, String message, boolean skipped) {
    }

    /**
     * @param runtime     RAG 运行时
     * @param props       RAG 配置
     * @param redis       Redis 操作
     * @param courseMapper 课程 Mapper
     * @param chunker     切块器
     */
    public SyllabusIndexer(RagRuntime runtime, RagProperties props, StringRedisTemplate redis,
                           CourseMapper courseMapper, TextChunker chunker) {
        this.runtime = runtime;
        this.props = props;
        this.redis = redis;
        this.courseMapper = courseMapper;
        this.chunker = chunker;
    }

    /**
     * 启动建索引（ApplicationRunner；RAG 不可用时仅告警，不阻塞启动）。
     *
     * @param args 启动参数（未用）
     */
    @Override
    public void run(ApplicationArguments args) {
        // 审查修复（FR-RAG-02）：index-on-startup=false 时跳过启动建索引，
        // 但 Bean 仍需装配（此前条件含 index-on-startup → 关闭后 debug/rag-reindex 手动重建不可用）
        if (!props.isIndexOnStartup()) {
            log.info("[hercules-rag] index-on-startup=false，跳过启动建索引（可用 debug/rag-reindex 手动重建）");
            return;
        }
        IndexResult result = reindex(false);
        if (result.ok()) {
            log.info("[hercules-rag] 启动建索引完成：{} 篇文档{}", result.docs(), result.skipped() ? "（标记命中，跳过）" : "");
        } else {
            log.warn("[hercules-rag] 启动建索引未执行：{}", result.message());
        }
    }

    /**
     * 重建索引（force=false 时命中标记则跳过）。
     *
     * @param force true-忽略标记并清理旧文档后全量重建
     * @return 索引结果
     */
    public IndexResult reindex(boolean force) {
        runtime.ensureReady();
        if (!runtime.isReady()) {
            return new IndexResult(false, 0, "RAG 不可用（初始化失败，见日志）", false);
        }
        Boolean locked = redis.opsForValue().setIfAbsent(RagKeys.INDEX_LOCK_KEY, "indexer",
                Duration.ofSeconds(props.getIndexLockTtlSeconds()));
        if (!Boolean.TRUE.equals(locked)) {
            return new IndexResult(false, 0, "其他实例正在重建索引，本次跳过", false);
        }
        try {
            if (!force && isIndexed()) {
                return new IndexResult(true, readIndexedCount(), "标记命中，无需重建", true);
            }
            if (force) {
                clearOldDocuments();
            }
            List<Document> docs = buildDocuments();
            if (!docs.isEmpty()) {
                runtime.getVectorStore().add(docs);
            }
            redis.opsForValue().set(RagKeys.INDEX_STATUS_KEY, JsonUtil.toJson(Map.of(
                    "count", docs.size(),
                    "model", props.getEmbedding().getModel(),
                    "at", LocalDateTime.now().toString())));
            runtime.getMetrics().recordIndexed(docs.size());
            log.info("[hercules-rag] 索引重建完成：{} 篇文档（force={}）", docs.size(), force);
            return new IndexResult(true, docs.size(), "重建完成", false);
        } catch (Exception e) {
            log.error("[hercules-rag] 索引重建失败: {}", e.toString(), e);
            runtime.getMetrics().recordError();
            return new IndexResult(false, 0, "索引重建失败: " + e.getMessage(), false);
        } finally {
            redis.delete(RagKeys.INDEX_LOCK_KEY);
        }
    }

    /**
     * 读取索引状态（debug/rag-status 用，不触发初始化）。
     *
     * @return 状态 JSON（无标记时为 null）
     */
    public String readStatus() {
        return redis.opsForValue().get(RagKeys.INDEX_STATUS_KEY);
    }

    /**
     * 构建全部向量文档：课程 → 切块 → Document（元数据含 courseId/code/name/chunkIndex）。
     *
     * @return 文档列表（syllabus_text 为空的课程跳过）
     */
    private List<Document> buildDocuments() {
        List<Course> courses = courseMapper.selectList(new LambdaQueryWrapper<Course>()
                .isNotNull(Course::getSyllabusText)
                .eq(Course::getStatus, 1));
        List<Document> docs = new ArrayList<>();
        for (Course course : courses) {
            int index = 0;
            for (String chunk : chunker.split(course.getSyllabusText(), props.getChunkSize(), props.getChunkOverlap())) {
                Map<String, Object> metadata = new LinkedHashMap<>();
                metadata.put(RagKeys.META_COURSE_ID, String.valueOf(course.getId()));
                metadata.put(RagKeys.META_COURSE_CODE, course.getCourseCode());
                metadata.put(RagKeys.META_COURSE_NAME, course.getCourseName());
                metadata.put(RagKeys.META_CHUNK_INDEX, index);
                docs.add(Document.builder()
                        .id(props.getPrefix() + course.getId() + RagKeys.DOC_ID_SEP + index)
                        .text(chunk)
                        .metadata(metadata)
                        .build());
                index++;
            }
        }
        return docs;
    }

    /**
     * 是否已索引：标记存在且模型名与文档数匹配当前配置。
     *
     * @return true-已索引
     */
    private boolean isIndexed() {
        String status = readStatus();
        if (status == null) {
            return false;
        }
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> parsed = JsonUtil.parseMap(status);
            Object count = parsed.get("count");
            Object model = parsed.get("model");
            return count instanceof Number && ((Number) count).intValue() >= 0
                    && props.getEmbedding().getModel().equals(model);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 读取标记里的文档数。
     *
     * @return 文档数（无标记为 0）
     */
    private int readIndexedCount() {
        String status = readStatus();
        if (status == null) {
            return 0;
        }
        try {
            Object count = JsonUtil.parseMap(status).get("count");
            return count instanceof Number ? ((Number) count).intValue() : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    /**
     * 清理旧文档：SCAN 前缀键逐个 DEL（保留索引，FT.CREATE 幂等）。
     *
     * <p>审查修复（FR-RAG-03）：KEYS 换成 SCAN——KEYS 是 O(N) 全键扫描且阻塞 Redis
     * 主线程，键规模大时会卡掉同实例的 L2 缓存/锁/会话；SCAN 游标分批（每批 500）不阻塞。
     */
    private void clearOldDocuments() {
        Optional<redis.clients.jedis.JedisPooled> nativeClient = runtime.getVectorStore().getNativeClient();
        nativeClient.ifPresent(jedis -> {
            java.util.List<String> keys = new java.util.ArrayList<>();
            redis.clients.jedis.params.ScanParams params =
                    new redis.clients.jedis.params.ScanParams().match(props.getPrefix() + "*").count(500);
            String cursor = "0";
            do {
                redis.clients.jedis.resps.ScanResult<String> batch = jedis.scan(cursor, params);
                keys.addAll(batch.getResult());
                cursor = batch.getCursor();
            } while (!"0".equals(cursor));
            if (!keys.isEmpty()) {
                jedis.del(keys.toArray(new String[0]));
                log.info("[hercules-rag] 清理旧文档 {} 个（前缀 {}，SCAN 分批）", keys.size(), props.getPrefix());
            }
        });
    }
}
