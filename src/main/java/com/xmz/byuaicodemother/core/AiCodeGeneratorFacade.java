package com.xmz.byuaicodemother.core;

import com.xmz.byuaicodemother.ai.AiCodeGeneratorService;
import cn.hutool.core.util.StrUtil;
import com.xmz.byuaicodemother.ai.AiCodeGeneratorServiceFactory;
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
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

/**
 * AI 代码生成外观类，组合生成和保存功能
 */
@Service
@Slf4j
public class AiCodeGeneratorFacade {

    private static final Pattern HTML_DOCUMENT = Pattern.compile(
            "(?is)\\A\\s*(?:<!doctype\\s+html\\s*>\\s*)?<html(?:\\s[^>]*)?>.*</html\\s*>\\s*\\z");

    @Resource
    private AiCodeGeneratorServiceFactory aiCodeGeneratorServiceFactory;

    // 根据 appId 获取对应的 AI 服务实例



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
        AiCodeGeneratorService aiCodeGeneratorService = aiCodeGeneratorServiceFactory.getAiCodeGeneratorService(appId);
//        String generationMessage = buildGenerationMessage(userMessage, codeGenTypeEnum, appId);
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
     * @param appId           应用 id
     */
    public Flux<String> generateAndSaveCodeStream(String userMessage, CodeGenTypeEnum codeGenTypeEnum, Long appId) {
        return generateAndSaveCodeStream(userMessage, codeGenTypeEnum, appId, null);
    }

    public Flux<String> generateAndSaveCodeStream(String userMessage, CodeGenTypeEnum codeGenTypeEnum, Long appId,
                                                 Runnable onChatReply) {
        validateRequest(userMessage, codeGenTypeEnum, appId);
        return Flux.defer(() -> {
            AiCodeGeneratorService aiCodeGeneratorService = aiCodeGeneratorServiceFactory.getAiCodeGeneratorService(appId);
            Flux<String> codeStream = switch (codeGenTypeEnum) {
                case HTML -> aiCodeGeneratorService.generateHtmlCodeStream(userMessage);
                case MULTI_FILE -> aiCodeGeneratorService.generateMultiFileCodeStream(userMessage);
            };
            return processCodeStream(codeStream, codeGenTypeEnum, aiCodeGeneratorService, appId, onChatReply);
        }).subscribeOn(Schedulers.boundedElastic());
    }

    private void validateRequest(String userMessage, CodeGenTypeEnum codeGenType, Long appId) {
        if (appId == null || appId <= 0 || StrUtil.isBlank(userMessage) || codeGenType == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "应用 id、提示词和代码生成类型不能为空");
        }
    }
    private Flux<String> processCodeStream(Flux<String> codeStream, CodeGenTypeEnum codeGenType,
                                           AiCodeGeneratorService aiCodeGeneratorService, Long appId,
                                           Runnable onChatReply) {
        StringBuilder content = new StringBuilder();
        return codeStream.publishOn(Schedulers.boundedElastic()).doOnNext(content::append).concatWith(Flux.defer(() -> {
            Object parsedResult = CodeParserExecutor.executeParser(content.toString(), codeGenType);
            if (onChatReply != null) {
                if (parsedResult instanceof MultiFileCodeResult files && !isHtmlDocument(files.getHtmlCode())) {
                    files.setHtmlCode(null);
                }
                if (!hasWebsiteFiles(parsedResult)) {
                    onChatReply.run();
                    return Flux.empty();
                }
            }
            Flux<String> continuation = Flux.empty();
            if (parsedResult instanceof MultiFileCodeResult result) {
                if (StrUtil.isAllBlank(result.getHtmlCode(), result.getCssCode(), result.getJsCode())) {
                    throw new BusinessException(ErrorCode.SYSTEM_ERROR, "模型未返回可保存的代码块");
                }
                Path appDir = Path.of(AppConstant.CODE_OUTPUT_ROOT_DIR, codeGenType.getValue() + "_" + appId);
                result.setHtmlCode(useSavedCode(result.getHtmlCode(), appDir.resolve("index.html")));
                result.setCssCode(useSavedCode(result.getCssCode(), appDir.resolve("style.css")));
                result.setJsCode(useSavedCode(result.getJsCode(), appDir.resolve("script.js")));
                if (StrUtil.isBlank(result.getHtmlCode())) {
                    throw new BusinessException(ErrorCode.SYSTEM_ERROR, "模型未返回完整的 HTML 代码块");
                }
                boolean missingCss = StrUtil.isBlank(result.getCssCode());
                boolean missingJs = StrUtil.isBlank(result.getJsCode());
                if (missingCss || missingJs) {
                    String missingFiles = ((missingCss ? "style.css " : "") + (missingJs ? "script.js" : "")).trim();
                    String feedback = "上次生成缺少以下文件：" + missingFiles
                            + "。请结合刚才的需求和代码继续生成，只返回这些缺失文件的完整 Markdown 代码块。";
                    continuation = aiCodeGeneratorService.generateMultiFileCodeStream(feedback)
                            .collect(StringBuilder::new, StringBuilder::append).map(response -> {
                                MultiFileCodeResult added = (MultiFileCodeResult) CodeParserExecutor.executeParser(
                                        response.toString(), codeGenType);
                                StringBuilder blocks = new StringBuilder();
                                if (missingCss) {
                                    if (StrUtil.isBlank(added.getCssCode())) {
                                        throw new BusinessException(ErrorCode.SYSTEM_ERROR, "补生成后仍缺少完整的 CSS 代码块");
                                    }
                                    result.setCssCode(added.getCssCode());
                                    blocks.append("\n\n```css\n").append(added.getCssCode()).append("\n```");
                                }
                                if (missingJs) {
                                    if (StrUtil.isBlank(added.getJsCode())) {
                                        throw new BusinessException(ErrorCode.SYSTEM_ERROR, "补生成后仍缺少完整的 JavaScript 代码块");
                                    }
                                    result.setJsCode(added.getJsCode());
                                    blocks.append("\n\n```javascript\n").append(added.getJsCode()).append("\n```");
                                }
                                return blocks.toString();
                            }).flux();
                }
            }
            return continuation.concatWith(Mono.<String>fromRunnable(() -> {
                File savedDir = CodeFileSaverExecutor.executeSaver(parsedResult, codeGenType, appId);
                log.info("保存成功，路径为：{}", savedDir.getAbsolutePath());
            }).subscribeOn(Schedulers.boundedElastic()));
        })).doOnError(e -> log.error("生成或保存失败: {}", e.getMessage(), e));
    }

    private boolean hasWebsiteFiles(Object result) {
        return switch (result) {
            case HtmlCodeResult singleFile -> isHtmlDocument(singleFile.getHtmlCode());
            case MultiFileCodeResult multiFile -> !StrUtil.isAllBlank(
                    multiFile.getHtmlCode(), multiFile.getCssCode(), multiFile.getJsCode());
            default -> false;
        };
    }

    private boolean isHtmlDocument(String html) {
        return html != null && HTML_DOCUMENT.matcher(html).matches();
    }

    private String useSavedCode(String generatedCode, Path file) {
        if (StrUtil.isNotBlank(generatedCode) || !Files.isRegularFile(file)) {
            return generatedCode;
        }
        try {
            return Files.readString(file);
        } catch (IOException e) {
            log.error("读取应用文件失败: {}", file, e);
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "读取应用文件失败：" + file.getFileName());
        }
    }
}
