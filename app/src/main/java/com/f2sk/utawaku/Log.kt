package com.f2sk.utawaku

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 画面表示用のメモリ内ログ＋ files/log.txt への追記 */
object L {
    private val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.JAPAN)
    private val lines = ArrayDeque<String>()
    private var file: File? = null

    fun init(ctx: Context) {
        if (file == null) file = File(ctx.filesDir, "log.txt")
    }

    @Synchronized
    fun d(msg: String) {
        val line = "${fmt.format(Date())} $msg"
        android.util.Log.d("Utawaku", line)
        lines.addLast(line)
        while (lines.size > 300) lines.removeFirst()
        runCatching { file?.appendText(line + "\n") }
    }

    @Synchronized
    fun text(): String = lines.reversed().joinToString("\n")
}
