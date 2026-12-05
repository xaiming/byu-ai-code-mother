package com.xmz.byuaicodemother.controller;

import cn.hutool.core.util.IdUtil;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.xmz.byuaicodemother.ai.AiCodeGenTypeRoutingServiceFactory;
import com.xmz.byuaicodemother.ai.AiCodeGeneratorServiceFactory;
import com.xmz.byuaicodemother.constant.AppConstant;
import com.xmz.byuaicodemother.core.builder.VueProjectBuilder;
import com.xmz.byuaicodemother.exception.ErrorCode;
import com.xmz.byuaicodemother.mapper.AppMapper;
import com.xmz.byuaicodemother.model.entity.App;
import com.xmz.byuaicodemother.model.entity.User;
import com.xmz.byuaicodemother.model.enums.CodeGenTypeEnum;
import com.xmz.byuaicodemother.service.ChatHistoryService;
import com.xmz.byuaicodemother.service.UserService;
import dev.langchain4j.community.store.memory.chat.redis.RedisChatMemoryStore;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.redisson.api.RRateLimiter;
import org.redisson.api.RateType;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 通过真实 MVC SSE 和 LangChain4j HTTP 客户端验证并发。模型供应商在本机模拟。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1",
        "spring.mvc.async.request-timeout=20000",
        "spring.datasource.url=jdbc:h2:mem:ai-concurrency;MODE=MySQL",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "cos.client.secret-id=test-only",
        "cos.client.secret-key=test-only",
        "cos.client.region=ap-guangzhou",
        "logging.level.dev.langchain4j.http.client.log.LoggingHttpClient=WARN"
})
class AiGenerationConcurrencyTests {

    private static final int CLIENT_COUNT = 10;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final ModelServer MODEL = new ModelServer();

    @LocalServerPort
    private int port;

    @Autowired
    private ApplicationContext context;
    @Autowired
    private AiCodeGeneratorServiceFactory generationFactory;
    @Autowired
    private AiCodeGenTypeRoutingServiceFactory routingFactory;
    @Autowired
    private MeterRegistry meterRegistry;

    @MockitoBean
    private AppMapper appMapper;
    @MockitoBean
    private UserService userService;
    @MockitoBean
    private ChatHistoryService chatHistoryService;
    @MockitoBean
    private RedisChatMemoryStore redisChatMemoryStore;
    @MockitoBean
    private VueProjectBuilder vueProjectBuilder;
    @MockitoBean
    private RedissonClient redisson;

    private final List<Path> nativeOutputs = new ArrayList<>();

    @DynamicPropertySource
    static void modelProperties(DynamicPropertyRegistry registry) {
        for (String type : List.of("chat-model", "streaming-chat-model")) {
            String prefix = "langchain4j.open-ai." + type;
            registry.add(prefix + ".base-url", MODEL::baseUrl);
            registry.add(prefix + ".api-key", () -> "local-concurrency-test");
            registry.add(prefix + ".model-name", () -> "concurrency-test-model");
        }
    }

    @Test
    void rejectsAnExhaustedBucketAsAnSseErrorBeforeGeneration() throws Exception {
        var bucket = mock(RRateLimiter.class);
        when(redisson.getRateLimiter("byu:rate-limit:ai-generation:5:60:user:1")).thenReturn(bucket);
        when(userService.getLoginUser(any())).thenReturn(User.builder().id(1L).build());
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()) {
            var response = client.send(request(10L, 1L, "rate-limited"), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, response.statusCode());
            assertTrue(response.body().contains("event:error"), response.body());
            assertTrue(response.body().contains(String.valueOf(ErrorCode.TOO_MANY_REQUEST.getCode())), response.body());
            assertFalse(response.body().contains("event:done"));
        }
        verify(bucket).trySetRate(RateType.OVERALL, 5, Duration.ofMinutes(1), Duration.ofHours(1));
        verifyNoInteractions(appMapper);
        verify(chatHistoryService, never()).addChatMessage(anyLong(), anyString(), anyString(), anyLong());
    }

    @AfterAll
    static void stopModel() {
        MODEL.close();
    }

    @AfterEach
    void removeNativeOutputs() throws IOException {
        for (Path output : nativeOutputs) {
            Files.deleteIfExists(output.resolve("index.html"));
            Files.deleteIfExists(output.resolve("style.css"));
            Files.deleteIfExists(output.resolve("script.js"));
            Files.deleteIfExists(output);
        }
    }

    @Test
    void modelLookupsCreateNewInstancesAndGenerationServicesAreCachedByAppAndType() {
        for (String bean : List.of("openAiChatModel", "openAiStreamingChatModel", "reasoningStreamingChatModel")) {
            assertTrue(context.isPrototype(bean), bean);
            assertNotSame(context.getBean(bean), context.getBean(bean), bean);
        }
        long firstApp = IdUtil.getSnowflakeNextId();
        long secondApp = IdUtil.getSnowflakeNextId();
        var html = generationFactory.getAiCodeGeneratorService(firstApp, CodeGenTypeEnum.HTML);
        assertSame(html, generationFactory.getAiCodeGeneratorService(firstApp, CodeGenTypeEnum.HTML));
        assertNotSame(html, generationFactory.getAiCodeGeneratorService(secondApp, CodeGenTypeEnum.HTML));
        assertNotSame(html, generationFactory.getAiCodeGeneratorService(firstApp, CodeGenTypeEnum.VUE_PROJECT));
        assertNotSame(routingFactory.createAiCodeGenTypeRoutingService(), routingFactory.createAiCodeGenTypeRoutingService());
    }

    @Test
    @Timeout(25)
    void routingCallsReachTheModelConcurrentlyBeforeAnyResponse() throws Exception {
        var batch = new Batch(CodeGenTypeEnum.HTML);
        MODEL.batch = batch;
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var calls = new ArrayList<CompletableFuture<CodeGenTypeEnum>>();
            try {
                for (int index = 0; index < CLIENT_COUNT; index++) {
                    calls.add(CompletableFuture.supplyAsync(() -> routingFactory.createAiCodeGenTypeRoutingService()
                            .routeCodeGenType("生成一个 HTML 单文件页面"), threads));
                }
                assertTrue(batch.ready.await(12, TimeUnit.SECONDS),
                        () -> "Only " + batch.requests.get() + " routing requests arrived before any response");
                assertTrue(calls.stream().noneMatch(CompletableFuture::isDone));
            } finally {
                batch.finish.countDown();
            }
            for (var call : calls) {
                assertEquals(CodeGenTypeEnum.HTML, call.get(5, TimeUnit.SECONDS));
            }
        }
    }

    @ParameterizedTest(name = "{0} allows ten concurrent SSE streams")
    @EnumSource(CodeGenTypeEnum.class)
    @Timeout(35)
    void tenAppsReceiveTheirFirstChunkWhileAllModelStreamsRemainOpen(CodeGenTypeEnum type) throws Exception {
        var batch = new Batch(type);
        MODEL.batch = batch;
        allowGeneration();

        var calls = new ArrayList<CompletableFuture<HttpResponse<InputStream>>>();
        var apps = new ArrayList<Long>();
        for (int userId = 1; userId <= CLIENT_COUNT; userId++) {
            apps.add(createTestApp(type, userId));
        }
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()) {
            try {
                for (int userId = 1; userId <= CLIENT_COUNT; userId++) {
                    calls.add(client.sendAsync(request(apps.get(userId - 1), userId, "stream-" + userId + "-first"),
                            HttpResponse.BodyHandlers.ofInputStream()));
                }
                assertTrue(batch.ready.await(12, TimeUnit.SECONDS),
                        () -> "Only " + batch.requests.get() + " model requests arrived before any stream completed");
                List<BufferedReader> readers = new ArrayList<>();
                for (int index = 0; index < CLIENT_COUNT; index++) {
                    var response = calls.get(index).get(5, TimeUnit.SECONDS);
                    assertEquals(200, response.statusCode());
                    var reader = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8));
                    readers.add(reader);
                    String first = readFrame(reader);
                    assertTrue(first.contains("stream-" + (index + 1) + "-first"), first);
                }
                assertEquals(1, batch.finish.getCount());

                // 同一应用的重复请求应直接返回业务错误，模型请求数保持不变。
                var duplicate = client.send(request(apps.getFirst(), 1, "duplicate"), HttpResponse.BodyHandlers.ofString());
                assertTrue(duplicate.body().contains("event:error"), duplicate.body());
                assertTrue(duplicate.body().contains(String.valueOf(ErrorCode.OPERATION_ERROR.getCode())), duplicate.body());
                assertEquals(CLIENT_COUNT, batch.requests.get());

                batch.finish.countDown();
                for (BufferedReader reader : readers) {
                    String tail = readFrame(reader);
                    while (!tail.isEmpty() && !tail.contains("event:done") && !tail.contains("event:error")) {
                        tail = readFrame(reader);
                    }
                    assertTrue(tail.contains("event:done"), tail);
                }
                for (int index = 0; index < CLIENT_COUNT; index++) {
                    var request = meterRegistry.find("ai_model_requests_total").tags(
                            "app_id", apps.get(index).toString(), "user_id", Integer.toString(index + 1),
                            "generation_type", type.getValue(), "status", "success").counter();
                    assertNotNull(request, "Completed model call should record the generation mode and account");
                    assertEquals(1.0, request.count());
                }
            } finally {
                batch.finish.countDown();
                for (var call : calls) {
                    if (call.isDone() && !call.isCompletedExceptionally()) {
                        call.join().body().close();
                    } else {
                        call.cancel(true);
                    }
                }
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void incompleteMultiFileModelRepliesProduceOneTerminalSseOutcome(boolean repairable) throws Exception {
        var batch = new Batch(CodeGenTypeEnum.MULTI_FILE);
        batch.finish.countDown();
        MODEL.batch = batch;
        allowGeneration();
        long appId = createTestApp(CodeGenTypeEnum.MULTI_FILE, 1);
        String prompt = repairable ? "pet-shop-repairable" : "pet-shop-incomplete";
        try (HttpClient client = HttpClient.newHttpClient()) {
            String response = client.send(request(appId, 1, prompt), HttpResponse.BodyHandlers.ofString()).body();
            assertEquals(3, batch.requests.get());
            assertTrue(response.contains(repairable ? "event:done" : "event:error"), response);
            assertFalse(response.contains(repairable ? "event:error" : "event:done"), response);
            Path output = nativeOutputs.getLast();
            if (repairable) {
                assertTrue(response.contains("index.html") && response.contains("style.css") && response.contains("script.js"));
                assertEquals("<h1>Pet shop</h1>", Files.readString(output.resolve("index.html")));
                assertEquals("body {}", Files.readString(output.resolve("style.css")));
                assertEquals("void 0;", Files.readString(output.resolve("script.js")));
            } else {
                assertTrue(response.contains("style.css") && response.contains("script.js"), response);
                assertFalse(Files.exists(output));
            }
        }
    }

    private void allowGeneration() {
        var bucket = mock(RRateLimiter.class);
        when(redisson.getRateLimiter(anyString())).thenReturn(bucket);
        when(bucket.tryAcquire()).thenReturn(true);
        when(userService.getLoginUser(any())).thenAnswer(invocation -> {
            HttpServletRequest request = invocation.getArgument(0);
            return User.builder().id(Long.parseLong(request.getHeader("X-Test-User"))).build();
        });
        when(chatHistoryService.addChatMessage(anyLong(), anyString(), anyString(), anyLong())).thenReturn(true);
        when(redisChatMemoryStore.getMessages(any())).thenReturn(List.of());
        when(redisChatMemoryStore.getMessagesAsync(any())).thenReturn(CompletableFuture.completedFuture(List.of()));
        when(redisChatMemoryStore.updateMessagesAsync(any(), anyList())).thenReturn(CompletableFuture.completedFuture(null));
        when(vueProjectBuilder.buildProjectAsync(anyString())).thenReturn(Mono.just(true));

    }

    private long createTestApp(CodeGenTypeEnum type, long userId) {
        long appId = IdUtil.getSnowflakeNextId();
        when(appMapper.selectOneById(appId)).thenReturn(App.builder().id(appId).userId(userId)
                .codeGenType(type.getValue()).build());
        if (type != CodeGenTypeEnum.VUE_PROJECT) {
            var output = Path.of(AppConstant.CODE_OUTPUT_ROOT_DIR, type.getValue() + "_" + appId);
            assertFalse(Files.exists(output));
            nativeOutputs.add(output);
        }
        return appId;
    }

    private HttpRequest request(long appId, long userId, String prompt) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port
                        + "/api/app/chat/gen/code?appId=" + appId + "&message=" + prompt))
                .header("Accept", "text/event-stream")
                .header("X-Test-User", Long.toString(userId))
                .timeout(Duration.ofSeconds(18)).build();
    }

    private static String readFrame(BufferedReader reader) throws IOException {
        var frame = new StringBuilder();
        for (String line; (line = reader.readLine()) != null; ) {
            if (line.isEmpty()) {
                if (!frame.isEmpty()) break;
            } else {
                frame.append(line).append('\n');
            }
        }
        return frame.toString();
    }

    private static final class Batch {
        final CodeGenTypeEnum type;
        final AtomicInteger requests = new AtomicInteger();
        final CountDownLatch ready = new CountDownLatch(CLIENT_COUNT);
        final CountDownLatch finish = new CountDownLatch(1);

        Batch(CodeGenTypeEnum type) {
            this.type = type;
        }
    }

    private static final class ModelServer implements AutoCloseable {
        private final HttpServer server;
        private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        private volatile Batch batch;

        ModelServer() {
            try {
                server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
                server.setExecutor(executor);
                server.createContext("/v1/chat/completions", this::respond);
                server.start();
            } catch (IOException error) {
                throw new IllegalStateException("Could not start the test model server", error);
            }
        }

        String baseUrl() {
            return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
        }

        private void respond(HttpExchange exchange) throws IOException {
            try (exchange) {
                Batch run = batch;
                run.requests.incrementAndGet();
                var request = JSON.readTree(exchange.getRequestBody());
                if (!request.path("stream").asBoolean()) {
                    run.ready.countDown();
                    if (run.finish.await(18, TimeUnit.SECONDS)) {
                        byte[] json = JSON.writeValueAsBytes(Map.of("id", "chatcmpl-routing-test",
                                "object", "chat.completion", "model", "concurrency-test-model", "choices", List.of(
                                        Map.of("index", 0, "message", Map.of("role", "assistant", "content", "HTML"),
                                                "finish_reason", "stop"))));
                        exchange.getResponseHeaders().set("Content-Type", "application/json");
                        exchange.sendResponseHeaders(200, json.length);
                        exchange.getResponseBody().write(json);
                    }
                    return;
                }
                var messages = request.path("messages");
                String prompt = messages.get(messages.size() - 1).path("content").asString();
                String content = responseContent(run.type, prompt);
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
                exchange.sendResponseHeaders(200, 0);
                var output = exchange.getResponseBody();
                chunk(output, Map.of("index", 0, "delta", Map.of("role", "assistant", "content", content)));
                run.ready.countDown();
                if (run.finish.await(25, TimeUnit.SECONDS)) {
                    chunk(output, Map.of("index", 0, "delta", Map.of(), "finish_reason", "stop"));
                    output.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
                }
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
            }
        }

        private static String responseContent(CodeGenTypeEnum type, String prompt) {
            if (prompt.contains("pet-shop-incomplete") || prompt.equals("pet-shop-repairable")) {
                return "```html\n<h1>Pet shop</h1>\n```\n";
            }
            if (prompt.startsWith("【缺少的文件】\nstyle.css、script.js\n")) {
                return "```css\nbody {}\n```\n";
            }
            if (prompt.startsWith("【缺少的文件】\nscript.js\n")) {
                return "```javascript\nvoid 0;\n```\n";
            }
            String html = "<html><body>" + prompt + "</body></html>";
            return switch (type) {
                case HTML -> html;
                case MULTI_FILE -> "```html\n" + html + "\n```\n```css\nbody {}\n```\n```javascript\nvoid 0;\n```\n";
                case VUE_PROJECT -> prompt;
            };
        }

        private static void chunk(OutputStream output, Map<String, ?> choice) throws IOException {
            String data = JSON.writeValueAsString(Map.of("id", "chatcmpl-concurrency-test",
                    "object", "chat.completion.chunk", "model", "concurrency-test-model", "choices", List.of(choice)));
            output.write(("data: " + data + "\n\n").getBytes(StandardCharsets.UTF_8));
            output.flush();
        }

        @Override
        public void close() {
            server.stop(0);
            executor.close();
        }
    }
}
