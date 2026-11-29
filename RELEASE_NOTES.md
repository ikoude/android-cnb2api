## CNB2API Android 网关 v0.3.0

> 新增 Anthropic Messages API 兼容层：同一个手机地址现在同时支持 OpenAI 与 Anthropic 客户端。

### 本版新增

- **Anthropic Messages API**：`POST /v1/messages`（含流式 SSE）会自动转换为上游 OpenAI 格式，再把响应转回 Anthropic 格式。
  - `claude-*` 模型名自动映射到设置页配置的模型；也可直接填配置里的模型名。
  - 支持 `system`、`max_tokens`、`temperature`、`top_p`、`stop_sequences`、`stream`。
  - 文本与图片（base64 / URL）消息块会转换；`tool_use` / `tool_result` 目前降级为文本占位。
  - 错误响应也使用 Anthropic 的 `{"type":"error","error":{...}}` 结构。
- Anthropic SDK 使用：`ANTHROPIC_BASE_URL=http://<手机IP>:41729`；自定义客户端填 `http://<手机IP>:41729/v1/messages`，`x-api-key` 填网关密钥。

### 继承自 0.2.x

- OpenAI 兼容网关：`/v1/models`、`/v1/chat/completions`、其它 `/v1/*` 原样转发
- 多账号择优、失败换号、402/504 处理与额度刷新
- 关于页（第 5 个页签）、浅色「C + 节点」应用图标、通知栏图标统一与点击跳转
- 前台服务、地址跟随、备份与还原、Keystore 加密存储

### 安装

下载 `app-release.apk` 直接安装，或自行构建：

```bash
./gradlew :app:assembleRelease
```

设备需 Android 8.0（API 26）及以上。

### 签名

Release 使用 v2 签名方案，证书指纹 SHA-256:
`31a7255c8419d8adfcf0c7924b3e091020b7869ea61a12a4bcef62bea21e7273`
