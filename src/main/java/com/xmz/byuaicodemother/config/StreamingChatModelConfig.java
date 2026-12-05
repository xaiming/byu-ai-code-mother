package com.xmz.byuaicodemother.config;

import com.xmz.byuaicodemother.monitor.AiModelMetricsCollector;
import com.xmz.byuaicodemother.monitor.AiModelMonitorListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class StreamingChatModelConfig {

    @Bean
    AiModelMonitorListener aiModelMonitorListener(AiModelMetricsCollector collector) {
        // Starter 自动把监听器注入实际使用的默认模型，Vue 配置也显式使用同一个 Bean。
        return new AiModelMonitorListener(collector);
    }
}