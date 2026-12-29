package com.ikoude.cnb2api.data

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.Base64

/** 多账号 + 设置存在 Keystore 加密的 SharedPreferences 里，不进备份、不写日志。 */
class SecureStore(context: Context) {

    private val prefs = try {
        val master = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context, "cnb2api_credentials", master,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    } catch (e: Exception) {
        context.getSharedPreferences("cnb2api_credentials_plain", Context.MODE_PRIVATE)
    }

    private fun newGatewayKey(): String =
        "sk-" + Base64.getUrlEncoder().withoutPadding()
            .encodeToString(ByteArray(24).also { SecureRandom().nextBytes(it) })

    fun loadAccounts(): List<AccountConfig> {
        val raw = prefs.getString("accounts", "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                AccountConfig(
                    token = o.optString("token", ""),
                    repo = o.optString("repo", ""),
                    proxyKey = o.optString("proxyKey", ""),
                    branch = o.optString("branch", ""),
                    port = o.optInt("port", 0),
                    runStartedAt = o.optLong("runStartedAt", 0L),
                    availableModels = o.optJSONArray("availableModels")?.let { arr ->
                        (0 until arr.length()).mapNotNull { i -> arr.optString(i).trim().takeIf { it.isNotBlank() } }
                    } ?: emptyList(),
                    defaultModel = o.optString("defaultModel", "").trim(),
                    modelsCheckedAt = o.optLong("modelsCheckedAt", 0L),
                    modelTotal = o.optInt("modelTotal", 0),
                    creditSamples = o.optString("creditSamples", ""),
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun saveAccounts(list: List<AccountConfig>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(
                JSONObject()
                    .put("token", it.token.trim())
                    .put("repo", it.repo.trim())
                    .put("proxyKey", it.proxyKey.trim())
                    .put("branch", it.branch.trim())
                    .put("port", it.port)
                    .put("runStartedAt", it.runStartedAt)
                    .put("availableModels", JSONArray(it.availableModels))
                    .put("defaultModel", it.defaultModel)
                    .put("modelsCheckedAt", it.modelsCheckedAt)
                    .put("modelTotal", it.modelTotal)
                    .put("creditSamples", it.creditSamples),
            )
        }
        prefs.edit().putString("accounts", arr.toString()).apply()
    }

    fun loadSettings(): AppSettings {
        // 首次安装生成随机访问密钥，绝不在发行包里内置固定 key。
        var gatewayKey = prefs.getString("gatewayKey", "") ?: ""
        if (gatewayKey.isBlank()) {
            gatewayKey = newGatewayKey()
            prefs.edit().putString("gatewayKey", gatewayKey).apply()
        }
        return AppSettings(
        gatewayName = prefs.getString("gatewayName", "cnb2api") ?: "cnb2api",
        models = prefs.getString("models", "deepseek-v4.1-flash") ?: "deepseek-v4.1-flash",
        checkSeconds = prefs.getInt("checkSeconds", 120),
        autoStart = prefs.getBoolean("autoStart", true),
        branch = prefs.getString("branch", "main") ?: "main",
        port = prefs.getInt("port", 9001),
        gatewayPort = prefs.getInt("gatewayPort", 41729),
        gatewayKey = gatewayKey,
        lowCreditPercent = prefs.getInt("lowCreditPercent", 5),
        creditFloorPercent = prefs.getInt("creditFloorPercent", 1),
        lowCreditMessage = prefs.getString("lowCreditMessage", "") ?: "",
        accent = prefs.getString("accent", "blue") ?: "blue",
        appearance = prefs.getString("appearance", "system") ?: "system",
        listenHost = prefs.getString("listenHost", "0.0.0.0") ?: "0.0.0.0",
        gatewayAutoStart = prefs.getBoolean("gatewayAutoStart", true),
        tabOrder = prefs.getString("tabOrder", "dashboard,accounts,settings,logs,about") ?: "dashboard,accounts,settings,logs,about",
        hiddenTabs = prefs.getString("hiddenTabs", "") ?: "",
        routing = prefs.getString("routing", "credit") ?: "credit",
        onRateLimit = prefs.getString("onRateLimit", "switch") ?: "switch",
        webdavUrl = prefs.getString("webdavUrl", "") ?: "",
        webdavUser = prefs.getString("webdavUser", "") ?: "",
        webdavPassword = prefs.getString("webdavPassword", "") ?: "",
        autoBackup = prefs.getBoolean("autoBackup", false),
        autoBackupEveryHours = prefs.getInt("autoBackupEveryHours", 0),
        backupPassword = prefs.getString("backupPassword", "") ?: "",
        onlineCounterUrl = prefs.getString("onlineCounterUrl", "") ?: "",
        )
    }

    /** 保存并返回「实际生效」的设置：空 gatewayKey 会生成新随机值并回传，避免内存仍为空导致全量 401。 */
    fun saveSettings(s: AppSettings): AppSettings {
        val effective = if (s.gatewayKey.isBlank()) s.copy(gatewayKey = newGatewayKey()) else s
        prefs.edit()
            .putString("gatewayName", effective.gatewayName.trim().ifBlank { "cnb2api" })
            .putString("models", effective.models.trim().ifBlank { "deepseek-v4.1-flash" })
            .putInt("checkSeconds", effective.checkSecondsSafe)
            .putBoolean("autoStart", effective.autoStart)
            .putString("branch", effective.branch.trim().ifBlank { "main" })
            .putInt("port", effective.port.coerceIn(1, 65535))
            .putInt("gatewayPort", effective.gatewayPort.coerceIn(1, 65535))
            .putString("gatewayKey", effective.gatewayKey.trim())
            .putInt("lowCreditPercent", effective.lowCreditPercent.coerceIn(0, 100))
            .putInt("creditFloorPercent", effective.creditFloorPercent.coerceIn(0, 100))
            .putString("lowCreditMessage", effective.lowCreditMessage)
            .putString("accent", effective.accent)
            .putString("appearance", effective.appearance)
            .putString("listenHost", effective.listenHost)
            .putBoolean("gatewayAutoStart", effective.gatewayAutoStart)
            .putString("tabOrder", effective.tabOrder)
            .putString("hiddenTabs", effective.hiddenTabs)
            .putString("routing", effective.routing)
            .putString("onRateLimit", effective.onRateLimit)
            .putString("webdavUrl", effective.webdavUrl.trim())
            .putString("webdavUser", effective.webdavUser)
            .putString("webdavPassword", effective.webdavPassword)
            .putBoolean("autoBackup", effective.autoBackup)
            .putInt("autoBackupEveryHours", effective.autoBackupEveryHours.coerceAtLeast(0))
            .putString("backupPassword", effective.backupPassword)
            .putString("onlineCounterUrl", effective.onlineCounterUrl.trim())
            .apply()
        // 回读实际生效值：branch 留空→main、端口 clamp、gatewayKey 自动生成等，避免内存与持久化不一致。
        return loadSettings()
    }

    /** 上次成功读取到的在线统计默认地址；GitHub/镜像同时命中旧缓存时兜底。 */
    fun loadOnlineDefaultUrl(): String = prefs.getString("onlineDefaultUrl", "") ?: ""
    fun saveOnlineDefaultUrl(url: String) {
        prefs.edit().putString("onlineDefaultUrl", url.trim()).apply()
    }

    /** 每台安装生成一次匿名实例 ID；仅用于在线去重，不含账号/密钥/设备标识。 */
    fun onlineInstanceId(): String {
        val old = prefs.getString("onlineInstanceId", "") ?: ""
        if (old.isNotBlank()) return old
        val id = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        prefs.edit().putString("onlineInstanceId", id).apply()
        return id
    }

    fun clear() = prefs.edit().clear().apply()
}
