package com.example

import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.text.format.DateFormat
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.engine.AdaptiveSensorController
import com.example.engine.LauncherGestureController
import com.example.engine.LauncherWorld
import com.example.engine.Pico3DSurfaceView
import com.example.engine.TextureManager
import com.example.engine.Tiny3DRenderer
import com.example.engine.VitaWaveTheme
import com.example.launcher.AppRepository
import com.example.launcher.AppShortcutInfo
import com.example.launcher.LauncherApp
import com.example.launcher.LauncherPrefs
import com.example.ui.CategoryPickerSheet
import com.example.ui.HomeAppsPickerOverlay
import com.example.ui.LauncherModal
import com.example.ui.LauncherSettingsSheet
import com.example.ui.SandboxScreen
import com.example.ui.SearchIslandOverlay
import com.example.ui.WaveColorPickerOverlay
import com.example.ui.theme.Pico3DTheme
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {

    private var rootLayout: FrameLayout? = null
    private var glSurfaceView: Pico3DSurfaceView? = null
    private var composeOverlayView: ComposeView? = null
    private lateinit var prefs: LauncherPrefs
    private lateinit var appRepo: AppRepository
    private var launcherSensorController: AdaptiveSensorController? = null

    private val pickWallpaperLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            importCustomWallpaperAsync(uri)
        }
    }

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
    private var pinnedKeysState by mutableStateOf<Set<String>>(emptySet())
    private var categoryPickerApp by mutableStateOf<LauncherApp?>(null)
    private var isDefaultHomeState by mutableStateOf(false)
    private var wallpaperModeState by mutableIntStateOf(LauncherPrefs.WALLPAPER_VITA_WAVE)
    private var waveThemeModeState by mutableIntStateOf(-1)
    private var customWaveColorState by mutableIntStateOf(0xFF288CFF.toInt())
    private var showSparklesState by mutableStateOf(true)
    private var showHomeLabelsState by mutableStateOf(true)
    private var tiltEnabledState by mutableStateOf(true)
    private var hapticsEnabledState by mutableStateOf(true)
    private var iconSpecularState by mutableFloatStateOf(0.65f)

    private var aodReceiverRegistered = false
    private var aodWindowApplied = false
    private val aodStatusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            pushAodClockAndBattery(if (intent?.action == Intent.ACTION_BATTERY_CHANGED) intent else null)
        }
    }

    @Volatile
    private var currentAppsSnapshot: List<LauncherApp> = emptyList()

    @Volatile
    private var activeOrbitShortcuts: List<AppShortcutInfo> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        prefs = LauncherPrefs(applicationContext)
        // Only prewarm silk-wave texture pack off disk when Vita Wave wallpaper is actually active!
        if (prefs.wallpaperMode == LauncherPrefs.WALLPAPER_VITA_WAVE) {
            TextureManager.prewarmAsync(applicationContext)
        }
        appRepo = AppRepository(applicationContext, prefs)

        wallpaperModeState = prefs.wallpaperMode
        waveThemeModeState = prefs.waveThemeMode
        customWaveColorState = prefs.customWaveColorArgb
        showSparklesState = prefs.showSparkles
        showHomeLabelsState = prefs.showHomeLabels
        tiltEnabledState = prefs.tiltEnabled
        hapticsEnabledState = prefs.hapticsEnabled
        iconSpecularState = prefs.iconSpecular

        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )

        // Mount pure-Java OpenGL ES 2.0 SurfaceView natively first so Frame 1 renders immediately
        val root = FrameLayout(this)
        rootLayout = root
        val surfaceView = Pico3DSurfaceView(this)
        glSurfaceView = surfaceView
        surfaceView.setWallpaperMode(wallpaperModeState)
        surfaceView.setCustomWaveColor(customWaveColorState)
        surfaceView.setWaveThemeLock(waveThemeModeState)
        surfaceView.setShowSparkles(showSparklesState)
        surfaceView.setShowHomeLabels(showHomeLabelsState)
        surfaceView.setHapticsEnabled(hapticsEnabledState)
        surfaceView.setIconSpecular(iconSpecularState)
        applyWallpaperWindowMode(wallpaperModeState)
        sync3DSettingsVisuals()
        if (wallpaperModeState == LauncherPrefs.WALLPAPER_CUSTOM_PHOTO) {
            loadSavedCustomWallpaperAsync()
        }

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
                    if (tiltEnabledState && engineModeState == Tiny3DRenderer.MODE_LAUNCHER) {
                        surfaceView.setGravityVector(gx, gy, gz, false, activeRateHz)
                    }
                }

                override fun onShakeDetected(intensity: Float) {
                    if (tiltEnabledState && engineModeState == Tiny3DRenderer.MODE_LAUNCHER) {
                        surfaceView.triggerShakeImpulse(intensity)
                    }
                }

                override fun onDirectionalShake(dirX: Float, dirY: Float, dirZ: Float, strength: Float) {
                    if (tiltEnabledState && engineModeState == Tiny3DRenderer.MODE_LAUNCHER) {
                        surfaceView.triggerDirectionalShakeImpulse(dirX, dirY, dirZ, strength)
                    }
                }

                override fun onInertialAccel(ax: Float, ay: Float, az: Float) {
                    if (tiltEnabledState && engineModeState == Tiny3DRenderer.MODE_LAUNCHER) {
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
                // Hold down blooms the 3D LiveArea / phone2 Orbit showing what you can do with this app!
                val pinLabel = if (prefs.isPinned(app.key)) "Unpin" else "Favorite"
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
                        val added = prefs.togglePin(app.key)
                        pinnedKeysState = prefs.getPinnedKeys().toSet()
                        surfaceView.showFavoriteToast(appIdx, added)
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
                            sync3DSettingsVisuals()
                            surfaceView.open3DSettings()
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
                // Settings Deck is now 100% 3D inside OpenGL ES 2.0 (zero 2D bottom sheet!)
                isDefaultHomeState = appRepo.isDefaultHome()
                sync3DSettingsVisuals()
            }

            override fun onSettingsAction(controlId: Int) {
                handle3DSettingsAction(controlId)
            }

            override fun onAodMediaAction(action: Int) {
                handleAodMediaAction(action)
            }

            override fun onModeChanged(mode: Int) {
                engineModeState = mode
                applyAodWindowState(mode == Tiny3DRenderer.MODE_AOD)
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
                if (wallpaperModeState == LauncherPrefs.WALLPAPER_CUSTOM_PHOTO) {
                    loadSavedCustomWallpaperAsync()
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
                                        loadIcon = { key -> appRepo.loadAppIconBitmap(key, 96) },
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
                                            setModal(LauncherModal.NONE)
                                            isDefaultHomeState = appRepo.isDefaultHome()
                                            sync3DSettingsVisuals()
                                            surfaceView.open3DSettings()
                                        },
                                        onDismiss = { setModal(LauncherModal.NONE) }
                                    )
                                    LauncherModal.SETTINGS -> LauncherSettingsSheet(
                                        isDefaultHome = isDefaultHomeState,
                                        wallpaperMode = wallpaperModeState,
                                        waveThemeMode = waveThemeModeState,
                                        showSparkles = showSparklesState,
                                        showHomeLabels = showHomeLabelsState,
                                        tiltEnabled = tiltEnabledState,
                                        hapticsEnabled = hapticsEnabledState,
                                        onSetDefaultHome = { appRepo.openDefaultHomeSettings() },
                                        onSelectWallpaperMode = { mode ->
                                            wallpaperModeState = mode
                                            prefs.wallpaperMode = mode
                                            applyWallpaperWindowMode(mode)
                                            surfaceView.setWallpaperMode(mode)
                                            if (mode == LauncherPrefs.WALLPAPER_CUSTOM_PHOTO) {
                                                loadSavedCustomWallpaperAsync()
                                            }
                                        },
                                        onPickCustomPhoto = {
                                            pickWallpaperLauncher.launch("image/*")
                                        },
                                        onSelectWaveThemeMode = { mode ->
                                            waveThemeModeState = mode
                                            prefs.waveThemeMode = mode
                                            surfaceView.setWaveThemeLock(mode)
                                        },
                                        onToggleShowSparkles = { show ->
                                            showSparklesState = show
                                            prefs.showSparkles = show
                                            surfaceView.setShowSparkles(show)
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
                                        onOpenPhysicsChamber = {
                                            setModal(LauncherModal.NONE)
                                            surfaceView.setEngineMode(Tiny3DRenderer.MODE_SANDBOX)
                                        },
                                        onOpenAodMode = {
                                            setModal(LauncherModal.NONE)
                                            pushAodClockAndBattery()
                                            surfaceView.setEngineMode(Tiny3DRenderer.MODE_AOD)
                                        },
                                        onDismiss = { setModal(LauncherModal.NONE) }
                                    )
                                    LauncherModal.PICK_HOME_APPS -> HomeAppsPickerOverlay(
                                        allApps = allAppsState,
                                        pinnedKeys = pinnedKeysState,
                                        loadIcon = { key -> appRepo.loadAppIconBitmap(key, 96) },
                                        onTogglePin = { key ->
                                            prefs.togglePin(key)
                                            pinnedKeysState = prefs.getPinnedKeys().toSet()
                                            appRepo.reloadAsync()
                                        },
                                        onDone = {
                                            setModal(LauncherModal.NONE)
                                            surfaceView.returnToHomeRoot()
                                        }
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
                                    LauncherModal.WAVE_COLOR_PICKER -> WaveColorPickerOverlay(
                                        initialArgb = when {
                                            waveThemeModeState == LauncherPrefs.WAVE_THEME_CUSTOM -> customWaveColorState
                                            waveThemeModeState in 0 until VitaWaveTheme.PRESETS.size ->
                                                VitaWaveTheme.byId(waveThemeModeState).swatchArgb
                                            else -> customWaveColorState
                                        },
                                        waveThemeMode = waveThemeModeState,
                                        onColorChanged = { argb ->
                                            customWaveColorState = argb
                                            prefs.customWaveColorArgb = argb
                                            waveThemeModeState = LauncherPrefs.WAVE_THEME_CUSTOM
                                            prefs.waveThemeMode = LauncherPrefs.WAVE_THEME_CUSTOM
                                            wallpaperModeState = LauncherPrefs.WALLPAPER_VITA_WAVE
                                            prefs.wallpaperMode = wallpaperModeState
                                            applyWallpaperWindowMode(wallpaperModeState)
                                            surfaceView.setWallpaperMode(wallpaperModeState)
                                            surfaceView.setCustomWaveColor(argb)
                                            surfaceView.setWaveThemeLock(LauncherPrefs.WAVE_THEME_CUSTOM)
                                            sync3DSettingsVisuals()
                                        },
                                        onSelectAuto = {
                                            waveThemeModeState = LauncherPrefs.WAVE_THEME_AUTO
                                            prefs.waveThemeMode = LauncherPrefs.WAVE_THEME_AUTO
                                            surfaceView.setWaveThemeLock(LauncherPrefs.WAVE_THEME_AUTO)
                                            sync3DSettingsVisuals()
                                        },
                                        onSelectPreset = { id ->
                                            waveThemeModeState = id
                                            prefs.waveThemeMode = id
                                            customWaveColorState = VitaWaveTheme.byId(id).swatchArgb
                                            prefs.customWaveColorArgb = customWaveColorState
                                            wallpaperModeState = LauncherPrefs.WALLPAPER_VITA_WAVE
                                            prefs.wallpaperMode = wallpaperModeState
                                            applyWallpaperWindowMode(wallpaperModeState)
                                            surfaceView.setWallpaperMode(wallpaperModeState)
                                            surfaceView.setWaveThemeLock(id)
                                            sync3DSettingsVisuals()
                                        },
                                        onDismiss = { setModal(LauncherModal.NONE) }
                                    )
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

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        applyLauncher3WallpaperOffsets()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        rootLayout?.requestApplyInsets()
        applyLauncher3WallpaperOffsets()
        glSurfaceView?.wakeEngine()
    }

    override fun onResume() {
        super.onResume()
        isDefaultHomeState = appRepo.isDefaultHome()
        sync3DSettingsVisuals()
        applyLauncher3WallpaperOffsets()
        if (wallpaperModeState == LauncherPrefs.WALLPAPER_SYSTEM) {
            syncSystemWallpaperEnvColors()
        }
        applyAodWindowState(engineModeState == Tiny3DRenderer.MODE_AOD)
        glSurfaceView?.resumeEngine()
        syncSensorOwner()
    }

    override fun onPause() {
        applyAodWindowState(false)
        launcherSensorController?.stop()
        glSurfaceView?.pauseEngine()
        super.onPause()
    }

    override fun onDestroy() {
        unregisterAodReceiver()
        launcherSensorController?.stop()
        appRepo.unregisterCallbacks()
        iconLoaderExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun applyAodWindowState(enabled: Boolean) {
        if (enabled == aodWindowApplied) {
            if (enabled) pushAodClockAndBattery()
            return
        }
        aodWindowApplied = enabled
        val lp = window.attributes
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (enabled) {
            // StandBy widescreen landscape mode (auto-rotates left/right even if system auto-rotate is off!)
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            lp.screenBrightness = 0.08f
            window.attributes = lp
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            registerAodReceiver()
            pushAodClockAndBattery()
        } else {
            unregisterAodReceiver()
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            window.attributes = lp
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun registerAodReceiver() {
        if (aodReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction("android.media.VOLUME_CHANGED_ACTION")
        }
        try {
            ContextCompat.registerReceiver(this, aodStatusReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            aodReceiverRegistered = true
        } catch (_: Throwable) {
        }
    }

    private fun unregisterAodReceiver() {
        if (!aodReceiverRegistered) return
        aodReceiverRegistered = false
        try {
            unregisterReceiver(aodStatusReceiver)
        } catch (_: Throwable) {
        }
    }

    private fun handleAodMediaAction(action: Int) {
        val am = getSystemService(AUDIO_SERVICE) as? AudioManager ?: return
        when (action) {
            LauncherGestureController.AOD_ACTION_PREV -> dispatchMediaKey(am, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            LauncherGestureController.AOD_ACTION_PLAY_PAUSE -> {
                val optimisticPlaying = !am.isMusicActive
                dispatchMediaKey(am, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                pushAodClockAndBattery(overridePlaying = optimisticPlaying)
                rootLayout?.postDelayed({
                    if (engineModeState == Tiny3DRenderer.MODE_AOD) {
                        pushAodClockAndBattery()
                    }
                }, 320L)
                return
            }
            LauncherGestureController.AOD_ACTION_NEXT -> dispatchMediaKey(am, KeyEvent.KEYCODE_MEDIA_NEXT)
            LauncherGestureController.AOD_ACTION_VOLUME -> {
                try {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI)
                } catch (_: Throwable) {
                }
            }
        }
        pushAodClockAndBattery()
    }

    private fun dispatchMediaKey(am: AudioManager, keyCode: Int) {
        val now = SystemClock.uptimeMillis()
        try {
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
        } catch (_: Throwable) {
        }
    }

    private fun pushAodClockAndBattery(batteryIntent: Intent? = null, overridePlaying: Boolean? = null) {
        val cal = Calendar.getInstance()
        val locale = Locale.getDefault()
        val timeFmt = if (DateFormat.is24HourFormat(this)) "HH:mm" else "h:mm"
        val clockText = SimpleDateFormat(timeFmt, locale).format(cal.time)

        val am = getSystemService(AUDIO_SERVICE) as? AudioManager
        val isPlaying = overridePlaying ?: (am?.isMusicActive == true)
        val isMuted = (am?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 1) <= 0

        val batt = batteryIntent ?: try {
            ContextCompat.registerReceiver(
                this,
                null,
                IntentFilter(Intent.ACTION_BATTERY_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        } catch (_: Throwable) {
            null
        }
        val level = batt?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batt?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = batt?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val pct = if (level >= 0 && scale > 0) ((level * 100) / scale).coerceIn(0, 100) else -1
        val battStr = when {
            pct >= 0 && charging -> "CHG $pct%"
            pct >= 0 -> "$pct%"
            else -> ""
        }
        val mediaTag = if (isPlaying) "NOW PLAYING" else "MUSIC"
        val statusLabel = if (battStr.isNotEmpty()) "$mediaTag  \u00B7  $battStr" else mediaTag
        val minuteShiftIdx = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        glSurfaceView?.setAodStatus(clockText, statusLabel, isPlaying, isMuted, minuteShiftIdx)
    }

    private fun setModal(modal: LauncherModal) {
        activeModal = modal
        glSurfaceView?.setBlockSurfaceTouches(modal != LauncherModal.NONE)
        updateComposeOverlayVisibility()
    }

    private fun updateComposeOverlayVisibility() {
        val visible = (activeModal != LauncherModal.NONE) || (engineModeState == Tiny3DRenderer.MODE_SANDBOX)
        composeOverlayView?.visibility = if (visible) View.VISIBLE else View.GONE
    }

    private fun syncSensorOwner() {
        val ctl = launcherSensorController ?: return
        if (tiltEnabledState && engineModeState == Tiny3DRenderer.MODE_LAUNCHER) {
            ctl.start()
        } else {
            ctl.stop()
        }
    }

    private fun pushCatalogToEngine(all: List<LauncherApp>, pinned: List<LauncherApp>) {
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
            currentAppsSnapshot = all
            allAppsState = all
            pinnedKeysState = pinned.map { it.key }.toSet()
            sv.setCatalogData(count, categories, letters, pinnedOrder, labels, keys)
        }
        enqueueAppIconsAsync(all, pinned)
    }

    private fun applyWallpaperWindowMode(mode: Int) {
        // Match Google AOSP Launcher3: always keep FLAG_SHOW_WALLPAPER + transparent window background!
        // OpenGL renders opaque (alpha=1) for Vita Wave / Photo and transparent (alpha=0) for Real Phone Wallpaper!
        window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        rootLayout?.setBackgroundColor(Color.TRANSPARENT)
        if (mode == LauncherPrefs.WALLPAPER_SYSTEM) {
            applyLauncher3WallpaperOffsets()
            syncSystemWallpaperEnvColors()
        }
    }

    /** Google AOSP Launcher3 exact wallpaper offset setup (never calls suggestDesiredDimensions so Android never re-crops!). */
    private fun applyLauncher3WallpaperOffsets() {
        val decor = window?.decorView ?: return
        decor.post {
            try {
                val token = decor.windowToken ?: return@post
                val wm = WallpaperManager.getInstance(this)
                wm.setWallpaperOffsetSteps(0f, 0f)
                wm.setWallpaperOffsets(token, 0.5f, 0.5f)
            } catch (_: Throwable) {
            }
        }
    }

    /** Samples real Android system wallpaper palette (API 27+, zero permission) for live 3D orb reflections! */
    private fun syncSystemWallpaperEnvColors() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) return
        try {
            val wm = WallpaperManager.getInstance(this)
            val cols = wm.getWallpaperColors(WallpaperManager.FLAG_SYSTEM) ?: return
            val primary = cols.primaryColor
            val secondary = cols.secondaryColor ?: primary
            val tertiary = cols.tertiaryColor ?: secondary
            val env9 = floatArrayOf(
                primary.red(), primary.green(), primary.blue(),
                secondary.red(), secondary.green(), secondary.blue(),
                tertiary.red(), tertiary.green(), tertiary.blue()
            )
            glSurfaceView?.setExternalEnvColors(env9)
        } catch (_: Throwable) {
        }
    }

    /** Samples top / mid / bottom average RGB strips from a custom photo for true 3D orb environment reflections. */
    private fun sampleBitmapEnvColors(bmp: Bitmap): FloatArray {
        val w = bmp.width.coerceAtLeast(1)
        val h = bmp.height.coerceAtLeast(1)
        val out = FloatArray(9)
        val bandY = intArrayOf((h * 0.15f).toInt(), (h * 0.50f).toInt(), (h * 0.85f).toInt())
        val stepX = (w / 16).coerceAtLeast(1)
        for (band in 0 until 3) {
            val y = bandY[band].coerceIn(0, h - 1)
            var rs = 0f
            var gs = 0f
            var bs = 0f
            var n = 0
            var x = 0
            while (x < w) {
                val px = bmp.getPixel(x, y)
                rs += Color.red(px) / 255f
                gs += Color.green(px) / 255f
                bs += Color.blue(px) / 255f
                n++
                x += stepX
            }
            val inv = 1f / n.coerceAtLeast(1)
            out[band * 3] = rs * inv
            out[band * 3 + 1] = gs * inv
            out[band * 3 + 2] = bs * inv
        }
        return out
    }

    private fun customWallpaperFile(): File = File(filesDir, "vita_custom_wallpaper.jpg")

    private fun importCustomWallpaperAsync(uri: Uri) {
        if (iconLoaderExecutor.isShutdown || isFinishing || isDestroyed) return
        try {
            iconLoaderExecutor.execute {
                try {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                    val maxDim = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
                    var sample = 1
                    while (maxDim / sample > 1600) sample *= 2

                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    val bmp = contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, opts)
                    } ?: return@execute

                    // Sample live 3-band environment reflection colors BEFORE handing bitmap to GL thread!
                    val env9 = sampleBitmapEnvColors(bmp)
                    // Persist compressed copy to filesDir so wallpaper survives reboots without URI grants
                    FileOutputStream(customWallpaperFile()).use { fos ->
                        bmp.compress(Bitmap.CompressFormat.JPEG, 90, fos)
                    }
                    runOnUiThread {
                        wallpaperModeState = LauncherPrefs.WALLPAPER_CUSTOM_PHOTO
                        prefs.wallpaperMode = LauncherPrefs.WALLPAPER_CUSTOM_PHOTO
                        applyWallpaperWindowMode(LauncherPrefs.WALLPAPER_CUSTOM_PHOTO)
                        glSurfaceView?.setExternalEnvColors(env9)
                        glSurfaceView?.setCustomWallpaperBitmap(bmp)
                        glSurfaceView?.setWallpaperMode(LauncherPrefs.WALLPAPER_CUSTOM_PHOTO)
                        sync3DSettingsVisuals()
                    }
                } catch (_: Throwable) {
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun sync3DSettingsVisuals() {
        glSurfaceView?.syncSettingsVisuals(
            wallpaperModeState,
            waveThemeModeState,
            customWaveColorState,
            showSparklesState,
            showHomeLabelsState,
            tiltEnabledState,
            hapticsEnabledState,
            iconSpecularState,
            isDefaultHomeState
        )
    }

    private fun handle3DSettingsAction(controlId: Int) {
        val sv = glSurfaceView ?: return
        when (controlId) {
            LauncherWorld.SET_SANDBOX -> {
                sv.close3DSettings()
                sv.setEngineMode(Tiny3DRenderer.MODE_SANDBOX)
            }
            LauncherWorld.SET_AOD -> {
                sv.close3DSettings()
                pushAodClockAndBattery()
                sv.setEngineMode(Tiny3DRenderer.MODE_AOD)
            }
            LauncherWorld.SET_WP_VITA -> {
                wallpaperModeState = LauncherPrefs.WALLPAPER_VITA_WAVE
                prefs.wallpaperMode = wallpaperModeState
                applyWallpaperWindowMode(wallpaperModeState)
                sv.setWallpaperMode(wallpaperModeState)
            }
            LauncherWorld.SET_WP_PHONE -> {
                wallpaperModeState = LauncherPrefs.WALLPAPER_SYSTEM
                prefs.wallpaperMode = wallpaperModeState
                applyWallpaperWindowMode(wallpaperModeState)
                sv.setWallpaperMode(wallpaperModeState)
            }
            LauncherWorld.SET_WP_PHOTO -> {
                pickWallpaperLauncher.launch("image/*")
            }
            LauncherWorld.SET_THEME_AUTO -> {
                waveThemeModeState = LauncherPrefs.WAVE_THEME_AUTO
                prefs.waveThemeMode = LauncherPrefs.WAVE_THEME_AUTO
                sv.setWaveThemeLock(LauncherPrefs.WAVE_THEME_AUTO)
            }
            LauncherWorld.SET_COLOR_PICKER -> {
                sv.close3DSettings()
                setModal(LauncherModal.WAVE_COLOR_PICKER)
            }
            LauncherWorld.SET_TOGGLE_SPARKLES -> {
                showSparklesState = !showSparklesState
                prefs.showSparkles = showSparklesState
                sv.setShowSparkles(showSparklesState)
            }
            LauncherWorld.SET_TOGGLE_LABELS -> {
                showHomeLabelsState = !showHomeLabelsState
                prefs.showHomeLabels = showHomeLabelsState
                sv.setShowHomeLabels(showHomeLabelsState)
            }
            LauncherWorld.SET_TOGGLE_TILT -> {
                tiltEnabledState = !tiltEnabledState
                prefs.tiltEnabled = tiltEnabledState
                if (!tiltEnabledState) {
                    sv.setGravityVector(0f, -1f, 0f, false, 15)
                }
                syncSensorOwner()
            }
            LauncherWorld.SET_TOGGLE_HAPTICS -> {
                hapticsEnabledState = !hapticsEnabledState
                prefs.hapticsEnabled = hapticsEnabledState
                sv.setHapticsEnabled(hapticsEnabledState)
            }
            LauncherWorld.SET_ICON_GLOSS -> {
                val nextGloss = when {
                    iconSpecularState <= 0.05f -> 0.35f
                    iconSpecularState <= 0.45f -> 0.65f
                    iconSpecularState <= 0.80f -> 1.00f
                    else -> 0.00f
                }
                iconSpecularState = nextGloss
                prefs.iconSpecular = nextGloss
                sv.setIconSpecular(nextGloss)
            }
            LauncherWorld.SET_DEFAULT_HOME -> {
                appRepo.openDefaultHomeSettings()
            }
            LauncherWorld.SET_PICK_HOME -> {
                sv.close3DSettings()
                pinnedKeysState = prefs.getPinnedKeys().toSet()
                setModal(LauncherModal.PICK_HOME_APPS)
            }
            LauncherWorld.SET_CLOSE -> {
                sv.close3DSettings()
            }
        }
        sync3DSettingsVisuals()
    }

    private fun loadSavedCustomWallpaperAsync() {
        if (iconLoaderExecutor.isShutdown || isFinishing || isDestroyed) return
        try {
            iconLoaderExecutor.execute {
                try {
                    val f = customWallpaperFile()
                    if (!f.exists()) return@execute
                    val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
                    val bmp = BitmapFactory.decodeFile(f.absolutePath, opts) ?: return@execute
                    val env9 = sampleBitmapEnvColors(bmp)
                    runOnUiThread {
                        glSurfaceView?.setExternalEnvColors(env9)
                        glSurfaceView?.setCustomWallpaperBitmap(bmp)
                    }
                } catch (_: Throwable) {
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun enqueueAppIconsAsync(all: List<LauncherApp>, pinned: List<LauncherApp>) {
        if (iconLoaderExecutor.isShutdown || isFinishing || isDestroyed) return
        val sv = glSurfaceView ?: return
        val pinnedKeys = HashSet<String>(pinned.size * 2)
        for (p in pinned) pinnedKeys.add(p.key)

        try {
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
        } catch (_: Throwable) {
        }
    }
}
