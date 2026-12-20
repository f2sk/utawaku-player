package com.f2sk.utawaku

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 曲データの更新を取りに行く。公開リポジトリの songs.json を1日1回ほど確かめ、変わっていれば files/songs.json に保存する。
 * 取った曲データは次の起動から使う（再生中に一覧が入れ替わらないように）。取れなければ前回の保存分 → 同梱分のまま。
 * 変わっていないかは ETag（If-None-Match → 304）で判定するので、変わっていなければ中身は送られてこない
 */
object DataUpdate {
    const val URL_DEFAULT = "https://raw.githubusercontent.com/f2sk/utawaku-player/main/app/src/main/assets/songs.json"
    private const val INTERVAL_MS = 20 * 60 * 60 * 1000L   // 1日1回ほど（毎日同じ時刻に開いても確かめられるよう少し短く）
    private const val PREFS = "data_update"

    private fun file(ctx: Context) = File(ctx.filesDir, "songs.json")

    /** 保存してある曲データ（無ければ null） */
    fun saved(ctx: Context): String? = file(ctx).takeIf { it.exists() }?.readText()

    /** 前回から INTERVAL_MS 以上たっていれば（force なら必ず）裏で取りに行く。url は試験用の差し替え */
    fun check(ctx: Context, force: Boolean = false, url: String = URL_DEFAULT) {
        val app = ctx.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!force && now - prefs.getLong("checked", 0) < INTERVAL_MS) return
        prefs.edit().putLong("checked", now).apply()
        Thread {
            runCatching {
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 10_000; c.readTimeout = 20_000
                c.setRequestProperty("User-Agent", "utawaku-player")
                // 保存分があるときだけ ETag を送る（保存分を消した後に 304 で何も取れなくならないように）
                val etag = prefs.getString("etag", null)
                if (etag != null && file(app).exists()) c.setRequestProperty("If-None-Match", etag)
                when (val code = c.responseCode) {
                    304 -> L.d("曲データ更新: 変わりなし")
                    200 -> {
                        val text = c.inputStream.bufferedReader().readText()
                        val (v, list) = Songs.parse(text)   // 壊れていれば例外 → 保存しない
                        if (v <= Songs.version) {
                            L.d("曲データ更新: 取得した版 $v は今の版 ${Songs.version} より新しくないので保存しない")
                        } else {
                            val tmp = File(app.filesDir, "songs.json.tmp")
                            tmp.writeText(text)
                            tmp.renameTo(file(app))
                            L.d("曲データ更新: 版 $v（${list.size}曲）を保存。次の起動から使う")
                        }
                        c.getHeaderField("ETag")?.let { prefs.edit().putString("etag", it).apply() }
                    }
                    else -> L.d("曲データ更新: HTTP $code")
                }
                c.disconnect()
            }.onFailure { L.d("曲データ更新に失敗: ${it.javaClass.simpleName} ${it.message}") }
        }.start()
    }
}
