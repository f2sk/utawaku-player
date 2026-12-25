package com.f2sk.utawaku

import android.content.Context
import org.json.JSONObject

/*
 * 曲データ songs.json の出典: Holodex（https://holodex.net）に登録された歌区間
 *   （曲名・開始／終了秒・原曲アーティスト・ジャケットURL）。
 *   Holodex API のデータは Holodex API License（https://docs.holodex.net/#section/LICENSE）に従う。
 *   同ライセンス第4条（Disclaimer of Warranty）のとおり、正確性を含め無保証。
 */

/** 1歌唱ぶん（Holodex の歌区間1つ） */
data class Song(
    val videoId: String,
    val title: String,
    val artist: String,
    val start: Int,
    val end: Int,
    val date: String,
    val streamTitle: String,
    val art: String,
    /** この配信は YouTube Music で再生できないので YouTube アプリで流す */
    val yt: Boolean,
    /** プレイリスト保存用の識別子「動画ID|曲名|その配信で何回目か」（時刻が直っても変わらない） */
    val key: String,
) {
    val url get() = "https://music.youtube.com/watch?v=$videoId"
    val sub get() = listOf(artist, date).filter { it.isNotEmpty() }.joinToString(" · ")
}

/**
 * 曲データを読む。取得済みの files/songs.json（DataUpdate が保存）が同梱の assets/songs.json より新しければそちらを使う。
 * どちらも tools/build_songs.py が作る形式
 */
object Songs {
    var all: List<Song> = emptyList(); private set
    var byKey: Map<String, Song> = emptyMap(); private set
    /** 曲データの版（songs.json を作った日時） */
    var version: String = ""; private set

    fun load(ctx: Context) {
        if (all.isNotEmpty()) return
        val bundled = parse(ctx.assets.open("songs.json").bufferedReader().readText())
        val saved = DataUpdate.saved(ctx)?.let { t ->
            runCatching { parse(t) }.onFailure { L.d("取得済みの曲データが読めないので使わない: ${it.message}") }.getOrNull()
        }
        // 版は「YYYY-MM-DD HH:MM」なので文字列の比較で新旧が分かる
        val (v, list, from) = if (saved != null && saved.first > bundled.first) Triple(saved.first, saved.second, "取得済み")
            else Triple(bundled.first, bundled.second, "同梱")
        version = v
        all = list
        byKey = all.associateBy { it.key }
        L.d("曲リスト読込 ${all.size}曲 曲データ版 $version（$from）")
    }

    /** songs.json の文字列 → (版, 曲)。形がおかしければ例外 */
    fun parse(text: String): Pair<String, List<Song>> {
        val root = JSONObject(text)
        val version = root.getString("generated")
        val streams = root.getJSONArray("streams")
        val st = (0 until streams.length()).associate {
            val o = streams.getJSONObject(it)
            o.getString("videoId") to Triple(o.getString("date"), o.getString("title"), o.optBoolean("yt"))
        }
        val arr = root.getJSONArray("songs")
        val seen = HashMap<String, Int>()
        val list = (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            val vid = o.getString("videoId")
            val title = o.getString("title")
            val n = seen.merge("$vid|$title", 1, Int::plus)!!
            val (date, stTitle, yt) = st[vid] ?: throw IllegalArgumentException("配信の無い曲 $vid")
            Song(vid, title, o.optString("artist"), o.getInt("start"), o.getInt("end"),
                date, stTitle, o.optString("art"), yt, "$vid|$title|$n")
        }
        require(list.isNotEmpty()) { "曲が無い" }
        // 新しい配信を上にする（ファイルは古い順）。配信の中の曲順は歌った順のまま
        return version to list.groupBy { it.videoId }.values.reversed().flatten()
    }
}
