package com.monochrome.launcher.service

import android.annotation.SuppressLint
import android.content.Context

object SystemShadeController {

    /**
     * Expands Quick Settings + Notifications in a single swipe.
     * Uses Android's official Accessibility global action first, with a legacy StatusBarManager
     * fallback before prompting the user to enable the zero-overhead Accessibility switch.
     */
    @SuppressLint("WrongConstant", "PrivateApi")
    fun expandQuickSettings(context: Context): Boolean {
        if (QuickSettingsAccessibilityService.expandQuickSettings()) {
            return true
        }
        return try {
            val statusBarService = context.getSystemService("statusbar") ?: return false
            val managerClass = Class.forName("android.app.StatusBarManager")
            val expandMethod = managerClass.getMethod("expandSettingsPanel")
            expandMethod.invoke(statusBarService)
            true
        } catch (_: Throwable) {
            false
        }
    }
}
