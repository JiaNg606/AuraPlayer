package btm.m.auraplayer.lxpro

import org.json.JSONArray
import org.json.JSONObject

internal val LX_PLATFORMS = listOf("kw", "kg", "tx", "wy")
internal val LX_QUALITIES = listOf("128k", "320k", "flac", "flac24bit")
internal val LX_ACTIONS = listOf("musicUrl", "lyric", "pic")

internal fun lxPlatformLabel(platform: String): String = when (platform) {
    "wy" -> "网易云"
    "tx" -> "QQ 音乐"
    "kg" -> "酷狗"
    "kw" -> "酷我"
    else -> platform.ifBlank { "全部" }
}

internal fun lxQualityLabel(lxQuality: String): String = when (lxQuality) {
    "128k" -> "128k"
    "320k" -> "320k"
    "flac" -> "无损"
    "flac24bit" -> "Hi-Res"
    else -> lxQuality
}

data class LxTrack(
    val platform: String,
    val nativeId: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val durationMs: Long = 0L,
    val coverUrl: String = "",
    val albumId: String = "",
    val audioId: String = "",
    val mediaMid: String = "",
    val albumMid: String = "",
    val qqSongId: String = "",
    val alternatives: List<LxTrack> = emptyList(),
) {
    val id: String get() = "$platform:$nativeId"

    fun toMusicInfo(): JSONObject = JSONObject().apply {
        put("name", title.take(512))
        put("title", title.take(512))
        put("singer", artist.take(512))
        put("artist", artist.take(512))
        put("source", platform)
        put("platform", platform)
        put("songmid", nativeId)
        put("songId", if (platform == "tx" && qqSongId.isNotBlank()) qqSongId else nativeId)
        put("songid", nativeId)
        put("musicId", nativeId)
        put("musicid", nativeId)
        put("id", nativeId)
        put("mid", nativeId)
        put("rid", nativeId)
        put("copyrightId", nativeId)
        val seconds = (durationMs.coerceAtLeast(0) / 1000)
        put("interval", "%02d:%02d".format(seconds / 60, seconds % 60))
        put("duration", seconds)
        put("albumName", album.take(512))
        put("album", album.take(512))
        put("albumId", albumId.take(512))
        put("img", coverUrl.take(512))
        if (platform == "kg") {
            put("hash", nativeId)
            if (audioId.isNotBlank()) put("audioId", audioId.take(512))
        }
        if (platform == "tx") {
            put("strMediaMid", mediaMid.take(512))
            put("albumMid", albumMid.take(512))
        }
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("platform", platform)
        put("nativeId", nativeId)
        put("title", title)
        put("artist", artist)
        put("album", album)
        put("durationMs", durationMs)
        put("coverUrl", coverUrl)
        put("albumId", albumId)
        put("audioId", audioId)
        put("mediaMid", mediaMid)
        put("albumMid", albumMid)
        put("qqSongId", qqSongId)
    }

    companion object {
        fun fromJson(o: JSONObject?): LxTrack? {
            if (o == null) return null
            val platform = o.optString("platform")
            val nativeId = o.optString("nativeId")
            if (platform !in LX_PLATFORMS || nativeId.isBlank()) return null
            return LxTrack(
                platform = platform,
                nativeId = nativeId,
                title = o.optString("title"),
                artist = o.optString("artist"),
                album = o.optString("album"),
                durationMs = o.optLong("durationMs"),
                coverUrl = o.optString("coverUrl"),
                albumId = o.optString("albumId"),
                audioId = o.optString("audioId"),
                mediaMid = o.optString("mediaMid"),
                albumMid = o.optString("albumMid"),
                qqSongId = o.optString("qqSongId"),
            )
        }

        fun fromCatalogJson(o: JSONObject): LxTrack? {
            val id = o.optString("id")
            val parts = parseLxSongId(id) ?: return null
            val artists = o.optJSONArray("artists")
            val names = mutableListOf<String>()
            if (artists != null) for (i in 0 until artists.length()) {
                val a = artists.optJSONObject(i) ?: continue
                val n = a.optString("name")
                if (n.isNotBlank()) names.add(n)
            }
            val albumObj = o.optJSONObject("album")
            val data = o.optJSONObject("data")
            val alts = mutableListOf<LxTrack>()
            val altArr = data?.optJSONArray("alternatives")
            if (altArr != null) for (i in 0 until altArr.length()) {
                val alt = altArr.optJSONObject(i) ?: continue
                val altPlatform = alt.optString("platform")
                val altId = alt.optString("id")
                if (altPlatform in LX_PLATFORMS && altId.isNotBlank()) {
                    alts.add(LxTrack(altPlatform, altId, o.optString("title"), names.joinToString("、"), albumObj?.optString("name").orEmpty(),
                        o.optLong("durationMs"), o.optString("coverUrl"), data?.optString("albumId").orEmpty()))
                }
            }
            return LxTrack(
                platform = parts.first,
                nativeId = parts.second,
                title = o.optString("title"),
                artist = names.joinToString("、"),
                album = albumObj?.optString("name").orEmpty(),
                durationMs = o.optLong("durationMs"),
                coverUrl = o.optString("coverUrl").ifBlank { albumObj?.optString("coverUrl").orEmpty() },
                albumId = data?.optString("albumId").orEmpty(),
                audioId = data?.optString("audioId").orEmpty(),
                mediaMid = data?.optString("mediaMid").orEmpty(),
                albumMid = data?.optString("albumMid").orEmpty(),
                qqSongId = data?.optString("songId").orEmpty(),
                alternatives = alts,
            )
        }
    }
}

internal fun parseLxSongId(id: String): Pair<String, String>? {
    val idx = id.indexOf(':')
    if (idx <= 0 || idx >= id.length - 1) return null
    val platform = id.substring(0, idx)
    if (platform !in LX_PLATFORMS) return null
    val nativeId = id.substring(idx + 1)
    if (nativeId.isBlank()) return null
    return platform to nativeId
}

internal data class LxCollection(
    val id: String,
    val platform: String,
    val name: String,
    val coverUrl: String = "",
    val description: String = "",
    val trackCount: Int = 0,
    val playCount: Long = 0L,
    val creator: String = "",
) {
    companion object {
        fun fromJson(o: JSONObject): LxCollection? {
            val id = o.optString("id")
            if (id.isBlank()) return null
            val data = o.optJSONObject("data")
            val parsed = parseLxCollectionId(id)
            return LxCollection(
                id = id,
                platform = data?.optString("platform") ?: parsed?.first.orEmpty(),
                name = o.optString("name"),
                coverUrl = o.optString("coverUrl"),
                description = o.optString("description"),
                trackCount = o.optInt("trackCount"),
                playCount = o.optLong("playCount"),
                creator = o.optJSONObject("creator")?.optString("nickname").orEmpty(),
            )
        }
    }
}

internal fun parseLxCollectionId(id: String): Pair<String, String>? {
    // catalog collection id format: "<platform>:<kind>:<nativeId>" (playlist/chart/album/rank)
    val parts = id.split(':', limit = 3)
    if (parts.size < 3) return null
    if (parts[0] !in LX_PLATFORMS || parts[1].isBlank() || parts[2].isBlank()) return null
    return parts[0] to parts[2]
}

internal data class LxSourceSupport(val actions: List<String>, val qualities: List<String>) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("actions", JSONArray(actions))
        put("qualities", JSONArray(qualities))
    }
    companion object {
        fun fromJson(o: JSONObject?): LxSourceSupport {
            val actions = mutableListOf<String>(); val qualities = mutableListOf<String>()
            o?.optJSONArray("actions")?.let { arr -> for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let(actions::add) }
            o?.optJSONArray("qualities")?.let { arr -> for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let(qualities::add) }
            return LxSourceSupport(actions, qualities)
        }
    }
}

internal data class LxScriptRecord(
    val id: String,
    val name: String,
    val description: String = "",
    val version: String = "",
    val author: String = "",
    val homepage: String = "",
    val fileName: String = "",
    val sources: Map<String, LxSourceSupport> = emptyMap(),
    val enabled: Boolean = true,
    val order: Int = 0,
    val importedAt: Long = 0L,
    val updateUrl: String = "",
    val lastCheckedAt: Long = 0L,
    val lastError: String = "",
) {
    fun supportsPlatform(platform: String): Boolean = sources[platform]?.actions?.contains("musicUrl") == true
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("name", name); put("description", description); put("version", version)
        put("author", author); put("homepage", homepage); put("fileName", fileName)
        put("enabled", enabled); put("order", order); put("importedAt", importedAt)
        put("updateUrl", updateUrl); put("lastCheckedAt", lastCheckedAt); put("lastError", lastError)
        put("sources", JSONObject().apply { for ((k, v) in sources) put(k, v.toJson()) })
    }
    companion object {
        fun fromJson(o: JSONObject): LxScriptRecord {
            val src = mutableMapOf<String, LxSourceSupport>()
            o.optJSONObject("sources")?.let { s ->
                for (p in LX_PLATFORMS) s.optJSONObject(p)?.let { src[p] = LxSourceSupport.fromJson(it) }
            }
            return LxScriptRecord(
                id = o.optString("id"),
                name = o.optString("name"),
                description = o.optString("description"),
                version = o.optString("version"),
                author = o.optString("author"),
                homepage = o.optString("homepage"),
                fileName = o.optString("fileName"),
                sources = src,
                enabled = o.optBoolean("enabled", true),
                order = o.optInt("order", 0),
                importedAt = o.optLong("importedAt"),
                updateUrl = o.optString("updateUrl"),
                lastCheckedAt = o.optLong("lastCheckedAt"),
                lastError = o.optString("lastError"),
            )
        }
    }
}

internal data class LxPlaylist(
    val id: String,
    val name: String,
    val tracks: List<LxTrack>,
    val createdAt: Long = 0L,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("name", name); put("createdAt", createdAt)
        put("tracks", JSONArray().apply { tracks.forEach { put(it.toJson()) } })
    }
    companion object {
        fun fromJson(o: JSONObject): LxPlaylist {
            val tracks = mutableListOf<LxTrack>()
            o.optJSONArray("tracks")?.let { arr -> for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { LxTrack.fromJson(it) }?.let(tracks::add) }
            return LxPlaylist(o.optString("id"), o.optString("name"), tracks, o.optLong("createdAt"))
        }
    }
}

internal data class LxResolveResult(
    val url: String,
    val platform: String,
    val nativeId: String,
    val lxQuality: String,
    val scriptId: String,
    val scriptName: String,
    val track: LxTrack? = null,
    val cached: Boolean = false,
    val attempts: List<String> = emptyList(),
)

internal data class LxPlaybackOverride(
    val platform: String,
    val nativeId: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val durationMs: Long = 0L,
    val coverUrl: String = "",
    val albumId: String = "",
    val audioId: String = "",
    val mediaMid: String = "",
    val albumMid: String = "",
    val qqSongId: String = "",
    val scriptId: String = "",
    val qualityLevel: String = "",
) {
    fun toTrack(): LxTrack = LxTrack(platform, nativeId, title, artist, album, durationMs, coverUrl, albumId, audioId, mediaMid, albumMid, qqSongId)
    fun toJson(): JSONObject = JSONObject().apply {
        put("platform", platform); put("nativeId", nativeId); put("title", title); put("artist", artist)
        put("album", album); put("durationMs", durationMs); put("coverUrl", coverUrl)
        put("albumId", albumId); put("audioId", audioId); put("mediaMid", mediaMid)
        put("albumMid", albumMid); put("qqSongId", qqSongId); put("scriptId", scriptId); put("qualityLevel", qualityLevel)
    }
    companion object {
        fun fromJson(o: JSONObject?): LxPlaybackOverride? {
            if (o == null) return null
            val platform = o.optString("platform"); val nativeId = o.optString("nativeId")
            if (platform !in LX_PLATFORMS || nativeId.isBlank()) return null
            return LxPlaybackOverride(platform, nativeId, o.optString("title"), o.optString("artist"), o.optString("album"),
                o.optLong("durationMs"), o.optString("coverUrl"), o.optString("albumId"), o.optString("audioId"),
                o.optString("mediaMid"), o.optString("albumMid"), o.optString("qqSongId"), o.optString("scriptId"), o.optString("qualityLevel"))
        }
    }
}

internal fun lxStreamQualityToLxLevel(level: String): String = when (level) {
    "standard" -> "128k"
    "higher", "high", "exhigh", "jyeffect", "sky" -> "320k"
    "lossless" -> "flac"
    "hires", "dolby", "vivid", "jymaster" -> "flac24bit"
    else -> "128k"
}

internal fun lxQualityChain(level: String): List<String> = when (level) {
    "128k" -> listOf("128k", "320k")
    "320k" -> listOf("320k", "128k")
    "flac" -> listOf("flac", "320k", "128k")
    "flac24bit" -> listOf("flac24bit", "flac", "320k", "128k")
    else -> listOf("128k")
}

internal fun lxNormalizeText(value: String): String {
    var text = java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFKC).lowercase()
    text = text.replace(Regex("\\([^)]*\\)|（[^）]*）|\\[[^\\]]*\\]|【[^】]*】"), " ")
    text = text.replace(Regex("[\\p{Punct}\\p{IsPunctuation}\\s]+"), "")
    return text.trim()
}

internal fun lxArtistTokens(track: LxTrack): List<String> =
    track.artist.split(Regex("[/、,，&＆;；\\s]+")).map { lxNormalizeText(it) }.filter { it.isNotBlank() }
