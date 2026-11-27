# 2026-11-15 · Agent 主循环按五步拆分

- **目标**：T-035，主循环按「准备上下文、调模型、判断退出、执行工具、构建下一轮状态」五步组织，`AgentLoop` 只做循环控制
- **结果**：
  - `AgentLoop` 只做入口判断、按顺序调用五步、推进阶段、写 checkpoint、结束
  - 五步：`ContextManager.prepare`（组装消息链、超窗口压缩、预算用完时不给工具）、`ModelCaller`（调模型、计费、写会话记录、推进度）、`ExitPolicy`（正常结束的判断）、`ToolExecutor`（整批并发执行、按声明顺序交回结果）、`StateUpdater`（写工具结果、计费、记产物、收集需要用户处理的调用）
  - 结束原因集中到 `StopReason`；某一步做不下去抛 `StopException`，由 `AgentLoop` 接住；写 checkpoint 和租约检查挪到 `CheckpointStore.commit`
  - 测试：原有 8 个循环测试改为用真实的五步装配后全部通过，新增 `ExitPolicyTest`（4 个）和一个「上下文放不下就结束」的循环测试；后端全部 231 个测试，失败的只有已知的 7 个（T-012）
  - 本地启动后端，健康检查 200，新类的装配正常
- **决策**：[ADR-0007](../04-adr/0007-agent-loop-five-steps.md)
- **问题**：本地 `.env` 里的百炼 key 被拒（401 `invalid_api_key`），真实模型下的成功路径没跑成；这次失败正好走了出错路径，任务以 FAILED、`run_failed` 结束
- **遗留**：
  - 本地换一个有效的百炼 key 后，跑一次带工具调用的真实任务
  - 主循环评审得出的改进记为 T-036～T-041：三条退出路径、流式输出、模型调用重试、工具读写分开调度、上下文窗口按模型配、子 Agent 循环对齐五步
