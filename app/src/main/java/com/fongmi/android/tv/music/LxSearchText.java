package com.fongmi.android.tv.music;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.List;
import java.util.Locale;

/**
 * 洛雪搜索层的文本/格式小工具（纯逻辑，可单测）：对应洛雪 musicSdk 里的
 * decodeName（he.decode）、sizeFormate、formatSingerName 与 types/_types 的拼装口径。
 */
public class LxSearchText {

    private LxSearchText() {
    }

    /**
     * HTML 实体解码（洛雪用 he.decode 全量版；这里覆盖平台数据里实际出现的命名实体
     * 与十进制/十六进制数字实体，足够歌名/歌手/专辑名用）。
     */
    public static String decodeName(String str) {
        if (str == null || str.isEmpty()) return "";
        if (!str.contains("&")) return str;
        StringBuilder out = new StringBuilder(str.length());
        int i = 0;
        while (i < str.length()) {
            char c = str.charAt(i);
            if (c == '&') {
                int semi = str.indexOf(';', i + 1);
                if (semi > i + 1 && semi - i <= 12) {
                    String entity = str.substring(i + 1, semi);
                    String decoded = decodeEntity(entity);
                    if (decoded != null) {
                        out.append(decoded);
                        i = semi + 1;
                        continue;
                    }
                }
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    private static String decodeEntity(String entity) {
        switch (entity) {
            case "amp":
                return "&";
            case "lt":
                return "<";
            case "gt":
                return ">";
            case "quot":
                return "\"";
            case "apos":
                return "'";
            case "nbsp":
                return " ";
            default:
                break;
        }
        try {
            if (entity.startsWith("#x") || entity.startsWith("#X")) {
                return String.valueOf((char) Integer.parseInt(entity.substring(2), 16));
            }
            if (entity.startsWith("#")) {
                return String.valueOf((char) Integer.parseInt(entity.substring(1)));
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /** 文件大小格式化（洛雪 sizeFormate：1024 进制、两位小数、B/KiB/MiB/GiB/TiB）。 */
    public static String sizeFormat(long size) {
        if (size <= 0) return "0 B";
        String[] units = {"B", "KiB", "MiB", "GiB", "TiB"};
        int number = (int) Math.floor(Math.log(size) / Math.log(1024));
        if (number < 0) number = 0;
        if (number >= units.length) number = units.length - 1;
        double value = size / Math.pow(1024, number);
        return String.format(Locale.US, "%.2f %s", value, units[number]);
    }

    /** 歌手名拼接（洛雪 formatSingerName：名字数组以「、」连接，再过一遍实体解码）。 */
    public static String joinSingers(List<String> names) {
        if (names == null || names.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String name : names) {
            if (name == null || name.isEmpty()) continue;
            if (sb.length() > 0) sb.append("、");
            sb.append(name);
        }
        return decodeName(sb.toString());
    }

    /**
     * 往 extras 里写 types/_types（洛雪统一歌曲结构的音质两件套）：
     * types 是 [{type, size(, hash)}] 数组（保持调用方给的顺序），_types 是 type → {size(, hash)} 映射。
     * sizes 与 hashes 与 types 同序同长，缺位传空串/null。
     */
    public static void putTypes(JsonObject extras, List<String> types, List<String> sizes, List<String> hashes) {
        JsonArray typeArray = new JsonArray();
        JsonObject typeMap = new JsonObject();
        if (types != null) {
            for (int i = 0; i < types.size(); i++) {
                String type = types.get(i);
                String size = sizes != null && i < sizes.size() && sizes.get(i) != null ? sizes.get(i) : "";
                String hash = hashes != null && i < hashes.size() ? hashes.get(i) : null;
                JsonObject entry = new JsonObject();
                entry.addProperty("type", type);
                entry.addProperty("size", size);
                if (hash != null && !hash.isEmpty()) entry.addProperty("hash", hash);
                typeArray.add(entry);
                JsonObject mapEntry = new JsonObject();
                mapEntry.addProperty("size", size);
                if (hash != null && !hash.isEmpty()) mapEntry.addProperty("hash", hash);
                typeMap.add(type, mapEntry);
            }
        }
        extras.add("types", typeArray);
        extras.add("_types", typeMap);
        extras.add("typeUrl", new JsonObject());
    }

    /** 音质档名按等级从高到低排（展示与候选挑选的统一顺序；等级口径见 MusicQuality.rankOf）。 */
    public static List<String> sortQualitiesDesc(List<String> types) {
        List<String> out = new java.util.ArrayList<>();
        if (types != null) out.addAll(types);
        out.sort((a, b) -> Integer.compare(MusicQuality.rankOf(b), MusicQuality.rankOf(a)));
        return out;
    }
}
