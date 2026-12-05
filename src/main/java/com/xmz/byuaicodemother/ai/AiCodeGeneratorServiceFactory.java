package com.xmz.byuaicodemother.ai;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.xmz.byuaicodemother.ai.guardrail.PromptSafetyInputGuardrail;
import com.xmz.byuaicodemother.ai.tools.ToolManager;
import com.xmz.byuaicodemother.exception.BusinessException;
import com.xmz.byuaicodemother.exception.ErrorCode;
import com.xmz.byuaicodemother.model.enums.CodeGenTypeEnum;
import com.xmz.byuaicodemother.monitor.MonitorContext;
import com.xmz.byuaicodemother.monitor.MonitoredModels;
import com.xmz.byuaicodemother.service.ChatHistoryService;
import dev.langchain4j.community.store.memory.chat.redis.RedisChatMemoryStore;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.service.AiServices;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import reactor.core.publisher.Flux;
import java.time.Duration;
import java.util.ArrayList;

@Configuration
@Slf4j
public class AiCodeGeneratorServiceFactory {

    @Resource(name = "openAiChatModel")
    private ChatModel chatModel;

    @Autowired
    @Qualifier("openAiStreamingChatModel")
    private ObjectProvider<StreamingChatModel> streamingModels;

    @Autowired
    @Qualifier("reasoningStreamingChatModel")
    private ObjectProvider<StreamingChatModel> reasoningModels;

    @Resource
    private RedisChatMemoryStore redisChatMemoryStore;

    @Resource
    private ChatHistoryService chatHistoryService;

    @Resource
    private ToolManager toolManager;
    /**
     * AI 服务实例缓存
     */
    private final Cache<ServiceKey, AiCodeGeneratorService> serviceCache = Caffeine.newBuilder()
            .maximumSize(1000)
            .expireAfterWrite(Duration.ofMinutes(30))
            .expireAfterAccess(Duration.ofMinutes(10))
            .removalListener((key, value, cause) -> {
                log.debug("AI 服务实例被移除，缓存键: {}, 原因: {}", key, cause);
            })
            .build();

    /**
     * 根据 appId 获取服务（带缓存）这个方法是为了兼容历史逻辑
     */
    public AiCodeGeneratorService getAiCodeGeneratorService(long appId) {
        return getAiCodeGeneratorService(appId, CodeGenTypeEnum.HTML);
    }

    /**
     * 根据 appId 和代码生成类型获取服务（带缓存）
     */
    public AiCodeGeneratorService getAiCodeGeneratorService(long appId, CodeGenTypeEnum codeGenType) {
        return getAiCodeGeneratorService(appId, codeGenType, "unknown");
    }

    public AiCodeGeneratorService getAiCodeGeneratorService(long appId, CodeGenTypeEnum codeGenType, String userId) {
        // 服务持有固定的指标标签，缓存按应用、模式和账号隔离。
        return serviceCache.get(new ServiceKey(appId, codeGenType, userId),
                key -> createAiCodeGeneratorService(key.appId(), key.codeGenType(), key.userId()));
    }

    public void invalidateGenerationService(long appId, CodeGenTypeEnum codeGenType, String userId) {
        // 本地编辑绕过了模型记忆，下一轮从已保存的对话重新加载当前源码。
        serviceCache.invalidate(new ServiceKey(appId, codeGenType, userId));
    }

    private record ServiceKey(long appId, CodeGenTypeEnum codeGenType, String userId) {
    }

    public Flux<String> repairMultiFileCodeStream(String prompt, MonitorContext monitor) {
        // 补全请求独立于用户对话记忆，但复用多文件模型配置和监控标签。
        return AiServices.builder(MultiFileCodeRepairService.class)
                .streamingChatModel(MonitoredModels.withContext(streamingModels.getObject(), monitor))
                .build()
                .repair(prompt);
    }

    public void replaceIncompleteMultiFileReply(long appId, String incompleteReply, String repairedReply) {
        try {
            var messages = new ArrayList<>(redisChatMemoryStore.getMessages(appId));
            if (!messages.isEmpty() && messages.getLast() instanceof AiMessage reply
                    && incompleteReply.equals(reply.text())) {
                messages.set(messages.size() - 1, AiMessage.from(repairedReply));
                redisChatMemoryStore.updateMessages(appId, messages);
            }
        } catch (RuntimeException error) {
            log.warn("网站已保存，但无法同步补全后的对话记忆，appId={}", appId, error);
        }
    }

    /**
     * 创建新的 AI 服务实例
     */
    private AiCodeGeneratorService createAiCodeGeneratorService(long appId, CodeGenTypeEnum codeGenType, String userId) {
        MonitorContext monitor = new MonitorContext(userId, Long.toString(appId), codeGenType.getValue());
        // Redis 记忆以 appId 隔离，每个应用的窗口最多保留 20 条消息。
        MessageWindowChatMemory chatMemory = MessageWindowChatMemory
                .builder()
                .id(appId)
                .chatMemoryStore(redisChatMemoryStore)
                .maxMessages(20)
                .build();
        // 创建服务时从 MySQL 回填历史，当前用户提示词随后由 LangChain4j 加入记忆。
        chatHistoryService.loadChatHistoryToMemory(appId, chatMemory, 20);
        // 缓存未命中时获取新的模型实例。同一个应用的后续请求复用已缓存的服务。
        return switch (codeGenType) {
            // Vue 项目生成使用推理模型
            case VUE_PROJECT -> AiServices.builder(AiCodeGeneratorService.class)
                    .streamingChatModel(MonitoredModels.withContext(reasoningModels.getObject(), monitor))
                    .chatMemoryProvider(memoryId -> chatMemory)
                    .tools(toolManager.getTools().toArray())
                    .hallucinatedToolNameStrategy(toolExecutionRequest -> ToolExecutionResultMessage.from(
                            toolExecutionRequest, "Error: there is no tool called " + toolExecutionRequest.name()
                    ))
                    // LangChain4j 省略设置时默认限制 100 轮，使用其支持的最大值。
                    .maxToolCallingRoundTrips(Integer.MAX_VALUE)
                    .inputGuardrails(new PromptSafetyInputGuardrail())
                    // 输出护轨会等待完整回复，暂时保留实时流式输出。
                    // .outputGuardrails(new com.xmz.byuaicodemother.ai.guardrail.RetryOutputGuardrail())
                    .build();
            // HTML 和多文件生成使用默认模型
            case HTML, MULTI_FILE -> AiServices.builder(AiCodeGeneratorService.class)
                    .chatModel(MonitoredModels.withContext(chatModel, monitor))
                    .streamingChatModel(MonitoredModels.withContext(streamingModels.getObject(), monitor))
                    .chatMemory(chatMemory)
                    .inputGuardrails(new PromptSafetyInputGuardrail())
                    // .outputGuardrails(new com.xmz.byuaicodemother.ai.guardrail.RetryOutputGuardrail())
                    .build();
            default -> throw new BusinessException(ErrorCode.SYSTEM_ERROR,
                    "不支持的代码生成类型: " + codeGenType.getValue());
        };
    }

    @Bean
    public AiCodeGeneratorService aiCodeGeneratorService() {
        return getAiCodeGeneratorService(0L);
    }
}
