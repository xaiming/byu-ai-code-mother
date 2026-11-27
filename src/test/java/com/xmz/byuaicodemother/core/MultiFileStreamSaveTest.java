package com.xmz.byuaicodemother.core;

import cn.hutool.core.util.IdUtil;
import com.xmz.byuaicodemother.ai.AiCodeGeneratorService;
import com.xmz.byuaicodemother.ai.AiCodeGeneratorServiceFactory;
import com.xmz.byuaicodemother.ai.model.MultiFileCodeResult;
import com.xmz.byuaicodemother.exception.BusinessException;
import com.xmz.byuaicodemother.model.enums.CodeGenTypeEnum;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.core.publisher.Flux;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 使用模拟流验证真实解析和文件落盘，不启动 Spring，也不调用付费模型。 */
class MultiFileStreamSaveTest {
    private static final Path ROOT = Path.of(System.getProperty("user.dir"), "tmp", "code_output").toAbsolutePath().normalize();

    @Test
    void completeStreamSavesAllThreeNonEmptyFilesBeforeCompletion() throws Exception {
        assertThreeFilesSaved(0);
    }

    @Test
    void missingCssIsRegeneratedWithoutReplacingExistingHtmlOrJavascript() throws Exception {
        assertThreeFilesSaved(1);
    }

    @Test
    void missingJavascriptIsRegeneratedWithoutReplacingExistingHtmlOrCss() throws Exception {
        assertThreeFilesSaved(2);
    }

    @Test
    void missingBothResourcesTriggersOnlyOneAdditionalRequest() throws Exception {
        assertThreeFilesSaved(3);
    }

    /** missing 的第1位代表缺CSS，第2位代表缺JS；补全响应中的多余文件不能覆盖已有内容。 */
    private void assertThreeFilesSaved(int missing) throws Exception {
        long appId = IdUtil.getSnowflakeNextId();
        String html = "<html>" + UUID.randomUUID() + "</html>";
        String originalCss = "body { color: pink; }";
        String originalJs = "console.log('草莓页面加载完成');";
        String css = (missing & 1) == 0 ? originalCss : "body { color: blue; }";
        String javascript = (missing & 2) == 0 ? originalJs : "console.log('补全脚本');";
        String htmlBlock = "```html\n" + html + "\n```";
        String cssBlock = "```css\n" + css + "\n```";
        String jsBlock = "```javascript\n" + javascript + "\n```";
        String initial = htmlBlock + ((missing & 1) == 0 ? "\n\n" + cssBlock : "")
                + ((missing & 2) == 0 ? "\n\n" + jsBlock : "");
        String content = initial + ((missing & 1) != 0 ? "\n\n" + cssBlock : "")
                + ((missing & 2) != 0 ? "\n\n" + jsBlock : "");
        // 按两字符分片，确保围栏、语言标签甚至汉字附近都可能处于片段边界。
        List<String> chunks = new ArrayList<>();
        for (int i = 0; i < initial.length(); i += 2) chunks.add(initial.substring(i, Math.min(i + 2, initial.length())));
        AiCodeGeneratorService service = mock(AiCodeGeneratorService.class);
        String correction = "```html\n<html>不应覆盖原HTML</html>\n```\n"
                + "```css\nbody { color: blue; }\n```\n```js\nconsole.log('补全脚本');\n```";
        when(service.generateMultiFileCodeStream(anyString())).thenReturn(Flux.fromIterable(chunks), Flux.just(correction));
        AiCodeGeneratorFacade facade = facadeWith(service);
        Set<Path> before = directories();
        Path created = null;
        try {
            List<String> received = facade.generateAndSaveCodeStream("测试页面", CodeGenTypeEnum.MULTI_FILE, appId)
                    .collectList().block(Duration.ofSeconds(15));
            assertNotNull(received);
            assertEquals(content, String.join("", received));
            Set<Path> added = directories();
            added.removeAll(before);
            // 用本测试独有的 HTML 标识定位目录，避免与其他生成任务的输出混淆。
            for (Path candidate : added) {
                Path index = candidate.resolve("index.html");
                if (Files.exists(index) && html.equals(Files.readString(index))) {
                    created = candidate;
                    break;
                }
            }
            assertNotNull(created, "流结束时应已保存输出目录");
            assertEquals(ROOT.resolve("multi_file_" + appId), created);
            assertEquals(css, Files.readString(created.resolve("style.css")));
            assertEquals(javascript, Files.readString(created.resolve("script.js")));
            verify(service).generateMultiFileCodeStream("测试页面");
            verify(service, times(missing == 0 ? 1 : 2)).generateMultiFileCodeStream(anyString());
            if (missing != 0) verify(service).generateMultiFileCodeStream(argThat(message ->
                    message.contains("上次生成缺少以下文件")
                            && message.contains("style.css") == ((missing & 1) != 0)
                            && message.contains("script.js") == ((missing & 2) != 0)
                            && !message.contains(html)));
        } finally {
            // 只删除本测试确认创建的目录中的三个固定文件，不递归清理其他生成结果。
            if (created != null && ROOT.equals(created.getParent())) {
                for (String name : List.of("index.html", "style.css", "script.js")) Files.deleteIfExists(created.resolve(name));
                Files.delete(created);
            }
        }
    }

    @Test
    void htmlOnlyStreamFailsInsteadOfReportingSuccessfulSave() {
        AiCodeGeneratorService service = mock(AiCodeGeneratorService.class);
        when(service.generateMultiFileCodeStream(anyString())).thenReturn(Flux.just("```html\n<html></html>\n```"));
        AiCodeGeneratorFacade facade = facadeWith(service);
        BusinessException exception = assertThrows(BusinessException.class,
                () -> facade.generateAndSaveCodeStream("测试页面", CodeGenTypeEnum.MULTI_FILE, IdUtil.getSnowflakeNextId())
                        .collectList().block(Duration.ofSeconds(15)));
        assertTrue(exception.getMessage().contains("CSS"));
        verify(service, times(2)).generateMultiFileCodeStream(anyString());
    }

    @Test
    void feedbackRequestErrorsArePropagatedWithoutAnotherRetry() {
        AiCodeGeneratorService service = mock(AiCodeGeneratorService.class);
        RuntimeException failure = new RuntimeException("模拟模型请求失败");
        when(service.generateMultiFileCodeStream(anyString())).thenReturn(
                Flux.just("```html\n<html></html>\n```"), Flux.error(failure));
        AiCodeGeneratorFacade facade = facadeWith(service);
        assertSame(failure, assertThrows(RuntimeException.class, () ->
                facade.generateAndSaveCodeStream("测试页面", CodeGenTypeEnum.MULTI_FILE, IdUtil.getSnowflakeNextId())
                        .collectList().block(Duration.ofSeconds(15))));
        verify(service, times(2)).generateMultiFileCodeStream(anyString());
    }

    @Test
    void missingHtmlDoesNotTriggerResourceRegeneration() {
        AiCodeGeneratorService service = mock(AiCodeGeneratorService.class);
        when(service.generateMultiFileCodeStream(anyString())).thenReturn(Flux.just("```css\nbody {}\n```"));
        AiCodeGeneratorFacade facade = facadeWith(service);
        assertThrows(BusinessException.class, () ->
                facade.generateAndSaveCodeStream("测试页面", CodeGenTypeEnum.MULTI_FILE, IdUtil.getSnowflakeNextId())
                        .collectList().block(Duration.ofSeconds(15)));
        verify(service).generateMultiFileCodeStream(anyString());
    }

    @Test
    void saverRejectsIncompleteResultsEvenWhenParserIsBypassed() {
        assertThrows(BusinessException.class, () -> CodeFileSaver.saveMultiFileCodeResult(null));
        MultiFileCodeResult result = new MultiFileCodeResult();
        result.setHtmlCode("<html></html>");
        assertThrows(BusinessException.class, () -> CodeFileSaver.saveMultiFileCodeResult(result));
        result.setCssCode("body {}");
        result.setJsCode(" \n");
        assertThrows(BusinessException.class, () -> CodeFileSaver.saveMultiFileCodeResult(result));
    }

    @Test
    void promptExampleContainsThreeClosedNonEmptyCodeBlocks() throws Exception {
        String prompt = new ClassPathResource("prompt/codegen-multi-file-system-prompt.txt")
                .getContentAsString(StandardCharsets.UTF_8);
        MultiFileCodeResult parsed = CodeParser.parseMultiFileCode(prompt);
        assertFalse(parsed.getHtmlCode().isBlank());
        assertFalse(parsed.getCssCode().isBlank());
        assertFalse(parsed.getJsCode().isBlank());
    }

    private AiCodeGeneratorFacade facadeWith(AiCodeGeneratorService service) {
        AiCodeGeneratorServiceFactory factory = mock(AiCodeGeneratorServiceFactory.class);
        when(factory.getAiCodeGeneratorService(anyLong())).thenReturn(service);
        AiCodeGeneratorFacade facade = new AiCodeGeneratorFacade();
        ReflectionTestUtils.setField(facade, "aiCodeGeneratorServiceFactory", factory);
        return facade;
    }

    private Set<Path> directories() throws Exception {
        if (!Files.isDirectory(ROOT)) return new HashSet<>();
        try (var paths = Files.list(ROOT)) {
            return new HashSet<>(paths.filter(Files::isDirectory).toList());
        }
    }
}
