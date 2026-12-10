## CNB2API Android 网关 v0.4.1

> 在 0.4.0 基础上补齐：账号拖动排序模式、权限表展示、备份字段对齐。

### 新增 / 改进

- **账号拖动排序**：账号页右上角「排序」进入排序模式，长按右侧把手拖动，松手保存配置顺序（影响「按顺序」策略与失败兜底）。
- **权限表**：添加账号向导展示 `account-profile:r`、`account-engage:r`、`repo-cnb-trigger:r`、`group-resource:r`、`repo-cnb-detail:r` 的必需/可选与「待验证 / 缺失 / 已具备」状态。
- **备份字段**：`autoBackupEveryHours` 纳入备份设置的导入/导出（与应用内定时备份一致）。
- **同步插件 0.9.15–0.9.19 的适用修复**：提示文案百分比钳制在 0–100%；「轮流」选号跳过冷却账号（全部冷却时回退全体）；修改巡检间隔立即生效。
  （插件新增的 dsh-Go 原生状态条/面板属于 DSH 宿主界面，独立安卓 App 不适用。）

### 继承自 0.4.0

- 账号路由策略（额度优先 / 按顺序 / 轮流）与 429「换账号 / 保持原位」
- 账号健康汇总、距本月重置天数、用量趋势（折线 + 日均/预计天数）
- 连接自检（`/diagnose` + 仪表盘「自检」）
- 定时自动备份、设置分组折叠、组织级/仓库级 scope 校验
- 修复零额度选号、带点组织名解析、`/status` 密钥打码、备份 8 MiB、网关空响应/HEAD/204/304/429
- OpenAI + Anthropic 兼容网关、关于页、浅色图标、通知优化

### 安装

```bash
./gradlew :app:assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk
```

设备需 Android 8.0（API 26）及以上。

### 签名

Release 使用 v2 签名方案，证书指纹 SHA-256:
`31a7255c8419d8adfcf0c7924b3e091020b7869ea61a12a4bcef62bea21e7273`
