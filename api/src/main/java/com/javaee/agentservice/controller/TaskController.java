package com.javaee.agentservice.controller;

import com.javaee.agentservice.model.AgentTaskResponse;
import com.javaee.agentservice.task.AgentTaskService;
import com.javaee.common.model.Result;
import com.javaee.common.security.RequestUserContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 任务的查询和管理。发消息、收进度在 {@link TaskStreamController}：那边返回 SSE，错误的返回方式不同。
 */
@RestController
@RequestMapping("/api/agent/tasks")
@Tag(name = "Agent 任务", description = "查询、取消、删除任务")
public class TaskController {

    @Autowired
    private AgentTaskService agentTaskService;

    @Autowired
    private RequestUserContext requestUserContext;

    @GetMapping
    @Operation(summary = "列出最近的任务",
            description = "普通用户看自己的；管理员不带 userId 看全部，带了看那个用户的")
    public Result<List<AgentTaskResponse>> list(@RequestParam(required = false) Long userId) {
        Long target = requestUserContext.isAdmin() ? userId : requestUserContext.getRequiredUserId();
        return Result.success(agentTaskService.listTasks(target));
    }

    @GetMapping("/{taskId}")
    @Operation(summary = "查询任务快照", description = "状态、答复、每一步的工具调用和结果")
    public Result<AgentTaskResponse> get(@PathVariable String taskId) {
        return Result.success(agentTaskService.getTask(taskId));
    }

    @PostMapping("/{taskId}/cancel")
    @Operation(summary = "取消任务", description = "运行中的任务在下一次写 checkpoint 时停下；已结束的任务不受影响")
    public Result<Boolean> cancel(@PathVariable String taskId) {
        return Result.success(agentTaskService.cancelTask(taskId));
    }

    @PostMapping("/{taskId}/approvals/cancel")
    @Operation(summary = "拒绝待批准的操作", description = "一批操作是一起批准的，拒绝就取消整个任务")
    public Result<Boolean> rejectApprovals(@PathVariable String taskId) {
        return Result.success(agentTaskService.cancelApproval(taskId));
    }

    @DeleteMapping("/{taskId}")
    @Operation(summary = "删除任务")
    public Result<Boolean> delete(@PathVariable String taskId) {
        return Result.success(agentTaskService.deleteTask(taskId));
    }
}
