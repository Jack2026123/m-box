package com.fongmi.android.tv.music;

import java.util.HashMap;
import java.util.Map;

/**
 * he（HTML 实体编解码）的纯 Java 实现，供插件宿主的 he 模块使用。
 * 覆盖插件实际用法：decode（歌名/歌手/歌词里的命名实体与数字实体）与 encode/escape（写回时转义）。
 * 不依赖 Android，可单测。
 */
public class MusicHe {

    private static final Map<String, String> NAMED = new HashMap<>();

    static {
        NAMED.put("amp", "&");
        NAMED.put("lt", "<");
        NAMED.put("gt", ">");
        NAMED.put("quot", "\"");
        NAMED.put("apos", "'");
        NAMED.put("nbsp", "\u00a0");
        NAMED.put("copy", "\u00a9");
        NAMED.put("reg", "\u00ae");
        NAMED.put("trade", "\u2122");
        NAMED.put("hellip", "\u2026");
        NAMED.put("mdash", "\u2014");
        NAMED.put("ndash", "\u2013");
        NAMED.put("lsquo", "\u2018");
        NAMED.put("rsquo", "\u2019");
        NAMED.put("ldquo", "\u201c");
        NAMED.put("rdquo", "\u201d");
        NAMED.put("laquo", "\u00ab");
        NAMED.put("raquo", "\u00bb");
        NAMED.put("times", "\u00d7");
        NAMED.put("divide", "\u00f7");
        NAMED.put("plusmn", "\u00b1");
        NAMED.put("deg", "\u00b0");
        NAMED.put("micro", "\u00b5");
        NAMED.put("para", "\u00b6");
        NAMED.put("middot", "\u00b7");
        NAMED.put("bull", "\u2022");
        NAMED.put("dagger", "\u2020");
        NAMED.put("Dagger", "\u2021");
        NAMED.put("permil", "\u2030");
        NAMED.put("prime", "\u2032");
        NAMED.put("Prime", "\u2033");
        NAMED.put("euro", "\u20ac");
        NAMED.put("pound", "\u00a3");
        NAMED.put("yen", "\u00a5");
        NAMED.put("cent", "\u00a2");
        NAMED.put("curren", "\u00a4");
        NAMED.put("sect", "\u00a7");
        NAMED.put("uml", "\u00a8");
        NAMED.put("ordf", "\u00aa");
        NAMED.put("ordm", "\u00ba");
        NAMED.put("iexcl", "\u00a1");
        NAMED.put("iquest", "\u00bf");
        NAMED.put("szlig", "\u00df");
        NAMED.put("agrave", "\u00e0");
        NAMED.put("aacute", "\u00e1");
        NAMED.put("acirc", "\u00e2");
        NAMED.put("atilde", "\u00e3");
        NAMED.put("auml", "\u00e4");
        NAMED.put("aring", "\u00e5");
        NAMED.put("aelig", "\u00e6");
        NAMED.put("ccedil", "\u00e7");
        NAMED.put("egrave", "\u00e8");
        NAMED.put("eacute", "\u00e9");
        NAMED.put("ecirc", "\u00ea");
        NAMED.put("euml", "\u00eb");
        NAMED.put("igrave", "\u00ec");
        NAMED.put("iacute", "\u00ed");
        NAMED.put("icirc", "\u00ee");
        NAMED.put("iuml", "\u00ef");
        NAMED.put("ntilde", "\u00f1");
        NAMED.put("ograve", "\u00f2");
        NAMED.put("oacute", "\u00f3");
        NAMED.put("ocirc", "\u00f4");
        NAMED.put("otilde", "\u00f5");
        NAMED.put("ouml", "\u00f6");
        NAMED.put("oslash", "\u00f8");
        NAMED.put("ugrave", "\u00f9");
        NAMED.put("uacute", "\u00fa");
        NAMED.put("ucirc", "\u00fb");
        NAMED.put("uuml", "\u00fc");
        NAMED.put("yacute", "\u00fd");
        NAMED.put("yuml", "\u00ff");
    }

    private MusicHe() {
    }

    /** 解码 HTML 实体：命名实体（&amp; 等）与数字实体（&#20013; / &#x4e2d;）；未知实体原样保留。 */
    public static String decode(String input) {
        if (input == null || input.isEmpty() || input.indexOf('&') < 0) return input == null ? "" : input;
        StringBuilder out = new StringBuilder(input.length());
        int i = 0;
        while (i < input.length()) {
            char c = input.charAt(i);
            if (c != '&') {
                out.append(c);
                i++;
                continue;
            }
            int semi = input.indexOf(';', i + 1);
            if (semi < 0 || semi - i > 12) {
                out.append(c);
                i++;
                continue;
            }
            String body = input.substring(i + 1, semi);
            String decoded = null;
            if (body.startsWith("#x") || body.startsWith("#X")) {
                try {
                    int cp = Integer.parseInt(body.substring(2), 16);
                    decoded = codePointToString(cp);
                } catch (Exception ignored) {
                }
            } else if (body.startsWith("#")) {
                try {
                    int cp = Integer.parseInt(body.substring(1), 10);
                    decoded = codePointToString(cp);
                } catch (Exception ignored) {
                }
            } else {
                decoded = NAMED.get(body);
            }
            if (decoded != null) {
                out.append(decoded);
                i = semi + 1;
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    /** 编码：& < > " ' 转为命名实体（与 he.encode 默认行为一致的常用子集）。 */
    public static String encode(String input) {
        if (input == null || input.isEmpty()) return input == null ? "" : input;
        StringBuilder out = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            switch (c) {
                case '&':
                    out.append("&amp;");
                    break;
                case '<':
                    out.append("&lt;");
                    break;
                case '>':
                    out.append("&gt;");
                    break;
                case '"':
                    out.append("&quot;");
                    break;
                case '\'':
                    out.append("&#x27;");
                    break;
                default:
                    out.append(c);
            }
        }
        return out.toString();
    }

    /** he.escape 与 encode 同义。 */
    public static String escape(String input) {
        return encode(input);
    }

    private static String codePointToString(int cp) {
        if (cp <= 0 || cp > 0x10FFFF) return null;
        if (cp < 0x10000) return String.valueOf((char) cp);
        return new String(Character.toChars(cp));
    }
}
