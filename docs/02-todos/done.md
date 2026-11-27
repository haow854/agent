# 已完成

<!-- 格式：- [x] T-xxx 描述（YYYY-MM-DD，相关链接）。最新的在最上面。 -->

- [x] T-037 模型输出流式：`LlmClient.stream` 流式调用模型，推理和正文每来一个分片就推 `model_delta`；工具调用一收完整就推 `tool_call` 并交给工具线程池执行，不等模型说完，不分读写；会话记录仍在一轮结束时写。流中途断开时已交出的调用照常执行、记下，任务以 `model_stream_interrupted` 结束；到了长度上限时正在收的调用丢掉。去掉 `step_model`、`step_subagent`；历史接口返回推理，前端实时和刷新后显示一致（推理块可折叠，最后一轮的正文只作为答复显示）。`LlmClientTest` 用抓下来的 DeepSeek 真实流回放正常结束、调用提前交出、中途断开、截断。后端 258 个测试只剩已知的 7 个失败；浏览器里验证了工具在模型说完前开始执行、输出中途刷新后补发；全量评测（smoke + conv，43 个）通过率 0.93，失败的仍是 edit-08、paper-02、conv-08（2026-11-20，F-08，[ADR-0011](../04-adr/0011-stream-and-start-tools-early.md)）
- [x] T-053 执行流程去掉为断点续跑准备的部分：模型回复和这一轮的工具结果在一轮结束时由 `StateUpdater` 在一个事务里一起写；删掉阶段（等模型、等工具）和每步提交，checkpoint 每轮提交一次；从暂停处续接单独一条路径，审批授权只在这里用；删掉消息链重建时的重放去重、工具的幂等键和按调用推导文档 id。另外每个工具调用执行完就推 `step_tool`，输出被长度截断（`finish_reason=length`）时以 `output_truncated` 结束。后端测试只剩已知的 7 个失败；全量评测（smoke + conv，43 个）通过率 0.93，失败的仍是 edit-08、paper-02、conv-08。conv-08 以前在第二条消息里把第一条被拒绝的两个删除又执行了，现在不会，只剩 T-052 的 400（2026-11-18，F-07、[ADR-0010](../04-adr/0010-record-round-at-end.md)）
- [x] T-050 Agent 任务不再经过 RabbitMQ：发消息的 POST（新任务、续接；批准并入续接）直接返回 SSE，运行在进程内的线程池（`ThreadPoolExecutor`）里，同时最多跑 4 个、多出来的排队，不再是所有用户串成一队（T-016）。运行日志加 `Last-Event-ID` 游标：同一个幂等键再 POST、或 `GET /tasks/{id}/events`，都从断开处接上。开流前的错误返回真实状态码。启动时把还在运行的任务标为中断；暂停时交还租约，同一个暂停的任务不会被两次续接同时拿到。删除 job 接口、STOMP 和进度推送的 WebSocket；文件服务的 RabbitMQ 保留。评测改为读流。后端全部测试通过（已知的 7 个除外）；本地实测新任务、断线后重发和 GET 接上（序号连续、不重复）、两个任务同时跑、重启后任务标为中断、审批和回答的 4 个评测任务通过；smoke + conv 全量 43 个任务通过率 0.93，未过的 3 个与 11-14 的基线相同（edit-08、paper-02、conv-08）。SSE 结束时 Spring 的异步再派发不带令牌，安全配置对 ASYNC 派发放行，否则每个流结束都报一次 Access Denied。前端要等 T-051（2026-11-17，[spec F-08](../01-product/specs/F-08-task-execution-and-progress.md)、[ADR-0009](../04-adr/0009-agent-tasks-sse.md)）
- [x] T-049 推理内容回传：DeepSeek 的文档要求带工具的请求传回之前每一轮的 `reasoning_content`。会话记录 `agent_session_message` 加 `reasoning` 列，`ContextManager` 重建消息链时带上，`LlmClient` 放回助手消息。`LlmClientTest` 核对请求里带了推理内容，`LlmClientLiveTest` 在 DeepSeek 和 Qwen 上带着推理内容跑通工具往返；本地后端分别用两个模型跑通调 `document_list` 的任务，推理内容存进了会话记录。后端全部测试通过（已知的 7 个除外）。线上数据库要手动加这一列（2026-11-17，F-07，[ADR-0008](../04-adr/0008-openai-java-deepseek.md)）
- [x] T-048 删掉 `agentservice/internal`：工具执行前的权限检查拦不下任何调用（任务的主人在开跑和续接时已校验，“危险工具”名单里的 `file_version_switch` 不存在，审批由 `AgentToolGateway.approvalChallenge` 负责），审计和告警只各打一行日志，告警那行和 `AlertService` 自己的日志重复。后端全部测试通过（已知的 7 个除外）（2026-11-17，F-07、F-15）
- [x] T-047 上下文单独成 `context` 包：消息类型、`ModelToolDefinition`、`PromptEngineeringService`、`ContextManager`、`AutoCompactor`；`session` 只管会话记录的存储，`llm` 只管调模型。后端全部测试通过（已知的 7 个除外）（2026-11-17，F-05、F-07）
- [x] T-046 `LlmClient` 只剩 `complete(model, messages, tools)`：摘要也直接调它；模型列表由 `AIController` 读配置，“配了 key 才可用”只在 `ModelConfig.available()`；用量缺失直接报错；`TokenUsage` 去掉没人读的 `modelCalls`（轮次由 `Budget.iterationsUsed` 计）。子 Agent 一批工具调用全部回应、下一轮开头再查预算，不再需要关掉并行调用。后端全部测试通过（已知的 7 个除外），DeepSeek 和 Qwen 的真实工具往返通过（2026-11-17，F-07、F-10）
- [x] T-044 可选模型改为 DeepSeek（`deepseek-flash`，直连）、Qwen（`qwen3.8-max`，百炼）、GPT（`gpt-6-luna`）。`application.yml` 的 `ai.models` 是唯一的模型清单，键就是发给厂商的模型名，配了 key 才可用；默认模型只在 `ai.agent.default-model` 写一处；`LlmClient` 启动时为有 key 的模型建好客户端。真实接口上 DeepSeek 和 Qwen 都跑通了工具往返，本地后端用 Qwen 跑通一个调 `document_list` 的任务；`gpt-6-luna` 的模型名没有核实过（本地没有 OpenAI 的 key）（2026-11-17，F-07）
- [x] T-043 模型调用改用 openai-java（4.98.0）直连 DeepSeek 的 `deepseek-flash`，移除 Spring AI；消息链用 `llm` 包自己的消息类型，助手消息带推理内容，推理内容随 `step_model` 进度事件推给前端。`LlmClientTest` 用本地服务器回放 DeepSeek 的真实返回，核对发出的请求、读到的推理内容和缓存命中、429 重试、401 不重试；`LlmClientLiveTest` 对真实接口跑通一次工具往返；本地后端启动后跑通一个调 `document_list` 的任务。后端全部测试通过（已知的 7 个除外）。线上部署前要在服务器 `.env` 里加 `DEEPSEEK_API_KEY`（2026-11-17，F-07，[ADR-0008](../04-adr/0008-openai-java-deepseek.md)）
- [x] T-042 任务的生命周期归 `task` 包：`AgentTaskService` 管建任务、续接、取消、查询、删除和按任务鉴权，执行交给 `AgentLoop`；`AgentTaskResponseAssembler` 同在 `task` 包，`agentloop` 只放主循环和五步；工具列表由 `AgentController` 直接读 `AgentToolRegistry`。后端全部测试通过（已知的 7 个除外）（2026-11-17，F-07）

- [x] T-035 Agent 主循环按五步拆分：`AgentLoop` 只做循环控制，五步由 `ContextManager.prepare`、`ModelCaller`、`ExitPolicy`、`ToolExecutor`、`StateUpdater` 负责，结束原因集中到 `StopReason`。行为不变：原有 8 个循环测试和全部后端测试通过（已知的 7 个除外），本地后端启动正常（2026-11-15，[ADR-0007](../04-adr/0007-agent-loop-five-steps.md)）

- [x] T-020 删掉走不到的文件解析：导入只接受 docx、txt、md、html，图片 OCR、PDF、`.doc`、XML 的解析分支一并删除；去掉 tess4j、poi-scratchpad 和没人用的 flexmark-all，pdfbox 只留给评测脚手架；api 镜像不再装 Tesseract。jar 从 146 MB 降到 107 MB（2026-11-15，F-13、F-17）

- [x] T-032 上线前安全修复（含 T-001），已在本地实测：进度推送只认访问令牌、只推给任务所属的用户；查别人只返回 id 和用户名；令牌区分访问和刷新；网页读取改用 Tavily 的 `tavily_extract`；只有所有者能删文档；去掉跨域配置；线上由后端拒绝注册，演示账号在 MySQL 初始化时写入（2026-11-14，[ADR-0005](../04-adr/0005-web-fetch-via-tavily.md)、[spec F-17](../01-product/specs/F-17-deployment.md)）
- [x] T-021 网页读取不再启动 MCP 子进程（改用 Tavily 的 `tavily_extract`），子进程启动失败后反复重试、刷错误日志的问题随之消失（2026-11-14，[ADR-0005](../04-adr/0005-web-fetch-via-tavily.md)）
- [x] T-006 部署配置在本地用 Docker 完整演练：7 个服务一起运行，按 spec F-17 的验收标准逐项验证（2026-11-14，[spec F-17](../01-product/specs/F-17-deployment.md)）
- [x] T-018 前端在访问令牌到期前自动刷新，请求遇到 401 先刷新再重试，刷新令牌也失效才退出登录；协同连接同步新令牌，回存不再因令牌过期失败（2026-11-14，F-14）
- [x] T-031 去掉每个用户每小时 20 个 Agent 任务的上限（2026-11-14）
- [x] T-030 前端显示 Agent 的提问（ask_user）：问题卡片带候选项，回答交回原任务继续执行；等待回答时输入框里的话当作回答，刷新后问题仍在（2026-11-14，F-09）
- [x] T-029 Agent 系统提示词按平台功能和使用场景重写：平台介绍、何时提问、编辑与删除规则、不可信内容、记忆规则，工作区加当前日期（2026-11-14，F-07）
- [x] T-028 版本正文存到 MinIO，数据库只存版本元数据；本地已有的 44 个版本已迁移（2026-11-14，[spec F-02](../01-product/specs/F-02-version-history.md)）
- [x] T-026 删除文档改为永久删除，并清理以前软删除留下的文档、文件和存储对象（2026-11-14）
- [x] T-015 版本恢复经协同服务替换正文，打开着的编辑器即时看到，回存不再覆盖恢复结果（2026-11-14，F-02）

- [x] T-025 已有文档在加载时按新的解析规则处理（2026-11-13，[spec F-03 Markdown](../01-product/specs/F-03-markdown.md)）
- [x] T-024 docx 和 html 导入：保留标题级别、转换表格、允许嵌套标记（2026-11-13，spec F-03 Markdown）
- [x] T-023 collab-server 用 `@tiptap/markdown` 实现编解码（2026-11-13，spec F-03 Markdown、[ADR-0004](../04-adr/0004-markdown-escaping.md)）
- [x] T-022 TipTap 升到 3.33，加入表格、任务列表、六级标题，编辑器改为连续页面（2026-11-13，spec F-03 Markdown）

- [x] T-007 导出 OpenAPI 定义到 `schemas/openapi.json`（2026-11-11）
- [x] T-004 建立 docs/ 知识库、AGENTS.md、CLAUDE.md（2026-11-11，[ADR-0001](../04-adr/0001-docs-driven-vibecoding.md)）
- [x] T-003 仓库升级为 monorepo：`web/`、`api/`、`collab-server/`、`schemas/`、`eval/`、`deploy/`（2026-11-11，[ADR-0002](../04-adr/0002-monorepo-layout.md)）
