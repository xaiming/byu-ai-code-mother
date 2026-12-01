package com.xmz.byuaicodemother.controller;

import com.mybatisflex.core.paginate.Page;
import com.xmz.byuaicodemother.annotation.AuthCheck;
import com.xmz.byuaicodemother.common.BaseResponse;
import com.xmz.byuaicodemother.common.DeleteRequest;
import com.xmz.byuaicodemother.common.ResultUtils;
import com.xmz.byuaicodemother.constant.AppConstant;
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
import com.xmz.byuaicodemother.service.AppService;
import com.xmz.byuaicodemother.service.ProjectDownloadService;
import com.xmz.byuaicodemother.service.UserService;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;

import java.io.File;
import java.util.Map;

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
    @Resource
    private ProjectDownloadService projectDownloadService;

    /**
     * 下载应用代码
     *
     * @param appId    应用ID
     * @param request  请求
     * @param response 响应
     */
    @GetMapping("/download/{appId}")
    public void downloadAppCode(@PathVariable Long appId,
                                HttpServletRequest request,
                                HttpServletResponse response) {
        // 1. 基础校验
        ThrowUtils.throwIf(appId == null || appId <= 0, ErrorCode.PARAMS_ERROR, "应用ID无效");
        // 2. 查询应用信息
        App app = appService.getById(appId);
        ThrowUtils.throwIf(app == null, ErrorCode.NOT_FOUND_ERROR, "应用不存在");
        // 3. 权限校验：只有应用创建者可以下载代码
        User loginUser = userService.getLoginUser(request);
        if (!app.getUserId().equals(loginUser.getId())) {
            throw new BusinessException(ErrorCode.NO_AUTH_ERROR, "无权限下载该应用代码");
        }
        // 4. 构建应用代码目录路径（生成目录，非部署目录）
        String codeGenType = app.getCodeGenType();
        String sourceDirName = codeGenType + "_" + appId;
        String sourceDirPath = AppConstant.CODE_OUTPUT_ROOT_DIR + File.separator + sourceDirName;
        // 5. 检查代码目录是否存在
        File sourceDir = new File(sourceDirPath);
        ThrowUtils.throwIf(!sourceDir.exists() || !sourceDir.isDirectory(),
                ErrorCode.NOT_FOUND_ERROR, "应用代码不存在，请先生成代码");
        // 6. 生成下载文件名（不建议添加中文内容）
        String downloadFileName = String.valueOf(appId);
        // 7. 调用通用下载服务
        projectDownloadService.downloadProjectAsZip(sourceDirPath, downloadFileName, response);
    }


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
     * 应用部署。
     *
     * @param appDeployRequest 部署请求
     * @param request          请求
     * @return 部署 URL
     */
    @PostMapping("/deploy")
    public BaseResponse<String> deployApp(@RequestBody AppDeployRequest appDeployRequest, HttpServletRequest request) {
        ThrowUtils.throwIf(appDeployRequest == null, ErrorCode.PARAMS_ERROR);
        Long appId = appDeployRequest.getAppId();
        ThrowUtils.throwIf(appId == null || appId <= 0, ErrorCode.PARAMS_ERROR, "应用 ID 不能为空");
        User loginUser = userService.getLoginUser(request);
        // 应用归属、文件复制和数据库更新由 AppService 负责，接口返回访问地址。
        String deployUrl = appService.deployApp(appId, loginUser);
        return ResultUtils.success(deployUrl);
    }

    /** 使用已保存的 Vue 源码重新构建预览。 */
    @PostMapping("/rebuild")
    public BaseResponse<Boolean> rebuildApp(@RequestParam Long appId, HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);
        return ResultUtils.success(appService.rebuildApp(appId, loginUser));
    }

    /**
     * 与应用对话并生成代码，SSE 分片采用 JSON 编码以保留空格、换行和引号。
     */
    @GetMapping(value = "/chat/gen/code", produces = MediaType.TEXT_EVENT_STREAM_VALUE + ";charset=UTF-8")
    public Flux<ServerSentEvent<Map<String, Object>>> chatToGenCode(@RequestParam(required = false) Long appId,
                                                                   @RequestParam(required = false) String message,
                                                                   HttpServletRequest request) {
        // 开始 SSE 订阅后读取登录用户并调用服务，登录和生成异常共用下方的 error 分支。
        return Flux.defer(() -> appService.chatToGenCode(appId, message, userService.getLoginUser(request)))
                // 前端从 d 字段逐片读取处理后的文本。
                .map(chunk -> ServerSentEvent.<Map<String, Object>>builder()
                        .data(Map.of("d", chunk)).build())
                // 服务层流正常结束后再发送 done，表示本轮响应处理完毕。
                .concatWithValues(ServerSentEvent.<Map<String, Object>>builder().event("done").data(Map.of()).build())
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
