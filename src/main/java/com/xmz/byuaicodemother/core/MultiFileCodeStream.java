package com.xmz.byuaicodemother.core;

import com.xmz.byuaicodemother.ai.model.MultiFileCodeResult;
import com.xmz.byuaicodemother.core.parser.MultiFileCodeParser;
import com.xmz.byuaicodemother.core.saver.CodeFileSaverExecutor;
import com.xmz.byuaicodemother.exception.BusinessException;
import com.xmz.byuaicodemother.exception.ErrorCode;
import com.xmz.byuaicodemother.model.enums.CodeGenTypeEnum;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Function;

final class MultiFileCodeStream {

    private static final int MAX_REPAIR_ATTEMPTS = 2;
    private static final String TEXT_ONLY_PREFIX = "【仅回答】";
    private static final MultiFileCodeParser PARSER = new MultiFileCodeParser();

    private MultiFileCodeStream() {
    }

    static Flux<String> complete(Flux<String> original, String userPrompt, long appId,
                                 Function<String, Flux<String>> requestRepair,
                                 BiConsumer<String, String> recordRepairedReply) {
        return Flux.defer(() -> {
            StringBuilder reply = new StringBuilder();
            List<String> pendingChunks = new ArrayList<>();
            return original.concatMapIterable(chunk -> {
                int previousLength = reply.length();
                reply.append(chunk);
                if (!pendingChunks.isEmpty() || previousLength == 0) {
                    pendingChunks.add(chunk);
                    // 直到三个代码块都闭合才展示，避免不完整的文件出现在本轮回复。
                    int fence = reply.indexOf("```", Math.max(0, previousLength - 3));
                    if (fence < 0 || reply.indexOf("\n", fence + 3) < 0
                            || !missingFiles(PARSER.parseCode(reply.substring(0, reply.lastIndexOf("\n") + 1))).isEmpty()) {
                        return List.of();
                    }
                    List<String> ready = List.copyOf(pendingChunks);
                    pendingChunks.clear();
                    return ready;
                }
                return List.of(chunk);
            }).concatWith(Flux.defer(() -> {
                String originalReply = reply.toString();
                MultiFileCodeResult files = PARSER.parseCode(originalReply);
                if (missingFiles(files).isEmpty()) {
                    CodeFileSaverExecutor.executeSaver(files, CodeGenTypeEnum.MULTI_FILE, appId);
                    return Flux.fromIterable(pendingChunks);
                }
                if (originalReply.stripLeading().startsWith(TEXT_ONLY_PREFIX)
                        && !originalReply.contains("```")) {
                    String answer = originalReply.stripLeading().substring(TEXT_ONLY_PREFIX.length()).stripLeading();
                    return Flux.just(answer);
                }
                return repair(files, userPrompt, requestRepair, MAX_REPAIR_ATTEMPTS).map(complete -> {
                    CodeFileSaverExecutor.executeSaver(complete, CodeGenTypeEnum.MULTI_FILE, appId);
                    String repairedReply = format(complete);
                    recordRepairedReply.accept(originalReply, repairedReply);
                    return repairedReply;
                });
            }));
        });
    }

    private static Mono<MultiFileCodeResult> repair(MultiFileCodeResult files, String userPrompt,
                                                    Function<String, Flux<String>> requestRepair, int attempts) {
        List<String> missing = missingFiles(files);
        if (missing.isEmpty()) {
            return Mono.just(files);
        }
        if (attempts == 0) {
            return Mono.error(new BusinessException(ErrorCode.OPERATION_ERROR,
                    "多文件生成未完成，缺少 " + String.join("、", missing) + "，请重试"));
        }
        String repairPrompt = """
                【缺少的文件】
                %s

                【用户的原始需求】
                %s

                【已经生成的文件】
                %s
                """.formatted(String.join("、", missing), userPrompt, format(files));
        return requestRepair.apply(repairPrompt)
                .collect(StringBuilder::new, StringBuilder::append)
                .flatMap(reply -> {
                    MultiFileCodeResult supplement = PARSER.parseCode(reply.toString());
                    // 只接收缺失的文件，保留本轮已生成的内容。
                    if (files.getHtmlCode() == null) files.setHtmlCode(supplement.getHtmlCode());
                    if (files.getCssCode() == null) files.setCssCode(supplement.getCssCode());
                    if (files.getJsCode() == null) files.setJsCode(supplement.getJsCode());
                    return repair(files, userPrompt, requestRepair, attempts - 1);
                });
    }

    private static List<String> missingFiles(MultiFileCodeResult files) {
        List<String> missing = new ArrayList<>(3);
        if (files.getHtmlCode() == null) missing.add("index.html");
        if (files.getCssCode() == null) missing.add("style.css");
        if (files.getJsCode() == null) missing.add("script.js");
        return missing;
    }

    private static String format(MultiFileCodeResult files) {
        StringBuilder text = new StringBuilder();
        appendFile(text, "index.html", "html", files.getHtmlCode());
        appendFile(text, "style.css", "css", files.getCssCode());
        appendFile(text, "script.js", "javascript", files.getJsCode());
        return text.toString().stripTrailing();
    }

    private static void appendFile(StringBuilder text, String name, String language, String code) {
        if (code == null) return;
        String fence = "```";
        while (code.contains(fence)) fence += "`";
        text.append(name).append('\n').append(fence).append(language).append('\n')
                .append(code).append('\n').append(fence).append("\n\n");
    }
}
