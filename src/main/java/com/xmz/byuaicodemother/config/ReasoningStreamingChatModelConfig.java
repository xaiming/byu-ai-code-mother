package com.xmz.byuaicodemother.config;

import com.xmz.byuaicodemother.monitor.AiModelMonitorListener;
import dev.langchain4j.http.client.spring.restclient.SpringRestClient;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.openai.OpenAiStreamingChatModel;
import lombok.Data;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.config.ConfigurableBeanFactory;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Scope;
import org.springframework.core.task.AsyncTaskExecutor;

import java.util.List;

@Configuration
@ConfigurationProperties(prefix = "langchain4j.open-ai.chat-model")
@Data
public class ReasoningStreamingChatModelConfig {
    private String baseUrl;

    private String apiKey;

    /**
     * 推理流式模型（用于 Vue 项目生成，带工具调用）
     */
    @Bean
    @Scope(ConfigurableBeanFactory.SCOPE_PROTOTYPE)
    public StreamingChatModel reasoningStreamingChatModel(
            @Qualifier("openAiStreamingChatModelTaskExecutor") AsyncTaskExecutor streamingExecutor,
            AiModelMonitorListener aiModelMonitorListener) {
        // 为了测试方便临时修改
        final String modelName = "deepseek-flash";
        final int maxTokens = 393216;
//        final int maxTokens = 32768;
        // 生产环境使用：
        // final String modelName = "deepseek-reasoner";
        // final int maxTokens = 32768;
        return OpenAiStreamingChatModel.builder()
                // 模型随应用服务创建，流读取复用 starter 管理的并发执行器。
                .httpClientBuilder(SpringRestClient.builder().streamingRequestExecutor(streamingExecutor))
                .apiKey(apiKey)
                .baseUrl(baseUrl)
                .modelName(modelName)
                .maxTokens(maxTokens)
                .reasoningEffort("low")
                .logRequests(true)
                .logResponses(true)
                .listeners(List.of(aiModelMonitorListener))
                .build();
    }
}
