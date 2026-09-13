package com.zhanjh.hercules.rag.config;

import com.zhanjh.hercules.rag.indexer.TextChunker;
import com.zhanjh.hercules.rag.support.RagMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RAG 模块装配（阶段 E）：注册配置属性与模块内基础组件。
 *
 * <p>{@link RagProperties} 无条件注册（关闭时 debug/rag-status 端点仍可读配置）；
 * RagMetrics/TextChunker 仅 enabled 时注册。索引器/检索器/运行时组件各自
 * 以 {@code @ConditionalOnProperty(hercules.rag.enabled=true)} 声明（见各自类头）。
 *
 * @author zhanjh
 * @since 0.2.0
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(RagProperties.class)
public class RagConfig {

    /**
     * RAG 监控指标（enabled 时注册；MeterRegistry 由 Boot 注入，单元测试可传 null）。
     *
     * @param registry 指标注册表
     * @return 指标
     */
    @Bean
    @ConditionalOnProperty(prefix = "hercules.rag", name = "enabled", havingValue = "true")
    public RagMetrics ragMetrics(MeterRegistry registry) {
        return new RagMetrics(registry);
    }

    /**
     * 文本切块器（无状态，无条件注册）。
     *
     * @return 切块器
     */
    @Bean
    public TextChunker textChunker() {
        return new TextChunker();
    }
}
