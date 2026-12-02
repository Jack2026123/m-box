package com.github.tvbox.osc.web;

import android.text.TextUtils;

import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Json;
import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.bean.AbsJson;
import com.github.tvbox.osc.bean.Movie;
import com.github.tvbox.osc.bean.SourceBean;
import com.github.tvbox.osc.bean.VodInfo;
import com.google.common.net.HttpHeaders;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import org.json.JSONObject;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 1.37 WebHome 移植（B 只搬核心）：内联播放存储。
 *
 * <p>模板调 {@code player.playVodInline(payload)} 时，HomeWebBridge 把模板给的播放载荷
 * （含 episodes 数组）存到这里，换回一个合成 id；之后 AVBox 拿这个 id 当一部“影片”播：
 * 详情走 {@link #detail(String)}（返回存入时由载荷建好的 {@link VodInfo}），
 * 播放地址走 {@link #player(String, String)}（返回 AVBox 播放链路用的 JSONObject，
 * 与 {@code PlayLoader} 收到的 playerContent 结果同形：{@code {url, parse, flag, header, format}}）。
 * <p>与鱼壳原版的区别：鱼壳的 {@code Vod / Result / player.Source.fetch} 全部换成 AVBox 模型——
 * 详情用 {@link VodInfo}（线路/选集按 {@code vod_play_from / vod_play_url} 的
 * {@code $$$ / # / $} 切分，与 {@code SourceHelper.absXml} 同一套逻辑）承接；
 * 二次解析用 {@code ApiConfig.get().getCSP(originSite).playerContent(...)}（见 {@link #player}），
 * 不再经过鱼壳的 {@code Source.fetch}。
 */
public class WebHomeInlineVodStore {

    public static final String KEY = "webhome_inline";
    private static final String HLS_FORMAT = "application/x-mpegURL";

    private static final Map<String, Entry> ITEMS = new ConcurrentHashMap<>();
    // Inline playback uses a synthetic route key; keep the real site for site-level policies.
    private static final Map<String, SourceBean> ORIGIN_SITES = new ConcurrentHashMap<>();
    private static final Map<String, HeaderSpec> URL_HEADERS = new ConcurrentHashMap<>();
    private static final Map<String, EpisodeSpec> URL_EPISODES = new ConcurrentHashMap<>();

    public static String put(JsonObject payload) {
        return put(payload, null, null);
    }

    public static String put(JsonObject payload, Resolver resolver) {
        return put(payload, resolver, null);
    }

    static String put(JsonObject payload, Resolver resolver, SourceBean originSite) {
        if (payload == null) payload = new JsonObject();
        String id = first(Json.safeString(payload, "vodId"), Json.safeString(payload, "id"),
                "webhome-" + UUID.randomUUID());
        String name = first(Json.safeString(payload, "vodName"), Json.safeString(payload, "title"), id);
        String pic = first(Json.safeString(payload, "vodPic"), Json.safeString(payload, "pic"));
        String playFrom = first(Json.safeString(payload, "vodPlayFrom"), Json.safeString(payload, "playFrom"),
                "WebHome");
        Map<String, String> headers = HeaderPolicy.withDefaultUa(HeaderPolicy.parse(payload.get("headers")));
        HeaderSpec headerSpec = new HeaderSpec(headers, "include".equals(Json.safeString(payload, "credentials")));
        String playUrl = playUrl(payload.get("episodes"), headerSpec, resolver);
        if (TextUtils.isEmpty(playUrl)) {
            playUrl = first(Json.safeString(payload, "vodPlayUrl"), Json.safeString(payload, "playUrl"));
        }
        VodInfo vodInfo = buildVodInfo(id, name, pic, playFrom, playUrl,
                originSite == null ? "" : originSite.getKey());
        ITEMS.put(id, new Entry(FmCompat.gson().toJson(vodInfo), headerSpec, resolver));
        rememberOriginSite(id, originSite);
        return id;
    }

    /**
     * 按 {@code vod_play_from / vod_play_url} 的 {@code $$$ / # / $} 切分建 {@link VodInfo}。
     * 选集切分与 {@code SourceHelper.absXml} 完全一致（{@code #} 分选集，{@code $} 分选集名和地址，
     * 只有地址没有名字时用序号当选集名），因为 {@link VodInfo#setVideo} 只认
     * {@code UrlInfo.beanList}，不认原始的 {@code urls} 字符串。
     */
    static VodInfo buildVodInfo(String id, String name, String pic, String playFrom, String playUrl,
                                String sourceKey) {
        Movie.Video video = new Movie.Video();
        video.id = id;
        video.name = name;
        video.pic = pic;
        if (!TextUtils.isEmpty(playFrom) && !TextUtils.isEmpty(playUrl)) {
            String[] froms = playFrom.split("\\$\\$\\$");
            String[] urls = playUrl.split("\\$\\$\\$");
            ArrayList<Movie.Video.UrlBean.UrlInfo> infoList = new ArrayList<>();
            int count = Math.min(froms.length, urls.length);
            for (int i = 0; i < count; i++) {
                String flag = froms[i].trim();
                String url = urls[i].trim();
                if (flag.isEmpty() || url.isEmpty()) continue;
                Movie.Video.UrlBean.UrlInfo urlInfo = new Movie.Video.UrlBean.UrlInfo();
                urlInfo.flag = flag;
                urlInfo.urls = url;
                urlInfo.beanList = splitEpisodes(url);
                infoList.add(urlInfo);
            }
            if (!infoList.isEmpty()) {
                Movie.Video.UrlBean urlBean = new Movie.Video.UrlBean();
                urlBean.infoList = infoList;
                video.urlBean = urlBean;
            }
        }
        VodInfo vodInfo = new VodInfo();
        vodInfo.setVideo(video);
        vodInfo.sourceKey = sourceKey;
        return vodInfo;
    }

    /** {@code #} 分选集、{@code $} 分选集名和地址（与 SourceHelper.absXml 的切分一致）。 */
    static ArrayList<Movie.Video.UrlBean.UrlInfo.InfoBean> splitEpisodes(String urls) {
        ArrayList<Movie.Video.UrlBean.UrlInfo.InfoBean> beanList = new ArrayList<>();
        if (TextUtils.isEmpty(urls)) return beanList;
        String[] parts = urls.contains("#") ? urls.split("#") : new String[]{urls};
        for (String part : parts) {
            if (TextUtils.isEmpty(part)) continue;
            String[] ss = part.split("\\$", 2);
            if (ss.length >= 2) {
                beanList.add(new Movie.Video.UrlBean.UrlInfo.InfoBean(ss[0], ss[1]));
            } else {
                beanList.add(new Movie.Video.UrlBean.UrlInfo.InfoBean(String.valueOf(beanList.size() + 1), ss[0]));
            }
        }
        return beanList;
    }

    static void rememberOriginSite(String id, SourceBean site) {
        if (TextUtils.isEmpty(id)) return;
        if (site == null || TextUtils.isEmpty(site.getKey())) {
            ORIGIN_SITES.remove(id);
            return;
        }
        SourceBean copy = new SourceBean();
        copy.setKey(site.getKey());
        copy.setName(site.getName());
        ORIGIN_SITES.put(id, copy);
    }

    public static SourceBean getOriginSite(String id) {
        SourceBean site = ORIGIN_SITES.get(id);
        if (site == null) return new SourceBean();
        SourceBean copy = new SourceBean();
        copy.setKey(site.getKey());
        copy.setName(site.getName());
        return copy;
    }

    /**
     * 内联影片详情：返回 {@link #put} 时由载荷建好的 {@link VodInfo}（找不到返回 null）。
     * HomeWebBridge 拿到后可直接用它进详情/播放（seriesFlags/seriesMap 已按线路/选集切好）。
     */
    public static VodInfo detail(String id) {
        Entry entry = ITEMS.get(id);
        if (entry == null || TextUtils.isEmpty(entry.vod)) {
            SpiderDebug.log("webhome-inline", "detail id=%s found=%s", id, false);
            return null;
        }
        SpiderDebug.log("webhome-inline", "detail id=%s found=%s", id, true);
        try {
            return FmCompat.gson().fromJson(entry.vod, VodInfo.class);
        } catch (RuntimeException e) {
            SpiderDebug.log("webhome-inline", "detail parse failed id=%s %s", id, e.getMessage());
            return null;
        }
    }

    /**
     * 真实源的详情：调该源爬虫的 {@code detailContent}，取第一条按 AbsJson 解析成 {@link VodInfo}。
     * 供 HomeWebBridge 在内联 id 指向真实源影片（而不是模板载荷）时用；与
     * {@code DetailLoader.getDetailFromSpider} 同一套解析（AbsJson → toXmlVideo → setVideo）。
     *
     * @return 解析出的 VodInfo；爬虫无返回/解析失败时返回 null
     */
    public static VodInfo detail(SourceBean site, String vodId) {
        if (site == null || TextUtils.isEmpty(vodId)) return null;
        try {
            List<String> ids = new ArrayList<>();
            ids.add(vodId);
            String json = ApiConfig.get().getCSP(site).detailContent(ids);
            if (TextUtils.isEmpty(json)) return null;
            AbsJson absJson = FmCompat.gson().fromJson(json, AbsJson.class);
            if (absJson == null || absJson.list == null || absJson.list.isEmpty()) return null;
            Movie.Video video = absJson.list.get(0).toXmlVideo();
            if (video.urlBean != null && video.urlBean.infoList != null) {
                for (Movie.Video.UrlBean.UrlInfo urlInfo : video.urlBean.infoList) {
                    if (urlInfo != null) urlInfo.beanList = splitEpisodes(urlInfo.urls);
                }
            }
            VodInfo vodInfo = new VodInfo();
            vodInfo.setVideo(video);
            vodInfo.sourceKey = site.getKey();
            return vodInfo;
        } catch (Exception e) {
            SpiderDebug.log("webhome-inline", "detail site=%s vodId=%s failed %s", site.getKey(), vodId, e.getMessage());
            return null;
        }
    }

    public static boolean shouldRefreshYoutubeEpisode(String key, String episodeUrl, int statusCode, boolean attempted) {
        if (!KEY.equals(key) || attempted || (statusCode != 403 && statusCode != 410)) return false;
        try {
            String host = URI.create(episodeUrl).getHost();
            if (host != null) host = host.toLowerCase(Locale.ROOT);
            return host != null && (host.equals("youtu.be") || host.equals("youtube.com") || host.endsWith(".youtube.com"));
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean invalidateResolvedEpisode(String id) {
        EpisodeSpec episodeSpec = URL_EPISODES.get(id);
        if (episodeSpec == null || episodeSpec.resolver == null || TextUtils.isEmpty(episodeSpec.mediaUrl)) return false;
        URL_HEADERS.remove(episodeSpec.mediaUrl);
        URL_EPISODES.put(id, new EpisodeSpec(episodeSpec.payload.deepCopy(), episodeSpec.headerSpec, episodeSpec.resolver, true, "", episodeSpec.format));
        SpiderDebug.log("webhome-inline", "invalidate resolved episode id=%s", id);
        return true;
    }

    /**
     * 内联选集的播放地址。返回 AVBox 播放链路用的 JSONObject，与
     * {@code Spider.playerContent} 的返回同形：
     * {@code {url, parse, flag, header:{...}, format}}（parse 恒为 0，即直链）。
     *
     * <p>二次解析（对齐鱼壳原版 {@code Source.fetch}）：如果这条内联记录有来源站
     * （{@link #put} 时传了 originSite），且解析出的地址不是模板 resolver 已给出的
     * 直链媒体地址，就再调一次该站爬虫的 {@code playerContent(flag, url, vipFlags)}，
     * 爬虫返回了非空 url 才采用；任何异常/空返回都回落到直链，不抛错。
     * 注意：{@code flag} 在这里是 AVBox 的线路名（put 时默认 "WebHome"），
     * 不是鱼壳的 line-N；{@code id} 是 {@link #put} 返回的合成 id 或选集地址。
     */
    public static JSONObject player(String flag, String id) throws Exception {
        Entry entry = ITEMS.get(id);
        HeaderSpec headerSpec = URL_HEADERS.get(id);
        EpisodeSpec episodeSpec = URL_EPISODES.get(id);
        String url = id;
        String format = "";
        boolean fromResolver = false;
        long start = System.currentTimeMillis();
        SpiderDebug.log("webhome-inline", "player start flag=%s id=%s entry=%s episode=%s", flag, id, entry != null, episodeSpec != null);
        if (episodeSpec != null) {
            ResolveResult resolved = resolve(entry, id, episodeSpec);
            url = resolved.url;
            format = resolved.format;
            fromResolver = resolved.fromResolver;
            headerSpec = resolved.headerSpec;
        }
        if (headerSpec == null && entry != null) headerSpec = entry.headerSpec;
        if (headerSpec == null) headerSpec = new HeaderSpec(new HashMap<>(), false);
        if (!TextUtils.isEmpty(format)) {
            // format 已由解析得出
        } else if (isHls(url)) {
            format = HLS_FORMAT;
        }
        SpiderDebug.log("webhome-inline", "player resolved cost=%sms id=%s url=%s format=%s headers=%s", System.currentTimeMillis() - start, id, url, format, headers(url, headerSpec).keySet());

        JSONObject result = new JSONObject();
        result.put("url", url);
        result.put("parse", 0);
        result.put("flag", flag == null ? "" : flag);
        result.put("header", new JSONObject(headers(url, headerSpec)));
        if (!TextUtils.isEmpty(format)) result.put("format", format);

        // 二次解析：只对“非 resolver 直链”的地址、且有来源站时尝试一次来源站爬虫。
        SourceBean originSite = ORIGIN_SITES.get(id);
        if (!fromResolver && originSite != null && !TextUtils.isEmpty(originSite.getKey())
                && !TextUtils.isEmpty(url)) {
            try {
                String spiderJson = ApiConfig.get().getCSP(originSite)
                        .playerContent(flag, url, ApiConfig.get().getVipParseFlags());
                if (!TextUtils.isEmpty(spiderJson)) {
                    JSONObject spiderResult = new JSONObject(spiderJson);
                    String spiderUrl = spiderResult.optString("url", "");
                    if (!TextUtils.isEmpty(spiderUrl)) {
                        SpiderDebug.log("webhome-inline", "player spider parse ok id=%s url=%s", id, spiderUrl);
                        result.put("url", spiderUrl);
                        if (spiderResult.has("parse")) result.put("parse", spiderResult.optInt("parse", 0));
                        if (spiderResult.has("format") && !TextUtils.isEmpty(spiderResult.optString("format", ""))) {
                            result.put("format", spiderResult.optString("format"));
                        }
                        if (spiderResult.has("header")) {
                            JSONObject merged = mergeHeaders(result.optJSONObject("header"), spiderResult.optJSONObject("header"));
                            result.put("header", merged);
                        }
                    }
                }
            } catch (Exception e) {
                SpiderDebug.log("webhome-inline", "player spider parse fallback id=%s %s", id, e.getMessage());
            }
        }
        SpiderDebug.log("webhome-inline", "player ok cost=%sms id=%s url=%s", System.currentTimeMillis() - start, id, result.optString("url", ""));
        return result;
    }

    private static JSONObject mergeHeaders(JSONObject base, JSONObject extra) {
        JSONObject merged = new JSONObject();
        try {
            if (base != null) {
                java.util.Iterator<String> keys = base.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    merged.put(key, base.opt(key));
                }
            }
            if (extra != null) {
                java.util.Iterator<String> keys = extra.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    merged.put(key, extra.opt(key));
                }
            }
        } catch (Exception ignored) {
        }
        return merged;
    }

    private static Map<String, String> headers(String url, HeaderSpec headerSpec) {
        Map<String, String> result = HeaderPolicy.withDefaultUa(headerSpec.headers);
        boolean hasCookie = hasHeader(result, HttpHeaders.COOKIE);
        if (headerSpec.includeCookies && !hasCookie) {
            String cookie = CookieBridge.get(url);
            if (!TextUtils.isEmpty(cookie)) result.put("Cookie", cookie);
        }
        addBrowserCodeHeader(result);
        return result;
    }

    private static String playUrl(JsonElement element, HeaderSpec defaultSpec, Resolver resolver) {
        if (element == null || !element.isJsonArray()) return "";
        StringBuilder builder = new StringBuilder();
        JsonArray array = element.getAsJsonArray();
        for (int i = 0; i < array.size(); i++) {
            JsonElement child = array.get(i);
            JsonObject object = child != null && child.isJsonObject() ? child.getAsJsonObject() : new JsonObject();
            String mediaUrl = Json.safeString(object, "mediaUrl");
            String pageUrl = first(Json.safeString(object, "pageUrl"), Json.safeString(object, "href"));
            String rawUrl = child != null && child.isJsonPrimitive() ? child.getAsString() : Json.safeString(object, "url");
            String url = first(mediaUrl, pageUrl, rawUrl);
            if (TextUtils.isEmpty(url)) continue;
            HeaderSpec episodeHeaders = episodeHeaders(object, defaultSpec);
            URL_HEADERS.put(url, episodeHeaders);
            if (child != null && child.isJsonObject()) {
                boolean resolve = bool(object, "resolve") || (!TextUtils.isEmpty(pageUrl) && TextUtils.isEmpty(mediaUrl));
                String format = first(Json.safeString(object, "format"), isHls(mediaUrl) ? HLS_FORMAT : "");
                URL_EPISODES.put(url, new EpisodeSpec(object.deepCopy(), episodeHeaders, resolver, resolve, mediaUrl, format));
                if (!TextUtils.isEmpty(mediaUrl)) URL_HEADERS.put(mediaUrl, episodeHeaders);
            }
            String name = first(Json.safeString(object, "name"), Json.safeString(object, "label"), Json.safeString(object, "title"), String.format("%02d", i + 1));
            if (builder.length() > 0) builder.append("#");
            builder.append(name.replace("$", " ").replace("#", " ")).append("$").append(url);
        }
        return builder.toString();
    }

    private static HeaderSpec episodeHeaders(JsonObject object, HeaderSpec defaultSpec) {
        Map<String, String> result = new HashMap<>(defaultSpec.headers);
        if (object != null && object.has("headers")) result.putAll(HeaderPolicy.parse(object.get("headers")));
        String referer = object == null ? "" : Json.safeString(object, "referer");
        if (!TextUtils.isEmpty(referer)) result.put(HttpHeaders.REFERER, referer);
        boolean includeCookies = defaultSpec.includeCookies || (object != null && "include".equals(Json.safeString(object, "credentials")));
        return new HeaderSpec(result, includeCookies);
    }

    private static ResolveResult resolve(Entry entry, String id, EpisodeSpec episodeSpec) throws Exception {
        if (!TextUtils.isEmpty(episodeSpec.mediaUrl)) {
            SpiderDebug.log("webhome-inline", "resolve cached id=%s url=%s", id, episodeSpec.mediaUrl);
            return new ResolveResult(episodeSpec.mediaUrl, episodeSpec.headerSpec, episodeSpec.format, true);
        }
        Resolver resolver = entry != null ? entry.resolver : episodeSpec.resolver;
        if (!episodeSpec.resolve || resolver == null) {
            String url = Json.safeString(episodeSpec.payload, "url");
            SpiderDebug.log("webhome-inline", "resolve direct id=%s url=%s resolve=%s resolver=%s", id, url, episodeSpec.resolve, resolver != null);
            return new ResolveResult(url, episodeSpec.headerSpec, episodeSpec.format, false);
        }
        long start = System.currentTimeMillis();
        SpiderDebug.log("webhome-inline", "resolve episode start id=%s page=%s", id, Json.safeString(episodeSpec.payload, "pageUrl"));
        JsonObject resolved = resolver.resolve(episodeSpec.payload.deepCopy());
        String url = Json.safeString(resolved, "url");
        if (TextUtils.isEmpty(url)) throw new IllegalStateException("WebHome inline episode resolve failed");
        HeaderSpec headerSpec = resolvedHeaders(resolved, episodeSpec.headerSpec);
        String format = first(Json.safeString(resolved, "format"), isHls(url) ? HLS_FORMAT : episodeSpec.format);
        URL_HEADERS.put(url, headerSpec);
        URL_EPISODES.put(id, new EpisodeSpec(episodeSpec.payload.deepCopy(), headerSpec, resolver, false, url, format));
        SpiderDebug.log("webhome-inline", "resolve episode ok cost=%sms id=%s url=%s", System.currentTimeMillis() - start, id, url);
        return new ResolveResult(url, headerSpec, format, true);
    }

    private static HeaderSpec resolvedHeaders(JsonObject resolved, HeaderSpec fallback) {
        Map<String, String> headers = new HashMap<>(fallback.headers);
        if (resolved != null && resolved.has("headers")) headers.putAll(HeaderPolicy.parse(resolved.get("headers")));
        String referer = resolved == null ? "" : Json.safeString(resolved, "referer");
        if (!TextUtils.isEmpty(referer)) headers.put(HttpHeaders.REFERER, referer);
        boolean includeCookies = fallback.includeCookies || (resolved != null && "include".equals(Json.safeString(resolved, "credentials")));
        return new HeaderSpec(headers, includeCookies);
    }

    private static void addBrowserCodeHeader(Map<String, String> headers) {
        if (hasHeader(headers, "browser-code")) return;
        String cookie = header(headers, HttpHeaders.COOKIE);
        if (TextUtils.isEmpty(cookie)) return;
        for (String part : cookie.split(";")) {
            String value = part.trim();
            if (!value.startsWith("browser-code=")) continue;
            headers.put("browser-code", value.substring("browser-code=".length()));
            return;
        }
    }

    private static boolean hasHeader(Map<String, String> headers, String name) {
        return headers.keySet().stream().anyMatch(name::equalsIgnoreCase);
    }

    private static String header(Map<String, String> headers, String name) {
        for (Map.Entry<String, String> entry : headers.entrySet()) if (name.equalsIgnoreCase(entry.getKey())) return entry.getValue();
        return "";
    }

    private static boolean isHls(String url) {
        String value = url == null ? "" : url.toLowerCase();
        return value.contains(".m3u8") || value.contains("/playlist/");
    }

    private static boolean bool(JsonObject object, String name) {
        try {
            return object != null && object.has(name) && object.get(name).getAsBoolean();
        } catch (Exception e) {
            return false;
        }
    }

    private static String first(String... values) {
        for (String value : values) if (!TextUtils.isEmpty(value)) return value.trim();
        return "";
    }

    public interface Resolver {
        JsonObject resolve(JsonObject payload) throws Exception;
    }

    private record Entry(String vod, HeaderSpec headerSpec, Resolver resolver) {
    }

    private record HeaderSpec(Map<String, String> headers, boolean includeCookies) {
    }

    private record EpisodeSpec(JsonObject payload, HeaderSpec headerSpec, Resolver resolver, boolean resolve, String mediaUrl, String format) {
    }

    private record ResolveResult(String url, HeaderSpec headerSpec, String format, boolean fromResolver) {
    }
}
