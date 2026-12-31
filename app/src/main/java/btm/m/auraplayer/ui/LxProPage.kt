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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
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
import btm.m.auraplayer.lxpro.LX_PLATFORMS
import btm.m.auraplayer.lxpro.lxPlatformLabel
import btm.m.auraplayer.lxpro.lxQualityLabel
import btm.m.auraplayer.lxpro.lxQualityChain
import btm.m.auraplayer.lxpro.LxCollection
import btm.m.auraplayer.lxpro.LxTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.Text as MochiText
import java.io.File

private val LX_TABS = listOf("搜索", "歌单", "排行榜", "音源", "设置")
private val LX_FILTERS = listOf("all", "wy", "tx", "kg", "kw")
private val LX_FILTER_LABELS = listOf("全部", "网易云", "QQ 音乐", "酷狗", "酷我")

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

    // 搜索
    var query by remember { mutableStateOf("") }
    var platformFilter by remember { mutableStateOf("all") }
    var results by remember { mutableStateOf<List<LxTrack>>(emptyList()) }
    var searchLoading by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf("") }
    var searchHasMore by remember { mutableStateOf(false) }
    var searchOffset by remember { mutableIntStateOf(0) }
    val searchScope = rememberCoroutineScope()
    fun doSearch(append: Boolean = false) {
        val q = query.trim()
        if (q.isEmpty()) return
        if (searchLoading) return
        searchLoading = true; searchError = ""
        scope.launch {
            try {
                val offset = if (append) searchOffset else 0
                val page = engine.search(q, platformFilter, 40, offset)
                results = if (append) (results + page.items).distinctBy { it.id } else page.items
                searchOffset = offset + page.items.size
                searchHasMore = page.hasMore
            } catch (e: Exception) {
                searchError = e.message ?: "搜索失败"
            } finally {
                searchLoading = false
            }
        }
    }

    // 歌单
    var playlistName by remember { mutableStateOf("") }
    var openPlaylistId by remember { mutableStateOf<String?>(null) }
    val dbPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val tmp = File(context.cacheDir, "lx-import-${System.currentTimeMillis()}.db")
                withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { input -> tmp.outputStream().use { input.copyTo(it) } }
                }
                val (lists, songs) = engine.importLxDatabase(tmp)
                tmp.delete()
                toast(if (lists > 0) "已导入 $lists 个歌单，共 $songs 首歌曲" else "数据库里没有可导入的歌单")
            } catch (e: Exception) {
                toast("导入 LX 数据库失败：${e.message}")
            }
        }
    }

    // 排行榜
    var chartPlatform by remember { mutableStateOf("wy") }
    var charts by remember { mutableStateOf<List<LxCollection>>(emptyList()) }
    var chartsLoading by remember { mutableStateOf(false) }
    var chartTracks by remember { mutableStateOf<Pair<LxCollection, List<LxTrack>>?>(null) }
    var chartTracksLoading by remember { mutableStateOf(false) }
    fun loadCharts(platform: String) {
        chartPlatform = platform; chartsLoading = true
        scope.launch {
            try { charts = engine.charts(platform) } catch (e: Exception) { toast("获取榜单失败：${e.message}"); charts = emptyList() }
            finally { chartsLoading = false }
        }
    }
    LaunchedEffect(tab) {
        if (tab == 2 && charts.isEmpty() && !chartsLoading) loadCharts(chartPlatform)
    }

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

    fun addToDefaultPlaylist(tracks: List<LxTrack>) {
        if (tracks.isEmpty()) return
        scope.launch {
            try {
                val pl = engine.state.value.playlists.firstOrNull() ?: engine.createPlaylist("我的收藏")
                val added = engine.addTracksToPlaylist(pl.id, tracks)
                toast(if (added > 0) "已加入歌单「${pl.name}」" else "歌曲已在歌单「${pl.name}」中")
            } catch (e: Exception) { toast("加入歌单失败：${e.message}") }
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
                AuraSegmentedControl(tabs = LX_TABS, selected = tab, onSelected = { tab = it }, modifier = Modifier.fillMaxWidth())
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
                    item(key = "lx_search_box") {
                        Group("搜索歌曲") {
                            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    AuraTextField(
                                        value = query, onValueChange = { query = it },
                                        label = "歌曲名 / 歌手 / 专辑", singleLine = true,
                                        modifier = Modifier.weight(1f),
                                    )
                                    MochiButton(onClick = { doSearch(false) }, enabled = !searchLoading) {
                                        MochiText(if (searchLoading) "搜索中…" else "搜索")
                                    }
                                }
                                AuraSegmentedControl(
                                    tabs = LX_FILTER_LABELS,
                                    selected = LX_FILTERS.indexOf(platformFilter).coerceAtLeast(0),
                                    onSelected = { idx -> platformFilter = LX_FILTERS[idx]; if (query.isNotBlank()) doSearch(false) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                if (searchError.isNotBlank()) {
                                    Text(searchError, color = MiuixTheme.colorScheme.error, style = MiuixTheme.textStyles.body2)
                                }
                                if (results.isNotEmpty()) {
                                    Text("共 ${results.size} 首结果（跨平台合并去重）", style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                                }
                            }
                        }
                    }
                    if (results.isEmpty() && !searchLoading && searchError.isBlank()) {
                        item(key = "lx_search_empty") {
                            EmptyState("搜索洛雪曲库", "输入关键词后搜索网易云、QQ 音乐、酷狗、酷我的公开曲库，使用已导入脚本解析播放。")
                        }
                    }
                    itemsIndexed(results, key = { _, t -> "sr_${t.platform}_${t.nativeId}" }) { index, track ->
                        LxTrackCard(
                            track = track,
                            onPlay = { model.lxPlayTracks(results, index) },
                            onNext = { model.lxPlayNext(listOf(track)) },
                            onAdd = { addToDefaultPlaylist(listOf(track)) },
                        )
                    }
                    if (results.isNotEmpty() && searchHasMore) {
                        item(key = "lx_search_more") {
                            MochiButton(onClick = { doSearch(true) }, enabled = !searchLoading, modifier = Modifier.fillMaxWidth(), style = MochiButtonStyle.Tonal) {
                                MochiText(if (searchLoading) "加载中…" else "加载更多")
                            }
                        }
                    }
                }
                1 -> {
                    item(key = "lx_playlist_create") {
                        Group("我的歌单") {
                            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    AuraTextField(value = playlistName, onValueChange = { playlistName = it }, label = "新歌单名称", singleLine = true, modifier = Modifier.weight(1f))
                                    MochiButton(onClick = {
                                        if (playlistName.isBlank()) { toast("请输入歌单名称"); return@MochiButton }
                                        val pl = engine.createPlaylist(playlistName); playlistName = ""; openPlaylistId = pl.id; toast("已创建歌单「${pl.name}」")
                                    }) { MochiText("新建") }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    MochiButton(onClick = { dbPicker.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f), style = MochiButtonStyle.Tonal) {
                                        MochiText("导入 lx.data.db")
                                    }
                                    MochiButton(onClick = { model.lxPlayTracks(state.playlists.flatMap { it.tracks }) }, enabled = state.playlists.any { it.tracks.isNotEmpty() }, modifier = Modifier.weight(1f), style = MochiButtonStyle.Tonal) {
                                        MochiText("播放全部")
                                    }
                                }
                                Text("支持导入 LX Music 桌面端的 lx.data.db（读取歌单与曲目，无需额外工具）。", style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                            }
                        }
                    }
                    if (state.playlists.isEmpty()) {
                        item(key = "lx_playlist_empty") { EmptyState("还没有歌单", "新建歌单，或在搜索、排行榜里把歌曲加入歌单。") }
                    }
                    items(state.playlists, key = { "pl_${it.id}" }) { pl ->
                        val open = openPlaylistId == pl.id
                        Group("${pl.name} · ${pl.tracks.size} 首") {
                            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    MochiButton(onClick = { model.lxPlayTracks(pl.tracks) }, enabled = pl.tracks.isNotEmpty(), modifier = Modifier.weight(1f)) { MochiText("播放") }
                                    MochiButton(onClick = { model.lxPlayNext(pl.tracks) }, enabled = pl.tracks.isNotEmpty(), modifier = Modifier.weight(1f), style = MochiButtonStyle.Tonal) { MochiText("下一首播放") }
                                    MochiButton(onClick = { openPlaylistId = if (open) null else pl.id }, modifier = Modifier.weight(1f), style = MochiButtonStyle.Tonal) { MochiText(if (open) "收起" else "查看") }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    MochiButton(onClick = {
                                        engine.renamePlaylist(pl.id, pl.name + " (改)")
                                        toast("已重命名，可在歌单名上重新创建以自定义")
                                    }, modifier = Modifier.weight(1f), style = MochiButtonStyle.Tonal) { MochiText("改名") }
                                    MochiButton(onClick = {
                                        if (openPlaylistId == pl.id) openPlaylistId = null
                                        engine.deletePlaylist(pl.id); toast("已删除歌单「${pl.name}」")
                                    }, modifier = Modifier.weight(1f), style = MochiButtonStyle.Tonal) { MochiText("删除") }
                                }
                                if (open) {
                                    if (pl.tracks.isEmpty()) Text("歌单为空", style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                                    pl.tracks.forEachIndexed { index, track ->
                                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text("${index + 1}. ${track.title}", style = MiuixTheme.textStyles.body1, maxLines = 1)
                                            Text("${track.artist} · ${lxPlatformLabel(track.platform)}", style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 1)
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                MochiButton(onClick = { model.lxPlayTracks(pl.tracks, index) }, style = MochiButtonStyle.Tonal) { MochiText("播放") }
                                                MochiButton(onClick = { engine.moveTrackInPlaylist(pl.id, index, -1) }, enabled = index > 0, style = MochiButtonStyle.Tonal) { MochiText("上移") }
                                                MochiButton(onClick = { engine.moveTrackInPlaylist(pl.id, index, 1) }, enabled = index < pl.tracks.lastIndex, style = MochiButtonStyle.Tonal) { MochiText("下移") }
                                                MochiButton(onClick = { engine.removeTrackFromPlaylist(pl.id, track.id) }, style = MochiButtonStyle.Tonal) { MochiText("移除") }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                2 -> {
                    item(key = "lx_chart_box") {
                        Group("排行榜") {
                            Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                AuraSegmentedControl(
                                    tabs = listOf("网易云", "QQ 音乐", "酷狗", "酷我"),
                                    selected = listOf("wy", "tx", "kg", "kw").indexOf(chartPlatform).coerceAtLeast(0),
                                    onSelected = { idx -> loadCharts(listOf("wy", "tx", "kg", "kw")[idx]) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                if (chartsLoading) Text("正在加载榜单…", style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                                chartTracks?.let { (collection, tracks) ->
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("${collection.name} · ${tracks.size} 首", style = MiuixTheme.textStyles.title4)
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            MochiButton(onClick = { model.lxPlayTracks(tracks) }, enabled = tracks.isNotEmpty(), modifier = Modifier.weight(1f)) { MochiText("播放全部") }
                                            MochiButton(onClick = { addToDefaultPlaylist(tracks) }, enabled = tracks.isNotEmpty(), modifier = Modifier.weight(1f), style = MochiButtonStyle.Tonal) { MochiText("加入歌单") }
                                            MochiButton(onClick = { chartTracks = null }, modifier = Modifier.weight(1f), style = MochiButtonStyle.Tonal) { MochiText("收起") }
                                        }
                                        if (chartTracksLoading) Text("正在加载曲目…", style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                                        tracks.forEachIndexed { index, track ->
                                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Text("${index + 1}. ${track.title}", style = MiuixTheme.textStyles.body1, maxLines = 1)
                                                Text("${track.artist} · ${track.album}", style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 1)
                                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    MochiButton(onClick = { model.lxPlayTracks(tracks, index) }, style = MochiButtonStyle.Tonal) { MochiText("播放") }
                                                    MochiButton(onClick = { model.lxPlayNext(listOf(track)) }, style = MochiButtonStyle.Tonal) { MochiText("下一首") }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    items(charts, key = { "chart_${it.id}" }) { chart ->
                        SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 22.dp, insideMargin = PaddingValues(0.dp)) {
                            Preference(
                                title = chart.name,
                                summary = listOfNotNull(
                                    chart.creator.takeIf { it.isNotBlank() },
                                    chart.trackCount.takeIf { it > 0 }?.let { "$it 首" },
                                    chart.description.takeIf { it.isNotBlank() }?.take(60),
                                ).joinToString(" · ").ifBlank { "点击查看榜单曲目" },
                            ) {
                                chartTracksLoading = true
                                scope.launch {
                                    try {
                                        val page = engine.tracks(chart.id, 100, 0)
                                        chartTracks = chart to page.items
                                    } catch (e: Exception) { toast("加载榜单曲目失败：${e.message}") }
                                    finally { chartTracksLoading = false }
                                }
                            }
                        }
                    }
                }
                3 -> {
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
                        item(key = "lx_source_empty") { EmptyState("尚未导入洛雪脚本", "导入后可解析 QQ、网易云、酷狗、酷我的播放地址；脚本顺序决定解析优先级。") }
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
                            Preference("关于洛雪音乐集成", "原 lxpro-music 2.3.0 的搜索、歌单、排行榜、脚本管理、内置替换与播放解析能力已内置于 Aura；脚本在本机 WebView 隔离沙箱中执行，不依赖外部桥接服务。") {}
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LxTrackCard(
    track: LxTrack,
    onPlay: () -> Unit,
    onNext: () -> Unit,
    onAdd: () -> Unit,
) {
    SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 22.dp, insideMargin = PaddingValues(0.dp)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(track.title.ifBlank { "未知歌曲" }, style = MiuixTheme.textStyles.title4, maxLines = 1)
                    Text(
                        listOf(track.artist.ifBlank { "未知歌手" }, track.album.takeIf { it.isNotBlank() }.orEmpty()).filter { it.isNotBlank() }.joinToString(" · "),
                        style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 1,
                    )
                }
                Text(lxPlatformLabel(track.platform), style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.primary)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MochiButton(onClick = onPlay, modifier = Modifier.weight(1f)) { MochiText("播放") }
                MochiButton(onClick = onNext, modifier = Modifier.weight(1f), style = MochiButtonStyle.Tonal) { MochiText("下一首播放") }
                MochiButton(onClick = onAdd, modifier = Modifier.weight(1f), style = MochiButtonStyle.Tonal) { MochiText("加入歌单") }
            }
        }
    }
}
