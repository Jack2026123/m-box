package com.fongmi.android.tv.music;

/**
 * MusicFree 平台名 → 洛雪平台 id 的尽力映射（纯逻辑，可单测）。
 * 洛雪脚本只认 kw/kg/tx/wy/mg/local；MusicFree 插件的 platform 是中文名（如“网易音乐”）。
 * 映射按名字关键字匹配，未命中返回空串（调用方不做跨格式回退）；id 格式是否互通（如网易 id 与 songmid）
 * 只能由真机验证，见升级版42说明文档的披露项。
 */
public class MusicPlatform {

    private MusicPlatform() {
    }

    /**
     * MusicFree 平台名 → 洛雪平台 id；无法映射返回 ""（调用方不做跨格式回退，规则不变）。
     * 品牌名映射有插件代码为据：各“小”字插件取地址走的中转路径即其真实平台
     * （小芸 /url/wy/、小秋 /url/tx/、小蜗 /url/kw/、小枸 /url/kg/、小蜜 /url/mg/），
     * 其 platform 字段本身是品牌名而非平台名，不补这一层则洛雪回退永远命中不了这些源的歌。
     */
    public static String toLxId(String mfPlatform) {
        if (mfPlatform == null) return "";
        if (mfPlatform.contains("网易") || mfPlatform.contains("小芸")) return "wy";
        if (mfPlatform.contains("酷我") || mfPlatform.contains("小蜗")) return "kw";
        if (mfPlatform.contains("酷狗") || mfPlatform.contains("小枸")) return "kg";
        if (mfPlatform.contains("QQ") || mfPlatform.contains("qq") || mfPlatform.contains("企鹅") || mfPlatform.contains("腾讯") || mfPlatform.contains("小秋")) return "tx";
        if (mfPlatform.contains("咪咕") || mfPlatform.contains("小蜜")) return "mg";
        // 升级版75：补英文 platform（kugou→kg、netease→wy）；5sing/好听轻音乐/qingting/
        // ximalaya 无对应洛雪平台，如实保持 ""，不许假映射。
        if (mfPlatform.contains("kugou")) return "kg";
        if (mfPlatform.contains("netease")) return "wy";
        if (mfPlatform.contains("千千") || mfPlatform.contains("百度")) return "";
        return "";
    }

    /** 是否已是洛雪平台 id（kw/kg/tx/wy/mg/local）。 */
    public static boolean isLxId(String platform) {
        if (platform == null) return false;
        switch (platform) {
            case "kw":
            case "kg":
            case "tx":
            case "wy":
            case "mg":
            case "local":
                return true;
            default:
                return false;
        }
    }
}
