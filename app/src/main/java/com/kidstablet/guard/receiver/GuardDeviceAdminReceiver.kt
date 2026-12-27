package com.kidstablet.guard.receiver

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent

class GuardDeviceAdminReceiver : DeviceAdminReceiver() {
    override fun onDisableRequested(context: Context, intent: Intent): CharSequence {
        return "停用此裝置管理員權限將允許直接解除安裝「學習守護」，請確認是否為家長本人操作。"
    }
}
