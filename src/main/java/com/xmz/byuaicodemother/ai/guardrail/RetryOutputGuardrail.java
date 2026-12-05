package com.xmz.byuaicodemother.ai.guardrail;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.guardrail.OutputGuardrail;
import dev.langchain4j.guardrail.OutputGuardrailResult;

import java.util.regex.Pattern;

/** 检查最终文本，必要时要求模型重生成。 */
public final class RetryOutputGuardrail implements OutputGuardrail {

    private static final Pattern CREDENTIAL = Pattern.compile(
            "-----BEGIN (?:[A-Z0-9]+ )*PRIVATE KEY-----|\\b(?:sk-[A-Za-z0-9_-]{24,}|gh[pousr]_[A-Za-z0-9]{36,})\\b");

    @Override
    public OutputGuardrailResult validate(AiMessage response) {
        String text = response.text();
        if (text == null || text.isBlank()) {
            // Vue 生成中的工具调用可以只携带工具参数，正文留到后续回复。
            return response.hasToolExecutionRequests() ? success()
                    : reprompt("响应内容为空", "请重新生成完整的回复。");
        }
        if (CREDENTIAL.matcher(text).find()) {
            return reprompt("响应疑似包含凭据", "请重新生成回复，使用占位符替代真实凭据。");
        }
        return success();
    }
}
