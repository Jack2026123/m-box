package com.fongmi.android.tv.music;

import java.util.ArrayList;
import java.util.List;

/**
 * 洛雪歌手线的统一模型（升级版66 第 5 条，纯数据，可单测）。
 * 与歌曲线分工：歌曲一律仍产出 MusicSong（extras 契约与歌曲搜索同口径），
 * 这里只装歌曲装不下的两类实体——歌手与专辑，以及三类分页结果。
 * counts 为平台未给时的哨兵 -1（酷狗歌手搜索只给名字与 id，计数靠歌手信息接口补）；
 * total 为平台报的真实总数，未知时 -1，此时以 hasMore 为准判断还能不能续页。
 */
public class LxSinger {

    public String platform = "";
    /** 平台原生歌手 id（wy 数字 id、tx singerMID、kg singerid、kw ARTISTID、mg id）。 */
    public String id = "";
    public String name = "";
    public String pic = "";
    public int songCount = -1;
    public int albumCount = -1;

    public LxSinger() {
    }

    public LxSinger(String platform, String id, String name, String pic, int songCount, int albumCount) {
        this.platform = platform == null ? "" : platform;
        this.id = id == null ? "" : id;
        this.name = name == null ? "" : name;
        this.pic = pic == null ? "" : pic;
        this.songCount = songCount;
        this.albumCount = albumCount;
    }

    /** 一张专辑（歌手页网格与专辑歌单页之间传递）。 */
    public static class Album {
        public String platform = "";
        /** 平台原生专辑 id（wy 数字 id、tx albumMID、kg albumid、kw albumid、mg albumId）。 */
        public String id = "";
        public String name = "";
        public String pic = "";
        public String singerId = "";
        public String singerName = "";
        public int songCount = -1;

        public Album() {
        }

        public Album(String platform, String id, String name, String pic, String singerId, String singerName, int songCount) {
            this.platform = platform == null ? "" : platform;
            this.id = id == null ? "" : id;
            this.name = name == null ? "" : name;
            this.pic = pic == null ? "" : pic;
            this.singerId = singerId == null ? "" : singerId;
            this.singerName = singerName == null ? "" : singerName;
            this.songCount = songCount;
        }
    }

    /** 歌手搜索一页。 */
    public static class SingerPage {
        public final List<LxSinger> singers = new ArrayList<>();
        public int total = -1;
        public boolean hasMore;
    }

    /** 专辑列表一页。 */
    public static class AlbumPage {
        public final List<Album> albums = new ArrayList<>();
        public int total = -1;
        public boolean hasMore;
    }

    /** 歌曲列表一页（歌手歌曲/专辑歌曲共用；歌曲本体是 MusicSong）。 */
    public static class SongPage {
        public final List<MusicSong> songs = new ArrayList<>();
        public int total = -1;
        public boolean hasMore;
    }
}
