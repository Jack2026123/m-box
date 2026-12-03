package com.fongmi.android.tv.music;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * MusicFree 插件头解析（纯逻辑，可单测）：只读代码文本，不执行脚本。
 * 读 platform/version/name 字面量（明文时）与 search/getMediaSource 导出形态。
 *
 * <p>platform 取值纪律（升级版76丙段，修 av76_audit_b 实锤的误命中）：全文正则
 * 首命中不可信——酷狗插件内部请求参数 {@code 'platform':'pc'}（自报 PC 客户端）
 * 曾被误收为插件 platform 并一路变成源名。故 platform 只两路采信：
 * <ol>
 *   <li><b>锚定提取</b>：{@code module.exports} 邻域（其后 4096 字符）内的首个
 *       platform 字面量——明文插件的身份声明在此，未知新代号亦放行；</li>
 *   <li><b>已知值闸</b>：邻域外/无锚点时，命中值须是已知平台
 *       （{@link MusicSourceNames#isKnownPlatform(String)}：映射表代号或含汉字的
 *       自报品牌名），否则按静态读不到处理。{@code pc/h5/20} 等内部参数就此出局。</li>
 * </ol>
 * name 只走锚定提取（全文的 name 字面量多为歌曲/条目字段，误收风险更高）。
 *
 * <p>局限（实测）：7 个官方插件均为混淆版，platform/version/name 走字符串表
 * 解码，静态基本读不到（QQ 的 platform 恰为已知代号 qq 故闸放行）——此时字段
 * 为空串，不代表插件无效；真实值由首次加载时 {@link MusicFreePlugin#ensureLoaded()}
 * 从运行时 exports 回填。导入校验只凭方法存在性（见 {@link MusicFreeImport#validateForImport}），
 * 不拿 platform 非空当硬门槛。
 */
public class MusicFreeHeaderParser {

    /** 解析结果：platform/version/name 为空串表示静态读不到（混淆编码），不是缺失。 */
    public static class Header {
        public String platform = "";
        public String version = "";
        public String name = "";
        public boolean hasSearch;
        public boolean hasMediaSource;
    }

    private static final Pattern PLATFORM_QUOTED = Pattern.compile("['\"]platform['\"]\\s*:\\s*['\"]([^'\"]{1,64})['\"]");
    private static final Pattern PLATFORM_PLAIN = Pattern.compile("(?<![A-Za-z0-9_$])platform\\s*:\\s*['\"]([^'\"]{1,64})['\"]");
    private static final Pattern VERSION_QUOTED = Pattern.compile("['\"]version['\"]\\s*:\\s*['\"]([^'\"]{1,32})['\"]");
    private static final Pattern VERSION_PLAIN = Pattern.compile("(?<![A-Za-z0-9_$])version\\s*:\\s*['\"]([^'\"]{1,32})['\"]");
    private static final Pattern NAME_QUOTED = Pattern.compile("['\"]name['\"]\\s*:\\s*['\"]([^'\"]{1,64})['\"]");
    private static final Pattern NAME_PLAIN = Pattern.compile("(?<![A-Za-z0-9_$])name\\s*:\\s*['\"]([^'\"]{1,64})['\"]");
    private static final Pattern SEARCH_METHOD = Pattern.compile("['\"]?search['\"]?\\s*[\\(:]");
    private static final Pattern MEDIA_METHOD = Pattern.compile("['\"]?getMediaSource['\"]?\\s*[\\(:]");

    /** module.exports 锚点邻域长度：明文插件的身份字段都紧随 exports 对象字面量开头。 */
    private static final int EXPORTS_WINDOW = 4096;

    private MusicFreeHeaderParser() {
    }

    public static Header parse(String code) {
        Header header = new Header();
        if (code == null || code.isEmpty()) return header;
        String window = exportsWindow(code);
        header.platform = platformIn(window);
        if (header.platform.isEmpty()) header.platform = gatedFirstMatch(code);
        header.version = firstMatch(VERSION_QUOTED, window);
        if (header.version.isEmpty()) header.version = firstMatch(VERSION_PLAIN, window);
        if (header.version.isEmpty()) header.version = firstMatch(VERSION_QUOTED, code);
        if (header.version.isEmpty()) header.version = firstMatch(VERSION_PLAIN, code);
        header.name = firstMatch(NAME_QUOTED, window);
        if (header.name.isEmpty()) header.name = firstMatch(NAME_PLAIN, window);
        header.hasSearch = SEARCH_METHOD.matcher(code).find();
        header.hasMediaSource = MEDIA_METHOD.matcher(code).find();
        return header;
    }

    /** module.exports 起的邻域文本；无锚点时为空串（混淆插件的 module[...] 形态无明文锚点）。 */
    private static String exportsWindow(String code) {
        int anchor = code.indexOf("module.exports");
        if (anchor < 0) return "";
        return code.substring(anchor, Math.min(code.length(), anchor + EXPORTS_WINDOW));
    }

    /** 邻域内 platform：身份声明直采（QUOTED 优先，再 PLAIN），不设已知值闸。 */
    private static String platformIn(String window) {
        if (window == null || window.isEmpty()) return "";
        String value = firstMatch(PLATFORM_QUOTED, window);
        if (value.isEmpty()) value = firstMatch(PLATFORM_PLAIN, window);
        return MusicSourceNames.isFakePlatform(value) ? "" : value;
    }

    /** 全文 platform 的已知值闸：逐个命中校验，只收第一个已知平台；全不已知则读不到。 */
    private static String gatedFirstMatch(String code) {
        String value = firstKnown(PLATFORM_QUOTED, code);
        if (value.isEmpty()) value = firstKnown(PLATFORM_PLAIN, code);
        return value;
    }

    private static String firstKnown(Pattern pattern, String code) {
        Matcher matcher = pattern.matcher(code);
        while (matcher.find()) {
            String value = matcher.group(1) == null ? "" : matcher.group(1).trim();
            if (MusicSourceNames.isKnownPlatform(value)) return value;
        }
        return "";
    }

    private static String firstMatch(Pattern pattern, String code) {
        if (code == null || code.isEmpty()) return "";
        Matcher matcher = pattern.matcher(code);
        if (!matcher.find()) return "";
        String value = matcher.group(1);
        return value == null ? "" : value.trim();
    }
}
