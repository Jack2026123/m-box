package com.github.tvbox.osc.music

import com.fongmi.android.tv.music.LxBrowse as WencoreBrowse
import com.fongmi.android.tv.music.LxBrowseSearch as WencoreBrowseSearch
import com.fongmi.android.tv.music.LxSinger as WencoreSinger
import com.fongmi.android.tv.music.LxSingerSearch as WencoreSingerSearch
import com.fongmi.android.tv.music.MfBrowse as WencoreMfBrowse
import com.fongmi.android.tv.music.MfBrowseSearch as WencoreMfBrowseSearch
import com.fongmi.android.tv.music.MusicFreeImport as WencoreMfImport
import com.fongmi.android.tv.music.MusicQuality as WencoreQuality
import com.fongmi.android.tv.music.MusicQualityPref as WencoreQualityPref
import com.fongmi.android.tv.music.MusicSong as WencoreSong
import com.fongmi.android.tv.music.MusicSource as WencoreSource
import com.fongmi.android.tv.music.MusicSourceLatency as WencoreLatency
import com.fongmi.android.tv.music.MusicSourceSetting as WencoreSetting
import com.fongmi.android.tv.music.MusicSourceStore as WencoreStore
import com.fongmi.android.tv.music.MusicTopList as WencoreTopList
import com.github.tvbox.osc.util.HawkConfig
import com.github.tvbox.osc.util.KV
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * wencore 音乐引擎 → AVBox 音乐层的桥接。
 *
 * 两边各有一套同名模型（MusicSong / MusicSource / MusicQuality / MusicRepository），
 * 这里只做三件事，不碰任何一边的内部实现：
 *  1. 字段级转换：两个 MusicSong / MusicSource 互转（时长 秒↔毫秒、extra
 *     org.json.JSONObject ↔ com.google.gson.JsonObject；wencore 侧的 seat id
 *     一律写成 AVBox 源 id，这样引擎产出的歌能直接走 AVBox 现有的
 *     MusicRepository.media() 取链、进队列、播得出）。
 *  2. 把 5 项引擎调用包成 AVBox 能直接用的 suspend 函数（全部走 IO 线程）。
 *  3. 音质偏好 + 延迟账本 + 失败计数：读 wencore 的纯逻辑/账本类。
 *
 * 存储口径（别踩坑）：
 *  - 源表以 AVBox MusicStore 为准。wencore 的 MusicSourceSetting 读的是另一份
 *    Prefers（key "music_sources"），AVBox 从不写它，里面是空的——桥接不拿它
 *    当源表，只用它的失败计数（recordFail / clearFailCount / getFailCountOf，
 *    按源 id 记账，与源表无关）和纯逻辑的 MusicSourceStore（upsert/find 等，
 *    只操作调用方传进来的列表）。
 *  - recordFail 满 10 次的“自动停用”只写 wencore 那份空源表，对 AVBox 源不起
 *    作用；AVBox 侧的停用仍走 MusicStore.setEnabled。
 */
object WencoreMusicBridge {

    // ================================================================ 转换

    /** wencore 歌 → AVBox 歌。sourceId/sourceName 不传时用引擎给的值（一般是 seat id）。 */
    fun WencoreSong.toAvBox(sourceIdOverride: String? = null, sourceNameOverride: String? = null): MusicSong {
        // extra 优先用 rawItem（插件取链要的 _src 等字段只在原始条目里），没有再用 extras。
        val gsonExtras = rawItem ?: extras
        val extra = runCatching {
            if (gsonExtras == null) JSONObject() else JSONObject(gsonExtras.toString())
        }.getOrDefault(JSONObject())
        return MusicSong(
            id = id.orEmpty(),
            title = title.orEmpty(),
            artist = artist.orEmpty(),
            album = album.orEmpty(),
            artwork = artwork.orEmpty(),
            // wencore 是毫秒，AVBox 是秒
            durationSec = (durationMs / 1000L).toInt(),
            platform = platform.orEmpty(),
            sourceId = sourceIdOverride ?: sourceId.orEmpty(),
            sourceName = sourceNameOverride ?: sourceName.orEmpty(),
            qualities = qualities.orEmpty(),
            extra = extra,
        )
    }

    /** AVBox 歌 → wencore 歌（目前只在需要把 AVBox 歌交给引擎 API 时用）。 */
    fun MusicSong.toWencore(): WencoreSong {
        val song = WencoreSong()
        song.id = id
        song.title = title
        song.artist = artist
        song.album = album
        song.artwork = artwork
        song.durationMs = durationSec * 1000L
        song.sourceId = sourceId
        song.sourceName = sourceName
        song.platform = platform
        song.qualities = ArrayList(qualities)
        runCatching {
            val parsed = JsonParser.parseString(extra.toString())
            if (parsed.isJsonObject) {
                song.extras = parsed.asJsonObject
                song.rawItem = parsed.asJsonObject
            }
        }
        return song
    }

    /**
     * AVBox 源 → wencore 席位源（seat）。
     *
     * 关键：建完把 id 改写成 AVBox 源 id——引擎产出的歌、MfBrowseSearch 的插件
     * 缓存键都用这个 id，歌回到 AVBox 后 MusicStore.find(id) 才能找到源、
     * MusicRepository.media() 才能按源取链。
     */
    fun MusicSource.toWencoreSeat(): WencoreSource {
        val seat = if (kind == MusicSourceKind.MUSIC_FREE) {
            WencoreSource.musicFreeFile(name, name, "", version, code)
        } else {
            WencoreSource.lx(name, name, version, code)
        }
        seat.id = id
        return seat
    }

    /** wencore 源 → 展示用摘要（只读名字/平台/版本，不入库）。 */
    fun WencoreSource.toSummary(): WencoreSourceSummary = WencoreSourceSummary(
        id = id.orEmpty(),
        name = name.orEmpty(),
        kind = kind.orEmpty(),
        platform = platform.orEmpty(),
        version = version.orEmpty(),
    )

    data class WencoreSourceSummary(
        val id: String,
        val name: String,
        val kind: String,
        val platform: String,
        val version: String,
    )

    // ================================================================ 席位源

    /** 当前可搜的洛雪源（启用且脚本在）。 */
    fun lxSources(): List<MusicSource> =
        MusicStore.searchable().filter { it.kind == MusicSourceKind.LX }

    /** 当前可用的 MusicFree 源（启用且脚本在）。 */
    fun mfSources(): List<MusicSource> =
        MusicStore.searchable().filter { it.kind == MusicSourceKind.MUSIC_FREE }

    /**
     * 给某平台找一个席位源：延迟账本里该平台上次最快的优先，其次找运行时声明
     * 覆盖该平台的源，再退到第一个洛雪源。找不到返回 null（调用方用空 seat，
     * 歌的 sourceId 为空时播放走 MusicRepository 的重搜兜底）。
     *
     * 注意：LxRuntime.obtain 会等脚本 inited（最多 8 秒），必须在后台线程调。
     */
    fun seatSourceFor(platform: String, preferredSourceId: String? = null): MusicSource? {
        val candidates = lxSources()
        if (candidates.isEmpty()) return null
        if (!preferredSourceId.isNullOrBlank()) {
            candidates.firstOrNull { it.id == preferredSourceId }?.let { return it }
        }
        runCatching { WencoreLatency.preferredSource(platform) }.getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?.let { bestId -> candidates.firstOrNull { it.id == bestId } }
            ?.let { return it }
        for (source in candidates) {
            val covers = runCatching {
                LxRuntime.obtain(source)?.sourcePlatforms?.contains(platform) == true
            }.getOrDefault(false)
            if (covers) return source
        }
        return candidates.firstOrNull()
    }

    // ================================================================ 1. 歌手

    data class BridgeSinger(
        val platform: String,
        val id: String,
        val name: String,
        val pic: String,
        val songCount: Int,
        val albumCount: Int,
        /** 引擎原生对象：下一跳（歌手歌曲/专辑）调用时原样回传。 */
        val raw: WencoreSinger,
    )

    data class BridgeAlbum(
        val platform: String,
        val id: String,
        val name: String,
        val pic: String,
        val singerId: String,
        val singerName: String,
        val songCount: Int,
        val raw: WencoreSinger.Album,
    )

    data class BridgeSingerPage(val singers: List<BridgeSinger>, val total: Int, val hasMore: Boolean)
    data class BridgeAlbumPage(val albums: List<BridgeAlbum>, val total: Int, val hasMore: Boolean)
    data class BridgeSongPage(val songs: List<MusicSong>, val total: Int, val hasMore: Boolean)

    /** 歌手线支持的平台（kw/kg/tx/wy/mg，目前五家全有）。 */
    fun singerPlatforms(): List<String> =
        listOf("kw", "kg", "tx", "wy", "mg").filter { WencoreSingerSearch.isSupported(it) }

    fun isSingerSupported(platform: String): Boolean = WencoreSingerSearch.isSupported(platform)

    private fun WencoreSinger.toBridge(): BridgeSinger = BridgeSinger(
        platform = platform.orEmpty(),
        id = id.orEmpty(),
        name = name.orEmpty(),
        pic = pic.orEmpty(),
        songCount = songCount,
        albumCount = albumCount,
        raw = this,
    )

    private fun WencoreSinger.Album.toBridge(): BridgeAlbum = BridgeAlbum(
        platform = platform.orEmpty(),
        id = id.orEmpty(),
        name = name.orEmpty(),
        pic = pic.orEmpty(),
        singerId = singerId.orEmpty(),
        singerName = singerName.orEmpty(),
        songCount = songCount,
        raw = this,
    )

    suspend fun searchSingers(
        platform: String,
        keyword: String,
        page: Int = 1,
        seatSourceId: String? = null,
    ): BridgeSingerPage = withContext(Dispatchers.IO) {
        val seat = seatSourceId?.let { MusicStore.find(it) } ?: seatSourceFor(platform)
        val result = WencoreSingerSearch.searchSingers(platform, keyword, page, seat?.id.orEmpty())
        BridgeSingerPage(
            singers = result.singers.map { it.toBridge() },
            total = result.total,
            hasMore = result.hasMore,
        )
    }

    /** 歌手信息补全（目前只有酷狗需要：搜索不给头像/计数）。 */
    suspend fun singerInfo(platform: String, singer: BridgeSinger): BridgeSinger =
        withContext(Dispatchers.IO) {
            WencoreSingerSearch.singerInfo(platform, singer.raw).toBridge()
        }

    suspend fun singerSongs(
        platform: String,
        singer: BridgeSinger,
        page: Int = 1,
        seatSourceId: String? = null,
    ): BridgeSongPage = withContext(Dispatchers.IO) {
        val seat = seatSourceId?.let { MusicStore.find(it) } ?: seatSourceFor(platform)
        val result = WencoreSingerSearch.singerSongs(platform, singer.raw, page, seat?.id.orEmpty())
        BridgeSongPage(
            songs = result.songs.map { it.toAvBox(seat?.id, seat?.name) },
            total = result.total,
            hasMore = result.hasMore,
        )
    }

    suspend fun singerAlbums(
        platform: String,
        singer: BridgeSinger,
        page: Int = 1,
    ): BridgeAlbumPage = withContext(Dispatchers.IO) {
        val result = WencoreSingerSearch.singerAlbums(platform, singer.raw, page)
        BridgeAlbumPage(
            albums = result.albums.map { it.toBridge() },
            total = result.total,
            hasMore = result.hasMore,
        )
    }

    suspend fun albumSongs(
        platform: String,
        album: BridgeAlbum,
        page: Int = 1,
        seatSourceId: String? = null,
    ): BridgeSongPage = withContext(Dispatchers.IO) {
        val seat = seatSourceId?.let { MusicStore.find(it) } ?: seatSourceFor(platform)
        val result = WencoreSingerSearch.albumSongs(platform, album.raw, page, seat?.id.orEmpty())
        BridgeSongPage(
            songs = result.songs.map { it.toAvBox(seat?.id, seat?.name) },
            total = result.total,
            hasMore = result.hasMore,
        )
    }

    // ================================================================ 2. 分平台浏览

    data class BridgePlaylistCard(
        val platform: String,
        val id: String,
        val name: String,
        val img: String,
        val author: String,
        val playCount: String,
        val desc: String,
        val total: Int,
    )

    data class BridgeBoardCard(val platform: String, val id: String, val name: String, val img: String)

    data class BridgePlaylistPage(val cards: List<BridgePlaylistCard>, val total: Int, val hasMore: Boolean)

    data class BridgeDetail(
        val name: String,
        val img: String,
        val author: String,
        val playCount: String,
        val desc: String,
        val songs: List<MusicSong>,
        val total: Int,
        val hasMore: Boolean,
    )

    /** 歌单段种类：与 wencore LxBrowse.KIND_* 同值。 */
    const val KIND_RECOMMEND: Int = 1
    const val KIND_HOT: Int = 2

    fun browseSupports(platform: String, kind: Int): Boolean =
        WencoreBrowseSearch.supports(platform, kind)

    private fun WencoreBrowse.PlaylistCard.toBridge(): BridgePlaylistCard = BridgePlaylistCard(
        platform = platform.orEmpty(),
        id = id.orEmpty(),
        name = name.orEmpty(),
        img = img.orEmpty(),
        author = author.orEmpty(),
        playCount = playCount.orEmpty(),
        desc = desc.orEmpty(),
        total = total,
    )

    private fun WencoreBrowse.BoardCard.toBridge(): BridgeBoardCard = BridgeBoardCard(
        platform = platform.orEmpty(),
        id = id.orEmpty(),
        name = name.orEmpty(),
        img = img.orEmpty(),
    )

    private fun WencoreBrowse.Detail.toBridge(seat: MusicSource?): BridgeDetail = BridgeDetail(
        name = name.orEmpty(),
        img = img.orEmpty(),
        author = author.orEmpty(),
        playCount = playCount.orEmpty(),
        desc = desc.orEmpty(),
        songs = songs.map { it.toAvBox(seat?.id, seat?.name) },
        total = total,
        hasMore = hasMore,
    )

    /** 推荐/热门歌单（平台不支持该段时引擎返回空页，UI 不渲染该段）。 */
    suspend fun browsePlaylists(platform: String, kind: Int, page: Int = 1): BridgePlaylistPage =
        withContext(Dispatchers.IO) {
            val result = WencoreBrowseSearch.playlists(platform, kind, page)
            BridgePlaylistPage(
                cards = result.cards.map { it.toBridge() },
                total = result.total,
                hasMore = result.hasMore,
            )
        }

    /** 排行榜卡片（五家全有）。 */
    suspend fun browseBoards(platform: String): List<BridgeBoardCard> =
        withContext(Dispatchers.IO) {
            WencoreBrowseSearch.boards(platform).map { it.toBridge() }
        }

    /** 榜单歌曲（bangid 即榜单卡 id）。 */
    suspend fun browseBoardSongs(
        platform: String,
        boardId: String,
        page: Int = 1,
        seatSourceId: String? = null,
    ): BridgeSongPage = withContext(Dispatchers.IO) {
        val seat = seatSourceId?.let { MusicStore.find(it) } ?: seatSourceFor(platform)
        val result = WencoreBrowseSearch.boardSongs(platform, boardId, page, seat?.id.orEmpty())
        BridgeSongPage(
            songs = result.songs.map { it.toAvBox(seat?.id, seat?.name) },
            total = result.total,
            hasMore = result.hasMore,
        )
    }

    /** 歌单详情一页（playlistId 即歌单卡 id）。 */
    suspend fun browsePlaylistDetail(
        platform: String,
        playlistId: String,
        page: Int = 1,
        seatSourceId: String? = null,
    ): BridgeDetail = withContext(Dispatchers.IO) {
        val seat = seatSourceId?.let { MusicStore.find(it) } ?: seatSourceFor(platform)
        WencoreBrowseSearch.playlistDetail(platform, playlistId, page, seat?.id.orEmpty())
            .toBridge(seat)
    }

    /** 搜歌单。 */
    suspend fun searchBrowsePlaylists(
        platform: String,
        keyword: String,
        page: Int = 1,
    ): BridgePlaylistPage = withContext(Dispatchers.IO) {
        val result = WencoreBrowseSearch.searchPlaylists(platform, keyword, page)
        BridgePlaylistPage(
            cards = result.cards.map { it.toBridge() },
            total = result.total,
            hasMore = result.hasMore,
        )
    }

    // ================================================================ 3. MusicFree 导入

    data class MfImportOutcome(
        /** wencore 校验后建的源（名字/平台/版本以它为准展示）。 */
        val wencore: WencoreSource,
        /** 入 AVBox 源表的结果（与源管理页同一口径）。 */
        val stored: MusicStore.ImportResult,
    )

    /** 内容嗅探：MF / LX / HTML / UNKNOWN（纯文本，不执行脚本）。 */
    fun sniffImportKind(code: String): String = WencoreMfImport.sniffKind(code).name

    /** 导入校验：返回 null 表示可入库，否则为给用户看的原因。 */
    fun validateMusicFreeImport(code: String): String? = WencoreMfImport.validateForImport(code)

    /**
     * 文件/粘贴导入：先走 wencore MusicFreeImport 校验+建源（不是 MF 插件、
     * 缺 getMediaSource/search、空文件、网页都会在这里抛错），再进 AVBox 源表。
     * 校验失败抛 Exception，message 就是给用户看的原因。
     */
    fun importMusicFreeFile(code: String, fileName: String): MfImportOutcome {
        val wencore = WencoreMfImport.buildFileSource(code, fileName)
        val stored = MusicStore.importScript(
            code,
            fileName,
            MusicSourceKind.MUSIC_FREE,
            sourceUrl = fileName,
        )
        return MfImportOutcome(wencore = wencore, stored = stored)
    }

    /** 粘贴代码导入（与文件导入同一条路：输入就是代码全文）。 */
    fun importMusicFreeText(code: String, fileName: String = "粘贴导入.js"): MfImportOutcome =
        importMusicFreeFile(code, fileName)

    /** 链接导入：code 是按 url 下载到的插件全文。 */
    fun importMusicFreeLink(url: String, code: String): MfImportOutcome {
        val wencore = WencoreMfImport.buildLinkSource(url, code)
        val stored = MusicStore.importScript(
            code,
            url,
            MusicSourceKind.MUSIC_FREE,
            sourceUrl = url,
        )
        return MfImportOutcome(wencore = wencore, stored = stored)
    }

    // ================================================================ 4. 音质 / 源管理

    /** 全局首选音质（KV 存一个字符串；空 = 不指定，走原有“最高档”逻辑）。 */
    var preferredQuality: String
        get() = KV.get(HawkConfig.MUSIC_PREFERRED_QUALITY, "")
        set(value) {
            KV.put(HawkConfig.MUSIC_PREFERRED_QUALITY, value)
        }

    /** MusicFree 四档全集：low / standard / high / super。 */
    fun allMfQualities(): List<String> = WencoreQuality.allMfQualities()

    /** 洛雪档位等级（越大音质越高；未知档按 128k 计）。 */
    fun qualityRank(lxType: String): Int = WencoreQuality.rankOf(lxType)

    /** 档位展示名（标准 / 高品质 / 无损 / Hi-Res / 母带 / 全景声）。 */
    fun qualityDisplayName(quality: String): String = WencoreQuality.displayName(quality)

    /** MusicFree 档位 → 洛雪档位（未知档保底 128k）。 */
    fun mfQualityToLx(mfQuality: String): String = WencoreQuality.toLxType(mfQuality)

    /**
     * 在某首歌实际支持的档位表里为首选音质选一档。
     *
     * 顺序：同名档 → MF 档位映射（low/standard/high/super）→ 中文档名等级
     * （无损/高品质/标准…，走 MusicQualityPref）→ LX 档名等级
     * （flac/320k…，按 rank 就近往下退，退无可退取最低档）。
     * 首选为空或档位表为空返回 null，调用方保持原有选择，永不因此播不了。
     */
    fun pickQuality(preferred: String?, available: List<String>): String? {
        if (available.isEmpty()) return null
        val pref = preferred?.trim().orEmpty()
        if (pref.isEmpty()) return null
        for (flag in available) {
            if (flag == pref) return flag
        }
        if (pref in WencoreQuality.allMfQualities()) {
            return WencoreQuality.pickLxType(pref, available)
        }
        if (WencoreQualityPref.rankOf(pref) >= 0) {
            return WencoreQualityPref.resolve(pref, available)
        }
        val targetRank = WencoreQuality.rankOf(pref)
        var best: String? = null
        var bestRank = -1
        for (flag in available) {
            val rank = WencoreQuality.rankOf(flag)
            if (rank <= targetRank && rank > bestRank) {
                best = flag
                bestRank = rank
            }
        }
        if (best != null) return best
        return available.minByOrNull { WencoreQuality.rankOf(it) }
    }

    /** 给一首歌选起播档位：首选音质 → null（调用方再走原有最高档逻辑）。 */
    fun resolvePlaybackQuality(song: MusicSong): String? =
        pickQuality(preferredQuality, song.qualities)

    // ---- 延迟账本（按源 id 记账；AVBox 源 id 同样可用） ----

    /** 记一次取链耗时（成功/失败都记；播放得越多，快的源越靠前）。 */
    fun recordLatency(sourceId: String, elapsedMs: Long, success: Boolean) {
        if (sourceId.isBlank()) return
        runCatching { WencoreLatency.record(sourceId, elapsedMs, success) }
    }

    /** 记一次探测结果（测速/自检用）。 */
    fun markLatencyProbe(sourceId: String, ok: Boolean) {
        if (sourceId.isBlank()) return
        runCatching { WencoreLatency.markProbe(sourceId, ok) }
    }

    /** 按延迟从快到慢排 AVBox 源（没测过的按乐观初始分排中间）。 */
    fun fastestFirstSources(sources: List<MusicSource>): List<MusicSource> {
        if (sources.isEmpty()) return sources
        val seats = sources.map { it.toWencoreSeat() }
        val ordered = runCatching { WencoreLatency.fastestFirst(seats) }.getOrNull()
            ?: return sources
        val byId = sources.associateBy { it.id }
        val ranked = ordered.mapNotNull { byId[it.id] }
        // 账本里没有的源（新源）保持原顺序缀在后面，不丢。
        return ranked + sources.filter { s -> ranked.none { it.id == s.id } }
    }

    /** 某平台上次真正给出地址的源 id（没有返回 null）。 */
    fun preferredSourceIdFor(platform: String): String? =
        runCatching { WencoreLatency.preferredSource(platform) }.getOrNull()
            ?.takeIf { it.isNotBlank() }

    /** 某源平均耗时展示文本（没测过为空串）。 */
    fun latencyDisplay(sourceId: String): String =
        runCatching { WencoreLatency.displayAverage(sourceId) }.getOrNull().orEmpty()

    // ---- 失败计数（wencore 账本；自动停用那半只写 wencore 空源表，见类注释） ----

    /** 记一次源失败；返回 true 表示本次触发了 wencore 侧的自动停用阈值。 */
    fun noteSourceFailure(sourceId: String, reason: String): Boolean =
        runCatching { WencoreSetting.recordFail(sourceId, reason) }.getOrDefault(false)

    /** 某源取到地址后清掉它的失败计数。 */
    fun clearSourceFailures(sourceId: String) {
        runCatching { WencoreSetting.clearFailCount(sourceId) }
    }

    /** 某源当前连续失败次数。 */
    fun sourceFailCount(sourceId: String): Int =
        runCatching { WencoreSetting.getFailCountOf(sourceId) }.getOrDefault(0)

    // ---- wencore 源表纯逻辑（只操作调用方传进来的列表，不碰任何持久化） ----

    fun wencoreSourcesToJson(sources: List<WencoreSource>): String =
        WencoreStore.toJson(sources)

    fun wencoreSourcesFromJson(json: String): List<WencoreSource> =
        WencoreStore.fromJson(json)

    fun wencoreFindSource(sources: List<WencoreSource>, id: String): WencoreSource? =
        WencoreStore.find(sources, id)

    fun wencoreUpsertSource(
        sources: List<WencoreSource>,
        source: WencoreSource,
    ): List<WencoreSource> = WencoreStore.upsert(sources, source)

    /** 当前 AVBox 源转成的 wencore 源表（给 MfBrowseSearch / 纯逻辑函数用）。 */
    fun wencoreSourcesFromAvBox(): List<WencoreSource> =
        MusicStore.sources.value.map { it.toWencoreSeat() }

    // ================================================================ 5. Mf 源

    data class BridgeMfTag(val id: String, val title: String, val rawJson: String)
    data class BridgeMfTagGroup(val title: String, val tags: List<BridgeMfTag>)
    data class BridgeMfTags(val pinned: List<BridgeMfTag>, val groups: List<BridgeMfTagGroup>) {
        fun all(): List<BridgeMfTag> = pinned + groups.flatMap { it.tags }
        fun isEmpty(): Boolean = pinned.isEmpty() && groups.isEmpty()
    }

    data class BridgeSheetPage(
        val cards: BridgePlaylistPage,
        /** 歌单卡 id → 条目原始 JSON（点卡片进详情时原样回传插件）。 */
        val rawById: Map<String, String>,
    )

    data class BridgeTopList(
        val groupTitle: String,
        val id: String,
        val title: String,
        val description: String,
        val cover: String,
        /** 原始 JSON（点榜单进详情时原样回传插件）。 */
        val rawJson: String,
    )

    data class BridgeArtistEntry(val singer: BridgeSinger, val rawJson: String)
    data class BridgeArtistPage(val artists: List<BridgeArtistEntry>, val hasMore: Boolean)
    data class BridgeAlbumEntry(val album: BridgeAlbum, val rawJson: String)
    data class BridgeMfAlbumPage(val albums: List<BridgeAlbumEntry>, val hasMore: Boolean)

    private fun WencoreMfBrowse.Tag.toBridge(): BridgeMfTag = BridgeMfTag(
        id = id.orEmpty(),
        title = title.orEmpty(),
        rawJson = rawJson.orEmpty(),
    )

    private fun WencoreTopList.toBridge(): BridgeTopList = BridgeTopList(
        groupTitle = groupTitle.orEmpty(),
        id = id.orEmpty(),
        title = title.orEmpty(),
        description = description.orEmpty(),
        cover = cover.orEmpty(),
        rawJson = rawJson.orEmpty(),
    )

    private fun mfSeat(source: MusicSource): WencoreSource = source.toWencoreSeat()

    private fun mfFacade(source: MusicSource): WencoreMfBrowseSearch =
        WencoreMfBrowseSearch.of(mfSeat(source))

    /** 该 MF 源支不支持某个插件函数（页面据此决定能力段是否出现）。 */
    suspend fun mfHasFunction(source: MusicSource, name: String): Boolean =
        withContext(Dispatchers.IO) {
            runCatching { mfFacade(source).hasFunction(name) }.getOrDefault(false)
        }

    /**
     * MF 源搜歌。
     *
     * 搜得到：走 wencore MfBrowseSearch（插件 search，type=music）。
     * 播得出：回来的歌 sourceId 就是 AVBox 源 id，AVBox 现有的
     * MusicRepository.media() 按源找到 AVBox MusicFreeHost 取链，不用另起链路。
     */
    suspend fun mfSearch(source: MusicSource, keyword: String, page: Int = 1): BridgeSongPage =
        withContext(Dispatchers.IO) {
            val result = mfFacade(source).searchSongsPage(keyword, page)
            BridgeSongPage(
                songs = result.songs.map { it.toAvBox(source.id, source.name) },
                total = result.total,
                hasMore = result.hasMore,
            )
        }

    /** MF 推荐歌单标签（无此函数的源返回空，调用方整段不显示）。 */
    suspend fun mfRecommendTags(source: MusicSource): BridgeMfTags =
        withContext(Dispatchers.IO) {
            val tags = mfFacade(source).recommendSheetTags()
            BridgeMfTags(
                pinned = tags.pinned.map { it.toBridge() },
                groups = tags.groups.map { group ->
                    BridgeMfTagGroup(
                        title = group.title.orEmpty(),
                        tags = group.tags.map { it.toBridge() },
                    )
                },
            )
        }

    /** 某标签下的一页推荐歌单（tagRawJson 用标签的 rawJson 原样回传）。 */
    suspend fun mfSheetsByTag(source: MusicSource, tagRawJson: String, page: Int = 1): BridgeSheetPage =
        withContext(Dispatchers.IO) {
            val result = mfFacade(source).recommendSheetsByTag(tagRawJson, page)
            BridgeSheetPage(
                cards = BridgePlaylistPage(
                    cards = result.page.cards.map { it.toBridge() },
                    total = result.page.total,
                    hasMore = result.page.hasMore,
                ),
                rawById = result.rawById.toMap(),
            )
        }

    /** MF 歌单详情一页（sheetRawJson 用歌单卡的 rawJson 原样回传）。 */
    suspend fun mfSheetInfo(source: MusicSource, sheetRawJson: String, page: Int = 1): BridgeDetail =
        withContext(Dispatchers.IO) {
            mfFacade(source).sheetInfo(sheetRawJson, page).toBridge(source)
        }

    /** MF 专辑详情一页（albumRawJson 用专辑条目的 rawJson 原样回传）。 */
    suspend fun mfAlbumInfo(source: MusicSource, albumRawJson: String, page: Int = 1): BridgeDetail =
        withContext(Dispatchers.IO) {
            mfFacade(source).albumInfo(albumRawJson, page).toBridge(source)
        }

    /** MF 榜单分组卡片（无 getTopLists 的源返回空表）。 */
    suspend fun mfTopLists(source: MusicSource): List<BridgeTopList> =
        withContext(Dispatchers.IO) {
            mfFacade(source).topLists().map { it.toBridge() }
        }

    /** MF 榜单详情一页（top 用 mfTopLists 回来的卡片，rawJson 原样回传插件）。 */
    suspend fun mfTopListDetail(source: MusicSource, top: BridgeTopList, page: Int = 1): BridgeSongPage =
        withContext(Dispatchers.IO) {
            val wencoreTop = WencoreTopList().apply {
                groupTitle = top.groupTitle
                id = top.id
                title = top.title
                description = top.description
                cover = top.cover
                rawJson = top.rawJson
            }
            val result = mfFacade(source).topListDetail(wencoreTop, page)
            BridgeSongPage(
                songs = result.songs.map { it.toAvBox(source.id, source.name) },
                total = result.total,
                hasMore = result.hasMore,
            )
        }

    /** MF 搜歌手（search type=artist）。 */
    suspend fun mfSearchArtists(source: MusicSource, keyword: String, page: Int = 1): BridgeArtistPage =
        withContext(Dispatchers.IO) {
            val result = mfFacade(source).searchArtists(keyword, page)
            BridgeArtistPage(
                artists = result.artists.map { entry ->
                    BridgeArtistEntry(singer = entry.singer.toBridge(), rawJson = entry.rawJson.orEmpty())
                },
                hasMore = result.hasMore,
            )
        }

    /** MF 搜专辑（search type=album）。 */
    suspend fun mfSearchAlbums(source: MusicSource, keyword: String, page: Int = 1): BridgeMfAlbumPage =
        withContext(Dispatchers.IO) {
            val result = mfFacade(source).searchAlbums(keyword, page)
            BridgeMfAlbumPage(
                albums = result.albums.map { entry ->
                    BridgeAlbumEntry(album = entry.album.toBridge(), rawJson = entry.rawJson.orEmpty())
                },
                hasMore = result.hasMore,
            )
        }

    /** MF 搜歌单（search type=sheet）。 */
    suspend fun mfSearchSheets(source: MusicSource, keyword: String, page: Int = 1): BridgeSheetPage =
        withContext(Dispatchers.IO) {
            val result = mfFacade(source).searchSheets(keyword, page)
            BridgeSheetPage(
                cards = BridgePlaylistPage(
                    cards = result.page.cards.map { it.toBridge() },
                    total = result.page.total,
                    hasMore = result.page.hasMore,
                ),
                rawById = result.rawById.toMap(),
            )
        }

    /** MF 歌手信息补全（无 getArtistInfo 的源返回 null）。 */
    suspend fun mfArtistInfo(source: MusicSource, artistRawJson: String): BridgeSinger? =
        withContext(Dispatchers.IO) {
            mfFacade(source).artistInfo(artistRawJson)?.toBridge()
        }

    /** MF 歌手歌曲一页（artistRawJson 用歌手条目的 rawJson 原样回传）。 */
    suspend fun mfArtistSongs(source: MusicSource, artistRawJson: String, page: Int = 1): BridgeSongPage =
        withContext(Dispatchers.IO) {
            val result = mfFacade(source).artistSongs(artistRawJson, page)
            BridgeSongPage(
                songs = result.songs.map { it.toAvBox(source.id, source.name) },
                total = result.total,
                hasMore = result.hasMore,
            )
        }

    /** MF 歌手专辑一页。 */
    suspend fun mfArtistAlbums(source: MusicSource, artistRawJson: String, page: Int = 1): BridgeMfAlbumPage =
        withContext(Dispatchers.IO) {
            val result = mfFacade(source).artistAlbums(artistRawJson, page)
            BridgeMfAlbumPage(
                albums = result.albums.map { entry ->
                    BridgeAlbumEntry(album = entry.album.toBridge(), rawJson = entry.rawJson.orEmpty())
                },
                hasMore = result.hasMore,
            )
        }
}
