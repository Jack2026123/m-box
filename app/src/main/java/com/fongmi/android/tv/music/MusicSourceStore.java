package com.fongmi.android.tv.music;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;

/**
 * 音乐源配置的纯逻辑层（不碰 Android，可单测）。
 * 序列化格式就是 MusicSource 列表的 JSON；持久化由 MusicSourceSetting 经 Prefers 落盘（参照本地源管理的做法）。
 */
public class MusicSourceStore {

    private static final Type LIST_TYPE = new TypeToken<List<MusicSource>>() {
    }.getType();

    private static final Gson GSON = new GsonBuilder().create();

    private MusicSourceStore() {
    }

    public static String toJson(List<MusicSource> sources) {
        if (sources == null) return "[]";
        return GSON.toJson(sources);
    }

    public static List<MusicSource> fromJson(String json) {
        if (json == null || json.trim().isEmpty()) return new ArrayList<>();
        try {
            List<MusicSource> sources = GSON.fromJson(json, LIST_TYPE);
            if (sources == null) return new ArrayList<>();
            // 升级版75：历史记录缺 origin 字段时就地推导并补上（getOrigin() 缺字段时
            // 已回落推导值，此处写回字段，下次落盘即进 JSON，不再靠推导）。
            for (MusicSource source : sources) {
                if (source != null) source.setOrigin(source.getOrigin());
            }
            return sources;
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    /** 按 id 查找；没有返回 null。 */
    public static MusicSource find(List<MusicSource> sources, String id) {
        if (sources == null || id == null) return null;
        for (MusicSource source : sources) {
            if (id.equals(source.getId())) return source;
        }
        return null;
    }

    /** 新增或替换同 id 的源（订阅刷新/重导同名文件时复用）。 */
    public static List<MusicSource> upsert(List<MusicSource> sources, MusicSource source) {
        List<MusicSource> result = sources == null ? new ArrayList<>() : new ArrayList<>(sources);
        for (int i = 0; i < result.size(); i++) {
            if (result.get(i).getId().equals(source.getId())) {
                boolean wasEnabled = result.get(i).isEnabled();
                source.setEnabled(wasEnabled);
                result.set(i, source);
                return result;
            }
        }
        result.add(source);
        return result;
    }

    public static List<MusicSource> remove(List<MusicSource> sources, String id) {
        List<MusicSource> result = new ArrayList<>();
        if (sources == null) return result;
        for (MusicSource source : sources) {
            if (!id.equals(source.getId())) result.add(source);
        }
        return result;
    }

    /**
     * 已删源排除名单（升级版75，纯逻辑）：删源时把源 id 记进名单，订阅清单拉取与
     * 导入入口凭它拦截“静默恢复”；只有用户在清单里显式重选才移出名单。
     * 键用源 id 全量（musicfree:&lt;url&gt; 或 musicfree:file:…），不用插件名——
     * 订阅里同名不同源会误伤（见 av75_audit_b §1.4.2）。
     */
    public static boolean isRemovedId(List<String> removedIds, String id) {
        if (removedIds == null || id == null || id.isEmpty()) return false;
        return removedIds.contains(id);
    }

    /** 追加已删 id（去重，返回新表；原表不动）。 */
    public static List<String> addRemovedId(List<String> removedIds, String id) {
        List<String> result = removedIds == null ? new ArrayList<>() : new ArrayList<>(removedIds);
        if (id != null && !id.isEmpty() && !result.contains(id)) result.add(id);
        return result;
    }

    /** 移出已删 id（显式恢复时用；返回新表，原表不动）。 */
    public static List<String> removeRemovedId(List<String> removedIds, String id) {
        List<String> result = new ArrayList<>();
        if (removedIds == null) return result;
        for (String item : removedIds) {
            if (!item.equals(id)) result.add(item);
        }
        return result;
    }

    public static List<MusicSource> setEnabled(List<MusicSource> sources, String id, boolean enabled) {
        List<MusicSource> result = new ArrayList<>();
        if (sources == null) return result;
        for (MusicSource source : sources) {
            if (id.equals(source.getId())) source.setEnabled(enabled);
            result.add(source);
        }
        return result;
    }

    public static List<MusicSource> setError(List<MusicSource> sources, String id, String error) {
        List<MusicSource> result = new ArrayList<>();
        if (sources == null) return result;
        for (MusicSource source : sources) {
            if (id.equals(source.getId())) source.setError(error);
            result.add(source);
        }
        return result;
    }

    /** 仅启用的指定格式源（搜索/解析时用）。 */
    public static List<MusicSource> enabledOfKind(List<MusicSource> sources, String kind) {
        List<MusicSource> result = new ArrayList<>();
        if (sources == null) return result;
        for (MusicSource source : sources) {
            if (kind.equals(source.getKind()) && source.isEnabled()) result.add(source);
        }
        return result;
    }

    /** 启用的洛雪源里覆盖指定平台的那些（跨格式回退解析时用）。 */
    public static List<MusicSource> enabledLxCovering(List<MusicSource> sources, String platformId) {
        List<MusicSource> result = new ArrayList<>();
        if (sources == null || platformId == null) return result;
        for (MusicSource source : sources) {
            if (source.isLx() && source.isEnabled() && source.coversPlatform(platformId)) result.add(source);
        }
        return result;
    }

    /**
     * 启用的全部洛雪源（去门槛版回退用，见升级版45）：声明覆盖该平台的排前面，
     * 其余启用的洛雪源排后面——不再以就绪信号或取地址处理识别为参与前提，
     * 启用的源都参与取地址，成败由脚本自身决定，单个失败只跳过该源。
     */
    public static List<MusicSource> enabledLx(List<MusicSource> sources, String platformId) {
        List<MusicSource> covering = new ArrayList<>();
        List<MusicSource> rest = new ArrayList<>();
        if (sources == null) return covering;
        for (MusicSource source : sources) {
            if (!source.isLx() || !source.isEnabled()) continue;
            if (source.coversPlatform(platformId)) covering.add(source);
            else rest.add(source);
        }
        covering.addAll(rest);
        return covering;
    }
}
