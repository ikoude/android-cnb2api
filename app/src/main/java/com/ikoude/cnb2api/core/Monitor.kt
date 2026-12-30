package com.ikoude.cnb2api.core

import com.ikoude.cnb2api.data.AccountConfig
import com.ikoude.cnb2api.data.AppSettings
import com.ikoude.cnb2api.data.Bucket
import com.ikoude.cnb2api.data.Ledger
import com.ikoude.cnb2api.data.TrendInfo
import com.ikoude.cnb2api.data.TrendPoint
import com.ikoude.cnb2api.data.Lifecycle
import com.ikoude.cnb2api.data.WorkState
import com.ikoude.cnb2api.net.ApiException
import com.ikoude.cnb2api.net.CnbClient
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest

private const val QUOTA_TTL = 60_000L
private const val HEALTH_TTL = 15_000L
private const val START_COOLDOWN = 60_000L
// 提交启动后平台进入 running 可能 30–90s；期间 /workspace/list 仍可能返回旧 closed。
private const val STARTING_GRACE = 180_000L

/** 一个账号一个实例：查明工作区事实、限流地查额度、按闸门启动。 */
class Monitor(
    @Volatile var account: AccountConfig,
    private val cnb: CnbClient,
    private val settings: () -> AppSettings,
    private val log: (String) -> Unit,
    private val onRunStarted: (String, Long) -> Unit = { _, _ -> },
    private val onCreditSamples: (String) -> Unit = {},
) {
    val identity: String = "${fingerprint(account.token)}@${account.normalizedRepo}"
    val label: String get() = if (username.isNotBlank()) "$username | ${account.normalizedRepo}" else account.normalizedRepo.ifBlank { "未配置" }

    @Volatile var lifecycle = Lifecycle.ABSENT
    @Volatile var url = ""
    @Volatile var reachable = false
    @Volatile var creditExhausted = false
    @Volatile var broken = false
    @Volatile var starting = false
    @Volatile var noWorkspace = false
    @Volatile var username = ""
    @Volatile var workspaceId = ""
    @Volatile var workspaceBranch = ""
    @Volatile var runningSince = account.runStartedAt
    @Volatile var lastError: String? = null
    @Volatile var lastCheckedAt = 0L
    @Volatile var ledger: Ledger? = null
    @Volatile var lastStartBlockedReason: String? = null

    private var quotaAt = 0L
    private var lastHealthAt = 0L
    private var lastStartAt = 0L
    // 上次已记过的“被拦住”原因；相同原因不重复写日志，避免每轮巡检刷屏。
    private var lastBlockedLogReason: String? = null

    // 额度采样（用量趋势）：内存环形缓冲，进程重启清空。
    private data class CreditSample(val at: Long, val total: Double, val remain: Double)
    private val creditHistory = mutableListOf<CreditSample>()

    init { loadCreditSamples(account.creditSamples) }

    private fun loadCreditSamples(raw: String) {
        if (raw.isBlank()) return
        try {
            val arr = org.json.JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val at = o.optLong("at", 0L); val total = o.optDouble("total", 0.0); val remain = o.optDouble("remain", 0.0)
                if (at > 0 && total.isFinite() && remain.isFinite()) creditHistory.add(CreditSample(at, total, remain))
            }
        } catch (_: Exception) { }
    }

    private fun encodeCreditSamples(): String {
        val arr = org.json.JSONArray()
        synchronized(creditHistory) {
            creditHistory.forEach { s ->
                arr.put(org.json.JSONObject().put("at", s.at).put("total", s.total).put("remain", s.remain))
            }
        }
        return arr.toString()
    }
    private val syncMutex = Mutex()
    private val quotaMutex = Mutex()
    private val startMutex = Mutex()

    private val gatewayPort: Int get() = account.port.takeIf { it > 0 } ?: settings().port
    private val startBranch: String get() = account.branch.ifBlank { settings().branch }
    private val autoStart: Boolean get() = settings().autoStart

    suspend fun sync(reason: String) {
        // 不要因为已有 sync 在跑就直接 return：noteUpstreamFailure/after-start 的补同步会被静默丢掉。
        // withLock 会排队等当前轮结束，再用已失效地址/最新状态重跑一次。
        syncMutex.withLock { runSync(reason) }
    }

    private suspend fun runSync(reason: String) {
        lastCheckedAt = System.currentTimeMillis()
        if (account.token.isBlank()) {
            broken = true
            lastError = "尚未填写 CNB 访问令牌"
            return
        }
        if (!account.normalizedRepo.contains("/")) {
            broken = true
            lastError = "仓库需要 组织/仓库，当前是 ${account.normalizedRepo}"
            return
        }
        try {
            val rows = cnb.listWorkspaces(account.token, account.normalizedRepo)
            val row = cnb.pickWorkspace(rows, startBranch)
            val nextLifecycle = cnb.lifecycleOf(row)
            lifecycle = nextLifecycle
            // 不能用 create_time：那是工作区创建时间，不是本次运行开始时间。
            // 平台没有明确的 start_time 时，以本 App 首次观察到 RUNNING 的时刻为起点。
            if (nextLifecycle == Lifecycle.RUNNING) {
                val platformStart = row?.let { parseStartTime(it) } ?: 0L
                if (platformStart > 0) {
                    if (runningSince != platformStart) onRunStarted(identity, platformStart)
                    runningSince = platformStart
                } else if (runningSince <= 0L) {
                    runningSince = System.currentTimeMillis()
                    onRunStarted(identity, runningSince)
                }
            } else if (runningSince != 0L) {
                runningSince = 0L
                onRunStarted(identity, 0L)
            }

            if (row == null) {
                // 已提交创建、平台尚未生成工作区记录：保持“启动中”，不要 clearWorkspace 清掉 starting。
                if (starting && System.currentTimeMillis() - lastStartAt < STARTING_GRACE) {
                    lastError = "已提交启动 · 等待工作区就绪"
                    return
                }
                clearWorkspace()
                broken = !cnb.repoExists(account.token, account.normalizedRepo)
                if (broken) {
                    lastError = "仓库 ${account.normalizedRepo} 不存在，或令牌无权访问"
                    return
                }
                lastError = "该仓库还没有工作区"
                if (autoStart) {
                    noWorkspace = true
                    startIfAllowed("create")
                }
                return
            }

            noWorkspace = false
            workspaceId = row.optString("sn", "")
            workspaceBranch = row.optString("branch", "").ifBlank { startBranch }
            broken = false
            if (username.isBlank()) username = cnb.whoAmI(account.token) ?: ""

            if (lifecycle == Lifecycle.PENDING) {
                starting = true
                lastStartAt = System.currentTimeMillis()
                url = ""
                reachable = false
                lastError = "已提交启动 · 等待工作区就绪"
                return
            }
            if (lifecycle != Lifecycle.RUNNING) {
                url = ""
                reachable = false
                // 刚提交启动，CNB /workspace/list 可能仍返回旧的 closed 直到真正 running：
                // 这段窗口里保持“启动中”，且绝不再提交一次启动。
                if (starting && System.currentTimeMillis() - lastStartAt < STARTING_GRACE) {
                    lastError = "已提交启动 · 等待工作区就绪"
                    return
                }
                starting = false
                lastError = "工作区已停止"
                if (autoStart) {
                    if (!startIfAllowed("restart")) {
                        lastStartBlockedReason?.let { lastError = it }
                    }
                } else {
                    quota().let { creditExhausted = QuotaMath.isExhausted(it) }
                }
                return
            }

            starting = false
            // 每次巡检都重新解析地址：工作区重启后地址会变，复用旧地址会导致后续请求连不上。
            val next = cnb.resolveUrl(account.token, account.normalizedRepo, workspaceId, gatewayPort)
            if (next.isNullOrBlank()) {
                reachable = false
                lastError = "工作区在运行，但取不到网关地址 · 日志可能尚未输出，或日志接口暂时不可用"
                return
            }
            if (next != url) lastHealthAt = 0
            url = next
            reachable = probe()
            lastError = if (reachable) null else "工作区在运行，但网关地址连不上"
            if (reachable) {
                if (System.currentTimeMillis() - quotaAt >= QUOTA_TTL) quota()
            }
        } catch (e: ApiException) {
            reachable = false
            lastError = cnb.describe(e)
            if (e.permission || e.status == 401 || e.frozen) broken = true
        } catch (e: Exception) {
            reachable = false
            lastError = cnb.describe(e)
        }
    }

    private fun clearWorkspace() {
        workspaceId = ""
        workspaceBranch = ""
        runningSince = 0
        onRunStarted(identity, 0L)
        url = ""
        reachable = false
        starting = false
    }

    /** 优先明确 start_time 字段；平台没有时退回 create_time 近似（CNB 现无 start_time）。 */
    private fun parseStartTime(row: org.json.JSONObject): Long {
        for (key in listOf("start_time", "startTime", "started_at", "startedAt", "last_start_time", "lastStartedAt", "create_time", "createTime")) {
            val raw = row.opt(key) ?: continue
            val v = when (raw) {
                is Number -> raw.toLong()
                is String -> raw.toLongOrNull() ?: try { java.time.Instant.parse(raw).toEpochMilli() } catch (e: Exception) { 0L }
                else -> 0L
            }
            if (v > 0) return v
        }
        return 0L
    }

    suspend fun probe(force: Boolean = false): Boolean {
        if (url.isBlank()) return false
        if (!force && reachable && System.currentTimeMillis() - lastHealthAt < HEALTH_TTL) return true
        val ok = cnb.healthy(url, 8000)
        lastHealthAt = System.currentTimeMillis()
        return ok
    }

    suspend fun quota(force: Boolean = false): Ledger {
        val org = account.normalizedRepo.substringBefore("/")
        if (org.isBlank() || account.token.isBlank()) return Ledger(failures = listOf("令牌或仓库尚未配置"))
        if (!force && ledger != null && System.currentTimeMillis() - quotaAt < QUOTA_TTL) return ledger!!
        return quotaMutex.withLock {
            // 拿到锁后重查缓存：并发调用者应当等这次真实查询，而不是拿到空账。
            if (!force && ledger != null && System.currentTimeMillis() - quotaAt < QUOTA_TTL) {
                return@withLock ledger!!
            }
            val raw = cnb.readQuota(account.token, org, if (force) 20_000 else 8_000)
            ledger = raw
            quotaAt = System.currentTimeMillis()
            creditExhausted = QuotaMath.isExhausted(raw)
            recordCreditSample(raw.credit)
            raw
        }
    }

    suspend fun startIfAllowed(intent: String, forceQuota: Boolean = false): Boolean {
        if (startMutex.isLocked) return false
        return startMutex.withLock {
            lastStartBlockedReason = null
            if (System.currentTimeMillis() - lastStartAt < START_COOLDOWN) return@withLock true
            beginStart(intent, forceQuota)
        }
    }

    /** 同一原因只记一次；状态变化或解除后再记，避免每轮巡检重复刷屏。 */
    private fun logBlockedOnce(reason: String) {
        lastStartBlockedReason = reason
        if (lastBlockedLogReason != reason) {
            lastBlockedLogReason = reason
            log("[$label] $reason")
        }
    }

    private suspend fun beginStart(intent: String, forceQuota: Boolean): Boolean {
        val q = try { quota(forceQuota) } catch (e: Exception) { null }
        if (QuotaMath.isExhausted(q)) {
            creditExhausted = true
            logBlockedOnce("AI credits 已用尽 · 额度恢复后会自动启动")
            return false
        }
        val floor = settings().creditFloorPercent
        val ratio = q?.credit?.remainPercent
        if (floor > 0 && ratio != null && ratio < floor) {
            logBlockedOnce("余额低于保底线 $floor% · 停止使用这个账号（可用 ${String.format(java.util.Locale.US, "%.2f", ratio)}%）")
            return false
        }
        q?.failures?.firstOrNull { it.contains("冻结") }?.let { logBlockedOnce(it); return false }
        QuotaMath.coreHoursShortage(q)?.let { logBlockedOnce(it); return false }
        // 不再被拦，重置去重状态，允许下次再次拦截时重新记录。
        lastBlockedLogReason = null
        return try {
            cnb.startWorkspace(account.token, account.normalizedRepo, startBranch)
            lastStartAt = System.currentTimeMillis()
            starting = true
            lastError = "已提交启动 · 网关通常 30–90 秒内就绪"
            log("[$label] ${if (intent == "create") "正在创建工作区" else "工作区已停止 · 正在启动"}")
            true
        } catch (e: ApiException) {
            val msg = if (e.permission) {
                "无法自动启动 · 令牌缺少 repo-cnb-trigger:rw · 地址仍会跟随"
            } else {
                "启动失败 · ${cnb.describe(e)}"
            }
            lastError = msg
            logBlockedOnce(msg)
            false
        } catch (e: Exception) {
            val msg = "启动失败 · ${cnb.describe(e)}"
            lastError = msg
            logBlockedOnce(msg)
            false
        }
    }

    /** 重启工作区：/workspace/stop → 等旧实例不再 running → /workspace/start 原分支。 */
    suspend fun restartWorkspace(): String {
        if (account.token.isBlank()) return "尚未填写 CNB 访问令牌"
        // 锁外做 sync/quota：避免与 runSync→startIfAllowed 的 syncMutex/startMutex 形成锁序环。
        if (workspaceId.isBlank()) sync("restart-pre")
        val q = try { quota(true) } catch (_: Exception) { null }
        if (QuotaMath.isExhausted(q)) {
            creditExhausted = true
            lastError = "重启失败 · AI credits 已用尽"
            return "重启失败 · AI credits 已用尽"
        }
        val floor = settings().creditFloorPercent
        val ratio = q?.credit?.remainPercent
        if (floor > 0 && ratio != null && ratio < floor) {
            lastError = "重启失败 · 余额低于保底线 $floor%"
            return "重启失败 · 余额低于保底线 $floor%"
        }
        q?.failures?.firstOrNull { it.contains("冻结") }?.let { lastError = "重启失败 · $it"; return "重启失败 · $it" }
        QuotaMath.coreHoursShortage(q)?.let { lastError = "重启失败 · $it"; return "重启失败 · $it" }
        return startMutex.withLock { restartWorkspaceLocked() }
    }

    private suspend fun restartWorkspaceLocked(): String {
        try {
            val sn = workspaceId
            if (sn.isBlank()) return "当前没有可重启的工作区"
            cnb.stopWorkspace(account.token, sn)
            log("[$label] 已提交停止工作区，等待关闭…")
            invalidateEndpoint()
            // 进入“启动中”保护窗口：防后台巡检把旧 closed 当停止并重复 startIfAllowed。
            starting = true
            lastStartAt = System.currentTimeMillis()
            lastError = "正在重启工作区…"
            val deadline = System.currentTimeMillis() + 60_000
            var closed = false
            while (System.currentTimeMillis() < deadline) {
                delay(2_000)
                val rows = cnb.listWorkspaces(account.token, account.normalizedRepo)
                val old = rows.firstOrNull { it.optString("sn", "") == sn }
                if (old == null || old.optString("status", "") != "running") { closed = true; break }
            }
            if (!closed) {
                starting = false
                lastStartAt = 0
                lastError = "重启超时 · 工作区还没有停下来，稍后刷新再试"
                log("[$label] $lastError")
                return lastError ?: "重启超时"
            }
            cnb.startWorkspace(account.token, account.normalizedRepo, workspaceBranch.ifBlank { startBranch })
            lastStartAt = System.currentTimeMillis()
            starting = true
            lastStartBlockedReason = null
            lastError = "已提交重启 · 等待工作区就绪"
            log("[$label] 工作区已重新启动")
            return "已提交重启 · 等待 30–90 秒"
        } catch (e: ApiException) {
            starting = false
            lastStartAt = 0
            val msg = if (e.permission) "重启失败 · 令牌缺少 account-engage:rw（停止工作区需要）"
            else "重启失败 · ${cnb.describe(e)}"
            lastError = msg
            log("[$label] $msg")
            return msg
        } catch (e: Exception) {
            starting = false
            lastStartAt = 0
            lastError = "重启失败 · ${cnb.describe(e)}"
            log("[$label] $lastError")
            return lastError ?: "重启失败"
        }
    }

    suspend fun waitUntilReady(budgetMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + budgetMs
        var gap = 700L
        while (System.currentTimeMillis() < deadline) {
            sync("wait")
            if (url.isNotBlank() && reachable) return true
            if (broken || lastStartBlockedReason != null) return false
            delay(gap.coerceAtMost(8000))
            gap = (gap * 2).coerceAtMost(8000)
        }
        return false
    }

    /** 记录一次额度采样：同一总额且间隔 <5 分钟时只更新最后一点；跨月总额变化则另起一段。 */
    private fun recordCreditSample(credit: Bucket?) {
        if (credit == null) return
        val total = credit.total
        val remain = credit.remain
        if (!total.isFinite() || total <= 0.0 || !remain.isFinite()) return
        val now = System.currentTimeMillis()
        synchronized(creditHistory) {
            val last = creditHistory.lastOrNull()
            if (last != null && last.total == total && now - last.at < 5 * 60 * 1000L) {
                // 保留原采样时间，只刷新数值。若把 at 改成 now，最小间隔会被不断重置，
                // 趋势将永远只有一个点。
                creditHistory[creditHistory.size - 1] = CreditSample(last.at, total, remain)
                account = account.copy(creditSamples = encodeCreditSamples())
                onCreditSamples(identity)
                return
            }
            creditHistory.add(CreditSample(now, total, remain))
            while (creditHistory.size > 288) creditHistory.removeAt(0)
            account = account.copy(creditSamples = encodeCreditSamples())
        }
        onCreditSamples(identity)
    }

    /** 生成轻量趋势：最多 48 点，跨度 >=30 分钟才估算日均与可用天数。 */
    private fun trend(): TrendInfo? {
        val seg = synchronized(creditHistory) {
            if (creditHistory.isEmpty()) return null
            val curTotal = creditHistory.last().total
            var start = 0
            for (i in creditHistory.indices.reversed()) {
                if (creditHistory[i].total != curTotal) { start = i + 1; break }
            }
            creditHistory.subList(start, creditHistory.size).toList()
        }
        if (seg.isEmpty()) return null
        val curTotal = seg.last().total
        fun pct(s: CreditSample): Double = if (curTotal > 0) round1((curTotal - s.remain) / curTotal * 100) else 0.0
        val step = maxOf(1, Math.ceil(seg.size / 48.0).toInt())
        val points = mutableListOf<TrendPoint>()
        var i = 0
        while (i < seg.size) { points.add(TrendPoint(seg[i].at, pct(seg[i]))); i += step }
        if (points.last().t != seg.last().at) points.add(TrendPoint(seg.last().at, pct(seg.last())))
        var perDay: Double? = null
        var etaDays: Double? = null
        val first = seg.first(); val last = seg.last()
        val span = last.at - first.at
        if (span >= 30 * 60 * 1000L) {
            val delta = (last.total - last.remain) - (first.total - first.remain)
            if (delta > 0) {
                perDay = round1(delta / (span / 86_400_000.0))
                if (perDay > 0 && last.remain.isFinite()) etaDays = round1((last.remain / perDay).coerceAtLeast(0.0))
            }
        }
        return TrendInfo(points, perDay, etaDays)
    }

    private fun round1(v: Double): Double = kotlin.math.round(v * 10) / 10

    /**
     * 上游连接失败时立即失效当前地址：工作区可能在重启、地址会变，
     * 先清空避免后续请求继续打到旧地址，等重新同步拿到新地址。
     */
    fun invalidateEndpoint() {
        url = ""
        reachable = false
        lastHealthAt = 0
    }
    /** 上游明确返回 402：立即标记额度用尽，等后台强制刷新额度确认。 */
    fun markQuotaExhausted(detail: String = "") {
        creditExhausted = true
        lastError = "AI credits 已用尽 · 上游返回 402" + if (detail.isNotBlank()) " · ${detail.take(120)}" else ""
    }


    /** configure() 复用旧 Monitor 时同步「非身份」账号字段（含新模型字段），不能只改 proxyKey。 */
    fun updateAccountMeta(next: AccountConfig) {
        if (account.repo != next.repo || account.proxyKey != next.proxyKey || account.availableModels != next.availableModels ||
            account.defaultModel != next.defaultModel || account.modelsCheckedAt != next.modelsCheckedAt ||
            account.modelTotal != next.modelTotal || account.creditSamples != next.creditSamples ||
            account.runStartedAt != next.runStartedAt
        ) {
            account = account.copy(
                repo = next.repo,
                proxyKey = next.proxyKey,
                availableModels = next.availableModels,
                defaultModel = next.defaultModel,
                modelsCheckedAt = next.modelsCheckedAt,
                modelTotal = next.modelTotal,
                creditSamples = next.creditSamples,
                runStartedAt = next.runStartedAt,
            )
        }
    }

    fun state(): WorkState = when {
        broken -> WorkState.MISCONFIGURED
        starting || lifecycle == Lifecycle.PENDING ->
            if (creditExhausted) WorkState.NO_CREDIT else WorkState.STARTING
        creditExhausted -> WorkState.NO_CREDIT
        lifecycle == Lifecycle.RUNNING -> if (reachable) WorkState.READY else WorkState.UNREACHABLE
        lifecycle == Lifecycle.STOPPED -> WorkState.STOPPED
        lifecycle == Lifecycle.ABSENT -> WorkState.ABSENT
        else -> WorkState.UNKNOWN
    }

    fun snapshot(active: Boolean, coolingUntil: Long, coolingReason: String) = com.ikoude.cnb2api.data.AccountSnapshot(
        identity = identity,
        label = label,
        repo = account.normalizedRepo,
        org = account.normalizedRepo.substringBefore("/"),
        state = state(),
        url = url,
        host = com.ikoude.cnb2api.data.hostOf(url),
        workspaceId = workspaceId,
        branch = workspaceBranch.ifBlank { startBranch },
        runningSince = runningSince,
        lastError = lastError,
        lastCheckedAt = lastCheckedAt,
        active = active,
        usable = AccountPicker.canServe(this, settings().creditFloorPercent),
        lowCredit = (ledger?.credit?.remainPercent ?: 101.0) < settings().lowCreditPercent,
        belowFloor = AccountPicker.creditState(this, settings().creditFloorPercent).belowFloor,
        ledger = ledger,
        trend = trend(),
        availableModels = account.availableModels,
        defaultModel = account.defaultModel,
        modelsCheckedAt = account.modelsCheckedAt,
        modelTotal = account.modelTotal,
        coolingUntil = coolingUntil,
        coolingReason = coolingReason,
        notice = QuotaMath.renderNotice(
            settings().lowCreditMessage,
            QuotaMath.noticeVars(label, ledger, settings().lowCreditPercent),
        ),
        canStart = !broken && lifecycle != Lifecycle.RUNNING && !starting,
    )

    companion object {
        fun fingerprint(token: String): String {
            if (token.isBlank()) return "none"
            val digest = MessageDigest.getInstance("SHA-256").digest(token.toByteArray())
            return digest.take(6).joinToString("") { "%02x".format(it) }
        }
    }
}
