package com.xmz.byuaicodemother.service;

import cn.hutool.core.util.StrUtil;
import com.xmz.byuaicodemother.config.AppDeploymentProperties;
import com.xmz.byuaicodemother.exception.BusinessException;
import com.xmz.byuaicodemother.exception.ErrorCode;
import com.xmz.byuaicodemother.exception.ThrowUtils;
import com.xmz.byuaicodemother.model.entity.App;
import com.xmz.byuaicodemother.model.enums.CodeGenTypeEnum;
import jakarta.annotation.Resource;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * 发布快照服务：先准备完整快照，再切换站点，数据库失败时恢复上一版。
 */
@Service
@Slf4j
public class AppDeploymentService {

    @Resource
    private AppDeploymentProperties deploymentProperties;

    public Publication prepare(App app, String deployKey) {
        ThrowUtils.throwIf(deployKey == null || !deployKey.matches("[A-Za-z0-9_-]{1,64}"),
                ErrorCode.PARAMS_ERROR, "部署标识不合法");
        CodeGenTypeEnum type = CodeGenTypeEnum.getEnumByValue(app.getCodeGenType());
        ThrowUtils.throwIf(type == null, ErrorCode.PARAMS_ERROR, "应用代码生成类型不合法");
        Path sourceRoot = deploymentProperties.getSourceRoot().toAbsolutePath().normalize();
        Path publishRoot = deploymentProperties.getPublishRoot().toAbsolutePath().normalize();
        ThrowUtils.throwIf(publishRoot.startsWith(sourceRoot) || sourceRoot.startsWith(publishRoot),
                ErrorCode.SYSTEM_ERROR, "生成目录与发布目录不能重叠");
        String deployUrl = getDeployUrl(deployKey);
        Path source = sourceRoot.resolve(type.getValue() + "_" + app.getId()).normalize();
        Path target = publishRoot.resolve(deployKey).normalize();
        String operationId = UUID.randomUUID().toString();
        Publication publication = new Publication(publishRoot, target,
                publishRoot.resolve(".staging").resolve(operationId),
                publishRoot.resolve(".backups").resolve(operationId), deployUrl);
        try {
            ThrowUtils.throwIf(!Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS),
                    ErrorCode.OPERATION_ERROR, "应用尚未生成，请先完成代码生成");
            ThrowUtils.throwIf(!source.toRealPath().startsWith(sourceRoot.toRealPath()),
                    ErrorCode.PARAMS_ERROR, "生成目录不合法");
            List<String> filenames = type == CodeGenTypeEnum.HTML
                    ? List.of("index.html") : List.of("index.html", "style.css", "script.js");
            for (String filename : filenames) {
                Path file = source.resolve(filename);
                ThrowUtils.throwIf(!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                                || !file.toRealPath().startsWith(source.toRealPath())
                                || StrUtil.isBlank(Files.readString(file, StandardCharsets.UTF_8)),
                        ErrorCode.OPERATION_ERROR, "生成文件不完整，请先完成代码生成");
            }
            // 新应用不能覆盖已存在的发布目录，即使部署标识意外发生冲突。
            ThrowUtils.throwIf(StrUtil.isBlank(app.getDeployKey()) && Files.exists(target, LinkOption.NOFOLLOW_LINKS),
                    ErrorCode.OPERATION_ERROR, "部署标识冲突，请重试");
            Files.createDirectories(publishRoot);
            assertSafePath(publishRoot, target);
            assertSafePath(publishRoot, publication.staging);
            assertSafePath(publishRoot, publication.backup);
            Files.createDirectories(publication.staging);
            for (String filename : filenames) {
                Files.copy(source.resolve(filename), publication.staging.resolve(filename));
            }
            return publication;
        } catch (IOException | RuntimeException error) {
            cleanupQuietly(publication, publication.staging);
            if (error instanceof BusinessException businessException) {
                throw businessException;
            }
            log.error("准备发布快照失败，appId={}", app.getId(), error);
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "准备发布文件失败");
        }
    }

    public void activate(Publication publication) {
        try {
            assertSafePath(publication.root, publication.target);
            if (Files.exists(publication.target, LinkOption.NOFOLLOW_LINKS)) {
                ThrowUtils.throwIf(!Files.isDirectory(publication.target, LinkOption.NOFOLLOW_LINKS),
                        ErrorCode.OPERATION_ERROR, "发布目录不合法");
                assertSafePath(publication.root, publication.backup);
                Files.createDirectories(publication.backup.getParent());
                move(publication.target, publication.backup);
                publication.previousMoved = true;
            }
            move(publication.staging, publication.target);
            publication.activated = true;
        } catch (IOException error) {
            log.error("切换发布目录失败，target={}", publication.target, error);
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "切换发布目录失败");
        }
    }

    public void rollback(Publication publication) {
        try {
            if (publication.activated) {
                deleteTree(publication.root, publication.target);
            }
            if (publication.previousMoved) {
                move(publication.backup, publication.target);
            }
            deleteTree(publication.root, publication.staging);
        } catch (IOException error) {
            log.error("恢复上一版部署失败，target={}", publication.target, error);
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "恢复上一版部署失败，请查看服务日志");
        }
    }

    public void complete(Publication publication) {
        // 清理失败只记日志，不把已经成功发布且落库的结果报告为失败。
        cleanupQuietly(publication, publication.backup);
        cleanupQuietly(publication, publication.staging);
    }

    public String getDeployUrl(String deployKey) {
        try {
            URI base = URI.create(deploymentProperties.getBaseUrl());
            ThrowUtils.throwIf(!List.of("http", "https").contains(base.getScheme()) || base.getHost() == null
                            || base.getRawQuery() != null || base.getRawFragment() != null || base.getUserInfo() != null,
                    ErrorCode.SYSTEM_ERROR, "网站访问地址配置不合法");
            return base.toString().replaceAll("/+$", "") + "/" + deployKey + "/";
        } catch (IllegalArgumentException error) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "网站访问地址配置不合法");
        }
    }

    private void move(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException error) {
            Files.move(source, target);
        }
    }

    private void cleanupQuietly(Publication publication, Path path) {
        try {
            deleteTree(publication.root, path);
        } catch (IOException | RuntimeException error) {
            log.warn("清理发布临时目录失败，path={}", path, error);
        }
    }

    private void deleteTree(Path root, Path target) throws IOException {
        // 删除前校验绝对路径及所有已存在的父级，禁止越出配置的发布目录。
        assertSafePath(root, target);
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            try (var paths = Files.walk(target)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(path);
                }
            }
        }
    }

    private void assertSafePath(Path root, Path target) throws IOException {
        ThrowUtils.throwIf(target.equals(root) || !target.startsWith(root), ErrorCode.PARAMS_ERROR, "发布路径不合法");
        if (!Files.exists(root)) {
            return;
        }
        Path realRoot = root.toRealPath();
        Path current = target;
        while (current != null && !current.equals(root)) {
            if (Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
                ThrowUtils.throwIf(Files.isSymbolicLink(current) || !current.toRealPath().startsWith(realRoot),
                        ErrorCode.PARAMS_ERROR, "发布路径不能包含符号链接或越界目录");
            }
            current = current.getParent();
        }
    }

    @Getter
    public static final class Publication {
        private final Path root;
        private final Path target;
        private final Path staging;
        private final Path backup;
        private final String deployUrl;
        private boolean previousMoved;
        private boolean activated;

        private Publication(Path root, Path target, Path staging, Path backup, String deployUrl) {
            this.root = root;
            this.target = target;
            this.staging = staging;
            this.backup = backup;
            this.deployUrl = deployUrl;
        }
    }
}
