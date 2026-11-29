package com.xmz.byuaicodemother.service.impl;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.StrUtil;
import com.mybatisflex.core.paginate.Page;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.spring.service.impl.ServiceImpl;
import com.xmz.byuaicodemother.constant.AppConstant;
import com.xmz.byuaicodemother.constant.UserConstant;
import com.xmz.byuaicodemother.exception.ErrorCode;
import com.xmz.byuaicodemother.exception.ThrowUtils;
import com.xmz.byuaicodemother.mapper.AppMapper;
import com.xmz.byuaicodemother.mapper.ChatHistoryMapper;
import com.xmz.byuaicodemother.model.dto.chathistory.ChatHistoryAdminQueryRequest;
import com.xmz.byuaicodemother.model.entity.App;
import com.xmz.byuaicodemother.model.entity.ChatHistory;
import com.xmz.byuaicodemother.model.entity.User;
import com.xmz.byuaicodemother.model.enums.ChatHistoryMessageTypeEnum;
import com.xmz.byuaicodemother.model.enums.CodeGenTypeEnum;
import com.xmz.byuaicodemother.model.vo.ChatHistoryPageVO;
import com.xmz.byuaicodemother.model.vo.ChatHistoryVO;
import com.xmz.byuaicodemother.service.ChatHistoryService;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * 对话历史 服务层实现。
 *
 * @author ll
 * @since 2026-11-27
 */
@Service
@Slf4j
public class ChatHistoryServiceImpl extends ServiceImpl<ChatHistoryMapper, ChatHistory> implements ChatHistoryService {

    private static final int APP_PAGE_SIZE = 10;
    private static final int ADMIN_MAX_PAGE_SIZE = 100;
    private static final String LEGACY_CHAT_TYPE = "chat";
    private static final String LEGACY_ERROR_TYPE = "error";

    @Resource
    private AppMapper appMapper;
    @Override
    public int loadChatHistoryToMemory(Long appId, MessageWindowChatMemory chatMemory, int maxCount) {
        try {
            // 直接构造查询条件，起始点为 1 而不是 0，用于排除最新的用户消息
            QueryWrapper queryWrapper = orderByNewest(activeHistory().eq(ChatHistory::getAppId, appId))
                    .limit(1, maxCount);
            List<ChatHistory> historyList = this.list(queryWrapper);
            if (CollUtil.isEmpty(historyList)) {
                return 0;
            }
            // 反转列表，确保按时间正序（老的在前，新的在后）
            historyList = historyList.reversed();
            // 按时间顺序添加到记忆中
            int loadedCount = 0;
            // 先清理历史缓存，防止重复加载
            chatMemory.clear();
            for (ChatHistory history : historyList) {
                if (ChatHistoryMessageTypeEnum.USER.getValue().equals(history.getMessageType())) {
                    chatMemory.add(UserMessage.from(history.getMessage()));
                    loadedCount++;
                } else if (ChatHistoryMessageTypeEnum.AI.getValue().equals(history.getMessageType())
                        || LEGACY_CHAT_TYPE.equals(history.getMessageType())) {
                    chatMemory.add(AiMessage.from(history.getMessage()));
                    loadedCount++;
                }
            }
            log.info("成功为 appId: {} 加载了 {} 条历史对话", appId, loadedCount);
            return loadedCount;
        } catch (Exception e) {
            log.error("加载历史对话失败，appId: {}, error: {}", appId, e.getMessage(), e);
            // 加载失败不影响系统运行，只是没有历史上下文
            return 0;
        }
    }

    @Override
    public void addMessage(Long appId, Long userId, ChatHistoryMessageTypeEnum type, String message) {
        ThrowUtils.throwIf(appId == null || appId <= 0 || userId == null || userId <= 0
                || type == null || StrUtil.isBlank(message), ErrorCode.PARAMS_ERROR, "聊天消息参数不合法");
        ChatHistory record = ChatHistory.builder()
                .appId(appId)
                .userId(userId)
                .messageType(type.getValue())
                .message(message)
                .build();
        ThrowUtils.throwIf(!this.save(record), ErrorCode.OPERATION_ERROR, "保存对话历史失败");
    }

    @Override
    public boolean hasMessages(Long appId) {
        return this.exists(activeHistory().eq("appId", appId));
    }

    @Override
    public ChatHistoryPageVO listAppHistory(Long appId, Long lastId, User loginUser) {
        validateLogin(loginUser);
        ThrowUtils.throwIf(appId == null || appId <= 0 || (lastId != null && lastId <= 0),
                ErrorCode.PARAMS_ERROR);
        App app = appMapper.selectOneById(appId);
        ThrowUtils.throwIf(app == null, ErrorCode.NOT_FOUND_ERROR, "应用不存在");
        // 依据应用的创建者判定权限。userId 在消息表里表示本轮消息的发起人。
        ThrowUtils.throwIf(!loginUser.getId().equals(app.getUserId())
                        && !UserConstant.ADMIN_ROLE.equals(loginUser.getUserRole()),
                ErrorCode.NO_AUTH_ERROR, "仅应用创建者或管理员可查看对话历史");

        QueryWrapper query = activeHistory().eq("appId", appId);
        if (lastId != null) {
            // 客户端只传消息 ID，服务端取出它的时间，并确认游标属于当前应用。
            ChatHistory cursor = this.getOne(activeHistory().eq("appId", appId).eq("id", lastId));
            ThrowUtils.throwIf(cursor == null, ErrorCode.PARAMS_ERROR, "对话历史游标不合法");
            // 时间更早，或时间相同但 ID 更小，都排在游标之后。外层 AND 将两种条件括在一起。
            query.and((QueryWrapper older) -> {
                older.lt("createTime", cursor.getCreateTime()).or((QueryWrapper sameTime) -> {
                    sameTime.eq("createTime", cursor.getCreateTime()).lt("id", lastId);
                });
            });
        }
        // 多取 1 条用于判断还有没有下一页。响应只返回前 10 条，游标取实际返回的最后一条。
        List<ChatHistory> rows = this.list(orderByNewest(query).limit(APP_PAGE_SIZE + 1));
        boolean hasMore = rows.size() > APP_PAGE_SIZE;
        List<ChatHistoryVO> records = rows.stream().limit(APP_PAGE_SIZE).map(this::toVO).toList();
        return new ChatHistoryPageVO(records, hasMore, hasMore ? records.getLast().getId() : null,
                hasGeneratedCode(app));
    }

    private boolean hasGeneratedCode(App app) {
        CodeGenTypeEnum type = CodeGenTypeEnum.getEnumByValue(app.getCodeGenType());
        if (type == null) {
            return false;
        }
        Path directory = Path.of(AppConstant.CODE_OUTPUT_ROOT_DIR, type.getValue() + "_" + app.getId());
        return Files.isRegularFile(directory.resolve("index.html"))
                && (type == CodeGenTypeEnum.HTML || (Files.isRegularFile(directory.resolve("style.css"))
                        && Files.isRegularFile(directory.resolve("script.js"))));
    }

    @Override
    public Page<ChatHistoryVO> listHistoryByAdmin(ChatHistoryAdminQueryRequest request, User loginUser) {
        validateLogin(loginUser);
        // Controller 有管理员拦截，Service 也校验角色，供内部调用时复用。
        ThrowUtils.throwIf(!UserConstant.ADMIN_ROLE.equals(loginUser.getUserRole()), ErrorCode.NO_AUTH_ERROR);
        ThrowUtils.throwIf(request == null || request.getPageNum() <= 0
                        || request.getPageSize() <= 0 || request.getPageSize() > ADMIN_MAX_PAGE_SIZE,
                ErrorCode.PARAMS_ERROR, "分页参数不合法，每页最多 100 条");
        String type = request.getMessageType();
        ThrowUtils.throwIf(StrUtil.isNotBlank(type) && ChatHistoryMessageTypeEnum.getEnumByValue(type) == null
                        && !LEGACY_CHAT_TYPE.equals(type) && !LEGACY_ERROR_TYPE.equals(type),
                ErrorCode.PARAMS_ERROR, "消息类型不合法");
        QueryWrapper query = activeHistory().eq("appId", request.getAppId()).eq("userId", request.getUserId())
                .eq("messageType", type, StrUtil.isNotBlank(type));
        return this.page(Page.of(request.getPageNum(), request.getPageSize()), orderByNewest(query)).map(this::toVO);
    }

    @Override
    public void deleteByAppId(Long appId) {
        ThrowUtils.throwIf(appId == null || appId <= 0, ErrorCode.PARAMS_ERROR);
        // 按 appId 物理清理全部记录，包含曾被标记删除的历史。应用没有历史时也可正常删除。
        this.remove(QueryWrapper.create().eq("appId", appId));
    }

    private QueryWrapper activeHistory() {
        return QueryWrapper.create().eq("isDelete", 0);
    }

    private QueryWrapper orderByNewest(QueryWrapper query) {
        // 同一秒可能写入多条消息，ID 为这些消息提供固定顺序。
        return query.orderBy("createTime", false).orderBy("id", false);
    }

    private ChatHistoryVO toVO(ChatHistory record) {
        return BeanUtil.copyProperties(record, ChatHistoryVO.class);
    }

    private void validateLogin(User user) {
        ThrowUtils.throwIf(user == null || user.getId() == null || user.getId() <= 0, ErrorCode.NOT_LOGIN_ERROR);
    }
}
