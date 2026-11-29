package com.xmz.byuaicodemother.core.handler;

import cn.hutool.core.util.StrUtil;
import com.xmz.byuaicodemother.exception.BusinessException;
import com.xmz.byuaicodemother.exception.ErrorCode;
import com.xmz.byuaicodemother.exception.ThrowUtils;
import com.xmz.byuaicodemother.model.entity.User;
import com.xmz.byuaicodemother.model.enums.ChatHistoryMessageTypeEnum;
import com.xmz.byuaicodemother.model.enums.CodeGenTypeEnum;
import com.xmz.byuaicodemother.service.ChatHistoryService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 流处理器执行器
 * 根据代码生成类型创建合适的流处理器：
 * 1. 传统的 Flux<String> 流（HTML、MULTI_FILE） -> SimpleTextStreamHandler
 * 2. TokenStream 格式的复杂流（VUE_PROJECT） -> JsonMessageStreamHandler
 */
@Slf4j
@Component
public class StreamHandlerExecutor {

    @Resource
    private JsonMessageStreamHandler jsonMessageStreamHandler;
    private final SimpleTextStreamHandler simpleTextStreamHandler = new SimpleTextStreamHandler();

    /**
     * 创建流处理器并处理聊天历史记录
     *
     * @param originFlux         原始流
     * @param chatHistoryService 聊天历史服务
     * @param appId              应用ID
     * @param loginUser          登录用户
     * @param codeGenType        代码生成类型
     * @return 处理后的流
     */
    public Flux<String> doExecute(Flux<String> originFlux,
                                  ChatHistoryService chatHistoryService,
                                  long appId, User loginUser, CodeGenTypeEnum codeGenType) {
        // 每次订阅单独收集历史和终止状态，避免多轮响应共用同一个缓冲区。
        return Flux.defer(() -> {
            StringBuilder history = new StringBuilder();
            AtomicBoolean resultRecorded = new AtomicBoolean();
            // 处理器负责输出前端可显示的分片，并收集需要留在历史中的内容。
            Flux<String> response = switch (codeGenType) {
                case VUE_PROJECT -> jsonMessageStreamHandler.handle(originFlux, history, appId);
                case HTML, MULTI_FILE -> simpleTextStreamHandler.handle(originFlux, history);
            };
            // 正常结束时先保存完整回复，随后 Controller 才会发出 done。
            return response.doOnComplete(() -> {
                        ThrowUtils.throwIf(StrUtil.isBlank(history), ErrorCode.OPERATION_ERROR, "AI 回复为空");
                        recordResult(chatHistoryService, appId, loginUser.getId(), resultRecorded, history.toString());
                    })
                    .doOnError(error -> {
                        // 记录服务端异常，未知异常使用统一文案写入对话历史。
                        log.error("应用对话生成失败，appId={}", appId, error);
                        String reason = error instanceof BusinessException
                                ? error.getMessage() : "应用生成失败，请稍后重试";
                        recordResult(chatHistoryService, appId, loginUser.getId(), resultRecorded, "AI 回复失败：" + reason);
                    })
                    .doOnCancel(() -> recordResult(chatHistoryService, appId, loginUser.getId(), resultRecorded, "生成已中断"));
        });
    }

    private void recordResult(ChatHistoryService chatHistoryService, long appId, Long userId,
                              AtomicBoolean resultRecorded, String message) {
        // 完成、失败和取消可能相继触发，由先取得标记的分支写入本轮 AI 记录。
        if (resultRecorded.compareAndSet(false, true)) {
            ThrowUtils.throwIf(!chatHistoryService.addChatMessage(appId, message,
                            ChatHistoryMessageTypeEnum.AI.getValue(), userId),
                    ErrorCode.OPERATION_ERROR, "保存对话历史失败");
        }
    }
}
