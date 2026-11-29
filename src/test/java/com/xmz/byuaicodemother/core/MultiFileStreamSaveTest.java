package com.xmz.byuaicodemother.core;

import cn.hutool.core.util.IdUtil;
import com.xmz.byuaicodemother.ai.AiCodeGeneratorService;
import com.xmz.byuaicodemother.ai.AiCodeGeneratorServiceFactory;
import com.xmz.byuaicodemother.ai.model.MultiFileCodeResult;
import com.xmz.byuaicodemother.exception.BusinessException;
import com.xmz.byuaicodemother.model.enums.CodeGenTypeEnum;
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
    void incompleteOutputFinishesWithoutSavingOrRequestingTheModelAgain(String content) {
        long appId = IdUtil.getSnowflakeNextId();
        AiCodeGeneratorService service = mock(AiCodeGeneratorService.class);
        when(service.generateMultiFileCodeStream("测试页面")).thenReturn(Flux.just(content));
        AiCodeGeneratorFacade facade = facadeWith(service);

        assertEquals(List.of(content), facade.generateAndSaveCodeStream("测试页面", CodeGenTypeEnum.MULTI_FILE, appId)
                .collectList().block(Duration.ofSeconds(15)));
        assertFalse(Files.exists(ROOT.resolve("multi_file_" + appId)));
        verify(service).generateMultiFileCodeStream("测试页面");
        verifyNoMoreInteractions(service);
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
        when(factory.getAiCodeGeneratorService(anyLong(), eq(CodeGenTypeEnum.MULTI_FILE))).thenReturn(service);
        AiCodeGeneratorFacade facade = new AiCodeGeneratorFacade();
        ReflectionTestUtils.setField(facade, "aiCodeGeneratorServiceFactory", factory);
        return facade;
    }

}
