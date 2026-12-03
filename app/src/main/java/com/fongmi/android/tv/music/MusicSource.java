package com.fongmi.android.tv.music;

/**
 * 一个音乐源的配置（统一管理模型，两种格式共用）。
 * kind：musicfree（MusicFree 插件，订阅里的单个插件）或 lx（洛雪单个 .js 脚本）。
 * code：源代码全文（插件 js 或脚本 js），存在本地，不必每次联网重下；坏源停用/删除即可，不必发新版。
 * platform：MusicFree 插件的 platform（如“网易音乐”）；洛雪脚本为 inited 声明的源 id 逗号拼接（如 kw,kg,tx,wy,mg），
 * 未初始化前为空；跨格式回退解析时用它判断洛雪源是否覆盖某平台。
 */
public class MusicSource {

    public static final String KIND_MUSICFREE = "musicfree";
    public static final String KIND_LX = "lx";

    /** 来源：订阅导入（订阅/默认订阅里的插件）或本地导入（文件/链接导入）。 */
    public static final String ORIGIN_SUBSCRIPTION = "subscription";
    public static final String ORIGIN_LOCAL = "local";

    private String id;
    private String name;
    private String kind;
    private boolean enabled = true;
    /** MusicFree：插件下载地址；洛雪：导入时的文件名（仅展示用）。 */
    private String url;
    private String version;
    private String platform;
    private String code;
    /** 最近一次失败原因（加载/搜索/解析失败时写，成功时清掉）；空 = 未记录失败。 */
    private String error;
    /** 来源（升级版75）：subscription（订阅导入）或 local（文件/链接导入）；历史记录缺字段时按 id 推导。 */
    private String origin;

    public MusicSource() {
    }

    public static MusicSource musicFree(String name, String pluginUrl, String version, String code) {
        MusicSource source = new MusicSource();
        source.id = KIND_MUSICFREE + ":" + pluginUrl;
        source.name = name;
        source.kind = KIND_MUSICFREE;
        source.url = pluginUrl;
        source.version = version;
        source.code = code;
        source.origin = ORIGIN_SUBSCRIPTION;
        return source;
    }

    /**
     * 文件导入的 MusicFree 插件（升级版75）：id 按文件口径
     * {@code musicfree:file:<平台>-<内容哈希>.js}，url 存导入文件名（仅展示，刷新不重下），来源为本地。
     */
    public static MusicSource musicFreeFile(String fileName, String name, String platform, String version, String code) {
        MusicSource source = new MusicSource();
        source.id = MusicFreeImport.fileSourceId(platform, code);
        source.name = name;
        source.kind = KIND_MUSICFREE;
        source.url = fileName;
        source.version = version;
        source.platform = platform;
        source.code = code;
        source.origin = ORIGIN_LOCAL;
        return source;
    }

    /**
     * 链接导入的 MusicFree 插件（升级版75）：id 与 url 都用链接本身（与订阅导入同一命名空间，
     * 同一插件订阅导入与链接导入合并为同一条），来源为本地；刷新时按 url 重下。
     */
    public static MusicSource musicFreeLink(String link, String name, String platform, String version, String code) {
        MusicSource source = new MusicSource();
        source.id = KIND_MUSICFREE + ":" + link;
        source.name = name;
        source.kind = KIND_MUSICFREE;
        source.url = link;
        source.version = version;
        source.platform = platform;
        source.code = code;
        source.origin = ORIGIN_LOCAL;
        return source;
    }

    /** 是否链接导入的 MusicFree 源（url 是 http 链接时刷新可重新下载；文件源 url 是文件名）。 */
    public boolean isMusicFreeLink() {
        return isMusicFree() && url != null && (url.startsWith("http://") || url.startsWith("https://"));
    }

    /** 是否文件导入的 MusicFree 源（id 带 file: 段）。 */
    public boolean isMusicFreeFile() {
        return isMusicFree() && id != null && id.startsWith(KIND_MUSICFREE + ":file:");
    }

    /**
     * 历史记录缺 origin 字段时的推导（升级版75）：链接导入在 75 之前不存在，
     * 故历史 http 地址的 MF 源一律是订阅导入；文件 id（musicfree:file:）与洛雪源为本地。
     */
    public static String deriveOrigin(MusicSource source) {
        if (source == null) return ORIGIN_LOCAL;
        if (source.isLx()) return ORIGIN_LOCAL;
        if (source.isMusicFreeFile()) return ORIGIN_LOCAL;
        if (source.isMusicFree()) return ORIGIN_SUBSCRIPTION;
        return ORIGIN_LOCAL;
    }

    public static MusicSource lx(String fileName, String name, String version, String code) {
        MusicSource source = new MusicSource();
        source.id = KIND_LX + ":" + fileName;
        source.name = name;
        source.kind = KIND_LX;
        source.url = fileName;
        source.version = version;
        source.code = code;
        source.origin = ORIGIN_LOCAL;
        return source;
    }

    /**
     * 链接导入的洛雪源（升级版65）：id 与 url 都用链接本身——重复导入同一链接即覆盖更新，
     * 刷新时也能凭 url 重新下载（文件导入的源 url 是文件名、刷新只能重解析头部，两者由此区分）。
     */
    public static MusicSource lxLink(String link, String name, String version, String code) {
        MusicSource source = new MusicSource();
        source.id = KIND_LX + ":" + link;
        source.name = name;
        source.kind = KIND_LX;
        source.url = link;
        source.version = version;
        source.code = code;
        source.origin = ORIGIN_LOCAL;
        return source;
    }

    /** 是否链接导入的洛雪源（url 是 http 链接时刷新可重新下载）。 */
    public boolean isLxLink() {
        return isLx() && url != null && (url.startsWith("http://") || url.startsWith("https://"));
    }

    public boolean isMusicFree() {
        return KIND_MUSICFREE.equals(kind);
    }

    public boolean isLx() {
        return KIND_LX.equals(kind);
    }

    /** 该洛雪源是否覆盖指定平台（platform 为 kw/kg/tx/wy/mg/local 之一；平台串为空时按 MusicFree 平台名粗匹配）。 */
    public boolean coversPlatform(String platformId) {
        if (!isLx() || platformId == null || platformId.isEmpty()) return false;
        if (platform == null || platform.isEmpty()) return false;
        for (String part : platform.split(",")) {
            if (part.trim().equals(platformId)) return true;
        }
        return false;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getKind() {
        return kind;
    }

    public void setKind(String kind) {
        this.kind = kind;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getUrl() {
        return url;
    }

    public void setUrl(String url) {
        this.url = url;
    }

    public String getVersion() {
        return version;
    }

    public void setVersion(String version) {
        this.version = version;
    }

    public String getPlatform() {
        return platform;
    }

    public void setPlatform(String platform) {
        this.platform = platform;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getError() {
        return error;
    }

    public void setError(String error) {
        this.error = error;
    }

    /** 来源：存量优先；历史记录缺字段时按 id 推导（见 deriveOrigin）。 */
    public String getOrigin() {
        if (origin == null || origin.isEmpty()) return deriveOrigin(this);
        return origin;
    }

    public void setOrigin(String origin) {
        this.origin = origin;
    }

    /** 是否本地导入的源（文件/链接导入；洛雪源恒为本地）。 */
    public boolean isLocalOrigin() {
        return ORIGIN_LOCAL.equals(getOrigin());
    }

    /** 是否订阅导入的源。 */
    public boolean isSubscriptionOrigin() {
        return ORIGIN_SUBSCRIPTION.equals(getOrigin());
    }

    /** 管理列表里的副标题：格式 · 平台 · 状态（平台段走正名，假代号隐去，升级版76丙段）。 */
    public String getSubtitle() {
        StringBuilder sb = new StringBuilder();
        sb.append(isLx() ? "洛雪脚本" : "MusicFree 插件");
        String shownPlatform = platform == null ? "" : platform.trim();
        if (!shownPlatform.isEmpty() && !MusicSourceNames.isFakePlatform(shownPlatform)) {
            String proper = MusicSourceNames.properName(shownPlatform);
            sb.append(" · ").append(proper == null ? shownPlatform : proper);
        }
        if (version != null && !version.isEmpty()) sb.append(" · ").append(version);
        if (!enabled) sb.append(" · 已停用");
        else if (error != null && !error.isEmpty()) sb.append(" · ").append(error);
        return sb.toString();
    }
}
