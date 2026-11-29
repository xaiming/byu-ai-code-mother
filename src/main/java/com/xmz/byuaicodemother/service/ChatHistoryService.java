package com.xmz.byuaicodemother.service;

import com.mybatisflex.core.paginate.Page;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.service.IService;
import com.xmz.byuaicodemother.model.dto.chathistory.ChatHistoryQueryRequest;
import com.xmz.byuaicodemother.model.entity.ChatHistory;
import com.xmz.byuaicodemother.model.entity.User;
import com.xmz.byuaicodemother.model.vo.ChatHistoryPageVO;
import com.xmz.byuaicodemother.model.vo.ChatHistoryVO;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;

import java.time.LocalDateTime;

/**
 * 对话历史 服务层。
 *
 * @author ll
 * @since 2026-11-27
 */
public interface ChatHistoryService extends IService<ChatHistory> {
    /**
     * 从数据库加载对话历史到内存中，用于生成流程。
     */
    int loadChatHistoryToMemory(Long appId, MessageWindowChatMemory chatMemory, int maxCount);

    boolean addChatMessage(Long appId, String message, String messageType, Long userId);

    /**
     * 判断应用是否已有可见历史，生成流程用它防止重复发送初始化提示词。
     */
    boolean hasMessages(Long appId);

    /**
     * 创建者或管理员按游标查询单个应用的历史，优先使用 lastId 精确定位。
     */
    ChatHistoryPageVO listAppChatHistoryByPage(Long appId, int pageSize, LocalDateTime lastCreateTime,
                                              Long lastId, User loginUser);

    /**
     * 管理员按页码查询所有应用的消息，按时间从新到旧排列。
     */
    Page<ChatHistoryVO> listHistoryByAdmin(ChatHistoryQueryRequest request, User loginUser);

    QueryWrapper getQueryWrapper(ChatHistoryQueryRequest request);

    /**
     * 随应用删除物理清理，包含此前已标记删除的消息。
     */
    boolean deleteByAppId(Long appId);
}
