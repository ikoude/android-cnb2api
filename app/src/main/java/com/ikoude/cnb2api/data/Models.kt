package com.ikoude.cnb2api.data

enum class Lifecycle { ABSENT, PENDING, RUNNING, STOPPED }

enum class WorkState {
    READY, NO_CREDIT, UNREACHABLE, STOPPED, ABSENT, STARTING, MISCONFIGURED, UNKNOWN;

    val badge: String get() = when (this) {
        READY -> "就绪"
        NO_CREDIT -> "无额"
        UNREACHABLE -> "掉线"
        STOPPED -> "停止"
        ABSENT -> "未建"
        STARTING -> "启动"
        MISCONFIGURED -> "异常"
        UNKNOWN -> "识别"
    }
}

/** 一笔额度。usedPercent 用「已用 + 冻结」占总额算——冻结在那一刻已不可用。 */
data class Bucket(
    val total: Double,
    val used: Double?,
    val frozen: Double,
    val remain: Double,
    val base: Double,
    val bonus: Double?,
    val bonusLabel: String?,
    val bonusExpired: Boolean,
    val usedPercent: Double?,
) {
    val consumed: Double get() = (used ?: 0.0) + frozen
    val exhausted: Boolean get() = remain <= 0.0
    val remainPercent: Double? get() = if (total > 0) (remain / total * 100).coerceIn(0.0, 100.0) else null
}

enum class LogLevel { INFO, WARN, ERROR }

data class LogLine(val time: String, val text: String, val level: LogLevel)

data class OrgOption(val name: String, val personal: Boolean, val credit: Bucket?)

/** 添加账号的仓库候选：是否已有运行中的工作区，以及该工作区分支（用于回填「分支」）。 */
data class RepoOption(val repo: String, val running: Boolean = false, val branch: String = "")

data class Ledger(
    val credit: Bucket? = null,
    val coreHours: Bucket? = null,
    val failures: List<String> = emptyList(),
)

/** 用量趋势点：t 时间戳，p 已耗百分比（0–100）。 */
data class TrendPoint(val t: Long, val p: Double)

/** 用量趋势：折线点 + 日均消耗 + 预计可用天数（样本不足时后两者为空）。 */
data class TrendInfo(
    val points: List<TrendPoint> = emptyList(),
    val perDay: Double? = null,
    val etaDays: Double? = null,
)

/** 自然月结算（CNB 按北京时间、自然月重置）。 */
data class MonthPeriod(val resetDate: String, val daysLeft: Int)

fun monthPeriod(now: Long = System.currentTimeMillis()): MonthPeriod {
    val zone = java.time.ZoneOffset.ofHours(8)
    val local = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val lastDay = local.lengthOfMonth()
    val daysLeft = (lastDay - local.dayOfMonth).coerceAtLeast(0)
    val reset = local.withDayOfMonth(lastDay).plusDays(1)
    return MonthPeriod(reset.toString(), daysLeft)
}

/** 界面与 /status 共用的账号快照；字段与 DSH 插件 describe() 对齐。 */
data class AccountSnapshot(
    val identity: String,
    val label: String,
    val repo: String,
    val org: String,
    val state: WorkState,
    val url: String,
    val host: String,
    val workspaceId: String,
    val branch: String,
    val runningSince: Long,
    val lastError: String?,
    val lastCheckedAt: Long,
    val active: Boolean,
    val usable: Boolean,
    val lowCredit: Boolean,
    val belowFloor: Boolean,
    val ledger: Ledger?,
    val trend: TrendInfo? = null,
    val availableModels: List<String> = emptyList(),
    val defaultModel: String = "",
    val modelsCheckedAt: Long = 0L,
    val modelTotal: Int = 0,
    /** 冷却结束的绝对时间戳（0 表示未冷却）；不在快照里放“剩余毫秒”，否则每秒都变会导致无谓重组。 */
    val coolingUntil: Long,
    val coolingReason: String,
    val notice: String,
    val canStart: Boolean,
) {
    val detail: String
        get() = buildList {
            if (host.isNotBlank()) add(maskHost(host))
            if (branch.isNotBlank()) add(branch)
            if (workspaceId.isNotBlank()) add("实例 $workspaceId")
            val uptime = formatUptime(runningSince)
            if (uptime.isNotBlank()) add("运行 $uptime")
        }.joinToString(" · ")
}

data class GatewayAddress(
    val family: String,
    val detail: String,
    val url: String,
    val primary: Boolean = false,
    /** 给用户看的可访问范围说明，例如「仅本机」「局域网可用」。 */
    val note: String = "",
    /** local / lan / mobile，用于界面分组和文案。 */
    val kind: String = "",
)

data class GatewayStats(
    val listening: Boolean = false,
    val port: Int = 0,
    val localUrl: String = "",
    val ipv4: List<String> = emptyList(),
    val ipv6: List<String> = emptyList(),
    val entries: List<GatewayAddress> = emptyList(),
    val listenHost: String = "0.0.0.0",
    val key: String = "",
    val requests: Long = 0,
    val refused: Long = 0,
    val failures: Long = 0,
    val failovers: Long = 0,
    val startedAt: Long = 0,
)

data class AppSnapshot(
    val accounts: List<AccountSnapshot> = emptyList(),
    val stats: GatewayStats = GatewayStats(),
    val settings: AppSettings = AppSettings(),
    val logs: List<LogLine> = emptyList(),
    /** 本项目 App 在线设备数；null 表示未配置/未知。 */
    val onlineDevices: Int? = null,
)

fun formatUptime(since: Long, now: Long = System.currentTimeMillis()): String {
    if (since <= 0) return ""
    val minutes = ((now - since) / 60000).coerceAtLeast(0)
    val hours = minutes / 60
    val days = hours / 24
    return when {
        days > 0 -> "${days}d${hours % 24}h"
        hours > 0 -> "${hours}h" + if (minutes % 60 > 0) "${minutes % 60}m" else ""
        else -> "${minutes}m"
    }
}

fun num1(v: Double?): String {
    if (v == null) return "?"
    val r = kotlin.math.round(v * 10) / 10
    return if (r == r.toLong().toDouble()) r.toLong().toString() else String.format(java.util.Locale.US, "%.1f", r)
}

fun maskHost(input: String): String {
    val host = input.substringAfter("://").substringBefore("/").substringBefore("?")
    if (host.isEmpty()) return ""
    val m = Regex("""^([^-]+)-(\d+\..+)$""").find(host)
    if (m != null) return "${m.groupValues[1].take(4)}****-${m.groupValues[2]}"
    if (host.length <= 10) return host
    return "${host.take(4)}****${host.takeLast(4)}"
}

fun hostOf(url: String): String = try {
    java.net.URI(url).host ?: url
} catch (e: Exception) {
    url
}
