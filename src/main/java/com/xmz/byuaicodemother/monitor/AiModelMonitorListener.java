package com.xmz.byuaicodemother.monitor;

import dev.langchain4j.model.chat.listener.ChatModelErrorContext;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.chat.listener.ChatModelRequestContext;
import dev.langchain4j.model.chat.listener.ChatModelResponseContext;
import dev.langchain4j.model.output.TokenUsage;

import java.time.Duration;
import java.util.Map;

public class AiModelMonitorListener implements ChatModelListener {

    private static final MonitorContext UNKNOWN_CONTEXT = new MonitorContext("unknown", "unknown", "unknown");
    private static final String START_TIME = "byu.ai.monitor.startTime";

    private final AiModelMetricsCollector collector;

    public AiModelMonitorListener(AiModelMetricsCollector collector) {
        this.collector = collector;
    }

    @Override
    public void onRequest(ChatModelRequestContext event) {
        event.attributes().put(START_TIME, System.nanoTime());
        collector.recordRequest(context(event.attributes()), modelName(event.chatRequest().modelName()), "started");
    }

    @Override
    public void onResponse(ChatModelResponseContext event) {
        Map<Object, Object> attributes = event.attributes();
        MonitorContext context = context(attributes);
        String model = modelName(event.chatRequest().modelName());
        // 流式回调可能换线程，耗时与标签都从本次调用的属性中取。
        Long start = (Long) attributes.remove(START_TIME);
        if (start == null) {
            return;
        }
        collector.recordRequest(context, model, "success");
        collector.recordResponseTime(context, model, Duration.ofNanos(System.nanoTime() - start));

        TokenUsage tokens = event.chatResponse().tokenUsage();
        if (tokens != null) {
            collector.recordTokenUsage(context, model, "input", tokens.inputTokenCount());
            collector.recordTokenUsage(context, model, "output", tokens.outputTokenCount());
            collector.recordTokenUsage(context, model, "total", tokens.totalTokenCount());
        }
    }

    @Override
    public void onError(ChatModelErrorContext event) {
        Map<Object, Object> attributes = event.attributes();
        Long start = (Long) attributes.remove(START_TIME);
        if (start == null) {
            return;
        }
        MonitorContext context = context(attributes);
        String model = modelName(event.chatRequest().modelName());
        collector.recordRequest(context, model, "error");
        collector.recordError(context, model, event.error().getClass().getSimpleName());
        collector.recordResponseTime(context, model, Duration.ofNanos(System.nanoTime() - start));
    }

    private static MonitorContext context(Map<Object, Object> attributes) {
        return (MonitorContext) attributes.getOrDefault(MonitorContext.class, UNKNOWN_CONTEXT);
    }

    private static String modelName(String modelName) {
        return modelName == null || modelName.isBlank() ? "unknown" : modelName;
    }
}