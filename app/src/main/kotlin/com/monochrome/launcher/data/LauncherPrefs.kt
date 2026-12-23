package com.monochrome.launcher.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

class LauncherPrefs(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var isInitialized: Boolean
        get() = prefs.getBoolean(KEY_INITIALIZED, false)
        set(value) = prefs.edit { putBoolean(KEY_INITIALIZED, value) }

    var gridColumns: Int
        get() = prefs.getInt(KEY_GRID_COLUMNS, DEFAULT_COLUMNS).coerceIn(4, 5)
        set(value) = prefs.edit { putInt(KEY_GRID_COLUMNS, value.coerceIn(4, 5)) }

    var showAtAGlance: Boolean
        get() = prefs.getBoolean(KEY_SHOW_AT_A_GLANCE, true)
        set(value) = prefs.edit { putBoolean(KEY_SHOW_AT_A_GLANCE, value) }

    var showHomeLabels: Boolean
        get() = prefs.getBoolean(KEY_SHOW_HOME_LABELS, false)
        set(value) = prefs.edit { putBoolean(KEY_SHOW_HOME_LABELS, value) }

    var showLibraryLabels: Boolean
        get() = prefs.getBoolean(KEY_SHOW_LIBRARY_LABELS, true)
        set(value) = prefs.edit { putBoolean(KEY_SHOW_LIBRARY_LABELS, value) }

    fun getHiddenApps(): Set<String> =
        prefs.getStringSet(KEY_HIDDEN_APPS, emptySet())?.toSet() ?: emptySet()

    fun setHidden(componentKey: String, hidden: Boolean) {
        val updated = getHiddenApps().toMutableSet()
        if (hidden) updated.add(componentKey) else updated.remove(componentKey)
        prefs.edit { putStringSet(KEY_HIDDEN_APPS, updated) }
    }

    fun getHomeApps(): List<String> = parseOrderedList(prefs.getString(KEY_HOME_APPS, null))

    fun setHomeApps(keys: List<String>) {
        prefs.edit { putString(KEY_HOME_APPS, encodeOrderedList(keys.distinct())) }
    }

    fun getDockApps(): List<String> = parseOrderedList(prefs.getString(KEY_DOCK_APPS, null))

    fun setDockApps(keys: List<String>) {
        prefs.edit { putString(KEY_DOCK_APPS, encodeOrderedList(keys.distinct())) }
    }

    fun pinToHome(componentKey: String, maxItems: Int = MAX_HOME_ITEMS): Boolean {
        val current = getHomeApps().toMutableList()
        if (componentKey in current) return true
        if (current.size >= maxItems) return false
        current.add(componentKey)
        setHomeApps(current)
        return true
    }

    fun removeFromHome(componentKey: String) {
        setHomeApps(getHomeApps().filterNot { it == componentKey })
    }

    fun pinToDock(componentKey: String, maxItems: Int = gridColumns): Boolean {
        val current = getDockApps().toMutableList()
        if (componentKey in current) return true
        if (current.size >= maxItems) return false
        current.add(componentKey)
        setDockApps(current)
        return true
    }

    fun removeFromDock(componentKey: String) {
        setDockApps(getDockApps().filterNot { it == componentKey })
    }

    fun markRestarted() {
        prefs.edit(commit = true) { putBoolean(KEY_JUST_RESTARTED, true) }
    }

    fun consumeRestarted(): Boolean {
        if (!prefs.getBoolean(KEY_JUST_RESTARTED, false)) return false
        prefs.edit { remove(KEY_JUST_RESTARTED) }
        return true
    }

    fun pruneMissing(validKeys: Set<String>) {
        val home = getHomeApps().filter { it in validKeys }
        if (home.size != getHomeApps().size) setHomeApps(home)

        val dock = getDockApps().filter { it in validKeys }
        if (dock.size != getDockApps().size) setDockApps(dock)

        val hidden = getHiddenApps().filter { it in validKeys }.toSet()
        if (hidden.size != getHiddenApps().size) {
            prefs.edit { putStringSet(KEY_HIDDEN_APPS, hidden) }
        }
    }

    companion object {
        private const val PREFS_NAME = "monochrome_launcher_prefs"
        private const val KEY_INITIALIZED = "initialized"
        private const val KEY_GRID_COLUMNS = "grid_columns"
        private const val KEY_SHOW_AT_A_GLANCE = "show_at_a_glance"
        private const val KEY_SHOW_HOME_LABELS = "show_home_labels"
        private const val KEY_SHOW_LIBRARY_LABELS = "show_library_labels"
        private const val KEY_HIDDEN_APPS = "hidden_apps"
        private const val KEY_HOME_APPS = "home_apps"
        private const val KEY_DOCK_APPS = "dock_apps"
        private const val KEY_JUST_RESTARTED = "just_restarted"
        private const val DELIMITER = "\n"

        const val DEFAULT_COLUMNS = 4
        const val MAX_HOME_ITEMS = 12

        internal fun encodeOrderedList(items: List<String>): String =
            items.filter { it.isNotBlank() }.distinct().joinToString(DELIMITER)

        internal fun parseOrderedList(raw: String?): List<String> =
            if (raw.isNullOrBlank()) emptyList()
            else raw.split(DELIMITER).filter { it.isNotBlank() }.distinct()
    }
}
