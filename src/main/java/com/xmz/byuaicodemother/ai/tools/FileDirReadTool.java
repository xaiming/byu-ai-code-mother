package com.xmz.byuaicodemother.ai.tools;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolMemoryId;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;

@Component
public class FileDirReadTool extends BaseTool {

    public FileDirReadTool() {
        super("readDir", "读取目录", "relativeDirPath");
    }

    @Tool("列出当前 Vue 工程内指定目录的源码文件和子目录")
    public String readDir(@P(value = "子目录的相对路径，留空读取工程根目录", required = false) String relativeDirPath,
                          @ToolMemoryId Long appId) {
        return run(appId, () -> {
            Path directory = ProjectFiles.resolve(appId, relativeDirPath == null ? "" : relativeDirPath, true);
            if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
                throw new IllegalArgumentException("目录不存在或不是普通目录");
            }
            List<String> entries = new ArrayList<>();
            Files.walkFileTree(directory, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attributes) throws IOException {
                    if (dir.equals(directory)) {
                        return FileVisitResult.CONTINUE;
                    }
                    if (ProjectFiles.isExcluded(dir) || ProjectFiles.isLink(dir)) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    entries.add(relativeName(directory, dir) + "/");
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                    if (attributes.isRegularFile() && !ProjectFiles.isExcluded(file) && !ProjectFiles.isLink(file)) {
                        entries.add(relativeName(directory, file));
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
            entries.sort(String::compareTo);
            return "目录内容（相对于所选目录）：\n" + String.join("\n", entries);
        });
    }

    private static String relativeName(Path directory, Path entry) {
        return directory.relativize(entry).toString().replace('\\', '/');
    }
}
