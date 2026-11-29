package com.xmz.byuaicodemother.core.handler;

import reactor.core.publisher.Flux;

/**
 * 简单文本流处理器
 * 处理 HTML 和 MULTI_FILE 类型的流式响应
 */
public class SimpleTextStreamHandler {

    /**
     * 处理传统流（HTML, MULTI_FILE）
     * 原样转发文本分片，同时收集完整回复供执行器统一入库。
     *
     * @param originFlux         原始流
     * @param chatHistory        待写入的对话内容
     * @return 处理后的流
     */
    public Flux<String> handle(Flux<String> originFlux, StringBuilder chatHistory) {
        return originFlux.doOnNext(chatHistory::append);
    }
}
