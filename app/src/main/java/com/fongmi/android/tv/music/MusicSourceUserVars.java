package com.fongmi.android.tv.music;

import com.github.catvod.utils.Prefers;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * r427：MusicFree 插件「用户变量」存储（cookie/token 等）。
 *
 * 背景：MusicFree 插件通过 env.getUserVariables() 读取用户在宿主里配置的变量
 * （如 QQ 音乐插件需要 qqCookie/qqAuthst 才能取到播放链接；搜索接口不需要登录，
 * 所以「能搜到歌但取不到地址」的典型症状就是本变量为空）。
 *
 * 原实现（fuzi 与昏黄一致）永远返回空 JS 对象，等于该能力完全缺失；此处补齐。
 */
public final class MusicSourceUserVars {

    private static final String PREFIX = "mf_user_vars_";
    private static final Gson GSON = new Gson();

    private MusicSourceUserVars() {
    }

    private static String key(String sourceId) {
        return PREFIX + (sourceId == null ? "" : sourceId);
    }

    /** 读取某源的用户变量（不存在返回空表，不返回 null）。 */
    public static Map<String, String> get(String sourceId) {
        Map<String, String> out = new LinkedHashMap<>();
        if (sourceId == null || sourceId.isEmpty()) return out;
        try {
            String json = Prefers.getString(key(sourceId));
            if (json == null || json.trim().isEmpty()) return out;
            Map<String, String> parsed = GSON.fromJson(json, new TypeToken<LinkedHashMap<String, String>>() {
            }.getType());
            if (parsed != null) out.putAll(parsed);
        } catch (Throwable ignored) {
        }
        return out;
    }

    public static void put(String sourceId, Map<String, String> vars) {
        if (sourceId == null || sourceId.isEmpty()) return;
        try {
            Map<String, String> clean = new LinkedHashMap<>();
            if (vars != null) {
                for (Map.Entry<String, String> entry : vars.entrySet()) {
                    if (entry.getKey() == null || entry.getKey().trim().isEmpty()) continue;
                    if (entry.getValue() == null) continue;
                    clean.put(entry.getKey().trim(), entry.getValue());
                }
            }
            if (clean.isEmpty()) Prefers.remove(key(sourceId));
            else Prefers.put(key(sourceId), GSON.toJson(clean));
        } catch (Throwable ignored) {
        }
    }

    public static boolean has(String sourceId) {
        return !get(sourceId).isEmpty();
    }

    public static void clear(String sourceId) {
        if (sourceId == null || sourceId.isEmpty()) return;
        try {
            Prefers.remove(key(sourceId));
        } catch (Throwable ignored) {
        }
    }
}
