package com.xmz.byuaicodemother.service.impl;

import com.mybatisflex.spring.service.impl.ServiceImpl;
import com.xmz.byuaicodemother.model.entity.ChatHistory;
import com.xmz.byuaicodemother.mapper.ChatHistoryMapper;
import com.xmz.byuaicodemother.service.ChatHistoryService;
import org.springframework.stereotype.Service;

/**
 * 对话历史 服务层实现。
 *
 * @author ll
 * @since 2026-11-27
 */
@Service
public class ChatHistoryServiceImpl extends ServiceImpl<ChatHistoryMapper, ChatHistory>  implements ChatHistoryService{

}
