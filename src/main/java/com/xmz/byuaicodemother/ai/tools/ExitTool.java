package com.xmz.byuaicodemother.ai.tools;

import cn.hutool.json.JSONObject;
import dev.langchain4j.agent.tool.Tool;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class ExitTool extends BaseTool {

    public ExitTool() {
        super("exit", "退出工具调用", null);
    }

    @Tool("当任务已完成且无需继续调用工具时，调用此工具收尾，然后输出最终结果")
    public String exit() {
        log.info("AI 请求退出工具调用");
        return "不要继续调用工具，可以输出最终结果了";
    }

    @Override
    protected String formatDetails(String path, JSONObject arguments) {
        return "\n[执行结束]";
    }
}
