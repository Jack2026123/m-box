package com.fongmi.android.tv.music;

/**
 * 洛雪五家搜索的写死常量集中区（升级版65）：盐、设备号、客户端参数、伪装 UA、固定密钥
 * 全部只许出现在这一个文件里——它们都是「抄洛雪官方源码（lx-music-mobile 的 musicSdk）过来就能用、
 * 但平台一换策略就集体失效」的易碎品，集中放便于日后一处替换，不许散落到业务代码。
 * 出处逐项标注了洛雪仓库里的原文件。
 */
public class LxSearchConstants {

    private LxSearchConstants() {
    }

    // ---- kw 酷我（kw/musicSearch.js）----
    public static final String KW_SEARCH_URL = "http://search.kuwo.cn/r.s";
    public static final String KW_UID = "794762570";
    public static final String KW_VER = "kwplayer_ar_9.2.2.1";
    public static final int KW_LIMIT = 30;

    // ---- kg 酷狗（kg/musicSearch.js，搜索本身无签名）----
    public static final String KG_SEARCH_URL = "https://songsearch.kugou.com/song_search_v2";
    public static final int KG_LIMIT = 30;

    // ---- tx QQ（tx/musicSearch.js + tx/utils/index.js + tx/utils/crypto.js）----
    public static final String TX_SEARCH_URL = "https://u.y.qq.com/cgi-bin/musics.fcg";
    public static final String TX_UA = "QQMusic 14090508(android 12)";
    public static final int TX_LIMIT = 50;
    /** comm 里写死的客户端字段（tx/musicSearch.js）；登录令牌三项恒为空串——匿名搜索，只用公开参数，不带任何账号凭据。 */
    public static final String TX_COMM_GUID = "1F70E520B2EAA7D25E11760783C53CA9";
    public static final String TX_COMM_WID = "7223299733393904640";
    /** zzc 签名的固定下标表与扰码表（tx/utils/crypto.js，纯变换、无密钥）。 */
    public static final int[] TX_ZZC_PART1_INDEXES = {23, 14, 6, 36, 16, 40, 7, 19};
    public static final int[] TX_ZZC_PART2_INDEXES = {16, 1, 32, 12, 19, 27, 8, 5};
    public static final int[] TX_ZZC_SCRAMBLE = {89, 39, 179, 150, 218, 82, 58, 252, 177, 52, 186, 123, 120, 64, 242, 133, 143, 161, 121, 179};

    // ---- wy 网易（wy/musicSearch.js + wy/utils/index.js + wy/utils/crypto.js，走 eapi）----
    public static final String WY_EAPI_URL = "http://interface.music.163.com/eapi/batch";
    public static final String WY_SEARCH_PATH = "/api/search/song/list/page";
    public static final String WY_UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/60.0.3112.90 Safari/537.36";
    public static final String WY_ORIGIN = "https://music.163.com";
    /** eapi 固定密钥（wy/utils/crypto.js 的 eapiKey，业内公开多年的网易云固定参数）。 */
    public static final String WY_EAPI_KEY = "e82ckenh8dichen8";
    /** eapi 报文里的固定分隔盐串（wy/utils/crypto.js 的 eapi 函数）。 */
    public static final String WY_EAPI_SALT = "36cd479b6b5";
    public static final int WY_LIMIT = 30;

    // ---- mg 咪咕（mg/musicSearch.js 的 createSignature 与 musicSearch）----
    public static final String MG_SEARCH_URL = "https://jadeite.migu.cn/music_search/v3/search/searchAll";
    public static final String MG_DEVICE_ID = "963B7AA0D21511ED807EE5846EC87D20";
    /** 签名拼串里的两段固定盐（mg/musicSearch.js createSignature）。 */
    public static final String MG_SIGN_SALT_A = "6cdc72a439cef99a3418d2a78aa28c73";
    public static final String MG_SIGN_SALT_B = "d16148780a1dcc7408e06336b98cfd50";
    public static final String MG_SIGN_APP = "yyapp2";
    public static final String MG_CHANNEL = "0146921";
    public static final String MG_UI_VERSION = "A_music_3.6.1";
    public static final String MG_UA = "Mozilla/5.0 (Linux; U; Android 11.0.0; zh-cn; MI 11 Build/OPR1.170623.032) AppleWebKit/534.30 (KHTML, like Gecko) Version/4.0 Mobile Safari/534.30";
    /** searchSwitch 参数的 URL 编码原文（mg/musicSearch.js 里写死的串）。 */
    public static final String MG_SEARCH_SWITCH_ENCODED = "%7B%22song%22%3A1%2C%22album%22%3A0%2C%22singer%22%3A0%2C%22tagSong%22%3A1%2C%22mvSong%22%3A0%2C%22bestShow%22%3A1%2C%22songlist%22%3A0%2C%22lyricSong%22%3A0%7D";
    public static final int MG_LIMIT = 20;

    // ---- 歌手线（升级版66 第 5 条：歌手搜索/歌手歌曲/歌手专辑/专辑歌曲，五家各自官方接口）----
    /** kw 歌手线与歌曲搜索同域 search.kuwo.cn：歌手搜索走 ft=artist 的 JSON 路，歌手歌曲/专辑歌曲走 stype 路（objStr 格式，见 LxKwObjStr）。 */
    public static final String KW_RS_URL = "http://search.kuwo.cn/r.s";
    public static final String KW_STARHEADS_BASE = "http://img1.kuwo.cn/star/starheads/";
    public static final String KW_ALBUMCOVER_BASE = "https://img2.kuwo.cn/star/albumcover/";
    /** kg 歌手线（mobilecdn/mobiles 的 v3/v5 singer 路，无签名）。 */
    public static final String KG_SINGER_SEARCH_URL = "http://mobilecdn.kugou.com/api/v3/search/singer";
    public static final String KG_SINGER_INFO_URL = "http://mobiles.kugou.com/api/v5/singer/info";
    public static final String KG_SINGER_SONG_URL = "http://mobilecdn.kugou.com/api/v3/singer/song";
    public static final String KG_SINGER_ALBUM_URL = "http://mobilecdn.kugou.com/api/v3/singer/album";
    public static final String KG_ALBUM_SONG_URL = "http://mobiles.kugou.com/api/v3/album/song";
    /** tx 歌手线与歌曲搜索同走 musicu（同 zzc 签名）：search_type 1=歌手、2=专辑；歌手歌曲/专辑歌曲走 web 模块。 */
    public static final int TX_SEARCH_TYPE_SINGER = 1;
    public static final int TX_SEARCH_TYPE_ALBUM = 2;
    public static final String TX_SINGER_MODULE = "music.web_singer_info_svr";
    public static final String TX_SINGER_METHOD = "get_singer_detail_info";
    public static final String TX_ALBUM_MODULE = "music.musichallAlbum.AlbumSongList";
    public static final String TX_ALBUM_METHOD = "GetAlbumSongList";
    public static final int SINGER_LIMIT = 30;
    /** wy 歌手线与歌曲搜索同走 eapi：cloudsearch type=100 是歌手档；artist/album 路径如下。 */
    public static final String WY_CLOUDSEARCH_PATH = "/api/cloudsearch/pc";
    public static final String WY_ARTIST_SONGS_PATH = "/api/v1/artist/songs";
    public static final String WY_ARTIST_ALBUMS_PREFIX = "/api/artist/albums/";
    public static final String WY_ALBUM_PREFIX = "/api/v1/album/";
    /** mg 歌手线与歌曲搜索同走 searchAll（同签名）：searchSwitch 切 singer/album 档的 URL 编码原文。 */
    public static final String MG_SEARCH_SWITCH_SINGER_ENCODED = "%7B%22song%22%3A0%2C%22album%22%3A0%2C%22singer%22%3A1%2C%22tagSong%22%3A0%2C%22mvSong%22%3A0%2C%22bestShow%22%3A0%2C%22songlist%22%3A0%2C%22lyricSong%22%3A0%7D";
    public static final String MG_SEARCH_SWITCH_ALBUM_ENCODED = "%7B%22song%22%3A0%2C%22album%22%3A1%2C%22singer%22%3A0%2C%22tagSong%22%3A0%2C%22mvSong%22%3A0%2C%22bestShow%22%3A0%2C%22songlist%22%3A0%2C%22lyricSong%22%3A0%7D";
    public static final String MG_ALBUM_SONG_URL = "http://app.c.nf.migu.cn/MIGUM2.0/v1.0/content/queryAlbumSong";

    /** 五家平台 id 的固定展示顺序（洛雪聚合清单序：kw/kg/tx/wy/mg 在洛雪里为 kw,kg,tx,wy,mg）。 */
    public static final String[] PLATFORM_ORDER = {"kw", "kg", "tx", "wy", "mg"};

    /** 平台 id → 中文名（分栏与提示用）。 */
    public static String platformName(String platform) {
        if (platform == null) return "";
        switch (platform) {
            case "kw":
                return "酷我";
            case "kg":
                return "酷狗";
            case "tx":
                return "QQ音乐";
            case "wy":
                return "网易云";
            case "mg":
                return "咪咕";
            default:
                return platform;
        }
    }
}
