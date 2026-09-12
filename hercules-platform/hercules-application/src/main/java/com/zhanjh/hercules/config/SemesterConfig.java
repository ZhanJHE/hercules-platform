package com.zhanjh.hercules.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 学期模型配置装配：注册 {@link SemesterProperties} 配置属性 Bean。
 *
 * @author zhanjh
 * @since 0.1.0
 */
@Configuration
@EnableConfigurationProperties(SemesterProperties.class)
public class SemesterConfig {
}
