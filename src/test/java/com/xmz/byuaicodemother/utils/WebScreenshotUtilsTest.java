package com.xmz.byuaicodemother.utils;

import cn.hutool.core.io.FileUtil;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import javax.imageio.ImageIO;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WebScreenshotUtilsTest {

    @Test
    @EnabledIfEnvironmentVariable(named = "RUN_CHROME_SCREENSHOT_TEST", matches = "true")
    void savesScreenshotOfLocalPage() throws Exception {
        HttpServer pageServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        pageServer.createContext("/", exchange -> {
            byte[] body = "<!doctype html><title>Cover test</title><h1>Cover test</h1>"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/html; charset=UTF-8");
            exchange.sendResponseHeaders(200, body.length);
            try (var response = exchange.getResponseBody()) {
                response.write(body);
            }
        });
        pageServer.start();

        Path screenshot = null;
        try {
            var screenshotUtils = new WebScreenshotUtils(
                    System.getenv("APP_SCREENSHOT_CHROME_BINARY"), System.getenv("APP_SCREENSHOT_CHROMEDRIVER"));
            String result = screenshotUtils.saveWebPageScreenshot("http://127.0.0.1:" + pageServer.getAddress().getPort());
            assertNotNull(result, "截图工具未生成图片");
            screenshot = Path.of(result);
            var image = ImageIO.read(screenshot.toFile());
            assertNotNull(image);
            assertTrue(image.getWidth() > 100 && image.getHeight() > 100);
        } finally {
            pageServer.stop(0);
            if (screenshot != null) {
                FileUtil.del(screenshot.getParent().toFile());
            }
        }
    }
}
