package com.example.engine;

/**
 * Immutable telemetry & lightweight-efficiency benchmark snapshot published from the
 * pure-Java 3D engine to the Compose HUD.
 */
public final class EngineStats {
    public final boolean isSleeping;
    public final int fps;
    public final float frameTimeMs;
    public final float physicsTimeMs;
    public final int collisionChecks;
    public final int bodyCount;
    public final int triangleCount;
    public final float gx;
    public final float gy;
    public final float gz;
    public final boolean wireframeEnabled;
    public final boolean usingVirtualTilt;
    public final int sensorHz;
    public final boolean shadowsActive;

    // Stress Benchmark metrics
    public final boolean benchmarkMode;
    public final boolean benchmarkRunning;
    public final float benchmarkProgress;
    public final int benchMinFps;
    public final int benchAvgFps;
    public final int benchMaxFps;
    public final float benchAvgFrameMs;

    // Real measured lightweight-engine footprint metrics
    public final int drawCalls;
    public final int gpuVramKb;
    public final float heapUsedMb;
    public final int benchGcPauses;
    public final int gridPrunedPct;

    public EngineStats(
            boolean isSleeping,
            int fps,
            float frameTimeMs,
            float physicsTimeMs,
            int collisionChecks,
            int bodyCount,
            int triangleCount,
            float gx,
            float gy,
            float gz,
            boolean wireframeEnabled,
            boolean usingVirtualTilt,
            int sensorHz,
            boolean shadowsActive,
            boolean benchmarkMode,
            boolean benchmarkRunning,
            float benchmarkProgress,
            int benchMinFps,
            int benchAvgFps,
            int benchMaxFps,
            float benchAvgFrameMs,
            int drawCalls,
            int gpuVramKb,
            float heapUsedMb,
            int benchGcPauses,
            int gridPrunedPct
    ) {
        this.isSleeping = isSleeping;
        this.fps = fps;
        this.frameTimeMs = frameTimeMs;
        this.physicsTimeMs = physicsTimeMs;
        this.collisionChecks = collisionChecks;
        this.bodyCount = bodyCount;
        this.triangleCount = triangleCount;
        this.gx = gx;
        this.gy = gy;
        this.gz = gz;
        this.wireframeEnabled = wireframeEnabled;
        this.usingVirtualTilt = usingVirtualTilt;
        this.sensorHz = sensorHz;
        this.shadowsActive = shadowsActive;
        this.benchmarkMode = benchmarkMode;
        this.benchmarkRunning = benchmarkRunning;
        this.benchmarkProgress = benchmarkProgress;
        this.benchMinFps = benchMinFps;
        this.benchAvgFps = benchAvgFps;
        this.benchMaxFps = benchMaxFps;
        this.benchAvgFrameMs = benchAvgFrameMs;
        this.drawCalls = drawCalls;
        this.gpuVramKb = gpuVramKb;
        this.heapUsedMb = heapUsedMb;
        this.benchGcPauses = benchGcPauses;
        this.gridPrunedPct = gridPrunedPct;
    }
}
