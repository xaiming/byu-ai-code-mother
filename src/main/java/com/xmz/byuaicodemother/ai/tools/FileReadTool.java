package com.xmz.byuaicodemother.ai.tools;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolMemoryId;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;

@Component
public class FileReadTool extends BaseTool {

    public FileReadTool() {
        super("readFile", "读取文件", "relativeFilePath");
    }

    @Tool("读取当前 Vue 工程内 UTF-8 源码文件的完整内容")
    public String readFile(@P("文件的相对路径") String relativeFilePath, @ToolMemoryId Long appId) {
        return run(appId, () -> {
            Path path = ProjectFiles.resolve(appId, relativeFilePath, false);
            ProjectFiles.requireFile(path);
            return "文件内容：\n" + Files.readString(path);
        });
    }
}
