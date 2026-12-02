package com.github.tvbox.osc.web;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.ConsoleMessage;
import android.webkit.WebChromeClient;
import android.webkit.WebBackForwardList;
import android.webkit.WebHistoryItem;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.ValueCallback;

import com.github.catvod.crawler.SpiderDebug;
import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.bean.SourceBean;
import com.github.tvbox.osc.bean.VodInfo;
import com.github.tvbox.osc.server.ControlManager;
import com.github.tvbox.osc.util.HawkConfig;
import com.github.tvbox.osc.util.KV;
import com.github.tvbox.osc.util.Notify;
import com.google.common.net.HttpHeaders;
import com.google.gson.JsonObject;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * 1.37 WebHome 移植（B 只搬核心）：鱼壳 HomeWebController 的改写版。
 * <p>
 * 砍掉的部分：v2 主题系统（主题桥 / 全部主题类 / themeSession / pageHost /
 * manifest 加载与回滚）、ext/ 扩展系统（扩展注册表全部调用）、远程消息
 * （WebMessageListener / 远端消息通道）、数据隔离（数据隔离类 / WebView 多 profile
 * 替换）、调试钩子与调试对话框（调试 SDK 钩子 / 运行时诊断类）。
 * <p>
 * 留下的核心：fongmiBridge 注册、JS SDK（window.fm + window.fongmi）注入、SITE 加载
 * （源 homePage，无 homePage 且全局主题开时加载 eclipse.html）、WebViewClient 拦截
 * （WebHomeRawAdapter GitHub raw 改写与资源代理）、WebChromeClient、Cookie、Chrome /
 * viewport、返回键、播放准备（直接 post，不做播放服务准备）。
 * <p>
 * pageHost 的替代：只存当前 SourceBean site + WebHomeTarget target + int generation
 * （每次新文档 / 失效时 +1，供桥接做会话新鲜度校验）+ VodInfo detailVod（可为 null）。
 * WebView 由 BrowserActivity 传入且已配置好，本类不调 WebView 配置工具，
 * 不销毁 WebView（destroy 只解注册 fongmiBridge 并清理自身状态）。
 */
public class HomeWebController {

    private static final String BRIDGE = "fongmiBridge";
    private static final int SLOW_KEY_MS = 24;
    private static final long LOAD_TIMEOUT_MS = 15000;
    private static final String PAUSE_PAGE_MEDIA_SCRIPT = """
            (function() {
              const pause = function(root) {
                try {
                  root.querySelectorAll('video,audio').forEach(function(media) {
                    try { media.pause(); } catch (ignored) {}
                  });
                  root.querySelectorAll('iframe').forEach(function(frame) {
                    try {
                      if (frame.contentDocument) pause(frame.contentDocument);
                    } catch (ignored) {}
                  });
                } catch (ignored) {}
              };
              pause(document);
            })();
            """;
    private static HomeWebController active;

    private final Listener listener;
    private final Activity activity;
    private final boolean debugTools;
    private final float density;
    private volatile WebView webView;
    private CookieManager cookieManager;
    private HomeWebBridge bridge;
    private Map<String, String> pageHeaders = Collections.emptyMap();
    private String defaultUserAgent;
    private String homePage;
    private String homeIdentity;
    private String lastPageUrl;
    private WebHomeRawAdapter rawAdapter;
    private WebHomeViewport viewport = WebHomeViewport.EMPTY;
    private String lastViewportKey;
    private long pauseAt;
    private long lastKeyAt;
    private int inlineEvaluationCount;
    private int loadToken;
    private int loadTimeoutRecoveries;
    private int generation;
    private SourceBean site;
    private WebHomeTarget target;
    private VodInfo detailVod;
    private volatile boolean bridgeReady;
    private volatile boolean sdkReady;
    private volatile boolean paused;
    private volatile boolean destroyed;

    public HomeWebController(Activity activity, WebView webView, Listener listener) {
        this(activity, webView, listener, false);
    }

    public HomeWebController(Activity activity, WebView webView, Listener listener, boolean debugTools) {
        this.activity = activity;
        this.webView = webView;
        this.listener = listener;
        this.debugTools = debugTools;
        this.density = activity.getResources().getDisplayMetrics().density;
        active = this;
        init();
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    private void init() {
        if (debugTools) WebView.setWebContentsDebuggingEnabled(true);
        // WebView 由 BrowserActivity 传入且已配置好，这里只做本类需要的最小设置。
        cookieManager = CookieManager.getInstance();
        defaultUserAgent = webView.getSettings().getUserAgentString();
        webView.setBackgroundColor(Color.TRANSPARENT);
        cookieManager.setAcceptCookie(true);
        cookieManager.setAcceptThirdPartyCookies(webView, true);
        webView.setOnFocusChangeListener((v, hasFocus) -> SpiderDebug.log("webhome-focus", "webview focus=%s visible=%s url=%s", hasFocus, isVisible(), safeLogUrl(webView.getUrl())));
        webView.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> injectViewport());
        bridge = new HomeWebBridge(this, activity, webView);
        // 1.37 B：WebView 归 BrowserActivity 所有，不在这里替换它的 WebViewClient/WebChromeClient
        // （AVBox 自己的拦截、广告清理、原生播放都在它的 client 里）；BrowserActivity 改调下面的
        // 公开委托方法（shouldInterceptRequest/onPageStarted/onPageFinished/onConsoleMessage/
        // shouldOverrideUrlLoading）。client()/chrome() 工厂保留备用。
    }

    /**
     * B：远程消息通道已删。远程全局主题（URL 须等于用户信任的 URL，见 WebHomeTarget.resolve）
     * 与本地一样注册本地 fongmiBridge；仅保留远端时的混合内容 / 文件访问收紧。
     */
    private void configureBridge(WebHomeTarget resolved) {
        boolean remote = resolved != null && resolved.isRemoteGlobal();
        webView.getSettings().setMixedContentMode(remote ? WebSettings.MIXED_CONTENT_NEVER_ALLOW : WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        webView.getSettings().setAllowFileAccess(!remote);
        webView.getSettings().setAllowContentAccess(!remote);
        cookieManager.setAcceptThirdPartyCookies(webView, !remote);
        webView.removeJavascriptInterface(BRIDGE);
        webView.addJavascriptInterface(bridge, BRIDGE);
    }

    public boolean load(SourceBean site) {
        return load(site, false);
    }

    public boolean load(SourceBean site, boolean force) {
        WebHomeTarget resolved = WebHomeTarget.resolve(site);
        if (site == null || resolved == null) return false;
        return loadResolved(site, resolved, force);
    }

    /**
     * 1.37 B：不导航的绑定——只解析目标、建文档会话、注册 fongmiBridge、配好资源代理。
     * AVBox 的 WebHome 模式里页面由 BrowserActivity 自己加载（模板/源主页），控制器不抢导航；
     * 不调它的话 target 为 null，onPageFinished 不注 SDK、桥也不注册。
     * 站点无首页且全局主题未开时返回 false（控制器保持未绑定，各委托方法空转）。
     */
    public boolean attach(SourceBean site) {
        WebHomeTarget resolved = WebHomeTarget.resolve(site);
        if (site == null || resolved == null) return false;
        beginDocument(site, resolved);
        if (isWebHomeFullscreen()) listener.applyDefaultChrome(site);
        else listener.setChrome(normalChrome());
        try {
            ControlManager.get().startServer();
        } catch (Throwable ignored) {
        }
        configureBridge(resolved);
        String url = resolved.isGlobal() ? resolved.getUrl() : getHomePage(site);
        Map<String, String> headers = resolved.isGlobal() ? Collections.emptyMap() : site.getHeader();
        this.pageHeaders = headers == null ? Collections.emptyMap() : headers;
        rawAdapter = resolved.isRemoteGlobal() ? null : WebHomeRawAdapter.create(url, pageHeaders);
        return true;
    }

    public SourceBean getContentSite() {
        return site != null ? site : ApiConfig.get().getHomeSourceBean();
    }

    public boolean isGlobalTheme() {
        return target != null && target.isGlobal();
    }

    /** B：v2 已砍，恒 false。 */
    public boolean isV2Theme() {
        return false;
    }

    VodInfo getDetailVod() {
        return detailVod;
    }

    /** B：只存 detailVod 并通知 listener，不再带主题播放会话。 */
    public void setDetailVod(VodInfo detailVod) {
        this.detailVod = detailVod;
        listener.onDetailVodLoaded(detailVod);
    }

    public WebHomeTarget getThemeTarget() {
        return target;
    }

    public int getThemeSessionGeneration() {
        return generation;
    }

    /** B：只有 legacy（非 v2）会话；v2 已砍，所以 isBridgeSessionActive(true, …) 恒 false。 */
    public boolean isLegacyThemeSessionActive(int generation) {
        return generation == this.generation && !destroyed && !paused && bridgeReady && target != null;
    }

    public boolean isBridgeSessionActive(boolean v2Theme, int generation) {
        return !v2Theme && isLegacyThemeSessionActive(generation);
    }

    private void beginDocument(SourceBean site, WebHomeTarget target) {
        this.site = site;
        this.target = target;
        this.detailVod = null;
        generation++;
    }

    static boolean requiresPageReload(boolean force, boolean bridgeReady, String url, String loadedUrl,
            String identity, String loadedIdentity) {
        return force || !bridgeReady || !url.equals(loadedUrl) || !identity.equals(loadedIdentity);
    }

    private boolean loadResolved(SourceBean site, WebHomeTarget resolved, boolean force) {
        if (site == null || resolved == null) return false;
        String url = resolved.isGlobal() ? resolved.getUrl() : getHomePage(site);
        if (TextUtils.isEmpty(url)) return false;
        String identity = resolved.identity(site.getKey());
        boolean reload = requiresPageReload(force, bridgeReady, url, homePage, identity, homeIdentity);
        if (reload) {
            bridgeReady = false;
            sdkReady = false;
            beginDocument(site, resolved);
        } else {
            this.site = site;
            this.target = resolved;
        }
        if (isWebHomeFullscreen()) listener.applyDefaultChrome(site);
        else listener.setChrome(normalChrome());
        try {
            ControlManager.get().startServer();
        } catch (Throwable ignored) {
        }
        configureBridge(resolved);
        Map<String, String> headers = resolved.isGlobal() ? Collections.emptyMap() : site.getHeader();
        this.pageHeaders = headers == null ? Collections.emptyMap() : headers;
        rawAdapter = resolved.isRemoteGlobal() ? null : WebHomeRawAdapter.create(url, pageHeaders);
        if (reload) {
            lastViewportKey = "";
            homePage = url;
            homeIdentity = identity;
            loadUrl(force ? reloadUrl(homePage) : homePage);
        }
        show();
        return true;
    }

    public void reload() {
        bridgeReady = false;
        sdkReady = false;
        generation++;
        detailVod = null;
        if (TextUtils.isEmpty(homePage)) {
            webView.reload();
        } else {
            webView.clearCache(false);
            loadUrl(reloadUrl(homePage));
        }
    }

    private void loadUrl(String url) {
        Map<String, String> headers = pageHeaders;
        String userAgent = header(headers, HttpHeaders.USER_AGENT);
        if (!TextUtils.isEmpty(userAgent)) webView.getSettings().setUserAgentString(userAgent);
        else if (!TextUtils.isEmpty(defaultUserAgent)) webView.getSettings().setUserAgentString(defaultUserAgent);
        Map<String, String> requestHeaders = requestHeaders(url, headers);
        lastPageUrl = url;
        int token = ++loadToken;
        SpiderDebug.log("webhome-webview", "load url=%s ua=%s headers=%s", safeLogUrl(url), !TextUtils.isEmpty(userAgent), requestHeaders.keySet());
        if (requestHeaders.isEmpty()) webView.loadUrl(url);
        else webView.loadUrl(url, requestHeaders);
        webView.postDelayed(() -> handleLoadTimeout(token, url), LOAD_TIMEOUT_MS);
    }

    private void handleLoadTimeout(int token, String url) {
        if (token != loadToken || !isVisible() || activity.isFinishing() || activity.isDestroyed()) return;
        SpiderDebug.log("webhome-webview", "load timeout url=%s current=%s recoveries=%s",
                safeLogUrl(url), safeLogUrl(webView.getUrl()), loadTimeoutRecoveries);
        // B：没有 WebView 重建（WebView 归 BrowserActivity 所有）也没有 manifest 回滚；
        // 第一次超时重载一次，仍超时则报 onWebError。
        if (TextUtils.isEmpty(homePage) || loadTimeoutRecoveries++ > 0) {
            listener.onWebError();
            return;
        }
        String targetUrl = !TextUtils.isEmpty(lastPageUrl) && !isEmptyDocumentUrl(lastPageUrl) ? lastPageUrl : homePage;
        listener.onWebLoading();
        loadUrl(reloadUrl(targetUrl, true));
    }

    private Map<String, String> requestHeaders(String url, Map<String, String> headers) {
        if (headers == null || headers.isEmpty()) return Collections.emptyMap();
        Map<String, String> result = new HashMap<>();
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            if (TextUtils.isEmpty(key) || value == null) continue;
            if (HttpHeaders.USER_AGENT.equalsIgnoreCase(key)) continue;
            if (HttpHeaders.COOKIE.equalsIgnoreCase(key)) {
                cookieManager.setCookie(url, value);
                continue;
            }
            result.put(key, value);
        }
        return result;
    }

    private static String header(Map<String, String> headers, String name) {
        if (headers == null || headers.isEmpty()) return "";
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (name.equalsIgnoreCase(entry.getKey())) return entry.getValue();
        }
        return "";
    }

    public void evaluate(String script, ValueCallback<String> callback) {
        webView.post(() -> webView.evaluateJavascript(script, callback));
    }

    public void dispatchDebugConsole(String level, String message) {
        if (!debugTools) return;
        String text = (TextUtils.isEmpty(level) ? "log" : level).toUpperCase(Locale.ROOT) + " " + (message == null ? "" : message);
        FmCompat.post(() -> listener.onWebConsole(text));
    }

    public void dispatchDebugNetwork(String type, String method, String url, int status, long durationMs, String detail) {
        if (!debugTools) return;
        FmCompat.post(() -> listener.onWebNetwork(type, method, url, status, durationMs, detail));
    }

    public void show() {
        active = this;
        webView.setVisibility(View.VISIBLE);
        focusWebView("show");
    }

    public void hide() {
        webView.setVisibility(View.GONE);
    }

    public void setTopMargin(int margin) {
        ViewGroup.LayoutParams layoutParams = webView.getLayoutParams();
        if (!(layoutParams instanceof ViewGroup.MarginLayoutParams params) || params.topMargin == margin) return;
        params.topMargin = margin;
        webView.setLayoutParams(params);
    }

    public boolean isVisible() {
        return webView.getVisibility() == View.VISIBLE;
    }

    public boolean isReady() {
        return bridgeReady && !destroyed;
    }

    public boolean dispatchFocusedClick() {
        WebView current = webView;
        if (destroyed || paused || !bridgeReady || current == null || !isVisible()) return false;
        current.evaluateJavascript("""
                (function() {
                  var node=document.activeElement;
                  if(!node||node===document.body||node===document.documentElement)return false;
                  if(typeof node.click==='function'){
                    node.click();
                    return true;
                  }
                  var event=new MouseEvent('click',{bubbles:true,cancelable:true,view:window,button:0});
                  node.dispatchEvent(event);
                  return true;
                })();
                """, null);
        return true;
    }

    public boolean dispatchFocusedLongPress() {
        WebView current = webView;
        if (destroyed || paused || !bridgeReady || current == null || !isVisible()) return false;
        current.evaluateJavascript("""
                (function() {
                  var node=document.activeElement;
                  if(!node||node===document.body||node===document.documentElement)return false;
                  try{
                    var event=new MouseEvent('contextmenu',{bubbles:true,cancelable:true,view:window,button:2});
                    node.dispatchEvent(event);
                    return event.defaultPrevented;
                  }catch(error){
                    var fallback=document.createEvent('Event');
                    fallback.initEvent('contextmenu',true,true);
                    node.dispatchEvent(fallback);
                    return fallback.defaultPrevented;
                  }
                })();
                """, null);
        return true;
    }

    public boolean handleBack() {
        if (!isVisible()) return false;
        if (!webView.canGoBack()) return false;
        String current = webView.getUrl();
        if (samePage(current, homePage)) {
            SpiderDebug.log("webhome-webview", "back home boundary current=%s", safeLogUrl(current));
            return false;
        }
        String previous = previousHistoryUrl();
        if (!sameSite(current, previous)) {
            SpiderDebug.log("webhome-webview", "back boundary current=%s previous=%s", safeLogUrl(current), safeLogUrl(previous));
            return false;
        }
        webView.goBack();
        return true;
    }

    private String previousHistoryUrl() {
        try {
            WebBackForwardList list = webView.copyBackForwardList();
            int index = list.getCurrentIndex() - 1;
            WebHistoryItem item = index >= 0 ? list.getItemAtIndex(index) : null;
            return item == null ? "" : item.getUrl();
        } catch (Throwable e) {
            SpiderDebug.log("webhome-webview", "back history unavailable error=%s", e.getMessage());
            return "";
        }
    }

    private boolean sameSite(String current, String target) {
        if (TextUtils.isEmpty(current) || TextUtils.isEmpty(target)) return false;
        Uri currentUri = Uri.parse(current);
        Uri targetUri = Uri.parse(target);
        String currentScheme = scheme(currentUri);
        String targetScheme = scheme(targetUri);
        String currentHost = host(currentUri);
        String targetHost = host(targetUri);
        if (currentHost.isEmpty() || targetHost.isEmpty()) return current.equals(target);
        return currentScheme.equals(targetScheme) && currentHost.equals(targetHost) && port(currentUri) == port(targetUri);
    }

    private boolean samePage(String current, String target) {
        if (!sameSite(current, target)) return false;
        Uri currentUri = Uri.parse(current);
        Uri targetUri = Uri.parse(target);
        return path(currentUri).equals(path(targetUri))
                && cleanQuery(currentUri).equals(cleanQuery(targetUri))
                && fragment(currentUri).equals(fragment(targetUri));
    }

    private static String scheme(Uri uri) {
        String scheme = uri.getScheme();
        return scheme == null ? "" : scheme.toLowerCase(Locale.ROOT);
    }

    private static String host(Uri uri) {
        String host = uri.getHost();
        return host == null ? "" : host.toLowerCase(Locale.ROOT);
    }

    private String path(Uri uri) {
        String path = uri.getEncodedPath();
        return TextUtils.isEmpty(path) ? "/" : path;
    }

    private String fragment(Uri uri) {
        String fragment = uri.getEncodedFragment();
        return fragment == null ? "" : fragment;
    }

    private String cleanQuery(Uri uri) {
        String query = uri.getEncodedQuery();
        if (TextUtils.isEmpty(query)) return "";
        StringBuilder result = new StringBuilder();
        for (String part : query.split("&")) {
            int index = part.indexOf('=');
            String name = index >= 0 ? part.substring(0, index) : part;
            if ("_fm_reload".equals(name) || "_fm_restore".equals(name)) continue;
            if (result.length() > 0) result.append('&');
            result.append(part);
        }
        return result.toString();
    }

    private int port(Uri uri) {
        int port = uri.getPort();
        if (port >= 0) return port;
        String scheme = scheme(uri);
        if ("http".equals(scheme)) return 80;
        if ("https".equals(scheme)) return 443;
        return -1;
    }

    private static boolean isWebHomeFullscreen() {
        try {
            Boolean value = KV.get(HawkConfig.WEBHOME_FULLSCREEN, false);
            return value != null && value;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public void setToolbar(boolean visible) {
        if (!isWebHomeFullscreen()) {
            listener.setChrome(normalChrome());
            return;
        }
        listener.setToolbar(visible);
    }

    public void setChrome(JsonObject payload) {
        if (!isWebHomeFullscreen()) {
            listener.setChrome(normalChrome());
            return;
        }
        listener.setChrome(payload);
    }

    public void restoreChrome() {
        if (!isWebHomeFullscreen()) {
            listener.setChrome(normalChrome());
            return;
        }
        listener.restoreChrome();
    }

    private JsonObject normalChrome() {
        JsonObject object = new JsonObject();
        object.addProperty("mode", WebHomeChrome.NORMAL);
        return object;
    }

    public String getViewportJson() {
        return viewport.json(density, webView.getWidth(), webView.getHeight());
    }

    public void setViewport(WebHomeViewport viewport) {
        this.viewport = viewport == null ? WebHomeViewport.EMPTY : viewport;
        injectViewport();
    }

    public void openVod() {
        listener.openVod();
    }

    public void openSite() {
        listener.openSite();
    }

    public void openSetting() {
        listener.openSetting();
    }

    public void onResume() {
        paused = false;
        if (isVisible()) active = this;
        synchronized (this) {
            inlineEvaluationCount = 0;
        }
        webView.onResume();
        recoverAfterResume();
    }

    public void onPause() {
        paused = true;
        pauseAt = System.currentTimeMillis();
        dispatchLifecycle("fmpause", "{time:" + pauseAt + "}");
        webView.onPause();
    }

    public boolean beginInlineEvaluation() {
        synchronized (this) {
            if (!paused) return false;
            inlineEvaluationCount++;
            if (inlineEvaluationCount > 1) return true;
        }
        FmCompat.post(() -> {
            if (!paused) return;
            SpiderDebug.log("webhome-inline", "resume WebView for inline evaluation url=%s", safeLogUrl(webView.getUrl()));
            webView.onResume();
        });
        return true;
    }

    public void endInlineEvaluation(boolean active) {
        if (!active) return;
        boolean pause;
        synchronized (this) {
            if (inlineEvaluationCount > 0) inlineEvaluationCount--;
            pause = paused && inlineEvaluationCount == 0;
        }
        if (!pause) return;
        FmCompat.post(() -> {
            if (!paused) return;
            SpiderDebug.log("webhome-inline", "pause WebView after inline evaluation url=%s", safeLogUrl(webView.getUrl()));
            pausePageMedia();
            webView.onPause();
        });
    }

    private void pausePageMedia() {
        try {
            webView.evaluateJavascript(PAUSE_PAGE_MEDIA_SCRIPT, null);
        } catch (Throwable e) {
            SpiderDebug.log("webhome-inline", "pause page media failed: %s", e.getMessage());
        }
    }

    /** B：直接 FmCompat.post(launch)，不做播放服务准备、不暂停页面媒体。 */
    public void prepareNativePlayback(Runnable launch) {
        if (launch == null || destroyed) return;
        FmCompat.post(launch);
    }

    /**
     * B：只解注册 fongmiBridge 并清理自身状态。WebView 归 BrowserActivity 所有，
     * 这里不调 webView.destroy()（原鱼壳版会 destroy，AVBox 侧由 BrowserActivity 负责）。
     */
    public void destroy() {
        if (destroyed) return;
        destroyed = true;
        bridgeReady = false;
        sdkReady = false;
        generation++;
        detailVod = null;
        rawAdapter = null;
        bridge = null;
        try {
            webView.stopLoading();
        } catch (Throwable ignored) {
        }
        try {
            webView.removeJavascriptInterface(BRIDGE);
        } catch (Throwable ignored) {
        }
        if (debugTools) WebView.setWebContentsDebuggingEnabled(false);
        if (active == this) active = null;
    }

    private void recoverAfterResume() {
        if (!isVisible()) return;
        if (recoverEmptyDocument()) return;
        webView.setBackgroundColor(Color.TRANSPARENT);
        focusWebView("resume");
        webView.requestLayout();
        webView.invalidate();
        webView.postInvalidateOnAnimation();
        nudgeCompositor();
        dispatchResume(0);
        dispatchResume(80);
        dispatchResume(260);
    }

    private boolean recoverEmptyDocument() {
        String current = webView.getUrl();
        if (!isEmptyDocumentUrl(current) || TextUtils.isEmpty(homePage)) return false;
        String targetUrl = !TextUtils.isEmpty(lastPageUrl) && !isEmptyDocumentUrl(lastPageUrl) ? lastPageUrl : homePage;
        SpiderDebug.log("webhome-webview", "restore reload reason=empty-url current=%s target=%s", safeLogUrl(current), safeLogUrl(targetUrl));
        bridgeReady = false;
        sdkReady = false;
        generation++;
        listener.onWebLoading();
        lastViewportKey = "";
        loadUrl(reloadUrl(targetUrl, true));
        return true;
    }

    private boolean isEmptyDocumentUrl(String url) {
        return TextUtils.isEmpty(url) || "about:blank".equalsIgnoreCase(url);
    }

    private void dispatchResume(long delay) {
        webView.postDelayed(() -> {
            injectViewport();
            long now = System.currentTimeMillis();
            long pausedMs = pauseAt > 0 ? Math.max(0, now - pauseAt) : 0;
            dispatchLifecycle("fmresume", "{time:" + now + ",pausedMs:" + pausedMs + "}");
        }, delay);
    }

    private void nudgeCompositor() {
        webView.setAlpha(0.99f);
        webView.postDelayed(() -> {
            webView.setAlpha(1f);
            webView.invalidate();
            webView.postInvalidateOnAnimation();
        }, 50);
    }

    public boolean dispatchKeyEvent(KeyEvent event) {
        if (!isVisible() || !FmCompat.isLeanback(activity) || !isRemoteKey(event)) return false;
        long start = System.currentTimeMillis();
        long gap = lastKeyAt > 0 ? start - lastKeyAt : -1;
        lastKeyAt = start;
        focusWebView("key");
        boolean handled = webView.dispatchKeyEvent(event);
        long cost = System.currentTimeMillis() - start;
        if (cost >= SLOW_KEY_MS || (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() > 0 && cost >= 12)) {
            SpiderDebug.log("webhome-key", "slow action=%s key=%s repeat=%s handled=%s cost=%sms gap=%sms focus=%s url=%s",
                    event.getAction(), event.getKeyCode(), event.getRepeatCount(), handled, cost, gap, webView.hasFocus(), safeLogUrl(webView.getUrl()));
        }
        return handled;
    }

    public boolean requestFocus(String reason) {
        return focusWebView(reason);
    }

    private boolean isRemoteKey(KeyEvent event) {
        int code = event.getKeyCode();
        return code == KeyEvent.KEYCODE_DPAD_UP
                || code == KeyEvent.KEYCODE_DPAD_DOWN
                || code == KeyEvent.KEYCODE_DPAD_LEFT
                || code == KeyEvent.KEYCODE_DPAD_RIGHT
                || code == KeyEvent.KEYCODE_DPAD_CENTER
                || code == KeyEvent.KEYCODE_ENTER;
    }

    private boolean focusWebView(String reason) {
        if (webView.hasFocus()) return true;
        boolean ok = webView.requestFocus();
        SpiderDebug.log("webhome-focus", "request reason=%s ok=%s visible=%s width=%s height=%s url=%s", reason, ok, isVisible(), webView.getWidth(), webView.getHeight(), safeLogUrl(webView.getUrl()));
        return ok;
    }

    private void dispatchLifecycle(String event, String detail) {
        String script = "(function(){try{window.dispatchEvent(new CustomEvent('" + event + "',{detail:" + detail + "}));}catch(e){}})();";
        WebView current = webView;
        current.post(() -> {
            if (destroyed || current != webView) return;
            current.evaluateJavascript(script, null);
        });
    }

    private boolean isCurrentPageFinish(WebView view, String url) {
        return !destroyed && view == webView && isCurrentPageFinish(url, view.getUrl());
    }

    static boolean isCurrentPageFinish(String finishedUrl, String currentUrl) {
        return Objects.equals(finishedUrl, currentUrl);
    }

    // ---- WebViewClient / WebChromeClient：BrowserActivity 的现有 client 调下面的公开委托方法 ----

    public WebViewClient client() {
        return new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                HomeWebController.this.onPageStarted(view, url);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                HomeWebController.this.onPageFinished(view, url);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, android.webkit.WebResourceError error) {
                super.onReceivedError(view, request, error);
                if (destroyed || view != webView) return;
                SpiderDebug.log("webhome-webview", "resource error main=%s code=%s url=%s",
                        request.isForMainFrame(), error.getErrorCode(), safeLogUrl(request.getUrl()));
                listener.onWebConsole("ERROR " + error.getErrorCode() + " " + error.getDescription() + " " + safeLogUrl(request.getUrl()));
                if (request.isForMainFrame()) {
                    handleMainFrameFailure("WEB_RESOURCE_ERROR", error.getErrorCode(), error.getDescription());
                }
            }

            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse errorResponse) {
                super.onReceivedHttpError(view, request, errorResponse);
                if (destroyed || view != webView) return;
                int status = errorResponse.getStatusCode();
                String reason = errorResponse.getReasonPhrase();
                SpiderDebug.log("webhome-webview", "http error main=%s code=%s url=%s",
                        request.isForMainFrame(), status, safeLogUrl(request.getUrl()));
                listener.onWebConsole("HTTP " + status + " " + reason + " " + safeLogUrl(request.getUrl()));
                if (request.isForMainFrame()) {
                    handleMainFrameFailure("HTTP_ERROR", status, "HTTP " + status + " " + reason);
                }
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (destroyed || view != webView) return true;
                return HomeWebController.this.shouldOverrideUrlLoading(request);
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if (destroyed || view != webView) return blockedNavigation();
                return HomeWebController.this.shouldInterceptRequest(request);
            }

            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                if (destroyed || view != webView) return true;
                SpiderDebug.log("webhome-webview", "render process gone didCrash=%s priority=%s", detail.didCrash(), detail.rendererPriorityAtExit());
                // B：没有 WebView 重建（WebView 归 BrowserActivity 所有）也没有 manifest 回滚；
                // 有首页就重载首页，否则报 onWebError。
                if (!TextUtils.isEmpty(homePage)) {
                    bridgeReady = false;
                    sdkReady = false;
                    generation++;
                    listener.onWebLoading();
                    loadUrl(reloadUrl(homePage, true));
                } else {
                    listener.onWebError();
                }
                return true;
            }
        };
    }

    /** 供 BrowserActivity 的现有 WebViewClient 委托：GitHub raw 改写与资源代理走 WebHomeRawAdapter。 */
    public WebResourceResponse shouldInterceptRequest(WebResourceRequest request) {
        if (destroyed || webView == null) return blockedNavigation();
        listener.onWebRequest(request.getMethod(), request.getUrl().toString(), request.isForMainFrame(), request.getRequestHeaders());
        WebHomeTarget currentTarget = target;
        if (currentTarget != null && currentTarget.isRemoteGlobal() && request.isForMainFrame()
                && !currentTarget.allowsMainFrameUrl(request.getUrl().toString())) return blockedNavigation();
        WebResourceResponse raw = rawAdapter == null ? null : rawAdapter.intercept(request);
        return raw;
    }

    /** 供 BrowserActivity 的现有 WebViewClient 委托：新页面开始时重置桥会话。 */
    public void onPageStarted(WebView view, String url) {
        if (destroyed || view != webView) return;
        WebHomeTarget currentTarget = target;
        if (currentTarget != null && currentTarget.isRemoteGlobal() && !currentTarget.allowsMainFrameUrl(url)) {
            SpiderDebug.log("webhome-security", "blocked remote theme navigation url=%s origin=%s", safeLogUrl(url), currentTarget.getOriginRule());
            view.stopLoading();
            return;
        }
        bridgeReady = false;
        sdkReady = false;
        generation++;
        listener.onWebRequest("PAGE", safeLogUrl(url), true);
        lastPageUrl = url;
        lastViewportKey = "";
        listener.onWebLoading();
    }

    /** 供 BrowserActivity 的现有 WebViewClient 委托：注入 SDK 并报 onWebReady。 */
    public void onPageFinished(WebView view, String url) {
        if (!isCurrentPageFinish(view, url)) return;
        WebHomeTarget currentTarget = target;
        if (currentTarget == null) return;
        if (currentTarget.isRemoteGlobal() && !currentTarget.allowsMainFrameUrl(url)) return;
        loadToken++;
        loadTimeoutRecoveries = 0;
        lastPageUrl = url;
        injectSdk();
        focusWebView("page-finished");
        listener.onWebReady();
    }

    /** 供 BrowserActivity 的现有 WebViewClient 委托：远程全局主题只允许同源主框导航。 */
    public boolean shouldOverrideUrlLoading(WebResourceRequest request) {
        if (destroyed) return true;
        WebHomeTarget currentTarget = target;
        boolean blocked = currentTarget != null && currentTarget.isRemoteGlobal()
                && !currentTarget.allowsMainFrameUrl(request.getUrl().toString());
        if (blocked) SpiderDebug.log("webhome-security", "blocked remote theme navigation url=%s origin=%s",
                safeLogUrl(request.getUrl()), currentTarget.getOriginRule());
        return blocked;
    }

    public WebChromeClient chrome() {
        return new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage message) {
                return HomeWebController.this.onConsoleMessage(message);
            }
        };
    }

    /** 供 BrowserActivity 的现有 WebChromeClient 委托：console 转 dispatchDebugConsole。 */
    public boolean onConsoleMessage(ConsoleMessage message) {
        if (message != null) {
            String level = message.messageLevel() == null ? "log" : message.messageLevel().name();
            String line = String.format(Locale.ROOT, "%s %s:%s %s", message.messageLevel(),
                    safeLogUrl(message.sourceId()), message.lineNumber(), message.message());
            dispatchDebugConsole(level, line);
        }
        return false;
    }

    private void handleMainFrameFailure(String reason, int code, CharSequence message) {
        SpiderDebug.log("webhome-webview", "main frame failure reason=%s code=%s url=%s", reason, code, safeLogUrl(webView.getUrl()));
        loadToken++;
        bridgeReady = false;
        sdkReady = false;
        generation++;
        detailVod = null;
        homePage = null;
        homeIdentity = null;
        pageHeaders = Collections.emptyMap();
        rawAdapter = null;
        if (!TextUtils.isEmpty(message)) Notify.show(message.toString());
        listener.onWebError();
    }

    private void injectSdk() {
        WebView current = webView;
        WebHomeTarget currentTarget = target;
        int currentGeneration = generation;
        if (destroyed || current == null || currentTarget == null) return;
        injectViewport();
        bridgeReady = true;
        current.evaluateJavascript(getSdk(), value -> {
            if (destroyed || current != webView || currentGeneration != generation || target != currentTarget) return;
            sdkReady = true;
        });
    }

    /** B：运行时诊断类已删；只做空值保护 + 截断，不做脱敏以外的处理。 */
    static String safeLogUrl(Object value) {
        return safeLogUrl(value == null ? "" : String.valueOf(value));
    }

    public static String safeLogUrl(String value) {
        if (value == null) return "";
        return value.length() > 512 ? value.substring(0, 512) : value;
    }

    private WebResourceResponse blockedNavigation() {
        byte[] body = "Cross-origin navigation is not allowed for remote themes."
                .getBytes(StandardCharsets.UTF_8);
        return new WebResourceResponse("text/plain", "utf-8", 403, "Forbidden",
                Collections.singletonMap(HttpHeaders.CACHE_CONTROL, "no-store"), new ByteArrayInputStream(body));
    }

    private void injectViewport() {
        if (webView.getWidth() <= 0 || webView.getHeight() <= 0) return;
        String key = viewport.key(density, webView.getWidth(), webView.getHeight());
        if (key.equals(lastViewportKey)) return;
        lastViewportKey = key;
        String script = viewport.script(density, webView.getWidth(), webView.getHeight());
        webView.post(() -> webView.evaluateJavascript(script, null));
    }

    private String reloadUrl(String url) {
        return reloadUrl(url, false);
    }

    private String reloadUrl(String url, boolean restore) {
        try {
            Uri.Builder builder = Uri.parse(url).buildUpon().appendQueryParameter("_fm_reload", String.valueOf(System.currentTimeMillis()));
            if (restore) builder.appendQueryParameter("_fm_restore", "1");
            return builder.build().toString();
        } catch (Throwable e) {
            return url + (url.contains("?") ? "&" : "?") + "_fm_reload=" + System.currentTimeMillis() + (restore ? "&_fm_restore=1" : "");
        }
    }

    private String getHomePage(SourceBean site) {
        String url = site.getHomePageUrl();
        if (TextUtils.isEmpty(url)) return "";
        url = url.trim();
        try {
            java.net.URI uri = java.net.URI.create(url);
            if (uri.getScheme() == null || uri.getScheme().isEmpty()) {
                String base = KV.get(HawkConfig.API_URL, "");
                if (!TextUtils.isEmpty(base)) url = java.net.URI.create(base).resolve(uri).toString();
            }
        } catch (Throwable ignored) {
        }
        return url;
    }

    private String getSdk() {
        return String.format(Locale.ROOT, """
                (function(){
                  if(window.fm&&window.fongmi){window.dispatchEvent(new CustomEvent('fmsdk'));return;}
                  if(document&&document.documentElement)document.documentElement.classList.add('fm-native');
                  window.fongmiClient={mode:'%s',isLeanback:%s};
                  const callbacks={};
                  let seq=0;
                  function invoke(method,payload){
                    return new Promise((resolve,reject)=>{
                      const id='fm_'+Date.now()+'_'+(++seq);
                      callbacks[id]={resolve,reject};
                      fongmiBridge.invoke(id,method,JSON.stringify(payload||{}));
                    });
                  }
                  function hydrate(data){
                    if(!data||!data.__fmResultId)return data;
                    const resultId=data.__fmResultId;
                    const length=fongmiBridge.resultLength(resultId);
                    let text='';
                    for(let start=0;start<length;start+=60000)text+=fongmiBridge.resultChunk(resultId,start);
                    fongmiBridge.clearResult(resultId);
                    return JSON.parse(text);
                  }
                  window.fongmiNative={
                    resolve:(id,data)=>{ if(callbacks[id]){ callbacks[id].resolve(hydrate(data)); delete callbacks[id]; } },
                    reject:(id,message,code)=>{ if(callbacks[id]){ const error=new Error(message||''); if(code)error.code=code; callbacks[id].reject(error); delete callbacks[id]; } }
                  };
                  if(!window.__fmUrlHook&&window.history){
                    window.__fmUrlHook=true;
                    const emit=()=>window.dispatchEvent(new CustomEvent('fmurlchange',{detail:{url:location.href}}));
                    const rawPush=history.pushState;
                    const rawReplace=history.replaceState;
                    history.pushState=function(){const r=rawPush.apply(this,arguments);emit();return r;};
                    history.replaceState=function(){const r=rawReplace.apply(this,arguments);emit();return r;};
                    window.addEventListener('popstate',emit);
                  }
                  const player={
                    playUrl:(url,title,options)=>invoke('player.playUrl',Object.assign({},options||{},{url,title})),
                    playVod:(siteKey,vodId,title,pic,options)=>invoke('player.playVod',Object.assign({},options||{},{siteKey,vodId,title,pic})),
                    playVodInline:(payload)=>invoke('player.playVodInline',payload||{}),
                    preloadArtwork:(pic,wallPic)=>invoke('player.preloadArtwork',{pic,wallPic}),
                    control:(action)=>invoke('player.control',{action}),
                    status:()=>invoke('player.status',{})
                  };
                  const net={
                    request:(url,options)=>invoke('net.request',Object.assign({},options||{},{url})),
                    resourceUrl:(url,options)=>fongmiBridge.resourceUrl(url,JSON.stringify(options||{}))
                  };
                  const vod={
                    home:(options)=>invoke('vod.home',options||{}),
                    category:(typeId,page,options)=>invoke('vod.category',Object.assign({},options||{},{typeId,page:page||1})),
                    detail:(options)=>invoke('vod.detail',options||{})
                  };
                  const favorite={
                    status:(options)=>invoke('favorite.status',options||{}),
                    set:(value,options)=>invoke('favorite.set',Object.assign({},options||{},{favorite:value}))
                  };
                  const detailHistory={item:(options)=>invoke('history.item',options||{})};
                  const person={open:(personRef)=>invoke('person.open',{personRef})};
                  const image={
                    preview:(imageRef)=>invoke('image.preview',{imageRef}),
                    save:(imageRef)=>invoke('image.save',{imageRef})
                  };
                  const recommendation={
                    open:(recommendationRef)=>invoke('recommendation.open',{recommendationRef}),
                    info:(recommendationRef)=>invoke('recommendation.info',{recommendationRef}),
                    feedback:(recommendationRef,action)=>invoke('recommendation.feedback',{recommendationRef,action})
                  };
                  const external={open:(linkRef)=>invoke('external.open',{linkRef})};
                  const episode={info:(episodeRef)=>invoke('episode.info',{episodeRef})};
                  const cache={
                    get:(key,rule)=>invoke('cache.get',{key,rule}),
                    set:(key,value,rule)=>invoke('cache.set',{key,value,rule}),
                    del:(key,rule)=>invoke('cache.del',{key,rule})
                  };
                  const pan={
                    check:(items)=>invoke('pan.check',{items}),
                    play:(payload)=>invoke('pan.play',payload||{})
                  };
                  const ext={
                    info:()=>invoke('ext.info',{}),
                    log:(message,data)=>invoke('ext.log',{message,data}),
                    toast:(message)=>invoke('ext.toast',{message})
                  };
                  const ui={
                    setToolbar:(visible)=>invoke('ui.setToolbar',{visible:visible!==false}),
                    setChrome:(options)=>invoke('ui.setChrome',options||{}),
                    restoreChrome:()=>invoke('ui.restoreChrome',{}),
                    getViewport:()=>invoke('ui.getViewport',{})
                  };
                  window.fongmi={invoke,player,net,vod,cache,
                    theme:{info:()=>invoke('theme.info',{})},
                    favorite,
                    history:detailHistory,
                    person,
                    image,
                    recommendation,
                    external,
                    episode,
                    app:{
                      search:(keyword,options)=>invoke('app.search',Object.assign({},options||{},{keyword})),
                      openVod:()=>invoke('app.openVod',{}),
                      openSite:()=>invoke('app.openSite',{}),
                      openLive:()=>invoke('app.openLive',{}),
                      openKeep:()=>invoke('app.openKeep',{}),
                      openSetting:()=>invoke('app.openSetting',{}),
                      history:()=>invoke('app.history',{})
                    },
                    pan,
                    ext,
                    device:{info:()=>invoke('device.info',{})},
                    site:{info:()=>invoke('site.info',{})},
                    config:{info:()=>invoke('config.info',{})},
                    ui,
                    navigation:{
                      back:()=>invoke('navigation.back',{}),
                      reload:()=>invoke('navigation.reload',{}),
                      openDetail:(options)=>invoke('navigation.openDetail',options||{}),
                      openNativeDetail:(options)=>invoke('navigation.openNativeDetail',options||{})
                    }
                  };
                  window.fm={
                    req:net.request,
                    res:net.resourceUrl,
                    play:player.playUrl,
                    vod:player.playVod,
                    vodHome:vod.home,
                    vodCategory:vod.category,
                    vodDetail:vod.detail,
                    vodInline:player.playVodInline,
                    preloadArtwork:player.preloadArtwork,
                    ctrl:player.control,
                    stat:player.status,
                    search:window.fongmi.app.search,
                    openVod:window.fongmi.app.openVod,
                    openSite:window.fongmi.app.openSite,
                    openLive:window.fongmi.app.openLive,
                    openKeep:window.fongmi.app.openKeep,
                    openSetting:window.fongmi.app.openSetting,
                    history:window.fongmi.app.history,
                    themeInfo:window.fongmi.theme.info,
                    openDetail:window.fongmi.navigation.openDetail,
                    openNativeDetail:window.fongmi.navigation.openNativeDetail,
                    favoriteStatus:favorite.status,
                    favoriteSet:favorite.set,
                    detailHistory:detailHistory.item,
                    person,
                    image,
                    recommendation,
                    external,
                    episode,
                    pan,
                    check:window.fongmi.pan.check,
                    cache,
                    ext,
                    ui,
                    device:window.fongmi.device.info,
                    site:window.fongmi.site.info,
                    config:window.fongmi.config.info,
                    back:window.fongmi.navigation.back,
                    reload:window.fongmi.navigation.reload
                  };
                  window.dispatchEvent(new CustomEvent('fmsdk'));
                })();
                """, FmCompat.FLAVOR_MODE, FmCompat.isLeanback(activity));
    }

    public interface Listener {

        void onWebLoading();

        void onWebReady();

        void onWebError();

        default void setToolbar(boolean visible) {
        }

        default void applyDefaultChrome(SourceBean site) {
        }

        default void setChrome(JsonObject payload) {
        }

        default void restoreChrome() {
        }

        default WebHomeViewport getViewport() {
            return WebHomeViewport.EMPTY;
        }

        default void openVod() {
        }

        default void openSite() {
        }

        default void openSetting() {
        }

        default void onWebConsole(String line) {
        }

        default void onDetailVodLoaded(VodInfo vod) {
        }

        default void onWebRequest(String method, String url, boolean mainFrame) {
        }

        default void onWebRequest(String method, String url, boolean mainFrame, Map<String, String> headers) {
            onWebRequest(method, url, mainFrame);
        }

        default void onWebNetwork(String type, String method, String url, int status, long durationMs, String detail) {
        }
    }
}
