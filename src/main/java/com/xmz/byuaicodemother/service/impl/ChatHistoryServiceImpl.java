package com.xmz.byuaicodemother.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import com.mybatisflex.core.paginate.Page;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.spring.service.impl.ServiceImpl;
import com.xmz.byuaicodemother.constant.AppConstant;
import com.xmz.byuaicodemother.constant.UserConstant;
import com.xmz.byuaicodemother.core.builder.VueProjectBuilder;
import com.xmz.byuaicodemother.exception.ErrorCode;
import com.xmz.byuaicodemother.exception.ThrowUtils;
import com.xmz.byuaicodemother.mapper.AppMapper;
import com.xmz.byuaicodemother.mapper.ChatHistoryMapper;
import com.xmz.byuaicodemother.model.dto.chathistory.ChatHistoryQueryRequest;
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
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

/**
 * 对话历史 服务层实现。
 *
 * @author ll
 * @since 2026-11-27
 */
@Service
@Slf4j
public class ChatHistoryServiceImpl extends ServiceImpl<ChatHistoryMapper, ChatHistory> implements ChatHistoryService {

    private static final int ADMIN_MAX_PAGE_SIZE = 100;
    private static final Set<String> SORT_FIELDS = Set.of("id", "appId", "userId", "messageType", "createTime", "updateTime");
    private static final String LEGACY_CHAT_TYPE = "chat";
    private static final String LEGACY_ERROR_TYPE = "error";

    @Resource
    private AppMapper appMapper;

    @Override
    public boolean addChatMessage(Long appId, String message, String messageType, Long userId) {
        ThrowUtils.throwIf(appId == null || appId <= 0, ErrorCode.PARAMS_ERROR, "应用ID不能为空");
        ThrowUtils.throwIf(StrUtil.isBlank(message), ErrorCode.PARAMS_ERROR, "消息内容不能为空");
        ThrowUtils.throwIf(StrUtil.isBlank(messageType), ErrorCode.PARAMS_ERROR, "消息类型不能为空");
        ThrowUtils.throwIf(userId == null || userId <= 0, ErrorCode.PARAMS_ERROR, "用户ID不能为空");
        ChatHistoryMessageTypeEnum messageTypeEnum = ChatHistoryMessageTypeEnum.getEnumByValue(messageType);
        ThrowUtils.throwIf(messageTypeEnum == null, ErrorCode.PARAMS_ERROR, "不支持的消息类型");
        // 用户消息和 AI 回复共用持久化入口，messageType 标明消息角色。
        ChatHistory chatHistory = ChatHistory.builder()
                .appId(appId)
                .message(message)
                .messageType(messageType)
                .userId(userId)
                .build();
        return this.save(chatHistory);
    }

    @Override
    public boolean deleteByAppId(Long appId) {
        ThrowUtils.throwIf(appId == null || appId <= 0, ErrorCode.PARAMS_ERROR, "应用ID不能为空");
        return this.remove(QueryWrapper.create().eq(ChatHistory::getAppId, appId));
    }

    @Override
    public int loadChatHistoryToMemory(Long appId, MessageWindowChatMemory chatMemory, int maxCount) {
        try {
            // 最新一条是本轮已入库的用户消息，偏移一条可避免 LangChain4j 再添加时重复。
            QueryWrapper queryWrapper = activeHistory()
                    .eq(ChatHistory::getAppId, appId)
                    .orderBy(ChatHistory::getCreateTime, false)
                    .orderBy(ChatHistory::getId, false)
                    .limit(1, maxCount);
            List<ChatHistory> historyList = this.list(queryWrapper);
            if (CollUtil.isEmpty(historyList)) {
                return 0;
            }
            // 反转列表，确保按时间正序（老的在前，新的在后）
            historyList = historyList.reversed();
            // 按时间顺序添加到记忆中
            int loadedCount = 0;
            // 清空该应用的记忆窗口，再按角色把 MySQL 历史回填到 Redis。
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
    public boolean hasMessages(Long appId) {
        return this.exists(activeHistory().eq("appId", appId));
    }

    @Override
    public ChatHistoryPageVO listAppChatHistoryByPage(Long appId, int pageSize, LocalDateTime lastCreateTime,
                                                     Long lastId, User loginUser) {
        validateLogin(loginUser);
        ThrowUtils.throwIf(appId == null || appId <= 0 || (lastId != null && lastId <= 0),
                ErrorCode.PARAMS_ERROR);
        ThrowUtils.throwIf(pageSize <= 0 || pageSize > 50, ErrorCode.PARAMS_ERROR, "页面大小必须在1-50之间");
        App app = appMapper.selectOneById(appId);
        ThrowUtils.throwIf(app == null, ErrorCode.NOT_FOUND_ERROR, "应用不存在");
        // 依据应用的创建者判定权限。userId 在消息表里表示本轮消息的发起人。
        ThrowUtils.throwIf(!loginUser.getId().equals(app.getUserId())
                        && !UserConstant.ADMIN_ROLE.equals(loginUser.getUserRole()),
                ErrorCode.NO_AUTH_ERROR, "仅应用创建者或管理员可查看对话历史");

        ChatHistoryQueryRequest request = new ChatHistoryQueryRequest();
        request.setAppId(appId);
        if (lastId == null) {
            request.setLastCreateTime(lastCreateTime);
        }
        QueryWrapper query = getQueryWrapper(request);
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
        // 多取一条来判断是否还有更早消息，返回的游标仍取当前页最后一条。
        List<ChatHistory> rows = this.list(query.limit(pageSize + 1));
        boolean hasMore = rows.size() > pageSize;
        List<ChatHistoryVO> records = rows.stream().limit(pageSize).map(this::toVO).toList();
        String vueType = CodeGenTypeEnum.VUE_PROJECT.getValue();
        boolean hasVueSource = vueType.equals(app.getCodeGenType())
                && VueProjectBuilder.hasProjectSource(Path.of(AppConstant.CODE_OUTPUT_ROOT_DIR, vueType + "_" + appId));
        return new ChatHistoryPageVO(records, hasMore, hasMore ? records.getLast().getId() : null,
                hasGeneratedCode(app), hasVueSource);
    }

    private boolean hasGeneratedCode(App app) {
        CodeGenTypeEnum type = CodeGenTypeEnum.getEnumByValue(app.getCodeGenType());
        if (type == null) {
            return false;
        }
        Path directory = Path.of(AppConstant.CODE_OUTPUT_ROOT_DIR, type.getValue() + "_" + app.getId());
        if (type == CodeGenTypeEnum.VUE_PROJECT) {
            return Files.isRegularFile(directory.resolve("dist/index.html"));
        }
        return Files.isRegularFile(directory.resolve("index.html"))
                && (type == CodeGenTypeEnum.HTML || (Files.isRegularFile(directory.resolve("style.css"))
                        && Files.isRegularFile(directory.resolve("script.js"))));
    }

    @Override
    public Page<ChatHistoryVO> listHistoryByAdmin(ChatHistoryQueryRequest request, User loginUser) {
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
        return this.page(Page.of(request.getPageNum(), request.getPageSize()), getQueryWrapper(request)).map(this::toVO);
    }

    @Override
    public QueryWrapper getQueryWrapper(ChatHistoryQueryRequest request) {
        QueryWrapper query = activeHistory();
        if (request == null) {
            return query;
        }
        query.eq(ChatHistory::getId, request.getId())
                .like(ChatHistory::getMessage, request.getMessage(), StrUtil.isNotBlank(request.getMessage()))
                .eq(ChatHistory::getMessageType, request.getMessageType(), StrUtil.isNotBlank(request.getMessageType()))
                .eq(ChatHistory::getAppId, request.getAppId())
                .eq(ChatHistory::getUserId, request.getUserId())
                .lt(ChatHistory::getCreateTime, request.getLastCreateTime(), request.getLastCreateTime() != null);
        String sortField = request.getSortField();
        if (StrUtil.isNotBlank(sortField)) {
            ThrowUtils.throwIf(!SORT_FIELDS.contains(sortField), ErrorCode.PARAMS_ERROR, "排序字段不合法");
            boolean ascending = "ascend".equals(request.getSortOrder());
            query.orderBy(sortField, ascending);
            return "id".equals(sortField) ? query : query.orderBy(ChatHistory::getId, ascending);
        }
        return query.orderBy(ChatHistory::getCreateTime, false).orderBy(ChatHistory::getId, false);
    }

    private QueryWrapper activeHistory() {
        return QueryWrapper.create().eq("isDelete", 0);
    }

    private ChatHistoryVO toVO(ChatHistory record) {
        return BeanUtil.copyProperties(record, ChatHistoryVO.class);
    }

    private void validateLogin(User user) {
        ThrowUtils.throwIf(user == null || user.getId() == null || user.getId() <= 0, ErrorCode.NOT_LOGIN_ERROR);
    }
}
