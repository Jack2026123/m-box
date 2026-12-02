package com.github.tvbox.osc.miniapp.engine

import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.github.tvbox.osc.base.BaseActivity
import com.github.tvbox.osc.bean.ParseBean
import com.github.tvbox.osc.dlna.CastVideo
import com.github.tvbox.osc.player.MyVideoView
import com.github.tvbox.osc.player.PlaybackService
import com.github.tvbox.osc.player.PlayerHelper
import com.github.tvbox.osc.player.controller.VideoPlayerController
import com.github.tvbox.osc.player.controller.VodControlListener
import com.github.tvbox.osc.player.state.CastSheetState
import com.github.tvbox.osc.util.DiagLog
import com.github.tvbox.osc.util.HawkConfig
import com.github.tvbox.osc.util.KV
import com.github.tvbox.osc.util.Pip
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.HashMap

class MiniAppPlayerActivity : BaseActivity() {

    private var videoView: MyVideoView? = null
    private var videoController: VideoPlayerController? = null
    private var isFullScreen = false
    private var currentUrl = ""
    private var currentHeaders: HashMap<String, String> = HashMap()
    private var currentTitle = ""
    private var episodes: List<MiniAppListItem> = emptyList()
    private var episodeIndex: Int = -1

    // 1.74：主播放器控制条的宿主回调。选集/上下集走 RunActivity 的正常播剧集流程；
    // 小程序没有的（字幕/音轨/投屏/画中画/弹幕/解析）只提示，不装作能用。
    private val controlListener = object : VodControlListener {
        override fun playNext(rmProgress: Boolean) = requestEpisode(episodeIndex + 1)
        override fun playPre() = requestEpisode(episodeIndex - 1)
        override fun prepared() {}
        override fun changeParse(pb: ParseBean) {
            Toast.makeText(this@MiniAppPlayerActivity, "小程序播放不支持解析", Toast.LENGTH_SHORT).show()
        }

        override fun updatePlayerCfg() {
            // 1.76：控制条里换了播放器类型后，把选择存下来——下次建播放器
            // （换集/重进）时按这个类型建。当前这集切不了内核，因为内核是
            // view 创建时定死的，replay() 只是重新准备同一内核。
            val pl = videoController?.playerConfig?.optInt("pl", 2) ?: return
            val cur = (KV.get(HawkConfig.PLAY_TYPE, 2) as? Int) ?: 2
            if (pl != cur) {
                KV.put(HawkConfig.PLAY_TYPE, pl)
                videoView?.setRequestedPlayerType(pl)
                Toast.makeText(
                    this@MiniAppPlayerActivity,
                    "已切换到 " + PlayerHelper.getPlayerName(pl) + "，换集/重进后生效",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
        override fun replay(replay: Boolean) {
            // 1.76：不要自己 seekTo+resume——那只是同一内核内快进，换播放器/
            // 换解码不会生效。走 view.replay() 重新准备，配置改动才进得去。
            videoView?.replay(replay)
        }

        override fun errReplay() {
            playCurrentUrl()
        }

        override fun selectSubtitle() {
            Toast.makeText(this@MiniAppPlayerActivity, "小程序播放暂不支持字幕", Toast.LENGTH_SHORT).show()
        }

        override fun closeSubtitles() {}
        override fun toggleSubtitles(): Boolean = false
        override fun selectAudioTrack() {
            Toast.makeText(this@MiniAppPlayerActivity, "小程序播放暂不支持音轨", Toast.LENGTH_SHORT).show()
        }

        override fun selectVideoTrack() {
            Toast.makeText(this@MiniAppPlayerActivity, "小程序播放暂不支持视频轨", Toast.LENGTH_SHORT).show()
        }

        override fun showDanmuSetting() {
            Toast.makeText(this@MiniAppPlayerActivity, "小程序播放暂不支持弹幕", Toast.LENGTH_SHORT).show()
        }

        override fun showEpisodes() = showEpisodeSheet()
        override fun toggleDanmu(): Boolean = false
        override fun searchDanmuUi(longClick: Boolean) {}
        override fun startPlayUrl(url: String, headers: HashMap<String, String>?) {
            currentUrl = url
            currentHeaders = headers ?: HashMap()
            playCurrentUrl()
        }

        override fun onM3u8ProxyUrl(proxyUrl: String, sourceUrl: String) {}
        // 1.77：投屏——把当前直链地址+标题+请求头+进度交给 DLNA 投屏单，
        // 跟主播放器一样（主播放器是 PlayContainer.showCastDialog）。
        override fun clickCast() {
            if (currentUrl.isEmpty()) {
                Toast.makeText(this@MiniAppPlayerActivity, "没有可投屏的地址", Toast.LENGTH_SHORT).show()
                return
            }
            val controller = videoController ?: return
            val video = CastVideo(currentUrl, currentTitle, HashMap(currentHeaders), videoView?.currentPosition ?: 0L)
            controller.getUiState().castSheet = CastSheetState(video) {
                videoView?.pauseFromUser()
            }
        }

        // 1.77：画中画——用壳子的 Pip 工具进系统小窗（16:9）。
        override fun clickPip() {
            val ok = Pip().enter(this@MiniAppPlayerActivity, 16, 9, 100)
            if (!ok) Toast.makeText(this@MiniAppPlayerActivity, "画中画不可用", Toast.LENGTH_SHORT).show()
        }

        override fun clickClose() = finish()
        override fun clickFullscreen() = toggleFullscreen()
        override fun setAllowSwitchPlayer(isAllow: Boolean) {}
        override fun setAllowDecodeFallback(isAllow: Boolean) {}
    }

    override fun init() {
        // Player setup happens in onCreate after super.onCreate returns.
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = FrameLayout(this)
        container.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        setContentView(container)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val c = videoController
                if (c != null && c.onBackPressed()) return
                if (isFullScreen) {
                    toggleFullscreen()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
        try {
            val view = PlaybackService.engine(this).player()
            (view.parent as? ViewGroup)?.removeView(view)
            container.addView(
                view,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
            videoView = view
            // 1.74：接主播放器全套控制条（选集/倍速/手势/设置/全屏/锁屏），不再自己画极简上下栏。
            // 控制条自己管进度、手势和倍速；倍速/解码/比例要一份 playerConfig 才生效，给最小默认配置。
            val controller = VideoPlayerController(this)
            controller.setCanChangePosition(true)
            controller.setEnableInNormal(true)
            controller.setGestureEnabled(true)
            controller.setPlayerConfig(
                JSONObject().apply {
                    put("sp", 1.0)
                    put("pl", 2)
                    put("sc", 0)
                    put("exo", "硬解码")
                },
            )
            // 1.77：小程序直链 MP4 没有多音轨/内嵌字幕，也没有弹幕源——
            // 这些钮不显示（不是点一下弹“暂不支持”）。投屏/画中画能用，不藏。
            controller.setHiddenPlayerControls(
                setOf(
                    "player_subtitle", "player_audio_track", "player_video_track",
                    "player_top_subtitle", "player_top_audio", "player_top_video", "player_top_danmu",
                ),
            )
            controller.setListener(controlListener)
            controller.setKernelProvider(view)
            videoController = controller
            loadFromIntent(intent)
        } catch (e: Throwable) {
            Toast.makeText(this, "播放器启动失败：" + e.message, Toast.LENGTH_LONG).show()
            finish()
        }
    }

    // 1.74：singleTop + onNewIntent——换集时不建新播放页，在本页直接换地址播。
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        loadFromIntent(intent)
    }

    private fun loadFromIntent(intent: Intent) {
        val url = intent.getStringExtra(EXTRA_URL) ?: ""
        val title = intent.getStringExtra(EXTRA_TITLE) ?: ""
        val headersJson = intent.getStringExtra(EXTRA_HEADERS_JSON) ?: ""
        val headers = HashMap<String, String>()
        if (headersJson.isNotEmpty()) {
            try {
                val obj = JSONObject(headersJson)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    headers[key] = obj.optString(key)
                }
            } catch (e: Throwable) {
                // ignore malformed headers
            }
        }
        episodes = parseEpisodes(intent.getStringExtra(EXTRA_EPISODES_JSON) ?: "")
        episodeIndex = intent.getIntExtra(EXTRA_EPISODE_INDEX, -1)
        if (url.isEmpty()) {
            Toast.makeText(this, "播放地址为空", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        currentUrl = url
        currentHeaders = headers
        currentTitle = title
        // 1.65：记真正传给播放器的地址——黑屏 00:00 时先看这里拿到的是什么地址。
        DiagLog.log("miniapp-play: player start url=$url title=$title headers=${headers.keys} ua=${headers["User-Agent"]} referer=${headers["Referer"]}")
        videoController?.setTitle(title)
        playCurrentUrl()
    }

    private fun playCurrentUrl() {
        val v = videoView ?: return
        if (currentUrl.isEmpty()) return
        v.stopPlaybackKeepPlayer()
        v.setUrl(currentUrl, currentHeaders)
        v.start()
        // 1.76：告诉控制条当前在播的地址——不调它，ProgressUiGate 永远拒绝，
        // 进度条 00:00/00:00，片头/片尾也因 progressSnapshot() 为空而没反应。
        // （1.74 漏了这一步，主播放器 PlayContainer 是调了的。）
        videoController?.onContentUrlSet(currentUrl)
    }

    private fun parseEpisodes(json: String): List<MiniAppListItem> {
        if (json.isEmpty()) return emptyList()
        return try {
            val arr = JSONArray(json)
            val list = ArrayList<MiniAppListItem>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                list.add(MiniAppListItem.fromJson(obj))
            }
            list
        } catch (e: Throwable) {
            emptyList()
        }
    }

    private fun requestEpisode(index: Int) {
        if (episodes.isEmpty() || episodeIndex < 0) {
            Toast.makeText(this, "没有可切换的剧集", Toast.LENGTH_SHORT).show()
            return
        }
        if (index < 0) {
            Toast.makeText(this, "已经是第一集", Toast.LENGTH_SHORT).show()
            return
        }
        if (index >= episodes.size) {
            Toast.makeText(this, "已经是最后一集", Toast.LENGTH_SHORT).show()
            return
        }
        if (index == episodeIndex) return
        requestEpisodeIndex(index)
    }

    private fun showEpisodeSheet() {
        if (episodes.isEmpty()) {
            Toast.makeText(this, "没有可切换的剧集", Toast.LENGTH_SHORT).show()
            return
        }
        // 1.79：选集带线路。详情页 page.items 是线路 chip + 剧集混在一起的平铺列表，
        // 按 isChipCandidate（与详情页同一套判断）把 chip 当线路头，分组出
        // “线路名 -> 该线路的集（带平铺下标）”。只有一条线路时不显示线路行，
        // 和原来一样就是一排集；多条线路时上面一行线路按钮，下面是该线路的集。
        val groups = groupEpisodesByLine()
        DiagLog.log("miniapp-play: showEpisodes count=${episodes.size} current=$episodeIndex lines=${groups.size}")
        if (groups.size <= 1) {
            // 1.76：BottomSheetDialog + RecyclerView 换成系统列表对话框——
            // 1.74 那套在小程序播放页点选集没反应（弹层起不来），列表对话框最稳。
            val titles = Array(episodes.size) { i ->
                val t = episodes[i].title.ifEmpty { "第${i + 1}集" }
                if (i == episodeIndex) "▶ $t" else t
            }
            AlertDialog.Builder(this)
                .setTitle("选集")
                .setItems(titles) { _, which -> requestEpisode(which) }
                .setNegativeButton("取消", null)
                .show()
            return
        }
        // 多线路：自定义对话框——上面横滑线路按钮，下面该线路的集列表。
        val currentLine = groups.indexOfFirst { g -> g.flatIndexes.contains(episodeIndex) }.coerceAtLeast(0)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(16)
            setPadding(pad, dp(8), pad, dp(8))
        }
        val lineRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val lineScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(lineRow)
        }
        root.addView(lineScroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val listView = ListView(this)
        root.addView(listView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(400)))
        val dialog = AlertDialog.Builder(this)
            .setTitle("选集")
            .setView(root)
            .setNegativeButton("取消", null)
            .create()
        var selectedLine = currentLine
        val lineButtons = ArrayList<Button>()
        fun refreshEpisodes(lineIdx: Int) {
            selectedLine = lineIdx
            lineButtons.forEachIndexed { i, b ->
                b.setBackgroundColor(if (i == lineIdx) Color.parseColor("#FF8A80") else Color.parseColor("#E0E0E0"))
                b.setTextColor(if (i == lineIdx) Color.WHITE else Color.parseColor("#333333"))
            }
            val g = groups[lineIdx]
            val titles = g.flatIndexes.map { fi ->
                val t = episodes[fi].title.ifEmpty { "第${fi + 1}集" }
                if (fi == episodeIndex) "▶ $t" else t
            }
            listView.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, titles)
        }
        groups.forEachIndexed { i, g ->
            val b = Button(this).apply {
                text = g.name
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                val m = dp(4)
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                lp.setMargins(m, m, m, m)
                layoutParams = lp
                setOnClickListener { refreshEpisodes(i) }
            }
            lineButtons.add(b)
            lineRow.addView(b)
        }
        listView.setOnItemClickListener { _, _, pos, _ ->
            val flatIdx = groups[selectedLine].flatIndexes[pos]
            dialog.dismiss()
            requestEpisode(flatIdx)
        }
        refreshEpisodes(currentLine)
        dialog.show()
    }

    // 1.79：把平铺的 page.items 按线路 chip 分组。一条线路 = 一个 chip 头 +
    // 后面跟的剧集项；chip 之前、没有任何 chip 时，全归到“默认”组。
    // “本地”线路行和全空占位 chip 按详情页同一规则跳过。
    private data class LineGroup(val name: String, val flatIndexes: MutableList<Int> = ArrayList())

    private fun groupEpisodesByLine(): List<LineGroup> {
        val groups = ArrayList<LineGroup>()
        var cur: LineGroup? = null
        fun ensureDefault() {
            if (cur == null) {
                cur = LineGroup("默认")
                groups.add(cur!!)
            }
        }
        for ((i, item) in episodes.withIndex()) {
            if (isChipCandidate(item)) {
                if (item.title == "本地" || (item.title.isEmpty() && item.pic.isEmpty() &&
                        item.desc.isEmpty() && item.descMore.isEmpty() &&
                        item.content.isEmpty() && item.url.isEmpty())) {
                    continue
                }
                cur = LineGroup(item.title.ifEmpty { "线路${groups.size + 1}" })
                groups.add(cur!!)
            } else {
                ensureDefault()
                cur!!.flatIndexes.add(i)
            }
        }
        // 只有“默认”组且里面没有集（全是 chip）时，退回平铺——不显示空线路。
        return groups.filter { it.flatIndexes.isNotEmpty() }
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    // 双击切全屏（与原生播放页同款临时覆写）：进全屏横屏＋藏系统栏，
    // 退出回方向策略档位；Manifest 已配 configChanges，旋转不重建、不丢进度。
    private fun toggleFullscreen() {
        isFullScreen = !isFullScreen
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (isFullScreen) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else {
            requestedOrientation = orientationPolicyValue()
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onDestroy() {
        videoView?.releaseController()
        videoController = null
        super.onDestroy()
        val eng = PlaybackService.peek()
        if (eng != null && !eng.isReleased()) {
            eng.releasePlayer()
        } else {
            videoView?.release()
        }
        videoView = null
    }

    companion object {
        const val EXTRA_URL = "miniapp_play_url"
        const val EXTRA_HEADERS_JSON = "miniapp_play_headers"
        const val EXTRA_TITLE = "miniapp_play_title"
        const val EXTRA_EPISODES_JSON = "miniapp_play_episodes"
        const val EXTRA_EPISODE_INDEX = "miniapp_play_episode_index"

        // 1.74：播放器点上下集/选集时，按序号请 RunActivity 播那一集（走正常解析/嗅探流程）。
        private val _episodeRequests = MutableSharedFlow<Int>(extraBufferCapacity = 1)
        val episodeRequests: SharedFlow<Int> = _episodeRequests
        fun requestEpisodeIndex(index: Int) {
            _episodeRequests.tryEmit(index)
        }
    }
}
