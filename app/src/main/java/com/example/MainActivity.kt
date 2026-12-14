package com.example

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.engine.AdaptiveSensorController
import com.example.engine.Pico3DSurfaceView
import com.example.engine.TextureManager
import com.example.engine.Tiny3DRenderer
import com.example.launcher.AppRepository
import com.example.launcher.AppShortcutInfo
import com.example.launcher.LauncherApp
import com.example.launcher.LauncherPrefs
import com.example.ui.CategoryPickerSheet
import com.example.ui.LauncherModal
import com.example.ui.LauncherSettingsSheet
import com.example.ui.SandboxScreen
import com.example.ui.SearchIslandOverlay
import com.example.ui.theme.Pico3DTheme
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {

    private var glSurfaceView: Pico3DSurfaceView? = null
    private var composeOverlayView: ComposeView? = null
    private lateinit var prefs: LauncherPrefs
    private lateinit var appRepo: AppRepository
    private var launcherSensorController: AdaptiveSensorController? = null

    private val iconLoaderExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "Vita3D-IconFetch").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY
        }
    }

    // Reactive Compose modal state (only composed when a modal or Sandbox HUD is open!)
    private var activeModal by mutableStateOf(LauncherModal.NONE)
    private var engineModeState by mutableIntStateOf(Tiny3DRenderer.MODE_LAUNCHER)
    private var allAppsState by mutableStateOf<List<LauncherApp>>(emptyList())
    private var categoryPickerApp by mutableStateOf<LauncherApp?>(null)
    private var isDefaultHomeState by mutableStateOf(false)
    private var waveThemeModeState by mutableIntStateOf(-1)
    private var showHomeLabelsState by mutableStateOf(true)
    private var tiltEnabledState by mutableStateOf(true)
    private var hapticsEnabledState by mutableStateOf(true)
    private var poolSoundsEnabledState by mutableStateOf(true)

    @Volatile
    private var currentAppsSnapshot: List<LauncherApp> = emptyList()

    @Volatile
    private var activeOrbitShortcuts: List<AppShortcutInfo> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        // Kick off texture pack prewarm & app catalog load immediately before EGL or Compose start
        TextureManager.prewarmAsync(applicationContext)
        prefs = LauncherPrefs(applicationContext)
        appRepo = AppRepository(applicationContext, prefs)

        waveThemeModeState = prefs.waveThemeMode
        showHomeLabelsState = prefs.showHomeLabels
        tiltEnabledState = prefs.tiltEnabled
        hapticsEnabledState = prefs.hapticsEnabled
        poolSoundsEnabledState = prefs.poolSoundsEnabled

        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )

        // Mount pure-Java OpenGL ES 2.0 SurfaceView natively first so Frame 1 renders immediately
        val root = FrameLayout(this).apply {
            setBackgroundColor(0xFF0A1438.toInt())
        }
        val surfaceView = Pico3DSurfaceView(this)
        glSurfaceView = surfaceView
        surfaceView.setWaveThemeLock(waveThemeModeState)
        surfaceView.setShowHomeLabels(showHomeLabelsState)
        surfaceView.setHapticsEnabled(hapticsEnabledState)
        surfaceView.setPoolSoundsEnabled(poolSoundsEnabledState)

        root.addView(
            surfaceView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        setContentView(root)

        // Forward real status bar + gesture nav bar pixel insets into 3D Vita honeycomb safe margins
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val sysBars = insets.getInsets(
                WindowInsetsCompat.Type.statusBars()
                    or WindowInsetsCompat.Type.displayCutout()
                    or WindowInsetsCompat.Type.navigationBars()
            )
            surfaceView.setSystemInsetsPx(sysBars.top.toFloat(), sysBars.bottom.toFloat())
            insets
        }

        // Low-power adaptive tilt/inertia controller for Launcher wave & subtle 3D orb sway
        launcherSensorController = AdaptiveSensorController(
            this,
            object : AdaptiveSensorController.Listener {
                override fun onGravityChanged(gx: Float, gy: Float, gz: Float, activeRateHz: Int) {
                    if (tiltEnabledState && engineModeState != Tiny3DRenderer.MODE_SANDBOX) {
                        surfaceView.setGravityVector(gx, gy, gz, false, activeRateHz)
                    }
                }

                override fun onShakeDetected(intensity: Float) {}

                override fun onInertialAccel(ax: Float, ay: Float, az: Float) {
                    if (tiltEnabledState && engineModeState != Tiny3DRenderer.MODE_SANDBOX) {
                        surfaceView.setInertialAccel(ax, ay, az)
                    }
                }
            }
        )

        surfaceView.setLauncherCallback(object : Pico3DSurfaceView.LauncherCallback {
            override fun onOrbTap(appIdx: Int) {
                val app = currentAppsSnapshot.getOrNull(appIdx) ?: return
                val shortcuts = appRepo.queryShortcutsSafely(app.packageName)
                if (shortcuts.isNotEmpty()) {
                    activeOrbitShortcuts = shortcuts
                    val labels = shortcuts.map { it.shortLabel }.toTypedArray()
                    surfaceView.openAppShortcutOrbit(appIdx, labels)
                } else {
                    activeOrbitShortcuts = emptyList()
                    appRepo.launchApp(app)
                }
            }

            override fun onOrbLongPress(appIdx: Int) {
                val app = currentAppsSnapshot.getOrNull(appIdx) ?: return
                val pinLabel = if (prefs.isPinned(app.key)) "Unpin" else "Pin"
                val fourthLabel = if (app.isSystemApp) "Settings" else "Uninstall"
                surfaceView.setOrbitSubLabels(arrayOf(pinLabel, "Category", "App Info", fourthLabel))
            }

            override fun onLaunchApp(appIdx: Int) {
                val app = currentAppsSnapshot.getOrNull(appIdx) ?: return
                appRepo.launchApp(app)
            }

            override fun onOrbitSubAction(appIdx: Int, subIdx: Int, systemMode: Boolean) {
                val app = currentAppsSnapshot.getOrNull(appIdx) ?: return
                if (!systemMode) {
                    val sc = activeOrbitShortcuts.getOrNull(subIdx)
                    if (sc != null) {
                        appRepo.launchShortcut(sc)
                    } else {
                        appRepo.launchApp(app)
                    }
                    return
                }
                when (subIdx) {
                    0 -> {
                        prefs.togglePin(app.key)
                        appRepo.reloadAsync()
                    }
                    1 -> {
                        categoryPickerApp = app
                        setModal(LauncherModal.CATEGORY_PICKER)
                    }
                    2 -> appRepo.openAppInfo(app.packageName)
                    3 -> {
                        if (app.isSystemApp) {
                            isDefaultHomeState = appRepo.isDefaultHome()
                            setModal(LauncherModal.SETTINGS)
                        } else {
                            appRepo.requestUninstall(app.packageName)
                        }
                    }
                }
            }

            override fun onOpenSearch() {
                setModal(LauncherModal.SEARCH)
            }

            override fun onOpenSettings() {
                isDefaultHomeState = appRepo.isDefaultHome()
                setModal(LauncherModal.SETTINGS)
            }

            override fun onModeChanged(mode: Int) {
                engineModeState = mode
                syncSensorOwner()
                updateComposeOverlayVisibility()
            }

            override fun onIdleStateChanged(idle: Boolean) {
                launcherSensorController?.setIdleMode(idle)
            }

            override fun onSurfaceRecreated() {
                val apps = currentAppsSnapshot
                if (apps.isNotEmpty()) {
                    enqueueAppIconsAsync(apps, appRepo.pinnedApps)
                }
            }
        })

        // Handle system Back cleanly (never exit the Home launcher Activity!)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (activeModal != LauncherModal.NONE) {
                    setModal(LauncherModal.NONE)
                    return
                }
                if (surfaceView.handleBackPressed()) {
                    return
                }
                // On root Home screen: return to ★ Home page 0 if currently on another category
                surfaceView.returnToHomeRoot()
            }
        })

        // Load installed apps off the main thread & stream Favorites icons first!
        appRepo.registerCallbacks()
        appRepo.loadAsync { all, pinned ->
            pushCatalogToEngine(all, pinned)
        }

        // Mount modal-only Compose overlay deferred after Frame 1; stays View.GONE at idle Home!
        root.post {
            if (!isFinishing && !isDestroyed) {
                val overlay = ComposeView(this).apply {
                    visibility = View.GONE
                    setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
                    setContent {
                        Pico3DTheme {
                            if (engineModeState == Tiny3DRenderer.MODE_SANDBOX) {
                                SandboxScreen(
                                    externalSurfaceView = surfaceView,
                                    onExitToLauncher = {
                                        surfaceView.setEngineMode(Tiny3DRenderer.MODE_LAUNCHER)
                                    }
                                )
                            } else {
                                when (activeModal) {
                                    LauncherModal.NONE -> Unit
                                    LauncherModal.SEARCH -> SearchIslandOverlay(
                                        allApps = allAppsState,
                                        queryShortcuts = { pkg -> appRepo.queryShortcutsSafely(pkg) },
                                        onLaunchApp = { app ->
                                            setModal(LauncherModal.NONE)
                                            appRepo.launchApp(app)
                                        },
                                        onLaunchShortcut = { sc ->
                                            setModal(LauncherModal.NONE)
                                            appRepo.launchShortcut(sc)
                                        },
                                        onWebSearch = { q ->
                                            setModal(LauncherModal.NONE)
                                            appRepo.openWebOrUrl(q)
                                        },
                                        onOpenSettings = {
                                            isDefaultHomeState = appRepo.isDefaultHome()
                                            setModal(LauncherModal.SETTINGS)
                                        },
                                        onDismiss = { setModal(LauncherModal.NONE) }
                                    )
                                    LauncherModal.SETTINGS -> LauncherSettingsSheet(
                                        isDefaultHome = isDefaultHomeState,
                                        waveThemeMode = waveThemeModeState,
                                        showHomeLabels = showHomeLabelsState,
                                        tiltEnabled = tiltEnabledState,
                                        hapticsEnabled = hapticsEnabledState,
                                        poolSoundsEnabled = poolSoundsEnabledState,
                                        onSetDefaultHome = { appRepo.openDefaultHomeSettings() },
                                        onSelectWaveThemeMode = { mode ->
                                            waveThemeModeState = mode
                                            prefs.waveThemeMode = mode
                                            surfaceView.setWaveThemeLock(mode)
                                        },
                                        onToggleShowLabels = { show ->
                                            showHomeLabelsState = show
                                            prefs.showHomeLabels = show
                                            surfaceView.setShowHomeLabels(show)
                                        },
                                        onToggleTilt = { enabled ->
                                            tiltEnabledState = enabled
                                            prefs.tiltEnabled = enabled
                                            if (!enabled) {
                                                surfaceView.setGravityVector(0f, -1f, 0f, false, 15)
                                            }
                                            syncSensorOwner()
                                        },
                                        onToggleHaptics = { enabled ->
                                            hapticsEnabledState = enabled
                                            prefs.hapticsEnabled = enabled
                                            surfaceView.setHapticsEnabled(enabled)
                                        },
                                        onTogglePoolSounds = { enabled ->
                                            poolSoundsEnabledState = enabled
                                            prefs.poolSoundsEnabled = enabled
                                            surfaceView.setPoolSoundsEnabled(enabled)
                                        },
                                        onOpenPoolMode = {
                                            setModal(LauncherModal.NONE)
                                            surfaceView.setEngineMode(Tiny3DRenderer.MODE_POOL)
                                        },
                                        onOpenPhysicsChamber = {
                                            setModal(LauncherModal.NONE)
                                            surfaceView.setEngineMode(Tiny3DRenderer.MODE_SANDBOX)
                                        },
                                        onDismiss = { setModal(LauncherModal.NONE) }
                                    )
                                    LauncherModal.CATEGORY_PICKER -> {
                                        val app = categoryPickerApp
                                        if (app != null) {
                                            CategoryPickerSheet(
                                                app = app,
                                                isPinned = prefs.isPinned(app.key),
                                                onTogglePin = {
                                                    prefs.togglePin(app.key)
                                                    appRepo.reloadAsync()
                                                    setModal(LauncherModal.NONE)
                                                },
                                                onSelectCategory = { cat ->
                                                    prefs.setCategoryOverride(app.key, cat)
                                                    appRepo.reloadAsync()
                                                    setModal(LauncherModal.NONE)
                                                },
                                                onAppInfo = {
                                                    setModal(LauncherModal.NONE)
                                                    appRepo.openAppInfo(app.packageName)
                                                },
                                                onUninstall = {
                                                    setModal(LauncherModal.NONE)
                                                    appRepo.requestUninstall(app.packageName)
                                                },
                                                onDismiss = { setModal(LauncherModal.NONE) }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                composeOverlayView = overlay
                root.addView(
                    overlay,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
                updateComposeOverlayVisibility()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Pressing Home returns cleanly to ★ Home Page 0 with all modals & Orbit dismissed
        setModal(LauncherModal.NONE)
        glSurfaceView?.returnToHomeRoot()
    }

    override fun onResume() {
        super.onResume()
        isDefaultHomeState = appRepo.isDefaultHome()
        glSurfaceView?.resumeEngine()
        syncSensorOwner()
    }

    override fun onPause() {
        launcherSensorController?.stop()
        glSurfaceView?.pauseEngine()
        super.onPause()
    }

    override fun onDestroy() {
        launcherSensorController?.stop()
        appRepo.unregisterCallbacks()
        iconLoaderExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun setModal(modal: LauncherModal) {
        activeModal = modal
        updateComposeOverlayVisibility()
    }

    private fun updateComposeOverlayVisibility() {
        val visible = (activeModal != LauncherModal.NONE) || (engineModeState == Tiny3DRenderer.MODE_SANDBOX)
        composeOverlayView?.visibility = if (visible) View.VISIBLE else View.GONE
    }

    private fun syncSensorOwner() {
        val ctl = launcherSensorController ?: return
        if (tiltEnabledState && engineModeState != Tiny3DRenderer.MODE_SANDBOX) {
            ctl.start()
        } else {
            ctl.stop()
        }
    }

    private fun pushCatalogToEngine(all: List<LauncherApp>, pinned: List<LauncherApp>) {
        currentAppsSnapshot = all
        val sv = glSurfaceView ?: return

        val count = all.size
        val categories = IntArray(count) { all[it].category.index }
        val letters = CharArray(count) { all[it].sortLetter }
        val labels = Array(count) { all[it].label }
        val keys = Array(count) { all[it].key }

        val keyToIdx = HashMap<String, Int>(count * 2)
        for (i in 0 until count) keyToIdx[keys[i]] = i
        val pinnedOrderList = ArrayList<Int>(pinned.size)
        for (p in pinned) {
            keyToIdx[p.key]?.let { pinnedOrderList.add(it) }
        }
        val pinnedOrder = IntArray(pinnedOrderList.size) { pinnedOrderList[it] }

        runOnUiThread {
            allAppsState = all
            sv.setCatalogData(count, categories, letters, pinnedOrder, labels, keys)
        }
        enqueueAppIconsAsync(all, pinned)
    }

    private fun enqueueAppIconsAsync(all: List<LauncherApp>, pinned: List<LauncherApp>) {
        val sv = glSurfaceView ?: return
        val pinnedKeys = HashSet<String>(pinned.size * 2)
        for (p in pinned) pinnedKeys.add(p.key)

        iconLoaderExecutor.execute {
            // Priority 1: ★ Home pinned favorites upload FIRST so Page 1 is crisp on Frame 1-2!
            for (p in pinned) {
                val drawable = appRepo.loadAppIconDrawable(p.key)
                if (drawable != null) {
                    sv.enqueueAppIcon(p.key, drawable, true)
                }
            }
            // Priority 2: remaining installed apps stream progressively in the background
            for (app in all) {
                if (pinnedKeys.contains(app.key)) continue
                val drawable = appRepo.loadAppIconDrawable(app.key)
                if (drawable != null) {
                    sv.enqueueAppIcon(app.key, drawable, false)
                }
            }
        }
    }
}
