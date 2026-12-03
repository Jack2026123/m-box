package com.fongmi.android.tv.music;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 洛雪脚本适配器：把脚本（musicUrl/lyric/pic 三个动作）翻译成统一接口。
 * 洛雪接口本身没有搜索动作：脚本只解析“已知平台 id 的歌曲”，因此它不参与搜歌，
 * 只在取播放地址/歌词时作为跨格式回退（见 MusicRepository）。
 * 跨平台 id 映射是尽力而为：musicInfo 里同时带 songmid/hash/rid 三个别名与标题信息，
 * 各平台脚本取自己认的那一个；id 格式是否互通以真机为准（见说明文档披露项）。
 */
public class LxScript {

    /**
     * 未声明 inited 的脚本的兜底覆盖平台：其 request handler 本身按平台分发（野草即如此），
     * 不支持的平台会在取地址时失败并由调用方继续试下一个源，因此兜底不会把歌指给错的源，
     * 只保证“没发 inited”不等于“永远不参与回退”。
     */
    public static final String FALLBACK_PLATFORMS = "kw,kg,tx,wy,mg";

    /**
     * 取封面/取歌词的等待预算（秒）。这两个动作和取播放地址共用本实例锁，脚本卡住时若也等
     * 30 秒，锁就被占到 30 秒——上一首的歌词没回来，下一首的取链一直在门外排队（点歌慢的主因之一）。
     * 取地址（要听的那条路）仍按宿主默认 30 秒。
     */
    public static final long META_TIMEOUT_SECONDS = 8;

    /**
     * 取播放地址的等待预算（秒）。旧值走宿主默认 30 秒：坏源卡满 30 秒，
     * 点歌半分钟没反应。10 秒足够正常脚本走完换链，坏源到点失败让别的源顶上。
     */
    public static final long MEDIA_TIMEOUT_SECONDS = 6;

    /**
     * 正在排队或正在取播放地址的请求数。取词/取图是后台补全，见它大于 0 就先让路——
     * 歌单里每行歌都在后台补图，一排 pic 请求占着脚本锁，用户点的歌取链排在它们后面（点歌慢的主因之一）。
     * 正在执行中的取词/取图打断不了（最多占 META_TIMEOUT_SECONDS），但还没进门的都得让。
     */
    private final java.util.concurrent.atomic.AtomicInteger foreground = new java.util.concurrent.atomic.AtomicInteger();

    private final MusicSource source;
    private LxHost host;

    public LxScript(MusicSource source) {
        this.source = source;
    }

    public MusicSource getSource() {
        return source;
    }

    /** 取词/取图进门前的让路：有取链在排队或进行中就等一等（每 50ms 看一次，最多让 15 秒）。 */
    private void yieldToForeground() {
        long deadline = System.currentTimeMillis() + 15_000L;
        while (foreground.get() > 0 && System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** 宿主是否已经加载过（未加载的源不该在取链前被同步预热逐个建 QuickJS）。 */
    public synchronized boolean isLoaded() {
        return host != null;
    }

    public synchronized void ensureLoaded() throws Exception {
        if (host != null) return;
        if (source.getCode() == null || source.getCode().isEmpty()) throw new Exception("脚本代码为空");
        LxHost h = new LxHost();
        try {
            h.load(source.getCode(), LxHeaderParser.parse(source.getCode()));
        } catch (Exception e) {
            h.destroy();
            throw e;
        }
        host = h;
        syncPlatform();
        if ((source.getPlatform() == null || source.getPlatform().isEmpty()) && h.hasRequestHandler()) {
            source.setPlatform(FALLBACK_PLATFORMS);
        }
    }

    /**
     * 以宿主实时收到的 inited 刷新源的覆盖平台（野草的 inited 来自加载后才完成的 urlinfo 请求，
     * 首次加载时可能还没到；之后每次取地址前都刷新一次，到了就以真实声明为准）。
     */
    public synchronized void syncPlatform() {
        if (host == null) return;
        Map<String, LxHost.LxSourceInfo> inited = host.getInitedSources();
        if (!inited.isEmpty()) {
            List<String> ids = new ArrayList<>(inited.keySet());
            source.setPlatform(join(ids, ","));
        }
    }

    /** 该脚本在某洛雪平台上宣称的档位（inited 未到时返回空列表，调用方用映射档位兜底）。 */
    public List<String> qualitysOf(String lxPlatformId) {
        if (host == null) return new ArrayList<>();
        LxHost.LxSourceInfo info = host.getInitedSources().get(lxPlatformId);
        return info == null ? new ArrayList<>() : new ArrayList<>(info.qualitys);
    }

    /** 解析播放地址；返回 null 表示该脚本解析失败（调用方继续试下一个源）。
     *  r453：加 synchronized——QuickJS 引擎不可重入，切歌被吞时用户连点会派生多个懒换链任务
     *  并发进同一个 LxHost 的 QuickJS context（evaluate/request handler），native 层并发重入
     *  即 SIGSEGV（真机症状：播放页闪退回上一层、无崩溃弹窗、AndroidRuntime 零日志）。
     *  实例锁只串行「同源」（各源宿主本就独立、异源竞速不受影响）；同源排队解析远好于闪退。
     *  进门前后给 foreground 计数，pic/lyric 见了就让路（见 yieldToForeground）。 */
    public MusicMedia resolveUrl(String lxPlatformId, MusicSong song, String lxType) throws Exception {
        foreground.incrementAndGet();
        try {
            synchronized (this) {
                ensureLoaded();
                String raw = host.requestRaw(lxPlatformId, "musicUrl", LxMusicInfo.build(song).toString(), lxType, MEDIA_TIMEOUT_SECONDS);
                String url = extractUrl(raw);
                if (url == null || url.isEmpty()) return null;
                return new MusicMedia(url, lxType, 0, extractHeaders(raw));
            }
        } finally {
            foreground.decrementAndGet();
        }
    }

    /**
     * 取封面（升级版65 补的 pic 动作 wrapper，照 lyric 范式）：脚本没实现 pic 或失败返回空串，
     * 调用方走现有兜底（搜索自带封面/占位），不新造。
     */
    public String pic(String lxPlatformId, MusicSong song) throws Exception {
        yieldToForeground();
        synchronized (this) {
            ensureLoaded();
            String raw = host.requestRaw(lxPlatformId, "pic", LxMusicInfo.build(song).toString(), null, META_TIMEOUT_SECONDS);
            String url = extractUrl(raw);
            return url == null ? "" : url;
        }
    }

    /** 取歌词；失败返回空串（调用方不再继续试其它洛雪源，避免歌词串位）。 */
    public String lyric(String lxPlatformId, MusicSong song) throws Exception {
        yieldToForeground();
        synchronized (this) {
            ensureLoaded();
            String raw = host.requestRaw(lxPlatformId, "lyric", LxMusicInfo.build(song).toString(), null, META_TIMEOUT_SECONDS);
            return parseLyric(raw);
        }
    }

    private static String parseLyric(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        try {
            JsonObject obj = JsonParser.parseString(raw).getAsJsonObject();
            for (String key : new String[]{"lyric", "lrc", "rawLrc", "text"}) {
                if (obj.has(key) && !obj.get(key).isJsonNull()) return obj.get(key).getAsString();
            }
            return "";
        } catch (Exception e) {
            return raw;
        }
    }

    private String extractUrl(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        String trimmed = raw.trim();
        if (trimmed.startsWith("http")) return trimmed;
        try {
            JsonObject obj = JsonParser.parseString(trimmed).getAsJsonObject();
            String url = pickUrl(obj);
            if (url != null) return url;
            if (obj.has("data") && obj.get("data").isJsonObject()) {
                url = pickUrl(obj.getAsJsonObject("data"));
                if (url != null) return url;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private String pickUrl(JsonObject obj) {
        for (String key : new String[]{"url", "src", "playUrl"}) {
            if (obj.has(key) && !obj.get(key).isJsonNull()) {
                try {
                    String value = obj.get(key).getAsString();
                    if (value != null && !value.isEmpty()) return value;
                } catch (Exception ignored) {
                }
            }
        }
        return null;
    }

    /** 脚本取地址结果里附带的请求头（有则原样保留，没有则为空，不编造）。 */
    private Map<String, String> extractHeaders(String raw) {
        try {
            JsonObject obj = JsonParser.parseString(raw.trim()).getAsJsonObject();
            Map<String, String> headers = MusicHeaders.parse(obj);
            if (!headers.isEmpty()) return headers;
            if (obj.has("data") && obj.get("data").isJsonObject()) {
                return MusicHeaders.parse(obj.getAsJsonObject("data"));
            }
            return headers;
        } catch (Exception ignored) {
            return new java.util.LinkedHashMap<>();
        }
    }

    private String join(List<String> items, String sep) {
        StringBuilder sb = new StringBuilder();
        for (String item : items) {
            if (sb.length() > 0) sb.append(sep);
            sb.append(item);
        }
        return sb.toString();
    }

    public synchronized void destroy() {
        if (host != null) {
            host.destroy();
            host = null;
        }
    }
}
