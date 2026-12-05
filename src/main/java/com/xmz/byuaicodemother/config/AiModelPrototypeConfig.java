package com.xmz.byuaicodemother.config;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableBeanFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class AiModelPrototypeConfig {

    @Bean
    static BeanFactoryPostProcessor openAiModelPrototypeScopes() {
        return factory -> {
            // 只调整作用域，继续由 LangChain4j starter 绑定模型参数和 HTTP 客户端配置。
            factory.getBeanDefinition("openAiChatModel").setScope(ConfigurableBeanFactory.SCOPE_PROTOTYPE);
            factory.getBeanDefinition("openAiStreamingChatModel").setScope(ConfigurableBeanFactory.SCOPE_PROTOTYPE);
        };
    }
}
