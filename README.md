# CNB2API Android 网关

> 说明：由于本人账号的组织、仓库被封禁；无法删除组织和注销账号，弃坑，不再更新当前项目；2027年1月1日；

> 补充：去特么的txCNB

CNB2API Android 网关将 CNB 云原生开发环境中的 AI 代理能力放到 Android 设备上运行：手机本地启动一个固定的 OpenAI / Anthropic 兼容网关，局域网客户端只需配置一次地址和访问密钥。账号健康、额度判断、路由、工作区启停与地址变化均由 App 内部处理。

> 当前发布版本：**v0.4.6**（`versionCode = 21`）  
> 支持：Android 8.0（API 26）及以上  
> 本工程是独立 Android 应用；账号状态、额度与路由口径参考 DSH 插件实现，不依赖 DSH 宿主。

---

## 1. 功能概览

| 模块 | 能力 |
|---|---|
| 本地网关 | NanoHTTPD 提供 `/v1/*`，兼容 OpenAI Chat Completions、Models、SSE 流式与 Anthropic Messages 转换 |
| 访问控制 | `Authorization: Bearer <key>` / `x-api-key`，监听本机或所有地址，局域网访问必须设置密钥 |
| 多账号 | 多组 CNB 令牌 / 仓库 / PROXY_KEY，支持额度优先、按顺序、轮流三种路由策略 |
| 健康与额度 | 工作区探活、地址跟随、冷却、保底线、警戒线、AI credits / 核时账目与用量趋势 |
| 模型管理 | 按账号探测并验证模型、选择默认模型、批量并发探测全部账号模型 |
| 版本更新 | GitHub Releases 检查、国内镜像回退、App 内下载安装、全局更新提示、完整 Markdown 更新说明 |
| 在线设备数 | 可选的匿名实例心跳统计，以独立卡片展示近 5 分钟在线设备数 |
| 备份 | 与插件兼容的加密备份、本地导入导出、WebDAV 上传/下载、定时备份 |
| 界面 | Jetpack Compose + iOS 风格组件、深浅色/主题色、底部标签栏、日志与连接自检 |

## 2. 架构与数据流

```
CNB API / 云原生工作区
        │
        ▼
Monitor / AccountManager
  · 工作区列表与构建日志解析
  · 地址解析、/health 探活
  · 额度、趋势、冷却与路由
        │
        ▼
GatewayServer（NanoHTTPD）
  · 访问密钥鉴权
  · OpenAI / Anthropic 协议适配
  · 上游选择与流式转发
        │
        ▼
本机 / 局域网 AI 客户端
```

Compose UI 通过 `MainViewModel` 观察聚合快照；配置、令牌与密钥保存在加密 SharedPreferences 中，`allowBackup=false`。

## 3. 构建与安装

环境：JDK 17、Android SDK 35、Gradle Wrapper（仓库已包含）。

```bash
./gradlew :app:assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

首次启动会申请通知权限并拉起前台服务；锁屏、切后台后网关继续运行。

## 4. 接入 AI 客户端

在同一局域网下，OpenAI 兼容客户端填写：

```text
Base URL : http://<手机IP>:41729/v1
API Key  : 设置页显示的访问密钥（首次安装随机生成）
Model    : 设置页「网关名称」（默认 routing group，/v1/models 唯一返回的模型）
```

客户端用 `/v1/models` 返回的网关名称作为 `model` 即可：App 按路由选中账号后，会把它映射为该账号的默认模型（未设置时用全局兜底模型）。每个账号的默认模型在「模型管理」里设置。

默认网关端口为 `41729`；端口被占用时会按顺序顺延并写入日志。若监听方式设为「仅本机」，只使用 `http://127.0.0.1:<port>/v1`；设为「所有地址」时，仪表盘会列出本机与局域网 IPv4/IPv6 地址，并标注可访问范围。

Anthropic 客户端可使用：

```text
ANTHROPIC_BASE_URL : http://<手机IP>:41729
POST /v1/messages
```

`claude-*` 模型名或网关名称都会映射到账号的默认模型；工具调用（tool_use/tool_result）目前降级为文本占位。

### 本地端点

| 路径 | 作用 |
|---|---|
| `GET /health` | 健康检查，不鉴权 |
| `GET /v1/models` | 返回唯一模型：网关名称 |
| `POST /v1/chat/completions` | 转发到选中工作区，支持流式 SSE |
| `POST /v1/messages` | Anthropic 协议适配 |
| 其它 `/v1/*` | 按请求转发到上游 |
| `GET /status` | 账号状态、额度、网关统计和日志（需访问密钥） |

请求头 `x-cnb2api-account: 组织/仓库` 可指定账号；指定账号不可用时直接拒绝，不悄悄换号。

## 5. 账号与权限

添加账号采用四步向导：验证令牌 → 选组织 → 选仓库 → 填 PROXY_KEY / 分支并可选探测默认模型。也可从手机外部文件目录导入 `accounts.json` 进行首次迁移。

最小令牌权限：

- `account-profile:r`：读取当前用户
- `account-engage:r`：工作区、仓库、组织列表
- `repo-cnb-trigger:r`：读取启动日志获取网关地址
- `repo-cnb-trigger:rw`：需要自动启动工作区时替代 `:r`
- `group-resource:r`（可选）：读取组织额度与核时
- `repo-cnb-detail:r`（可选）：加快地址解析

PROXY_KEY 属于工作区网关环境配置，仅保存在本机，不写入日志或备份。

## 6. 设置项

设置页采用「修改即生效并自动保存」：

- 网关：监听范围、端口、访问密钥；
- 巡检：间隔、工作区端口、默认分支、自动启动、路由策略与 429 行为；
- 额度阈值：警戒线、保底线、提示文案；
- 网关名称：`/v1/models` 唯一返回的模型名（默认 routing group）；
- 后台保活：显示是否已忽略电池优化，点此授权；MIUI 还需把「省电策略」设为无限制并允许自启动，否则熄屏后会被系统冻结；
- 在线统计：可选的服务端地址，留空时按在线配置自动获取；
- 备份：本地导出/导入、WebDAV、定时备份、备份口令；
- 外观：深浅色、主题色、底部标签顺序与显隐。

## 7. 模型管理

- 账号页「模型管理」列出全部账号，进入后可查看该账号的可用模型、选择默认模型、重新探测；客户端传网关名称时实际使用的就是这里选的默认模型；
- 探测分两步：先拉取 `/v1/models`，再对每个候选发一次极小 `chat/completions` 请求；只有成功返回的模型计入可用列表；
- 仪表盘「默认模型」行同时显示可用模型数量与进度，不把探测失败的候选计入分母；
- 顶部刷新按钮只刷新账号状态；「模型管理」弹窗的「探测模型」按钮一次并发探测全部账号模型，并显示进度；
- 添加账号向导的最后一步也支持探测并选择默认模型。

## 8. 版本更新

关于页与应用启动时会自动检查 GitHub Releases 最新版本，按语义版本比较；`raw.githubusercontent.com` / GitHub API 不可达时自动切换国内可用镜像。

发现新版本后会显示全局底部横幅；点击进入关于页可查看完整 Markdown 更新说明，并在 App 内下载 `app-release.apk`：

- 下载源按 GitHub Release → 国内镜像顺序自动回退；
- 下载完成后通过 FileProvider 调起系统安装器；
- 首次安装需授予「安装未知应用」权限，App 会引导到系统设置；
- 横幅与一次性提示不会重复出现，避免打扰。

## 9. 在线设备数（可选）

仪表盘以独立卡片显示 **在线设备 / 匿名统计 · 在线设备数（近五分钟内）**，不会与账号数、可派活数混在一起。

- 每台安装首次启动生成随机匿名实例 ID，仅保存在本机；
- 启用服务端地址后每 60 秒上报一次匿名心跳，服务端按最近 5 分钟去重；
- 不上传账号、令牌、PROXY_KEY、IP 或设备标识；
- 默认服务端地址可由仓库根目录 `online-config.json` 提供；本地地址为空或无效时自动读取配置，配置源支持 GitHub raw、代理镜像与 CDN，按 `updatedAt` 选择最新内容并缓存上次成功地址；
- 服务端示例与部署说明见 [docs/ONLINE_COUNT.md](docs/ONLINE_COUNT.md) 和 [docs/online-counter-worker.js](docs/online-counter-worker.js)。

## 10. 备份与恢复

- 备份格式与 DSH 插件兼容，支持 `账号 / 设置 / 全部` 范围；
- 使用 scrypt + AES-256-GCM 加密，备份口令不随文件保存；
- 本地导出/导入使用系统文件选择器；WebDAV 上传/下载支持 Basic 认证与自动补目录；
- 恢复前展示来源、范围与账号数预览，确认后按仓库合并；
- 定时备份按小时配置，且需先设备份口令。

## 11. 安全与隐私

- CNB 令牌、PROXY_KEY、WebDAV 凭据保存在 Android Keystore 加密的 SharedPreferences；
- `allowBackup=false`，数据提取规则明确排除敏感目录；
- 访问密钥首次安装随机生成，不使用内置固定密钥；
- 监听「所有地址」等价于把网关开放到局域网，应妥善保管访问密钥；
- 在线设备统计为匿名、可选功能，未配置服务地址时自动读取仓库默认配置；取不到默认地址或不可达时不发送心跳。

## 12. 开发与验证

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleRelease
```

当前验证覆盖：单元测试、Android lint、Release 构建、Redmi / Jelly 2E / 多 API 模拟器真机或模拟器矩阵，以及网关鉴权、SSE、多账号路由、备份恢复、深色模式、端口顺延与长期前台服务。

发布清单与历史说明见 [RELEASE_CHECKLIST.md](RELEASE_CHECKLIST.md)、[RELEASE_NOTES.md](RELEASE_NOTES.md)。
