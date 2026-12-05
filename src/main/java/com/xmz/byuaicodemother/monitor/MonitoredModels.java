package com.xmz.byuaicodemother.monitor;

import dev.langchain4j.model.ModelProvider;
import dev.langchain4j.model.chat.Capability;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.ChatRequestOptions;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;

import java.util.Set;

/** 将应用和生成模式附加到模型调用，包含工具执行后的后续请求。 */
public final class MonitoredModels {

    private MonitoredModels() {
    }

    public static StreamingChatModel withContext(StreamingChatModel model, MonitorContext context) {
        return new StreamingChatModel() {
            @Override
            public void chat(ChatRequest request, ChatRequestOptions options, StreamingChatResponseHandler handler) {
                model.chat(request, withContext(options, context), handler);
            }

            @Override
            public ChatRequestParameters defaultRequestParameters() {
                return model.defaultRequestParameters();
            }

            @Override
            public Set<Capability> supportedCapabilities() {
                return model.supportedCapabilities();
            }

            @Override
            public ModelProvider provider() {
                return model.provider();
            }
        };
    }

    public static ChatModel withContext(ChatModel model, MonitorContext context) {
        return new ChatModel() {
            @Override
            public ChatResponse chat(ChatRequest request, ChatRequestOptions options) {
                return model.chat(request, withContext(options, context));
            }

            @Override
            public ChatRequestParameters defaultRequestParameters() {
                return model.defaultRequestParameters();
            }

            @Override
            public Set<Capability> supportedCapabilities() {
                return model.supportedCapabilities();
            }

            @Override
            public ModelProvider provider() {
                return model.provider();
            }
        };
    }

    private static ChatRequestOptions withContext(ChatRequestOptions options, MonitorContext context) {
        // 监听器属性在 LangChain4j 内部传递，不会发给模型提供商。
        var builder = ChatRequestOptions.builder();
        options.listenerAttributes().forEach(builder::addListenerAttribute);
        return builder.addListenerAttribute(MonitorContext.class, context).build();
    }
}