package com.github.tvbox.osc.web;

import android.text.TextUtils;

import com.github.tvbox.osc.bean.SourceBean;
import com.github.catvod.utils.Json;
import com.github.tvbox.osc.util.HawkConfig;
import com.github.tvbox.osc.util.KV;
import com.github.catvod.utils.Prefers;
import com.google.gson.JsonObject;

public final class WebHomeChromeStartup {

    private static final String KEY_CONFIG_URL = "web_home_startup_config_url";
    private static final String KEY_HOME_KEY = "web_home_startup_home_key";
    private static final String KEY_CHROME = "web_home_startup_chrome";
    private static final String KEY_USER = "web_home_startup_user_chrome";

    private WebHomeChromeStartup() {
    }

    public static JsonObject restore(String configUrl, String homeKey) {
        if (!KV.get(HawkConfig.WEBHOME_FULLSCREEN, false)) return null;
        if (!matches(configUrl, homeKey)) return null;
        JsonObject object = parse(Prefers.getString(KEY_CHROME));
        String mode = WebHomeChrome.normalize(Json.safeString(object, "mode"), WebHomeChrome.EDGE);
        return WebHomeChrome.hidesNativeChrome(mode) ? object : null;
    }

    public static void remember(String configUrl, String homeKey, SourceBean site) {
        if (!KV.get(HawkConfig.WEBHOME_FULLSCREEN, false)) {
            clear();
            return;
        }
        if (TextUtils.isEmpty(configUrl) || site == null || !site.hasHomePage()) {
            clear();
            return;
        }
        if (matches(configUrl, homeKey) && Prefers.getBoolean(KEY_USER, false)) return;
        save(configUrl, homeKey, chromeFromSite(site), false);
    }

    public static void remember(String configUrl, String homeKey, SourceBean site, JsonObject chrome) {
        if (!KV.get(HawkConfig.WEBHOME_FULLSCREEN, false)) {
            clear();
            return;
        }
        if (TextUtils.isEmpty(configUrl) || site == null || !site.hasHomePage() || chrome == null) return;
        JsonObject object = chrome.deepCopy();
        String mode = WebHomeChrome.normalize(Json.safeString(object, "mode"), WebHomeChrome.EDGE);
        if (!WebHomeChrome.NORMAL.equals(mode) && !WebHomeChrome.EDGE.equals(mode)) return;
        object.addProperty("mode", mode);
        save(configUrl, homeKey, object, true);
    }

    public static JsonObject resolve(String configUrl, String homeKey, SourceBean site) {
        if (!KV.get(HawkConfig.WEBHOME_FULLSCREEN, false)) return normal();
        if (site == null) return new JsonObject();
        if (matches(configUrl, homeKey) && Prefers.getBoolean(KEY_USER, false)) return parse(Prefers.getString(KEY_CHROME));
        return chromeFromSite(site);
    }

    private static JsonObject chromeFromSite(SourceBean site) {
        JsonObject object = parseChromeJson(site.getWebHomeChrome());
        String mode = WebHomeChrome.normalize(site.getChromeMode(), WebHomeChrome.EDGE);
        if (!object.has("mode")) object.addProperty("mode", mode);
        return object;
    }

    private static JsonObject normal() {
        JsonObject object = new JsonObject();
        object.addProperty("mode", WebHomeChrome.NORMAL);
        return object;
    }

    private static void save(String configUrl, String homeKey, JsonObject object, boolean user) {
        if (!object.has("mode")) object.addProperty("mode", WebHomeChrome.EDGE);
        object.remove("startup");
        Prefers.put(KEY_CONFIG_URL, configUrl);
        Prefers.put(KEY_HOME_KEY, homeKey);
        Prefers.put(KEY_CHROME, object.toString());
        Prefers.put(KEY_USER, user);
    }

    private static boolean matches(String configUrl, String homeKey) {
        if (TextUtils.isEmpty(configUrl)) return false;
        if (!TextUtils.equals(Prefers.getString(KEY_CONFIG_URL), configUrl)) return false;
        return TextUtils.equals(Prefers.getString(KEY_HOME_KEY), homeKey);
    }

    private static JsonObject parse(String value) {
        try {
            JsonObject object = FmCompat.gson().fromJson(value, JsonObject.class);
            return object == null ? new JsonObject() : object;
        } catch (Throwable e) {
            return new JsonObject();
        }
    }

    private static void clear() {
        Prefers.remove(KEY_CONFIG_URL);
        Prefers.remove(KEY_HOME_KEY);
        Prefers.remove(KEY_CHROME);
        Prefers.remove(KEY_USER);
    }

    /** 1.37：SourceBean.webHomeChrome 是 JSON 字符串，解析成 JsonObject（失败返回空对象）。 */
    private static JsonObject parseChromeJson(String value) {
        if (value == null || value.trim().isEmpty()) return new JsonObject();
        try {
            JsonObject object = Json.parse(value).getAsJsonObject();
            return object == null ? new JsonObject() : object;
        } catch (Throwable e) {
            return new JsonObject();
        }
    }
}
