package com.fongmi.android.tv.music;

/**
 * MusicFree 源名正名（一处定义、各面共用，升级版76丙段；参照洛雪
 * {@link LxSearchConstants#platformName(String)} 的样板形状）。
 *
 * <p>背景（av76_audit_b 实锤）：酷狗插件内部请求参数 {@code 'platform':'pc'} 曾被
 * 静态头解析误收为源 platform，又经导入取名链变成源名「pc」，且各显示面全部直读
 * 存量 {@code source.getName()} 无一过映射，错名处处露。本类收拢两件事：
 * <ul>
 *   <li>{@link #properName(String)}：platform 代号 → 正名（唯一映射表）；</li>
 *   <li>{@link #displayNameOf(MusicSource)}：整源正名链，显示面只认它，
 *       存量错名（name/platform 皆为 pc）靠文件名线索在显示端自愈，不动存量 id。</li>
 * </ul>
 *
 * <p>映射表只收仓内有据代号（7 个官方插件运行时实测＋仓内注释/测试固件，见盘点
 * §4.1）；仓外候选（kuwo/migu/bilibili 等，盘点 §4.3）无据不收。内部请求参数
 * {@code pc/h5/20} 是假代号，永不入表，且被 {@link #isFakePlatform(String)} 显式识别。
 */
public class MusicSourceNames {

    private MusicSourceNames() {
    }

    /** platform 代号 → 正名；未命中返回 null（调用方回落自报名/文件名/原文）。已是正名的原样返回。 */
    public static String properName(String platform) {
        if (platform == null) return null;
        String value = platform.trim();
        if (value.isEmpty()) return null;
        switch (value) {
            case "kugou":
            case "kg":
                return "酷狗音乐";
            case "netease":
            case "wy":
            case "网易音乐":
            case "网易云音乐":
                return "网易云音乐";
            case "qq":
            case "tx":
            case "QQ音乐":
                return "QQ音乐";
            case "5sing":
                return "5sing";
            case "htqyy":
            case "好听轻音乐":
                return "好听轻音乐";
            case "qingting":
            case "蜻蜓FM":
                return "蜻蜓FM";
            case "ximalaya":
            case "喜马拉雅":
                return "喜马拉雅";
            case "kw":
            case "酷我音乐":
                return "酷我音乐";
            case "mg":
            case "咪咕音乐":
                return "咪咕音乐";
            case "酷狗音乐":
                return "酷狗音乐";
            // “小”字品牌插件：platform 本身即品牌名，同名即正名（对应平台见 MusicPlatform）。
            case "小芸音乐":
            case "小秋音乐":
            case "小蜗音乐":
            case "小枸音乐":
            case "小蜜音乐":
            case "千千音乐":
                return value;
            default:
                return null;
        }
    }

    /** 是否假代号：插件内部请求/条目参数，不是平台身份（盘点 §4.2），任何链路不得当 platform/源名用。 */
    public static boolean isFakePlatform(String value) {
        if (value == null) return false;
        switch (value.trim()) {
            case "pc":
            case "h5":
            case "20":
                return true;
            default:
                return false;
        }
    }

    /**
     * platform 是否可信的平台身份：命中映射表，或本身是含汉字的自报品牌名
     * （如「小芸音乐」「好听轻音乐」式 platform）。{@code pc/h5/20} 等纯 ASCII
     * 内部参数不在此列——静态头解析的已知值闸即按此判定（见 MusicFreeHeaderParser）。
     */
    public static boolean isKnownPlatform(String platform) {
        if (platform == null) return false;
        String value = platform.trim();
        if (value.isEmpty() || isFakePlatform(value)) return false;
        if (properName(value) != null) return true;
        return containsHan(value);
    }

    /** 字符串是否含汉字（自报品牌名/人话名的粗判据；假代号均为纯 ASCII）。 */
    static boolean containsHan(String value) {
        if (value == null) return false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c >= '一' && c <= '鿿') return true;
        }
        return false;
    }

    /**
     * 整源正名（显示端唯一入口）：优先级＝① platform 映射正名 → ② 自报名
     * （存量 name 是正名映射命中或含汉字的人话名时）→ ③ 文件名/链接 token 映射
     * → ④ 存量 name 原文（须不是假代号、也不是未映射的裸代号残留）→ ⑤ platform
     * 原文（非假代号时）→ ⑥「音乐源」。洛雪源名本就是脚本自报人话名，直用存量名。
     */
    public static String displayNameOf(MusicSource source) {
        if (source == null) return "音乐源";
        String stored = source.getName() == null ? "" : source.getName().trim();
        if (source.isLx()) return stored.isEmpty() ? "音乐源" : stored;
        String platform = source.getPlatform() == null ? "" : source.getPlatform().trim();
        // ① platform 映射正名（platform 是身份真值，运行时回填后可纠正）。
        String mapped = properName(platform);
        if (mapped != null) return mapped;
        // ② 自报名：name 命中映射（如存量名就是 kugou 代号）或含汉字（exports 自报中文名/清单名）。
        if (!stored.isEmpty()) {
            String storedMapped = properName(stored);
            if (storedMapped != null) return storedMapped;
            if (containsHan(stored)) return stored;
        }
        // ③ 文件名/链接 token 映射（存量 pc 源靠 url 里的原文件名在此自愈）。
        String fromLabel = nameFromLabel(source.getUrl());
        if (fromLabel != null) return fromLabel;
        // ④ 存量 name 原文：假代号（如 pc）不得在此复活；与 platform 同值的未映射裸代号同理。
        if (!stored.isEmpty() && !isFakePlatform(stored) && !stored.equals(platform)) return stored;
        if (!stored.isEmpty() && !isFakePlatform(stored) && platform.isEmpty()) return stored;
        // ⑤ platform 原文（非假代号的未知平台，如明文新插件自报 id）。
        if (!platform.isEmpty() && !isFakePlatform(platform)) return platform;
        // ⑥ 末位兜底（与 MusicFreePlugin 既有口径一致）。
        return "音乐源";
    }

    /**
     * 从文件名/链接标签取正名：{@code <token>-source.plugin…} 形先取 token 映射，
     * 标签本体即代号（如 {@code kugou.js}）时直接映射；都未命中返回 null。
     */
    public static String nameFromLabel(String label) {
        String base = baseName(label);
        if (base == null || base.isEmpty()) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^([A-Za-z0-9]+)-source\\.plugin").matcher(base);
        if (m.find()) {
            String mapped = properName(m.group(1));
            if (mapped != null) return mapped;
        }
        return properName(base);
    }

    /** 标签原文兜底（去目录/查询串/.js 后缀）；无可用原文返回 ""。 */
    static String baseName(String label) {
        if (label == null) return "";
        String value = label.trim();
        int slash = Math.max(value.lastIndexOf('/'), value.lastIndexOf('\\'));
        if (slash >= 0) value = value.substring(slash + 1);
        int query = value.indexOf('?');
        if (query >= 0) value = value.substring(0, query);
        if (value.toLowerCase().endsWith(".js")) value = value.substring(0, value.length() - 3);
        return value;
    }
}
