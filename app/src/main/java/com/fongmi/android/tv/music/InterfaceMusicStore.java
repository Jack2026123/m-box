package com.fongmi.android.tv.music;

import com.github.catvod.utils.Prefers;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;

/**
 * 接口音乐模型的持久化（参照音乐源配置的做法：Prefers + JSON 字符串）。
 * 钉选本地站点键、最近播放、收藏、喜欢四组数据；列表运算走 InterfaceMusicLists 纯函数。
 */
public class InterfaceMusicStore {

    private static final String KEY_PINNED = "music_pinned_sites";
    private static final String KEY_RECENT = "music_recent_tracks";
    private static final String KEY_FAVORITES = "music_fav_tracks";
    private static final String KEY_LIKES = "music_like_tracks";
    private static final String KEY_LAST_QUEUE = "music_last_queue";
    private static final String KEY_SITE_ORDER = "music_site_order";
    private static final String KEY_RESUME_POS = "music_resume_pos";
    private static final String KEY_PLAY_MODE = "music_play_mode";
    /** 升级版53 单曲身份迁移标记：老数据只做一次清洗。 */
    private static final String KEY_TRACK_V3 = "music_track_v3_done";
    /** 升级版56 同歌重复记录合并标记：喜欢/最近/歌单只做一次合并。 */
    private static final String KEY_TRACK_V4 = "music_track_v4_done";
    /** 升级版56 全局音质偏好：只存档名（站点线路名），不按站点拆份。 */
    private static final String KEY_QUALITY_PREF = "music_quality_pref";
    /** 升级版53 自建歌单。 */
    private static final String KEY_PLAYLISTS = "music_playlists";
    private static final int RECENT_CAP = 50;
    /** 断点位置最多存 200 首（升级版51 第 3 条）。 */
    public static final int RESUME_CAP = 200;

    private static final Gson GSON = new Gson();

    private InterfaceMusicStore() {
    }

    // ---------------------------------------------------------------
    // 钉选本地站点（只存站点键，解析时以生成配置为准）
    // ---------------------------------------------------------------

    public static List<String> getPinnedKeys() {
        List<String> out = new ArrayList<>();
        try {
            JsonElement element = JsonParser.parseString(Prefers.getString(KEY_PINNED, "[]"));
            if (element.isJsonArray()) {
                for (JsonElement item : element.getAsJsonArray()) {
                    if (item.isJsonPrimitive() && !item.getAsString().isEmpty()) out.add(item.getAsString());
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public static void putPinnedKeys(List<String> keys) {
        Prefers.put(KEY_PINNED, GSON.toJson(keys == null ? new ArrayList<>() : keys));
    }

    public static boolean isPinned(String key) {
        return key != null && !key.isEmpty() && getPinnedKeys().contains(key);
    }

    public static void togglePin(String key) {
        putPinnedKeys(InterfaceMusicLists.togglePin(getPinnedKeys(), key));
    }

    // ---------------------------------------------------------------
    // 最近播放 / 收藏 / 喜欢
    // ---------------------------------------------------------------

    public static List<InterfaceMusicTrack> getRecent() {
        return readTracks(KEY_RECENT);
    }

    public static List<InterfaceMusicTrack> getFavorites() {
        return readTracks(KEY_FAVORITES);
    }

    public static List<InterfaceMusicTrack> getLikes() {
        // 收藏已去掉（与喜欢同义）：第一次读喜欢时，把老收藏里的歌并进来，之后只留喜欢。
        if (!Prefers.getBoolean("music_fav_merged", false)) {
            List<InterfaceMusicTrack> likes = readTracks(KEY_LIKES);
            List<InterfaceMusicTrack> favs = readTracks(KEY_FAVORITES);
            for (InterfaceMusicTrack t : favs) {
                if (!InterfaceMusicLists.contains(likes, t)) likes.add(t);
            }
            writeTracks(KEY_LIKES, likes);
            writeTracks(KEY_FAVORITES, new java.util.ArrayList<>());
            Prefers.put("music_fav_merged", true);
        }
        return readTracks(KEY_LIKES);
    }

    /**
     * 升级版52 第 3 / 7 条：读出后把非单曲条目（歌手/专辑/歌单容器）清掉并回写。
     * 升级版53：单曲必须带选集身份（同条目下多首歌靠它区分）——
     * 一次性迁移：52 及之后显式标记为单曲但缺选集的，用歌名回填选集（52 起单曲的歌名就是选集名）；
     * 52 之前的老数据没有标记，分不清容器还是单曲，这次清掉，之后只会记单曲。
     */
    private static List<InterfaceMusicTrack> readTracks(String key) {
        String json = Prefers.getString(key, "[]");
        boolean migrated = Prefers.getBoolean(KEY_TRACK_V3, false);
        List<InterfaceMusicTrack> kept = new ArrayList<>();
        boolean changed = !migrated;
        try {
            JsonElement root = JsonParser.parseString(json);
            if (root != null && root.isJsonArray()) {
                for (JsonElement item : root.getAsJsonArray()) {
                    boolean explicitSong = InterfaceMusicTrack.hasSongField(item);
                    InterfaceMusicTrack track = InterfaceMusicTrack.fromElement(item);
                    if (track == null || !track.isSong()) {
                        changed = true;
                        continue;
                    }
                    if (!migrated && track.getEpisode().isEmpty()) {
                        if (explicitSong && !track.getName().isEmpty()) {
                            track.setEpisode(track.getName());
                            kept.add(track);
                        } else {
                            changed = true;
                        }
                        continue;
                    }
                    kept.add(track);
                }
            }
        } catch (Exception ignored) {
        }
        // 升级版56 第 2 条 d 款：首次读取时把同歌不同音质的重复记录合并（按歌本身，不按音质拆份；
        // 喜欢取并集：字段级补齐，不丢数据）。标记按存储键分开记，否则先读的列表会把后读的合并跳过。
        String v4Key = KEY_TRACK_V4 + "_" + key;
        if (!Prefers.getBoolean(v4Key, false)) {
            List<String> before = new ArrayList<>();
            for (InterfaceMusicTrack track : kept) before.add(track.getEpisode());
            List<InterfaceMusicTrack> merged = InterfaceMusicLists.mergeSongDuplicates(kept);
            boolean mergedChanged = merged.size() != kept.size();
            if (!mergedChanged) {
                for (int i = 0; i < merged.size(); i++) {
                    if (!merged.get(i).getEpisode().equals(before.get(i))) {
                        mergedChanged = true;
                        break;
                    }
                }
            }
            kept = merged;
            if (mergedChanged) changed = true;
            Prefers.put(v4Key, true);
        }
        if (changed) {
            writeTracks(key, kept);
            if (!migrated) Prefers.put(KEY_TRACK_V3, true);
        }
        return kept;
    }

    /** 升级版56 第 2 条 b 款：全局音质偏好（档名原文，空串表示未设置）。 */
    public static String getMusicQualityPref() {
        return Prefers.getString(KEY_QUALITY_PREF, "");
    }

    public static void putMusicQualityPref(String flagName) {
        Prefers.put(KEY_QUALITY_PREF, flagName == null ? "" : flagName);
    }

    public static void addRecent(InterfaceMusicTrack track) {
        if (track == null || !track.isSong()) return;
        track.setTime(System.currentTimeMillis());
        writeTracks(KEY_RECENT, InterfaceMusicLists.addRecent(getRecent(), track, RECENT_CAP));
    }

    /**
     * 删除一条最近播放（升级版54 第 3 条）：在 getRecent() 清洗后的列表上按曲目身份
     * （InterfaceMusicTrack.key()，含选集）匹配移除，删掉才回写落盘；
     * 首页最近区、最近整页、收藏页内最近列表读同一份存储，下次显示自然生效。
     * 返回 true 表示删掉了一条；曲目为 null 或不在列表中返回 false、不回写。
     */
    public static boolean removeRecent(InterfaceMusicTrack track) {
        if (track == null) return false;
        List<InterfaceMusicTrack> list = getRecent();
        boolean removed = InterfaceMusicLists.removeRecent(list, track);
        if (removed) writeTracks(KEY_RECENT, list);
        return removed;
    }

    /** 返回 true 表示标记上了，false 表示取消了标记；非单曲直接忽略（不进收藏）。 */
    public static boolean toggleFavorite(InterfaceMusicTrack track) {
        if (track == null || !track.isSong()) return false;
        List<InterfaceMusicTrack> list = getFavorites();
        boolean marked = InterfaceMusicLists.toggleMark(list, withTime(track));
        writeTracks(KEY_FAVORITES, list);
        return marked;
    }

    /** 返回 true 表示标记上了，false 表示取消了标记；非单曲直接忽略（不进喜欢）。 */
    public static boolean toggleLike(InterfaceMusicTrack track) {
        if (track == null || !track.isSong()) return false;
        List<InterfaceMusicTrack> list = getLikes();
        boolean marked = InterfaceMusicLists.toggleMark(list, withTime(track));
        writeTracks(KEY_LIKES, list);
        return marked;
    }

    public static boolean removeFavorite(InterfaceMusicTrack track) {
        List<InterfaceMusicTrack> list = getFavorites();
        boolean removed = InterfaceMusicLists.removeMark(list, track);
        writeTracks(KEY_FAVORITES, list);
        return removed;
    }

    public static boolean removeLike(InterfaceMusicTrack track) {
        List<InterfaceMusicTrack> list = getLikes();
        boolean removed = InterfaceMusicLists.removeMark(list, track);
        writeTracks(KEY_LIKES, list);
        return removed;
    }

    public static boolean isFavorite(InterfaceMusicTrack track) {
        return InterfaceMusicLists.contains(getFavorites(), track);
    }

    public static boolean isLiked(InterfaceMusicTrack track) {
        return InterfaceMusicLists.contains(getLikes(), track);
    }

    private static InterfaceMusicTrack withTime(InterfaceMusicTrack track) {
        if (track == null) return null;
        // 升级版68 第 4 件：复制走曲目的全字段拷贝（copyWithTime）——旧实现手工拼 8 参构造器，
        // 把洛雪三件套与 playUrl/playFlag/lyrics 在落盘前剥掉，收藏/喜欢/歌单里的洛雪歌全成空壳。
        return track.copyWithTime(System.currentTimeMillis());
    }

    // ---------------------------------------------------------------
    // 站点行顺序（首页长按拖动排序的结果；按站点键保存，分类页跟随同一顺序）
    // ---------------------------------------------------------------

    public static List<String> getSiteOrder() {
        List<String> out = new ArrayList<>();
        try {
            JsonElement element = JsonParser.parseString(Prefers.getString(KEY_SITE_ORDER, "[]"));
            if (element.isJsonArray()) {
                for (JsonElement item : element.getAsJsonArray()) {
                    if (item.isJsonPrimitive() && !item.getAsString().isEmpty()) out.add(item.getAsString());
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public static void putSiteOrder(List<String> keys) {
        draggedOrder = keys == null ? new ArrayList<>() : new ArrayList<>(keys);
        Prefers.put(KEY_SITE_ORDER, GSON.toJson(keys == null ? new ArrayList<>() : keys));
    }

    /**
     * 进程内最近一次拖动排出的顺序（升级版52 第 1 条加固）：首页返回时重建站点行
     * 若读到的存储顺序还是拖动前的（异步落盘在进程被回收前没刷盘等极端情形），
     * 就以这份进程内顺序为准，不让分类页往返把顺序弹回原位；新拖动会同时刷新它与存储。
     */
    private static List<String> draggedOrder;

    /** 站点行排序的实际依据：进程内拖动顺序优先（有则为准），否则读存储。 */
    public static List<String> effectiveSiteOrder() {
        if (draggedOrder != null && !draggedOrder.isEmpty()) return new ArrayList<>(draggedOrder);
        return getSiteOrder();
    }

    /**
     * 同步落盘的站点顺序（升级版52 第 1 条）：拖动落位立即 commit 到磁盘，
     * 不再只靠 apply() 的异步刷盘——分类页往返途中进程若被回收，顺序也不丢。
     * commit 失败时回退到原有异步写法。
     */
    public static void putSiteOrderSync(List<String> keys) {
        draggedOrder = keys == null ? new ArrayList<>() : new ArrayList<>(keys);
        try {
            boolean ok = Prefers.getPrefers().edit()
                    .putString(KEY_SITE_ORDER, GSON.toJson(keys == null ? new ArrayList<>() : keys)).commit();
            if (!ok) putSiteOrder(keys);
        } catch (Exception ignored) {
            putSiteOrder(keys);
        }
    }

    // ---------------------------------------------------------------
    // 上次播放队列（迷你条列表按钮在无实时会话时按它打开；内容拼装在 MusicSession）
    // ---------------------------------------------------------------

    public static String getLastQueueJson() {
        return Prefers.getString(KEY_LAST_QUEUE, "");
    }

    public static void putLastQueueJson(String json) {
        Prefers.put(KEY_LAST_QUEUE, json == null ? "" : json);
    }

    // ---------------------------------------------------------------
    // 断点位置（升级版51 第 3 条）：按歌曲身份存位置，手工拼装格式、键名写死
    // ---------------------------------------------------------------

    public static List<InterfaceMusicLists.ResumePos> getResumePositions() {
        List<InterfaceMusicLists.ResumePos> out = new ArrayList<>();
        try {
            JsonElement element = JsonParser.parseString(Prefers.getString(KEY_RESUME_POS, "[]"));
            if (element != null && element.isJsonArray()) {
                for (JsonElement item : element.getAsJsonArray()) {
                    if (item == null || !item.isJsonObject()) continue;
                    com.google.gson.JsonObject row = item.getAsJsonObject();
                    String key = row.has("k") && row.get("k").isJsonPrimitive() ? row.get("k").getAsString() : "";
                    long pos = row.has("p") && row.get("p").isJsonPrimitive() ? row.get("p").getAsLong() : 0;
                    if (!key.isEmpty() && pos > 0) out.add(new InterfaceMusicLists.ResumePos(key, pos));
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public static void putResumePositions(List<InterfaceMusicLists.ResumePos> list) {
        com.google.gson.JsonArray array = new com.google.gson.JsonArray();
        if (list != null) {
            for (InterfaceMusicLists.ResumePos item : list) {
                if (item == null || item.key.isEmpty() || item.pos <= 0) continue;
                com.google.gson.JsonObject row = new com.google.gson.JsonObject();
                row.addProperty("k", item.key);
                row.addProperty("p", item.pos);
                array.add(row);
            }
        }
        Prefers.put(KEY_RESUME_POS, array.toString());
    }

    /** 播放模式（队列页切换；0 列表循环 / 1 单曲循环 / 2 随机播放）。 */
    public static int getPlayMode() {
        try {
            return Integer.parseInt(Prefers.getString(KEY_PLAY_MODE, "0"));
        } catch (Exception e) {
            return 0;
        }
    }

    public static void putPlayMode(int mode) {
        Prefers.put(KEY_PLAY_MODE, String.valueOf(mode));
    }

    // ---------------------------------------------------------------
    // 自建歌单（升级版53 第 8 条）：只装单曲
    // ---------------------------------------------------------------

    public static List<MusicPlaylist> getPlaylists() {
        List<MusicPlaylist> playlists = MusicPlaylist.listFromJson(Prefers.getString(KEY_PLAYLISTS, "[]"));
        // 升级版56 第 2 条 d 款：歌单里同歌不同音质的重复记录首次读取时合并（与最近/喜欢同口径），只做一次。
        String v4Key = KEY_TRACK_V4 + "_" + KEY_PLAYLISTS;
        if (!Prefers.getBoolean(v4Key, false)) {
            boolean changed = false;
            for (MusicPlaylist playlist : playlists) {
                if (playlist == null || playlist.getTracks() == null) continue;
                List<String> before = new ArrayList<>();
                for (InterfaceMusicTrack track : playlist.getTracks()) before.add(track.getEpisode());
                List<InterfaceMusicTrack> merged = InterfaceMusicLists.mergeSongDuplicates(playlist.getTracks());
                boolean playlistChanged = merged.size() != playlist.getTracks().size();
                if (!playlistChanged) {
                    for (int i = 0; i < merged.size(); i++) {
                        if (!merged.get(i).getEpisode().equals(before.get(i))) {
                            playlistChanged = true;
                            break;
                        }
                    }
                }
                if (playlistChanged) {
                    playlist.getTracks().clear();
                    playlist.getTracks().addAll(merged);
                    changed = true;
                }
            }
            if (changed) putPlaylists(playlists);
            Prefers.put(v4Key, true);
        }
        return playlists;
    }

    private static void putPlaylists(List<MusicPlaylist> playlists) {
        Prefers.put(KEY_PLAYLISTS, MusicPlaylist.listToJson(playlists));
    }

    /**
     * 整表回写歌单（升级版54 第 4 条）：播放器歌单门面（AudioPlaylistStore）与迁移逻辑
     * 以 music_playlists 为唯一事实源读写，整表替换走这里，保证落盘仍是同一手工格式。
     */
    public static void savePlaylists(List<MusicPlaylist> playlists) {
        putPlaylists(playlists == null ? new ArrayList<>() : playlists);
    }

    /** 新建歌单，返回建好的歌单（名字为空不建，返回 null）。 */
    public static MusicPlaylist createPlaylist(String name) {
        if (name == null || name.trim().isEmpty()) return null;
        List<MusicPlaylist> playlists = getPlaylists();
        MusicPlaylist playlist = new MusicPlaylist("pl" + System.currentTimeMillis(), name.trim(), System.currentTimeMillis());
        playlists.add(0, playlist);
        putPlaylists(playlists);
        return playlist;
    }

    public static boolean deletePlaylist(String id) {
        if (id == null || id.isEmpty()) return false;
        List<MusicPlaylist> playlists = getPlaylists();
        for (int i = 0; i < playlists.size(); i++) {
            if (id.equals(playlists.get(i).getId())) {
                playlists.remove(i);
                putPlaylists(playlists);
                return true;
            }
        }
        return false;
    }

    public static boolean renamePlaylist(String id, String name) {
        if (id == null || id.isEmpty() || name == null || name.trim().isEmpty()) return false;
        List<MusicPlaylist> playlists = getPlaylists();
        for (MusicPlaylist playlist : playlists) {
            if (id.equals(playlist.getId())) {
                playlist.setName(name.trim());
                putPlaylists(playlists);
                return true;
            }
        }
        return false;
    }

    public static MusicPlaylist getPlaylist(String id) {
        if (id == null || id.isEmpty()) return null;
        for (MusicPlaylist playlist : getPlaylists()) {
            if (id.equals(playlist.getId())) return playlist;
        }
        return null;
    }

    /** 往歌单里加一首歌：只收单曲，已在里面不重复加；返回 true 表示加进去了。 */
    public static boolean addToPlaylist(String id, InterfaceMusicTrack track) {
        if (id == null || id.isEmpty() || track == null || !track.isSong()) return false;
        List<MusicPlaylist> playlists = getPlaylists();
        for (MusicPlaylist playlist : playlists) {
            if (id.equals(playlist.getId())) {
                for (InterfaceMusicTrack item : playlist.getTracks()) {
                    if (item != null && item.key().equals(track.key())) return false;
                }
                InterfaceMusicTrack copy = withTime(track);
                if (copy == null) return false;
                playlist.getTracks().add(0, copy);
                putPlaylists(playlists);
                return true;
            }
        }
        return false;
    }

    /** 从歌单里移除一首歌。 */
    public static boolean removeFromPlaylist(String id, InterfaceMusicTrack track) {
        if (id == null || id.isEmpty() || track == null) return false;
        List<MusicPlaylist> playlists = getPlaylists();
        for (MusicPlaylist playlist : playlists) {
            if (id.equals(playlist.getId())) {
                boolean removed = InterfaceMusicLists.removeMark(playlist.getTracks(), track);
                if (removed) putPlaylists(playlists);
                return removed;
            }
        }
        return false;
    }

    private static void writeTracks(String key, List<InterfaceMusicTrack> tracks) {
        // 与读取共用手工拼装格式（键名写死）：反射按字段名写、手工按字段名读的混搭
        // 在正式包里键名对不上，曾让最近播放/收藏/喜欢整表读不回来（升级版49 第 5 条）。
        Prefers.put(key, InterfaceMusicTrack.listToJson(tracks));
    }
}
