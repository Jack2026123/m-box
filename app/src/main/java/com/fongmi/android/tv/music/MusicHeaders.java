package com.fongmi.android.tv.music;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 播放地址附带请求头的纯逻辑翻译层（可单测）。
 * 来源：插件 getMediaSource / 洛雪取地址动作返回的 headers 对象与 userAgent 字段。
 * 规则：只原样保留源返回的值，绝不编造；userAgent 字段折成 User-Agent 请求头（已有时不覆盖）；
 * 名字为空、值为空或含非可见 ASCII 字符的条目丢弃（播放器底层对非法请求头值会直接抛异常，
 * 宁可丢一条可疑请求头也不让整首歌播不出）。
 */
public class MusicHeaders {

    private MusicHeaders() {
    }

    /** 从取地址结果 JSON 里提取请求头（headers 对象 + userAgent 字段）。 */
    public static Map<String, String> parse(JsonObject obj) {
        Map<String, String> headers = new LinkedHashMap<>();
        if (obj == null) return headers;
        if (obj.has("headers") && obj.get("headers").isJsonObject()) {
            JsonObject hs = obj.getAsJsonObject("headers");
            for (Map.Entry<String, JsonElement> entry : hs.entrySet()) {
                String name = entry.getKey();
                if (name == null || name.trim().isEmpty()) continue;
                if (!entry.getValue().isJsonPrimitive() || !entry.getValue().getAsJsonPrimitive().isString()) continue;
                String value = entry.getValue().getAsString();
                if (value == null || value.isEmpty() || !isVisibleAscii(value)) continue;
                headers.put(name, value);
            }
        }
        String userAgent = optString(obj, "userAgent");
        if (!userAgent.isEmpty() && isVisibleAscii(userAgent) && !hasIgnoreCase(headers, "User-Agent")) {
            headers.put("User-Agent", userAgent);
        }
        return headers;
    }

    /** 请求头 map → JSON（经 Intent 传给播放页时用）。 */
    public static String toJson(Map<String, String> headers) {
        JsonObject obj = new JsonObject();
        if (headers != null) {
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) obj.addProperty(entry.getKey(), entry.getValue());
            }
        }
        return obj.toString();
    }

    /** JSON → 请求头 map（非法输入返回空表，不抛异常）。 */
    public static Map<String, String> fromJson(String json) {
        Map<String, String> headers = new LinkedHashMap<>();
        if (json == null || json.isEmpty()) return headers;
        try {
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            for (Map.Entry<String, JsonElement> entry : obj.entrySet()) {
                if (entry.getValue().isJsonPrimitive() && entry.getValue().getAsJsonPrimitive().isString()) {
                    headers.put(entry.getKey(), entry.getValue().getAsString());
                }
            }
        } catch (Exception ignored) {
        }
        return headers;
    }

    private static boolean hasIgnoreCase(Map<String, String> headers, String name) {
        for (String key : headers.keySet()) {
            if (key.equalsIgnoreCase(name)) return true;
        }
        return false;
    }

    private static boolean isVisibleAscii(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 0x20 || c > 0x7E) return false;
        }
        return true;
    }

    private static String optString(JsonObject obj, String name) {
        if (obj == null || !obj.has(name) || !obj.get(name).isJsonPrimitive()) return "";
        try {
            return obj.get(name).getAsString();
        } catch (Exception e) {
            return "";
        }
    }
}
