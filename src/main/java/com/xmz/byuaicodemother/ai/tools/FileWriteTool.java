package com.xmz.byuaicodemother.ai.tools;

import com.xmz.byuaicodemother.constant.AppConstant;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolMemoryId;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * 文件写入工具
 * 支持 AI 通过工具调用的方式写入文件
 */
@Slf4j
public class FileWriteTool {

    @Tool("写入文件到指定路径")
    public String writeFile(
            @P("文件的相对路径")
            String relativeFilePath,
            @P("要写入文件的内容")
            String content,
            @ToolMemoryId Long appId
    ) {
        try {
            if (appId == null || appId <= 0 || relativeFilePath == null || content == null) {
                return "文件写入失败：需要应用 ID、工程相对路径和内容";
            }

            Path relative = Path.of(relativeFilePath).normalize();
            String firstSegment = relative.getName(0).toString();
            if (relative.getRoot() != null || firstSegment.isEmpty() || firstSegment.equals("..")
                    || firstSegment.equalsIgnoreCase("dist") || firstSegment.equalsIgnoreCase("node_modules")) {
                return "文件写入失败：请使用 Vue 工程内的源码相对路径";
            }
            Path generatedRoot = Files.createDirectories(Path.of(AppConstant.CODE_OUTPUT_ROOT_DIR)).toRealPath();
            Path projectRoot = generatedRoot.resolve("vue_project_" + appId);
            Path path = projectRoot.resolve(relative);
            for (Path current = path; !current.equals(generatedRoot); current = current.getParent()) {
                if (Files.exists(current, LinkOption.NOFOLLOW_LINKS)
                        && (!current.toRealPath().equals(current) || Files.isSymbolicLink(current))) {
                    return "文件写入失败：工程路径包含链接";
                }
            }
            Files.createDirectories(path.getParent());
            Files.writeString(path, content, StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS);
            log.info("成功写入 Vue 工程文件，appId={}，文件={}", appId, relative);
            return "文件写入成功: " + relativeFilePath;
        } catch (IOException | IllegalArgumentException e) {
            log.error("Vue 工程文件写入失败，appId={}", appId, e);
            return "文件写入失败: " + relativeFilePath;
        }
    }
}
