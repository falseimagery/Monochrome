package com.monochrome.launcher.service

import android.annotation.SuppressLint
import android.content.Context

object SystemShadeController {

    /**
     * Opens the native Notification Shade on first swipe down anywhere on the home screen.
     * Swiping down a second time natively expands Quick Settings.
     */
    @SuppressLint("WrongConstant", "PrivateApi")
    fun expandNotifications(context: Context): Boolean {
        if (QuickSettingsAccessibilityService.expandNotifications()) {
            return true
        }
        return try {
            val statusBarService = context.getSystemService("statusbar") ?: return false
            val managerClass = Class.forName("android.app.StatusBarManager")
            val expandMethod = managerClass.getMethod("expandNotificationsPanel")
            expandMethod.invoke(statusBarService)
            true
        } catch (_: Throwable) {
            false
        }
    }
}
