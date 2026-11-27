# 待办看板

> 下一个编号：T-054

## 🚧 进行中

- [ ] T-033 HTTPS：Let's Encrypt 的 IP 证书，compose 里常驻 certbot 签发和续期，nginx 按证书是否存在切换 HTTP/HTTPS（[spec F-17](../01-product/specs/F-17-deployment.md)、[ADR-0006](../04-adr/0006-https-ip-certificate.md)）。配置已写完，本地用自签证书验证过切换和续期后的重新加载，整套服务在 HTTPS 下演练通过；服务器上首次部署后证书签下来，web 245 秒后自动切到 HTTPS。还差：看到一次自动续期（约 3 天后，`docker compose logs certbot`）
- [ ] T-005 服务器初始化与首次部署：腾讯云轻量应用服务器 2 核 4G（上海），按 [spec F-17](../01-product/specs/F-17-deployment.md) 初始化并部署。已部署，`https://<服务器IP>` 可访问，不需要登录的公网检查全部通过（证书可信、h2、http 跳 https、内部端口不可达、接口文档和监控端点不对外、注册被拒、进度推送和协同经 wss 可达）；登录后两个标签页实时协同、Agent 联网搜索并改文档（进度实时显示，改动实时出现在另一个标签页并回存）、上传文件都通过。还差：服务器重启后自动恢复、线上让 Agent 读一次网页；下次部署前在服务器 `.env` 里加 `DEEPSEEK_API_KEY`（[ADR-0008](../04-adr/0008-openai-java-deepseek.md)），并在线上数据库执行 `ALTER TABLE agent_session_message ADD COLUMN reasoning MEDIUMTEXT DEFAULT NULL AFTER content`（T-049）
- [ ] T-051 任务进度改为 SSE 后上线（[spec F-08](../01-product/specs/F-08-task-execution-and-progress.md)）。前端已改：`fetch-event-source` 发 POST 读流，批准走 `/tasks/{id}/continue`，页面加载时用 GET 接上还在跑的任务；STOMP、job 轮询和 `/ws`（vite、nginx）已删。本地浏览器实测实时步骤、跑到一半刷新后接上、批准后接着跑；Docker 完整演练经 nginx 实测断线重发接上（序号连续不重复）、开流前的错误码、前端发消息。演练时发现 jar 启动不了：openai-java-core 有 36628 个文件，Spring Boot 3.2.0 的嵌套 jar 加载器处理不了超过 32767 个文件的 jar，已升到 3.2.12。还差：部署上线（先做 T-005 里部署前的两件事）
## ⏭️ 下一步

<!-- 已经想清楚、随时可以开工的事，按优先级排序 -->

- [ ] T-034 部署只上传有变化的部分：后端 jar 有 162 MB（依赖都打在里面，其中 openai-java-core 一个就 70 MB），从开发机上传约 65 KB/s，首次部署光上传就要 40 分钟。改成 Spring Boot 分层 jar，依赖层不变时不重复上传（F-17、ADR-0003）

- [ ] T-052 拒绝审批后同一会话里的下一条消息必失败：取消的任务留下了没有回应的 `tool_calls`，下一个任务重建消息链时原样带上，DeepSeek 返回 400（“assistant message with tool_calls must be followed by tool messages”；百炼不校验，所以以前没暴露）。评测 conv-08 第二步就是这样失败的（F-07、F-09）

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
- [ ] T-036 补两条退出路径（`ExitPolicy`、`StopReason`）：同一个调用（工具名 + 参数指纹）连续失败 3 次再被发出就结束；累计 token 超上限按预算用完收尾（F-07）
- [ ] T-038 模型调用出错的处理：重试由 openai-java 负责，这里定重试次数；不可重试的错误（401 认证失败、402 余额不足、422 参数错误）和输入超长分成各自的结束原因，不再都落进 `run_failed`；流式中途断开（SDK 不管这段）按指数退避加抖动重新请求，已收完整的调用记下后再请求，重试用完降级成非流式（F-07，[ADR-0008](../04-adr/0008-openai-java-deepseek.md)、[spec F-08](../01-product/specs/F-08-task-execution-and-progress.md)）
- [ ] T-039 工具调度：`AgentToolDefinition` 加只读标记，`ToolExecutor` 让只读调用并发、写调用按声明顺序串行；每次调用加超时（F-07）
- [ ] T-040 上下文窗口按模型配置（现在全局 100 万 token）；当前任务自己的工具结果也能压缩，不再直接 `context_exhausted`（F-07）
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
- 评测 edit-06 没配置审批：Agent 选用需要审批的 `delete_text` 时任务停在 action_required，直接判失败；选用 `replace_text` 时通过
- 主循环对照评审补充：`AgentState` 只有 `lastError`，没有重试次数和压缩记录

