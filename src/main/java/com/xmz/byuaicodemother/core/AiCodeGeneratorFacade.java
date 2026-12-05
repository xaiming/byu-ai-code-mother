package com.xmz.byuaicodemother.core;

import cn.hutool.json.JSONUtil;
import com.xmz.byuaicodemother.ai.AiCodeGeneratorService;
import com.xmz.byuaicodemother.ai.AiCodeGeneratorServiceFactory;
import com.xmz.byuaicodemother.ai.model.HtmlCodeResult;
import com.xmz.byuaicodemother.ai.model.MultiFileCodeResult;
import com.xmz.byuaicodemother.ai.model.message.AiResponseMessage;
import com.xmz.byuaicodemother.ai.model.message.ToolExecutedMessage;
import com.xmz.byuaicodemother.ai.model.message.ToolRequestMessage;
import com.xmz.byuaicodemother.core.parser.CodeParserExecutor;
import com.xmz.byuaicodemother.core.saver.CodeFileSaverExecutor;
import com.xmz.byuaicodemother.exception.BusinessException;
import com.xmz.byuaicodemother.exception.ErrorCode;
import com.xmz.byuaicodemother.model.enums.CodeGenTypeEnum;
import com.xmz.byuaicodemother.monitor.MonitorContext;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.model.chat.response.StreamingHandle;
import dev.langchain4j.service.TokenStream;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.io.File;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * AI 代码生成门面类，组合代码生成和保存功能
 */
@Service
@Slf4j
public class AiCodeGeneratorFacade {

    @Resource
    private AiCodeGeneratorServiceFactory aiCodeGeneratorServiceFactory;

    /**
     * 统一入口：根据类型生成并保存代码
     *
     * @param userMessage     用户提示词
     * @param codeGenTypeEnum 生成类型
     * @param appId 应用 ID
     * @return 保存的目录
     */
    public File generateAndSaveCode(String userMessage, CodeGenTypeEnum codeGenTypeEnum, Long appId) {
        if (codeGenTypeEnum == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "生成类型不能为空");
        }
        // 根据 appId 获取相应的 AI 服务实例
        AiCodeGeneratorService aiCodeGeneratorService = aiCodeGeneratorServiceFactory.getAiCodeGeneratorService(appId, codeGenTypeEnum);
        return switch (codeGenTypeEnum) {
            case HTML -> {
                HtmlCodeResult result = aiCodeGeneratorService.generateHtmlCode(userMessage);
                yield CodeFileSaverExecutor.executeSaver(result, CodeGenTypeEnum.HTML, appId);
            }
            case MULTI_FILE -> {
                MultiFileCodeResult result = aiCodeGeneratorService.generateMultiFileCode(userMessage);
                yield CodeFileSaverExecutor.executeSaver(result, CodeGenTypeEnum.MULTI_FILE, appId);
            }
            default -> {
                String errorMessage = "不支持的生成类型：" + codeGenTypeEnum.getValue();
                throw new BusinessException(ErrorCode.SYSTEM_ERROR, errorMessage);
            }
        };
    }

    /**
     * 统一入口：根据类型生成并保存代码（流式）
     *
     * @param userMessage     用户提示词
     * @param codeGenTypeEnum 生成类型
     * @param appId 应用 ID
     * @return HTML 和多文件返回文本分片，Vue 工程返回 JSON 事件流
     */
    public Flux<String> generateAndSaveCodeStream(String userMessage, CodeGenTypeEnum codeGenTypeEnum, Long appId) {
        if (codeGenTypeEnum == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "生成类型不能为空");
        }
        return Flux.deferContextual(context -> {
            MonitorContext monitor = context.getOrDefault(MonitorContext.class, null);
            var localEdit = NativeVisualTextEdit.apply(userMessage, codeGenTypeEnum, appId);
            if (localEdit.isPresent()) {
                aiCodeGeneratorServiceFactory.invalidateGenerationService(
                        appId, codeGenTypeEnum, monitor == null ? "unknown" : monitor.userId());
                return Flux.just(localEdit.get());
            }
            // 订阅时读取本次调用的账号，请求跨线程后也能保留监控标签。
            AiCodeGeneratorService service = monitor == null
                    ? aiCodeGeneratorServiceFactory.getAiCodeGeneratorService(appId, codeGenTypeEnum)
                    : aiCodeGeneratorServiceFactory.getAiCodeGeneratorService(appId, codeGenTypeEnum, monitor.userId());
            return generateCodeStream(userMessage, codeGenTypeEnum, appId, service, monitor);
        });
    }

    private Flux<String> generateCodeStream(String userMessage, CodeGenTypeEnum codeGenTypeEnum, Long appId,
                                            AiCodeGeneratorService aiCodeGeneratorService, MonitorContext monitor) {
        return switch (codeGenTypeEnum) {
            // HTML 和多文件由门面在流结束后解析文本并保存文件。
            case HTML -> {
                Flux<String> codeStream = aiCodeGeneratorService.generateHtmlCodeStream(userMessage);
                yield processCodeStream(codeStream, CodeGenTypeEnum.HTML, appId);
            }
            case MULTI_FILE -> {
                Flux<String> codeStream = aiCodeGeneratorService.generateMultiFileCodeStream(userMessage);
                MonitorContext repairMonitor = monitor == null
                        ? new MonitorContext("unknown", appId.toString(), CodeGenTypeEnum.MULTI_FILE.getValue())
                        : monitor;
                yield MultiFileCodeStream.complete(codeStream, userMessage, appId,
                        prompt -> aiCodeGeneratorServiceFactory.repairMultiFileCodeStream(prompt, repairMonitor),
                        (incomplete, repaired) -> aiCodeGeneratorServiceFactory
                                .replaceIncompleteMultiFileReply(appId, incomplete, repaired));
            }
            // Vue 工程由模型调用写文件工具，门面将模型文本和工具回调转为 JSON 事件。
            case VUE_PROJECT -> Flux.defer(() -> processTokenStream(
                    aiCodeGeneratorService.generateVueProjectCodeStream(appId, userMessage)));
            default -> {
                String errorMessage = "不支持的生成类型：" + codeGenTypeEnum.getValue();
                throw new BusinessException(ErrorCode.SYSTEM_ERROR, errorMessage);
            }
        };
    }

    /**
     * 将 TokenStream 转换为 Flux<String>，并传递工具调用信息
     *
     * @param tokenStream TokenStream 对象
     * @return Flux<String> 流式响应
     */
    private Flux<String> processTokenStream(TokenStream tokenStream) {
        return Flux.create(sink -> {
            // 保留当前模型请求的句柄，SSE 消费端取消时可用它取消上游请求。
            AtomicReference<StreamingHandle> currentHandle = new AtomicReference<>();
            sink.onCancel(() -> {
                StreamingHandle handle = currentHandle.get();
                if (handle != null) {
                    handle.cancel();
                }
            });
            Consumer<StreamingHandle> trackHandle = handle -> {
                currentHandle.set(handle);
                if (sink.isCancelled()) {
                    handle.cancel();
                }
            };

            // 注册模型文本、工具请求、工具执行结果及终止回调，再启动 TokenStream。
            tokenStream.onPartialResponseWithContext((response, context) -> {
                        trackHandle.accept(context.streamingHandle());
                        sink.next(JSONUtil.toJsonStr(new AiResponseMessage(response.text())));
                    })
                    .onPartialToolCallWithContext((call, context) -> {
                        trackHandle.accept(context.streamingHandle());
                        if (call.id() != null) {
                            ToolExecutionRequest request = ToolExecutionRequest.builder()
                                    .id(call.id()).name(call.name()).arguments(call.partialArguments()).build();
                            sink.next(JSONUtil.toJsonStr(new ToolRequestMessage(request)));
                        }
                    })
                    .onToolExecuted(execution -> sink.next(JSONUtil.toJsonStr(new ToolExecutedMessage(execution))))
                    .onCompleteResponse(response -> sink.complete())
                    .onError(sink::error)
                    .start();
        });
    }

    /**
     * 通用流式代码处理方法
     *
     * @param codeStream  代码流
     * @param codeGenType 代码生成类型
     * @param appId 应用 ID
     * @return 流式响应
     */
    private Flux<String> processCodeStream(Flux<String> codeStream, CodeGenTypeEnum codeGenType, Long appId) {
        // 字符串拼接器，用于当流式返回所有的代码之后，再保存代码
        StringBuilder codeBuilder = new StringBuilder();
        return codeStream.doOnNext(chunk -> {
            // 实时收集代码片段
            codeBuilder.append(chunk);
        }).doOnComplete(() -> {
            // 代码块可能跨多个分片，收到完整文本后再交给解析器和保存器。
            try {
                String completeCode = codeBuilder.toString();
                // 使用执行器解析代码
                Object parsedResult = CodeParserExecutor.executeParser(completeCode, codeGenType);
                // 使用执行器保存代码
                File saveDir = CodeFileSaverExecutor.executeSaver(parsedResult, codeGenType, appId);
                log.info("保存成功，目录为：{}", saveDir.getAbsolutePath());
            } catch (Exception e) {
                log.error("保存失败: {}", e.getMessage());
            }
        });
    }
}
