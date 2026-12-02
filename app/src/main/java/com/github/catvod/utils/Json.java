package com.github.catvod.utils;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.HashMap;
import java.util.Map;

public class Json {

    public static Map<String, String> toMap(JsonElement json) {
        Map<String, String> map = new HashMap<>();
        if (json == null || !json.isJsonObject()) return map;
        JsonObject obj = json.getAsJsonObject();
        for (Map.Entry<String, com.google.gson.JsonElement> entry : obj.entrySet()) {
            if (entry.getValue() != null && entry.getValue().isJsonPrimitive()) map.put(entry.getKey(), entry.getValue().getAsString());
        }
        return map;
    }

    // 1.37 WebHome 移植补齐：鱼壳 catvod 的 Json 有这几个方法，AVBox 这边之前没用到所以没写。
    // safeString 取对象里某字段的字符串值，取不到/不是字符串返回 ""。
    public static String safeString(JsonObject obj, String key) {
        try {
            return obj.getAsJsonPrimitive(key).getAsString().trim();
        } catch (Exception e) {
            return "";
        }
    }

    // parse 把 JSON 字符串解析成 JsonElement，解析失败返回 JsonNull，不抛异常。
    public static JsonElement parse(String json) {
        try {
            return JsonParser.parseString(json);
        } catch (Exception e) {
            return JsonNull.INSTANCE;
        }
    }
}
