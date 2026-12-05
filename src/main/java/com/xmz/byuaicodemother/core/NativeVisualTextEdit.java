package com.xmz.byuaicodemother.core;

import com.xmz.byuaicodemother.constant.AppConstant;
import com.xmz.byuaicodemother.exception.BusinessException;
import com.xmz.byuaicodemother.exception.ErrorCode;
import com.xmz.byuaicodemother.model.enums.CodeGenTypeEnum;
import com.xmz.byuaicodemother.utils.SourceFileWriter;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Entities;
import org.jsoup.nodes.TextNode;
import org.jsoup.parser.Parser;
import org.jsoup.select.Selector;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

final class NativeVisualTextEdit {

    private static final Set<String> TEXT_TAGS = Set.of("h1", "h2", "h3", "h4", "h5", "h6",
            "p", "span", "a", "button", "label", "li", "strong", "em", "div");
    private static final Pattern TARGET = Pattern.compile("(?s)\\A(.*)\\R\\R【可视化编辑目标】\\R"
            + "HTML 标签：([a-zA-Z][a-zA-Z0-9-]{0,63})\\RCSS 选择器：([^\\r\\n]{1,400})"
            + "\\R元素文本：([^\\r\\n]{1,160})\\z");
    private static final Pattern CHANGE = Pattern.compile("^(?:请\\s*)?"
            + "(?:(?:把|将)?(?:所选|选中(?:的)?|这个|当前|该)?(?:标题(?:文字)?|文字(?:内容)?|文本(?:内容)?|文案)\\s*)?"
            + "(?:修改|更改|替换|换|改)(?:为|成)\\s*[：:]?\\s*(.+)$");
    private static final Pattern QUOTED = Pattern.compile("^(?:“([^”]+)”|「([^」]+)」|\"([^\"]+)\")\\s*[。！.]?$");
    private static final Pattern SHORT_TEXT = Pattern.compile("[\\p{L}\\p{N} ·&_.-]{1,48}");
    private static final Pattern OTHER_EDIT = Pattern.compile(
            "颜色|色$|字体|字号|加粗|斜体|下划线|大小|风格|主题|样式|对齐|居中|边框|圆角|阴影|背景|布局"
                    + "|图标|图片|链接|动画|按钮|列表|删除|隐藏|然后|并且|同时|再把|再将");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);

    private NativeVisualTextEdit() {
    }

    static Optional<String> apply(String prompt, CodeGenTypeEnum type, long appId) {
        if (type != CodeGenTypeEnum.HTML && type != CodeGenTypeEnum.MULTI_FILE) {
            return Optional.empty();
        }
        var target = TARGET.matcher(prompt);
        if (!target.matches() || !TEXT_TAGS.contains(target.group(2).toLowerCase(Locale.ROOT))) {
            return Optional.empty();
        }
        String replacement = readReplacement(target.group(1).strip());
        if (replacement == null) {
            return Optional.empty();
        }
        try {
            Path root = Path.of(AppConstant.CODE_OUTPUT_ROOT_DIR).toRealPath();
            Path directory = root.resolve(type.getValue() + "_" + appId);
            Path file = directory.resolve("index.html");
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || !directory.equals(directory.toRealPath())) {
                throw staleSelection();
            }
            String html = Files.readString(file);
            String updated = replaceText(html, target.group(2), target.group(3), target.group(4), replacement);
            if (!html.equals(updated)) {
                SourceFileWriter.replace(file, updated);
            }
            String fence = "```";
            while (updated.contains(fence)) fence += "`";
            return Optional.of("已更新选中元素的文字。\n\nindex.html\n" + fence + "html\n" + updated + "\n" + fence);
        } catch (IOException error) {
            var failure = new BusinessException(ErrorCode.OPERATION_ERROR, "无法读取或保存当前网页，请刷新预览后重试");
            failure.initCause(error);
            throw failure;
        }
    }

    private static String readReplacement(String prompt) {
        var match = CHANGE.matcher(prompt);
        if (!match.matches()) return null;
        String value = match.group(1).strip();
        var quoted = QUOTED.matcher(value);
        if (quoted.matches()) {
            for (int group = 1; group <= quoted.groupCount(); group++) {
                String text = quoted.group(group);
                if (text != null && !text.isBlank() && text.length() <= 160) return text;
            }
            return null;
        }
        return SHORT_TEXT.matcher(value).matches() && !OTHER_EDIT.matcher(value).find() ? value : null;
    }

    private static String replaceText(String html, String tag, String selector, String oldText, String replacement) {
        try {
            var matches = Jsoup.parse(html, "", Parser.htmlParser().setTrackPosition(true)).select(selector);
            if (matches.size() != 1 || !matches.first().normalName().equalsIgnoreCase(tag)) {
                throw staleSelection();
            }
            var textNodes = matches.first().nodeStream(TextNode.class)
                    .filter(node -> !normalize(node.getWholeText()).isBlank())
                    .limit(2).toList();
            if (textNodes.size() != 1 || !normalize(textNodes.getFirst().getWholeText()).equals(normalize(oldText))) {
                throw staleSelection();
            }
            var range = textNodes.getFirst().sourceRange();
            if (!range.isTracked() || range.isImplicit()) throw staleSelection();
            String original = html.substring(range.startPos(), range.endPos());
            int start = range.endPos() - original.stripLeading().length();
            int end = range.startPos() + original.stripTrailing().length();
            return html.substring(0, start) + Entities.escape(replacement) + html.substring(end);
        } catch (Selector.SelectorParseException error) {
            throw staleSelection();
        }
    }

    private static String normalize(String text) {
        return WHITESPACE.matcher(text).replaceAll(" ").strip();
    }

    private static BusinessException staleSelection() {
        return new BusinessException(ErrorCode.OPERATION_ERROR, "无法唯一定位选中的文字，请刷新预览后重新选中文字");
    }
}
