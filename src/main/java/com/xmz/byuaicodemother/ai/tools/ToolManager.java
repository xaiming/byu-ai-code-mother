package com.xmz.byuaicodemother.ai.tools;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Component
public class ToolManager {

    private final List<BaseTool> tools;
    private final Map<String, BaseTool> toolsByName;

    public ToolManager(List<BaseTool> tools) {
        this.tools = List.copyOf(tools);
        this.toolsByName = tools.stream().collect(Collectors.toUnmodifiableMap(BaseTool::getName, Function.identity()));
    }

    public List<BaseTool> getTools() {
        return tools;
    }

    public BaseTool getTool(String name) {
        return name == null ? null : toolsByName.get(name);
    }
}
