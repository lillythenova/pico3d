package com.example.ui

import androidx.lifecycle.ViewModel
import com.example.engine.EngineStats
import com.example.engine.PhysicsWorld
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.sqrt

data class SandboxUiState(
    val isDebugVisible: Boolean = false,
    val isWireframeEnabled: Boolean = false,
    val isTiltPadVisible: Boolean = false,
    val isTuningOpen: Boolean = false,
    val gravityScale: Float = 1.0f,
    val restitution: Float = 0.76f,
    val hapticsEnabled: Boolean = true,
    val selectedWaveThemeId: Int = 0,
    val sphereCount: Int = PhysicsWorld.DEFAULT_SPHERE_COUNT,
    val usingVirtualTilt: Boolean = false,
    val virtualGx: Float = 0f,
    val virtualGy: Float = -1f,
    val virtualGz: Float = 0f,
    val virtualZForward: Boolean = false,
    val isSleeping: Boolean = false,
    val fps: Int = 60,
    val frameTimeMs: Float = 0f,
    val physicsTimeMs: Float = 0f,
    val collisionChecks: Int = 0,
    val triangleCount: Int = 10 + PhysicsWorld.DEFAULT_SPHERE_COUNT * 2,
    val shadowsActive: Boolean = true,
    val gx: Float = 0f,
    val gy: Float = -1f,
    val gz: Float = 0f,
    val sensorHz: Int = 50,
    // 100 / 200-Ball Stress Benchmark state
    val benchmarkMode: Boolean = false,
    val benchmarkTargetCount: Int = PhysicsWorld.BENCHMARK_SPHERE_COUNT,
    val benchmarkRunning: Boolean = false,
    val benchmarkProgress: Float = 0f,
    val benchMinFps: Int = 0,
    val benchAvgFps: Int = 0,
    val benchMaxFps: Int = 0,
    val benchAvgFrameMs: Float = 0f,
    // Real measured lightweight-engine footprint metrics
    val drawCalls: Int = 0,
    val gpuVramKb: Int = 0,
    val heapUsedMb: Float = 0f,
    val benchGcPauses: Int = 0,
    val gridPrunedPct: Int = 0
)

class SandboxViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(SandboxUiState())
    val uiState: StateFlow<SandboxUiState> = _uiState.asStateFlow()

    fun onEngineStats(stats: EngineStats) {
        _uiState.update { current ->
            current.copy(
                isSleeping = stats.isSleeping,
                fps = stats.fps,
                frameTimeMs = stats.frameTimeMs,
                physicsTimeMs = stats.physicsTimeMs,
                collisionChecks = stats.collisionChecks,
                sphereCount = stats.bodyCount,
                triangleCount = stats.triangleCount,
                shadowsActive = stats.shadowsActive,
                gx = stats.gx,
                gy = stats.gy,
                gz = stats.gz,
                isWireframeEnabled = stats.wireframeEnabled,
                sensorHz = stats.sensorHz,
                benchmarkMode = stats.benchmarkMode,
                benchmarkRunning = stats.benchmarkRunning,
                benchmarkProgress = stats.benchmarkProgress,
                benchMinFps = stats.benchMinFps,
                benchAvgFps = stats.benchAvgFps,
                benchMaxFps = stats.benchMaxFps,
                benchAvgFrameMs = stats.benchAvgFrameMs,
                drawCalls = stats.drawCalls,
                gpuVramKb = stats.gpuVramKb,
                heapUsedMb = stats.heapUsedMb,
                benchGcPauses = stats.benchGcPauses,
                gridPrunedPct = stats.gridPrunedPct
            )
        }
    }

    fun toggleDebug() {
        _uiState.update { it.copy(isDebugVisible = !it.isDebugVisible) }
    }

    fun toggleWireframe(): Boolean {
        val next = !_uiState.value.isWireframeEnabled
        _uiState.update { it.copy(isWireframeEnabled = next) }
        return next
    }

    fun toggleHaptics(): Boolean {
        val next = !_uiState.value.hapticsEnabled
        _uiState.update { it.copy(hapticsEnabled = next) }
        return next
    }

    fun selectWaveTheme(themeId: Int) {
        _uiState.update { it.copy(selectedWaveThemeId = themeId) }
    }

    fun toggleTiltPad() {
        _uiState.update {
            val opening = !it.isTiltPadVisible
            it.copy(
                isTiltPadVisible = opening,
                isTuningOpen = if (opening) false else it.isTuningOpen
            )
        }
    }

    fun toggleTuning() {
        _uiState.update {
            val opening = !it.isTuningOpen
            it.copy(
                isTuningOpen = opening,
                isTiltPadVisible = if (opening) false else it.isTiltPadVisible
            )
        }
    }

    fun closePanels() {
        _uiState.update { it.copy(isTuningOpen = false, isTiltPadVisible = false) }
    }

    fun onStartBenchmark(targetCount: Int) {
        val count = if (targetCount >= PhysicsWorld.BENCHMARK_200_COUNT) {
            PhysicsWorld.BENCHMARK_200_COUNT
        } else {
            PhysicsWorld.BENCHMARK_SPHERE_COUNT
        }
        _uiState.update {
            it.copy(
                benchmarkMode = true,
                benchmarkTargetCount = count,
                benchmarkRunning = true,
                benchmarkProgress = 0f,
                benchGcPauses = 0,
                sphereCount = count,
                isTuningOpen = false,
                isTiltPadVisible = false
            )
        }
    }

    fun onStartBenchmark100() = onStartBenchmark(PhysicsWorld.BENCHMARK_SPHERE_COUNT)
    fun onStartBenchmark200() = onStartBenchmark(PhysicsWorld.BENCHMARK_200_COUNT)

    fun onExitBenchmark() {
        _uiState.update {
            it.copy(
                benchmarkMode = false,
                benchmarkRunning = false,
                benchmarkProgress = 0f,
                sphereCount = PhysicsWorld.DEFAULT_SPHERE_COUNT
            )
        }
    }

    fun setGravityScale(scale: Float) {
        _uiState.update { it.copy(gravityScale = scale.coerceIn(0f, 2.5f)) }
    }

    fun setRestitution(bounce: Float) {
        _uiState.update { it.copy(restitution = bounce.coerceIn(0.15f, 0.98f)) }
    }

    fun setVirtualTiltXY(normX: Float, normY: Float): Triple<Float, Float, Float> {
        var x = normX.coerceIn(-1f, 1f)
        var y = normY.coerceIn(-1f, 1f)
        val rSq = x * x + y * y
        if (rSq > 1f) {
            val inv = 1f / sqrt(rSq)
            x *= inv
            y *= inv
        }
        val zMag = sqrt((1f - (x * x + y * y)).coerceAtLeast(0f))
        val z = if (_uiState.value.virtualZForward) zMag else -zMag

        _uiState.update {
            it.copy(
                usingVirtualTilt = true,
                virtualGx = x,
                virtualGy = y,
                virtualGz = z
            )
        }
        return Triple(x, y, z)
    }

    fun toggleVirtualZDirection(): Triple<Float, Float, Float> {
        val nextForward = !_uiState.value.virtualZForward
        val s = _uiState.value
        val x = s.virtualGx
        val y = s.virtualGy
        val zMag = sqrt((1f - (x * x + y * y)).coerceAtLeast(0f)).coerceAtLeast(0.45f)
        val rawZ = if (nextForward) zMag else -zMag
        val len = sqrt(x * x + y * y + rawZ * rawZ).coerceAtLeast(0.001f)
        val nx = x / len
        val ny = y / len
        val nz = rawZ / len

        _uiState.update {
            it.copy(
                usingVirtualTilt = true,
                virtualZForward = nextForward,
                virtualGx = nx,
                virtualGy = ny,
                virtualGz = nz
            )
        }
        return Triple(nx, ny, nz)
    }

    fun enableHardwareSensors() {
        _uiState.update { it.copy(usingVirtualTilt = false) }
    }

    fun onResetRequested() {
        _uiState.update {
            it.copy(
                gravityScale = 1.0f,
                restitution = 0.76f,
                sphereCount = PhysicsWorld.DEFAULT_SPHERE_COUNT,
                benchmarkMode = false,
                benchmarkRunning = false,
                benchmarkProgress = 0f
            )
        }
    }
}
