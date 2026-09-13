package com.zhanjh.hercules.gateway.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsWebFilter;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;

import java.util.List;

/**
 * 网关 CORS 装配（审查修复 FR-NET-02）：按 hercules.gateway.cors.allowed-origins 显式声明。
 *
 * <p>设计口径：网关是唯一的跨域出口——同源部署（ui nginx 反代 /api）不需要 CORS；
 * 浏览器直连网关（如本地前端 vite dev 跨域到 8081）才需要，且必须显式列出来源
 * （不允许 *：CorsConfiguration 中 * 与 allowCredentials(true) 互斥，浏览器会拒绝）。
 *
 * <p>装配策略：allowed-origins 为空（默认）时不注册 Bean（CORS 完全关闭）；
 * 非空时注册 {@link CorsWebFilter}（WebFlux 响应式过滤器，处理预检 OPTIONS 并给实际
 * 响应补 Access-Control-Allow-* 头）。
 *
 * @author zhanjh
 * @since 0.2.0
 */
@Configuration
@EnableConfigurationProperties(GatewayProperties.class)
public class GatewayCorsConfig {

    /** 允许的请求方法（含预检 OPTIONS）。 */
    private static final List<String> ALLOWED_METHODS = List.of("GET", "POST", "PUT", "DELETE", "OPTIONS");

    /** 允许的请求头（认证与内容协商所需的最小集）。 */
    private static final List<String> ALLOWED_HEADERS = List.of("Authorization", "Content-Type");

    /**
     * 按配置装配 CORS 过滤器；未配置允许来源时返回 null（不注册 Bean，CORS 关闭）。
     *
     * @param props 网关配置（hercules.gateway.*）
     * @return CORS 过滤器；allowed-origins 为空时为 null
     */
    @Bean
    public CorsWebFilter corsWebFilter(GatewayProperties props) {
        List<String> origins = props.getCorsAllowedOrigins();
        if (origins == null || origins.isEmpty()) {
            return null; // 默认关闭：同源部署无需 CORS
        }
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(origins);
        config.setAllowedMethods(ALLOWED_METHODS);
        config.setAllowedHeaders(ALLOWED_HEADERS);
        config.setAllowCredentials(true); // 携带 Authorization 头，必须 allowCredentials
        config.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return new CorsWebFilter(source);
    }
}
