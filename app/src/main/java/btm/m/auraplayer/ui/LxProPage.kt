// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import btm.m.auraplayer.AuraApplication
import btm.m.auraplayer.AuraViewModel
import btm.m.auraplayer.lxpro.lxPlatformLabel
import btm.m.auraplayer.lxpro.lxQualityLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.Text as MochiText

private val LX_TABS = listOf("音源", "设置")

@Composable
internal fun LxProPage(
    model: AuraViewModel,
    padding: PaddingValues,
) {
    val context = LocalContext.current
    val app = context.applicationContext as AuraApplication
    val engine = app.lxpro
    val state by engine.state.collectAsState()
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var tab by remember { mutableIntStateOf(0) }

    fun toast(message: String) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()

    // 音源
    var importUrl by remember { mutableStateOf("") }
    var importing by remember { mutableStateOf(false) }
    val scriptPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val raw = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                }
                val displayName = uri.lastPathSegment?.substringAfterLast('/') ?: "import.js"
                val records = engine.importScript(raw, displayName)
                toast("已导入 ${records.size} 个脚本：${records.joinToString("、") { it.name }}")
            } catch (e: Exception) {
                toast("导入脚本失败：${e.message}")
            }
        }
    }

    LaunchedEffect(model.lxNotice) {
        model.lxNotice?.let { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            model.lxNotice = null
        }
    }

    AuraMochiTheme {
        LazyColumn(
            modifier = pageContentModifier(),
            state = listState,
            contentPadding = padding,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "lx_tabs") {
                AuraSegmentedControl(
                    tabs = LX_TABS,
                    selected = tab,
                    onSelected = { tab = it },
                    backdrop = null,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item(key = "lx_status") {
                val enabledScripts = state.scripts.count { it.enabled }
                Text(
                    "洛雪音源 ${if (state.settings.enabled) "已启用" else "已停用"} · 已加载脚本 $enabledScripts/${state.scripts.size} · 音源列表顺序即优先级",
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
            }

            when (tab) {
                0 -> {
                    item(key = "lx_source_import") {
                        Group("导入音源脚本") {
                            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    MochiButton(onClick = { scriptPicker.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f)) { MochiText("从文件导入 (.js/.json)") }
                                    MochiButton(onClick = { toast("可选择 allinone/latest.js 或 LX Music 的 user_api.json") }, modifier = Modifier.weight(1f), style = MochiButtonStyle.Tonal) { MochiText("格式说明") }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    AuraTextField(value = importUrl, onValueChange = { importUrl = it }, label = "脚本订阅链接（https://…/latest.js）", singleLine = true, modifier = Modifier.weight(1f))
                                    MochiButton(onClick = {
                                        val u = importUrl.trim()
                                        if (u.isBlank()) { toast("请输入链接"); return@MochiButton }
                                        importing = true
                                        scope.launch {
                                            try {
                                                val records = engine.importFromUrl(u)
                                                importUrl = ""
                                                toast("已导入 ${records.size} 个脚本：${records.joinToString("、") { it.name }}")
                                            } catch (e: Exception) { toast("导入失败：${e.message}") }
                                            finally { importing = false }
                                        }
                                    }, enabled = !importing, modifier = Modifier.weight(1f)) { MochiText(if (importing) "导入中…" else "导入链接") }
                                }
                                Text("支持 LX Music 脚本、gz_ 压缩脚本、user_api.json；脚本只在你本机运行，导入前请确认来源可信。", style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                            }
                        }
                    }
                    if (state.scripts.isEmpty()) {
                        item(key = "lx_source_empty") { EmptyState("尚未导入洛雪脚本", "导入后可在播放器的音质菜单中切换音源脚本，用脚本解析 QQ、网易云、酷狗、酷我的播放地址；脚本顺序决定解析优先级。") }
                    }
                    itemsIndexed(state.scripts, key = { _, s -> "src_${s.id}" }) { index, record ->
                        Group("${if (state.settings.activeScriptId == record.id) "★ " else ""}${record.name}${if (record.version.isNotBlank()) " v${record.version}" else ""}") {
                            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (record.description.isNotBlank()) Text(record.description, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                                val supportText = record.sources.entries.joinToString("  ") { (p, s) ->
                                    "${lxPlatformLabel(p)}: ${s.qualities.joinToString("/") { lxQualityLabel(it) }}"
                                }
                                Text("支持：$supportText", style = MiuixTheme.textStyles.body2)
                                Text("作者：${record.author.ifBlank { "未知" }} · 文件：${record.fileName.ifBlank { "-" }}", style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 1)
                                if (record.lastError.isNotBlank()) Text("最近错误：${record.lastError}", style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.error)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    MochiButton(onClick = { engine.setScriptEnabled(record.id, !record.enabled) }, modifier = Modifier.weight(1f), style = MochiButtonStyle.Tonal) { MochiText(if (record.enabled) "停用" else "启用") }
                                    MochiButton(onClick = { engine.setActiveScript(record.id); toast("已将「${record.name}」设为默认音源") }, enabled = state.settings.activeScriptId != record.id, modifier = Modifier.weight(1f)) { MochiText("设为默认") }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    MochiButton(onClick = { engine.moveScript(record.id, true) }, enabled = index > 0, modifier = Modifier.weight(1f), style = MochiButtonStyle.Tonal) { MochiText("上移") }
                                    MochiButton(onClick = { engine.moveScript(record.id, false) }, enabled = index < state.scripts.lastIndex, modifier = Modifier.weight(1f), style = MochiButtonStyle.Tonal) { MochiText("下移") }
                                    MochiButton(onClick = {
                                        scope.launch {
                                            val msg = engine.checkScriptUpdate(record.id)
                                            toast(msg)
                                        }
                                    }, enabled = record.updateUrl.isNotBlank(), modifier = Modifier.weight(1f), style = MochiButtonStyle.Tonal) { MochiText("检查更新") }
                                    MochiButton(onClick = { engine.removeScript(record.id); toast("已删除脚本「${record.name}」") }, modifier = Modifier.weight(1f), style = MochiButtonStyle.Tonal) { MochiText("删除") }
                                }
                            }
                        }
                    }
                }
                else -> {
                    item(key = "lx_set_enable") {
                        Group("洛雪音乐") {
                            SwitchPreference("启用洛雪音源", "关闭后播放器音质菜单不再显示洛雪音源/平台切换，内置源替换也会停用。", state.settings.enabled) { enabled ->
                                engine.updateSettings { it.copy(enabled = enabled) }
                            }
                            SwitchPreference("自动音质降级", "脚本没有目标音质时按 128k→320k→无损→Hi-Res 阶梯回退。", state.settings.autoDowngrade) { v ->
                                engine.updateSettings { it.copy(autoDowngrade = v) }
                            }
                            SwitchPreference("失败时跨平台换源", "当前平台解析失败时，按平台优先级搜索同一首歌并换平台解析。", state.settings.includeUnconfigured) { v ->
                                engine.updateSettings { it.copy(includeUnconfigured = v) }
                            }
                            SwitchPreference("记住跨平台结果", "记录最近可用的平台与脚本，下次优先尝试。", state.settings.rememberSwitch) { v ->
                                engine.updateSettings { it.copy(rememberSwitch = v) }
                            }
                            SwitchPreference("严格匹配", "跨平台搜索时要求歌名与歌手同时匹配。", state.settings.strictMatch) { v ->
                                engine.updateSettings { it.copy(strictMatch = v) }
                            }
                            SwitchPreference("自动切换提示", "换源成功时弹出提示。", state.settings.notifyOnSwitch) { v ->
                                engine.updateSettings { it.copy(notifyOnSwitch = v) }
                            }
                            SliderPreference("最大脚本尝试数", state.settings.maxTries.toFloat(), 1f..16f, "${state.settings.maxTries} 个", steps = 14) { v ->
                                engine.updateSettings { it.copy(maxTries = v.toInt().coerceIn(1, 16)) }
                            }
                            SliderPreference("试听判定秒数", state.settings.stubSeconds.toFloat(), 5f..120f, "${state.settings.stubSeconds} 秒", steps = 22) { v ->
                                engine.updateSettings { it.copy(stubSeconds = (v / 5f).toInt().coerceIn(1, 24) * 5) }
                            }
                        }
                    }
                    item(key = "lx_set_priority") {
                        Group("平台优先级（跨平台换源顺序）") {
                            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                state.settings.platformPriority.forEachIndexed { idx, p ->
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text("${idx + 1}. ${lxPlatformLabel(p)}", modifier = Modifier.weight(1f), style = MiuixTheme.textStyles.body1)
                                        MochiButton(onClick = {
                                            if (idx > 0) engine.updateSettings { s ->
                                                val m = s.platformPriority.toMutableList(); val tmp = m[idx]; m[idx] = m[idx - 1]; m[idx - 1] = tmp; s.copy(platformPriority = m)
                                            }
                                        }, enabled = idx > 0, style = MochiButtonStyle.Tonal) { MochiText("上移") }
                                        MochiButton(onClick = {
                                            if (idx < state.settings.platformPriority.lastIndex) engine.updateSettings { s ->
                                                val m = s.platformPriority.toMutableList(); val tmp = m[idx]; m[idx] = m[idx + 1]; m[idx + 1] = tmp; s.copy(platformPriority = m)
                                            }
                                        }, enabled = idx < state.settings.platformPriority.lastIndex, style = MochiButtonStyle.Tonal) { MochiText("下移") }
                                    }
                                }
                            }
                        }
                    }
                    item(key = "lx_set_replace") {
                        Group("内置音源替换") {
                            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                AuraSegmentedControl(
                                    tabs = listOf("关闭", "仅兜底", "始终优先"),
                                    selected = listOf("off", "fallback", "always").indexOf(state.settings.replaceMode).coerceAtLeast(0),
                                    onSelected = { idx -> engine.updateSettings { it.copy(replaceMode = listOf("off", "fallback", "always")[idx]) } },
                                    backdrop = null,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                SwitchPreference("网易云音乐", "内置解析无地址或始终优先模式下改用洛雪脚本解析", state.settings.replaceNetease) { v -> engine.updateSettings { it.copy(replaceNetease = v) } }
                                SwitchPreference("QQ 音乐", "内置解析无地址或始终优先模式下改用洛雪脚本解析", state.settings.replaceQq) { v -> engine.updateSettings { it.copy(replaceQq = v) } }
                                SwitchPreference("酷狗音乐", "仅当播放的歌曲来源为酷狗时生效", state.settings.replaceKugou) { v -> engine.updateSettings { it.copy(replaceKugou = v) } }
                                Text("替换音质", style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                                AuraSegmentedControl(
                                    tabs = listOf("128k", "320k", "无损", "Hi-Res"),
                                    selected = listOf("128k", "320k", "flac", "flac24bit").indexOf(state.settings.replaceQuality).coerceAtLeast(0),
                                    onSelected = { idx -> engine.updateSettings { it.copy(replaceQuality = listOf("128k", "320k", "flac", "flac24bit")[idx]) } },
                                    backdrop = null,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                SliderPreference("替换解析超时", (state.settings.replaceTimeoutMs / 1000).toFloat(), 5f..60f, "${state.settings.replaceTimeoutMs / 1000} 秒", steps = 11) { v ->
                                    engine.updateSettings { it.copy(replaceTimeoutMs = (v.toInt().coerceIn(5, 60)) * 1000) }
                                }
                            }
                        }
                    }
                    item(key = "lx_set_misc") {
                        Group("其他") {
                            Preference("清空换源/脚本覆盖", "清除播放器中已保存的平台与脚本切换记录（播放队列中的洛雪歌曲恢复默认）。") {
                                engine.clearOverrides(); toast("已清空换源记录")
                            }
                            Preference("关于洛雪音乐集成", "原 lxpro-music 2.3.0 的音源脚本管理、内置替换与播放解析能力已内置于 Aura，搜索、歌单、排行榜沿用 Aura 原生功能；脚本在本机 WebView 隔离沙箱中执行，不依赖外部桥接服务。") {}
                        }
                    }
                }
            }
        }
    }
}
