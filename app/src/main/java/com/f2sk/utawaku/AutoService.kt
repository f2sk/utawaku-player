package com.f2sk.utawaku

import android.graphics.Bitmap
import android.media.MediaDescription
import android.media.MediaMetadata
import android.media.browse.MediaBrowser
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle
import android.service.media.MediaBrowserService

/**
 * Android Auto から見える「メディアアプリ」。Android Auto がつながっている間だけ動く。
 * 音は YouTube Music / YouTube が出すので、ここは Seq の状態を写し、車からの操作を Seq に渡すだけ。
 */
class AutoService : MediaBrowserService() {
    private lateinit var session: MediaSession
    private var metaSig: String? = null
    private val update: () -> Unit = { publish() }

    // ---- 車の画面を YouTube Music に取られないようにする ----
    // Android Auto は「最後に再生を始めたアプリ」を前に出す。音を出すのは YouTube Music / YouTube なので、
    // 曲が始まるたびに順番の先頭を取られる。相手が鳴り始めたら、こちらを先頭へ戻す
    private val h = android.os.Handler(android.os.Looper.getMainLooper())
    private var wasPlaying = false
    private val reclaim = Runnable {
        if (!Seq.active || !Seq.playing) return@Runnable
        // 「次の曲へ移動中」は、前の状態に関係なく順番の先頭に入る（MediaSessionStack の決まり）
        session.setPlaybackState(PlaybackState.Builder().setState(PlaybackState.STATE_SKIPPING_TO_NEXT, 0, 0f).build())
        publish()
        // 順番だけ変えても Android Auto は読み直さない。有効/無効の切り替えで一覧の変化を知らせて、読み直させる
        session.isActive = false
        session.isActive = true
    }

    override fun onCreate() {
        super.onCreate()
        L.init(this)
        L.d("Auto: サービス開始")
        // スマホの画面を開かずに車から始めた時は、ここが最初の起動になる
        if (Songs.all.isEmpty()) { Songs.load(this); Library.load(this) }
        Art.init(this)
        Seq.attach(this)
        session = MediaSession(this, "Utawaku").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { L.d("Auto: 再生"); play() }
                override fun onPlayFromMediaId(id: String?, extras: Bundle?) { L.d("Auto: 選択 $id"); play() }
                override fun onPause() { L.d("Auto: 一時停止"); if (Seq.playing) Seq.togglePause(null) }
                override fun onStop() { L.d("Auto: 停止"); if (Seq.playing) Seq.togglePause(null) }
                override fun onSkipToNext() { L.d("Auto: 次へ"); Seq.next() }
                override fun onSkipToPrevious() { L.d("Auto: 前へ"); Seq.prev() }
                override fun onSeekTo(ms: Long) { L.d("Auto: 移動 ${ms}ms"); Seq.seekWithin(ms) }
            })
            isActive = true
        }
        sessionToken = session.sessionToken
        Seq.listen(update)
        publish()
    }

    override fun onDestroy() {
        L.d("Auto: サービス終了")
        Seq.unlisten(update)
        h.removeCallbacks(reclaim)
        session.release()
        super.onDestroy()
    }

    /** 再生: 曲送り中なら再開。止まっていれば 前の曲 → キューの先頭 → 一番新しい配信 の順で始める */
    private fun play() {
        val a = if (Seq.canLaunchBg()) this else null   // 相手のアプリが起動していない時の起動用
        when {
            Seq.active || Seq.current != null -> if (!Seq.active || !Seq.playing) Seq.togglePause(a)
            Library.queue.isNotEmpty() -> Seq.playFromQueue(0, a)
            else -> Seq.play(Songs.all, 0, a)
        }
    }

    // ---- 一覧（試作なので1項目だけ）----

    override fun onGetRoot(pkg: String, uid: Int, hints: Bundle?): BrowserRoot? {
        // 名乗った名前が本物で、Android Auto か自分自身の時だけ許す
        val real = packageManager.getPackagesForUid(uid)?.contains(pkg) == true
        val ok = real && (pkg == "com.google.android.projection.gearhead" || pkg == packageName)
        L.d("Auto: 接続 $pkg ${if (ok) "許可" else "拒否"}")
        return if (ok) BrowserRoot("root", null) else null
    }

    override fun onLoadChildren(parent: String, result: Result<MutableList<MediaBrowser.MediaItem>>) {
        val d = MediaDescription.Builder().setMediaId("play").setTitle("再生する")
            .setSubtitle("前の続き、またはキューの先頭から").build()
        result.sendResult(mutableListOf(MediaBrowser.MediaItem(d, MediaBrowser.MediaItem.FLAG_PLAYABLE)))
    }

    // ---- 車の画面へ出す内容 ----

    private fun publish() {
        val now = Seq.playing
        if (now && !wasPlaying) { h.removeCallbacks(reclaim); h.postDelayed(reclaim, RECLAIM_MS) }
        wasPlaying = now
        val s = Seq.current
        val p = Seq.progress()
        val url = s?.let { Art.urlFor(it) }
        val bmp = url?.let { Art.cached(it) }
        // 曲の情報は変わった時だけ送る（画像が付くので大きい）
        val sig = "${s?.key}|${p?.second}|$url|${bmp != null}"
        if (sig != metaSig) {
            metaSig = sig
            session.setMetadata(MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, s?.title ?: "歌枠プレイヤー")
                .putString(MediaMetadata.METADATA_KEY_ARTIST, s?.artist ?: "")
                .putString(MediaMetadata.METADATA_KEY_ALBUM, s?.let { "${it.date} ${it.streamTitle}" } ?: "")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, p?.second ?: -1)
                .apply { if (bmp != null) putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, small(bmp)) }
                .build())
            if (url != null && bmp == null) Art.load(url) { if (it != null) publish() }
        }
        val st = when {
            !Seq.active -> if (s == null) PlaybackState.STATE_NONE else PlaybackState.STATE_PAUSED
            // 配信の切替・頭出しの途中も「再生中」と伝える（位置は 0 で止めておく）。一瞬でも再生中でなくなると、
            // Android Auto は「再生中のアプリは YouTube Music だけ」と見て、車の画面をそちらへ切り替えてしまう
            Seq.st != Seq.St.PLAYING -> PlaybackState.STATE_PLAYING
            Seq.playing -> PlaybackState.STATE_PLAYING
            else -> PlaybackState.STATE_PAUSED
        }
        session.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_PLAY_FROM_MEDIA_ID)
            .setState(st, p?.first ?: 0, if (Seq.st == Seq.St.PLAYING && Seq.playing) 1f else 0f)
            .build())
    }

    private companion object {
        /** 相手が鳴り始めてから先頭へ戻すまで（切替の途中は状態が何度か行き来するので、落ち着いてから） */
        const val RECLAIM_MS = 400L
    }

    /** 送る画像は横 400px まで（アプリ間で渡せる量に上限がある） */
    private fun small(b: Bitmap) = if (b.width <= 400) b else Bitmap.createScaledBitmap(b, 400, b.height * 400 / b.width, true)
}
