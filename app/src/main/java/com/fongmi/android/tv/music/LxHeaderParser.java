package com.fongmi.android.tv.music;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 洛雪脚本头部注释解析（纯逻辑，可单测）。
 * 头部形如：
 * {@code
 * // @name 野草
 * // @version 1.0.0
 * }
 * 或 /** ... *&#47; 块注释。只读文件开头的注释区，不执行脚本、不改写脚本。
 */
public class LxHeaderParser {

    /** 洛雪脚本头部信息。 */
    public static class Header {
        public String name = "";
        public String version = "";
        public String description = "";
        public String author = "";
        /** 脚本主页（头部无 @homepage 时为空串；官方 currentScriptInfo 总是带该键）。 */
        public String homepage = "";
    }

    private static final Pattern NAME = Pattern.compile("@name\\s+(.+)");
    private static final Pattern VERSION = Pattern.compile("@version\\s+(\\S+)");
    private static final Pattern DESCRIPTION = Pattern.compile("@description\\s+(.+)");
    private static final Pattern AUTHOR = Pattern.compile("@author\\s+(.+)");
    private static final Pattern HOMEPAGE = Pattern.compile("@homepage\\s+(\\S+)");

    private LxHeaderParser() {
    }

    /** 解析脚本开头的注释区；没有头部时各字段为空串（调用方用文件名兜底）。 */
    public static Header parse(String code) {
        Header header = new Header();
        if (code == null) return header;
        String head = code.length() > 4096 ? code.substring(0, 4096) : code;
        Matcher m = NAME.matcher(head);
        if (m.find()) header.name = clean(m.group(1));
        m = VERSION.matcher(head);
        if (m.find()) header.version = clean(m.group(1));
        m = DESCRIPTION.matcher(head);
        if (m.find()) header.description = clean(m.group(1));
        m = AUTHOR.matcher(head);
        if (m.find()) header.author = clean(m.group(1));
        m = HOMEPAGE.matcher(head);
        if (m.find()) header.homepage = clean(m.group(1));
        return header;
    }

    /** 头部名为空时用导入文件名兜底显示名。 */
    public static String displayName(String code, String fileName) {
        Header header = parse(code);
        if (!header.name.isEmpty()) return header.name;
        if (fileName == null || fileName.isEmpty()) return "未命名音源";
        String name = fileName;
        int dot = name.lastIndexOf('.');
        if (dot > 0) name = name.substring(0, dot);
        return name;
    }

    private static String clean(String value) {
        if (value == null) return "";
        value = value.trim();
        if (value.endsWith("*/")) value = value.substring(0, value.length() - 2).trim();
        return value;
    }
}
