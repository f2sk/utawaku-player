package com.f2sk.utawaku

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * アプリの新しい版が出ているかを、GitHub の最新リリースで1日1回ほど確かめる。
 * 知らせ方は ⓘ の点と「このアプリについて」の1行だけ（ダウンロードやインストールはしない）
 */
object AppUpdate {
    const val API_DEFAULT = "https://api.github.com/repos/f2sk/utawaku-player/releases/latest"
    const val PAGE = "https://github.com/f2sk/utawaku-player/releases/latest"
    private const val INTERVAL_MS = 20 * 60 * 60 * 1000L   // DataUpdate と同じ間隔
    private const val PREFS = "app_update"

    /** 今の版より新しい版があればその版（例 "0.3.0"）、無ければ null。最後に確かめた結果から答える（通信しない） */
    fun newer(ctx: Context, current: String): String? {
        val latest = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("latest", null) ?: return null
        return latest.takeIf { compare(it, current) > 0 }
    }

    /** 前回から INTERVAL_MS 以上たっていれば（force なら必ず）裏で確かめる。done は確かめた後に裏のスレッドから呼ぶ */
    fun check(ctx: Context, force: Boolean = false, url: String = API_DEFAULT, done: () -> Unit) {
        val prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!force && now - prefs.getLong("checked", 0) < INTERVAL_MS) return
        prefs.edit().putLong("checked", now).apply()
        Thread {
            runCatching {
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 10_000; c.readTimeout = 20_000
                c.setRequestProperty("User-Agent", "utawaku-player")
                val code = c.responseCode
                if (code == 200) {
                    val v = JSONObject(c.inputStream.bufferedReader().readText()).getString("tag_name").removePrefix("v")
                    require(Regex("\\d+(\\.\\d+)*").matches(v)) { "版の形が違う: $v" }
                    prefs.edit().putString("latest", v).apply()
                    L.d("アプリの更新: 最新のリリースは $v")
                    done()
                } else L.d("アプリの更新: HTTP $code")
                c.disconnect()
            }.onFailure { L.d("アプリの更新の確認に失敗: ${it.javaClass.simpleName} ${it.message}") }
        }.start()
    }

    /** 版の大小（"0.10.0" > "0.9.1"）。開発版の「-ハッシュ」は除いて比べる */
    private fun compare(a: String, b: String): Int {
        fun n(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val x = n(a); val y = n(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 })
            if (d != 0) return d
        }
        return 0
    }
}
