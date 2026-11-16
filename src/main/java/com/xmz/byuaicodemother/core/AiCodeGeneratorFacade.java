package com.xmz.byuaicodemother.core;

import com.xmz.byuaicodemother.ai.AiCodeGeneratorService;
import cn.hutool.core.util.StrUtil;
import com.xmz.byuaicodemother.ai.model.HtmlCodeResult;
import com.xmz.byuaicodemother.ai.model.MultiFileCodeResult;
import com.xmz.byuaicodemother.constant.AppConstant;
import com.xmz.byuaicodemother.core.parser.CodeParserExecutor;
import com.xmz.byuaicodemother.core.saver.CodeFileSaverExecutor;
import com.xmz.byuaicodemother.exception.BusinessException;
import com.xmz.byuaicodemother.exception.ErrorCode;
import com.xmz.byuaicodemother.model.enums.CodeGenTypeEnum;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * AI 代码生成外观类，组合生成和保存功能
 */
@Service
@Slf4j
public class AiCodeGeneratorFacade {

    @Resource
    private AiCodeGeneratorService aiCodeGeneratorService;

    /**
     * 统一入口：根据类型生成并保存代码
     *
     * @param userMessage     用户提示词
     * @param codeGenTypeEnum 生成类型
     * @param appId           应用 id
     * @return 保存的目录
     */
    public File generateAndSaveCode(String userMessage, CodeGenTypeEnum codeGenTypeEnum, Long appId) {
        validateRequest(userMessage, codeGenTypeEnum, appId);
        String generationMessage = buildGenerationMessage(userMessage, codeGenTypeEnum, appId);
        return switch (codeGenTypeEnum) {
            case HTML -> {
                HtmlCodeResult result = aiCodeGeneratorService.generateHtmlCode(generationMessage);
                yield CodeFileSaverExecutor.executeSaver(result, CodeGenTypeEnum.HTML, appId);
            }
            case MULTI_FILE -> {
                MultiFileCodeResult result = aiCodeGeneratorService.generateMultiFileCode(generationMessage);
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
     * @param appId           应用 id
     */
    public Flux<String> generateAndSaveCodeStream(String userMessage, CodeGenTypeEnum codeGenTypeEnum, Long appId) {
        validateRequest(userMessage, codeGenTypeEnum, appId);
        // 订阅时读取当前应用的代码并调用模型，取消或校验失败的请求不会提前调用 AI。
        return Flux.defer(() -> {
            String generationMessage = buildGenerationMessage(userMessage, codeGenTypeEnum, appId);
            Flux<String> codeStream = switch (codeGenTypeEnum) {
                case HTML -> aiCodeGeneratorService.generateHtmlCodeStream(generationMessage);
                case MULTI_FILE -> aiCodeGeneratorService.generateMultiFileCodeStream(generationMessage);
            };
            return processCodeStream(codeStream, codeGenTypeEnum, generationMessage, appId);
        }).subscribeOn(Schedulers.boundedElastic());
    }

    private void validateRequest(String userMessage, CodeGenTypeEnum codeGenType, Long appId) {
        if (appId == null || appId <= 0 || StrUtil.isBlank(userMessage) || codeGenType == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "应用 id、提示词和代码生成类型不能为空");
        }
    }

    /**
     * 后续修改带上该应用当前代码，避免不同应用共享对话上下文。
     */
    private String buildGenerationMessage(String userMessage, CodeGenTypeEnum codeGenType, Long appId) {
        Path appDir = Path.of(AppConstant.CODE_OUTPUT_ROOT_DIR, codeGenType.getValue() + "_" + appId);
        if (!Files.isRegularFile(appDir.resolve("index.html"))) {
            return userMessage;
        }
        List<String> filenames = codeGenType == CodeGenTypeEnum.HTML
                ? List.of("index.html") : List.of("index.html", "style.css", "script.js");
        StringBuilder context = new StringBuilder("请根据本次需求修改以下网站代码，并返回修改后的完整文件。\n当前网站代码：\n");
        try {
            for (String filename : filenames) {
                Path file = appDir.resolve(filename);
                if (Files.isRegularFile(file)) {
                    context.append("\n文件：").append(filename).append("\n")
                            .append(Files.readString(file, StandardCharsets.UTF_8)).append("\n");
                }
            }
        } catch (IOException e) {
            log.error("读取应用代码失败，appId={}", appId, e);
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "读取应用代码失败");
        }
        return context.append("\n本次修改需求：\n").append(userMessage).toString();
    }

    /**
     * 通用流式代码处理方法
     *
     * @param codeStream  代码流
     * @param codeGenType 代码生成类型
     * @param userMessage 原始需求，用于缺失文件补生成
     * @param appId       应用 id
     * @return 流式响应
     */
    private Flux<String> processCodeStream(Flux<String> codeStream, CodeGenTypeEnum codeGenType,
                                           String userMessage, Long appId) {
        return Flux.defer(() -> {
            // 每次订阅分别收集，避免多次订阅时拼接到上一次的内容。
            StringBuilder codeBuilder = new StringBuilder();
            return codeStream.publishOn(Schedulers.boundedElastic()).doOnNext(codeBuilder::append).concatWith(Flux.defer(() -> {
                String completeCode = codeBuilder.toString();
                Object parsedResult = CodeParserExecutor.executeParser(completeCode, codeGenType);
                Flux<String> supplement = codeGenType == CodeGenTypeEnum.MULTI_FILE
                        ? completeMissingMultiFileCode((MultiFileCodeResult) parsedResult, userMessage, completeCode)
                        : Flux.empty();
                // 补生成结束后再保存；异常交给订阅者，避免保存失败而测试仍通过。
                return supplement.concatWith(Mono.<String>fromRunnable(() -> {
                    File savedDir = CodeFileSaverExecutor.executeSaver(parsedResult, codeGenType, appId);
                    log.info("保存成功，路径为：{}", savedDir.getAbsolutePath());
                }).subscribeOn(Schedulers.boundedElastic()));
            })).doOnError(e -> log.error("生成或保存失败: {}", e.getMessage(), e));
        });
    }

    /**
     * 多文件模式下补生成缺失的 CSS、JS，最多请求一次，并保留已有的有效文件。
     *
     * @param result       已解析的结果，补生成成功后将缺失内容合并到此对象
     * @param userMessage  原始需求
     * @param completeCode 首次生成的完整响应，用于提供补生成上下文
     * @return 仅包含补充代码块的响应；文件齐全时返回空流
     */
    private Flux<String> completeMissingMultiFileCode(MultiFileCodeResult result, String userMessage, String completeCode) {
        if (StrUtil.isBlank(result.getHtmlCode())) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "模型未返回完整的 HTML 代码块");
        }
        boolean missingCss = StrUtil.isBlank(result.getCssCode());
        boolean missingJs = StrUtil.isBlank(result.getJsCode());
        if (!missingCss && !missingJs) {
            return Flux.empty();
        }
        String missingFiles = (missingCss ? "style.css " : "") + (missingJs ? "script.js" : "");
        log.info("上次生成缺少以下文件：{}，反馈 AI 补生成一次", missingFiles);
        String feedback = userMessage + "\n上次生成缺少以下文件：" + missingFiles
                + "\n请补全缺失文件，与已有 HTML 的类名、ID 和已有代码保持一致。"
                + "只输出缺失文件的完整 css 或 javascript Markdown 代码块，必须闭合代码块，不要重新输出 HTML。"
                + "\n已有生成结果：\n" + completeCode;
        // 独立解析补充响应，只合并缺失的文件。
        return aiCodeGeneratorService.generateMultiFileCodeStream(feedback)
                .collectList().map(chunks -> {
                    MultiFileCodeResult correction = (MultiFileCodeResult) CodeParserExecutor.executeParser(
                            String.join("", chunks), CodeGenTypeEnum.MULTI_FILE);
                    StringBuilder addedCode = new StringBuilder();
                    if (missingCss) {
                        if (StrUtil.isBlank(correction.getCssCode())) {
                            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "补生成后仍缺少完整的 CSS 代码块");
                        }
                        result.setCssCode(correction.getCssCode());
                        addedCode.append("\n\n```css\n").append(result.getCssCode()).append("\n```");
                    }
                    if (missingJs) {
                        if (StrUtil.isBlank(correction.getJsCode())) {
                            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "补生成后仍缺少完整的 JavaScript 代码块");
                        }
                        result.setJsCode(correction.getJsCode());
                        addedCode.append("\n\n```javascript\n").append(result.getJsCode()).append("\n```");
                    }
                    return addedCode.toString();
                }).flux();
    }

}
