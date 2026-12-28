package com.ikoude.cnb2api.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ikoude.cnb2api.data.AccountSnapshot
import com.ikoude.cnb2api.data.Bucket
import com.ikoude.cnb2api.data.AppSnapshot
import com.ikoude.cnb2api.data.WorkState
import com.ikoude.cnb2api.data.TrendInfo
import com.ikoude.cnb2api.data.formatUptime
import com.ikoude.cnb2api.data.monthPeriod
import com.ikoude.cnb2api.data.num1
import com.ikoude.cnb2api.ui.ios.IosBadge
import com.ikoude.cnb2api.ui.ios.IosButton
import com.ikoude.cnb2api.ui.ios.IosButtonStyle
import com.ikoude.cnb2api.ui.ios.IosChevron
import com.ikoude.cnb2api.ui.ios.IosDialog
import com.ikoude.cnb2api.ui.ios.IosLargeTitle
import com.ikoude.cnb2api.ui.ios.IosProgressRing
import com.ikoude.cnb2api.ui.ios.IosRow
import com.ikoude.cnb2api.ui.ios.IosSection
import com.ikoude.cnb2api.ui.ios.IosText
import com.ikoude.cnb2api.ui.ios.LocalIos
import com.ikoude.cnb2api.vm.MainViewModel
import kotlinx.coroutines.launch

@Composable
fun DashboardScreen(vm: MainViewModel) {
    val s by vm.snapshot.collectAsStateWithLifecycle()
    val p = LocalIos.current
    val clipboard = LocalClipboardManager.current
    val active = s.accounts.firstOrNull { it.active }
    val period = monthPeriod()
    val nowMs = System.currentTimeMillis()
    val coolingCount = s.accounts.count { it.coolingUntil > nowMs }
    val noCreditCount = s.accounts.count { a -> a.state == WorkState.NO_CREDIT || (a.ledger?.credit?.remain ?: 1.0) <= 0.0 }
    val lowCreditCount = s.accounts.count { a -> a.state != WorkState.NO_CREDIT && !a.belowFloor && a.lowCredit }
    val misconfigCount = s.accounts.count { it.state == WorkState.MISCONFIGURED }
    var gatewayOpen by rememberSaveable { mutableStateOf(true) }
    var showKey by rememberSaveable { mutableStateOf(false) }
    var showAllAddresses by rememberSaveable { mutableStateOf(false) }
    var diag by remember { mutableStateOf<org.json.JSONArray?>(null) }
    var diagBusy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val loopback = s.stats.listenHost.startsWith("127.") || s.stats.listenHost == "localhost" || s.stats.listenHost == "::1"
    val addresses = s.stats.entries.ifEmpty {
        listOf(com.ikoude.cnb2api.data.GatewayAddress(
            "本机", "127.0.0.1", s.stats.localUrl, true,
            note = "仅本机回环，手机自己访问", kind = "local",
        ))
    }
    // 默认：本机 + 局域网（Wi‑Fi/以太网）地址。没有局域网时才用移动数据 IPv6 兜底；
    // 有局域网时移动数据 IPv6 收进「其它地址」，避免误导局域网用户。
    fun isMobileEntry(e: com.ikoude.cnb2api.data.GatewayAddress): Boolean =
        e.kind == "mobile" || e.detail.contains("移动数据") ||
            Regex("rmnet|ccmni|pdp", RegexOption.IGNORE_CASE).containsMatchIn(e.detail)
    val localAddresses = addresses.filter { it.kind == "local" || it.family == "本机" }
    val mobileAddresses = addresses.filter { isMobileEntry(it) }
    val lanAddresses = addresses.filter {
        it !in localAddresses && it !in mobileAddresses && it.family != "本机"
    }
    val primaryAddresses = (
        if (lanAddresses.isEmpty()) {
            localAddresses + mobileAddresses.filter { it.primary }.ifEmpty { mobileAddresses.take(1) }
        } else {
            localAddresses + lanAddresses
        }
        ).distinctBy { it.url }
    val visibleAddresses = if (showAllAddresses) addresses else primaryAddresses

    Column(
        Modifier.fillMaxSize().background(p.groupedBg).verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp).padding(bottom = 76.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IosLargeTitle("仪表盘")
        StatsCard(s)
        OnlineDevicesCard(s.onlineDevices)
        val orgLedgers = s.accounts.mapNotNull { a -> a.ledger?.let { a.org to it } }
            .distinctBy { it.first }.map { it.second }
        val totalCredit = combineBuckets(orgLedgers.mapNotNull { it.credit })
        val totalHours = combineBuckets(orgLedgers.mapNotNull { it.coreHours })
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(p.card)) {
            Row(
                Modifier.fillMaxWidth().clickable { gatewayOpen = !gatewayOpen }
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StatusDot(if (s.stats.listening) p.green else p.red)
                Text(
                    if (s.stats.listening) "网关运行中" else "网关未运行",
                    style = IosText.headline(),
                    color = if (s.stats.listening) p.label else p.red,
                )
                Spacer(Modifier.weight(1f))
                if (!gatewayOpen) {
                    Text(active?.label ?: "无可用账号", style = IosText.caption(), color = p.secondaryLabel, maxLines = 1)
                }
                IosChevron(gatewayOpen)
            }
            if (gatewayOpen) {
                HorizontalDivider(color = p.separator, thickness = 0.5.dp, modifier = Modifier.padding(start = 14.dp))
                LabeledRow("当前派活", active?.label ?: "无可用账号")
                HorizontalDivider(color = p.separator, thickness = 0.5.dp, modifier = Modifier.padding(start = 14.dp))
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("访问地址", style = IosText.footnote(), color = p.secondaryLabel, modifier = Modifier.weight(1f))
                        Text(
                            if (loopback) "仅本机" else "所有地址",
                            style = IosText.caption(), color = p.secondaryLabel,
                        )
                    }
                    visibleAddresses.forEach { e ->
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    val familyColor = when (e.family) {
                                        "IPv4" -> p.blue
                                        "IPv6" -> p.orange
                                        else -> p.gray
                                    }
                                    IosBadge(e.family, familyColor)
                                    if (e.primary && e.family != "本机") IosBadge("主", p.green)
                                    Text(e.detail, style = IosText.caption(), color = p.secondaryLabel, maxLines = 1)
                                }
                                Text(
                                    e.url, style = IosText.mono(), color = p.label,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                                if (e.note.isNotBlank()) {
                                    Text(e.note, style = IosText.caption(), color = p.tertiaryLabel, maxLines = 2)
                                }
                            }
                            IosButton("复制", style = IosButtonStyle.TINTED, modifier = Modifier.width(54.dp)) {
                                clipboard.setText(AnnotatedString(e.url))
                            }
                        }
                    }
                    if (addresses.size > primaryAddresses.size) {
                        Text(
                            if (showAllAddresses) "收起地址" else "查看全部地址（${addresses.size}）",
                            style = IosText.caption(), color = p.blue,
                            modifier = Modifier.clickable { showAllAddresses = !showAllAddresses },
                        )
                    }
                    Text(
                        if (loopback) "仅本机可访问；局域网设备需切到「所有地址」" else "地址自动更新；局域网设备优先用 Wi‑Fi IPv4",
                        style = IosText.caption(), color = p.secondaryLabel,
                    )
                }
                HorizontalDivider(color = p.separator, thickness = 0.5.dp, modifier = Modifier.padding(start = 14.dp))
                Row(
                    Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("访问密钥", style = IosText.body(), color = p.label)
                        Text(
                            if (showKey) s.stats.key else maskKey(s.stats.key),
                            style = IosText.caption(), color = p.secondaryLabel, maxLines = 1,
                        )
                    }
                    IosButton(if (showKey) "隐藏" else "显示", style = IosButtonStyle.PLAIN, modifier = Modifier.width(46.dp)) {
                        showKey = !showKey
                    }
                    IosButton("复制", style = IosButtonStyle.TINTED, modifier = Modifier.width(52.dp)) {
                        clipboard.setText(AnnotatedString(s.stats.key))
                    }
                }
                HorizontalDivider(color = p.separator, thickness = 0.5.dp, modifier = Modifier.padding(start = 14.dp))
                Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (s.stats.listening) {
                        IosButton("停止", style = IosButtonStyle.DESTRUCTIVE, modifier = Modifier.weight(1f)) { vm.stopService() }
                    } else {
                        IosButton("启动", style = IosButtonStyle.FILLED, modifier = Modifier.weight(1f)) { vm.startService() }
                    }
                    IosButton("刷新", style = IosButtonStyle.TINTED, modifier = Modifier.weight(1f)) { vm.refreshAll() }
                }
            }
        }
        if (totalCredit != null || totalHours != null) {
            IosSection(header = "工作区状态") {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StatusDot(if (totalCredit?.exhausted == true) p.red else p.green)
                    Text(
                        if (totalCredit?.exhausted == true) "总额度已用尽" else "总额度可用",
                        style = IosText.headline(), color = p.label, modifier = Modifier.weight(1f),
                    )
                    IosBadge("可用 ${s.accounts.count { it.usable }}/${s.accounts.size}", p.blue)
                    Text(
                        if (diagBusy) "自检中" else "自检",
                        style = IosText.caption(), color = p.blue,
                        modifier = Modifier.clickable(enabled = !diagBusy) {
                            scope.launch { diagBusy = true; diag = vm.diagnose(); diagBusy = false }
                        }.padding(vertical = 6.dp, horizontal = 4.dp),
                    )
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("距本月额度重置 ${period.daysLeft} 天（${period.resetDate}）",
                        style = IosText.caption(), color = p.secondaryLabel)
                    val attention = listOfNotNull(
                        coolingCount.takeIf { it > 0 }?.let { "冷却 $it" },
                        noCreditCount.takeIf { it > 0 }?.let { "额度用尽 $it" },
                        lowCreditCount.takeIf { it > 0 }?.let { "额度偏低 $it" },
                        misconfigCount.takeIf { it > 0 }?.let { "配置问题 $it" },
                    )
                    if (attention.isNotEmpty()) {
                        Text("需关注：" + attention.joinToString(" · "), style = IosText.caption(), color = p.orange)
                    }
                }
                HorizontalDivider(color = p.separator, thickness = 0.5.dp, modifier = Modifier.padding(start = 12.dp))
                totalCredit?.let { StatusQuotaLine("AI credits", "cr", it) }
                totalHours?.let {
                    HorizontalDivider(color = p.separator, thickness = 0.5.dp, modifier = Modifier.padding(start = 12.dp))
                    StatusQuotaLine("核时", "h", it)
                }
            }
        }

        diag?.let { arr ->
            IosDialog(
                onDismiss = { diag = null },
                title = "连接自检",
                confirmText = "关闭",
                dismissText = "",
                onConfirm = { diag = null },
            ) {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    for (i in 0 until arr.length()) {
                        val a = arr.optJSONObject(i) ?: continue
                        Text(a.optString("label"), style = IosText.headline(), color = p.label)
                        val checks = a.optJSONArray("checks")
                        if (checks != null) for (j in 0 until checks.length()) {
                            val c = checks.optJSONObject(j) ?: continue
                            val ok = c.opt("ok")
                            val mark = when (ok) { true -> "✓"; false -> "✗"; "warn" -> "⚠"; else -> "?" }
                            val color = when (ok) { true -> p.green; false -> p.red; "warn" -> p.orange; else -> p.gray }
                            Text("$mark ${c.optString("key")} · ${c.optString("detail")}",
                                style = IosText.caption(), color = color)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LabeledRow(label: String, value: String) {
    val p = LocalIos.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = IosText.body(), color = p.label, modifier = Modifier.weight(1f))
        Text(value, style = IosText.body(), color = p.secondaryLabel, maxLines = 1)
    }
}

@Composable
private fun StatsCard(s: AppSnapshot) {
    val p = LocalIos.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.card).padding(vertical = 14.dp),
    ) {
        Stat("账号", s.accounts.size.toString(), Modifier.weight(1f))
        VDivider()
        Stat("可派活", s.accounts.count { it.usable }.toString(), Modifier.weight(1f))
        VDivider()
        Stat("请求", s.stats.requests.toString(), Modifier.weight(1f))
        VDivider()
        Stat("换号", s.stats.failovers.toString(), Modifier.weight(1f))
    }
}

@Composable
private fun OnlineDevicesCard(online: Int?) {
    val p = LocalIos.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.card)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("在线设备", style = IosText.body(), color = p.label)
            Text("匿名统计 · 在线设备数（近五分钟内）", style = IosText.caption(), color = p.secondaryLabel)
        }
        Text(online?.toString() ?: "—", style = IosText.title(), color = p.label)
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    val p = LocalIos.current
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(value, style = IosText.title(), color = p.label)
        Text(label, style = IosText.caption(), color = p.secondaryLabel)
    }
}

@Composable
private fun VDivider() {
    val p = LocalIos.current
    Box(Modifier.width(0.5.dp).height(28.dp).background(p.separator))
}

@Composable
private fun StatusDot(color: Color) {
    Box(Modifier.size(10.dp).clip(CircleShape).background(color))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AccountCard(
    a: AccountSnapshot,
    vm: MainViewModel,
    onDelete: (() -> Unit)? = null,
    onEdit: (() -> Unit)? = null,
    onRestart: (() -> Unit)? = null,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggle: (() -> Unit)? = null,
    onMoveUp: (() -> Unit)? = null,
    onMoveDown: (() -> Unit)? = null,
) {
    val p = LocalIos.current
    val clipboard = LocalClipboardManager.current
    var detailOpen by remember { mutableStateOf(false) }
    var moreOpen by remember { mutableStateOf(false) }
    val percent = ((a.ledger?.credit?.usedPercent ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f)
    val ringColor = when (a.state) {
        WorkState.MISCONFIGURED -> p.red
        WorkState.NO_CREDIT, WorkState.STARTING, WorkState.UNREACHABLE -> p.orange
        WorkState.UNKNOWN -> p.gray
        else -> p.blue
    }
    val quotaBrief = a.ledger?.credit?.let { c ->
        "已用 ${num1(c.consumed)} / ${num1(c.total)} cr"
    } ?: a.state.badge

    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(p.card)) {
        if (!expanded) {
            Row(
                Modifier.fillMaxWidth()
                    .then(if (onToggle != null) Modifier.clickable { onToggle() } else Modifier)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                IosProgressRing(percent, ringColor, "${(percent * 100).toInt()}", size = 30.dp, strokeWidth = 3.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(a.label, style = IosText.body(), color = p.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val uptime = formatUptime(a.runningSince)
                    val runText = if (uptime.isNotBlank()) " · 运行 $uptime" else ""
                    Text("${a.state.badge} · $quotaBrief$runText", style = IosText.caption(), color = p.secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val modelBrief = if (a.modelsCheckedAt <= 0L) "模型未探测"
                    else "模型 ${a.availableModels.size} 个 · 默认 ${a.defaultModel.substringBefore(" · ").ifBlank { "未设置" }}"
                    Text(modelBrief, style = IosText.caption(),
                        color = if (a.defaultModel.isBlank()) p.orange else p.secondaryLabel,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("展开", style = IosText.caption(), color = p.secondaryLabel)
                    IosChevron(false)
                }
            }
        } else {
            Row(
                Modifier.fillMaxWidth().padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        StatusDot(ringColor)
                        Text(a.label, style = IosText.headline(), color = p.label,
                            modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (onMoveUp != null) {
                            Text("↑", style = IosText.body(), color = p.blue,
                                modifier = Modifier.clickable { onMoveUp() }.padding(horizontal = 6.dp, vertical = 2.dp))
                        }
                        if (onMoveDown != null) {
                            Text("↓", style = IosText.body(), color = p.blue,
                                modifier = Modifier.clickable { onMoveDown() }.padding(horizontal = 6.dp, vertical = 2.dp))
                        }
                        if (collapsible) {
                            Row(
                                Modifier.clickable { onToggle?.invoke() }.padding(horizontal = 4.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("收起", style = IosText.caption(), color = p.secondaryLabel)
                                IosChevron(true)
                            }
                        }
                    }
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        IosBadge(a.state.badge, ringColor)
                        if (a.active) IosBadge("当前", p.blue)
                        // 三个额度徽标互斥：无额 > 保底停用 > 额度告急，避免重复/冲突。
                        if (a.state != WorkState.NO_CREDIT) {
                            if (a.belowFloor) IosBadge("保底停用", p.red)
                            else if (a.lowCredit) IosBadge("额度告急", p.orange)
                        }
                    }
                    val diagnosis = a.lastError?.takeIf { it.isNotBlank() }
                        ?: if (a.coolingUntil > System.currentTimeMillis()) "冷却中 · ${a.coolingReason}" else null
                    if (!diagnosis.isNullOrBlank()) {
                        Text(
                            diagnosis,
                            style = IosText.footnote(),
                            color = if (a.state == WorkState.MISCONFIGURED) p.red else p.orange,
                            maxLines = 2,
                        )
                    }
                    val foot = buildList {
                        if (a.branch.isNotBlank()) add("分支 ${a.branch}")
                        val up = formatUptime(a.runningSince)
                        if (up.isNotBlank()) add("运行 $up")
                        if (a.lastCheckedAt > 0) add("最近检查 " + java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
                            .format(java.util.Date(a.lastCheckedAt)))
                    }
                    FlowRow(
                        Modifier.fillMaxWidth().padding(top = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        foot.forEach { IosBadge(it, p.secondaryLabel) }
                    }
                    HorizontalDivider(color = p.separator, thickness = 0.5.dp)
                    Text("额度", style = IosText.caption(), color = p.tertiaryLabel)
                    AccountQuotaSummary("AI credits", "cr", a.ledger?.credit)
                    AccountQuotaSummary("核时", "h", a.ledger?.coreHours)
                    AccountTrendBlock(a.trend)
                    HorizontalDivider(color = p.separator, thickness = 0.5.dp)
                    Text("模型", style = IosText.caption(), color = p.tertiaryLabel)
                    AccountModelProgress(a, vm)
                }
            }
            HorizontalDivider(color = p.separator, thickness = 0.5.dp)
            Row(Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (a.canStart) {
                    IosButton("启动", style = IosButtonStyle.TINTED, modifier = Modifier.weight(1f)) { vm.startAccount(a.identity) }
                }
                IosButton("刷新", style = IosButtonStyle.TINTED, modifier = Modifier.weight(1f)) { vm.refreshAccount(a.identity) }
                IosButton("更多", style = IosButtonStyle.TINTED, modifier = Modifier.weight(1f)) { moreOpen = true }
            }
        }
        if (detailOpen) AccountDetailDialog(a) { detailOpen = false }
        if (moreOpen) AccountActionsDialog(
            onEdit = onEdit?.let { e -> { moreOpen = false; e() } },
            onDetail = { moreOpen = false; detailOpen = true },
            onRestart = onRestart?.let { r -> { moreOpen = false; r() } },
            onDelete = onDelete?.let { del -> { moreOpen = false; del() } },
            onDismiss = { moreOpen = false },
        )
    }
}

@Composable
private fun AccountActionsDialog(
    onEdit: (() -> Unit)?,
    onDetail: () -> Unit,
    onRestart: (() -> Unit)?,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    IosDialog(onDismiss = onDismiss, title = "账号操作", confirmText = "关闭", dismissText = "", onConfirm = onDismiss) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (onEdit != null) IosRow(title = "编辑账号", subtitle = "访问令牌 · 仓库 · 分支 · PROXY_KEY", onClick = onEdit)
            IosRow(title = "账号详情", subtitle = "网关地址 · 分支 · 运行时长 · 工作区 ID", onClick = onDetail)
            if (onRestart != null) IosRow(title = "重启工作区", subtitle = "停止并重新启动 CNB 云原生开发环境（需 account-engage:rw）", onClick = onRestart)
            if (onDelete != null) {
                IosRow(title = "删除账号", onClick = onDelete)
            }
        }
    }
}

@Composable
private fun AccountDetailDialog(a: AccountSnapshot, onDismiss: () -> Unit) {
    val p = LocalIos.current
    val clipboard = LocalClipboardManager.current
    val checked = if (a.lastCheckedAt > 0)
        java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date(a.lastCheckedAt)) else "—"
    IosDialog(onDismiss = onDismiss, title = "账号详情", confirmText = "关闭", dismissText = "", onConfirm = onDismiss) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            IosRow(title = "状态", value = a.state.badge + if (a.active) " · 当前" else "")
            if (a.url.isNotBlank()) {
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("网关地址", style = IosText.caption(), color = p.secondaryLabel, modifier = Modifier.width(64.dp))
                    Text(a.url, style = IosText.mono(), color = p.label, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    IosButton("复制", style = IosButtonStyle.TINTED, modifier = Modifier.width(54.dp)) {
                        clipboard.setText(AnnotatedString(a.url))
                    }
                }
            } else if (a.host.isNotBlank()) {
                IosRow(title = "主机", value = a.host)
            }
            if (a.branch.isNotBlank()) IosRow(title = "分支", value = a.branch)
            val uptime = formatUptime(a.runningSince)
            if (uptime.isNotBlank()) IosRow(title = "运行时长", value = uptime)
            IosRow(title = "最近检查", value = checked)
            if (a.workspaceId.isNotBlank()) IosRow(title = "工作区 ID", value = a.workspaceId, showDivider = false)
            if (a.notice.isNotBlank()) Text(a.notice, style = IosText.footnote(), color = p.secondaryLabel)
        }
    }
}

private fun modelBase(id: String): String = id.substringBefore(" · ").trim().ifBlank { id }
private fun modelRate(id: String): String = if (" · " in id) id.substringAfter(" · ").trim() else ""

@Composable
internal fun AccountModelsDialog(a: AccountSnapshot, vm: MainViewModel, onDismiss: () -> Unit) {
    val p = LocalIos.current
    val probeMap by vm.modelProbe.collectAsStateWithLifecycle()
    val status = probeMap[a.identity].orEmpty()
    val busy = status.startsWith("探测中")
    var draft by remember(a.identity, a.defaultModel) { mutableStateOf(a.defaultModel) }
    IosDialog(
        onDismiss = onDismiss,
        title = "模型设置",
        confirmText = "保存",
        dismissText = "取消",
        onConfirm = {
            if (draft != a.defaultModel) vm.setAccountDefaultModel(a.identity, draft)
            onDismiss()
        },
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (a.modelsCheckedAt <= 0L) "还没有可用模型"
                else "可用 ${a.availableModels.size} 个 · 点一行选择默认",
                style = IosText.caption(), color = p.secondaryLabel,
            )
            if (a.availableModels.isNotEmpty()) {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 300.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    a.availableModels.forEach { model ->
                        val selected = model == draft
                        IosRow(
                            title = modelBase(model),
                            subtitle = modelRate(model).ifBlank { null },
                            leading = { Text(if (selected) "●" else "○", color = if (selected) p.blue else p.tertiaryLabel) },
                            onClick = { draft = model },
                        )
                    }
                }
            }
            IosButton(if (busy) "探测中…" else "探测模型", style = IosButtonStyle.TINTED,
                enabled = !busy, modifier = Modifier.fillMaxWidth()) { vm.probeAccountModels(a.identity) }
            Text("探测会逐个验证模型，可能消耗少量额度", style = IosText.caption(), color = p.tertiaryLabel)
            if (status.isNotBlank()) Text(status, style = IosText.caption(), color = p.secondaryLabel)
        }
    }
}

@Composable
private fun AccountQuotaSummary(label: String, unit: String, b: Bucket?) {
    if (b == null) return
    val p = LocalIos.current
    val progress = ((b.usedPercent ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = IosText.caption(), color = p.secondaryLabel, modifier = Modifier.width(64.dp))
            Text(
                "已用 ${num1(b.consumed)} / ${num1(b.total)} $unit",
                style = IosText.footnote(),
                color = if (b.exhausted) p.red else p.label,
                modifier = Modifier.weight(1f),
                textAlign = androidx.compose.ui.text.style.TextAlign.End,
                maxLines = 1,
            )
        }
        Box(
            Modifier.fillMaxWidth().height(3.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(p.separator.copy(alpha = 0.4f)),
        ) {
            Box(
                Modifier.fillMaxWidth(progress).fillMaxHeight()
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (b.exhausted) p.red else p.blue),
            )
        }
        Text(
            "已结算 ${num1(b.used ?: 0.0)} · 冻结 ${num1(b.frozen)} · 剩余 ${num1(b.remain)} $unit",
            style = IosText.caption(), color = p.secondaryLabel, maxLines = 1,
        )
    }
}

@Composable
private fun AccountModelProgress(a: AccountSnapshot, vm: MainViewModel) {
    val p = LocalIos.current
    val probeMap by vm.modelProbe.collectAsStateWithLifecycle()
    val status = probeMap[a.identity].orEmpty()
    val busy = status.startsWith("探测中")
    val usable = a.availableModels.size
    val total = usable
    val frac = if (total > 0) (usable.toFloat() / total).coerceIn(0f, 1f) else 0f
    val progressMatch = Regex("""探测中\s+(\d+)\s*/\s*(\d+)""").find(status)
    val busyFrac = progressMatch?.let {
        val i = it.groupValues[1].toIntOrNull() ?: 0
        val n = it.groupValues[2].toIntOrNull() ?: 0
        if (n > 0) (i.toFloat() / n).coerceIn(0f, 1f) else 0f
    } ?: 0f
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("默认模型", style = IosText.caption(), color = p.secondaryLabel, modifier = Modifier.width(64.dp))
            if (a.defaultModel.isNotBlank()) {
                Text(modelBase(a.defaultModel), style = IosText.caption(), color = p.secondaryLabel,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            } else Text("未设置", style = IosText.caption(), color = p.tertiaryLabel, modifier = Modifier.weight(1f))
            Text(
                if (busy) status else if (a.modelsCheckedAt <= 0L) "未探测" else "$usable/$total",
                style = IosText.footnote(),
                color = if (busy) p.blue else if (usable > 0) p.label else p.secondaryLabel,
                textAlign = androidx.compose.ui.text.style.TextAlign.End,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp))
                .background(p.separator.copy(alpha = 0.4f)),
        ) {
            Box(
                Modifier.fillMaxWidth(if (busy) busyFrac else frac).fillMaxHeight().clip(RoundedCornerShape(2.dp))
                    .background(if (busy || usable > 0) p.blue else p.gray),
            )
        }
    }
}

@Composable
private fun AccountTrendBlock(trend: TrendInfo?) {
    val p = LocalIos.current
    val unit = "cr"
    if (trend == null || trend.points.size < 2) {
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("用量趋势", style = IosText.caption(), color = p.secondaryLabel, modifier = Modifier.weight(1f))
            Text(
                if (!trend?.points.isNullOrEmpty()) "采样中 · 还差 1 个点" else "暂无数据 · 巡检后自动采样",
                style = IosText.caption(), color = p.tertiaryLabel,
            )
        }
        return
    }
    val pts = trend.points
    val minP = pts.minOf { it.p }
    val maxP = pts.maxOf { it.p }
    // 不要用极小的 min-max 差把微小波动放大成“UI 错误”；至少给 5 个百分点量程并居中。
    val scale = maxOf(maxP - minP, 5.0)
    val mid = (maxP + minP) / 2.0
    val hi = mid + scale / 2.0
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("用量趋势", style = IosText.caption(), color = p.secondaryLabel, modifier = Modifier.weight(1f))
            Text("已用 ${num1(pts.first().p)}% → ${num1(pts.last().p)}%",
                style = IosText.caption(), color = p.trend)
        }
        Canvas(Modifier.fillMaxWidth().height(24.dp)) {
            fun pointAt(i: Int): Offset {
                val pt = pts[i]
                return Offset(
                    size.width * i / (pts.size - 1).toFloat(),
                    (size.height * ((hi - pt.p) / scale).toFloat()).coerceIn(0f, size.height),
                )
            }
            val line = Path()
            val area = Path()
            pts.forEachIndexed { i, _ ->
                val pt = pointAt(i)
                if (i == 0) { line.moveTo(pt.x, pt.y); area.moveTo(pt.x, size.height); area.lineTo(pt.x, pt.y) }
                else { line.lineTo(pt.x, pt.y); area.lineTo(pt.x, pt.y) }
            }
            area.lineTo(size.width, size.height); area.close()
            drawPath(area, p.trend.copy(alpha = 0.12f))
            drawPath(line, p.trend, style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            if (pts.size <= 24) pts.indices.forEach { i ->
                drawCircle(p.trend, radius = 2.dp.toPx(), center = pointAt(i))
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("近 ${pts.size} 个采样点", style = IosText.caption(), color = p.tertiaryLabel, modifier = Modifier.weight(1f))
            if (trend.perDay != null) {
                val eta = trend.etaDays?.let { "${num1(it)} 天" } ?: "—"
                Text("日均 ${num1(trend.perDay)} $unit · 预计可用 $eta",
                    style = IosText.caption(), color = p.secondaryLabel, maxLines = 1)
            }
        }
    }
}

private fun maskKey(key: String): String {
    if (key.isBlank()) return "未设置"
    return if (key.startsWith("sk-")) "sk-" + "•".repeat(8) else "•".repeat(10)
}

@Composable
private fun StatusQuotaLine(name: String, unit: String, b: Bucket) {
    val p = LocalIos.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(name, style = IosText.body(), color = p.label, modifier = Modifier.weight(1f))
            val head = if (b.exhausted) "已用尽 · " else ""
            Text(
                "${head}已用 ${num1(b.consumed)} / ${num1(b.total)} $unit",
                style = IosText.caption(),
                color = if (b.exhausted) p.red else p.secondaryLabel,
            )
        }
        val progress = ((b.usedPercent ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f)
        Box(
            Modifier.fillMaxWidth().height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(p.separator.copy(alpha = 0.45f)),
        ) {
            Box(
                Modifier.fillMaxWidth(progress).fillMaxHeight()
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (b.exhausted) p.red else p.blue),
            )
        }
        Text("已结算 ${num1(b.used ?: 0.0)} · 冻结 ${num1(b.frozen)} · 剩余 ${num1(b.remain)} $unit",
            style = IosText.caption(), color = p.secondaryLabel)
    }
}

private fun combineBuckets(list: List<Bucket>): Bucket? {
    if (list.isEmpty()) return null
    val total = list.sumOf { it.total }
    val frozen = list.sumOf { it.frozen }
    val remain = list.sumOf { it.remain }
    val used = if (list.all { it.used != null }) list.sumOf { it.used!! } else null
    val pct = if (total > 0 && used != null) ((used + frozen) / total * 100).coerceIn(0.0, 100.0) else null
    return list.first().copy(total = total, used = used, frozen = frozen, remain = remain, usedPercent = pct)
}
