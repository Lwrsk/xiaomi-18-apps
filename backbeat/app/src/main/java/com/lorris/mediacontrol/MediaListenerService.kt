package com.lorris.mediacontrol

import android.service.notification.NotificationListenerService

/**
 * Does nothing with notifications themselves: Android only lets an app read other apps'
 * media sessions while it holds Notification access, through a listener like this one.
 */
class MediaListenerService : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        MediaHub.init(applicationContext)
        MediaHub.refresh()
    }
}
