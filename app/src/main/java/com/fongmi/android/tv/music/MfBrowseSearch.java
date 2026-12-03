package com.fongmi.android.tv.music;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * MF 浏览线门面（升级版76 甲段）：统一页面组（MusicMf* 页族）与 MF 宿主之间的一层。
 * 页面只跟它打交道：按席位源取一个 MusicFreePlugin（静态缓存，代码变了即重建——
 * 与 MusicRepository.mfPlugin 同口径，避免同一源在页面栈里反复加载宿主），
 * 浏览/搜索/详情方法全部转调插件封装，解析已在插件层落成洛雪同模型（见 MfBrowse）。
 * 所有方法都必须在后台线程调用（内含网络与 JS 执行）。
 */
public class MfBrowseSearch {

    private static final Map<String, MusicFreePlugin> CACHE = new LinkedHashMap<>();

    private final MusicSource seat;
    private final MusicFreePlugin plugin;

    private MfBrowseSearch(MusicSource seat, MusicFreePlugin plugin) {
        this.seat = seat;
        this.plugin = plugin;
    }

    /** 按席位源取门面（同 id 同代码复用缓存插件；代码变更即销毁重建）。 */
    public static synchronized MfBrowseSearch of(MusicSource seat) {
        MusicFreePlugin plugin = CACHE.get(seat.getId());
        if (plugin != null && plugin.getSource() != null) {
            String oldCode = plugin.getSource().getCode();
            String newCode = seat.getCode();
            if ((oldCode == null && newCode != null) || (oldCode != null && !oldCode.equals(newCode))) {
                plugin.destroy();
                CACHE.remove(seat.getId());
                plugin = null;
            }
        }
        if (plugin == null) {
            plugin = new MusicFreePlugin(seat);
            CACHE.put(seat.getId(), plugin);
        }
        return new MfBrowseSearch(seat, plugin);
    }

    public MusicSource seat() {
        return seat;
    }

    public boolean hasFunction(String name) {
        try {
            return plugin.hasFunction(name);
        } catch (Exception e) {
            return false;
        }
    }

    public MfBrowse.Tags recommendSheetTags() throws Exception {
        return plugin.recommendSheetTags();
    }

    public MfBrowse.SheetPage recommendSheetsByTag(String tagRawJson, int page) throws Exception {
        return plugin.recommendSheetsByTag(tagRawJson, page);
    }

    public LxBrowse.Detail sheetInfo(String sheetRawJson, int page) throws Exception {
        return plugin.sheetInfo(sheetRawJson, page);
    }

    public LxBrowse.Detail albumInfo(String albumRawJson, int page) throws Exception {
        return plugin.albumInfo(albumRawJson, page);
    }

    public java.util.List<MusicTopList> topLists() throws Exception {
        return plugin.topLists();
    }

    public java.util.List<MusicSong> topListDetail(MusicTopList top) throws Exception {
        return plugin.topListDetail(top);
    }

    public LxSinger.SongPage topListDetail(MusicTopList top, int page) throws Exception {
        return plugin.topListDetail(top, page);
    }

    public java.util.List<MusicSong> searchSongs(String keyword, int page) throws Exception {
        return plugin.search(keyword, page, "music");
    }

    public LxSinger.SongPage searchSongsPage(String keyword, int page) throws Exception {
        return plugin.searchSongsPage(keyword, page);
    }

    public MfBrowse.ArtistPage searchArtists(String keyword, int page) throws Exception {
        return plugin.searchArtists(keyword, page);
    }

    public MfBrowse.AlbumPage searchAlbums(String keyword, int page) throws Exception {
        return plugin.searchAlbums(keyword, page);
    }

    public MfBrowse.SheetPage searchSheets(String keyword, int page) throws Exception {
        return plugin.searchSheets(keyword, page);
    }

    public LxSinger artistInfo(String artistRawJson) throws Exception {
        return plugin.artistInfo(artistRawJson);
    }

    public LxSinger.SongPage artistSongs(String artistRawJson, int page) throws Exception {
        return plugin.artistSongs(artistRawJson, page);
    }

    public MfBrowse.AlbumPage artistAlbums(String artistRawJson, int page) throws Exception {
        return plugin.artistAlbums(artistRawJson, page);
    }
}
