package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.GridOn
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.engine.PhysicsWorld
import com.example.engine.VitaWaveTheme
import com.example.ui.theme.BurnishedCopper
import com.example.ui.theme.CharcoalGlass
import com.example.ui.theme.HairlineSteel
import com.example.ui.theme.IdleEmerald
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.OpticalCyan
import java.util.Locale
import kotlin.math.min

/**
 * Top floating optical-bench header: engine power/FPS pill, 100-Ball Stress Benchmark launcher,
 * and instant Wireframe topology toggle.
 */
@Composable
fun TopStudioBar(
    state: SandboxUiState,
    onToggleBenchmark100: () -> Unit,
    onToggleBenchmark200: () -> Unit,
    onToggleWireframe: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Live Engine Power & FPS Pill
        Surface(
            color = CharcoalGlass,
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(
                width = 1.dp,
                color = when {
                    state.benchmarkMode -> BurnishedCopper.copy(alpha = 0.7f)
                    state.isSleeping -> IdleEmerald.copy(alpha = 0.55f)
                    else -> HairlineSteel
                }
            )
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                state.benchmarkMode -> BurnishedCopper
                                state.isSleeping -> IdleEmerald
                                else -> OpticalCyan
                            }
                        )
                )
                Column {
                    Text(
                        text = if (state.benchmarkMode) {
                            stringResource(R.string.hud_bench_badge, state.benchmarkTargetCount)
                        } else {
                            stringResource(R.string.hud_engine_badge)
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        letterSpacing = 0.8.sp
                    )
                    Text(
                        text = if (state.isSleeping) {
                            stringResource(R.string.status_idle_sleep, state.fps)
                        } else {
                            stringResource(R.string.status_active_fps, state.fps)
                        },
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 11.5.sp
                        ),
                        color = when {
                            state.isSleeping -> IdleEmerald
                            state.benchmarkMode -> BurnishedCopper
                            else -> MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier.testTag("power_status_text")
                    )
                }
            }
        }

        // Right-side quick toggles: 100x Bench + 200x Bench + Wireframe
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val active100 = state.benchmarkMode && state.benchmarkTargetCount == PhysicsWorld.BENCHMARK_SPHERE_COUNT
            val active200 = state.benchmarkMode && state.benchmarkTargetCount == PhysicsWorld.BENCHMARK_200_COUNT

            // 100-Ball Stress Benchmark Pill
            Surface(
                color = if (active100) BurnishedCopper.copy(alpha = 0.22f) else CharcoalGlass,
                shape = RoundedCornerShape(24.dp),
                border = BorderStroke(
                    width = 1.dp,
                    color = if (active100) BurnishedCopper else HairlineSteel
                ),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(24.dp))
                    .clickable(onClick = onToggleBenchmark100)
                    .testTag("benchmark_100_button")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Speed,
                        contentDescription = stringResource(R.string.cd_toggle_benchmark),
                        tint = if (active100) BurnishedCopper else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = stringResource(R.string.action_bench_100),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (active100) BurnishedCopper else MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            // 200-Ball Extreme Stress Benchmark Pill
            Surface(
                color = if (active200) BurnishedCopper.copy(alpha = 0.26f) else CharcoalGlass,
                shape = RoundedCornerShape(24.dp),
                border = BorderStroke(
                    width = 1.dp,
                    color = if (active200) BurnishedCopper else HairlineSteel
                ),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(24.dp))
                    .clickable(onClick = onToggleBenchmark200)
                    .testTag("benchmark_200_button")
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.action_bench_200),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (active200) BurnishedCopper else MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            // Wireframe Toggle Icon Pill
            Surface(
                color = if (state.isWireframeEnabled) {
                    OpticalCyan.copy(alpha = 0.20f)
                } else {
                    CharcoalGlass
                },
                shape = RoundedCornerShape(24.dp),
                border = BorderStroke(
                    width = 1.dp,
                    color = if (state.isWireframeEnabled) OpticalCyan else HairlineSteel
                ),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(24.dp))
                    .clickable(onClick = onToggleWireframe)
                    .testTag("wireframe_toggle_button")
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.GridOn,
                        contentDescription = stringResource(R.string.cd_toggle_wireframe),
                        tint = if (state.isWireframeEnabled) OpticalCyan else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

/**
 * Live 100-Tiny-Ball Stress Benchmark Telemetry Card showing Min/Avg/Max FPS, Physics vs Render ms,
 * O(N) spatial grid collision pairs, progress bar, and final rating badge.
 */
@Composable
fun BenchmarkTelemetryCard(
    state: SandboxUiState,
    onRunAgain: () -> Unit,
    onExitBenchmark: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tierLabel = when {
        state.benchmarkRunning -> stringResource(R.string.bench_running_status)
        state.benchAvgFps >= 90 -> "ULTRA • ${state.benchAvgFps} AVG FPS"
        state.benchAvgFps >= 55 -> "POTATO-PROOF • ${state.benchAvgFps} AVG FPS"
        state.benchAvgFps >= 35 -> "SOLID • ${state.benchAvgFps} AVG FPS"
        else -> "HEAVY LOAD • ${state.benchAvgFps} AVG FPS"
    }
    val tierColor = when {
        state.benchmarkRunning -> BurnishedCopper
        state.benchAvgFps >= 55 -> IdleEmerald
        else -> OpticalCyan
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 420.dp)
            .testTag("benchmark_telemetry_card"),
        color = CharcoalGlass,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, BurnishedCopper.copy(alpha = 0.65f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.bench_card_title, state.benchmarkTargetCount),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = tierLabel,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = tierColor
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallStudioChip(
                        label = stringResource(R.string.action_rerun),
                        active = false,
                        icon = Icons.Outlined.Refresh,
                        onClick = onRunAgain,
                        modifier = Modifier.testTag("benchmark_rerun_button")
                    )
                    SmallStudioChip(
                        label = stringResource(R.string.action_exit_bench),
                        active = true,
                        onClick = onExitBenchmark,
                        modifier = Modifier.testTag("benchmark_exit_button")
                    )
                }
            }

            // 10s Stress Progress Bar
            LinearProgressIndicator(
                progress = { state.benchmarkProgress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(4.dp)),
                color = if (state.benchmarkRunning) BurnishedCopper else IdleEmerald,
                trackColor = HairlineSteel
            )

            // Min / Avg / Max FPS & Physics / Render timing row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                MetricChip(label = "MIN", value = "${state.benchMinFps}", highlight = BurnishedCopper)
                MetricChip(label = "AVG", value = "${state.benchAvgFps}", highlight = IdleEmerald)
                MetricChip(label = "MAX", value = "${state.benchMaxFps}", highlight = OpticalCyan)
                MetricChip(
                    label = "PHYS",
                    value = String.format(Locale.US, "%.1fms", state.physicsTimeMs)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                MetricChip(
                    label = "FRAME",
                    value = String.format(Locale.US, "%.1fms", state.benchAvgFrameMs),
                    highlight = OpticalCyan
                )
                MetricChip(
                    label = "PAIRS",
                    value = String.format(Locale.US, "%,d", state.collisionChecks)
                )
                MetricChip(
                    label = "TRIS",
                    value = String.format(Locale.US, "%,d", state.triangleCount)
                )
            }

            // 120Hz CPU Frame Budget Breakdown Bar (Physics vs GL Submit out of 8.33ms)
            CpuFrameBudgetBar(
                totalCpuMs = state.benchAvgFrameMs,
                physicsMs = state.physicsTimeMs,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("benchmark_cpu_budget_bar")
            )

            // Real Lightweight-Engine Footprint Row: Draw Calls, Static GPU VRAM, Live Heap, ART GC
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("benchmark_footprint_row"),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                MetricChip(
                    label = "CALLS",
                    value = "${state.drawCalls}",
                    highlight = OpticalCyan
                )
                MetricChip(
                    label = "VRAM",
                    value = String.format(Locale.US, "%.1fMB", state.gpuVramKb / 1024f),
                    highlight = IdleEmerald
                )
                MetricChip(
                    label = "HEAP",
                    value = String.format(Locale.US, "%.0fMB", state.heapUsedMb)
                )
                MetricChip(
                    label = "GC",
                    value = "${state.benchGcPauses}",
                    highlight = if (state.benchGcPauses == 0) IdleEmerald else BurnishedCopper
                )
            }

            // Zero-Bloat Architecture Proof Strip
            Surface(
                color = MaterialTheme.colorScheme.background.copy(alpha = 0.45f),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, HairlineSteel.copy(alpha = 0.7f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("benchmark_lightweight_strip")
            ) {
                Text(
                    text = if (state.gridPrunedPct > 0) {
                        stringResource(R.string.bench_arch_strip, state.gridPrunedPct)
                    } else {
                        stringResource(R.string.bench_arch_strip_compact)
                    },
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = IdleEmerald.copy(alpha = 0.92f),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                )
            }
        }
    }
}

@Composable
private fun CpuFrameBudgetBar(
    totalCpuMs: Float,
    physicsMs: Float,
    modifier: Modifier = Modifier
) {
    val budgetMs = 8.33f
    val clampedTotal = totalCpuMs.coerceAtLeast(0f)
    val clampedPhys = physicsMs.coerceIn(0f, clampedTotal)
    val glSubmitMs = (clampedTotal - clampedPhys).coerceAtLeast(0f)
    val usedPct = ((clampedTotal / budgetMs) * 100f).toInt().coerceAtLeast(0)
    val physFrac = (clampedPhys / budgetMs).coerceIn(0f, 1f)
    val totalFrac = (clampedTotal / budgetMs).coerceIn(0f, 1f)
    val pctColor = when {
        usedPct <= 60 -> IdleEmerald
        usedPct <= 100 -> OpticalCyan
        else -> BurnishedCopper
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.bench_cpu_budget_label),
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 9.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "${stringResource(R.string.bench_cpu_budget_used, usedPct)} • GL ${
                    String.format(Locale.US, "%.1fms", glSubmitMs)
                }",
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = pctColor
            )
        }

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
        ) {
            val radius = CornerRadius(size.height * 0.5f, size.height * 0.5f)
            // Unfilled CPU headroom track
            drawRoundRect(
                color = HairlineSteel,
                size = size,
                cornerRadius = radius
            )
            // Total CPU bar (GL submit portion in BurnishedCopper)
            val totalW = size.width * totalFrac
            if (totalW > 0.5f) {
                drawRoundRect(
                    color = BurnishedCopper,
                    size = Size(totalW, size.height),
                    cornerRadius = radius
                )
            }
            // Physics portion overlaid from left in OpticalCyan
            val physW = size.width * physFrac
            if (physW > 0.5f) {
                drawRoundRect(
                    color = OpticalCyan,
                    size = Size(physW, size.height),
                    cornerRadius = radius
                )
            }
        }
    }
}

/**
 * Compact monospaced Engine Debug & Gravity Vector Telemetry HUD.
 */
@Composable
fun EngineDebugOverlay(
    state: SandboxUiState,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .widthIn(max = 380.dp)
            .testTag("engine_debug_overlay"),
        color = CharcoalGlass,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, HairlineSteel)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            GravityVectorCompass(
                gx = state.gx,
                gy = state.gy,
                gz = state.gz,
                isSleeping = state.isSleeping,
                modifier = Modifier.size(46.dp)
            )

            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricChip(
                        label = "FRAME",
                        value = String.format(Locale.US, "%.1fms", state.frameTimeMs),
                        highlight = if (state.isSleeping) IdleEmerald else OpticalCyan
                    )
                    MetricChip(
                        label = "PHYS",
                        value = if (state.isSleeping) "0.0ms" else String.format(Locale.US, "%.2fms", state.physicsTimeMs)
                    )
                    MetricChip(
                        label = "TRIS",
                        value = String.format(Locale.US, "%,d", state.triangleCount)
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val gVec = String.format(Locale.US, "(%+.2f,%+.2f,%+.2f)", state.gx, state.gy, state.gz)
                    Text(
                        text = "G $gVec",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val inputTag = if (state.usingVirtualTilt) {
                        stringResource(R.string.label_virtual_mode)
                    } else if (state.isSleeping) {
                        "15Hz"
                    } else {
                        "${state.sensorHz}Hz"
                    }
                    Text(
                        text = "• $inputTag",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.sp,
                        color = if (state.usingVirtualTilt) BurnishedCopper else OpticalCyan
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricChip(
                        label = "CALLS",
                        value = "${state.drawCalls}",
                        highlight = OpticalCyan
                    )
                    MetricChip(
                        label = "VRAM",
                        value = String.format(Locale.US, "%.1fMB", state.gpuVramKb / 1024f),
                        highlight = IdleEmerald
                    )
                    MetricChip(
                        label = "HEAP",
                        value = String.format(Locale.US, "%.0fMB", state.heapUsedMb)
                    )
                }
            }
        }
    }
}

@Composable
private fun MetricChip(
    label: String,
    value: String,
    highlight: Color = MaterialTheme.colorScheme.onSurface
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = label,
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 10.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = highlight
        )
    }
}

@Composable
private fun GravityVectorCompass(
    gx: Float,
    gy: Float,
    gz: Float,
    isSleeping: Boolean,
    modifier: Modifier = Modifier
) {
    val accent = if (isSleeping) IdleEmerald else OpticalCyan
    Canvas(modifier = modifier) {
        val r = min(size.width, size.height) * 0.46f
        val center = Offset(size.width * 0.5f, size.height * 0.5f)

        drawCircle(
            color = HairlineSteel,
            radius = r,
            center = center,
            style = Stroke(width = 1.5.dp.toPx())
        )
        val zAlpha = (kotlin.math.abs(gz) * 0.55f).coerceIn(0.12f, 0.65f)
        drawCircle(
            color = if (gz >= 0f) BurnishedCopper.copy(alpha = zAlpha) else OpticalCyan.copy(alpha = zAlpha),
            radius = r * (0.28f + kotlin.math.abs(gz) * 0.35f),
            center = center,
            style = Stroke(width = 1.dp.toPx())
        )
        val end = Offset(
            x = center.x + gx.coerceIn(-1f, 1f) * r * 0.85f,
            y = center.y - gy.coerceIn(-1f, 1f) * r * 0.85f
        )
        drawLine(
            color = accent,
            start = center,
            end = end,
            strokeWidth = 2.2.dp.toPx(),
            cap = StrokeCap.Round
        )
        drawCircle(
            color = accent,
            radius = 3.2.dp.toPx(),
            center = end
        )
    }
}

/**
 * Collapsible Virtual Gravity Tilt Gimbal for desk/emulator testing of 3D X/Y/Z gravity.
 */
@Composable
fun VirtualTiltGimbalCard(
    state: SandboxUiState,
    onTiltChanged: (Float, Float) -> Unit,
    onFlipZ: () -> Unit,
    onUseSensors: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .widthIn(max = 280.dp)
            .testTag("virtual_tilt_panel"),
        color = CharcoalGlass,
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, HairlineSteel)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.label_virtual_tilt),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .size(36.dp)
                        .testTag("close_tilt_pad_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.cd_close_panel),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Box(
                modifier = Modifier
                    .size(152.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.background.copy(alpha = 0.65f))
                    .border(1.5.dp, HairlineSteel, CircleShape)
                    .pointerInput(Unit) {
                        detectTapGestures { offset ->
                            val r = size.width * 0.5f
                            val nx = ((offset.x - r) / r).coerceIn(-1f, 1f)
                            val ny = (-(offset.y - r) / r).coerceIn(-1f, 1f)
                            onTiltChanged(nx, ny)
                        }
                    }
                    .pointerInput(Unit) {
                        detectDragGestures { change, _ ->
                            change.consume()
                            val r = size.width * 0.5f
                            val nx = ((change.position.x - r) / r).coerceIn(-1f, 1f)
                            val ny = (-(change.position.y - r) / r).coerceIn(-1f, 1f)
                            onTiltChanged(nx, ny)
                        }
                    }
                    .testTag("virtual_tilt_gimbal_pad")
            ) {
                Canvas(modifier = Modifier.matchParentSize()) {
                    val c = Offset(size.width * 0.5f, size.height * 0.5f)
                    val radius = size.minDimension * 0.44f

                    drawCircle(
                        color = HairlineSteel.copy(alpha = 0.7f),
                        radius = radius * 0.55f,
                        center = c,
                        style = Stroke(width = 1.dp.toPx())
                    )
                    drawLine(
                        color = HairlineSteel.copy(alpha = 0.5f),
                        start = Offset(c.x - radius, c.y),
                        end = Offset(c.x + radius, c.y),
                        strokeWidth = 1.dp.toPx()
                    )
                    drawLine(
                        color = HairlineSteel.copy(alpha = 0.5f),
                        start = Offset(c.x, c.y - radius),
                        end = Offset(c.x, c.y + radius),
                        strokeWidth = 1.dp.toPx()
                    )

                    val px = c.x + state.gx.coerceIn(-1f, 1f) * radius
                    val py = c.y - state.gy.coerceIn(-1f, 1f) * radius
                    val puckPos = Offset(px, py)

                    drawLine(
                        color = BurnishedCopper.copy(alpha = 0.75f),
                        start = c,
                        end = puckPos,
                        strokeWidth = 2.5.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                    drawCircle(
                        color = BurnishedCopper.copy(alpha = 0.25f),
                        radius = 16.dp.toPx(),
                        center = puckPos
                    )
                    drawCircle(
                        color = BurnishedCopper,
                        radius = 9.dp.toPx(),
                        center = puckPos
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SmallStudioChip(
                    label = if (state.virtualZForward) "Z: Front" else "Z: Back",
                    active = state.usingVirtualTilt,
                    onClick = onFlipZ,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("flip_z_button")
                )
                SmallStudioChip(
                    label = stringResource(R.string.action_use_sensors),
                    active = !state.usingVirtualTilt,
                    onClick = onUseSensors,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("use_sensors_button")
                )
            }
        }
    }
}

/**
 * Live Physics Tuning Drawer: Gravity strength + Zero-G, Bounciness, Sphere Count (1..12), Reset.
 */
@Composable
fun PhysicsTuningPanel(
    state: SandboxUiState,
    onGravityChange: (Float) -> Unit,
    onRestitutionChange: (Float) -> Unit,
    onToggleHaptics: () -> Unit,
    onSelectWaveTheme: (Int) -> Unit,
    onAddSphere: () -> Unit,
    onRemoveSphere: () -> Unit,
    onReset: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 460.dp)
            .testTag("physics_tuning_panel"),
        color = CharcoalGlass,
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, HairlineSteel)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.label_tuning_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .size(36.dp)
                        .testTag("close_tuning_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.cd_close_panel),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SmallStudioChip(
                    label = stringResource(R.string.label_haptics),
                    active = state.hapticsEnabled,
                    icon = Icons.Rounded.Vibration,
                    onClick = onToggleHaptics,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("haptics_toggle_button")
                )
                SmallStudioChip(
                    label = stringResource(R.string.action_zero_g),
                    active = state.gravityScale < 0.05f,
                    onClick = { onGravityChange(if (state.gravityScale < 0.05f) 1.0f else 0.0f) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("zero_g_button")
                )
                SmallStudioChip(
                    label = stringResource(R.string.action_reset),
                    active = false,
                    icon = Icons.Outlined.Refresh,
                    onClick = onReset,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("reset_sandbox_button")
                )
            }

            // Selectable PS Vita LiveArea Wave Color Theme Swatches (8 authentic Sony Vita presets)
            VitaWaveThemeSelector(
                selectedThemeId = state.selectedWaveThemeId,
                onSelectTheme = onSelectWaveTheme
            )

            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.label_gravity),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = String.format(Locale.US, "%.2fx", state.gravityScale),
                        style = MaterialTheme.typography.labelSmall,
                        color = OpticalCyan
                    )
                }
                Slider(
                    value = state.gravityScale,
                    onValueChange = onGravityChange,
                    valueRange = 0.0f..2.5f,
                    colors = SliderDefaults.colors(
                        thumbColor = OpticalCyan,
                        activeTrackColor = OpticalCyan,
                        inactiveTrackColor = HairlineSteel
                    ),
                    modifier = Modifier.testTag("gravity_slider")
                )
            }

            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.label_bounciness),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = String.format(Locale.US, "%.2f", state.restitution),
                        style = MaterialTheme.typography.labelSmall,
                        color = BurnishedCopper
                    )
                }
                Slider(
                    value = state.restitution,
                    onValueChange = onRestitutionChange,
                    valueRange = 0.15f..0.98f,
                    colors = SliderDefaults.colors(
                        thumbColor = BurnishedCopper,
                        activeTrackColor = BurnishedCopper,
                        inactiveTrackColor = HairlineSteel
                    ),
                    modifier = Modifier.testTag("bounciness_slider")
                )
            }

            if (!state.benchmarkMode) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = stringResource(R.string.label_spheres),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Marble • Walnut • Copper • Basalt • Checker",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        IconButton(
                            onClick = onRemoveSphere,
                            enabled = state.sphereCount > PhysicsWorld.MIN_SPHERES,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .testTag("remove_sphere_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Remove,
                                contentDescription = stringResource(R.string.cd_remove_sphere),
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        Text(
                            text = state.sphereCount.toString(),
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.testTag("sphere_count_text")
                        )

                        IconButton(
                            onClick = onAddSphere,
                            enabled = state.sphereCount < PhysicsWorld.MAX_SANDBOX_SPHERES,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .testTag("add_sphere_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = stringResource(R.string.cd_add_sphere),
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VitaWaveThemeSelector(
    selectedThemeId: Int,
    onSelectTheme: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val activeTheme = VitaWaveTheme.byId(selectedThemeId)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("vita_wave_theme_selector"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.label_wave_theme),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = activeTheme.name,
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(activeTheme.swatchArgb),
                modifier = Modifier.testTag("active_wave_theme_label")
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            VitaWaveTheme.PRESETS.forEach { theme ->
                val isSelected = theme.id == selectedThemeId
                val cd = stringResource(R.string.cd_select_wave_theme, theme.name)
                val coreColor = Color(theme.swatchArgb)
                val edgeColor = Color(theme.waveEdgeR, theme.waveEdgeG, theme.waveEdgeB)
                val deepColor = Color(theme.skyBotR, theme.skyBotG, theme.skyBotB)

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(CircleShape)
                        .semantics { contentDescription = cd }
                        .clickable { onSelectTheme(theme.id) }
                        .testTag("wave_theme_swatch_${theme.id}")
                ) {
                    Box(
                        modifier = Modifier
                            .size(if (isSelected) 34.dp else 28.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(edgeColor, coreColor, deepColor)
                                )
                            )
                            .border(
                                width = if (isSelected) 2.5.dp else 1.dp,
                                color = if (isSelected) Color.White else HairlineSteel,
                                shape = CircleShape
                            )
                    )
                }
            }
        }
    }
}

/**
 * Floating bottom studio action dock: Tilt Pad, Physics Tune, Debug HUD, and primary Shake impulse.
 */
@Composable
fun BottomActionDock(
    state: SandboxUiState,
    onToggleTiltPad: () -> Unit,
    onToggleTuning: () -> Unit,
    onToggleDebug: () -> Unit,
    onShake: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.widthIn(max = 460.dp),
        color = CharcoalGlass,
        shape = RoundedCornerShape(28.dp),
        border = BorderStroke(1.dp, HairlineSteel)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                DockToggleButton(
                    icon = if (state.usingVirtualTilt) Icons.Outlined.Explore else Icons.Rounded.ScreenRotation,
                    label = stringResource(R.string.action_tilt_pad),
                    contentDescription = stringResource(R.string.cd_toggle_tilt_pad),
                    active = state.isTiltPadVisible || state.usingVirtualTilt,
                    onClick = onToggleTiltPad,
                    testTag = "tilt_pad_toggle_button"
                )
                DockToggleButton(
                    icon = Icons.Outlined.Tune,
                    label = stringResource(R.string.action_tune),
                    contentDescription = stringResource(R.string.cd_toggle_tuning),
                    active = state.isTuningOpen,
                    onClick = onToggleTuning,
                    testTag = "tuning_toggle_button"
                )
                DockToggleButton(
                    icon = Icons.Outlined.BugReport,
                    label = stringResource(R.string.action_debug),
                    contentDescription = stringResource(R.string.cd_toggle_debug),
                    active = state.isDebugVisible,
                    onClick = onToggleDebug,
                    testTag = "debug_toggle_button"
                )
            }

            Button(
                onClick = onShake,
                shape = RoundedCornerShape(22.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = BurnishedCopper,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("shake_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Vibration,
                    contentDescription = stringResource(R.string.cd_shake_spheres),
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.action_shake),
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}

@Composable
private fun DockToggleButton(
    icon: ImageVector,
    label: String,
    contentDescription: String,
    active: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val tint = if (active) OpticalCyan else MaterialTheme.colorScheme.onSurfaceVariant
    val bg = if (active) OpticalCyan.copy(alpha = 0.16f) else Color.Transparent

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(18.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .testTag(testTag)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = tint
        )
    }
}

@Composable
private fun SmallStudioChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        color = if (active) OpticalCyan.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, if (active) OpticalCyan else HairlineSteel)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (active) OpticalCyan else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (active) OpticalCyan else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
