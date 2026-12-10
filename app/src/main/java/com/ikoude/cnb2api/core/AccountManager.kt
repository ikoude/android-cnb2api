package com.ikoude.cnb2api.core

import com.ikoude.cnb2api.data.AccountConfig
import com.ikoude.cnb2api.data.AppSettings
import com.ikoude.cnb2api.data.AppSnapshot
import com.ikoude.cnb2api.data.GatewayStats
import com.ikoude.cnb2api.data.SecureStore
import com.ikoude.cnb2api.data.num1
import com.ikoude.cnb2api.net.ApiException
import com.ikoude.cnb2api.net.CnbClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

private data class Cooldown(val until: Long, val reason: String)
private const val COOLDOWN_MS = 60_000L
// 预编译正则与线程安全的时间格式器，避免每写一条日志都重新编译/新建对象。
private val ERROR_RE = Regex("失败|错误|异常")
private val WARN_RE = Regex("已用尽|冷却|不可用|低于|超时|拒绝")
private val TIME_FMT = java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss", java.util.Locale.US)

/** 账号集合 + 巡检节奏 + 网关冷却簿。网关只问它「现在该用谁」。 */
class AccountManager(private val store: SecureStore) {

    private val cnb = CnbClient()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile var settings: AppSettings = store.loadSettings()
        private set

    /**
     * 用「不可变列表 + volatile 引用」整体替换，避免巡检线程（Dispatchers.Default）遍历时
     * 与主线程 configure 的 clear()/addAll() 撞车（ConcurrentModificationException）。
     */
    @Volatile private var monitors: List<Monitor> = emptyList()
    private val cooldowns = ConcurrentHashMap<String, Cooldown>()
    private val logs = Collections.synchronizedList(mutableListOf<com.ikoude.cnb2api.data.LogLine>())

    /** 由网关服务注入，避免 core 反向依赖 server。 */
    @Volatile var statsProvider: () -> GatewayStats = { GatewayStats() }

    /** roundRobin 游标：上一次选中的账号身份。 */
    @Volatile private var rrLast = ""

    private var pollJob: Job? = null

    init {
        configure(store.loadAccounts(), settings)
    }

    // 连续重复日志合并计数，避免「额度已用尽」这类每轮都写的提示把 200 条缓冲刷满、挤掉真正的错误。
    private var lastLogBase: String? = null
    private var lastLogLevel: com.ikoude.cnb2api.data.LogLevel? = null
    private var lastLogRepeat = 0

    fun log(line: String, level: com.ikoude.cnb2api.data.LogLevel? = null) {
        val lv = level ?: when {
            ERROR_RE.containsMatchIn(line) -> com.ikoude.cnb2api.data.LogLevel.ERROR
            WARN_RE.containsMatchIn(line) -> com.ikoude.cnb2api.data.LogLevel.WARN
            else -> com.ikoude.cnb2api.data.LogLevel.INFO
        }
        synchronized(logs) {
            val now = java.time.LocalTime.now().format(TIME_FMT)
            if (line == lastLogBase && lv == lastLogLevel && logs.isNotEmpty()) {
                lastLogRepeat++
                logs[logs.size - 1] = com.ikoude.cnb2api.data.LogLine(
                    now, "$line（重复 $lastLogRepeat 次）", lv,
                )
            } else {
                lastLogBase = line
                lastLogLevel = lv
                lastLogRepeat = 1
                logs.add(com.ikoude.cnb2api.data.LogLine(now, line, lv))
                while (logs.size > 200) logs.removeAt(0)
            }
        }
    }

    /** 运行起点持久化，保证 App 重启后不把“运行时长”清零。 */
    fun persistRunStarted(identity: String, startedAt: Long) {
        val current = monitors
        val list = current.map { m ->
            if (m.identity == identity) m.account.copy(runStartedAt = startedAt) else m.account
        }
        store.saveAccounts(list)
        current.forEach { m ->
            if (m.identity == identity) m.account = m.account.copy(runStartedAt = startedAt)
        }
    }

    fun configure(accounts: List<AccountConfig>, next: AppSettings) {
        settings = next
        store.saveAccounts(accounts)
        store.saveSettings(next)
        val current = monitors
        val nextMonitors = mutableListOf<Monitor>()
        for (acc in accounts) {
            val id = "${Monitor.fingerprint(acc.token)}@${acc.normalizedRepo}"
            val old = current.firstOrNull { it.identity == id }
            if (old != null && old.account.token == acc.token && old.account.branch == acc.branch && old.account.port == acc.port) {
                // 只改 PROXY_KEY 时沿用旧监视器，但必须把新密钥写进去，否则网关会用旧密钥请求。
                old.updateProxyKey(acc.proxyKey)
                nextMonitors.add(old)
            } else {
                nextMonitors.add(Monitor(acc, cnb, { settings }, ::log, ::persistRunStarted))
            }
        }
        // 整体替换 volatile 引用，读线程要么看到旧的完整列表，要么看到新的完整列表。
        monitors = nextMonitors.toList()
        log("配置已更新 · ${monitors.size} 个账号")
        scope.launch {
            monitors.forEach { it.sync("configure") }
        }
    }

    /** 仅更新设置并落盘，不重建监视器（避免每次微调都触发一轮工作区巡检）。 */
    fun updateSettingsOnly(next: AppSettings) {
        val old = settings
        settings = next
        store.saveSettings(next)
        // 巡检间隔改动即时生效，但只在网关运行时重建；否则会在网关关闭时凭空拉起后台巡检。
        if (old.checkSeconds != next.checkSeconds && pollJob?.isActive == true) {
            stopPolling()
            startPolling()
        }
    }

    fun accounts(): List<AccountConfig> = monitors.map { it.account }

    fun all(): List<Monitor> = monitors.toList()

    fun startPolling() {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            while (isActive) {
                delay(settings.checkSecondsSafe * 1000L)
                monitors.forEach { m -> m.sync("tick") }
            }
        }
    }

    fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    /**
     * 网关真正能派活的账号：按路由策略选择。
     * [advance] 为 false 时只读（界面快照用），不会推进「轮流」游标——否则每秒刷新会变成实际分配。
     */
    @Synchronized
    fun pickUsable(advance: Boolean = true): Monitor? {
        val floor = settings.creditFloorPercent
        // 轮流策略跳过正在冷却的账号（全冷却时退回全体），避免游标推进到没被服务的账号。
        val pool = if (settings.routing == "roundRobin") {
            val fresh = monitors.filter { m -> cooldownOf(m).first == 0L }
            if (fresh.isNotEmpty()) fresh else monitors
        } else monitors
        val (chosen, last) = AccountPicker.pickByRouting(pool, floor, settings.routing, rrLast)
        if (advance && settings.routing == "roundRobin" && last.isNotBlank()) rrLast = last
        return chosen
    }

    /** 备用账号：保持配置顺序（影响「按顺序」策略与失败兜底顺序）。 */
    fun fallbacks(exclude: Monitor?): List<Monitor> {
        val floor = settings.creditFloorPercent
        return monitors.filter { it !== exclude && AccountPicker.canServe(it, floor) }
    }

    fun findByWanted(wanted: String): Monitor? {
        val w = wanted.trim()
        if (w.isBlank()) return null
        return monitors.firstOrNull { it.account.normalizedRepo == w || it.label == w }
    }

    fun cooldownOf(m: Monitor): Pair<Long, String> {
        val key = m.identity
        val row = cooldowns[key] ?: return 0L to ""
        if (row.until <= System.currentTimeMillis()) {
            cooldowns.remove(key)
            return 0L to ""
        }
        return (row.until - System.currentTimeMillis()) to row.reason
    }

    fun penalize(m: Monitor, reason: String, cooldownMs: Long = COOLDOWN_MS) {
        cooldowns[m.identity] = Cooldown(System.currentTimeMillis() + cooldownMs, reason)
        log("账号 ${m.label} 进入冷却 ${cooldownMs / 1000}s · ${reason.take(120)}")
    }

    /**
     * 纯连接失败（工作区重启/地址漂移/手机网络抖动）：只短暂降权，立即失效旧地址并触发后台重同步，
     * 避免沿用失效地址持续报错。
     */
    fun noteUpstreamFailure(m: Monitor, reason: String) {
        penalize(m, reason, 10_000L)
        m.invalidateEndpoint()
        scope.launch { m.sync("upstream-fail") }
    }

    fun reward(m: Monitor) { cooldowns.remove(m.identity) }

    /** 上游返回 402：标记额度用尽并后台强制刷新，避免继续派单给已没额度的账号。 */
    fun noteQuotaExhausted(m: Monitor, detail: String) {
        m.markQuotaExhausted(detail)
        log("账号 ${m.label} 上游 402 额度不足 · ${detail.take(120)}")
        scope.launch { runCatching { m.quota(force = true) } }
    }

    fun startAccount(identity: String) {
        val m = monitors.firstOrNull { it.identity == identity } ?: return
        scope.launch {
            m.sync("manual")
            if (m.startIfAllowed("manual", true)) {
                m.waitUntilReady(90_000)
                m.sync("after-start")
            }
        }
    }

    fun refreshAccount(identity: String) {
        val m = monitors.firstOrNull { it.identity == identity } ?: return
        scope.launch { m.sync("probe") }
    }

    fun refreshAll() {
        scope.launch { monitors.forEach { it.sync("probe") } }
    }

    /** 连接自检：逐账号主动探测，返回可直接给界面展示的结果。 */
    suspend fun diagnoseAccounts(): JSONArray {
        val arr = JSONArray()
        for (m in monitors.toList()) {
            val org = m.account.normalizedRepo.substringBefore("/")
            val checks = JSONArray()
            fun check(key: String, ok: Any?, detail: String) {
                checks.put(JSONObject().put("key", key).put("ok", ok ?: JSONObject.NULL).put("detail", detail))
            }
            // 令牌
            var tokenValid: Boolean? = null
            try {
                val name = cnb.whoAmIStrict(m.account.token)
                tokenValid = true
                check("token", true, "令牌有效" + if (name.isNotBlank()) " · $name" else "")
            } catch (e: ApiException) {
                tokenValid = if (e.status == 401) false else null
                check("token", if (e.status == 401) false else null,
                    if (e.status == 401) "令牌无效或已过期" else "暂时无法连接 CNB · ${e.message}")
            } catch (e: Exception) {
                tokenValid = null
                check("token", null, "暂时无法连接 CNB · ${e.message}")
            }
            if (tokenValid == true) {
                // 权限
                try {
                    val missing = cnb.probeScopes(m.account.token, org)
                    check("scopes", missing.isEmpty(), if (missing.isEmpty()) "account-engage:r / group-resource:r 正常" else "缺少 ${missing.joinToString(", ")}")
                } catch (e: Exception) {
                    check("scopes", null, "探测失败 · ${e.message}")
                }
                // 仓库
                try {
                    val exists = cnb.repoExists(m.account.token, m.account.normalizedRepo)
                    check("repo", exists, if (exists) "仓库可访问" else "仓库不存在或令牌无权")
                } catch (e: Exception) {
                    check("repo", null, "探测失败 · ${e.message}")
                }
                // 工作区
                try {
                    val row = cnb.pickWorkspace(cnb.listWorkspaces(m.account.token, m.account.normalizedRepo))
                    val lc = cnb.lifecycleOf(row)
                    val text = when (lc) {
                        com.ikoude.cnb2api.data.Lifecycle.RUNNING -> "运行中"
                        com.ikoude.cnb2api.data.Lifecycle.PENDING -> "启动中"
                        com.ikoude.cnb2api.data.Lifecycle.STOPPED -> "已停止（可点启动拉起）"
                        com.ikoude.cnb2api.data.Lifecycle.ABSENT -> "还没有工作区"
                    }
                    check("workspace", if (lc == com.ikoude.cnb2api.data.Lifecycle.RUNNING) true else "warn", text)
                } catch (e: Exception) {
                    check("workspace", null, "查询失败 · ${e.message}")
                }
            } else {
                val why = if (tokenValid == false) "令牌无效，跳过" else "暂时无法确认令牌，跳过"
                check("scopes", null, why)
                check("repo", null, why)
                check("workspace", null, why)
            }
            // 额度
            try {
                val ledger = m.quota()
                val c = ledger.credit
                if (c != null) {
                    val pct = c.remainPercent
                    val floor = settings.creditFloorPercent
                    val exhausted = c.remain <= 0.0
                    val low = pct != null && floor > 0 && pct < floor
                    check("credit", if (exhausted) false else if (low) "warn" else true,
                        "${num1(c.remain)} / ${num1(c.total)}" + (pct?.let { "（${String.format(java.util.Locale.US, "%.1f", it)}%）" } ?: "") +
                            if (exhausted) " · 已用尽" else if (low) " · 低于保底 $floor%" else "")
                } else {
                    check("credit", null, "还没取到额度")
                }
            } catch (e: Exception) {
                check("credit", null, "查询失败 · ${e.message}")
            }
            // 网关
            check("gateway", if (m.reachable) true else if (m.url.isNotBlank()) "warn" else false,
                if (m.reachable) "可达" else if (m.url.isNotBlank()) "地址在但未探通/冷却中" else "暂无地址（工作区未运行）")
            arr.put(JSONObject().put("label", m.label).put("repo", m.account.normalizedRepo).put("checks", checks))
        }
        return arr
    }

    fun snapshot(): AppSnapshot {
        val active = pickUsable(advance = false)
        val now = System.currentTimeMillis()
        val rows = monitors.map { m ->
            val (ms, reason) = cooldownOf(m)
            // 传绝对结束时间而非剩余毫秒：冷却期间快照不再每秒变化，StateFlow 可以合并掉。
            val until = if (ms > 0) now + ms else 0L
            m.snapshot(active === m, until, reason)
        }
        return AppSnapshot(
            accounts = rows,
            stats = statsProvider(),
            settings = settings,
            logs = synchronized(logs) { logs.toList() },
        )
    }
}
