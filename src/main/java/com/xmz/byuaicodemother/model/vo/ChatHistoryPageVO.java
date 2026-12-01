package com.xmz.byuaicodemother.model.vo;

import java.util.List;

/**
 * 单个应用的游标分页。
 *
 * @param records 本页消息，按时间从新到旧排列
 * @param hasMore 是否还有更早的消息
 * @param nextCursor 有更早消息时取本页最后一条消息的 ID，否则为 null
 * @param hasGeneratedCode 应用是否已有可用的生成文件
 * @param hasVueSource 应用是否已有可重新构建的 Vue 工程源码
 */
public record ChatHistoryPageVO(List<ChatHistoryVO> records, boolean hasMore, Long nextCursor,
                                boolean hasGeneratedCode, boolean hasVueSource) {
}
