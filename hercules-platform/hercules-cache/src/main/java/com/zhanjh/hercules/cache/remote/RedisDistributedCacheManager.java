package com.zhanjh.hercules.cache.remote;

import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;

/**
 * 基于 StringRedisTemplate(Lettuce) 的 L2 实现：仅使用 GET / SET [EX] / DEL 基础命令。
 *
 * <p>核心机制：底层复用 Spring Data Redis 的 StringRedisTemplate（Lettuce 驱动），
 * 只用 GET、{@code SET key value [EX]}、DEL 三类命令，兼容较旧的 Redis 服务端版本。
 * TTL 三态规则：ttl 为 null、负数或零时执行不带 EX 的 SET（键永不过期），正值时附带过期时间写入；
 * 正常路径由 FixedTTLStrategy 保证传入正值，不会产生永生键。
 *
 * <p>容错约定（审查修复 S3）：本实现自带异常兜底——get 异常返回 null（读路径语义 =
 * 未命中 → 落到 DB 回源）、put/delete 异常静默并记 warn，与 {@link RedisCacheLoadLock}
 * 的容错约定一致；熔断装饰器（ResilientDistributedCacheManager）只负责计数与熔断状态。
 * 因此 <b>circuit-breaker.enabled=false 时 Redis 抖动也不会把接口打成 500</b>，
 * 且 loadThrough 中 remote.put 失败不再连带跳过 L1 回填。
 *
 * <p>装配说明：不再标注 @Component——由 CacheConfig 的 distributedCacheManager Bean
 * 按需创建并包装为熔断装饰器（ResilientDistributedCacheManager，阶段 A+ 高可用加固）。
 *
 * <p>线程安全性：StringRedisTemplate 线程安全，本类无可变状态，可并发调用。
 *
 * @author zhanjh
 * @since 0.0.1
 */
public class RedisDistributedCacheManager implements DistributedCacheManager {

    /** SLF4J 日志：Redis 故障降级留痕（warn 级，故障期可观测）。 */
    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(RedisDistributedCacheManager.class);

    /** Spring Data Redis 字符串模板（Lettuce 驱动），线程安全，仅执行 String 级基础命令。 */
    private final StringRedisTemplate redisTemplate;

    /**
     * 注入 Redis 模板（由 Spring Boot Redis 自动配置提供 Bean；Lettuce 首次使用时才建立连接）。
     *
     * @param redisTemplate StringRedisTemplate 实例，不允许为 null
     */
    public RedisDistributedCacheManager(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    /**
     * 读取实现：GET key；Redis 故障（连接/超时/序列化异常）时降级返回 null 并记 warn。
     *
     * @param key 缓存键，不允许为 null
     * @return 键存在且未过期时返回 JSON 字符串；键不存在/已过期/Redis 故障时返回 null
     */
    @Override
    public String get(String key) {
        try {
            return redisTemplate.opsForValue().get(key);
        } catch (Exception e) {
            // 读路径降级语义 = 未命中 → 上层自然落到 DB 回源；不向上抛（S3）
            log.warn("[hercules-cache] Redis GET failed, degrade to DB fallback (key={}): {}",
                    key, e.getMessage());
            return null;
        }
    }

    /**
     * 写入实现：按 TTL 三态执行 SET——null/负数/零：不带 EX 的 SET（永不过期）；
     * 正值：写入并附带过期时间（SET key value EX，精度由 Spring Data Redis 换算）。
     * Redis 故障时静默跳过并记 warn（下次读经 loader 回源自愈）。
     *
     * @param key   缓存键，不允许为 null
     * @param value JSON 字符串形式的缓存值，不允许为 null
     * @param ttl   过期时长；null 或非正视为不过期
     */
    @Override
    public void put(String key, String value, Duration ttl) {
        try {
            // null/负/零 TTL 走无 EX 的 SET：正常路径由 TTLStrategy 保证正值，永生键仅出现在异常传参下
            if (ttl == null || ttl.isNegative() || ttl.isZero()) {
                redisTemplate.opsForValue().set(key, value);
            } else {
                redisTemplate.opsForValue().set(key, value, ttl);
            }
        } catch (Exception e) {
            // 写失败不阻断调用方（尤其 loadThrough：remote.put 失败不得连带跳过 L1 回填）
            log.warn("[hercules-cache] Redis SET failed, skip (key={}): {}", key, e.getMessage());
        }
    }

    /**
     * 删除实现：DEL key，键不存在时无副作用；Redis 故障时静默跳过并记 warn。
     *
     * @param key 缓存键，不允许为 null
     */
    @Override
    public void delete(String key) {
        try {
            redisTemplate.delete(key);
        } catch (Exception e) {
            // 失效失败残留旧值的最长存活上界 = 剩余 TTL（≤300s），且下一次版本应用会覆盖
            log.warn("[hercules-cache] Redis DEL failed, stale value may survive until TTL (key={}): {}",
                    key, e.getMessage());
        }
    }
}
