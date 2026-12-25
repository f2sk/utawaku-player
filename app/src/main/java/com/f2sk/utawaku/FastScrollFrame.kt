package com.f2sk.utawaku

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.AbsListView
import android.widget.FrameLayout
import android.widget.ListView
import kotlin.math.abs

/**
 * 長い一覧に付ける高速スクロールのつまみ（右端）。
 *   ふだん: 細いつまみだけ。
 *   一覧を動かしている間と、止まって 1.5 秒: つまみが太くなって横に label（年月）が出て、つかめる範囲も広がる。
 * つかめる範囲の中でも、軽いタップは下の行へ通す（縦に動かした時だけつまみとして扱う）
 */
class FastScrollFrame(ctx: Context, private val list: ListView, accent: Int, onAccent: Int, private val label: (Int) -> String) : FrameLayout(ctx) {
    private val d = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val idleColor = Color.parseColor("#8A8F99")
    private val accentColor = accent
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bubble = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = onAccent; textSize = 24 * d; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER
    }
    private val thumbH = 56 * d

    /** 0 = ふだん、1 = 動かしている間（間は切り替わりの途中） */
    private var act = 0f
    private var anim: ValueAnimator? = null
    private var active = false
    private var dragging = false
    private var dragFrac = 0f
    private var grab = 0f       // つまみの中の、つかんだ高さ
    private var downY = 0f
    private var armed = false   // つかめる範囲を押している（まだ動かしていない）
    private var flinging = false
    private val rest = Runnable { setActive(false) }

    init {
        list.isVerticalScrollBarEnabled = false
        addView(list, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        list.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(v: AbsListView, state: Int) {
                flinging = state == AbsListView.OnScrollListener.SCROLL_STATE_FLING
                if (state == AbsListView.OnScrollListener.SCROLL_STATE_IDLE) { if (!dragging) restLater() } else setActive(true)
            }
            override fun onScroll(v: AbsListView, a: Int, b: Int, c: Int) = invalidate()
        })
    }

    // ---- 位置の計算 ----

    /** 1画面に入る行数（行の高さの平均から） */
    private fun page(): Float {
        val n = list.childCount
        if (n == 0) return 0f
        val h = (list.getChildAt(n - 1).bottom - list.getChildAt(0).top).toFloat() / n
        return (list.height - list.paddingBottom) / h
    }
    private fun span() = list.count - page()          // 先頭に来られる行の範囲
    private fun scrollable() = list.childCount > 0 && span() > 0.5f

    /** 今どこまで進んでいるか 0..1 */
    private fun frac(): Float {
        if (dragging) return dragFrac
        val c = list.getChildAt(0) ?: return 0f
        if (!list.canScrollVertically(1)) return 1f
        return ((list.firstVisiblePosition - c.top.toFloat() / c.height) / span()).coerceIn(0f, 1f)
    }
    private fun track() = height - list.paddingBottom - thumbH
    private fun thumbTop() = frac() * track()

    // ---- 表示 ----

    private fun setActive(on: Boolean) {
        removeCallbacks(rest)
        if (on == active) return
        active = on
        anim?.cancel()
        anim = ValueAnimator.ofFloat(act, if (on) 1f else 0f).apply {
            duration = 150; addUpdateListener { act = it.animatedValue as Float; invalidate() }; start()
        }
    }
    private fun restLater() { removeCallbacks(rest); postDelayed(rest, 1500) }

    override fun onDetachedFromWindow() { removeCallbacks(rest); anim?.cancel(); super.onDetachedFromWindow() }

    override fun dispatchDraw(c: Canvas) {
        super.dispatchDraw(c)
        if (!scrollable()) return
        val top = thumbTop()
        val w = (5 + 9 * act) * d
        bar.color = blend(idleColor, accentColor, act)
        c.drawRoundRect(RectF(width - w, top, width.toFloat(), top + thumbH), w / 2, w / 2, bar)
        // 右端の「戻る」操作より、つまみを優先する
        systemGestureExclusionRects = listOf(Rect((width - 32 * d).toInt(), top.toInt(), width, (top + thumbH).toInt()))
        if (act <= 0f) return
        // つまみと同じ高さに見えている行の年月（一番上では最初の行、一番下では最後の行になる）
        val s = label((list.firstVisiblePosition + frac() * (list.childCount - 1)).toInt().coerceIn(0, list.count - 1))
        val bw = text.measureText(s) + 32 * d
        val right = width - 24 * d
        val mid = top + thumbH / 2
        val r = RectF(right - bw, mid - 23 * d, right, mid + 23 * d)
        bubble.alpha = (255 * act).toInt(); text.alpha = (255 * act).toInt()
        c.drawRoundRect(r, 23 * d, 23 * d, bubble)
        c.drawText(s, r.centerX(), mid - (text.ascent() + text.descent()) / 2, text)
    }

    private fun blend(a: Int, b: Int, t: Float): Int {
        fun m(x: Int, y: Int) = (x + (y - x) * t).toInt()
        return Color.rgb(m(Color.red(a), Color.red(b)), m(Color.green(a), Color.green(b)), m(Color.blue(a), Color.blue(b)))
    }

    // ---- 操作 ----

    /** つまみをつかめる範囲か。動かしている間は横 72dp・上下に 24dp ずつ広い */
    private fun hit(x: Float, y: Float): Boolean {
        if (!scrollable()) return false
        val top = thumbTop()
        val pad = (if (active) 24 else 8) * d
        return x > width - (if (active) 72 else 28) * d && y > top - pad && y < top + thumbH + pad
    }

    private fun startDrag(y: Float) {
        dragFrac = frac()
        grab = (y - dragFrac * track()).coerceIn(0f, thumbH)
        dragging = true; armed = false
        setActive(true)
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                armed = hit(e.x, e.y); downY = e.y
                if (armed && flinging) { startDrag(e.y); return true }   // 流れている最中は、押した時点でつかむ
            }
            MotionEvent.ACTION_MOVE -> if (armed && abs(e.y - downY) > slop / 2) { startDrag(downY); return true }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> armed = false
        }
        return dragging
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!dragging) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                dragFrac = ((e.y - grab) / track()).coerceIn(0f, 1f)
                val pos = dragFrac * span()
                val rowH = list.getChildAt(0)?.height ?: 0
                if (dragFrac >= 1f) list.setSelection(list.count - 1)
                else list.setSelectionFromTop(pos.toInt(), -((pos - pos.toInt()) * rowH).toInt())
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { dragging = false; restLater(); invalidate() }
        }
        return true
    }
}
