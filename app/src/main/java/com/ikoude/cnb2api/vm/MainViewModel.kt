package com.ikoude.cnb2api.vm

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ikoude.cnb2api.CnbApp
import com.ikoude.cnb2api.core.AccountManager
import com.ikoude.cnb2api.data.AccountConfig
import com.ikoude.cnb2api.data.AppSettings
import com.ikoude.cnb2api.data.AppSnapshot
import com.ikoude.cnb2api.data.Backup
import com.ikoude.cnb2api.data.OrgOption
import com.ikoude.cnb2api.net.CnbClient
import com.ikoude.cnb2api.net.OnlinePresenceClient
import com.ikoude.cnb2api.net.UpdateChecker
import com.ikoude.cnb2api.net.UpdateInfo
import com.ikoude.cnb2api.net.WebDav
import com.ikoude.cnb2api.server.GatewayService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val cnbApp = app as CnbApp
    val manager: AccountManager = cnbApp.manager
    private val cnb = CnbClient()

    private val _snapshot = MutableStateFlow(manager.snapshot())
    val snapshot: StateFlow<AppSnapshot> = _snapshot.asStateFlow()

    /** 按账号 identity 存「探测模型」的瞬时状态/提示。 */
    private val _modelProbe = MutableStateFlow<Map<String, String>>(emptyMap())
    val modelProbe: StateFlow<Map<String, String>> = _modelProbe.asStateFlow()
    private val modelProbeInFlight: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val _batchProbing = MutableStateFlow(false)
    val batchProbing: StateFlow<Boolean> = _batchProbing.asStateFlow()
    private val _batchProgress = MutableStateFlow("")
    val batchProgress: StateFlow<String> = _batchProgress.asStateFlow()

    /**
     * 设置单独成流：AppShell 只关心页签顺序/显隐与主题，不应被账号、日志或统计变化牵连重组。
     */
    private val _settings = MutableStateFlow(manager.settings)
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _notice = MutableStateFlow("")
    val notice: StateFlow<String> = _notice.asStateFlow()

    /** 项目级在线设备数（中心服务返回；null=未配置或暂时未知）。 */
    private val _onlineDevices = MutableStateFlow<Int?>(null)
    private val _updateInfo = MutableStateFlow<UpdateInfo?>(null)
    val updateInfo: StateFlow<UpdateInfo?> = _updateInfo.asStateFlow()
    private val _updateMessage = MutableStateFlow("")
    val updateMessage: StateFlow<String> = _updateMessage.asStateFlow()
    private val _updateChecking = MutableStateFlow(false)
    val updateChecking: StateFlow<Boolean> = _updateChecking.asStateFlow()
    private val _updateDismissed = MutableStateFlow(false)
    val updateDismissed: StateFlow<Boolean> = _updateDismissed.asStateFlow()
    private var presenceJob: Job? = null
    private var presenceConfiguredUrl = ""
    private var presenceActiveUrl = ""

    /** 主题即时预览：设置页选择外观/主题色时先套用，保存后再落盘。 */
    private val _themeOverride = MutableStateFlow<Pair<String, String>?>(null)
    val themeOverride: StateFlow<Pair<String, String>?> = _themeOverride.asStateFlow()

    /** 导航顺序/显隐即时预览：设置页一改就生效，保存后再落盘。 */
    private val _tabsOverride = MutableStateFlow<Pair<String, String>?>(null)
    val tabsOverride: StateFlow<Pair<String, String>?> = _tabsOverride.asStateFlow()

    private var periodicBackupJob: Job? = null
    @Volatile private var lastPeriodicBackupAt = 0L

    init {
        // 定时自动备份：每 5 分钟检查一次是否到期。
        periodicBackupJob = viewModelScope.launch {
            while (isActive) {
                delay(5 * 60 * 1000L)
                maybePeriodicBackup()
            }
        }
        startOnlinePresence(_settings.value.onlineCounterUrl)
        viewModelScope.launch { delay(2500); checkForUpdate(false) }
        // 快照含网卡枚举等系统调用，放到后台线程计算；StateFlow 赋值线程安全，采集回到主线程。
        viewModelScope.launch(Dispatchers.Default) {
            while (isActive) {
                val s = manager.snapshot().copy(onlineDevices = _onlineDevices.value)
                _snapshot.value = s
                delay(1000)
            }
        }
    }

    fun previewTheme(appearance: String, accent: String) { _themeOverride.value = appearance to accent }

    fun previewTabs(order: String, hidden: String) { _tabsOverride.value = order to hidden }

    /** 仪表盘点击账号行：跳到账号页并展开对应卡片。 */
    private val _focusAccount = MutableStateFlow<String?>(null)
    val focusAccount: StateFlow<String?> = _focusAccount.asStateFlow()
    fun focusAccount(id: String) { _focusAccount.value = id }
    fun consumeFocusAccount() { _focusAccount.value = null }

    fun notify(text: String) { _notice.value = text }
    fun clearNotice() { _notice.value = "" }

    /** 启动时/手动检查 GitHub Release；发现新版全局横幅 + Toast 提示，避免用户不知情。 */
    fun checkForUpdate(manual: Boolean = false) {
        if (_updateChecking.value) return
        _updateChecking.value = true
        _updateMessage.value = "正在检查更新…"
        viewModelScope.launch {
            try {
                val info = UpdateChecker.fetchLatest()
                val cur = appVersionName()
                if (UpdateChecker.isNewer(info.version, cur)) {
                    _updateInfo.value = info
                    _updateMessage.value = "发现新版本 v${info.version}（来源：${info.source}）"
                } else {
                    _updateInfo.value = null
                    _updateMessage.value = "已是最新版本（v$cur）"
                }
            } catch (e: Exception) {
                _updateMessage.value = "检查更新失败 · ${e.message ?: e.javaClass.simpleName}"
            } finally { _updateChecking.value = false }
        }
    }

    fun dismissUpdateBanner() { _updateDismissed.value = true }

    private fun appVersionName(): String = try {
        val app = getApplication<Application>()
        app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: ""
    } catch (_: Exception) { "" }

    fun saveAccounts(list: List<AccountConfig>) {
        manager.configure(list, manager.settings)
        notify("已保存 ${list.size} 个账号")
    }

    private var gatewayRestartJob: Job? = null

    fun saveSettings(next: AppSettings) {
        val old = manager.settings
        manager.updateSettingsOnly(next)
        val stored = manager.settings
        _settings.value = stored
        _themeOverride.value = null
        _tabsOverride.value = null
        if (old.gatewayPort != stored.gatewayPort || old.listenHost != stored.listenHost) {
            scheduleGatewayRestart()
        }
        startOnlinePresence(stored.onlineCounterUrl)
        scheduleAutoBackup(stored)
    }

    /**
     * 配置变化时重建在线心跳：本地地址为空/非法时读 GitHub 默认配置；语法正确但连续失败
     * 也会回退到远程配置。配置拉取与心跳都自动切换国内可达源。
     */
    private fun startOnlinePresence(url: String) {
        val configured = url.trim().trimEnd('/')
        if (configured == presenceConfiguredUrl && presenceJob?.isActive == true) return
        presenceConfiguredUrl = configured
        presenceJob?.cancel()
        presenceActiveUrl = ""
        _onlineDevices.value = null
        presenceJob = viewModelScope.launch(Dispatchers.IO) {
            val id = cnbApp.store.onlineInstanceId()
            var active = configured.takeIf { OnlinePresenceClient.isValidServiceUrl(it) }
            var failures = 0
            while (isActive) {
                if (active == null) active = resolveDefaultServiceUrl()
                if (active == null) {
                    _onlineDevices.value = null
                    delay(60 * 1000L)
                    continue
                }
                presenceActiveUrl = active
                val n = OnlinePresenceClient.beat(active, id, "")
                if (n != null) {
                    _onlineDevices.value = n
                    failures = 0
                } else {
                    failures++
                    if (failures >= 2) {
                        val def = resolveDefaultServiceUrl()
                        if (def != null && def != active) { active = def; presenceActiveUrl = def; failures = 0 }
                    }
                }
                delay(60 * 1000L)
            }
        }
    }

    /** 优先读远程配置，成功后落一份本机缓存；远程全失效时用上次成功地址。 */
    private suspend fun resolveDefaultServiceUrl(): String? {
        val remote = OnlinePresenceClient.fetchDefaultServiceUrl()
        if (remote != null) {
            cnbApp.store.saveOnlineDefaultUrl(remote)
            return remote
        }
        return cnbApp.store.loadOnlineDefaultUrl().trim().trimEnd('/')
            .takeIf { OnlinePresenceClient.isValidServiceUrl(it) }
    }

    /**
     * 端口/监听地址改动后重启网关。防抖 800ms，避免输入框每敲一个字符就起停一次；
     * 且只在网关当前确实在运行时重启——用户主动停掉网关后改设置不会被重新拉起。
     */
    private fun scheduleGatewayRestart() {
        gatewayRestartJob?.cancel()
        gatewayRestartJob = viewModelScope.launch {
            delay(800)
            if (cnbApp.server != null) GatewayService.restart(getApplication())
        }
    }

    /** 定时自动备份：需设置间隔、WebDAV 地址与备份口令；成功后才推进 lastAt。 */
    private fun maybePeriodicBackup() {
        val s = manager.settings
        val hours = s.autoBackupEveryHours
        if (hours <= 0 || s.backupPassword.isBlank() || s.webdavUrl.isBlank()) return
        val now = System.currentTimeMillis()
        if (now - lastPeriodicBackupAt < hours * 3_600_000L) return
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val doc = Backup.export("all", manager.accounts(), manager.settings, s.backupPassword)
                    WebDav.put(s.webdavUrl, s.webdavUser, s.webdavPassword, doc)
                }
            }.onSuccess {
                lastPeriodicBackupAt = now
                notify("已定时上传备份")
            }.onFailure {
                notify("定时备份失败 · ${it.message}")
            }
        }
    }

    private var autoBackupJob: Job? = null

    /** 保存后自动上传：防抖 1.5s，避免设置页每敲一个字就传一次。 */
    private fun scheduleAutoBackup(s: AppSettings) {
        autoBackupJob?.cancel()
        if (!s.autoBackup || s.webdavUrl.isBlank()) return
        // 不允许把含令牌的备份以明文静默上传到网盘；自动上传必须设备份口令。
        if (s.backupPassword.isBlank()) return
        autoBackupJob = viewModelScope.launch {
            delay(1500)
            runCatching {
                withContext(Dispatchers.IO) {
                    val doc = Backup.export("all", manager.accounts(), manager.settings, s.backupPassword)
                    WebDav.put(manager.settings.webdavUrl, manager.settings.webdavUser, manager.settings.webdavPassword, doc)
                }
            }.onSuccess {
                notify("已自动上传备份")
            }.onFailure {
                notify("自动备份失败 · ${it.message}")
            }
        }
    }

    suspend fun uploadWebDav(content: String): Pair<String, Int> = withContext(Dispatchers.IO) {
        val s = manager.settings
        WebDav.put(s.webdavUrl, s.webdavUser, s.webdavPassword, content)
    }

    suspend fun downloadWebDav(): String = withContext(Dispatchers.IO) {
        val s = manager.settings
        WebDav.get(s.webdavUrl, s.webdavUser, s.webdavPassword).first
    }

    fun startService() {
        gatewayRestartJob?.cancel()
        GatewayService.start(getApplication())
        notify("网关服务已启动")
    }

    fun stopService() {
        gatewayRestartJob?.cancel()
        GatewayService.stop(getApplication())
        notify("网关服务已停止")
    }

    fun startAccount(id: String) {
        manager.startAccount(id)
        notify("已提交启动，等待 30–90 秒")
    }

    fun restartAccount(id: String) { manager.restartAccount(id); notify("正在重启工作区…") }
    fun refreshAccount(id: String) = manager.refreshAccount(id)
    fun refreshAll() = manager.refreshAll()

    suspend fun diagnose(): org.json.JSONArray = manager.diagnoseAccounts()

    suspend fun probeToken(token: String): Result<List<OrgOption>> = try {
        val orgs = cnb.listOrgDetails(token)
        if (orgs.isEmpty()) Result.failure(Exception("令牌可用，但没有读到组织 · 检查 account-engage:r"))
        else Result.success(orgs)
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun probeRepos(token: String, org: String): List<com.ikoude.cnb2api.data.RepoOption> =
        cnb.listOrgRepos(token, org)

    suspend fun probeScopes(token: String, org: String): List<String> = cnb.probeScopes(token, org)

    suspend fun probeRepoScopes(token: String, repo: String): List<String>? = cnb.probeRepoScopes(token, repo)

    fun probeAccountModels(identity: String) {
        if (!modelProbeInFlight.add(identity)) return
        _modelProbe.value = _modelProbe.value + (identity to "探测中…")
        viewModelScope.launch {
            try {
                val msg = manager.probeAccountModels(identity) { p ->
                    _modelProbe.value = _modelProbe.value + (identity to p)
                }
                _modelProbe.value = _modelProbe.value + (identity to msg)
                notify(msg)
            } finally { modelProbeInFlight.remove(identity) }
        }
    }

    fun setAccountDefaultModel(identity: String, model: String) {
        if (manager.setAccountDefaultModel(identity, model)) notify("默认模型已设置")
        else notify("该模型不在此账号的可用模型里")
    }

    /** 模型管理弹窗的「探测模型」：并发探测全部账号的模型，并显示进度。 */
    fun probeAllAccountModels() {
        if (_batchProbing.value) return
        val ids = manager.all().map { it.identity }.filter { modelProbeInFlight.add(it) }
        if (ids.isEmpty()) return
        _batchProbing.value = true
        viewModelScope.launch {
            try {
                val total = ids.size
                val done = java.util.concurrent.atomic.AtomicInteger(0)
                _batchProgress.value = "探测模型 0/$total…"
                val messages = ids.map { id ->
                    async {
                        _modelProbe.value = _modelProbe.value + (id to "探测中…")
                        val msg = manager.probeAccountModels(id) { st ->
                            _modelProbe.value = _modelProbe.value + (id to st)
                        }
                        _modelProbe.value = _modelProbe.value + (id to msg)
                        _batchProgress.value = "探测模型 ${done.incrementAndGet()}/$total…"
                        msg
                    }
                }.awaitAll()
                val withModels = messages.count { it.startsWith("已找到") }
                notify("探测完成 · $withModels/${ids.size} 个账号有可用模型")
            } catch (e: Exception) {
                notify("探测失败 · ${e.message ?: e.javaClass.simpleName}")
            } finally {
                ids.forEach { modelProbeInFlight.remove(it) }
                _batchProbing.value = false
                _batchProgress.value = ""
            }
        }
    }

    suspend fun verifyProxyKey(token: String, repo: String, key: String, branch: String = ""): String? =
        cnb.verifyProxyKey(token, repo, key, manager.settings.port, branch)

    /** 向导最后一步：临时探测刚填的账号能用的模型（列出并逐个验证），不落库。 */
    suspend fun probeModelsPreview(token: String, repo: String, proxyKey: String, branch: String = ""): Result<Pair<List<String>, Int>> {
        return try {
            val url = cnb.workspaceGatewayUrl(token, repo, manager.settings.port, branch)
                ?: return Result.failure(Exception("该仓库还没有工作区，请启动工作区后再探测"))
            val listed = cnb.fetchModels(url, proxyKey)
            if (listed.isEmpty()) return Result.failure(Exception("响应里没有模型"))
            val usable = coroutineScope {
                val gate = Semaphore(6)
                listed.map { m ->
                    async {
                        gate.withPermit {
                            runCatching { cnb.verifyModelChat(url, proxyKey, m) }.getOrDefault(false to "").first
                        }
                    }
                }.awaitAll().mapIndexedNotNull { i, ok -> if (ok) listed[i] else null }
            }
            Result.success(usable to listed.size)
        } catch (e: Exception) { Result.failure(e) }
    }
}
