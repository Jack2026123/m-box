package com.fongmi.android.tv.music;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 洛雪歌单链接解析：从各平台歌单分享链接里识别 platform（kw/kg/tx/wy/mg）并提取歌单 id。
 * 解析出的 platform+id 直接交给 {@link LxBrowseSearch#playlistDetail} 拉歌曲，实现「粘贴链接导入歌单」。
 * 覆盖各平台常见分享链接格式；识别不出返回 null（调用方提示不支持）。
 */
public class LxPlaylistLinkParser {

    /** 解析结果：platform + 歌单 id（纯 id）。 */
    public static class Result {
        public String platform;
        public String id;

        Result(String platform, String id) {
            this.platform = platform;
            this.id = id;
        }
    }

    private LxPlaylistLinkParser() {
    }

    /**
     * 解析歌单链接。返回 null 表示无法识别（非歌单链接 / 未知平台）。
     */
    public static Result parse(String url) {
        if (url == null) return null;
        String u = url.trim();
        if (u.isEmpty()) return null;
        // 去掉首尾空白与可能的分享文案前缀（如「分享一个歌单：」）
        int httpIdx = u.indexOf("http");
        if (httpIdx > 0) u = u.substring(httpIdx);

        Result r;
        // 酷我 kw：playlist_detail/{id} / playlist/{id}
        r = match(u, Pattern.compile("kuwo\\.cn/playlist(?:_detail)?/(\\d+)"), "kw");
        if (r != null) return r;
        // 酷狗 kg：yy/special/single/{id}.html 或 share?dfid=... 里的 id
        r = match(u, Pattern.compile("kugou\\.com/yy/special/single/(\\d+)"), "kg");
        if (r != null) return r;
        // 酷狗 kg：移动端全球歌单 gcid（如 kugou.com/songlist/gcid_3z150wk5cz8z02e/ 或分享文案里带 gcid_xxx）。
        // gcid 是字母数字混合的全球歌单 id（不是纯数字 specialid），整段含前缀带出，详情按 gcid 拉取。
        r = match(u, Pattern.compile("kugou\\.com[^\\s]*/?(gcid_[A-Za-z0-9]+)"), "kg");
        if (r != null) return r;
        // 兜底：任意 kugou 链接里出现 gcid_xxx（不限定路径，兼容分享短链/参数里带 gcid 的变体）。
        r = match(u, Pattern.compile("kugou\\.(?:com|cn)[^\\s]*[?&/]?(gcid_[A-Za-z0-9]+)"), "kg");
        if (r != null) return r;
        // QQ tx：y.qq.com/n/ryqq/playlist/{id} 或 i.y.qq.com/n2/m/share/details/taoge.html?id={id}
        r = match(u, Pattern.compile("y\\.qq\\.com/(?:n/ryqq/playlist|n/m/detail/taoge)/(\\d+)"), "tx");
        if (r != null) return r;
        r = match(u, Pattern.compile("[?&]id=(\\d+)"), "tx");
        if (r != null && u.contains("y.qq.com")) return r;
        // 网易云 wy：music.163.com/#/playlist?id={id} 或 /playlist/{id}
        r = match(u, Pattern.compile("163\\.com/(?:#/)?(?:m/)?playlist[/?=](\\d+)"), "wy");
        if (r != null) return r;
        r = match(u, Pattern.compile("163\\.com/.*playlist.*[?&]id=(\\d+)"), "wy");
        if (r != null) return r;
        // 咪咕 mg：music.migu.cn/v3/music/playlist/{id} 或 h5.nf.migu.cn/app/v3/plist/...
        r = match(u, Pattern.compile("migu\\.cn/.*playlist/(\\d+)"), "mg");
        if (r != null) return r;

        return null;
    }

    private static Result match(String url, Pattern pattern, String platform) {
        Matcher m = pattern.matcher(url);
        if (m.find()) {
            return new Result(platform, m.group(1));
        }
        return null;
    }
}
