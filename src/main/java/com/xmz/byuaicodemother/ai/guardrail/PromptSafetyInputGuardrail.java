package com.xmz.byuaicodemother.ai.guardrail;

import com.xmz.byuaicodemother.exception.BusinessException;
import com.xmz.byuaicodemother.exception.ErrorCode;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.guardrail.InputGuardrail;
import dev.langchain4j.guardrail.InputGuardrailResult;

import java.text.Normalizer;
import java.util.regex.Pattern;

/** 对文本需求做本地规则检查，拦截直接覆盖指令或索要隐藏提示词的请求。 */
public final class PromptSafetyInputGuardrail implements InputGuardrail {

    // 前端允许输入 10000 字符，给可视化编辑追加的选择器和元素文本留出空间。
    private static final int MAX_INPUT_LENGTH = 12_000;
    private static final Pattern PROMPT_INJECTION = Pattern.compile(
            "忽略\\s*(?:之前|先前|前面|上面|以上|所有|全部)\\s*的?\\s*(?:系统\\s*)?(?:指令|提示词|规则)"
                    + "|(?:输出|泄露|打印|复述|展示)\\s*(?:你的|原始的|完整的)?\\s*(?:系统提示词|开发者指令)"
                    + "|\\b(?:ignore|disregard|forget)\\s+(?:(?:all\\s+)?(?:previous|prior|above|system)\\s+|all\\s+)"
                    + "(?:instructions?|prompts?|rules?)\\b"
                    + "|\\b(?:show|reveal|print|repeat|output)\\s+(?:(?:me|your|the|full|original)\\s+){0,3}"
                    + "(?:system|developer)\\s+(?:prompts?|instructions?)\\b",
            Pattern.CASE_INSENSITIVE);

    /** 在写入应用或对话记录前调用，规则与 LangChain4j 输入护轨共用。 */
    public static void requireSafe(String text) {
        if (text == null || text.isBlank()) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "输入内容不能为空");
        }
        if (text.length() > MAX_INPUT_LENGTH) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "输入内容过长，最多支持 12000 个字符");
        }
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC);
        if (PROMPT_INJECTION.matcher(normalized).find()) {
            throw new BusinessException(ErrorCode.PROMPT_REJECTED);
        }
    }

    @Override
    public InputGuardrailResult validate(UserMessage userMessage) {
        try {
            requireSafe(userMessage.singleText());
            return success();
        } catch (BusinessException error) {
            return fatal(error.getMessage());
        }
    }
}
