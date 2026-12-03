package com.fongmi.android.tv.music;

import java.util.ArrayList;
import java.util.List;

/**
 * 洛雪浏览线数据模型（升级版67 第 3 条）：念心席页源站式首页的四段内容（推荐歌单/排行榜/
 * 热门歌单/热门歌手）与歌单详情、榜单歌曲、歌单搜索共用的纯数据结构。数据源口径与搜索线
 * 相同——洛雪官方 App（lx-music-mobile）的 songList/leaderboard 模块逐家对照移植，调研见
 * lx_browse_research.md；某平台没有某一段就该段不出现，绝不拿别家或假数据充数：
 * - 推荐歌单：kw（广场 order=new）/kg（广场 t=5＋专用推荐接口）/tx（专用推荐接口）/mg（推荐广场）有；wy 无独立推荐，不设段。
 * - 热门歌单：kw（order=hot）/kg（t=6）/wy（广场 order=hot）有；tx 的 LX 排序口径已失效，
 *   改用其「官方歌单」分类（平台自有数据，说明文档如实标注）；mg 无独立热门，不设段。
 * - 排行榜：五家全有（动态榜单接口优先取封面，硬编码榜表兜底）。
 * - 热门歌手：洛雪 musicSdk 五家全无此模块、无平台侧数据源，五家均不设段（说明文档如实标注）。
 * 歌曲一律产出 MusicSong（与搜索线同一命门 extras 契约），点播走同一条身份/换链链。
 */
public class LxBrowse {

    /** 歌单段种类：推荐。 */
    public static final int KIND_RECOMMEND = 1;
    /** 歌单段种类：热门。 */
    public static final int KIND_HOT = 2;

    private LxBrowse() {
    }

    /** 一张歌单卡（广场/推荐/搜索产出）。字段对齐洛雪 filterList 统一结构，缺的留空串。 */
    public static class PlaylistCard {
        public String platform = "";
        /** 平台原生歌单 id（kw 复合 id 在详情入口处由平台类自己拆，UI 只透传）。 */
        public String id = "";
        public String name = "";
        public String img = "";
        public String author = "";
        /** 播放量展示文本（平台给数字时由平台类格式化成「万」口径，给文本时原样）。 */
        public String playCount = "";
        public String desc = "";
        /** 歌曲数，未知 -1。 */
        public int total = -1;

        public PlaylistCard() {
        }

        public PlaylistCard(String platform, String id, String name, String img, String author, String playCount, String desc, int total) {
            this.platform = platform == null ? "" : platform;
            this.id = id == null ? "" : id;
            this.name = name == null ? "" : name;
            this.img = img == null ? "" : img;
            this.author = author == null ? "" : author;
            this.playCount = playCount == null ? "" : playCount;
            this.desc = desc == null ? "" : desc;
            this.total = total;
        }
    }

    /** 一张榜单卡。id 即 bangid（平台原生榜 id，榜内取歌时直接用）。 */
    public static class BoardCard {
        public String platform = "";
        public String id = "";
        public String name = "";
        public String img = "";

        public BoardCard() {
        }

        public BoardCard(String platform, String id, String name, String img) {
            this.platform = platform == null ? "" : platform;
            this.id = id == null ? "" : id;
            this.name = name == null ? "" : name;
            this.img = img == null ? "" : img;
        }
    }

    /** 一页歌单卡。 */
    public static class PlaylistPage {
        public final List<PlaylistCard> cards = new ArrayList<>();
        public int total = -1;
        public boolean hasMore;
    }

    /** 歌单详情一页：头部信息（第一页带全，后续页可只带歌曲）＋歌曲。 */
    public static class Detail {
        public String name = "";
        public String img = "";
        public String author = "";
        public String playCount = "";
        public String desc = "";
        public final List<MusicSong> songs = new ArrayList<>();
        public int total = -1;
        public boolean hasMore;
    }

    /** 播放量数字 → 展示文本（与洛雪 formatPlayCount 同口径：万/亿，一位小数去尾零）。 */
    public static String formatPlayCount(long count) {
        if (count <= 0) return "";
        if (count < 10000) return String.valueOf(count);
        if (count < 100000000) return trimZero(count / 10000.0) + "万";
        return trimZero(count / 100000000.0) + "亿";
    }

    private static String trimZero(double value) {
        String text = String.format(java.util.Locale.ROOT, "%.1f", value);
        return text.endsWith(".0") ? text.substring(0, text.length() - 2) : text;
    }
}
