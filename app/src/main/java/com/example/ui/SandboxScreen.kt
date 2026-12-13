package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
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
    viewModel: SandboxViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var surfaceViewRef by remember { mutableStateOf<Pico3DSurfaceView?>(null) }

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
            }
        )
    }

    DisposableEffect(lifecycleOwner, sensorController, surfaceViewRef) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    surfaceViewRef?.resumeEngine()
                    sensorController.start()
                }
                Lifecycle.Event.ON_PAUSE -> {
                    sensorController.stop()
                    surfaceViewRef?.pauseEngine()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            surfaceViewRef?.resumeEngine()
            sensorController.start()
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            sensorController.stop()
            surfaceViewRef?.pauseEngine()
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .testTag("sandbox_root")
    ) {
        val isWide = maxWidth >= 600.dp

        // 1. Full-bleed Pure-Java OpenGL ES 2.0 3D Viewport (isolated from HUD recompositions)
        GlViewportLayer(
            onStatsUpdated = viewModel::onEngineStats,
            onSleepStateChanged = sensorController::setIdleMode,
            onSurfaceReady = { view -> surfaceViewRef = view }
        )

        // 2. Top Safe-Area Studio Header & Collapsible Telemetry / 100-Ball Benchmark Card
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .displayCutoutPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TopStudioBar(
                state = state,
                onToggleBenchmark100 = {
                    surfaceViewRef?.playUiClick(true)
                    if (state.benchmarkMode && state.benchmarkTargetCount == com.example.engine.PhysicsWorld.BENCHMARK_SPHERE_COUNT) {
                        viewModel.onExitBenchmark()
                        surfaceViewRef?.exitBenchmark()
                    } else {
                        viewModel.onStartBenchmark100()
                        surfaceViewRef?.startBenchmark100()
                    }
                },
                onToggleBenchmark200 = {
                    surfaceViewRef?.playUiClick(true)
                    if (state.benchmarkMode && state.benchmarkTargetCount == com.example.engine.PhysicsWorld.BENCHMARK_200_COUNT) {
                        viewModel.onExitBenchmark()
                        surfaceViewRef?.exitBenchmark()
                    } else {
                        viewModel.onStartBenchmark200()
                        surfaceViewRef?.startBenchmark200()
                    }
                },
                onToggleWireframe = {
                    surfaceViewRef?.playUiClick(false)
                    val enabled = viewModel.toggleWireframe()
                    surfaceViewRef?.setWireframeMode(enabled)
                }
            )

            AnimatedVisibility(
                visible = state.benchmarkMode,
                enter = fadeIn(spring(stiffness = Spring.StiffnessMediumLow)) +
                    slideInVertically(spring(stiffness = Spring.StiffnessMediumLow)) { -it / 3 },
                exit = fadeOut(spring(stiffness = Spring.StiffnessMedium)) +
                    slideOutVertically(spring(stiffness = Spring.StiffnessMedium)) { -it / 3 }
            ) {
                BenchmarkTelemetryCard(
                    state = state,
                    onRunAgain = {
                        surfaceViewRef?.playUiClick(true)
                        val count = state.benchmarkTargetCount
                        viewModel.onStartBenchmark(count)
                        surfaceViewRef?.startBenchmark(count)
                    },
                    onExitBenchmark = {
                        surfaceViewRef?.playUiClick(false)
                        viewModel.onExitBenchmark()
                        surfaceViewRef?.exitBenchmark()
                    }
                )
            }

            AnimatedVisibility(
                visible = state.isDebugVisible && !state.benchmarkMode,
                enter = fadeIn(spring(stiffness = Spring.StiffnessMediumLow)) +
                    slideInVertically(spring(stiffness = Spring.StiffnessMediumLow)) { -it / 3 },
                exit = fadeOut(spring(stiffness = Spring.StiffnessMedium)) +
                    slideOutVertically(spring(stiffness = Spring.StiffnessMedium)) { -it / 3 }
            ) {
                EngineDebugOverlay(state = state)
            }
        }

        // 3. Bottom Floating Controls (Virtual Tilt Gimbal / Live Tuning / Action Dock)
        Column(
            modifier = Modifier
                .align(if (isWide) Alignment.BottomEnd else Alignment.BottomCenter)
                .navigationBarsPadding()
                .displayCutoutPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = if (isWide) Alignment.End else Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            AnimatedVisibility(
                visible = state.isTiltPadVisible,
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
                    onClose = { viewModel.closePanels() }
                )
            }

            AnimatedVisibility(
                visible = state.isTuningOpen,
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
                    onClose = { viewModel.closePanels() }
                )
            }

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
                }
            )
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
