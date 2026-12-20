package com.f2sk.utawaku

import android.app.Activity
import android.os.Bundle

/**
 * 画面オフ中に YTM へ切り替える時だけ起動する、透明で何も表示しない画面。
 * 直前に画面を起動したアプリは少しの間「使用中」扱いになり、YTM への操作に一時権限が付いて
 * YTM が音の出力権（オーディオフォーカス）を取れる。起動したらすぐ閉じる。
 */
class WakeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }
}
