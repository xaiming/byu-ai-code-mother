package com.xmz.byuaicodemother.controller;

import com.xmz.byuaicodemother.constant.AppConstant;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Arrays;

/**
 * 生成网站预览。目录名称与生成器一致，目录首页默认使用 index.html。
 */
@RestController
@RequestMapping("/static")
public class StaticResourceController {

    private final Path outputRoot;

    public StaticResourceController() {
        this(Path.of(AppConstant.CODE_OUTPUT_ROOT_DIR));
    }

    StaticResourceController(Path outputRoot) {
        this.outputRoot = outputRoot.toAbsolutePath().normalize();
    }

    @RequestMapping(value = {"/{appDirectory}", "/{appDirectory}/{*resourcePath}"}, method = RequestMethod.HEAD)
    public ResponseEntity<Resource> headResource(@PathVariable String appDirectory,
                                                @PathVariable(required = false) String resourcePath) {
        ResponseEntity<Resource> response = getResource(appDirectory, resourcePath);
        return ResponseEntity.status(response.getStatusCode()).headers(response.getHeaders()).build();
    }

    @GetMapping({"/{appDirectory}", "/{appDirectory}/{*resourcePath}"})
    public ResponseEntity<Resource> getResource(@PathVariable String appDirectory,
                                               @PathVariable(required = false) String resourcePath) {
        if (!appDirectory.matches("(?:html|multi_file)_[1-9][0-9]{0,18}")) {
            return ResponseEntity.notFound().build();
        }
        String filename = resourcePath == null || resourcePath.equals("/") || resourcePath.isEmpty()
                ? "index.html" : resourcePath.substring(1);
        // 不接受 Windows 路径、隐藏文件及目录跳转，也不提供目录列表。
        if (filename.contains("\\") || filename.contains(":")
                || Arrays.stream(filename.split("/", -1)).anyMatch(part -> part.isEmpty() || part.startsWith("."))) {
            return ResponseEntity.notFound().build();
        }
        try {
            Path root = outputRoot.toRealPath();
            Path appRoot = root.resolve(appDirectory).toRealPath();
            Path resource = appRoot.resolve(filename).normalize().toRealPath();
            // 检查真实路径，避免符号链接或编码后的路径跨出当前应用目录。
            if (!appRoot.startsWith(root) || !resource.startsWith(appRoot) || !Files.isRegularFile(resource)) {
                return ResponseEntity.notFound().build();
            }
            MediaType mediaType = MediaTypeFactory.getMediaType(resource.getFileName().toString())
                    .orElse(MediaType.APPLICATION_OCTET_STREAM);
            if (mediaType.getType().equals("text") || mediaType.getSubtype().contains("javascript")
                    || mediaType.getSubtype().contains("json") || mediaType.getSubtype().contains("xml")) {
                mediaType = new MediaType(mediaType, StandardCharsets.UTF_8);
            }
            return ResponseEntity.ok()
                    // 生成预览每次读取最新文件，CSS、JS 也不使用旧缓存。
                    .cacheControl(CacheControl.noStore())
                    .header("X-Content-Type-Options", "nosniff")
                    // 在新窗口打开预览时也保持隔离，不让生成站点获得平台 API 的同源权限。
                    .header("Content-Security-Policy", "sandbox allow-scripts allow-forms allow-popups allow-modals allow-downloads")
                    .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
                    .contentType(mediaType)
                    .contentLength(Files.size(resource))
                    .body(new FileSystemResource(resource));
        } catch (IOException | InvalidPathException e) {
            return ResponseEntity.notFound().build();
        }
    }
}
