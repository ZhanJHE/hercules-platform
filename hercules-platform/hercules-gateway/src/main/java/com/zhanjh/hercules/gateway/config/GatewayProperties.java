package com.zhanjh.hercules.gateway.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * 网关配置（hercules.gateway.*）。
 *
 * @author zhanjh
 * @since 0.0.1
 */
@ConfigurationProperties(prefix = "hercules.gateway")
public class GatewayProperties {

    /** 无需认证的路径白名单（Ant 风格），默认登录/刷新。 */
    private List<String> whitelist = List.of(
            "/api/v1/auth/login",
            "/api/v1/auth/refresh");

    /**
     * CORS 允许的来源（hercules.gateway.cors.allowed-origins），默认空 = 关闭。
     *
     * <p>审查修复（FR-NET-02）：网关是唯一的跨域出口——同源部署（ui nginx 反代 /api）
     * 无需 CORS；确需浏览器直连网关跨域时，在此显式声明允许的来源（不得用 *，
     * 与 withCredentials 互斥）。非空时由 GatewayCorsConfig 装配 CorsWebFilter。
     */
    private List<String> corsAllowedOrigins = List.of();

    /**
     * 读取白名单。
     *
     * @return 白名单路径列表（Ant 风格）
     */
    public List<String> getWhitelist() {
        return whitelist;
    }

    /**
     * 设置白名单（Spring 绑定入口）。
     *
     * @param whitelist 白名单路径列表
     */
    public void setWhitelist(List<String> whitelist) {
        this.whitelist = whitelist;
    }

    /**
     * 读取 CORS 允许来源。
     *
     * @return 允许的来源列表；空列表 = 不装配 CORS
     */
    public List<String> getCorsAllowedOrigins() {
        return corsAllowedOrigins;
    }

    /**
     * 设置 CORS 允许来源（Spring 绑定入口）。
     *
     * @param corsAllowedOrigins 允许的来源列表
     */
    public void setCorsAllowedOrigins(List<String> corsAllowedOrigins) {
        this.corsAllowedOrigins = corsAllowedOrigins == null ? List.of() : corsAllowedOrigins;
    }
}
