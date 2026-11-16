package com.xmz.byuaicodemother.controller;

import com.xmz.byuaicodemother.config.CorsConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.web.MockServletContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 通过真实 MVC 路由、资源响应和 CORS 配置验证生成文件预览。
 */
class StaticResourceControllerTests {

    @TempDir
    Path temporary;

    private AnnotationConfigWebApplicationContext context;
    private MockMvc mvc;
    private Path root;
    private final String html = "<!doctype html><html><meta charset=\"UTF-8\"><h1>你好，应用预览</h1></html>";

    @Configuration
    @EnableWebMvc
    static class WebConfig {
    }

    @BeforeEach
    void setUp() throws Exception {
        root = Files.createDirectories(temporary.resolve("code_output"));
        Path app = Files.createDirectories(root.resolve("multi_file_123"));
        Files.writeString(app.resolve("index.html"), html);
        Files.writeString(app.resolve("style.css"), "body { color: rgb(12, 34, 56); }");
        Files.writeString(app.resolve("script.js"), "document.title = '脚本已加载';");
        Files.createDirectories(app.resolve("assets"));
        Files.write(app.resolve("assets/logo.png"), new byte[]{(byte) 137, 80, 78, 71});
        Files.writeString(app.resolve(".env"), "should-not-be-served");
        Files.createDirectories(root.resolve("html_456"));
        Files.writeString(root.resolve("html_456/index.html"), html);
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.register(WebConfig.class, CorsConfig.class);
        context.addBeanFactoryPostProcessor(factory ->
                factory.registerSingleton("staticResourceController", new StaticResourceController(root)));
        context.refresh();
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @AfterEach
    void tearDown() {
        context.close();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/static/multi_file_123/", "/static/multi_file_123", "/static/multi_file_123/index.html", "/static/html_456/"})
    void servesDirectoryIndexAndExplicitHtmlWithUtf8(String url) throws Exception {
        mvc.perform(get(url)).andExpect(status().isOk())
                .andExpect(content().contentType("text/html;charset=UTF-8"))
                .andExpect(content().string(html))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Security-Policy",
                        "sandbox allow-scripts allow-forms allow-popups allow-modals allow-downloads"));
    }

    @Test
    void servesCssJavascriptAndBinaryAssets() throws Exception {
        mvc.perform(get("/static/multi_file_123/style.css"))
                .andExpect(status().isOk()).andExpect(content().contentType("text/css;charset=UTF-8"))
                .andExpect(content().string("body { color: rgb(12, 34, 56); }"));
        var script = mvc.perform(get("/static/multi_file_123/script.js"))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertTrue(script.getContentType().contains("javascript"));
        assertTrue(script.getContentType().contains("charset=UTF-8"));
        assertEquals("document.title = '脚本已加载';", script.getContentAsString());
        mvc.perform(get("/static/multi_file_123/assets/logo.png"))
                .andExpect(status().isOk()).andExpect(content().contentType("image/png"))
                .andExpect(content().bytes(new byte[]{(byte) 137, 80, 78, 71}));
    }

    @Test
    void servesHeadWithoutBodyAndDoesNotReturnStaleFiles() throws Exception {
        mvc.perform(head("/static/multi_file_123/"))
                .andExpect(status().isOk()).andExpect(content().string(""));
        Files.writeString(root.resolve("multi_file_123/index.html"), "<h1>更新后的页面</h1>");
        mvc.perform(get("/static/multi_file_123/").header("If-Modified-Since", "Wed, 01 Jan 2030 00:00:00 GMT"))
                .andExpect(status().isOk()).andExpect(content().string("<h1>更新后的页面</h1>"));
    }

    @Test
    void allowsFrontendAndSandboxModuleRequestsWithoutCredentials() throws Exception {
        for (String origin : new String[]{"http://localhost:5173", "null"}) {
            mvc.perform(get("/static/multi_file_123/script.js").header("Origin", origin))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Access-Control-Allow-Origin", "*"))
                    .andExpect(header().doesNotExist("Access-Control-Allow-Credentials"));
        }
        mvc.perform(options("/static/multi_file_123/").header("Origin", "http://localhost:5173")
                        .header("Access-Control-Request-Method", "HEAD"))
                .andExpect(status().isOk()).andExpect(header().string("Access-Control-Allow-Origin", "*"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/static/multi_file_999/", "/static/multi_file_123/missing.js",
            "/static/multi_file_123/assets/", "/static/multi_file_123/.env", "/static/unknown_123/",
            "/static/html_0/", "/static/multi_file_123/../html_456/index.html",
            "/static/multi_file_123/C:/Windows/win.ini"})
    void returnsReal404ForMissingOrDisallowedPaths(String url) throws Exception {
        mvc.perform(get(url)).andExpect(status().isNotFound());
    }

    @Test
    void blocksFilesOutsideCurrentApplicationEvenWhenLinked() throws Exception {
        var controller = new StaticResourceController(root);
        assertEquals(404, controller.getResource("multi_file_123", "/../html_456/index.html").getStatusCode().value());
        assertEquals(404, controller.getResource("multi_file_123", "/..\\html_456\\index.html").getStatusCode().value());
        Path outside = temporary.resolve("secret.txt");
        Files.writeString(outside, "not-public");
        // Windows 上优先使用系统支持的符号链接；无创建权限时仍执行全部路径跳转检查。
        try {
            Files.createSymbolicLink(root.resolve("multi_file_123/linked.txt"), outside);
        } catch (java.nio.file.FileSystemException | UnsupportedOperationException e) {
            return;
        }
        mvc.perform(get("/static/multi_file_123/linked.txt")).andExpect(status().isNotFound());
    }
}
