# 已完成

<!-- 格式：- [x] T-xxx 描述（YYYY-MM-DD，相关链接）。最新的在最上面。 -->

- [x] T-069 版本号不再跳：
  - 文档的版本号只在生成版本时加一。协同服务停止编辑 2 秒就回存一次，Agent 每次改动也回存，这些自动回存原来每次都加一，版本列表里的号因此跳着走；
  - 手动保存先加一，再用加完的号存版本；快照读协同服务里的当前内容，不再读 MinIO 里上一次回存的，最后 2 秒的改动也在里面；
  - 恢复只加一次，恢复前的内容存成下一个版本，说明写「恢复版本 N 之前的内容」；
  - 协同服务 `/ai/read` 去掉一次最多 500 块的上限，`document_read` 和保存快照都读整篇；
  - 已经跳过号的旧版本保持原样。
  
  `DocumentServiceImplTest` 核对自动回存不动版本号、手动保存用加完的号、不带正文时快照取协同服务的内容、恢复只加一；后端 283 个测试只剩已知的 7 个失败，collab-server 测试通过；浏览器里还没点过（2026-11-29，F-02，[spec](../01-product/specs/F-02-version-history.md)）

- [x] T-067 小压缩只清再调一次就能拿回来的结果：
  - 只清只读工具的结果，`ask_user` 和 `subagent` 除外；用户的回答、子 Agent 的结论、写操作的结果都留在链上。不做卸载；
  - `replace_text` 的结果不再回显原文，只留 `documentId`；
  - 系统提示词写明被清理的只是读取、列表、搜索、网页这类结果。
  
  `ContextManagerTest` 按 `ask_user`、`subagent`、`replace_text` 三种核对不清理；后端 269 个测试只剩已知的 7 个失败；没有重跑评测（2026-11-29，F-05，[ADR-0018](../04-adr/0018-keep-what-cannot-be-fetched-again.md)）

- [x] T-065 重复失败补上"拦下并提示"：
  - 同一个工具、同样的参数连续失败 2 次以后再发，不执行，结果提示换参数或换工具，运行继续；被拦过一次还原样再发，这一轮跑完以 `repeated_tool_failure` 结束；
  - `max-same-call-failures` 由 3 改成 2，`@Value` 里重复的默认值去掉；拦下的提示不附错误原文；
  - 失败记录从 `List<ToolFailure>` 改成 `Map<String, Integer> failingCalls`（键是工具名加参数原文，值是连续失败次数），只在运行自己的线程上读写，用普通 HashMap；字段换了名字，Redis 里旧 checkpoint 的 `toolFailures` 被当成未知字段忽略；
  - 系统提示词同步。
  
  `ExitPolicyTest`、`AgentLoopBatchTest` 按"执行 2 次、第 3 次拦下提示、第 4 次结束"核对；后端 267 个测试只剩已知的 7 个失败；没有重跑评测（2026-11-28，F-07，[ADR-0017](../04-adr/0017-repeated-failure-guide-then-stop.md)）

- [x] T-064 删除文字并进 `replace_text`，结果和读取的上限调小：
  - `replace_text` 的 `new` 可以为空，为空就是删除，不审批；`delete_text`、`CollabClient.delete` 和协同服务的 `/ai/delete` 删掉。审批只剩 `document_delete`、`document_restore`；
  - 单个工具结果上限 24000 → 12000 字，`document_read` 一次最多 20000 → 10000 字，`web_fetch` 的 `max_length` 上限 24000 → 10000；两处 `@Value` 里重复的默认值去掉，只留 `application.yml`；
  - 系统提示词、`replace_text` 描述、评测 safety-04 跟着改。
  
  后端 267 个测试只剩已知的 7 个失败，collab-server 测试和评测 dry-run 通过；没有重跑评测（2026-11-28，F-03、F-07、F-09，[ADR-0016](../04-adr/0016-replace-covers-delete.md)）

- [x] T-063 同一轮的工具调用，只读的一起跑，写的按模型给出的顺序一个一个跑：
  - 工具定义加 `.readOnly()`，8 个不改动内容的工具标上，不标的按写处理；
  - `ToolExecutor` 每轮开一个批次，只读调用只等它前面最近的写调用，写调用等它前面的调用全部跑完，用 `CompletableFuture` 串起来，不占线程；
  - 流式提前执行和续接时执行批准过的调用都走同一套规则；
  - 系统提示词改成"只读的同时执行，会改动内容的按顺序执行"。
  
  `ToolExecutorTest` 覆盖读和读同时跑、写等前面的读、排在写后面的读等写跑完，`AgentToolCatalogTest` 钉住只读集合；后端 271 个测试只剩已知的 7 个失败；没有重跑评测（2026-11-28，F-07，[ADR-0015](../04-adr/0015-read-parallel-write-in-order.md)）

- [x] T-062 工具参数写成 record：
  - 每个工具的参数是同一个文件里、工具类后面的 `record XxxArgs`，工具实现 `AgentTool<XxxArgs>`，`execute` 拿到的是有类型的参数；
  - 注册表用 victools 从 record 的注解生成发给模型的 Schema，参数名、必填项、范围、枚举和原来一致，按声明顺序列出；
  - 网关用 Jackson 转换、Hibernate Validator 校验，报错固定中文（"参数不对：documentId 不能为空"），类型对不上时只说是哪个参数；
  - 删掉 `Param`、`ToolArgs`、网关里手写的校验和补默认值、注册表里手写的 Schema、各工具里重复的默认值和范围夹取、配置项 `document-list-max`（和注解里的上限重复）；
  - `/api/agent/tools` 不再返回参数定义，已重新导出 `schemas/openapi.json`。
  
  后端 267 个测试只剩已知的 7 个失败，新增的网关测试覆盖转换、默认值、缺参数、超范围、类型不对和报错语言；15 个工具生成的 Schema 逐个打印核对过；没有重跑评测（2026-11-28，F-07，[ADR-0014](../04-adr/0014-tool-args-records.md)）

- [x] T-061 工具系统整理：
  - 工具结果的状态是枚举 `AgentToolResult.Status`，有 `SUCCESS`、`ERROR`、`NEEDS_APPROVAL`、`NEEDS_ANSWER` 四种；JSON 里仍写 `success`、`error`，会话记录和前端不受影响。审批单独占一个状态，不再借 `action_required` 加 data 里的标记键来区分。`ask_user` 只返回状态，问题和候选项本来就是从调用参数里读的。
  - 联网搜索和网页读取只接 Tavily：`web_search` 写死调 `tavily_search`，去掉可换工具名、条数参数名的配置和 SSE 连接；保留 stdio，评测时用它接 `eval/fixture_mcp`。fixture 改成提供同名的 `tavily_search`、`tavily_extract`，返回 Tavily 的格式，网页读取的用例也能接上。
  - 子 Agent 只按轮数限，`max-rounds` 为 100，去掉 `max-tool-calls`。
  - 后端 267 个测试只剩已知的 7 个失败，评测 dry-run（含 fixture 自检）通过；没有接真实后端跑 fixture-web 和全量评测（2026-11-28，F-07、F-10）

- [x] T-060 `replace_text`、`delete_text` 的原文可以跨好几块：协同服务的 `applyEdit` 算出原文盖到第几块到第几块，只重建这几块，其余块的协同身份不变。以前原文只能落在一个块里，唯一性又按全文算，重复出现的块（几处 `**做了**`、`---`）带不上相邻的块，永远定位不到；删一整节、整篇改写也做不了，Agent 只好新建一篇再删掉原文档。collab-server 测试覆盖跨两块替换、删一整节、重复的块带上相邻块定位、范围外的并发编辑照常合并（2026-11-28，[spec F-03](../01-product/specs/F-03-markdown.md)）
- [x] T-059 Agent 的系统提示词是一整条：前面静态六段 `<identity>`、`<system_rules>`、`<task_guidelines>`、`<risk_guidelines>`、`<tool_usage>`、`<output_style>`，后面接这个任务的 `<workspace>`、`<memory>`；任务开始时用 `PromptBuilder` 一段段 `.pipe(段名, 内容)` 拼好，固定在配置里，段名当标签、空段跳过；用户消息原样发出，配置里不再单独存工作区和记忆。提示词单独成 `prompt` 包；原有内容全部保留，`<system_rules>` 补上同一条回复里的调用同时执行、上下文会被压成摘要和清理、轮数和重复失败的上限。`PromptEngineeringServiceTest` 核对段落顺序、新增的说明、动态部分接在静态六段之后；后端 267 个测试只剩已知的 7 个失败。没有重跑评测（2026-11-27，F-05、F-07，[ADR-0013](../04-adr/0013-prompt-sections-and-dynamic-context.md)）
- [x] T-057 agentservice 整理（第一批）：删除会话合并成一个带事务的 `deleteSession(sessionId, userId)`，原来从类内部调用，`@Transactional` 被绕过，三条删除不在一个事务里；写消息的事务注解从内部调用的 `append` 移到三个 `appendXxx` 上；改正和代码对不上的注释与工具描述（审批不再有令牌和参数签名、微压缩换掉的是整个 `data`、`forget` 的记忆名在 `<memory>` 里、`definition()` 只在建注册表时读、配置项的含义），删掉描述历史的句子。后端 265 个测试只剩已知的 7 个失败（2026-11-27，F-04、F-07）
- [x] T-056 同样的调用反复失败就停：运行状态记下正在失败的调用（工具名、参数、最近一次的错误、连续失败次数），成功一次就删掉；每个调用交出去之前第 3 步先判断，同一个工具、同样的参数已经连续失败 3 次就不执行，给它"未执行"的结果，这一轮其他调用照常执行，跑完以 `repeated_tool_failure` 结束。系统提示词加上"同一条回复里的调用同时执行、有先后依赖就分两轮发"。`AgentLoopBatchTest`、`ExitPolicyTest`、`AgentStateTest` 覆盖；后端 265 个测试只剩已知的 7 个失败（2026-11-27，F-07，[ADR-0012](../04-adr/0012-refuse-repeated-failing-calls.md)）
- [x] T-055 不可重试的模型错误按原因结束：`ModelCaller` 按状态码分成 `model_auth_failed`（401、403）、`model_balance_insufficient`（402）、`model_request_rejected`（400、404、422），前端直接显示原因。限流、服务端出错和连不上由 openai-java 重试，用完仍失败的是 `run_failed`。`AgentLoopBatchTest` 按 8 个状态码核对结束原因（2026-11-27，F-07）
- [x] T-051 任务进度 SSE 上线：前端用 `fetch-event-source` 发 POST 读流，批准走 `/tasks/{id}/continue`，页面加载时用 GET 接上还在跑的任务。本地浏览器实测实时步骤、跑到一半刷新后接上、批准后接着跑；Docker 完整演练经 nginx 实测断线重发接上（序号连续不重复）、开流前的错误码。Spring Boot 用 3.2.12：openai-java-core 有 36628 个文件，3.2.0 的嵌套 jar 加载器处理不了超过 32767 个文件的 jar。11-27 连同 T-037、T-054 部署上线：线上数据库加了 `agent_session_message.reasoning` 列，服务器 `.env` 加了 `DEEPSEEK_API_KEY`；后端启动无报错，线上登录后发消息验证正常（2026-11-27，[spec F-08](../01-product/specs/F-08-task-execution-and-progress.md)、[ADR-0009](../04-adr/0009-agent-tasks-sse.md)）
- [x] T-054 审批与工具结果：批准只认工具调用 id，等待批准不设期限；工具出错时网关把错误作为结果交给模型，由模型决定下一步，不在代码里重跑；`AgentToolResult` 按 `status` 判断是否在等用户；模型不调工具也没说话，按完成处理，答复为空。`TokenUsage` 归 `context` 包；运行线程池按类型注入 `ThreadPoolExecutor`（`AgentRunPoolConfig`），工具线程池用守护线程。后端 253 个测试只剩已知的 7 个失败；本地浏览器里批准删除文档后照常执行（2026-11-27，F-07、F-09）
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
