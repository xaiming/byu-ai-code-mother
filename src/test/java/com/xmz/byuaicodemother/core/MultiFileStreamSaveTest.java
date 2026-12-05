package com.xmz.byuaicodemother.core;

import cn.hutool.core.util.IdUtil;
import com.xmz.byuaicodemother.ai.AiCodeGeneratorService;
import com.xmz.byuaicodemother.ai.AiCodeGeneratorServiceFactory;
import com.xmz.byuaicodemother.ai.model.MultiFileCodeResult;
import com.xmz.byuaicodemother.exception.BusinessException;
import com.xmz.byuaicodemother.model.enums.CodeGenTypeEnum;
import com.xmz.byuaicodemother.monitor.MonitorContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.core.publisher.Flux;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 使用模拟流验证真实解析和文件落盘，不启动 Spring，也不调用付费模型。 */
class MultiFileStreamSaveTest {
    private static final Path ROOT = Path.of(System.getProperty("user.dir"), "tmp", "code_output").toAbsolutePath().normalize();

    @Test
    void completeStreamSavesAllThreeNonEmptyFilesBeforeCompletion() throws Exception {
        long appId = IdUtil.getSnowflakeNextId();
        Path output = ROOT.resolve("multi_file_" + appId);
        String html = "<html><h1>测试页面</h1></html>";
        String css = "body { color: pink; }";
        String javascript = "console.log('草莓页面加载完成');";
        String content = "```html\n" + html + "\n```\n```css\n" + css
                + "\n```\n```javascript\n" + javascript + "\n```";
        List<String> chunks = new ArrayList<>();
        for (int i = 0; i < content.length(); i += 2) {
            chunks.add(content.substring(i, Math.min(i + 2, content.length())));
        }
        AiCodeGeneratorService service = mock(AiCodeGeneratorService.class);
        when(service.generateMultiFileCodeStream("测试页面")).thenReturn(Flux.fromIterable(chunks));

        assertFalse(Files.exists(output));
        try {
            assertEquals(chunks, facadeWith(service).generateAndSaveCodeStream("测试页面", CodeGenTypeEnum.MULTI_FILE, appId)
                    .collectList().block(Duration.ofSeconds(15)));
            assertEquals(html, Files.readString(output.resolve("index.html")));
            assertEquals(css, Files.readString(output.resolve("style.css")));
            assertEquals(javascript, Files.readString(output.resolve("script.js")));
            verify(service).generateMultiFileCodeStream("测试页面");
        } finally {
            for (String name : List.of("index.html", "style.css", "script.js")) {
                Files.deleteIfExists(output.resolve(name));
            }
            Files.deleteIfExists(output);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "```html\n<html></html>\n```\n```js\nconsole.log(1);\n```",
            "```html\n<html></html>\n```\n```css\nbody {}\n```",
            "```css\nbody {}\n```\n```js\nconsole.log(1);\n```"
    })
    void exhaustedRepairReportsMissingFilesAndDoesNotSave(String content) {
        long appId = IdUtil.getSnowflakeNextId();
        AiCodeGeneratorService service = mock(AiCodeGeneratorService.class);
        when(service.generateMultiFileCodeStream("测试页面")).thenReturn(Flux.just(content));
        AiCodeGeneratorServiceFactory factory = factoryWith(service);
        when(factory.repairMultiFileCodeStream(anyString(), any(MonitorContext.class))).thenReturn(Flux.empty());
        AiCodeGeneratorFacade facade = facadeWith(factory);

        var received = new ArrayList<String>();
        BusinessException error = assertThrows(BusinessException.class, () -> facade
                .generateAndSaveCodeStream("测试页面", CodeGenTypeEnum.MULTI_FILE, appId)
                .doOnNext(received::add).blockLast(Duration.ofSeconds(15)));
        assertTrue(error.getMessage().contains("缺少"));
        assertTrue(received.isEmpty());
        assertFalse(Files.exists(ROOT.resolve("multi_file_" + appId)));
        verify(service).generateMultiFileCodeStream("测试页面");
        verify(factory, times(2)).repairMultiFileCodeStream(anyString(), any(MonitorContext.class));
    }

    @Test
    void oneUserRequestMergesThreeSeparateModelRepliesBeforeSaving() throws Exception {
        long appId = IdUtil.getSnowflakeNextId();
        Path output = ROOT.resolve("multi_file_" + appId);
        String html = "```html\n<h1>宠物商店</h1>\n```\n";
        String css = "```css\nbody { color: pink; }\n```";
        String js = "```javascript\nconsole.log('宠物商店');\n```";
        AiCodeGeneratorService service = mock(AiCodeGeneratorService.class);
        when(service.generateMultiFileCodeStream("生成宠物商店网站")).thenReturn(Flux.just(html, "```css\nbody {"));
        AiCodeGeneratorServiceFactory factory = factoryWith(service);
        var monitor = new MonitorContext("unknown", Long.toString(appId), "multi_file");
        when(factory.repairMultiFileCodeStream(contains("style.css、script.js"), eq(monitor)))
                .thenReturn(Flux.just(css));
        when(factory.repairMultiFileCodeStream(startsWith("【缺少的文件】\nscript.js\n"), eq(monitor)))
                .thenReturn(Flux.just("```html\n<h1>不要覆盖</h1>\n```\n", js));

        try {
            List<String> responses = facadeWith(factory)
                    .generateAndSaveCodeStream("生成宠物商店网站", CodeGenTypeEnum.MULTI_FILE, appId)
                    .collectList().block(Duration.ofSeconds(15));
            assertEquals(1, responses.size());
            String response = responses.getFirst();
            assertEquals("<h1>宠物商店</h1>", Files.readString(output.resolve("index.html")));
            assertEquals("body { color: pink; }", Files.readString(output.resolve("style.css")));
            assertEquals("console.log('宠物商店');", Files.readString(output.resolve("script.js")));
            assertFalse(response.contains("不要覆盖"));
            assertTrue(response.indexOf("index.html") < response.indexOf("style.css"));
            assertTrue(response.indexOf("style.css") < response.indexOf("script.js"));
            verify(factory).replaceIncompleteMultiFileReply(appId, html + "```css\nbody {", response);
        } finally {
            for (String name : List.of("index.html", "style.css", "script.js")) {
                Files.deleteIfExists(output.resolve(name));
            }
            Files.deleteIfExists(output);
        }
    }

    @Test
    void textOnlyQuestionDoesNotStartARepair() {
        long appId = IdUtil.getSnowflakeNextId();
        AiCodeGeneratorService service = mock(AiCodeGeneratorService.class);
        when(service.generateMultiFileCodeStream("刚才改了什么"))
                .thenReturn(Flux.just("【仅回答】页面使用了新配色。"));
        AiCodeGeneratorServiceFactory factory = factoryWith(service);

        assertEquals("页面使用了新配色。", facadeWith(factory)
                .generateAndSaveCodeStream("刚才改了什么", CodeGenTypeEnum.MULTI_FILE, appId)
                .blockLast(Duration.ofSeconds(15)));
        verify(factory, never()).repairMultiFileCodeStream(anyString(), any());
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
        return facadeWith(factoryWith(service));
    }

    private AiCodeGeneratorServiceFactory factoryWith(AiCodeGeneratorService service) {
        AiCodeGeneratorServiceFactory factory = mock(AiCodeGeneratorServiceFactory.class);
        when(factory.getAiCodeGeneratorService(anyLong(), eq(CodeGenTypeEnum.MULTI_FILE))).thenReturn(service);
        return factory;
    }

    private AiCodeGeneratorFacade facadeWith(AiCodeGeneratorServiceFactory factory) {
        AiCodeGeneratorFacade facade = new AiCodeGeneratorFacade();
        ReflectionTestUtils.setField(facade, "aiCodeGeneratorServiceFactory", factory);
        return facade;
    }

}
