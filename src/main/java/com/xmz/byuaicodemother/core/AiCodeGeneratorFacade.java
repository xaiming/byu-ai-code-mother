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
        Object result = switch (codeGenTypeEnum) {
            case HTML -> aiCodeGeneratorService.generateHtmlCode(userMessage);
            case MULTI_FILE -> aiCodeGeneratorService.generateMultiFileCode(userMessage);
        };
        return CodeFileSaverExecutor.executeSaver(result, codeGenTypeEnum, appId);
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
        return Flux.defer(() -> {
            AiCodeGeneratorService aiCodeGeneratorService = aiCodeGeneratorServiceFactory.getAiCodeGeneratorService(appId);
            Flux<String> codeStream = switch (codeGenTypeEnum) {
                case HTML -> aiCodeGeneratorService.generateHtmlCodeStream(userMessage);
                case MULTI_FILE -> aiCodeGeneratorService.generateMultiFileCodeStream(userMessage);
            };
            return processCodeStream(codeStream, codeGenTypeEnum, appId);
        }).subscribeOn(Schedulers.boundedElastic());
    }

    private void validateRequest(String userMessage, CodeGenTypeEnum codeGenType, Long appId) {
        if (appId == null || appId <= 0 || StrUtil.isBlank(userMessage) || codeGenType == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "应用 id、提示词和代码生成类型不能为空");
        }
    }

    private Flux<String> processCodeStream(Flux<String> codeStream, CodeGenTypeEnum type, Long appId) {
        StringBuilder code = new StringBuilder();
        return codeStream.publishOn(Schedulers.boundedElastic()).doOnNext(code::append)
                .doOnComplete(() -> {
                    Object result = CodeParserExecutor.executeParser(code.toString(), type);
                    if (result instanceof MultiFileCodeResult files) {
                        if (!isHtmlDocument(files.getHtmlCode())) {
                            files.setHtmlCode(null);
                        }
                        if (StrUtil.isAllBlank(files.getHtmlCode(), files.getCssCode(), files.getJsCode())) {
                            return;
                        }
                        Path directory = Path.of(AppConstant.CODE_OUTPUT_ROOT_DIR, type.getValue() + "_" + appId);
                        files.setHtmlCode(useSavedCode(files.getHtmlCode(), directory.resolve("index.html")));
                        files.setCssCode(useSavedCode(files.getCssCode(), directory.resolve("style.css")));
                        files.setJsCode(useSavedCode(files.getJsCode(), directory.resolve("script.js")));
                    } else if (result instanceof HtmlCodeResult html && !isHtmlDocument(html.getHtmlCode())) {
                        return;
                    }
                    File savedDir = CodeFileSaverExecutor.executeSaver(result, type, appId);
                    log.info("保存成功，路径为：{}", savedDir.getAbsolutePath());
                });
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
