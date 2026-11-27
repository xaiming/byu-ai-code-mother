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
import org.junit.jupiter.params.provider.ValueSource;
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
    private AiCodeGeneratorFacade facade;

    @BeforeEach
    void setUp() {
        generator = mock(AiCodeGeneratorService.class);
        AiCodeGeneratorServiceFactory factory = mock(AiCodeGeneratorServiceFactory.class);
        when(factory.getAiCodeGeneratorService(anyLong())).thenReturn(generator);
        facade = new AiCodeGeneratorFacade();
        ReflectionTestUtils.setField(facade, "aiCodeGeneratorServiceFactory", factory);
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
    @EnumSource(CodeGenTypeEnum.class)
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
        assertEquals("<h1>original</h1>", Files.readString(appDir.resolve("index.html")));

        facade.generateAndSaveCodeStream("修改标题", type, appId).blockLast(Duration.ofSeconds(5));
        assertEquals("<h1>updated</h1>", Files.readString(appDir.resolve("index.html")));
        facade.generateAndSaveCodeStream("创建另一个网站", type, otherAppId).blockLast(Duration.ofSeconds(5));
        assertEquals("<h1>other</h1>", Files.readString(root.resolve(type.getValue() + "_" + otherAppId).resolve("index.html")));
        assertEquals("<h1>updated</h1>", Files.readString(appDir.resolve("index.html")));
        if (type == CodeGenTypeEnum.HTML) {
            verify(generator).generateHtmlCodeStream("创建网站");
            verify(generator).generateHtmlCodeStream("修改标题");
            verify(generator).generateHtmlCodeStream("创建另一个网站");
        } else {
            assertEquals("body { color: red; }", Files.readString(appDir.resolve("style.css")));
            assertEquals("console.log('ok');", Files.readString(appDir.resolve("script.js")));
            verify(generator).generateMultiFileCodeStream("创建网站");
            verify(generator).generateMultiFileCodeStream("修改标题");
            verify(generator).generateMultiFileCodeStream("创建另一个网站");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"css", "js", "both"})
    void partialEditsReuseOtherFilesFromTheSameApp(String edit) throws Exception {
        CodeGenTypeEnum type = CodeGenTypeEnum.MULTI_FILE;
        long appId = newApp(type);
        Path appDir = CodeFileSaverExecutor.executeSaver(completeResult(), type, appId).toPath();
        String html = Files.readString(appDir.resolve("index.html"));
        boolean editCss = !"js".equals(edit);
        boolean editJs = !"css".equals(edit);
        String css = "body { color: blue; }";
        String script = "console.log('updated');";
        String response = (editCss ? "```css\n" + css + "\n```\n" : "")
                + (editJs ? "```js\n" + script + "\n```" : "");
        when(generator.generateMultiFileCodeStream("修改指定文件")).thenReturn(Flux.just(response));
        Runnable onChatReply = mock(Runnable.class);

        assertEquals(response, facade.generateAndSaveCodeStream("修改指定文件", type, appId, onChatReply)
                .blockLast(Duration.ofSeconds(5)));
        assertEquals(html, Files.readString(appDir.resolve("index.html")));
        assertEquals(editCss ? css : "body {}", Files.readString(appDir.resolve("style.css")));
        assertEquals(editJs ? script : "console.log('ok');", Files.readString(appDir.resolve("script.js")));
        verifyNoInteractions(onChatReply);
        verify(generator).generateMultiFileCodeStream("修改指定文件");
        verifyNoMoreInteractions(generator);
    }

    @ParameterizedTest
    @EnumSource(CodeGenTypeEnum.class)
    void replyWithAnHtmlExampleStreamsWithoutWritingWebsiteFiles(CodeGenTypeEnum type) {
        long appId = newApp(type);
        String answer = "标题的写法示例：\n```html\n<h1>网站标题</h1>\n```";
        Flux<String> chunks = Flux.just(answer.substring(0, 10), answer.substring(10));
        if (type == CodeGenTypeEnum.HTML) {
            when(generator.generateHtmlCodeStream("你刚刚做了什么")).thenReturn(chunks);
        } else {
            when(generator.generateMultiFileCodeStream("你刚刚做了什么")).thenReturn(chunks);
        }
        Runnable onChatReply = mock(Runnable.class);
        String content = facade.generateAndSaveCodeStream("你刚刚做了什么", type, appId, onChatReply)
                .reduce("", String::concat).block(Duration.ofSeconds(5));

        assertEquals(answer, content);
        verify(onChatReply).run();
        assertFalse(Files.exists(root.resolve(type.getValue() + "_" + appId)));
        if (type == CodeGenTypeEnum.HTML) {
            verify(generator).generateHtmlCodeStream("你刚刚做了什么");
        } else {
            verify(generator).generateMultiFileCodeStream("你刚刚做了什么");
        }
        verifyNoMoreInteractions(generator);
    }

    @ParameterizedTest
    @EnumSource(CodeGenTypeEnum.class)
    void completeHtmlIsSavedWhenTheReplyAlsoContainsAnExplanation(CodeGenTypeEnum type) throws Exception {
        long appId = newApp(type);
        Path appDir = root.resolve(type.getValue() + "_" + appId);
        String html = "<!DOCTYPE html>\n<html lang=\"zh-CN\"><body><h1>小樱桃</h1></body></html>";
        String response = "已修改标题。\n```html\n" + html + "\n```";
        Flux<String> chunks = Flux.just(response.substring(0, 7), response.substring(7));
        if (type == CodeGenTypeEnum.HTML) {
            when(generator.generateHtmlCodeStream("把林樱改为小樱桃")).thenReturn(chunks);
        } else {
            CodeFileSaverExecutor.executeSaver(completeResult(), type, appId);
            when(generator.generateMultiFileCodeStream("把林樱改为小樱桃")).thenReturn(chunks);
        }
        Runnable onChatReply = mock(Runnable.class);

        String received = facade.generateAndSaveCodeStream("把林樱改为小樱桃", type, appId, onChatReply)
                .reduce("", String::concat).block(Duration.ofSeconds(5));

        assertEquals(response, received);
        assertEquals(html, Files.readString(appDir.resolve("index.html")));
        verifyNoInteractions(onChatReply);
        if (type == CodeGenTypeEnum.MULTI_FILE) {
            assertEquals("body {}", Files.readString(appDir.resolve("style.css")));
            assertEquals("console.log('ok');", Files.readString(appDir.resolve("script.js")));
            verify(generator).generateMultiFileCodeStream("把林樱改为小樱桃");
            verifyNoMoreInteractions(generator);
        }
    }

    @ParameterizedTest
    @EnumSource(CodeGenTypeEnum.class)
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
    @EnumSource(CodeGenTypeEnum.class)
    void streamAndSavedCodePreserveInternalSpacesAndIndentation(CodeGenTypeEnum type) throws Exception {
        long appId = newApp(type);
        String html = "<pre>  甲  乙  \r\n\t  第二行  \n  </pre>";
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
    void invalidAppIdsAreRejectedBeforeCallingModelOrSaving() {
        for (Long appId : new Long[] {null, 0L, -1L}) {
            assertThrows(BusinessException.class, () -> facade.generateAndSaveCodeStream("创建", CodeGenTypeEnum.HTML, appId));
            assertThrows(BusinessException.class, () -> CodeFileSaverExecutor.executeSaver(completeResult(), CodeGenTypeEnum.MULTI_FILE, appId));
        }
        verifyNoInteractions(generator);
    }

    private long newApp(CodeGenTypeEnum type) {
        long appId = IdUtil.getSnowflakeNextId();
        Path dir = root.resolve(type.getValue() + "_" + appId);
        assertFalse(Files.exists(dir));
        testDirs.add(dir);
        return appId;
    }

    private String code(CodeGenTypeEnum type, String title) {
        String html = "```html\n<h1>" + title + "</h1>\n```";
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
