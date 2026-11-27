package com.xmz.byuaicodemother.model.dto.chathistory;

import lombok.Data;

/**
 * 管理员查询条件。页码从 1 开始，三个筛选字段均可省略。
 */
@Data
public class ChatHistoryAdminQueryRequest {

    private int pageNum = 1;
    private int pageSize = 10;
    private Long appId;
    private Long userId;
    /** 可选值为 user、ai、error。 */
    private String messageType;
}
