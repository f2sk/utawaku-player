package com.f2sk.utawaku

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

/**
 * 画面: タブ（全曲 / キュー / プレイリスト）＋一覧 / 検索 / 今の曲と操作（下部）
 * 全曲の各行に「キューに追加」「プレイリストに追加」ボタン。
 */
class MainActivity : Activity() {
    private val fg = Color.parseColor("#EDEDED")
    private val dim = Color.parseColor("#9A9A9A")
    private val accent = Color.parseColor("#FFB74D")
    private val streamBg = Color.parseColor("#263238")   // 配信の見出しの帯
    private val streamFg = Color.parseColor("#DBE6EA")
    private val dateFg = Color.parseColor("#FFCF8A")     // 日付
    private val tone = Color.parseColor("#2A2E35")       // 押せるもの（ふつうのボタン）の塗り
    private val card = Color.parseColor("#1C1F24")       // 今の曲と操作の欄・配信選びの面
    private val nowBg = Color.parseColor("#2C2418")      // 再生中・今いる所の行
    private val onAccent = Color.parseColor("#231500")   // オレンジの塗りの上の文字

    private enum class Mode { ALL, QUEUE, PLAYLISTS, PLAYLIST }
    private var mode = Mode.ALL
    private var openPl: Playlist? = null
    private var query = ""

    private lateinit var now: TextView
    private lateinit var nowSub: TextView
    private lateinit var nowStream: TextView
    private lateinit var nowAdd: View
    private lateinit var keepBtn: ImageView
    private lateinit var artView: ImageView
    private lateinit var seek: SeekBar
    private lateinit var elapsed: TextView
    private lateinit var total: TextView
    private lateinit var playPause: ImageButton
    private lateinit var shuffleBtn: ImageButton
    /** 今の曲・再生操作の欄（キーボードが出ている間は隠す） */
    private val panel = mutableListOf<View>()
    private lateinit var prevView: TextView
    private lateinit var nextView: TextView
    private var dragging = false
    private var shownArt: String? = null
    private lateinit var overlay: Button
    private lateinit var access: Button
    private lateinit var count: TextView
    private lateinit var jumpBtn: View
    private lateinit var infoBtn: TextView
    private lateinit var updateDot: View
    private lateinit var searchRow: LinearLayout
    private lateinit var tabs: List<TextView>
    private lateinit var bar: LinearLayout
    private lateinit var barText: TextView
    private lateinit var barBtn: Button
    private lateinit var list: ListView
    private val adapter = RowAdapter()
    private var shown: List<Song> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        L.init(this)
        L.d("起動 アプリ版 ${appVersion()}")
        Songs.load(this)
        DataUpdate.check(this)
        AppUpdate.check(this) { runOnUiThread { showUpdateDot() } }
        Library.load(this)
        Art.init(this)
        Seq.attach(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#121212"))
            // 起動・復帰時に検索欄がフォーカスを取ってキーボードが出ないよう、画面全体で先にフォーカスを受ける
            isFocusableInTouchMode = true
            descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
            // targetSdk 35 は端まで描画が強制されるので、システムバーの分だけ内側に寄せる。
            // キーボードが出ている間は、その高さだけ下を空けて検索欄を見えるようにし、
            // 今の曲・再生操作の欄は隠して一覧（検索結果）を広く使う
            setOnApplyWindowInsetsListener { v, ins ->
                val b = ins.getInsets(android.view.WindowInsets.Type.systemBars())
                val imeOn = ins.isVisible(android.view.WindowInsets.Type.ime())
                val ime = ins.getInsets(android.view.WindowInsets.Type.ime()).bottom
                v.setPadding(dp(12) + b.left, b.top + dp(4), dp(12) + b.right, maxOf(b.bottom, ime))
                for (p in panel) p.visibility = if (imeOn) View.GONE else View.VISIBLE
                ins
            }
        }
        access = btn("通知へのアクセスを許可（YouTube Music / YouTube の操作に必要）") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        root.addView(access, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(6) })
        // YouTube の配信へ切り替える時、YouTube が終了していると背面から起動できない。この許可があれば起動できる
        overlay = btn("「他のアプリの上に重ねて表示」を許可（YouTube Music と YouTube の切替で音が出なくなるのを防ぐのに必要）") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:$packageName")))
        }
        root.addView(overlay, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(6) })

        // ---- タブ ----
        val tabRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4), 0, dp(6)) }
        tabs = listOf("全曲" to Mode.ALL, "キュー" to Mode.QUEUE, "プレイリスト" to Mode.PLAYLISTS).map { (t, m) ->
            TextView(this).apply {
                text = t; gravity = Gravity.CENTER; maxLines = 1
                // 端末の文字を大きくしていても切れないよう、入る大きさまで自動で縮める
                setAutoSizeTextTypeUniformWithConfiguration(9, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                setPadding(dp(6), 0, dp(6), 0)
                layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(6) }
                setOnClickListener { switchTo(m) }
            }.also { tabRow.addView(it) }
        }
        // 右端の「i」: このアプリについて（出典・非公式の明記・無保証）
        // アプリの新しい版があるときは、右上に小さな点を付ける
        infoBtn = TextView(this).apply {
            text = "ⓘ"; textSize = 18f; setTextColor(dim); gravity = Gravity.CENTER
            setPadding(dp(14), dp(10), dp(8), dp(10))
            setOnClickListener { about() }
        }
        updateDot = View(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(accent)
            }
        }
        tabRow.addView(FrameLayout(this).apply {
            addView(infoBtn)
            addView(updateDot, FrameLayout.LayoutParams(dp(8), dp(8), Gravity.TOP or Gravity.END).apply { topMargin = dp(8); marginEnd = dp(4) })
        })
        showUpdateDot()
        root.addView(tabRow)

        // ---- 一覧の上の帯（キュー: 件数＋クリア / プレイリスト詳細: 戻る＋名前）----
        bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, dp(6)) }
        barText = TextView(this).apply {
            setTextColor(fg); textSize = 15f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
            setPadding(dp(12), dp(9), dp(12), dp(9))
        }
        barBtn = btn("") {}
        bar.addView(barText); bar.addView(barBtn)
        root.addView(bar)

        list = ListView(this).apply {
            adapter = this@MainActivity.adapter
            divider = null
            // 一覧の中身を入れ替えた直後の位置指定は、入れ替え前（キュー）の位置を基準に組み直されて効かない。
            // 組み直しが終わってから指定し直し、狙った行が先頭に来たら止める（最大3回。その後のスクロールは妨げない）
            viewTreeObserver.addOnGlobalLayoutListener {
                if (!restoreAll) return@addOnGlobalLayoutListener
                L.d("[位置] layout first=$firstVisiblePosition 狙い=$allPos 残り=$restoreTries")
                if (mode != Mode.ALL || firstVisiblePosition == allPos || restoreTries <= 0) restoreAll = false
                else { restoreTries--; post { setSelectionFromTop(allPos, allTop) } }
            }
            setOnItemClickListener { _, _, pos, _ -> hideKeyboard(); onRowClick(pos) }
            // 一覧をスクロールし始めたらキーボードを閉じる
            setOnScrollListener(object : android.widget.AbsListView.OnScrollListener {
                override fun onScrollStateChanged(v: android.widget.AbsListView, state: Int) {
                    if (state == android.widget.AbsListView.OnScrollListener.SCROLL_STATE_TOUCH_SCROLL) hideKeyboard()
                }
                override fun onScroll(v: android.widget.AbsListView, a: Int, b: Int, c: Int) {}
            })
            setOnItemLongClickListener { _, _, pos, _ -> onRowLongClick(pos) }
        }
        root.addView(list, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        // ---- 検索欄＋件数（一覧の下・再生操作の上）----
        val search = EditText(this).apply {
            hint = "曲名・アーティスト"; textSize = 15f; background = null
            setPadding(dp(8), dp(11), 0, dp(11))
            setTextColor(fg); setHintTextColor(dim); isSingleLine = true
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
            // キーボードの確定キーで閉じる（絞り込みは入力のたびに済んでいる）
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener { _, _, _ -> hideKeyboard(); true }
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    query = s.toString(); restoreAll = false; refill()
                    list.setSelection(0)   // 結果は先頭（新しい配信）から見せる
                }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        count = TextView(this).apply { setTextColor(dim); textSize = 12f; setPadding(dp(4), 0, 0, 0) }
        val searchBox = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = fill(tone, 22, ripple = false)
            setPadding(dp(12), 0, dp(12), 0)
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
            addView(icon(R.drawable.ic_search, dim), LinearLayout.LayoutParams(dp(20), dp(20)))
            addView(search); addView(count)
        }
        // 配信の一覧から選んで、その配信の先頭へ移動する（全曲タブのみ）
        jumpBtn = LinearLayout(this).apply {
            gravity = Gravity.CENTER; contentDescription = "配信を選んで移動"
            background = fill(accent, 22)
            setPadding(dp(13), 0, dp(15), 0)
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, MATCH_PARENT).apply { marginStart = dp(8) }
            addView(icon(R.drawable.ic_calendar, onAccent), LinearLayout.LayoutParams(dp(19), dp(19)))
            addView(TextView(context).apply {
                text = "配信を選ぶ"; textSize = 14f; setTypeface(typeface, Typeface.BOLD); setTextColor(onAccent); setPadding(dp(6), 0, 0, 0)
            })
            setOnClickListener { pickStream() }
        }
        searchRow = LinearLayout(this).apply { setPadding(0, dp(8), 0, dp(8)); addView(searchBox); addView(jumpBtn) }

        // ---- 今の曲: ジャケット（タップで原曲ジャケ⇔配信サムネ）＋曲名（タップで YTM の再生画面へ）----
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        artView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = fill(tone, 10, ripple = false); clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(dp(72), dp(72)).apply { marginEnd = dp(12) }
            setOnClickListener {
                Art.thumbMode = !Art.thumbMode
                render(); Seq.changed()   // 通知のジャケも切り替える
            }
        }
        header.addView(artView)
        val names = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
            setOnClickListener { Seq.openYtm() }
        }
        now = TextView(this).apply {
            setTextColor(fg); textSize = 18f; setTypeface(typeface, Typeface.BOLD); maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        nowSub = TextView(this).apply { setTextColor(dim); textSize = 14f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        nowStream = TextView(this).apply { setTextColor(dim); textSize = 12f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        names.addView(now); names.addView(nowSub); names.addView(nowStream)
        header.addView(names)
        // 今の曲をプレイリストに追加（キューやランダムで流れてきた曲もここから入れられる）
        nowAdd = iconBtn().apply {
            setImageResource(R.drawable.ic_heart); contentDescription = "今の曲をプレイリストに追加"
            setOnClickListener { Seq.current?.let { addToPlaylist(it) } }
        }
        // 画面をつけたままにする切り替え（曲名をいつでも見られるように）
        keepBtn = iconBtn().apply {
            setImageResource(R.drawable.ic_screen_on)
            setOnClickListener {
                keepOn = !keepOn
                toast(if (keepOn) "再生中は画面をつけたままにします" else "画面は自動で消えます")
                showKeepOn()
            }
        }
        header.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(nowAdd)
            addView(keepBtn, LinearLayout.LayoutParams(dp(40), dp(38)).apply { marginStart = dp(8); topMargin = dp(6) })
        })

        // ---- 曲の中の位置（ドラッグでその曲の中を移動）----
        seek = SeekBar(this).apply {
            progressTintList = ColorStateList.valueOf(accent); thumbTintList = ColorStateList.valueOf(accent)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, v: Int, fromUser: Boolean) {
                    if (fromUser) elapsed.text = mmss(v.toLong())
                }
                override fun onStartTrackingTouch(sb: SeekBar) { dragging = true }
                override fun onStopTrackingTouch(sb: SeekBar) {
                    dragging = false
                    Seq.seekWithin(sb.progress.toLong())
                }
            })
        }
        val times = LinearLayout(this).apply { setPadding(dp(16), 0, dp(16), 0) }
        elapsed = TextView(this).apply { setTextColor(dim); textSize = 12f; layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f) }
        total = TextView(this).apply { setTextColor(dim); textSize = 12f; gravity = Gravity.END; layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f) }
        times.addView(elapsed); times.addView(total)

        // ---- 再生操作 ----
        val controls = LinearLayout(this).apply { gravity = Gravity.CENTER }
        // 左右2つずつを同じ幅にして、再生ボタンが中央に来るようにする
        fun ctl(icon: Int, desc: String, pad: Int, f: () -> Unit) = ImageButton(this).apply {
            setImageResource(icon); contentDescription = desc
            imageTintList = ColorStateList.valueOf(fg)
            background = android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(Color.parseColor("#40FFFFFF")), null, null)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(pad), dp(pad), dp(pad), dp(pad))
            layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f)
            setOnClickListener { f() }
        }.also { controls.addView(it) }
        shuffleBtn = ctl(R.drawable.ic_shuffle, "ランダム", 14) { shuffle() }
        ctl(R.drawable.ic_prev, "前の曲", 10) { Seq.prev() }
        playPause = ctl(R.drawable.ic_play, "再生/一時停止", 13) { Seq.togglePause(this) }.apply {
            imageTintList = ColorStateList.valueOf(onAccent)
            background = fill(accent, 30)
            layoutParams = LinearLayout.LayoutParams(dp(60), dp(60)).apply { marginStart = dp(6); marginEnd = dp(6) }
        }
        ctl(R.drawable.ic_next, "次の曲", 10) { Seq.next() }
        ctl(R.drawable.ic_share, "なうぷれを共有", 14) { shareNowPlaying() }

        // ---- 前後の曲 ----
        val around = LinearLayout(this).apply { setPadding(dp(4), dp(2), dp(4), dp(2)) }
        fun side(g: Int) = TextView(this).apply {
            setTextColor(dim); textSize = 12f; gravity = g; maxLines = 2; ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        }.also { around.addView(it) }
        prevView = side(Gravity.START)
        nextView = side(Gravity.END)

        // ---- 下部: 検索と、今の曲・再生操作（親指の届く位置）----
        root.addView(searchRow)
        val nowCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = fill(card, 18, ripple = false)
            setPadding(dp(12), dp(12), dp(12), dp(8))
        }
        for (v in listOf(header, seek, times, around, controls)) nowCard.addView(v)
        root.addView(nowCard, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(6) })
        panel += nowCard
        setContentView(root)

        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
        switchTo(Mode.ALL)
        handleCmd(intent)
    }

    // ================= 表示の切り替え =================

    /** 全曲タブを離れた時のスクロール位置（先頭に見えていた行と、その行の上端のずれ） */
    private var allPos = 0
    private var allTop = 0
    /** 全曲の位置を戻す指示が、まだ画面に反映されていない（再生中は状態が変わるたび一覧を作り直すため） */
    private var restoreAll = false
    private var restoreTries = 0

    private fun switchTo(m: Mode, pl: Playlist? = null) {
        val back = m == Mode.ALL && mode != Mode.ALL   // 他のタブから全曲へ戻る
        if (mode == Mode.ALL && m != Mode.ALL) {
            allPos = list.firstVisiblePosition
            allTop = list.getChildAt(0)?.top ?: 0
            L.d("[位置] 保存 pos=$allPos top=$allTop")
        }
        mode = m; openPl = pl
        val sel = when (m) { Mode.ALL -> 0; Mode.QUEUE -> 1; else -> 2 }
        tabs.forEachIndexed { i, t ->
            t.background = fill(if (i == sel) accent else tone, 20)
            t.setTextColor(if (i == sel) onAccent else fg)
            t.setTypeface(null, if (i == sel) Typeface.BOLD else Typeface.NORMAL)
        }
        // 全曲へ戻った時は離れた時の位置に戻す（全曲タブを押し直した時は従来どおり先頭へ）
        restoreAll = back; restoreTries = 3
        refill()
        if (!back) list.setSelection(0)
        render()   // ランダムボタンの薄さなど、タブで変わる表示を直す
    }

    /** 今のモードと検索語で一覧を作り直す（キュー・プレイリストの変更時も呼ばれる） */
    private fun refill() {
        val k = query.trim().lowercase()
        fun match(s: Song) = k.isEmpty() || s.title.lowercase().contains(k) || s.artist.lowercase().contains(k)
        shown = when (mode) {
            Mode.ALL -> Songs.all.filter(::match)
            Mode.QUEUE -> Library.queue.toList()   // キューは位置で操作するので絞り込まない
            Mode.PLAYLISTS -> emptyList()
            Mode.PLAYLIST -> openPl?.songs?.filter(::match) ?: emptyList()
        }
        searchRow.visibility = if (mode == Mode.ALL || mode == Mode.PLAYLIST) View.VISIBLE else View.GONE
        count.text = "${shown.size}曲"
        jumpBtn.visibility = if (mode == Mode.ALL && shown.isNotEmpty()) View.VISIBLE else View.GONE
        // 数には再生中の曲（キューの先頭に残している）を含めない
        val waiting = Library.queue.size - if (Seq.headIsCurrent) 1 else 0
        tabs[1].text = if (waiting <= 0) "キュー" else "キュー ($waiting)"
        when (mode) {
            Mode.QUEUE -> {
                bar.visibility = View.VISIBLE
                barText.text = if (shown.isEmpty()) "キューは空です（全曲の各行のボタンで追加）"
                    else if (waiting <= 0) "次に流す曲はありません（全曲の各行のボタンで追加）" else "次に流す ${waiting}曲"
                barText.setOnClickListener(null); barText.isClickable = false; barText.background = null
                barBtn.visibility = if (waiting <= 0) View.GONE else View.VISIBLE
                barBtn.text = "クリア"; barBtn.setOnClickListener { Library.clearQueue(keepHead = Seq.headIsCurrent) }
            }
            Mode.PLAYLIST -> {
                bar.visibility = View.VISIBLE
                barText.text = "‹  ${openPl?.name}"
                if (barText.background == null) barText.background = fill(tone, 12)   // 押すとプレイリストの一覧へ戻る
                barText.setOnClickListener { switchTo(Mode.PLAYLISTS) }
                barBtn.visibility = View.VISIBLE
                barBtn.text = "全部キューへ"
                barBtn.setOnClickListener {
                    val songs = openPl?.songs ?: emptyList()
                    songs.forEach { Library.enqueue(it) }
                    toast("${songs.size}曲をキューに追加")
                }
            }
            else -> bar.visibility = View.GONE
        }
        adapter.notifyDataSetChanged()
        // 全曲へ戻った直後（位置の指定待ち）
        if (restoreAll && mode == Mode.ALL) list.setSelectionFromTop(allPos, allTop)
    }

    // ================= ドラッグで並べ替え（キュー・プレイリスト）=================
    // 行の ≡ を押した瞬間に始め、以降の指の動きは Activity で直接受ける
    // （並べ替えのたびに行が作り直されても、指を見失わないため）

    /** つまんでいる行の位置（-1 = ドラッグしていない） */
    private var dragPos = -1
    private var dragY = 0f

    /** ≡ を出すか（キュー、または検索で絞り込んでいないプレイリスト） */
    private fun canDrag() = mode == Mode.QUEUE || (mode == Mode.PLAYLIST && query.isBlank())

    private fun startDrag(p: Int, rawY: Float) {
        dragPos = p; dragY = rawY
        hideKeyboard()
        adapter.notifyDataSetChanged()
        list.post(autoScroll)
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (dragPos < 0) return super.dispatchTouchEvent(ev)
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_MOVE -> { dragY = ev.rawY; dragTo() }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                dragPos = -1
                list.removeCallbacks(autoScroll)
                // 押下状態などを一覧側に残さないよう、取り消しを流しておく
                super.dispatchTouchEvent(android.view.MotionEvent.obtain(ev).apply { action = android.view.MotionEvent.ACTION_CANCEL })
                Library.commit()
                refill()
            }
        }
        return true
    }

    /** 指の下の行へ、つまんでいる曲を動かす */
    private fun dragTo() {
        if (dragPos < 0) return
        val loc = IntArray(2); list.getLocationOnScreen(loc)
        val y = (dragY - loc[1]).toInt().coerceIn(0, list.height - 1)
        var to = list.pointToPosition(list.width / 2, y)
        if (to == ListView.INVALID_POSITION) return
        if (mode == Mode.QUEUE && Seq.headIsCurrent) to = to.coerceAtLeast(1)   // 再生中の曲より上へは入れない
        if (to == dragPos || to !in shown.indices) return
        when (mode) {
            Mode.QUEUE -> Library.moveInQueue(dragPos, to)
            Mode.PLAYLIST -> openPl?.let { Library.moveInPlaylist(it, shown[dragPos].key, shown[to].key) }
            else -> return
        }
        dragPos = to
        refill()
    }

    /** 指が一覧の上端・下端の近くにある間、一覧を少しずつ流す */
    private val autoScroll = object : Runnable {
        override fun run() {
            if (dragPos < 0) return
            val loc = IntArray(2); list.getLocationOnScreen(loc)
            val y = dragY - loc[1]
            val edge = dp(56)
            val step = when {
                y < edge -> -dp(12)
                y > list.height - edge -> dp(12)
                else -> 0
            }
            if (step != 0) { list.scrollListBy(step); dragTo() }
            list.postDelayed(this, 30)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (mode == Mode.PLAYLIST) switchTo(Mode.PLAYLISTS) else @Suppress("DEPRECATION") super.onBackPressed()
    }

    // ================= 一覧の操作 =================

    private fun onRowClick(pos: Int) {
        when (mode) {
            Mode.ALL, Mode.PLAYLIST -> Seq.play(shown, pos, this)
            Mode.QUEUE -> Seq.playFromQueue(pos, this)
            Mode.PLAYLISTS -> {
                if (pos == 0) newPlaylist { switchTo(Mode.PLAYLIST, it) }
                else switchTo(Mode.PLAYLIST, Library.playlists[pos - 1])
            }
        }
    }

    private fun onRowLongClick(pos: Int): Boolean {
        if (mode != Mode.PLAYLISTS || pos == 0) return false
        val p = Library.playlists[pos - 1]
        if (Library.isFavorite(p)) {   // 最初からあるリスト。名前の変更・削除はできない
            dialog().setTitle(p.name).setItems(arrayOf("空にする")) { _, _ ->
                if (p.keys.isEmpty()) toast("「${p.name}」は空です")
                else dialog().setMessage("「${p.name}」の${p.keys.size}曲をすべて外しますか？")
                    .setPositiveButton("空にする") { _, _ -> Library.clear(p) }
                    .setNegativeButton("やめる", null).show()
            }.show()
            return true
        }
        dialog().setTitle(p.name).setItems(arrayOf("名前を変更", "削除")) { _, w ->
            if (w == 0) askName("名前を変更", p.name) { Library.rename(p, it) }
            else dialog().setMessage("「${p.name}」を削除しますか？（${p.keys.size}曲）")
                .setPositiveButton("削除") { _, _ -> Library.delete(p) }
                .setNegativeButton("やめる", null).show()
        }.show()
        return true
    }

    /**
     * 全曲: ランダム補充の入/切（入れた時の一覧＝検索結果から10曲をキューの末尾へ。以後1曲減るごとに1曲足す）。
     * キュー: 待っている曲を混ぜる。プレイリスト: 使わない
     */
    private fun shuffle() {
        when (mode) {
            Mode.QUEUE -> if (Library.queue.size > 1) { Library.shuffleQueue(keepHead = Seq.headIsCurrent); toast("キューを混ぜました") }
            Mode.ALL -> if (Library.randomOn) { Library.stopRandom(); toast("ランダム補充を止めました") }
                else shown.takeIf { it.isNotEmpty() }?.let { pool ->
                    Library.startRandom(pool.map { it.key })
                    toast("ランダムに10曲をキューに追加しました（1曲流すごとに1曲補充）")
                }
            else -> {}
        }
    }

    /** 配信の一覧（サムネ・日付・曲数・題名・曲名）を下から出し、選んだ配信の先頭の曲へ移動する。絞り込み中は、その結果に含まれる配信だけ */
    private fun pickStream() {
        hideKeyboard()
        val songs = shown
        val heads = songs.indices.filter { it == 0 || songs[it - 1].videoId != songs[it].videoId }   // 各配信の先頭の行
        if (heads.isEmpty()) return
        val byStream = songs.groupBy { it.videoId }
        // 今見えている配信（一覧の先頭に見えている行の配信）
        val here = heads.indexOfLast { it <= list.firstVisiblePosition }.coerceAtLeast(0)
        val d = android.app.Dialog(this, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar)

        val rows = object : BaseAdapter() {
            override fun getCount() = heads.size
            override fun getItem(p: Int) = songs[heads[p]]
            override fun getItemId(p: Int) = p.toLong()
            override fun getView(p: Int, cv: View?, parent: ViewGroup): View {
                val v = (cv as? LinearLayout) ?: newStreamRow()
                val s = getItem(p)
                val year = v.getChildAt(0) as TextView
                year.visibility = if (p == 0 || getItem(p - 1).date.take(4) != s.date.take(4)) View.VISIBLE else View.GONE
                year.text = "${s.date.take(4)}年"
                val body = v.getChildAt(1) as LinearLayout
                body.background = fill(if (p == here) nowBg else tone, 12, ripple = false).also {
                    if (p == here) (it as android.graphics.drawable.GradientDrawable).setStroke(dp(1), accent)
                }
                val img = body.getChildAt(0) as ImageView
                img.tag = s.videoId; img.setImageDrawable(null)
                Art.loadSmall(s.videoId, { img.tag == s.videoId }) { bmp -> if (img.tag == s.videoId) img.setImageBitmap(bmp) }
                val t = body.getChildAt(1) as LinearLayout
                val line = t.getChildAt(0) as LinearLayout
                val inStream = byStream.getValue(s.videoId)
                (line.getChildAt(0) as TextView).text = s.date.drop(5)
                (line.getChildAt(1) as TextView).text = "${inStream.size}曲"
                (t.getChildAt(1) as TextView).text = s.streamTitle
                (t.getChildAt(2) as TextView).text = inStream.joinToString("・") { it.title }
                return v
            }
        }
        val lv = ListView(this).apply {
            adapter = rows; divider = null; clipToPadding = false
            setOnItemClickListener { _, _, p, _ -> d.dismiss(); restoreAll = false; this@MainActivity.list.setSelection(heads[p]) }
        }
        // 右端のつまみで一気に動かせるようにする（動かしている間は年月を出す）
        val scroller = FastScrollFrame(this, lv, accent, onAccent) { p -> songs[heads[p]].date.take(7) }
        val title = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6), dp(10), 0, dp(6))
            addView(TextView(context).apply { text = "配信を選ぶ"; textSize = 19f; setTypeface(typeface, Typeface.BOLD); setTextColor(fg) })
            addView(TextView(context).apply { text = "${heads.size}配信"; textSize = 13f; setTextColor(dim); setPadding(dp(10), 0, 0, 0) },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(iconBtn().apply { setImageResource(R.drawable.ic_close); contentDescription = "閉じる"; setOnClickListener { d.dismiss() } })
        }
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = android.graphics.drawable.GradientDrawable().apply {
                val r = dp(22).toFloat(); setColor(card); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            setPadding(dp(12), dp(4), dp(4), 0)
            addView(title, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { marginEnd = dp(8) }); addView(scroller, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            // 最後の行がナビゲーションバーに隠れないように
            setOnApplyWindowInsetsListener { _, ins ->
                lv.setPadding(0, 0, dp(9), ins.getInsets(android.view.WindowInsets.Type.systemBars()).bottom + dp(8)); ins
            }
        }
        d.setContentView(sheet)
        d.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM)
            setLayout(MATCH_PARENT, (resources.displayMetrics.heightPixels * 0.86).toInt())
            setWindowAnimations(android.R.style.Animation_InputMethod)   // 下から出す
            attributes = attributes.apply { setFitInsetsTypes(0) }   // 画面の下端（ナビゲーションバーの裏）まで面を伸ばす
        }
        d.show()
        lv.setSelection(here)
    }

    /** 配信選びの1行 = [年（変わる所だけ）] + [サムネ | 日付・曲数 / 題名 / 曲名] */
    private fun newStreamRow() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, 0, 0, dp(6))
        addView(TextView(context).apply { textSize = 14f; setTypeface(typeface, Typeface.BOLD); setTextColor(accent); setPadding(dp(6), dp(6), 0, dp(6)); isClickable = true })
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(8), dp(10), dp(8))
            addView(ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = fill(Color.parseColor("#3A3E46"), 8, ripple = false); clipToOutline = true
            }, LinearLayout.LayoutParams(dp(112), dp(63)).apply { marginEnd = dp(10) })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(TextView(context).apply { textSize = 14f; setTypeface(typeface, Typeface.BOLD); setTextColor(dateFg) })
                    addView(TextView(context).apply {
                        textSize = 11f; setTextColor(streamFg); background = fill(Color.parseColor("#3A4A52"), 8, ripple = false); setPadding(dp(7), dp(1), dp(7), dp(1))
                    }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) })
                })
                addView(TextView(context).apply { textSize = 13f; setTextColor(fg); maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
                addView(TextView(context).apply { textSize = 11f; setTextColor(dim); maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        })
    }

    private fun enqueue(s: Song) {
        Library.enqueue(s)
        toast("キューに追加: ${s.title}")
    }

    /** 追加先のプレイリストを選ぶ（末尾に「新しいプレイリスト」） */
    private fun addToPlaylist(s: Song) {
        val pls = Library.playlists.toList()
        val items = pls.map { "${it.name}（${it.keys.size}）" } + "＋ 新しいプレイリスト"
        dialog().setTitle("「${s.title}」を追加").setItems(items.toTypedArray()) { _, w ->
            if (w < pls.size) addTo(pls[w], s) else newPlaylist { addTo(it, s) }
        }.show()
    }

    private fun addTo(p: Playlist, s: Song) =
        toast(if (Library.add(p, s)) "「${p.name}」に追加" else "「${p.name}」には既に入っています")

    private fun newPlaylist(then: (Playlist) -> Unit) =
        askName("新しいプレイリスト", "") { then(Library.create(it)) }

    private fun askName(title: String, init: String, ok: (String) -> Unit) {
        val e = EditText(this).apply { setText(init); isSingleLine = true; setSelection(init.length) }
        val box = LinearLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(e, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }
        dialog().setTitle(title).setView(box)
            .setPositiveButton("OK") { _, _ -> e.text.toString().trim().takeIf { it.isNotEmpty() }?.let {
                if (it == Library.FAVORITE) toast("「$it」は最初からあります。別の名前にしてください") else ok(it)
            } }
            .setNegativeButton("やめる", null).show()
    }

    private fun appVersion(): String =
        try { packageManager.getPackageInfo(packageName, 0).versionName ?: "" } catch (e: Exception) { "" }

    private fun showUpdateDot() {
        val v = AppUpdate.newer(this, appVersion())
        updateDot.visibility = if (v != null) View.VISIBLE else View.GONE
        infoBtn.contentDescription = if (v != null) "このアプリについて（新しい版があります）" else "このアプリについて"
    }

    private fun about() {
        val t = TextView(this).apply {
            text = getString(R.string.about_text).replace("{version}", "${appVersion()}（曲データ ${Songs.version}）")
            setTextColor(fg); textSize = 13f; setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        // 「mzstatic.com」等の地の文までリンクにしないよう、https:// で始まる部分だけリンクにする
        android.text.util.Linkify.addLinks(t, java.util.regex.Pattern.compile("https?://[\\w./%#?=&-]+"), null)
        t.movementMethod = android.text.method.LinkMovementMethod.getInstance()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        AppUpdate.newer(this, appVersion())?.let { v ->
            box.addView(TextView(this).apply {
                text = "新しい版 $v があります ›\nタップでダウンロードのページを開く"
                setTextColor(accent); textSize = 15f; setPadding(dp(20), dp(14), dp(20), dp(6))
                setOnClickListener {
                    try { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(AppUpdate.PAGE))) }
                    catch (e: android.content.ActivityNotFoundException) { toast("ブラウザが見つかりません") }
                }
            })
        }
        box.addView(t)
        dialog().setTitle("このアプリについて")
            .setView(android.widget.ScrollView(this).apply { addView(box) })
            .setPositiveButton("閉じる", null).show()
    }

    private fun dialog() = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    // ================= adb 試験用 =================
    // am start -n com.f2sk.utawaku/.MainActivity --es cmd play --ei i 番号 [--ei test 秒] / --es cmd stop
    //   --es cmd enqueue --ei i 番号（全曲の i 番目をキューへ）
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handleCmd(intent) }

    /** なうぷれ: 曲名・元配信タイトル・その曲の頭から始まる YouTube リンクを共有シートに渡す */
    private fun shareNowPlaying() {
        val s = Seq.current ?: run { Toast.makeText(this, "再生中の曲がありません", Toast.LENGTH_SHORT).show(); return }
        // 配信タイトル末尾に並ぶハッシュタグ（#hololiveDEV_IS #ReGLOSS 等）は除く。
        // 途中のタグ（【 #ReGLOSS歌枠リレー 】等）は企画名なので残す
        val stream = s.streamTitle.replace(Regex("(\\s*#\\S+)+\\s*$"), "")
        val text = "#nowplaying ${s.title}\n$stream\nhttps://youtu.be/${s.videoId}?t=${s.start}"
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text), "なうぷれを共有"))
    }

    private fun handleCmd(i: Intent?) {
        // 「最近使ったアプリ」から開き直すと、最初に起動した時の intent（adb の試験命令付き）がもう一度来る。
        // それで試験再生が勝手に始まったので、履歴からの起動は無視し、処理した命令は消す
        if (i == null || i.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val cmd = i.getStringExtra("cmd") ?: return
        i.removeExtra("cmd")
        when (cmd) {
            // 試験用: 操作先の切替（adb shell am start ... --es cmd player --es to yt|ytm）
            "player" -> Seq.setTarget(i.getStringExtra("to"))
            // 試験用: 全配信が操作先で流れるか調べる（結果は files/survey.txt）
            "survey" -> Seq.survey()
            // 試験用: 曲データの更新を今すぐ取りに行く（url で取得先を差し替え可）
            "fetch" -> DataUpdate.check(this, force = true, url = i.getStringExtra("url") ?: DataUpdate.URL_DEFAULT)
            // 試験用: アプリの新しい版を今すぐ確かめる（url で問い合わせ先を差し替え可）
            "appupdate" -> AppUpdate.check(this, force = true, url = i.getStringExtra("url") ?: AppUpdate.API_DEFAULT) { runOnUiThread { showUpdateDot() } }
            "play" -> {
                Seq.play(Songs.all, i.getIntExtra("i", 0), this, test = i.getIntExtra("test", -1).takeIf { it > 0 })
            }
            "enqueue" -> Songs.all.getOrNull(i.getIntExtra("i", 0))?.let { enqueue(it) }
            "stop" -> Seq.stop("停止しました")
        }
    }

    // ================= 今の曲 =================

    private val refresh: () -> Unit = { runOnUiThread { render() } }

    private fun render() {
        access.visibility = if (Seq.hasAccess) View.GONE else View.VISIBLE
        overlay.visibility = if (Settings.canDrawOverlays(this)) View.GONE else View.VISIBLE
        val s = Seq.current
        now.text = s?.title ?: "一覧から曲を選んでください"
        nowSub.text = when {
            s == null -> ""
            !Seq.active -> "${Seq.message.ifEmpty { "曲送りしていません" }}（⏯で再開）"
            else -> listOf(s.artist, Seq.position).filter { x -> x.isNotEmpty() }.joinToString(" · ")
        }
        nowStream.text = s?.let { "${it.date}  ${it.streamTitle}" } ?: ""
        nowAdd.visibility = if (s == null) View.INVISIBLE else View.VISIBLE
        // 既定は原曲ジャケ（Holodex の art）。サムネ表示中か、ジャケが無い曲は配信のサムネ
        val artUrl = s?.let { Art.urlFor(it) }
        if (artUrl != shownArt) {
            shownArt = artUrl
            artView.setImageDrawable(null)
            artUrl?.let { url -> Art.load(url) { bmp -> if (shownArt == url) artView.setImageBitmap(bmp) } }
        }
        // ランダムボタン: 補充が入なら強調色。プレイリストでは使わないので薄く
        shuffleBtn.imageTintList = ColorStateList.valueOf(if (Library.randomOn) accent else fg)
        shuffleBtn.alpha = if (mode == Mode.PLAYLIST || mode == Mode.PLAYLISTS) 0.3f else 1f
        playPause.setImageResource(if (Seq.active && Seq.playing) R.drawable.ic_pause else R.drawable.ic_play)
        showKeepOn()
        prevView.text = Seq.prevSong?.let { "‹ ${it.title}" } ?: ""
        nextView.text = Seq.nextSong?.let { "${it.title} ›" } ?: ""
        tickProgress()
        refill()
    }

    /** 画面をつけたままにする設定（次に開いた時も覚えている） */
    private var keepOn: Boolean
        get() = getSharedPreferences("ui", MODE_PRIVATE).getBoolean("keepOn", false)
        set(v) = getSharedPreferences("ui", MODE_PRIVATE).edit().putBoolean("keepOn", v).apply()

    /** ボタンの見た目と、実際の画面オン保持を合わせる。保持するのはこの画面を表示して再生している間だけ */
    private fun showKeepOn() {
        val on = keepOn
        keepBtn.background = fill(if (on) accent else tone, 12)
        keepBtn.imageTintList = ColorStateList.valueOf(if (on) onAccent else fg)
        keepBtn.contentDescription = if (on) "画面をつけたままにする: オン" else "画面をつけたままにする: オフ"
        val flag = android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if (on && Seq.active && Seq.playing) window.addFlags(flag) else window.clearFlags(flag)
    }

    /** シークバーと時刻表示（再生中は 0.5 秒ごと） */
    private fun tickProgress() {
        val p = Seq.progress()
        seek.isEnabled = p != null
        if (p == null) { seek.progress = 0; elapsed.text = ""; total.text = ""; return }
        seek.max = p.second.toInt()
        if (!dragging) { seek.progress = p.first.toInt(); elapsed.text = mmss(p.first) }
        total.text = mmss(p.second)
    }

    private val progressLoop = object : Runnable {
        override fun run() { tickProgress(); seek.postDelayed(this, 500) }
    }

    private fun mmss(ms: Long) = "%d:%02d".format(ms / 60000, ms / 1000 % 60)

    override fun onStart() { super.onStart(); Seq.uiVisible = true }
    override fun onStop() { super.onStop(); Seq.uiVisible = false }
    override fun onResume() { super.onResume(); Seq.listen(refresh); render(); seek.post(progressLoop) }
    override fun onPause() { super.onPause(); Seq.unlisten(refresh); seek.removeCallbacks(progressLoop) }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    // キーボードを閉じて検索欄のフォーカスも外す（フォーカスは画面全体へ移る）
    private fun hideKeyboard() {
        val f = currentFocus ?: return
        (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
            .hideSoftInputFromWindow(f.windowToken, 0)
        f.clearFocus()
        window.decorView.findViewById<View>(android.R.id.content)?.let { (it as ViewGroup).getChildAt(0)?.requestFocus() }
    }

    private fun btn(t: String, f: () -> Unit) = Button(this).apply {
        text = t; isAllCaps = false; textSize = 14f; setTextColor(fg)
        background = fill(tone, 12); stateListAnimator = null
        minHeight = 0; minimumHeight = 0; setPadding(dp(14), dp(10), dp(14), dp(10))
        layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(6) }
        setOnClickListener { f() }
    }

    // ---- 見た目の部品: 押せる所には塗りを付ける。オレンジの塗りは主な操作と選択中だけ ----

    /** 角の丸い塗り。ripple = 押した時の反応を付ける */
    private fun fill(color: Int, radius: Int, ripple: Boolean = true): android.graphics.drawable.Drawable {
        val g = android.graphics.drawable.GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }
        return if (ripple) android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(Color.parseColor("#40FFFFFF")), g, null) else g
    }

    private fun icon(res: Int, color: Int) = ImageView(this).apply { setImageResource(res); imageTintList = ColorStateList.valueOf(color) }

    /** 曲の行などに置く小さな絵のボタン */
    private fun iconBtn() = ImageView(this).apply {
        isFocusable = false   // 行のタップを奪わない
        imageTintList = ColorStateList.valueOf(fg)
        background = fill(tone, 12)
        setPadding(dp(9), dp(8), dp(9), dp(8))
        layoutParams = LinearLayout.LayoutParams(dp(40), dp(38)).apply { marginStart = dp(8) }
    }

    // ================= 一覧の行 =================

    private inner class RowAdapter : BaseAdapter() {
        override fun getCount() = if (mode == Mode.PLAYLISTS) Library.playlists.size + 1 else shown.size
        override fun getItem(p: Int): Any = p
        override fun getItemId(p: Int) = p.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(p: Int) = if (mode == Mode.PLAYLISTS) 1 else 0

        override fun getView(p: Int, cv: View?, parent: ViewGroup?): View =
            if (mode == Mode.PLAYLISTS) plRow(p, cv) else songRow(p, cv)

        /** プレイリスト一覧の行（先頭は「新しいプレイリスト」） */
        private fun plRow(p: Int, cv: View?): View {
            val v = (cv as? LinearLayout) ?: LinearLayout(this@MainActivity).apply {
                setPadding(0, 0, 0, dp(6))
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = fill(tone, 12, ripple = false)
                    setPadding(dp(14), dp(11), dp(14), dp(11))
                    addView(TextView(context).apply { textSize = 16f; setTextColor(fg) })
                    addView(TextView(context).apply { textSize = 12f; setTextColor(dim) })
                }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
            val box = v.getChildAt(0) as LinearLayout
            val t = box.getChildAt(0) as TextView
            val sub = box.getChildAt(1) as TextView
            if (p == 0) {
                t.text = "＋ 新しいプレイリスト"; t.setTextColor(accent)
                sub.text = if (Library.playlists.size == 1) "全曲の行のボタンからも作れます" else "長押しで名前変更・削除"
            } else {
                val pl = Library.playlists[p - 1]
                t.text = pl.name; t.setTextColor(fg)
                sub.text = "${pl.keys.size}曲"
            }
            return v
        }

        /** 曲の行 = [配信の見出し（配信が変わる行だけ）] + [曲名・アーティスト | ボタン] */
        private fun songRow(p: Int, cv: View?): View {
            val v = (cv as? LinearLayout) ?: LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(context).apply {
                    textSize = 13f; setTextColor(streamFg); background = fill(streamBg, 8, ripple = false)
                    setPadding(dp(10), dp(6), dp(10), dp(6)); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                    isClickable = true  // 見出しのタップでは再生しない
                }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4); bottomMargin = dp(2) })
                addView(LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(10), dp(5), dp(4), dp(5))
                    addView(LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
                        addView(TextView(context).apply { textSize = 16f })
                        addView(TextView(context).apply { textSize = 12f; setTextColor(dim) })
                    })
                    addView(iconBtn()); addView(iconBtn())
                    // 並べ替えのつまみ（キュー・プレイリストのみ）
                    addView(TextView(context).apply {
                        text = "≡"; textSize = 22f; setTextColor(dim); gravity = Gravity.CENTER
                        contentDescription = "ドラッグで並べ替え"
                        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
                    })
                })
            }
            v.setBackgroundColor(if (p == dragPos) Color.parseColor("#33FFFFFF") else Color.TRANSPARENT)
            val s = shown[p]
            val head = v.getChildAt(0) as TextView
            val first = p == 0 || shown[p - 1].videoId != s.videoId
            head.visibility = if (first) View.VISIBLE else View.GONE
            if (first) head.text = android.text.SpannableString("${s.date}　${s.streamTitle}").apply {
                setSpan(android.text.style.ForegroundColorSpan(dateFg), 0, s.date.length, 0)
                setSpan(android.text.style.StyleSpan(Typeface.BOLD), 0, s.date.length, 0)
            }
            val body = v.getChildAt(1) as LinearLayout
            val texts = body.getChildAt(0) as LinearLayout
            val cur = Seq.current
            // キュー画面では、先頭に残している再生中の曲だけを「再生中」にする
            val nowQ = mode == Mode.QUEUE && p == 0 && Seq.playingFromQueue
            val playing = nowQ || Seq.active && cur?.key == s.key && (mode != Mode.QUEUE)
            (texts.getChildAt(0) as TextView).apply {
                text = s.title
                setTextColor(if (playing) accent else fg)
            }
            (texts.getChildAt(1) as TextView).text = if (nowQ) "▶ 再生中　${s.artist}" else s.artist
            body.background = if (playing) fill(nowBg, 10, ripple = false) else null
            val b1 = body.getChildAt(1) as ImageView
            val b2 = body.getChildAt(2) as ImageView
            val handle = body.getChildAt(3) as TextView
            handle.visibility = if (canDrag() && !nowQ) View.VISIBLE else View.GONE
            handle.setOnTouchListener { _, e ->
                if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) startDrag(p, e.rawY)
                true
            }
            when (mode) {
                Mode.ALL -> {
                    b1.set(R.drawable.ic_queue_add, "キューに追加", true) { enqueue(s) }
                    b2.set(R.drawable.ic_heart, "プレイリストに追加", true) { addToPlaylist(s) }
                }
                Mode.QUEUE -> {
                    b1.visibility = View.GONE
                    b2.set(R.drawable.ic_close, "キューから外す", !nowQ) { Library.dequeueAt(p) }
                }
                else -> {
                    val pl = openPl
                    b1.set(R.drawable.ic_queue_add, "キューに追加", true) { enqueue(s) }
                    b2.set(R.drawable.ic_close, "プレイリストから外す", true) {
                        if (pl != null) Library.remove(pl, s)
                    }
                }
            }
            return v
        }

        private fun ImageView.set(icon: Int, desc: String, enabled: Boolean, f: () -> Unit) {
            visibility = if (enabled) View.VISIBLE else View.INVISIBLE
            setImageResource(icon); contentDescription = desc
            setOnClickListener { f() }
        }
    }
}
