package com.xmz.byuaicodemother.ai.tools;

import cn.hutool.core.io.FileUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Getter
@Slf4j
public abstract class BaseTool {

    private static final String FAILURE_PREFIX = "工具执行失败：";
    private static final Pattern BACKTICKS = Pattern.compile("`+");
    private static final Pattern LANGUAGE = Pattern.compile("[a-zA-Z0-9_-]+");

    private final String name;
    private final String displayName;
    private final String pathArgument;

    protected BaseTool(String name, String displayName, String pathArgument) {
        this.name = name;
        this.displayName = displayName;
        this.pathArgument = pathArgument;
    }

    public final String formatResult(JSONObject arguments, String result, boolean failed) {
        String path = pathArgument == null ? "" : StrUtil.blankToDefault(arguments.getStr(pathArgument), "项目根目录");
        String heading = "[工具调用] " + displayName + (path.isEmpty() ? "" : " " + path.replaceAll("\\p{Cntrl}", " "));
        if (StrUtil.isBlank(result)) {
            return heading + "\n" + FAILURE_PREFIX + "未返回结果";
        }
        if (result.startsWith(FAILURE_PREFIX)) {
            return heading + "\n" + result;
        }
        if (failed) {
            return heading + "\n" + FAILURE_PREFIX + "请检查工具参数和文件状态";
        }
        return heading + formatDetails(path, arguments);
    }

    protected String formatDetails(String path, JSONObject arguments) {
        return "";
    }

    protected static String codeBlock(String path, String content) {
        String language = StrUtil.nullToEmpty(FileUtil.getSuffix(path));
        Matcher matcher = BACKTICKS.matcher(content);
        int fenceLength = 3;
        while (matcher.find()) {
            fenceLength = Math.max(fenceLength, matcher.group().length() + 1);
        }
        String fence = "`".repeat(fenceLength);
        String label = LANGUAGE.matcher(language).matches() ? language : "";
        return fence + label + "\n" + content + "\n" + fence;
    }

    protected final String run(Long appId, FileOperation operation) {
        try {
            return operation.run();
        } catch (InvalidPathException e) {
            return FAILURE_PREFIX + "源码路径格式无效";
        } catch (IllegalArgumentException e) {
            return FAILURE_PREFIX + e.getMessage();
        } catch (IOException e) {
            log.warn("{}失败，appId={}", displayName, appId, e);
            return FAILURE_PREFIX + displayName + "未完成，请检查源码路径和文件状态";
        }
    }

    @FunctionalInterface
    protected interface FileOperation {
        String run() throws IOException;
    }
}
