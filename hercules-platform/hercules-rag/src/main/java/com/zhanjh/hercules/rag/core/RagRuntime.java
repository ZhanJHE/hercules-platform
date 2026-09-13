package com.zhanjh.hercules.rag.core;

import com.zhanjh.hercules.rag.config.RagProperties;
import com.zhanjh.hercules.rag.support.RagMetrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.MetadataMode;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.transformers.TransformersEmbeddingModel;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.redis.RedisVectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.data.redis.RedisProperties;
import org.springframework.core.io.FileSystemResource;
import org.springframework.stereotype.Component;
import redis.clients.jedis.DefaultJedisClientConfig;
import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.JedisClientConfig;
import redis.clients.jedis.JedisPooled;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * RAG 运行时（阶段 E）：本地 embedding 与 Redis 向量库的<b>惰性初始化</b>与状态管理。
 *
 * <p>设计动机：RAG 的中间件依赖（ONNX 模型文件、RediSearch）在本机直装模式不可用，
 * 且模型加载不应阻塞应用启动。故本类把 TransformersEmbeddingModel 加载、
 * RedisVectorStore 构建（含 FT.CREATE 索引）推迟到首次索引/检索时执行，
 * 任一环节失败即进入 {@link Status#UNAVAILABLE}，检索侧返回空——对话链路永不降级为空。
 *
 * <p>状态机：DISABLED（默认）→ INITIALIZING → READY / UNAVAILABLE；
 * UNAVAILABLE 并非终态——按 hercules.rag.retry-cooldown（默认 30s）冷却后自动重试
 * （审查修复 FR-RAG-01：服务端故障恢复后无需重启应用即可自愈）。
 *
 * <p>线程安全性：ensureReady 同步；READY 后 embedding/向量库均为线程安全组件。
 *
 * @author zhanjh
 * @since 0.2.0
 */
@Component
@ConditionalOnProperty(prefix = "hercules.rag", name = "enabled", havingValue = "true")
public class RagRuntime {

    /** 日志记录器。 */
    private static final Logger log = LoggerFactory.getLogger(RagRuntime.class);

    /** ONNX tokenizer 文件名（bge-small-zh-v1.5 仓库提供 tokenizer.json）。 */
    private static final String TOKENIZER_FILE = "tokenizer.json";

    /** ONNX 模型文件名（bge-small-zh-v1.5 仓库提供 model.onnx / model_quantized.onnx）。 */
    private static final String MODEL_FILE = "model.onnx";

    /** 运行时状态。 */
    public enum Status {
        /** 未初始化（默认/首次调用前）。 */
        DISABLED,
        /** 初始化中（同步执行，短暂）。 */
        INITIALIZING,
        /** 就绪，可索引与检索。 */
        READY,
        /** 初始化失败（模型缺失/无 RediSearch 等），检索降级为空。 */
        UNAVAILABLE
    }

    /** RAG 配置。 */
    private final RagProperties props;

    /** Spring Boot Redis 连接属性（spring.data.redis.*）。 */
    private final RedisProperties redisProps;

    /** 监控指标。 */
    private final RagMetrics metrics;

    /** 工作目录（user.dir），用于解析相对模型目录。 */
    private final Path userDir;

    /** 当前状态。 */
    private volatile Status status = Status.DISABLED;

    /** UNAVAILABLE 后允许下次重试的最早时刻（毫秒时间戳，冷却期内直接跳过）。 */
    private volatile long nextRetryAtMillis = 0;

    /** 就绪后的 embedding 模型（仅 READY 时非空）。 */
    private volatile EmbeddingModel embeddingModel;

    /** 就绪后的向量库（仅 READY 时非空）。 */
    private volatile VectorStore vectorStore;

    /**
     * @param props      RAG 配置
     * @param redisProps Redis 连接属性
     * @param metrics    指标
     * @param userDir    工作目录（Spring 注入 user.dir）
     */
    public RagRuntime(RagProperties props, RedisProperties redisProps, RagMetrics metrics,
                      @Value("${user.dir}") String userDir) {
        this.props = props;
        this.redisProps = redisProps;
        this.metrics = metrics;
        this.userDir = Path.of(userDir);
    }

    /**
     * 确保就绪：首次调用时惰性初始化；失败进入 UNAVAILABLE（按冷却间隔自动重试）。
     *
     * <p>审查修复（FR-RAG-01）：UNAVAILABLE 不再是终态——冷却期（hercules.rag.retry-cooldown，
     * 默认 30s）后下次调用重新尝试初始化，服务端故障（RediSearch 未就绪/模型文件未挂载）
     * 恢复后无需重启应用即可自愈；冷却期内直接返回避免频繁重建（同步锁 + 幂等模型加载成本高）。
     */
    public synchronized void ensureReady() {
        if (status == Status.READY) {
            return;
        }
        if (status == Status.UNAVAILABLE && System.currentTimeMillis() < nextRetryAtMillis) {
            // 冷却期内跳过：避免每次检索都触发一次昂贵的失败初始化
            return;
        }
        status = Status.INITIALIZING;
        try {
            EmbeddingModel model = buildEmbeddingModel();
            JedisPooled jedis = buildJedisPooled();
            RedisVectorStore store = RedisVectorStore.builder(jedis, model)
                    .indexName(props.getIndexName())
                    .prefix(props.getPrefix())
                    .metadataFields(
                            RedisVectorStore.MetadataField.tag(com.zhanjh.hercules.rag.RagKeys.META_COURSE_ID),
                            RedisVectorStore.MetadataField.tag(com.zhanjh.hercules.rag.RagKeys.META_COURSE_CODE),
                            RedisVectorStore.MetadataField.tag(com.zhanjh.hercules.rag.RagKeys.META_COURSE_NAME),
                            RedisVectorStore.MetadataField.numeric(com.zhanjh.hercules.rag.RagKeys.META_CHUNK_INDEX))
                    .initializeSchema(true)
                    .build();
            // 显式建索引（FT.CREATE）：索引已存在时幂等跳过；普通 Redis 无 RediSearch 在此抛错 → UNAVAILABLE
            store.afterPropertiesSet();
            if (model.dimensions() != props.getEmbedding().getDimensions()) {
                log.warn("[hercules-rag] embedding 实际维度 {} 与配置 {} 不一致（索引按实际维度创建），"
                        + "请核对 hercules.rag.embedding.dimensions",
                        model.dimensions(), props.getEmbedding().getDimensions());
            }
            this.embeddingModel = model;
            this.vectorStore = store;
            status = Status.READY;
            log.info("[hercules-rag] 就绪：index={} prefix={} dims={}",
                    props.getIndexName(), props.getPrefix(), model.dimensions());
        } catch (Exception e) {
            log.warn("[hercules-rag] 初始化失败，RAG 降级为不可用（检索返回空，对话不受影响），{} 秒后自动重试",
                    props.getRetryCooldown().toSeconds(), e);
            this.embeddingModel = null;
            this.vectorStore = null;
            status = Status.UNAVAILABLE;
            nextRetryAtMillis = System.currentTimeMillis() + props.getRetryCooldown().toMillis();
        }
    }

    /**
     * 构建本地 ONNX embedding 模型（tokenizer/model 指向本地文件，零网络调用）。
     *
     * @return 就绪的 embedding 模型
     * @throws Exception 模型文件缺失或加载失败
     */
    private EmbeddingModel buildEmbeddingModel() throws Exception {
        Path dir = resolveModelDir();
        Path tokenizer = dir.resolve(TOKENIZER_FILE);
        Path model = dir.resolve(MODEL_FILE);
        if (!Files.isRegularFile(tokenizer) || !Files.isRegularFile(model)) {
            throw new IllegalStateException("ONNX 模型文件缺失，请按《环境配置与部署.md》放置: "
                    + tokenizer + " / " + model);
        }
        TransformersEmbeddingModel embeddingModel =
                new TransformersEmbeddingModel(MetadataMode.NONE, io.micrometer.observation.ObservationRegistry.NOOP);
        embeddingModel.setTokenizerResource(new FileSystemResource(tokenizer.toFile()));
        embeddingModel.setModelResource(new FileSystemResource(model.toFile()));
        embeddingModel.setGpuDeviceId(-1);
        embeddingModel.afterPropertiesSet();
        return embeddingModel;
    }

    /**
     * 构建 Jedis 连接池（读 spring.data.redis.* 属性；惰性建连）。
     * <p>jedis 钉 5.2.0（与 spring-ai-redis-store 1.0.6 对齐），配置用 DefaultJedisClientConfig.builder。
     *
     * @return 连接池
     */
    private JedisPooled buildJedisPooled() {
        JedisClientConfig config = DefaultJedisClientConfig.builder()
                .connectionTimeoutMillis((int) redisProps.getTimeout().toMillis())
                .socketTimeoutMillis((int) redisProps.getTimeout().toMillis())
                .password(redisProps.getPassword())
                .database(redisProps.getDatabase())
                .build();
        return new JedisPooled(new HostAndPort(redisProps.getHost(), redisProps.getPort()), config);
    }

    /**
     * 解析模型目录：相对路径按 user.dir 解析。
     *
     * @return 目录绝对路径
     */
    private Path resolveModelDir() {
        Path dir = Path.of(props.getEmbedding().getOnnxModelDir());
        return dir.isAbsolute() ? dir : userDir.resolve(dir);
    }

    /**
     * 当前状态。
     *
     * @return 状态
     */
    public Status getStatus() {
        return status;
    }

    /**
     * 是否就绪（可索引/检索）。
     *
     * @return true-就绪
     */
    public boolean isReady() {
        return status == Status.READY;
    }

    /**
     * 就绪后的 embedding 模型（未就绪为 null）。
     *
     * @return 模型
     */
    public EmbeddingModel getEmbeddingModel() {
        return embeddingModel;
    }

    /**
     * 就绪后的向量库（未就绪为 null）。
     *
     * @return 向量库
     */
    public VectorStore getVectorStore() {
        return vectorStore;
    }

    /**
     * 指标（索引器/检索器共用）。
     *
     * @return 指标
     */
    public RagMetrics getMetrics() {
        return metrics;
    }
}
