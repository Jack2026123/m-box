package com.fongmi.android.tv.music;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;

/**
 * 自建歌单（升级版53 第 8 条）：用户自己建的歌单，只装单曲。
 * 纯数据，可单测；落盘走手工拼装（与曲目落盘同一纪律，不走反射）。
 */
public class MusicPlaylist {

    private String id;
    private String name;
    private long time;
    private List<InterfaceMusicTrack> tracks = new ArrayList<>();

    public MusicPlaylist() {
    }

    public MusicPlaylist(String id, String name, long time) {
        this.id = id == null ? "" : id;
        this.name = name == null ? "" : name;
        this.time = time;
    }

    public String getId() {
        return id == null ? "" : id;
    }

    public String getName() {
        return name == null ? "" : name;
    }

    public void setName(String name) {
        this.name = name == null ? "" : name;
    }

    public long getTime() {
        return time;
    }

    public List<InterfaceMusicTrack> getTracks() {
        return tracks;
    }

    public void setTracks(List<InterfaceMusicTrack> tracks) {
        this.tracks = tracks == null ? new ArrayList<>() : tracks;
    }

    public JsonObject toElement() {
        JsonObject object = new JsonObject();
        object.addProperty("id", getId());
        object.addProperty("name", getName());
        object.addProperty("time", getTime());
        JsonArray array = new JsonArray();
        for (InterfaceMusicTrack track : tracks) {
            if (track != null) array.add(track.toElement());
        }
        object.add("tracks", array);
        return object;
    }

    public static MusicPlaylist fromElement(JsonElement element) {
        try {
            if (element == null || !element.isJsonObject()) return null;
            JsonObject object = element.getAsJsonObject();
            MusicPlaylist playlist = new MusicPlaylist(
                    getString(object, "id"), getString(object, "name"),
                    object.has("time") && object.get("time").isJsonPrimitive() ? object.get("time").getAsLong() : 0L);
            if (playlist.getId().isEmpty()) return null;
            if (object.has("tracks") && object.get("tracks").isJsonArray()) {
                for (JsonElement item : object.getAsJsonArray("tracks")) {
                    // 升级版54 第 4 条：歌单是播放器与首页的统一存储，播放器迁入的老条目
                    // 没有站点身份，必须走歌单宽松口径读回，严格口径会把它们整条丢掉。
                    InterfaceMusicTrack track = InterfaceMusicTrack.fromPlaylistElement(item);
                    // 歌单里只留单曲
                    if (track != null && track.isSong()) playlist.tracks.add(track);
                }
            }
            return playlist;
        } catch (Exception e) {
            return null;
        }
    }

    public static String listToJson(List<MusicPlaylist> playlists) {
        JsonArray array = new JsonArray();
        if (playlists != null) {
            for (MusicPlaylist playlist : playlists) {
                if (playlist != null) array.add(playlist.toElement());
            }
        }
        return array.toString();
    }

    public static List<MusicPlaylist> listFromJson(String json) {
        List<MusicPlaylist> out = new ArrayList<>();
        try {
            JsonElement element = JsonParser.parseString(json == null ? "[]" : json);
            if (element != null && element.isJsonArray()) {
                for (JsonElement item : element.getAsJsonArray()) {
                    MusicPlaylist playlist = fromElement(item);
                    if (playlist != null) out.add(playlist);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static String getString(JsonObject object, String key) {
        try {
            return object.has(key) && object.get(key).isJsonPrimitive() ? object.get(key).getAsString() : "";
        } catch (Exception e) {
            return "";
        }
    }
}
