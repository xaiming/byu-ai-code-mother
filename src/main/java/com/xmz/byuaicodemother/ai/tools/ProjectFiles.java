package com.xmz.byuaicodemother.ai.tools;

import com.xmz.byuaicodemother.constant.AppConstant;
import com.xmz.byuaicodemother.model.enums.CodeGenTypeEnum;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Locale;
import java.util.Set;

final class ProjectFiles {

    private static final Set<String> EXCLUDED = Set.of("dist", "node_modules", ".git");

    private ProjectFiles() {
    }

    static Path resolve(Long appId, String relativePath, boolean allowRoot) throws IOException {
        if (appId == null || appId <= 0 || relativePath == null) {
            throw new IllegalArgumentException("需要有效的应用 ID 和工程相对路径");
        }
        Path relative = Path.of(relativePath.replace('\\', '/'));
        if (relative.getRoot() != null || relativePath.indexOf(':') >= 0) {
            throw new IllegalArgumentException("请使用 Vue 工程内的源码相对路径");
        }
        for (Path segment : relative) {
            String name = segment.toString();
            if (name.equals("..") || isExcluded(segment)
                    || (!name.equals(".") && (name.endsWith(".") || name.endsWith(" ")))) {
                throw new IllegalArgumentException("请使用 Vue 工程内的源码相对路径");
            }
        }
        relative = relative.normalize();
        if (!allowRoot && relative.toString().isBlank()) {
            throw new IllegalArgumentException("需要文件的相对路径");
        }

        Path outputRoot = Path.of(AppConstant.CODE_OUTPUT_ROOT_DIR).toAbsolutePath().normalize();
        if (Files.exists(outputRoot)) {
            outputRoot = outputRoot.toRealPath();
        }
        Path projectRoot = outputRoot.resolve(CodeGenTypeEnum.VUE_PROJECT.getValue() + "_" + appId);
        requireNoLink(projectRoot);
        Path target = projectRoot;
        for (Path segment : relative) {
            target = target.resolve(segment);
            requireNoLink(target);
        }
        return target;
    }

    private static void requireNoLink(Path path) throws IOException {
        if (isLink(path)) {
            throw new IllegalArgumentException("工程路径包含链接");
        }
    }

    static boolean isExcluded(Path path) {
        return EXCLUDED.contains(path.getFileName().toString().toLowerCase(Locale.ROOT));
    }

    static boolean isLink(Path path) throws IOException {
        try {
            BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            return attributes.isSymbolicLink() || !path.toRealPath().equals(path);
        } catch (NoSuchFileException ignored) {
            return false;
        }
    }

    static void requireFile(Path path) {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalArgumentException("文件不存在或不是普通文件");
        }
    }

    static void write(Path path, String content) throws IOException {
        Path temporary = Files.createTempFile(path.getParent(), ".source-", ".tmp");
        try {
            Files.writeString(temporary, content);
            try {
                Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
