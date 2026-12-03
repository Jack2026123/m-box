package com.fongmi.android.tv.music;

import java.util.ArrayList;
import java.util.List;

/**
 * 洛雪五家搜索的一页结果（升级版65）：歌曲表 + 平台报的总数。
 * total 是平台给的真实总数（分页停止条件按它走，不用占位大页数）。
 */
public class LxSearchPage {

    public final List<MusicSong> songs = new ArrayList<>();
    public int total;
    public String platform = "";

    public LxSearchPage() {
    }

    public LxSearchPage(String platform) {
        this.platform = platform == null ? "" : platform;
    }
}
