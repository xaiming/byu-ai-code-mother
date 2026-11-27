package com.xmz.byuaicodemother.controller;

import com.mybatisflex.core.datasource.FlexDataSource;
import com.mybatisflex.core.mybatis.FlexConfiguration;
import com.mybatisflex.core.mybatis.FlexSqlSessionFactoryBuilder;
import com.xmz.byuaicodemother.aop.AuthInterceptor;
import com.xmz.byuaicodemother.constant.AppConstant;
import com.xmz.byuaicodemother.constant.UserConstant;
import com.xmz.byuaicodemother.config.AppDeploymentProperties;
import com.xmz.byuaicodemother.core.AiCodeGeneratorFacade;
import com.xmz.byuaicodemother.exception.BusinessException;
import com.xmz.byuaicodemother.exception.ErrorCode;
import com.xmz.byuaicodemother.exception.GlobalExceptionHandler;
import com.xmz.byuaicodemother.mapper.AppMapper;
import com.xmz.byuaicodemother.mapper.ChatHistoryMapper;
import com.xmz.byuaicodemother.model.dto.app.AppAdminUpdateRequest;
import com.xmz.byuaicodemother.model.dto.app.AppQueryRequest;
import com.xmz.byuaicodemother.model.dto.app.AppUpdateRequest;
import com.xmz.byuaicodemother.model.entity.App;
import com.xmz.byuaicodemother.model.entity.ChatHistory;
import com.xmz.byuaicodemother.model.entity.User;
import com.xmz.byuaicodemother.model.enums.CodeGenTypeEnum;
import com.xmz.byuaicodemother.model.enums.ChatHistoryMessageTypeEnum;
import com.xmz.byuaicodemother.model.vo.AppDeployVO;
import com.xmz.byuaicodemother.service.AppDeploymentService;
import com.xmz.byuaicodemother.service.AppService;
import com.xmz.byuaicodemother.service.impl.AppServiceImpl;
import com.xmz.byuaicodemother.service.impl.ChatHistoryServiceImpl;
import com.xmz.byuaicodemother.service.impl.UserServiceImpl;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSession;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.http.MediaType;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;

/**
 * 使用真实 Mapper 和内存数据库验证 HTTP、权限切面及数据行为，不启动 AI 服务。
 */
class AppControllerTests {

    private SqlSession sqlSession;
    private AppServiceImpl appService;
    private ChatHistoryServiceImpl chatHistoryService;
    private MockMvc mockMvc;
    private AiCodeGeneratorFacade aiCodeGeneratorFacade;
    private AppDeploymentService appDeploymentService;
    private AppDeploymentProperties deploymentProperties;
    @TempDir
    private Path deploymentTemp;
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @BeforeEach
    void setUp() throws Exception {
        var dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_UPPER=FALSE", "sa", "");
        var environment = new Environment("app-test-" + UUID.randomUUID(), new SpringManagedTransactionFactory(),
                new FlexDataSource("app-test", dataSource));
        var configuration = new FlexConfiguration(environment);
        // 先初始化全局配置，再注册 Mapper，确保主键生成器可读取配置。
        var sqlSessionFactory = new FlexSqlSessionFactoryBuilder().build(configuration);
        configuration.addMapper(AppMapper.class);
        configuration.addMapper(ChatHistoryMapper.class);
        sqlSession = sqlSessionFactory.openSession(true);
        try (var statement = sqlSession.getConnection().createStatement()) {
            statement.execute("""
                    CREATE TABLE app (
                        id BIGINT AUTO_INCREMENT PRIMARY KEY, appName VARCHAR(256), cover VARCHAR(512), initPrompt TEXT,
                        codeGenType VARCHAR(64), deployKey VARCHAR(64), deployedTime TIMESTAMP,
                        priority INT DEFAULT 0 NOT NULL, userId BIGINT NOT NULL,
                        editTime TIMESTAMP DEFAULT CURRENT_TIMESTAMP NOT NULL,
                        createTime TIMESTAMP DEFAULT CURRENT_TIMESTAMP NOT NULL,
                        updateTime TIMESTAMP DEFAULT CURRENT_TIMESTAMP NOT NULL,
                        isDelete TINYINT DEFAULT 0 NOT NULL
                    )
                    """);
            statement.execute("""
                    CREATE TABLE chat_history (
                        id BIGINT AUTO_INCREMENT PRIMARY KEY, message CLOB NOT NULL, messageType VARCHAR(32) NOT NULL,
                        appId BIGINT NOT NULL, userId BIGINT NOT NULL,
                        createTime TIMESTAMP DEFAULT CURRENT_TIMESTAMP NOT NULL,
                        updateTime TIMESTAMP DEFAULT CURRENT_TIMESTAMP NOT NULL,
                        isDelete TINYINT DEFAULT 0 NOT NULL
                    )
                    """);
        }
        Map<Long, User> users = Map.of(
                1L, User.builder().id(1L).userName("创建者").userRole("user").isDelete(0).build(),
                2L, User.builder().id(2L).userName("其他用户").userRole("user").isDelete(0).build(),
                3L, User.builder().id(3L).userName("管理员").userRole("admin").isDelete(0).build());
        UserServiceImpl userService = spy(new UserServiceImpl());
        users.forEach((id, user) -> doReturn(user).when(userService).getById(id));
        doAnswer(invocation -> {
            Collection<Long> ids = invocation.getArgument(0);
            return ids.stream().map(users::get).toList();
        }).when(userService).listByIds(anyCollection());
        appService = new AppServiceImpl();
        deploymentProperties = new AppDeploymentProperties();
        deploymentProperties.setSourceRoot(deploymentTemp.resolve("generated"));
        deploymentProperties.setPublishRoot(deploymentTemp.resolve("published"));
        appDeploymentService = spy(new AppDeploymentService());
        ReflectionTestUtils.setField(appDeploymentService, "deploymentProperties", deploymentProperties);
        aiCodeGeneratorFacade = mock(AiCodeGeneratorFacade.class);
        var sessionTemplate = new SqlSessionTemplate(sqlSessionFactory);
        var appMapper = sessionTemplate.getMapper(AppMapper.class);
        chatHistoryService = spy(new ChatHistoryServiceImpl());
        ReflectionTestUtils.setField(chatHistoryService, "mapper", sessionTemplate.getMapper(ChatHistoryMapper.class));
        ReflectionTestUtils.setField(chatHistoryService, "appMapper", appMapper);
        ReflectionTestUtils.setField(appService, "mapper", appMapper);
        ReflectionTestUtils.setField(appService, "userService", userService);
        ReflectionTestUtils.setField(appService, "aiCodeGeneratorFacade", aiCodeGeneratorFacade);
        ReflectionTestUtils.setField(appService, "appDeploymentService", appDeploymentService);
        ReflectionTestUtils.setField(appService, "chatHistoryService", chatHistoryService);
        AppController controller = new AppController();
        ProxyFactory serviceProxyFactory = new ProxyFactory(appService);
        serviceProxyFactory.addAdvice(new TransactionInterceptor(
                new DataSourceTransactionManager(environment.getDataSource()), new AnnotationTransactionAttributeSource()));
        ReflectionTestUtils.setField(controller, "appService", (AppService) serviceProxyFactory.getProxy());
        ReflectionTestUtils.setField(controller, "userService", userService);
        ChatHistoryController historyController = new ChatHistoryController();
        ReflectionTestUtils.setField(historyController, "chatHistoryService", chatHistoryService);
        ReflectionTestUtils.setField(historyController, "userService", userService);
        AuthInterceptor authInterceptor = new AuthInterceptor();
        ReflectionTestUtils.setField(authInterceptor, "userService", userService);
        AspectJProxyFactory proxyFactory = new AspectJProxyFactory(controller);
        proxyFactory.addAspect(authInterceptor);
        AspectJProxyFactory historyProxyFactory = new AspectJProxyFactory(historyController);
        historyProxyFactory.addAspect(authInterceptor);
        mockMvc = MockMvcBuilders.standaloneSetup(proxyFactory.getProxy(), historyProxyFactory.getProxy())
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        appService.save(App.builder().id(10L).appName("我的应用").initPrompt("制作个人网站")
                .userId(1L).codeGenType("multi_file").priority(0).build());
        appService.save(App.builder().id(20L).appName("精选应用").initPrompt("制作商城")
                .cover("https://example.com/cover.png").deployKey("featured")
                .userId(2L).codeGenType("html").priority(AppConstant.GOOD_APP_PRIORITY).build());
    }

    @AfterEach
    void tearDown() {
        if (sqlSession != null) {
            sqlSession.close();
        }
    }

    @Test
    void createsAppWithLoggedInOwnerAndServerDefaults() throws Exception {
        JsonNode response = call("/add", """
                {"initPrompt":"生成一个读书笔记网站","userId":2,"priority":99,"cover":"forged"}
                """, 1L);
        assertEquals(0, response.path("code").asInt());
        App app = appService.getById(response.path("data").asLong());
        assertEquals(1L, app.getUserId());
        assertEquals(0, app.getPriority());
        assertEquals("multi_file", app.getCodeGenType());
        assertEquals("生成一个读书笔记网站", app.getInitPrompt());
        assertNotNull(app.getAppName());
        assertNull(app.getCover());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"initPrompt\":\"  \"}", "{\"initPrompt\":null}"})
    void rejectsMissingOrBlankPrompt(String body) throws Exception {
        assertCode(ErrorCode.PARAMS_ERROR, call("/add", body, 1L));
    }

    @Test
    void userCanOnlyUpdateOwnName() throws Exception {
        assertEquals(0, call("/update", """
                {"id":10,"appName":"新名称","cover":"forged","priority":99,"userId":2}
                """, 1L).path("code").asInt());
        App app = appService.getById(10L);
        assertEquals("新名称", app.getAppName());
        assertEquals(1L, app.getUserId());
        assertEquals(0, app.getPriority());
        assertEquals("制作个人网站", app.getInitPrompt());
        assertNull(app.getCover());
        assertNotNull(app.getEditTime());
    }

    @ParameterizedTest
    @CsvSource({"/update,2", "/update,3", "/delete,2", "/delete,3"})
    void userRoutesRejectChangesToAnotherUsersAppEvenForAdmin(String path, long userId) throws Exception {
        assertCode(ErrorCode.NO_AUTH_ERROR, call(path, "{\"id\":10,\"appName\":\"篡改\"}", userId));
        assertEquals("我的应用", appService.getById(10L).getAppName());
    }

    @Test
    void deletionIsLogicalAndAdminCanQueryDeletedRowsWithoutLeakingFilterState() throws Exception {
        assertEquals(0, call("/delete", "{\"id\":10}", 1L).path("code").asInt());
        assertNull(appService.getById(10L));
        assertCode(ErrorCode.NOT_FOUND_ERROR, call("/get/vo?id=10", "", 1L));
        JsonNode deleted = call("/admin/list/page", "{\"isDelete\":1}", 3L).path("data");
        assertEquals(1, deleted.path("totalRow").asInt());
        assertEquals(10L, deleted.path("records").get(0).path("id").asLong());
        assertNull(appService.getById(10L));
        assertEquals(0, call("/my/list/page/vo", "{\"isDelete\":1}", 1L)
                .path("data").path("totalRow").asInt());
    }

    @Test
    void authenticatedUserCanViewAnotherApplicationsDetailsWithPublicCreatorInfo() throws Exception {
        JsonNode app = call("/get/vo?id=20", "", 1L).path("data");
        assertEquals("精选应用", app.path("appName").asText());
        assertEquals("其他用户", app.path("user").path("userName").asText());
        assertFalse(app.has("isDelete"));
        assertFalse(app.path("user").has("userPassword"));
    }

    @Test
    void ownListIgnoresForgedScopeAndSupportsNameAndPageBoundary() throws Exception {
        JsonNode page = call("/my/list/page/vo", """
                {"appName":"我的","userId":2,"priority":99,"isDelete":1,"pageSize":20}
                """, 1L).path("data");
        assertEquals(1, page.path("totalRow").asInt());
        assertEquals(10L, page.path("records").get(0).path("id").asLong());
        assertEquals(0, call("/my/list/page/vo", "{\"appName\":\"精选\"}", 1L)
                .path("data").path("totalRow").asInt());
        assertEquals(0, call("/my/list/page/vo", "{\"pageNum\":2,\"pageSize\":1}", 1L)
                .path("data").path("records").size());
    }

    @Test
    void featuredListEnforcesPriorityAndSupportsName() throws Exception {
        JsonNode page = call("/good/list/page/vo", """
                {"appName":"精选","priority":0,"userId":1,"isDelete":1,"pageSize":20}
                """, 1L).path("data");
        assertEquals(1, page.path("totalRow").asInt());
        assertEquals(20L, page.path("records").get(0).path("id").asLong());
        assertEquals(0, call("/good/list/page/vo", "{\"appName\":\"我的\"}", 1L)
                .path("data").path("totalRow").asInt());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"pageSize\":21}", "{\"pageSize\":0}", "{\"pageSize\":-1}", "{\"pageNum\":0}"})
    void rejectsInvalidUserPagination(String body) throws Exception {
        for (String path : List.of("/my/list/page/vo", "/good/list/page/vo")) {
            assertCode(ErrorCode.PARAMS_ERROR, call(path, body, 1L));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"/admin/update", "/admin/delete", "/admin/list/page", "/admin/get?id=10"})
    void allAdminRoutesEnforceRole(String path) throws Exception {
        assertCode(ErrorCode.NO_AUTH_ERROR, call(path, "{\"id\":10,\"appName\":\"新名称\"}", 1L));
        assertNotNull(appService.getById(10L));
    }

    @Test
    void adminCanUpdateAndReadAnyAppIncludingPriorityZeroAndEmptyCover() throws Exception {
        assertEquals(0, call("/admin/update", """
                {"id":10,"appName":"管理员修改","cover":"new-cover","priority":99,"userId":3}
                """, 3L).path("code").asInt());
        JsonNode app = call("/admin/get?id=10", "", 3L).path("data");
        assertEquals("管理员修改", app.path("appName").asText());
        assertEquals(99, app.path("priority").asInt());
        assertEquals(1L, app.path("userId").asLong());
        assertEquals(0, call("/admin/update", "{\"id\":10,\"cover\":\"\",\"priority\":0}", 3L)
                .path("code").asInt());
        assertEquals("管理员修改", appService.getById(10L).getAppName());
        assertEquals("", appService.getById(10L).getCover());
        assertEquals(0, appService.getById(10L).getPriority());
    }

    @Test
    void adminCanDeleteAnyApp() throws Exception {
        assertEquals(0, call("/admin/delete", "{\"id\":10}", 3L).path("code").asInt());
        assertNull(appService.getById(10L));
    }

    @Test
    void adminSupportsEveryNonTimeFieldAndUnrestrictedPageSize() throws Exception {
        Map<String, Object> filters = Map.of("id", 20, "appName", "精选", "cover", "cover.png",
                "initPrompt", "商城", "codeGenType", "html", "deployKey", "featured",
                "priority", 99, "userId", 2, "isDelete", 0);
        for (var filter : filters.entrySet()) {
            String body = jsonMapper.writeValueAsString(Map.of(filter.getKey(), filter.getValue(), "pageSize", 100));
            JsonNode page = call("/admin/list/page", body, 3L).path("data");
            assertEquals(filter.getKey().equals("isDelete") ? 2 : 1, page.path("totalRow").asInt(), filter.getKey());
            assertEquals(100, page.path("pageSize").asInt());
        }
        assertEquals(1, call("/admin/list/page", "{\"priority\":0}", 3L)
                .path("data").path("totalRow").asInt());
        assertEquals(10L, call("/admin/list/page", "{\"sortField\":\"id\",\"sortOrder\":\"ascend\",\"pageSize\":1}", 3L)
                .path("data").path("records").get(0).path("id").asLong());
    }

    @Test
    void rejectsInvalidIdsNamesAndMissingApps() throws Exception {
        for (String path : List.of("/update", "/delete", "/admin/update", "/admin/delete")) {
            long userId = path.startsWith("/admin") ? 3L : 1L;
            assertCode(ErrorCode.PARAMS_ERROR, call(path, "{}", userId));
            assertCode(ErrorCode.PARAMS_ERROR, call(path, "{\"id\":0}", userId));
            assertCode(ErrorCode.NOT_FOUND_ERROR, call(path, "{\"id\":999,\"appName\":\"有效名称\"}", userId));
        }
        assertCode(ErrorCode.PARAMS_ERROR, call("/update", "{\"id\":10,\"appName\":\"  \"}", 1L));
        assertCode(ErrorCode.PARAMS_ERROR, call("/admin/update", "{\"id\":10}", 3L));
        assertCode(ErrorCode.NOT_FOUND_ERROR, call("/admin/get?id=999", "", 3L));
    }

    @Test
    void rejectsInvalidSortAndRestoresLogicDeleteAfterQueryFailure() throws Exception {
        for (String body : List.of("{\"sortField\":\"id; DROP TABLE app\"}", "{\"sortOrder\":\"invalid\"}",
                "{\"isDelete\":2}", "{\"pageSize\":0}")) {
            assertCode(ErrorCode.PARAMS_ERROR, call("/admin/list/page", body, 3L));
        }
        AppServiceImpl failingService = spy(appService);
        doThrow(new IllegalStateException("模拟查询失败")).when(failingService).page(any(), any(com.mybatisflex.core.query.QueryWrapper.class));
        AppQueryRequest query = new AppQueryRequest();
        query.setIsDelete(1);
        User admin = User.builder().id(3L).userRole(UserConstant.ADMIN_ROLE).build();
        assertThrows(IllegalStateException.class, () -> failingService.listAppByPage(query, admin));
        appService.removeById(10L);
        assertNull(appService.getById(10L));
    }

    @Test
    void serviceEnforcesOwnershipAndAdminRoleWithoutController() {
        User otherUser = User.builder().id(2L).userRole(UserConstant.DEFAULT_ROLE).build();
        AppUpdateRequest updateRequest = new AppUpdateRequest();
        updateRequest.setId(10L);
        updateRequest.setAppName("篡改");
        assertEquals(ErrorCode.NO_AUTH_ERROR.getCode(), assertThrows(BusinessException.class,
                () -> appService.updateApp(updateRequest, otherUser)).getCode());
        assertEquals(ErrorCode.NO_AUTH_ERROR.getCode(), assertThrows(BusinessException.class,
                () -> appService.deleteApp(10L, otherUser)).getCode());
        assertEquals(ErrorCode.NOT_LOGIN_ERROR.getCode(), assertThrows(BusinessException.class,
                () -> appService.deleteApp(10L, null)).getCode());

        AppAdminUpdateRequest adminUpdateRequest = new AppAdminUpdateRequest();
        adminUpdateRequest.setId(10L);
        adminUpdateRequest.setPriority(99);
        assertEquals(ErrorCode.NO_AUTH_ERROR.getCode(), assertThrows(BusinessException.class,
                () -> appService.updateAppByAdmin(adminUpdateRequest, otherUser)).getCode());
        assertEquals(ErrorCode.NO_AUTH_ERROR.getCode(), assertThrows(BusinessException.class,
                () -> appService.deleteAppByAdmin(10L, otherUser)).getCode());
        assertEquals(ErrorCode.NO_AUTH_ERROR.getCode(), assertThrows(BusinessException.class,
                () -> appService.getAppById(10L, otherUser)).getCode());
        assertEquals(ErrorCode.NO_AUTH_ERROR.getCode(), assertThrows(BusinessException.class,
                () -> appService.listAppByPage(new AppQueryRequest(), otherUser)).getCode());
        assertEquals("我的应用", appService.getById(10L).getAppName());
        assertEquals(0, appService.getById(10L).getPriority());
    }

    @Test
    void serviceEnforcesNameAndListRulesWithoutController() {
        User owner = User.builder().id(1L).userRole(UserConstant.DEFAULT_ROLE).build();
        AppUpdateRequest updateRequest = new AppUpdateRequest();
        updateRequest.setId(10L);
        for (String name : List.of(" ", "名".repeat(257))) {
            updateRequest.setAppName(name);
            assertEquals(ErrorCode.PARAMS_ERROR.getCode(), assertThrows(BusinessException.class,
                    () -> appService.updateApp(updateRequest, owner)).getCode());
        }

        AppQueryRequest query = new AppQueryRequest();
        query.setUserId(2L);
        query.setPriority(0);
        query.setIsDelete(1);
        assertEquals(10L, appService.listMyAppVOByPage(query, owner).getRecords().getFirst().getId());
        assertEquals(20L, appService.listGoodAppVOByPage(query).getRecords().getFirst().getId());
        assertEquals(2L, query.getUserId());
        assertEquals(0, query.getPriority());
        assertEquals(1, query.getIsDelete());

        query.setPageSize(21);
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), assertThrows(BusinessException.class,
                () -> appService.listMyAppVOByPage(query, owner)).getCode());
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), assertThrows(BusinessException.class,
                () -> appService.listGoodAppVOByPage(query)).getCode());
    }

    @Test
    void generationUsesInitialPromptAndPreservesSseChunks() throws Exception {
        List<String> chunks = List.of("```html\n<h1>你好，\"世界\"</h1>", "\n```\n");
        when(aiCodeGeneratorFacade.generateAndSaveCodeStream("制作个人网站", CodeGenTypeEnum.MULTI_FILE, 10L))
                .thenReturn(Flux.fromIterable(chunks));

        MockHttpServletResponse response = callGeneration("10", null, 1L);

        assertEquals(200, response.getStatus());
        assertTrue(response.getContentType().startsWith(MediaType.TEXT_EVENT_STREAM_VALUE));
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        List<String> received = body.lines().filter(line -> line.startsWith("data:{"))
                .map(line -> jsonMapper.readTree(line.substring(5))).filter(node -> node.has("d"))
                .map(node -> node.path("d").asText()).toList();
        assertEquals(chunks, received);
        assertTrue(body.contains("event:done"), body);
        assertFalse(body.contains("event:error"), body);
        verify(aiCodeGeneratorFacade).generateAndSaveCodeStream("制作个人网站", CodeGenTypeEnum.MULTI_FILE, 10L);
    }

    @Test
    void generationPreservesWhitespaceOnlyChunksAndExactCodeContent() throws Exception {
        List<String> chunks = List.of("", " ", "  ", "\t", "\n", "\r\n", "    <pre>", " ",
                "  你好，\"世界\"  ", "\n", "\t  a  b  ", "\r\n", "    </pre>  ", " ", "");
        when(aiCodeGeneratorFacade.generateAndSaveCodeStream(anyString(), any(), eq(10L)))
                .thenReturn(Flux.fromIterable(chunks));

        String body = callGeneration("10", null, 1L).getContentAsString(StandardCharsets.UTF_8);
        List<String> received = body.lines().filter(line -> line.startsWith("data:{"))
                .map(line -> jsonMapper.readTree(line.substring(5))).filter(node -> node.has("d"))
                .map(node -> node.path("d").asText()).toList();

        assertEquals(chunks, received, "每个分片的首尾空白及纯空格分片都应保留");
        assertEquals(String.join("", chunks), String.join("", received), "按顺序拼接后内容必须逐字一致");
        assertTrue(body.contains("event:done"), body);
        assertFalse(body.contains("event:error"), body);
    }

    @Test
    void generationUsesStoredTypeAndTheSameAppIdForFollowUpRequests() throws Exception {
        when(aiCodeGeneratorFacade.generateAndSaveCodeStream(anyString(), eq(CodeGenTypeEnum.HTML), eq(20L), any()))
                .thenReturn(Flux.just("代码片段"));
        assertTrue(callGeneration("20", "将背景改为蓝色", 2L).getContentAsString().contains("event:done"));
        verify(aiCodeGeneratorFacade).generateAndSaveCodeStream(eq("将背景改为蓝色"), eq(CodeGenTypeEnum.HTML), eq(20L), any());
    }

    @Test
    void generationErrorsSendErrorEventWithoutDoneOrInternalDetails() throws Exception {
        when(aiCodeGeneratorFacade.generateAndSaveCodeStream(anyString(), any(), eq(10L)))
                .thenReturn(Flux.concat(Flux.just("片段"), Flux.error(new IllegalStateException("internal-secret"))));
        String body = callGeneration("10", null, 1L).getContentAsString(StandardCharsets.UTF_8);
        assertTrue(body.contains("event:error"), body);
        assertFalse(body.contains("event:done"), body);
        assertFalse(body.contains("internal-secret"), body);
        JsonNode error = body.lines().filter(line -> line.startsWith("data:{") && line.contains("\"code\""))
                .map(line -> jsonMapper.readTree(line.substring(5))).findFirst().orElseThrow();
        assertCode(ErrorCode.SYSTEM_ERROR, error);
    }

    @Test
    void generationPersistsUserBeforeModelAndCompleteReplyBeforeDone() throws Exception {
        when(aiCodeGeneratorFacade.generateAndSaveCodeStream("制作个人网站", CodeGenTypeEnum.MULTI_FILE, 10L))
                .thenAnswer(invocation -> {
                    var stored = chatHistoryService.list();
                    assertEquals(1, stored.size());
                    assertEquals("user", stored.getFirst().getMessageType());
                    assertEquals("制作个人网站", stored.getFirst().getMessage());
                    return Flux.just("  页面", "\n", "代码  ");
                });

        assertTrue(callGeneration("10", null, 1L).getContentAsString(StandardCharsets.UTF_8).contains("event:done"));
        JsonNode history = callHistory(10L, null, 1L).path("data").path("records");
        assertEquals(2, history.size());
        assertEquals("ai", history.get(0).path("messageType").asText());
        assertEquals("  页面\n代码  ", history.get(0).path("message").asText());
        assertEquals("user", history.get(1).path("messageType").asText());

        String repeated = callGeneration("10", null, 1L).getContentAsString(StandardCharsets.UTF_8);
        assertTrue(repeated.contains("event:error"));
        assertFalse(repeated.contains("event:done"));
        assertEquals(2, chatHistoryService.count());
        verify(aiCodeGeneratorFacade, times(1))
                .generateAndSaveCodeStream("制作个人网站", CodeGenTypeEnum.MULTI_FILE, 10L);
    }

    @Test
    void ordinaryReplyIsSavedBeforeChatCompletionEvent() throws Exception {
        String question = "你刚刚做了什么";
        String answer = "我创建了一个个人博客。";
        when(aiCodeGeneratorFacade.generateAndSaveCodeStream(eq(question), eq(CodeGenTypeEnum.MULTI_FILE), eq(10L), any()))
                .thenAnswer(invocation -> Flux.defer(() -> {
                    invocation.<Runnable>getArgument(3).run();
                    return Flux.just(answer);
                }));

        String body = callGeneration("10", question, 1L).getContentAsString(StandardCharsets.UTF_8);
        assertTrue(body.contains("event:done"), body);
        assertTrue(body.contains("\"replyType\":\"chat\""), body);
        assertFalse(body.contains("event:error"), body);
        JsonNode history = callHistory(10L, null, 1L).path("data").path("records");
        assertEquals("chat", history.get(0).path("messageType").asText());
        assertEquals(answer, history.get(0).path("message").asText());
        assertEquals(question, history.get(1).path("message").asText());
    }

    @Test
    void generationPersistsFailureAndCancellationWithoutSavingPartialReply() throws Exception {
        when(aiCodeGeneratorFacade.generateAndSaveCodeStream(eq("失败请求"), any(), eq(10L), any()))
                .thenReturn(Flux.concat(Flux.just("部分内容"), Flux.error(new IllegalStateException("internal-secret"))));
        when(aiCodeGeneratorFacade.generateAndSaveCodeStream(eq("取消请求"), any(), eq(10L), any()))
                .thenReturn(Flux.never());

        assertTrue(callGeneration("10", "失败请求", 1L).getContentAsString(StandardCharsets.UTF_8).contains("event:error"));
        appService.chatToGenCode(10L, "取消请求", User.builder().id(1L).build()).subscribe().dispose();

        JsonNode history = callHistory(10L, null, 1L).path("data").path("records");
        assertEquals(4, history.size());
        assertEquals("error", history.get(0).path("messageType").asText());
        assertEquals("生成已中断", history.get(0).path("message").asText());
        assertEquals("取消请求", history.get(1).path("message").asText());
        assertEquals("error", history.get(2).path("messageType").asText());
        assertEquals("应用生成失败，请稍后重试", history.get(2).path("message").asText());
        assertEquals("失败请求", history.get(3).path("message").asText());
    }

    @Test
    void appHistoryCursorKeepsTiesStableAndRejectsOtherAppCursors() throws Exception {
        LocalDateTime now = LocalDateTime.of(2026, 11, 27, 9, 30);
        for (long id = 100; id < 112; id++) {
            saveHistory(id, 10L, 1L, now, 0);
        }
        saveHistory(999L, 10L, 1L, now.minusHours(1), 0);
        saveHistory(112L, 20L, 2L, now, 0);
        saveHistory(113L, 10L, 1L, now, 1);

        assertCode(ErrorCode.NOT_LOGIN_ERROR, callHistory(10L, null, null));
        assertCode(ErrorCode.NO_AUTH_ERROR, callHistory(10L, null, 2L));
        assertCode(ErrorCode.PARAMS_ERROR, callHistory(10L, 112L, 1L));
        JsonNode first = callHistory(10L, null, 1L).path("data");
        assertEquals(first, callHistory(10L, null, 3L).path("data"));
        assertEquals(10, first.path("records").size());
        assertEquals(111, first.path("records").get(0).path("id").asLong());
        assertTrue(first.path("hasMore").asBoolean());
        assertEquals(102, first.path("nextCursor").asLong());

        saveHistory(114L, 10L, 1L, now.plusSeconds(1), 0);
        JsonNode next = callHistory(10L, 102L, 1L).path("data");
        assertEquals(3, next.path("records").size());
        assertEquals(101, next.path("records").get(0).path("id").asLong());
        assertEquals(100, next.path("records").get(1).path("id").asLong());
        assertEquals(999, next.path("records").get(2).path("id").asLong());
        assertFalse(next.path("hasMore").asBoolean());
        assertTrue(next.path("nextCursor").isNull());
    }

    @Test
    void adminListsAllAppsByNewestAndCanFilterMessageType() throws Exception {
        LocalDateTime now = LocalDateTime.of(2026, 11, 27, 9, 30);
        saveHistory(110L, 10L, 1L, now.minusSeconds(1), 0);
        saveHistory(100L, 20L, 2L, now, 0);
        chatHistoryService.addMessage(10L, 1L, ChatHistoryMessageTypeEnum.ERROR, "生成失败");
        String route = "/chatHistory/admin/list/page";
        assertCode(ErrorCode.NO_AUTH_ERROR, callApi(post(route), "{}", 1L));
        JsonNode all = callApi(post(route), "{\"pageSize\":2}", 3L).path("data");
        assertEquals(3, all.path("totalRow").asInt());
        assertEquals("error", all.path("records").get(0).path("messageType").asText());
        assertEquals(20, all.path("records").get(1).path("appId").asLong());
        JsonNode errors = callApi(post(route), "{\"appId\":10,\"messageType\":\"error\"}", 3L).path("data");
        assertEquals(1, errors.path("totalRow").asInt());
        assertEquals("生成失败", errors.path("records").get(0).path("message").asText());
    }

    @Test
    void bothAppDeleteRoutesRemoveOnlyTheirOwnHistory() throws Exception {
        LocalDateTime now = LocalDateTime.now();
        saveHistory(100L, 10L, 1L, now, 0);
        saveHistory(101L, 10L, 1L, now, 1);
        saveHistory(102L, 20L, 2L, now, 0);

        assertEquals(0, call("/delete", "{\"id\":10}", 1L).path("code").asInt());
        assertEquals(List.of(102L), chatHistoryService.list().stream().map(ChatHistory::getId).toList());
        assertCode(ErrorCode.NOT_FOUND_ERROR, callHistory(10L, null, 3L));
        assertEquals(0, call("/admin/delete", "{\"id\":20}", 3L).path("code").asInt());
        assertEquals(0, chatHistoryService.count());
    }

    @Test
    void appDeleteRollsBackWhenHistoryCleanupFails() throws Exception {
        saveHistory(100L, 10L, 1L, LocalDateTime.now(), 0);
        doAnswer(invocation -> {
            invocation.callRealMethod();
            throw new IllegalStateException("模拟删除历史失败");
        }).when(chatHistoryService).deleteByAppId(10L);

        assertCode(ErrorCode.SYSTEM_ERROR, call("/delete", "{\"id\":10}", 1L));
        assertNotNull(appService.getById(10L));
        assertNotNull(chatHistoryService.getById(100L));
    }

    @ParameterizedTest
    @CsvSource({"10,,40100", "10,2,40101", "10,3,40101", "999,1,40400", "0,1,40000", ",1,40000"})
    void generationRejectsUnauthenticatedUnauthorizedAndInvalidApps(String appId, Long userId, int code) throws Exception {
        MockHttpServletResponse response = callGeneration(appId, null, userId);
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        assertTrue(body.contains("event:error"), body);
        assertFalse(body.contains("event:done"), body);
        JsonNode error = body.lines().filter(line -> line.startsWith("data:{"))
                .map(line -> jsonMapper.readTree(line.substring(5))).findFirst().orElseThrow();
        assertEquals(code, error.path("code").asInt());
        verifyNoInteractions(aiCodeGeneratorFacade);
    }

    @Test
    void generationRejectsUnknownCodeTypeWithoutCallingAi() {
        appService.updateById(App.builder().id(10L).codeGenType("unsupported").build());
        User owner = User.builder().id(1L).build();
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), assertThrows(BusinessException.class,
                () -> appService.chatToGenCode(10L, "修改", owner).blockLast(Duration.ofSeconds(5))).getCode());
        verifyNoInteractions(aiCodeGeneratorFacade);
    }

    @Test
    void generationRejectsOverlapAndReleasesAppAfterCancellationAndFailure() {
        User owner = User.builder().id(1L).build();
        when(aiCodeGeneratorFacade.generateAndSaveCodeStream(anyString(), any(), eq(10L), any())).thenReturn(Flux.never());
        Flux<String> stream = appService.chatToGenCode(10L, "修改页面", owner);
        verifyNoInteractions(aiCodeGeneratorFacade);
        Disposable active = stream.subscribe();
        try {
            assertEquals(ErrorCode.OPERATION_ERROR.getCode(), assertThrows(BusinessException.class,
                    () -> stream.blockLast(Duration.ofSeconds(5))).getCode());
            // 另一应用可以同时生成。
            when(aiCodeGeneratorFacade.generateAndSaveCodeStream(anyString(), any(), eq(20L)))
                    .thenReturn(Flux.just("other"));
            assertEquals("other", appService.chatToGenCode(20L, null, User.builder().id(2L).build())
                    .blockLast(Duration.ofSeconds(5)));
        } finally {
            active.dispose();
        }
        // 同步抛错也必须释放占用，允许再次生成。
        when(aiCodeGeneratorFacade.generateAndSaveCodeStream(anyString(), any(), eq(10L), any()))
                .thenThrow(new IllegalStateException("模型不可用"));
        assertThrows(IllegalStateException.class, () -> stream.blockLast(Duration.ofSeconds(5)));
        doReturn(Flux.just("recovered")).when(aiCodeGeneratorFacade)
                .generateAndSaveCodeStream(anyString(), any(), eq(10L), any());
        assertEquals("recovered", stream.blockLast(Duration.ofSeconds(5)));
    }

    @Test
    void deploymentPublishesSnapshotAndReusesUrlOnRedeployment() throws Exception {
        Path source = writeGeneratedApp(10L, "第一版");
        Files.writeString(source.resolve(".env"), "不应发布");
        JsonNode response = call("/deploy", "{\"appId\":10,\"userId\":2,\"deployKey\":\"forged\"}", 1L);
        assertEquals(0, response.path("code").asInt(), response.toString());
        JsonNode result = response.path("data");
        String key = result.path("deployKey").asText();
        assertTrue(key.matches("[a-f0-9]{32}"));
        assertEquals("http://127.0.0.1:8081/" + key + "/", result.path("deployUrl").asText());
        Path published = deploymentProperties.getPublishRoot().resolve(key);
        assertEquals("<h1>第一版</h1>", Files.readString(published.resolve("index.html")));
        assertEquals("body { color: blue; }", Files.readString(published.resolve("style.css")));
        assertEquals("console.log('ok');", Files.readString(published.resolve("script.js")));
        assertFalse(Files.exists(published.resolve(".env")));
        assertEquals(key, appService.getById(10L).getDeployKey());
        assertNotNull(appService.getById(10L).getDeployedTime());
        assertEquals(result.path("deployUrl").asText(), call("/get/vo?id=10", "", 1L)
                .path("data").path("deployUrl").asText());

        writeGeneratedApp(10L, "第二版");
        assertEquals("<h1>第一版</h1>", Files.readString(published.resolve("index.html")));
        JsonNode next = call("/deploy", "{\"appId\":10}", 1L).path("data");
        assertEquals(key, next.path("deployKey").asText());
        assertEquals(result.path("deployUrl").asText(), next.path("deployUrl").asText());
        assertEquals("<h1>第二版</h1>", Files.readString(published.resolve("index.html")));
        assertEquals("<h1>第二版</h1>", Files.readString(source.resolve("index.html")));
        assertDeploymentWorkDirectoriesEmpty();
    }

    @ParameterizedTest
    @CsvSource({"10,,40100", "10,2,40101", "10,3,40101", "999,1,40400", "0,1,40000"})
    void deploymentRequiresLoginOwnershipAndValidId(long appId, Long userId, int code) throws Exception {
        assertEquals(code, call("/deploy", "{\"appId\":" + appId + "}", userId).path("code").asInt());
        assertFalse(Files.exists(deploymentProperties.getPublishRoot()));
    }

    @Test
    void deploymentRejectsMissingIncompleteDeletedAndUnsupportedApps() throws Exception {
        assertCode(ErrorCode.PARAMS_ERROR, call("/deploy", "{}", 1L));
        assertCode(ErrorCode.OPERATION_ERROR, call("/deploy", "{\"appId\":10}", 1L));
        Path source = writeGeneratedApp(10L, "不完整");
        Files.delete(source.resolve("script.js"));
        assertCode(ErrorCode.OPERATION_ERROR, call("/deploy", "{\"appId\":10}", 1L));
        appService.updateById(App.builder().id(10L).codeGenType("unsupported").build());
        assertCode(ErrorCode.PARAMS_ERROR, call("/deploy", "{\"appId\":10}", 1L));
        appService.removeById(10L);
        assertCode(ErrorCode.NOT_FOUND_ERROR, call("/deploy", "{\"appId\":10}", 1L));
        assertFalse(Files.exists(deploymentProperties.getPublishRoot()));
    }

    @Test
    void htmlDeploymentOnlyRequiresIndexAndSupportsExistingDeployKey() throws Exception {
        writeGeneratedApp(20L, "单文件");
        JsonNode response = call("/deploy", "{\"appId\":20}", 2L);
        assertEquals(0, response.path("code").asInt());
        assertEquals("featured", response.path("data").path("deployKey").asText());
        assertEquals("<h1>单文件</h1>", Files.readString(deploymentProperties.getPublishRoot().resolve("featured/index.html")));
        assertFalse(Files.exists(deploymentProperties.getPublishRoot().resolve("featured/style.css")));
    }

    @Test
    void databaseFailureRestoresPreviousSiteAndReleasesDeploymentLock() throws Exception {
        writeGeneratedApp(10L, "上一版");
        User owner = User.builder().id(1L).build();
        AppDeployVO first = appService.deployApp(10L, owner);
        var previousTime = appService.getById(10L).getDeployedTime();
        writeGeneratedApp(10L, "失败的新版本");
        AppServiceImpl failingService = spy(appService);
        doReturn(false).when(failingService).updateById(any(App.class));
        assertEquals(ErrorCode.OPERATION_ERROR.getCode(), assertThrows(BusinessException.class,
                () -> failingService.deployApp(10L, owner)).getCode());
        Path published = deploymentProperties.getPublishRoot().resolve(first.getDeployKey());
        assertEquals("<h1>上一版</h1>", Files.readString(published.resolve("index.html")));
        assertEquals(previousTime, appService.getById(10L).getDeployedTime());
        assertDeploymentWorkDirectoriesEmpty();
        appService.deployApp(10L, owner);
        assertEquals("<h1>失败的新版本</h1>", Files.readString(published.resolve("index.html")));
    }

    @Test
    void initialDeploymentDatabaseFailureRemovesUncommittedSite() throws Exception {
        writeGeneratedApp(10L, "首次发布失败");
        AppServiceImpl failingService = spy(appService);
        doThrow(new IllegalStateException("模拟数据库异常")).when(failingService).updateById(any(App.class));
        assertThrows(IllegalStateException.class, () -> failingService.deployApp(10L, User.builder().id(1L).build()));
        assertNull(appService.getById(10L).getDeployKey());
        try (var files = Files.list(deploymentProperties.getPublishRoot())) {
            assertTrue(files.noneMatch(path -> !path.getFileName().toString().startsWith(".")));
        }
        assertDeploymentWorkDirectoriesEmpty();
    }

    @Test
    void activationFailureRestoresOldFilesAndDoesNotUpdateMetadata() throws Exception {
        writeGeneratedApp(10L, "原站点");
        User owner = User.builder().id(1L).build();
        AppDeployVO first = appService.deployApp(10L, owner);
        writeGeneratedApp(10L, "不应发布");
        doAnswer(invocation -> {
            invocation.callRealMethod();
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "模拟切换后失败");
        }).when(appDeploymentService).activate(any());
        assertThrows(BusinessException.class, () -> appService.deployApp(10L, owner));
        assertEquals("<h1>原站点</h1>", Files.readString(deploymentProperties.getPublishRoot()
                .resolve(first.getDeployKey()).resolve("index.html")));
        assertDeploymentWorkDirectoriesEmpty();
    }

    @Test
    void generationAndDeploymentShareTheSameMutualExclusion() throws Exception {
        writeGeneratedApp(10L, "完整网站");
        User owner = User.builder().id(1L).build();
        when(aiCodeGeneratorFacade.generateAndSaveCodeStream(anyString(), any(), eq(10L))).thenReturn(Flux.never());
        Disposable generation = appService.chatToGenCode(10L, null, owner).subscribe();
        try {
            assertEquals(ErrorCode.OPERATION_ERROR.getCode(), assertThrows(BusinessException.class,
                    () -> appService.deployApp(10L, owner)).getCode());
        } finally {
            generation.dispose();
        }
        doAnswer(invocation -> {
            assertEquals(ErrorCode.OPERATION_ERROR.getCode(), assertThrows(BusinessException.class,
                    () -> appService.chatToGenCode(10L, null, owner).blockLast(Duration.ofSeconds(5))).getCode());
            return invocation.callRealMethod();
        }).when(appDeploymentService).prepare(any(), anyString());
        assertNotNull(appService.deployApp(10L, owner).getDeployUrl());
    }

    @Test
    void deploymentRejectsPathTraversalAndConflictingRoots() throws Exception {
        writeGeneratedApp(10L, "完整网站");
        appService.updateById(App.builder().id(10L).deployKey("../escape").build());
        assertCode(ErrorCode.PARAMS_ERROR, call("/deploy", "{\"appId\":10}", 1L));
        appService.updateById(App.builder().id(10L).deployKey("valid-key").build());
        deploymentProperties.setPublishRoot(deploymentProperties.getSourceRoot());
        assertCode(ErrorCode.SYSTEM_ERROR, call("/deploy", "{\"appId\":10}", 1L));
        assertFalse(Files.exists(deploymentTemp.resolve("escape")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/add", "/update", "/delete", "/get/vo?id=10", "/my/list/page/vo",
            "/good/list/page/vo", "/admin/delete", "/admin/update", "/admin/list/page", "/admin/get?id=10"})
    void allRoutesRequireLogin(String path) throws Exception {
        assertCode(ErrorCode.NOT_LOGIN_ERROR,
                call(path, "{\"id\":10,\"appName\":\"有效名称\",\"initPrompt\":\"创建网站\"}", null));
    }

    private JsonNode call(String path, String body, Long userId) throws Exception {
        return callApi(post("/app" + path), body, userId);
    }

    private JsonNode callApi(MockHttpServletRequestBuilder request, String body, Long userId) throws Exception {
        request.contentType(MediaType.APPLICATION_JSON).content(body);
        if (userId != null) {
            MockHttpSession session = new MockHttpSession();
            session.setAttribute(UserConstant.USER_LOGIN_STATE, User.builder().id(userId).build());
            request.session(session);
        }
        var response = mockMvc.perform(request).andReturn().getResponse();
        assertEquals(200, response.getStatus(), response.getContentAsString());
        return jsonMapper.readTree(response.getContentAsString());
    }

    private JsonNode callHistory(long appId, Long lastId, Long userId) throws Exception {
        MockHttpServletRequestBuilder request = get("/chatHistory/app/{appId}", appId);
        if (lastId != null) {
            request.param("lastId", lastId.toString());
        }
        return callApi(request, "", userId);
    }

    private void saveHistory(long id, long appId, long userId, LocalDateTime createTime, int isDelete) {
        assertTrue(chatHistoryService.save(ChatHistory.builder().id(id).appId(appId).userId(userId)
                .messageType("user").message("消息 " + id).createTime(createTime).isDelete(isDelete).build()));
    }

    private MockHttpServletResponse callGeneration(String appId, String message, Long userId) throws Exception {
        MockHttpServletRequestBuilder request = get("/app/chat/gen/code").accept(MediaType.TEXT_EVENT_STREAM);
        if (appId != null) {
            request.param("appId", appId);
        }
        if (message != null) {
            request.param("message", message);
        }
        if (userId != null) {
            MockHttpSession session = new MockHttpSession();
            session.setAttribute(UserConstant.USER_LOGIN_STATE, User.builder().id(userId).build());
            request.session(session);
        }
        var result = mockMvc.perform(request).andReturn();
        if (result.getRequest().isAsyncStarted()) {
            result.getAsyncResult(5000);
            return mockMvc.perform(asyncDispatch(result)).andReturn().getResponse();
        }
        return result.getResponse();
    }

    private Path writeGeneratedApp(long id, String title) throws Exception {
        String type = appService.getById(id).getCodeGenType();
        Path source = deploymentProperties.getSourceRoot().resolve(type + "_" + id);
        Files.createDirectories(source);
        Files.writeString(source.resolve("index.html"), "<h1>" + title + "</h1>");
        if (CodeGenTypeEnum.MULTI_FILE.getValue().equals(type)) {
            Files.writeString(source.resolve("style.css"), "body { color: blue; }");
            Files.writeString(source.resolve("script.js"), "console.log('ok');");
        }
        return source;
    }

    private void assertDeploymentWorkDirectoriesEmpty() throws Exception {
        for (String name : List.of(".staging", ".backups")) {
            Path directory = deploymentProperties.getPublishRoot().resolve(name);
            if (Files.exists(directory)) {
                try (var files = Files.list(directory)) {
                    assertEquals(0, files.count(), name);
                }
            }
        }
    }

    private void assertCode(ErrorCode errorCode, JsonNode response) {
        assertEquals(errorCode.getCode(), response.path("code").asInt(), response.toString());
    }
}
