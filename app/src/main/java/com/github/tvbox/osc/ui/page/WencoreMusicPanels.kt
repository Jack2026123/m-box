package com.github.tvbox.osc.ui.page

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.tvbox.osc.music.LxDiscover
import com.github.tvbox.osc.music.MusicSong
import com.github.tvbox.osc.music.MusicSourceKind
import com.github.tvbox.osc.music.MusicStore
import com.github.tvbox.osc.music.WencoreMusicBridge
import kotlinx.coroutines.launch

/**
 * wencore 引擎的三个音乐面板（歌手 / 榜单·歌单 / MF 推荐）。
 *
 * 全部只调 WencoreMusicBridge 的 suspend 函数；回来的歌已经是 AVBox MusicSong，
 * 点播直接走 MusicHomePage 传进来的 onPlaySongs（现有起播链路，不另起炉灶）。
 * 每一步网络调用都包 runCatching，失败只 toast，不崩页。
 */
enum class WencorePanelKind { SINGER, BROWSE, MF_BROWSE }

@Composable
fun WencoreMusicPanel(
    kind: WencorePanelKind,
    initialPlatform: String,
    contentPadding: PaddingValues,
    onPlaySongs: (List<MusicSong>, Int) -> Unit,
    onBack: () -> Unit,
) {
    when (kind) {
        WencorePanelKind.SINGER -> WencoreSingerPanel(initialPlatform, contentPadding, onPlaySongs, onBack)
        WencorePanelKind.BROWSE -> WencoreBrowsePanel(initialPlatform, contentPadding, onPlaySongs, onBack)
        WencorePanelKind.MF_BROWSE -> WencoreMfPanel(contentPadding, onPlaySongs, onBack)
    }
}

// ================================================================ 通用小件

@Composable
private fun WencoreTopBar(title: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "‹ 返回",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.clickable(onClick = onBack),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun WencoreSectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
}

@Composable
private fun WencorePlatformChips(
    platforms: List<String>,
    selected: String,
    onSelect: (String) -> Unit,
) {
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(items = platforms, key = { it }) { p ->
            Surface(
                shape = RoundedCornerShape(50),
                color = if (p == selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                modifier = Modifier.clickable { onSelect(p) },
            ) {
                Text(
                    text = LxDiscover.platformName(p),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (p == selected) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun WencoreLoadingRow() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(24.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text(
            text = "正在加载…",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun WencoreHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun WencoreSongRow(song: MusicSong, onPlay: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 3.dp)
            .clickable(onClick = onPlay),
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(
                text = song.title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (song.subtitle.isNotBlank() || song.durationText.isNotBlank()) {
                Text(
                    text = listOf(song.subtitle, song.durationText)
                        .filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun WencoreSimpleRow(title: String, subtitle: String, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 3.dp)
            .clickable(onClick = onClick),
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

// ================================================================ 1. 歌手

@Composable
private fun WencoreSingerPanel(
    initialPlatform: String,
    contentPadding: PaddingValues,
    onPlaySongs: (List<MusicSong>, Int) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val platforms = remember { WencoreMusicBridge.singerPlatforms() }

    var platform by remember { mutableStateOf(if (initialPlatform in platforms) initialPlatform else platforms.firstOrNull().orEmpty()) }
    var keyword by remember { mutableStateOf("") }
    var singers by remember { mutableStateOf<List<WencoreMusicBridge.BridgeSinger>>(emptyList()) }
    var singerPage by remember { mutableStateOf(1) }
    var singerHasMore by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }

    var selectedSinger by remember { mutableStateOf<WencoreMusicBridge.BridgeSinger?>(null) }
    var singerSongs by remember { mutableStateOf<List<MusicSong>>(emptyList()) }
    var songPage by remember { mutableStateOf(1) }
    var songHasMore by remember { mutableStateOf(false) }
    var singerAlbums by remember { mutableStateOf<List<WencoreMusicBridge.BridgeAlbum>>(emptyList()) }
    var detailLoading by remember { mutableStateOf(false) }

    var selectedAlbum by remember { mutableStateOf<WencoreMusicBridge.BridgeAlbum?>(null) }
    var albumSongs by remember { mutableStateOf<List<MusicSong>>(emptyList()) }
    var albumPage by remember { mutableStateOf(1) }
    var albumHasMore by remember { mutableStateOf(false) }

    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    fun doSearch() {
        val q = keyword.trim()
        if (q.isEmpty()) {
            toast("输入歌手名")
            return
        }
        selectedSinger = null
        selectedAlbum = null
        loading = true
        scope.launch {
            val result = runCatching {
                WencoreMusicBridge.searchSingers(platform, q, 1)
            }
            result.fold(
                onSuccess = { page ->
                    singers = page.singers
                    singerPage = 1
                    singerHasMore = page.hasMore
                    searched = true
                },
                onFailure = { th -> toast("搜歌手失败：" + (th.message ?: th.javaClass.simpleName)) },
            )
            loading = false
        }
    }

    fun loadMoreSingers() {
        if (loading || !singerHasMore) return
        val q = keyword.trim()
        if (q.isEmpty()) return
        val next = singerPage + 1
        loading = true
        scope.launch {
            val result = runCatching {
                WencoreMusicBridge.searchSingers(platform, q, next)
            }
            result.fold(
                onSuccess = { page ->
                    val existing = singers.map { it.platform + "|" + it.id }.toHashSet()
                    singers = singers + page.singers.filter { existing.add(it.platform + "|" + it.id) }
                    singerPage = next
                    singerHasMore = page.hasMore
                },
                onFailure = { th -> toast("加载失败：" + (th.message ?: th.javaClass.simpleName)) },
            )
            loading = false
        }
    }

    fun openSinger(singer: WencoreMusicBridge.BridgeSinger) {
        selectedSinger = singer
        selectedAlbum = null
        detailLoading = true
        scope.launch {
            val info = runCatching {
                WencoreMusicBridge.singerInfo(platform, singer)
            }.getOrNull() ?: singer
            val songs = runCatching {
                WencoreMusicBridge.singerSongs(platform, info, 1)
            }
            val albums = runCatching {
                WencoreMusicBridge.singerAlbums(platform, info, 1)
            }
            songs.fold(
                onSuccess = { page ->
                    singerSongs = page.songs
                    songPage = 1
                    songHasMore = page.hasMore
                },
                onFailure = { th -> toast("拉歌手歌曲失败：" + (th.message ?: th.javaClass.simpleName)) },
            )
            albums.fold(
                onSuccess = { page -> singerAlbums = page.albums },
                onFailure = { },
            )
            detailLoading = false
        }
    }

    fun loadMoreSingerSongs() {
        val singer = selectedSinger ?: return
        if (detailLoading || !songHasMore) return
        val next = songPage + 1
        detailLoading = true
        scope.launch {
            val result = runCatching {
                WencoreMusicBridge.singerSongs(platform, singer, next)
            }
            result.fold(
                onSuccess = { page ->
                    val existing = singerSongs.map { it.dedupeKey }.toHashSet()
                    singerSongs = singerSongs + page.songs.filter { existing.add(it.dedupeKey) }
                    songPage = next
                    songHasMore = page.hasMore
                },
                onFailure = { th -> toast("加载失败：" + (th.message ?: th.javaClass.simpleName)) },
            )
            detailLoading = false
        }
    }

    fun openAlbum(album: WencoreMusicBridge.BridgeAlbum) {
        selectedAlbum = album
        detailLoading = true
        scope.launch {
            val result = runCatching {
                WencoreMusicBridge.albumSongs(platform, album, 1)
            }
            result.fold(
                onSuccess = { page ->
                    albumSongs = page.songs
                    albumPage = 1
                    albumHasMore = page.hasMore
                },
                onFailure = { th -> toast("拉专辑歌曲失败：" + (th.message ?: th.javaClass.simpleName)) },
            )
            detailLoading = false
        }
    }

    fun loadMoreAlbumSongs() {
        val album = selectedAlbum ?: return
        if (detailLoading || !albumHasMore) return
        val next = albumPage + 1
        detailLoading = true
        scope.launch {
            val result = runCatching {
                WencoreMusicBridge.albumSongs(platform, album, next)
            }
            result.fold(
                onSuccess = { page ->
                    val existing = albumSongs.map { it.dedupeKey }.toHashSet()
                    albumSongs = albumSongs + page.songs.filter { existing.add(it.dedupeKey) }
                    albumPage = next
                    albumHasMore = page.hasMore
                },
                onFailure = { th -> toast("加载失败：" + (th.message ?: th.javaClass.simpleName)) },
            )
            detailLoading = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding),
    ) {
        val album = selectedAlbum
        val singer = selectedSinger
        when {
            album != null -> {
                WencoreTopBar(title = album.name, onBack = { selectedAlbum = null })
                WencoreHint(album.singerName.ifBlank { "专辑" })
                if (detailLoading && albumSongs.isEmpty()) {
                    WencoreLoadingRow()
                } else if (albumSongs.isEmpty()) {
                    WencoreHint("这张专辑没有拉到歌曲")
                } else {
                    LazyColumn(modifier = Modifier.weight(1f)) {
                        itemsIndexed(items = albumSongs, key = { i, s -> s.dedupeKey + "_" + i }) { index, song ->
                            WencoreSongRow(song) { onPlaySongs(albumSongs, index) }
                        }
                        if (albumHasMore) {
                            item {
                                TextButton(
                                    onClick = { loadMoreAlbumSongs() },
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text("加载更多") }
                            }
                        }
                    }
                }
            }

            singer != null -> {
                WencoreTopBar(title = singer.name, onBack = { selectedSinger = null })
                if (detailLoading && singerSongs.isEmpty() && singerAlbums.isEmpty()) {
                    WencoreLoadingRow()
                } else {
                    LazyColumn(modifier = Modifier.weight(1f)) {
                        item { WencoreSectionTitle("歌曲") }
                        if (singerSongs.isEmpty()) {
                            item { WencoreHint("这位歌手没有拉到歌曲") }
                        } else {
                            itemsIndexed(items = singerSongs, key = { i, s -> s.dedupeKey + "_" + i }) { index, song ->
                                WencoreSongRow(song) { onPlaySongs(singerSongs, index) }
                            }
                            if (songHasMore) {
                                item {
                                    TextButton(
                                        onClick = { loadMoreSingerSongs() },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) { Text("加载更多歌曲") }
                                }
                            }
                        }
                        item { WencoreSectionTitle("专辑") }
                        if (singerAlbums.isEmpty()) {
                            item { WencoreHint("暂无专辑") }
                        } else {
                            items(items = singerAlbums, key = { it.platform + "|" + it.id }) { alb ->
                                WencoreSimpleRow(
                                    title = alb.name,
                                    subtitle = listOf(alb.singerName, if (alb.songCount >= 0) alb.songCount.toString() + " 首" else "").filter { it.isNotBlank() }.joinToString(" · "),
                                    onClick = { openAlbum(alb) },
                                )
                            }
                        }
                    }
                }
            }

            else -> {
                WencoreTopBar(title = "歌手", onBack = onBack)
                WencorePlatformChips(platforms = platforms, selected = platform, onSelect = { platform = it })
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = keyword,
                        onValueChange = { keyword = it },
                        label = { Text("搜歌手") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = { doSearch() }) { Text("搜索") }
                }
                Spacer(Modifier.height(10.dp))
                if (loading && singers.isEmpty()) {
                    WencoreLoadingRow()
                } else if (!searched) {
                    WencoreHint("输入歌手名搜索，点歌手看他的歌曲和专辑")
                } else if (singers.isEmpty()) {
                    WencoreHint("没搜到歌手，换个名字或平台试试")
                } else {
                    LazyColumn(modifier = Modifier.weight(1f)) {
                        items(items = singers, key = { it.platform + "|" + it.id }) { s ->
                            WencoreSimpleRow(
                                title = s.name,
                                subtitle = listOf(
                                    LxDiscover.platformName(s.platform),
                                    if (s.songCount >= 0) s.songCount.toString() + " 首歌" else "",
                                    if (s.albumCount >= 0) s.albumCount.toString() + " 张专辑" else "",
                                ).filter { it.isNotBlank() }.joinToString(" · "),
                                onClick = { openSinger(s) },
                            )
                        }
                        if (singerHasMore) {
                            item {
                                TextButton(
                                    onClick = { loadMoreSingers() },
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text("加载更多歌手") }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ================================================================ 2. 榜单·歌单

@Composable
private fun WencoreBrowsePanel(
    initialPlatform: String,
    contentPadding: PaddingValues,
    onPlaySongs: (List<MusicSong>, Int) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val platforms = remember { LxDiscover.ALL_PLATFORMS }

    var platform by remember { mutableStateOf(if (initialPlatform in platforms) initialPlatform else platforms.first()) }
    var boards by remember { mutableStateOf<List<WencoreMusicBridge.BridgeBoardCard>>(emptyList()) }
    var recommend by remember { mutableStateOf<List<WencoreMusicBridge.BridgePlaylistCard>>(emptyList()) }
    var hot by remember { mutableStateOf<List<WencoreMusicBridge.BridgePlaylistCard>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }

    var detailTitle by remember { mutableStateOf("") }
    var detailSongs by remember { mutableStateOf<List<MusicSong>>(emptyList()) }
    var detailPage by remember { mutableStateOf(1) }
    var detailHasMore by remember { mutableStateOf(false) }
    var detailLoading by remember { mutableStateOf(false) }
    // 详情正在看哪一张（榜单用 boardId、歌单用 playlistId，二选一）
    var detailBoardId by remember { mutableStateOf<String?>(null) }
    var detailPlaylistId by remember { mutableStateOf<String?>(null) }

    var playlistKeyword by remember { mutableStateOf("") }
    var searchedPlaylists by remember { mutableStateOf<List<WencoreMusicBridge.BridgePlaylistCard>>(emptyList()) }
    var playlistSearched by remember { mutableStateOf(false) }

    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    fun openBoard(board: WencoreMusicBridge.BridgeBoardCard) {
        detailTitle = board.name
        detailBoardId = board.id
        detailPlaylistId = null
        detailLoading = true
        scope.launch {
            val result = runCatching {
                WencoreMusicBridge.browseBoardSongs(platform, board.id, 1)
            }
            result.fold(
                onSuccess = { page ->
                    detailSongs = page.songs
                    detailPage = 1
                    detailHasMore = page.hasMore
                },
                onFailure = { th -> toast("拉榜单歌曲失败：" + (th.message ?: th.javaClass.simpleName)) },
            )
            detailLoading = false
        }
    }

    fun openPlaylist(card: WencoreMusicBridge.BridgePlaylistCard) {
        detailTitle = card.name
        detailPlaylistId = card.id
        detailBoardId = null
        detailLoading = true
        scope.launch {
            val result = runCatching {
                WencoreMusicBridge.browsePlaylistDetail(platform, card.id, 1)
            }
            result.fold(
                onSuccess = { detail ->
                    detailSongs = detail.songs
                    detailPage = 1
                    detailHasMore = detail.hasMore
                },
                onFailure = { th -> toast("拉歌单失败：" + (th.message ?: th.javaClass.simpleName)) },
            )
            detailLoading = false
        }
    }

    fun loadMoreDetail() {
        if (detailLoading || !detailHasMore) return
        val next = detailPage + 1
        val boardId = detailBoardId
        val playlistId = detailPlaylistId
        detailLoading = true
        scope.launch {
            val result = runCatching {
                if (boardId != null) {
                    WencoreMusicBridge.browseBoardSongs(platform, boardId, next)
                } else {
                    val detail = WencoreMusicBridge.browsePlaylistDetail(platform, playlistId.orEmpty(), next)
                    WencoreMusicBridge.BridgeSongPage(detail.songs, detail.total, detail.hasMore)
                }
            }
            result.fold(
                onSuccess = { page ->
                    val existing = detailSongs.map { it.dedupeKey }.toHashSet()
                    detailSongs = detailSongs + page.songs.filter { existing.add(it.dedupeKey) }
                    detailPage = next
                    detailHasMore = page.hasMore
                },
                onFailure = { th -> toast("加载失败：" + (th.message ?: th.javaClass.simpleName)) },
            )
            detailLoading = false
        }
    }

    fun searchPlaylists() {
        val q = playlistKeyword.trim()
        if (q.isEmpty()) {
            toast("输入歌单关键词")
            return
        }
        loading = true
        scope.launch {
            val result = runCatching {
                WencoreMusicBridge.searchBrowsePlaylists(platform, q, 1)
            }
            result.fold(
                onSuccess = { page ->
                    searchedPlaylists = page.cards
                    playlistSearched = true
                },
                onFailure = { th -> toast("搜歌单失败：" + (th.message ?: th.javaClass.simpleName)) },
            )
            loading = false
        }
    }

    // 切平台就重拉榜单 + 推荐/热门歌单（各平台支持的段不同，不支持的段不渲染）
    LaunchedEffect(platform) {
        detailTitle = ""
        detailSongs = emptyList()
        detailBoardId = null
        detailPlaylistId = null
        searchedPlaylists = emptyList()
        playlistSearched = false
        loading = true
        val b = runCatching { WencoreMusicBridge.browseBoards(platform) }.getOrNull().orEmpty()
        val r = if (WencoreMusicBridge.browseSupports(platform, WencoreMusicBridge.KIND_RECOMMEND)) {
            runCatching { WencoreMusicBridge.browsePlaylists(platform, WencoreMusicBridge.KIND_RECOMMEND, 1) }.getOrNull()?.cards.orEmpty()
        } else {
            emptyList()
        }
        val h = if (WencoreMusicBridge.browseSupports(platform, WencoreMusicBridge.KIND_HOT)) {
            runCatching { WencoreMusicBridge.browsePlaylists(platform, WencoreMusicBridge.KIND_HOT, 1) }.getOrNull()?.cards.orEmpty()
        } else {
            emptyList()
        }
        boards = b
        recommend = r
        hot = h
        loading = false
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding),
    ) {
        if (detailTitle.isNotBlank()) {
            WencoreTopBar(title = detailTitle, onBack = { detailTitle = "" })
            if (detailLoading && detailSongs.isEmpty()) {
                WencoreLoadingRow()
            } else if (detailSongs.isEmpty()) {
                WencoreHint("这张榜单/歌单没有拉到歌曲")
            } else {
                LazyColumn(modifier = Modifier.weight(1f)) {
                    itemsIndexed(items = detailSongs, key = { i, s -> s.dedupeKey + "_" + i }) { index, song ->
                        WencoreSongRow(song) { onPlaySongs(detailSongs, index) }
                    }
                    if (detailHasMore) {
                        item {
                            TextButton(
                                onClick = { loadMoreDetail() },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("加载更多") }
                        }
                    }
                }
            }
            return
        }

        WencoreTopBar(title = "榜单 · 歌单", onBack = onBack)
        WencorePlatformChips(platforms = platforms, selected = platform, onSelect = { platform = it })
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = playlistKeyword,
                onValueChange = { playlistKeyword = it },
                label = { Text("搜歌单") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = { searchPlaylists() }) { Text("搜索") }
        }
        Spacer(Modifier.height(6.dp))
        if (loading && boards.isEmpty() && recommend.isEmpty() && hot.isEmpty() && !playlistSearched) {
            WencoreLoadingRow()
            return
        }
        LazyColumn(modifier = Modifier.weight(1f)) {
            if (playlistSearched) {
                item { WencoreSectionTitle("搜到的歌单") }
                if (searchedPlaylists.isEmpty()) {
                    item { WencoreHint("没搜到歌单，换个关键词试试") }
                } else {
                    items(items = searchedPlaylists, key = { it.platform + "|" + it.id }) { card ->
                        WencoreSimpleRow(
                            title = card.name,
                            subtitle = listOf(card.author, card.playCount).filter { it.isNotBlank() }.joinToString(" · "),
                            onClick = { openPlaylist(card) },
                        )
                    }
                }
            }
            if (boards.isNotEmpty()) {
                item { WencoreSectionTitle("排行榜") }
                items(items = boards, key = { it.platform + "|" + it.id }) { board ->
                    WencoreSimpleRow(title = board.name, subtitle = LxDiscover.platformName(board.platform), onClick = { openBoard(board) })
                }
            }
            if (recommend.isNotEmpty()) {
                item { WencoreSectionTitle("推荐歌单") }
                items(items = recommend, key = { it.platform + "|" + it.id }) { card ->
                    WencoreSimpleRow(
                        title = card.name,
                        subtitle = listOf(card.author, card.playCount).filter { it.isNotBlank() }.joinToString(" · "),
                        onClick = { openPlaylist(card) },
                    )
                }
            }
            if (hot.isNotEmpty()) {
                item { WencoreSectionTitle("热门歌单") }
                items(items = hot, key = { it.platform + "|" + it.id }) { card ->
                    WencoreSimpleRow(
                        title = card.name,
                        subtitle = listOf(card.author, card.playCount).filter { it.isNotBlank() }.joinToString(" · "),
                        onClick = { openPlaylist(card) },
                    )
                }
            }
            if (boards.isEmpty() && recommend.isEmpty() && hot.isEmpty() && !playlistSearched) {
                item { WencoreHint("这个平台榜单与歌单暂不可用，换个平台试试") }
            }
        }
    }
}

// ================================================================ 5. MF 推荐

@Composable
private fun WencoreMfPanel(
    contentPadding: PaddingValues,
    onPlaySongs: (List<MusicSong>, Int) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sources by MusicStore.sources.collectAsState()
    val mfSources = remember(sources) {
        sources.filter { it.kind == MusicSourceKind.MUSIC_FREE && it.enabled && !it.codeMissing }
    }

    var source by remember(mfSources) { mutableStateOf(mfSources.firstOrNull()) }
    var keyword by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<MusicSong>>(emptyList()) }
    var searched by remember { mutableStateOf(false) }

    var tags by remember { mutableStateOf<WencoreMusicBridge.BridgeMfTags?>(null) }
    var selectedTag by remember { mutableStateOf<WencoreMusicBridge.BridgeMfTag?>(null) }
    var sheets by remember { mutableStateOf<WencoreMusicBridge.BridgeSheetPage?>(null) }
    var topLists by remember { mutableStateOf<List<WencoreMusicBridge.BridgeTopList>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }

    var detailTitle by remember { mutableStateOf("") }
    var detailSongs by remember { mutableStateOf<List<MusicSong>>(emptyList()) }
    var detailLoading by remember { mutableStateOf(false) }

    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    fun loadHome() {
        val seat = source ?: return
        detailTitle = ""
        detailSongs = emptyList()
        searched = false
        searchResults = emptyList()
        selectedTag = null
        sheets = null
        loading = true
        scope.launch {
            tags = runCatching { WencoreMusicBridge.mfRecommendTags(seat) }.getOrNull()
            topLists = runCatching { WencoreMusicBridge.mfTopLists(seat) }.getOrNull().orEmpty()
            loading = false
        }
    }

    LaunchedEffect(source) { loadHome() }

    fun doSearch() {
        val seat = source ?: return
        val q = keyword.trim()
        if (q.isEmpty()) {
            toast("输入歌名或歌手")
            return
        }
        detailTitle = ""
        detailSongs = emptyList()
        loading = true
        scope.launch {
            val result = runCatching { WencoreMusicBridge.mfSearch(seat, q, 1) }
            result.fold(
                onSuccess = { page ->
                    searchResults = page.songs
                    searched = true
                },
                onFailure = { th -> toast("MF 搜索失败：" + (th.message ?: th.javaClass.simpleName)) },
            )
            loading = false
        }
    }

    fun openTag(tag: WencoreMusicBridge.BridgeMfTag) {
        val seat = source ?: return
        selectedTag = tag
        loading = true
        scope.launch {
            val result = runCatching { WencoreMusicBridge.mfSheetsByTag(seat, tag.rawJson, 1) }
            result.fold(
                onSuccess = { page -> sheets = page },
                onFailure = { th -> toast("拉推荐歌单失败：" + (th.message ?: th.javaClass.simpleName)) },
            )
            loading = false
        }
    }

    fun openSheet(card: WencoreMusicBridge.BridgePlaylistCard) {
        val seat = source ?: return
        val raw = sheets?.rawById?.get(card.id).orEmpty()
        if (raw.isBlank()) {
            toast("这张歌单没有可回传的原始数据")
            return
        }
        detailTitle = card.name
        detailLoading = true
        scope.launch {
            val result = runCatching { WencoreMusicBridge.mfSheetInfo(seat, raw, 1) }
            result.fold(
                onSuccess = { detail -> detailSongs = detail.songs },
                onFailure = { th -> toast("拉歌单详情失败：" + (th.message ?: th.javaClass.simpleName)) },
            )
            detailLoading = false
        }
    }

    fun openTop(top: WencoreMusicBridge.BridgeTopList) {
        val seat = source ?: return
        detailTitle = top.title
        detailLoading = true
        scope.launch {
            val result = runCatching { WencoreMusicBridge.mfTopListDetail(seat, top, 1) }
            result.fold(
                onSuccess = { page -> detailSongs = page.songs },
                onFailure = { th -> toast("拉榜单失败：" + (th.message ?: th.javaClass.simpleName)) },
            )
            detailLoading = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding),
    ) {
        if (detailTitle.isNotBlank()) {
            WencoreTopBar(title = detailTitle, onBack = { detailTitle = "" })
            if (detailLoading && detailSongs.isEmpty()) {
                WencoreLoadingRow()
            } else if (detailSongs.isEmpty()) {
                WencoreHint("这张歌单/榜单没有拉到歌曲")
            } else {
                LazyColumn(modifier = Modifier.weight(1f)) {
                    itemsIndexed(items = detailSongs, key = { i, s -> s.dedupeKey + "_" + i }) { index, song ->
                        WencoreSongRow(song) { onPlaySongs(detailSongs, index) }
                    }
                }
            }
            return
        }

        WencoreTopBar(title = "MF 推荐", onBack = onBack)
        if (mfSources.isEmpty()) {
            WencoreHint("没有可用的 MusicFree 源：先在源管理里导入插件，并打开 MusicFree 引擎开关")
            return
        }
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(items = mfSources, key = { it.id }) { s ->
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (s.id == source?.id) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    modifier = Modifier.clickable { source = s },
                ) {
                    Text(
                        text = s.name,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (s.id == source?.id) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = keyword,
                onValueChange = { keyword = it },
                label = { Text("搜这个插件的歌") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = { doSearch() }) { Text("搜索") }
        }
        Spacer(Modifier.height(6.dp))
        if (loading && !searched && sheets == null && topLists.isEmpty()) {
            WencoreLoadingRow()
            return
        }
        LazyColumn(modifier = Modifier.weight(1f)) {
            if (searched) {
                item { WencoreSectionTitle("搜索结果") }
                if (searchResults.isEmpty()) {
                    item { WencoreHint("这个插件没搜到结果") }
                } else {
                    itemsIndexed(items = searchResults, key = { i, s -> s.dedupeKey + "_" + i }) { index, song ->
                        WencoreSongRow(song) { onPlaySongs(searchResults, index) }
                    }
                }
            }
            val tagList = tags?.all().orEmpty()
            if (tagList.isNotEmpty()) {
                item { WencoreSectionTitle("推荐标签") }
                item {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(items = tagList, key = { it.id + "|" + it.title }) { tag ->
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = if (tag.id == selectedTag?.id && tag.title == selectedTag?.title) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                                modifier = Modifier.clickable { openTag(tag) },
                            ) {
                                Text(
                                    text = tag.title,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (tag.id == selectedTag?.id && tag.title == selectedTag?.title) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                }
            }
            val sheetCards = sheets?.cards?.cards.orEmpty()
            if (sheetCards.isNotEmpty()) {
                item { WencoreSectionTitle("推荐歌单") }
                items(items = sheetCards, key = { it.platform + "|" + it.id }) { card ->
                    WencoreSimpleRow(
                        title = card.name,
                        subtitle = listOf(card.author, card.playCount).filter { it.isNotBlank() }.joinToString(" · "),
                        onClick = { openSheet(card) },
                    )
                }
            }
            if (topLists.isNotEmpty()) {
                item { WencoreSectionTitle("榜单") }
                items(items = topLists, key = { it.groupTitle + "|" + it.id }) { top ->
                    WencoreSimpleRow(
                        title = top.title,
                        subtitle = listOf(top.groupTitle, top.description).filter { it.isNotBlank() }.joinToString(" · "),
                        onClick = { openTop(top) },
                    )
                }
            }
            if (!searched && tagList.isEmpty() && sheetCards.isEmpty() && topLists.isEmpty()) {
                item { WencoreHint("这个插件没有推荐标签和榜单（插件没导出相关函数），可以用上面的搜索框搜歌") }
            }
        }
    }
}
