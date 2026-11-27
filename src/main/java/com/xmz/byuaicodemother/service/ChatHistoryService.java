package com.xmz.byuaicodemother.service;

import com.mybatisflex.core.paginate.Page;
import com.mybatisflex.core.service.IService;
import com.xmz.byuaicodemother.model.dto.chathistory.ChatHistoryAdminQueryRequest;
import com.xmz.byuaicodemother.model.entity.ChatHistory;
import com.xmz.byuaicodemother.model.entity.User;
import com.xmz.byuaicodemother.model.enums.ChatHistoryMessageTypeEnum;
import com.xmz.byuaicodemother.model.vo.ChatHistoryPageVO;
import com.xmz.byuaicodemother.model.vo.ChatHistoryVO;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;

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

    /**
     * 由生成流程写入一条消息。userId 始终是本轮发起人，实际消息角色由 type 表示。
     */
    void addMessage(Long appId, Long userId, ChatHistoryMessageTypeEnum type, String message);

    /**
     * 判断应用是否已有可见历史，生成流程用它防止重复发送初始化提示词。
     */
    boolean hasMessages(Long appId);

    /**
     * 创建者或管理员加载单个应用最新 10 条，lastId 有值时加载它之前的消息。
     */
    ChatHistoryPageVO listAppHistory(Long appId, Long lastId, User loginUser);

    /**
     * 管理员按页码查询所有应用的消息，按时间从新到旧排列。
     */
    Page<ChatHistoryVO> listHistoryByAdmin(ChatHistoryAdminQueryRequest request, User loginUser);

    /**
     * 随应用删除物理清理，包含此前已标记删除的消息。
     */
    void deleteByAppId(Long appId);
}
