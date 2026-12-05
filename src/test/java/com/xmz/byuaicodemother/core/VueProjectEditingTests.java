package com.xmz.byuaicodemother.core;

import cn.hutool.core.util.IdUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.xmz.byuaicodemother.ai.AiCodeGeneratorServiceFactory;
import com.xmz.byuaicodemother.ai.tools.ExitTool;
import com.xmz.byuaicodemother.ai.tools.FileDeleteTool;
import com.xmz.byuaicodemother.ai.tools.FileDirReadTool;
import com.xmz.byuaicodemother.ai.tools.FileModifyTool;
import com.xmz.byuaicodemother.ai.tools.FileReadTool;
import com.xmz.byuaicodemother.ai.tools.FileWriteTool;
import com.xmz.byuaicodemother.ai.tools.ToolManager;
import com.xmz.byuaicodemother.constant.AppConstant;
import com.xmz.byuaicodemother.core.builder.VueProjectBuilder;
import com.xmz.byuaicodemother.core.handler.JsonMessageStreamHandler;
import com.xmz.byuaicodemother.model.enums.CodeGenTypeEnum;
import com.xmz.byuaicodemother.service.ChatHistoryService;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.community.store.memory.chat.redis.RedisChatMemoryStore;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.PartialResponse;
import dev.langchain4j.model.chat.response.PartialResponseContext;
import dev.langchain4j.model.chat.response.PartialToolCall;
import dev.langchain4j.model.chat.response.PartialToolCallContext;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.model.chat.response.StreamingHandle;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.core.publisher.Mono;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class VueProjectEditingTests {

    private final long appId = IdUtil.getSnowflakeNextId();
    private final Path generatedRoot = Path.of(AppConstant.CODE_OUTPUT_ROOT_DIR).toAbsolutePath().normalize();
    private final Path project = generatedRoot.resolve("vue_project_" + appId);
    private final FileDirReadTool directory = new FileDirReadTool();
    private final FileReadTool reader = new FileReadTool();
    private final FileModifyTool modifier = new FileModifyTool();
    private final FileWriteTool writer = new FileWriteTool();
    private final FileDeleteTool deleter = new FileDeleteTool();

    @AfterEach
    void cleanUp() throws Exception {
        if (Files.exists(project)) {
            assertEquals(generatedRoot.toRealPath(), project.toRealPath().getParent());
            try (var paths = Files.walk(project)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(path);
                }
            }
        }
    }

    @Test
    void modelReadsAndEditsTheSavedProjectThenStreamsTheChangesAndBuilds() throws Exception {
        String source = "<template>\r\n  <h1>原始标题</h1>\r\n  <footer>保留</footer>\r\n</template>\r\n";
        String updated = source.replace("原始标题", "更新标题");
        assertTrue(writer.writeFile("src/App.vue", source, appId).startsWith("文件写入成功"));
        assertTrue(writer.writeFile("src/Unused.vue", "<template>旧组件</template>", appId).startsWith("文件写入成功"));

        String prompt = "修改标题\n\n【可视化编辑目标】\nHTML 标签：h1\nCSS 选择器：#app > h1";
        List<ToolExecutionRequest> actions = List.of(
                toolCall("readDir", JSONUtil.createObj()),
                toolCall("readFile", filePath("src/App.vue")),
                toolCall("modifyFile", filePath("src/App.vue").set("oldContent", "<template>\n  <h1>原始标题</h1>")
                        .set("newContent", "<template>\n  <h1>更新标题</h1>")),
                toolCall("deleteFile", filePath("src/Unused.vue")),
                toolCall("writeFile", filePath("src/notes.txt").set("content", "更新记录")),
                toolCall("exit", JSONUtil.createObj()));
        List<String> expectedToolResults = List.of("src/App.vue", source, "文件修改成功", "文件删除成功", "文件写入成功");
        AtomicInteger step = new AtomicInteger();
        StreamingHandle handle = mock(StreamingHandle.class);
        StreamingChatModel model = new StreamingChatModel() {
            @Override
            public void doChat(ChatRequest request, StreamingChatResponseHandler handler) {
                int index = step.getAndIncrement();
                if (index == 0) {
                    Set<String> names = request.toolSpecifications().stream().map(ToolSpecification::name)
                            .collect(Collectors.toSet());
                    assertEquals(Set.of("readDir", "readFile", "modifyFile", "deleteFile", "writeFile", "exit"), names);
                    assertEquals(prompt, assertInstanceOf(UserMessage.class, request.messages().getLast()).singleText());
                } else {
                    var result = assertInstanceOf(ToolExecutionResultMessage.class, request.messages().getLast());
                    assertTrue(result.text().contains(expectedToolResults.get(index - 1)), result.text());
                }
                ToolExecutionRequest action = actions.get(index);
                String summary = "exit".equals(action.name()) ? "修改已完成" : null;
                if (summary != null) {
                    handler.onPartialResponse(new PartialResponse(summary), new PartialResponseContext(handle));
                }
                var call = PartialToolCall.builder().index(0).id(action.id()).name(action.name())
                        .partialArguments("{").build();
                handler.onPartialToolCall(call, new PartialToolCallContext(handle));
                handler.onCompleteResponse(ChatResponse.builder().aiMessage(AiMessage.from(summary, List.of(action))).build());
            }
        };

        ToolManager tools = new ToolManager(List.of(directory, reader, modifier, writer, deleter, new ExitTool()));
        AiCodeGeneratorFacade facade = vueFacade(vueFactory(model, tools));

        VueProjectBuilder builder = mock(VueProjectBuilder.class);
        when(builder.buildProjectAsync(project.toString())).thenAnswer(invocation -> {
            assertEquals(updated, Files.readString(project.resolve("src/App.vue")));
            assertFalse(Files.exists(project.resolve("src/Unused.vue")));
            assertEquals("更新记录", Files.readString(project.resolve("src/notes.txt")));
            return Mono.just(true);
        });
        JsonMessageStreamHandler streamHandler = new JsonMessageStreamHandler();
        ReflectionTestUtils.setField(streamHandler, "toolManager", tools);
        ReflectionTestUtils.setField(streamHandler, "vueProjectBuilder", builder);
        StringBuilder history = new StringBuilder();

        String stream = streamHandler.handle(facade.generateAndSaveCodeStream(prompt, CodeGenTypeEnum.VUE_PROJECT, appId),
                history, appId).reduce("", String::concat).block(Duration.ofSeconds(10));

        assertNotNull(stream);
        assertTrue(stream.contains("[选择工具] 读取目录"));
        assertTrue(stream.contains("[工具调用] 读取目录 项目根目录"));
        assertTrue(stream.contains("[工具调用] 读取文件 src/App.vue"));
        assertTrue(stream.contains("[工具调用] 修改文件 src/App.vue"));
        assertTrue(stream.contains("替换前\n```vue\n<template>\n  <h1>原始标题</h1>"));
        assertTrue(stream.contains("替换后\n```vue\n<template>\n  <h1>更新标题</h1>"));
        assertTrue(stream.contains("[工具调用] 删除文件 src/Unused.vue"));
        assertTrue(stream.contains("[工具调用] 写入文件 src/notes.txt"));
        assertTrue(stream.contains("[工具调用] 退出工具调用\n[执行结束]"));
        assertTrue(stream.indexOf("修改已完成") < stream.indexOf("[执行结束]"));
        assertTrue(stream.indexOf("[执行结束]") < stream.indexOf("正在构建 Vue 预览"));
        assertTrue(stream.contains("正在构建 Vue 预览"));
        assertTrue(history.toString().contains("替换后"));
        assertFalse(history.toString().contains("<footer>保留</footer>"));
        verify(builder).buildProjectAsync(project.toString());
        assertEquals(actions.size(), step.get());
    }

    @Test
    void exceedsLangChain4jDefaultRoundLimitAndStopsWhenModelCallsExit() throws Exception {
        Files.createDirectories(project);
        int totalRounds = 120;
        AtomicInteger rounds = new AtomicInteger();
        try (var modelExecutor = Executors.newSingleThreadExecutor()) {
            StreamingChatModel model = new StreamingChatModel() {
                @Override
                public void doChat(ChatRequest request, StreamingChatResponseHandler handler) {
                    int number = rounds.incrementAndGet();
                    modelExecutor.execute(() -> {
                        String tool = number < totalRounds ? "readDir" : "exit";
                        handler.onCompleteResponse(ChatResponse.builder()
                                .aiMessage(AiMessage.from(toolCall(tool, JSONUtil.createObj()))).build());
                    });
                }
            };
            var facade = vueFacade(vueFactory(model, new ToolManager(List.of(directory, new ExitTool()))));
            facade.generateAndSaveCodeStream("检查工程后结束", CodeGenTypeEnum.VUE_PROJECT, appId)
                    .blockLast(Duration.ofSeconds(10));
            assertEquals(totalRounds, rounds.get());
        }
    }

    private static AiCodeGeneratorServiceFactory vueFactory(StreamingChatModel model, ToolManager tools) {
        AiCodeGeneratorServiceFactory factory = new AiCodeGeneratorServiceFactory();
        ReflectionTestUtils.setField(factory, "toolManager", tools);
        var modelBeans = new StaticListableBeanFactory();
        modelBeans.addBean("reasoningStreamingChatModel", model);
        ReflectionTestUtils.setField(factory, "reasoningModels", modelBeans.getBeanProvider(StreamingChatModel.class));
        ReflectionTestUtils.setField(factory, "redisChatMemoryStore", mockMemoryStore());
        ReflectionTestUtils.setField(factory, "chatHistoryService", mock(ChatHistoryService.class));
        return factory;
    }

    private static AiCodeGeneratorFacade vueFacade(AiCodeGeneratorServiceFactory factory) {
        var facade = new AiCodeGeneratorFacade();
        ReflectionTestUtils.setField(facade, "aiCodeGeneratorServiceFactory", factory);
        return facade;
    }

    @Test
    void toolsLeaveAmbiguousMatchesAndNonSourcePathsUntouched() throws Exception {
        Path artifact = Files.createDirectories(project.resolve("dist")).resolve("index.html");
        Files.writeString(artifact, "构建产物");
        String source = "<h1>重复</h1>\n<h2>重复</h2>";
        assertTrue(writer.writeFile("src/App.vue", source, appId).startsWith("文件写入成功"));

        String failure = modifier.modifyFile("src/App.vue", "重复", "新的标题", appId);
        assertTrue(failure.contains("唯一出现"), failure);
        assertEquals(source, Files.readString(project.resolve("src/App.vue")));
        assertTrue(directory.readDir("src", appId).contains("App.vue"));
        assertFalse(directory.readDir(null, appId).contains("dist"));
        assertTrue(reader.readFile("dist/index.html", appId).startsWith("工具执行失败"));
        assertTrue(deleter.deleteFile("src", appId).startsWith("工具执行失败"));
        assertTrue(writer.writeFile(artifact.toString(), "新内容", appId).startsWith("工具执行失败"));
        assertTrue(reader.readFile("../outside.txt", appId).startsWith("工具执行失败"));
        assertEquals("构建产物", Files.readString(artifact));
    }

    @Test
    @EnabledIfSystemProperty(named = "byu.vue.edit.integration", matches = "true")
    void dockerBuilderReplacesPreviewAfterAnIncrementalEdit() throws Exception {
        assertTrue(writer.writeFile("package.json", """
                {"name":"vue-edit-build-fixture","private":true,"scripts":{"build":"node build.mjs"}}
                """, appId).startsWith("文件写入成功"));
        assertTrue(writer.writeFile("build.mjs", """
                import { mkdir, readFile, writeFile } from 'node:fs/promises'
                const component = await readFile('src/App.vue', 'utf8')
                const markup = component.split('<template>')[1].split('</template>')[0]
                await mkdir('dist', { recursive: true })
                await writeFile('dist/index.html', '<!doctype html>' + markup)
                """, appId).startsWith("文件写入成功"));
        String source = "<template><h1>原始标题</h1><footer>保留</footer></template>";
        assertTrue(writer.writeFile("src/App.vue", source, appId).startsWith("文件写入成功"));
        VueProjectBuilder builder = new VueProjectBuilder();
        Path preview = project.resolve("dist/index.html");
        assertTrue(builder.buildProject(project.toString()));
        assertEquals("<!doctype html><h1>原始标题</h1><footer>保留</footer>", Files.readString(preview));

        String result = modifier.modifyFile("src/App.vue", "<h1>原始标题</h1>", "<h1>更新标题</h1>", appId);
        assertTrue(result.startsWith("文件修改成功"), result);
        assertTrue(builder.buildProject(project.toString()));
        assertEquals("<!doctype html><h1>更新标题</h1><footer>保留</footer>", Files.readString(preview));
    }

    private static ToolExecutionRequest toolCall(String name, JSONObject arguments) {
        return ToolExecutionRequest.builder().id(name).name(name).arguments(arguments.toString()).build();
    }

    private static JSONObject filePath(String path) {
        return JSONUtil.createObj().set("relativeFilePath", path);
    }

    private static RedisChatMemoryStore mockMemoryStore() {
        RedisChatMemoryStore store = mock(RedisChatMemoryStore.class);
        AtomicReference<List<ChatMessage>> messages = new AtomicReference<>(List.of());
        when(store.getMessages(any())).thenAnswer(invocation -> messages.get());
        doAnswer(invocation -> {
            messages.set(List.copyOf(invocation.getArgument(1)));
            return null;
        }).when(store).updateMessages(any(), anyList());
        return store;
    }
}
