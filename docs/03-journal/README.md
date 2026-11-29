# 03 · 开发日志

每次 Vibe Coding 会话结束时新建一篇，用 [_template.md](_template.md)，文件名 `YYYY-MM-DD-<slug>.md`。同一天多次会话用不同的 slug 区分。

写给下一次会话的自己（或 AI）看：做到哪了、卡在哪、下一步是什么。代码细节看 git log，这里只记意图和结论。日志写完不再修改。

## 索引

<!-- 新日志加在最上面 -->

- [2026-11-29 · 版本号只在存版本时加一](2026-11-29-version-number.md)
- [2026-11-29 · 会话记录存的就是发给模型的消息](2026-11-29-session-stores-what-is-sent.md)
- [2026-11-29 · 小压缩只清能重新拿到的；对照第四次会议](2026-11-29-microcompact-recallable-only.md)
- [2026-11-28 · 重复失败先拦下提示，再结束](2026-11-28-repeated-failure-guide.md)
- [2026-11-28 · 删除文字并进 replace_text；结果和读取上限调小](2026-11-28-replace-covers-delete.md)
- [2026-11-28 · 工具调用读并行、写排队](2026-11-28-tool-ordering.md)
- [2026-11-28 · 工具参数写成 record](2026-11-28-tool-args-record.md)
- [2026-11-28 · 工具系统整理：结果状态、只接 Tavily、子 Agent 只按轮数限](2026-11-28-tool-system.md)
- [2026-11-28 · 文本替换的原文可以跨块](2026-11-28-cross-block-edit.md)
- [2026-11-27 · agentservice 整理；系统提示词分六段](2026-11-27-prompt-sections.md)
- [2026-11-27 · 同样的调用反复失败就停](2026-11-27-repeated-tool-failure.md)
- [2026-11-27 · 不可重试的模型错误按原因结束；提示词与缓存盘点](2026-11-27-model-errors.md)
- [2026-11-27 · 审批与工具结果收敛；SSE 和模型输出流式上线](2026-11-27-approval-and-deploy.md)
- [2026-11-20 · 模型输出流式，工具调用一收完整就执行](2026-11-20-streaming.md)
- [2026-11-18 · 执行流程去掉断点续跑的遗留；接口和 AIOps 整理](2026-11-18-agent-loop-cleanup.md)
- [2026-11-17 · 任务的生命周期归入 task 包；模型调用改用 openai-java；任务进度改为 SSE](2026-11-17-agent-task-service.md)
- [2026-11-15 · Agent 主循环按五步拆分](2026-11-15-agent-loop.md)
- [2026-11-15 · 首次部署到腾讯云](2026-11-15-first-deploy.md)
- [2026-11-14 · 部署前第二次本地演练（含 HTTPS）](2026-11-14-rehearsal-https.md)
- [2026-11-14 · HTTPS：Let's Encrypt 的 IP 证书](2026-11-14-https.md)
- [2026-11-14 · 本地部署演练](2026-11-14-deploy-rehearsal.md)
- [2026-11-12 · 部署设计与部署配置](2026-11-12-deploy-config.md)
- [2026-11-11 · 工程规范化：monorepo + docs 知识库](2026-11-11-monorepo-and-docs.md)
