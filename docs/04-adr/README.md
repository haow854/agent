# 04 · 决策记录（ADR）

> 下一个编号：0014

每个有取舍的决定一个文件，用 [_template.md](_template.md) 新建，文件名 `NNNN-短标题.md`，编号递增。

决策一旦「已采纳」就不再修改正文；想推翻它，就写一个新的 ADR，并把旧的状态改成「已被 ADR-xxxx 取代」。

## 索引

| 编号 | 标题 | 状态 | 日期 |
| --- | --- | --- | --- |
| [ADR-0001](0001-docs-driven-vibecoding.md) | 用 docs/ 管理 Vibe Coding 的产品设计与决策 | 已采纳 | 2026-11-11 |
| [ADR-0002](0002-monorepo-layout.md) | 仓库按 monorepo 组织，前后端与接口定义分目录 | 已采纳 | 2026-11-11 |
| [ADR-0003](0003-single-host-compose.md) | 单机 Docker Compose 部署，构建产物在开发机生成 | 已采纳 | 2026-11-12 |
| [ADR-0004](0004-markdown-escaping.md) | Markdown 写法使用 TipTap 的默认转义 | 已采纳 | 2026-11-13 |
| [ADR-0005](0005-web-fetch-via-tavily.md) | 网页读取由 Tavily 的 tavily_extract 下载网页 | 已采纳 | 2026-11-14 |
| [ADR-0006](0006-https-ip-certificate.md) | HTTPS 先用 Let's Encrypt 的 IP 证书 | 已采纳 | 2026-11-14 |
| [ADR-0007](0007-agent-loop-five-steps.md) | Agent 主循环只做循环控制，五步各由一个类负责 | 已采纳（一条影响被 ADR-0010 取代） | 2026-11-15 |
| [ADR-0008](0008-openai-java-deepseek.md) | 模型调用用 openai-java 直连 DeepSeek | 已采纳 | 2026-11-17 |
| [ADR-0009](0009-agent-tasks-sse.md) | Agent 任务在进程内执行，发消息的 POST 直接返回 SSE | 已采纳 | 2026-11-17 |
| [ADR-0010](0010-record-round-at-end.md) | 一轮结束时一起写会话记录，执行流程不再为断点续跑做准备 | 已采纳 | 2026-11-18 |
| [ADR-0011](0011-stream-and-start-tools-early.md) | 模型输出流式，工具调用一收完整就执行，不分读写 | 已采纳 | 2026-11-20 |
| [ADR-0012](0012-refuse-repeated-failing-calls.md) | 同样的调用连续失败到上限，第 3 步在交出去之前拦下，这一轮跑完就停 | 已采纳 | 2026-11-27 |
| [ADR-0013](0013-prompt-sections-and-dynamic-context.md) | Agent 的系统提示词是一整条，前面静态六段，后面接这个任务的工作区和记忆 | 已采纳 | 2026-11-27 |

<!-- 新增 ADR 后在上表追加一行 -->
