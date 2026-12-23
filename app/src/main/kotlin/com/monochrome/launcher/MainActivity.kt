package com.monochrome.launcher

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlarmManager
import android.app.Dialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.Rect
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.Settings
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.monochrome.launcher.data.AppRepository
import com.monochrome.launcher.data.LauncherPrefs
import com.monochrome.launcher.icons.MonochromeIconEngine
import com.monochrome.launcher.model.AppEntry
import com.monochrome.launcher.service.QuickSettingsAccessibilityService
import com.monochrome.launcher.service.SystemShadeController
import com.monochrome.launcher.ui.AppGridAdapter
import com.monochrome.launcher.ui.HiddenAppsAdapter
import com.monochrome.launcher.ui.LauncherSwipeLayout
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var prefs: LauncherPrefs
    private lateinit var repository: AppRepository
    private lateinit var iconEngine: MonochromeIconEngine
    private lateinit var launcherApps: LauncherApps

    private lateinit var rootSwipeLayout: LauncherSwipeLayout
    private lateinit var homeContainer: LinearLayout
    private lateinit var atAGlanceContainer: LinearLayout
    private lateinit var tvGlanceDate: TextView
    private lateinit var tvGlanceSub: TextView
    private lateinit var homeEmptySpace: View
    private lateinit var rvHomeGrid: RecyclerView
    private lateinit var rvDockGrid: RecyclerView

    private lateinit var drawerContainer: LinearLayout
    private lateinit var drawerHandleZone: View
    private lateinit var rvAppLibrary: RecyclerView

    private lateinit var snackbarContainer: LinearLayout
    private lateinit var tvSnackbarMessage: TextView
    private lateinit var btnSnackbarAction: TextView

    private lateinit var homeAdapter: AppGridAdapter
    private lateinit var dockAdapter: AppGridAdapter
    private lateinit var libraryAdapter: AppGridAdapter

    private var allApps: List<AppEntry> = emptyList()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var hideSnackbarRunnable: Runnable? = null
    private var glanceReceiverRegistered = false
    private var backCallback: OnBackInvokedCallback? = null

    private val glanceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            updateAtAGlance()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setupEdgeToEdgeOled()
        setContentView(R.layout.activity_launcher)

        prefs = LauncherPrefs(this)
        repository = AppRepository(this)
        iconEngine = MonochromeIconEngine(this)
        launcherApps = getSystemService(LauncherApps::class.java)

        bindViews()
        setupInsets()
        setupLists()
        setupGestures()
        setupBackHandling()

        repository.startObserving { reloadApps() }
        reloadApps()

        if (prefs.consumeRestarted()) {
            rootSwipeLayout.post {
                homeContainer.alpha = 0f
                homeContainer.animate()
                    .alpha(1f)
                    .setDuration(240L)
                    .start()
            }
            showSnackbar(getString(R.string.toast_launcher_restarted))
        }
    }

    override fun onStart() {
        super.onStart()
        registerGlanceReceiver()
        updateAtAGlance()
    }

    override fun onStop() {
        unregisterGlanceReceiver()
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (rootSwipeLayout.isDrawerOpen) {
            rootSwipeLayout.snapToHome(animate = true)
        }
    }

    @SuppressLint("GestureBackNavigation")
    @Deprecated("Handled via OnBackInvokedCallback on API 33+")
    override fun onBackPressed() {
        if (rootSwipeLayout.isDrawerOpen) {
            rootSwipeLayout.snapToHome(animate = true)
        }
    }

    override fun onDestroy() {
        hideSnackbarRunnable?.let { mainHandler.removeCallbacks(it) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            backCallback?.let { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) }
        }
        repository.shutdown()
        iconEngine.shutdown()
        super.onDestroy()
    }

    private fun setupEdgeToEdgeOled() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.isAppearanceLightStatusBars = false
        controller.isAppearanceLightNavigationBars = false
    }

    private fun bindViews() {
        rootSwipeLayout = findViewById(R.id.rootSwipeLayout)
        homeContainer = findViewById(R.id.homeContainer)
        atAGlanceContainer = findViewById(R.id.atAGlanceContainer)
        tvGlanceDate = findViewById(R.id.tvGlanceDate)
        tvGlanceSub = findViewById(R.id.tvGlanceSub)
        homeEmptySpace = findViewById(R.id.homeEmptySpace)
        rvHomeGrid = findViewById(R.id.rvHomeGrid)
        rvDockGrid = findViewById(R.id.rvDockGrid)

        drawerContainer = findViewById(R.id.drawerContainer)
        drawerHandleZone = findViewById(R.id.drawerHandleZone)
        rvAppLibrary = findViewById(R.id.rvAppLibrary)

        snackbarContainer = findViewById(R.id.snackbarContainer)
        tvSnackbarMessage = findViewById(R.id.tvSnackbarMessage)
        btnSnackbarAction = findViewById(R.id.btnSnackbarAction)
    }

    private fun setupInsets() {
        val density = resources.displayMetrics.density
        val baseSidePad = (20 * density).toInt()
        val baseHomeTopPad = (24 * density).toInt()
        val baseDockBottomPad = (14 * density).toInt()
        val baseHandleTopPad = (12 * density).toInt()
        val baseLibraryBottomPad = (32 * density).toInt()
        val baseSnackMarginBottom = (28 * density).toInt()

        ViewCompat.setOnApplyWindowInsetsListener(rootSwipeLayout) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())

            atAGlanceContainer.setPadding(
                (6 * density).toInt(),
                bars.top + baseHomeTopPad,
                (6 * density).toInt(),
                (8 * density).toInt()
            )
            homeContainer.setPadding(baseSidePad, 0, baseSidePad, 0)
            rvDockGrid.setPadding(0, (4 * density).toInt(), 0, bars.bottom + baseDockBottomPad)

            drawerHandleZone.setPadding(0, bars.top + baseHandleTopPad, 0, (10 * density).toInt())
            rvAppLibrary.setPadding(
                (16 * density).toInt(),
                (6 * density).toInt(),
                (16 * density).toInt(),
                bars.bottom + baseLibraryBottomPad
            )

            val lp = snackbarContainer.layoutParams as FrameLayout.LayoutParams
            lp.bottomMargin = bars.bottom + baseSnackMarginBottom
            snackbarContainer.layoutParams = lp

            insets
        }
    }

    private fun setupLists() {
        val cols = prefs.gridColumns
        val compact = cols >= 5

        homeAdapter = AppGridAdapter(
            iconEngine = iconEngine,
            showLabels = prefs.showHomeLabels,
            compactIconSize = compact,
            onAppClick = { entry, view -> launchApp(entry, view) },
            onAppLongClick = { entry -> showAppActionsDialog(entry, fromLibrary = false) }
        )

        dockAdapter = AppGridAdapter(
            iconEngine = iconEngine,
            showLabels = false,
            compactIconSize = compact,
            onAppClick = { entry, view -> launchApp(entry, view) },
            onAppLongClick = { entry -> showAppActionsDialog(entry, fromLibrary = false) }
        )

        libraryAdapter = AppGridAdapter(
            iconEngine = iconEngine,
            showLabels = prefs.showLibraryLabels,
            compactIconSize = compact,
            onAppClick = { entry, view -> launchApp(entry, view) },
            onAppLongClick = { entry -> showAppActionsDialog(entry, fromLibrary = true) }
        )

        rvHomeGrid.apply {
            layoutManager = GridLayoutManager(this@MainActivity, cols)
            adapter = homeAdapter
            itemAnimator = null
            setHasFixedSize(false)
        }

        rvDockGrid.apply {
            layoutManager = GridLayoutManager(this@MainActivity, cols)
            adapter = dockAdapter
            itemAnimator = null
            setHasFixedSize(false)
        }

        rvAppLibrary.apply {
            layoutManager = GridLayoutManager(this@MainActivity, cols)
            adapter = libraryAdapter
            itemAnimator = null
            setHasFixedSize(true)
            setItemViewCacheSize(24)
        }
    }

    private fun setupGestures() {
        rootSwipeLayout.bindViews(
            home = homeContainer,
            drawer = drawerContainer,
            drawerHandle = drawerHandleZone,
            canDrawerScrollUp = { rvAppLibrary.canScrollVertically(-1) }
        )

        rootSwipeLayout.onSwipeDown = {
            if (!SystemShadeController.expandNotifications(this)) {
                showAccessibilityPromptDialog()
            }
        }

        rootSwipeLayout.onDrawerStateChanged = { isOpen ->
            if (!isOpen) {
                rvAppLibrary.scrollToPosition(0)
            }
        }

        homeContainer.setOnLongClickListener {
            showHomeSettingsDialog()
            true
        }

        homeEmptySpace.setOnLongClickListener {
            showHomeSettingsDialog()
            true
        }

        atAGlanceContainer.setOnLongClickListener {
            showHomeSettingsDialog()
            true
        }
    }

    private fun setupBackHandling() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val callback = OnBackInvokedCallback {
                if (rootSwipeLayout.isDrawerOpen) {
                    rootSwipeLayout.snapToHome(animate = true)
                }
            }
            backCallback = callback
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                callback
            )
        }
    }

    private fun reloadApps() {
        repository.loadAllAppsAsync { loaded ->
            allApps = loaded
            if (!prefs.isInitialized && loaded.isNotEmpty()) {
                val defaultDock = repository.resolveDefaultDockKeys(loaded, prefs.gridColumns)
                val defaultHome = repository.resolveDefaultHomeKeys(loaded, defaultDock.toSet())
                prefs.setDockApps(defaultDock)
                prefs.setHomeApps(defaultHome)
                prefs.isInitialized = true
            } else if (loaded.isNotEmpty()) {
                prefs.pruneMissing(loaded.map { it.componentKey }.toSet())
            }
            renderAllGrids()
            iconEngine.clearObsoleteDiskCache(loaded)
        }
    }

    private fun renderAllGrids() {
        val cols = prefs.gridColumns
        val compact = cols >= 5

        atAGlanceContainer.visibility = if (prefs.showAtAGlance) View.VISIBLE else View.GONE

        (rvHomeGrid.layoutManager as? GridLayoutManager)?.spanCount = cols
        (rvDockGrid.layoutManager as? GridLayoutManager)?.spanCount = cols
        (rvAppLibrary.layoutManager as? GridLayoutManager)?.spanCount = cols

        homeAdapter.updateStyle(showLabels = prefs.showHomeLabels, compactIconSize = compact)
        dockAdapter.updateStyle(showLabels = false, compactIconSize = compact)
        libraryAdapter.updateStyle(showLabels = prefs.showLibraryLabels, compactIconSize = compact)

        val byKey = allApps.associateBy { it.componentKey }
        val hiddenKeys = prefs.getHiddenApps()

        val dockList = prefs.getDockApps().take(cols).mapNotNull { byKey[it] }
        val homeList = prefs.getHomeApps().take(LauncherPrefs.MAX_HOME_ITEMS).mapNotNull { byKey[it] }
        val libraryList = allApps.filter { it.componentKey !in hiddenKeys }

        dockAdapter.submitList(dockList)
        homeAdapter.submitList(homeList)
        libraryAdapter.submitList(libraryList)
    }

    private fun launchApp(entry: AppEntry, sourceView: View) {
        try {
            val loc = IntArray(2)
            sourceView.getLocationOnScreen(loc)
            val bounds = Rect(loc[0], loc[1], loc[0] + sourceView.width, loc[1] + sourceView.height)
            launcherApps.startMainActivity(entry.componentName, entry.userHandle, bounds, null)
            if (rootSwipeLayout.isDrawerOpen) {
                rootSwipeLayout.postDelayed({ rootSwipeLayout.snapToHome(animate = false) }, 160)
            }
        } catch (_: Throwable) {
            showSnackbar(getString(R.string.toast_launch_failed))
        }
    }

    private fun registerGlanceReceiver() {
        if (glanceReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_BATTERY_CHANGED)
        }
        ContextCompat.registerReceiver(
            this,
            glanceReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        glanceReceiverRegistered = true
    }

    private fun unregisterGlanceReceiver() {
        if (!glanceReceiverRegistered) return
        try {
            unregisterReceiver(glanceReceiver)
        } catch (_: Throwable) {
            // Already unregistered.
        }
        glanceReceiverRegistered = false
    }

    private fun updateAtAGlance() {
        val now = Date()
        val dateFormat = SimpleDateFormat("EEE, MMM d", Locale.getDefault())
        tvGlanceDate.text = dateFormat.format(now)

        val parts = ArrayList<String>(2)

        val batteryIntent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (batteryIntent != null) {
            val level = batteryIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = batteryIntent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            if (level >= 0 && scale > 0) {
                val pct = (level * 100) / scale
                parts.add("$pct%")
            }
        }

        val alarmManager = getSystemService(AlarmManager::class.java)
        val nextAlarm = try {
            alarmManager?.nextAlarmClock
        } catch (_: Throwable) {
            null
        }
        if (nextAlarm != null && nextAlarm.triggerTime > System.currentTimeMillis()) {
            val alarmTime = DateFormat.getTimeFormat(this).format(Date(nextAlarm.triggerTime))
            parts.add(getString(R.string.alarm_format, alarmTime))
        }

        tvGlanceSub.text = parts.joinToString("  ·  ")
        tvGlanceSub.visibility = if (parts.isEmpty()) View.GONE else View.VISIBLE
    }

    // ================= DIALOGS =================

    private fun createBottomDialog(layoutRes: Int): Dialog {
        return Dialog(this, R.style.Theme_Monochrome_Dialog).apply {
            setContentView(layoutRes)
            setCanceledOnTouchOutside(true)
            window?.apply {
                setGravity(Gravity.BOTTOM)
                val sideMargin = (16 * resources.displayMetrics.density).toInt()
                setLayout(
                    resources.displayMetrics.widthPixels - sideMargin * 2,
                    WindowManager.LayoutParams.WRAP_CONTENT
                )
                attributes = attributes.apply {
                    y = (20 * resources.displayMetrics.density).toInt()
                }
            }
        }
    }

    private fun showAppActionsDialog(entry: AppEntry, fromLibrary: Boolean) {
        val dialog = createBottomDialog(R.layout.dialog_app_actions)

        val ivIcon = dialog.findViewById<ImageView>(R.id.ivActionAppIcon)
        val tvName = dialog.findViewById<TextView>(R.id.tvActionAppName)
        val btnHide = dialog.findViewById<TextView>(R.id.btnActionHide)
        val btnHome = dialog.findViewById<TextView>(R.id.btnActionHome)
        val btnDock = dialog.findViewById<TextView>(R.id.btnActionDock)
        val btnInfo = dialog.findViewById<TextView>(R.id.btnActionInfo)
        val btnUninstall = dialog.findViewById<TextView>(R.id.btnActionUninstall)

        tvName.text = entry.label
        iconEngine.getCached(entry)?.let { ivIcon.setImageBitmap(it) } ?: run {
            ivIcon.setImageBitmap(iconEngine.placeholderBitmap)
            iconEngine.loadAsync(entry) { ivIcon.setImageBitmap(it) }
        }

        val isOnHome = entry.componentKey in prefs.getHomeApps()
        val isOnDock = entry.componentKey in prefs.getDockApps()

        btnHide.visibility = if (fromLibrary) View.VISIBLE else View.GONE
        btnHome.text = getString(
            if (isOnHome) R.string.action_remove_from_home else R.string.action_pin_to_home
        )
        btnDock.text = getString(
            if (isOnDock) R.string.action_remove_from_dock else R.string.action_pin_to_dock
        )
        btnUninstall.visibility = if (entry.isSystemApp) View.GONE else View.VISIBLE

        btnHide.setOnClickListener {
            dialog.dismiss()
            prefs.setHidden(entry.componentKey, true)
            renderAllGrids()
            showSnackbar(
                message = getString(R.string.toast_hidden_format, entry.label),
                actionText = getString(R.string.action_undo)
            ) {
                prefs.setHidden(entry.componentKey, false)
                renderAllGrids()
            }
        }

        btnHome.setOnClickListener {
            dialog.dismiss()
            if (isOnHome) {
                prefs.removeFromHome(entry.componentKey)
                renderAllGrids()
            } else {
                if (prefs.pinToHome(entry.componentKey)) {
                    renderAllGrids()
                } else {
                    showSnackbar(getString(R.string.toast_home_full))
                }
            }
        }

        btnDock.setOnClickListener {
            dialog.dismiss()
            if (isOnDock) {
                prefs.removeFromDock(entry.componentKey)
                renderAllGrids()
            } else {
                if (prefs.pinToDock(entry.componentKey, prefs.gridColumns)) {
                    renderAllGrids()
                } else {
                    showSnackbar(getString(R.string.toast_dock_full))
                }
            }
        }

        btnInfo.setOnClickListener {
            dialog.dismiss()
            try {
                launcherApps.startAppDetailsActivity(entry.componentName, entry.userHandle, null, null)
            } catch (_: Throwable) {
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", entry.packageName, null)
                }
                startActivity(intent)
            }
        }

        btnUninstall.setOnClickListener {
            dialog.dismiss()
            try {
                val intent = Intent(Intent.ACTION_DELETE).apply {
                    data = Uri.fromParts("package", entry.packageName, null)
                }
                startActivity(intent)
            } catch (_: Throwable) {
                // Ignore if uninstall intent unavailable.
            }
        }

        dialog.show()
    }

    private fun showHomeSettingsDialog() {
        val dialog = createBottomDialog(R.layout.dialog_home_settings)

        val tvHidden = dialog.findViewById<TextView>(R.id.tvSettingsHiddenCount)
        val tvCols = dialog.findViewById<TextView>(R.id.tvSettingsGridCols)
        val tvGlance = dialog.findViewById<TextView>(R.id.tvSettingsAtAGlance)
        val tvHomeLabels = dialog.findViewById<TextView>(R.id.tvSettingsHomeLabels)
        val tvLibraryLabels = dialog.findViewById<TextView>(R.id.tvSettingsLibraryLabels)
        val tvSwipeDown = dialog.findViewById<TextView>(R.id.tvSettingsSwipeDown)

        fun refreshLabels() {
            val hiddenCount = prefs.getHiddenApps().size
            tvHidden.text = resources.getQuantityString(R.plurals.hidden_count, hiddenCount, hiddenCount)
            tvCols.text = getString(if (prefs.gridColumns == 5) R.string.status_cols_5 else R.string.status_cols_4)
            tvGlance.text = getString(if (prefs.showAtAGlance) R.string.status_on else R.string.status_off)
            tvHomeLabels.text = getString(if (prefs.showHomeLabels) R.string.status_on else R.string.status_off)
            tvLibraryLabels.text = getString(if (prefs.showLibraryLabels) R.string.status_on else R.string.status_off)
            tvSwipeDown.text = getString(
                if (QuickSettingsAccessibilityService.isEnabled(this)) R.string.status_enabled else R.string.status_setup
            )
        }
        refreshLabels()

        dialog.findViewById<View>(R.id.btnSettingsClose).setOnClickListener { dialog.dismiss() }

        dialog.findViewById<View>(R.id.rowHiddenApps).setOnClickListener {
            dialog.dismiss()
            showHiddenAppsDialog()
        }

        dialog.findViewById<View>(R.id.rowGridColumns).setOnClickListener {
            prefs.gridColumns = if (prefs.gridColumns == 4) 5 else 4
            renderAllGrids()
            refreshLabels()
        }

        dialog.findViewById<View>(R.id.rowAtAGlance).setOnClickListener {
            prefs.showAtAGlance = !prefs.showAtAGlance
            renderAllGrids()
            refreshLabels()
        }

        dialog.findViewById<View>(R.id.rowHomeLabels).setOnClickListener {
            prefs.showHomeLabels = !prefs.showHomeLabels
            renderAllGrids()
            refreshLabels()
        }

        dialog.findViewById<View>(R.id.rowLibraryLabels).setOnClickListener {
            prefs.showLibraryLabels = !prefs.showLibraryLabels
            renderAllGrids()
            refreshLabels()
        }

        dialog.findViewById<View>(R.id.rowSwipeDown).setOnClickListener {
            dialog.dismiss()
            openAccessibilitySettings()
        }

        dialog.findViewById<View>(R.id.rowDefaultHome).setOnClickListener {
            dialog.dismiss()
            try {
                startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
            } catch (_: Throwable) {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            }
        }

        dialog.findViewById<View>(R.id.rowRestartLauncher).setOnClickListener {
            dialog.dismiss()
            restartLauncher()
        }

        dialog.show()
    }

    private fun restartLauncher() {
        iconEngine.clearAllCachesSync()
        prefs.markRestarted()
        if (isDefaultHomeApp()) {
            // Allow the settings dialog to finish dismissing cleanly, then terminate the
            // process so Android cold-spawns Monochrome with a fresh PID as the default Home app.
            mainHandler.postDelayed({
                Process.killProcess(Process.myPid())
            }, 80L)
        } else {
            recreate()
        }
    }

    private fun isDefaultHomeApp(): Boolean {
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val resolved = try {
            packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
        } catch (_: Throwable) {
            null
        }
        return resolved?.activityInfo?.packageName == packageName
    }

    private fun showHiddenAppsDialog() {
        val dialog = createBottomDialog(R.layout.dialog_hidden_apps)
        val rvHidden = dialog.findViewById<RecyclerView>(R.id.rvHiddenApps)
        val emptyView = dialog.findViewById<View>(R.id.hiddenEmptyView)
        val btnDone = dialog.findViewById<View>(R.id.btnHiddenDone)

        lateinit var adapter: HiddenAppsAdapter

        fun updateHiddenList() {
            val hiddenKeys = prefs.getHiddenApps()
            val hiddenEntries = allApps.filter { it.componentKey in hiddenKeys }
            adapter.submitList(hiddenEntries)

            val isEmpty = hiddenEntries.isEmpty()
            emptyView.visibility = if (isEmpty) View.VISIBLE else View.GONE
            rvHidden.visibility = if (isEmpty) View.GONE else View.VISIBLE

            if (!isEmpty) {
                val density = resources.displayMetrics.density
                val rowHeightPx = (64 * density).toInt()
                val maxHeightPx = (360 * density).toInt()
                rvHidden.layoutParams = rvHidden.layoutParams.apply {
                    height = (hiddenEntries.size * rowHeightPx).coerceAtMost(maxHeightPx)
                }
            }
        }

        adapter = HiddenAppsAdapter(
            iconEngine = iconEngine,
            onOpenClick = { entry, view ->
                dialog.dismiss()
                launchApp(entry, view)
            },
            onUnhideClick = { entry ->
                prefs.setHidden(entry.componentKey, false)
                renderAllGrids()
                updateHiddenList()
                showSnackbar(getString(R.string.toast_restored_format, entry.label))
            }
        )

        rvHidden.layoutManager = LinearLayoutManager(this)
        rvHidden.adapter = adapter
        updateHiddenList()

        btnDone.setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    private fun showAccessibilityPromptDialog() {
        val dialog = createBottomDialog(R.layout.dialog_accessibility_prompt)
        dialog.findViewById<View>(R.id.btnPromptLater).setOnClickListener { dialog.dismiss() }
        dialog.findViewById<View>(R.id.btnPromptEnable).setOnClickListener {
            dialog.dismiss()
            openAccessibilitySettings()
        }
        dialog.show()
    }

    private fun openAccessibilitySettings() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (_: Throwable) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    private fun showSnackbar(
        message: String,
        actionText: String? = null,
        onAction: (() -> Unit)? = null
    ) {
        hideSnackbarRunnable?.let { mainHandler.removeCallbacks(it) }
        tvSnackbarMessage.text = message
        if (actionText != null && onAction != null) {
            btnSnackbarAction.text = actionText
            btnSnackbarAction.visibility = View.VISIBLE
            btnSnackbarAction.setOnClickListener {
                onAction()
                snackbarContainer.visibility = View.GONE
            }
        } else {
            btnSnackbarAction.visibility = View.GONE
            btnSnackbarAction.setOnClickListener(null)
        }
        snackbarContainer.visibility = View.VISIBLE
        val runnable = Runnable { snackbarContainer.visibility = View.GONE }
        hideSnackbarRunnable = runnable
        mainHandler.postDelayed(runnable, 3200L)
    }
}
