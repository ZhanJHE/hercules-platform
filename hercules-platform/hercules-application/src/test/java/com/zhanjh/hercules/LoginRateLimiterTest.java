package com.zhanjh.hercules;

import com.zhanjh.hercules.auth.AuthProperties;
import com.zhanjh.hercules.auth.LoginRateLimiter;
import com.zhanjh.hercules.common.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 登录限流器单元测试（审查加固 FR-AUTH-02）：锁定拒绝、失败计数触发锁定、Redis 故障 fail-open。
 *
 * @author zhanjh
 * @since 0.2.0
 */
@ExtendWith(MockitoExtension.class)
class LoginRateLimiterTest {

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOps;

    private LoginRateLimiter limiter;

    @BeforeEach
    void setUp() {
        AuthProperties props = new AuthProperties();
        limiter = new LoginRateLimiter(redisTemplate, props);
    }

    /**
     * 验证点：锁定键存在 → 拒绝登录（429 BusinessException）。
     */
    @Test
    void lockedUserIsRejected() {
        when(redisTemplate.hasKey("auth:lock:st001")).thenReturn(true);

        assertThatThrownBy(() -> limiter.checkNotLocked("st001"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("尝试次数过多");
    }

    /**
     * 验证点：失败计数达到阈值（5）→ 写入锁标记（10 分钟）并清零计数。
     */
    @Test
    void failuresReachingThresholdTriggerLock() {
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.increment("auth:fail:st001")).thenReturn(5L);

        limiter.recordFailure("st001");

        verify(valueOps).set("auth:lock:st001", "1", Duration.ofMinutes(10));
        verify(redisTemplate).delete("auth:fail:st001");
    }

    /**
     * 验证点：首次失败设置计数窗口（EX），未达阈值不写锁。
     */
    @Test
    void firstFailureSetsWindowExpiryOnly() {
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.increment("auth:fail:st001")).thenReturn(1L);

        limiter.recordFailure("st001");

        verify(redisTemplate).expire("auth:fail:st001", Duration.ofMinutes(10));
        org.mockito.Mockito.verify(valueOps, org.mockito.Mockito.never())
                .set(org.mockito.ArgumentMatchers.eq("auth:lock:st001"), anyString(), org.mockito.ArgumentMatchers.any());
    }

    /**
     * 验证点：未达阈值只计数，不写锁。
     */
    @Test
    void failuresBelowThresholdOnlyCount() {
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.increment("auth:fail:st001")).thenReturn(3L);

        limiter.recordFailure("st001");

        // 未达阈值：不写锁、不清计数、不设窗口（窗口在首次失败时已设）
        org.mockito.Mockito.verify(valueOps, org.mockito.Mockito.never())
                .set(org.mockito.ArgumentMatchers.eq("auth:lock:st001"), anyString(), org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.verify(redisTemplate, org.mockito.Mockito.never()).delete("auth:fail:st001");
    }

    /**
     * 验证点：Redis 故障 → fail-open（锁定检查与失败计数都不抛异常、不阻断登录）。
     */
    @Test
    void redisFailureFailsOpen() {
        when(redisTemplate.hasKey(anyString())).thenThrow(new RuntimeException("redis down"));
        assertThatCode(() -> limiter.checkNotLocked("st001")).doesNotThrowAnyException();

        when(redisTemplate.opsForValue()).thenThrow(new RuntimeException("redis down"));
        assertThatCode(() -> limiter.recordFailure("st001")).doesNotThrowAnyException();
        assertThatCode(() -> limiter.reset("st001")).doesNotThrowAnyException();
    }
}
