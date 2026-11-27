package com.xmz.byuaicodemother.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import com.mybatisflex.core.logicdelete.LogicDeleteManager;
import com.mybatisflex.core.paginate.Page;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.spring.service.impl.ServiceImpl;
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
import com.xmz.byuaicodemother.model.vo.AppDeployVO;
import com.xmz.byuaicodemother.model.vo.UserVO;
import com.xmz.byuaicodemother.service.AppService;
import com.xmz.byuaicodemother.service.AppDeploymentService;
import com.xmz.byuaicodemother.service.ChatHistoryService;
import com.xmz.byuaicodemother.service.UserService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import reactor.core.publisher.Flux;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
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
    private AppDeploymentService appDeploymentService;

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
        app.setCodeGenType(CodeGenTypeEnum.MULTI_FILE.getValue());
        app.setPriority(AppConstant.DEFAULT_PRIORITY);
        boolean result = this.save(app);
        ThrowUtils.throwIf(!result, ErrorCode.OPERATION_ERROR, "应用创建失败");
        return app.getId();
    }

    @Override
    public Flux<String> chatToGenCode(Long appId, String message, User loginUser, Runnable onChatReply) {
        validLoginUser(loginUser);
        ThrowUtils.throwIf(appId == null || appId <= 0, ErrorCode.PARAMS_ERROR);
        Long userId = loginUser.getId();
        // Flux.using 将一轮对话的准备、生成、收尾绑定到同一次订阅，取消订阅也会执行收尾。
        return Flux.using(
                () -> startChatTurn(appId, userId, message),
                turn -> Flux.defer(() -> turn.initial
                                ? aiCodeGeneratorFacade.generateAndSaveCodeStream(turn.message, turn.codeGenType, appId)
                                : aiCodeGeneratorFacade.generateAndSaveCodeStream(turn.message, turn.codeGenType, appId, () -> {
                                    turn.replyType = ChatHistoryMessageTypeEnum.CHAT;
                                    onChatReply.run();
                                }))
                        // 分片照常发给前端，同时在内存中累积完整回复。
                        .doOnNext(turn.reply::append)
                        .doOnComplete(() -> {
                            // 普通回复流结束或代码保存成功后，本轮才算完成。
                            ThrowUtils.throwIf(StrUtil.isBlank(turn.reply), ErrorCode.OPERATION_ERROR, "AI 回复为空");
                            turn.completed = true;
                        })
                        .doOnError(error -> {
                            log.error("应用对话生成失败，appId={}", appId, error);
                            turn.failureMessage = error instanceof BusinessException
                                    ? error.getMessage() : "应用生成失败，请稍后重试";
                        }),
                turn -> finishChatTurn(appId, userId, turn),
                // eager = true，先保存对话结果，再通知 Controller 完成或失败。
                true);
    }

    /**
     * 获取当前应用的操作占用并写入用户消息，为本轮生成准备独立状态。
     */
    private ChatTurn startChatTurn(Long appId, Long userId, String message) {
        acquireAppOperation(appId);
        try {
            App app = getExistingApp(appId);
            ThrowUtils.throwIf(!userId.equals(app.getUserId()), ErrorCode.NO_AUTH_ERROR, "只能生成自己的应用");
            CodeGenTypeEnum codeGenType = CodeGenTypeEnum.getEnumByValue(app.getCodeGenType());
            ThrowUtils.throwIf(codeGenType == null, ErrorCode.PARAMS_ERROR, "应用代码生成类型不合法");
            // 省略消息时视为初始化请求。在应用互斥内检查历史，避免两次请求重复初始化。
            boolean initial = StrUtil.isBlank(message);
            ThrowUtils.throwIf(initial && chatHistoryService.hasMessages(appId),
                    ErrorCode.OPERATION_ERROR, "应用已有对话历史，请发送新消息");
            String userMessage = initial ? app.getInitPrompt() : message;
            ThrowUtils.throwIf(StrUtil.isBlank(userMessage), ErrorCode.PARAMS_ERROR, "提示词不能为空");
            chatHistoryService.addMessage(appId, userId, ChatHistoryMessageTypeEnum.USER, userMessage);
            return new ChatTurn(userMessage, codeGenType, initial);
        } catch (RuntimeException | Error error) {
            // 准备失败时尚未交给 Flux.using 管理，需在这里释放占用。
            activeAppOperations.remove(appId);
            throw error;
        }
    }

    /**
     * 每轮只保存一种结束结果。取消走默认中断消息，生成失败走 doOnError 记录的原因。
     */
    private void finishChatTurn(Long appId, Long userId, ChatTurn turn) {
        try {
            if (turn.completed) {
                chatHistoryService.addMessage(appId, userId, turn.replyType, turn.reply.toString());
            } else {
                chatHistoryService.addMessage(appId, userId, ChatHistoryMessageTypeEnum.ERROR, turn.failureMessage);
            }
        } catch (RuntimeException error) {
            log.error("保存对话结果失败，appId={}", appId, error);
            throw error;
        } finally {
            // 成功、失败和取消都要释放占用，避免后续操作一直被拒绝。
            activeAppOperations.remove(appId);
        }
    }

    /**
     * 一次 SSE 订阅对应一轮对话。不同请求各自累积回复和结束状态。
     */
    private static final class ChatTurn {
        private final String message;
        private final CodeGenTypeEnum codeGenType;
        private final boolean initial;
        private final StringBuilder reply = new StringBuilder();
        private ChatHistoryMessageTypeEnum replyType = ChatHistoryMessageTypeEnum.AI;
        private boolean completed;
        private String failureMessage = "生成已中断";

        private ChatTurn(String message, CodeGenTypeEnum codeGenType, boolean initial) {
            this.message = message;
            this.codeGenType = codeGenType;
            this.initial = initial;
        }
    }

    @Override
    public AppDeployVO deployApp(Long appId, User loginUser) {
        validLoginUser(loginUser);
        ThrowUtils.throwIf(appId == null || appId <= 0, ErrorCode.PARAMS_ERROR);
        acquireAppOperation(appId);
        AppDeploymentService.Publication publication = null;
        try {
            // 在获取互斥后重新读取部署信息，连续部署时复用最新的 deployKey。
            App app = getExistingApp(appId);
            ThrowUtils.throwIf(!loginUser.getId().equals(app.getUserId()), ErrorCode.NO_AUTH_ERROR, "只能部署自己的应用");
            String deployKey = StrUtil.isBlank(app.getDeployKey())
                    ? UUID.randomUUID().toString().replace("-", "") : app.getDeployKey();
            publication = appDeploymentService.prepare(app, deployKey);
            appDeploymentService.activate(publication);
            LocalDateTime deployedTime = LocalDateTime.now();
            App update = new App();
            update.setId(appId);
            update.setDeployKey(deployKey);
            update.setDeployedTime(deployedTime);
            ThrowUtils.throwIf(!this.updateById(update), ErrorCode.OPERATION_ERROR, "保存部署信息失败");
            AppDeployVO result = new AppDeployVO();
            result.setAppId(appId);
            result.setDeployKey(deployKey);
            result.setDeployUrl(publication.getDeployUrl());
            result.setDeployedTime(deployedTime);
            appDeploymentService.complete(publication);
            return result;
        } catch (RuntimeException error) {
            if (publication != null) {
                try {
                    appDeploymentService.rollback(publication);
                } catch (RuntimeException rollbackError) {
                    error.addSuppressed(rollbackError);
                    log.error("部署失败且恢复发布目录失败，appId={}", appId, error);
                }
            }
            throw error;
        } finally {
            activeAppOperations.remove(appId);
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
            appVO.setDeployUrl(appDeploymentService.getDeployUrl(app.getDeployKey()));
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
