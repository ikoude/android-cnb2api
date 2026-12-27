# App 在线设备数

App 在仪表盘顶部显示「在线」：统计最近 5 分钟内活跃过的**本项目 App 安装实例**，与账号数、可派活数、工作区状态无关。

## 口径与隐私

- 每台安装首次启动生成一个随机 32 位十六进制匿名 ID，保存在本机加密 SharedPreferences。
- 开启服务地址后，App 每 60 秒向服务发送 `{"id":"...","version":""}`；不上传账号、令牌、PROXY_KEY、IP 或设备信息。
- 服务端按匿名 ID 去重，只保留最近 5 分钟心跳（KV TTL 300 秒）。
- 服务地址留空时不发送任何请求；仪表盘「在线」显示 `—`。

## 默认服务端地址（无需发版）

仓库根目录 `online-config.json` 保存默认服务地址：

```json
{ "onlineCounterUrl": "https://xxx.workers.dev", "windowSec": 300 }
```

App 的取值优先级：

1. 设置页「在线统计 → 服务地址」非空且合法：优先用本地地址；
2. 本地为空/不合法：自动读取 `online-config.json`；
3. 本地地址语法正确但心跳连续失败：也回退到 `online-config.json`；
4. `raw.githubusercontent.com` 不可达：依次尝试 `gh-proxy.com`、`gh-proxy.org`、`v6.gh-proxy.org`、`cdn.jsdelivr.net`、`fastly.jsdelivr.net`；
5. 配置请求按分钟带 `?t=` cache-buster，并把成功地址缓存在本机；即使镜像短暂命中旧空配置，也能继续用上次成功地址。
6. 所有配置源和本地缓存都没有合法地址：关闭在线统计，仪表盘显示 `—`。

部署好 Worker 后，只要更新 GitHub `main` 分支上的 `online-config.json` 即可改变默认地址，不需要更新 App 或重新发版。

## 部署计数服务

1. 在 Cloudflare 创建 KV namespace（例如 `cnb2api_online`）。
2. 新建 Worker，复制 `docs/online-counter-worker.js`，把 KV 绑定到变量名 `ONLINE`。
3. 部署后得到 `https://xxx.workers.dev`。
4. 打开 App → 设置 → 在线统计 → 服务地址，填入该根地址（不要带 `/count`）。
5. 等待最多 60 秒，仪表盘「在线」会显示全局在线设备数。

接口：

- `POST /presence`：`{"id":"<32-hex>","version":"0.4.4"}` → `{"ok":true,"windowSec":300}`
- `GET /count` → `{"online":N,"windowSec":300,"at":...}`

注意：Workers KV 是最终一致存储，在线数可能有秒级延迟；这是匿名统计，不是登录/账号系统。
