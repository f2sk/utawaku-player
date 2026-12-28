package com.f2sk.utawaku

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 名前付きの曲のまとまり。曲は Song.key で持つ（曲リストを作り直しても崩れない） */
class Playlist(var name: String, val keys: MutableList<String>) {
    val songs: List<Song> get() = keys.mapNotNull { Songs.byKey[it] }
}

/**
 * プレイリストとキュー（次に流す曲の割り込みリスト）。files/library.json に保存する。
 * 変更したら save() → Seq.changed() で画面・通知に知らせる。
 */
object Library {
    /** 先頭は必ず「お気に入り」（load で保証する） */
    val playlists = mutableListOf<Playlist>()
    /** 最初からあるリストの名前。車の画面のハートの追加先になるので、名前の変更・削除はできない */
    const val FAVORITE = "お気に入り"
    val favorite: Playlist get() = playlists[0]
    fun isFavorite(p: Playlist) = p === playlists.firstOrNull()
    val queue = mutableListOf<Song>()
    private var file: File? = null

    /** ランダム補充: 入れた時の選曲範囲（曲の key）。null なら切 */
    var randomPool: List<String>? = null; private set
    val randomOn: Boolean get() = randomPool != null
    /** 最近流した曲（ランダムで選ばない）。新しいものが末尾 */
    private val recent = ArrayDeque<String>()
    private const val RANDOM_AHEAD = 10
    private const val RECENT_MAX = 50

    fun load(ctx: Context) {
        if (file != null) return
        file = File(ctx.filesDir, "library.json")
        val f = file!!
        if (f.exists()) read(f)
        ensureFavorite()
    }

    /**
     * 「お気に入り」を先頭に置く。利用者が前から作っていた同じ名前のリストがあれば、曲も順番もそのまま使う
     * （2つ以上あれば一番上のもの。残りは普通のリストとして残す）。無ければ空で作る
     */
    private fun ensureFavorite() {
        val i = playlists.indexOfFirst { it.name.trim() == FAVORITE }
        playlists.add(0, if (i >= 0) playlists.removeAt(i) else Playlist(FAVORITE, mutableListOf()))
    }

    private fun read(f: File) {
        runCatching {
            val o = JSONObject(f.readText())
            val pls = o.optJSONArray("playlists") ?: JSONArray()
            for (i in 0 until pls.length()) {
                val p = pls.getJSONObject(i)
                val ks = p.getJSONArray("keys")
                playlists += Playlist(p.getString("name"), MutableList(ks.length()) { ks.getString(it) })
            }
            val q = o.optJSONArray("queue") ?: JSONArray()
            for (i in 0 until q.length()) Songs.byKey[q.getString(i)]?.let { queue += it }
            o.optJSONArray("random")?.let { r -> randomPool = List(r.length()) { r.getString(it) } }
            o.optJSONArray("recent")?.let { r -> for (i in 0 until r.length()) recent += r.getString(i) }
        }.onFailure { L.d("library.json 読込失敗: ${it.message}") }
    }

    private fun save() {
        val o = JSONObject()
        o.put("playlists", JSONArray(playlists.map { p ->
            JSONObject().put("name", p.name).put("keys", JSONArray(p.keys))
        }))
        o.put("queue", JSONArray(queue.map { it.key }))
        randomPool?.let { o.put("random", JSONArray(it)) }
        o.put("recent", JSONArray(recent.toList()))
        runCatching { file?.writeText(o.toString()) }
        Seq.changed()
    }

    // ---- キュー ----
    fun enqueue(s: Song) { queue += s; save() }
    fun dequeueAt(i: Int) { if (i in queue.indices) { queue.removeAt(i); refill(1); save() } }
    /** キューを空にする（ランダム補充も切る）。keepHead なら先頭（今の曲）は残す */
    fun clearQueue(keepHead: Boolean = false) {
        val h = if (keepHead) queue.firstOrNull() else null
        queue.clear(); h?.let { queue += it }
        randomPool = null
        save()
    }
    /** 先頭を消す（キューから流していた曲を流し終えた時） */
    fun removeHead() { if (queue.isNotEmpty()) { queue.removeAt(0); refill(1); save() } }
    /** i 番目より前を捨てて、i 番目を先頭にする（キューの途中から再生する時） */
    fun dropBefore(i: Int): Song? {
        if (i !in queue.indices) return null
        repeat(i) { queue.removeAt(0) }
        refill(i)
        save()
        return queue[0]
    }

    // ---- ランダム補充 ----
    /** pool（曲の key）からランダムに10曲をキューの末尾に足し、以後キューが1曲減るごとに1曲足す */
    fun startRandom(pool: List<String>) {
        randomPool = pool
        refill(RANDOM_AHEAD)
        save()
    }
    fun stopRandom() { randomPool = null; save() }

    /** 曲を流し始めた（ランダムで選ばない曲として覚える） */
    fun played(key: String) {
        recent.remove(key); recent.addLast(key)
        while (recent.size > RECENT_MAX) recent.removeFirst()
    }

    /** ランダム補充が入なら n 曲足す。キューにある曲・最近流した曲は避ける（候補が尽きたら順に条件を緩める） */
    private fun refill(n: Int) {
        val pool = randomPool ?: return
        repeat(n) {
            val inQueue = queue.map { it.key }.toSet()
            val k = pool.filter { it !in inQueue && it !in recent }.randomOrNull()
                ?: pool.filter { it !in inQueue }.randomOrNull()
                ?: pool.randomOrNull() ?: return
            Songs.byKey[k]?.let { queue += it }
        }
        L.d("ランダム補充 ${n}曲 → キュー ${queue.size}曲")
    }
    /** 混ぜる。keepHead なら先頭（再生中の曲）は動かさない */
    fun shuffleQueue(keepHead: Boolean = false) {
        if (keepHead && queue.size > 1) { val rest = queue.drop(1).shuffled(); queue.subList(1, queue.size).clear(); queue += rest }
        else queue.shuffle()
        save()
    }

    // ---- プレイリスト ----
    fun create(name: String): Playlist = Playlist(name, mutableListOf()).also { playlists += it; save() }

    /** 追加できたら true（同じ曲が既にあれば false） */
    fun add(p: Playlist, s: Song): Boolean {
        if (s.key in p.keys) return false
        p.keys += s.key; save(); return true
    }
    fun remove(p: Playlist, s: Song) { if (p.keys.remove(s.key)) save() }
    fun rename(p: Playlist, name: String) { if (!isFavorite(p)) { p.name = name; save() } }
    fun delete(p: Playlist) { if (!isFavorite(p)) { playlists -= p; save() } }
    fun clear(p: Playlist) { p.keys.clear(); save() }

    // ---- 並べ替え（ドラッグ中はメモリ上だけ動かし、指を離したら commit() で保存する）----
    fun moveInQueue(from: Int, to: Int) {
        if (from in queue.indices && to in queue.indices) queue.add(to, queue.removeAt(from))
    }
    /** プレイリストは曲の key で位置を引く（曲リストに無い key が混ざっていても崩れない） */
    fun moveInPlaylist(p: Playlist, fromKey: String, toKey: String) {
        val f = p.keys.indexOf(fromKey); val t = p.keys.indexOf(toKey)
        if (f >= 0 && t >= 0) p.keys.add(t, p.keys.removeAt(f))
    }
    fun commit() = save()
}
