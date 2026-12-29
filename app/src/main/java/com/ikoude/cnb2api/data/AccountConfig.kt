package com.ikoude.cnb2api.data

/** 一个 CNB 账号。身份 = 令牌指纹 + 仓库；PROXY_KEY 按仓库单独保存。 */
data class AccountConfig(
    val token: String = "",
    val repo: String = "",
    val proxyKey: String = "",
    val branch: String = "",
    val port: Int = 0,
    /** 本次观察到工作区进入运行状态的时刻；0 表示未运行。 */
    val runStartedAt: Long = 0L,
    /** 该账号工作区网关 /v1/models 探测到的模型 id 列表（仅本地保存）。 */
    val availableModels: List<String> = emptyList(),
    /** 该账号的默认模型（仅本地保存）。 */
    val defaultModel: String = "",
    /** 上次探测模型的时间戳，0 表示从未探测。 */
    val modelsCheckedAt: Long = 0L,
    /** /v1/models 返回的模型总数（可用模型 / 总数 的进度用）。 */
    val modelTotal: Int = 0,
    /** 用量趋势采样（本地持久化，JSON 字符串；App 重启后仍可画图）。 */
    val creditSamples: String = "",
) {
    val normalizedRepo: String get() = normalizeRepo(repo)
    val org: String get() = normalizedRepo.substringBefore("/")
    val valid: Boolean get() = token.isNotBlank() && normalizedRepo.contains("/") && !token.startsWith("sk-")
}

/** 全局设置。对应 DSH 插件 Config 的全局项。 */
data class AppSettings(
    /** 网关对外的模型名：/v1/models 唯一返回的名称，客户端传它时由 App 映射为命中账号的 defaultModel。 */
    val gatewayName: String = "routing group",
    val models: String = "deepseek-v4.1-flash",
    val checkSeconds: Int = 120,
    val autoStart: Boolean = true,
    val branch: String = "main",
    val port: Int = 9001,
    val gatewayPort: Int = 41729,
    val gatewayKey: String = "",
    val lowCreditPercent: Int = 5,
    val creditFloorPercent: Int = 1,
    val lowCreditMessage: String = "",
    val accent: String = "blue",
    val appearance: String = "system",
    val listenHost: String = "0.0.0.0",
    val gatewayAutoStart: Boolean = true,
    val tabOrder: String = "dashboard,accounts,settings,logs,about",
    val hiddenTabs: String = "",
    val routing: String = "credit",
    val onRateLimit: String = "switch",
    val webdavUrl: String = "",
    val webdavUser: String = "",
    val webdavPassword: String = "",
    val autoBackup: Boolean = false,
    val autoBackupEveryHours: Int = 0,
    val backupPassword: String = "",
    /** 项目在线设备统计服务根地址；留空关闭匿名心跳与在线计数。 */
    val onlineCounterUrl: String = "",
) {
    val gatewayNameSafe: String get() = gatewayName.trim().ifBlank { "routing group" }
    val modelList: List<String>
        get() = models.split(",").map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            .ifEmpty { listOf("deepseek-v4.1-flash") }
    val checkSecondsSafe: Int get() = checkSeconds.coerceAtLeast(30)
}

/** 组织名合法字符：字母数字与 . _ -，且 . _ - 不能在首尾。 */
private val ORG_NAME = Regex("""^[A-Za-z0-9](?:[A-Za-z0-9._-]*[A-Za-z0-9])?$""")

fun isOrgName(name: String): Boolean = ORG_NAME.matches(name)

/** 从 org/repo 取组织名，不合法返回空串。 */
fun orgOf(slug: String): String {
    val first = slug.substringBefore("/")
    return if (isOrgName(first)) first else ""
}

/** 与 lib/address.mjs 的 parseRepo 同口径。 */
fun normalizeRepo(input: String): String {
    var s = input.trim()
    if (s.isEmpty()) return ""
    val explicitUrl = Regex("""^[a-z][a-z0-9+.-]*://""", RegexOption.IGNORE_CASE).containsMatchIn(s)
    s = s.replace(Regex("""^[a-z][a-z0-9+.-]*://""", RegexOption.IGNORE_CASE), "")
    s = s.replace(Regex("""^git@[^:]+:""", RegexOption.IGNORE_CASE), "")
    s = s.replace(Regex("""^/+"""), "")
    // 只有显式 URL，或「剥掉主机名后还剩两段以上」时才按主机名剥。
    // acme.com/gateway 里 acme.com 本身是合法组织名，不能当域名剥掉。
    val host = Regex("""^([^/?#]+)\.([a-z]{2,})/(.*)$""", RegexOption.IGNORE_CASE).find(s)
    if (host != null) {
        val rest = host.groupValues[3]
        val segs = rest.split('/').filter { it.isNotEmpty() }
        if (explicitUrl || segs.size >= 2) s = rest.trimStart('/')
    }
    val m = Regex("""^([^/?#]*)/+(.*)$""").find(s)
    if (m == null) {
        val bare = s.replace(Regex("""\.git$""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""[/?#].*$"""), "")
        return if (Regex("""^[\w.-]+$""").matches(bare)) bare else ""
    }
    val org = m.groupValues[1].replace(Regex("""\.git$""", RegexOption.IGNORE_CASE), "")
    val rest = m.groupValues[2].trimStart('/')
    val repo = Regex("""^[^/?#]+""").find(rest)?.value
        ?.replace(Regex("""\.git$""", RegexOption.IGNORE_CASE), "") ?: ""
    if (org.isEmpty()) return ""
    if (repo.isEmpty()) return if (isOrgName(org)) org else ""
    return "$org/$repo"
}

/** 工作区记录归属仓库：只取 org/repo 两段，repo_url 可能带尾巴。 */
fun repoOfRecord(slug: String, repoUrl: String): String {
    val s = slug.trim('/')
    if (s.isNotBlank()) return s
    return repoUrl.replace(Regex("""^https?://[^/]+/"""), "")
        .replace(Regex("""\.git$"""), "")
        .split('/').filter { it.isNotBlank() }.take(2).joinToString("/")
}
