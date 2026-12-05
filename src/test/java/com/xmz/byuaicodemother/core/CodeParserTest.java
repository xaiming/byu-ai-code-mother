package com.xmz.byuaicodemother.core;

import com.xmz.byuaicodemother.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 当前简版解析器的文本契约测试，不调用模型；完整性由保存器最终校验。 */
class CodeParserTest {
    @Test
    void extractsHtmlAndIgnoresExplanations() {
        var result = CodeParser.parseHtmlCode("说明\n```html\n<html><style>body{color:red}</style><script>alert(1)</script></html>\n```\n完成");
        assertEquals("<html><style>body{color:red}</style><script>alert(1)</script></html>", result.getHtmlCode());
    }

    @Test
    void extractsThreeFilesRegardlessOfOrderAndLanguageCase() {
        var result = CodeParser.parseMultiFileCode("""
                script.js
                ```JS
                const message = `hello`;
                ```
                index.html
                ```HTML
                <html>你好</html>
                ```
                style.css
                ```css
                body { color: pink; }
                ```
                """);
        assertEquals("<html>你好</html>", result.getHtmlCode());
        assertEquals("body { color: pink; }", result.getCssCode());
        assertEquals("const message = `hello`;", result.getJsCode());
    }

    @Test
    void supportsWindowsNewlinesAndTrimsBoundaryWhitespace() {
        var result = CodeParser.parseMultiFileCode("```html\r\n  <pre>  hello  </pre>\r\n```\r\n```css\r\n  pre { color: red; }\r\n```\r\n```javascript\r\n  console.log('你好');\r\n```");
        assertEquals("<pre>  hello  </pre>", result.getHtmlCode());
        assertEquals("console.log('你好');", result.getJsCode());
        assertEquals("pre { color: red; }", result.getCssCode());
    }

    @Test
    void partialResourcesStayNullForFeedbackAndAreRejectedBySaver() {
        String html = "```html\n<h1>Hello</h1>\n```\n";
        String css = "```css\nbody {}\n```\n";
        String js = "```js\nconsole.log('ok');\n```\n";
        assertNull(CodeParser.parseMultiFileCode(html).getCssCode());
        assertNull(CodeParser.parseMultiFileCode(html + css).getJsCode());
        assertNull(CodeParser.parseMultiFileCode(html + js).getCssCode());
        for (String text : new String[] {html, html + css, html + js,
                html + "```css\n \n```\n" + js, html + css + "```javascript\n \n```"}) {
            assertThrows(BusinessException.class, () -> CodeFileSaver.saveMultiFileCodeResult(CodeParser.parseMultiFileCode(text)));
        }
    }

    @Test
    void supportsRawHtmlDocumentInSingleFileMode() {
        assertEquals("<!DOCTYPE html><html><body>Hello</body></html>",
                CodeParser.parseHtmlCode("  <!DOCTYPE html><html><body>Hello</body></html>  ").getHtmlCode());
    }

    @Test
    void preservesJavascriptTemplateStringsInsideHtml() {
        String html = "<html><script>const greeting = `hello ${name}`;</script></html>";
        assertEquals(html, CodeParser.parseHtmlCode("```html\n" + html + "\n```").getHtmlCode());
    }

    @Test
    void unrecognizedMultiFileOutputCannotBeSaved() {
        for (String text : new String[] {"", "  ", "生成失败", "```css\nbody {}\n```", "```html\n \n```"}) {
            var result = CodeParser.parseMultiFileCode(text);
            assertNull(result.getHtmlCode());
            assertThrows(BusinessException.class, () -> CodeFileSaver.saveMultiFileCodeResult(result));
        }
    }

    @Test
    void truncatedResourceIsNotReturnedAsCompleteCode() {
        var result = CodeParser.parseMultiFileCode("```html\n<html></html>\n```\n```css\nbody {");
        assertEquals("<html></html>", result.getHtmlCode());
        assertNull(result.getCssCode());
        assertThrows(BusinessException.class, () -> CodeFileSaver.saveMultiFileCodeResult(result));
    }

    @Test
    void keepsBackticksInsideFileContentAndAcceptsFileNameFence() {
        var result = CodeParser.parseMultiFileCode("```index.html\n<h1>标题</h1>\n```\n"
                + "````script.js\nconst markdown = '```';\n````");
        assertEquals("<h1>标题</h1>", result.getHtmlCode());
        assertEquals("const markdown = '```';", result.getJsCode());
    }

    @Test
    void simpleParserSelectsFirstMatchingBlock() {
        assertEquals("<h1>A</h1>", CodeParser.parseHtmlCode("```html\n<h1>A</h1>\n```\n```html\n<h1>B</h1>\n```").getHtmlCode());
        assertEquals("a()", CodeParser.parseMultiFileCode("```js\na()\n```\n```javascript\nb()\n```").getJsCode());
    }

    @Test
    void ignoresOtherLanguageBlocks() {
        assertEquals("<h1>OK</h1>", CodeParser.parseHtmlCode("```text\n说明\n```\n```html\n<h1>OK</h1>\n```").getHtmlCode());
    }
}
