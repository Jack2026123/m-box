package com.fongmi.android.tv.music;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;


import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 音乐纯逻辑工具（源自 wencore，接口站直连部分已裁剪）：
 * 标题/表演者净化、选集行定位、翻页收集、结构化身份（EpisodeRow）。
 * 全部方法均为纯逻辑，不依赖任何站点 API。
 */
public class InterfaceMusicApi {
/** 可播放的解析结果：真实地址＋请求头＋线路名。 */
    public static class Playable {
        public final String url;
        public final Map<String, String> headers;
        public final String flag;

        public Playable(String url, Map<String, String> headers, String flag) {
            this.url = url == null ? "" : url;
            this.headers = headers;
            this.flag = flag == null ? "" : flag;
        }

        public boolean isValid() {
            return !url.isEmpty();
        }
    }

/** 翻页数据源（一页一取，页码从 1 开始）；把翻页收集抽成与条目类型无关的纯逻辑，便于单测覆盖停止条件。 */
    public interface PageSource<T> {
        @NonNull
        List<T> fetch(int page) throws Exception;
    }

/** 逐页收集的安全上限（防个别站点永远返回新页把搜索拖死）。 */
    public static final int SEARCH_MAX_PAGES = 100;
/**
     * 逐页收集全部结果：按 keyOf 给出的键去重，某页没有新增或返回空页即停——
     * 搜到的都列出来，不再静默截断在第一页（升级版49 第 7 条）；页数上限只是防失控的兜底。
     * 容错口径（升级版50 第 7 条）：第 1 页取不到算本站搜索失败，异常照常抛出；
     * 第 2 页起某页报错只当“到此为止”，已取到的页全部保留——不少蜘蛛的搜索不支持
     * 翻页、取第二页直接报错，旧写法让异常冒泡把第 1 页的结果连坐丢弃，混合搜索里
     * 这类站点就成了零贡献（只剩翻页不报错的站点有结果）。
     */
    @NonNull
    public static <T> List<T> collectPages(@NonNull PageSource<T> source, @NonNull java.util.function.Function<T, String> keyOf, int maxPages) throws Exception {
        List<T> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        int limit = maxPages <= 0 ? SEARCH_MAX_PAGES : maxPages;
        for (int page = 1; page <= limit; page++) {
            List<T> items;
            try {
                items = source.fetch(page);
            } catch (Exception e) {
                if (page == 1) throw e;
                break;
            }
            if (items == null || items.isEmpty()) break;
            int added = 0;
            for (T item : items) {
                if (item == null) continue;
                if (seen.add(String.valueOf(keyOf.apply(item)))) {
                    out.add(item);
                    added++;
                }
            }
            if (added == 0) break;
        }
        return out;
    }
/**
     * 容器判定核心（纯逻辑，可单测）：perFlag 为每线路可播选集数，
     * hasNonSelfChild 为详情清单里除自身外是否还有子条目。
     */
    public static boolean isContainerCounts(@Nullable List<Integer> playablePerFlag, boolean hasNonSelfChild) {
        int total = 0;
        if (playablePerFlag != null) {
            for (Integer n : playablePerFlag) {
                int count = n == null ? 0 : n;
                if (count >= 2) return true;
                total += count;
            }
        }
        return total == 0 && hasNonSelfChild;
    }
/**
     * 由 actor 填存储曲目的成对身份（升级版73 X3，纯逻辑）：与 flattenEpisodes 的
     * 行身份口径逐字同源——表演者经 sanitizePerformer 判废（空/占位序号/网址/
     * 与显示串全等一律不收），纯歌名由已知表演者经 pureSongTitle 从显示串剥出；
     * 表演者判废时成对字段整对留空（宁空勿脏，与 69/72 快照口径一致），
     * 不另造清洗规则。displayTitle 为曲目的显示名（可为「歌名 - 歌手」合串）。
     */
    public static void fillPairedIdentity(@Nullable InterfaceMusicTrack track, @Nullable String displayTitle, @Nullable String actor) {
        if (track == null) return;
        String title = displayTitle == null ? "" : displayTitle;
        String performer = sanitizePerformer(actor, title);
        if (performer.isEmpty()) return;
        track.setPerformer(performer);
        track.setSongTitle(pureSongTitle(title, performer));
    }
/** 容器整体判定核心（纯逻辑，可单测）：入参为记录与详情的选集计数形态，门序同 isContainerTrack。 */
    public static boolean isContainerTrackCounts(@Nullable InterfaceMusicTrack track, @Nullable List<Integer> playablePerFlag, boolean hasNonSelfChild) {
        if (track == null) return isContainerCounts(playablePerFlag, hasNonSelfChild);
        if (track.isContainerRow()) return true;
        if (!track.getEpisode().isEmpty()) return false;
        return isContainerCounts(playablePerFlag, hasNonSelfChild);
    }
/**
     * 数字占位名判定（升级版68 第 2 件第 6 点，与播放器层 isAudioQueuePlaceholderName
     * 同一口径、全串锚定）。位数不限：播放器层旧正则只认 1–4 位（%02d 形态），而站给的
     * 数字歌曲 ID 常是 9 位——音乐层旧口径认任意位纯数字，两层统一取并集（任意位纯
     * 数字＋带尾随标点/P 前缀的序号形），免得同一个「314563313」在两层结论相反。
     */
    private static final java.util.regex.Pattern PLACEHOLDER_TITLE = java.util.regex.Pattern.compile(
            "(?i)^(?:\\[?p\\s*0*\\d+\\]?|0*\\d+)[.．、_\\-\\s]*$");

    /**
     * 一段文字是不是纯序号占位名（升级版68 第 2 件第 6 点，纯逻辑）：「01」「01.」「01、」
     * 「P01」这类只有序号、没有歌名的形态。音乐层与播放器层此前各有一份判定且结论相反
     * （「01.」在音乐层算可用、在播放器层算占位），现统一到这一份：全串锚定匹配，
     * 「01 歌名」「歌名 01」这类带真题的串不命中、不受影响。
     */
    public static boolean isPlaceholderSongTitle(@Nullable String title) {
        if (title == null) return false;
        return PLACEHOLDER_TITLE.matcher(title.trim()).matches();
    }
/**
     * 一段文字能不能当歌名用（升级版57 第 1 条，纯逻辑）：非空且不是序号占位名。
     * 蛋播这类站的选集名本身就是歌曲编号（纯数字），条目名有时也只是编号——
     * 纯数字串是身份编号、不是歌名，拿它当标题显示与歌词检索都会变质；
     * 与播放器内 audioQueueEpisodeName 对纯数字选集名的既有口径一致（纯数字 → 回退条目名）。
     * 升级版68 起占位判定与播放器层统一（见 isPlaceholderSongTitle）。
     */
    public static boolean isUsableSongTitle(@Nullable String title) {
        if (title == null) return false;
        String value = title.trim();
        if (value.isEmpty()) return false;
        return !isPlaceholderSongTitle(value);
    }
/**
     * 队列行标题修复（升级版57 第 1 条，纯逻辑）：选集标题能当歌名用就原样保留；
     * 是纯数字编号/空时，先用入口带来的真歌名（列表行/存储曲目上的名字，entryName），
     * 再退条目名（vodName）；两者都不可用时保留原值（没有更好的来源，不臆造）。
     * 只修显示标题，选集原始名（name，定位/接续寻址用）永不经本函数改动。
     */
    @NonNull
    public static String repairEpisodeTitle(@Nullable String episodeTitle, @Nullable String vodName, @Nullable String entryName) {
        if (isUsableSongTitle(episodeTitle)) return episodeTitle;
        if (isUsableSongTitle(entryName)) return entryName;
        if (isUsableSongTitle(vodName)) return vodName;
        return episodeTitle == null ? "" : episodeTitle;
    }
/**
     * 分行标题修复的可用范围（升级版68 第 2 件第 3/4 点，纯逻辑）：条目名（容器名）冒充
     * 歌名是批量错位的源头，候选的使用必须限定范围——当前行（被点/在播的那首，入口名
     * 与条目名都可作候选，因为入口名由用户点按背书、单曲形态下条目名即歌名）；
     * 非当前行只在整表只有一行时许用条目名（单行时当前行概念退化、无别首可错位）；
     * 其余情形一律保留原题，宁可显序号也不许全行同名。只修显示标题，不动寻址三件套。
     */
    @NonNull
    public static String repairQueueRowTitle(@Nullable String episodeTitle, @Nullable String vodName, @Nullable String entryName, boolean currentRow, int rowCount) {
        if (currentRow) return repairEpisodeTitle(episodeTitle, vodName, entryName);
        if (rowCount == 1) return repairEpisodeTitle(episodeTitle, vodName, "");
        return episodeTitle == null ? "" : episodeTitle;
    }
/**
     * 页内队列标题表种子（升级版68 第 2 件第 1 点，纯逻辑）：详情落地时给原生选集算显示题——
     * 该线路只有一集（单曲形态，条目名即歌名）或这一行就是被点行时，许用入口名/条目名修复
     * 占位题；多集线路的其余行保留原分集名，防容器名批量冒充。与 repairQueueRowTitle 的
     * 差别只在单集线路时入口名也可作候选（被点行必在本线路内，入口名对它有背书）。
     */
    @NonNull
    public static String pageQueueTitle(@Nullable String episodeTitle, @Nullable String vodName, @Nullable String entryName, boolean clickedRow, int flagSize) {
        if (flagSize == 1 || clickedRow) return repairEpisodeTitle(episodeTitle, vodName, entryName);
        return episodeTitle == null ? "" : episodeTitle;
    }
/**
     * 只取一条线路的选集行（升级版57 第 1 条，纯逻辑）：播放队列与详情页同口径——
     * 详情页一次只展示/播放被选线路的选集，队列若把全部线路（音质档）同歌行全量并入，
     * 同一首歌会按档数重复（蛋播案：1 首歌 × 3 档 = 3 行编号）。
     * flag 为空或对不上任何行时取第一条出现的线路；入参行对象原样保留（引用不变）。
     */
    @NonNull
    public static List<EpisodeRow> rowsOfFlag(@Nullable List<EpisodeRow> rows, @Nullable String flag) {
        List<EpisodeRow> out = new ArrayList<>();
        if (rows == null || rows.isEmpty()) return out;
        String target = flag == null ? "" : flag;
        if (!target.isEmpty()) {
            boolean found = false;
            for (EpisodeRow row : rows) if (row != null && target.equals(row.flag)) {
                found = true;
                break;
            }
            if (!found) target = "";
        }
        if (target.isEmpty()) {
            for (EpisodeRow row : rows) if (row != null) {
                target = row.flag;
                break;
            }
        }
        for (EpisodeRow row : rows) if (row != null && target.equals(row.flag)) out.add(row);
        return out;
    }
/** 在行表里按线路＋地址＋原始名定位一行（升级版57 第 1 条，纯逻辑）；找不到返回 -1。 */
    public static int indexOfRow(@Nullable List<EpisodeRow> rows, @Nullable String flag, @Nullable String episodeId, @Nullable String name) {
        if (rows == null) return -1;
        String f = flag == null ? "" : flag;
        String id = episodeId == null ? "" : episodeId;
        String n = name == null ? "" : name;
        for (int i = 0; i < rows.size(); i++) {
            EpisodeRow row = rows.get(i);
            if (row != null && f.equals(row.flag) && id.equals(row.episodeId) && n.equals(row.name)) return i;
        }
        return -1;
    }
/**
     * 列表曲目在详情行表里的分级定位（升级版72 规矩一，纯逻辑）：存储曲目只带
     * 线路名（playFlag）＋选集名（episodeName）两样材料，没有地址，凑不齐
     * indexOfRow 的三元组全等（旧 jumpToListTrack 传 null/null 恒 -1、静默落
     * 第一行，正是罪③）。分级口径：①选集名非空且有同名行——恰一行取之；
     * 多行优先线路相符者（相符唯一取之、多者取首个相符）、无相符取首个同名
     * （同名即同歌，档差可接受）；②选集名为空或无同名行——全表仅一行取之、
     * 或 playFlag 所指线路仅一行取之；③其余返回 -1（调用方宁可不播不许播错）。
     * null 入参一律归一空串，rows 为 null/空返回 -1。
     */
    public static int locateListTrackRow(@Nullable List<EpisodeRow> rows, @Nullable String playFlag, @Nullable String episodeName) {
        if (rows == null || rows.isEmpty()) return -1;
        String flag = playFlag == null ? "" : playFlag;
        String name = episodeName == null ? "" : episodeName;
        if (!name.isEmpty()) {
            int firstNamed = -1;
            int namedCount = 0;
            int firstFlagged = -1;
            int flaggedCount = 0;
            for (int i = 0; i < rows.size(); i++) {
                EpisodeRow row = rows.get(i);
                if (row == null || !name.equals(row.name)) continue;
                if (firstNamed < 0) firstNamed = i;
                namedCount++;
                if (flag.equals(row.flag)) {
                    if (firstFlagged < 0) firstFlagged = i;
                    flaggedCount++;
                }
            }
            if (namedCount == 1) return firstNamed;
            if (namedCount > 1) return flaggedCount > 0 ? firstFlagged : firstNamed;
        }
        int onlyRow = -1;
        int rowCount = 0;
        int onlyFlagged = -1;
        int flaggedRows = 0;
        for (int i = 0; i < rows.size(); i++) {
            EpisodeRow row = rows.get(i);
            if (row == null) continue;
            if (onlyRow < 0) onlyRow = i;
            rowCount++;
            if (flag.equals(row.flag)) {
                if (onlyFlagged < 0) onlyFlagged = i;
                flaggedRows++;
            }
        }
        if (rowCount == 1) return onlyRow;
        if (flaggedRows == 1) return onlyFlagged;
        return -1;
    }
/** 第一集的原始名（详情路线打开播放器时定位第一集用）；列表为空或无有效行时返回空串。 */
    public static String firstEpisodeName(List<EpisodeRow> rows) {
        if (rows == null) return "";
        for (EpisodeRow row : rows) {
            if (row != null && !row.episodeId.isEmpty()) return row.name;
        }
        return "";
    }
/**
     * 表演者候选的净化（升级版69 第 1 件，纯逻辑）：能进结构化表演者位的只有真歌手——
     * 空、纯序号占位名（「01」「P01」，与 isPlaceholderSongTitle 同口径）、网址、
     * 与显示全串一字不差的串（那是标题不是歌手）一律判废返回空串。
     * 分集名/占位名进 artist 位正是洛雪续播「artist=01」污染的成因，本函数是写入侧的闸。
     */
    @NonNull
    public static String sanitizePerformer(@Nullable String candidate, @Nullable String rowTitle) {
        String value = candidate == null ? "" : candidate.trim();
        if (value.isEmpty()) return "";
        if (isPlaceholderSongTitle(value)) return "";
        if (value.startsWith("http://") || value.startsWith("https://")) return "";
        String title = rowTitle == null ? "" : rowTitle.trim();
        if (!title.isEmpty() && value.equals(title)) return "";
        return value;
    }
/**
     * 已知表演者时剥纯歌名（升级版69 第 1 件，纯逻辑）：显示串里恰好含「表演者」这一
     * 已知片段（「歌名 - 表演者」或「表演者 - 歌名」）时剥掉它得纯歌名；表演者未知、
     * 或串里根本没有这一片段时原样返回——本函数不猜分隔符另一侧是谁（「歌名 - 专辑」
     * 型串在表演者未知时整串保留，绝不把专辑名拆成歌手）。
     */
    @NonNull
    public static String pureSongTitle(@Nullable String title, @Nullable String performer) {
        String value = title == null ? "" : title.trim();
        String artist = performer == null ? "" : performer.trim();
        if (value.isEmpty() || artist.isEmpty() || value.equals(artist)) return value;
        for (String separator : new String[]{" - ", " – ", " — ", "-", "–", "—"}) {
            if (value.endsWith(separator + artist)) {
                String pure = value.substring(0, value.length() - separator.length() - artist.length()).trim();
                if (!pure.isEmpty()) return pure;
            }
            if (value.startsWith(artist + separator)) {
                String pure = value.substring(artist.length() + separator.length()).trim();
                if (!pure.isEmpty()) return pure;
            }
        }
        return value;
    }
/** 歌单页的一行：线路名＋选集地址＋显示标题＋选集原始名（详情路线定位第一集用）。 */
    public static class EpisodeRow {
        public final String flag;
        public final String episodeId;
        public final String title;
        public final String name;
        /**
         * 升级版69 第 1 件：结构化身份——纯歌名与真歌手，作为成对字段随行携带，
         * 不再靠到取词时从显示串按分隔符猜拆。来源只许结构化渠道：详情条目的
         * 演员字段、洛雪曲目自带的歌手、播放页舞台当时已坐实的身份（capture 时
         * 快照）；无可信来源时留空（空即走旧链，不臆造）。旧构造与旧落盘 JSON
         * 无此二字段时恒空，向后兼容。
         */
        public final String songTitle;
        public final String performer;

        public EpisodeRow(String flag, String episodeId, String title, String name) {
            this(flag, episodeId, title, name, "", "");
        }

        public EpisodeRow(String flag, String episodeId, String title, String name, String songTitle, String performer) {
            this.flag = flag == null ? "" : flag;
            this.episodeId = episodeId == null ? "" : episodeId;
            this.title = title == null ? "" : title;
            this.name = name == null ? "" : name;
            this.songTitle = songTitle == null ? "" : songTitle;
            this.performer = sanitizePerformer(performer, this.title);
        }

        /** 带上结构化身份的新行（寻址三件套与显示标题逐字不变，只补身份二字段）。
         * 传入的歌名若仍含已知表演者片段，在此一并剥纯，保证 songTitle 恒为纯歌名。 */
        public EpisodeRow withIdentity(String songTitle, String performer) {
            String artist = sanitizePerformer(performer, title);
            String pure = songTitle == null ? "" : songTitle.trim();
            if (pure.isEmpty()) pure = pureSongTitle(title, artist);
            else pure = pureSongTitle(pure, artist);
            return new EpisodeRow(flag, episodeId, title, name, pure, artist);
        }

        /** 是否已带结构化身份（纯歌名或真歌手任一在手即算，消费侧据此弃用猜拆链）。 */
        public boolean hasStructuredIdentity() {
            return !songTitle.isEmpty() || !performer.isEmpty();
        }
    }
}
