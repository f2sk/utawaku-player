package com.f2sk.utawaku

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import java.net.URL
import java.util.concurrent.Executors

/** ジャケット画像（Holodex の art = iTunes の画像URL、または配信サムネ）を読み込む。直近の数枚だけメモリに持つ */
object Art {
    private val cache = LruCache<String, Bitmap>(12)
    private val pool = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    /** true: 配信サムネを出す（既定）。false: 原曲ジャケ。画面のジャケのタップで切替、通知も同じ。既定変更時にキー名を thumb_v2 に変えた */
    var thumbMode = true
        set(v) { field = v; prefs?.edit()?.putBoolean("thumb_v2", v)?.apply() }
    private var prefs: android.content.SharedPreferences? = null

    fun init(c: android.content.Context) {
        if (prefs != null) return
        prefs = c.getSharedPreferences("ui", android.content.Context.MODE_PRIVATE)
        thumbMode = prefs!!.getBoolean("thumb_v2", true)
    }

    /** その曲に出す画像の URL（ジャケが無い曲はサムネ） */
    fun urlFor(s: Song) = if (thumbMode || s.art.isEmpty()) thumb(s.videoId) else s.art

    /** 読み込み済みならその画像 */
    fun cached(url: String): Bitmap? = cache.get(big(url))

    /** iTunes の URL は末尾の「100x100bb」でサイズ指定できるので、画面向けに大きくする */
    fun big(url: String) = url.replace(Regex("/\\d+x\\d+bb\\."), "/400x400bb.")

    /** 配信のサムネ（16:9 の高解像度版。無い動画は 404 になるので mqdefault に落とす） */
    fun thumb(videoId: String) = "https://i.ytimg.com/vi/$videoId/maxresdefault.jpg"

    private fun fetch(u: String): Bitmap? =
        runCatching { URL(u).openStream().use { BitmapFactory.decodeStream(it) } }.getOrNull()
            ?: if (u.endsWith("/maxresdefault.jpg")) fetch(u.replace("/maxresdefault.jpg", "/mqdefault.jpg")) else null

    fun load(url: String, cb: (Bitmap?) -> Unit) {
        if (url.isEmpty()) { cb(null); return }
        val u = big(url)
        cache.get(u)?.let { cb(it); return }
        pool.execute {
            val bmp = fetch(u)
            if (bmp != null) cache.put(u, bmp)
            main.post { cb(bmp) }
        }
    }
}
