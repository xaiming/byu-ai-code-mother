package com.xmz.byuaicodemother.monitor;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Component
public class AiModelMetricsCollector {

    private final MeterRegistry meterRegistry;

    public AiModelMetricsCollector(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
    }

    public void recordRequest(MonitorContext context, String modelName, String status) {
        meterRegistry.counter("ai_model_requests_total", tags(context, modelName).and("status", status)).increment();
    }

    public void recordError(MonitorContext context, String modelName, String errorType) {
        meterRegistry.counter("ai_model_errors_total", tags(context, modelName).and("error_type", errorType)).increment();
    }

    public void recordTokenUsage(MonitorContext context, String modelName, String tokenType, Integer tokenCount) {
        if (tokenCount != null && tokenCount >= 0) {
            meterRegistry.counter("ai_model_tokens_total", tags(context, modelName).and("token_type", tokenType))
                    .increment(tokenCount);
        }
    }

    public void recordResponseTime(MonitorContext context, String modelName, Duration duration) {
        meterRegistry.timer("ai_model_response_duration_seconds", tags(context, modelName)).record(duration);
    }

    private static Tags tags(MonitorContext context, String modelName) {
        return Tags.of("user_id", context.userId(), "app_id", context.appId(),
                "model_name", modelName, "generation_type", context.generationType());
    }
}