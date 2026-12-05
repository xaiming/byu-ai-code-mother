package com.xmz.byuaicodemother.core.builder;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** 安装 Vue 工程依赖并构建用于预览和发布的 dist。 */
@Slf4j
@Component
public class VueProjectBuilder {

    private static final String NODE_IMAGE = "node:22-bookworm-slim";
    private static final String NPM_CACHE_VOLUME = "byu-ai-code-mother-vue-npm-cache";
    private static final Set<String> SKIP_PROJECT_FILES = Set.of("dist", "node_modules", ".git", ".npmrc");

    @Value("${APP_VUE_NPM_REGISTRY:}")
    private String npmRegistry = "";

    public Mono<Boolean> buildProjectAsync(String projectPath) {
        return Mono.fromCallable(() -> buildProject(projectPath)).subscribeOn(Schedulers.boundedElastic());
    }

    public static boolean hasProjectSource(Path project) {
        return Files.isDirectory(project, LinkOption.NOFOLLOW_LINKS)
                && Files.isRegularFile(project.resolve("package.json"), LinkOption.NOFOLLOW_LINKS);
    }

    public boolean buildProject(String projectPath) {
        Path project = Path.of(projectPath).toAbsolutePath().normalize();
        if (!hasProjectSource(project)) {
            log.warn("Vue 工程缺少 package.json，目录为 {}", project);
            return false;
        }
        Path workDirectory = null;
        Path backup = null;
        String dependenciesVolume = null;
        try {
            if (!project.toRealPath().equals(project)) {
                return false;
            }
            // 拷贝源码后再运行 npm，构建进程只看到本轮的临时工程。
            workDirectory = Files.createTempDirectory(project.getParent(), ".vue-build-");
            Path buildDirectory = Files.createDirectory(workDirectory.resolve("project"));
            copyProject(project, buildDirectory);
            // 在 Linux 卷中安装依赖，避免 Windows 共享目录的小文件读写放大构建耗时。
            dependenciesVolume = "byu-vue-deps-" + UUID.randomUUID();
            if (!executeCommand(buildDirectory, dependenciesVolume, workDirectory.resolve("npm-install.log"), true, 180,
                    "install", "--prefer-offline", "--ignore-scripts", "--no-audit", "--no-fund")) {
                log.warn("Vue 工程依赖安装失败，目录为 {}", project);
                return false;
            }
            if (!executeCommand(buildDirectory, dependenciesVolume, workDirectory.resolve("npm-build.log"), false, 90,
                    "run", "build", "--", "--base=./")) {
                log.warn("Vue 工程编译失败，目录为 {}", project);
                return false;
            }

            // 验证构建产物后再替换旧预览，构建失败时现有 dist 仍可访问。
            Path dist = buildDirectory.resolve("dist");
            if (!Files.isRegularFile(dist.resolve("index.html"), LinkOption.NOFOLLOW_LINKS)
                    || Files.size(dist.resolve("index.html")) == 0 || Thread.currentThread().isInterrupted()) {
                return false;
            }
            try (var paths = Files.walk(dist)) {
                for (Path path : (Iterable<Path>) paths::iterator) {
                    validatePath(path);
                }
            }
            Path target = project.resolve("dist");
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                validatePath(target);
                backup = Files.move(target, workDirectory.resolve("previous-dist"));
            }
            try {
                Files.move(dist, target);
            } catch (IOException error) {
                if (backup != null) {
                    Files.move(backup, target);
                    backup = null;
                }
                throw error;
            }
            backup = null;
            return true;
        } catch (IOException | RuntimeException error) {
            log.error("Vue 项目构建失败，目录为 {}", project, error);
            return false;
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            if (dependenciesVolume != null) {
                removeDependencyVolume(dependenciesVolume);
            }
            if (backup == null && workDirectory != null) {
                cleanWorkDirectory(workDirectory);
            }
        }
    }

    private void copyProject(Path source, Path target) throws IOException {
        Files.walkFileTree(source, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes) throws IOException {
                Path relative = source.relativize(directory);
                if (SKIP_PROJECT_FILES.contains(relative.toString())) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                validatePath(directory);
                Files.createDirectories(target.resolve(relative));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                Path relative = source.relativize(file);
                if (!SKIP_PROJECT_FILES.contains(relative.toString())) {
                    validatePath(file);
                    Files.copy(file, target.resolve(relative));
                }
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private void validatePath(Path path) throws IOException {
        if (!path.toRealPath().equals(path) || Files.isSymbolicLink(path)
                || (!Files.isDirectory(path) && !Files.isRegularFile(path))) {
            throw new IOException("Vue 工程包含不支持的文件路径 " + path.getFileName());
        }
    }

    private boolean executeCommand(Path directory, String dependenciesVolume, Path logFile, boolean allowNetwork, int timeoutSeconds,
                                   String... npmArguments) throws IOException, InterruptedException {
        String container = "byu-vue-builder-" + UUID.randomUUID();
        List<String> command = new ArrayList<>(List.of("docker", "run", "--rm", "--name", container,
                "--cap-drop=ALL", "--security-opt=no-new-privileges", "--memory=1g", "--pids-limit=128",
                "--mount", "type=bind,source=" + directory + ",target=/project",
                "--mount", "type=volume,source=" + dependenciesVolume + ",target=/project/node_modules",
                "--workdir", "/project"));
        if (allowNetwork) {
            // 只复用 npm 的下载缓存，各工程仍在各自的临时目录中安装依赖。
            command.addAll(List.of("--mount", "type=volume,source=" + NPM_CACHE_VOLUME + ",target=/root/.npm"));
            if (!npmRegistry.isBlank()) {
                command.addAll(List.of("--env", "npm_config_registry=" + npmRegistry.trim()));
            }
        } else {
            command.addAll(List.of("--network", "none"));
        }
        command.addAll(List.of(NODE_IMAGE, "npm"));
        command.addAll(List.of(npmArguments));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(logFile.toFile()).start();
        try {
            boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            if (finished && process.exitValue() == 0) {
                return true;
            }
            try (var output = new RandomAccessFile(logFile.toFile(), "r")) {
                long logSize = output.length();
                byte[] tail = new byte[(int) Math.min(logSize, 4096)];
                output.seek(logSize - tail.length);
                output.readFully(tail);
                String reason = finished ? "退出码 " + process.exitValue() : "超时 " + timeoutSeconds + " 秒";
                log.warn("Vue 构建命令失败，{}，npm {}\n{}", reason, String.join(" ", npmArguments),
                        new String(tail, StandardCharsets.UTF_8));
            }
            return false;
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
                Process cleanup = new ProcessBuilder("docker", "rm", "-f", container)
                        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                        .redirectError(ProcessBuilder.Redirect.DISCARD).start();
                if (!cleanup.waitFor(5, TimeUnit.SECONDS)) {
                    cleanup.destroyForcibly();
                }
            }
        }
    }

    private void removeDependencyVolume(String name) {
        try {
            Process cleanup = new ProcessBuilder("docker", "volume", "rm", name)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            if (!cleanup.waitFor(5, TimeUnit.SECONDS)) {
                cleanup.destroyForcibly();
                log.warn("清理 Vue 依赖卷超时，卷名 {}", name);
            } else if (cleanup.exitValue() != 0) {
                log.warn("清理 Vue 依赖卷失败，卷名 {}", name);
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        } catch (IOException error) {
            log.warn("无法启动 Vue 依赖卷清理，卷名 {}", name, error);
        }
    }

    private void cleanWorkDirectory(Path directory) {
        try (var paths = Files.walk(directory)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                if (!path.equals(directory) && !path.getParent().toRealPath().startsWith(directory)) {
                    throw new IOException("Vue 构建临时目录含越界路径");
                }
                Files.delete(path);
            }
        } catch (IOException | RuntimeException error) {
            log.warn("清理 Vue 构建临时目录失败，目录为 {}", directory, error);
        }
    }
}
