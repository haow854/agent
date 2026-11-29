# 待办看板

> 下一个编号：T-070

## 🚧 进行中

- [ ] T-033 HTTPS：Let's Encrypt 的 IP 证书，compose 里常驻 certbot 签发和续期，nginx 按证书是否存在切换 HTTP/HTTPS（[spec F-17](../01-product/specs/F-17-deployment.md)、[ADR-0006](../04-adr/0006-https-ip-certificate.md)）。配置已写完，本地用自签证书验证过切换和续期后的重新加载，整套服务在 HTTPS 下演练通过；服务器上首次部署后证书签下来，web 245 秒后自动切到 HTTPS。还差：看到一次自动续期（约 3 天后，`docker compose logs certbot`）
- [ ] T-005 服务器初始化与首次部署：腾讯云轻量应用服务器 2 核 4G（上海），按 [spec F-17](../01-product/specs/F-17-deployment.md) 初始化并部署。已部署，`https://<服务器IP>` 可访问，不需要登录的公网检查全部通过（证书可信、h2、http 跳 https、内部端口不可达、接口文档和监控端点不对外、注册被拒、进度推送和协同经 wss 可达）；登录后两个标签页实时协同、Agent 联网搜索并改文档（进度实时显示，改动实时出现在另一个标签页并回存）、上传文件都通过。还差：服务器重启后自动恢复、线上让 Agent 读一次网页

- [ ] T-068 会话记录就是存下来的消息数组（[spec F-05](../01-product/specs/F-05-context.md)、[ADR-0019](../04-adr/0019-session-stores-what-is-sent.md)）。
  - 已完成：
    - 用户离开一天后回来、或上下文到 90% 时做一次小压缩（`MicroCompactor`），长工具结果（`data` 超过 300 字）按轮分三档写回表里，原文进新列 `archived_content`；
    - 压不到 80% 再大压缩，放不下了才 `context_exhausted`；
    - 新工具 `tool_result_read` 读回原文；
    - 拼数组不再现场推算；
    - 后端测试只剩已知的 7 个失败；
    - 本地库已加列。
  - 还差：
    - 线上库执行 `ALTER TABLE agent_session_message ADD COLUMN archived_content MEDIUMTEXT DEFAULT NULL AFTER content`（部署前）；
    - 浏览器里看一次压缩后的历史显示；
    - 跑评测。（F-05）

## ⏭️ 下一步

<!-- 已经想清楚、随时可以开工的事，按优先级排序 -->

- [ ] T-066 聊天输入框上方显示上下文用量："上下文 12.3k / 1M · 1%"，数是最近一次调模型的实际输入加输出 token。新增 SSE 事件 `context_usage`，任务响应加 `contextTokens`、`contextWindow`，刷新后用最后一个任务的响应显示。设计见 [spec F-08](../01-product/specs/F-08-task-execution-and-progress.md)「上下文用量」，待确认后开工（F-05、F-08）

- [ ] T-058 agentservice 整理（第二批）：删掉没人读的数据和字段（返回里从不赋值或恒定的 `currentStatus`、`retryAfterMs`、`requiresApproval`、`durationMs`、`message`；`AgentToolResult` 的计时字段、`lastError`、`Session.lastMessageId`）；同一个配置值在字段初始值、`@Value` 默认值、`application.yml` 三处且不一致的（`CheckpointStore` 7/3 等）只留一处；去掉不可能触发的判空；`AgentState.finish` 只留一个版本。删返回字段要重新导出 `schemas/openapi.json` 并核对前端（F-07、F-08）

- [ ] T-034 部署只上传有变化的部分：后端 jar 有 170 MB（依赖都打在里面，其中 openai-java-core 一个就 74 MB），从开发机上传只有 50–80 KB/s，开多路并行也快不了多少；11-27 那次部署光传 jar 就花了 35 分钟。改成 Spring Boot 分层 jar，依赖层不变时不重复上传。上传先放到服务器上的临时目录，传完整再替换部署目录：`deploy.sh` 现在先删 `api`、`web` 等目录再上传，传到一半断开，服务器上只剩半套文件（F-17、ADR-0003）

- [ ] T-052 审批没被批准时，同一会话里的下一条消息必失败：拒绝审批、或者不批不拒直接发新消息，待审批的调用都没有结果，下一个任务重建消息链时原样带上，DeepSeek 返回 400（“assistant message with tool_calls must be followed by tool messages”；百炼不校验，所以以前没暴露）。评测 conv-08 第二步就是这样失败的。修法：等待期间不写；拒绝时给待审批的调用写"用户拒绝，未执行"；新任务开始前看会话最后一条助手消息里有没有没结果的调用（不看 checkpoint，它会过期），有就写"用户没有处理，改发了新消息，未执行"并把旧任务标成取消；前端的旧审批卡片随之作废（F-07、F-09）

- [ ] T-017 取消任务：前端没有取消入口；取消后对话一直显示 Working；取消只在主循环下一轮生效，已派出的子 Agent 会继续跑完（F-09、F-10）
- [ ] T-019 AIOps 页面：指标表直接显示原始 JSON；普通用户打开页面会弹「仅管理员可访问」（F-15）
- [ ] T-008 补齐 01-product/README.md 的目标用户、设计原则、非目标（需要本人确认产品方向）
- [ ] T-012 修复 7 个安全相关测试：`MonolithSecurityConfigTest`、`DocumentEndpointAuthenticationTest` 期望 403 实际 401。先确认哪个是对的：未登录返回 401 更符合语义，可能该改测试而不是改代码
- [ ] T-002 Swagger 按 profile 开关，生产环境默认关闭（见 `MonolithSecurityConfig.java` 中的 TODO）

## 🗂️ 待排期

<!-- 想做但还没排上，或还需要先写 spec 的事 -->

- [ ] T-009 前端接入评论与批注（F-12，跨前后端，需先写 spec）
- [ ] T-010 补录既有架构决策：ReAct 执行模型、RabbitMQ 异步任务、Agent 通过协同服务编辑文档、存储分层（MySQL / Redis / MinIO）
- [ ] T-011 发布版本：在 GitHub 上打 tag（如 `v1.0.0`），附带部署说明或打包产物
- [ ] T-013 CI 构建镜像：GitHub Actions 构建镜像并推送到镜像仓库，服务器只拉镜像部署，线上版本对应到提交（ADR-0003）
- [ ] T-014 监控：Prometheus + Grafana 采集后端指标。需要先解决 `/actuator/prometheus` 的访问鉴权，且 4G 机器内存不够
- [ ] T-036 熔断补全（`ExitPolicy`、`StopReason`）：累计 token 或按价格表算的花费超上限，按预算用完收尾；循环检测，先定怎么判断"无进展"（同一调用拿到同样的结果，或者两次之间没有写操作），再覆盖重复的成功调用和乒乓，分级响应照重复失败的做法：先拦下提示，被拦过还来再结束（F-07，[ADR-0017](../04-adr/0017-repeated-failure-guide-then-stop.md)）
- [ ] T-038 模型调用出错的处理：重试由 openai-java 负责，这里定重试次数；流式中途断开（SDK 不管这段）按指数退避加抖动重新请求，已收完整的调用记下后再请求，重试用完降级成非流式（F-07，[ADR-0008](../04-adr/0008-openai-java-deepseek.md)、[spec F-08](../01-product/specs/F-08-task-execution-and-progress.md)）
- [ ] T-039 工具调用超时：收结果的 `future.get()` 不带超时。MCP 调用已有 20 秒超时，协同服务的 HTTP 调用也配了超时，真正可能跑很久的是子 Agent（最多 100 轮），先定它要不要限总时长（F-07、F-10）
- [ ] T-040 上下文窗口按模型配置（现在全局 100 万 token）；当前任务自己的工具结果也能压缩，不再直接 `context_exhausted`。估算算上工具定义（线上第一轮估 1822、实际 3965，差的就是工具定义），并以上一轮接口返回的实际输入 token 为基数，只估新增的部分。估算和窗口都对了，发出去的请求就不会因为超长被模型拒绝；真被拒绝了是 `model_request_rejected`（F-05、F-07）
- [ ] T-041 `SubAgentLoop` 按主循环的五步对齐（F-10）
- [ ] T-045 用户自己设置 API key，再从模型里选（需先写 spec）。key 要按用户加密存储、接口里不返回明文。如果要接 Claude：它走 Anthropic 自己的协议，要第二套客户端；思考块要原样回传，会话记录得存下来；收尾那一轮去掉工具、压缩改写历史都会让之前的思考块失效（F-07）
- [ ] T-027 `FileServiceImpl.delete` 找不到元数据时按扩展名猜文件名去删，删不到也返回成功；去掉这个兜底，如实报错（F-13，[复盘](../05-postmortems/2026-11-14-purge-missed-original-files.md)）

## 📥 收件箱

<!-- 随手记的想法、发现的问题，未经整理 -->

- 文档里插入的图片显示不出来：图片地址 `/api/files/preview/<id>` 要求登录，浏览器加载 `<img>` 不带令牌，返回 401
- 文档侧栏和挂载文档的聊天提示仅操作当前文档，但前端未传 `workspace`，请求实际默认 `all`；核对预期后同步作用域参数与界面文案
- 前端主包 1.2 MB、编辑器包 540 KB（`npm run build` 有体积警告），可考虑拆包
- 编辑器左侧字数统计在输入时不更新
- 部分早期文档的正文丢了换行，Markdown 符号连成一行显示：
  - 团建活动方案、年终总结写作指南：版本 1 存有完整原文，可以用版本恢复
  - bert、llama2、chinchilla、test.docx：版本 1 就只有一行，数据里找不回结构
- 文档里插入的图片不随文档删除（同一张图片可能被复制进了别的文档），没有文档引用的图片会一直留在存储里
- 请求参数缺失或 JSON 格式错误时返回 500，应为 400
- 评测 conv-08（deepseek-v4.1-flash-1017）：Agent 删了两篇文档，其中一篇不该删；评测 create-04 检查时任务还在 running，没生成文档
- 主循环对照评审补充：`AgentState` 只有 `lastError`，没有重试次数和压缩记录
- Agent 改文档不建版本：经协同服务回存时带 `autosave: true`，改坏了只能回到用户上一次手动保存的版本。`replace_text` 一次就能改掉或删掉一整节，而文本改动不审批（ADR-0016），这是唯一的找回办法
- 断点续跑留下的残留：`FileService.store` 带 `fileId` 的重载没有调用方传 fileId；`DocumentServiceImpl.delete` 文档不存在时直接返回，`document_delete` 对写错的 id 也报"已永久删除"

