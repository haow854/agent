# 2026-11-28 · 工具系统整理：结果状态、只接 Tavily、子 Agent 只按轮数限

- **目标**：对照工具系统的设计要点检查现有代码，把设计上多绕一层、用不上的灵活性去掉（T-061）
- **结果**：
  - 工具结果的状态改成枚举，审批单独一个状态，`ask_user` 只返回状态
  - 联网搜索只接 Tavily，评测的 fixture 跟着改成 Tavily 的工具名和返回格式
  - 子 Agent 只按轮数限（100 轮）
- **决策**：无新 ADR。只接 Tavily 是 ADR-0005（网页读取走 Tavily）之后的收尾：`web_fetch` 本来就只能用 Tavily，搜索做成可换厂商并没有用处
- **问题**：搜索的"可换工具名、可换连接方式"其实是给评测 fixture 用的，fixture 当时还是 `brave_web_search` 加 `fetch`。`web_fetch` 改走 Tavily 以后，fixture 的网页读取用例就已经接不上了
- **遗留**：
  - 发给模型的工具结果就是整个 `AgentToolResult` 序列化出来的，带着 `toolName`、恒为 0 的三个计时字段和 `message`，还没决定改不改
  - 本地 `.env` 和服务器 `.env` 里的 `SEARCH_MCP_TOOL_NAME`、`SEARCH_MCP_TOPK_PARAM` 已经没人读，可以删掉
  - 没有部署；没有接真实后端跑 fixture-web 和全量评测
