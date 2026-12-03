package com.fongmi.android.tv.music;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 统一接口的播放地址结果：取播放地址（含音质档位）的返回体。
 * headers：取地址方返回的请求头（原样保留，播放时带给播放器；没有返回时为空，不编造）。
 * 好听轻音乐直链已证明：不带来源页被对方拒绝，带上才正常——此前只保留地址/音质/大小是缺口。
 */
public class MusicMedia {

    private final String url;
    private final String quality;
    private final long size;
    private final Map<String, String> headers;

    public MusicMedia(String url, String quality, long size) {
        this(url, quality, size, new LinkedHashMap<>());
    }

    public MusicMedia(String url, String quality, long size, Map<String, String> headers) {
        this.url = url;
        this.quality = quality;
        this.size = size;
        this.headers = headers == null ? new LinkedHashMap<>() : headers;
    }

    public String getUrl() {
        return url;
    }

    public String getQuality() {
        return quality;
    }

    public long getSize() {
        return size;
    }

    public Map<String, String> getHeaders() {
        return headers;
    }

    public boolean isValid() {
        // 插件回退链可能返回 "None" 之类的无效串（实测 W音乐 KUWO 渠道对灰色歌曲即如此）；
        // http(s) 是网络直链，content/file 是本机已下载的音乐，都交给播放器读；其余继续试下一个源
        return url != null && (url.startsWith("http://") || url.startsWith("https://")
                || url.startsWith("content://") || url.startsWith("file://"));
    }
}
