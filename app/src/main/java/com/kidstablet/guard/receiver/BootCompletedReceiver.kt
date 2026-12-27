package com.kidstablet.guard.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.kidstablet.guard.service.GuardForegroundService

class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_LOCKED_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            runCatching {
                GuardForegroundService.start(context)
            }
        }
    }
}
