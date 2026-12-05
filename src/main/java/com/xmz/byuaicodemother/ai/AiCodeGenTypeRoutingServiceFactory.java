package com.xmz.byuaicodemother.ai;

import com.xmz.byuaicodemother.ai.guardrail.PromptSafetyInputGuardrail;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.service.AiServices;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * AI代码生成类型路由服务工厂
 *
 * @author yupi
 */
@Configuration
public class AiCodeGenTypeRoutingServiceFactory {

    private final ObjectProvider<ChatModel> routingModels;

    public AiCodeGenTypeRoutingServiceFactory(@Qualifier("openAiChatModel") ObjectProvider<ChatModel> routingModels) {
        this.routingModels = routingModels;
    }

    /**
     * 创建AI代码生成类型路由服务实例
     */
    public AiCodeGenTypeRoutingService createAiCodeGenTypeRoutingService() {
        return AiServices.builder(AiCodeGenTypeRoutingService.class)
                .chatModel(routingModels.getObject())
                .inputGuardrails(new PromptSafetyInputGuardrail())
                .build();
    }

    @Bean
    public AiCodeGenTypeRoutingService aiCodeGenTypeRoutingService() {
        return createAiCodeGenTypeRoutingService();
    }
}
