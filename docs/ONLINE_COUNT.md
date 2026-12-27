# App 在线设备数

App 在仪表盘顶部显示「在线」：统计最近 5 分钟内活跃过的**本项目 App 安装实例**，与账号数、可派活数、工作区状态无关。

## 口径与隐私

- 每台安装首次启动生成一个随机 32 位十六进制匿名 ID，保存在本机加密 SharedPreferences。
- 开启服务地址后，App 每 60 秒向服务发送 `{"id":"...","version":""}`；不上传账号、令牌、PROXY_KEY、IP 或设备信息。
- 服务端按匿名 ID 去重，只保留最近 5 分钟心跳（KV TTL 300 秒）。
- 服务地址留空时不发送任何请求；仪表盘「在线」显示 `—`。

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
