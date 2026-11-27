package com.xmz.byuaicodemother.model.vo;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 返回给前端的单条历史消息。
 */
@Data
public class ChatHistoryVO {

    private Long id;
    private Long appId;
    /** 发起这轮生成的用户，AI 回复与错误记录也沿用该 ID。 */
    private Long userId;
    private String messageType;
    private String message;
    private LocalDateTime createTime;
}
