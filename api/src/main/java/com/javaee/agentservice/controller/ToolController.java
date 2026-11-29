package com.javaee.agentservice.controller;

import com.javaee.agentservice.tool.AgentToolDefinition;
import com.javaee.agentservice.tool.AgentToolRegistry;
import com.javaee.common.model.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/agent/tools")
@Tag(name = "Agent 工具", description = "Agent 能调用的工具")
public class ToolController {

    @Autowired
    private AgentToolRegistry toolRegistry;

    @GetMapping
    @Operation(summary = "列出全部工具", description = "名称、说明和是否需要审批")
    public Result<List<AgentToolDefinition>> list() {
        return Result.success(toolRegistry.list());
    }
}
