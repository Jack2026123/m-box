package com.fongmi.android.tv.player.lyrics;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * r171：在线歌词抓取（对齐 默影视 5.6.0 的多源歌词思路，先落地三条免密钥源）。
 *
 * <p>源顺序：网易云 → 酷我 → LRCLIB。任一源命中同步歌词（LRC）即返回；
 * 全部失败返回空列表，由界面显示「暂无歌词」。</p>
 *
 * <p>说明：默影视另有 酷狗 KRC（逐字）、QQ音乐、咪咕、TTML 与桌面歌词、播放列表持久化，
 * 那部分体量约 13 万行 smali，按轮次推进，本类只做「有歌词、能滚动、能对时」这条主线。</p>
 */
public final class LyricsFetcher {

    private static final String UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36";
    private static final int TIMEOUT = 8000;
    private static final Pattern KUWO_RID = Pattern.compile("MUSIC_(\\d{3,})");

    private LyricsFetcher() {
    }

    /** 拿一整套同步歌词；找不到返回空列表（调用方在主线程切 UI）。 */
    public static List<LyricsLine> fetch(String title, String artist) {
        String song = title == null ? "" : title.trim();
        String singer = artist == null ? "" : artist.trim();
        if (song.isEmpty()) return new ArrayList<>();
        List<LyricsLine> out = new ArrayList<>();
        try {
            out = netease(song, singer);
            if (!out.isEmpty()) return out;
        } catch (Throwable ignored) {
        }
        try {
            out = kuwo(song, singer);
            if (!out.isEmpty()) return out;
        } catch (Throwable ignored) {
        }
        try {
            out = lrclib(song, singer);
        } catch (Throwable ignored) {
        }
        return out == null ? new ArrayList<LyricsLine>() : out;
    }

    /** 「歌手 - 歌名」拆两半；拆不出来就整体当歌名。 */
    public static String[] split(String title) {
        String raw = title == null ? "" : title.trim();
        String[] seps = {" - ", "-", " – ", "–", " — ", "—", "_"};
        for (String sep : seps) {
            int at = raw.indexOf(sep);
            if (at > 0 && at + sep.length() < raw.length()) {
                return new String[]{raw.substring(0, at).trim(), raw.substring(at + sep.length()).trim()};
            }
        }
        return new String[]{"", raw};
    }

    // ---------------- 网易云 ----------------
    private static List<LyricsLine> netease(String song, String singer) {
        String q = (singer.isEmpty() ? "" : singer + " ") + song;
        String searchUrl = "https://music.163.com/api/search/get/web?csrf_token=&s=" + enc(q) + "&type=1&offset=0&total=true&limit=5";
        String body = get(searchUrl, "https://music.163.com/");
        String id = null;
        try {
            JsonObject root = JsonParser.parseString(body).getAsJsonObject();
            JsonObject result = root.getAsJsonObject("result");
            JsonArray songs = result == null ? null : result.getAsJsonArray("songs");
            if (songs != null && songs.size() > 0) id = songs.get(0).getAsJsonObject().get("id").getAsString();
        } catch (Throwable ignored) {
        }
        if (id == null) return new ArrayList<>();
        String lyricUrl = "https://music.163.com/api/song/lyric?id=" + id + "&lv=1&kv=1&tv=-1";
        String lyricBody = get(lyricUrl, "https://music.163.com/");
        try {
            JsonObject root = JsonParser.parseString(lyricBody).getAsJsonObject();
            JsonObject lrc = root.getAsJsonObject("lrc");
            if (lrc != null && lrc.has("lyric")) return LyricsParser.parseTimed(lrc.get("lyric").getAsString());
        } catch (Throwable ignored) {
        }
        return new ArrayList<>();
    }

    // ---------------- 酷我 ----------------
    private static List<LyricsLine> kuwo(String song, String singer) {
        String q = (singer.isEmpty() ? "" : singer + " ") + song;
        String searchUrl = "https://search.kuwo.cn/r.s?all=" + enc(q) + "&ft=music&itemset=web_2013&client=kt&pn=0&rn=5&rformat=json&encoding=utf8";
        String body = get(searchUrl, "https://www.kuwo.cn/");
        Matcher m = KUWO_RID.matcher(body == null ? "" : body);
        if (!m.find()) return new ArrayList<>();
        String rid = m.group(1);
        // 老接口：直接返回 LRC 文本（默影视 KuwoClient 也是这条）
        String lrcUrl = "http://newlyric.kuwo.cn/newlyric.lrc?user=12345,web,web,web&requester=localhost&req=1&rid=MUSIC_" + rid + "&lrcx=1";
        String lrc = get(lrcUrl, "https://www.kuwo.cn/");
        List<LyricsLine> out = LyricsParser.parseTimed(lrc);
        if (!out.isEmpty()) return out;
        // 新接口兜底：JSON 行列表
        String jsonUrl = "https://m.kuwo.cn/newh5/singles/songinfoandlrc?musicId=" + rid;
        String json = get(jsonUrl, "https://www.kuwo.cn/");
        StringBuilder sb = new StringBuilder();
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            JsonObject data = root.getAsJsonObject("data");
            JsonArray list = data == null ? null : data.getAsJsonArray("lrclist");
            if (list != null) {
                for (JsonElement el : list) {
                    JsonObject row = el.getAsJsonObject();
                    String time = row.has("time") ? row.get("time").getAsString() : "0";
                    String line = row.has("lineLyric") ? row.get("lineLyric").getAsString() : "";
                    sb.append('[').append(fmtTime(time)).append(']').append(line).append('\n');
                }
            }
        } catch (Throwable ignored) {
        }
        return LyricsParser.parseTimed(sb.toString());
    }

    // ---------------- LRCLIB ----------------
    private static List<LyricsLine> lrclib(String song, String singer) {
        String url = "https://lrclib.net/api/get?track_name=" + enc(song) + (singer.isEmpty() ? "" : "&artist_name=" + enc(singer));
        String body = get(url, "https://lrclib.net/");
        List<LyricsLine> out = parseLrcLibBody(body);
        if (!out.isEmpty()) return out;
        String searchUrl = "https://lrclib.net/api/search?q=" + enc((singer.isEmpty() ? "" : singer + " ") + song);
        body = get(searchUrl, "https://lrclib.net/");
        try {
            JsonArray arr = JsonParser.parseString(body).getAsJsonArray();
            for (JsonElement el : arr) {
                JsonObject o = el.getAsJsonObject();
                if (o.has("syncedLyrics") && !o.get("syncedLyrics").isJsonNull()) {
                    out = LyricsParser.parseTimed(o.get("syncedLyrics").getAsString());
                    if (!out.isEmpty()) return out;
                }
            }
        } catch (Throwable ignored) {
        }
        return new ArrayList<>();
    }

    private static List<LyricsLine> parseLrcLibBody(String body) {
        try {
            JsonObject o = JsonParser.parseString(body).getAsJsonObject();
            if (o.has("syncedLyrics") && !o.get("syncedLyrics").isJsonNull()) return LyricsParser.parseTimed(o.get("syncedLyrics").getAsString());
        } catch (Throwable ignored) {
        }
        return new ArrayList<>();
    }

    // ---------------- HTTP ----------------
    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Throwable e) {
            return s;
        }
    }

    private static String fmtTime(String seconds) {
        double sec = 0;
        try {
            sec = Double.parseDouble(seconds);
        } catch (Throwable ignored) {
        }
        int total = (int) sec;
        int min = total / 60;
        int rest = total % 60;
        int cent = (int) Math.round((sec - total) * 100);
        return String.format(Locale.US, "%02d:%02d.%02d", min, rest, cent);
    }

    private static String get(String url, String referer) {
        HttpURLConnection conn = null;
        InputStream in = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(TIMEOUT);
            conn.setReadTimeout(TIMEOUT);
            conn.setRequestProperty("User-Agent", UA);
            if (referer != null) conn.setRequestProperty("Referer", referer);
            conn.setRequestProperty("Accept", "*/*");
            int code = conn.getResponseCode();
            in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (in == null) return "";
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            int total = 0;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
                total += n;
                if (total > 1024 * 1024) break;
            }
            return new String(bos.toByteArray(), "UTF-8");
        } catch (Throwable e) {
            return "";
        } finally {
            try {
                if (in != null) in.close();
            } catch (Throwable ignored) {
            }
            if (conn != null) conn.disconnect();
        }
    }
}
