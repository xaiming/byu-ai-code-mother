package com.xmz.byuaicodemother.ai.tools;

import cn.hutool.json.JSONObject;
import dev.langchain4j.agent.tool.ReturnBehavior;
import dev.langchain4j.agent.tool.Tool;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class ExitTool extends BaseTool {

    public ExitTool() {
        super("exit", "退出工具调用", null);
    }

    @Tool(value = "确认所有文件操作均已成功后，在最终一轮单独调用此工具。调用前用一句话简述结果。",
            returnBehavior = ReturnBehavior.IMMEDIATE)
    public String exit() {
        log.info("AI 请求退出工具调用");
        return "工具调用已结束";
    }

    @Override
    protected String formatDetails(String path, JSONObject arguments) {
        return "\n[执行结束]";
    }
}
