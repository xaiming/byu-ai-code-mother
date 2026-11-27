package com.xmz.byuaicodemother.model.enums;

import lombok.Getter;

/**
 * 对话消息类型。value 是存入数据库并返回给前端的值。
 */
@Getter
public enum ChatHistoryMessageTypeEnum {

    /** 用户提交的提示词。 */
    USER("user"),
    /** 生成并保存成功后的完整回复。 */
    AI("ai"),
    /** 普通对话的完整回复。 */
    CHAT("chat"),
    /** 生成失败或中断时展示的提示。 */
    ERROR("error");

    private final String value;

    ChatHistoryMessageTypeEnum(String value) {
        this.value = value;
    }
}
