package com.xmz.byuaicodemother.ai.tools;

import cn.hutool.json.JSONObject;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolMemoryId;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;

@Component
public class FileModifyTool extends BaseTool {

    public FileModifyTool() {
        super("modifyFile", "修改文件", "relativeFilePath");
    }

    @Tool("用新内容替换当前 Vue 源码文件中唯一匹配的旧片段")
    public String modifyFile(
            @P("文件的相对路径") String relativeFilePath,
            @P("从文件读取的非空旧片段，包含足够上下文以唯一定位") String oldContent,
            @P("完整替换片段，可为空字符串以移除该片段") String newContent,
            @ToolMemoryId Long appId
    ) {
        return run(appId, () -> {
            if (oldContent == null || oldContent.isEmpty() || newContent == null) {
                throw new IllegalArgumentException("需要非空的旧片段和替换内容");
            }
            Path path = ProjectFiles.resolve(appId, relativeFilePath, false);
            ProjectFiles.requireFile(path);
            String original = Files.readString(path);
            int firstLineBreak = original.indexOf('\n');
            boolean windowsNewlines = firstLineBreak > 0 && original.charAt(firstLineBreak - 1) == '\r';
            String oldText = original.contains(oldContent) || !windowsNewlines ? oldContent : toCrLf(oldContent);
            int start = original.indexOf(oldText);
            if (start < 0 || original.indexOf(oldText, start + 1) >= 0) {
                throw new IllegalArgumentException("旧片段须在文件中唯一出现，请重新读取文件并提供足够的上下文");
            }
            String replacement = windowsNewlines ? toCrLf(newContent) : newContent;
            if (!oldText.equals(replacement)) {
                ProjectFiles.write(path, original.substring(0, start) + replacement
                        + original.substring(start + oldText.length()));
            }
            return "文件修改成功: " + relativeFilePath;
        });
    }

    private static String toCrLf(String text) {
        return text.replace("\r\n", "\n").replace("\n", "\r\n");
    }

    @Override
    protected String formatDetails(String path, JSONObject arguments) {
        return "\n\n替换前\n" + codeBlock(path, arguments.getStr("oldContent", ""))
                + "\n\n替换后\n" + codeBlock(path, arguments.getStr("newContent", ""));
    }
}
