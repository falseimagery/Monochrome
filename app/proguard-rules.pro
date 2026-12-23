# Keep accessibility service referenced from AndroidManifest.xml
-keep class com.monochrome.launcher.service.QuickSettingsAccessibilityService { *; }

# Keep reflection target for StatusBarManager fallback cleanly without warnings
-dontwarn android.app.StatusBarManager
