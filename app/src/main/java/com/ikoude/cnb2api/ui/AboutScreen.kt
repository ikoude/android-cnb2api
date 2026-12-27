package com.ikoude.cnb2api.ui

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import com.ikoude.cnb2api.net.UpdateChecker
import com.ikoude.cnb2api.net.UpdateInfo
import com.ikoude.cnb2api.ui.ios.IosButton
import com.ikoude.cnb2api.ui.ios.IosButtonStyle
import kotlinx.coroutines.launch
import java.io.File
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ikoude.cnb2api.R
import com.ikoude.cnb2api.ui.ios.IosBadge
import com.ikoude.cnb2api.ui.ios.IosChevron
import com.ikoude.cnb2api.ui.ios.IosLargeTitle
import com.ikoude.cnb2api.ui.ios.IosRow
import com.ikoude.cnb2api.ui.ios.IosSection
import com.ikoude.cnb2api.ui.ios.IosText
import com.ikoude.cnb2api.ui.ios.LocalIos
import com.ikoude.cnb2api.vm.MainViewModel

private const val REPO_URL = "https://github.com/ikoude/android-cnb2api"
private const val RELEASES_URL = "$REPO_URL/releases"
private const val ISSUES_URL = "$REPO_URL/issues"

/** 关于页：版本、构建、开源地址与第三方组件。 */
@Composable
fun AboutScreen(@Suppress("UNUSED_PARAMETER") vm: MainViewModel) {
    val p = LocalIos.current
    val context = LocalContext.current

    val info = remember {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
        }.getOrNull()
    }
    val versionName = info?.versionName ?: "—"
    val versionCode = info?.let {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) it.longVersionCode
        else @Suppress("DEPRECATION") it.versionCode.toLong()
    } ?: 0L
    val minSdk = info?.applicationInfo?.minSdkVersion ?: 0
    val debuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    fun open(url: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }

    val scope = rememberCoroutineScope()
    var updateChecking by remember { mutableStateOf(false) }
    var updateInfo by remember { mutableStateOf<UpdateInfo?>(null) }
    var updateMessage by remember { mutableStateOf("") }
    var downloading by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableStateOf(0) }
    var downloadMessage by remember { mutableStateOf("") }

    fun doCheck() {
        if (updateChecking) return
        updateChecking = true
        updateMessage = "正在检查更新…"
        scope.launch {
            try {
                val info = UpdateChecker.fetchLatest()
                if (UpdateChecker.isNewer(info.version, versionName)) {
                    updateInfo = info
                    updateMessage = "发现新版本 v${info.version}（来源：${info.source}）"
                } else {
                    updateInfo = null
                    updateMessage = "已是最新版本（v$versionName）"
                }
            } catch (e: Exception) {
                updateMessage = "检查更新失败 · ${e.message ?: e.javaClass.simpleName}"
            } finally { updateChecking = false }
        }
    }

    fun doDownload() {
        val info = updateInfo ?: return
        if (downloading) return
        val url = info.apkUrl
        if (url.isNullOrBlank()) { open(info.htmlUrl); return }
        downloading = true
        downloadProgress = 0
        downloadMessage = ""
        scope.launch {
            try {
                val dir = File(context.filesDir, "updates").apply { mkdirs() }
                val dest = File(dir, "update-${info.version}.apk")
                val source = UpdateChecker.download(url, dest) { p -> downloadProgress = p }
                if (installApk(context, dest)) downloadMessage = "下载完成（来源：$source），已打开系统安装界面"
                else downloadMessage = "请在系统设置中允许「安装未知应用」后，再点「下载并安装」"
            } catch (e: Exception) {
                downloadMessage = "下载失败 · ${e.message ?: e.javaClass.simpleName}"
            } finally { downloading = false }
        }
    }

    LaunchedEffect(Unit) { doCheck() }

    Column(
        Modifier.fillMaxSize().background(p.groupedBg).verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp).padding(bottom = 76.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IosLargeTitle("关于")

        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.card).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                Modifier.size(88.dp).clip(RoundedCornerShape(22.dp)).background(Color(0xFFEDF3FB)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_launcher_foreground),
                    contentDescription = null,
                    tint = Color(0xFF185FA5),
                    modifier = Modifier.size(60.dp),
                )
            }
            Text("CNB2API", style = IosText.title(), color = p.label)
            Text("把 CNB2API 网关放到手机上", style = IosText.footnote(), color = p.secondaryLabel)
            IosBadge("v$versionName", p.blue)
        }

        IosSection(header = "应用信息") {
            IosRow(title = "版本", value = "$versionName（$versionCode）")
            IosRow(title = "包名", value = context.packageName)
            IosRow(title = "构建类型", value = if (debuggable) "调试版" else "正式版")
            IosRow(title = "最低系统", value = if (minSdk > 0) "Android 8.0（API $minSdk）" else "—", showDivider = false)
        }

        IosSection(header = "版本更新") {
            IosRow(
                title = "检查更新",
                subtitle = updateMessage.ifBlank { "从 GitHub Releases 检测新版本（不可达时自动切换国内镜像）" },
                onClick = { doCheck() },
                trailing = { if (updateChecking) Text("检查中…", style = IosText.caption(), color = p.gray) else IosChevron(false) },
                showDivider = updateInfo != null || downloadMessage.isNotBlank(),
            )
            if (updateInfo != null) {
                val info = updateInfo!!
                IosRow(
                    title = if (downloading) "下载中 $downloadProgress%…" else "下载并安装 v${info.version}（App 内）",
                    onClick = { doDownload() },
                    trailing = { if (!downloading) IosChevron(false) },
                    showDivider = true,
                )
                IosRow(
                    title = "查看发布说明",
                    onClick = { open(info.htmlUrl) },
                    trailing = { IosChevron(false) },
                    showDivider = info.notes.isNotBlank() || downloadMessage.isNotBlank(),
                )
                if (info.notes.isNotBlank()) {
                    Text("更新说明", style = IosText.caption(), color = p.secondaryLabel,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp))
                    MarkdownNotes(info.notes)
                }
            }
            if (downloadMessage.isNotBlank()) {
                Text(downloadMessage, style = IosText.caption(), color = p.secondaryLabel,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp))
            }
        }

        IosSection(header = "链接") {
            IosRow(
                title = "开源仓库", subtitle = REPO_URL,
                onClick = { open(REPO_URL) }, trailing = { IosChevron(false) },
            )
            IosRow(
                title = "发行版本", subtitle = "查看更新与下载安装包",
                onClick = { open(RELEASES_URL) }, trailing = { IosChevron(false) },
            )
            IosRow(
                title = "问题反馈", subtitle = "报告 Bug 或提建议",
                onClick = { open(ISSUES_URL) }, trailing = { IosChevron(false) }, showDivider = false,
            )
        }

        IosSection(header = "开源组件") {
            IosRow(title = "Jetpack Compose", value = "Apache-2.0")
            IosRow(title = "OkHttp", value = "Apache-2.0")
            IosRow(title = "NanoHTTPD", value = "BSD-3-Clause")
            IosRow(title = "BouncyCastle", value = "MIT")
            IosRow(title = "Haze", value = "Apache-2.0", showDivider = false)
        }

        Text(
            "© 2026 ikoude · 本应用与 CNB 官方无关",
            style = IosText.caption(), color = p.tertiaryLabel,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        )
    }
}

/** 用 FileProvider 调起系统安装界面；Android 8+ 需要「安装未知应用」权限。 */
private fun installApk(context: Context, file: File): Boolean {
    if (!context.packageManager.canRequestPackageInstalls()) {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        return false
    }
    return try {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val i = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(i)
        true
    } catch (e: Exception) { false }
}

/** 轻量 Markdown：### 标题、- 列表、**粗体**、`代码`。 */
@Composable
private fun MarkdownNotes(text: String) {
    val p = LocalIos.current
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        text.lines().forEach { raw ->
            val line = raw.trimEnd()
            when {
                line.startsWith("### ") -> Text(
                    markdownInline(line.removePrefix("### ")),
                    style = IosText.footnote().copy(fontWeight = FontWeight.SemiBold), color = p.label,
                )
                line.startsWith("## ") -> Text(
                    markdownInline(line.removePrefix("## ")),
                    style = IosText.body().copy(fontWeight = FontWeight.SemiBold), color = p.label,
                )
                line.startsWith("- ") -> Text(
                    markdownInline("• " + line.removePrefix("- ")),
                    style = IosText.footnote(), color = p.label,
                )
                line.isBlank() -> Spacer(Modifier.height(3.dp))
                else -> Text(markdownInline(line), style = IosText.footnote(), color = p.label)
            }
        }
    }
}

private fun markdownInline(src: String): AnnotatedString = buildAnnotatedString {
    val re = Regex("""\*\*(.+?)\*\*|`([^`]+)`""")
    var last = 0
    for (m in re.findAll(src)) {
        append(src.substring(last, m.range.first))
        val bold = m.groups[1]?.value
        if (bold != null) withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(bold) }
        else withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(m.groups[2]?.value.orEmpty()) }
        last = m.range.last + 1
    }
    append(src.substring(last))
}
