package com.fongmi.android.tv.music;

import com.google.gson.JsonObject;

/**
 * 洛雪取地址/歌词入参 musicInfo 的纯逻辑构造层（可单测）。
 * 两脚本实测结论（沙箱 stub  harness 观测请求构造，不改脚本原文）：
 * 野草：tx/wy/kw 取 songmid，kg 取 hash，mg 取 copyrightId；
 * 独家音源：五平台统一取 hash，缺失时回退 songmid。
 * 因此 musicInfo 必须同时带齐 songmid/hash/rid/copyrightId/id，取值链为“附加字段优先、歌曲 id 兜底”：
 * 附加字段来自 MusicFree 搜歌原始条目（如小秋的 songmid），歌曲 id 是插件 item.id。
 * 若某平台附加字段与 id 皆非脚本要的编号，真机上该平台仍取不到地址——见说明文档逐平台表。
 */
public class LxMusicInfo {

    private LxMusicInfo() {
    }

    /** 构造 musicInfo JSON（songmid/hash/rid/copyrightId/id + 标题/歌手/专辑）。 */
    public static JsonObject build(MusicSong song) {
        JsonObject info = new JsonObject();
        String id = song.getId() == null ? "" : song.getId();
        String songmid = firstExtra(song, "songmid", id);
        String hash = firstExtra(song, "hash", firstExtra(song, "songmid", id));
        String rid = firstExtra(song, "rid", id);
        String copyrightId = firstExtra(song, "copyrightId", id);
        info.addProperty("songmid", songmid);
        info.addProperty("hash", hash);
        info.addProperty("rid", rid);
        info.addProperty("copyrightId", copyrightId);
        info.addProperty("id", id);
        info.addProperty("title", song.getTitle() == null ? "" : song.getTitle());
        info.addProperty("artist", song.getArtist() == null ? "" : song.getArtist());
        info.addProperty("album", song.getAlbum() == null ? "" : song.getAlbum());
        // 升级版65：补洛雪歌曲结构的本名（脚本按洛雪契约读 name/singer/albumName），
        // 并把 extras 里其余契约字段整表透传（strMediaMid、songId、albumMid、types/_types 按档 hash 等）——
        // 五家搜索的命门字段都在 extras 里，只给五个别名不够脚本换链。已设的别名键不被 extras 覆盖。
        info.addProperty("name", song.getTitle() == null ? "" : song.getTitle());
        info.addProperty("singer", song.getArtist() == null ? "" : song.getArtist());
        info.addProperty("albumName", song.getAlbum() == null ? "" : song.getAlbum());
        if (song.getArtwork() != null && !song.getArtwork().isEmpty()) info.addProperty("img", song.getArtwork());
        JsonObject extras = song.getExtras();
        if (extras != null) {
            for (java.util.Map.Entry<String, com.google.gson.JsonElement> entry : extras.entrySet()) {
                if (!info.has(entry.getKey())) info.add(entry.getKey(), entry.getValue());
            }
        }
        return info;
    }

    private static String firstExtra(MusicSong song, String name, String fallback) {
        JsonObject extras = song.getExtras();
        if (extras != null && extras.has(name) && extras.get(name).isJsonPrimitive()) {
            try {
                String value = extras.get(name).getAsString();
                if (value != null && !value.isEmpty()) return value;
            } catch (Exception ignored) {
            }
        }
        return fallback;
    }
}
