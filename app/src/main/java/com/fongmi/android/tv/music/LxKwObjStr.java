package com.fongmi.android.tv.music;

/**
 * 酷我 stype 接口的 objStr 格式转 JSON（升级版66 第 5 条）：search.kuwo.cn 的
 * artist2music/albuminfo/ft=album 路不认 rformat=json，返回的是单引号伪 JSON
 * （{'key':'value',...}）。洛雪 kw/util.js 的 objStr2JSON 用正则把「结构位置上的
 * 单引号」换成双引号后 JSON.parse——其正则带变长后顾，Java 正则不支持，这里用
 * 等价的手工扫描实现同一判定：一个单引号是结构引号，当且仅当它前一个非空白字符
 * 是 { [ , : 或位于开头（开引号），或它后一个非空白字符是 , } ] : （闭引号/键引号）；
 * 其余单引号（歌名里的撇号等）按字面保留。字符串内的双引号与控制字符在转换时补转义。
 */
public class LxKwObjStr {

    private LxKwObjStr() {
    }

    /** objStr 原文 → JSON 原文；形态明显不对（不以 { 开头）时原样返回，交给 JSON 解析去报错。 */
    public static String toJson(String body) {
        if (body == null) return "";
        String trimmed = body.trim();
        if (!trimmed.startsWith("{")) return body;
        StringBuilder out = new StringBuilder(trimmed.length() + 16);
        boolean inString = false;
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c == '\'') {
                if (isStructural(trimmed, i)) {
                    out.append('"');
                    inString = !inString;
                } else {
                    out.append(c);
                }
                continue;
            }
            if (inString) {
                if (c == '"') {
                    out.append("\\\"");
                    continue;
                }
                if (c == '\n') {
                    out.append("\\n");
                    continue;
                }
                if (c == '\r') {
                    out.append("\\r");
                    continue;
                }
                if (c == '\t') {
                    out.append("\\t");
                    continue;
                }
            }
            out.append(c);
        }
        return out.toString();
    }

    private static boolean isStructural(String text, int index) {
        char prev = 0;
        for (int i = index - 1; i >= 0; i--) {
            if (!Character.isWhitespace(text.charAt(i))) {
                prev = text.charAt(i);
                break;
            }
        }
        if (prev == 0 || prev == '{' || prev == '[' || prev == ',' || prev == ':') return true;
        char next = 0;
        for (int i = index + 1; i < text.length(); i++) {
            if (!Character.isWhitespace(text.charAt(i))) {
                next = text.charAt(i);
                break;
            }
        }
        return next == ',' || next == '}' || next == ']' || next == ':';
    }
}
