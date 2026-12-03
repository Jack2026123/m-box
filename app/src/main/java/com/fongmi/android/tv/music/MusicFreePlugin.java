package com.fongmi.android.tv.music;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.whl.quickjs.wrapper.JSObject;

import java.util.List;

/**
 * MusicFree 插件适配器：把插件（CommonJS）翻译成统一接口。
 * 搜歌只用 type=music（歌曲）；取地址按歌曲自带档位或调用方指定档位；歌词取 rawLrc。
 * 插件异常（缺函数、网络失败、返回 false）一律抛给调用方记为源错误，不崩入口页。
 */
public class MusicFreePlugin {

    private final MusicSource source;
    private MusicFreeHost host;

    public MusicFreePlugin(MusicSource source) {
        this.source = source;
    }

    public MusicSource getSource() {
        return source;
    }

    public synchronized void ensureLoaded() throws Exception {
        if (host != null) return;
        if (source.getCode() == null || source.getCode().isEmpty()) throw new Exception("插件代码为空");
        MusicFreeHost h = new MusicFreeHost();
        h.setSource(source);
        try {
            h.load(source.getCode());
        } catch (Exception e) {
            h.destroy();
            throw e;
        }
        host = h;
        boolean changed = backfillFromHost(h);
        if (changed) persistCorrections();
    }

    /**
     * 运行时真值回填（升级版76丙段）：宿主 exports 才是身份真值。
     * platform：存量为空、为假代号/未知裸代号（如误命中的 pc），或宿主真值是已知
     * 平台时，以宿主真值纠正——旧「仅空才填」的门曾把 pc 这类误命中永久挡在真值
     * 之外。name：一并回填，但只纠「坏名」（为空、假代号、裸代号原文）；已是人话名
     * （订阅清单名/自报名）不动。version 维持仅空才填。返回是否有字段被纠正。
     */
    private boolean backfillFromHost(MusicFreeHost h) {
        boolean changed = false;
        String hostPlatform = h.getPlatform() == null ? "" : h.getPlatform().trim();
        String currentPlatform = source.getPlatform() == null ? "" : source.getPlatform().trim();
        if (!hostPlatform.isEmpty() && !hostPlatform.equals(currentPlatform)
                && (currentPlatform.isEmpty()
                || !MusicSourceNames.isKnownPlatform(currentPlatform)
                || MusicSourceNames.isKnownPlatform(hostPlatform))) {
            source.setPlatform(hostPlatform);
            changed = true;
        }
        String hostName = h.getName() == null ? "" : h.getName().trim();
        String effectivePlatform = source.getPlatform() == null ? "" : source.getPlatform().trim();
        String desiredName = "";
        String proper = MusicSourceNames.properName(effectivePlatform);
        if (proper != null) desiredName = proper;
        else if (!hostName.isEmpty() && !MusicSourceNames.isFakePlatform(hostName)) {
            String mapped = MusicSourceNames.properName(hostName);
            desiredName = mapped == null ? hostName : mapped;
        } else if (!hostPlatform.isEmpty() && MusicSourceNames.containsHan(hostPlatform)) {
            desiredName = hostPlatform;
        }
        String currentName = source.getName() == null ? "" : source.getName().trim();
        if (!desiredName.isEmpty() && !desiredName.equals(currentName) && isBadName(currentName)) {
            source.setName(desiredName);
            changed = true;
        }
        if ((source.getVersion() == null || source.getVersion().isEmpty()) && !h.getVersion().isEmpty()) {
            source.setVersion(h.getVersion());
            changed = true;
        }
        return changed;
    }

    /** 存量名是否「坏名」：为空、假代号、或未正名的裸代号（name 本身即 platform 代号原文）。 */
    private static boolean isBadName(String name) {
        if (name == null || name.trim().isEmpty()) return true;
        String value = name.trim();
        if (MusicSourceNames.isFakePlatform(value)) return true;
        // name 是代号而非正名（properName 命中但与正名不同，如 name="kugou"）。
        String proper = MusicSourceNames.properName(value);
        return proper != null && !proper.equals(value);
    }

    /**
     * 回填落盘（升级版76丙段）：把纠正后的 platform/version/name 写回源表。
     * 纪律：只按 id 更新已存在的条目——条目不在源表（已删/从未入库）时绝不插入，
     * 不破坏升级版75的删除与不复活名单语义；落盘失败（单测环境无 Prefers 等）
     * 静默跳过，内存纠正仍生效，显示端正名另有兜底。
     */
    private void persistCorrections() {
        try {
            java.util.List<MusicSource> stored = MusicSourceSetting.getSources();
            MusicSource target = MusicSourceStore.find(stored, source.getId());
            if (target == null) return;
            if (target != source) {
                target.setPlatform(source.getPlatform());
                target.setVersion(source.getVersion());
                target.setName(source.getName());
            }
            MusicSourceSetting.putSources(stored);
        } catch (Throwable ignored) {
        }
    }

    public List<MusicSong> search(String keyword, int page) throws Exception {
        return search(keyword, page, "music");
    }

    /** 搜索扩型（升级版76 甲段）：type = music/artist/album/sheet，口径与插件规范一致；既有 search(keyword,page) 即 music 型。 */
    public List<MusicSong> search(String keyword, int page, String type) throws Exception {
        ensureLoaded();
        if (!host.hasFunction("search")) throw new Exception("插件未导出 search");
        String json = host.callJson("search", keyword, page, type == null || type.isEmpty() ? "music" : type);
        return MusicFreeItemParser.parseSearch(json, source.getId(), displayName(), source.getPlatform());
    }

    /** 歌曲搜索分页版（升级版76 甲段）：带 isEnd 派生的 hasMore，供统一页面滚近底续页判定。 */
    public LxSinger.SongPage searchSongsPage(String keyword, int page) throws Exception {
        ensureLoaded();
        if (!host.hasFunction("search")) throw new Exception("插件未导出 search");
        String json = host.callJson("search", keyword, page, "music");
        LxSinger.SongPage out = new LxSinger.SongPage();
        out.songs.addAll(MusicFreeItemParser.parseSearch(json, source.getId(), displayName(), source.getPlatform()));
        out.hasMore = !MusicFreeItemParser.parseIsEnd(json);
        out.total = -1;
        return out;
    }

    /** 插件是否导出指定函数（页面据此决定能力段是否出现；样本缺失的段整段不显示）。 */
    public boolean hasFunction(String name) throws Exception {
        ensureLoaded();
        return host.hasFunction(name);
    }

    // ---------- 浏览线（升级版76 甲段）：解析形状全部按 av76_mf_samples 真样本，见 MfBrowse ----------

    /** 推荐歌单标签（无 getRecommendSheetTags 的源抛/返回空，调用方整段不显示）。 */
    public MfBrowse.Tags recommendSheetTags() throws Exception {
        ensureLoaded();
        if (!host.hasFunction("getRecommendSheetTags")) return new MfBrowse.Tags();
        return MfBrowse.parseTags(host.callJson("getRecommendSheetTags"));
    }

    /** 某标签下的一页推荐歌单（标签原始 JSON 原样回传插件）。 */
    public MfBrowse.SheetPage recommendSheetsByTag(String tagRawJson, int page) throws Exception {
        ensureLoaded();
        if (!host.hasFunction("getRecommendSheetsByTag")) return new MfBrowse.SheetPage();
        String json = host.callJson("getRecommendSheetsByTag", host.parseJson(tagRawJson), page);
        return MfBrowse.parseSheets(json, source.getPlatform());
    }

    /** 歌单详情一页（歌单条目原始 JSON 原样回传 getMusicSheetInfo）。 */
    public LxBrowse.Detail sheetInfo(String sheetRawJson, int page) throws Exception {
        ensureLoaded();
        if (!host.hasFunction("getMusicSheetInfo")) throw new Exception("插件未导出 getMusicSheetInfo");
        String json = host.callJson("getMusicSheetInfo", host.parseJson(sheetRawJson), page);
        return MfBrowse.parseSheetInfo(json, source.getId(), displayName(), source.getPlatform());
    }

    /** 专辑详情一页（专辑条目原始 JSON 原样回传 getAlbumInfo）。 */
    public LxBrowse.Detail albumInfo(String albumRawJson, int page) throws Exception {
        ensureLoaded();
        if (!host.hasFunction("getAlbumInfo")) throw new Exception("插件未导出 getAlbumInfo");
        String json = host.callJson("getAlbumInfo", host.parseJson(albumRawJson), page);
        return MfBrowse.parseAlbumInfo(json, source.getId(), displayName(), source.getPlatform());
    }

    /** 搜索歌手一页（search type="artist"）。 */
    public MfBrowse.ArtistPage searchArtists(String keyword, int page) throws Exception {
        ensureLoaded();
        if (!host.hasFunction("search")) throw new Exception("插件未导出 search");
        String json = host.callJson("search", keyword, page, "artist");
        return MfBrowse.parseArtists(json, source.getPlatform());
    }

    /** 搜索专辑一页（search type="album"）。 */
    public MfBrowse.AlbumPage searchAlbums(String keyword, int page) throws Exception {
        ensureLoaded();
        if (!host.hasFunction("search")) throw new Exception("插件未导出 search");
        String json = host.callJson("search", keyword, page, "album");
        return MfBrowse.parseAlbums(json, source.getPlatform());
    }

    /** 搜索歌单一页（search type="sheet"）。 */
    public MfBrowse.SheetPage searchSheets(String keyword, int page) throws Exception {
        ensureLoaded();
        if (!host.hasFunction("search")) throw new Exception("插件未导出 search");
        String json = host.callJson("search", keyword, page, "sheet");
        return MfBrowse.parseSheets(json, source.getPlatform());
    }

    /** 歌手信息补全（getArtistInfo 返回裸条目；无此函数的源返回 null，页面保持搜索给的头部）。 */
    public LxSinger artistInfo(String artistRawJson) throws Exception {
        ensureLoaded();
        if (!host.hasFunction("getArtistInfo")) return null;
        String json = host.callJson("getArtistInfo", host.parseJson(artistRawJson));
        return MfBrowse.parseArtistInfo(json, source.getPlatform());
    }

    /** 歌手歌曲一页（getArtistWorks type="music"，歌手条目原始 JSON 原样回传）。 */
    public LxSinger.SongPage artistSongs(String artistRawJson, int page) throws Exception {
        ensureLoaded();
        if (!host.hasFunction("getArtistWorks")) throw new Exception("插件未导出 getArtistWorks");
        String json = host.callJson("getArtistWorks", host.parseJson(artistRawJson), page, "music");
        return MfBrowse.parseArtistSongs(json, source.getId(), displayName(), source.getPlatform());
    }

    /** 歌手专辑一页（getArtistWorks type="album"，歌手条目原始 JSON 原样回传）。 */
    public MfBrowse.AlbumPage artistAlbums(String artistRawJson, int page) throws Exception {
        ensureLoaded();
        if (!host.hasFunction("getArtistWorks")) throw new Exception("插件未导出 getArtistWorks");
        String json = host.callJson("getArtistWorks", host.parseJson(artistRawJson), page, "album");
        return MfBrowse.parseArtistAlbums(json, source.getPlatform());
    }

    public MusicMedia media(MusicSong song, String quality) throws Exception {
        ensureLoaded();
        if (!host.hasFunction("getMediaSource")) throw new Exception("插件未导出 getMediaSource");
        JsonObject mediaItem = buildMediaItem(song);
        String itemJson = mediaItem.toString();
        // r428：留痕——打印传给插件的条目关键信息（_src 的候选源键 + 音质），用于定位取链失败。
        String srcKeys = "";
        try {
            if (mediaItem.has("_src") && mediaItem.get("_src").isJsonObject()) {
                srcKeys = String.join(",", mediaItem.getAsJsonObject("_src").keySet());
            }
        } catch (Throwable ignored) {
        }
        com.github.catvod.crawler.DebugLogStore.add("music", "[r428] getMediaSource 入参 quality=" + quality
                + " songQualities=" + song.getQualities()
                + " srcKeys=[" + srcKeys + "]"
                + " item=" + (itemJson.length() > 500 ? itemJson.substring(0, 500) + "…" : itemJson));
        JSObject itemObj = host.parseJson(itemJson);
        host.decorateQualities(itemObj, song.getQualities());
        String json = host.callJson("getMediaSource", itemObj, quality);
        return MusicFreeItemParser.parseMediaSource(json);
    }

    public String lyric(MusicSong song) throws Exception {
        ensureLoaded();
        if (!host.hasFunction("getLyric")) return "";
        String json = host.callJson("getLyric", host.parseJson(buildMediaItem(song).toString()));
        return MusicFreeItemParser.parseLyric(json);
    }

    /** 榜单分组 → 卡片列表（无 getTopLists 的源返回空表，调用方据此显示“暂无榜单”）。 */
    public List<MusicTopList> topLists() throws Exception {
        ensureLoaded();
        if (!host.hasFunction("getTopLists")) return new java.util.ArrayList<>();
        String json = host.callJson("getTopLists");
        return MusicFreeItemParser.parseTopLists(json);
    }

    /** 榜单详情：卡片原始 JSON 原样回传给插件，返回该榜单的歌曲列表。 */
    public List<MusicSong> topListDetail(MusicTopList top) throws Exception {
        ensureLoaded();
        if (!host.hasFunction("getTopListDetail")) return new java.util.ArrayList<>();
        JSObject itemObj = host.parseJson(top.getRawJson());
        String json = host.callJson("getTopListDetail", itemObj);
        return MusicFreeItemParser.parseTopListDetail(json, source.getId(), displayName(), source.getPlatform());
    }

    /**
     * 榜单详情分页版（升级版76 甲段）：多传一个 page 参数——真样本（酷狗 TOP500）每页 30 首、
     * isEnd=false，不分页只能看到第一页；只收一参的插件会忽略多余参数，行为与旧版一致。
     * hasMore 取返回 isEnd 的反面，total 未知恒 -1（页面以「本页无新增」兜底停页）。
     */
    public LxSinger.SongPage topListDetail(MusicTopList top, int page) throws Exception {
        ensureLoaded();
        LxSinger.SongPage out = new LxSinger.SongPage();
        if (!host.hasFunction("getTopListDetail")) return out;
        JSObject itemObj = host.parseJson(top.getRawJson());
        String json = host.callJson("getTopListDetail", itemObj, page);
        out.songs.addAll(MusicFreeItemParser.parseTopListDetail(json, source.getId(), displayName(), source.getPlatform()));
        out.hasMore = !MusicFreeItemParser.parseIsEnd(json);
        out.total = -1;
        return out;
    }

    /**
     * 传给插件的歌曲条目：标准字段 + 搜歌时原样保留的附加字段（如 songmid）。
     * 附加字段后合并，插件主键类字段以原始值为准；标准字段不受附加字段覆盖。
     * 纯逻辑，可单测。
     */
    public static JsonObject buildMediaItem(MusicSong song) {
        // r428：以「插件原始条目」为底（MusicFree 规范：宿主必须原样回传搜索条目）。
        // 插件取链依赖内部字段（qq 源为 _src/_srcOrder 候选源配置），只靠标准字段重拼会丢，
        // 表现为 resolveWithFallback 拿到空配置 → 候选源为空 → 「所有可用源均未取得播放链接」。
        JsonObject item = song.getRawItem() != null ? song.getRawItem().deepCopy() : new JsonObject();
        item.addProperty("id", song.getId());
        item.addProperty("title", song.getTitle());
        item.addProperty("artist", song.getArtist());
        item.addProperty("album", song.getAlbum());
        item.addProperty("artwork", song.getArtwork());
        item.addProperty("duration", song.getDurationMs());
        JsonArray qualities = new JsonArray();
        if (song.getQualities() != null) {
            for (String q : song.getQualities()) qualities.add(q);
        }
        item.add("qualities", qualities);
        if (song.getExtras() != null) {
            for (java.util.Map.Entry<String, com.google.gson.JsonElement> entry : song.getExtras().entrySet()) {
                if (!item.has(entry.getKey())) item.add(entry.getKey(), entry.getValue());
            }
        }
        return item;
    }

    /** 歌曲 sourceName 的源头：走整源正名（升级版76丙段），存量错名在写入歌曲前先正名。 */
    private String displayName() {
        return MusicSourceNames.displayNameOf(source);
    }

    public synchronized void destroy() {
        if (host != null) {
            host.destroy();
            host = null;
        }
    }
}
