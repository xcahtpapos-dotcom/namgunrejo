package com.example.util

import android.content.Context
import androidx.core.app.NotificationManagerCompat

object NotificationHelper {
    const val EXTRA_TARGET_SCREEN = "extra_target_screen"
    const val EXTRA_CHAT_PARTNER = "extra_chat_partner"

    fun clearAllSystemNotifications(context: Context) {
        try {
            NotificationManagerCompat.from(context).cancelAll()
        } catch (_: SecurityException) {
            // No notification permission needed or restricted
        }
    }
}
