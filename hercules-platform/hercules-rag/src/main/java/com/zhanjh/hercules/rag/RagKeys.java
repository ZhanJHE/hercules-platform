package com.zhanjh.hercules.rag;

/**
 * RAG 专用 Redis 键与常量（阶段 E）。
 *
 * <p>向量文档键（前缀 rag:course:）由 {@link com.zhanjh.hercules.rag.config.RagProperties#getPrefix()}
 * 配置；本类只放索引治理键。与缓存键（common.CacheKeys 的 course:* / catalog:* 等）命名空间分离。
 *
 * @author zhanjh
 * @since 0.2.0
 */
public final class RagKeys {

    /** 建索引状态标记键：值 JSON {"count":N,"model":"...","at":"..."}，命中且匹配则跳过重建。 */
    public static final String INDEX_STATUS_KEY = "rag:index:status";

    /** 建索引互斥锁键（SET NX + TTL），防多实例并发重建。 */
    public static final String INDEX_LOCK_KEY = "rag:index:lock";

    /** 向量文档 id 分隔符：rag:course:{courseId}:{chunkIndex}。 */
    public static final String DOC_ID_SEP = ":";

    /** 文档元数据键名（写入 RediSearch 索引的 TAG/NUMERIC 字段）。 */
    public static final String META_COURSE_ID = "courseId";
    public static final String META_COURSE_CODE = "courseCode";
    public static final String META_COURSE_NAME = "courseName";
    public static final String META_CHUNK_INDEX = "chunkIndex";

    private RagKeys() {
    }
}
