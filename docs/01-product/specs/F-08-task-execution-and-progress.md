# F-08：Agent 任务的执行与进度推送

- **状态**：已完成（2026-11-27 上线）
- **日期**：2026-11-17
- **关联**：T-050、T-051、T-037、T-016、[ADR-0009](../../04-adr/0009-agent-tasks-sse.md)、[ADR-0011](../../04-adr/0011-stream-and-start-tools-early.md)

## 要解决什么问题

用户发出消息后，要马上看到 Agent 在做什么；不同用户的任务要能同时跑；断网、刷新、关掉页面或换一台设备之后，任务要继续跑，用户回来时能接着看。

现在任务经 RabbitMQ 一个接一个地执行（T-016）；进度经 STOMP 按用户推送，断线后漏掉的部分补不回来，模型的输出也没法边生成边显示。

## 做完长什么样

- [x] 发消息（新任务、回答提问或批准操作）是一个 POST，响应是 SSE 流：第一个事件带 taskId，最后一个事件带结果，然后流关闭。
- [x] 不同用户的任务同时执行。
- [x] 网络恢复、标签页切回时，客户端自动重发同一个请求；服务端不会重复执行，而是从断开的地方接着推，事件不重复也不遗漏。
- [x] 刷新、重新打开页面或换设备后，还在跑的任务自动接上：先收到这次运行已经发生的全部事件，再接着收实时事件。可以在多个标签页里同时看。
- [x] 连一个已经停下的任务，只收到它的结束事件；只有任务所属的用户能连。
- [x] 后端重启后，重启前还在运行的任务标为中断，前端不会一直显示 Working。
- [x] 推理和正文边生成边显示；工具调用一收完整就开始执行，不等模型说完（T-037）。刷新后从历史里看到的推理、正文和步骤，和实时看到的一样。
- [x] Agent 任务不再经过 RabbitMQ。文件服务的消息不在这次范围内，保持不变。
- [x] 评测照常跑通。

## 不做什么

- 多实例部署：运行日志放在进程内存里。
- 中断的任务自动续跑。
- 模型输出流中途断开后重新请求、降级成非流式（T-038）。
- 子检索（`SubAgentLoop`）的模型输出流式。
- 协同编辑服务（collab-server）的 WebSocket。

## 设计

### 接口

| 现在 | 改为 |
| --- | --- |
| `POST /api/ai/async/agent/execute`，返回 jobId | `POST /api/agent/tasks`，返回 SSE |
| `POST /api/ai/async/agent/tasks/{id}/continue`，以及同路径不带 async 的同步版本 | `POST /api/agent/tasks/{id}/continue`，返回 SSE；请求体是 `idempotencyKey`、`userInputs`、`approvedToolCallIds` |
| `POST /api/ai/agent/approvals/confirm`，以及带 async 的版本 | 删除。批准就是一种续接，并进上面那个接口 |
| `GET /api/ai/async/jobs/{jobId}` | 删除。结果用 `GET /api/agent/tasks/{id}` 查 |
| `/ws/agent`（STOMP） | 删除。刷新或换设备时用 `GET /api/agent/tasks/{id}/events`（SSE）接上 |

### 事件

- **格式**：`id: <runId>:<序号>`、`event: <类型>`、`data: <JSON>`。每次运行（开始或续接）生成一个 `runId`，序号从 1 开始递增。
- **类型**
  - 开始：`task_started`、`task_continued`，数据里带 taskId。
  - 过程：
    - `model_delta`：模型输出的一个分片，`{kind, text}`，`kind` 是 `reasoning`（推理）或 `text`（正文）。
    - `tool_call`：一个工具调用收完整、开始执行，`{toolCallId, toolName, arguments}`。
    - `step_tool`：一个工具调用执行完，`{toolCallId, toolName, status, message}`。需要用户批准或回答的调用不发，它们在 `task_waiting_user` 里。
    - `context_usage`：主循环每调一次模型发一次，`{tokens, window}`。见下面的「上下文用量」。
  - 结束：`task_finished`、`task_waiting_user`、`task_cancelled`，数据是完整的任务响应。
- **游标**：放在 `Last-Event-ID` 请求头里，或者查询参数 `after` 里。
  - 游标属于当前这次运行：只发游标之后的事件。
  - 没有游标，或者游标属于更早的运行：从当前运行的开头重放。
  - 任务已经停下：只发结束事件。
- 每 15 秒发一行注释当心跳；开头发 `retry: 2000`；响应头带 `X-Accel-Buffering: no`。

### 执行与接上

- POST 先同步做完检查、建好 checkpoint，再把这次运行交给线程池，然后返回流。线程池是 `ThreadPoolExecutor`，核心线程数等于最大线程数，取 `ai.agent.max-concurrent-tasks`（默认 4），队列无界。多出来的任务排队：流已经开着，只收到心跳，轮到时才开始跑。
- 开流之前出错，返回真实的状态码和带 `message` 的 JSON：
  - 400：参数错误
  - 401：未登录
  - 403：不是任务所属的用户
  - 404：任务不存在
  - 409：任务不在等待回答或批准，或者已经被另一次续接拿走
- 两个 POST 都带 `idempotencyKey`，checkpoint 记下启动当前这次运行的那个键。
  - 同一个键再来，就是重连：不再执行，按游标接上。
  - 键不同、而任务正在跑：返回 409。
- 运行日志（`TaskEventStream`，放在进程内存里）存当前这次运行发出的事件，以及正在收听的连接。接上时先补发，再登记。连接断开不影响任务。
- 启动时，把还处于运行中的任务标为失败，结束原因 `interrupted`。
- 同一个任务同一时间只有一次运行：开跑前要在运行表里占位，运行结束时先释放占位再发结束事件；续接时占不到位返回 409。

### 模型输出流式（T-037）

- `LlmClient.stream` 用流式调用模型，请求带 `stream_options.include_usage`（用量在最后一个分片里）。上下文压缩和子检索仍用非流式的 `complete`。
- 推理和正文每来一个分片就发一个 `model_delta`。分片也记进运行日志，接上时一起补发。
- 工具调用按 `index` 分片到达。下一个 `index` 开始，或者收到 `finish_reason` 为 `tool_calls`、`stop`，前一个调用就收完整了：先发 `tool_call`，再交给工具线程池执行，模型这时还在继续输出。
- 会话记录和 checkpoint 仍在一轮结束时写（[ADR-0010](../../04-adr/0010-record-round-at-end.md)）：等这一轮交出去的调用都执行完，回复和结果在一个事务里一起写。
- 一轮没有正常结束时：
  - 输出到了长度上限（`finish_reason=length`）：正在收的调用参数不完整，丢掉。前面收完整的照常执行、记录，接着下一轮；一个调用都没有就以 `output_truncated` 结束。
  - 流中途断开：一个调用都没收完整，按模型调用出错处理（`run_failed`），什么都不记；已经交出过调用，这些调用照常执行、记录，然后任务以 `model_stream_interrupted` 结束，会话里的消息链是完整的，下一条消息可以接着聊。断开的那一轮拿不到用量，记 0。
- 前端：
  - `model_delta` 接在同类的上一块后面；中间来过 `tool_call`，就新开一块，所以不需要单独的"一轮结束"事件。推理块颜色浅、可折叠。
  - 带工具调用的那一轮，正文和调用显示成答复上的步骤；最后一轮不带工具调用，它的正文就是答复，运行结束时从步骤里拿掉。
  - 刷新后按会话历史重建，历史接口返回每条回复的推理，规则和实时一致。

### 前端（T-051）

- 用 `@microsoft/fetch-event-source` 读流，每次连接都取当前的访问令牌，收到结束事件后断开。
- 页面加载时，如果会话的 `lastTaskId` 还在运行，就用 GET 接上。
- 删除 `asyncJob.js`、`agentProgress.js`、`@stomp/stompjs`，以及按任务原文认领 taskId 的那段逻辑；vite 和 nginx 去掉 `/ws`。

### 上下文用量（T-066）

- **量的是什么**：最近一次调模型时，接口返回的输入加输出 token，是实际用量，不是估算。也就是这一轮之后，会话的上下文大约有多大。`window` 是上下文窗口 `ai.agent.context-window-tokens`，目前全局一个值，按模型配置在 T-040。
- **后端**：
  - `ModelCaller` 每次调完模型，把这个数记进运行状态（随 checkpoint 保存），并推一个 `context_usage`；
  - 任务响应带 `contextTokens`、`contextWindow`；
  - 子 Agent 的调用不算，它的上下文是自己的。
- **前端**：聊天输入框上方显示"上下文 12.3k / 1M · 1%"。
  - 运行中按 `context_usage` 更新；
  - 打开会话时，用最后一个任务的响应（页面加载时本来就会取它，用来判断要不要接上进度流）；
  - 新会话不显示。

### 删除

- `agentservice/async`、`AsyncAIController`、`AiRabbitMQConfig`，以及 `MonolithRabbitMQConfig` 里的 AI 队列。
- `AgentWebSocketConfig`、`StompAuthInterceptor`、安全配置里对 `/ws/**` 的放行、依赖 `spring-boot-starter-websocket`。
- 进度事件旧的 `event` 包（按用户推送、带进度百分比），以及通用请求类 `AgentExecutionRequest`。新任务和续接各用一个请求类。
- 评测改为读 POST 返回的流，从结束事件里取结果。

## 风险与待定问题

- [ ] 重启时还在运行的任务会丢失，并被标为中断。现在重投也接不上，所以不算退步。
- [ ] 并发多了，429 会更常见，上限先取 4。

## 实施拆分

1. T-050 后端和评测（已完成）。
2. T-051 前端改用 `fetch-event-source`，页面加载时接上运行中的任务；vite、nginx 去掉 `/ws`；Docker 演练后上线（已完成）。
3. T-037 模型输出流式：见上面「模型输出流式」（已完成）。

## 验证方式

- 验收标准每条对应一个测试；另外单独测一下：边发事件边有连接接上时，不重复也不遗漏。
- 评测全量跑一遍，和改之前对比通过率。
- 手动验证：
  - 两个用户同时跑任务；
  - 断网几秒后恢复；
  - 任务跑到一半时刷新页面；
  - 关掉页面后任务照样跑完；
  - 流式输出时推理、正文和工具步骤逐步出现，工具在模型说完前开始执行；输出中途刷新，接上后补发已输出的部分；
  - Docker 演练。
- 上线后按 [F-17](F-17-deployment.md) 的检查表再过一遍。
