package com.home.ktv

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.PlayerView
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * 投影仪端原生播放器 v3.1
 *
 * 遥控器键位（家庭 KTV 习惯，整机只有这一个 App）：
 *   OK          播放 / 暂停（不弹系统控制器）
 *   ←           双击=重唱     长按 ←   4 倍速快退
 *   →           双击=切歌     长按 →   4 倍速快进
 *   ↑           切换原唱 / 伴唱
 *   ↓           显示 / 隐藏操作菜单（唯一一组控制按钮，平时不占屏幕）
 *   功能键(MENU) 播放页=已点列表开关；点歌台内=依次切换大类（歌名→歌星→排行→收藏→已点）
 *   返回         播放页第一次进点歌台（歌继续唱）；点歌台内返回播放页
 *
 * 点歌台布局（参考手绘稿）：
 *   左侧歌曲列表（序号红/歌名白/歌手青/类型蓝/语种粉）
 *   中间字母+数字索引大按钮（默认光标停在 M）
 *   右侧点歌二维码 + 快捷键说明
 *   底部大类：歌名 / 歌星 / 排行 / 收藏 / 已点
 *   播放页不显示二维码与快捷键说明，不遮挡视频画面
 *
 * 播放权威仍在 NAS，本机只负责解码与按键，音轨切换用 TrackSelectionOverride 瞬时完成。
 */
@UnstableApi
class MainActivity : AppCompatActivity() {

    companion object {
        /** 出厂默认 NAS 地址：装完打开就能连，不用手输 */
        const val DEFAULT_SERVER = "http://192.168.1.100:9188"
        const val THEME_CLASSIC = "classic"
        const val THEME_MAIDONG = "maidong"
        // 配色（可由设置切换：经典深灰 / 麦动蓝黑，默认麦动）
        var C_BG = 0xFF080C12.toInt()
        var C_CARD = 0xFF161A2A.toInt()
        var C_CARD2 = 0xFF0F1620.toInt()
        var C_TXT = 0xFFF1F1F1.toInt()
        var C_MUT = 0xFFB4BFCC.toInt()
        var C_ACC = 0xFFFD3359.toInt()
        var C_OK = 0xFF27CCA4.toInt()
        var C_GOLD = 0xFFF5BE59.toInt()
        var C_FOCUS = 0xFFFD3359.toInt()
        // 歌曲行分色（歌名白/歌手青/类型蓝/语种粉）
        var C_ARTIST = 0xFF4FC3F7.toInt()
        var C_TYPE = 0xFF7986CB.toInt()
        var C_LANG = 0xFFF48FB1.toInt()
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var http: OkHttpClient

    private lateinit var player: ExoPlayer
    private var trackSelector: DefaultTrackSelector? = null
    private lateinit var httpSourceFactory: DefaultHttpDataSource.Factory

    private lateinit var playerView: PlayerView
    private lateinit var idleView: View
    private lateinit var homePanel: View
    private lateinit var homeQuickGrid: GridLayout
    private lateinit var homeCards: GridLayout
    private lateinit var homeBottomCards: LinearLayout
    private lateinit var homeBanner: ImageView
    private lateinit var homeBannerTop: ImageView
    private lateinit var homeNow: TextView
    private lateinit var homeSongTitle: TextView
    private lateinit var homeSongArtist: TextView
    private lateinit var qrHome: ImageView
    private lateinit var homeProgBar: android.widget.ProgressBar
    private lateinit var homeProgNow: TextView
    private lateinit var homeProgAll: TextView
    private var homeBannerIndex = 0
    private lateinit var topBar: View
    private lateinit var playOverlay: View
    private lateinit var pauseBadge: View
    private var pausedNow = false
    private lateinit var queuePanel: View
    private lateinit var queueListBox: LinearLayout
    private lateinit var queueTitle: TextView
    private lateinit var preparing: TextView
    private lateinit var qrBig: ImageView
    private lateinit var qrSide: ImageView
    private lateinit var nowTitle: TextView
    private lateinit var nowArtist: TextView
    private lateinit var trackBadge: TextView
    private lateinit var queueBadge: TextView
    private lateinit var actionMenu: View

    // 播放进度条（长按快进/快退、按 ↓ 出菜单时显示）
    private lateinit var progressPanel: View
    private lateinit var progBar: android.widget.ProgressBar
    private lateinit var progNow: TextView
    private lateinit var progAll: TextView

    // 点歌台
    private lateinit var browserPanel: LinearLayout
    private lateinit var browserTitle: TextView
    private lateinit var tabRow: LinearLayout
    private lateinit var chipsRow: LinearLayout
    private lateinit var lettersGrid: LinearLayout
    private lateinit var listContainer: LinearLayout
    private lateinit var initialsBox: TextView

    private var serverBase = ""
    private var lastToken = -1
    private var loadSeq = 0
    private var pendingTrack = 0
    private var queueOpen = false
    private var menuOpen = false
    private var favIds = HashSet<String>()
    private var currentSongId = ""
    private var currentIsFav = false
    private var hasCurrent = false
    private var errorShown = false
    private var compatMode = false

    // 本机播放器里"现在装的是哪首、哪一轮"：上报进度必须带上，
    // 否则切歌瞬间旧播放器的上报会被记到新歌头上（新歌从半中间开播的根因之一）
    private var mediaSongId = ""
    private var mediaToken = -1
    // 上一次已经加载过的 qid：qid 变了才是"新歌"，必须从 0 开始；
    // qid 没变（切原唱/伴唱、重唱、重连）才按服务端进度续播
    private var loadedQid = ""
    private var playerReleased = false

    // 长按左右快进快退
    private var seekDir = 0
    private var longPressHandled = false
    // 双击左右 = 重唱 / 切歌
    private var lastTapLeft = 0L
    private var lastTapRight = 0L
    private var lastQueue: JSONArray = JSONArray()
    // 点歌台里每个「点歌 / 收藏」按钮的引用，状态一变就能立刻改色
    private val orderButtons = LinkedHashMap<String, Button>()
    private val favButtons = LinkedHashMap<String, Button>()
    // 歌手头像内存缓存（列表滚动时不重复拉图，容量小足够）
    private val avatarCache = object : android.util.LruCache<String, android.graphics.Bitmap>(96) {}
    // 字母索引按钮（key：'A'..'Z'、'0'..'9'、' ' = 全部）
    private val letterButtons = HashMap<Char, Button>()

    private val seekStartLeft = Runnable { startSeek(-1); longPressHandled = true }
    private val seekStartRight = Runnable { startSeek(1); longPressHandled = true }

    private enum class Tab(val label: String) { SONGS("歌名"), ARTISTS("歌星"), HOT("排行"), FAVS("收藏"), QUEUE("已点") }
    private var tab = Tab.SONGS
    // 首字母输入框里的内容（连点字母累积，如 sldya → 死了都要爱）
    private var initials = ""
    // 列表刷新完要不要把光标抢到第一首上：连续输入首字母时不能抢，
    // 否则每按一个字母光标就跳到列表，根本没法接着输
    private var focusListAfterLoad = true
    private var lang = ""
    private var type = ""
    private var region = ""
    private var gender = ""
    private var artistName = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        http = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val req = basicAuthHeader()?.let { token ->
                    chain.request().newBuilder().header("Authorization", token).build()
                } ?: chain.request()
                chain.proceed(req)
            }
            .build()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_main)

        playerView = findViewById(R.id.playerView)
        idleView = findViewById(R.id.idleView)
        homePanel = findViewById(R.id.homePanel)
        homeQuickGrid = findViewById(R.id.homeQuickGrid)
        homeCards = findViewById(R.id.homeCards)
        homeBottomCards = findViewById(R.id.homeBottomCards)
        homeBanner = findViewById(R.id.homeBanner)
        homeBannerTop = findViewById(R.id.homeBannerTop)
        homeNow = findViewById(R.id.homeNow)
        homeSongTitle = findViewById(R.id.homeSongTitle)
        homeSongArtist = findViewById(R.id.homeSongArtist)
        qrHome = findViewById(R.id.qrHome)
        homeProgBar = findViewById(R.id.homeProgBar)
        homeProgNow = findViewById(R.id.homeProgNow)
        homeProgAll = findViewById(R.id.homeProgAll)
        topBar = findViewById(R.id.topBar)
        playOverlay = findViewById(R.id.playOverlay)
        pauseBadge = findViewById(R.id.pauseBadge)
        // 播放器视图不允许获得焦点：否则遥控器 OK 键会被它当成"点击"消费掉，
        // 弹出操作菜单而不是暂停（Click listener 保留给触屏用）
        playerView.isFocusable = false
        playerView.isFocusableInTouchMode = false
        queuePanel = findViewById(R.id.queuePanel)
        queueListBox = findViewById(R.id.queueList)
        queueTitle = findViewById(R.id.queueTitle)
        preparing = findViewById(R.id.preparing)
        qrBig = findViewById(R.id.qrBig)
        qrSide = findViewById(R.id.qrSide)
        nowTitle = findViewById(R.id.nowTitle)
        nowArtist = findViewById(R.id.nowArtist)
        trackBadge = findViewById(R.id.trackBadge)
        queueBadge = findViewById(R.id.queueBadge)
        actionMenu = findViewById(R.id.actionMenu)
        progressPanel = findViewById(R.id.progressPanel)
        progBar = findViewById(R.id.progBar)
        progNow = findViewById(R.id.progNow)
        progAll = findViewById(R.id.progAll)
        browserPanel = findViewById(R.id.browserPanel)
        browserTitle = findViewById(R.id.browserTitle)
        initialsBox = findViewById(R.id.initialsBox)
        tabRow = findViewById(R.id.tabRow)
        chipsRow = findViewById(R.id.chipsRow)
        lettersGrid = findViewById(R.id.lettersGrid)
        listContainer = findViewById(R.id.listContainer)

        serverBase = getSharedPreferences("ktv", MODE_PRIVATE).getString("server", "") ?: ""
        if (serverBase.isEmpty()) askForServer() else boot()
    }

    private fun askForServer() {
        val input = EditText(this)
        input.hint = DEFAULT_SERVER
        input.setText(serverBase.ifEmpty { DEFAULT_SERVER })
        AlertDialog.Builder(this)
            .setTitle("连接家里的 KTV 服务器")
            .setMessage("默认是 NAS 地址 $DEFAULT_SERVER，直接点「连接」即可（地址不同再改）")
            .setView(input)
            .setCancelable(false)
            .setPositiveButton("连接") { _, _ ->
                var v = input.text.toString().trim()
                if (!v.startsWith("http")) v = "http://$v"
                serverBase = v.trimEnd('/')
                getSharedPreferences("ktv", MODE_PRIVATE).edit().putString("server", serverBase).apply()
                boot()
            }
            .setNegativeButton("退出") { _, _ -> finish() }
            .show()
    }

    private fun boot() {
        applyTheme()
        setupPlayer()
        renderQr()
        connectSse()
        bindButtons()
        bindHome()
        setupBrowser()
        styleAllButtons()
        // SSE 可能比 boot() 先返回：不能无条件把首页显出来盖住正在播放的画面
        homePanel.visibility = if (hasCurrent) View.GONE else View.VISIBLE
        if (!hasCurrent) focusHome()
    }

    private fun focusHome() {
        homePanel.post {
            (homeQuickGrid.getChildAt(0) ?: homeCards.getChildAt(0))?.requestFocus()
        }
    }

    /** 主题：默认麦动蓝黑（深蓝黑底 + 金标题 + 红橙焦点渐变）；可选经典深灰 */
    private fun currentTheme(): String =
        getSharedPreferences("ktv", MODE_PRIVATE).getString("theme", THEME_MAIDONG) ?: THEME_MAIDONG

    private fun applyTheme() {
        if (currentTheme() == THEME_MAIDONG) {
            C_BG = 0xFF080C12.toInt(); C_CARD = 0xFF161A2A.toInt(); C_CARD2 = 0xFF0F1620.toInt()
            C_TXT = 0xFFF1F1F1.toInt(); C_MUT = 0xFFB4BFCC.toInt(); C_ACC = 0xFFFD3359.toInt()
            C_OK = 0xFF27CCA4.toInt(); C_GOLD = 0xFFF5BE59.toInt(); C_FOCUS = 0xFFFD3359.toInt()
        } else {
            C_BG = 0xFF0F1117.toInt(); C_CARD = 0xFF171923.toInt(); C_CARD2 = 0xFF1F2230.toInt()
            C_TXT = 0xFFEEF1F7.toInt(); C_MUT = 0xFF8F97A8.toInt(); C_ACC = 0xFFFF4D6D.toInt()
            C_OK = 0xFF37D67A.toInt(); C_GOLD = 0xFFFFB347.toInt(); C_FOCUS = 0xFFFF4D6D.toInt()
        }
        homePanel.setBackgroundColor(C_BG)
        idleView.setBackgroundColor(C_BG)
    }

    /** 麦动红→橙焦点填充；经典主题用纯色 */
    private fun focusBg(): GradientDrawable {
        if (currentTheme() != THEME_MAIDONG) {
            return roundBg(C_FOCUS, Color.WHITE, 2)
        }
        val d = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(0xFFE8316F.toInt(), 0xFFFF9A30.toInt()),
        )
        d.shape = GradientDrawable.RECTANGLE
        d.cornerRadius = dp(8).toFloat()
        d.setStroke(dp(2), C_GOLD)
        return d
    }

    /* ---------------- 通用样式 ---------------- */

    /** 外网访问口令（HTTP Basic），空口令返回 null 即内网免密 */
    private fun basicAuthHeader(): String? {
        val pass = getSharedPreferences("ktv", MODE_PRIVATE).getString("accessPass", "") ?: ""
        if (pass.isEmpty()) return null
        val raw = "ktv:$pass"
        return "Basic " + android.util.Base64.encodeToString(
            raw.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP
        )
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun roundBg(fill: Int, stroke: Int = Color.TRANSPARENT, strokeW: Int = 0, radius: Int = 12): GradientDrawable {
        val d = GradientDrawable()
        d.shape = GradientDrawable.RECTANGLE
        d.cornerRadius = dp(radius).toFloat()
        d.setColor(fill)
        if (strokeW > 0 && stroke != Color.TRANSPARENT) d.setStroke(dp(strokeW), stroke)
        return d
    }

    /** 所有按钮统一成深色圆角；获得焦点时整块变红——投影仪上"选中/未选中"必须一眼能分清 */
    private fun styleButton(b: Button, primary: Boolean = false) {
        b.isAllCaps = false
        b.typeface = Typeface.DEFAULT_BOLD
        b.textSize = if (primary) 15f else 13.5f
        b.setPadding(dp(14), dp(8), dp(14), dp(8))
        b.setTextColor(Color.WHITE)
        b.background = roundBg(if (primary) C_ACC else C_CARD2, 0xFF3A3F52.toInt(), 1)
        b.isFocusable = true
        b.isFocusableInTouchMode = true
        b.setOnFocusChangeListener { _, has ->
            b.background = if (has) focusBg() else roundBg(if (primary) C_ACC else C_CARD2, 0xFF3A3F52.toInt(), 1)
            b.setTextColor(if (has) Color.WHITE else C_TXT)
            b.scaleX = if (has) 1.04f else 1f
            b.scaleY = if (has) 1.04f else 1f
        }
    }

    private fun styleAllButtons() {
        listOf(
            R.id.btnBrowserClose, R.id.btnOpenBrowser, R.id.btnSettings,
            R.id.btnQShuffle, R.id.btnQClear, R.id.btnInitialDel, R.id.btnInitialClear,
            R.id.amPause, R.id.amNext, R.id.amReplay, R.id.amTrack, R.id.amRewind,
            R.id.amForward, R.id.amFav, R.id.amSongs, R.id.amExit,
        ).forEach { id ->
            (findViewById<View>(id) as? Button)?.let { styleButton(it) }
        }
        // 退格/清空两个按钮压扁一点，给首字母输入框腾地方（中间列本来就窄）
        listOf(R.id.btnInitialDel, R.id.btnInitialClear).forEach { id ->
            (findViewById<View>(id) as? Button)?.let {
                it.minWidth = 0
                it.minimumWidth = 0
                it.setPadding(dp(6), dp(6), dp(6), dp(6))
                it.textSize = 14f
            }
        }
    }

    /* ---------------- 播放器 ---------------- */

    private fun setupPlayer() {
        // 禁用系统自带的播放控制层：按 OK 只暂停，屏幕中央不再弹出播放圆盘、画面不再被压暗
        playerView.useController = false
        trackSelector = DefaultTrackSelector(this)
        val selector = trackSelector ?: return
        httpSourceFactory = DefaultHttpDataSource.Factory()
        basicAuthHeader()?.let { httpSourceFactory.setDefaultRequestProperties(mapOf("Authorization" to it)) }
        player = ExoPlayer.Builder(this)
            .setTrackSelector(selector)
            .setMediaSourceFactory(DefaultMediaSourceFactory(httpSourceFactory))
            .build()
        playerView.player = player
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) applyAudioTrack(pendingTrack)
                if (playbackState == Player.STATE_ENDED) {
                    // 带 songId/token：服务端只认"当前这一首"的播完事件，避免连跳两首
                    val body = """{"ended":true,"songId":"$mediaSongId","token":$mediaToken}"""
                    Thread { post("/api/player/report", body) }.start()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val codeName = error.errorCodeName
                main.post {
                    // 首次失败多半是设备解不了音频（KTV 片源常见 MP2，安卓只认 MP3 层）：
                    // 自动改走兼容流重试一次（服务端换封装 + 音频转 AAC，视频仍不转码）
                    if (!compatMode) {
                        preparing.visibility = View.VISIBLE
                        preparing.text = "音频格式不被支持，正在转换…"
                        loadSong(currentSongId, 0.0, pendingTrack, forceCompat = true)
                        return@post
                    }
                    showPlayError("播放失败：$codeName", retryable = true)
                }
            }
        })

        main.postDelayed(object : Runnable {
            override fun run() {
                if (player.isPlaying && mediaSongId.isNotEmpty()) {
                    val body = """{"position":${player.currentPosition / 1000.0},"songId":"$mediaSongId","token":$mediaToken}"""
                    Thread { post("/api/player/report", body) }.start()
                }
                main.postDelayed(this, 2500)
            }
        }, 2500)
    }

    private fun applyAudioTrack(index: Int) {
        val group = player.currentTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO } ?: return
        val mtg = group.mediaTrackGroup
        if (index >= mtg.length) return
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setOverrideForType(TrackSelectionOverride(mtg, index))
            .build()
    }

    private fun loadSong(songId: String, seekTo: Double, track: Int, forceCompat: Boolean = false, token: Int = lastToken) {
        val seq = ++loadSeq
        compatMode = forceCompat
        main.post {
            errorShown = false
            preparing.visibility = View.VISIBLE
            preparing.text = "正在准备…"
        }
        Thread {
            var url = ""
            var errMsg = ""
            var waited = 0
            while (waited < 180) {
                if (seq != loadSeq) return@Thread
                val body = get(
                    "/api/prepare/$songId?track=$track&client=apk&start=1" + if (forceCompat) "&compat=1" else ""
                )
                if (body == null) {
                    Thread.sleep(1200)
                    waited++
                    continue
                }
                val o = try { JSONObject(body) } catch (e: Exception) { JSONObject() }
                when (o.optString("state")) {
                    "ready" -> {
                        url = o.optString("url").ifEmpty { "/stream/$songId?track=$track&client=apk" }
                        break
                    }
                    "unsupported" -> {
                        errMsg = o.optString("error").ifEmpty { "该片源无法播放" }
                        break
                    }
                    "error" -> {
                        errMsg = o.optString("error").ifEmpty { "音轨处理失败" }
                        break
                    }
                    "off", "none", "" -> {
                        url = "/stream/$songId?track=$track&client=apk"
                        break
                    }
                    else -> {
                        val p = o.optInt("progress", 0)
                        main.post { preparing.text = "正在准备这首的音轨… $p%" }
                    }
                }
                Thread.sleep(700)
                waited++
            }
            if (seq != loadSeq) return@Thread
            if (url.isEmpty()) {
                if (errMsg.isNotEmpty()) showPlayError(errMsg, retryable = false)
                return@Thread
            }

            var tries = 0
            while (tries < 240) {
                if (seq != loadSeq) return@Thread
                val code = headCode(url)
                if (code != 425) break
                main.post { preparing.text = "正在处理音轨，请稍候…" }
                Thread.sleep(1000)
                tries++
            }
            if (seq != loadSeq) return@Thread
            if (tries >= 240) {
                showPlayError("处理超时，请稍后重试", retryable = true)
                return@Thread
            }

            main.post {
                pendingTrack = track
                mediaSongId = songId
                mediaToken = token
                val auth = basicAuthHeader()
                httpSourceFactory.setDefaultRequestProperties(
                    if (auth != null) mapOf("Authorization" to auth) else emptyMap()
                )
                player.setMediaItem(MediaItem.fromUri(serverBase + url))
                player.prepare()
                // 只在"续播同一首"时 seek；新歌 seekTo=0，直接从头开始
                val target = (seekTo * 1000).toLong()
                if (target > 1000) {
                    val dur = try { player.duration } catch (e: Exception) { 0L }
                    player.seekTo(if (dur > 0 && target > dur - 3000) maxOf(0L, dur - 5000) else target)
                }
                player.playWhenReady = !pausedNow
                // 别无条件 player.play()：加载完成时如果服务端是暂停状态，
                // 直接 play() 会把暂停顶掉，歌在自己唱、服务端还以为暂停着
                preparing.visibility = View.GONE
            }
        }.start()
    }

    private fun showPlayError(msg: String, retryable: Boolean) {
        main.post {
            player.stop()
            errorShown = true
            preparing.visibility = View.VISIBLE
            preparing.text = "$msg\n" + if (retryable) "OK 键重试 · 返回键跳过" else "返回键跳过这首"
        }
    }

    private fun skipBrokenSong() {
        errorShown = false
        preparing.visibility = View.GONE
        player.stop()
        player.clearMediaItems()
        lastToken = -1
        loadedQid = ""
        mediaSongId = ""
        mediaToken = -1
        Thread { post("/api/player/next") }.start()
    }

    private fun retryCurrent() {
        if (currentSongId.isEmpty()) return
        errorShown = false
        loadSong(currentSongId, 0.0, pendingTrack, forceCompat = true)
    }

    /* ---------------- 服务端状态（SSE） ---------------- */

    private fun connectSse() {
        val req = Request.Builder().url("$serverBase/api/events?role=player").build()
        http.newCall(req).enqueue(object : okhttp3.Callback {
            override fun onFailure(call: okhttp3.Call, e: java.io.IOException) {
                main.postDelayed({ connectSse() }, 3000)
            }

            override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                response.use { resp ->
                    val source = resp.body?.source() ?: return
                    var event = ""
                    while (true) {
                        val line = source.readUtf8Line() ?: break
                        when {
                            line.startsWith("event:") -> event = line.substring(6).trim()
                            line.startsWith("data:") -> {
                                val data = line.substring(5).trim()
                                if (event == "state") main.post { handleState(data) }
                                event = ""
                            }
                        }
                    }
                }
                main.postDelayed({ connectSse() }, 3000)
            }
        })
    }

    /** 点歌台开着时，顶部歌曲信息必须让位，不然叠在列表上；播放页只留歌名，不挡画面 */
    private fun overlayVisibility(): Int =
        if (browserPanel.visibility == View.VISIBLE || !hasCurrent) View.GONE else View.VISIBLE

    @SuppressLint("SetTextI18n")
    private fun handleState(json: String) {
        val state = JSONObject(json)
        val current = state.optJSONObject("current")
        val queue = state.optJSONArray("queue") ?: JSONArray()
        lastQueue = queue

        favIds.clear()
        val favs = state.optJSONArray("favIds") ?: JSONArray()
        for (i in 0 until favs.length()) favIds.add(favs.optString(i))

        queueBadge.text = "已点 ${queue.length()} 首"
        renderQueue(queue)
        // 点歌台里"点歌"按钮要能立刻变成"已点"，把当前状态传进去
        if (browserPanel.visibility == View.VISIBLE) {
            refreshOrderButtons()
            if (tab == Tab.QUEUE) refreshBrowser()
        }

        if (current == null) {
            hasCurrent = false
            idleView.visibility = View.GONE
            if (browserPanel.visibility == View.VISIBLE) {
                homePanel.visibility = View.GONE
            } else if (homePanel.visibility != View.VISIBLE) {
                homePanel.visibility = View.VISIBLE
                focusHome()
            }
            homeSongTitle.text = getString(R.string.app_name)
            homeSongArtist.text = "手机扫码点歌 · 开机即唱"
            homeNow.text = "扫码点歌 · 开机即唱"
            homeProgBar.progress = 0
            homeProgNow.text = "00:00"
            homeProgAll.text = "00:00"
            topBar.visibility = View.GONE
            playOverlay.visibility = View.GONE
            pauseBadge.visibility = View.GONE
            if (!queueOpen) queuePanel.visibility = View.GONE
            hideActionMenu()
            currentSongId = ""
            player.stop()
            player.clearMediaItems()
            lastToken = -1
            loadedQid = ""
            mediaSongId = ""
            mediaToken = -1
            hideProgress()
            preparing.visibility = View.GONE
            return
        }

        idleView.visibility = View.GONE
        homePanel.visibility = View.GONE
        hasCurrent = true
        topBar.visibility = overlayVisibility()
        playOverlay.visibility = overlayVisibility()

        val song = current.getJSONObject("song")
        homeSongTitle.text = song.optString("title")
        homeSongArtist.text = song.optString("artist")
        homeNow.text = "正在唱 · ${song.optString("title")}"
        val track = current.optInt("track", 0)
        val trackCount = current.optInt("trackCount", 1)
        val isAcc = current.optString("trackRole", "orig") == "acc"
        currentSongId = song.optString("id")
        nowTitle.text = song.optString("title")
        val lang = song.optString("lang", "")
        nowArtist.text = song.optString("artist") + (if (lang.isNotEmpty()) " · $lang" else "") +
            (if (current.optString("by", "").isNotEmpty()) " · ${current.optString("by")}点的" else "")
        trackBadge.text = if (trackCount > 1) (if (isAcc) "伴唱" else "原唱") else "单音轨"
        trackBadge.setBackgroundColor(if (isAcc) C_GOLD else C_ACC)
        trackBadge.setTextColor(if (isAcc) 0xFF2A1B06.toInt() else Color.WHITE)
        (findViewById<View>(R.id.amTrack) as? Button)?.apply {
            text = "🎤 " + (if (isAcc) "伴唱" else "原唱")
            isEnabled = trackCount > 1
        }
        (findViewById<View>(R.id.amPause) as? Button)?.text =
            if (current.optBoolean("paused")) "▶ 播放" else "⏸ 暂停"

        // 暂停是本地播放器的事：服务器只是逻辑状态，必须真正停/启 ExoPlayer
        val paused = current.optBoolean("paused")
        pausedNow = paused
        player.playWhenReady = !paused
        pauseBadge.visibility = if (paused && browserPanel.visibility != View.VISIBLE) View.VISIBLE else View.GONE

        // 收藏状态：用颜色 + 文案表达，不再靠 emoji 的颜色（emoji 永远红，之前就是它骗了人）
        currentIsFav = favIds.contains(currentSongId)
        applyFavStyle()

        // 只在"这首还没准备完"时才在前台显示进度；其余预热在后台静默进行
        val prep = current.optJSONObject("prepare")
        val st = prep?.optString("state") ?: ""
        if (st == "running" || st == "queued" || st == "probing" || st == "pending") {
            val p = prep?.optInt("progress", 0) ?: 0
            preparing.text = "正在准备这首的音轨… $p%"
            preparing.visibility = View.VISIBLE
        } else if (!errorShown) {
            preparing.visibility = View.GONE
        }

        val token = current.optInt("token", 0)
        if (token != lastToken) {
            lastToken = token
            val qid = current.optString("qid")
            // qid 变了才是换了新歌：必须从 0 开始唱。
            // 这里原本是拿"本机时间 - 服务端 positionAt"外推，投影仪时钟和 NAS 差几十秒时，
            // 新歌直接被 seek 到几十秒甚至几分钟之后 —— 这就是"从半中间开始播"的根因。
            val isNewSong = qid != loadedQid
            loadedQid = qid
            var pos = current.optDouble("positionNow", current.optDouble("position", 0.0))
            val dur = current.optDouble("duration", 0.0)
            if (isNewSong) pos = 0.0
            // 续播位置如果已经贴到片尾，也从头开始，避免"一开就结束"
            if (dur > 0 && pos > dur - 10) pos = 0.0
            loadSong(song.optString("id"), pos, track, token = token)
        }
    }

    private fun applyFavStyle() {
        (findViewById<View>(R.id.amFav) as? Button)?.apply {
            text = if (currentIsFav) "♥ 已收藏" else "♡ 收藏"
            background = roundBg(if (currentIsFav) C_ACC else C_CARD2, if (currentIsFav) C_ACC else 0xFF3A3F52.toInt(), 1)
        }
    }

    /* ---------------- 已点列表（播放页侧栏） ---------------- */

    @SuppressLint("SetTextI18n")
    private fun renderQueue(queue: JSONArray) {
        queueTitle.text = "已点 ${queue.length()} 首"
        queueListBox.removeAllViews()
        if (queue.length() == 0) {
            queueListBox.addView(hintRow("还没有人点歌\n用遥控器点歌台或手机扫码"))
            return
        }
        for (i in 0 until queue.length()) {
            val item = queue.getJSONObject(i)
            val song = item.getJSONObject("song")
            val qid = item.optString("qid")
            val by = item.optString("by", "")
            val prep = item.optJSONObject("prepare")
            val st = prep?.optString("state") ?: ""
            val busy = st == "running" || st == "queued" || st == "probing" || st == "pending"

            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.background = roundBg(C_CARD, 0xFF2A2F3D.toInt(), 1)
            row.setPadding(dp(10), dp(9), dp(8), dp(9))
            row.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(6)) }

            val idx = TextView(this)
            idx.text = "${i + 1}"
            idx.setTextColor(C_GOLD)
            idx.textSize = 14f
            idx.typeface = Typeface.DEFAULT_BOLD
            idx.width = dp(24)
            row.addView(idx)

            val mid = LinearLayout(this)
            mid.orientation = LinearLayout.VERTICAL
            val t1 = TextView(this)
            t1.text = song.optString("title")
            t1.setTextColor(Color.WHITE)
            t1.textSize = 14.5f
            t1.typeface = Typeface.DEFAULT_BOLD
            t1.isSingleLine = true
            t1.ellipsize = android.text.TextUtils.TruncateAt.END
            val t2 = TextView(this)
            t2.text = song.optString("artist") + (if (by.isNotEmpty()) " · $by" else "") +
                (if (busy) "　读取音轨中" + (prep?.optInt("progress", 0)?.takeIf { it > 0 }?.let { " $it%" } ?: "…") else "")
            t2.setTextColor(if (busy) C_GOLD else C_MUT)
            t2.textSize = 12f
            mid.addView(t1)
            mid.addView(t2)
            mid.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            row.addView(mid)

            val top = Button(this)
            top.text = "⬆"
            styleButton(top)
            top.setOnClickListener {
                Thread { post("/api/queue/$qid/top") }.start()
                toastMsg("已置顶")
            }
            row.addView(top)

            val del = Button(this)
            del.text = "✕"
            styleButton(del)
            del.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(6) }
            del.setOnClickListener {
                Thread { post("/api/queue/$qid/remove") }.start()
            }
            row.addView(del)

            queueListBox.addView(row)
        }
    }

    /* ---------------- 交互 ---------------- */

    private fun bindButtons() {
        findViewById<Button>(R.id.btnOpenBrowser).setOnClickListener { openBrowser() }
        findViewById<Button>(R.id.btnSettings).setOnClickListener { showSettings() }
        findViewById<Button>(R.id.btnBrowserClose).setOnClickListener { closeBrowser() }
        findViewById<Button>(R.id.btnQShuffle).setOnClickListener {
            Thread {
                val ok = post("/api/queue/shuffle")
                main.post { toastMsg(if (ok) "已打乱顺序" else "至少要有两首") }
            }.start()
        }
        findViewById<Button>(R.id.btnQClear).setOnClickListener {
            Thread { post("/api/queue/clear") }.start()
            toastMsg("已清空")
        }

        // 方向下键弹出的操作菜单（播放页唯一一组控制按钮）
        findViewById<Button>(R.id.amPause).setOnClickListener { togglePlay() }
        findViewById<Button>(R.id.amNext).setOnClickListener { doNext() }
        findViewById<Button>(R.id.amReplay).setOnClickListener { doReplay() }
        findViewById<Button>(R.id.amTrack).setOnClickListener { toggleTrack() }
        findViewById<Button>(R.id.amFav).setOnClickListener { toggleFav() }
        findViewById<Button>(R.id.amSongs).setOnClickListener { openBrowser() }
        findViewById<Button>(R.id.amRewind).setOnClickListener { startSeek(-1); main.postDelayed({ stopSeek() }, 2000) }
        findViewById<Button>(R.id.amForward).setOnClickListener { startSeek(1); main.postDelayed({ stopSeek() }, 2000) }
        findViewById<Button>(R.id.amExit).setOnClickListener { confirmExit() }

        // 首字母输入框 / 清空
        findViewById<Button>(R.id.btnInitialDel).setOnClickListener {
            if (initials.isNotEmpty()) initials = initials.dropLast(1)
            focusListAfterLoad = false
            refreshBrowser()
        }
        findViewById<Button>(R.id.btnInitialClear).setOnClickListener {
            initials = ""
            focusListAfterLoad = false
            refreshBrowser()
        }

        // 点画面 = 显示/隐藏操作菜单（触屏备用，遥控器用 ↓）
        playerView.setOnClickListener {
            if (browserPanel.visibility != View.VISIBLE && hasCurrent) {
                if (menuOpen) hideActionMenu() else showActionMenu()
            }
        }
    }

    /* ---------------- 首页（麦动风格卡片布局） ---------------- */

    private val homeBanners = intArrayOf(
        R.drawable.home_banner_0, R.drawable.home_banner_1, R.drawable.home_banner_2
    )

    private val homeBannerTicker = object : Runnable {
        override fun run() {
            if (homePanel.visibility == View.VISIBLE) {
                homeBannerIndex = (homeBannerIndex + 1) % homeBanners.size
                homeBanner.setImageResource(homeBanners[homeBannerIndex])
                homeBannerTop.setImageResource(homeBanners[(homeBannerIndex + 1) % homeBanners.size])
            }
            main.postDelayed(this, 6000)
        }
    }

    private fun homeGridLp(col: Int, row: Int): GridLayout.LayoutParams {
        val lp = GridLayout.LayoutParams(
            GridLayout.spec(row, GridLayout.FILL, 1f),
            GridLayout.spec(col, GridLayout.FILL, 1f),
        )
        lp.width = 0
        lp.height = 0
        val m = dp(3)
        lp.setMargins(m, m, m, m)
        return lp
    }

    private fun focusRing(): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(6).toFloat()
        setColor(Color.TRANSPARENT)
        setStroke(dp(3), C_GOLD)
    }

    private fun homeQuickTile(title: String, sub: String, onClick: () -> Unit, col: Int, row: Int) {
        val t = TextView(this)
        t.text = "$title\n$sub"
        t.setTextColor(C_TXT)
        t.textSize = 13f
        t.gravity = Gravity.CENTER_VERTICAL or Gravity.LEFT
        t.setPadding(dp(8), dp(2), dp(6), dp(2))
        t.isFocusable = true
        t.isFocusableInTouchMode = false
        val normal = roundBg(C_CARD, 0xFF2A3444.toInt(), 1)
        t.background = normal
        t.setOnFocusChangeListener { _, has ->
            t.background = if (has) focusBg() else normal
            t.setTextColor(if (has) Color.WHITE else C_TXT)
        }
        t.setOnClickListener { onClick() }
        homeQuickGrid.addView(t, homeGridLp(col, row))
    }

    private fun homeCard(title: String, imgRes: Int, onClick: () -> Unit, col: Int, row: Int) {
        val box = FrameLayout(this)
        box.isFocusable = true
        box.isFocusableInTouchMode = false
        val iv = ImageView(this)
        iv.scaleType = ImageView.ScaleType.FIT_XY
        iv.setImageResource(imgRes)
        box.addView(iv, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        val shade = View(this)
        shade.setBackgroundColor(0x55080C12)
        box.addView(shade, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        val label = TextView(this)
        label.text = title
        label.setTextColor(Color.WHITE)
        label.textSize = 15f
        label.typeface = Typeface.DEFAULT_BOLD
        label.setShadowLayer(4f, 1f, 1f, 0xCC000000.toInt())
        box.addView(label, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER_VERTICAL or Gravity.LEFT).apply { leftMargin = dp(10) })
        val ring = View(this)
        ring.background = focusRing()
        ring.visibility = View.GONE
        box.addView(ring, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        box.setOnFocusChangeListener { _, has ->
            ring.visibility = if (has) View.VISIBLE else View.GONE
            box.scaleX = if (has) 1.03f else 1f
            box.scaleY = if (has) 1.03f else 1f
        }
        box.setOnClickListener { onClick() }
        homeCards.addView(box, homeGridLp(col, row))
    }

    private fun openBrowserAt(t: Tab) {
        openBrowser()
        tab = t
        artistName = ""
        initials = ""
        focusListAfterLoad = true
        refreshBrowser()
    }

    @SuppressLint("SetTextI18n")
    private fun bindHome() {
        findViewById<TextView>(R.id.homeBtnOrder).setOnClickListener { openBrowser() }
        findViewById<TextView>(R.id.homeBtnVocal).setOnClickListener { if (hasCurrent) toggleTrack() else toastMsg("还没有歌曲在唱") }
        findViewById<TextView>(R.id.homeBtnNext).setOnClickListener { if (hasCurrent) doNext() else toastMsg("还没有歌曲在唱") }
        findViewById<TextView>(R.id.homeBtnPause).setOnClickListener { if (hasCurrent) togglePlay() else toastMsg("还没有歌曲在唱") }
        findViewById<TextView>(R.id.homeBtnSettings).setOnClickListener { showSettings() }
        findViewById<TextView>(R.id.homeFootGuess).setOnClickListener { openBrowserAt(Tab.HOT) }
        findViewById<TextView>(R.id.homeFootQr).setOnClickListener {
            homePanel.visibility = View.GONE
            idleView.visibility = View.VISIBLE
        }
        findViewById<TextView>(R.id.homeFootSettings).setOnClickListener { showSettings() }
        findViewById<TextView>(R.id.homeFootExit).setOnClickListener { confirmExit() }
        qrHome.setOnClickListener {
            homePanel.visibility = View.GONE
            idleView.visibility = View.VISIBLE
        }

        listOf(R.id.homeBtnOrder, R.id.homeBtnVocal, R.id.homeBtnNext, R.id.homeBtnPause,
            R.id.homeBtnSettings, R.id.homeFootGuess, R.id.homeFootQr,
            R.id.homeFootSettings, R.id.homeFootExit).forEach { id ->
            findViewById<TextView>(id).let { v ->
                v.isFocusable = true
                v.isFocusableInTouchMode = false
                val normal = v.background
                v.setOnFocusChangeListener { _, has ->
                    v.background = if (has) focusBg() else normal
                }
            }
        }

        homeQuickGrid.removeAllViews()
        val quick = listOf(
            Triple("新歌推荐", "本地新增", Tab.SONGS),
            Triple("热门排行", "按点播数", Tab.HOT),
            Triple("歌星点歌", "头像分类", Tab.ARTISTS),
            Triple("语种点歌", "国语粤语", Tab.SONGS),
            Triple("拼音搜索", "首字母", Tab.SONGS),
            Triple("我的收藏", "快捷点播", Tab.FAVS),
            Triple("常唱榜", "最近爱唱", Tab.HOT),
            Triple("已点列表", "待唱队列", Tab.QUEUE),
        )
        quick.forEachIndexed { i, (title, sub, t) ->
            homeQuickTile(title, sub, { openBrowserAt(t) }, i % 4, i / 4)
        }

        homeCards.removeAllViews()
        val cards = listOf(
            Triple("热门排行", R.drawable.home_card_rank, Tab.HOT),
            Triple("歌星点歌", R.drawable.home_card_singer, Tab.ARTISTS),
            Triple("歌名点歌", R.drawable.home_card_song, Tab.SONGS),
            Triple("本地歌曲", R.drawable.home_card_local, Tab.SONGS),
            Triple("我的收藏", R.drawable.home_card_favorite, Tab.FAVS),
            Triple("分类点歌", R.drawable.home_card_category, Tab.SONGS),
        )
        cards.forEachIndexed { i, (title, img, t) ->
            homeCard(title, img, { openBrowserAt(t) }, i % 2, i / 2)
        }

        homeBottomCards.removeAllViews()
        listOf(Triple("常唱", R.drawable.home_art_regular, Tab.HOT),
            Triple("收藏", R.drawable.home_art_favorite, Tab.FAVS),
            Triple("分类", R.drawable.home_art_category, Tab.SONGS)).forEach { (title, _, t) ->
            val b = TextView(this)
            b.text = title
            b.gravity = Gravity.CENTER
            b.setTextColor(C_TXT)
            b.textSize = 13f
            b.isFocusable = true
            b.isFocusableInTouchMode = false
            val normal = roundBg(C_CARD2, 0xFF2A3444.toInt(), 1)
            b.background = normal
            b.setOnFocusChangeListener { _, has ->
                b.background = if (has) focusBg() else normal
                b.setTextColor(if (has) Color.WHITE else C_TXT)
            }
            b.setOnClickListener { openBrowserAt(t) }
            homeBottomCards.addView(b, LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { leftMargin = dp(4); rightMargin = dp(4) })
        }
        main.postDelayed(homeBannerTicker, 6000)
    }

    private fun togglePlay() {
        Thread { post("/api/player/toggle") }.start()
    }

    private fun doNext() {
        Thread { post("/api/player/next") }.start()
        toastMsg("切歌")
    }

    private fun doReplay() {
        Thread { post("/api/player/replay") }.start()
        toastMsg("重唱")
    }

    private fun toggleTrack() {
        Thread { post("/api/player/toggle-track") }.start()
    }

    private fun toggleFav() {
        if (currentSongId.isEmpty()) return
        Thread {
            val r = post("/api/favs/toggle", """{"songId":"$currentSongId"}""")
            main.post {
                if (!r) return@post
                // 以服务端返回为准，别自己猜
                val body = get("/api/state") ?: return@post
                val favs = JSONObject(body).optJSONArray("favIds") ?: JSONArray()
                val set = HashSet<String>()
                for (i in 0 until favs.length()) set.add(favs.optString(i))
                favIds = set
                currentIsFav = favIds.contains(currentSongId)
                applyFavStyle()
                refreshOrderButtons()
                toastMsg(if (currentIsFav) "已收藏 ❤" else "已取消收藏")
            }
        }.start()
    }

    /* ---------------- 快捷键 / 遥控器 ---------------- */

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // 播放页：确认键必须走「暂停 / 播放」。
        // 用 dispatch 而不是 onKeyDown：焦点一旦落在播放器视图上，OK 会在子 View 层被
        // 当成"点击"消费掉（弹操作菜单），永远到不了 onKeyDown——之前就是这个坑。
        val inBrowser = browserPanel.visibility == View.VISIBLE
        // 已点侧栏打开时，OK 要能按在侧栏按钮上（置顶/删除），不能被这里抢去暂停
        if (!errorShown && !menuOpen && !inBrowser && !queueOpen &&
            homePanel.visibility != View.VISIBLE && idleView.visibility != View.VISIBLE &&
            event.action == KeyEvent.ACTION_DOWN &&
            (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                event.keyCode == KeyEvent.KEYCODE_ENTER ||
                event.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)
        ) {
            if (event.repeatCount == 0 && hasCurrent) togglePlay()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        // 播放失败浮层：任何键都要能出去
        if (errorShown) {
            when (keyCode) {
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> { skipBrokenSong(); return true }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> { retryCurrent(); return true }
            }
        }

        // 返回键：播放页 → 点歌台 → 播放页（后台歌曲不停）；菜单/已点侧栏开着先收掉
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (menuOpen) { hideActionMenu(); return true }
            if (queueOpen) { toggleQueuePanel(); return true }
            if (idleView.visibility == View.VISIBLE) {
                idleView.visibility = View.GONE
                homePanel.visibility = View.VISIBLE
                focusHome()
                return true
            }
            if (homePanel.visibility == View.VISIBLE) { openBrowser(); return true }
            if (browserPanel.visibility == View.VISIBLE) {
                if (artistName.isNotEmpty()) {
                    artistName = ""
                    refreshBrowser()
                } else {
                    closeBrowser()
                }
                return true
            }
            openBrowser()
            return true
        }

        // 三道杠：播放页=已点开关；点歌台=依次切换大类
        if (keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_SETTINGS) {
            if (homePanel.visibility == View.VISIBLE || idleView.visibility == View.VISIBLE) {
                openBrowser()
                return true
            }
            if (browserPanel.visibility == View.VISIBLE) {
                cycleTab()
            } else {
                toggleQueuePanel()
            }
            return true
        }

        val inBrowser = browserPanel.visibility == View.VISIBLE
        if (inBrowser || homePanel.visibility == View.VISIBLE || idleView.visibility == View.VISIBLE) {
            return super.onKeyDown(keyCode, event)
        }

        // 已点侧栏开着：方向键交给系统做焦点导航，别去抢着快进/弹菜单
        if (queueOpen) return super.onKeyDown(keyCode, event)

        // 菜单打开时，方向键交给系统做焦点导航（↓ 自己收起菜单）
        if (menuOpen) {
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) { hideActionMenu(); return true }
            return super.onKeyDown(keyCode, event)
        }

        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if ((event?.repeatCount ?: 0) == 0 && hasCurrent) {
                    longPressHandled = false
                    main.postDelayed(seekStartLeft, 420)
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if ((event?.repeatCount ?: 0) == 0 && hasCurrent) {
                    longPressHandled = false
                    main.postDelayed(seekStartRight, 420)
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                // 长按会连发 repeat 事件，不去重会把原唱/伴唱来回打
                if (hasCurrent && (event?.repeatCount ?: 0) == 0) toggleTrack()
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (hasCurrent && (event?.repeatCount ?: 0) == 0) showActionMenu()
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                // 按下时就响应，长按 OK 会连发，靠 repeatCount 去重
                if ((event?.repeatCount ?: 0) == 0 && hasCurrent) togglePlay()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { if ((event?.repeatCount ?: 0) == 0) togglePlay(); return true }
            KeyEvent.KEYCODE_MEDIA_NEXT -> { doNext(); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (errorShown) return super.onKeyUp(keyCode, event)
        if (menuOpen || browserPanel.visibility == View.VISIBLE ||
            homePanel.visibility == View.VISIBLE || idleView.visibility == View.VISIBLE) {
            return super.onKeyUp(keyCode, event)
        }
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                main.removeCallbacks(seekStartLeft)
                if (longPressHandled) {
                    stopSeek(); longPressHandled = false
                } else if (hasCurrent) {
                    // 双击 = 重唱（600ms 内两次短按）；单击不动作，防误触
                    val now = System.currentTimeMillis()
                    if (now - lastTapLeft < 600) { lastTapLeft = 0; doReplay() } else lastTapLeft = now
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                main.removeCallbacks(seekStartRight)
                if (longPressHandled) {
                    stopSeek(); longPressHandled = false
                } else if (hasCurrent) {
                    // 双击 = 切歌（600ms 内两次短按）；单击不动作，防误触
                    val now = System.currentTimeMillis()
                    if (now - lastTapRight < 600) { lastTapRight = 0; doNext() } else lastTapRight = now
                }
                return true
            }
        }
        return super.onKeyUp(keyCode, event)
    }

    /** 4 倍速快进/快退：每 250ms 走 1 秒，同时把进度条亮出来 */
    private fun startSeek(dir: Int) {
        seekDir = dir
        showProgress()
        toastMsg(if (dir > 0) "⏩ 快进 ×4" else "⏪ 快退 ×4")
        main.removeCallbacks(seekTicker)
        main.post(seekTicker)
    }

    private val seekTicker = object : Runnable {
        override fun run() {
            if (seekDir == 0) return
            val dur = try { player.duration } catch (e: Exception) { 0L }
            val max = if (dur > 0) dur else Long.MAX_VALUE
            val target = (player.currentPosition + seekDir * 1000L).coerceIn(0L, max)
            player.seekTo(target)
            updateProgress()
            main.postDelayed(this, 250)
        }
    }

    private fun stopSeek() {
        if (seekDir == 0) return
        seekDir = 0
        main.removeCallbacks(seekTicker)
        val pos = player.currentPosition / 1000.0
        Thread { post("/api/player/report", """{"position":$pos,"songId":"$mediaSongId","token":$mediaToken}""") }.start()
        // 松开按键后如果菜单没开，进度条再留 1 秒让人看清落点
        main.postDelayed({ if (!menuOpen && seekDir == 0) hideProgress() }, 1000)
    }

    /* ---------------- 进度条 ---------------- */

    private var progressTickerRunning = false
    private val progressTicker = object : Runnable {
        override fun run() {
            if (progressPanel.visibility != View.VISIBLE) {
                progressTickerRunning = false
                return
            }
            updateProgress()
            main.postDelayed(this, 300)
        }
    }

    private fun updateProgress() {
        val dur = try { player.duration } catch (e: Exception) { 0L }
        val pos = try { player.currentPosition } catch (e: Exception) { 0L }
        progBar.progress = if (dur > 0) ((pos.toDouble() / dur) * 1000).toInt().coerceIn(0, 1000) else 0
        progNow.text = fmtTime(pos)
        progAll.text = if (dur > 0) fmtTime(dur) else "--:--"
    }

    private fun fmtTime(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return String.format("%02d:%02d", s / 60, s % 60)
    }

    private fun showProgress() {
        if (!hasCurrent || errorShown) return
        progressPanel.visibility = View.VISIBLE
        updateProgress()
        if (!progressTickerRunning) {
            progressTickerRunning = true
            main.post(progressTicker)
        }
    }

    private fun hideProgress() {
        progressPanel.visibility = View.GONE
        progressTickerRunning = false
        main.removeCallbacks(progressTicker)
    }

    private fun showActionMenu() {
        menuOpen = true
        actionMenu.visibility = View.VISIBLE
        showProgress()
        findViewById<View>(R.id.amPause)?.requestFocus()
        main.postDelayed({ if (menuOpen) hideActionMenu() }, 15000)
    }

    private fun hideActionMenu() {
        menuOpen = false
        actionMenu.visibility = View.GONE
        if (seekDir == 0) hideProgress()
    }

    private fun toggleQueuePanel() {
        queueOpen = !queueOpen
        queuePanel.visibility = if (queueOpen) View.VISIBLE else View.GONE
        if (queueOpen) {
            queueBadge.text = "已点 ${lastQueue.length()} 首"
            renderQueue(lastQueue)
            // 侧栏的按钮必须能拿到焦点，不然遥控器按不动「置顶 / 删除」
            main.post { focusFirstQueueButton() }
        }
    }

    private fun focusFirstQueueButton() {
        if (!queueOpen) return
        for (i in 0 until queueListBox.childCount) {
            val row = queueListBox.getChildAt(i) as? LinearLayout ?: continue
            for (j in 0 until row.childCount) {
                val b = row.getChildAt(j) as? Button
                if (b != null && b.isFocusable) { b.requestFocus(); return }
            }
        }
    }

    /* ---------------- 关闭系统（彻底杀进程，下次是全新启动） ---------------- */

    private var exiting = false

    private fun confirmExit() {
        AlertDialog.Builder(this)
            .setTitle("关闭 KTV")
            .setMessage("彻底退出程序（连后台进程一起结束），下次打开是全新启动。\n当前这首会暂停。")
            .setPositiveButton("立即关闭") { _, _ -> exitApp() }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun exitApp() {
        if (exiting) return
        exiting = true
        hideActionMenu()
        toastMsg("正在关闭…")
        Thread {
            // 先告诉 NAS「暂停」：否则服务端以为还在唱，下次打开进度已经跑出去几分钟
            post("/api/player/pause")
            main.post { hardExit() }
        }.start()
        // 服务器没响应也不能卡住：1.5 秒后强制退出
        main.postDelayed({ hardExit() }, 1500)
    }

    private fun hardExit() {
        releasePlayer()
        finishAndRemoveTask()
        Process.killProcess(Process.myPid())
    }

    private fun releasePlayer() {
        if (playerReleased) return
        playerReleased = true
        try { player.stop() } catch (_: Exception) {}
        try { player.release() } catch (_: Exception) {}
    }

    /* ---------------- 设置 ---------------- */

    private fun showSettings() {
        Thread {
            val cfg = try {
                JSONObject(get("/api/settings") ?: "{}")
            } catch (e: Exception) {
                JSONObject()
            }
            val modes = arrayOf("off", "random", "favs")
            val modeLabels = arrayOf("不自动播放", "空闲随机播放", "空闲播放收藏歌曲")
            var selected = modes.indexOf(cfg.optString("autoplayMode", "off")).coerceAtLeast(0)
            main.post {
                val container = LinearLayout(this)
                container.orientation = LinearLayout.VERTICAL
                val pad = dp(20)
                container.setPadding(pad, pad / 2, pad, 0)

                val label = TextView(this)
                label.text = "服务器地址"
                container.addView(label)
                val input = EditText(this)
                input.hint = DEFAULT_SERVER
                input.setText(serverBase.ifEmpty { DEFAULT_SERVER })
                container.addView(input)

                val labelPass = TextView(this)
                labelPass.text = "外网访问口令（留空=内网免密）"
                labelPass.setPadding(0, pad / 3, 0, 0)
                container.addView(labelPass)
                val passInput = EditText(this)
                passInput.hint = "与 NAS 端 accessPass 一致"
                passInput.inputType = android.text.InputType.TYPE_CLASS_TEXT or
                    android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                passInput.setText(getSharedPreferences("ktv", MODE_PRIVATE).getString("accessPass", "") ?: "")
                container.addView(passInput)

                val label2 = TextView(this)
                label2.text = "开机/空闲自动播放"
                label2.setPadding(0, pad / 2, 0, 0)
                container.addView(label2)

                val checked = BooleanArray(modes.size) { i -> i == selected }
                val radioLayout = LinearLayout(this)
                radioLayout.orientation = LinearLayout.VERTICAL
                modes.forEachIndexed { i, m ->
                    val rb = android.widget.RadioButton(this)
                    rb.text = modeLabels[i]
                    rb.isChecked = checked[i]
                    rb.setOnCheckedChangeListener { _, isChecked ->
                        if (isChecked) {
                            checked.fill(false)
                            checked[i] = true
                            radioLayout.forEach { v -> (v as? android.widget.RadioButton)?.isChecked = v === rb }
                        }
                    }
                    radioLayout.addView(rb)
                }
                container.addView(radioLayout)

                val labelTheme = TextView(this)
                labelTheme.text = "大屏主题"
                labelTheme.setPadding(0, pad / 2, 0, 0)
                container.addView(labelTheme)
                val themeKeys = arrayOf(THEME_MAIDONG, THEME_CLASSIC)
                val themeLabels = arrayOf("麦动蓝黑（默认）", "经典深灰")
                val themeChecked = BooleanArray(2) { i -> i == (if (currentTheme() == THEME_CLASSIC) 1 else 0) }
                val themeLayout = LinearLayout(this)
                themeLayout.orientation = LinearLayout.VERTICAL
                themeLabels.forEachIndexed { i, lb ->
                    val rb = android.widget.RadioButton(this)
                    rb.text = lb
                    rb.isChecked = themeChecked[i]
                    rb.setOnCheckedChangeListener { _, isChecked ->
                        if (isChecked) {
                            themeChecked.fill(false)
                            themeChecked[i] = true
                            themeLayout.forEach { v -> (v as? android.widget.RadioButton)?.isChecked = v === rb }
                        }
                    }
                    themeLayout.addView(rb)
                }
                container.addView(themeLayout)

                val aboutBtn = Button(this)
                aboutBtn.text = "关于与开源许可"
                aboutBtn.setOnClickListener {
                    AlertDialog.Builder(this)
                        .setTitle("关于 家庭 KTV")
                        .setMessage(
                            "家庭 KTV · 家庭自用开源点歌系统\n\n" +
                            "大屏界面设计与图片素材继承自「麦动 KTV」\n" +
                            "原作者：麦动开发者（杨家三郎）\n" +
                            "原项目：github.com/ktv668899/maidong-ktv\n" +
                            "上游框架：gitee.com/yangyachao-X/maidong-ktv\n\n" +
                            "本项目自研代码采用 MIT 许可；衍生版本整体遵循麦动非商用协议，" +
                            "免费开源、禁止商用。完整条款见项目 LICENSE。"
                        )
                        .setPositiveButton("知道了", null)
                        .show()
                }
                container.addView(aboutBtn, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = pad / 2 })

                AlertDialog.Builder(this)
                    .setTitle("设置")
                    .setView(container)
                    .setPositiveButton("保存") { _, _ ->
                        var v = input.text.toString().trim()
                        if (v.isNotEmpty()) {
                            if (!v.startsWith("http")) v = "http://$v"
                            val newBase = v.trimEnd('/')
                            if (newBase != serverBase) {
                                serverBase = newBase
                                getSharedPreferences("ktv", MODE_PRIVATE).edit().putString("server", serverBase).apply()
                                renderQr()
                            }
                        }
                        val mode = modes[checked.indexOfFirst { it }.coerceAtLeast(0)]
                        val theme = themeKeys[themeChecked.indexOfFirst { it }.coerceAtLeast(0)]
                        getSharedPreferences("ktv", MODE_PRIVATE).edit()
                            .putString("theme", theme)
                            .putString("accessPass", passInput.text.toString().trim())
                            .apply()
                        applyTheme()
                        styleAllButtons()
                        if (browserPanel.visibility == View.VISIBLE) refreshBrowser()
                        Thread {
                            post("/api/settings", """{"autoplayMode":"$mode"}""")
                            main.post { toastMsg("设置已保存") }
                        }.start()
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
        }.start()
    }

    /* ---------------- 点歌台 ---------------- */

    private fun setupBrowser() {
        // 底部大类栏
        tabRow.removeAllViews()
        Tab.values().forEach { t ->
            val b = chipButton(t.label)
            b.tag = "tab:${t.name}"
            b.setOnClickListener {
                tab = t
                artistName = ""
                focusListAfterLoad = true
                refreshBrowser()
            }
            tabRow.addView(b)
        }
        // 中间字母 / 数字索引：每行 5 个大按钮
        // A-E F-J K-O P-T U-Y | Z 0 1 2 3 | 4 5 6 7 8 | 9 清
        lettersGrid.removeAllViews()
        letterButtons.clear()
        val keys: List<Char> = ('A'..'Z') + ('0'..'9') + ' '
        keys.chunked(5).forEach { rowKeys ->
            val rowBox = LinearLayout(this)
            rowBox.orientation = LinearLayout.HORIZONTAL
            rowBox.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
            rowKeys.forEach { c ->
                val label = if (c == ' ') "清" else c.toString()
                val b = letterChip(label)
                b.tag = "letter:$c"
                b.setOnClickListener {
                    // 连点字母 = 连续输入首字母（s → sl → sldya），
                    // 列表原地刷新、光标留在字母区，不用每按一个键就跳回列表
                    if (c == ' ') {
                        initials = ""
                    } else if (initials.length < 12) {
                        initials += c.lowercaseChar()
                    }
                    if (tab == Tab.QUEUE || tab == Tab.FAVS) tab = Tab.SONGS
                    artistName = ""
                    focusListAfterLoad = false
                    refreshBrowser()
                }
                letterButtons[c] = b
                val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                val m = dp(3)
                lp.setMargins(m, m, m, m)
                rowBox.addView(b, lp)
            }
            lettersGrid.addView(rowBox)
        }

        // 首字母输入框：按 OK 直接从输入框跳到歌曲列表
        initialsBox.isFocusable = true
        initialsBox.isFocusableInTouchMode = true
        initialsBox.setOnFocusChangeListener { _, has ->
            initialsBox.background = roundBg(
                if (has) 0xFF3A2030.toInt() else 0xFF1F2230.toInt(),
                if (has) C_FOCUS else 0xFF2E3342.toInt(),
                if (has) 2 else 1,
            )
        }
        initialsBox.setOnClickListener {
            focusListAfterLoad = true
            focusFirstOrderButton()
        }
        paintInitials()
    }

    /** 点歌台内按三道杠：歌名 → 歌星 → 排行 → 收藏 → 已点 → 歌名 */
    private fun cycleTab() {
        val values = Tab.values()
        tab = values[(tab.ordinal + 1) % values.size]
        artistName = ""
        focusListAfterLoad = true
        refreshBrowser()
    }

    private fun openBrowser() {
        // 回到"点歌首页"：歌名大类、清空首字母
        tab = Tab.SONGS
        artistName = ""
        initials = ""
        focusListAfterLoad = true
        browserPanel.visibility = View.VISIBLE
        idleView.visibility = View.GONE
        homePanel.visibility = View.GONE
        queuePanel.visibility = View.GONE
        queueOpen = false
        hideActionMenu()
        // 隐藏播放页浮层（歌曲信息），避免叠在列表上
        topBar.visibility = View.GONE
        playOverlay.visibility = View.GONE
        pauseBadge.visibility = View.GONE
        refreshBrowser()
        paintLetters()
        // 光标默认落在第一行的「点歌」按钮上（列表加载完成后 focusFirstOrderButton 接管）；
        // 向左一步=收藏，向右一步=字母索引
    }

    private fun closeBrowser() {
        browserPanel.visibility = View.GONE
        listContainer.removeAllViews()
        orderButtons.clear()
        favButtons.clear()
        // 没在播放时把麦动风格首页还回来，否则关掉点歌台就是一片黑
        if (!hasCurrent) { homePanel.visibility = View.VISIBLE; focusHome() }
        topBar.visibility = overlayVisibility()
        playOverlay.visibility = overlayVisibility()
        pauseBadge.visibility = if (pausedNow && hasCurrent) View.VISIBLE else View.GONE
    }

    private fun refreshBrowser() {
        val searching = initials.isNotEmpty()
        browserTitle.text = when {
            artistName.isNotEmpty() -> "点歌台 · 🎤 $artistName"
            searching -> "首字母 ${initials.uppercase()} · ${tab.label}"
            else -> "点歌台 · ${tab.label}"
        }
        // 大类选中态：整块填充 + 白字；未选中：深底灰字描边——投影仪远看也能分清
        tabRow.forEach { v ->
            val b = v as Button
            val on = b.text.toString() == tab.label
            b.background = roundBg(if (on) C_ACC else C_CARD2, if (on) C_ACC else 0xFF3A3F52.toInt(), 1)
            b.setTextColor(if (on) Color.WHITE else C_MUT)
            b.typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        paintLetters()
        buildChips()
        listContainer.removeAllViews()
        orderButtons.clear()
        favButtons.clear()
        listContainer.addView(hintRow("加载中…"))
        if (tab == Tab.QUEUE) {
            renderQueueTab()
            return
        }
        Thread {
            try {
                when (tab) {
                    Tab.SONGS -> {
                        val songs = if (artistName.isNotEmpty()) songListOf(
                            "/api/songs?artist=" + urlencode(artistName) + "&limit=200"
                        ) else songListOf(
                            // qscope=title：只按歌名（含拼音首字母）搜，不带歌手首字母，
                            // 否则输入 sldya 会把首字母同样是 s 的歌手的所有歌都翻出来
                            "/api/songs?q=" + urlencode(initials) + "&qscope=title&sort=default&lang=" +
                                urlencode(lang) + "&type=" + urlencode(type) + "&limit=60"
                        )
                        main.post {
                            listContainer.removeAllViews()
                            if (songs.length() == 0) {
                                listContainer.addView(
                                    hintRow(
                                        if (searching) "没有首字母是 ${initials.uppercase()} 的歌\n按 ⌫ 退格，或清空重新输"
                                        else "没有找到歌曲"
                                    )
                                )
                            }
                            for (i in 0 until songs.length()) addSongRow(songs.getJSONObject(i), i + 1)
                            refreshOrderButtons()
                            maybeFocusFirst()
                        }
                    }
                    Tab.HOT -> {
                        val songs = songListOf("/api/songs?sort=hot&limit=60")
                        main.post {
                            listContainer.removeAllViews()
                            if (songs.length() == 0) listContainer.addView(hintRow("曲库为空"))
                            for (i in 0 until songs.length()) addSongRow(songs.getJSONObject(i), i + 1)
                            refreshOrderButtons()
                            maybeFocusFirst()
                        }
                    }
                    Tab.FAVS -> {
                        val songs = JSONObject(get("/api/favs") ?: "{}").optJSONArray("items") ?: JSONArray()
                        main.post {
                            listContainer.removeAllViews()
                            if (songs.length() == 0) listContainer.addView(hintRow("还没有收藏，用手机或 ♥ 收藏歌曲"))
                            for (i in 0 until songs.length()) addSongRow(songs.getJSONObject(i), i + 1)
                            refreshOrderButtons()
                            maybeFocusFirst()
                        }
                    }
                    Tab.ARTISTS -> {
                        if (artistName.isNotEmpty()) {
                            val songs = songListOf("/api/songs?artist=" + urlencode(artistName) + "&limit=200")
                            main.post {
                                listContainer.removeAllViews()
                                for (i in 0 until songs.length()) addSongRow(songs.getJSONObject(i), i + 1)
                                refreshOrderButtons()
                                maybeFocusFirst()
                            }
                        } else {
                            val artists = JSONObject(
                                get("/api/artists?q=" + urlencode(initials) + "&region=" + urlencode(region) +
                                    "&gender=" + urlencode(gender) + "&limit=100") ?: "{}"
                            ).optJSONArray("items") ?: JSONArray()
                            main.post {
                                listContainer.removeAllViews()
                                if (artists.length() == 0) listContainer.addView(hintRow("没有找到歌手\n地区/性别可在 NAS 后台设置"))
                                for (i in 0 until artists.length()) addArtistRow(artists.getJSONObject(i))
                            }
                        }
                    }
                    Tab.QUEUE -> renderQueueTab()
                }
            } catch (e: Exception) {
                main.post {
                    listContainer.removeAllViews()
                    listContainer.addView(hintRow("加载失败：${e.message}\n请检查服务器连接"))
                }
            }
        }.start()
    }

    /** 「已点」大类：直接渲染服务端推来的队列，可置顶 / 删除 */
    private fun renderQueueTab() {
        main.post {
            listContainer.removeAllViews()
            orderButtons.clear()
            favButtons.clear()
            if (lastQueue.length() == 0) {
                listContainer.addView(hintRow("已点列表是空的\n按 OK 上的点歌台或用手机扫码点歌"))
                return@post
            }
            for (i in 0 until lastQueue.length()) {
                val item = lastQueue.optJSONObject(i) ?: continue
                val song = item.optJSONObject("song") ?: continue
                addQueueRow(song, item, i + 1)
            }
        }
    }

    @SuppressLint("SetTextI18n")
    private fun addQueueRow(song: JSONObject, item: JSONObject, no: Int) {
        val qid = item.optString("qid")
        val by = item.optString("by", "")
        val prep = item.optJSONObject("prepare")
        val st = prep?.optString("state") ?: ""
        val busy = st == "running" || st == "queued" || st == "probing" || st == "pending"

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.background = roundBg(C_CARD, 0xFF2A2F3D.toInt(), 1)
        row.setPadding(dp(16), dp(12), dp(12), dp(12))
        row.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, 0, 0, dp(8)) }

        val idx = TextView(this)
        idx.text = "$no."
        idx.setTextColor(C_GOLD)
        idx.textSize = 16f
        idx.typeface = Typeface.DEFAULT_BOLD
        idx.width = dp(44)
        row.addView(idx)

        val mid = LinearLayout(this)
        mid.orientation = LinearLayout.VERTICAL
        val t1 = TextView(this)
        t1.text = song.optString("title")
        t1.setTextColor(Color.WHITE)
        t1.textSize = 17f
        t1.typeface = Typeface.DEFAULT_BOLD
        t1.isSingleLine = true
        t1.ellipsize = android.text.TextUtils.TruncateAt.END
        val t2 = TextView(this)
        t2.text = song.optString("artist") + (if (by.isNotEmpty()) " · $by" else "") +
            (if (busy) "　读取音轨中 " + (prep?.optInt("progress", 0) ?: 0) + "%" else "")
        t2.setTextColor(if (busy) C_GOLD else C_MUT)
        t2.textSize = 13f
        mid.addView(t1)
        mid.addView(t2)
        mid.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        row.addView(mid)

        val top = Button(this)
        top.text = "⬆ 置顶"
        styleButton(top)
        top.setOnClickListener {
            Thread { post("/api/queue/$qid/top") }.start()
            toastMsg("已置顶")
        }
        row.addView(top)

        val del = Button(this)
        del.text = "✕"
        styleButton(del)
        del.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = dp(8) }
        del.setOnClickListener {
            Thread { post("/api/queue/$qid/remove") }.start()
        }
        row.addView(del)

        listContainer.addView(row)
    }

    /** 筛选条：歌名=语种/类型/随机，歌星=地区/性别；点击循环切换 */
    private fun buildChips() {
        chipsRow.removeAllViews()
        when (tab) {
            Tab.SONGS -> {
                chipsRow.addView(chipButton(if (lang.isEmpty()) "语种" else lang).apply {
                    setOnClickListener { cycleLang() }
                })
                chipsRow.addView(chipButton(if (type.isEmpty()) "类型" else type).apply {
                    setOnClickListener { cycleType() }
                })
                chipsRow.addView(chipButton("🎲 随机来一首").apply {
                    setOnClickListener {
                        Thread {
                            try {
                                val arr = JSONObject(get("/api/random?n=1") ?: "{}").optJSONArray("items")
                                if (arr != null && arr.length() > 0) orderSong(arr.getJSONObject(0).optString("id"))
                            } catch (_: Exception) {}
                        }.start()
                    }
                })
            }
            Tab.ARTISTS -> {
                chipsRow.addView(chipButton(if (region.isEmpty()) "地区" else region).apply {
                    setOnClickListener { cycleRegion() }
                })
                chipsRow.addView(chipButton(if (gender.isEmpty()) "歌手" else genderLabel(gender)).apply {
                    setOnClickListener { cycleGender() }
                })
            }
            else -> {}
        }
    }

    private val langOptions = arrayOf("", "国语", "粤语", "闽南语", "英语", "日语", "韩语")
    private val typeOptions = arrayOf("", "流行", "合唱", "对唱", "戏曲", "其他")
    private val regionOptions = arrayOf("", "大陆", "台湾", "香港", "外国", "其他")
    private val genderOptions = arrayOf("", "男", "女", "组合")

    private fun cycleLang() { lang = langOptions[(langOptions.indexOf(lang) + 1) % langOptions.size]; refreshBrowser() }
    private fun cycleType() { type = typeOptions[(typeOptions.indexOf(type) + 1) % typeOptions.size]; refreshBrowser() }
    private fun cycleRegion() { region = regionOptions[(regionOptions.indexOf(region) + 1) % regionOptions.size]; refreshBrowser() }
    private fun cycleGender() { gender = genderOptions[(genderOptions.indexOf(gender) + 1) % genderOptions.size]; refreshBrowser() }

    private fun genderLabel(g: String) = when (g) {
        "男" -> "男歌手"; "女" -> "女歌手"; "组合" -> "组合/乐队"; else -> "全部歌手"
    }

    /** 字母网格：只做输入用，选中态靠上面的输入框表达，这里统一深底绿字，避免一堆红块 */
    private fun paintLetters() {
        letterButtons.forEach { (_, b) ->
            // 拿着焦点的按钮不能重画成普通态，否则按完字母红色选中框就"消失"了
            if (b.hasFocus()) return@forEach
            b.background = roundBg(C_CARD, 0xFF2E3342.toInt(), 1)
            b.setTextColor(C_OK)
            b.typeface = Typeface.DEFAULT_BOLD
        }
        paintInitials()
    }

    /** 首字母输入框：已输入的字母用大字显示，光标块提示"还能接着输" */
    @SuppressLint("SetTextI18n")
    private fun paintInitials() {
        if (initials.isEmpty()) {
            initialsBox.text = "首字母"
            initialsBox.setTextColor(0xFF8F97A8.toInt())
        } else {
            initialsBox.text = initials.uppercase().map { it.toString() }.joinToString(" ") + " ▏"
            initialsBox.setTextColor(C_GOLD)
        }
    }

    private fun letterChip(text: String): Button {
        val b = Button(this)
        b.text = text
        b.textSize = 19f
        b.isAllCaps = false
        b.isSingleLine = true
        b.typeface = Typeface.DEFAULT_BOLD
        b.minWidth = 0
        b.minimumWidth = 0
        b.minimumHeight = 0
        b.setPadding(0, dp(8), 0, dp(8))
        b.setTextColor(C_OK)
        b.background = roundBg(C_CARD, 0xFF2E3342.toInt(), 1)
        b.gravity = Gravity.CENTER
        b.isFocusable = true
        b.isFocusableInTouchMode = true
        b.setOnFocusChangeListener { _, has ->
            if (has) {
                b.background = roundBg(C_FOCUS, 0xFFFFFFFF.toInt(), 2)
                b.setTextColor(Color.WHITE)
                b.scaleX = 1.12f; b.scaleY = 1.12f
            } else {
                paintLetters()
                b.scaleX = 1f; b.scaleY = 1f
            }
        }
        return b
    }

    private fun chipButton(text: String): Button {
        val b = Button(this)
        b.text = text
        b.textSize = 14.5f
        b.isAllCaps = false
        b.isSingleLine = true
        b.typeface = Typeface.DEFAULT_BOLD
        b.setPadding(dp(18), dp(9), dp(18), dp(9))
        b.setTextColor(C_TXT)
        b.background = roundBg(C_CARD2, 0xFF3A3F52.toInt(), 1)
        val m = dp(8)
        b.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = m }
        b.isFocusable = true
        b.isFocusableInTouchMode = true
        b.setOnFocusChangeListener { _, has ->
            if (has) {
                b.background = roundBg(C_FOCUS, 0xFFFFFFFF.toInt(), 2)
                b.setTextColor(Color.WHITE)
                b.scaleX = 1.06f; b.scaleY = 1.06f
            } else {
                b.background = roundBg(C_CARD2, 0xFF3A3F52.toInt(), 1)
                b.setTextColor(C_TXT)
                b.scaleX = 1f; b.scaleY = 1f
            }
        }
        return b
    }

    private fun hintRow(text: String): TextView {
        val tv = TextView(this)
        tv.text = text
        tv.textSize = 15f
        tv.setTextColor(C_MUT)
        tv.setPadding(dp(20), dp(40), dp(20), dp(40))
        tv.gravity = Gravity.CENTER
        return tv
    }

    /**
     * 歌曲行（参考手绘稿分色）：序号红 / 歌名白 / 歌手青 / 类型蓝 / 语种粉
     * 四种状态一眼分清：
     *   未选中   深底灰描边
     *   选中     整行亮红底 + 白描边 + 歌名变白加大
     *   已点     行尾「✓ 已点」绿底 + 行号变绿
     *   正在播放 歌名金色加「●」+ 行号金色 + 行尾「● 演唱中」金底
     */
    private fun addSongRow(song: JSONObject, no: Int) {
        val id = song.optString("id")
        val title = song.optString("title")
        val artist = song.optString("artist")
        val lang = song.optString("lang", "")
        val ty = song.optString("type", "")
        val plays = song.optInt("plays", 0)
        val isNow = id == currentSongId
        val queued = queueIndexOf(id) >= 0

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(14), dp(12), dp(12), dp(12))
        row.background = roundBg(C_CARD, 0xFF2A2F3D.toInt(), 1)
        row.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, 0, 0, dp(8)) }
        // 行本身不抢焦点：遥控器光标落在「点歌」按钮上，向左一步就是「收藏」
        row.isFocusable = false
        row.isClickable = false
        // 行高亮跟随行内按钮的焦点（选中=整行亮红描边）
        fun paintRow(on: Boolean) {
            row.background = roundBg(
                if (on) 0xFF5A1F30.toInt() else C_CARD,
                if (on) 0xFFFFFFFF.toInt() else 0xFF2A2F3D.toInt(),
                if (on) 2 else 1
            )
        }

        // 序号（手绘稿：红色数字；已点=绿、演唱中=金）
        val idx = TextView(this)
        idx.text = "$no."
        idx.textSize = 16f
        idx.typeface = Typeface.DEFAULT_BOLD
        idx.width = dp(46)
        idx.setTextColor(when {
            isNow -> C_GOLD
            queued -> C_OK
            else -> C_ACC
        })
        row.addView(idx)

        // 歌手头像：优先服务端自动匹配的真实头像，没有则是彩色占位图
        val avatarPath = song.optString("artistAvatar", "")
        if (avatarPath.isNotEmpty()) {
            val iv = ImageView(this)
            iv.layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply { rightMargin = dp(12) }
            iv.scaleType = ImageView.ScaleType.CENTER_CROP
            iv.background = roundBg(C_CARD2, 0xFF2A2F3D.toInt(), 1)
            val cached = avatarCache.get(avatarPath)
            if (cached != null) {
                iv.setImageBitmap(cached)
            } else {
                iv.setImageDrawable(null)
                Thread {
                    val bmp = loadBitmap(avatarPath)
                    if (bmp != null) {
                        avatarCache.put(avatarPath, bmp)
                        main.post { if (!isFinishing) iv.setImageBitmap(bmp) }
                    }
                }.start()
            }
            row.addView(iv)
        }

        // 歌名（演唱中前面加金色圆点）
        val tvTitle = TextView(this)
        tvTitle.text = if (isNow) "● $title" else title
        tvTitle.textSize = 17f
        tvTitle.typeface = Typeface.DEFAULT_BOLD
        tvTitle.setTextColor(if (isNow) C_GOLD else Color.WHITE)
        tvTitle.isSingleLine = true
        tvTitle.ellipsize = android.text.TextUtils.TruncateAt.END

        // 副行：歌手(青) · 类型(蓝) · 语种(粉) · 热度(灰)，分色参考手绘稿
        val meta = LinearLayout(this)
        meta.orientation = LinearLayout.HORIZONTAL
        meta.gravity = Gravity.CENTER_VERTICAL
        fun seg(text: String, color: Int) {
            if (text.isEmpty()) return
            val t = TextView(this)
            t.text = text
            t.textSize = 13f
            t.setTextColor(color)
            meta.addView(t)
        }
        seg(artist, C_ARTIST)
        seg(if (ty.isEmpty()) "" else " · $ty", C_TYPE)
        seg(if (lang.isEmpty()) "" else " · $lang", C_LANG)
        seg(if (plays >= 3) " · 🔥$plays" else "", C_MUT)
        val mid = LinearLayout(this)
        mid.orientation = LinearLayout.VERTICAL
        mid.addView(tvTitle)
        mid.addView(meta)
        mid.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        row.addView(mid)

        // 收藏按钮：与「点歌」同高同大小，光标可到达（点歌按钮向左一步）
        val fav = Button(this)
        paintFav(fav, id)
        fav.isAllCaps = false
        fav.minWidth = 0
        fav.minimumWidth = 0
        fav.isFocusable = true
        fav.isFocusableInTouchMode = true
        favButtons[id] = fav
        fav.setOnFocusChangeListener { _, has ->
            if (has) {
                paintRow(true)
                fav.background = roundBg(C_FOCUS, 0xFFFFFFFF.toInt(), 2)
                fav.setTextColor(Color.WHITE)
                fav.scaleX = 1.08f; fav.scaleY = 1.08f
            } else {
                paintRow(false)
                paintFav(fav, id)
                fav.scaleX = 1f; fav.scaleY = 1f
            }
        }
        fav.setOnClickListener {
            Thread {
                post("/api/favs/toggle", """{"songId":"$id"}""")
                main.post {
                    val body = get("/api/state")
                    if (body != null) {
                        val favs = JSONObject(body).optJSONArray("favIds") ?: JSONArray()
                        val set = HashSet<String>()
                        for (i in 0 until favs.length()) set.add(favs.optString(i))
                        favIds = set
                    }
                    paintFav(fav, id)
                    currentIsFav = favIds.contains(currentSongId)
                    applyFavStyle()
                }
            }.start()
        }
        row.addView(fav)

        val add = Button(this)
        applyOrderStyle(add, id, ::paintRow)
        orderButtons[id] = add
        add.setOnClickListener { orderSong(id) }
        row.addView(add)

        listContainer.addView(row)
    }

    /** 收藏按钮两种状态：已收藏=红底白心，未收藏=深底灰心（尺寸与「点歌」一致） */
    private fun paintFav(b: Button, id: String) {
        val on = favIds.contains(id)
        b.text = if (on) "♥" else "♡"
        b.textSize = 17f
        b.typeface = Typeface.DEFAULT_BOLD
        b.setPadding(dp(14), dp(7), dp(14), dp(7))
        b.background = roundBg(if (on) C_ACC else C_CARD2, if (on) C_ACC else 0xFF3A3F52.toInt(), 1)
        b.setTextColor(if (on) Color.WHITE else C_MUT)
    }

    /** 点过歌的按钮要变成明显不同的颜色（绿底），一眼看出"这首已经点了" */
    private fun applyOrderStyle(b: Button, id: String, paintRow: ((Boolean) -> Unit)? = null) {
        paintOrder(b, id)
        if (b.tag != "bound") {
            b.tag = "bound"
            b.isFocusable = true
            b.isFocusableInTouchMode = true
            b.setOnFocusChangeListener { _, has ->
                if (has) {
                    paintRow?.invoke(true)
                    b.background = roundBg(C_FOCUS, 0xFFFFFFFF.toInt(), 2)
                    b.setTextColor(Color.WHITE)
                    b.scaleX = 1.08f; b.scaleY = 1.08f
                } else {
                    paintRow?.invoke(false)
                    paintOrder(b, id)
                    b.scaleX = 1f; b.scaleY = 1f
                }
            }
        }
    }

    private fun paintOrder(b: Button, id: String) {
        val queued = queueIndexOf(id) >= 0
        val isNow = id == currentSongId
        b.isAllCaps = false
        b.textSize = 13f
        b.typeface = Typeface.DEFAULT_BOLD
        b.setPadding(dp(14), dp(7), dp(14), dp(7))
        when {
            queued -> {
                b.text = "✓ 已点"
                b.background = roundBg(0xFF12351F.toInt(), C_OK, 1)
                b.setTextColor(C_OK)
            }
            isNow -> {
                b.text = "● 演唱中"
                b.background = roundBg(0xFF3A2A10.toInt(), C_GOLD, 1)
                b.setTextColor(C_GOLD)
            }
            else -> {
                b.text = "点歌"
                b.background = roundBg(C_ACC, C_ACC, 0)
                b.setTextColor(Color.WHITE)
            }
        }
    }

    private fun queueIndexOf(id: String): Int {
        for (i in 0 until lastQueue.length()) {
            val it = lastQueue.optJSONObject(i) ?: continue
            if (it.optJSONObject("song")?.optString("id") == id) return i
        }
        return -1
    }

    /** 状态变化后把所有"点歌/收藏"按钮刷成最新状态 */
    private fun refreshOrderButtons() {
        orderButtons.forEach { (id, b) -> applyOrderStyle(b, id) }
        favButtons.forEach { (id, b) -> paintFav(b, id) }
    }

    /** 列表刷新后把光标放到第一行的「点歌」按钮上 */
    private fun focusFirstOrderButton() {
        main.post {
            val first = listContainer.getChildAt(0) as? LinearLayout ?: return@post
            (first.getChildAt(first.childCount - 1) as? Button)?.requestFocus()
        }
    }

    /** 刷新完要不要抢焦点：连续输入首字母时不抢，光标留在字母区 */
    private fun maybeFocusFirst() {
        if (focusListAfterLoad) focusFirstOrderButton()
    }

    private fun addArtistRow(artist: JSONObject) {
        val name = artist.optString("name")
        val id = artist.optString("id")
        val count = artist.optInt("count", 0)
        val reg = artist.optString("region", "")
        val gen = artist.optString("gender", "")

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(16), dp(14), dp(16), dp(14))
        row.background = roundBg(C_CARD, 0xFF2A2F3D.toInt(), 1)
        row.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, 0, 0, dp(8)) }
        row.isFocusable = true
        row.isClickable = true
        row.setOnFocusChangeListener { _, hasFocus ->
            row.background = roundBg(
                if (hasFocus) 0xFF5A1F30.toInt() else C_CARD,
                if (hasFocus) 0xFFFFFFFF.toInt() else 0xFF2A2F3D.toInt(),
                if (hasFocus) 2 else 1
            )
        }
        row.setOnClickListener {
            artistName = name
            tab = Tab.SONGS
            focusListAfterLoad = true
            refreshBrowser()
        }

        val iv = ImageView(this)
        iv.layoutParams = LinearLayout.LayoutParams(dp(76), dp(76)).apply { rightMargin = dp(14) }
        iv.scaleType = ImageView.ScaleType.CENTER_CROP
        iv.setBackgroundColor(C_CARD2)
        val cachedAv = avatarCache.get("/artist/$id")
        if (cachedAv != null) {
            iv.setImageBitmap(cachedAv)
        } else {
            Thread {
                val bmp = loadBitmap("/api/artists/$id/avatar")
                if (bmp != null) {
                    avatarCache.put("/artist/$id", bmp)
                    main.post { if (!isFinishing) iv.setImageBitmap(bmp) }
                }
            }.start()
        }
        row.addView(iv)

        val tv = TextView(this)
        val meta = listOf(reg, gen).filter { it.isNotEmpty() }.joinToString(" · ")
        tv.text = "$name" + (if (meta.isNotEmpty()) " ｜ $meta" else "") + " ｜ ${count}首"
        tv.textSize = 16f
        tv.setTextColor(Color.WHITE)
        tv.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        row.addView(tv)

        listContainer.addView(row)
    }

    private fun orderSong(id: String) {
        Thread {
            val ok = post("/api/queue", """{"songId":"$id","by":"遥控"}""")
            main.post {
                if (ok) {
                    toastMsg("已点歌 ✅")
                    refreshOrderButtons()
                } else {
                    toastMsg("这首已经在已点列表里了")
                }
            }
        }.start()
    }

    /* ---------------- 二维码 ---------------- */

    private fun renderQr() {
        try {
            val text = "$serverBase/m/"
            val hints = mapOf(EncodeHintType.MARGIN to 1, EncodeHintType.CHARACTER_SET to "UTF-8")
            val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 600, 600, hints)
            val bmp = Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.RGB_565)
            for (x in 0 until matrix.width) {
                for (y in 0 until matrix.height) {
                    bmp.setPixel(x, y, if (matrix[x, y]) 0xFF111111.toInt() else 0xFFFFFFFF.toInt())
                }
            }
            qrBig.setImageBitmap(bmp)
            qrSide.setImageBitmap(bmp)
            qrHome.setImageBitmap(bmp)
            findViewById<ImageView>(R.id.qrPlay).setImageBitmap(bmp)
            findViewById<TextView>(R.id.idleRoom).text = getString(R.string.app_name)
        } catch (_: Exception) {
        }
    }

    /* ---------------- HTTP ---------------- */

    private fun post(path: String, body: String? = null): Boolean {
        return try {
            val json = "application/json; charset=utf-8".toMediaType()
            val req = Request.Builder().url(serverBase + path)
                .post((body ?: "{}").toRequestBody(json))
                .build()
            http.newCall(req).execute().use { it.isSuccessful }
        } catch (e: Exception) {
            false
        }
    }

    private fun get(path: String): String? {
        return try {
            val req = Request.Builder().url(serverBase + path).build()
            http.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string() else null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun songListOf(path: String): JSONArray {
        return JSONObject(get(path) ?: "{}").optJSONArray("items") ?: JSONArray()
    }

    private fun loadBitmap(path: String): Bitmap? {
        return try {
            val req = Request.Builder().url(serverBase + path).build()
            http.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.byteStream()?.use { android.graphics.BitmapFactory.decodeStream(it) } else null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun headCode(url: String): Int {
        return try {
            val req = Request.Builder().url(serverBase + url).head().build()
            http.newCall(req).execute().use { it.code }
        } catch (e: Exception) {
            -1
        }
    }

    private fun urlencode(v: String): String = java.net.URLEncoder.encode(v, "UTF-8")

    private fun toastMsg(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        super.onDestroy()
        releasePlayer()
    }
}

/** LinearLayout.forEach 扩展（避免依赖 androidx core ktx） */
private inline fun android.view.ViewGroup.forEach(action: (View) -> Unit) {
    for (i in 0 until childCount) action(getChildAt(i))
}
