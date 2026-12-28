package com.ikoude.cnb2api.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ikoude.cnb2api.R
import com.ikoude.cnb2api.data.AccountConfig
import com.ikoude.cnb2api.data.AccountSnapshot
import com.ikoude.cnb2api.data.num1
import com.ikoude.cnb2api.data.OrgOption
import com.ikoude.cnb2api.data.RepoOption
import com.ikoude.cnb2api.ui.ios.IosBadge
import com.ikoude.cnb2api.ui.ios.IosButton
import com.ikoude.cnb2api.ui.ios.IosChevron
import com.ikoude.cnb2api.ui.ios.IosDialog
import com.ikoude.cnb2api.ui.ios.IosRow
import com.ikoude.cnb2api.ui.ios.IosButtonStyle
import com.ikoude.cnb2api.ui.ios.IosDragHandle
import com.ikoude.cnb2api.ui.ios.IosFieldRow
import com.ikoude.cnb2api.ui.ios.IosIconButton
import com.ikoude.cnb2api.ui.ios.IosLargeTitle
import com.ikoude.cnb2api.ui.ios.IosSection
import com.ikoude.cnb2api.ui.ios.IosText
import com.ikoude.cnb2api.ui.ios.LocalIos
import com.ikoude.cnb2api.vm.MainViewModel
import kotlinx.coroutines.launch

@Composable
fun AccountsScreen(vm: MainViewModel) {
    val s by vm.snapshot.collectAsStateWithLifecycle()
    val batchProbing by vm.batchProbing.collectAsStateWithLifecycle()
    val batchProgress by vm.batchProgress.collectAsStateWithLifecycle()
    val modelProbe by vm.modelProbe.collectAsStateWithLifecycle()
    val focusId by vm.focusAccount.collectAsStateWithLifecycle()
    val p = LocalIos.current
    var showAdd by rememberSaveable { mutableStateOf(false) }
    var expandedIds by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var reorderMode by remember { mutableStateOf(false) }
    var showModelManagement by rememberSaveable { mutableStateOf(false) }
    var modelManageId by rememberSaveable { mutableStateOf<String?>(null) }
    var editAccountId by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(focusId) {
        if (focusId != null) {
            expandedIds = expandedIds + focusId!!
            vm.consumeFocusAccount()
        }
    }

    Column(
        Modifier.fillMaxSize().background(p.groupedBg).verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp).padding(bottom = 76.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IosLargeTitle("账号", modifier = Modifier.weight(1f))
            IosIconButton(R.drawable.ic_refresh, "刷新全部", onClick = { vm.refreshAll() })
            Spacer(Modifier.width(8.dp))
            IosIconButton(R.drawable.ic_add, "添加账号", onClick = { showAdd = true })
        }
        if (s.accounts.isNotEmpty()) {
            val allOpen = s.accounts.all { it.identity in expandedIds }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    when {
                        reorderMode -> "拖动右侧把手调整顺序"
                        batchProbing -> batchProgress.ifBlank { "处理中…" }
                        else -> "共 ${s.accounts.size} 个账号"
                    },
                    style = IosText.caption(), color = p.secondaryLabel, modifier = Modifier.weight(1f),
                )
                if (!reorderMode) {
                    Text(
                        "模型管理",
                        style = IosText.caption(), color = p.blue,
                        modifier = Modifier.clickable { showModelManagement = true }
                            .padding(vertical = 6.dp, horizontal = 4.dp),
                    )
                    Text(
                        if (allOpen) "收起全部" else "展开全部",
                        style = IosText.caption(), color = p.blue,
                        modifier = Modifier.clickable {
                            expandedIds = if (allOpen) emptyList<String>() else s.accounts.map { it.identity }
                        }.padding(vertical = 6.dp, horizontal = 4.dp),
                    )
                    Text(
                        "排序",
                        style = IosText.caption(), color = p.blue,
                        modifier = Modifier.clickable { reorderMode = true }
                            .padding(vertical = 6.dp, horizontal = 8.dp),
                    )
                } else {
                    Text(
                        "完成",
                        style = IosText.caption(), color = p.blue,
                        modifier = Modifier.clickable { reorderMode = false }
                            .padding(vertical = 6.dp, horizontal = 8.dp),
                    )
                }
            }
        }
        if (s.accounts.isNotEmpty() && !reorderMode) AccountOverviewCard(s.accounts)

        fun moveAccount(id: String, delta: Int) {
            val list = vm.manager.accounts().toMutableList()
            val idx = list.indexOfFirst { acc ->
                "${com.ikoude.cnb2api.core.Monitor.fingerprint(acc.token)}@${acc.normalizedRepo}" == id
            }
            val j = idx + delta
            if (idx < 0 || j < 0 || j >= list.size) return
            val tmp = list[idx]; list[idx] = list[j]; list[j] = tmp
            vm.saveAccounts(list)
        }
        // 显示配置顺序（与「按顺序」策略/失败兜底顺序一致），支持上下移动。
        if (reorderMode) {
            AccountReorderCard(vm, s.accounts)
        } else s.accounts.forEach { a ->
            key(a.identity) {
                val isOpen = a.identity in expandedIds
                AccountCard(
                    a = a,
                    vm = vm,
                    onDelete = {
                        val next = vm.manager.accounts().filterNot { acc ->
                            "${com.ikoude.cnb2api.core.Monitor.fingerprint(acc.token)}@${acc.normalizedRepo}" == a.identity
                        }
                        vm.saveAccounts(next)
                    },
                    onEdit = { editAccountId = a.identity },
                    onRestart = { vm.restartAccount(a.identity) },
                    collapsible = true,
                    expanded = isOpen,
                    onToggle = { expandedIds = if (isOpen) expandedIds - a.identity else expandedIds + a.identity },
                    onMoveUp = if (s.accounts.firstOrNull()?.identity != a.identity) ({ moveAccount(a.identity, -1) }) else null,
                    onMoveDown = if (s.accounts.lastOrNull()?.identity != a.identity) ({ moveAccount(a.identity, +1) }) else null,
                )
            }
        }
        if (s.accounts.isEmpty()) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(p.card).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("还没有账号", style = IosText.body(), color = p.label)
                Text("点「添加账号」，按引导一步步填令牌、组织、仓库与密钥", style = IosText.footnote(), color = p.secondaryLabel)
            }
        }
    }

    if (showAdd) AddAccountWizard(
        vm = vm,
        onDismiss = { showAdd = false },
        onSaved = { id -> expandedIds = expandedIds + id },
    )
    if (showModelManagement) ModelManagementFlowDialog(
        accounts = s.accounts,
        probeState = modelProbe,
        probing = batchProbing,
        progress = batchProgress,
        selectedId = modelManageId,
        onPick = { id -> modelManageId = id },
        onBack = { modelManageId = null },
        onProbeAll = { vm.probeAllAccountModels() },
        onDismiss = { showModelManagement = false; modelManageId = null },
        vm = vm,
    )
    val editAcct = editAccountId?.let { id ->
        vm.manager.accounts().firstOrNull {
            "${com.ikoude.cnb2api.core.Monitor.fingerprint(it.token)}@${it.normalizedRepo}" == id
        }
    }
    if (editAcct != null) EditAccountDialog(vm, editAcct) { editAccountId = null }
}

@Composable
private fun ModelManagementFlowDialog(
    accounts: List<AccountSnapshot>,
    probeState: Map<String, String>,
    probing: Boolean,
    progress: String,
    selectedId: String?,
    onPick: (String) -> Unit,
    onBack: () -> Unit,
    onProbeAll: () -> Unit,
    onDismiss: () -> Unit,
    vm: MainViewModel,
) {
    val p = LocalIos.current
    val selected = selectedId?.let { id -> accounts.firstOrNull { it.identity == id } }
    val sub = selected != null
    var draft by remember(selectedId, selected?.defaultModel) { mutableStateOf(selected?.defaultModel ?: "") }
    IosDialog(
        onDismiss = if (sub) onBack else onDismiss,
        title = if (sub) "模型设置" else "模型管理",
        confirmText = if (sub) "保存" else if (probing) "探测中…" else "探测模型",
        dismissText = "取消",
        onConfirm = {
            if (sub && selected != null) {
                if (draft != selected.defaultModel) vm.setAccountDefaultModel(selected.identity, draft)
                onBack()
            } else if (!probing) onProbeAll()
        },
    ) {
        if (sub && selected != null) {
            AccountModelsContent(selected, vm, draft, { draft = it })
        } else {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    if (probing) "正在探测 · ${progress.ifBlank { "探测中…" }}"
                    else "点击账号设置默认模型；「探测模型」一次探测全部账号",
                    style = IosText.caption(), color = p.secondaryLabel,
                )
                accounts.forEach { a ->
                    val st = probeState[a.identity].orEmpty()
                    val def = a.defaultModel.substringBefore(" · ").ifBlank { "未设置" }
                    val base = if (a.modelsCheckedAt <= 0L) "可用 0 个 · 默认 $def"
                    else "可用 ${a.availableModels.size} 个 · 默认 $def"
                    val subText = if (st.startsWith("探测中")) "$base · $st" else base
                    IosRow(
                        title = a.label,
                        subtitle = subText,
                        trailing = { IosChevron(false) },
                        onClick = { onPick(a.identity) },
                    )
                }
            }
        }
    }
}

@Composable
private fun EditAccountDialog(vm: MainViewModel, account: AccountConfig, onDismiss: () -> Unit) {
    val p = LocalIos.current
    var token by remember(account) { mutableStateOf(account.token) }
    var repo by remember(account) { mutableStateOf(account.repo) }
    var proxyKey by remember(account) { mutableStateOf(account.proxyKey) }
    var branch by remember(account) { mutableStateOf(account.branch) }
    var port by remember(account) { mutableStateOf(account.port.toString()) }
    var message by remember(account) { mutableStateOf("") }
    IosDialog(
        onDismiss = onDismiss, title = "编辑账号", confirmText = "保存", dismissText = "取消",
        onConfirm = {
            if (token.isBlank()) message = "访问令牌不能为空"
            else if (!repo.contains("/")) message = "仓库需要 组织/仓库"
            else if (proxyKey.isBlank()) message = "PROXY_KEY 不能为空"
            else {
                val updated = account.copy(
                    token = token.trim(), repo = repo.trim(), proxyKey = proxyKey.trim(),
                    branch = branch.trim(), port = (port.trim().toIntOrNull() ?: 0).coerceAtLeast(0),
                )
                val oldId = "${com.ikoude.cnb2api.core.Monitor.fingerprint(account.token)}@${account.normalizedRepo}"
                vm.saveAccounts(vm.manager.accounts().map { acc ->
                    if ("${com.ikoude.cnb2api.core.Monitor.fingerprint(acc.token)}@${acc.normalizedRepo}" == oldId) updated else acc
                })
                onDismiss()
            }
        },
    ) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text("修改后立即生效；模型探测结果和默认模型会保留。", style = IosText.caption(), color = p.secondaryLabel)
            WizardField("访问令牌", token, { token = it; message = "" }, "令牌", secure = true)
            WizardField("仓库", repo, { repo = it; message = "" }, "组织/仓库")
            WizardField("PROXY_KEY", proxyKey, { proxyKey = it; message = "" }, "sk-...", secure = true)
            WizardField("分支", branch, { branch = it }, "留空用全局（main）")
            WizardField("端口", port, { port = it.filter { c -> c.isDigit() } }, "0 = 用全局端口", keyboardType = KeyboardType.Number)
            if (message.isNotBlank()) Text(message, style = IosText.footnote(), color = p.red)
        }
    }
}

@Composable
private fun AccountOverviewCard(accounts: List<AccountSnapshot>) {
    val p = LocalIos.current
    // 额度是按组织算的，同组织多个账号只能算一次（与仪表盘 totalCredit 的 distinctBy(org) 一致）。
    val orgLedgers = accounts.mapNotNull { a -> a.ledger?.let { a.org to it } }
        .distinctBy { it.first }.map { it.second }
    val credits = orgLedgers.mapNotNull { it.credit }
    val hourBuckets = orgLedgers.mapNotNull { it.coreHours }
    val usable = accounts.count { it.usable }
    val states = accounts.groupingBy { it.state.badge }.eachCount()
        .entries.joinToString(" · ") { "${it.key} ${it.value}" }

    fun sumTotal(bs: List<com.ikoude.cnb2api.data.Bucket>) = bs.sumOf { it.total }
    fun sumUsed(bs: List<com.ikoude.cnb2api.data.Bucket>): Double? =
        if (bs.isNotEmpty() && bs.all { it.used != null }) bs.sumOf { it.used!! } else null
    fun sumFrozen(bs: List<com.ikoude.cnb2api.data.Bucket>) = bs.sumOf { it.frozen }
    fun sumRemain(bs: List<com.ikoude.cnb2api.data.Bucket>) = bs.sumOf { it.remain }

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.card).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("账号总览", style = IosText.headline(), color = p.label, modifier = Modifier.weight(1f))
            IosBadge("可用 $usable/${accounts.size}", if (usable == accounts.size) p.green else p.orange)
        }
        Text(states, style = IosText.caption(), color = p.secondaryLabel)
        if (credits.isNotEmpty() && sumTotal(credits) > 0) {
            val total = sumTotal(credits); val used = sumUsed(credits); val frozen = sumFrozen(credits); val remain = sumRemain(credits)
            OverviewQuotaLine("AI credits", "cr", used, frozen, remain, total)
        }
        if (hourBuckets.isNotEmpty() && sumTotal(hourBuckets) > 0) {
            val total = sumTotal(hourBuckets); val used = sumUsed(hourBuckets); val frozen = sumFrozen(hourBuckets); val remain = sumRemain(hourBuckets)
            OverviewQuotaLine("核时", "h", used, frozen, remain, total)
        }
    }
}

@Composable
private fun OverviewQuotaLine(label: String, unit: String, used: Double?, frozen: Double, remain: Double, total: Double) {
    val p = LocalIos.current
    val consumed = total - remain
    val progress = ((consumed / total).toFloat()).coerceIn(0f, 1f)
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = IosText.caption(), color = p.secondaryLabel, modifier = Modifier.weight(1f))
            Text("已用 ${num1(consumed)} / ${num1(total)} $unit", style = IosText.footnote(), color = p.label)
        }
        Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(p.separator.copy(alpha = 0.4f))) {
            Box(Modifier.fillMaxWidth(progress).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(p.blue))
        }
        Text("已结算 ${used?.let { num1(it) } ?: "?"} · 冻结 ${num1(frozen)} · 剩余 ${num1(remain)} $unit",
            style = IosText.caption(), color = p.secondaryLabel)
    }
}

@Composable
private fun WizardField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    secure: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    val p = LocalIos.current
    val clipboard = LocalClipboardManager.current
    var visible by remember { mutableStateOf(!secure) }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = IosText.caption(), color = p.secondaryLabel, modifier = Modifier.weight(1f))
            if (secure) {
                Text(
                    if (visible) "隐藏" else "显示", style = IosText.caption(), color = p.blue,
                    modifier = Modifier.clickable { visible = !visible }.padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
            Text(
                "粘贴", style = IosText.caption(), color = p.blue,
                modifier = Modifier.clickable {
                    clipboard.getText()?.text?.let { if (it.isNotBlank()) onValueChange(it) }
                }.padding(horizontal = 6.dp, vertical = 4.dp),
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            singleLine = true,
            textStyle = IosText.body().copy(color = p.label),
            cursorBrush = SolidColor(p.blue),
            visualTransformation = if (secure && !visible) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            decorationBox = { inner ->
                Box(Modifier.fillMaxWidth()) {
                    if (value.isEmpty()) {
                        Text(placeholder, style = IosText.body().copy(color = p.tertiaryLabel), maxLines = 1)
                    }
                    inner()
                }
            },
        )
        HorizontalDivider(
            color = p.separator, thickness = 0.5.dp,
            modifier = Modifier.padding(top = 8.dp, bottom = 8.dp),
        )
    }
}

private data class ScopeRow(
    val scope: String,
    val desc: String,
    val required: Boolean,
    val statusOverride: String? = null,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PermissionTable(scopeMissing: List<String>, repoScopeMissing: List<String>?, verified: Boolean) {
    val p = LocalIos.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val rows = listOf(
        ScopeRow("account-profile:r", "登录校验、显示用户名", true),
        ScopeRow("account-engage:r", "列出工作区/仓库/组织", true),
        ScopeRow("repo-cnb-trigger:r", "读启动日志取地址（与 :rw 二选一）", true),
        ScopeRow("repo-cnb-trigger:rw", "启动工作区（需要自动启动时替代 :r，启动时校验）", false, statusOverride = "启动时校验"),
        ScopeRow("repo-cnb-detail:r", "工作区详情，取地址更快", false),
        ScopeRow("group-resource:r", "组织额度 / 核时", false),
    )
    // 用户期望的展开状态；键盘打开时只临时折叠，不覆盖用户选择，键盘关闭后自动恢复。
    var userExpanded by rememberSaveable { mutableStateOf(false) }
    val imeVisible = WindowInsets.isImeVisible
    val expanded = userExpanded && !imeVisible
    val missingCount = rows.count { it.scope in scopeMissing || repoScopeMissing?.contains(it.scope) == true }

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(p.fill).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable {
                if (expanded) {
                    userExpanded = false
                } else {
                    focus.clearFocus()
                    keyboard?.hide()
                    userExpanded = true
                }
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("权限表", style = IosText.caption(), color = p.secondaryLabel, modifier = Modifier.weight(1f))
            Text(if (expanded) "收起" else "展开", style = IosText.caption(), color = p.blue)
        }
        if (!expanded) {
            Text(
                if (missingCount > 0) "$missingCount 项缺失 · 点展开查看" else "共 ${rows.size} 项 · 点展开查看",
                style = IosText.caption(), color = if (missingCount > 0) p.red else p.secondaryLabel,
            )
            return@Column
        }
        rows.forEach { row ->
            val missing = row.scope in scopeMissing || repoScopeMissing?.contains(row.scope) == true
            val repoUnknown = row.scope.startsWith("repo-cnb-") && repoScopeMissing == null
            val status = row.statusOverride ?: when {
                !verified -> "待验证"
                repoUnknown -> "待仓库校验"
                missing -> "缺失"
                else -> "已具备"
            }
            val color = when {
                missing -> p.red
                row.statusOverride != null || !verified || repoUnknown -> p.gray
                else -> p.green
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(row.scope, style = IosText.mono(), color = p.label, modifier = Modifier.weight(1f))
                IosBadge(status, color)
            }
            Text((if (row.required) "必需 · " else "可选 · ") + row.desc, style = IosText.caption(), color = p.secondaryLabel)
        }
        Text("不需要：repo-cnb-history:r；重启工作区需要 account-engage:rw；repo-basic-info:r 可选（仅判断仓库是否存在）",
            style = IosText.caption(), color = p.tertiaryLabel)
    }
}

@Composable
private fun AccountReorderCard(vm: MainViewModel, accounts: List<AccountSnapshot>) {
    val p = LocalIos.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val rowHeight = with(density) { 56.dp.toPx() }
    val itemsState = rememberUpdatedState(accounts)
    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragY by remember { mutableFloatStateOf(0f) }
    var dropIndex by remember { mutableIntStateOf(-1) }

    IosSection(header = "账号顺序", footer = "长按右侧把手拖动；松手后保存顺序，影响「按顺序」策略与失败兜底。") {
        accounts.forEachIndexed { index, a ->
            Column {
                if (draggingId != null && draggingId != a.identity && dropIndex == index) {
                    Box(Modifier.fillMaxWidth().height(2.dp).background(p.blue))
                }
                Row(
                    Modifier.fillMaxWidth().height(56.dp)
                        .graphicsLayer {
                            val active = draggingId == a.identity
                            val scale = if (active) 1.03f else 1f
                            scaleX = scale; scaleY = scale
                            shadowElevation = if (active) 12.dp.toPx() else 0f
                            translationY = if (active) {
                                val limit = rowHeight * (accounts.size - 1).coerceAtLeast(1)
                                dragY.coerceIn(-limit, limit)
                            } else 0f
                        }
                        .background(if (draggingId == a.identity) p.card else p.card.copy(alpha = 0.6f))
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(a.label, style = IosText.body(), color = p.label, modifier = Modifier.weight(1f), maxLines = 1)
                    if (draggingId == a.identity) IosBadge("拖动中", p.blue)
                    Box(
                        Modifier.size(36.dp).pointerInput(a.identity) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = {
                                    draggingId = a.identity
                                    dragY = 0f
                                    dropIndex = itemsState.value.indexOfFirst { it.identity == a.identity }
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                },
                                onDragEnd = {
                                    val current = itemsState.value
                                    val from = current.indexOfFirst { it.identity == a.identity }
                                    if (from >= 0 && dropIndex in current.indices && dropIndex != from) {
                                        val list = vm.manager.accounts().toMutableList()
                                        val fromAcc = list.indexOfFirst { acc ->
                                            "${com.ikoude.cnb2api.core.Monitor.fingerprint(acc.token)}@${acc.normalizedRepo}" == a.identity
                                        }
                                        if (fromAcc >= 0 && dropIndex in list.indices) {
                                            val item = list.removeAt(fromAcc)
                                            list.add(dropIndex, item)
                                            vm.saveAccounts(list)
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            vm.notify("顺序已调整")
                                        }
                                    }
                                    draggingId = null; dragY = 0f; dropIndex = -1
                                },
                                onDragCancel = { draggingId = null; dragY = 0f; dropIndex = -1 },
                            ) { change, amount ->
                                change.consume()
                                dragY += amount.y
                                val current = itemsState.value
                                val from = current.indexOfFirst { it.identity == a.identity }
                                if (from >= 0) {
                                    val steps = kotlin.math.round(dragY / rowHeight).toInt()
                                    dropIndex = (from + steps).coerceIn(0, current.lastIndex)
                                }
                            }
                        },
                        contentAlignment = Alignment.Center,
                    ) {
                        IosDragHandle()
                    }
                }
                if (index != accounts.lastIndex) {
                    androidx.compose.material3.HorizontalDivider(color = p.separator, thickness = 0.5.dp, modifier = Modifier.padding(start = 14.dp))
                }
            }
        }
    }
}

@Composable
private fun StepDots(step: Int, total: Int) {
    val p = LocalIos.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        for (i in 1..total) {
            Box(
                Modifier.size(if (i == step) 7.dp else 6.dp).clip(CircleShape)
                    .background(if (i <= step) p.blue else p.gray4),
            )
        }
        Spacer(Modifier.width(4.dp))
        Text("第 $step 步 / 共 $total 步", style = IosText.caption(), color = p.secondaryLabel)
    }
}

@Composable
private fun SelectRow(text: String, selected: Boolean, onClick: () -> Unit) {
    val p = LocalIos.current
    Row(
        Modifier.fillMaxWidth().clickable { onClick() }.padding(vertical = 9.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f), style = IosText.body(), color = if (selected) p.blue else p.label)
        if (selected) Box(Modifier.size(8.dp).clip(CircleShape).background(p.blue))
    }
}

@Composable
private fun AddAccountWizard(vm: MainViewModel, onDismiss: () -> Unit, onSaved: (String) -> Unit) {
    val p = LocalIos.current
    var step by remember { mutableIntStateOf(1) }
    var token by remember { mutableStateOf("") }
    var orgs by remember { mutableStateOf<List<OrgOption>>(emptyList()) }
    var org by remember { mutableStateOf("") }
    var repos by remember { mutableStateOf<List<RepoOption>>(emptyList()) }
    var repo by remember { mutableStateOf("") }
    var proxyKey by remember { mutableStateOf("") }
    var branch by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var scopeMissing by remember { mutableStateOf<List<String>>(emptyList()) }
    var repoScopeMissing by remember { mutableStateOf<List<String>?>(null) }
    var permBusy by remember { mutableStateOf(false) }
    var previewModels by remember { mutableStateOf<List<String>>(emptyList()) }
    var previewTotal by remember { mutableIntStateOf(0) }
    var defaultModel by remember { mutableStateOf("") }
    var modelProbeBusy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val total = 4
    fun finalRepo(): String = if (repo.contains("/")) repo else if (org.isNotBlank() && repo.isNotBlank()) "$org/$repo" else repo
    LaunchedEffect(step, finalRepo()) {
        if (step == 4 && finalRepo().contains("/") && token.isNotBlank()) {
            permBusy = true
            repoScopeMissing = runCatching { vm.probeRepoScopes(token.trim(), finalRepo()) }.getOrNull()
            permBusy = false
        }
    }


    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(
            Modifier.fillMaxWidth().fillMaxHeight()
                .statusBarsPadding().navigationBarsPadding().imePadding()
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
        Column(
            Modifier.fillMaxWidth().heightIn(min = 260.dp, max = 720.dp)
                .clip(RoundedCornerShape(14.dp)).background(p.card).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("添加 CNB 账号", style = IosText.headline().copy(fontWeight = FontWeight.SemiBold), color = p.label)
            StepDots(step, total)

            Column(
                Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (step) {
                    1 -> {
                        Text("粘贴 CNB 访问令牌（不以 sk- 开头）", style = IosText.footnote(), color = p.secondaryLabel)
                        WizardField("令牌", token, { token = it; message = "" }, "粘贴访问令牌", secure = true)
                        PermissionTable(scopeMissing, repoScopeMissing, verified = step > 1)
                    }
                    2 -> {
                        Text("选择组织（来自令牌可访问的列表）", style = IosText.footnote(), color = p.secondaryLabel)
                        orgs.forEach { o ->
                            val base = o.name
                            val suffix = o.credit?.let { c ->
                                if (c.exhausted) "已用尽" else "可用 ${num1(c.remain)}/${num1(c.total)} cr"
                            } ?: "额度未知"
                            SelectRow("$base · $suffix", o.name == org) { org = o.name }
                        }
                        if (orgs.isEmpty()) Text("没有读到组织 · 返回重试验证", style = IosText.footnote(), color = p.orange)
                    }
                    3 -> {
                        if (org.isNotBlank()) {
                            Text("组织：$org", style = IosText.caption(), color = p.blue)
                        }
                        Text("选择仓库（优先选「运行中」的）", style = IosText.footnote(), color = p.secondaryLabel)
                        repos.forEach { opt ->
                            val label = opt.repo + (if (opt.running) " · 运行中" else "") +
                                (if (opt.branch.isNotBlank()) " · ${opt.branch}" else "")
                            SelectRow(label, opt.repo == repo) {
                                repo = opt.repo
                                if (opt.branch.isNotBlank()) branch = opt.branch
                            }
                        }
                        IosFieldRow("或手填", repo, { repo = it }, "组织/仓库", showDivider = false)
                        if (scopeMissing.isNotEmpty()) {
                            Text("令牌缺少权限：${scopeMissing.joinToString("、")} · 在 CNB 头像 → 访问令牌中勾选",
                                style = IosText.caption(), color = p.red)
                        }
                    }
                    else -> {
                        Text("填写该仓库的 PROXY_KEY（来自 .cnb.yml 的 env）", style = IosText.footnote(), color = p.secondaryLabel)
                        if (permBusy) {
                            Text("正在校验仓库权限…", style = IosText.caption(), color = p.secondaryLabel)
                        } else if (repoScopeMissing?.isNotEmpty() == true) {
                            Text("仓库权限缺失：${repoScopeMissing.orEmpty().joinToString("、")} · 缺少 repo-cnb-trigger:r 时无法取地址",
                                style = IosText.caption(), color = p.red)
                        }
                        PermissionTable(scopeMissing, repoScopeMissing, verified = true)
                        WizardField("PROXY_KEY", proxyKey, {
                            proxyKey = it; previewModels = emptyList(); previewTotal = 0; defaultModel = ""
                        }, "sk-...", secure = true)
                        WizardField("分支", branch, { branch = it }, "留空用全局（main）")
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(p.fill).padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text("默认模型（可选）", style = IosText.caption(), color = p.secondaryLabel)
                            Text("点「探测模型」列出该账号可用模型，点一行设为默认模型",
                                style = IosText.caption(), color = p.secondaryLabel)
                            IosButton(if (modelProbeBusy) "探测中…" else "探测模型", style = IosButtonStyle.TINTED,
                                enabled = !busy && proxyKey.isNotBlank() && finalRepo().contains("/"),
                                modifier = Modifier.fillMaxWidth()) {
                                busy = true; modelProbeBusy = true; message = "模型探测中…"
                                scope.launch {
                                    vm.probeModelsPreview(token.trim(), finalRepo(), proxyKey.trim(), branch.trim()).fold(
                                        onSuccess = { (models, total) ->
                                            previewModels = models; previewTotal = total
                                            if (defaultModel !in models) defaultModel = ""
                                            message = "已找到 ${models.size}/$total 个可用模型，可点一行设为默认"
                                        },
                                        onFailure = { message = "模型探测失败 · ${it.message}" },
                                    )
                                    busy = false; modelProbeBusy = false
                                }
                            }
                            previewModels.forEach { model ->
                                SelectRow(model, defaultModel == model) { defaultModel = model }
                            }
                        }
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(p.fill).padding(10.dp)) {
                            Text("即将添加", style = IosText.caption(), color = p.secondaryLabel)
                            Text(finalRepo(), style = IosText.body(), color = p.label)
                        }
                        IosButton(
                            "验证 PROXY_KEY", style = IosButtonStyle.TINTED,
                            enabled = !busy && proxyKey.isNotBlank() && finalRepo().contains("/"),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            busy = true; message = "验证中…"
                            scope.launch {
                                val err = vm.verifyProxyKey(token.trim(), finalRepo(), proxyKey.trim(), branch.trim())
                                message = err ?: "密钥可用 · 网关接受该 PROXY_KEY"
                                busy = false
                            }
                        }
                    }
                }
                if (message.isNotBlank()) {
                    val error = Regex("失败|拒绝|错误|不可用|无效").containsMatchIn(message)
                    Text(
                        message,
                        style = IosText.footnote(),
                        color = if (error) p.red else p.secondaryLabel,
                    )
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IosButton(if (step == 1) "取消" else "上一步", style = IosButtonStyle.PLAIN, enabled = !busy, modifier = Modifier.weight(1f)) {
                    if (step == 1) onDismiss() else { step -= 1; message = "" }
                }
                IosButton(
                    if (step == total) "保存" else "下一步",
                    style = IosButtonStyle.FILLED,
                    enabled = !busy && when (step) {
                        1 -> token.isNotBlank()
                        2 -> org.isNotBlank()
                        3 -> finalRepo().contains("/")
                        else -> proxyKey.isNotBlank() && !permBusy && "repo-cnb-trigger:r" !in repoScopeMissing.orEmpty()
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    when (step) {
                        1 -> {
                            busy = true; message = ""
                            scope.launch {
                                vm.probeToken(token.trim()).fold(
                                    onSuccess = { orgs = it; org = it.firstOrNull()?.name.orEmpty(); step = 2 },
                                    onFailure = { message = it.message ?: "令牌验证失败" },
                                )
                                busy = false
                            }
                        }
                        2 -> {
                            busy = true
                            scope.launch {
                                try {
                                    repos = vm.probeRepos(token.trim(), org)
                                    repo = repos.firstOrNull()?.repo ?: ""
                                    branch = repos.firstOrNull()?.branch.orEmpty()
                                    scopeMissing = runCatching { vm.probeScopes(token.trim(), org) }.getOrDefault(emptyList())
                                    step = 3
                                } catch (e: Exception) {
                                    message = "仓库获取失败 · ${e.message ?: e.javaClass.simpleName}"
                                } finally { busy = false }
                            }
                        }
                        3 -> step = 4
                        else -> {
                            if (finalRepo().contains("/") && proxyKey.isNotBlank()) {
                                val next = vm.manager.accounts() + AccountConfig(
                                    token = token.trim(), repo = finalRepo(), proxyKey = proxyKey.trim(), branch = branch.trim(),
                                    availableModels = previewModels,
                                    defaultModel = defaultModel.takeIf { it in previewModels } ?: "",
                                    modelsCheckedAt = if (previewModels.isNotEmpty()) System.currentTimeMillis() else 0L,
                                    modelTotal = previewTotal,
                                )
                                val id = "${com.ikoude.cnb2api.core.Monitor.fingerprint(token.trim())}@${com.ikoude.cnb2api.data.normalizeRepo(finalRepo())}"
                                vm.saveAccounts(next)
                                onSaved(id)
                                onDismiss()
                            }
                        }
                    }
                }
            }
        }
        }
    }
}
