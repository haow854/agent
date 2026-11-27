# ADR-0008：模型调用用 openai-java 直连 DeepSeek

- **状态**：已采纳
- **日期**：2026-11-17
- **关联**：F-07、T-043、T-036、T-037、T-038

## 背景

调模型只有 `LlmClient` 一处，其余代码只用到 Spring AI（1.0.0-M4）的消息类型。它的工具调用循环（`proxyToolCalls`）和自动配置都关着，实际只当 HTTP 客户端用。

主循环接下来的几项都要读协议里的原始信息，Spring AI 把它们挡住了：

- 按错误类型处理（T-038）：要状态码、错误码和 `Retry-After`，Spring AI 的异常里只剩一条消息字符串
- 输出截断单独结束（T-036）：要 `finish_reason`
- 流式输出（T-037）
- 推理过程：DeepSeek 在 OpenAI 协议之外返回 `reasoning_content`，Spring AI 的消息类型没有这个字段，反序列化时丢掉

模型现在经百炼调用。DeepSeek 官方接口同样返回标准的 `prompt_tokens_details.cached_tokens`，经百炼已没有必要。

## 备选方案

### 升级 Spring AI 到 1.0 正式版

- 优点：继续用同一套抽象
- 缺点：1.0.0 的 `OpenAiApi.ChatCompletionMessage` 仍然没有 `reasoning_content`；M4 到正式版的 API 改动大，用到 Spring AI 的文件都要改；拿不到状态码和响应头的问题还在

### 自己写客户端（JDK `HttpClient` + Jackson）

- 优点：所有字段直接读，不加依赖
- 缺点：重试、SSE 解析、流式工具调用的分片拼接都要自己写、自己测

### openai-java 直连 DeepSeek

- 优点：DeepSeek 官方接口与 OpenAI 协议兼容，换 base URL 即可；标准字段有类型，包括缓存命中数；重试现成：408、409、429、5xx 和 IO 错误按指数退避加抖动重试，遵守 `Retry-After`；错误按状态码分成不同的异常类型；有流式分片累加
- 缺点：`reasoning_content` 不在 OpenAI 协议里，只能从额外属性（`_additionalProperties()`）读取；引入 Kotlin 标准库和 okhttp

## 决定

`LlmClient` 改用 openai-java，直连 DeepSeek 官方接口，模型为 `deepseek-flash`，不经过百炼。移除 Spring AI 依赖，消息链用项目自己的消息类型，助手消息带推理内容。推理内容只在 `LlmClient` 里经额外属性读写。

## 影响

- T-036、T-037、T-038 建立在这个客户端上：`finish_reason`、流式、状态码和 `Retry-After` 都能直接拿到
- 重试由 SDK 负责（默认 2 次，单次等待不超过 8 秒，次数可配）；T-038 要做的是把不可重试的错误分成各自的结束原因
- 推理内容要回传：DeepSeek 的文档要求带工具的请求带上之前每一轮的 `reasoning_content`，不带返回 400（实测目前不带也被接受）；不带工具时传了会被忽略。会话记录因此要存推理内容
- 流式下推理内容逐片出现在 `delta.reasoning_content` 里。SDK 的分片累加对每个分片的额外属性是整体覆盖，不会拼接，要自己逐片拼起来。最后一个分片同时带 `finish_reason` 和 `usage`（请求时要设 `stream_options.include_usage`）
- 不经过百炼就没有百炼的免费额度；DeepSeek 预充值，余额用完返回 402
- 配置：`DEEPSEEK_API_KEY`、`DEEPSEEK_BASE_URL` 写进 `.env.example`；`application.yml` 去掉 `spring.ai.openai` 兜底和自动配置排除项；AGENTS.md 技术栈里的 Spring AI 换成 openai-java
