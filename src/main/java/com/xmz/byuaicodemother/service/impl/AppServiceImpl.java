package com.xmz.byuaicodemother.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.io.FileUtil;
import cn.hutool.core.io.IORuntimeException;
import cn.hutool.core.util.RandomUtil;
import cn.hutool.core.util.StrUtil;
import com.mybatisflex.core.logicdelete.LogicDeleteManager;
import com.mybatisflex.core.paginate.Page;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.spring.service.impl.ServiceImpl;
import com.xmz.byuaicodemother.config.AppDeploymentProperties;
import com.xmz.byuaicodemother.constant.AppConstant;
import com.xmz.byuaicodemother.constant.UserConstant;
import com.xmz.byuaicodemother.core.AiCodeGeneratorFacade;
import com.xmz.byuaicodemother.exception.BusinessException;
import com.xmz.byuaicodemother.exception.ErrorCode;
import com.xmz.byuaicodemother.exception.ThrowUtils;
import com.xmz.byuaicodemother.mapper.AppMapper;
import com.xmz.byuaicodemother.model.dto.app.AppAddRequest;
import com.xmz.byuaicodemother.model.dto.app.AppAdminUpdateRequest;
import com.xmz.byuaicodemother.model.dto.app.AppQueryRequest;
import com.xmz.byuaicodemother.model.dto.app.AppUpdateRequest;
import com.xmz.byuaicodemother.model.entity.App;
import com.xmz.byuaicodemother.model.entity.User;
import com.xmz.byuaicodemother.model.enums.ChatHistoryMessageTypeEnum;
import com.xmz.byuaicodemother.model.enums.CodeGenTypeEnum;
import com.xmz.byuaicodemother.model.vo.AppVO;
import com.xmz.byuaicodemother.model.vo.UserVO;
import com.xmz.byuaicodemother.service.AppService;
import com.xmz.byuaicodemother.service.ChatHistoryService;
import com.xmz.byuaicodemother.service.UserService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 应用 服务层实现。
 *
 * @author ll
 * @since 2026-11-16
 */
@Service
@Slf4j
public class AppServiceImpl extends ServiceImpl<AppMapper, App> implements AppService {

    private static final Set<String> SORT_FIELDS = Set.of(
            "id", "appName", "cover", "initPrompt", "codeGenType", "deployKey",
            "deployedTime", "priority", "userId", "editTime", "createTime", "updateTime", "isDelete");

    @Resource
    private UserService userService;

    @Resource
    private AiCodeGeneratorFacade aiCodeGeneratorFacade;

    @Resource
    private AppDeploymentProperties deploymentProperties;

    @Resource
    private ChatHistoryService chatHistoryService;

    /**
     * 当前进程内，生成、部署和删除共用应用级互斥。
     */
    private final Set<Long> activeAppOperations = ConcurrentHashMap.newKeySet();

    @Override
    public long addApp(AppAddRequest appAddRequest, User loginUser) {
        ThrowUtils.throwIf(appAddRequest == null, ErrorCode.PARAMS_ERROR);
        validLoginUser(loginUser);
        String initPrompt = appAddRequest.getInitPrompt();
        ThrowUtils.throwIf(StrUtil.isBlank(initPrompt), ErrorCode.PARAMS_ERROR, "初始化提示词不能为空");
        App app = new App();
        app.setInitPrompt(initPrompt);
        app.setAppName(StrUtil.sub(initPrompt.trim(), 0, 12));
        app.setUserId(loginUser.getId());
        // 默认代码生成类型为多文件
        app.setCodeGenType(CodeGenTypeEnum.MULTI_FILE.getValue());
        app.setPriority(AppConstant.DEFAULT_PRIORITY);
        boolean result = this.save(app);
        ThrowUtils.throwIf(!result, ErrorCode.OPERATION_ERROR, "应用创建失败");
        return app.getId();
    }

    @Override
    public Flux<String> chatToGenCode(Long appId, String message, User loginUser) {
        validLoginUser(loginUser);
        ThrowUtils.throwIf(appId == null || appId <= 0, ErrorCode.PARAMS_ERROR);
        Long userId = loginUser.getId();

        return Flux.using(() -> {
            acquireAppOperation(appId);
            return appId;
        }, id -> {
            App app = getExistingApp(id);
            ThrowUtils.throwIf(!userId.equals(app.getUserId()), ErrorCode.NO_AUTH_ERROR, "只能生成自己的应用");
            CodeGenTypeEnum type = CodeGenTypeEnum.getEnumByValue(app.getCodeGenType());
            ThrowUtils.throwIf(type == null, ErrorCode.PARAMS_ERROR, "应用代码生成类型不合法");
            boolean initial = StrUtil.isBlank(message);
            ThrowUtils.throwIf(initial && chatHistoryService.hasMessages(id),
                    ErrorCode.OPERATION_ERROR, "应用已有对话历史，请发送新消息");
            String prompt = initial ? app.getInitPrompt() : message;
            ThrowUtils.throwIf(StrUtil.isBlank(prompt), ErrorCode.PARAMS_ERROR, "提示词不能为空");
            chatHistoryService.addMessage(id, userId, ChatHistoryMessageTypeEnum.USER, prompt);

            StringBuilder reply = new StringBuilder();
            AtomicBoolean resultRecorded = new AtomicBoolean();
            return Flux.defer(() -> aiCodeGeneratorFacade.generateAndSaveCodeStream(prompt, type, id))
                    .doOnNext(reply::append)
                    .doOnComplete(() -> {
                        ThrowUtils.throwIf(StrUtil.isBlank(reply), ErrorCode.OPERATION_ERROR, "AI 回复为空");
                        if (resultRecorded.compareAndSet(false, true)) {
                            chatHistoryService.addMessage(id, userId, ChatHistoryMessageTypeEnum.AI, reply.toString());
                        }
                    })
                    .doOnError(error -> {
                        log.error("应用对话生成失败，appId={}", id, error);
                        if (resultRecorded.compareAndSet(false, true)) {
                            String reason = error instanceof BusinessException
                                    ? error.getMessage() : "应用生成失败，请稍后重试";
                            chatHistoryService.addMessage(id, userId, ChatHistoryMessageTypeEnum.AI, "AI 回复失败：" + reason);
                        }
                    })
                    .doOnCancel(() -> {
                        if (resultRecorded.compareAndSet(false, true)) {
                            chatHistoryService.addMessage(id, userId, ChatHistoryMessageTypeEnum.AI, "生成已中断");
                        }
                    });
        }, activeAppOperations::remove, true);
    }

    @Override
    public String deployApp(Long appId, User loginUser) {
        ThrowUtils.throwIf(appId == null || appId <= 0, ErrorCode.PARAMS_ERROR, "应用 ID 错误");
        validLoginUser(loginUser);
        acquireAppOperation(appId);
        try {
            App app = getExistingApp(appId);
            ThrowUtils.throwIf(!loginUser.getId().equals(app.getUserId()), ErrorCode.NO_AUTH_ERROR, "无权限部署该应用");

            boolean firstDeployment = StrUtil.isBlank(app.getDeployKey());
            String deployKey = firstDeployment ? RandomUtil.randomString(6) : app.getDeployKey();
            ThrowUtils.throwIf(!deployKey.matches("[A-Za-z0-9_-]{1,64}"), ErrorCode.PARAMS_ERROR, "部署标识不合法");
            ThrowUtils.throwIf(firstDeployment && this.exists(QueryWrapper.create().eq("deployKey", deployKey)),
                    ErrorCode.OPERATION_ERROR, "部署标识冲突，请重试");

            CodeGenTypeEnum type = CodeGenTypeEnum.getEnumByValue(app.getCodeGenType());
            ThrowUtils.throwIf(type == null, ErrorCode.PARAMS_ERROR, "应用代码生成类型不合法");
            Path sourceRoot = deploymentProperties.getSourceRoot().toAbsolutePath().normalize();
            Path publishRoot = deploymentProperties.getPublishRoot().toAbsolutePath().normalize();
            String deployUrl = getDeployUrl(deployKey);

            Path source = sourceRoot.resolve(type.getValue() + "_" + appId);
            ThrowUtils.throwIf(!Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS),
                    ErrorCode.SYSTEM_ERROR, "应用代码路径不存在，请先生成应用");
            publishRoot = Files.createDirectories(publishRoot).toRealPath();
            sourceRoot = sourceRoot.toRealPath();
            ThrowUtils.throwIf(publishRoot.startsWith(sourceRoot) || sourceRoot.startsWith(publishRoot),
                    ErrorCode.SYSTEM_ERROR, "生成目录与发布目录不能重叠");
            source = sourceRoot.resolve(source.getFileName());
            validateDeployDirectory(source);

            Path target = publishRoot.resolve(deployKey);
            if (firstDeployment) {
                Files.createDirectory(target);
            } else if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                validateDeployDirectory(target);
            }
            FileUtil.copyContent(source.toFile(), target.toFile(), true);

            App updateApp = new App();
            updateApp.setId(appId);
            updateApp.setDeployKey(deployKey);
            updateApp.setDeployedTime(LocalDateTime.now());
            ThrowUtils.throwIf(!this.updateById(updateApp), ErrorCode.OPERATION_ERROR, "更新应用部署信息失败");
            return deployUrl;
        } catch (IOException | IORuntimeException error) {
            log.error("应用部署失败，appId={}", appId, error);
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "应用部署失败");
        } finally {
            activeAppOperations.remove(appId);
        }
    }

    private void validateDeployDirectory(Path directory) throws IOException {
        ThrowUtils.throwIf(!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS),
                ErrorCode.PARAMS_ERROR, "部署目录不合法");
        try (var paths = Files.walk(directory)) {
            var iterator = paths.iterator();
            while (iterator.hasNext()) {
                Path path = iterator.next();
                ThrowUtils.throwIf(Files.isSymbolicLink(path) || !path.toRealPath().equals(path),
                        ErrorCode.PARAMS_ERROR, "部署目录不能包含链接");
            }
        }
    }

    @Override
    public boolean updateApp(AppUpdateRequest appUpdateRequest, User loginUser) {
        ThrowUtils.throwIf(appUpdateRequest == null, ErrorCode.PARAMS_ERROR);
        validLoginUser(loginUser);
        validAppName(appUpdateRequest.getAppName());
        App oldApp = getExistingApp(appUpdateRequest.getId());
        ThrowUtils.throwIf(!loginUser.getId().equals(oldApp.getUserId()), ErrorCode.NO_AUTH_ERROR);
        App app = new App();
        app.setId(appUpdateRequest.getId());
        app.setAppName(appUpdateRequest.getAppName().trim());
        app.setEditTime(LocalDateTime.now());
        boolean result = this.updateById(app);
        ThrowUtils.throwIf(!result, ErrorCode.OPERATION_ERROR, "应用更新失败");
        return result;
    }

    @Override
    @Transactional
    public boolean deleteApp(Long id, User loginUser) {
        validLoginUser(loginUser);
        App app = getExistingApp(id);
        ThrowUtils.throwIf(!loginUser.getId().equals(app.getUserId()), ErrorCode.NO_AUTH_ERROR);
        return deleteAppWithHistory(id);
    }

    @Override
    public AppVO getAppVOById(Long id) {
        return getAppVO(getExistingApp(id));
    }

    @Override
    public Page<AppVO> listMyAppVOByPage(AppQueryRequest appQueryRequest, User loginUser) {
        validLoginUser(loginUser);
        AppQueryRequest queryRequest = getUserQueryRequest(appQueryRequest);
        queryRequest.setUserId(loginUser.getId());
        return getAppVOPage(queryRequest);
    }

    @Override
    public Page<AppVO> listGoodAppVOByPage(AppQueryRequest appQueryRequest) {
        AppQueryRequest queryRequest = getUserQueryRequest(appQueryRequest);
        queryRequest.setPriority(AppConstant.GOOD_APP_PRIORITY);
        return getAppVOPage(queryRequest);
    }

    @Override
    public boolean updateAppByAdmin(AppAdminUpdateRequest appAdminUpdateRequest, User loginUser) {
        validAdminUser(loginUser);
        ThrowUtils.throwIf(appAdminUpdateRequest == null, ErrorCode.PARAMS_ERROR);
        String appName = appAdminUpdateRequest.getAppName();
        String cover = appAdminUpdateRequest.getCover();
        ThrowUtils.throwIf(appName == null && cover == null && appAdminUpdateRequest.getPriority() == null,
                ErrorCode.PARAMS_ERROR, "至少填写一个更新字段");
        if (appName != null) {
            validAppName(appName);
        }
        ThrowUtils.throwIf(cover != null && cover.length() > 512, ErrorCode.PARAMS_ERROR, "应用封面地址过长");
        getExistingApp(appAdminUpdateRequest.getId());
        App app = BeanUtil.copyProperties(appAdminUpdateRequest, App.class);
        if (appName != null) {
            app.setAppName(appName.trim());
        }
        app.setEditTime(LocalDateTime.now());
        boolean result = this.updateById(app);
        ThrowUtils.throwIf(!result, ErrorCode.OPERATION_ERROR, "应用更新失败");
        return result;
    }

    @Override
    @Transactional
    public boolean deleteAppByAdmin(Long id, User loginUser) {
        validAdminUser(loginUser);
        getExistingApp(id);
        return deleteAppWithHistory(id);
    }

    private boolean deleteAppWithHistory(Long id) {
        // 与生成共用同一个 appId 的占用，防止删除历史期间生成流程继续写入。
        acquireAppOperation(id);
        boolean transactionActive = TransactionSynchronizationManager.isSynchronizationActive();
        try {
            if (transactionActive) {
                // 等应用和历史的删除一起提交或回滚后，再允许同一应用发起生成。
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCompletion(int status) {
                        activeAppOperations.remove(id);
                    }
                });
            }
            // App 使用逻辑删除，聊天记录按 appId 物理删除。外层入口的事务一起提交这两次写入。
            boolean result = this.removeById(id);
            ThrowUtils.throwIf(!result, ErrorCode.OPERATION_ERROR, "应用删除失败");
            chatHistoryService.deleteByAppId(id);
            return true;
        } finally {
            if (!transactionActive) {
                activeAppOperations.remove(id);
            }
        }
    }

    private void acquireAppOperation(Long appId) {
        ThrowUtils.throwIf(!activeAppOperations.add(appId), ErrorCode.OPERATION_ERROR, "应用正在生成、部署或删除，请稍后重试");
    }

    @Override
    public App getAppById(Long id, User loginUser) {
        validAdminUser(loginUser);
        return getExistingApp(id);
    }

    @Override
    public QueryWrapper getQueryWrapper(AppQueryRequest appQueryRequest) {
        ThrowUtils.throwIf(appQueryRequest == null, ErrorCode.PARAMS_ERROR, "请求参数为空");
        Integer isDelete = appQueryRequest.getIsDelete();
        ThrowUtils.throwIf(isDelete != null && isDelete != 0 && isDelete != 1,
                ErrorCode.PARAMS_ERROR, "删除状态只能为 0 或 1");
        String sortField = appQueryRequest.getSortField();
        String sortOrder = appQueryRequest.getSortOrder();
        ThrowUtils.throwIf(StrUtil.isNotBlank(sortField) && !SORT_FIELDS.contains(sortField),
                ErrorCode.PARAMS_ERROR, "排序字段不合法");
        ThrowUtils.throwIf(!"ascend".equals(sortOrder) && !"descend".equals(sortOrder),
                ErrorCode.PARAMS_ERROR, "排序顺序不合法");
        QueryWrapper queryWrapper = QueryWrapper.create()
                .eq("id", appQueryRequest.getId())
                .like("appName", appQueryRequest.getAppName(), StrUtil.isNotBlank(appQueryRequest.getAppName()))
                .like("cover", appQueryRequest.getCover(), StrUtil.isNotBlank(appQueryRequest.getCover()))
                .like("initPrompt", appQueryRequest.getInitPrompt(), StrUtil.isNotBlank(appQueryRequest.getInitPrompt()))
                .eq("codeGenType", appQueryRequest.getCodeGenType(), appQueryRequest.getCodeGenType() != null)
                .eq("deployKey", appQueryRequest.getDeployKey(), appQueryRequest.getDeployKey() != null)
                .eq("priority", appQueryRequest.getPriority())
                .eq("userId", appQueryRequest.getUserId())
                .eq("isDelete", isDelete == null ? 0 : isDelete);
        if (StrUtil.isNotBlank(sortField)) {
            queryWrapper.orderBy(sortField, "ascend".equals(sortOrder));
        } else {
            queryWrapper.orderBy("createTime", false);
        }
        // 相同排序值下仍保持稳定的分页顺序。
        if (!"id".equals(sortField)) {
            queryWrapper.orderBy("id", false);
        }
        return queryWrapper;
    }

    @Override
    public Page<App> listAppByPage(AppQueryRequest appQueryRequest, User loginUser) {
        validAdminUser(loginUser);
        validPageRequest(appQueryRequest);
        QueryWrapper queryWrapper = getQueryWrapper(appQueryRequest);
        Page<App> page = Page.of(appQueryRequest.getPageNum(), appQueryRequest.getPageSize());
        if (appQueryRequest.getIsDelete() != null) {
            // 仅管理员查询会进入此分支，执行结束后自动恢复逻辑删除过滤。
            return LogicDeleteManager.execWithoutLogicDelete(() -> this.page(page, queryWrapper));
        }
        return this.page(page, queryWrapper);
    }

    @Override
    public AppVO getAppVO(App app) {
        if (app == null) {
            return null;
        }
        AppVO appVO = BeanUtil.copyProperties(app, AppVO.class);
        fillDeployUrl(app, appVO);
        if (app.getUserId() != null) {
            appVO.setUser(userService.getUserVO(userService.getById(app.getUserId())));
        }
        return appVO;
    }

    @Override
    public List<AppVO> getAppVOList(List<App> appList) {
        if (CollUtil.isEmpty(appList)) {
            return new ArrayList<>();
        }
        Set<Long> userIds = appList.stream().map(App::getUserId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        // 批量查询创建者，避免每个应用都单独查询一次用户。
        Map<Long, UserVO> userVOMap = userIds.isEmpty() ? Map.of() : userService.getUserVOList(
                userService.listByIds(userIds)).stream()
                .collect(Collectors.toMap(UserVO::getId, Function.identity()));
        return appList.stream().map(app -> {
            AppVO appVO = BeanUtil.copyProperties(app, AppVO.class);
            fillDeployUrl(app, appVO);
            appVO.setUser(userVOMap.get(app.getUserId()));
            return appVO;
        }).collect(Collectors.toList());
    }

    private App getExistingApp(Long id) {
        ThrowUtils.throwIf(id == null || id <= 0, ErrorCode.PARAMS_ERROR);
        App app = this.getById(id);
        ThrowUtils.throwIf(app == null, ErrorCode.NOT_FOUND_ERROR, "应用不存在");
        return app;
    }

    private void fillDeployUrl(App app, AppVO appVO) {
        if (StrUtil.isNotBlank(app.getDeployKey()) && app.getDeployedTime() != null) {
            appVO.setDeployUrl(getDeployUrl(app.getDeployKey()));
        }
    }

    private String getDeployUrl(String deployKey) {
        try {
            URI base = URI.create(deploymentProperties.getBaseUrl());
            ThrowUtils.throwIf(!List.of("http", "https").contains(base.getScheme()) || base.getHost() == null
                            || base.getRawQuery() != null || base.getRawFragment() != null || base.getUserInfo() != null,
                    ErrorCode.SYSTEM_ERROR, "网站访问地址配置不合法");
            return String.format("%s/%s/", base.toString().replaceAll("/+$", ""), deployKey);
        } catch (IllegalArgumentException error) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "网站访问地址配置不合法");
        }
    }

    private void validLoginUser(User loginUser) {
        ThrowUtils.throwIf(loginUser == null || loginUser.getId() == null || loginUser.getId() <= 0,
                ErrorCode.NOT_LOGIN_ERROR);
    }

    private void validAdminUser(User loginUser) {
        validLoginUser(loginUser);
        ThrowUtils.throwIf(!UserConstant.ADMIN_ROLE.equals(loginUser.getUserRole()), ErrorCode.NO_AUTH_ERROR);
    }

    private void validAppName(String appName) {
        ThrowUtils.throwIf(StrUtil.isBlank(appName), ErrorCode.PARAMS_ERROR, "应用名称不能为空");
        ThrowUtils.throwIf(appName.length() > 256, ErrorCode.PARAMS_ERROR, "应用名称过长");
    }

    private void validPageRequest(AppQueryRequest appQueryRequest) {
        ThrowUtils.throwIf(appQueryRequest == null, ErrorCode.PARAMS_ERROR);
        ThrowUtils.throwIf(appQueryRequest.getPageNum() <= 0 || appQueryRequest.getPageSize() <= 0,
                ErrorCode.PARAMS_ERROR, "分页参数必须大于 0");
    }

    private AppQueryRequest getUserQueryRequest(AppQueryRequest appQueryRequest) {
        validPageRequest(appQueryRequest);
        ThrowUtils.throwIf(appQueryRequest.getPageSize() > AppConstant.MAX_PAGE_SIZE,
                ErrorCode.PARAMS_ERROR, "每页最多查询 20 个应用");
        // 重新构造查询，避免客户端传入 userId、priority 或 isDelete 绕过列表范围。
        AppQueryRequest queryRequest = new AppQueryRequest();
        queryRequest.setAppName(appQueryRequest.getAppName());
        queryRequest.setPageNum(appQueryRequest.getPageNum());
        queryRequest.setPageSize(appQueryRequest.getPageSize());
        queryRequest.setSortField(appQueryRequest.getSortField());
        queryRequest.setSortOrder(appQueryRequest.getSortOrder());
        return queryRequest;
    }

    private Page<AppVO> getAppVOPage(AppQueryRequest appQueryRequest) {
        Page<App> appPage = this.page(Page.of(appQueryRequest.getPageNum(), appQueryRequest.getPageSize()),
                getQueryWrapper(appQueryRequest));
        Page<AppVO> appVOPage = new Page<>(appPage.getPageNumber(), appPage.getPageSize(), appPage.getTotalRow());
        appVOPage.setRecords(getAppVOList(appPage.getRecords()));
        return appVOPage;
    }
}
