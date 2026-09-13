package com.zhanjh.hercules.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * 认证配置（hercules.auth.*）。
 *
 * <p>secret 来自 application-local.yml（gitignore），HS256 要求 UTF-8 编码后 ≥ 32 字节
 * （256 位），由 JwtUtil 构造时校验，不满足直接拒绝启动。
 *
 * @author zhanjh
 * @since 0.0.1
 */
@ConfigurationProperties(prefix = "hercules.auth")
public class AuthProperties {

    /** JWT 签名密钥（≥32 字节）；生产环境必须替换且 gitignore。 */
    private String secret;

    /** Access Token 有效期，默认 30 分钟。 */
    private Duration accessTtl = Duration.ofMinutes(30);

    /** Refresh Token 有效期，默认 7 天。 */
    private Duration refreshTtl = Duration.ofDays(7);

    /**
     * 登录失败次数阈值（hercules.auth.max-login-failures），默认 5：
     * 窗口内失败达到该次数即锁定（审查修复 FR-AUTH-02）。
     */
    private int maxLoginFailures = 5;

    /**
     * 登录锁定时长 / 失败计数窗口（hercules.auth.login-lock-ttl），默认 10 分钟。
     */
    private Duration loginLockTtl = Duration.ofMinutes(10);

    /**
     * 演示账号播种开关（hercules.auth.seed-demo-accounts），默认 true（matchIfMissing）：
     * 生产环境显式置 false 关闭 admin/st001~stN 种子账号（审查修复 FR-AUTH-03）。
     */
    private boolean seedDemoAccounts = true;

    public String getSecret() {
        return secret;
    }

    public void setSecret(String secret) {
        this.secret = secret;
    }

    /**
     * 读取 Access Token 有效期。
     *
     * @return 当前值（hercules.auth.access-ttl），默认 30m
     */
    public Duration getAccessTtl() {
        return accessTtl;
    }

    /**
     * 设置 Access Token 有效期（Spring 绑定入口）。
     *
     * @param accessTtl 有效期，须为正值
     */
    public void setAccessTtl(Duration accessTtl) {
        this.accessTtl = accessTtl;
    }

    /**
     * 读取 Refresh Token 有效期。
     *
     * @return 当前值（hercules.auth.refresh-ttl），默认 7d
     */
    public Duration getRefreshTtl() {
        return refreshTtl;
    }

    /**
     * 设置 Refresh Token 有效期（Spring 绑定入口）。
     *
     * @param refreshTtl 有效期，须为正值
     */
    public void setRefreshTtl(Duration refreshTtl) {
        this.refreshTtl = refreshTtl;
    }

    /**
     * 读取登录失败次数阈值。
     *
     * @return 当前值（hercules.auth.max-login-failures），默认 5
     */
    public int getMaxLoginFailures() {
        return maxLoginFailures;
    }

    /**
     * 设置登录失败次数阈值（Spring 绑定入口）。
     *
     * @param maxLoginFailures 阈值，须 ≥ 1
     */
    public void setMaxLoginFailures(int maxLoginFailures) {
        if (maxLoginFailures < 1) {
            throw new IllegalArgumentException("hercules.auth.max-login-failures 必须 >= 1，实际值: " + maxLoginFailures);
        }
        this.maxLoginFailures = maxLoginFailures;
    }

    /**
     * 读取登录锁定时长 / 失败计数窗口。
     *
     * @return 当前值（hercules.auth.login-lock-ttl），默认 10 分钟
     */
    public Duration getLoginLockTtl() {
        return loginLockTtl;
    }

    /**
     * 设置登录锁定时长（Spring 绑定入口）。
     *
     * @param loginLockTtl 时长，须为正值
     */
    public void setLoginLockTtl(Duration loginLockTtl) {
        if (loginLockTtl == null || loginLockTtl.isZero() || loginLockTtl.isNegative()) {
            throw new IllegalArgumentException("hercules.auth.login-lock-ttl 必须为正，实际值: " + loginLockTtl);
        }
        this.loginLockTtl = loginLockTtl;
    }

    /**
     * 读取演示账号播种开关。
     *
     * @return 当前值（hercules.auth.seed-demo-accounts），默认 true
     */
    public boolean isSeedDemoAccounts() {
        return seedDemoAccounts;
    }

    /**
     * 设置演示账号播种开关（Spring 绑定入口）。
     *
     * @param seedDemoAccounts 是否播种 admin/st001~stN 演示账号
     */
    public void setSeedDemoAccounts(boolean seedDemoAccounts) {
        this.seedDemoAccounts = seedDemoAccounts;
    }
}
