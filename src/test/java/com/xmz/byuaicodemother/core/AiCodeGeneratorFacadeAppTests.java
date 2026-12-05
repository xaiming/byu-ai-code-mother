package com.xmz.byuaicodemother.core;

import cn.hutool.core.util.IdUtil;
import com.xmz.byuaicodemother.ai.AiCodeGeneratorService;
import com.xmz.byuaicodemother.ai.AiCodeGeneratorServiceFactory;
import com.xmz.byuaicodemother.ai.model.HtmlCodeResult;
import com.xmz.byuaicodemother.ai.model.MultiFileCodeResult;
import com.xmz.byuaicodemother.constant.AppConstant;
import com.xmz.byuaicodemother.core.saver.CodeFileSaverExecutor;
import com.xmz.byuaicodemother.exception.BusinessException;
import com.xmz.byuaicodemother.model.enums.CodeGenTypeEnum;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.core.publisher.Flux;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 验证真实解析、应用目录关联和后续修改，不调用外部模型。
 */
class AiCodeGeneratorFacadeAppTests {

    private final Path root = Path.of(AppConstant.CODE_OUTPUT_ROOT_DIR).toAbsolutePath().normalize();
    private final List<Path> testDirs = new ArrayList<>();
    private AiCodeGeneratorService generator;
    private AiCodeGeneratorServiceFactory factory;
    private AiCodeGeneratorFacade facade;

    @BeforeEach
    void setUp() {
        generator = mock(AiCodeGeneratorService.class);
        factory = mock(AiCodeGeneratorServiceFactory.class);
        when(factory.getAiCodeGeneratorService(anyLong())).thenReturn(generator);
        when(factory.getAiCodeGeneratorService(anyLong(), any(CodeGenTypeEnum.class))).thenReturn(generator);
        facade = new AiCodeGeneratorFacade();
        ReflectionTestUtils.setField(facade, "aiCodeGeneratorServiceFactory", factory);
    }

    @ParameterizedTest
    @EnumSource(value = CodeGenTypeEnum.class, names = {"HTML", "MULTI_FILE"})
    void visualTextEditChangesOnlyTheSelectedHeading(CodeGenTypeEnum type) throws Exception {
        long appId = newApp(type);
        Path directory = Files.createDirectories(root.resolve(type.getValue() + "_" + appId));
        Path index = directory.resolve("index.html");
        String html = "<!doctype html><html lang=\"zh\"><head><style>h1{color:red}</style></head>\r\n"
                + "<body><div><header><h1 class=\"title\"><span>  诡事簿  </span></h1></header></div>\r\n"
                + "<main><h1>诡事簿</h1></main><script>console.log('诡事簿')</script></body></html>\r\n";
        Files.writeString(index, html);
        if (type == CodeGenTypeEnum.MULTI_FILE) {
            Files.writeString(directory.resolve("style.css"), "body { color: red; }");
            Files.writeString(directory.resolve("script.js"), "console.log('ok');");
        }
        String prompt = visualPrompt("修改成魅魔", "html > body > div > header > h1", "诡事簿");

        String response = facade.generateAndSaveCodeStream(prompt, type, appId).blockLast(Duration.ofSeconds(5));

        assertTrue(response.contains("已更新选中元素的文字"));
        assertEquals(html.replace("<span>  诡事簿  </span>", "<span>  魅魔  </span>"), Files.readString(index));
        if (type == CodeGenTypeEnum.MULTI_FILE) {
            assertEquals("body { color: red; }", Files.readString(directory.resolve("style.css")));
            assertEquals("console.log('ok');", Files.readString(directory.resolve("script.js")));
        }
        verify(factory).invalidateGenerationService(appId, type, "unknown");
        verifyNoInteractions(generator);
    }

    @Test
    void visualTextEditRefusesStaleSelectionAndEscapesLiteralMarkup() throws Exception {
        long appId = newApp(CodeGenTypeEnum.HTML);
        Path directory = Files.createDirectories(root.resolve("html_" + appId));
        Path index = directory.resolve("index.html");
        String html = "<html><body><h1 id=\"title\">当前标题</h1><p>页尾</p></body></html>";
        Files.writeString(index, html);

        String stale = visualPrompt("修改成魅魔", "#title", "过期标题");
        assertThrows(BusinessException.class, () -> facade.generateAndSaveCodeStream(stale, CodeGenTypeEnum.HTML, appId)
                .blockLast(Duration.ofSeconds(5)));
        assertEquals(html, Files.readString(index));

        String quoted = visualPrompt("将标题改成“<b>新 & 标题</b>”", "#title", "当前标题");
        facade.generateAndSaveCodeStream(quoted, CodeGenTypeEnum.HTML, appId).blockLast(Duration.ofSeconds(5));
        assertEquals(html.replace("当前标题", "&lt;b&gt;新 &amp; 标题&lt;/b&gt;"), Files.readString(index));
        verifyNoInteractions(generator);
    }

    @Test
    void visualColorChangeStillUsesTheModel() throws Exception {
        long appId = newApp(CodeGenTypeEnum.HTML);
        String prompt = visualPrompt("将标题改成红色", "#title", "标题");
        String html = "<html><h1 id=\"title\" style=\"color:red\">标题</h1></html>";
        when(generator.generateHtmlCodeStream(prompt)).thenReturn(Flux.just(html));

        facade.generateAndSaveCodeStream(prompt, CodeGenTypeEnum.HTML, appId).blockLast(Duration.ofSeconds(5));

        verify(generator).generateHtmlCodeStream(prompt);
        assertEquals(html, Files.readString(root.resolve("html_" + appId).resolve("index.html")));
    }

    private static String visualPrompt(String text, String selector, String oldText) {
        return text + "\n\n【可视化编辑目标】\nHTML 标签：h1\nCSS 选择器：" + selector + "\n元素文本：" + oldText;
    }

    @AfterEach
    void cleanUp() throws Exception {
        // 只清理本测试独占目录内的固定输出文件，不递归删除。
        for (Path dir : testDirs) {
            assertEquals(root, dir.getParent());
            for (String filename : List.of("index.html", "style.css", "script.js")) {
                Files.deleteIfExists(dir.resolve(filename));
            }
            Files.deleteIfExists(dir);
        }
    }

    @ParameterizedTest
    @EnumSource(value = CodeGenTypeEnum.class, names = {"HTML", "MULTI_FILE"})
    void streamSavesEditsToEachAppDirectory(CodeGenTypeEnum type) throws Exception {
        long appId = newApp(type);
        long otherAppId = newApp(type);
        String firstCode = code(type, "original");
        String secondCode = code(type, "updated");
        if (type == CodeGenTypeEnum.HTML) {
            when(generator.generateHtmlCodeStream(anyString())).thenReturn(
                    Flux.just(firstCode), Flux.just(secondCode), Flux.just(code(type, "other")));
        } else {
            when(generator.generateMultiFileCodeStream(anyString())).thenReturn(
                    Flux.just(firstCode), Flux.just(secondCode), Flux.just(code(type, "other")));
        }

        facade.generateAndSaveCodeStream("创建网站", type, appId).blockLast(Duration.ofSeconds(5));
        Path appDir = root.resolve(type.getValue() + "_" + appId);
        assertEquals("<html><h1>original</h1></html>", Files.readString(appDir.resolve("index.html")));

        String editPrompt = "修改标题\n\n【可视化编辑目标】\nHTML 标签：h1\nCSS 选择器：html > body > h1";
        facade.generateAndSaveCodeStream(editPrompt, type, appId).blockLast(Duration.ofSeconds(5));
        assertEquals("<html><h1>updated</h1></html>", Files.readString(appDir.resolve("index.html")));
        facade.generateAndSaveCodeStream("创建另一个网站", type, otherAppId).blockLast(Duration.ofSeconds(5));
        assertEquals("<html><h1>other</h1></html>", Files.readString(root.resolve(type.getValue() + "_" + otherAppId).resolve("index.html")));
        assertEquals("<html><h1>updated</h1></html>", Files.readString(appDir.resolve("index.html")));
        if (type == CodeGenTypeEnum.HTML) {
            verify(generator).generateHtmlCodeStream("创建网站");
            verify(generator).generateHtmlCodeStream(editPrompt);
            verify(generator).generateHtmlCodeStream("创建另一个网站");
        } else {
            assertEquals("body { color: red; }", Files.readString(appDir.resolve("style.css")));
            assertEquals("console.log('ok');", Files.readString(appDir.resolve("script.js")));
            verify(generator).generateMultiFileCodeStream("创建网站");
            verify(generator).generateMultiFileCodeStream(editPrompt);
            verify(generator).generateMultiFileCodeStream("创建另一个网站");
        }
    }

    @Test
    void singleFileTextReplyPreservesTheExistingPage() throws Exception {
        CodeGenTypeEnum type = CodeGenTypeEnum.HTML;
        long appId = newApp(type);
        String previous = "<!DOCTYPE html><html><h1>原网页</h1></html>";
        when(generator.generateHtmlCodeStream("创建")).thenReturn(Flux.just(previous));
        when(generator.generateHtmlCodeStream("刚才改了什么")).thenReturn(Flux.just("我创建了一个页面。"));
        facade.generateAndSaveCodeStream("创建", type, appId).blockLast(Duration.ofSeconds(5));

        assertEquals("我创建了一个页面。", facade.generateAndSaveCodeStream("刚才改了什么", type, appId)
                .blockLast(Duration.ofSeconds(5)));
        assertEquals(previous, Files.readString(root.resolve("html_" + appId).resolve("index.html")));
    }

    @ParameterizedTest
    @EnumSource(value = CodeGenTypeEnum.class, names = {"HTML", "MULTI_FILE"})
    void completeHtmlIsSavedWhenTheReplyAlsoContainsAnExplanation(CodeGenTypeEnum type) throws Exception {
        long appId = newApp(type);
        Path appDir = root.resolve(type.getValue() + "_" + appId);
        String html = "<!DOCTYPE html>\n<html lang=\"zh-CN\"><body><h1>小樱桃</h1></body></html>";
        String response = "已修改标题。\n```html\n" + html + "\n```";
        if (type == CodeGenTypeEnum.MULTI_FILE) {
            response += "\n```css\nbody {}\n```\n```javascript\nconsole.log('ok');\n```";
        }
        Flux<String> chunks = Flux.just(response.substring(0, 7), response.substring(7));
        if (type == CodeGenTypeEnum.HTML) {
            when(generator.generateHtmlCodeStream("把林樱改为小樱桃")).thenReturn(chunks);
        } else {
            CodeFileSaverExecutor.executeSaver(completeResult(), type, appId);
            when(generator.generateMultiFileCodeStream("把林樱改为小樱桃")).thenReturn(chunks);
        }

        String received = facade.generateAndSaveCodeStream("把林樱改为小樱桃", type, appId)
                .reduce("", String::concat).block(Duration.ofSeconds(5));

        assertEquals(response, received);
        assertEquals(html, Files.readString(appDir.resolve("index.html")));
        if (type == CodeGenTypeEnum.MULTI_FILE) {
            assertEquals("body {}", Files.readString(appDir.resolve("style.css")));
            assertEquals("console.log('ok');", Files.readString(appDir.resolve("script.js")));
            verify(generator).generateMultiFileCodeStream("把林樱改为小樱桃");
            verifyNoMoreInteractions(generator);
        }
    }

    @ParameterizedTest
    @EnumSource(value = CodeGenTypeEnum.class, names = {"HTML", "MULTI_FILE"})
    void synchronousGenerationAlsoUsesTheAppId(CodeGenTypeEnum type) throws Exception {
        long appId = newApp(type);
        if (type == CodeGenTypeEnum.HTML) {
            HtmlCodeResult result = new HtmlCodeResult();
            result.setHtmlCode("<h1>同步生成</h1>");
            when(generator.generateHtmlCode("同步生成")).thenReturn(result);
        } else {
            MultiFileCodeResult result = completeResult();
            when(generator.generateMultiFileCode("同步生成")).thenReturn(result);
        }
        Path saved = facade.generateAndSaveCode("同步生成", type, appId).toPath().toAbsolutePath().normalize();
        assertEquals(root.resolve(type.getValue() + "_" + appId), saved);
        assertTrue(Files.isRegularFile(saved.resolve("index.html")));
    }

    @ParameterizedTest
    @EnumSource(value = CodeGenTypeEnum.class, names = {"HTML", "MULTI_FILE"})
    void streamAndSavedCodePreserveInternalSpacesAndIndentation(CodeGenTypeEnum type) throws Exception {
        long appId = newApp(type);
        String html = "<html><pre>  甲  乙  \r\n\t  第二行  \n  </pre></html>";
        String css = "pre {\n    white-space: pre-wrap;\n    --label: \" a  b \";\n}";
        String js = "const label = \" a  b \";\n\tconsole.log(label);";
        String response = "```html\n" + html + "\n```";
        if (type == CodeGenTypeEnum.MULTI_FILE) {
            response += "\n```css\n" + css + "\n```\n```javascript\n" + js + "\n```";
        }
        // 按单字符分片，空格、制表符及换行分别作为独立分片通过生成链路。
        String expectedResponse = response;
        List<String> chunks = IntStream.range(0, response.length())
                .mapToObj(index -> expectedResponse.substring(index, index + 1)).toList();
        if (type == CodeGenTypeEnum.HTML) {
            when(generator.generateHtmlCodeStream(anyString())).thenReturn(Flux.fromIterable(chunks));
        } else {
            when(generator.generateMultiFileCodeStream(anyString())).thenReturn(Flux.fromIterable(chunks));
        }

        List<String> received = facade.generateAndSaveCodeStream("保留代码空白", type, appId)
                .collectList().block(Duration.ofSeconds(5));

        assertNotNull(received);
        assertEquals(chunks, received);
        assertEquals(response, String.join("", received));
        Path dir = root.resolve(type.getValue() + "_" + appId);
        assertEquals(html, Files.readString(dir.resolve("index.html")));
        if (type == CodeGenTypeEnum.MULTI_FILE) {
            assertEquals(css, Files.readString(dir.resolve("style.css")));
            assertEquals(js, Files.readString(dir.resolve("script.js")));
        }
    }

    @Test
    void incompleteResultsAndFailedStreamsPreservePreviouslySavedFiles() throws Exception {
        long appId = newApp(CodeGenTypeEnum.MULTI_FILE);
        Path appDir = CodeFileSaverExecutor.executeSaver(completeResult(), CodeGenTypeEnum.MULTI_FILE, appId).toPath();
        String previous = Files.readString(appDir.resolve("index.html"));
        MultiFileCodeResult incomplete = new MultiFileCodeResult();
        incomplete.setHtmlCode("<h1>不应覆盖</h1>");
        assertThrows(BusinessException.class,
                () -> CodeFileSaverExecutor.executeSaver(incomplete, CodeGenTypeEnum.MULTI_FILE, appId));
        when(generator.generateMultiFileCodeStream(anyString())).thenReturn(
                Flux.concat(Flux.just(code(CodeGenTypeEnum.MULTI_FILE, "partial")), Flux.error(new IllegalStateException("模型失败"))));
        assertThrows(IllegalStateException.class, () -> facade.generateAndSaveCodeStream("修改", CodeGenTypeEnum.MULTI_FILE, appId)
                .blockLast(Duration.ofSeconds(5)));
        assertEquals(previous, Files.readString(appDir.resolve("index.html")));
        assertEquals("body {}", Files.readString(appDir.resolve("style.css")));
        assertEquals("console.log('ok');", Files.readString(appDir.resolve("script.js")));
    }

    @Test
    void missingGenerationTypeIsRejectedBeforeCallingModel() {
        assertThrows(BusinessException.class, () -> facade.generateAndSaveCode("创建", null, 1L));
        assertThrows(BusinessException.class, () -> facade.generateAndSaveCodeStream("创建", null, 1L));
        verifyNoInteractions(generator);
    }

    @Test
    void invalidAppIdsAreRejectedBeforeSaving() {
        for (Long appId : new Long[] {null, 0L, -1L}) {
            assertThrows(BusinessException.class, () -> CodeFileSaverExecutor.executeSaver(completeResult(), CodeGenTypeEnum.MULTI_FILE, appId));
        }
    }

    private long newApp(CodeGenTypeEnum type) {
        long appId = IdUtil.getSnowflakeNextId();
        Path dir = root.resolve(type.getValue() + "_" + appId);
        assertFalse(Files.exists(dir));
        testDirs.add(dir);
        return appId;
    }

    private String code(CodeGenTypeEnum type, String title) {
        String html = "```html\n<html><h1>" + title + "</h1></html>\n```";
        return type == CodeGenTypeEnum.HTML ? html
                : html + "\n```css\nbody { color: red; }\n```\n```javascript\nconsole.log('ok');\n```";
    }

    private MultiFileCodeResult completeResult() {
        MultiFileCodeResult result = new MultiFileCodeResult();
        result.setHtmlCode("<h1>完整网站</h1>");
        result.setCssCode("body {}");
        result.setJsCode("console.log('ok');");
        return result;
    }
}
