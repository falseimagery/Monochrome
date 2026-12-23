package com.monochrome.launcher.model

import android.content.ComponentName
import android.os.UserHandle

data class AppEntry(
    val componentKey: String,
    val packageName: String,
    val activityName: String,
    val label: String,
    val userHandle: UserHandle,
    val versionCode: Long,
    val isSystemApp: Boolean
) {
    val componentName: ComponentName
        get() = ComponentName(packageName, activityName)

    val cacheKey: String
        get() = "${packageName}_${activityName.hashCode()}_${userHandle.hashCode()}_$versionCode"

    companion object {
        fun buildComponentKey(packageName: String, activityName: String): String =
            "$packageName/$activityName"
    }
}
