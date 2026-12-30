package com.ikoude.cnb2api.net

import com.ikoude.cnb2api.data.Lifecycle
import com.ikoude.cnb2api.data.OrgOption
import com.ikoude.cnb2api.data.Ledger
import com.ikoude.cnb2api.data.RepoOption
import com.ikoude.cnb2api.data.isOrgName
import com.ikoude.cnb2api.data.orgOf
import com.ikoude.cnb2api.data.repoOfRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.time.Instant
import java.util.concurrent.TimeUnit

/** /workspace/start 可能 HTTP 200 但 body 是 `done\nPipeline prepare error: ...`：解析成可读错误。 */
internal fun pipelinePrepareError(text: String): String? {
    val t = text.replace("\r", " ").trim()
    if (!t.contains("Pipeline prepare error", ignoreCase = true)) return null
    if (t.contains("pre-freezing", ignoreCase = true) || t.contains("预冻结")) {
        val nums = Regex("""([0-9]+(?:\.[0-9]+)?)\s*min""").find(t)?.groupValues?.get(1)
        val h = Regex("""([0-9]+(?:\.[0-9]+)?)\s*core-hours""", RegexOption.IGNORE_CASE).find(t)?.groupValues?.get(1)
            ?: Regex("""([0-9]+(?:\.[0-9]+)?)\s*核时""").find(t)?.groupValues?.get(1)
        val p = listOfNotNull(
            nums?.let { "冻结 ${it} 分钟" },
            h?.let { "约 ${it} 核时" },
        ).joinToString("，")
        return "根组织 CPU 核时不足，无法预冻结工作区（$p）· 请联系根组织管理员提升配额"
    }
    val detail = t.substringAfter("Pipeline prepare error", t).trim().trim(':', '：').replace(Regex("""\s+"""), " ").take(200)
    return "平台准备失败 · $detail"
}

class ApiException(
    message: String,
    val status: Int = 0,
    val scopes: List<String> = emptyList(),
    val frozen: Boolean = false,
) : Exception(message) {
    val permission: Boolean get() = scopes.isNotEmpty()
}

/** CNB 403 errcode 10002/10005 等「冻结」错误：别当权限不足/额度不足。 */
internal fun frozenErrorMessage(text: String): String? {
    val j = runCatching { JSONObject(text.trim()) }.getOrNull() ?: return null
    val msg = j.optString("errmsg")
    val code = j.optInt("errcode", 0)
    val lower = msg.lowercase()
    return when {
        code == 10005 || (lower.contains("root group") && lower.contains("frozen")) ->
            "根组织已被冻结（$msg）· 请联系根组织管理员解冻"
        code == 10002 || lower.contains("user has been frozen") || (lower.contains("user") && lower.contains("frozen")) ->
            "CNB 用户已被冻结（$msg）· 请联系管理员解冻"
        lower.contains("frozen") || msg.contains("冻结") ->
            "账号相关资源已被冻结（$msg）· 请联系管理员"
        else -> null
    }
}

/**
 * CNB OpenAPI。三条实测口径与插件一致：
 *  /workspace/list 不带 slug 拉全量再本地筛；只有 404 才算仓库不存在；
 *  403 且带 Missing required scopes 才是权限问题。
 */
class CnbClient(private val apiBase: String = "https://api.cnb.cool") {

    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val http = OkHttpClient.Builder()
        .callTimeout(30, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private suspend fun get(path: String, token: String, timeoutMs: Long = 30_000): String =
        withContext(Dispatchers.IO) {
            val client = clientFor(timeoutMs)
            val req = Request.Builder().url(apiBase + path)
                .header("Authorization", "Bearer $token").header("Accept", "application/json").build()
            client.newCall(req).execute().use { res ->
                val text = res.body?.string().orEmpty()
                if (!res.isSuccessful) throw toException(res.code, path, text)
                text
            }
        }

    private suspend fun post(path: String, token: String, body: String, timeoutMs: Long): String =
        withContext(Dispatchers.IO) {
            val client = clientFor(timeoutMs)
            val req = Request.Builder().url(apiBase + path)
                .header("Authorization", "Bearer $token").header("Accept", "application/json")
                .post(body.toRequestBody(jsonType)).build()
            client.newCall(req).execute().use { res ->
                val text = res.body?.string().orEmpty()
                if (!res.isSuccessful) throw toException(res.code, path, text)
                text
            }
        }

    // 按超时档位缓存 client，避免每次请求都 newBuilder().build()。
    private val timedClients = java.util.concurrent.ConcurrentHashMap<Long, OkHttpClient>()

    private fun clientFor(ms: Long): OkHttpClient =
        if (ms == 30_000L) http
        else timedClients.getOrPut(ms) { http.newBuilder().callTimeout(ms, TimeUnit.MILLISECONDS).build() }

    // ---------- 错误 ----------

    private val scopeRegex = Regex("""Missing required scopes?:\s*([a-z0-9:,\s_-]+)""", RegexOption.IGNORE_CASE)

    private fun parseScopes(text: String): List<String> =
        scopeRegex.find(text)?.groupValues?.getOrNull(1)
            ?.split(Regex("""[,\s]+"""))?.filter { it.isNotBlank() } ?: emptyList()

    private fun toException(code: Int, path: String, text: String): ApiException {
        frozenErrorMessage(text)?.let { return ApiException(it, code, frozen = true) }
        if (code == 403) {
            val scopes = parseScopes(text)
            if (scopes.isNotEmpty()) {
                val labels = mapOf(
                    "repo-cnb-trigger:r" to "读启动日志（唯一地址来源）",
                    "account-engage:r" to "列出工作区",
                    "repo-cnb-trigger:rw" to "启动工作区",
                    "group-resource:r" to "组织额度",
                    "repo-cnb-detail:r" to "工作区详情",
                )
                val parts = scopes.joinToString("；") { "$it（${labels[it] ?: "未知 scope"}）" }
                return ApiException("令牌缺少权限 · $parts · 在 CNB 头像 → 访问令牌中勾选", 403, scopes)
            }
            return ApiException("权限不足（403）· $path", 403)
        }
        val msg = when (code) {
            401 -> "令牌无效或已过期 · 在 CNB 头像 → 访问令牌 重新生成"
            404 -> "不存在或令牌无权访问"
            else -> "$path → HTTP $code${text.take(120).let { if (it.isBlank()) "" else " · $it" }}"
        }
        return ApiException(msg, code)
    }

    fun describe(error: Throwable): String = when (error) {
        is ApiException -> error.message ?: "CNB 接口错误"
        else -> error.message ?: "未知错误"
    }

    // ---------- 工作区 ----------

    suspend fun listWorkspaces(token: String, repo: String = ""): List<JSONObject> = withContext(Dispatchers.IO) {
        val all = mutableListOf<JSONObject>()
        val pageSize = 100
        for (page in 1..10) {
            val text = get("/workspace/list?page=$page&page_size=$pageSize", token)
            val t = text.trimStart()
            val obj = if (t.startsWith("[")) null else runCatching { JSONObject(text) }.getOrNull()
            val arr: JSONArray = if (t.startsWith("[")) {
                runCatching { JSONArray(text) }.getOrNull() ?: JSONArray()
            } else {
                obj?.optJSONArray("list") ?: obj?.optJSONArray("data") ?: JSONArray()
            }
            val rows = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            all.addAll(rows)
            if (rows.isEmpty()) break
            val hasMore: Boolean? = if (obj == null) null
                else if (obj.has("hasMore")) obj.optBoolean("hasMore")
                else if (obj.has("has_more")) obj.optBoolean("has_more") else null
            if (hasMore == false) break
            if (hasMore == null && rows.size < pageSize) break
            val total = obj?.optLong("total", -1) ?: -1
            if (total > 0 && all.size >= total) break
        }
        if (repo.isBlank()) return@withContext all.toList()
        val matched = all.filter { repoOfRecord(it.optString("slug", ""), it.optString("repo_url", "")) == repo }
        if (matched.none { it.optString("status", "") == "running" }) {
            // /workspace/list 看不到云原生开发环境（如按组织身份启动的 full 分支）时，
            // 从 vscode Workspace 构建记录里补一条“running”的虚拟工作区。
            return@withContext matched + activeWorkspaceRowsFromBuilds(token, repo)
        }
        matched
    }

    fun pickWorkspace(rows: List<JSONObject>, branch: String = ""): JSONObject? {
        if (rows.isEmpty()) return null
        val wanted = branch.trim()
        val sameBranch = if (wanted.isBlank()) rows
        else rows.filter { it.optString("branch", "").trim().equals(wanted, ignoreCase = true) }
        // 账号配置了分支时优先同分支的工作区；没有该分支的记录才退回全体，避免漏掉可用工作区。
        val candidates = sameBranch.ifEmpty { rows }
        val running = candidates.filter { it.optString("status", "") == "running" }
        val pool = if (running.isNotEmpty()) running else candidates
        return pool.maxByOrNull { tsOf(it) }
    }

    fun lifecycleOf(row: JSONObject?): Lifecycle = when (row?.optString("status", "")) {
        "running" -> Lifecycle.RUNNING
        "building", "pending", "starting" -> Lifecycle.PENDING
        null -> Lifecycle.ABSENT
        else -> Lifecycle.STOPPED
    }

    private fun tsOf(o: JSONObject): Long {
        for (k in listOf("create_time", "createTime", "created_at", "updated_at")) {
            val raw = o.opt(k) ?: continue
            val v = when (raw) {
                is Number -> raw.toLong()
                is String -> raw.toLongOrNull() ?: try { Instant.parse(raw).toEpochMilli() } catch (e: Exception) { 0L }
                else -> 0L
            }
            if (v > 0) return v
        }
        return 0L
    }

    suspend fun repoExists(token: String, repo: String): Boolean {
        if (!repo.contains("/")) return false
        return try {
            get("/$repo", token, 12_000)
            true
        } catch (e: ApiException) {
            e.status != 404
        } catch (e: Exception) {
            true
        }
    }

    suspend fun resolveUrl(token: String, repo: String, sn: String, port: Int): String? =
        urlFromDetail(token, repo, sn, port) ?: urlFromLog(token, repo, sn, port)

    private val uriRegex = Regex("""([a-z0-9][a-z0-9-]*)-(?:\{\{port\}\}|[0-9]+)\.cnb\.run(?![\w.-])""")
    private val templateRegex = Regex("""\{\{\s*port\s*\}\}""", RegexOption.IGNORE_CASE)
    private val ansiRegex = Regex("""\x1B\[[0-9;]*[A-Za-z]""")
    private val logUriRegex = Regex("""PROXY_URI\s*[:=]\s*["']?(https?://\S+)""", RegexOption.IGNORE_CASE)
    private val anyHostRegex = Regex("""([a-z0-9][a-z0-9-]*)-(?:\{\{port\}\}|\d+)\.cnb\.run(?![\w.-])""")

    private fun findGatewayUrl(text: String, port: Int): String? {
        val m = uriRegex.find(text.replace(ansiRegex, "")) ?: return null
        return "https://" + m.value.replace(templateRegex, port.toString())
    }

    suspend fun urlFromDetail(token: String, repo: String, sn: String, port: Int): String? {
        val text = try {
            get("/$repo/-/workspace/detail/${encode(sn)}", token, 12_000)
        } catch (e: Exception) {
            return null
        }
        val j = runCatching { JSONObject(text) }.getOrNull() ?: return null
        for (key in listOf("webide", "jumpUrl", "codebuddyweb", "remoteSsh")) {
            val u = findGatewayUrl(j.optString(key, ""), port)
            if (u != null) return u
        }
        return null
    }

    suspend fun urlFromLog(token: String, repo: String, sn: String, port: Int): String? {
        val text = get("/$repo/-/build/runner/download/log/${encode(sn)}-001", token, 30_000)
            .replace(ansiRegex, "")
        // 先认 PROXY_URI 的几种写法（= / :），取最后一条；日志可能被颜色码夹住，已先剥离。
        for (m in logUriRegex.findAll(text).toList().asReversed()) {
            val raw = m.groupValues[1].trim().trim('"', '\'', '<', '>', ')')
                .trimEnd('.', ',', ';', '/')
            val u = raw.replace(templateRegex, port.toString())
            if (uriRegex.containsMatchIn(u)) return u
        }
        // 兜底：仓库改成直接打印地址（没有 PROXY_URI 前缀/协议）时，取最后出现的网关主机。
        val hosts = anyHostRegex.findAll(text).toList()
        if (hosts.isNotEmpty()) {
            return "https://" + hosts.last().value.replace(templateRegex, port.toString())
        }
        return null
    }

    suspend fun healthy(base: String, timeoutMs: Long = 12_000): Boolean = withContext(Dispatchers.IO) {
        try {
            val client = http.newBuilder().callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .followRedirects(false).build()
            val req = Request.Builder().url("$base/health").build()
            client.newCall(req).execute().use { res ->
                if (res.code != 200) return@use false
                Regex("\"status\"\\s*:\\s*\"ok\"").containsMatchIn(res.body?.string().orEmpty())
            }
        } catch (e: Exception) { false }
    }

    suspend fun startWorkspace(token: String, repo: String, branch: String) {
        val body = JSONObject().put("branch", branch).toString()
        val out = post("/$repo/-/workspace/start", token, body, 60_000)
        pipelinePrepareError(out)?.let { throw ApiException("启动被平台拒绝 · $it") }
    }

    /** 停止/关闭一个云原生开发环境（需要 account-engage:rw）。 */
    suspend fun stopWorkspace(token: String, sn: String) {
        val body = JSONObject().put("sn", sn).toString()
        post("/workspace/stop", token, body, 60_000)
    }

    // ---------- 额度 ----------

    private fun num(v: Any?): Double? = when (v) {
        null -> null
        is Number -> v.toDouble().takeIf { it.isFinite() }
        is JSONObject -> num(v.opt("total"))
        is String -> v.toDoubleOrNull()
        else -> null
    }

    private data class Bonus(val amount: Double, val label: String?, val expired: Boolean)

    private fun bonusOf(j: JSONObject?, key: String, labelKey: String = key): Bonus? {
        if (j == null) return null
        val amount = j.optDouble(key, 0.0)
        if (!amount.isFinite() || amount <= 0) return null
        val expireRaw = j.optString("${labelKey}_expire", "").ifBlank { null }
        val expired = expireRaw?.let {
            if (it.startsWith("9999")) false
            else {
                val t = try { Instant.parse(it).toEpochMilli() } catch (e: Exception) { 0L }
                t > 0 && t < System.currentTimeMillis()
            }
        } ?: false
        return Bonus(amount, j.optString("${labelKey}_desc", "").ifBlank { null }, expired)
    }

    private fun settle(totalRaw: Double?, usedRaw: Double?, frozenRaw: Double?, b: Bonus?, scale: Double): com.ikoude.cnb2api.data.Bucket? {
        if (totalRaw == null) return null
        val spent = usedRaw ?: 0.0
        val held = frozenRaw ?: 0.0
        val bonusRaw = (b?.amount ?: 0.0) * scale
        val baseRaw = (totalRaw - bonusRaw).coerceAtLeast(0.0)
        val remain = (totalRaw - spent - held).coerceAtLeast(0.0)
        val pct = if (totalRaw == 0.0 || usedRaw == null) null
        else ((spent + held) / totalRaw * 100).coerceIn(0.0, 100.0)
        return com.ikoude.cnb2api.data.Bucket(
            total = totalRaw / scale,
            used = usedRaw?.let { it / scale },
            frozen = held / scale,
            remain = remain / scale,
            base = baseRaw / scale,
            bonus = b?.amount,
            bonusLabel = b?.label,
            bonusExpired = b?.expired ?: false,
            usedPercent = pct,
        )
    }

    suspend fun readQuota(token: String, org: String, timeoutMs: Long = 20_000): Ledger = coroutineScope {
        val failures = mutableListOf<String>()
        suspend fun grab(name: String): JSONObject? {
            val text = try {
                get("/$org/-/charge/$name", token, timeoutMs)
            } catch (e: Exception) {
                synchronized(failures) { failures.add(describe(e)) }
                return null
            }
            return runCatching { JSONObject(text) }.getOrElse {
                synchronized(failures) { failures.add("$name 解析失败") }
                null
            }
        }
        val q = async { grab("quota") }
        val v = async { grab("volume") }
        val s = async { grab("special-amount") }
        val quota = q.await(); val volume = v.await(); val special = s.await()
        val credit = settle(
            num(quota?.opt("credit_in_milli")), num(volume?.opt("credit_in_milli")),
            num(volume?.opt("freeze_credit_in_milli")) ?: 0.0,
            bonusOf(special, "credit"), 1000.0,
        )
        val core = settle(
            num(quota?.opt("dev_in_sec")), num(volume?.opt("dev_in_sec")),
            num(volume?.opt("freeze_dev_in_sec")) ?: 0.0,
            bonusOf(special, "compute_develop_corehour", "compute_develop"), 3600.0,
        )
        Ledger(credit, core, failures)
    }

    // ---------- 诊断 / 权限探测 ----------

    /**
     * 权限探测用：成功只取状态码（不读大响应体）；失败读取错误报文并抛 ApiException，
     * 供 probeScopes/probeRepoScopes 从 403 的 Missing required scopes 中提取缺失项。
     */
    private suspend fun statusOf(path: String, token: String, timeoutMs: Long): Int = withContext(Dispatchers.IO) {
        val client = clientFor(timeoutMs)
        val req = Request.Builder().url(apiBase + path)
            .header("Authorization", "Bearer $token").build()
        client.newCall(req).execute().use { res ->
            if (res.isSuccessful) res.code
            else throw toException(res.code, path, res.body?.string().orEmpty())
        }
    }

    /** 严格版 whoAmI：区分 401（令牌无效）与网络/5xx（暂时无法连接）。 */
    suspend fun whoAmIStrict(token: String): String {
        val j = JSONObject(get("/user", token, 12_000))
        return j.optString("username", "").ifBlank { j.optString("id", "") }
    }

    /** 探测无需仓库即可判定的 scope：account-engage:r / group-resource:r。 */
    suspend fun probeScopes(token: String, org: String): List<String> {
        val missing = linkedSetOf<String>()
        suspend fun attempt(path: String) {
            try {
                statusOf(path, token, 10_000)
            } catch (e: ApiException) {
                if (e.permission) missing.addAll(e.scopes)
            } catch (e: Exception) { /* 网络错误不误判 */ }
        }
        attempt("/workspace/list?page=1&page_size=1")
        if (org.isNotBlank()) attempt("/$org/-/charge/quota")
        return missing.toList()
    }

    /** 探测仓库级只读 scope；没有工作区/无法判定时返回 null（界面应显示「待仓库校验」）。 */
    suspend fun probeRepoScopes(token: String, repo: String): List<String>? {
        if (!repo.contains("/")) return null
        val sn = try {
            pickWorkspace(listWorkspaces(token, repo))?.optString("sn", "").orEmpty()
        } catch (e: Exception) { "" }
        if (sn.isBlank()) return null
        val missing = linkedSetOf<String>()
        suspend fun attempt(path: String) {
            try {
                statusOf(path, token, 12_000)
            } catch (e: ApiException) {
                if (e.permission) missing.addAll(e.scopes)
            } catch (e: Exception) { }
        }
        attempt("/$repo/-/workspace/detail/${encode(sn)}")
        attempt("/$repo/-/build/runner/download/log/${encode(sn)}-001")
        return missing.toList()
    }

    // ---------- 登录辅助 ----------

    suspend fun whoAmI(token: String): String? = try {
        val j = JSONObject(get("/user", token, 12_000))
        j.optString("username", "").ifBlank { null }
    } catch (e: Exception) { null }

    suspend fun listRepos(token: String): List<String> = try {
        val out = linkedSetOf<String>()
        val pageSize = 100
        for (page in 1..20) {
            val text = get("/user/repos?page=$page&page_size=$pageSize", token, 15_000)
            val t = text.trimStart()
            val obj = if (t.startsWith("[")) null else runCatching { JSONObject(text) }.getOrNull()
            val arr: JSONArray = if (t.startsWith("[")) {
                runCatching { JSONArray(text) }.getOrNull() ?: JSONArray()
            } else {
                obj?.optJSONArray("list") ?: obj?.optJSONArray("data") ?: JSONArray()
            }
            val rows = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            for (o in rows) {
                val path = o.optString("path", "").ifBlank {
                    val owner = o.optString("owner", "")
                    val name = o.optString("name", "")
                    if (owner.isNotBlank() && name.isNotBlank()) "$owner/$name" else name
                }
                val repo = com.ikoude.cnb2api.data.normalizeRepo(path)
                if (repo.isNotBlank()) out.add(repo)
            }
            if (rows.isEmpty()) break
            val hasMore: Boolean? = if (obj == null) null
                else if (obj.has("hasMore")) obj.optBoolean("hasMore")
                else if (obj.has("has_more")) obj.optBoolean("has_more") else null
            if (hasMore == false) break
            if (hasMore == null && rows.size < pageSize) break
            val total = obj?.optLong("total", -1) ?: -1
            if (total > 0 && out.size >= total) break
        }
        out.toList()
    } catch (e: Exception) { emptyList() }

    suspend fun listOrgs(token: String, knownUsername: String? = null): List<String> {
        val out = linkedSetOf<String>()
        val repos = listRepos(token)
        for (repo in repos) orgOf(repo).takeIf { it.isNotBlank() }?.let { out.add(it) }
        try {
            val username = knownUsername?.trim().orEmpty().ifBlank { whoAmI(token).orEmpty() }
            // 用户名只在它自己名下确有仓库时才作为命名空间列出（个人空间）。
            if (isOrgName(username) && repos.any { orgOf(it) == username }) out.add(username)
        } catch (_: Exception) { }
        try {
            val pageSize = 50
            for (page in 1..20) {
                val text = get("/user/groups?page=$page&page_size=$pageSize", token, 12_000)
                val t = text.trimStart()
                val obj = if (t.startsWith("[")) null else runCatching { JSONObject(text) }.getOrNull()
                val arr: JSONArray = if (t.startsWith("[")) {
                    runCatching { JSONArray(text) }.getOrNull() ?: JSONArray()
                } else {
                    obj?.optJSONArray("list") ?: obj?.optJSONArray("data") ?: JSONArray()
                }
                val rows = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
                for (o in rows) {
                    val name = o.optString("path", "").ifBlank { o.optString("name", "") }
                        .trim().trim('/')
                    if (name.isBlank() || name.contains('/')) continue
                    if (isOrgName(name)) out.add(name)
                }
                if (rows.isEmpty()) break
                val hasMore: Boolean? = if (obj == null) null
                    else if (obj.has("hasMore")) obj.optBoolean("hasMore")
                    else if (obj.has("has_more")) obj.optBoolean("has_more") else null
                if (hasMore == false) break
                if (hasMore == null && rows.size < pageSize) break
            }
        } catch (_: Exception) { }
        return out.toList()
    }

    suspend fun listOrgDetails(token: String): List<OrgOption> = coroutineScope {
        val me = whoAmI(token)
        val names = listOrgs(token, me)
        names.map { name ->
            async {
                val credit = try { readQuota(token, name, 6_000).credit } catch (e: Exception) { null }
                OrgOption(name = name, personal = me != null && name == me, credit = credit)
            }
        }.map { it.await() }
    }

    /**
     * 验证 PROXY_KEY：先找到工作区网关，再用 /v1/models 试一次鉴权。
     * 返回 null 表示通过；否则是一句可直接展示的原因。
     */
    /** 取该仓库当前工作区的网关地址（供向导里临时探测模型用）。 */
    suspend fun workspaceGatewayUrl(token: String, repo: String, port: Int, branch: String = ""): String? {
        val slug = com.ikoude.cnb2api.data.normalizeRepo(repo)
        if (!slug.contains("/")) return null
        return try {
            val row = pickWorkspace(listWorkspaces(token, slug), branch) ?: return null
            val sn = row.optString("sn", "")
            if (sn.isBlank()) null else resolveUrl(token, slug, sn, port)
        } catch (e: Exception) { null }
    }

    suspend fun verifyProxyKey(token: String, repo: String, proxyKey: String, port: Int, branch: String = ""): String? {
        val slug = com.ikoude.cnb2api.data.normalizeRepo(repo)
        if (!slug.contains("/")) return "仓库需要 组织/仓库"
        return try {
            val row = pickWorkspace(listWorkspaces(token, slug), branch) ?: return "该仓库还没有工作区，启动后再验证"
            val sn = row.optString("sn", "")
            if (sn.isBlank()) return "工作区编号缺失"
            val url = resolveUrl(token, slug, sn, port) ?: return "取不到工作区地址，稍后再验证"
            if (!healthy(url, 8_000)) return "工作区网关不可用，暂时无法验证密钥"
            withContext(Dispatchers.IO) {
                val req = Request.Builder().url("$url/v1/models")
                    .header("Authorization", "Bearer $proxyKey")
                    .header("Accept", "application/json").build()
                http.newBuilder().callTimeout(12, TimeUnit.SECONDS).build()
                    .newCall(req).execute().use { res ->
                        when {
                            res.isSuccessful -> null
                            res.code == 401 || res.code == 403 ->
                                "网关拒绝了这个密钥 · 核对仓库 .cnb.yml 里 env 的 PROXY_KEY"
                            else -> explainUpstreamError(res.code, res.body?.string().orEmpty())
                        }
                    }
            }
        } catch (e: Exception) {
            "无法验证密钥 · ${e.message ?: "网络错误"}"
        }
    }

    /**
     * 探测某个账号工作区网关的实际模型清单：GET <url>/v1/models，Bearer 该账号的 PROXY_KEY。
     * 只在用户点「探测模型」/刷新模型时调用，不会消耗额度（/v1/models 不需额度）。
     */
    suspend fun fetchModels(url: String, proxyKey: String): List<String> {
        val base = url.trim().trimEnd('/')
        if (base.isBlank()) throw IllegalStateException("工作区地址为空")
        if (proxyKey.isBlank()) throw IllegalStateException("未配置 PROXY_KEY")
        val req = Request.Builder().url("$base/v1/models")
            .header("Authorization", "Bearer $proxyKey")
            .header("Accept", "application/json").build()
        val text = withContext(Dispatchers.IO) {
            clientFor(12_000).newCall(req).execute().use { res ->
                val body = res.body?.string().orEmpty()
                if (!res.isSuccessful) throw Exception(explainUpstreamError(res.code, body))
                body
            }
        }
        return ModelListParser.parse(text)
    }

    /**
     * 验证某个模型是否真的能调用：POST /v1/chat/completions，max_tokens=1 的超小请求。
     * 2xx → 可用；其他状态/异常给 explainUpstreamError 文案（仅用于日志/失败原因）。
     */
    suspend fun verifyModelChat(url: String, proxyKey: String, model: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val base = url.trim().trimEnd('/')
        val payload = JSONObject()
            .put("model", model)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "ping")))
            .put("max_tokens", 1)
            .put("stream", false)
            .toString()
        val req = Request.Builder().url("$base/v1/chat/completions")
            .header("Authorization", "Bearer $proxyKey")
            .header("Accept", "application/json")
            .post(payload.toRequestBody(jsonType)).build()
        clientFor(20_000).newCall(req).execute().use { res ->
            val text = res.body?.string().orEmpty()
            when {
                res.isSuccessful -> true to ""
                else -> false to explainUpstreamError(res.code, text)
            }
        }
    }

    private fun explainUpstreamError(status: Int, text: String): String {
        val detail = try {
            val o = JSONObject(text)
            o.optString("message", "").ifBlank { o.optString("error", "").ifBlank { o.optString("msg", "") } }
        } catch (e: Exception) {
            text.replace(Regex("""\s+"""), " ").trim()
        }
        val hint = when {
            status == 402 -> "额度不足"
            status == 408 || status == 425 -> "网关超时"
            status == 429 -> "请求过于频繁，稍后再试"
            status >= 500 -> "网关内部错误"
            else -> "网关返回错误"
        }
        return "$hint · HTTP $status" + if (detail.isNotBlank()) " · ${detail.take(300)}" else ""
    }

    /** 读一个仓库的构建历史（需要 repo-cnb-history:r；无权限时抛错，由调用方吞掉）。 */
    private suspend fun buildLogRows(token: String, repo: String): List<JSONObject> {
        val text = get("/$repo/-/build/logs?page=1&page_size=100", token, 15_000)
        val t = text.trimStart()
        val arr: JSONArray = if (t.startsWith("[")) JSONArray(text)
        else JSONObject(text).optJSONArray("data") ?: JSONObject(text).optJSONArray("list") ?: JSONArray()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    /**
     * 云原生开发环境（vscode Workspace）有时不在 /workspace/list 里（例如按组织身份启动、或
     * 分支为 full 时）。构建历史里 event=vscode / title=Workspace 的 pending/running 记录
     * 就是正在运行的项目；把它们转成和 /workspace/list 一样的“running”工作区记录。
     */
    private suspend fun activeWorkspaceRowsFromBuilds(token: String, repo: String): List<JSONObject> = try {
        buildLogRows(token, repo).filter {
            val isWorkspace = it.optString("event") == "vscode" || it.optString("title") == "Workspace"
            val st = it.optString("status").lowercase()
            isWorkspace && (st == "pending" || st == "running") && it.optString("sn").isNotBlank()
        }.map { b ->
            JSONObject()
                .put("sn", b.optString("sn"))
                .put("slug", b.optString("slug").ifBlank { repo })
                .put("branch", b.optString("targetRef").ifBlank { b.optString("sourceRef") })
                .put("status", "running")
                .put("create_time", b.optString("createTime"))
                .put("repo_url", "https://cnb.cool/$repo")
        }
    } catch (e: Exception) { emptyList() }

    private suspend fun pendingWorkspaceBranch(token: String, repo: String): String? =
        activeWorkspaceRowsFromBuilds(token, repo).firstOrNull()?.optString("branch")?.ifBlank { null }

    suspend fun listOrgRepos(token: String, org: String): List<RepoOption> {
        val wanted = org.trim()
        if (wanted.isBlank()) return emptyList()
        val rows = try { listWorkspaces(token, "") } catch (e: Exception) { emptyList() }
        val known = try { listRepos(token) } catch (e: Exception) { emptyList() }
        val knownSet = known.toSet()
        val byRepo = linkedMapOf<String, RepoOption>()
        val bestAt = mutableMapOf<String, Long>()
        for (row in rows) {
            val repo = repoOfRecord(row.optString("slug", ""), row.optString("repo_url", ""))
            if (repo.isBlank() || orgOf(repo) != wanted) continue
            val running = row.optString("status", "") == "running"
            // 历史工作区（已不在 /user/repos）只在「现在确实 running」时保留；
            // 否则会把唯一能说明「运行中」的仓库误删。
            if (knownSet.isNotEmpty() && repo !in knownSet && !running) continue
            val branch = row.optString("branch", "").trim()
            val at = tsOf(row)
            val cur = byRepo[repo]
            if (cur == null || (running && !cur.running) || (running == cur.running && at > (bestAt[repo] ?: -1L))) {
                byRepo[repo] = RepoOption(repo, running, branch)
                bestAt[repo] = at
            }
        }
        for (repo in known) {
            if (orgOf(repo) == wanted && !byRepo.containsKey(repo)) byRepo[repo] = RepoOption(repo, false, "")
        }
        // 兜底：/workspace/list 看不到的云原生开发环境（如 qdirs/full）从构建历史找。
        for ((repo, opt) in byRepo.toList()) {
            if (opt.running) continue
            val br = pendingWorkspaceBranch(token, repo) ?: continue
            byRepo[repo] = opt.copy(running = true, branch = br)
        }
        return byRepo.values.toList().sortedByDescending { it.running }
    }

    private fun encode(s: String): String = URLEncoder.encode(s, "UTF-8")
}


/** 解析 OpenAI 兼容 /v1/models 响应里的模型 id（data[].id）；也兼容顶层数组与字符串项。 */
internal object ModelListParser {
    fun parse(text: String): List<String> {
        val trimmed = text.trim()
        val arr: JSONArray = if (trimmed.startsWith("[")) JSONArray(trimmed)
        else JSONObject(trimmed).optJSONArray("data") ?: JSONArray()
        val out = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val item = arr.opt(i)
            val id = when (item) {
                is JSONObject -> item.optString("id").ifBlank { item.optString("name") }
                is String -> item
                else -> null
            }?.trim().orEmpty()
            if (id.isNotEmpty()) out.add(id)
        }
        return out.distinct().take(200)
    }
}
