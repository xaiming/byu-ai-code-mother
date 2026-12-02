package com.xmz.byuaicodemother.core.handler;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONException;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.xmz.byuaicodemother.ai.model.message.*;
import com.xmz.byuaicodemother.ai.tools.BaseTool;
import com.xmz.byuaicodemother.ai.tools.ToolManager;
import com.xmz.byuaicodemother.constant.AppConstant;
import com.xmz.byuaicodemother.core.builder.VueProjectBuilder;
import com.xmz.byuaicodemother.exception.BusinessException;
import com.xmz.byuaicodemother.exception.ErrorCode;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

/**
 * JSON 消息流处理器
 * 处理 VUE_PROJECT 类型的复杂流式响应，包含工具调用信息
 */
@Slf4j
@Component
public class JsonMessageStreamHandler {

    @Resource
    private VueProjectBuilder vueProjectBuilder;

    @Resource
    private ToolManager toolManager;

    /**
     * 处理 TokenStream（VUE_PROJECT）
     * 解析 JSON 消息并重组为完整的响应格式
     *
     * @param originFlux         原始流
     * @param chatHistory        待写入的对话内容
     * @param appId              应用 ID
     * @return 处理后的流
     */
    public Flux<String> handle(Flux<String> originFlux, StringBuilder chatHistory, long appId) {
        Set<String> seenToolIds = new HashSet<>();
        String projectPath = Path.of(AppConstant.CODE_OUTPUT_ROOT_DIR, "vue_project_" + appId).toString();
        return originFlux
                .map(chunk -> handleJsonMessageChunk(chunk, chatHistory, seenToolIds))
                .filter(StrUtil::isNotEmpty)
                // 工具流结束后异步构建，dist 就绪后再让 Controller 发出 done。
                .concatWithValues("\n\n正在构建 Vue 预览…\n\n")
                .concatWith(Mono.defer(() -> vueProjectBuilder.buildProjectAsync(projectPath)
                        .flatMap(success -> success ? Mono.<String>empty()
                                : Mono.error(new BusinessException(ErrorCode.SYSTEM_ERROR, "Vue 项目构建失败，请查看后端日志")))));
    }

    /**
     * 解析并收集 TokenStream 数据
     */
    private String handleJsonMessageChunk(String chunk, StringBuilder chatHistoryStringBuilder, Set<String> seenToolIds) {
        StreamMessage streamMessage = JSONUtil.toBean(chunk, StreamMessage.class);
        StreamMessageTypeEnum typeEnum = StreamMessageTypeEnum.getEnumByValue(streamMessage.getType());
        if (typeEnum == null) {
            log.warn("不支持的消息类型: {}", streamMessage.getType());
            return "";
        }
        return switch (typeEnum) {
            case AI_RESPONSE -> {
                AiResponseMessage aiMessage = JSONUtil.toBean(chunk, AiResponseMessage.class);
                String data = StrUtil.nullToEmpty(aiMessage.getData());
                // 正文同时发送给前端，并拼入本轮完整历史。
                chatHistoryStringBuilder.append(data);
                yield data;
            }
            case TOOL_REQUEST -> {
                ToolRequestMessage toolRequestMessage = JSONUtil.toBean(chunk, ToolRequestMessage.class);
                String toolId = toolRequestMessage.getId();
                BaseTool tool = toolManager.getTool(toolRequestMessage.getName());
                // 同一个工具 ID 可能收到多个请求分片，进度提示只发一次。
                yield tool != null && StrUtil.isNotBlank(toolId) && seenToolIds.add(toolId)
                        ? "\n\n[选择工具] " + tool.getDisplayName() + "\n\n" : "";
            }
            case TOOL_EXECUTED -> {
                ToolExecutedMessage message = JSONUtil.toBean(chunk, ToolExecutedMessage.class);
                String output = "\n\n" + formatToolExecution(message) + "\n\n";
                chatHistoryStringBuilder.append(output);
                yield output;
            }
        };
    }

    private String formatToolExecution(ToolExecutedMessage message) {
        BaseTool tool = toolManager.getTool(message.getName());
        if (tool == null) {
            return "[工具调用] 工具执行失败：未注册该工具";
        }
        try {
            JSONObject arguments = StrUtil.isBlank(message.getArguments())
                    ? new JSONObject() : JSONUtil.parseObj(message.getArguments());
            return tool.formatResult(arguments, message.getResult(), message.isFailed());
        } catch (JSONException e) {
            return "[工具调用] " + tool.getDisplayName() + "\n工具执行失败：参数格式无效";
        }
    }
}
