package com.fongmi.android.tv.music;

/**
 * MusicFree 插件文件/链接导入的纯逻辑层（可单测，不碰 Android、不执行脚本）。
 *
 * <p>口径（升级版75，照洛雪导入抄）：
 * <ul>
 *   <li>选择器与读取在 Activity 侧（同 GetContent 全类型、UTF-8 全文读、空文件拒）；
 *       这里只做内容嗅探分流、静态校验与建源。</li>
 *   <li>导入时不执行脚本、不做加载验证（同洛雪口径）：platform/version 只做静态读，
 *       混淆插件读不到时留空、首次加载回填；校验只拦空文件/网页/无法识别/缺方法。</li>
 *   <li>分流判据（写进日志与测试）：含 {@code getMediaSource} 导出形态 → MF；
 *       含 {@code @name} 头注释或 {@code musicUrl}/{@code inited} → LX；
 *       含 {@code <html} → 网页错误页；其余 → 无法识别。</li>
 *   <li>id：文件源 {@code musicfree:file:<平台>-<内容哈希12>.js}，链接源
 *       {@code musicfree:<url>}（与订阅源同口径，同插件订阅与链接导入合并为同一条）。</li>
 *   <li>入库走 {@link MusicSourceStore#upsert}，同 id 覆盖并保留启用态；导入后调用方
 *       须调 {@link MusicRepository#refresh()} 清宿主缓存（配置改后现不刷新，盘点 C 的坑）。</li>
 * </ul>
 */
public class MusicFreeImport {

    /** 内容嗅探结果。 */
    public enum Kind {
        /** MusicFree 插件。 */
        MF,
        /** 洛雪脚本。 */
        LX,
        /** 网页错误页（404 等返回的 HTML）。 */
        HTML,
        /** 无法识别。 */
        UNKNOWN
    }

    private MusicFreeImport() {
    }

    /** 内容嗅探分流（纯文本，不执行）：MF 看 getMediaSource 导出形态，LX 看头注释/musicUrl/inited。 */
    public static Kind sniffKind(String code) {
        if (code == null || code.trim().isEmpty()) return Kind.UNKNOWN;
        String lower = code.toLowerCase();
        if (lower.contains("<!doctype") || lower.contains("<html")) return Kind.HTML;
        MusicFreeHeaderParser.Header header = MusicFreeHeaderParser.parse(code);
        if (header.hasMediaSource) return Kind.MF;
        // 未混淆插件：module.exports + search 即 MF 形态（缺 getMediaSource 时由校验报缺方法，
        // 而不是误判成无法识别；洛雪脚本不含 module.exports，见单测固件对照）。
        if (header.hasSearch && code.contains("module.exports")) return Kind.MF;
        try {
            if (!LxHeaderParser.parse(code).name.isEmpty()) return Kind.LX;
        } catch (Exception ignored) {
        }
        if (code.contains("musicUrl") || code.contains("inited")) return Kind.LX;
        return Kind.UNKNOWN;
    }

    /**
     * 导入校验（静态，不执行脚本）：返回 null 表示可入库，否则为给用户的明确原因。
     * 注意：platform 为空不拦（混淆插件静态读不到，首次加载回填为准）。
     */
    public static String validateForImport(String code) {
        if (code == null || code.trim().isEmpty()) return "空文件";
        switch (sniffKind(code)) {
            case HTML:
                return "内容不是插件脚本（返回了网页，请检查链接）";
            case UNKNOWN:
                return "无法识别脚本类型（不是 MusicFree 插件也不是洛雪脚本）";
            case LX:
                return "这是洛雪脚本，请走洛雪导入";
            default:
                break;
        }
        MusicFreeHeaderParser.Header header = MusicFreeHeaderParser.parse(code);
        if (!header.hasMediaSource) return "插件缺少 getMediaSource，无法导入";
        if (!header.hasSearch) return "插件缺少 search，无法导入";
        return null;
    }

    /** 文件源 id：{@code musicfree:file:<平台>-<内容 sha256 前 12 位>.js}（平台为空时用 plugin）。 */
    public static String fileSourceId(String platform, String code) {
        String safe = sanitizePlatform(platform);
        String hash = "";
        try {
            hash = MusicCrypto.sha256Hex(code == null ? "" : code);
        } catch (Exception ignored) {
        }
        if (hash.length() > 12) hash = hash.substring(0, 12);
        return MusicSource.KIND_MUSICFREE + ":file:" + safe + "-" + hash + ".js";
    }

    private static String sanitizePlatform(String platform) {
        if (platform == null || platform.trim().isEmpty()) return "plugin";
        String value = platform.trim().replaceAll("[\\s:/\\\\]+", "_");
        return value.isEmpty() ? "plugin" : value;
    }

    /** 文件导入建源（校验失败抛异常，调用方 toast 原因、不入库）。 */
    public static MusicSource buildFileSource(String code, String fileName) throws Exception {
        String error = validateForImport(code);
        if (error != null) throw new Exception(error);
        MusicFreeHeaderParser.Header header = MusicFreeHeaderParser.parse(code);
        String name = displayName(header.platform, header.name, fileName);
        return MusicSource.musicFreeFile(fileName, name, header.platform, header.version, code);
    }

    /** 链接导入建源（校验失败抛异常，调用方 toast 原因、不入库）。 */
    public static MusicSource buildLinkSource(String url, String code) throws Exception {
        String error = validateForImport(code);
        if (error != null) throw new Exception(error);
        MusicFreeHeaderParser.Header header = MusicFreeHeaderParser.parse(code);
        String name = displayName(header.platform, header.name, url);
        return MusicSource.musicFreeLink(url, name, header.platform, header.version, code);
    }

    /** 展示名（两参旧口径，委托三参版，自报名为空）。 */
    public static String displayName(String platform, String fallbackLabel) {
        return displayName(platform, "", fallbackLabel);
    }

    /**
     * 展示名（升级版76丙段定序）：映射正名 ＞ 插件自报名 ＞ 文件名兜底。
     * 具体序：① platform 映射正名；② 自报名（命中映射取正名、否则原文，但假代号
     * 不得冒充自报名）；③ 文件名/链接 token 映射；④ platform 原文（仅非假代号的
     * 未知平台，如明文新插件自报 id；假代号 pc 在此出局，不再截断文件名链）；
     * ⑤ 文件名原文；⑥「MusicFree 插件」。
     */
    public static String displayName(String platform, String selfName, String fallbackLabel) {
        String plat = platform == null ? "" : platform.trim();
        if (!plat.isEmpty() && !MusicSourceNames.isFakePlatform(plat)) {
            String mapped = mapPlatformName(plat);
            if (mapped != null) return mapped;
        } else {
            plat = "";
        }
        String self = selfName == null ? "" : selfName.trim();
        if (!self.isEmpty() && !MusicSourceNames.isFakePlatform(self)) {
            String mapped = mapPlatformName(self);
            return mapped == null ? self : mapped;
        }
        String fromLabel = MusicSourceNames.nameFromLabel(fallbackLabel);
        if (fromLabel != null) return fromLabel;
        if (!plat.isEmpty()) return plat;
        String base = MusicSourceNames.baseName(fallbackLabel);
        if (base == null || base.isEmpty()) return "MusicFree 插件";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^([A-Za-z0-9]+)-source\\.plugin").matcher(base);
        if (m.find()) return m.group(1);
        return base;
    }

    /** 已知平台 id → 中文展示名；未知返回 null。映射表单一出处在 {@link MusicSourceNames#properName}，此处仅委托。 */
    static String mapPlatformName(String platform) {
        return MusicSourceNames.properName(platform);
    }
}
