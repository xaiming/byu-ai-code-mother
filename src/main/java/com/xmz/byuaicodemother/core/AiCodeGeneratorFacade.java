package com.xmz.byuaicodemother.core;

import com.xmz.byuaicodemother.ai.AiCodeGeneratorService;
import cn.hutool.core.util.StrUtil;
import com.xmz.byuaicodemother.ai.model.HtmlCodeResult;
import com.xmz.byuaicodemother.ai.model.MultiFileCodeResult;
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
     * @return 保存的目录
     */
    public File generateAndSaveCode(String userMessage, CodeGenTypeEnum codeGenTypeEnum) {
        if (codeGenTypeEnum == null) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "生成类型为空");
        }
        //判断类型是单文件还是多文件
        return switch (codeGenTypeEnum) {
            //单文件
            case HTML -> generateAndSaveHtmlCode(userMessage);
            //多文件
            case MULTI_FILE -> generateAndSaveMultiFileCode(userMessage);
            default -> {
                String errorMessage = "不支持的生成类型：" + codeGenTypeEnum.getValue();
                throw new BusinessException(ErrorCode.SYSTEM_ERROR, errorMessage);
            }
        };
    }

    /**
     * 生成 HTML 模式的代码并保存
     *
     * @param userMessage 用户提示词
     * @return 保存的目录
     */
    private File generateAndSaveHtmlCode(String userMessage) {
        //调用大模型服务返回的值保存为HtmlCodeResult对象
        HtmlCodeResult result = aiCodeGeneratorService.generateHtmlCode(userMessage);
        //写入文件
        return CodeFileSaver.saveHtmlCodeResult(result);
    }

    /**
     * 生成多文件模式的代码并保存
     *
     * @param userMessage 用户提示词
     * @return 保存的目录
     */
    private File generateAndSaveMultiFileCode(String userMessage) {
        MultiFileCodeResult result = aiCodeGeneratorService.generateMultiFileCode(userMessage);
        return CodeFileSaver.saveMultiFileCodeResult(result);
    }

    /**
     * 统一入口：根据类型生成并保存代码（流式）
     *
     * @param userMessage     用户提示词
     * @param codeGenTypeEnum 生成类型
     * @return 保存的目录
     */
    public Flux<String> generateAndSaveCodeStream(String userMessage, CodeGenTypeEnum codeGenTypeEnum) {
        if (codeGenTypeEnum == null) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "生成类型为空");
        }
        return switch (codeGenTypeEnum) {
            case HTML -> generateAndSaveHtmlCodeStream(userMessage);
            case MULTI_FILE -> generateAndSaveMultiFileCodeStream(userMessage);
            default -> {
                String errorMessage = "不支持的生成类型：" + codeGenTypeEnum.getValue();
                throw new BusinessException(ErrorCode.SYSTEM_ERROR, errorMessage);
            }
        };
    }

    /**
     * 生成 HTML 模式的代码并保存（流式）
     */
    private Flux<String> generateAndSaveHtmlCodeStream(String userMessage) {

        return Flux.defer(() -> {

            // 用于累积 AI 生成的代码
            StringBuilder codeBuilder = new StringBuilder();

            return aiCodeGeneratorService
                    .generateHtmlCodeStream(userMessage)

                    // 每次收到 AI 返回的文本片段，就进行累积
                    .doOnNext(codeBuilder::append)

                    // AI 正常生成结束后，执行文件保存
                    .concatWith(
                            Mono.fromRunnable(() -> {

                                        // 获取完整代码
                                        String completeHtmlCode = codeBuilder.toString();

                                        // 解析 HTML 代码
                                        HtmlCodeResult htmlCodeResult =
                                                CodeParser.parseHtmlCode(completeHtmlCode);

                                        // 保存 HTML 文件
                                        File file = CodeFileSaver.saveHtmlCodeResult(
                                                htmlCodeResult
                                        );

                                        log.info("HTML 代码写入成功，地址：{}",
                                                file.getAbsolutePath());

                                    })
                                    // 将阻塞 IO 放到专用线程池
                                    .subscribeOn(Schedulers.boundedElastic())

                                    // 保存完成后不额外发送文本
                                    .thenMany(Flux.<String>empty())
                    )

                    // 统一处理生成和保存异常
                    .doOnError(e ->
                            log.error("HTML 代码生成或保存失败", e)
                    );
        });
    }

    /**
     * 生成多文件模式的代码并保存（流式）
     */
//    private Flux<String> generateAndSaveMultiFileCodeStream(String userMessage) {
//
//        return Flux.defer(() -> {
//
//            // 用于累积 AI 生成的代码
//            StringBuilder codeBuilder = new StringBuilder();
//
//            return aiCodeGeneratorService
//                    .generateMultiFileCodeStream(userMessage)
//
//                    // 累积 AI 返回的文本
////                    .doOnNext(codeBuilder::append)
//                    .doOnNext(chunk->codeBuilder.append(chunk))
//
//
//                    // AI 正常生成结束后，解析并保存
//                    .concatWith(
//                            Mono.fromRunnable(() -> {
//
//                                        // 获取完整代码
//                                        String completeCode = codeBuilder.toString();
//
//                                        // 解析 HTML、CSS、JS
//                                        MultiFileCodeResult multiFileCodeResult =
//                                                CodeParser.parseMultiFileCode(completeCode);
//
//                                        // 保存多文件代码
//                                        File file = CodeFileSaver.saveMultiFileCodeResult(
//                                                multiFileCodeResult
//                                        );
//
//                                        log.info("多文件代码写入成功，地址：{}",
//                                                file.getAbsolutePath());
//
//                                    })
//                                    .subscribeOn(Schedulers.boundedElastic())
//                                    .thenMany(Flux.<String>empty())
//                    )
//
//                    .doOnError(e ->
//                            log.error("多文件代码生成或保存失败", e)
//                    );
//        });
//    }


    /**
     * 生成多文件模式的代码并保存（流式）
     *
     * @param userMessage 用户提示词
     * @return 保存的目录
     */
    private Flux<String> generateAndSaveMultiFileCodeStream(String userMessage) {
        return Flux.defer(() -> {
            // 每次订阅独立收集，避免重复订阅时混入上一次生成的片段。
            StringBuilder codeBuilder = new StringBuilder();
            return aiCodeGeneratorService.generateMultiFileCodeStream(userMessage)
                    .doOnNext(codeBuilder::append)
                    .concatWith(Flux.defer(() -> {
                        MultiFileCodeResult parsed = CodeParser.parseMultiFileCode(codeBuilder.toString());
                        if (StrUtil.isBlank(parsed.getHtmlCode())) {
                            return Flux.error(new BusinessException(ErrorCode.OPERATION_ERROR, "未生成有效HTML，无法补全资源文件"));
                        }
                        boolean missingCss = StrUtil.isBlank(parsed.getCssCode());
                        boolean missingJs = StrUtil.isBlank(parsed.getJsCode());
                        Mono<MultiFileCodeResult> completeResult = Mono.just(parsed);
                        if (missingCss || missingJs) {
                            String missing = missingCss && missingJs ? "style.css、script.js" : missingCss ? "style.css" : "script.js";
                            log.info("生成结果缺少{}，反馈AI重新生成一次", missing);
                            String feedback = userMessage + "\n\n上次生成缺少以下文件：" + missing
                                    + "。HTML和其他有效文件已经生成，本次只补齐缺失文件，不要重新输出或改写已有文件。"
                                    + "style.css使用css代码块，script.js使用javascript代码块，每个代码块必须闭合且有实际代码。"
                                    + "不要输出解释文字，代码必须与以下已有页面的结构、类名和ID匹配。已有输出如下：\n" + codeBuilder;
                            // 复用原接口，仅补生成一次；不覆盖首轮已经有效的文件。
                            completeResult = aiCodeGeneratorService.generateMultiFileCodeStream(feedback)
                                    .collectList().map(chunks -> {
                                        MultiFileCodeResult regenerated = CodeParser.parseMultiFileCode(String.join("", chunks));
                                        if (missingCss) parsed.setCssCode(regenerated.getCssCode());
                                        if (missingJs) parsed.setJsCode(regenerated.getJsCode());
                                        return parsed;
                                    });
                        }
                        return completeResult.flatMapMany(complete -> Mono.fromCallable(() -> {
                                    // 补全仍缺文件时，保存器会抛异常，不再吞掉错误或继续重试。
                                    File savedDir = CodeFileSaver.saveMultiFileCodeResult(complete);
                                    log.info("多文件保存成功，路径为：{}", savedDir.getAbsolutePath());
                                    return complete;
                                }).subscribeOn(Schedulers.boundedElastic())
                                .flatMapMany(saved -> {
                                    // 首轮文本已发送，只追加补齐的文件，不重复发送HTML。
                                    String extra = "";
                                    if (missingCss) extra += "\n\n```css\n" + saved.getCssCode() + "\n```";
                                    if (missingJs) extra += "\n\n```javascript\n" + saved.getJsCode() + "\n```";
                                    return extra.isEmpty() ? Flux.<String>empty() : Flux.just(extra);
                                }));
                    }))
                    .doOnError(error -> log.error("多文件代码生成或保存失败", error));
        });
    }

}
