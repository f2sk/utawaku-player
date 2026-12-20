package com.f2sk.utawaku

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/**
 * 曲送り中だけ動く前面サービス。プロセスを生かしておくのと、通知から前へ/再生・一時停止/次へを操作するため。
 * 音は YTM が出すので、このサービス自体はメディア再生をしない（種別 specialUse）。
 */
class PlayService : Service() {
    companion object {
        private const val CH = "play"
        private const val ID = 1
        private const val A_PREV = "prev"
        private const val A_NEXT = "next"
        private const val A_TOGGLE = "toggle"
        /** 通知を出し直す最短間隔(ms) */
        private const val MIN_INTERVAL = 500L

        fun start(c: Context) { c.startForegroundService(Intent(c, PlayService::class.java)) }
        fun stop(c: Context) { c.stopService(Intent(c, PlayService::class.java)) }
    }

    private var loading: String? = null
    // 通知の出し直しは Android に 1秒5回までに間引かれる。
    // 中身が変わらなければ出さず、変わっても 0.5秒に1回までにまとめる
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var lastSig: String? = null
    private var lastAt = 0L
    private var pending = false
    private val flush = Runnable { pending = false; notifyIfChanged() }
    private val update: () -> Unit = {
        if (!pending) {
            val wait = lastAt + MIN_INTERVAL - android.os.SystemClock.uptimeMillis()
            if (wait <= 0) notifyIfChanged()
            else { pending = true; handler.postDelayed(flush, wait) }
        }
    }

    private fun notifyIfChanged() {
        val s = Seq.current
        val url = s?.let { Art.urlFor(it) }
        val sig = listOf(s?.key, s?.let { "${it.sub}  ${Seq.position}" } ?: Seq.message, Seq.playing,
            url, url?.let { Art.cached(it) != null }).joinToString("|")
        if (sig == lastSig) return
        lastSig = sig; lastAt = android.os.SystemClock.uptimeMillis()
        nm().notify(ID, build())
    }

    override fun onCreate() {
        super.onCreate()
        Art.init(this)
        nm().createNotificationChannel(NotificationChannel(CH, "再生中", NotificationManager.IMPORTANCE_LOW))
        Seq.listen(update)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            A_PREV -> Seq.prev()
            A_NEXT -> Seq.next()
            A_TOGGLE -> Seq.togglePause(null)
        }
        if (Seq.st == Seq.St.IDLE) { stopSelf(); return START_NOT_STICKY }
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(ID, build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else startForeground(ID, build())
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        Seq.unlisten(update)
        handler.removeCallbacks(flush)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun nm() = getSystemService(NotificationManager::class.java)

    private fun act(icon: Int, label: String, action: String) = Notification.Action.Builder(
        android.graphics.drawable.Icon.createWithResource(this, icon), label,
        PendingIntent.getService(this, action.hashCode(), Intent(this, PlayService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    ).build()

    private fun build(): Notification {
        val s = Seq.current
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE)
        // ジャケ（画面と同じ選択）。未読込なら読み込んでから通知を出し直す
        val url = s?.let { Art.urlFor(it) }
        val bmp = url?.let { Art.cached(it) }
        if (url != null && bmp == null && url != loading) {
            loading = url
            Art.load(url) { if (it != null && Seq.current?.let { c -> Art.urlFor(c) } == url) update() }
        }
        return Notification.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_note)
            .setLargeIcon(bmp)
            .setContentTitle(s?.title ?: "歌枠プレイヤー")
            .setContentText(s?.let { "${it.sub}  ${Seq.position}" } ?: Seq.message)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(act(android.R.drawable.ic_media_previous, "前へ", A_PREV))
            .addAction(if (Seq.playing) act(android.R.drawable.ic_media_pause, "一時停止", A_TOGGLE)
                       else act(android.R.drawable.ic_media_play, "再生", A_TOGGLE))
            .addAction(act(android.R.drawable.ic_media_next, "次へ", A_NEXT))
            .build()
    }
}
