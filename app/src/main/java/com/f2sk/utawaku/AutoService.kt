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
        session.setPlaybackState(stateOf(PlaybackState.STATE_SKIPPING_TO_NEXT, 0, 0f))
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
                override fun onPlayFromMediaId(id: String?, extras: Bundle?) { L.d("Auto: 選択 $id"); select(id ?: "") }
                override fun onPause() { L.d("Auto: 一時停止"); if (Seq.playing) Seq.togglePause(null) }
                override fun onStop() { L.d("Auto: 停止"); if (Seq.playing) Seq.togglePause(null) }
                override fun onSkipToNext() { L.d("Auto: 次へ"); Seq.next() }
                override fun onSkipToPrevious() { L.d("Auto: 前へ"); Seq.prev() }
                override fun onCustomAction(action: String, extras: Bundle?) {
                    when (action) { RANDOM -> toggleRandom(); HEART -> addToFavorite() }
                }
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

    /** ランダム補充の入/切。スマホの「全曲」のランダムボタンと同じ（選曲範囲は全曲） */
    private fun toggleRandom() {
        L.d("Auto: ランダム補充 ${if (Library.randomOn) "切" else "入"}")
        if (Library.randomOn) Library.stopRandom() else Library.startRandom(Songs.all.map { it.key })
    }

    private fun favorite() = Library.playlists.firstOrNull { it.name == FAVORITE }

    /** ハート: 今の曲を「お気に入り」に入れる（無ければ作る）。車ではリストを選ばせず、押し間違いで消えないよう外す操作もしない */
    private fun addToFavorite() {
        val s = Seq.current ?: return
        val added = Library.add(favorite() ?: Library.create(FAVORITE), s)
        L.d("Auto: お気に入り ${s.title} ${if (added) "追加" else "既にある"}")
    }

    // ---- 一覧（スマホのタブと同じ「キュー」「プレイリスト」。押した時の動きもスマホと同じ）----
    // ID: queue / playlists / p:番号:名前（プレイリスト） / q:位置:曲key（キューの曲） / s:番号:曲key（プレイリストの曲）

    /** 一覧で曲を選んだ */
    private fun select(id: String) {
        val a = if (Seq.canLaunchBg()) this else null
        val f = id.split(":", limit = 3)
        val n = f.getOrNull(1)?.toIntOrNull()
        val key = f.getOrNull(2)
        if (n == null || key == null) { play(); return }
        when (f[0]) {
            "q" -> {
                // 表示した後に曲が進んで位置がずれていることがあるので、曲で探し直す
                val i = Library.queue.indices.filter { Library.queue[it].key == key }.minByOrNull { kotlin.math.abs(it - n) } ?: return
                Seq.playFromQueue(i, a)
            }
            "s" -> {
                val songs = Library.playlists.getOrNull(n)?.songs ?: return
                val i = songs.indexOfFirst { it.key == key }
                if (i >= 0) Seq.play(songs, i, a)
            }
        }
    }

    private fun folder(id: String, title: String, sub: String?, icon: Int?) = MediaBrowser.MediaItem(
        MediaDescription.Builder().setMediaId(id).setTitle(title).setSubtitle(sub)
            .apply { if (icon != null) setIconBitmap(iconBitmap(icon)) }.build(), MediaBrowser.MediaItem.FLAG_BROWSABLE)

    private fun songItem(id: String, s: Song, now: Boolean) = MediaBrowser.MediaItem(
        MediaDescription.Builder().setMediaId(id).setTitle(s.title)
            .setSubtitle(if (now) "▶ 再生中　${s.sub}" else s.sub).build(), MediaBrowser.MediaItem.FLAG_PLAYABLE)

    private fun iconBitmap(res: Int): Bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).also { b ->
        getDrawable(res)!!.apply { setBounds(0, 0, 96, 96) }.draw(android.graphics.Canvas(b))
    }

    /** 今までに開かれた一覧と、その時の中身の印（変わったら読み直してもらう） */
    private val opened = mutableMapOf<String, Int>()

    private fun sigOf(parent: String): Int = when (parent) {
        "queue" -> (Library.queue.map { it.key } to Seq.playingFromQueue).hashCode()
        "playlists" -> Library.playlists.map { it.name to it.songs.size }.hashCode()
        else -> Library.playlists.getOrNull(parent.split(":").getOrNull(1)?.toIntOrNull() ?: -1)?.keys?.toList().hashCode()
    }

    /** キューやプレイリストが変わっていたら、その一覧だけ更新する */
    private fun refreshLists() {
        for ((id, old) in opened.toMap()) {
            val now = sigOf(id)
            if (now != old) { opened[id] = now; notifyChildrenChanged(id) }
        }
    }

    override fun onGetRoot(pkg: String, uid: Int, hints: Bundle?): BrowserRoot? {
        // 名乗った名前が本物で、Android Auto か自分自身の時だけ許す
        val real = packageManager.getPackagesForUid(uid)?.contains(pkg) == true
        val ok = real && (pkg == "com.google.android.projection.gearhead" || pkg == packageName)
        L.d("Auto: 接続 $pkg ${if (ok) "許可" else "拒否"}")
        return if (ok) BrowserRoot("root", Bundle().apply {
            // どの一覧も、画像を並べる形ではなく行で出す
            putBoolean("android.media.browse.CONTENT_STYLE_SUPPORTED", true)
            putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", 1)
            putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 1)
        }) else null
    }

    override fun onLoadChildren(parent: String, result: Result<MutableList<MediaBrowser.MediaItem>>) {
        val items = when {
            parent == "root" -> listOf(folder("queue", "キュー", null, R.drawable.ic_queue_add),
                folder("playlists", "プレイリスト", null, R.drawable.ic_heart))
            parent == "queue" -> Library.queue.mapIndexed { i, s -> songItem("q:$i:${s.key}", s, i == 0 && Seq.playingFromQueue) }
            parent == "playlists" -> Library.playlists.mapIndexed { i, p -> folder("p:$i:${p.name}", p.name, "${p.songs.size}曲", null) }
            parent.startsWith("p:") -> {
                val n = parent.split(":", limit = 3)[1].toIntOrNull() ?: -1
                Library.playlists.getOrNull(n)?.songs?.map { songItem("s:$n:${it.key}", it, false) } ?: emptyList()
            }
            else -> emptyList()
        }
        if (parent != "root") opened[parent] = sigOf(parent)
        result.sendResult(items.toMutableList())
    }

    // ---- 車の画面へ出す内容 ----

    private fun publish() {
        refreshLists()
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
                .putString(MediaMetadata.METADATA_KEY_ARTIST, s?.sub ?: "")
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
        session.setPlaybackState(stateOf(st, p?.first ?: 0, if (Seq.st == Seq.St.PLAYING && Seq.playing) 1f else 0f))
    }

    /** 再生状態。使える操作とランダムボタンは、どの状態でも同じものを付ける（途中で外すとボタンがちらつく） */
    private fun stateOf(st: Int, pos: Long, speed: Float) = PlaybackState.Builder()
        .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or
            PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_PLAY_FROM_MEDIA_ID)
        .setState(st, pos, speed)
        .apply {
            val inFav = Seq.current?.let { s -> favorite()?.keys?.contains(s.key) } == true
            addCustomAction(PlaybackState.CustomAction.Builder(HEART,
                if (inFav) "お気に入りに追加済み" else "お気に入りに追加",
                if (inFav) R.drawable.ic_heart else R.drawable.ic_heart_outline).build())
        }
        .addCustomAction(PlaybackState.CustomAction.Builder(RANDOM,
            if (Library.randomOn) "ランダム補充: 入" else "ランダム補充: 切",
            if (Library.randomOn) R.drawable.ic_shuffle_on else R.drawable.ic_shuffle).build())
        .build()

    private companion object {
        /** 相手が鳴り始めてから先頭へ戻すまで（切替の途中は状態が何度か行き来するので、落ち着いてから） */
        const val RECLAIM_MS = 400L
        const val RANDOM = "random"
        const val HEART = "heart"
        /** ハートの追加先のプレイリスト名 */
        const val FAVORITE = "お気に入り"
    }

    /**
     * 車の画面に送る画像。Android Auto の画像枠は正方形で、16:9 のままだと枠の横幅に合わせて小さく出るので、
     * スマホの画面と同じく中央を正方形に切り抜く。アプリ間で渡せる量に上限があるので 512px まで
     */
    private fun small(b: Bitmap): Bitmap {
        val n = minOf(b.width, b.height)
        val sq = Bitmap.createBitmap(b, (b.width - n) / 2, (b.height - n) / 2, n, n)
        return if (n <= 512) sq else Bitmap.createScaledBitmap(sq, 512, 512, true)
    }
}
