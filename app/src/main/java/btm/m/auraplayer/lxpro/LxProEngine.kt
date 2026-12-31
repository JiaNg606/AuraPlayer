package btm.m.auraplayer.lxpro

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.Inflater

internal data class LxProSettings(
    val enabled: Boolean = true,
    val autoDowngrade: Boolean = true,
    val maxTries: Int = 8,
    val stubSeconds: Int = 20,
    val rememberSwitch: Boolean = true,
    val strictMatch: Boolean = false,
    val includeUnconfigured: Boolean = true,
    val notifyOnSwitch: Boolean = true,
    val platformPriority: List<String> = listOf("wy", "tx", "kg", "kw"),
    val replaceMode: String = "off", // off / fallback / always
    val replaceNetease: Boolean = false,
    val replaceQq: Boolean = false,
    val replaceKugou: Boolean = false,
    val replaceQuality: String = "320k",
    val replaceTimeoutMs: Int = 20000,
    val activeScriptId: String = "",
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("enabled", enabled); put("autoDowngrade", autoDowngrade); put("maxTries", maxTries)
        put("stubSeconds", stubSeconds); put("rememberSwitch", rememberSwitch); put("strictMatch", strictMatch)
        put("includeUnconfigured", includeUnconfigured); put("notifyOnSwitch", notifyOnSwitch)
        put("platformPriority", JSONArray(platformPriority))
        put("replaceMode", replaceMode); put("replaceNetease", replaceNetease); put("replaceQq", replaceQq)
        put("replaceKugou", replaceKugou); put("replaceQuality", replaceQuality); put("replaceTimeoutMs", replaceTimeoutMs)
        put("activeScriptId", activeScriptId)
    }
    companion object {
        fun fromJson(o: JSONObject?): LxProSettings {
            if (o == null) return LxProSettings()
            val priority = mutableListOf<String>()
            o.optJSONArray("platformPriority")?.let { arr -> for (i in 0 until arr.length()) arr.optString(i).takeIf { it in LX_PLATFORMS }?.let(priority::add) }
            val p = if (priority.isEmpty()) listOf("wy", "tx", "kg", "kw") else (priority + LX_PLATFORMS).distinct()
            return LxProSettings(
                enabled = o.optBoolean("enabled", true),
                autoDowngrade = o.optBoolean("autoDowngrade", true),
                maxTries = o.optInt("maxTries", 8).coerceIn(1, 16),
                stubSeconds = o.optInt("stubSeconds", 20).coerceIn(5, 120),
                rememberSwitch = o.optBoolean("rememberSwitch", true),
                strictMatch = o.optBoolean("strictMatch", false),
                includeUnconfigured = o.optBoolean("includeUnconfigured", true),
                notifyOnSwitch = o.optBoolean("notifyOnSwitch", true),
                platformPriority = p,
                replaceMode = o.optString("replaceMode", "off").let { if (it in listOf("off", "fallback", "always")) it else "off" },
                replaceNetease = o.optBoolean("replaceNetease", false),
                replaceQq = o.optBoolean("replaceQq", false),
                replaceKugou = o.optBoolean("replaceKugou", false),
                replaceQuality = o.optString("replaceQuality", "320k").let { if (it in LX_QUALITIES) it else "320k" },
                replaceTimeoutMs = o.optInt("replaceTimeoutMs", 20000).coerceIn(3000, 60000),
                activeScriptId = o.optString("activeScriptId", ""),
            )
        }
    }
}

internal data class LxProState(
    val scripts: List<LxScriptRecord> = emptyList(),
    val playlists: List<LxPlaylist> = emptyList(),
    val settings: LxProSettings = LxProSettings(),
    val loaded: Boolean = false,
)

internal data class LxPageResult(val items: List<LxTrack>, val hasMore: Boolean, val total: Long = 0L)

internal class LxProEngine(private val app: Application) {
    private val prefs = app.getSharedPreferences("aura.lxpro", Context.MODE_PRIVATE)
    private val dir = File(app.filesDir, "lxpro").apply { mkdirs() }
    private val scriptsDir = File(dir, "scripts").apply { mkdirs() }
    private val indexFile = File(dir, "index.json")
    private val overridesFile = File(dir, "overrides.json")
    private val runtime = LxWebRuntime(app)
    private val http = LxNativeHttp(app)

    private val _state = MutableStateFlow(LxProState())
    val state: StateFlow<LxProState> = _state

    private val loadedRuntimeIds = ConcurrentHashMap.newKeySet<String>()
    private val loadingLock = Any()
    private val audioCache = ConcurrentHashMap<String, Pair<Long, LxResolveResult>>()
    private val scriptCooldown = ConcurrentHashMap<String, Pair<Long, String>>()
    private val overrides = ConcurrentHashMap<String, LxPlaybackOverride>()
    private val platformLastScript = ConcurrentHashMap<String, String>()

    companion object {
        private const val TAG = "LxProEngine"
        private const val AUDIO_CACHE_TTL = 4 * 60 * 1000L
        private const val FAIL_COOLDOWN = 10 * 60 * 1000L
        private const val TIMEOUT_COOLDOWN = 25 * 1000L
    }

    init {
        loadFromDisk()
    }

    private fun loadFromDisk() {
        val settings = runCatching { JSONObject(prefs.getString("settings", "{}") ?: "{}") }.getOrNull()?.let { LxProSettings.fromJson(it) } ?: LxProSettings()
        val scripts = mutableListOf<LxScriptRecord>()
        val playlists = mutableListOf<LxPlaylist>()
        if (indexFile.exists()) runCatching {
            val root = JSONObject(indexFile.readText())
            root.optJSONArray("scripts")?.let { arr -> for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { scripts.add(LxScriptRecord.fromJson(it)) } }
            root.optJSONArray("playlists")?.let { arr -> for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { playlists.add(LxPlaylist.fromJson(it)) } }
        }.onFailure { Log.w(TAG, "index load failed", it) }
        if (overridesFile.exists()) runCatching {
            val root = JSONObject(overridesFile.readText())
            val keys = root.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                LxPlaybackOverride.fromJson(root.optJSONObject(k))?.let { overrides[k] = it }
            }
        }.onFailure { Log.w(TAG, "overrides load failed", it) }
        _state.value = LxProState(
            scripts = scripts.sortedBy { it.order }.mapIndexed { idx, s -> if (s.order != idx) s.copy(order = idx) else s }
                .also { normalized -> if (normalized != scripts) { scripts.clear(); scripts.addAll(normalized) } },
            playlists = playlists,
            settings = settings,
            loaded = true,
        )
        persistIndex()
    }

    @Synchronized
    private fun persistIndex() {
        val st = _state.value
        runCatching {
            val root = JSONObject()
            root.put("scripts", JSONArray().apply { st.scripts.forEach { put(it.toJson()) } })
            root.put("playlists", JSONArray().apply { st.playlists.forEach { put(it.toJson()) } })
            indexFile.writeText(root.toString())
        }.onFailure { Log.w(TAG, "persist index failed", it) }
    }

    private fun persistOverrides() {
        runCatching {
            val root = JSONObject()
            for ((k, v) in overrides) root.put(k, v.toJson())
            overridesFile.writeText(root.toString())
        }.onFailure { Log.w(TAG, "persist overrides failed", it) }
    }

    fun updateSettings(transform: (LxProSettings) -> LxProSettings) {
        val next = transform(_state.value.settings)
        _state.value = _state.value.copy(settings = next)
        prefs.edit().putString("settings", next.toJson().toString()).apply()
    }

    fun scriptCode(id: String): String? = runCatching { File(scriptsDir, "$id.js").readText() }.getOrNull()

    private fun isScriptCooling(id: String): Pair<Boolean, String> {
        val hit = scriptCooldown[id] ?: return false to ""
        if (hit.first <= System.currentTimeMillis()) { scriptCooldown.remove(id); return false to "" }
        return true to hit.second
    }

    private fun markFail(id: String, reason: String, timeout: Boolean) {
        val ttl = if (timeout) TIMEOUT_COOLDOWN else FAIL_COOLDOWN
        scriptCooldown[id] = (System.currentTimeMillis() + ttl) to reason
    }

    // ---------------- script import / management ----------------
    private fun normalizeScript(raw: String): String {
        val text = raw.removePrefix("\uFEFF").trim()
        if (text.startsWith("{") && text.endsWith("}")) runCatching {
            val wrapped = JSONObject(text)
            for (key in listOf("script", "source", "code", "js", "rawScript")) {
                val v = wrapped.optString(key)
                if (v.isNotBlank()) return v.trim()
            }
        }
        return text
    }

    private fun decodeGzIfNeeded(value: String): String? {
        val text = value.trim()
        if (!text.startsWith("gz_")) return text
        return runCatching {
            val b64 = text.substring(3).replace('-', '+').replace('_', '/')
            val padded = b64 + "=".repeat((4 - b64.length % 4) % 4)
            val input = Base64.decode(padded, Base64.DEFAULT)
            val inflater = Inflater()
            inflater.setInput(input)
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n == 0 && inflater.needsInput()) break
                out.write(buf, 0, n)
            }
            inflater.end()
            out.toByteArray().toString(Charsets.UTF_8)
        }.getOrNull()
    }

    private fun validateScript(code: String) {
        if (code.toByteArray(Charsets.UTF_8).size > 2 * 1024 * 1024) throw IllegalArgumentException("脚本过大（上限 2MB）")
        if (code.length < 40 || Regex("^\\s*<(!doctype|html)", RegexOption.IGNORE_CASE).containsMatchIn(code)) throw IllegalArgumentException("不是有效的 LX 音源脚本")
        if (!Regex("globalThis|EVENT_NAMES|\\brequest\\b|\\bsend\\b|\\blx\\b").containsMatchIn(code)) throw IllegalArgumentException("不是有效的 LX 音源脚本")
    }

    private fun parseHeader(code: String, fallbackName: String): JSONObject {
        fun clip(v: String, max: Int) = v.trim().take(max)
        val info = JSONObject().apply { put("name", clip(fallbackName, 48).ifBlank { "script" }) }
        val header = code.take(4000)
        val block = Regex("/\\*\\*?([\\s\\S]*?)\\*/").find(header)?.groupValues?.getOrNull(1).orEmpty()
        val pattern = Regex("@(\\w+)[ \\t]+(.+)")
        for (m in pattern.findAll(block)) {
            val key = m.groupValues[1]; val value = m.groupValues[2]
            when (key) {
                "name" -> if (value.isNotBlank()) info.put("name", clip(value, 48))
                "description" -> info.put("description", clip(value, 120))
                "version" -> info.put("version", clip(value, 32))
                "author" -> info.put("author", clip(value, 48))
                "homepage" -> info.put("homepage", clip(value, 256))
            }
        }
        return info
    }

    private fun sanitizeSources(raw: JSONObject?): Map<String, LxSourceSupport> {
        val out = mutableMapOf<String, LxSourceSupport>()
        if (raw == null) return out
        for (platform in LX_PLATFORMS) {
            val entry = raw.optJSONObject(platform) ?: continue
            val actionsRaw = entry.optJSONArray("actions")
            val qualitiesRaw = entry.optJSONArray("qualitys") ?: entry.optJSONArray("qualities")
            val actions = mutableListOf<String>(); val qualities = mutableListOf<String>()
            if (actionsRaw != null) for (i in 0 until actionsRaw.length()) {
                val a = actionsRaw.optString(i); if (a in LX_ACTIONS && a !in actions) actions.add(a)
            }
            if (qualitiesRaw != null) for (i in 0 until qualitiesRaw.length()) {
                val q = qualitiesRaw.optString(i); if (q in LX_QUALITIES && q !in qualities) qualities.add(q)
            }
            if ("musicUrl" !in actions) continue
            out[platform] = LxSourceSupport(actions, if (qualities.isEmpty()) listOf("128k") else qualities)
        }
        return out
    }

    suspend fun importScript(raw: String, fileName: String = "script.js", updateUrl: String = ""): List<LxScriptRecord> {
        val text = raw.trim()
        // LX Music user_api.json or array of scripts
        val importEntries = mutableListOf<Pair<String, JSONObject>>()
        val looksJson = (text.startsWith("{") && text.endsWith("}")) || (text.startsWith("[") && text.endsWith("]"))
        if (looksJson) {
            val parsed = runCatching { if (text.startsWith("[")) JSONArray(text) else JSONObject(text) }.getOrNull()
            if (parsed is JSONArray) {
                for (i in 0 until parsed.length()) parsed.optJSONObject(i)?.let { importEntries.add("" to it) }
            } else if (parsed is JSONObject) {
                val arr = parsed.optJSONArray("userApis")
                if (arr != null) for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { importEntries.add("" to it) }
                else if (parsed.has("script") || parsed.has("rawScript") || parsed.has("code") || parsed.has("source")) importEntries.add("" to parsed)
            }
        }
        val imported = mutableListOf<LxScriptRecord>()
        if (importEntries.isNotEmpty()) {
            for (entry in importEntries) {
                val obj = entry.second
                val rawScript = obj.optString("script").ifBlank { obj.optString("rawScript").ifBlank { obj.optString("code") } }
                if (rawScript.isBlank()) continue
                val code = decodeGzIfNeeded(rawScript) ?: continue
                val name = obj.optString("name").ifBlank { "未命名脚本" }
                val meta = obj.optString("description"); val version = obj.optString("version")
                val author = obj.optString("author"); val homepage = obj.optString("homepage")
                val hdr = parseHeader(code, name)
                if (meta.isNotBlank()) hdr.put("description", meta)
                if (version.isNotBlank()) hdr.put("version", version)
                if (author.isNotBlank()) hdr.put("author", author)
                if (homepage.isNotBlank()) hdr.put("homepage", homepage)
                runCatching { imported.add(importSingle(code, hdr, fileName.ifBlank { "$name.js" }, obj.optString("url").ifBlank { updateUrl })) }
                    .onFailure { Log.w(TAG, "import entry failed: ${it.message}") }
            }
            if (imported.isEmpty()) throw IllegalArgumentException("里面没有可导入的脚本")
            return imported
        }
        val code = normalizeScript(text)
        validateScript(code)
        val fallbackName = fileName.substringBeforeLast('.').ifBlank { "script" }
        val hdr = parseHeader(code, fallbackName)
        imported.add(importSingle(code, hdr, fileName.take(120), updateUrl))
        return imported
    }

    private suspend fun importSingle(code: String, hdr: JSONObject, fileName: String, updateUrl: String): LxScriptRecord {
        validateScript(code)
        val id = UUID.randomUUID().toString()
        val name = hdr.optString("name").ifBlank { "script" }
        val version = hdr.optString("version"); val author = hdr.optString("author")
        val declared = runtime.loadScript(id, code, name, version, author, 15_000)
        val sources = sanitizeSources(declared.optJSONObject("sources"))
        if (sources.isEmpty()) {
            runtime.unloadScript(id)
            throw IllegalArgumentException("脚本没有声明可用平台（需在 inited 里声明 musicUrl 能力）")
        }
        val st = _state.value
        val record = LxScriptRecord(
            id = id, name = name, description = hdr.optString("description"), version = version,
            author = author, homepage = hdr.optString("homepage"), fileName = fileName,
            sources = sources, enabled = true, order = st.scripts.size,
            importedAt = System.currentTimeMillis(), updateUrl = updateUrl,
        )
        File(scriptsDir, "$id.js").writeText(code)
        loadedRuntimeIds.add(id)
        _state.value = st.copy(
            scripts = st.scripts + record,
            settings = st.settings.copy(activeScriptId = st.settings.activeScriptId.ifBlank { id }),
        )
        persistIndex()
        prefs.edit().putString("settings", _state.value.settings.toJson().toString()).apply()
        return record
    }

    suspend fun importFromUrl(url: String): List<LxScriptRecord> {
        val u = url.trim()
        if (!u.startsWith("http://") && !u.startsWith("https://")) throw IllegalArgumentException("请输入 http(s) 链接")
        val req = JSONObject().apply { put("url", u); put("method", "GET"); put("headers", JSONObject().apply { put("Accept", "*/*") }); put("timeoutMs", 25000) }
        val resp = JSONObject(http.handle(req.toString()))
        if (!resp.optBoolean("ok")) throw IllegalStateException(resp.optString("error").ifBlank { "下载失败" })
        val code = resp.optInt("statusCode")
        if (code !in 200..299) throw IllegalStateException("下载失败：HTTP $code")
        val bytes = Base64.decode(resp.optString("body"), Base64.DEFAULT)
        if (bytes.size > 4 * 1024 * 1024) throw IllegalArgumentException("文件过大")
        val name = u.substringBefore('?').substringAfterLast('/').ifBlank { "source.js" }
        return importScript(bytes.toString(Charsets.UTF_8), name, u)
    }

    fun removeScript(id: String) {
        val st = _state.value
        val target = st.scripts.firstOrNull { it.id == id } ?: return
        File(scriptsDir, "${target.id}.js").delete()
        loadedRuntimeIds.remove(id)
        runtime.unloadScript(id)
        val remaining = st.scripts.filter { it.id != id }.mapIndexed { i, r -> r.copy(order = i) }
        val active = if (st.settings.activeScriptId == id) remaining.firstOrNull()?.id.orEmpty() else st.settings.activeScriptId
        _state.value = st.copy(scripts = remaining, settings = st.settings.copy(activeScriptId = active))
        persistIndex()
        prefs.edit().putString("settings", _state.value.settings.toJson().toString()).apply()
    }

    fun setScriptEnabled(id: String, enabled: Boolean) {
        val st = _state.value
        val updated = st.scripts.map { if (it.id == id) it.copy(enabled = enabled, lastError = if (enabled) "" else it.lastError) else it }
        _state.value = st.copy(scripts = updated)
        persistIndex()
    }

    fun setActiveScript(id: String) {
        updateSettings { it.copy(activeScriptId = id) }
    }

    fun moveScript(id: String, up: Boolean) {
        val st = _state.value
        val list = st.scripts.toMutableList()
        val idx = list.indexOfFirst { it.id == id }
        if (idx < 0) return
        val target = if (up) idx - 1 else idx + 1
        if (target !in list.indices) return
        val tmp = list[idx]; list[idx] = list[target]; list[target] = tmp
        val normalized = list.mapIndexed { i, r -> r.copy(order = i) }
        _state.value = st.copy(scripts = normalized)
        persistIndex()
    }

    suspend fun checkScriptUpdate(id: String): String {
        val record = _state.value.scripts.firstOrNull { it.id == id } ?: return "脚本不存在"
        val url = record.updateUrl.trim()
        if (url.isBlank()) return "该脚本没有记录更新链接"
        return try {
            val req = JSONObject().apply { put("url", url); put("method", "GET"); put("headers", JSONObject()); put("timeoutMs", 20000) }
            val resp = JSONObject(http.handle(req.toString()))
            if (!resp.optBoolean("ok") || resp.optInt("statusCode") !in 200..299) return "检查更新失败：${resp.optString("error").ifBlank { "HTTP ${resp.optInt("statusCode")}" }}"
            val raw = Base64.decode(resp.optString("body"), Base64.DEFAULT).toString(Charsets.UTF_8)
            val newCode = normalizeScript(raw)
            validateScript(newCode)
            val old = scriptCode(id)
            if (old == newCode) {
                updateScript(id) { it.copy(lastCheckedAt = System.currentTimeMillis(), lastError = "") }
                "已是最新版本"
            } else {
                // verify new script before replacing
                runtime.unloadScript(id)
                loadedRuntimeIds.remove(id)
                val meta = parseHeader(newCode, record.fileName.substringBeforeLast('.'))
                val name = meta.optString("name").ifBlank { record.name }
                val declared = runtime.loadScript(id, newCode, name, meta.optString("version"), meta.optString("author"))
                val sources = sanitizeSources(declared.optJSONObject("sources"))
                if (sources.isEmpty()) { runtime.unloadScript(id); loadedRuntimeIds.remove(id); return "新版本脚本没有可用平台，未替换" }
                File(scriptsDir, "$id.js").writeText(newCode)
                loadedRuntimeIds.add(id)
                updateScript(id) {
                    it.copy(name = name, description = meta.optString("description"), version = meta.optString("version"),
                        author = meta.optString("author"), homepage = meta.optString("homepage"), sources = sources,
                        lastCheckedAt = System.currentTimeMillis(), lastError = "")
                }
                "已更新到新版本"
            }
        } catch (e: Exception) {
            "检查更新失败：${e.message}"
        }
    }

    private fun updateScript(id: String, transform: (LxScriptRecord) -> LxScriptRecord) {
        val st = _state.value
        val updated = st.scripts.map { if (it.id == id) transform(it) else it }
        _state.value = st.copy(scripts = updated)
        persistIndex()
    }

    // ---------------- catalog ----------------
    private fun parseTrackArray(arr: JSONArray?): List<LxTrack> {
        val out = mutableListOf<LxTrack>()
        if (arr == null) return out
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { LxTrack.fromCatalogJson(it) }?.let(out::add)
        return out
    }

    suspend fun search(query: String, platform: String = "all", limit: Int = 40, offset: Int = 0): LxPageResult {
        val q = query.trim().take(200)
        if (q.isEmpty()) return LxPageResult(emptyList(), false)
        val args = JSONObject().apply {
            put("query", q); put("limit", limit.coerceIn(1, 100)); put("offset", offset.coerceAtLeast(0))
            if (platform != "all" && platform in LX_PLATFORMS) {
                put("platform", platform)
            } else {
                put("platforms", JSONArray(LX_PLATFORMS))
            }
        }
        val op = if (platform in LX_PLATFORMS) "searchSongs" else "searchMerged"
        if (op == "searchSongs") args.put("limit", limit.coerceIn(1, 100))
        val raw = runtime.catalog(op, args, 25_000)
        val o = JSONObject(raw)
        return LxPageResult(parseTrackArray(o.optJSONArray("items")), o.optBoolean("hasMore"), o.optLong("total"))
    }

    suspend fun charts(platform: String): List<LxCollection> {
        val raw = runtime.catalog("charts", JSONObject().apply { put("platform", platform) }, 20_000)
        val arr = JSONArray(raw)
        val out = mutableListOf<LxCollection>()
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { LxCollection.fromJson(it) }?.let(out::add)
        return out
    }

    suspend fun tracks(collectionId: String, limit: Int = 60, offset: Int = 0): LxPageResult {
        val raw = runtime.catalog("tracks", JSONObject().apply { put("id", collectionId); put("limit", limit); put("offset", offset) }, 20_000)
        val o = JSONObject(raw)
        return LxPageResult(parseTrackArray(o.optJSONArray("items")), o.optBoolean("hasMore"), o.optLong("total"))
    }

    suspend fun catalogLyric(track: LxTrack): String? {
        val raw = runtime.catalog("lyric", JSONObject().apply { put("id", track.id) }, 15_000)
        if (raw == "null" || raw.isBlank()) return null
        val o = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        return o.optString("lyric").takeIf { it.isNotBlank() }
    }

    suspend fun resolveLyric(track: LxTrack, forcedScriptId: String? = null): String? {
        val scripts = _state.value.scripts.filter { it.enabled && it.sources[track.platform]?.actions?.contains("lyric") == true }
            .filter { forcedScriptId.isNullOrBlank() || it.id == forcedScriptId }
            .sortedBy { it.order }
        for (rec in scripts) {
            try {
                ensureLoaded(rec)
                val payload = JSONObject().apply {
                    put("source", track.platform); put("action", "lyric")
                    put("info", JSONObject().apply { put("type", JSONObject.NULL); put("musicInfo", track.toMusicInfo()) })
                }
                val res = runtime.callScript(rec.id, payload, 6_000)
                if (res.ok) {
                    val v = JSONTokener(res.payload).nextValue()
                    val obj = v as? JSONObject
                    val lyric = obj?.optString("lyric").orEmpty()
                    if (lyric.isNotBlank()) return lyric
                }
            } catch (_: Exception) {}
        }
        return runCatching { catalogLyric(track) }.getOrNull()
    }

    // ---------------- resolve ----------------
    private suspend fun ensureLoaded(record: LxScriptRecord) {
        if (loadedRuntimeIds.contains(record.id)) return
        synchronized(loadingLock) {
            if (loadedRuntimeIds.contains(record.id)) return
        }
        val code = scriptCode(record.id) ?: throw IllegalStateException("脚本文件缺失")
        runtime.loadScript(record.id, code, record.name, record.version, record.author, 12_000)
        loadedRuntimeIds.add(record.id)
    }

    private fun mediaUrlOf(payload: String): String? {
        val value = runCatching { JSONTokener(payload).nextValue() }.getOrNull() ?: return null
        val raw = when (value) {
            is String -> value
            is JSONObject -> value.optString("url")
            else -> null
        } ?: return null
        val text = raw.trim()
        if (text.isEmpty() || text.length > 4096) return null
        if (!text.startsWith("http://", true) && !text.startsWith("https://", true)) return null
        return text
    }

    private fun pickBestMatch(source: LxTrack, candidates: List<LxTrack>): LxTrack? {
        val st = lxNormalizeText(source.title)
        val sTokens = lxArtistTokens(source)
        var best: LxTrack? = null
        var bestScore = 0.0
        for (c in candidates) {
            if (c.platform == source.platform && c.nativeId == source.nativeId) continue
            val ct = lxNormalizeText(c.title)
            if (st.isBlank() || ct.isBlank()) continue
            val titleScore = when {
                st == ct -> 1.0
                st.contains(ct) || ct.contains(st) -> 0.86
                else -> {
                    val a = st.toSet(); val b = ct.toSet()
                    val inter = a.intersect(b).size.toDouble()
                    val union = a.union(b).size.toDouble().coerceAtLeast(1.0)
                    inter / union
                }
            }
            val cTokens = lxArtistTokens(c)
            val artistMatch = sTokens.isNotEmpty() && cTokens.isNotEmpty() && sTokens.any { s ->
                cTokens.any { it == s || it.contains(s) || s.contains(it) }
            }
            val score = titleScore + if (artistMatch) 0.25 else 0.0
            if (titleScore >= 0.72 && artistMatch && score > bestScore) {
                bestScore = score; best = c
            }
        }
        return best
    }

    suspend fun findBestMatchOnPlatform(track: LxTrack, platform: String): LxTrack? {
        if (platform !in LX_PLATFORMS) return null
        if (track.platform == platform) return track
        val query = listOf(track.title, track.artist).filter { it.isNotBlank() }.joinToString(" ").take(120)
        if (query.isBlank()) return null
        val page = runCatching { search(query, platform, 12, 0) }.getOrNull() ?: return null
        return pickBestMatch(track, page.items)
    }

    suspend fun resolveTrack(
        track: LxTrack,
        qualityLevel: String = "standard",
        forcedScriptId: String? = null,
        allowCrossPlatform: Boolean = true,
        deadlineMs: Long = 12_000L,
        allowDisabled: Boolean = false,
    ): LxResolveResult {
        val settings = _state.value.settings
        val lxTarget = lxQualityChain(lxStreamQualityToLxLevel(qualityLevel)).firstOrNull() ?: "128k"
        val cacheKey = "${track.platform}:${track.nativeId}|$lxTarget|${forcedScriptId.orEmpty()}"
        audioCache[cacheKey]?.let { (exp, res) -> if (exp > System.currentTimeMillis()) return res.copy(cached = true) }
        val attempts = mutableListOf<String>()
        val deadline = System.currentTimeMillis() + deadlineMs
        val all = _state.value.scripts.filter { forcedScriptId.isNullOrBlank() || it.id == forcedScriptId }
            .filter { it.enabled || allowDisabled }
            .sortedWith(compareBy<LxScriptRecord> { if (it.id == forcedScriptId) -1000 else it.order }.thenBy { it.order })
        val candidates = if (forcedScriptId.isNullOrBlank()) all.take(settings.maxTries.coerceAtLeast(1)) else all
        val chain = lxQualityChain(lxStreamQualityToLxLevel(qualityLevel))
        var tried = 0
        for (record in candidates) {
            val support = record.sources[track.platform] ?: continue
            if ("musicUrl" !in support.actions) continue
            val declared = support.qualities.ifEmpty { listOf("128k") }
            val wanted = chain.filter { it in declared }
            if (wanted.isEmpty()) { attempts.add("${record.name}: 脚本不提供 ${chain.joinToString("/")}"); continue }
            val (cooling, coolReason) = isScriptCooling(record.id)
            if (cooling) { attempts.add("${record.name}: 最近失败过（$coolReason），本次跳过"); continue }
            if (tried >= settings.maxTries.coerceAtLeast(1) && !forcedScriptId.isNullOrBlank()) break
            tried++
            try {
                ensureLoaded(record)
            } catch (e: Exception) {
                attempts.add("${record.name}: 加载失败 ${e.message}")
                markFail(record.id, "加载失败", false)
                continue
            }
            var scriptTimeout = false
            for (lxQ in wanted) {
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 500) { attempts.add("${record.name}: 总时长超时"); break }
                val budget = minOf(remaining, 4_500L)
                val payload = JSONObject().apply {
                    put("source", track.platform)
                    put("action", "musicUrl")
                    put("info", JSONObject().apply {
                        put("type", lxQ)
                        put("musicInfo", track.toMusicInfo())
                    })
                }
                val started = System.currentTimeMillis()
                val res = runtime.callScript(record.id, payload, budget)
                val elapsed = System.currentTimeMillis() - started
                if (!res.ok) {
                    val msg = res.payload.ifBlank { "解析失败" }
                    attempts.add("${record.name}@$lxQ: $msg")
                    if (msg.contains("timeout", true) || msg.contains("超时") || msg.contains("did not answer")) {
                        scriptTimeout = true
                        markFail(record.id, "超时", true)
                        break
                    }
                    markFail(record.id, msg.take(80), false)
                    continue
                }
                val url = mediaUrlOf(res.payload)
                if (url == null) {
                    attempts.add("${record.name}@$lxQ: 脚本没有返回有效地址")
                    continue
                }
                scriptCooldown.remove(record.id)
                platformLastScript[track.platform] = record.id
                val result = LxResolveResult(url, track.platform, track.nativeId, lxQ, record.id, record.name, track, attempts = attempts.toList())
                audioCache[cacheKey] = (System.currentTimeMillis() + AUDIO_CACHE_TTL) to result
                return result
            }
            if (scriptTimeout) attempts.add("${record.name}: 超时，已跳过其余音质")
        }
        // cross-platform fallback
        if (allowCrossPlatform && forcedScriptId.isNullOrBlank()) {
            val remaining = deadline - System.currentTimeMillis()
            if (remaining > 1500) {
                val priorities = settings.platformPriority.ifEmpty { listOf("wy", "tx", "kg", "kw") }
                val platforms = priorities.filter { it != track.platform && _state.value.scripts.any { s -> s.enabled && s.sources[it]?.qualities?.isNotEmpty() == true } }
                val query = listOf(track.title, track.artist).filter { it.isNotBlank() }.joinToString(" ").take(120)
                if (platforms.isNotEmpty() && query.isNotBlank()) {
                    for (platform in platforms) {
                        if (System.currentTimeMillis() + 1500 >= deadline) break
                        val page = runCatching { search(query, platform, 10, 0) }.getOrNull() ?: continue
                        val best = pickBestMatch(track, page.items) ?: continue
                        attempts.add("跨平台尝试：${track.platform}:${track.nativeId} → ${best.platform}:${best.nativeId}")
                        val sub = resolveTrack(best, qualityLevel, null, allowCrossPlatform = false, deadlineMs = (deadline - System.currentTimeMillis()).coerceAtLeast(2000L))
                        if (sub.url.isNotBlank()) return sub.copy(attempts = attempts + sub.attempts, track = best)
                    }
                }
            }
        }
        throw IllegalStateException(if (attempts.isEmpty()) "没有可用的音源脚本（请先导入并启用脚本）" else "解析失败：${attempts.takeLast(4).joinToString("；")}")
    }

    fun resolveBlocking(
        track: LxTrack,
        qualityLevel: String = "standard",
        forcedScriptId: String? = null,
        allowCrossPlatform: Boolean = true,
        timeoutMs: Long = 14_000L,
    ): LxResolveResult = runBlocking(Dispatchers.IO) {
        withTimeoutOrNull(timeoutMs) { resolveTrack(track, qualityLevel, forcedScriptId, allowCrossPlatform, timeoutMs - 600) }
            ?: throw IllegalStateException("LX 解析超时")
    }

    fun resolveBlocking(track: LxTrack, qualityLevel: String, forcedScriptId: String?, timeoutMs: Long): LxResolveResult =
        resolveBlocking(track, qualityLevel, forcedScriptId, true, timeoutMs)

    // ---------------- playback overrides ----------------
    private val builtinMeta = ConcurrentHashMap<String, LxTrack>()
    fun rememberBuiltinMeta(provider: String, nativeId: String, title: String, artist: String, album: String = "", durationMs: Long = 0L, coverUrl: String = "") {
        val platform = builtinToLxPlatform(provider) ?: return
        if (nativeId.isBlank()) return
        builtinMeta["$provider:$nativeId"] = LxTrack(platform, nativeId, title, artist, album, durationMs, coverUrl)
    }
    fun builtinMeta(provider: String, nativeId: String): LxTrack? = builtinMeta["$provider:$nativeId"]

    fun getOverride(songKey: String): LxPlaybackOverride? = overrides[songKey]
    fun setOverride(songKey: String, override: LxPlaybackOverride?) {
        if (override == null) overrides.remove(songKey) else overrides[songKey] = override
        persistOverrides()
    }
    fun clearOverrides() { overrides.clear(); persistOverrides() }

    // ---------------- playlists ----------------
    private fun updatePlaylists(transform: (List<LxPlaylist>) -> List<LxPlaylist>) {
        val st = _state.value
        _state.value = st.copy(playlists = transform(st.playlists).sortedBy { it.createdAt })
        persistIndex()
    }

    fun createPlaylist(name: String, tracks: List<LxTrack> = emptyList()): LxPlaylist {
        val pl = LxPlaylist(UUID.randomUUID().toString(), name.trim().ifBlank { "新建歌单" }.take(60), tracks.distinctBy { it.id }, System.currentTimeMillis())
        updatePlaylists { it + pl }
        return pl
    }

    fun renamePlaylist(id: String, name: String) {
        updatePlaylists { list -> list.map { if (it.id == id) it.copy(name = name.trim().ifBlank { it.name }.take(60)) else it } }
    }

    fun deletePlaylist(id: String) {
        updatePlaylists { list -> list.filterNot { it.id == id } }
    }

    fun addTracksToPlaylist(id: String, tracks: List<LxTrack>): Int {
        var added = 0
        updatePlaylists { list -> list.map { pl ->
            if (pl.id != id) pl else {
                val existing = pl.tracks.map { it.id }.toMutableSet()
                val fresh = tracks.filter { existing.add(it.id) }
                added = fresh.size
                pl.copy(tracks = pl.tracks + fresh)
            }
        } }
        return added
    }

    fun removeTrackFromPlaylist(playlistId: String, trackId: String) {
        updatePlaylists { list -> list.map { if (it.id == playlistId) it.copy(tracks = it.tracks.filterNot { t -> t.id == trackId }) else it } }
    }

    fun moveTrackInPlaylist(playlistId: String, index: Int, delta: Int) {
        updatePlaylists { list -> list.map { pl ->
            if (pl.id != playlistId) pl else {
                val target = index + delta
                if (index !in pl.tracks.indices || target !in pl.tracks.indices) pl else {
                    val mutable = pl.tracks.toMutableList()
                    val tmp = mutable[index]; mutable[index] = mutable[target]; mutable[target] = tmp
                    pl.copy(tracks = mutable)
                }
            }
        } }
    }

    /** 导入 LX Music 桌面端 lx.data.db（通过 Android 内置 SQLite 读取，无需 sql.js）。 */
    suspend fun importLxDatabase(dbFile: File): Pair<Int, Int> = withContext(Dispatchers.IO) {
        var created = 0; var songs = 0
        val db = SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
        try {
            val parsedLists = mutableListOf<LxPlaylist>()
            db.rawQuery("select id, name, position from my_list order by position", null).use { lc ->
                while (lc.moveToNext()) {
                    val listId = lc.getString(0); val listName = lc.getString(1)
                    val tracks = mutableListOf<LxTrack>()
                    db.rawQuery("select m.id, m.name, m.singer, m.source, m.interval, m.meta from my_list_music_info_order o join my_list_music_info m on m.id = o.musicInfoId and m.listId = o.listId where o.listId = ? order by o.\"order\"", arrayOf(listId)).use { tc ->
                        while (tc.moveToNext()) {
                            val rawId = tc.getString(0) ?: continue
                            val name = tc.getString(1) ?: ""
                            val singer = tc.getString(2) ?: ""
                            val platform = tc.getString(3) ?: ""
                            if (platform !in LX_PLATFORMS) continue
                            val interval = tc.getString(4)
                            val meta = runCatching { JSONObject(tc.getString(5) ?: "{}") }.getOrNull() ?: JSONObject()
                            val nativeId = when (platform) {
                                "wy", "tx", "kw" -> meta.optString("songId").ifBlank { rawId.removePrefix("$platform:") }
                                "kg" -> {
                                    val q = meta.optJSONObject("_qualitys")
                                    var h = ""
                                    for (level in LX_QUALITIES) {
                                        val cand = q?.optJSONObject(level)?.optString("hash").orEmpty()
                                        if (cand.isNotBlank()) { h = cand; break }
                                    }
                                    h.ifBlank { meta.optString("hash") }.ifBlank { rawId.substringAfterLast('_') }
                                }
                                else -> ""
                            }
                            if (nativeId.isBlank()) continue
                            val track = LxTrack(platform, nativeId, name, singer, album = meta.optString("albumName"), durationMs = parseIntervalMs(interval), coverUrl = meta.optString("picUrl"))
                            if (tracks.none { it.id == track.id }) tracks.add(track)
                        }
                    }
                    if (tracks.isNotEmpty()) parsedLists.add(LxPlaylist(UUID.randomUUID().toString(), listName.ifBlank { "导入歌单" }.take(60), tracks, System.currentTimeMillis() + parsedLists.size))
                }
            }
            if (parsedLists.isNotEmpty()) {
                updatePlaylists { it + parsedLists }
                created = parsedLists.size
                songs = parsedLists.sumOf { it.tracks.size }
            }
            created to songs
        } finally {
            db.close()
        }
    }

    private fun parseIntervalMs(text: String?): Long {
        if (text.isNullOrBlank()) return 0L
        val nums = text.split(':').map { it.trim().toLongOrNull() ?: return 0L }
        return when (nums.size) {
            2 -> (nums[0] * 60 + nums[1]) * 1000
            3 -> (nums[0] * 3600 + nums[1] * 60 + nums[2]) * 1000
            else -> 0L
        }
    }

    // ---------------- built-in replacement mode ----------------
    fun shouldReplaceBuiltin(provider: String): Boolean {
        val s = _state.value.settings
        if (!s.enabled) return false
        return when (provider) {
            "netease" -> s.replaceNetease
            "qq" -> s.replaceQq
            "kugou" -> s.replaceKugou
            else -> false
        }
    }

    fun builtinToLxPlatform(provider: String): String? = when (provider) {
        "netease" -> "wy"
        "qq" -> "tx"
        "kugou" -> "kg"
        else -> null
    }

    suspend fun resolveBuiltin(
        provider: String,
        nativeId: String,
        title: String,
        artist: String,
        album: String = "",
        durationMs: Long = 0L,
        coverUrl: String = "",
        allowCrossPlatform: Boolean = false,
    ): LxResolveResult? {
        val platform = builtinToLxPlatform(provider) ?: return null
        val s = _state.value.settings
        if (!shouldReplaceBuiltin(provider)) return null
        val track = LxTrack(platform, nativeId, title, artist, album, durationMs, coverUrl)
        val lxLevel = s.replaceQuality
        return runCatching {
            resolveBlocking(track, lxLevelToStreamLevel(lxLevel), null, allowCrossPlatform, s.replaceTimeoutMs.toLong())
        }.getOrElse { e ->
            Log.d(TAG, "builtin replace failed for $provider/$nativeId: ${e.message}")
            null
        }
    }

    private fun lxLevelToStreamLevel(lxLevel: String): String = when (lxLevel) {
        "128k" -> "standard"
        "320k" -> "exhigh"
        "flac" -> "lossless"
        "flac24bit" -> "hires"
        else -> "standard"
    }
}
