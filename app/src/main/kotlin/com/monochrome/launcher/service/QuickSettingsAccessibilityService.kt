package com.monochrome.launcher.service

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import java.lang.ref.WeakReference

/**
 * Zero-overhead Accessibility bridge exclusively for opening the Notification Shade
 * when swiping down anywhere on the home screen (swipe down again for Quick Settings).
 * Subscribes to zero events and cannot inspect window content.
 */
class QuickSettingsAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally empty: zero event types configured.
    }

    override fun onInterrupt() {
        // Nothing to clean up.
    }

    override fun onDestroy() {
        instanceRef.clear()
        super.onDestroy()
    }

    companion object {
        @Volatile
        private var instanceRef: WeakReference<QuickSettingsAccessibilityService?> = WeakReference(null)

        fun expandNotifications(): Boolean {
            val service = instanceRef.get() ?: return false
            return service.performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
        }

        fun isEnabled(context: Context): Boolean {
            if (instanceRef.get() != null) return true
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val expected = ComponentName(context, QuickSettingsAccessibilityService::class.java)
            return enabledServices.split(':').any { entry ->
                ComponentName.unflattenFromString(entry) == expected
            }
        }
    }
}
