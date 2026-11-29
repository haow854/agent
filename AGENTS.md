# AGENTS.md

这是 AI 编程助手（Claude Code、Codex、Cursor 等）在本仓库工作的指南，人类开发者同样适用。

**docAgent**：AI Agent 与人在同一份实时协同文档里协作的文档应用。产品细节见 [docs/01-product/](docs/01-product/README.md)。

## 开工前必读

1. [docs/02-todos/backlog.md](docs/02-todos/backlog.md)：现在在做什么、下一步是什么
2. 最近一篇 [docs/03-journal/](docs/03-journal/README.md)：上次做到哪、留下了什么
3. 与本次任务相关的 spec（`docs/01-product/specs/`）、ADR（`docs/04-adr/`）和复盘（`docs/05-postmortems/`）
4. 拿不准产品方向时读 [docs/01-product/README.md](docs/01-product/README.md)，尤其是「设计原则」和「非目标」

## docs/ 知识库归属

`docs/` 是本项目的本地 LLM Wiki，由人和 AI 共同维护。编号前缀就是阅读顺序，每个目录只管一类事，目录内的 README 是索引和规则：

| 目录 | 归属（管什么） | 什么时候写 |
| --- | --- | --- |
| [docs/README.md](docs/README.md) | 知识库入口：会话流程、编号与命名约定、何时写 spec / ADR / 复盘 | 流程本身变化时 |
| [docs/01-product/](docs/01-product/README.md) | 产品定位、目标用户、设计原则、非目标；`features.md` 功能地图（`F-xx`）；`specs/` 单个功能设计（`F-xx-<slug>.md`） | 功能新增、砍掉或状态变化；较大功能动手前写 spec |
| [docs/02-todos/](docs/02-todos/README.md) | `backlog.md` 待办看板（`T-xxx`）；`done.md` 已完成归档 | 每次会话开始和结束 |
| [docs/03-journal/](docs/03-journal/README.md) | 开发日志，每次会话一篇（`YYYY-MM-DD-<slug>.md`） | 每次会话结束 |
| [docs/04-adr/](docs/04-adr/README.md) | 架构决策记录（`ADR-xxxx`），记录每个功能演进中的取舍，含索引 | 做出有取舍的决定时 |
| [docs/05-postmortems/](docs/05-postmortems/README.md) | 复盘：故障、难缠的 bug、AI 改坏东西导致的返工 | 出问题之后 |

硬规则：

- 跨模块、改接口或表结构、一次会话做不完的功能，**先写 spec，确认后再写代码**
- 已采纳的 ADR、写完的日志和复盘不改正文；要推翻 ADR 就新写一个并标注「取代 ADR-xxxx」
- 编号只增不复用，下一个可用编号写在 `features.md`、`backlog.md` 和 `04-adr/README.md` 顶部
- 没验证过的事不标「已完成」
- 复盘的行动项如果是约定，要写回本文件的「代码惯例」

## 仓库结构

| 目录 | 内容 | 技术栈 |
| --- | --- | --- |
| `web/` | 前端：对话、文档管理、编辑器 | Vue 3、Vite 4、Element Plus、TipTap |
| `api/` | 后端单体：账号、文档、文件、Agent 执行、AIOps | Java 17、Spring Boot 3.2、MyBatis-Plus、openai-java |
| `collab-server/` | 实时协同服务，Agent 通过它读写 Y.Doc | Node.js、Hocuspocus、Yjs |
| `schemas/` | 前后端共享的 OpenAPI 定义，由后端生成 | springdoc |
| `eval/` | 黑盒评测：文档操作、多轮对话、工具调用 | Python |
| `deploy/` | 单机 compose、构建与部署脚本（各服务的 Dockerfile 在各自目录） | Docker Compose、nginx |
| `docs/` | Vibe Coding 知识库 | Markdown |

后端包结构（`api/src/main/java/com/javaee/`）：`agentservice`、`documentservice`、`fileservice`、`user`、`aiops`、`common`（公共模型与工具类）、`config`（安全与消息队列）。

`agentservice` 按 Agent 的组成分包：`agentloop`（主循环和五步）、`context`（上下文：消息、工具定义、组装与压缩）、`prompt`（提示词：系统提示词、任务第一条消息里的动态段、压缩和收尾指令）、`llm`（调模型）、`tool`（工具）、`memory`（长期记忆）、`session`（会话记录的存储）、`task`（任务的生命周期、checkpoint 和进度流）。

## 本地开发

依赖服务：MySQL 8、Redis 7、RabbitMQ 4、MinIO。
配置：把 `.env.example` 复制为**仓库根目录**的 `.env` 并填写。后端从 `.env` 或 `../.env` 加载，所以从仓库根目录或 `api/` 启动都能读到。

| 模块 | 启动 | 测试 / 检查 |
| --- | --- | --- |
| api | `cd api && ./mvnw spring-boot:run`（端口 8080） | `cd api && ./mvnw test` |
| web | `cd web && npm install && npm run dev`（端口 5173，`/api` 代理到 8080，`/collab` 代理到 1234） | `cd web && npm run build` |
| collab-server | `cd collab-server && npm install && npm start`（端口 1234） | `cd collab-server && npm test` |
| eval | 后端运行在 8080 时：`cd eval && python -m harness.runner` | `cd eval && python -m harness.runner --dry-run` |
| schemas | 后端运行时导出，见 [schemas/README.md](schemas/README.md) | |

完整环境（与线上相同的容器编排，访问 `http://localhost`）：

```bash
./deploy/build.sh && docker compose --env-file .env -f deploy/docker-compose.yml up -d --build
```

部署到服务器：`DOCAGENT_HOST=ubuntu@<服务器IP> ./deploy/deploy.sh`。服务器初始化和配置见 [spec F-17](docs/01-product/specs/F-17-deployment.md)。

## 代码惯例

后端：

- 按业务域分包，公共代码放 `common`
- Controller 返回值用 `common/model/Result` 包装。例外：`FileMetadataController` 返回 `ResponseEntity`；`TaskStreamController` 返回 SSE，开流前的错误返回真实状态码（客户端靠状态码决定是否重连）
- 新增 Agent 工具：在 `agentservice/tool/` 新建 `XxxTool`，实现 `AgentTool<XxxArgs>` 并加 `@Component`，`AgentToolRegistry` 会自动发现；参数写成同一个文件里、工具类后面的 `record XxxArgs`，字段描述用 `@JsonPropertyDescription`，必填和范围用 `@NotBlank`、`@Min` 这类校验注解，发给模型的 Schema 和网关的校验都从它来（[ADR-0014](docs/04-adr/0014-tool-args-records.md)）；不改动任何内容的工具在定义上加 `.readOnly()`，同一轮里和其他只读调用一起跑，不标的按写排队（[ADR-0015](docs/04-adr/0015-read-parallel-write-in-order.md)）；同时补对应的 `*ToolTest`
- Agent 主循环 `AgentLoop` 只做循环控制（调用顺序、checkpoint、结束），每一步的逻辑放在那一步的类里，不往 `AgentLoop` 里加；新的结束原因加进 `StopReason`（[ADR-0007](docs/04-adr/0007-agent-loop-five-steps.md)）
- 会真实调用模型的测试必须加 `@EnabledIfEnvironmentVariable(named = "RUN_LIVE_MODEL_TESTS", matches = "true")`，默认不跑，因为会产生费用
- 文件服务的存储桶和权限取自当前请求的用户（`FileStorageConfig.getBucketName()`）。Agent 在后台线程里执行时没有这个用户，替别人操作时桶也不对，这两种情况要按文件元数据定位文件（如 `FileService.deleteStored`）
- 一次性的数据清理先试运行看清数量，执行后按存储逐类复扫，确认真的删掉了
- 表结构改动写进 `api/mysql-schema.sql`；已部署的数据库不会自动更新，要在线上手动执行对应的变更语句

前端：

- 后端请求统一走 `web/src/api/*.js`，底层是 `web/src/utils/request.js`（baseURL 为 `/api`）
- 页面放 `views/`，可复用的状态逻辑放 `composables/`

跨模块（最容易漏）：

- **TipTap 扩展两处同步**：`web/src/editor/DocEditor.vue` 和 `collab-server/extensions.js` 的扩展列表要一致，Markdown 的读写规则由扩展自带。漏一处，Agent 读写文档时会丢内容
- **调协同服务的写接口时不能拿着文档行的事务**：`/ai/*` 写完会当场回存，回存要更新同一行文档记录，持锁调用会互相等到超时。先调协同服务，元数据的事务放在之后（见 `DocumentServiceImpl.restoreVersion`）
- **调 Spring 接口看 `Result.code`**：业务错误（无权访问、文档不存在）返回的是 HTTP 200 加 `code`，只看 HTTP 状态会把失败当成功
- **改后端接口后**：重新导出 `schemas/openapi.json`，并同步修改 `web/src/api/`
- **`COLLAB_AI_SECRET`** 在 api 和 collab-server 两侧必须一致，否则 Agent 读写文档一律 403

配置与安全：

- `.env` 里暂时没有值的键要**注释掉，不要留空**：空串会覆盖 `application.yml` 里的默认值
- 系统环境变量优先于 `.env`：本机设了同名的系统环境变量（比如旧的 `DASHSCOPE_API_KEY`），改 `.env` 不起作用。模型调用报 401 时先查这个
- 不提交 `.env` 和任何密钥；新增配置项时同步写进 `.env.example`
- 部署时后端容器通过 `env_file` 读取整份 `.env`，新增配置项不用改 compose；只有容器内外取值不同的项（服务地址、路径）才写进 `deploy/docker-compose.yml`

## 已知问题

- `./mvnw test` 目前有 7 个用例失败：`MonolithSecurityConfigTest`（5 个）和 `DocumentEndpointAuthenticationTest`（2 个）期望 403，实际返回 401。重组目录前就存在，见 T-012。判断改动是否引入回归时，以这 7 个之外的结果为准。

## 完成一项任务前

- 跑受影响模块的测试或构建（见「本地开发」表）
- 更新 `docs/02-todos/`；功能状态变化时更新 `docs/01-product/features.md`；做了取舍就写 ADR
- 会话结束时在 `docs/03-journal/` 新建一篇日志，并加入其 README 索引
- 出了故障或返工，在 `docs/05-postmortems/` 写复盘
