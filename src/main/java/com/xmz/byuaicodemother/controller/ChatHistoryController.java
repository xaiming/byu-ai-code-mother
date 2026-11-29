package com.xmz.byuaicodemother.controller;

import com.mybatisflex.core.paginate.Page;
import com.xmz.byuaicodemother.annotation.AuthCheck;
import com.xmz.byuaicodemother.common.BaseResponse;
import com.xmz.byuaicodemother.common.ResultUtils;
import com.xmz.byuaicodemother.constant.UserConstant;
import com.xmz.byuaicodemother.model.dto.chathistory.ChatHistoryQueryRequest;
import com.xmz.byuaicodemother.model.entity.User;
import com.xmz.byuaicodemother.model.vo.ChatHistoryPageVO;
import com.xmz.byuaicodemother.model.vo.ChatHistoryVO;
import com.xmz.byuaicodemother.service.ChatHistoryService;
import com.xmz.byuaicodemother.service.UserService;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;

/**
 * 对话历史 控制层。
 *
 * @author ll
 * @since 2026-11-27
 */
@RestController
@RequestMapping("/chatHistory")
public class ChatHistoryController {

    @Resource
    private ChatHistoryService chatHistoryService;

    @Resource
    private UserService userService;

    /**
     * 加载一个应用的历史。可提供创建时间，或使用上一页的 nextCursor 做精确分页。
     * 登录身份取自会话，应用归属和管理员权限由 Service 校验。
     */
    @GetMapping("/app/{appId}")
    public BaseResponse<ChatHistoryPageVO> listAppHistory(@PathVariable Long appId,
                                                        @RequestParam(defaultValue = "10") int pageSize,
                                                        @RequestParam(required = false)
                                                        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
                                                        LocalDateTime lastCreateTime,
                                                        @RequestParam(required = false) Long lastId,
                                                        HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);
        return ResultUtils.success(chatHistoryService.listAppChatHistoryByPage(appId, pageSize, lastCreateTime, lastId, loginUser));
    }

    /**
     * 管理后台按页码查看历史，支持按应用、发起用户和消息类型筛选。
     */
    @PostMapping("/admin/list/page")
    @AuthCheck(mustRole = UserConstant.ADMIN_ROLE)
    public BaseResponse<Page<ChatHistoryVO>> listHistoryByAdmin(@RequestBody ChatHistoryQueryRequest queryRequest,
                                                               HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);
        return ResultUtils.success(chatHistoryService.listHistoryByAdmin(queryRequest, loginUser));
    }
}
