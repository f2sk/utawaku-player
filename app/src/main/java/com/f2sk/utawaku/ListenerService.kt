package com.f2sk.utawaku

import android.service.notification.NotificationListenerService

/** 通知自体は使わない。getActiveSessions() の権限のためだけに存在する */
class ListenerService : NotificationListenerService() {
    override fun onListenerConnected() {
        Seq.attach(applicationContext)
    }
}
