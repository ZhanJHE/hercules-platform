package com.zhanjh.hercules.rag.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * RAG 检索配置项（前缀 hercules.rag，阶段 E）。
 *
 * <p>承载 RAG 的开关、检索参数、切块参数、Redis 索引参数与本地 ONNX embedding 参数。
 * setter 即校验：非法值拒绝启动（与 AgentProperties 同风格）。
 *
 * <p>默认关闭（{@code hercules.rag.enabled=false}）：本机直装模式是普通 Redis
 * （无 RediSearch），RAG 仅容器形态（redis-stack）开启；关闭时整个 RAG 链路不装配。
 *
 * @author zhanjh
 * @since 0.2.0
 */
@ConfigurationProperties(prefix = "hercules.rag")
public class RagProperties {

    /** 总开关：false 时 RAG 链路（索引/检索）不装配，推荐智能体行为与未接入 RAG 时一致。 */
    private boolean enabled = false;

    /** 启动时建索引（需 enabled）：false 时仅手动重建（debug/rag-reindex）可用。 */
    private boolean indexOnStartup = true;

    /** 每次检索返回的片段数上限。 */
    private int topK = 5;

    /** 相似度阈值 [0,1]，低于阈值的片段不返回。 */
    private double minScore = 0.4;

    /** 切块大小（字符数）：大纲 ≤ 块长时整体一块。 */
    private int chunkSize = 256;

    /** 相邻块重叠（字符数），须 < chunkSize。 */
    private int chunkOverlap = 32;

    /** RediSearch 向量索引名（FT.CREATE / FT.SEARCH 用）。 */
    private String indexName = "hercules-course-syllabus";

    /** 向量文档 Redis 键前缀（与缓存键 course:* / catalog:* 无冲突）。 */
    private String prefix = "rag:course:";

    /** 建索引互斥锁 TTL 秒数（SET NX，防多实例并发重建）。 */
    private long indexLockTtlSeconds = 300;

    /**
     * UNAVAILABLE 后的重试冷却（hercules.rag.retry-cooldown），默认 30s。
     *
     * <p>审查修复（FR-RAG-01）：RAG 初始化失败后按此间隔自动重试——服务端故障
     * （RediSearch 未就绪/模型文件未挂载）恢复后无需重启应用即可自愈，而非永久降级。
     */
    private Duration retryCooldown = Duration.ofSeconds(30);

    /** 本地 ONNX embedding 参数。 */
    private Embedding embedding = new Embedding();

    /**
     * 本地 ONNX embedding 参数（bge-small-zh-v1.5）。
     *
     * @author zhanjh
     * @since 0.2.0
     */
    public static class Embedding {

        /** 模型名（bge-small-zh-v1.5），写入索引标记与日志。 */
        private String model = "bge-small-zh-v1.5";

        /** 向量维度（bge-small-zh-v1.5 = 512）。索引按此维度创建，改维度需先 DROP INDEX。 */
        private int dimensions = 512;

        /** ONNX 模型文件目录（相对 user.dir 或绝对路径，须含 tokenizer.json 与 model.onnx）。 */
        private String onnxModelDir = "hercules-rag/models";

        /** bge v1.5 查询指令前缀：检索侧 query 先拼此前缀再向量化，文档侧不加。置空可关闭。 */
        private String queryInstruction = "为这个句子生成表示以用于检索相关文章：";

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            if (model == null || model.isBlank()) {
                throw new IllegalArgumentException("hercules.rag.embedding.model 不允许为空白");
            }
            this.model = model;
        }

        public int getDimensions() {
            return dimensions;
        }

        public void setDimensions(int dimensions) {
            if (dimensions < 1) {
                throw new IllegalArgumentException("hercules.rag.embedding.dimensions 必须 >= 1，实际值: " + dimensions);
            }
            this.dimensions = dimensions;
        }

        public String getOnnxModelDir() {
            return onnxModelDir;
        }

        public void setOnnxModelDir(String onnxModelDir) {
            if (onnxModelDir == null || onnxModelDir.isBlank()) {
                throw new IllegalArgumentException("hercules.rag.embedding.onnx-model-dir 不允许为空白");
            }
            this.onnxModelDir = onnxModelDir;
        }

        public String getQueryInstruction() {
            return queryInstruction;
        }

        public void setQueryInstruction(String queryInstruction) {
            this.queryInstruction = queryInstruction == null ? "" : queryInstruction;
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isIndexOnStartup() {
        return indexOnStartup;
    }

    public void setIndexOnStartup(boolean indexOnStartup) {
        this.indexOnStartup = indexOnStartup;
    }

    public int getTopK() {
        return topK;
    }

    public void setTopK(int topK) {
        if (topK < 1) {
            throw new IllegalArgumentException("hercules.rag.top-k 必须 >= 1，实际值: " + topK);
        }
        this.topK = topK;
    }

    public double getMinScore() {
        return minScore;
    }

    public void setMinScore(double minScore) {
        if (minScore < 0 || minScore > 1) {
            throw new IllegalArgumentException("hercules.rag.min-score 必须在 [0,1]，实际值: " + minScore);
        }
        this.minScore = minScore;
    }

    public int getChunkSize() {
        return chunkSize;
    }

    public void setChunkSize(int chunkSize) {
        if (chunkSize < 1) {
            throw new IllegalArgumentException("hercules.rag.chunk-size 必须 >= 1，实际值: " + chunkSize);
        }
        this.chunkSize = chunkSize;
    }

    public int getChunkOverlap() {
        return chunkOverlap;
    }

    public void setChunkOverlap(int chunkOverlap) {
        if (chunkOverlap < 0) {
            throw new IllegalArgumentException("hercules.rag.chunk-overlap 必须 >= 0，实际值: " + chunkOverlap);
        }
        this.chunkOverlap = chunkOverlap;
    }

    public String getIndexName() {
        return indexName;
    }

    public void setIndexName(String indexName) {
        if (indexName == null || indexName.isBlank()) {
            throw new IllegalArgumentException("hercules.rag.index-name 不允许为空白");
        }
        this.indexName = indexName;
    }

    public String getPrefix() {
        return prefix;
    }

    public void setPrefix(String prefix) {
        if (prefix == null || prefix.isBlank()) {
            throw new IllegalArgumentException("hercules.rag.prefix 不允许为空白");
        }
        this.prefix = prefix;
    }

    public long getIndexLockTtlSeconds() {
        return indexLockTtlSeconds;
    }

    public void setIndexLockTtlSeconds(long indexLockTtlSeconds) {
        if (indexLockTtlSeconds < 1) {
            throw new IllegalArgumentException("hercules.rag.index-lock-ttl-seconds 必须 >= 1，实际值: " + indexLockTtlSeconds);
        }
        this.indexLockTtlSeconds = indexLockTtlSeconds;
    }

    public Duration getRetryCooldown() {
        return retryCooldown;
    }

    public void setRetryCooldown(Duration retryCooldown) {
        if (retryCooldown == null || retryCooldown.isNegative()) {
            throw new IllegalArgumentException("hercules.rag.retry-cooldown 不允许为负，实际值: " + retryCooldown);
        }
        this.retryCooldown = retryCooldown;
    }

    public Embedding getEmbedding() {
        return embedding;
    }

    public void setEmbedding(Embedding embedding) {
        this.embedding = embedding;
    }
}
