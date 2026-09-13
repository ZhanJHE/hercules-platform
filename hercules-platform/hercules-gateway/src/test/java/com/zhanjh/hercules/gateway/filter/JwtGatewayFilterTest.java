package com.zhanjh.hercules.gateway.filter;

import com.zhanjh.hercules.auth.JwtUtil;
import com.zhanjh.hercules.gateway.config.GatewayProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 网关 JWT 过滤器单元测试（阶段 6.5）：白名单放行、401 拒绝、伪造透传头剥离、可信头注入。
 *
 * <p>用 MockServerWebExchange（spring-test 的 WebFlux 模拟交换）驱动过滤器，
 * 不启动网关上下文；JWT 用与生产同构的 JwtUtil（共享密钥 ≥32 字节）。
 *
 * @author zhanjh
 * @since 0.2.0
 */
class JwtGatewayFilterTest {

    /** 测试密钥（≥32 字节，仅测试用）。 */
    private static final String SECRET = "test-secret-0123456789abcdef0123456789abcdef";

    private JwtGatewayFilter filter;
    private JwtUtil jwtUtil;

    @BeforeEach
    void setUp() {
        jwtUtil = new JwtUtil(SECRET, 30 * 60 * 1000L);
        GatewayProperties props = new GatewayProperties();
        filter = new JwtGatewayFilter(jwtUtil, props);
    }

    /** 构造放行标记链：调用则置位并返回空完成信号。 */
    private GatewayFilterChain passingChain(AtomicBoolean called) {
        return exchange -> {
            called.set(true);
            return Mono.empty();
        };
    }

    /**
     * 验证点：白名单路径（登录/刷新）无凭据直接放行。
     */
    @Test
    void whitelistPathPassesWithoutToken() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/v1/auth/login").build());
        AtomicBoolean called = new AtomicBoolean(false);

        filter.filter(exchange, passingChain(called)).block();

        assertThat(called).isTrue();
    }

    /**
     * 验证点：受保护路径无 Bearer → 401 JSON。
     */
    @Test
    void protectedPathWithoutTokenRejects401() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/courses").build());
        AtomicBoolean called = new AtomicBoolean(false);

        filter.filter(exchange, passingChain(called)).block();

        assertThat(called).isFalse();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    /**
     * 验证点：伪造/过期 token → 401。
     */
    @Test
    void invalidTokenRejects401() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/courses")
                        .header("Authorization", "Bearer not-a-real-token")
                        .build());

        filter.filter(exchange, passingChain(new AtomicBoolean(false))).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    /**
     * 验证点：有效 token → 放行，且注入可信透传头（X-Auth-UserId / X-Auth-Role）。
     */
    @Test
    void validTokenPassesAndInjectsTrustedHeaders() {
        String token = jwtUtil.createAccessToken(7L, "stu007", "STUDENT", 20240007L);
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/enrollment/mine")
                        .header("Authorization", "Bearer " + token)
                        .build());
        AtomicBoolean called = new AtomicBoolean(false);
        ServerWebExchangeHolder holder = new ServerWebExchangeHolder();

        filter.filter(exchange, e -> {
            called.set(true);
            holder.exchange = e;
            return Mono.empty();
        }).block();

        assertThat(called).isTrue();
        assertThat(holder.exchange.getRequest().getHeaders().getFirst(JwtGatewayFilter.HEADER_USER_ID))
                .isEqualTo("7");
        assertThat(holder.exchange.getRequest().getHeaders().getFirst(JwtGatewayFilter.HEADER_ROLE))
                .isEqualTo("STUDENT");
    }

    /**
     * 验证点（防越权）：外部伪造的透传头先剥离再按 claims 注入——伪造 userId 不生效。
     */
    @Test
    void forgedTrustedHeadersAreStrippedBeforeInjection() {
        String token = jwtUtil.createAccessToken(7L, "stu007", "STUDENT", 20240007L);
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/enrollment/mine")
                        .header("Authorization", "Bearer " + token)
                        .header(JwtGatewayFilter.HEADER_USER_ID, "999")
                        .header(JwtGatewayFilter.HEADER_ROLE, "ADMIN")
                        .build());
        ServerWebExchangeHolder holder = new ServerWebExchangeHolder();

        filter.filter(exchange, e -> {
            holder.exchange = e;
            return Mono.empty();
        }).block();

        assertThat(holder.exchange.getRequest().getHeaders().getFirst(JwtGatewayFilter.HEADER_USER_ID))
                .isEqualTo("7"); // 伪造的 999 被剥离，注入的是 claims.userId
        assertThat(holder.exchange.getRequest().getHeaders().getFirst(JwtGatewayFilter.HEADER_ROLE))
                .isEqualTo("STUDENT"); // 伪造的 ADMIN 被剥离
    }

    /** 链回调中捕获转发后的交换（用于断言注入头）。 */
    private static final class ServerWebExchangeHolder {
        private org.springframework.web.server.ServerWebExchange exchange;
    }
}
