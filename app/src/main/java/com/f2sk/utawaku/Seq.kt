package com.f2sk.utawaku

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.app.ActivityOptions
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager

/**
 * YouTube Music を外から操作して、キューの曲を区間（start〜end）だけ順に再生する。
 *
 * 曲の切替:
 *   同じ配信が流れている → seekTo(start)
 *   別の配信            → playFromUri(配信URL) → 曲名が変わり PLAYING になったら seekTo(start)
 *   相手のアプリのセッションが無い → 画面から URL で起動（前面にいる時しかできない）→ 同様に seekTo
 *
 * 操作する相手: ふだんは YouTube Music。YTM で再生できない配信（songs.json の "yt": true）だけ YouTube アプリ。
 *   アプリをまたぐ時は、それまでのアプリを明示的に一時停止する（音の二重化を防ぐ）
 *
 * 状態:
 *   IDLE      停止中
 *   SWITCHING 配信の切替待ち（playFromUri / 起動の後）
 *   GRANTING  このアプリを使用中扱いにする表示が出るのを待つ（相手アプリに音の出力権を取らせるため）
 *   SEEKING   開始位置への移動待ち
 *   PLAYING   区間再生中。終了秒で次へ。YTM 側で操作されたら（曲名が変わる/区間外へ飛ぶ）止める
 */
object Seq {
    private const val YTM = "com.google.android.apps.youtube.music"
    private const val YT = "com.google.android.youtube"
    /** 試験用に操作先を固定する（null = 配信ごとに自動。YTM で流れない配信だけ YouTube） */
    private var force: String? = null
    /** 曲 s を流すアプリ */
    private fun appFor(s: Song?) = force ?: if (s?.yt == true) YT else YTM
    private fun appName(p: String) = if (p == YT) "YouTube" else "YouTube Music"
    /** 相手のアプリに渡す配信の URL */
    /** 開始位置 t 付き。無いと前回見た位置から 1〜2 秒鳴ってから曲の頭へ飛ぶ（別の曲が一瞬聞こえる） */
    private fun urlOf(s: Song, app: String = appFor(s)) =
        (if (app == YT) "https://www.youtube.com/watch?v=${s.videoId}" else "https://music.youtube.com/watch?v=${s.videoId}") +
            "&t=${s.start}s"
    private const val POLL_MS = 200L
    private const val OVERLAY_WAIT_MS = 300L   // 重ね表示を出してから操作するまで
    private const val OVERLAY_KEEP_MS = 8000L  // 重ね表示を消すまで（YTM がフォーカスを取り終えるまで）
    /** 流せない配信が続けてこれを超えたら止める（全部流せない時に延々と飛ばさない。同じ配信の曲は1と数える） */
    private const val MAX_SKIPS = 5

    enum class St { IDLE, GRANTING, SWITCHING, SEEKING, PLAYING }

    private val h = Handler(Looper.getMainLooper())
    private var ctx: Context? = null
    /** アプリごとのセッション（YTM と YouTube の両方を持つ） */
    private val mcs = HashMap<String, MediaController>()
    /** 今の曲を流しているアプリのセッション */
    private val mc: MediaController? get() = mcs[appFor(current)]

    var st = St.IDLE; private set
    /** 再生中の一覧（全曲の絞り込み結果やプレイリスト）と、その中の位置 */
    var context: List<Song> = emptyList(); private set
    var ctxIdx = 0; private set
    /** 今（または曲送りが外れる直前）の曲。曲送り中かどうかは active で見る */
    var current: Song? = null; private set
    /** 今の曲がキューから来たか（表示用） */
    var fromQueue = false; private set
    val active: Boolean get() = st != St.IDLE
    /** 試験用: 各曲を先頭から N 秒だけ再生する（null なら区間どおり）。試験コマンドの play でだけ付き、停止・画面からの再生で消える */
    var testSec: Int? = null; private set
    /** 停止した理由など、画面に出す一言 */
    var message = ""; private set

    private val listeners = mutableSetOf<() -> Unit>()
    fun listen(f: () -> Unit) { listeners += f }
    fun unlisten(f: () -> Unit) { listeners -= f }
    private fun fire() = listeners.toList().forEach { it() }
    /** キュー・プレイリストが変わった時に Library から呼ぶ */
    fun changed() = fire()

    private var stateSince = 0L
    private var beforeTitle: String? = null   // 切替前の曲名（切替検知用）
    private var playingTitle: String? = null  // 区間再生中の配信の曲名（手動操作の検知用）
    private var tries = 0
    private var skips = 0
    /** 前の曲を流したアプリ（アプリをまたいだかの判定用。null = 再生開始直後） */
    private var lastApp: String? = null
    /** このアプリの画面が見えているか（MainActivity の onStart/onStop で更新） */
    @Volatile var uiVisible = false
    private var skippedVid: String? = null

    // ---------------- セッション ----------------

    /** 操作先を固定する（試験用。adb の cmd=player to=yt|ytm|auto から） */
    fun setTarget(to: String?) {
        stop()
        force = when (to) { "yt" -> YT; "ytm" -> YTM; else -> null }
        L.d("操作先: ${force ?: "自動（配信ごと）"}")
    }

    fun attach(c: Context) {
        ctx = c.applicationContext
        L.init(c)
        val msm = c.getSystemService(MediaSessionManager::class.java)
        val comp = ComponentName(c, ListenerService::class.java)
        try {
            msm.addOnActiveSessionsChangedListener({ pick(it) }, comp, h)
            pick(msm.getActiveSessions(comp))
        } catch (e: SecurityException) {
            L.d("通知アクセス未許可")
        }
    }

    val hasAccess: Boolean
        get() = try {
            val c = ctx ?: return false
            c.getSystemService(MediaSessionManager::class.java)
                .getActiveSessions(ComponentName(c, ListenerService::class.java)); true
        } catch (e: SecurityException) { false }

    private fun pick(list: List<MediaController>?) {
        for (app in listOf(YTM, YT)) {
            val found = list?.firstOrNull { it.packageName == app } ?: continue  // 一時的に消えても前のを保持
            val old = mcs[app]
            if (found.sessionToken == old?.sessionToken) continue
            old?.unregisterCallback(cbFor(app))
            mcs[app] = found.also { it.registerCallback(cbFor(app), h) }
            L.d("セッション接続 ${appName(app)}")
        }
    }

    private val cbs = HashMap<String, MediaController.Callback>()
    private fun cbFor(app: String) = cbs.getOrPut(app) {
        object : MediaController.Callback() {
            // 今の曲を流していないほうのアプリの変化は画面に関係ないので知らせない
            override fun onMetadataChanged(m: MediaMetadata?) { if (app == appFor(current)) fire() }
            override fun onPlaybackStateChanged(state: PlaybackState?) { if (app == appFor(current)) fire() }
            override fun onSessionDestroyed() { L.d("セッション破棄 ${appName(app)}"); mcs.remove(app) }
        }
    }

    /** app 以外で鳴っているアプリを一時停止する（音の二重化を防ぐ。オーディオフォーカス任せにしない） */
    private fun pauseOthers(app: String) {
        lastApp = app
        for ((p, c) in mcs) if (p != app && c.playbackState?.state == PlaybackState.STATE_PLAYING) {
            L.d("${appName(p)} を一時停止（位置 ${posOf(c) / 1000.0}s）")
            c.transportControls.pause()
        }
    }

    private fun title(c: MediaController? = mc): String? = c?.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
    private fun isPlaying(c: MediaController? = mc) = c?.playbackState?.state == PlaybackState.STATE_PLAYING

    /** 最後の報告位置から経過時間ぶん進めた推定位置(ms) */
    private fun pos(): Long = posOf(mc)
    private fun posOf(c: MediaController?): Long {
        val s = c?.playbackState ?: return -1
        if (s.state != PlaybackState.STATE_PLAYING) return s.position
        return s.position + ((SystemClock.elapsedRealtime() - s.lastPositionUpdateTime) * s.playbackSpeed).toLong()
    }

    /** YTM で今流れている配信が s の配信か（全角/半角・空白の違いを無視してタイトル比較） */
    private fun nowPlays(s: Song, c: MediaController? = mc): Boolean {
        val t = title(c) ?: return false
        return norm(t) == norm(s.streamTitle)
    }
    private fun norm(t: String) = java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFKC)
        .replace(Regex("\\s+"), "")

    private fun endSec(s: Song) = testSec?.let { s.start + it } ?: s.end

    // ---------------- 操作 ----------------

    /**
     * 一覧 list の i 曲目から再生（以後はキュー → 一覧の続き の順）。
     * activity は YTM 未起動時の起動に使う（前面にいる画面から呼ぶこと）
     */
    fun play(list: List<Song>, i: Int, activity: Context?, test: Int? = null) {
        testSec = test
        if (st != St.IDLE) finishQueueHead()   // キューの曲の途中で別の曲を選んだ = その曲は流し終えた扱い
        context = list
        if (context.isEmpty()) return
        ctxIdx = context.indexOf(list[i]).coerceAtLeast(0)
        start(context[ctxIdx], false, activity)
    }

    /** キューの i 番目から再生（それより前のキューは捨てる。i 番目は流し終えるまでキューの先頭に残す） */
    fun playFromQueue(i: Int, activity: Context?) {
        testSec = null
        val s = Library.dropBefore(i) ?: return
        start(s, true, activity)
    }

    /** 今キューの先頭の曲を流しているか（キュー画面で「再生中」と出す） */
    val playingFromQueue: Boolean
        get() = st != St.IDLE && fromQueue && Library.queue.firstOrNull()?.key == current?.key

    /** キューの先頭が今の曲か（一時停止・停止中も含む）。キューのクリアで残す・待ち曲数から除く */
    val headIsCurrent: Boolean
        get() = current != null && fromQueue && Library.queue.firstOrNull()?.key == current?.key

    /** キューから流していた曲を流し終えたので、キューから消す */
    private fun finishQueueHead() {
        if (fromQueue && Library.queue.firstOrNull()?.key == current?.key) Library.removeHead()
    }

    private fun start(s: Song, q: Boolean, activity: Context?) {
        current = s; fromQueue = q
        lastApp = null
        message = ""
        L.d("=== 再生開始 ${s.title}${if (q) "（キュー）" else " [${ctxIdx + 1}/${context.size}]"}${testSec?.let { " (試験 ${it}秒)" } ?: ""} ===")
        if (mc == null) {
            launch(s, activity)
        } else {
            goTo(s)
        }
        h.removeCallbacks(tick); h.post(tick)
        PlayService.start(ctx!!)
    }

    /** 次の曲: キューに曲があればそれ、無ければ一覧の続き */
    fun next() {
        if (st == St.IDLE) return
        finishQueueHead()
        val q = Library.queue.firstOrNull()   // 次の曲は流し終えるまでキューに残す
        val n = q ?: context.getOrNull(ctxIdx + 1)?.also { ctxIdx++ }
        if (n == null) { mc?.transportControls?.pause(); stop("最後まで再生しました"); return }
        fromQueue = q != null
        goTo(n)
    }

    /** 曲の頭から3秒以上たっていれば頭出し、それ以内なら一覧の前の曲（一般的なプレーヤーと同じ） */
    fun prev() {
        if (st == St.IDLE) return
        val p = progress()
        if (p != null && p.first > 3000 || ctxIdx == 0 && !fromQueue || context.isEmpty()) { seekWithin(0); return }
        if (!fromQueue) ctxIdx--
        finishQueueHead()
        fromQueue = false
        goTo(context[ctxIdx])
    }

    // ---------------- 画面向け ----------------

    val playing: Boolean get() = isPlaying()
    /** 「12/988」または「キュー」 */
    val position: String get() = if (fromQueue) "キュー" else "${ctxIdx + 1}/${context.size}"
    val prevSong: Song? get() = if (st == St.IDLE) null else if (fromQueue) context.getOrNull(ctxIdx) else context.getOrNull(ctxIdx - 1)
    val nextSong: Song? get() = if (st == St.IDLE) null
        else Library.queue.getOrNull(if (playingFromQueue) 1 else 0) ?: context.getOrNull(ctxIdx + 1)

    /** 曲の中での (経過ms, 曲の長さms)。区間再生中でなければ経過は 0 */
    fun progress(): Pair<Long, Long>? {
        val s = current ?: return null
        val len = (endSec(s) - s.start) * 1000L
        val e = if (st == St.PLAYING) (pos() - s.start * 1000L).coerceIn(0, len) else 0
        return e to len
    }

    /** 曲の中の ms へ移動（区間再生中のみ） */
    fun seekWithin(ms: Long) {
        val s = current ?: return
        if (st != St.PLAYING) return
        mc?.transportControls?.seekTo(s.start * 1000L + ms)
    }

    /** YTM の再生画面を開く（前面の画面から呼ぶ） */
    fun openYtm() {
        val pi = mc?.sessionActivity ?: return
        if (Build.VERSION.SDK_INT >= 34) {
            pi.send(ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(
                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle())
        } else pi.send()
    }

    // ---------------- 事前調査（どの配信が YTM で流れるか）----------------

    /**
     * 全配信を1本ずつ playFromUri して、流れたか/流れないかを files/survey.txt に書く。
     * 曲送り・キューは使わない。adb の cmd=survey から呼ぶ（画面オンで使う想定）
     */
    fun survey() {
        val c = ctx ?: return
        stop()
        val streams = Songs.all.distinctBy { it.videoId }
        val out = java.io.File(c.filesDir, "survey.txt").also { it.writeText("") }
        val app = force ?: YTM
        fun m() = mcs[app]
        L.d("=== 調査開始 ${streams.size}本 → ${appName(app)} ===")
        var i = 0
        var t0 = 0L
        var before: String? = null
        fun rec(r: String) {
            val s = streams[i]
            val line = "${s.videoId}\t$r\t${s.date}\t${s.streamTitle}\t[${title(m())}]"
            L.d("調査 ${i + 1}/${streams.size} $line")
            out.appendText(line + "\n")
            i++
        }
        val step = object : Runnable {
            override fun run() {
                if (i >= streams.size) { m()?.transportControls?.pause(); L.d("=== 調査終了 ==="); return }
                val m = m() ?: run { L.d("調査中断: セッションなし"); return }
                val s = streams[i]
                val dt = SystemClock.elapsedRealtime() - t0
                if (t0 == 0L) {
                    before = title(m)
                    m.transportControls.playFromUri(Uri.parse(urlOf(s, app)), null)
                    t0 = SystemClock.elapsedRealtime()
                } else if (dt > 1500 && m.playbackState?.state == PlaybackState.STATE_ERROR && nowPlays(s, m)) {
                    rec("NG_ERROR"); t0 = 0L
                } else if (isPlaying(m) && nowPlays(s, m)) {
                    rec("OK"); t0 = 0L
                } else if (dt > 1500 && isPlaying(m) && title(m) != before) {
                    rec("NG_OTHER"); t0 = 0L   // 別の動画へ飛ばされた
                } else if (dt > 15000) {
                    rec("NG_TIMEOUT"); t0 = 0L
                }
                h.postDelayed(this, if (t0 == 0L) 1000 else POLL_MS)
            }
        }
        h.post(step)
    }

    /** 背面から相手のアプリを起動できるか（「他のアプリの上に重ねて表示」の許可があれば Android が認める） */
    /** このアプリを一時的に「使用中」扱いにする（画面オンなら見えない重ね表示、オフなら透明な画面）。できなければ false */
    private fun grantByUi(): Boolean {
        val c = ctx ?: return false
        if (!canLaunchBg()) return false
        if (c.getSystemService(android.os.PowerManager::class.java).isInteractive) return showOverlay()
        return try {
            c.startActivity(Intent(c, WakeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
            L.d("透明な画面を起動")
            overlay = View(c)  // 待ち中の目印（重ね表示ではないので消す時は何もしない）
            h.removeCallbacks(hideOverlayR); h.postDelayed(hideOverlayR, OVERLAY_KEEP_MS)
            true
        } catch (e: Exception) { L.d("透明な画面の起動に失敗 $e"); false }
    }

    private var overlay: View? = null
    private val hideOverlayR = Runnable { hideOverlay() }
    /** 見えない重ね表示を出す（数秒で自動で消す）。出せなければ false */
    private fun showOverlay(): Boolean {
        val c = ctx ?: return false
        if (!canLaunchBg()) return false
        return try {
            val v = View(c)
            val lp = WindowManager.LayoutParams(1, 1, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START }
            c.getSystemService(WindowManager::class.java).addView(v, lp)
            overlay = v
            L.d("見えない重ね表示を出す")
            h.removeCallbacks(hideOverlayR); h.postDelayed(hideOverlayR, OVERLAY_KEEP_MS)
            true
        } catch (e: Exception) { L.d("重ね表示に失敗 $e"); false }
    }
    private fun hideOverlay() {
        val v = overlay ?: return
        overlay = null
        if (v.parent == null) return  // 透明な画面の時の目印
        try { ctx?.getSystemService(WindowManager::class.java)?.removeViewImmediate(v) } catch (_: Exception) {}
        L.d("重ね表示を消す")
    }

    fun canLaunchBg(): Boolean = ctx?.let { android.provider.Settings.canDrawOverlays(it) } ?: false

    /** 今の曲を流せないので飛ばして次へ */
    private fun skip(why: String) {
        val s = current ?: return
        val newStream = s.videoId != skippedVid
        if (newStream) { skips++; skippedVid = s.videoId }
        L.d("飛ばす: ${s.title}（$why）")
        if (skips > MAX_SKIPS) { stop("流せない曲が続いたので止めました（$why）"); return }
        // 知らせは配信ごとに1回（同じ配信の曲を続けて飛ばす時に何度も出さない）
        if (newStream) ctx?.let { c ->
            android.widget.Toast.makeText(c, "${s.date} の配信を飛ばしました（$why）", android.widget.Toast.LENGTH_SHORT).show()
        }
        h.post { next() }   // 呼び出し元の処理を終えてから次へ
    }

    fun stop(msg: String = "") {
        testSec = null
        if (st == St.IDLE && msg.isEmpty()) return
        st = St.IDLE
        message = msg
        h.removeCallbacks(tick)
        L.d("=== 停止 $msg ===")
        fire()
        ctx?.let { PlayService.stop(it) }
    }

    /**
     * 再生/一時停止。曲送り中は YTM をそのまま一時停止/再開（一時停止中も曲送りは待機）。
     * 曲送りが外れていたら（YTM 側で別の曲にされた等）直前の曲から曲送りを再開する。
     */
    fun togglePause(activity: Context?) {
        if (st == St.IDLE) {
            current?.let { start(it, fromQueue, activity) }
            return
        }
        val c = mc ?: run {
            // 一時停止している間に相手のアプリが終了した → 起動し直して、今の曲の頭から
            L.d("相手のアプリが終了していたので起動し直す")
            current?.let { start(it, fromQueue, activity ?: ctx?.takeIf { canLaunchBg() }) }
            return
        }
        if (isPlaying()) c.transportControls.pause() else c.transportControls.play()
    }

    /** URL で起動する（相手のアプリにセッションが無い時、または YTM に音の出力権を取らせたい時）。
     *  背面からの起動は「他のアプリの上に重ねて表示」の許可が要る */
    private fun launch(s: Song, activity: Context?) {
        val app = appFor(s)
        val a = activity ?: run { stop("${appName(app)} が起動していません"); return }
        L.d("${s.title} : ${appName(app)} を URL で起動 ${s.videoId}")
        pauseOthers(app)
        // セッションが既にあれば、一時停止中の前の配信が鳴り出したのを切替完了と取り違えないよう曲名を覚えておく
        beforeTitle = title(mcs[app])
        a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(urlOf(s))).setPackage(app)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        tries = 1
        go(St.SWITCHING)
    }

    private fun goTo(s: Song) {
        current = s
        Library.played(s.key)
        // セッションが無ければ URL で起動を試す（背面からは Android に止められることがある → 切替待ちで時間切れ）
        val c = mc ?: run {
            // 背面からの起動は Android に止められる。「他のアプリの上に重ねて表示」が許可されていれば起動できる
            if (canLaunchBg()) launch(s, ctx) else skip("${appName(appFor(s))} が起動していません")
            return
        }
        // YTM / YouTube は裏から操作されると音の出力権（オーディオフォーカス）を Android に拒まれ、無音のまま
        // 「再生中」になる（logcat: "AudioHardening focus request ... ignored"）。このアプリの画面が見えていれば
        // 操作と一緒に一時権限[WIU]が渡るので通るが、画面オフや他アプリ表示中は渡らない
        // 見えない重ね表示（1px・透明）を出すとこのアプリが「見えている」扱いになり一時権限が渡る。表示が出てから操作する
        // 画面オフでは重ね表示が描画されず効かないので、代わりに透明な画面を一瞬起動する
        // YTM だけでなく YouTube も同じく拒まれる（実機で確認）ので、アプリをまたぐ切替すべてで行う
        if (lastApp != appFor(s) && !uiVisible && overlay == null && canLaunchBg()) {
            pauseOthers(appFor(s))  // 待つ間に前の配信が次の曲へ流れ込まないよう、先に止める
            if (grantByUi()) {
                val key = s.key
                go(St.GRANTING)
                h.postDelayed({ if (st == St.GRANTING && current?.key == key) goTo(s) }, OVERLAY_WAIT_MS)
                return
            }
        }
        pauseOthers(appFor(s))
        tries = 1
        // 同じ配信が今流れているなら位置だけ移動
        if (nowPlays(s)) {
            playingTitle = title()
            // 止まっているアプリへの「再生」は音の出力権も取り直すので、取り直しの予約は消す
            if (!isPlaying()) c.transportControls.play()
            seek()
        } else {
            beforeTitle = title()
            L.d("${s.title} : playFromUri ${s.videoId}")
            c.transportControls.playFromUri(Uri.parse(urlOf(s)), null)
            go(St.SWITCHING)
        }
        fire()
    }

    private fun seek() {
        val s = current ?: return
        L.d("${s.title} : seekTo ${s.start}s")
        mc?.transportControls?.seekTo(s.start * 1000L)
        go(St.SEEKING)
    }

    private fun go(s: St) { st = s; stateSince = SystemClock.elapsedRealtime() }

    // ---------------- 監視ループ ----------------

    private val tick = object : Runnable {
        override fun run() {
            if (st == St.IDLE) return
            step()
            if (st != St.IDLE) h.postDelayed(this, POLL_MS)
        }
    }

    private fun step() {
        val c = mc
        val s = current ?: return
        val p = pos()
        val dt = SystemClock.elapsedRealtime() - stateSince
        when (st) {
            St.SWITCHING -> {
                // 読み込み中の seekTo は無視されるので、曲名が変わって PLAYING になってから
                if (c != null && title() != null && (title() != beforeTitle || nowPlays(s)) && isPlaying()) {
                    L.d("切替完了 ${dt}ms 「${title()}」 その時の位置 ${pos() / 1000.0}s")
                    playingTitle = title()
                    seek()
                } else if (dt > 12000) {
                    if (tries < 2 && c != null && c.playbackState?.state == PlaybackState.STATE_STOPPED && (uiVisible || canLaunchBg())) {
                        // 画面を閉じられたアプリは、セッションだけ「停止」で残って playFromUri に反応しないことがある → 起動し直す
                        L.d("切替が来ない（相手は停止中）→ 起動し直す")
                        launch(s, ctx)
                        tries = 2  // 起動しても来なければ飛ばす
                    } else if (tries < 2 && c != null) {
                        tries++
                        L.d("切替が来ない → playFromUri 再送")
                        c.transportControls.playFromUri(Uri.parse(urlOf(s)), null)
                        stateSince = SystemClock.elapsedRealtime()
                    } else skip("配信を切り替えられませんでした")
                }
            }
            St.SEEKING -> {
                if (p in s.start * 1000L - 2000..s.start * 1000L + 5000) {
                    L.d("開始位置 ${p / 1000.0}s (${dt}ms)")
                    skips = 0; skippedVid = null
                    playingTitle = title()
                    go(St.PLAYING)
                    fire()
                } else if (dt > 4000) {
                    if (tries < 3) { tries++; seek() } else stop("開始位置へ移動できませんでした")
                }
            }
            St.PLAYING -> {
                if (!isPlaying()) return  // 一時停止中は待つ
                if (p >= endSec(s) * 1000L) {
                    L.d("終了 ${p / 1000.0}s")
                    next()
                } else if (title() != playingTitle) {
                    stop("${appName(appFor(s))} 側で別の曲に変わったので止めました")
                } else if (p < s.start * 1000L - 5000 || p > s.end * 1000L + 5000) {
                    stop("${appName(appFor(s))} 側で再生位置が動かされたので止めました")
                }
            }
            St.GRANTING -> if (dt > 3000) goTo(s)  // 予約が何かで外れた時の保険
            St.IDLE -> {}
        }
    }
}
