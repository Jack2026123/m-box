package com.fongmi.android.tv.music;

import java.util.ArrayList;
import java.util.List;

/**
 * 混合搜索歌手采集底座（升级版78 丁段）：与歌曲采集分开的一道门、一份采集函数，
 * 供收尾轮 MusicActivity 歌手页签接入，本轮先落底座。
 *
 * <p>发起门：本类自持一台 {@link MusicSearchGate}（实例级、非静态）——不得与歌曲采集
 * 共用同一台门：Gate 的键是「关键词＋站点键」，同键在跑时返回 -1，共用会让同轮歌手
 * 采集被正在跑的歌曲采集误挡（反之亦然）。</p>
 *
 * <p>采集序与歌曲侧同规成段：LX 席逐席（席内按 {@link LxTracks#platformsOf} 平台序）
 * → MF 席逐席，顺次追加进同一列表。接口站在歌手维度没有任何检索能力（站点契约只回
 * 歌曲条目），本函数从入参上只认 LX/MF 席位源、根本不遍历接口站——歌手页签下接口站
 * 如实零贡献，不拿歌曲结果的歌手名凑条目。v1 一轮定额：每 LX 平台只取第 1 页、
 * 每 MF 席只取第 1 页，不续页。单源/单平台失败只记 {@code failed} 计数、不中断其余，
 * 与歌曲侧 collect 口径一致。所有方法必须在后台线程调用（含网络）。</p>
 */
public class MusicSingerCollector {

    /** LX 一平台的歌手取数（可注入，单测用假实现计序/计数）。 */
    public interface LxSingerFetcher {
        LxSinger.SingerPage fetch(MusicSource seat, String platform, String keyword, int page) throws Exception;
    }

    /** MF 一席的歌手取数（可注入）。 */
    public interface MfSingerFetcher {
        MfBrowse.ArtistPage fetch(MusicSource seat, String keyword, int page) throws Exception;
    }

    /** 一轮采集结果：条目顺次成段（LX 段在前、MF 段在后）＋失败的源/平台数。 */
    public static class Result {
        public final List<MusicSingerEntry> entries = new ArrayList<>();
        public int failed;
    }

    private final MusicSearchGate gate = new MusicSearchGate();

    /** 歌手采集专用门（与歌曲门独立实例，见类头）。 */
    public MusicSearchGate gate() {
        return gate;
    }

    /** 生产 LX 取数：壳内置歌手线门面，页码恒由 collect 传 1。 */
    public static LxSingerFetcher defaultLxFetcher() {
        return (seat, platform, keyword, page) -> LxSingerSearch.searchSingers(platform, keyword, page, seat.getId());
    }

    /** 生产 MF 取数：席位浏览门面的歌手搜索。 */
    public static MfSingerFetcher defaultMfFetcher() {
        return (seat, keyword, page) -> MfBrowseSearch.of(seat).searchArtists(keyword, page);
    }

    /** 生产采集（真实门面）。 */
    public Result collect(List<MusicSource> seats, String keyword) {
        return collect(seats, keyword, defaultLxFetcher(), defaultMfFetcher());
    }

    /** 采集一轮（取数可注入）：LX 段逐席逐平台第 1 页 → MF 段逐席第 1 页；停用席跳过。 */
    public Result collect(List<MusicSource> seats, String keyword, LxSingerFetcher lxFetcher, MfSingerFetcher mfFetcher) {
        Result result = new Result();
        if (seats == null) return result;
        for (MusicSource seat : seats) {
            if (seat == null || !seat.isLx() || !seat.isEnabled()) continue;
            for (String platform : LxTracks.platformsOf(seat)) {
                try {
                    LxSinger.SingerPage page = lxFetcher.fetch(seat, platform, keyword, 1);
                    if (page == null) continue;
                    for (LxSinger singer : page.singers) {
                        MusicSingerEntry entry = MusicSingerEntry.fromLx(seat, singer);
                        if (entry != null) result.entries.add(entry);
                    }
                } catch (Throwable e) {
                    result.failed++;
                }
            }
        }
        for (MusicSource seat : seats) {
            if (seat == null || !seat.isMusicFree() || !seat.isEnabled()) continue;
            try {
                MfBrowse.ArtistPage page = mfFetcher.fetch(seat, keyword, 1);
                if (page == null) continue;
                for (MfBrowse.ArtistEntry artist : page.artists) {
                    MusicSingerEntry entry = MusicSingerEntry.fromMf(seat, artist);
                    if (entry != null) result.entries.add(entry);
                }
            } catch (Throwable e) {
                result.failed++;
            }
        }
        return result;
    }
}
