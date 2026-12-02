package com.github.tvbox.osc.web;

import android.app.Activity;
import android.content.Intent;
import android.content.res.Configuration;
import android.text.TextUtils;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Json;
import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.bean.SourceBean;
import com.github.tvbox.osc.bean.VodInfo;
import com.github.tvbox.osc.ui.activity.LivePlayActivity;
import com.github.tvbox.osc.ui.activity.MainActivity;
import com.github.tvbox.osc.ui.page.JumpKt;
import com.github.tvbox.osc.util.HawkConfig;
import com.github.tvbox.osc.util.KV;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * 1.37 WebHome 移植（B 只搬核心）：鱼壳 HomeWebBridge 的 AVBox 改写版。
 * 只留 v1 方法；v2 主题分发（WebHomeThemeBridge）、播放控制、网盘检测、扩展脚本全部砍掉。
 * 控制器契约见 HomeWebController（另一路在写）；数据契约见 WebHomeVodContract /
 * WebHomeInlineVodStore（另一路在写）。本文件只调契约，不自创方法名。
 */
public class HomeWebBridge {

    private static final int INLINE_LIMIT = 12000;
    private static final int CHUNK_SIZE = 60000;
    private static final long INLINE_RESOLVE_TIMEOUT_SECONDS = 20;

    private final HomeWebController controller;
    private final Activity activity;
    private final WebView webView;
    private final Map<String, String> results;
    private final Map<String, CompletableFuture<String>> inlineResults;

    public HomeWebBridge(HomeWebController controller, Activity activity, WebView webView) {
        this.controller = controller;
        this.activity = activity;
        this.webView = webView;
        this.results = new ConcurrentHashMap<>();
        this.inlineResults = new ConcurrentHashMap<>();
    }

    @JavascriptInterface
    public void invoke(String requestId, String method, String payload) {
        int themeGeneration = controller.getThemeSessionGeneration();
        FmCompat.execute(() -> handle(requestId, method, WebCall.object(payload), themeGeneration));
    }

    @JavascriptInterface
    public void console(String level, String message) {
        controller.dispatchDebugConsole(level, message);
    }

    @JavascriptInterface
    public void network(String type, String method, String url, int status, long durationMs, String detail) {
        controller.dispatchDebugNetwork(type, method, url, status, durationMs, detail);
    }

    @JavascriptInterface
    public String resourceUrl(String url, String options) {
        JsonObject object = WebCall.object(options);
        StringBuilder builder = new StringBuilder(FmCompat.serverAddress("/webResource?url=")).append(encode(url));
        if (object.has("headers")) builder.append("&headers=").append(encode(object.get("headers").toString()));
        if ("include".equals(Json.safeString(object, "credentials"))) builder.append("&credentials=include");
        return builder.toString();
    }

    @JavascriptInterface
    public int resultLength(String id) {
        String result = results.get(id);
        return result == null ? 0 : result.length();
    }

    @JavascriptInterface
    public String resultChunk(String id, int start) {
        String result = results.get(id);
        if (result == null || start < 0 || start >= result.length()) return "";
        return result.substring(start, Math.min(start + CHUNK_SIZE, result.length()));
    }

    @JavascriptInterface
    public void clearResult(String id) {
        results.remove(id);
    }

    @JavascriptInterface
    public void inlineResult(String id, String payload) {
        CompletableFuture<String> future = inlineResults.remove(id);
        if (future != null) future.complete(payload);
    }

    private void handle(String requestId, String method, JsonObject payload, int themeGeneration) {
        try {
            SpiderDebug.log("webhome", "invoke method=%s payloadBytes=%s", method,
                    payload.toString().getBytes(StandardCharsets.UTF_8).length);
            resolve(requestId, execute(method, payload, themeGeneration), themeGeneration);
        } catch (Throwable e) {
            SpiderDebug.log("webhome", "invoke failed method=%s error=%s session=%s current=%s", method,
                    e.toString(), themeGeneration, controller.getThemeSessionGeneration());
            reject(requestId, e, themeGeneration);
        }
    }

    private String execute(String method, JsonObject payload, int themeGeneration) throws Exception {
        WebHomeTarget themeTarget = controller.getThemeTarget();
        if (!controller.isBridgeSessionActive(false, themeGeneration) || themeTarget == null
                || themeTarget.isManifest() || themeTarget.isV2()) {
            throw new IllegalStateException("SOURCE_CHANGED");
        }
        return switch (method) {
            case "net.request" -> WebCall.request(payload, controller);
            case "net.resourceUrl" -> quote(resourceUrl(Json.safeString(payload, "url"), payload.toString()));
            case "vod.home" -> vodHome(payload);
            case "vod.category" -> vodCategory(payload);
            case "player.playUrl" -> playUrl(payload);
            case "player.playVod" -> playVod(payload);
            case "player.playVodInline" -> playVodInline(payload);
            case "player.preloadArtwork" -> preloadArtwork(payload);
            case "player.status" -> status();
            case "app.search" -> search(payload);
            case "app.openVod" -> openVod();
            case "app.openSite" -> openSite();
            case "app.openLive" -> openLive();
            case "app.openKeep" -> openKeep();
            case "app.openSetting" -> openSetting();
            case "app.history" -> history();
            case "cache.get" -> quote(FmCompat.cacheGet(cacheKey(payload)));
            case "cache.set" -> cacheSet(payload);
            case "cache.del" -> cacheDel(payload);
            case "device.info" -> device();
            case "site.info" -> site();
            case "config.info" -> config();
            case "ui.setToolbar" -> setToolbar(payload);
            case "ui.setChrome" -> setChrome(payload);
            case "ui.restoreChrome" -> restoreChrome();
            case "ui.getViewport" -> controller.getViewportJson();
            case "navigation.back" -> back();
            case "navigation.reload" -> reload();
            default -> throw new IllegalArgumentException("Unknown method: " + method);
        };
    }

    private String vodHome(JsonObject payload) throws Exception {
        SourceBean site = activeSite(payload);
        Spider spider = ApiConfig.get().getCSP(site);
        String homeJson = spider.homeContent(true);
        return WebHomeVodContract.home(site, homeJson, FmCompat.isLeanback(activity), isLandscape(), suggestedColumns()).toString();
    }

    private String vodCategory(JsonObject payload) throws Exception {
        SourceBean site = activeSite(payload);
        String typeId = limited(Json.safeString(payload, "typeId"), 256);
        if (TextUtils.isEmpty(typeId)) throw new IllegalArgumentException("typeId is required");
        int page = positiveInt(payload, "page", 1);
        boolean filter = booleanValue(payload, "filter", false);
        HashMap<String, String> extend = extend(payload);
        Spider spider = ApiConfig.get().getCSP(site);
        String categoryJson = spider.categoryContent(typeId, String.valueOf(page), filter, extend);
        return WebHomeVodContract.category(site, typeId, page, filter, extend, categoryJson, FmCompat.isLeanback(activity), isLandscape(), suggestedColumns()).toString();
    }

    private SourceBean activeSite(JsonObject payload) {
        SourceBean site = controller.getContentSite();
        if (site == null || TextUtils.isEmpty(site.getKey())) throw new IllegalStateException("No active VOD source");
        String requested = limited(Json.safeString(payload, "siteKey"), 256);
        if (!TextUtils.isEmpty(requested) && !TextUtils.equals(requested, site.getKey())) {
            throw new SecurityException("Cross-source VOD access is not allowed");
        }
        return site;
    }

    private HashMap<String, String> extend(JsonObject payload) {
        HashMap<String, String> result = new HashMap<>();
        JsonElement element = payload.get("extend");
        if (element == null || !element.isJsonObject()) return result;
        int count = 0;
        for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) {
            if (count++ >= 32 || entry.getValue() == null || !entry.getValue().isJsonPrimitive()) continue;
            String key = limited(entry.getKey(), 64);
            String value = limited(entry.getValue().getAsString(), 512);
            if (!TextUtils.isEmpty(key)) result.put(key, value);
        }
        return result;
    }

    private int positiveInt(JsonObject payload, String key, int fallback) {
        try {
            int value = payload.has(key) ? payload.get(key).getAsInt() : fallback;
            return Math.max(1, value);
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private boolean booleanValue(JsonObject payload, String key, boolean fallback) {
        try {
            return payload.has(key) ? payload.get(key).getAsBoolean() : fallback;
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private boolean isLandscape() {
        return activity.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    private int suggestedColumns() {
        if (FmCompat.isLeanback(activity)) return 6;
        return isLandscape() ? 5 : 3;
    }

    private static String limited(String value, int maxLength) {
        if (value == null) return "";
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }

    private String playUrl(JsonObject payload) {
        String url = Json.safeString(payload, "url");
        String title = Json.safeString(payload, "title");
        String pic = Json.safeString(payload, "pic");
        if (payload.has("headers") || "include".equals(Json.safeString(payload, "credentials"))) url = resourceUrl(url, payload.toString());
        final String playUrl = url;
        final String playTitle = TextUtils.isEmpty(title) ? playUrl : title;
        final String playPic = pic;
        SpiderDebug.log("webhome", "player.playUrl title=%s url=%s", playTitle,
                HomeWebController.safeLogUrl(playUrl));
        FmCompat.post(() -> controller.prepareNativePlayback(() -> JumpKt.jumpToDetail(activity, playUrl, FmCompat.PUSH_KEY, playTitle, playPic, false, true, true)));
        return "{}";
    }

    private String playVod(JsonObject payload) {
        String requestedSiteKey = Json.safeString(payload, "siteKey");
        SourceBean contentSite = controller.getContentSite();
        if (controller.isGlobalTheme()) contentSite = activeSite(payload);
        String siteKey = TextUtils.isEmpty(requestedSiteKey) && contentSite != null ? contentSite.getKey() : requestedSiteKey;
        String vodId = Json.safeString(payload, "vodId");
        String title = Json.safeString(payload, "title");
        String pic = Json.safeString(payload, "pic");
        final String playSiteKey = siteKey;
        final String playVodId = vodId;
        final String playTitle = title;
        final String playPic = pic;
        // B 砍掉续播直通：直接进详情页，断点由详情页自己重匹配。
        FmCompat.post(() -> controller.prepareNativePlayback(() -> JumpKt.jumpToDetail(activity, playVodId, playSiteKey, playTitle, playPic, false, true, true)));
        return "{}";
    }

    private String playVodInline(JsonObject payload) {
        SourceBean originSite = ApiConfig.get().getHomeSourceBean();
        String vodId = WebHomeInlineVodStore.put(payload, this::resolveInlineEpisode, originSite);
        String title = Json.safeString(payload, "title");
        if (TextUtils.isEmpty(title)) title = Json.safeString(payload, "vod_name");
        String pic = Json.safeString(payload, "pic");
        if (TextUtils.isEmpty(pic)) pic = Json.safeString(payload, "vod_pic");
        final String playTitle = TextUtils.isEmpty(title) ? vodId : title;
        final String playPic = pic;
        SpiderDebug.log("webhome", "player.playVodInline title=%s id=%s", playTitle, vodId);
        FmCompat.post(() -> controller.prepareNativePlayback(() -> JumpKt.jumpToDetail(activity, vodId, WebHomeInlineVodStore.KEY, playTitle, playPic, false, true, true)));
        JsonObject result = new JsonObject();
        result.addProperty("siteKey", WebHomeInlineVodStore.KEY);
        result.addProperty("vodId", vodId);
        return result.toString();
    }

    private String preloadArtwork(JsonObject payload) {
        String pic = Json.safeString(payload, "pic");
        String wall = wallPic(payload);
        FmCompat.post(() -> {
            FmCompat.preloadImage(activity, pic);
            if (!TextUtils.isEmpty(wall) && !TextUtils.equals(wall, pic)) FmCompat.preloadImage(activity, wall);
        });
        return "{}";
    }

    private String wallPic(JsonObject payload) {
        return Json.safeString(payload, "wallPic");
    }

    private JsonObject resolveInlineEpisode(JsonObject payload) throws Exception {
        String id = "inline_" + UUID.randomUUID().toString().replace("-", "");
        CompletableFuture<String> future = new CompletableFuture<>();
        inlineResults.put(id, future);
        String script = """
                (function(){
                  const id=%s;
                  const payload=%s;
                  const done=function(value){
                    try{fongmiBridge.inlineResult(id,JSON.stringify(value||{}));}catch(e){}
                  };
                  const fail=function(error){
                    const message=error&&error.message?error.message:String(error||'');
                    done({error:message});
                  };
                  try{
                    const resolver=window.__fmWebHomeInlineResolver||window.__fmYmvidResolveEpisode;
                    if(typeof resolver!=='function'){fail('inline resolver unavailable');return;}
                    Promise.resolve(resolver(payload)).then(done,fail);
                  }catch(e){
                    fail(e);
                  }
                })();
                """;
        script = String.format(Locale.ROOT, script, quote(id), payload == null ? "{}" : payload.toString());
        long start = System.currentTimeMillis();
        boolean lease = controller.beginInlineEvaluation();
        try {
            SpiderDebug.log("webhome-inline", "resolve start id=%s page=%s lease=%s", id,
                    HomeWebController.safeLogUrl(Json.safeString(payload, "pageUrl")), lease);
            eval(script);
            String result = future.get(INLINE_RESOLVE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            JsonObject object = WebCall.object(result);
            String error = Json.safeString(object, "error");
            if (!TextUtils.isEmpty(error)) throw new IllegalStateException(error);
            SpiderDebug.log("webhome-inline", "resolve ok id=%s cost=%sms url=%s", id,
                    System.currentTimeMillis() - start,
                    HomeWebController.safeLogUrl(Json.safeString(object, "url")));
            return object;
        } catch (Throwable e) {
            SpiderDebug.log("webhome-inline", "resolve failed id=%s cost=%sms error=%s", id, System.currentTimeMillis() - start, e.getMessage());
            if (e instanceof Exception) throw (Exception) e;
            if (e instanceof Error) throw (Error) e;
            throw new RuntimeException(e);
        } finally {
            inlineResults.remove(id);
            controller.endInlineEvaluation(lease);
        }
    }

    /**
     * B 最小实现：只返回本地 /media 地址，不真去调 /media。
     * 模板的 stat() 轮询拿到 url 即可；真要播放状态需等 /media 路由 + 播放器持有者（见 PORT_PLAN §6 难点 2）。
     */
    private String status() {
        JsonObject object = new JsonObject();
        object.addProperty("url", FmCompat.serverAddress("/media"));
        return object.toString();
    }

    private String search(JsonObject payload) {
        String keyword = Json.safeString(payload, "keyword");
        // AVBox 的 jumpToSearch 没有 direct 变体：direct 与普通搜索都进搜索页。
        FmCompat.post(() -> JumpKt.jumpToSearch(activity, keyword));
        return "{}";
    }

    private String openLive() {
        FmCompat.post(() -> activity.startActivity(new Intent(activity, LivePlayActivity.class)));
        return "{}";
    }

    private String openVod() {
        FmCompat.post(controller::openVod);
        return "{}";
    }

    private String openSite() {
        FmCompat.post(controller::openSite);
        return "{}";
    }

    private String openKeep() {
        // AVBox 收藏是 Compose 页，无独立 Activity；B 先回首页。
        FmCompat.post(() -> activity.startActivity(new Intent(activity, MainActivity.class)));
        return "{}";
    }

    private String openSetting() {
        FmCompat.post(controller::openSetting);
        return "{}";
    }

    private String history() {
        List<VodInfo> list = FmCompat.historyListSync();
        JsonArray array = new JsonArray();
        if (list != null) {
            for (VodInfo vod : list) {
                if (vod == null) continue;
                JsonObject object = new JsonObject();
                object.addProperty("id", vod.id == null ? "" : vod.id);
                object.addProperty("name", vod.name == null ? "" : vod.name);
                object.addProperty("pic", vod.pic == null ? "" : vod.pic);
                object.addProperty("remarks", vod.note == null ? "" : vod.note);
                object.addProperty("sourceKey", vod.sourceKey == null ? "" : vod.sourceKey);
                object.addProperty("updateTime", vod.updateTime);
                array.add(object);
            }
        }
        return array.toString();
    }

    private String cacheSet(JsonObject payload) {
        FmCompat.cachePut(cacheKey(payload), Json.safeString(payload, "value"));
        return "{}";
    }

    private String cacheDel(JsonObject payload) {
        FmCompat.cacheDel(cacheKey(payload));
        return "{}";
    }

    private String cacheKey(JsonObject payload) {
        String rule = Json.safeString(payload, "rule");
        String key = Json.safeString(payload, "key");
        return FmCompat.cacheKey(rule, key);
    }

    /**
     * B 最小实现：只返回本地 /device 地址，不真去调 /device。
     * 原版是 WebCall.request 走 /device 路由拿设备信息；AVBox 的 /device 路由还没建（见 PORT_PLAN §3.4）。
     */
    private String device() {
        JsonObject object = new JsonObject();
        object.addProperty("url", FmCompat.serverAddress("/device"));
        return object.toString();
    }

    private String site() {
        SourceBean site = controller.getContentSite();
        JsonObject object = new JsonObject();
        if (site == null) {
            object.addProperty("key", "");
            object.addProperty("name", "");
            object.addProperty("type", 0);
            object.addProperty("globalTheme", controller.isGlobalTheme());
            return object.toString();
        }
        object.addProperty("key", site.getKey());
        object.addProperty("name", site.getName());
        object.addProperty("type", site.getType());
        object.addProperty("homePageUrl", site.getHomePageUrl());
        object.addProperty("chromeMode", site.getChromeMode());
        String chrome = site.getWebHomeChrome();
        object.add("webHomeChrome", TextUtils.isEmpty(chrome) ? new JsonObject() : WebCall.object(chrome));
        object.addProperty("globalTheme", controller.isGlobalTheme());
        if (!controller.isGlobalTheme()) {
            object.add("header", FmCompat.gson().toJsonTree(site.getHeader()));
        }
        return object.toString();
    }

    private String config() {
        JsonObject object = new JsonObject();
        object.addProperty("id", FmCompat.cid());
        object.addProperty("desc", "");
        object.addProperty("driveCheck", false);
        object.addProperty("globalTheme", controller.isGlobalTheme());
        object.addProperty("url", KV.get(HawkConfig.API_URL, ""));
        return object.toString();
    }

    private String setToolbar(JsonObject payload) {
        boolean visible = !payload.has("visible") || payload.get("visible").getAsBoolean();
        FmCompat.post(() -> controller.setToolbar(visible));
        return "{}";
    }

    private String setChrome(JsonObject payload) {
        FmCompat.post(() -> controller.setChrome(payload));
        return "{}";
    }

    private String restoreChrome() {
        FmCompat.post(controller::restoreChrome);
        return "{}";
    }

    private String back() {
        FmCompat.post(controller::handleBack);
        return "{}";
    }

    private String reload() {
        FmCompat.post(controller::reload);
        return "{}";
    }

    private void resolve(String requestId, String data, int themeGeneration) {
        if (!controller.isBridgeSessionActive(false, themeGeneration)) return;
        String payload = TextUtils.isEmpty(data) ? "null" : data;
        String storedResultId = null;
        if (payload.length() > INLINE_LIMIT) {
            String resultId = requestId + "_" + System.nanoTime();
            results.put(resultId, payload);
            payload = "{\"__fmResultId\":" + quote(resultId) + "}";
            storedResultId = resultId;
        }
        eval("window.fongmiNative&&window.fongmiNative.resolve(" + quote(requestId) + "," + payload + ")",
                themeGeneration, storedResultId);
    }

    private void reject(String requestId, Throwable error, int themeGeneration) {
        String message = error == null ? "" : error.getMessage();
        eval("window.fongmiNative&&window.fongmiNative.reject(" + quote(requestId) + "," + quote(message)
                + "," + quote("") + ")", themeGeneration, null);
    }

    private void eval(String script, int themeGeneration, String storedResultId) {
        FmCompat.post(() -> {
            if (!controller.isBridgeSessionActive(false, themeGeneration)) {
                if (storedResultId != null) results.remove(storedResultId);
                return;
            }
            webView.evaluateJavascript(script, null);
        });
    }

    private void eval(String script) {
        FmCompat.post(() -> webView.evaluateJavascript(script, null));
    }

    private static String encode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }

    private static String quote(String text) {
        return FmCompat.gson().toJson(text == null ? "" : text);
    }
}
