package com.xmz.byuaicodemother.controller;

import com.mybatisflex.core.paginate.Page;
import com.xmz.byuaicodemother.annotation.AuthCheck;
import com.xmz.byuaicodemother.common.BaseResponse;
import com.xmz.byuaicodemother.common.DeleteRequest;
import com.xmz.byuaicodemother.common.ResultUtils;
import com.xmz.byuaicodemother.constant.UserConstant;
import com.xmz.byuaicodemother.exception.BusinessException;
import com.xmz.byuaicodemother.exception.ErrorCode;
import com.xmz.byuaicodemother.exception.ThrowUtils;
import com.xmz.byuaicodemother.model.dto.app.AppAddRequest;
import com.xmz.byuaicodemother.model.dto.app.AppDeployRequest;
import com.xmz.byuaicodemother.model.dto.app.AppAdminUpdateRequest;
import com.xmz.byuaicodemother.model.dto.app.AppQueryRequest;
import com.xmz.byuaicodemother.model.dto.app.AppUpdateRequest;
import com.xmz.byuaicodemother.model.entity.App;
import com.xmz.byuaicodemother.model.entity.User;
import com.xmz.byuaicodemother.model.vo.AppVO;
import com.xmz.byuaicodemother.model.vo.AppDeployVO;
import com.xmz.byuaicodemother.service.AppService;
import com.xmz.byuaicodemother.service.UserService;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 应用 控制层。
 *
 * @author ll
 * @since 2026-11-16
 */
@RestController
@RequestMapping("/app")
public class AppController {

    @Resource
    private AppService appService;

    @Resource
    private UserService userService;

    /**
     * 创建应用。
     */
    @PostMapping("/add")
    public BaseResponse<Long> addApp(@RequestBody AppAddRequest appAddRequest, HttpServletRequest request) {
        ThrowUtils.throwIf(appAddRequest == null, ErrorCode.PARAMS_ERROR);
        User loginUser = userService.getLoginUser(request);
        return ResultUtils.success(appService.addApp(appAddRequest, loginUser));
    }

    /**
     * 部署应用，业务校验、发布快照与部署信息更新由 Service 处理。
     */
    @PostMapping("/deploy")
    public BaseResponse<AppDeployVO> deployApp(@RequestBody AppDeployRequest appDeployRequest,
                                             HttpServletRequest request) {
        ThrowUtils.throwIf(appDeployRequest == null, ErrorCode.PARAMS_ERROR);
        User loginUser = userService.getLoginUser(request);
        return ResultUtils.success(appService.deployApp(appDeployRequest.getAppId(), loginUser), "部署成功");
    }

    /**
     * 与应用对话并生成代码，SSE 分片采用 JSON 编码以保留空格、换行和引号。
     */
    @GetMapping(value = "/chat/gen/code", produces = MediaType.TEXT_EVENT_STREAM_VALUE + ";charset=UTF-8")
    public Flux<ServerSentEvent<Map<String, Object>>> chatToGenCode(@RequestParam(required = false) Long appId,
                                                                   @RequestParam(required = false) String message,
                                                                   HttpServletRequest request) {
        return Flux.defer(() -> {
                    User loginUser = userService.getLoginUser(request);
                    AtomicBoolean chatReply = new AtomicBoolean();
                    return appService.chatToGenCode(appId, message, loginUser, () -> chatReply.set(true))
                            .map(chunk -> ServerSentEvent.<Map<String, Object>>builder()
                                    .data(Map.of("d", chunk)).build())
                            .concatWith(Mono.fromSupplier(() -> ServerSentEvent.<Map<String, Object>>builder()
                                    .event("done").data(chatReply.get() ? Map.of("replyType", "chat") : Map.of()).build()));
                })
                .onErrorResume(error -> {
                    int code = error instanceof BusinessException businessException
                            ? businessException.getCode() : ErrorCode.SYSTEM_ERROR.getCode();
                    String errorMessage = error instanceof BusinessException
                            ? error.getMessage() : "应用生成失败，请稍后重试";
                    return Flux.just(ServerSentEvent.<Map<String, Object>>builder().event("error")
                            .data(Map.of("code", code, "message", errorMessage)).build());
                });
    }

    /**
     * 修改自己的应用，目前仅支持应用名称。
     */
    @PostMapping("/update")
    public BaseResponse<Boolean> updateApp(@RequestBody AppUpdateRequest appUpdateRequest,
                                          HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);
        return ResultUtils.success(appService.updateApp(appUpdateRequest, loginUser));
    }

    /**
     * 删除自己的应用。
     */
    @PostMapping("/delete")
    public BaseResponse<Boolean> deleteApp(@RequestBody DeleteRequest deleteRequest, HttpServletRequest request) {
        ThrowUtils.throwIf(deleteRequest == null, ErrorCode.PARAMS_ERROR);
        User loginUser = userService.getLoginUser(request);
        return ResultUtils.success(appService.deleteApp(deleteRequest.getId(), loginUser));
    }

    /**
     * 根据 id 获取应用详情。
     */
    @PostMapping("/get/vo")
    public BaseResponse<AppVO> getAppVOById(@RequestParam Long id, HttpServletRequest request) {
        userService.getLoginUser(request);
        return ResultUtils.success(appService.getAppVOById(id));
    }

    /**
     * 分页查询自己的应用，仅接收名称、分页和排序条件。
     */
    @PostMapping("/my/list/page/vo")
    public BaseResponse<Page<AppVO>> listMyAppVOByPage(@RequestBody AppQueryRequest appQueryRequest,
                                                    HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);
        return ResultUtils.success(appService.listMyAppVOByPage(appQueryRequest, loginUser));
    }

    /**
     * 分页查询精选应用。
     */
    @PostMapping("/good/list/page/vo")
    public BaseResponse<Page<AppVO>> listGoodAppVOByPage(@RequestBody AppQueryRequest appQueryRequest,
                                                      HttpServletRequest request) {
        userService.getLoginUser(request);
        return ResultUtils.success(appService.listGoodAppVOByPage(appQueryRequest));
    }

    /**
     * 管理员删除任意应用。
     */
    @PostMapping("/admin/delete")
    @AuthCheck(mustRole = UserConstant.ADMIN_ROLE)
    public BaseResponse<Boolean> deleteAppByAdmin(@RequestBody DeleteRequest deleteRequest,
                                                 HttpServletRequest request) {
        ThrowUtils.throwIf(deleteRequest == null, ErrorCode.PARAMS_ERROR);
        User loginUser = userService.getLoginUser(request);
        return ResultUtils.success(appService.deleteAppByAdmin(deleteRequest.getId(), loginUser));
    }

    /**
     * 管理员修改应用名称、封面、优先级。
     */
    @PostMapping("/admin/update")
    @AuthCheck(mustRole = UserConstant.ADMIN_ROLE)
    public BaseResponse<Boolean> updateAppByAdmin(@RequestBody AppAdminUpdateRequest appAdminUpdateRequest,
                                                 HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);
        return ResultUtils.success(appService.updateAppByAdmin(appAdminUpdateRequest, loginUser));
    }

    /**
     * 管理员分页查询，支持所有非时间字段，每页数量不限。
     */
    @PostMapping("/admin/list/page")
    @AuthCheck(mustRole = UserConstant.ADMIN_ROLE)
    public BaseResponse<Page<App>> listAppByPage(@RequestBody AppQueryRequest appQueryRequest,
                                               HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);
        return ResultUtils.success(appService.listAppByPage(appQueryRequest, loginUser));
    }

    /**
     * 管理员根据 id 获取完整应用详情。
     */
    @PostMapping("/admin/get")
    @AuthCheck(mustRole = UserConstant.ADMIN_ROLE)
    public BaseResponse<App> getAppById(@RequestParam Long id, HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);
        return ResultUtils.success(appService.getAppById(id, loginUser));
    }
}
