package com.xmz.byuaicodemother.ai.tools;

import cn.hutool.json.JSONObject;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolMemoryId;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

@Component
public class FileWriteTool extends BaseTool {

    public FileWriteTool() {
        super("writeFile", "写入文件", "relativeFilePath");
    }

    @Tool("在当前 Vue 工程创建文件，或用完整内容覆盖现有文件")
    public String writeFile(
            @P("文件的相对路径")
            String relativeFilePath,
            @P("要写入文件的内容")
            String content,
            @ToolMemoryId Long appId
    ) {
        return run(appId, () -> {
            if (content == null) {
                throw new IllegalArgumentException("需要文件内容");
            }
            Path path = ProjectFiles.resolve(appId, relativeFilePath, false);
            if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
                ProjectFiles.requireFile(path);
            }
            Files.createDirectories(path.getParent());
            ProjectFiles.write(path, content);
            return "文件写入成功: " + relativeFilePath;
        });
    }

    @Override
    protected String formatDetails(String path, JSONObject arguments) {
        return "\n" + codeBlock(path, arguments.getStr("content", ""));
    }
}
