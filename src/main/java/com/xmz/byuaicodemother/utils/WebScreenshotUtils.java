package com.xmz.byuaicodemother.utils;

import cn.hutool.core.img.ImgUtil;
import cn.hutool.core.io.FileUtil;
import cn.hutool.core.util.StrUtil;
import lombok.extern.slf4j.Slf4j;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.OutputType;
import org.openqa.selenium.WebDriverException;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeDriverService;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.support.ui.WebDriverWait;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.locks.ReentrantLock;

@Component
@Slf4j
public class WebScreenshotUtils {

    private final String chromeBinary;
    private final String chromeDriver;
    private final ReentrantLock screenshotLock = new ReentrantLock();

    public WebScreenshotUtils(@Value("${APP_SCREENSHOT_CHROME_BINARY:}") String chromeBinary,
                              @Value("${APP_SCREENSHOT_CHROMEDRIVER:}") String chromeDriver) {
        this.chromeBinary = chromeBinary;
        this.chromeDriver = chromeDriver;
    }

    /**
     * 生成网页截图，返回压缩后的文件路径。调用方在上传后清理该目录。
     */
    public String saveWebPageScreenshot(String webUrl) {
        if (StrUtil.isBlank(webUrl)) {
            log.error("网页截图失败，URL 为空");
            return null;
        }

        screenshotLock.lock();
        try {
            return capture(webUrl);
        } finally {
            screenshotLock.unlock();
        }
    }

    private String capture(String webUrl) {
        ChromeDriver driver = null;
        Path directory = null;
        boolean saved = false;
        try {
            // 每次任务使用新会话。启动失败后，下次截图仍可重新初始化。
            driver = openBrowser();
            driver.manage().timeouts().pageLoadTimeout(Duration.ofSeconds(30));
            driver.get(webUrl);
            new WebDriverWait(driver, Duration.ofSeconds(10)).until(browser ->
                    "complete".equals(((JavascriptExecutor) browser).executeScript("return document.readyState")));
            // 保留生成页面挂载前端组件的时间。
            Thread.sleep(Duration.ofSeconds(2));

            byte[] screenshot = driver.getScreenshotAs(OutputType.BYTES);
            Path root = Files.createDirectories(Path.of(System.getProperty("user.dir"), "tmp", "screenshots"));
            directory = Files.createTempDirectory(root, "cover-");
            Path raw = Files.write(directory.resolve("screenshot.png"), screenshot);
            Path compressed = directory.resolve("cover.jpg");
            ImgUtil.compress(raw.toFile(), compressed.toFile(), 0.3f);
            Files.delete(raw);
            saved = true;
            return compressed.toString();
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            log.warn("网页截图已中断，URL: {}", webUrl, error);
            return null;
        } catch (Exception error) {
            log.error("网页截图失败，URL: {}", webUrl, error);
            return null;
        } finally {
            if (driver != null) {
                try {
                    driver.quit();
                } catch (WebDriverException error) {
                    log.warn("关闭截图浏览器失败", error);
                }
            }
            if (!saved && directory != null) {
                FileUtil.del(directory.toFile());
            }
        }
    }

    private ChromeDriver openBrowser() {
        ChromeOptions options = new ChromeOptions();
        options.addArguments("--headless", "--window-size=1600,900", "--disable-dev-shm-usage");

        if (StrUtil.isNotBlank(chromeBinary)) {
            options.setBinary(chromeBinary);
        }
        if (StrUtil.isNotBlank(chromeDriver)) {
            ChromeDriverService service = new ChromeDriverService.Builder()
                    .usingDriverExecutable(Path.of(chromeDriver).toFile())
                    .build();
            return new ChromeDriver(service, options);
        }
        // 不指定驱动时，让 Selenium Manager 根据后端环境解析。
        return new ChromeDriver(options);
    }
}
