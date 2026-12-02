package com.xmz.byuaicodemother.ai.tools;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolMemoryId;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;

@Component
public class FileDeleteTool extends BaseTool {

    public FileDeleteTool() {
        super("deleteFile", "删除文件", "relativeFilePath");
    }

    @Tool("删除当前 Vue 工程内一个不再需要的普通文件")
    public String deleteFile(@P("待删除文件的相对路径") String relativeFilePath, @ToolMemoryId Long appId) {
        return run(appId, () -> {
            Path path = ProjectFiles.resolve(appId, relativeFilePath, false);
            ProjectFiles.requireFile(path);
            Files.delete(path);
            return "文件删除成功: " + relativeFilePath;
        });
    }
}
