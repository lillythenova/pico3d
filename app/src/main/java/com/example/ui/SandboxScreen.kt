package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.engine.AdaptiveSensorController
import com.example.engine.EngineStats
import com.example.engine.Pico3DSurfaceView

@Composable
fun SandboxScreen(
    viewModel: SandboxViewModel = viewModel(),
    externalSurfaceView: Pico3DSurfaceView? = null,
    onExitToLauncher: (() -> Unit)? = null
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var surfaceViewRef by remember(externalSurfaceView) {
        mutableStateOf<Pico3DSurfaceView?>(externalSurfaceView)
    }

    val sensorController = remember(context) {
        AdaptiveSensorController(
            context,
            object : AdaptiveSensorController.Listener {
                override fun onGravityChanged(gx: Float, gy: Float, gz: Float, activeRateHz: Int) {
                    if (!viewModel.uiState.value.usingVirtualTilt) {
                        surfaceViewRef?.setGravityVector(gx, gy, gz, false, activeRateHz)
                    }
                }

                override fun onShakeDetected(intensity: Float) {
                    // HD multi-stage shake burst haptic is fired directly inside triggerShakeImpulse
                    surfaceViewRef?.triggerShakeImpulse(intensity)
                }

                override fun onInertialAccel(ax: Float, ay: Float, az: Float) {
                    if (!viewModel.uiState.value.usingVirtualTilt) {
                        surfaceViewRef?.setInertialAccel(ax, ay, az)
                    }
                }

                override fun onDirectionalShake(dirX: Float, dirY: Float, dirZ: Float, strength: Float) {
                    if (!viewModel.uiState.value.usingVirtualTilt) {
                        surfaceViewRef?.triggerDirectionalShakeImpulse(dirX, dirY, dirZ, strength)
                    }
                }
            }
        )
    }

    DisposableEffect(externalSurfaceView, viewModel, sensorController) {
        if (externalSurfaceView != null) {
            externalSurfaceView.setSandboxCallback(object : Pico3DSurfaceView.SandboxCallback {
                override fun onStatsUpdated(stats: EngineStats) {
                    viewModel.onEngineStats(stats)
                }

                override fun onSleepStateChanged(sleeping: Boolean) {
                    sensorController.setIdleMode(sleeping)
                }

                override fun onSphereGrabbed() {
                    // Grab detent haptic is fired directly in Tiny3DRenderer via TactileHapticsEngine
                }
            })
        }
        onDispose {
            externalSurfaceView?.setSandboxCallback(null)
        }
    }

    DisposableEffect(lifecycleOwner, sensorController, surfaceViewRef, externalSurfaceView) {
        val manageSurfaceLifecycle = (externalSurfaceView == null)
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    if (manageSurfaceLifecycle) surfaceViewRef?.resumeEngine()
                    sensorController.start()
                }
                Lifecycle.Event.ON_PAUSE -> {
                    sensorController.stop()
                    if (manageSurfaceLifecycle) surfaceViewRef?.pauseEngine()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            if (manageSurfaceLifecycle) surfaceViewRef?.resumeEngine()
            sensorController.start()
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            sensorController.stop()
            if (manageSurfaceLifecycle) surfaceViewRef?.pauseEngine()
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .testTag("sandbox_root")
    ) {
        val isWide = maxWidth >= 600.dp
        val isCompactLandscape = maxWidth > maxHeight && maxHeight < 520.dp
        val panelMaxHeight = (maxHeight - 136.dp).coerceAtLeast(160.dp)
        // Sandbox UI starts cleanly tucked away so the full-screen 3D glass box shines unobstructed!
        var controlsExpanded by remember { mutableStateOf(false) }

        // 1. Full-bleed Pure-Java OpenGL ES 2.0 3D Viewport (only created inline when not mounted natively by MainActivity)
        if (externalSurfaceView == null) {
            GlViewportLayer(
                onStatsUpdated = viewModel::onEngineStats,
                onSleepStateChanged = sensorController::setIdleMode,
                onSurfaceReady = { view -> surfaceViewRef = view }
            )
        }

        // 2. Minimal Top-Left Back Pill ONLY (no cluttered second FPS/wireframe bar underneath!)
        if (onExitToLauncher != null) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .displayCutoutPadding()
                    .padding(horizontal = 14.dp, vertical = if (isCompactLandscape) 6.dp else 10.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xB809193D))
                    .border(1.dp, Color(0x668CEAFF), RoundedCornerShape(20.dp))
                    .clickable {
                        surfaceViewRef?.playUiClick(false)
                        onExitToLauncher()
                    }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = PicoIcons.ArrowBack,
                    contentDescription = "Back to Launcher",
                    tint = Color(0xFF8CEAFF),
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "Back",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // Optional Debug overlay only when explicitly opened from tucked controls
        AnimatedVisibility(
            visible = controlsExpanded && state.isDebugVisible,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .displayCutoutPadding()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            enter = fadeIn(spring(stiffness = Spring.StiffnessMediumLow)) +
                slideInVertically(spring(stiffness = Spring.StiffnessMediumLow)) { -it / 3 },
            exit = fadeOut(spring(stiffness = Spring.StiffnessMedium)) +
                slideOutVertically(spring(stiffness = Spring.StiffnessMedium)) { -it / 3 }
        ) {
            EngineDebugOverlay(state = state)
        }

        // 3. Tucked-Away Bottom Controls (starts collapsed to a compact bottom-right Controls pill!)
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .displayCutoutPadding()
                .padding(horizontal = 14.dp, vertical = if (isCompactLandscape) 8.dp else 12.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AnimatedVisibility(
                visible = controlsExpanded && state.isTiltPadVisible,
                enter = fadeIn(spring(stiffness = Spring.StiffnessMediumLow)) +
                    slideInVertically(spring(stiffness = Spring.StiffnessMediumLow)) { it / 2 },
                exit = fadeOut(spring(stiffness = Spring.StiffnessMedium)) +
                    slideOutVertically(spring(stiffness = Spring.StiffnessMedium)) { it / 2 }
            ) {
                VirtualTiltGimbalCard(
                    state = state,
                    onTiltChanged = { nx, ny ->
                        val (gx, gy, gz) = viewModel.setVirtualTiltXY(nx, ny)
                        surfaceViewRef?.setGravityVector(gx, gy, gz, true, 0)
                    },
                    onFlipZ = {
                        surfaceViewRef?.playUiClick(false)
                        val (gx, gy, gz) = viewModel.toggleVirtualZDirection()
                        surfaceViewRef?.setGravityVector(gx, gy, gz, true, 0)
                    },
                    onUseSensors = {
                        surfaceViewRef?.playUiClick(false)
                        viewModel.enableHardwareSensors()
                        surfaceViewRef?.setGravityVector(0f, -1f, 0f, false, sensorController.currentRateHz)
                    },
                    onClose = { viewModel.closePanels() },
                    modifier = Modifier.heightIn(max = panelMaxHeight)
                )
            }

            AnimatedVisibility(
                visible = controlsExpanded && state.isTuningOpen,
                enter = fadeIn(spring(stiffness = Spring.StiffnessMediumLow)) +
                    slideInVertically(spring(stiffness = Spring.StiffnessMediumLow)) { it / 2 },
                exit = fadeOut(spring(stiffness = Spring.StiffnessMedium)) +
                    slideOutVertically(spring(stiffness = Spring.StiffnessMedium)) { it / 2 }
            ) {
                PhysicsTuningPanel(
                    state = state,
                    onGravityChange = { value ->
                        viewModel.setGravityScale(value)
                        surfaceViewRef?.setGravityScale(value)
                    },
                    onRestitutionChange = { value ->
                        viewModel.setRestitution(value)
                        surfaceViewRef?.setRestitution(value)
                    },
                    onToggleHaptics = {
                        val next = viewModel.toggleHaptics()
                        surfaceViewRef?.setHapticsEnabled(next)
                    },
                    onSelectWaveTheme = { themeId ->
                        surfaceViewRef?.playUiClick(false)
                        viewModel.selectWaveTheme(themeId)
                        surfaceViewRef?.setWaveTheme(themeId)
                    },
                    onAddSphere = {
                        surfaceViewRef?.playUiClick(false)
                        surfaceViewRef?.addSphere()
                    },
                    onAddTenSpheres = {
                        surfaceViewRef?.playUiClick(true)
                        surfaceViewRef?.addSpheres(10)
                    },
                    onRemoveSphere = {
                        surfaceViewRef?.playUiClick(false)
                        surfaceViewRef?.removeSphere()
                    },
                    onReset = {
                        surfaceViewRef?.playUiClick(true)
                        viewModel.onResetRequested()
                        surfaceViewRef?.setGravityScale(1.0f)
                        surfaceViewRef?.setRestitution(0.76f)
                        surfaceViewRef?.resetSandbox()
                    },
                    onClose = { viewModel.closePanels() },
                    modifier = Modifier.heightIn(max = panelMaxHeight)
                )
            }

            AnimatedVisibility(
                visible = controlsExpanded,
                enter = fadeIn(spring(stiffness = Spring.StiffnessMediumLow)) +
                    slideInVertically(spring(stiffness = Spring.StiffnessMediumLow)) { it / 2 },
                exit = fadeOut(spring(stiffness = Spring.StiffnessMedium)) +
                    slideOutVertically(spring(stiffness = Spring.StiffnessMedium)) { it / 2 }
            ) {
                BottomActionDock(
                    state = state,
                    onToggleTiltPad = {
                        surfaceViewRef?.playUiClick(false)
                        viewModel.toggleTiltPad()
                    },
                    onToggleTuning = {
                        surfaceViewRef?.playUiClick(false)
                        viewModel.toggleTuning()
                    },
                    onToggleDebug = {
                        surfaceViewRef?.playUiClick(false)
                        viewModel.toggleDebug()
                    },
                    onShake = {
                        surfaceViewRef?.triggerShakeImpulse(12.5f)
                    },
                    compact = isCompactLandscape || isWide
                )
            }

            // Compact bottom-right tuck/untuck pill so sandbox UI stays out of the way until needed!
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xB809193D))
                    .border(1.dp, Color(0x668CEAFF), RoundedCornerShape(20.dp))
                    .clickable {
                        surfaceViewRef?.playUiClick(false)
                        controlsExpanded = !controlsExpanded
                        if (!controlsExpanded) viewModel.closePanels()
                    }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (controlsExpanded) PicoIcons.Close else PicoIcons.Tune,
                    contentDescription = "Toggle Controls",
                    tint = Color(0xFF8CEAFF),
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = if (controlsExpanded) "Hide" else "Controls",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun GlViewportLayer(
    onStatsUpdated: (EngineStats) -> Unit,
    onSleepStateChanged: (Boolean) -> Unit,
    onSurfaceReady: (Pico3DSurfaceView) -> Unit
) {
    AndroidView(
        modifier = Modifier
            .fillMaxSize()
            .testTag("pico3d_gl_viewport"),
        factory = { ctx ->
            Pico3DSurfaceView(ctx).apply {
                setSandboxCallback(object : Pico3DSurfaceView.SandboxCallback {
                    override fun onStatsUpdated(stats: EngineStats) {
                        onStatsUpdated(stats)
                    }

                    override fun onSleepStateChanged(sleeping: Boolean) {
                        onSleepStateChanged(sleeping)
                    }

                    override fun onSphereGrabbed() {
                        // Grab detent haptic is fired directly in Tiny3DRenderer via TactileHapticsEngine
                    }
                })
                onSurfaceReady(this)
                resumeEngine()
            }
        }
    )
}
