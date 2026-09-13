package com.zhanjh.hercules.auth;

import com.zhanjh.hercules.common.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 登录失败限流器（审查修复 FR-AUTH-02：暴力破解防线）。
 *
 * <p>机制（Redis 计数器，键按用户名隔离）：
 * <ul>
 *   <li>{@code auth:fail:{username}} —— 失败计数（INCR + EX 窗口），达到
 *       {@code maxLoginFailures}（默认 5）次触发锁定并清零计数；</li>
 *   <li>{@code auth:lock:{username}} —— 锁标记（SET EX {@code loginLockTtl}，默认 10 分钟），
 *       锁定期间拒绝登录（HTTP 429）。</li>
 * </ul>
 *
 * <p>故障语义：Redis 不可用时<b>fail-open</b>（放行 + warn）——登录可用性优先于
 * 防爆破（与缓存读路径一致）；锁定检查为 429 而非 401，避免与「密码错误」混淆
 * 且不泄露账号是否存在。
 *
 * <p>附带防用户名枚举：{@link #DUMMY_PASSWORD_HASH} 供 AuthController 在用户不存在时
 * 也执行一次 BCrypt 比对，抹平「用户存在/不存在」的响应时间差。
 *
 * <p>线程安全性：无实例可变状态（配置 final），Redis INCR 原子，可并发调用。
 *
 * @author zhanjh
 * @since 0.2.0
 */
@Component
public class LoginRateLimiter {

    private static final Logger log = LoggerFactory.getLogger(LoginRateLimiter.class);

    /** 失败计数键前缀（EX = 计数窗口，与锁定窗口一致）。 */
    private static final String FAIL_PREFIX = "auth:fail:";

    /** 锁定键前缀（EX = 锁定窗口）。 */
    private static final String LOCK_PREFIX = "auth:lock:";

    /**
     * 占位 BCrypt 密文：用户不存在时也执行一次 matches()（耗时与真实比对一致），
     * 抹平响应时间差，防基于时间的用户名枚举。密文内容无安全意义（不参与任何验证）。
     */
    public static final String DUMMY_PASSWORD_HASH =
            "$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy";

    private final StringRedisTemplate redisTemplate;
    /** 失败次数阈值（达到即锁定）。 */
    private final int maxFailures;
    /** 锁定时长（同时也是失败计数窗口）。 */
    private final Duration lockTtl;

    public LoginRateLimiter(StringRedisTemplate redisTemplate, AuthProperties props) {
        this.redisTemplate = redisTemplate;
        this.maxFailures = props.getMaxLoginFailures();
        this.lockTtl = props.getLoginLockTtl();
    }

    /**
     * 登录前检查：当前用户是否处于锁定状态。
     *
     * @param username 登录名
     * @throws BusinessException code=429 锁定期间拒绝登录
     */
    public void checkNotLocked(String username) {
        boolean locked;
        try {
            locked = Boolean.TRUE.equals(redisTemplate.hasKey(LOCK_PREFIX + username));
        } catch (Exception e) {
            // fail-open：Redis 不可用不阻断登录（可用性优先），故障期防爆破由运维兜底
            log.warn("[hercules-auth] login lock check failed (fail-open), username={}", username, e);
            return;
        }
        if (locked) {
            throw new BusinessException(429, "尝试次数过多，账号已临时锁定，请 " + lockTtl.toMinutes() + " 分钟后再试");
        }
    }

    /**
     * 记录一次失败：计数 +1；达到阈值时写入锁标记并清零计数（锁到期后重新计数）。
     *
     * @param username 登录名
     */
    public void recordFailure(String username) {
        try {
            Long count = redisTemplate.opsForValue().increment(FAIL_PREFIX + username);
            if (count != null && count == 1L) {
                redisTemplate.expire(FAIL_PREFIX + username, lockTtl);
            }
            if (count != null && count >= maxFailures) {
                redisTemplate.opsForValue().set(LOCK_PREFIX + username, "1", lockTtl);
                redisTemplate.delete(FAIL_PREFIX + username);
                log.warn("[hercules-auth] login locked due to repeated failures, username={} ({} fails, lock {} min)",
                        username, maxFailures, lockTtl.toMinutes());
            }
        } catch (Exception e) {
            // fail-open：计数失败不影响登录流程本身
            log.warn("[hercules-auth] login failure counter failed (fail-open), username={}", username, e);
        }
    }

    /**
     * 登录成功后清除失败计数（恢复初始状态）。
     *
     * @param username 登录名
     */
    public void reset(String username) {
        try {
            redisTemplate.delete(FAIL_PREFIX + username);
        } catch (Exception e) {
            log.warn("[hercules-auth] login failure counter reset failed, username={}", username, e);
        }
    }
}
