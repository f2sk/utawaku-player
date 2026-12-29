package com.f2sk.utawaku

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.media.MediaMetadata
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.Bundle

/**
 * Android Auto の代わりに AutoService へつなぎ、車の画面に出る内容を log.txt に書く試験用画面（開発版のみ）。
 *   am start -n com.f2sk.utawaku.debug/com.f2sk.utawaku.AutoTestActivity --es do play|pause|next|prev|select|seek|random|heart|browse [--es id 一覧や曲のID] [--el ms 位置] [--el wait 送るまでのms]
 */
class AutoTestActivity : Activity() {
    private lateinit var browser: MediaBrowser
    private var mc: MediaController? = null
    private var todo: Intent? = null

    private val cb = object : MediaController.Callback() {
        override fun onMetadataChanged(m: MediaMetadata?) = meta(m)
        override fun onPlaybackStateChanged(s: PlaybackState?) = state(s)
        override fun onSessionDestroyed() = L.d("車役: セッション終了")
    }
    private fun meta(m: MediaMetadata?) {
        val b = m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
        L.d("車役: 曲=${m?.getString(MediaMetadata.METADATA_KEY_TITLE)} / ${m?.getString(MediaMetadata.METADATA_KEY_ARTIST)}" +
            " 長さ=${m?.getLong(MediaMetadata.METADATA_KEY_DURATION)} 画像=${b?.let { "${it.width}x${it.height}" }}")
    }
    private fun state(s: PlaybackState?) = L.d("車役: 状態=${s?.state} 位置=${s?.position} 追加ボタン=${s?.customActions?.map { it.name }}")

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        todo = intent
        browser = MediaBrowser(this, ComponentName(this, AutoService::class.java), object : MediaBrowser.ConnectionCallback() {
            override fun onConnected() {
                L.d("車役: 接続できた root=${browser.root}")
                browser.subscribe(browser.root, object : MediaBrowser.SubscriptionCallback() {
                    override fun onChildrenLoaded(p: String, c: MutableList<MediaBrowser.MediaItem>) =
                        L.d("車役: 一覧 ${c.map { "${it.mediaId}:${it.description.title}" }}")
                })
                mc = MediaController(this@AutoTestActivity, browser.sessionToken).also { it.registerCallback(cb); meta(it.metadata); state(it.playbackState) }
                todo?.let { run(it) }
            }
            override fun onConnectionFailed() = L.d("車役: 接続できない")
        }, null)
        browser.connect()
    }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); if (mc != null) run(i) else todo = i }

    private fun run(i: Intent) {
        val t = mc?.transportControls ?: return
        val wait = i.getLongExtra("wait", 0)
        if (wait > 0) {   // この間にホームへ戻しておくと、画面を見ていない時の操作になる
            i.removeExtra("wait")
            window.decorView.postDelayed({ run(i) }, wait); return
        }
        when (i.getStringExtra("do")) {
            "play" -> t.play()
            "pause" -> t.pause()
            "next" -> t.skipToNext()
            "prev" -> t.skipToPrevious()
            "select" -> t.playFromMediaId(i.getStringExtra("id") ?: "play", null)
            "random", "heart" -> t.sendCustomAction(i.getStringExtra("do")!!, null)
            "browse" -> browser.subscribe(i.getStringExtra("id") ?: "queue", object : MediaBrowser.SubscriptionCallback() {
                override fun onChildrenLoaded(p: String, c: MutableList<MediaBrowser.MediaItem>) =
                    L.d("車役: 一覧[$p] ${c.size}件 ${c.take(12).map { "${it.mediaId}=${it.description.title}/${it.description.subtitle}" }}")
            })
            "seek" -> t.seekTo(i.getLongExtra("ms", 0))
        }
    }
    override fun onDestroy() { mc?.unregisterCallback(cb); browser.disconnect(); super.onDestroy() }
}
