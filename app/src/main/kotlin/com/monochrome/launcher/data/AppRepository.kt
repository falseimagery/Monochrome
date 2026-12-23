package com.monochrome.launcher.data

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.provider.MediaStore
import com.monochrome.launcher.model.AppEntry
import java.util.Locale
import java.util.concurrent.Executors

class AppRepository(context: Context) {

    private val appContext = context.applicationContext
    private val launcherApps = appContext.getSystemService(LauncherApps::class.java)
    private val userManager = appContext.getSystemService(UserManager::class.java)
    private val packageManager = appContext.packageManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            runnable.run()
        }, "mono-app-loader").apply { isDaemon = true }
    }

    private var onChangedListener: (() -> Unit)? = null
    private var callbackRegistered = false

    private val packageCallback = object : LauncherApps.Callback() {
        override fun onPackageRemoved(packageName: String, user: UserHandle) = notifyChanged()
        override fun onPackageAdded(packageName: String, user: UserHandle) = notifyChanged()
        override fun onPackageChanged(packageName: String, user: UserHandle) = notifyChanged()
        override fun onPackagesAvailable(
            packageNames: Array<out String>,
            user: UserHandle,
            replacing: Boolean
        ) = notifyChanged()

        override fun onPackagesUnavailable(
            packageNames: Array<out String>,
            user: UserHandle,
            replacing: Boolean
        ) = notifyChanged()
    }

    fun startObserving(onChanged: () -> Unit) {
        onChangedListener = onChanged
        if (!callbackRegistered) {
            launcherApps.registerCallback(packageCallback, mainHandler)
            callbackRegistered = true
        }
    }

    fun stopObserving() {
        onChangedListener = null
        if (callbackRegistered) {
            launcherApps.unregisterCallback(packageCallback)
            callbackRegistered = false
        }
    }

    fun loadAllAppsAsync(onLoaded: (List<AppEntry>) -> Unit) {
        executor.execute {
            val apps = loadAllAppsSync()
            mainHandler.post { onLoaded(apps) }
        }
    }

    fun shutdown() {
        stopObserving()
        executor.shutdownNow()
    }

    private fun loadAllAppsSync(): List<AppEntry> {
        val ownPackage = appContext.packageName
        val profiles = try {
            userManager.userProfiles
        } catch (_: Throwable) {
            listOf(Process.myUserHandle())
        }

        val entries = ArrayList<AppEntry>(64)
        for (profile in profiles) {
            val activities = try {
                launcherApps.getActivityList(null, profile)
            } catch (_: Throwable) {
                emptyList()
            }
            for (info in activities) {
                val pkg = info.applicationInfo.packageName
                if (pkg == ownPackage) continue
                entries.add(toAppEntry(info, profile))
            }
        }

        entries.sortWith(
            compareBy<AppEntry> { it.label.lowercase(Locale.getDefault()) }
                .thenBy { it.packageName }
        )
        return entries
    }

    private fun toAppEntry(info: LauncherActivityInfo, user: UserHandle): AppEntry {
        val pkg = info.applicationInfo.packageName
        val cls = info.componentName.className
        val versionCode = try {
            packageManager.getPackageInfo(pkg, 0).longVersionCode
        } catch (_: Throwable) {
            0L
        }
        val isSystem = (info.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        return AppEntry(
            componentKey = AppEntry.buildComponentKey(pkg, cls),
            packageName = pkg,
            activityName = cls,
            label = info.label?.toString()?.trim().orEmpty().ifEmpty { pkg },
            userHandle = user,
            versionCode = versionCode,
            isSystemApp = isSystem
        )
    }

    /**
     * Resolves sensible Pixel-style default Dock apps (Phone, Messages, Browser, Camera)
     * on first launch only.
     */
    fun resolveDefaultDockKeys(allApps: List<AppEntry>, count: Int): List<String> {
        val byPackage = allApps.groupBy { it.packageName }
        val result = LinkedHashSet<String>()

        val intents = listOf(
            Intent(Intent.ACTION_DIAL),
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MESSAGING),
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER),
            Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_EMAIL)
        )

        for (intent in intents) {
            if (result.size >= count) break
            val resolvedPkg = resolvePackageForIntent(intent)
            val match = resolvedPkg?.let { byPackage[it]?.firstOrNull() }
            if (match != null) result.add(match.componentKey)
        }

        // Keyword fallback for any remaining dock slots
        val fallbackHints = listOf("dialer", "phone", "messaging", "messages", "chrome", "browser", "camera")
        for (hint in fallbackHints) {
            if (result.size >= count) break
            val match = allApps.firstOrNull {
                it.componentKey !in result &&
                    (it.packageName.contains(hint, ignoreCase = true) ||
                        it.label.equals(hint, ignoreCase = true))
            }
            if (match != null) result.add(match.componentKey)
        }

        for (app in allApps) {
            if (result.size >= count) break
            result.add(app.componentKey)
        }

        return result.toList()
    }

    /**
     * Resolves clean essential Home apps (Clock, Calendar, Maps, Photos, Settings, Notes, Calculator, Files)
     * on first launch only, excluding anything already in the Dock.
     */
    fun resolveDefaultHomeKeys(allApps: List<AppEntry>, dockKeys: Set<String>, maxCount: Int = 8): List<String> {
        val result = LinkedHashSet<String>()
        val preferredHints = listOf(
            "deskclock", "clock",
            "calendar",
            "maps",
            "photos", "gallery",
            "settings",
            "keep", "notes",
            "calculator",
            "documentsui", "files"
        )

        for (hint in preferredHints) {
            if (result.size >= maxCount) break
            val match = allApps.firstOrNull { app ->
                app.componentKey !in dockKeys &&
                    app.componentKey !in result &&
                    (app.packageName.contains(hint, ignoreCase = true) ||
                        app.label.equals(hint, ignoreCase = true))
            }
            if (match != null) result.add(match.componentKey)
        }
        return result.toList()
    }

    private fun resolvePackageForIntent(intent: Intent): String? {
        return try {
            val resolved = packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            val pkg = resolved?.activityInfo?.packageName
            if (pkg == null || pkg == "android" || pkg == appContext.packageName) null else pkg
        } catch (_: Throwable) {
            null
        }
    }

    private fun notifyChanged() {
        onChangedListener?.invoke()
    }
}
